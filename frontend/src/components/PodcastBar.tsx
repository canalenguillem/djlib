import { Link } from 'react-router-dom'

import { VELOCIDADES, reloj, usePodcast } from '../lib/podcasts'
import { CloseIcon, PauseIcon, PlayIcon } from './icons'

/** La barra del podcast que suena, abajo en todas las paginas. Como la de la
 *  musica, pero con saltos de segundos y velocidad en vez de cola. */
export function PodcastBar() {
  const p = usePodcast()
  const ep = p.episodio
  if (!ep) return null

  return (
    <div className="playerbar" role="region" aria-label="Reproductor de podcasts">
      {ep.thumbnail_url ? (
        <img className="playerbar__cover playerbar__cover--ancha" src={ep.thumbnail_url} alt="" />
      ) : (
        <span className="playerbar__cover playerbar__cover--empty" aria-hidden="true" />
      )}
      <div className="playerbar__info">
        <strong title={ep.title}>{ep.title}</strong>
        <span className="muted">
          <Link className="playerbar__origen" to={`/podcasts/${ep.channel_id}`}>
            {ep.channel_title}
          </Link>
        </span>
      </div>
      <div className="playerbar__controles">
        <button type="button" className="playerbar__btn playerbar__btn--texto" aria-label="Atrás 15 segundos" onClick={() => p.saltar(-15)}>
          −15
        </button>
        <button
          type="button"
          className="playerbar__btn playerbar__btn--play"
          aria-label={p.sonando ? 'Pausar' : 'Reproducir'}
          onClick={p.alternar}
        >
          {p.sonando ? <PauseIcon /> : <PlayIcon />}
        </button>
        <button type="button" className="playerbar__btn playerbar__btn--texto" aria-label="Adelante 30 segundos" onClick={() => p.saltar(30)}>
          +30
        </button>
      </div>
      <div className="playerbar__tiempo">
        <span className="muted">{p.cargando ? 'cargando...' : reloj(p.posicion)}</span>
        <input
          type="range"
          min={0}
          max={p.duracion || 0}
          step={1}
          value={Math.min(p.posicion, p.duracion || p.posicion)}
          aria-label="Posición"
          onChange={(e) => p.buscar(Number(e.target.value))}
        />
        <span className="muted">{reloj(p.duracion)}</span>
      </div>
      {p.error && <span className="playerbar__error">{p.error}</span>}
      <select
        className="playerbar__velocidad"
        aria-label="Velocidad"
        value={p.velocidad}
        onChange={(e) => p.cambiarVelocidad(Number(e.target.value))}
      >
        {VELOCIDADES.map((v) => (
          <option key={v} value={v}>
            {v}×
          </option>
        ))}
      </select>
      <button type="button" className="playerbar__btn" aria-label="Cerrar el reproductor" onClick={p.cerrar}>
        <CloseIcon />
      </button>
    </div>
  )
}
