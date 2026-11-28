import { createContext, useContext, useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'

import * as tracksApi from '../api/tracks'
import { ContadorEscucha } from './escuchas'
import type { Track } from '../types/api'

// Con mas de esto ya sonado, "anterior" vuelve al principio de la cancion,
// como en cualquier reproductor
const REINICIAR_SI_PASADO = 3

/** Orden aleatorio que empieza por `primera`, para no cortar la que suena. */
function barajar(cantidad: number, primera: number): number[] {
  const resto = Array.from({ length: cantidad }, (_, i) => i).filter((i) => i !== primera)
  for (let i = resto.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1))
    ;[resto[i], resto[j]] = [resto[j], resto[i]]
  }
  return [primera, ...resto]
}

export interface Reproductor {
  /** La que suena (o esta en pausa); null si no hay ninguna. */
  pista: Track | null
  /** De donde salen: "Biblioteca", el nombre de la playlist... */
  origen: string | null
  /** Las canciones en el orden en que van a sonar. */
  cola: Track[]
  puesto: number | null
  sonando: boolean
  cargando: boolean
  posicion: number
  duracion: number
  aleatorio: boolean
  error: string | null
  /** Empieza a sonar `lista[desde]` y despues sigue con las demas. Con
   *  `desde` null empieza por la primera, o por una al azar si esta el
   *  aleatorio puesto. */
  reproducir: (lista: Track[], desde: number | null, origen?: string) => void
  /** Si `track` es la que suena, pausa o sigue; si no, la pone. */
  alternarPista: (track: Track, lista: Track[], origen?: string) => void
  alternar: () => void
  siguiente: () => void
  anterior: () => void
  irA: (puesto: number) => void
  buscar: (segundos: number) => void
  cambiarAleatorio: () => void
  cerrar: () => void
  /** Si esta cancion es la que suena ahora mismo. */
  suena: (trackId: number) => boolean
}

const Contexto = createContext<Reproductor | null>(null)

export function useReproductor(): Reproductor {
  const valor = useContext(Contexto)
  if (!valor) throw new Error('useReproductor fuera de ReproductorProvider')
  return valor
}

/** Un solo reproductor para toda la aplicacion. Vive en el marco de las
 *  paginas, asi que la musica sigue al pasar de la biblioteca a descargar o a
 *  cualquier otra parte.
 *
 *  Los mp3 piden la cabecera de autenticacion, asi que se bajan enteros como
 *  blob; la siguiente se baja mientras suena la actual, para que empiece sin
 *  esperar aunque el navegador este en segundo plano. Con la pantalla apagada
 *  se controla desde la pantalla de bloqueo (Media Session). */
