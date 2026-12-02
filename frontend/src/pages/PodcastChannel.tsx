import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'

import * as podcastsApi from '../api/podcasts'
import { Alert } from '../components/Alert'
import { Loading } from '../components/Loading'
import { PodcastEpisodeRow } from '../components/PodcastEpisodeRow'
import { NOVEDADES_VISTAS, usePodcast } from '../lib/podcasts'
import type { PodcastChannelDetail, PodcastEpisode } from '../types/api'

/** Un canal: sus episodios, del mas nuevo al mas viejo, y buscar mas. */
export function PodcastChannelPage() {
  const id = Number(useParams().channelId)
  const navigate = useNavigate()
  const { cambios } = usePodcast()
  const [canal, setCanal] = useState<PodcastChannelDetail | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [aviso, setAviso] = useState<string | null>(null)
  const [buscando, setBuscando] = useState<'mas' | 'nuevos' | null>(null)
  const [noHayMas, setNoHayMas] = useState(false)
  // Los "Nuevo" se ven la primera vez; al entrar ya cuentan como vistos
  const nuevosAlEntrar = useRef<Set<number> | null>(null)

  const cargar = useCallback(async () => {
    try {
      const detalle = await podcastsApi.getChannel(id)
      if (nuevosAlEntrar.current === null) {
        nuevosAlEntrar.current = new Set(detalle.episodes.filter((e) => e.is_new).map((e) => e.id))
        if (nuevosAlEntrar.current.size > 0) {
          void podcastsApi
            .markNewsSeen(id)
            .then(() => window.dispatchEvent(new Event(NOVEDADES_VISTAS)))
            .catch(() => undefined)
        }
      }
      setCanal(detalle)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'No se pudo cargar el canal.')
    }
  }, [id])

  useEffect(() => {
    nuevosAlEntrar.current = null
    setCanal(null)
    setNoHayMas(false)
  }, [id])

  useEffect(() => {
    void cargar()
  }, [cargar, cambios])

  const bajando = canal?.episodes.some((e) => e.status === 'pending' || e.status === 'downloading') ?? false
  const cargarRef = useRef(cargar)
  cargarRef.current = cargar
  useEffect(() => {
    if (!bajando) return
    const timer = window.setInterval(() => void cargarRef.current(), 4000)
    return () => window.clearInterval(timer)
  }, [bajando])

  async function buscarMas() {
    setBuscando('mas')
    setError(null)
    setAviso(null)
    try {
      const { added, channel } = await podcastsApi.moreEpisodes(id)
      setCanal(channel)
      if (added === 0) setNoHayMas(true)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'No se pudo buscar más.')
    } finally {
      setBuscando(null)
    }
  }

  async function buscarNuevos() {
    if (!canal) return
    setBuscando('nuevos')
    setError(null)
    try {
      const antes = canal.episodes.length
      const detalle = await podcastsApi.refreshChannel(id)
      setCanal(detalle)
      const salidos = detalle.episodes.length - antes
      setAviso(salidos > 0 ? `Han salido ${salidos}.` : 'No ha salido nada nuevo.')
      window.dispatchEvent(new Event(NOVEDADES_VISTAS))
    } catch (err) {
      setError(err instanceof Error ? err.message : 'No se pudo mirar el canal.')
    } finally {
      setBuscando(null)
    }
  }

  async function bajarSolos(valor: boolean) {
    try {
      setCanal(await podcastsApi.setAutoDownload(id, valor))
    } catch (err) {
      setError(err instanceof Error ? err.message : 'No se pudo cambiar.')
    }
  }

  async function dejar() {
    if (!canal) return
    if (!window.confirm(`¿Dejar de seguir a ${canal.title}? Se borran sus episodios descargados y por dónde ibas.`)) return
    try {
      await podcastsApi.deleteChannel(id)
      window.dispatchEvent(new Event(NOVEDADES_VISTAS))
      navigate('/podcasts')
    } catch (err) {
      setError(err instanceof Error ? err.message : 'No se pudo borrar.')
    }
  }

  function cambiado(ep: PodcastEpisode) {
    setCanal((c) => (c ? { ...c, episodes: c.episodes.map((e) => (e.id === ep.id ? ep : e)) } : c))
  }

  if (!canal) {
    return error ? (
      <div className="stack">
        <Alert kind="error">{error}</Alert>
        <Link to="/podcasts">Volver a Podcasts</Link>
      </div>
    ) : (
      <Loading />
    )
  }

  const sinBajar = canal.episodes.filter((e) => e.status === 'none').length

  return (
    <div className="stack">
      <Link to="/podcasts" className="muted">
        ← Podcasts
      </Link>
      <div className="podcast-cabecera">
        {canal.avatar_url && (
          <img className="podcast-canal__foto podcast-canal__foto--grande" src={canal.avatar_url} alt="" referrerPolicy="no-referrer" />
        )}
        <div className="podcast-canal__texto">
          <h1>{canal.title}</h1>
          <span className="muted">
            {canal.episodes.length} episodios en la lista
            {sinBajar > 0 ? ` · ${sinBajar} sin descargar` : ''} ·{' '}
            <a href={canal.url} target="_blank" rel="noreferrer">
              Ver en YouTube
            </a>
          </span>
        </div>
      </div>

      <div className="card podcast-opciones">
        <label className="podcast-opciones__solos">
          <input type="checkbox" checked={canal.auto_download} onChange={(e) => void bajarSolos(e.target.checked)} />
          <span>Descargar solos los episodios nuevos (si no, solo aviso)</span>
        </label>
        <button type="button" className="btn btn--ghost" disabled={buscando !== null} onClick={() => void buscarNuevos()}>
          {buscando === 'nuevos' ? 'Mirando…' : 'Mirar si hay nuevos'}
        </button>
        <button type="button" className="btn btn--ghost btn--danger" onClick={() => void dejar()}>
          Dejar de seguir
        </button>
      </div>

      {error && <Alert kind="error">{error}</Alert>}
      {aviso && <Alert kind="info">{aviso}</Alert>}

      <ul className="episodios">
        {canal.episodes.map((ep) => (
          <PodcastEpisodeRow
            key={ep.id}
            episodio={{ ...ep, is_new: ep.is_new || (nuevosAlEntrar.current?.has(ep.id) ?? false) }}
            onChange={cambiado}
          />
        ))}
      </ul>

      <div className="podcast-mas">
        {noHayMas ? (
          <span className="muted">No hay más episodios en el canal.</span>
        ) : (
          <button type="button" className="btn btn--ghost" disabled={buscando !== null} onClick={() => void buscarMas()}>
            {buscando === 'mas' ? 'Buscando…' : 'Buscar más episodios'}
          </button>
        )}
        <span className="muted">Los que salgan se listan sin descargar: baja los que quieras.</span>
      </div>
    </div>
  )
}
