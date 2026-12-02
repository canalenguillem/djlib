import type { PodcastChannel, PodcastChannelDetail, PodcastEpisode } from '../types/api'
import { API_BASE, apiFetch, tokenStore } from './client'

export function listChannels(): Promise<PodcastChannel[]> {
  return apiFetch<PodcastChannel[]>('/podcasts/channels')
}

/** Da de alta un canal de YouTube; el servidor deja bajando los mas nuevos. */
export function addChannel(url: string): Promise<PodcastChannelDetail> {
  return apiFetch<PodcastChannelDetail>('/podcasts/channels', { method: 'POST', body: { url } })
}

export function getChannel(id: number): Promise<PodcastChannelDetail> {
  return apiFetch<PodcastChannelDetail>(`/podcasts/channels/${id}`)
}

export function setAutoDownload(id: number, auto_download: boolean): Promise<PodcastChannelDetail> {
  return apiFetch<PodcastChannelDetail>(`/podcasts/channels/${id}`, { method: 'PATCH', body: { auto_download } })
}

export function deleteChannel(id: number): Promise<void> {
  return apiFetch<void>(`/podcasts/channels/${id}`, { method: 'DELETE' })
}

/** Lista episodios mas viejos, sin bajarlos. `added` 0 es que no hay mas. */
export function moreEpisodes(id: number): Promise<{ added: number; channel: PodcastChannelDetail }> {
  return apiFetch(`/podcasts/channels/${id}/more`, { method: 'POST' })
}

/** Mira ahora si el canal ha publicado algo. */
export function refreshChannel(id: number): Promise<PodcastChannelDetail> {
  return apiFetch<PodcastChannelDetail>(`/podcasts/channels/${id}/refresh`, { method: 'POST' })
}

export function getNews(): Promise<{ count: number; episodes: PodcastEpisode[] }> {
  return apiFetch('/podcasts/news')
}

export function markNewsSeen(channelId?: number): Promise<void> {
  const q = channelId === undefined ? '' : `?channel_id=${channelId}`
  return apiFetch<void>(`/podcasts/news/seen${q}`, { method: 'POST' })
}

export function downloadEpisode(id: number): Promise<PodcastEpisode> {
  return apiFetch<PodcastEpisode>(`/podcasts/episodes/${id}/download`, { method: 'POST' })
}

export function removeDownload(id: number): Promise<PodcastEpisode> {
  return apiFetch<PodcastEpisode>(`/podcasts/episodes/${id}/download`, { method: 'DELETE' })
}

export function setListened(id: number, listened: boolean): Promise<PodcastEpisode> {
  return apiFetch<PodcastEpisode>(`/podcasts/episodes/${id}`, { method: 'PATCH', body: { listened } })
}

export function saveProgress(id: number, position: number, duration: number | null): Promise<PodcastEpisode> {
  return apiFetch<PodcastEpisode>(`/podcasts/episodes/${id}/progress`, {
    method: 'PUT',
    body: { position_seconds: position, ...(duration ? { duration_seconds: duration } : {}) },
  })
}

/** Lo mismo al cerrar la pestaña: `keepalive` deja que la peticion termine
 *  aunque la pagina ya no este. */
export function saveProgressAlSalir(id: number, position: number): void {
  const token = tokenStore.access
  if (!token) return
  void fetch(`${API_BASE}/podcasts/episodes/${id}/progress`, {
    method: 'PUT',
    keepalive: true,
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
    body: JSON.stringify({ position_seconds: position }),
  }).catch(() => undefined)
}

/** La direccion del mp3 para un <audio>: lleva un pase que caduca. */
export async function getAudioUrl(id: number): Promise<string> {
  const { path } = await apiFetch<{ path: string }>(`/podcasts/episodes/${id}/audio-url`)
  return `${API_BASE}${path}`
}
