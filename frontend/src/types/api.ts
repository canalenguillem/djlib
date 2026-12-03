export type UserRole = 'admin' | 'user'

export type Menu =
  | 'library'
  | 'recognize'
  | 'mixer'
  | 'spotify'
  | 'beatport'
  | 'youtube'
  | 'soundcloud'
  | 'charts'
  | 'crates'
  | 'downloads'
  | 'listen'
  | 'podcasts'
  | 'artists'
  | 'tags'

export interface User {
  id: number
  username: string
  email: string | null
  role: UserRole
  is_active: boolean
  menus: Menu[]
  /** Si tiene un Telegram vinculado para entrar desde la Mini App */
  telegram_linked: boolean
  last_login_at: string | null
  created_at: string
  updated_at: string
}

export interface TokenPair {
  access_token: string
  refresh_token: string
  token_type: string
  expires_in: number
}

export interface CreateUserPayload {
  username: string
  email?: string | null
  password: string
  role: UserRole
}

export interface UpdateUserPayload {
  is_active?: boolean
  role?: UserRole
  menus?: Menu[]
}

export type TrackStatus = 'pending' | 'downloading' | 'ready' | 'error'
export type IngestSource = 'url' | 'search' | 'recognition' | 'upload'
export type TagKind = 'mood' | 'style' | 'moment'

export interface Tag {
  id: number
  kind: TagKind
  name: string
  slug: string
  created_at: string
}

export interface Track {
  id: number
  title: string
  artist_text: string | null
  duration_seconds: number | null
  ingest_source: IngestSource
  request_query: string
  source_url: string | null
  source_site: string | null
  source_video_id: string | null
  status: TrackStatus
  error_message: string | null
  file_size: number | null
  bpm: number | null
  energy: number | null
  thumbnail_url: string | null
  added_by_user_id: number | null
  downloaded_at: string | null
  created_at: string
  updated_at: string
  tags: Tag[]
  artists: ArtistBrief[]
  /** Crates en los que esta, del primero en que entro al ultimo. */
  crate_ids: number[]
  /** Crate al que ira cuando termine de descargarse. */
  pending_crate_id: number | null
}

export interface TrackPage {
  items: Track[]
  total: number
  limit: number
  offset: number
}

/** 'crate' es el orden del set y solo vale filtrando por un crate. */
export type TrackSort = 'recent' | 'energy' | 'energy_asc' | 'bpm' | 'title' | 'crate'

export interface TrackFilters {
  search?: string
  status?: TrackStatus
  tagIds?: number[]
  energyMin?: number
  bpmMin?: number
  bpmMax?: number
  crateId?: number
  sort?: TrackSort
  limit?: number
  offset?: number
}

export type EnrichmentStatus = 'pending' | 'ok' | 'youtube' | 'not_found' | 'error' | 'manual'

export interface ArtistBrief {
  id: number
  name: string
  slug: string
}

export interface ArtistRelation {
  id: number
  related_name: string
  relation_type: string
  related_artist_id: number | null
}

export interface Artist {
  id: number
  name: string
  slug: string
  bio: string | null
  country: string | null
  begin_year: number | null
  end_year: number | null
  artist_type: string | null
  musicbrainz_id: string | null
  wikipedia_url: string | null
  image_url: string | null
  channel_url: string | null
  follower_count: number | null
  links: Record<string, string>
  genres: string[]
  enrichment_status: EnrichmentStatus
  enrichment_error: string | null
  enriched_at: string | null
  created_at: string
  updated_at: string
  relations: ArtistRelation[]
  track_count: number
}

export interface ArtistPage {
  items: Artist[]
  total: number
  limit: number
  offset: number
}

/** Versiones para DJ que se pueden buscar; sin ninguna, la normal. */
export type Version = 'extended' | 'remix' | 'mashup' | 'edit'

export interface SearchCandidate {
  video_id: string
  title: string
  channel: string | null
  duration_seconds: number | null
  url: string
  thumbnail_url: string | null
  already_in_library: boolean
  too_long: boolean
  /** Si el titulo parece de la version pedida (siempre si no se pidio ninguna). */
  matches_version: boolean
  /** Si ya esta en la biblioteca, cual es y en que crate. */
  track_id: number | null
  crate_ids: number[]
  pending_crate_id: number | null
}

export interface SearchResults {
  query: string
  candidates: SearchCandidate[]
  /** Aviso para el usuario: p. ej. que el enlace estaba protegido y se
   *  muestra el mismo tema en YouTube. */
  notice?: string | null
}

export interface RecognitionStatus {
  enabled: boolean
  provider: string | null
  screenshot_enabled: boolean
  /** Con que proveedor de IA se leen las capturas, p. ej. "Anthropic". */
  screenshot_provider: string | null
}

export interface DetectedSong {
  title: string
  artist: string | null
}

export interface ScreenshotResult {
  songs: DetectedSong[]
}

export interface RecognitionResult {
  recognized: boolean
  artist: string | null
  title: string | null
  album: string | null
  release_date: string | null
  song_link: string | null
  candidates: SearchCandidate[]
}

export interface CrateSummary {
  id: number
  name: string
  slug: string
  description: string | null
  created_by_user_id: number | null
  created_at: string
  updated_at: string
  track_count: number
  total_seconds: number
  /** Quien la creo; renombrar, borrar y compartir es solo suyo. */
  owner_username: string | null
  is_owner: boolean
  /** Con quien esta compartida. */
  shared_with: string[]
}

export interface Crate extends CrateSummary {
  tracks: Track[]
}

