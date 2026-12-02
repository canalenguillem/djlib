import { createContext, useContext, useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'

import * as podcastsApi from '../api/podcasts'
import type { PodcastEpisode } from '../types/api'
import { useReproductor } from './reproductor'

/** "1:02:07" o "12:07": los podcasts pasan de la hora. */
export function reloj(segundos: number | null | undefined): string {
  if (segundos === null || segundos === undefined || !Number.isFinite(segundos) || segundos < 0) return '0:00'
  const h = Math.floor(segundos / 3600)
  const m = Math.floor((segundos % 3600) / 60)
  const s = String(Math.floor(segundos % 60)).padStart(2, '0')
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${s}` : `${m}:${s}`
}

/** Se lanza cuando alguna novedad deja de serlo (se ha visto u oido), para
 *  que el contador del menu baje sin esperar. */
export const NOVEDADES_VISTAS = 'djlib:podcast-novedades'

export const VELOCIDADES = [1, 1.25, 1.5, 1.75, 2]
const VELOCIDAD_KEY = 'djlib.podcast.velocidad'
// Cada cuanto se guarda por donde va mientras suena
const GUARDAR_MS = 10_000
// Con menos que esto por oir, la proxima vez empieza desde el principio
const CASI_FINAL = 60

export interface Podcast {
  /** El episodio puesto (suene o este en pausa); null si no hay. */
  episodio: PodcastEpisode | null
  sonando: boolean
  cargando: boolean
  posicion: number
  duracion: number
  velocidad: number
  error: string | null
  /** Pone el episodio donde se dejo; si ya es el que esta, pausa o sigue. */
  poner: (episodio: PodcastEpisode) => void
  alternar: () => void
  buscar: (segundos: number) => void
  /** Adelante o atras unos segundos. */
  saltar: (segundos: number) => void
  cambiarVelocidad: (velocidad: number) => void
  cerrar: () => void
  /** Sube cada vez que se guarda algo en el servidor: las listas se recargan. */
  cambios: number
}

const Contexto = createContext<Podcast | null>(null)

export function usePodcast(): Podcast {
  const valor = useContext(Contexto)
  if (!valor) throw new Error('usePodcast fuera de PodcastProvider')
  return valor
}

/** El reproductor de podcasts. Va aparte del de la musica: no tiene cola, pero
 *  recuerda por donde va cada episodio y lo guarda en el servidor, asi que se
 *  sigue en el mismo punto desde la web o desde el movil. */
export function PodcastProvider({ children }: { children: ReactNode }) {
  const musica = useReproductor()
  const audio = useRef<HTMLAudioElement>(null)
  const [episodio, setEpisodio] = useState<PodcastEpisode | null>(null)
  const [sonando, setSonando] = useState(false)
  const [cargando, setCargando] = useState(false)
  const [posicion, setPosicion] = useState(0)
  const [duracion, setDuracion] = useState(0)
  const [error, setError] = useState<string | null>(null)
  const [cambios, setCambios] = useState(0)
  const [velocidad, setVelocidad] = useState(() => {
    try {
      const guardada = Number(localStorage.getItem(VELOCIDAD_KEY))
      return VELOCIDADES.includes(guardada) ? guardada : 1
    } catch {
      return 1
    }
  })
  // Donde hay que colocarse en cuanto cargue el audio
  const empezarEn = useRef(0)
  // El pase del audio caduca: si falla, se pide otro una vez
  const reintentado = useRef(false)
  const actual = useRef<PodcastEpisode | null>(null)
  actual.current = episodio

  function guardar() {
    const ep = actual.current
    const elemento = audio.current
    if (!ep || !elemento || !elemento.currentSrc || elemento.readyState === 0) return
    const dura = Number.isFinite(elemento.duration) ? elemento.duration : null
    podcastsApi
      .saveProgress(ep.id, elemento.currentTime, dura)
      .then((guardado) => {
        if (ep.is_new) window.dispatchEvent(new Event(NOVEDADES_VISTAS))
        if (actual.current?.id === guardado.id) setEpisodio(guardado)
        setCambios((n) => n + 1)
      })
      .catch(() => undefined)
  }

  async function cargar(ep: PodcastEpisode, desde: number) {
    const elemento = audio.current
    if (!elemento) return
    setCargando(true)
    setError(null)
    try {
      empezarEn.current = desde
      elemento.src = await podcastsApi.getAudioUrl(ep.id)
      elemento.load()
      await elemento.play()
    } catch (err) {
      // AbortError: se ha puesto otro episodio mientras cargaba
      if (!(err instanceof DOMException && err.name === 'AbortError')) {
        setError(err instanceof Error ? err.message : 'No se pudo reproducir.')
      }
    } finally {
      setCargando(false)
    }
  }

  function callarMusica() {
    if (musica.sonando) musica.alternar()
  }

  function poner(ep: PodcastEpisode) {
    if (actual.current?.id === ep.id) {
      alternar()
      return
    }
    guardar()
    callarMusica()
    reintentado.current = false
    setEpisodio(ep)
    setPosicion(ep.position_seconds)
    setDuracion(ep.duration_seconds ?? 0)
    const casiAlFinal = ep.duration_seconds !== null && ep.position_seconds > ep.duration_seconds - CASI_FINAL
    void cargar(ep, ep.listened || casiAlFinal ? 0 : ep.position_seconds)
  }

  function alternar() {
    const elemento = audio.current
    if (!elemento || !actual.current) return
    if (elemento.paused) {
      callarMusica()
      void elemento.play().catch(() => undefined)
    } else {
      elemento.pause()
    }
  }

  function buscar(segundos: number) {
    const elemento = audio.current
    if (!elemento) return
    const tope = Number.isFinite(elemento.duration) ? elemento.duration : segundos
    elemento.currentTime = Math.max(0, Math.min(segundos, tope))
    setPosicion(elemento.currentTime)
  }

  function saltar(segundos: number) {
    if (audio.current) buscar(audio.current.currentTime + segundos)
  }

  function cambiarVelocidad(nueva: number) {
    setVelocidad(nueva)
    if (audio.current) audio.current.playbackRate = nueva
    try {
      localStorage.setItem(VELOCIDAD_KEY, String(nueva))
    } catch {
      // Sin almacenamiento: vale para esta vez
    }
  }

  function cerrar() {
    guardar()
    const elemento = audio.current
    if (elemento) {
      elemento.pause()
      elemento.removeAttribute('src')
      elemento.load()
    }
    setEpisodio(null)
    setSonando(false)
    setError(null)
    musica.ponerMandos()
  }

  // Si empieza a sonar la musica, el podcast se calla
  useEffect(() => {
    if (musica.sonando) audio.current?.pause()
  }, [musica.sonando])

  // Mientras suena, se va guardando por donde va
  const guardarRef = useRef(guardar)
  guardarRef.current = guardar
  useEffect(() => {
    if (!sonando) return
    const timer = window.setInterval(() => guardarRef.current(), GUARDAR_MS)
    return () => window.clearInterval(timer)
  }, [sonando])

  // Y al cerrar la pestaña o cambiar de app en el movil
  useEffect(() => {
    function alSalir() {
      const ep = actual.current
      const elemento = audio.current
      if (ep && elemento && elemento.readyState > 0) podcastsApi.saveProgressAlSalir(ep.id, elemento.currentTime)
    }
    window.addEventListener('pagehide', alSalir)
    return () => window.removeEventListener('pagehide', alSalir)
  }, [])

  // Los botones del sistema, mientras haya un podcast puesto
  const mandos = useRef({ alternar, saltar, buscar })
  mandos.current = { alternar, saltar, buscar }
  const episodioId = episodio?.id
  useEffect(() => {
    if (!('mediaSession' in navigator) || !episodio) return
    const sesion = navigator.mediaSession
    sesion.metadata = new MediaMetadata({
      title: episodio.title,
      artist: episodio.channel_title,
      album: 'Podcasts',
      artwork: episodio.thumbnail_url ? [{ src: episodio.thumbnail_url, sizes: '320x180', type: 'image/jpeg' }] : [],
    })
    const manejadores: Array<[MediaSessionAction, MediaSessionActionHandler | null]> = [
      ['play', () => mandos.current.alternar()],
      ['pause', () => mandos.current.alternar()],
      ['seekbackward', () => mandos.current.saltar(-15)],
      ['seekforward', () => mandos.current.saltar(30)],
      ['previoustrack', () => mandos.current.saltar(-15)],
      ['nexttrack', () => mandos.current.saltar(30)],
      ['seekto', (d) => d.seekTime !== undefined && mandos.current.buscar(d.seekTime)],
    ]
    for (const [accion, manejador] of manejadores) {
      try {
        sesion.setActionHandler(accion, manejador)
      } catch {
        // Algun navegador no conoce alguna accion
      }
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [episodioId])

  const valor: Podcast = {
    episodio,
    sonando,
    cargando,
    posicion,
    duracion,
    velocidad,
    error,
    poner,
    alternar,
    buscar,
    saltar,
    cambiarVelocidad,
    cerrar,
    cambios,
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
        onEnded={() => {
          setSonando(false)
          guardar()
        }}
        onLoadedMetadata={(e) => {
          const elemento = e.currentTarget
          setDuracion(elemento.duration)
          if (empezarEn.current > 0) elemento.currentTime = empezarEn.current
          elemento.playbackRate = velocidad
        }}
        onTimeUpdate={(e) => setPosicion(e.currentTarget.currentTime)}
        onError={() => {
          const ep = actual.current
          if (!ep || !audio.current?.currentSrc) return
          if (reintentado.current) {
            setError('No se puede reproducir el episodio.')
            return
          }
          // Lo normal es que haya caducado el pase: se pide otro y se sigue
          reintentado.current = true
          void cargar(ep, posicion)
        }}
      />
    </Contexto.Provider>
  )
}

const MIRAR_MS = 60_000
const AVISADOS_KEY = 'djlib.podcast.avisados'

/** Cuantos episodios nuevos hay sin ver, para el menu. Si el navegador tiene
 *  permiso, ademas salta una notificacion por cada uno (una sola vez). */
export function useNovedadesPodcasts(activo: boolean): number {
  const [cuenta, setCuenta] = useState(0)
  useEffect(() => {
    if (!activo) return
    let vivo = true
    async function mirar() {
      try {
        const novedades = await podcastsApi.getNews()
        if (!vivo) return
        setCuenta(novedades.count)
        avisar(novedades.episodes)
      } catch {
        // Es un extra: se vuelve a mirar luego
      }
    }
    void mirar()
    const timer = window.setInterval(() => void mirar(), MIRAR_MS)
    const alCambiar = () => void mirar()
    window.addEventListener(NOVEDADES_VISTAS, alCambiar)
    return () => {
      vivo = false
      window.clearInterval(timer)
      window.removeEventListener(NOVEDADES_VISTAS, alCambiar)
    }
  }, [activo])
  return cuenta
}

function avisar(episodios: PodcastEpisode[]) {
  if (!('Notification' in window) || Notification.permission !== 'granted') return
  let avisados: number[] = []
  try {
    avisados = JSON.parse(localStorage.getItem(AVISADOS_KEY) ?? '[]') as number[]
  } catch {
    // Sin almacenamiento se avisaria en cada vuelta: mejor no avisar
    return
  }
  const nuevos = episodios.filter((e) => !avisados.includes(e.id))
  if (nuevos.length === 0) return
  for (const ep of nuevos.slice(0, 3)) {
    try {
      new Notification(`Nuevo episodio de ${ep.channel_title}`, {
        body: ep.title,
        icon: ep.thumbnail_url ?? undefined,
        tag: `podcast-${ep.id}`,
      })
    } catch {
      // En el movil las notificaciones solo salen desde un service worker
    }
  }
  try {
    localStorage.setItem(AVISADOS_KEY, JSON.stringify([...avisados, ...nuevos.map((e) => e.id)].slice(-200)))
  } catch {
    // idem
  }
}
