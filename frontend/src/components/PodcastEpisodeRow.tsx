import { useState } from 'react'

import * as podcastsApi from '../api/podcasts'
import { reloj, usePodcast } from '../lib/podcasts'
import type { PodcastEpisode } from '../types/api'

function fecha(valor: string | null): string {
  if (!valor) return ''
  return new Date(`${valor}Z`).toLocaleDateString('es-ES', { day: 'numeric', month: 'short', year: 'numeric' })
}

function quedan(segundos: number): string {
  const minutos = Math.max(1, Math.round(segundos / 60))
  if (minutos < 60) return `quedan ${minutos} min`
  return `quedan ${Math.floor(minutos / 60)} h ${minutos % 60} min`
}

/** Un episodio: se baja, se oye desde donde se dejo y se marca como escuchado. */
export function PodcastEpisodeRow({
  episodio,
  conCanal = false,
  onChange,
}: {
  episodio: PodcastEpisode
  /** En las novedades se mezclan canales: se dice de cual es. */
  conCanal?: boolean
  onChange: (episodio: PodcastEpisode) => void
}) {
  const p = usePodcast()
  const [ocupado, setOcupado] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const puesto = p.episodio?.id === episodio.id
  // El que esta puesto se mueve solo: su posicion la sabe el reproductor
  const ep = puesto && p.episodio ? { ...episodio, ...p.episodio, status: episodio.status } : episodio
  const posicion = puesto ? p.posicion : ep.position_seconds
  const dura = (puesto && p.duracion) || ep.duration_seconds || 0
  const aMedias = !ep.listened && posicion > 5

  async function hacer(accion: () => Promise<PodcastEpisode>) {
    setOcupado(true)
    setError(null)
    try {
      onChange(await accion())
    } catch (err) {
      setError(err instanceof Error ? err.message : 'No se pudo hacer.')
    } finally {
      setOcupado(false)
    }
  }

  const clases = ['episodio']
  if (ep.listened) clases.push('episodio--escuchado')
  if (puesto) clases.push('episodio--puesto')

  return (
    <li className={clases.join(' ')}>
      {ep.thumbnail_url ? (
        <img className="episodio__imagen" src={ep.thumbnail_url} alt="" loading="lazy" />
      ) : (
        <span className="episodio__imagen" aria-hidden="true" />
      )}
      <div className="episodio__texto">
        <strong>{ep.title}</strong>
        <span className="muted episodio__datos">
          {conCanal && <span>{ep.channel_title}</span>}
          {ep.published_at && <span>{fecha(ep.published_at)}</span>}
          {ep.duration_seconds !== null && <span>{reloj(ep.duration_seconds)}</span>}
          {ep.is_new && <span className="badge badge--busy">Nuevo</span>}
          {ep.listened && <span className="badge badge--ok">Escuchado</span>}
          {ep.status === 'pending' && <span className="badge">En cola</span>}
          {ep.status === 'downloading' && <span className="badge badge--busy">Descargando…</span>}
          {ep.status === 'none' && <span className="badge badge--off">Sin descargar</span>}
        </span>
        {aMedias && dura > 0 && (
          <span className="episodio__avance">
            <progress max={dura} value={Math.min(posicion, dura)} />
            <span className="muted">
              vas por {reloj(posicion)} · {quedan(dura - posicion)}
            </span>
          </span>
        )}
        {ep.status === 'error' && <span className="episodio__error">{ep.error_message ?? 'La descarga ha fallado.'}</span>}
        {error && <span className="episodio__error">{error}</span>}
      </div>
      <div className="episodio__acciones">
        {ep.status === 'ready' && (
          <button type="button" className="btn btn--primary" onClick={() => p.poner(ep)}>
            {puesto && p.sonando ? 'Pausar' : aMedias ? 'Seguir' : ep.listened ? 'Oír otra vez' : 'Escuchar'}
          </button>
        )}
        {(ep.status === 'none' || ep.status === 'error') && (
          <button
            type="button"
            className="btn btn--primary"
            disabled={ocupado}
            onClick={() => void hacer(() => podcastsApi.downloadEpisode(ep.id))}
          >
            {ep.status === 'error' ? 'Reintentar' : 'Descargar'}
          </button>
        )}
        <button
          type="button"
          className="btn btn--ghost"
          disabled={ocupado}
          onClick={() => void hacer(() => podcastsApi.setListened(ep.id, !ep.listened))}
        >
          {ep.listened ? 'Marcar sin escuchar' : 'Marcar escuchado'}
        </button>
        {(ep.status === 'ready' || ep.status === 'pending') && !puesto && (
          <button
            type="button"
            className="btn btn--ghost"
            disabled={ocupado}
            title="Borra el mp3 del servidor; el episodio sigue en la lista"
            onClick={() => void hacer(() => podcastsApi.removeDownload(ep.id))}
          >
            Quitar descarga
          </button>
        )}
      </div>
    </li>
  )
}
