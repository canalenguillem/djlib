import type { Track } from '../types/api'
import { apiFetch } from './client'

export interface EstadoReproductor {
  tracks: Track[]
  orden: number[]
  puesto: number | null
  posicion: number
  origen: string | null
  aleatorio: boolean
}

/** La cola guardada; null si no hay. */
export function getPlayerState(): Promise<EstadoReproductor | null> {
  return apiFetch<EstadoReproductor | null>('/me/player')
}

export function savePlayerState(estado: {
  track_ids: number[]
  orden: number[]
  puesto: number | null
  posicion: number
  origen: string | null
  aleatorio: boolean
}): Promise<void> {
  return apiFetch<void>('/me/player', { method: 'PUT', body: estado })
}