export interface SpotifyStatus {
  enabled: boolean
  connected: boolean
  display_name: string | null
  /** Si el usuario ha puesto su propia app de Spotify (Client ID y Secret). */
  own_app: boolean
  own_client_id: string | null
  /** Si el servidor tiene una app de respaldo en el .env. */
  server_app: boolean
  /** La redirect URI que hay que poner en la app de Spotify. */
  redirect_uri: string
}

export interface PlayedTrack {
  title: string
  artist: string
  album: string | null
  played_at: string | null
  spotify_url: string | null
  image_url: string | null
  already_in_library: boolean
}

export interface SpotifyPlaylist {
  id: string
  name: string
  total: number
  owner: string | null
  image_url: string | null
}

export interface SpotifyPlaylistTracks {
  name: string
  items: PlayedTrack[]
}

export interface ShazamTracks {
  /** Nombre de la playlist; null si la cuenta no tiene ninguna de Shazam. */
  playlist: string | null
  items: PlayedTrack[]
}

/** Forma de onda en tres bandas, un valor de 0 a 255 por tramo. */
export interface Waveform {
  bins: number
  low: number[]
  mid: number[]
  high: number[]
}

export type BatchItemStatus =
  | 'pending'
  | 'searching'
  | 'downloading'
  | 'done'
  | 'already'
  | 'not_found'
  | 'error'
  | 'cancelled'

export interface BatchItem {
  id: number
  position: number
  title: string
  artist: string | null
  status: BatchItemStatus
  video_title: string | null
  track_id: number | null
  message: string | null
}

export interface BatchSummary {
  id: number
  name: string
  crate_id: number | null
  crate_name: string | null
  version: Version | null
  source: Sitio
  status: 'active' | 'done' | 'cancelled'
  created_at: string
  total: number
  counts: Partial<Record<BatchItemStatus, number>>
  /** Lo que se esta buscando o descargando ahora mismo. */
  current: string[]
}

export interface Batch extends BatchSummary {
  items: BatchItem[]
}

export type ListenSource = 'player' | 'mixer'

export interface ListenCounts {
  player: number
  mixer: number
}

export interface UserListens {
  user_id: number | null
  username: string | null
  total: ListenCounts
  last_7_days: ListenCounts
  last_listen_at: string | null
}

export interface TopTrack {
  track_id: number
  title: string
  artist_text: string | null
  player: number
  mixer: number
}

export interface ListenStats {
  users: UserListens[]
  top_tracks: TopTrack[]
}

export interface BeatportGenre {
  id: number
  name: string
}

export interface BeatportTrack {
  position: number
  /** Con la mezcla: "Zoolander (Extended Mix)". Es lo que se busca. */
  title: string
  name: string
  mix: string | null
  artist: string
  remixers: string | null
  bpm: number | null
  key: string | null
  genre: string | null
  label: string | null
  length: string | null
  release_date: string | null
  image_url: string | null
  sample_url: string | null
  beatport_url: string
  already_in_library: boolean
}

export interface ChartSource {
  /** "deezer:es", "beatport:11", "beatport:top"... */
  id: string
  name: string
  group: string
}

export interface ChartTrack {
  /** Con la mezcla si viene de Beatport: es lo que se busca. */
  title: string
  name: string
  mix: string | null
  artist: string
  bpm: number | null
  key: string | null
  duration_seconds: number | null
  image_url: string | null
  sample_url: string | null
  url: string | null
  /** En que listas esta y en que puesto. */
  positions: { source: string; position: number }[]
  /** "Beatport" (suena en cabina), "Deezer" (lo escucha el publico) o los dos. */
  groups: string[]
  score: number
  already_in_library: boolean
}

export interface ChartCombined {
  items: ChartTrack[]
  /** Sobre todas las canciones distintas, no solo las devueltas. */
  summary: { total: number; both: number; several: number }
  /** Listas que no se han podido leer; las demas salen igual. */
  errors: { source: string; message: string }[]
}

export interface BeatportTop {
  genre: BeatportGenre | null
  items: BeatportTrack[]
}

/** Un crate donde podria ir una cancion, y por que. */
export interface CrateSuggestion {
  crate_id: number
  name: string
  reasons: string[]
}

/** Una busqueda en YouTube ya hecha, para repetirla. */
export interface SearchHistoryEntry {
  id: number
  title: string | null
  artist: string | null
  version: Version | null
  source: Sitio
  results: number
  created_at: string
}

/** Donde se busca la musica. */
export type Sitio = 'youtube' | 'soundcloud'

/** Un proveedor de IA y la clave que tiene puesta el usuario (solo el final). */
export interface AiProvider {
  id: 'openai' | 'anthropic' | 'grok'
  name: string
  default_model: string
  console_url: string
  configured: boolean
  key_hint: string | null
  model: string | null
}

export interface AiSettings {
  selected: AiProvider['id'] | null
  providers: AiProvider[]
}

export interface AiTestResult {
  ok: boolean
  message: string
}


export type PodcastStatus = 'none' | 'pending' | 'downloading' | 'ready' | 'error'

export interface PodcastEpisode {
  id: number
  channel_id: number
  channel_title: string
  video_id: string
  title: string
  duration_seconds: number | null
  thumbnail_url: string | null
  published_at: string | null
  status: PodcastStatus
  error_message: string | null
  position_seconds: number
  listened: boolean
  is_new: boolean
}

export interface PodcastChannel {
  id: number
  title: string
  url: string
  avatar_url: string | null
  auto_download: boolean
  last_checked_at: string | null
  episodes_count: number
  unheard_count: number
  new_count: number
}

export interface PodcastChannelDetail extends PodcastChannel {
  episodes: PodcastEpisode[]
}
