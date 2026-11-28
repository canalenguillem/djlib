import { useEffect, useRef, useState } from 'react'

import * as tracksApi from '../api/tracks'
import { useReproductor } from '../lib/reproductor'
import type { Track } from '../types/api'

/** "Añadir a la cola": un boton con dos opciones, a continuacion de la que
 *  suena o al final. Vale con la cancion entera o solo con su id (en los
 *  resultados de una busqueda que ya estaban en la biblioteca). */
export function BotonCola({ track, trackId }: { track?: Track; trackId?: number }) {
  const r = useReproductor()
  const [abierto, setAbierto] = useState(false)
  const [hecho, setHecho] = useState<string | null>(null)
  const caja = useRef<HTMLSpanElement>(null)

  // Se cierra al pulsar fuera
  useEffect(() => {
    if (!abierto) return
    const fuera = (e: PointerEvent) => {
      if (caja.current && !caja.current.contains(e.target as Node)) setAbierto(false)
    }
    document.addEventListener('pointerdown', fuera)
    return () => document.removeEventListener('pointerdown', fuera)
  }, [abierto])

  async function poner(donde: 'siguiente' | 'final') {
    setAbierto(false)
    try {
      const cancion = track ?? (trackId !== undefined ? await tracksApi.getTrack(trackId) : null)
      if (!cancion) return
      r.encolar(cancion, donde)
      setHecho(donde === 'siguiente' ? 'Sonará a continuación' : 'Al final de la cola')
      window.setTimeout(() => setHecho(null), 2500)
    } catch {
      setHecho('No se pudo añadir')
    }
  }

  return (
    <span className="botoncola" ref={caja}>
      <button
        type="button"
        className="btn btn--ghost botoncola__boton"
        aria-haspopup="menu"
        aria-expanded={abierto}
        title="Añadir a la cola de reproducción"
        onClick={() => setAbierto((v) => !v)}
      >
        + Cola
      </button>
      {abierto && (
        <span className="botoncola__menu" role="menu">
          <button type="button" role="menuitem" onClick={() => void poner('siguiente')}>
            Reproducir a continuación
          </button>
          <button type="button" role="menuitem" onClick={() => void poner('final')}>
            Añadir al final de la cola
          </button>
        </span>
      )}
      {hecho && (
        <span className="botoncola__hecho" role="status">
          {hecho}
        </span>
      )}
    </span>
  )
}
