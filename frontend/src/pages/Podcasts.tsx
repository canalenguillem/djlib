import { useCallback, useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { Link, useNavigate } from 'react-router-dom'

import * as podcastsApi from '../api/podcasts'
import { Alert } from '../components/Alert'
import { PodcastEpisodeRow } from '../components/PodcastEpisodeRow'
import { NOVEDADES_VISTAS, usePodcast } from '../lib/podcasts'
import type { PodcastChannel, PodcastEpisode } from '../types/api'

const puedeAvisar = typeof window !== 'undefined' && 'Notification' in window

/** Los canales de YouTube que se siguen como podcasts, y lo que ha salido
 *  nuevo desde la ultima vez. */
export function PodcastsPage() {
  const navigate = useNavigate()
  const { cambios } = usePodcast()
  const [canales, setCanales] = useState<PodcastChannel[] | null>(null)
  const [novedades, setNovedades] = useState<PodcastEpisode[]>([])
  const [url, setUrl] = useState('')
  const [anadiendo, setAnadiendo] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [permiso, setPermiso] = useState(puedeAvisar ? Notification.permission : 'denied')

  const cargar = useCallback(async () => {
    try {
      const [lista, nuevas] = await Promise.all([podcastsApi.listChannels(), podcastsApi.getNews()])
      setCanales(lista)
      setNovedades(nuevas.episodes)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'No se pudieron cargar los podcasts.')
    }
  }, [])

  useEffect(() => {
    void cargar()
  }, [cargar, cambios])

  // Mientras haya novedades bajando, se va mirando
  const bajando = novedades.some((e) => e.status === 'pending' || e.status === 'downloading')
  const cargarRef = useRef(cargar)
  cargarRef.current = cargar
  useEffect(() => {
    const timer = window.setInterval(() => void cargarRef.current(), bajando ? 5000 : 60_000)
    return () => window.clearInterval(timer)
  }, [bajando])

  async function anadir(e: FormEvent) {
    e.preventDefault()
    setAnadiendo(true)
    setError(null)
    try {
      const canal = await podcastsApi.addChannel(url.trim())
      navigate(`/podcasts/${canal.id}`)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'No se pudo añadir el canal.')
      setAnadiendo(false)
    }
  }

  async function vistas() {
    await podcastsApi.markNewsSeen().catch(() => undefined)
    window.dispatchEvent(new Event(NOVEDADES_VISTAS))
    void cargar()
  }

  function cambiado(ep: PodcastEpisode) {
    setNovedades((lista) => lista.map((e) => (e.id === ep.id ? ep : e)).filter((e) => e.is_new))
    window.dispatchEvent(new Event(NOVEDADES_VISTAS))
  }

  return (
    <div className="stack">
      <div>
        <h1>Podcasts</h1>
        <p className="muted">
          Sigue un canal de YouTube y escúchalo como un podcast: se baja solo el audio, en mp3, y se recuerda por
          dónde vas en cada episodio, aquí y en la app del móvil.
        </p>
      </div>
      {error && <Alert kind="error">{error}</Alert>}

      <form className="card podcasts__alta" onSubmit={anadir}>
        <label className="field">
          <span>Canal de YouTube</span>
          <input
            value={url}
            onChange={(e) => setUrl(e.target.value)}
            placeholder="https://www.youtube.com/@nombre"
            autoComplete="off"
            spellCheck={false}
          />
        </label>
        <button type="submit" className="btn btn--primary" disabled={anadiendo || url.trim().length < 2}>
          {anadiendo ? 'Buscando el canal…' : 'Añadir canal'}
        </button>
        <p className="muted podcasts__nota">Al añadirlo se bajan sus 5 episodios más nuevos. Los demás, los que tú pidas.</p>
      </form>

      {puedeAvisar && permiso === 'default' && (
        <div className="card podcasts__avisos">
          <span>¿Te aviso en este navegador cuando salga un episodio nuevo?</span>
          <button
            type="button"
            className="btn btn--ghost"
            onClick={() => void Notification.requestPermission().then(setPermiso)}
          >
            Activar avisos
          </button>
        </div>
      )}

      {novedades.length > 0 && (
        <section className="card stack">
          <div className="podcasts__cabecera">
            <h2>Episodios nuevos</h2>
            <button type="button" className="btn btn--ghost" onClick={() => void vistas()}>
              Marcar como vistos
            </button>
          </div>
          <ul className="episodios">
            {novedades.map((ep) => (
              <PodcastEpisodeRow key={ep.id} episodio={ep} conCanal onChange={cambiado} />
            ))}
          </ul>
        </section>
      )}

      {canales !== null && canales.length === 0 && (
        <p className="muted">Todavía no sigues ningún canal. Pega arriba la dirección de uno.</p>
      )}
      {canales !== null && canales.length > 0 && (
        <ul className="podcasts__canales">
          {canales.map((c) => (
            <li key={c.id}>
              <Link className="card podcast-canal" to={`/podcasts/${c.id}`}>
                {c.avatar_url ? (
                  <img className="podcast-canal__foto" src={c.avatar_url} alt="" referrerPolicy="no-referrer" />
                ) : (
                  <span className="podcast-canal__foto" aria-hidden="true" />
                )}
                <span className="podcast-canal__texto">
                  <strong>{c.title}</strong>
                  <span className="muted">
                    {c.unheard_count > 0 ? `${c.unheard_count} sin escuchar` : 'Al día'} · {c.episodes_count} episodios
                  </span>
                </span>
                {c.new_count > 0 && <span className="nav__count">{c.new_count}</span>}
              </Link>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}
