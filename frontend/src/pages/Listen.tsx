import { useEffect, useState } from 'react'

import * as cratesApi from '../api/crates'
import { Alert } from '../components/Alert'
import { NextIcon, PauseIcon, PlayIcon, PrevIcon, ShuffleIcon } from '../components/icons'
import { formatClock } from '../lib/audioEngine'
import { useCrates } from '../lib/crates'
import { formatDuration } from '../lib/format'
import { useReproductor } from '../lib/reproductor'
import type { Crate } from '../types/api'

// La ultima playlist escuchada, para volver directamente a ella
const CLAVE_CRATE = 'djlib.escuchar_crate'

function crateGuardado(): number | null {
  try {
    const valor = Number(localStorage.getItem(CLAVE_CRATE))
    return valor > 0 ? valor : null
  } catch {
    return null
  }
}

/** Escuchar una playlist entera, pensado para el movil.
 *
 *  El audio lo lleva el reproductor comun de la aplicacion: sigue sonando al
 *  ir a otra pestaña, con la pantalla apagada, y se controla desde la
 *  pantalla de bloqueo. Aqui solo se elige la playlist y se ven los controles
 *  en grande y la cola.
 */
export function ListenPage() {
  const crates = useCrates()
  const r = useReproductor()
  const [crateId, setCrateId] = useState<number | null>(crateGuardado)
  const [crate, setCrate] = useState<Crate | null>(null)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    if (crateId === null) return
    let vivo = true
    setError(null)
    cratesApi
      .getCrate(crateId)
      .then((encontrada) => vivo && setCrate(encontrada))
      .catch((err) => vivo && setError(err instanceof Error ? err.message : 'No se pudo cargar la playlist.'))
    return () => {
      vivo = false
    }
  }, [crateId])

  function elegirCrate(id: number | null) {
    setCrate(null)
    setCrateId(id)
    try {
      if (id) localStorage.setItem(CLAVE_CRATE, String(id))
      else localStorage.removeItem(CLAVE_CRATE)
    } catch {
      // Sin almacenamiento solo se pierde el recordarlo
    }
  }

  const pistas = crate?.tracks ?? []
  // Lo que suena es de esta playlist si salio de ella
  const deEsta = crate !== null && r.origen === crate.name && r.pista !== null
  // La lista que se ve: la cola si suena esta playlist (con su orden aleatorio),
  // si no, la playlist tal cual
  const lista = deEsta ? r.cola : pistas

  function tocar(puesto: number) {
    if (deEsta) r.irA(puesto)
    else if (crate) r.reproducir(pistas, puesto, crate.name)
  }

  function alternar() {
    if (deEsta) r.alternar()
    // Sin elegir cancion: con aleatorio, empieza por una cualquiera
    else if (crate) r.reproducir(pistas, null, crate.name)
  }

  return (
    <div className="stack listen">
      <h1>Escuchar</h1>

      <label className="listen__crate">
        <span>Playlist</span>
        <select value={crateId ?? ''} onChange={(e) => elegirCrate(e.target.value ? Number(e.target.value) : null)}>
          <option value="">Elige una playlist...</option>
          {crates.map((c) => (
            <option key={c.id} value={c.id}>
              {c.name} ({c.track_count})
            </option>
          ))}
        </select>
      </label>

      {error && <Alert kind="error">{error}</Alert>}
      {r.error && <Alert kind="error">{r.error}</Alert>}

      {r.pista && !deEsta && (
        <Alert kind="info">
          Suena «{r.pista.title}»{r.origen ? ` de ${r.origen}` : ''}. Pulsa play o una canción para
          escuchar esta playlist.
        </Alert>
      )}

      {crate && (
        <section className="card listen__now">
          {deEsta && r.pista?.thumbnail_url ? (
            <img className="listen__cover" src={r.pista.thumbnail_url} alt="" />
          ) : (
            <div className="listen__cover listen__cover--empty" aria-hidden="true" />
          )}
          <div className="listen__titles">
            <strong>{deEsta && r.pista ? r.pista.title : crate.name}</strong>
            <span className="muted">
              {deEsta && r.pista
                ? r.pista.artist_text ?? 'Artista desconocido'
                : `${pistas.length} ${pistas.length === 1 ? 'canción' : 'canciones'}`}
            </span>
          </div>

          <input
            type="range"
            className="listen__seek"
            min={0}
            max={deEsta ? r.duracion || 0 : 0}
            step={0.5}
            value={deEsta ? r.posicion : 0}
            disabled={!deEsta}
            aria-label="Posición"
            onChange={(e) => r.buscar(Number(e.target.value))}
          />
          <div className="listen__times muted">
            <span>{formatClock(deEsta ? r.posicion : 0)}</span>
            <span>
              {deEsta && r.cargando ? 'cargando...' : `-${formatClock(deEsta ? Math.max(0, r.duracion - r.posicion) : 0)}`}
            </span>
          </div>

          <div className="listen__controls">
            <button
              type="button"
              className={`listen__btn listen__btn--small${r.aleatorio ? ' listen__btn--on' : ''}`}
              aria-pressed={r.aleatorio}
              aria-label="Aleatorio"
              title="Aleatorio"
              disabled={pistas.length < 2}
              onClick={r.cambiarAleatorio}
            >
              <ShuffleIcon />
            </button>
            <button type="button" className="listen__btn" aria-label="Anterior" disabled={!deEsta} onClick={r.anterior}>
              <PrevIcon />
            </button>
            <button
              type="button"
              className="listen__btn listen__btn--play"
              aria-label={deEsta && r.sonando ? 'Pausar' : 'Reproducir'}
              disabled={pistas.length === 0}
              onClick={alternar}
            >
              {deEsta && r.sonando ? <PauseIcon /> : <PlayIcon />}
            </button>
            <button
              type="button"
              className="listen__btn"
              aria-label="Siguiente"
              disabled={!deEsta || r.puesto === null || r.puesto + 1 >= r.cola.length}
              onClick={r.siguiente}
            >
              <NextIcon />
            </button>
            <span className="listen__btn--small" aria-hidden="true" />
          </div>
        </section>
      )}

      {crate &&
        (pistas.length === 0 ? (
          <p className="muted">Esta playlist está vacía.</p>
        ) : (
          <ol className="listen__list">
            {lista.map((track, puesto) => {
              const enCurso = deEsta && puesto === r.puesto
              return (
                <li key={track.id}>
                  <button
                    type="button"
                    className={`listen__item${enCurso ? ' listen__item--on' : ''}`}
                    aria-current={enCurso ? 'true' : undefined}
                    onClick={() => tocar(puesto)}
                  >
                    <span className="listen__num">{puesto + 1}</span>
                    <span className="listen__info">
                      <strong>{track.title}</strong>
                      <span className="muted">{track.artist_text ?? 'Artista desconocido'}</span>
                    </span>
                    <span className="muted listen__dur">{formatDuration(track.duration_seconds)}</span>
                  </button>
                </li>
              )
            })}
          </ol>
        ))}
    </div>
  )
}
