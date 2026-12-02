import { useState } from 'react'
import { useLocation } from 'react-router-dom'

import { formatClock } from '../lib/audioEngine'
import { usePodcast } from '../lib/podcasts'
import { useReproductor } from '../lib/reproductor'
import { CloseIcon, NextIcon, PauseIcon, PlayIcon, PrevIcon } from './icons'

/** La barra del reproductor, abajo en todas las paginas mientras haya algo
 *  sonando o en pausa. En Escuchar no sale: alli estan los controles grandes. */
export function PlayerBar() {
  const r = useReproductor()
  const { pathname } = useLocation()
  const [verCola, setVerCola] = useState(false)
  // Con un podcast puesto, abajo va su barra
  const podcast = usePodcast().episodio
  if (!r.pista || podcast || pathname.startsWith('/listen')) return null

  const quedan = r.puesto !== null ? r.cola.length - r.puesto - 1 : 0

  return (
    <div className="playerbar" role="region" aria-label="Reproductor">
      {verCola && (
        <div className="cola" aria-label="Cola de reproducción">
          <div className="cola__cabecera">
            <strong>Cola{r.origen ? ` · ${r.origen}` : ''}</strong>
            <span className="muted">{r.cola.length} canciones</span>
            <button type="button" className="btn btn--ghost" onClick={() => setVerCola(false)}>
              Cerrar
            </button>
          </div>
          <ol className="cola__lista">
            {r.cola.map((t, i) => (
              <li key={`${t.id}-${i}`} className={i === r.puesto ? 'cola__item cola__item--on' : 'cola__item'}>
                <button type="button" className="cola__pista" onClick={() => r.irA(i)} title="Ponerla ya">
                  <span className="cola__num">{i + 1}</span>
                  <span className="cola__titulo">
                    <strong>{t.title}</strong>
                    <span className="muted">{t.artist_text ?? 'Artista desconocido'}</span>
                  </span>
                </button>
                {i !== r.puesto && (
                  <button
                    type="button"
                    className="playerbar__btn"
                    aria-label={`Quitar ${t.title} de la cola`}
                    onClick={() => r.quitar(i)}
                  >
                    <CloseIcon />
                  </button>
                )}
              </li>
            ))}
          </ol>
        </div>
      )}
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
              <button type="button" className="playerbar__origen" onClick={() => setVerCola((v) => !v)}>
                {r.origen}
                {quedan > 0 ? ` (${quedan} más)` : ''}
              </button>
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
      <button
        type="button"
        className={verCola ? 'btn btn--ghost playerbar__colabtn playerbar__colabtn--on' : 'btn btn--ghost playerbar__colabtn'}
        aria-expanded={verCola}
        onClick={() => setVerCola((v) => !v)}
      >
        Cola ({r.cola.length})
      </button>
      <button type="button" className="playerbar__btn" aria-label="Cerrar el reproductor" onClick={r.cerrar}>
        <CloseIcon />
      </button>
    </div>
  )
}