export function ReproductorProvider({ children }: { children: ReactNode }) {
  const audio = useRef<HTMLAudioElement>(null)
  // Audio ya bajado, por id de cancion: la actual y la siguiente
  const blobs = useRef(new Map<number, Promise<string>>())
  const contador = useRef<ContadorEscucha | null>(null)

  // `lista` en su orden original; `orden`, posiciones en ella tal y como van
  // a sonar (barajadas o no); `puesto`, por donde se va en `orden`
  const [lista, setLista] = useState<Track[]>([])
  const [orden, setOrden] = useState<number[]>([])
  const [puesto, setPuesto] = useState<number | null>(null)
  const [origen, setOrigen] = useState<string | null>(null)
  const [aleatorio, setAleatorio] = useState(false)
  const [sonando, setSonando] = useState(false)
  const [cargando, setCargando] = useState(false)
  const [posicion, setPosicion] = useState(0)
  const [duracion, setDuracion] = useState(0)
  const [error, setError] = useState<string | null>(null)

  const cola = orden.map((i) => lista[i])
  const pista = puesto !== null && cola[puesto] ? cola[puesto] : null

  function urlDe(track: Track): Promise<string> {
    let url = blobs.current.get(track.id)
    if (!url) {
      url = tracksApi.fetchTrackFile(track.id).then((blob) => URL.createObjectURL(blob))
      // Si falla, que se pueda reintentar
      url.catch(() => blobs.current.delete(track.id))
      blobs.current.set(track.id, url)
    }
    return url
  }

  /** Libera el audio de todas menos las indicadas: una playlist entera en
   *  memoria serian cientos de MB en el movil. */
  function olvidarBlobs(conservar: number[]) {
    for (const [id, url] of blobs.current) {
      if (conservar.includes(id)) continue
      void url.then((u) => URL.revokeObjectURL(u)).catch(() => undefined)
      blobs.current.delete(id)
    }
  }

  async function tocar(canciones: Track[], nuevoPuesto: number) {
    const elemento = audio.current
    if (!elemento || nuevoPuesto < 0 || nuevoPuesto >= canciones.length) return
    const track = canciones[nuevoPuesto]
    const despues = canciones[nuevoPuesto + 1] ?? null
    setPuesto(nuevoPuesto)
    setPosicion(0)
    setDuracion(track.duration_seconds ?? 0)
    contador.current = new ContadorEscucha(track.id, 'player', track.duration_seconds)
    setCargando(true)
    setError(null)
    try {
      const url = await urlDe(track)
      olvidarBlobs([track.id, ...(despues ? [despues.id] : [])])
      elemento.src = url
      await elemento.play()
      // La siguiente se baja ya, mientras suena esta
      if (despues) void urlDe(despues).catch(() => undefined)
    } catch (err) {
      // play() rechaza si se ha cambiado de cancion mientras tanto: no es un error
      if (err instanceof DOMException && err.name === 'AbortError') return
      // El navegador no deja empezar a sonar sin un toque: el boton de play ya
      // tiene la cancion cargada
      if (err instanceof DOMException && err.name === 'NotAllowedError') {
        setError('El navegador ha bloqueado el sonido automático: pulsa play.')
        return
      }
      setError(`No se pudo reproducir «${track.title}»: ${err instanceof Error ? err.message : 'error'}`)
    } finally {
      setCargando(false)
    }
  }

  function reproducir(nueva: Track[], elegida: number | null, nuevoOrigen?: string) {
    if (!nueva.length) return
    // Sin cancion elegida, con aleatorio, se empieza por cualquiera: si no, la
    // primera seria siempre la misma
    const desde = elegida ?? (aleatorio ? Math.floor(Math.random() * nueva.length) : 0)
    const nuevoOrden = aleatorio ? barajar(nueva.length, desde) : nueva.map((_, i) => i)
    setLista(nueva)
    setOrden(nuevoOrden)
    setOrigen(nuevoOrigen ?? null)
    const inicio = nuevoOrden.indexOf(desde)
    void tocar(nuevoOrden.map((i) => nueva[i]), inicio)
  }

  function alternar() {
    const elemento = audio.current
    if (!elemento) return
    if (puesto === null) {
      if (lista.length) reproducir(lista, null, origen ?? undefined)
    } else if (elemento.paused) {
      void elemento.play().catch(() => undefined)
    } else {
      elemento.pause()
    }
  }

  function alternarPista(track: Track, nueva: Track[], nuevoOrigen?: string) {
    if (pista?.id === track.id) {
      alternar()
      return
    }
    const desde = nueva.findIndex((t) => t.id === track.id)
    if (desde >= 0) reproducir(nueva, desde, nuevoOrigen)
    else reproducir([track], 0, nuevoOrigen)
  }

  function siguiente() {
    if (puesto !== null && puesto + 1 < cola.length) void tocar(cola, puesto + 1)
  }

  function anterior() {
    const elemento = audio.current
    if (!elemento || puesto === null) return
    if (elemento.currentTime > REINICIAR_SI_PASADO || puesto === 0) elemento.currentTime = 0
    else void tocar(cola, puesto - 1)
  }

  function irA(nuevoPuesto: number) {
    void tocar(cola, nuevoPuesto)
  }

  function buscar(segundos: number) {
    if (audio.current) audio.current.currentTime = segundos
  }

  function cambiarAleatorio() {
    const nuevo = !aleatorio
    setAleatorio(nuevo)
    if (!lista.length) return
    // La que suena sigue sonando: se reordena el resto alrededor de ella
    const enCurso = puesto !== null ? orden[puesto] : 0
    const reordenado = nuevo ? barajar(lista.length, enCurso) : lista.map((_, i) => i)
    setOrden(reordenado)
    if (puesto !== null) setPuesto(reordenado.indexOf(enCurso))
  }

  function cerrar() {
    audio.current?.pause()
    if (audio.current) audio.current.removeAttribute('src')
    olvidarBlobs([])
    setLista([])
    setOrden([])
    setPuesto(null)
    setOrigen(null)
    setSonando(false)
    setError(null)
  }

  // Al terminar, la siguiente; al final de la cola, se para
  function alTerminar() {
    if (puesto !== null && puesto + 1 < cola.length) void tocar(cola, puesto + 1)
    else setSonando(false)
  }

  // Los manejadores de la pantalla de bloqueo se registran una vez y llaman
  // siempre a la version al dia
  const acciones = useRef({ siguiente, anterior })
  acciones.current = { siguiente, anterior }

  useEffect(() => {
    if (!('mediaSession' in navigator)) return
    const sesion = navigator.mediaSession
    const manejadores: Array<[MediaSessionAction, MediaSessionActionHandler]> = [
      ['play', () => void audio.current?.play()],
      ['pause', () => audio.current?.pause()],
      ['nexttrack', () => acciones.current.siguiente()],
      ['previoustrack', () => acciones.current.anterior()],
      [
        'seekto',
        (detalle) => {
          if (audio.current && detalle.seekTime !== undefined) audio.current.currentTime = detalle.seekTime
        },
      ],
    ]
    for (const [accion, manejador] of manejadores) {
      try {
        sesion.setActionHandler(accion, manejador)
      } catch {
        // Algun navegador no conoce alguna accion
      }
    }
    return () => {
      for (const [accion] of manejadores) {
        try {
          sesion.setActionHandler(accion, null)
        } catch {
          // idem
        }
      }
    }
  }, [])

  useEffect(() => {
    if (!('mediaSession' in navigator) || !pista) return
    navigator.mediaSession.metadata = new MediaMetadata({
      title: pista.title,
      artist: pista.artist_text ?? '',
      album: origen ?? '',
      artwork: pista.thumbnail_url ? [{ src: pista.thumbnail_url, sizes: '320x180', type: 'image/jpeg' }] : [],
    })
  }, [pista, origen])

  useEffect(() => {
    if ('mediaSession' in navigator) navigator.mediaSession.playbackState = sonando ? 'playing' : 'paused'
  }, [sonando])

  // Al cerrar sesion (se desmonta el marco), el audio se libera
  useEffect(() => () => olvidarBlobs([]), [])

  const valor: Reproductor = {
    pista,
    origen,
    cola,
    puesto,
    sonando,
    cargando,
    posicion,
    duracion,
    aleatorio,
    error,
    reproducir,
    alternarPista,
    alternar,
    siguiente,
    anterior,
    irA,
    buscar,
    cambiarAleatorio,
    cerrar,
    suena: (trackId) => sonando && pista?.id === trackId,
  }

  return (
    <Contexto.Provider value={valor}>
      {children}
      <audio
        ref={audio}
        preload="auto"
        onPlay={() => setSonando(true)}
        onPause={() => setSonando(false)}
        onEnded={alTerminar}
        onLoadedMetadata={(e) => setDuracion(e.currentTarget.duration)}
        onTimeUpdate={(e) => {
          const elemento = e.currentTarget
          setPosicion(elemento.currentTime)
          contador.current?.avanza(elemento.currentTime)
          if ('mediaSession' in navigator && Number.isFinite(elemento.duration)) {
            try {
              navigator.mediaSession.setPositionState({
                duration: elemento.duration,
                position: Math.min(elemento.currentTime, elemento.duration),
                playbackRate: elemento.playbackRate,
              })
            } catch {
              // Valores fuera de rango mientras cambia de cancion
            }
          }
        }}
      />
    </Contexto.Provider>
  )
}
