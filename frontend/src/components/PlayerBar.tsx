import { Link, useLocation } from 'react-router-dom'

import { formatClock } from '../lib/audioEngine'
import { useReproductor } from '../lib/reproductor'
import { CloseIcon, NextIcon, PauseIcon, PlayIcon, PrevIcon } from './icons'

/** La barra del reproductor, abajo en todas las paginas mientras haya algo
 *  sonando o en pausa. En Escuchar no sale: alli estan los controles grandes. */
export function PlayerBar() {
  const r = useReproductor()
  const { pathname } = useLocation()
  if (!r.pista || pathname.startsWith('/listen')) return null

  const quedan = r.puesto !== null ? r.cola.length - r.puesto - 1 : 0

  return (
    <div className="playerbar" role="region" aria-label="Reproductor">
      {r.pista.thumbnail_url ? (
        <img className="playerbar__cover" src={r.pista.thumbnail_url} alt="" />
      ) : (
        <span className="playerbar__cover playerbar__cover--empty" aria-hidden="true" />
      )}
      <div className="playerbar__info">
        <strong>{r.pista.title}</strong>
        <span className="muted">
          {r.pista.artist_text ?? 'Artista desconocido'}
          {r.origen && (
            <>
              {' · '}
              <Link to="/listen" title="Ver la cola en Escuchar">
                {r.origen}
                {quedan > 0 ? ` (${quedan} más)` : ''}
              </Link>
            </>
          )}
        </span>
      </div>
      <div className="playerbar__controles">
        <button type="button" className="playerbar__btn" aria-label="Anterior" onClick={r.anterior}>
          <PrevIcon />
        </button>
        <button
          type="button"
          className="playerbar__btn playerbar__btn--play"
          aria-label={r.sonando ? 'Pausar' : 'Reproducir'}
          onClick={r.alternar}
        >
          {r.sonando ? <PauseIcon /> : <PlayIcon />}
        </button>
        <button
          type="button"
          className="playerbar__btn"
          aria-label="Siguiente"
          disabled={quedan === 0}
          onClick={r.siguiente}
        >
          <NextIcon />
        </button>
      </div>
      <div className="playerbar__tiempo">
        <span className="muted">{r.cargando ? 'cargando...' : formatClock(r.posicion)}</span>
        <input
          type="range"
          min={0}
          max={r.duracion || 0}
          step={0.5}
          value={r.posicion}
          aria-label="Posición"
          onChange={(e) => r.buscar(Number(e.target.value))}
        />
        <span className="muted">{formatClock(r.duracion)}</span>
      </div>
      {r.error && <span className="playerbar__error">{r.error}</span>}
      <button type="button" className="playerbar__btn" aria-label="Cerrar el reproductor" onClick={r.cerrar}>
        <CloseIcon />
      </button>
    </div>
  )
}
