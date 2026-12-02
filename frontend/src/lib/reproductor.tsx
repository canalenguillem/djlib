import { createContext, useContext, useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'

import * as playerApi from '../api/player'
import * as tracksApi from '../api/tracks'
import { ContadorEscucha } from './escuchas'
import type { Track } from '../types/api'

// Con mas de esto ya sonado, "anterior" vuelve al principio de la cancion,
// como en cualquier reproductor
const REINICIAR_SI_PASADO = 3
// Cada cuanto se apunta en el servidor por donde va, mientras suena
const GUARDAR_CADA_MS = 15000
// Una cola mas larga no se guarda (el servidor no la acepta)
const MAX_COLA_GUARDADA = 2000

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
  /** Pone una cancion en la cola: justo despues de la que suena o al final. */
  encolar: (track: Track, donde: 'siguiente' | 'final') => void
  /** Quita de la cola la del puesto dado (la que suena no). */
  quitar: (puesto: number) => void
  cerrar: () => void
  /** Vuelve a poner los botones del sistema (bloqueo, teclado) en la musica. */
  ponerMandos: () => void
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
  // La cancion cuyo audio esta puesto en el elemento; al volver a la app la
  // cola se recupera, pero el audio no se carga hasta darle a play
  const cargada = useRef<number | null>(null)
  // Por donde seguir al cargarla (lo que se guardo la ultima vez)
  const reanudarEn = useRef(0)
  // Hasta recuperar lo guardado no se guarda nada: se pisaria
  const restaurado = useRef(false)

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

  async function tocar(canciones: Track[], nuevoPuesto: number, desde = 0) {
    const elemento = audio.current
    if (!elemento || nuevoPuesto < 0 || nuevoPuesto >= canciones.length) return
    const track = canciones[nuevoPuesto]
    const despues = canciones[nuevoPuesto + 1] ?? null
    setPuesto(nuevoPuesto)
    setPosicion(desde)
    setDuracion(track.duration_seconds ?? 0)
    contador.current = new ContadorEscucha(track.id, 'player', track.duration_seconds)
    reanudarEn.current = 0
    setCargando(true)
    setError(null)
    try {
      // Una puesta en la cola recien buscada puede seguir descargandose
      if (track.status !== 'ready' && (await tracksApi.getTrack(track.id)).status !== 'ready') {
        setError(`«${track.title}» todavía se está descargando. Prueba en un momento.`)
        return
      }
      const url = await urlDe(track)
      olvidarBlobs([track.id, ...(despues ? [despues.id] : [])])
      elemento.src = url
      cargada.current = track.id
      if (desde > 0) {
        // Hasta tener los metadatos el navegador no deja saltar
        if (elemento.readyState < 1) {
          await new Promise((listo) => elemento.addEventListener('loadedmetadata', listo, { once: true }))
        }
        elemento.currentTime = desde
      }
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
    } else if (cargada.current !== pista?.id) {
      // Recuperada de la ultima vez (o puesta en la cola sin sonar): se carga
      // y sigue por donde iba
      void tocar(cola, puesto, reanudarEn.current)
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
    if (pista && cargada.current !== pista.id) {
      // Aun sin cargar: se apunta para cuando suene
      reanudarEn.current = segundos
      setPosicion(segundos)
    } else if (audio.current) {
      audio.current.currentTime = segundos
    }
  }

  function encolar(track: Track, donde: 'siguiente' | 'final') {
    if (pista?.id === track.id) return
    let nuevaLista = lista
    let indice = lista.findIndex((t) => t.id === track.id)
    if (indice < 0) {
      nuevaLista = [...lista, track]
      indice = nuevaLista.length - 1
    }
    // Si ya estaba en la cola, se mueve
    const nuevoOrden = orden.filter((i) => i !== indice)
    const enCurso = puesto !== null ? nuevoOrden.indexOf(orden[puesto]) : null
    if (donde === 'siguiente') nuevoOrden.splice(enCurso === null ? 0 : enCurso + 1, 0, indice)
    else nuevoOrden.push(indice)
    setLista(nuevaLista)
    setOrden(nuevoOrden)
    // Con la cola vacia, la puesta queda lista para darle a play
    setPuesto(enCurso ?? 0)
    if (!origen) setOrigen('Cola')
  }

  function quitar(cual: number) {
    if (cual === puesto || cual < 0 || cual >= orden.length) return
    const enLista = orden[cual]
    setLista(lista.filter((_, i) => i !== enLista))
    setOrden(orden.filter((_, k) => k !== cual).map((i) => (i > enLista ? i - 1 : i)))
    if (puesto !== null && cual < puesto) setPuesto(puesto - 1)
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
    cargada.current = null
    reanudarEn.current = 0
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

  /** Los botones de la pantalla de bloqueo y del teclado mandan en la musica.
   *  El reproductor de podcasts los toma mientras suena y los devuelve aqui. */
  function ponerMandos() {
    if (!('mediaSession' in navigator)) return
    const sesion = navigator.mediaSession
    const manejadores: Array<[MediaSessionAction, MediaSessionActionHandler | null]> = [
      ['play', () => void audio.current?.play()],
      ['pause', () => audio.current?.pause()],
      ['nexttrack', () => acciones.current.siguiente()],
      ['previoustrack', () => acciones.current.anterior()],
      ['seekbackward', null],
      ['seekforward', null],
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
  }

  useEffect(() => {
    ponerMandos()
    return () => {
      if (!('mediaSession' in navigator)) return
      for (const accion of ['play', 'pause', 'nexttrack', 'previoustrack', 'seekto'] as MediaSessionAction[]) {
        try {
          navigator.mediaSession.setActionHandler(accion, null)
        } catch {
          // idem
        }
      }
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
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

  // --- Seguir donde se dejo -------------------------------------------------

  const estado = useRef({ lista, orden, puesto, origen, aleatorio, pista })
  estado.current = { lista, orden, puesto, origen, aleatorio, pista }

  function guardar() {
    const e = estado.current
    if (!restaurado.current || e.lista.length > MAX_COLA_GUARDADA) return
    const segundo =
      e.pista && cargada.current === e.pista.id ? (audio.current?.currentTime ?? 0) : reanudarEn.current
    void playerApi
      .savePlayerState({
        track_ids: e.lista.map((t) => t.id),
        orden: e.orden,
        puesto: e.puesto,
        posicion: Math.max(0, segundo || 0),
        origen: e.origen,
        aleatorio: e.aleatorio,
      })
      .catch(() => undefined)
  }

  // Al entrar, la cola de la ultima vez, en pausa y en el segundo en que iba
  useEffect(() => {
    let vivo = true
    playerApi
      .getPlayerState()
      .then((guardado) => {
        // Si mientras tanto ya se ha puesto algo a sonar, manda eso
        if (!vivo || !guardado || estado.current.lista.length) return
        setLista(guardado.tracks)
        setOrden(guardado.orden)
        setPuesto(guardado.puesto)
        setOrigen(guardado.origen)
        setAleatorio(guardado.aleatorio)
        setPosicion(guardado.posicion)
        reanudarEn.current = guardado.posicion
        const enCurso = guardado.puesto !== null ? guardado.tracks[guardado.orden[guardado.puesto]] : null
        setDuracion(enCurso?.duration_seconds ?? 0)
      })
      .catch(() => undefined)
      .finally(() => {
        if (vivo) restaurado.current = true
      })
    return () => {
      vivo = false
    }
  }, [])

  // Cada cambio de cola se guarda (un momento despues, para juntar varios)
  useEffect(() => {
    const espera = window.setTimeout(guardar, 800)
    return () => window.clearTimeout(espera)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [lista, orden, puesto, origen, aleatorio])

  // Y mientras suena, por donde va
  useEffect(() => {
    if (!sonando) return
    const reloj = window.setInterval(guardar, GUARDAR_CADA_MS)
    return () => window.clearInterval(reloj)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [sonando])

  // Al cerrar la pestaña o mandarla al fondo
  useEffect(() => {
    const alOcultar = () => {
      if (document.visibilityState === 'hidden') guardar()
    }
    document.addEventListener('visibilitychange', alOcultar)
    return () => document.removeEventListener('visibilitychange', alOcultar)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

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
    encolar,
    quitar,
    cerrar,
    ponerMandos,
    suena: (trackId) => sonando && pista?.id === trackId,
  }

  return (
    <Contexto.Provider value={valor}>
      {children}
      <audio
        ref={audio}
        preload="auto"
        onPlay={() => setSonando(true)}
        onPause={() => {
          setSonando(false)
          guardar()
        }}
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
