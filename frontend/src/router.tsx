import { Navigate, createBrowserRouter, useLocation, useParams } from 'react-router-dom'

import { ProtectedRoute } from './auth/ProtectedRoute'
import { RequireAdmin } from './auth/RequireAdmin'
import { RequireMenu } from './auth/RequireMenu'
import { useAuth } from './auth/useAuth'
import { Layout } from './components/Layout'
import { inicio } from './lib/menus'
import { AccountPage } from './pages/Account'
import { AndroidPage } from './pages/Android'
import { ArtistDetailPage } from './pages/ArtistDetail'
import { ArtistsPage } from './pages/Artists'
import { BeatportPage } from './pages/Beatport'
import { ChartsPage } from './pages/Charts'
import { ColaPage } from './pages/Cola'
import { CrateDetailPage } from './pages/CrateDetail'
import { CratesPage } from './pages/Crates'
import { DownloadsPage } from './pages/Downloads'
import { FuentesLayout } from './pages/Fuentes'
import { LibraryPage } from './pages/Library'
import { ListenPage } from './pages/Listen'
import { MixerPage } from './pages/Mixer'
import { SpotifyPage } from './pages/Spotify'
import { EntrarAppPage } from './pages/EntrarApp'
import { LoginPage } from './pages/Login'
import { PodcastChannelPage } from './pages/PodcastChannel'
import { PodcastsPage } from './pages/Podcasts'
import { NotFoundPage } from './pages/NotFound'
import { RecognizePage } from './pages/Recognize'
import { TagsPage } from './pages/Tags'
import { TelegramPage } from './pages/Telegram'
import { UsersPage } from './pages/Users'
import { SoundcloudPage } from './pages/Soundcloud'
import { YoutubePage } from './pages/Youtube'

/** La portada es el primer apartado que tenga cada uno. */
function Inicio() {
  const { user } = useAuth()
  return <Navigate to={inicio(user)} replace />
}

/** Las fuentes vivian sueltas en el menu: los enlaces viejos siguen valiendo. */
function Movida({ to }: { to: string }) {
  const { search } = useLocation()
  return <Navigate to={`${to}${search}`} replace />
}

/** Los crates ahora se llaman playlists, como en rekordbox: los enlaces
 *  guardados con la direccion vieja siguen llevando al mismo sitio. */
function CrateViejo() {
  const { crateId } = useParams()
  return <Navigate to={crateId ? `/playlists/${crateId}` : '/playlists'} replace />
}

export const router = createBrowserRouter([
  { path: '/login', element: <LoginPage /> },
  // La puerta de la app Android para entrar con Google
  { path: '/entrar-app', element: <EntrarAppPage /> },
  // La puerta de la Mini App de Telegram: entra sola y pasa a la app
  { path: '/tg', element: <TelegramPage /> },
  {
    element: <ProtectedRoute />,
    children: [
      {
        element: <Layout />,
        children: [
          { path: '/', element: <Inicio /> },
          { element: <RequireMenu menu="library" />, children: [{ path: '/library', element: <LibraryPage /> }] },
          { element: <RequireMenu menu="recognize" />, children: [{ path: '/recognize', element: <RecognizePage /> }] },
          {
            element: <RequireMenu menu="artists" />,
            children: [
              { path: '/artists', element: <ArtistsPage /> },
              { path: '/artists/:artistId', element: <ArtistDetailPage /> },
            ],
          },
          { element: <RequireMenu menu="mixer" />, children: [{ path: '/mixer', element: <MixerPage /> }] },
          {
            path: '/fuentes',
            element: <FuentesLayout />,
            children: [
              { element: <RequireMenu menu="spotify" />, children: [{ path: 'spotify', element: <SpotifyPage /> }] },
              { element: <RequireMenu menu="beatport" />, children: [{ path: 'beatport', element: <BeatportPage /> }] },
              { element: <RequireMenu menu="youtube" />, children: [{ path: 'youtube', element: <YoutubePage /> }] },
              {
                element: <RequireMenu menu="soundcloud" />,
                children: [{ path: 'soundcloud', element: <SoundcloudPage /> }],
              },
              { element: <RequireMenu menu="charts" />, children: [{ path: 'combinar', element: <ChartsPage /> }] },
              { path: 'cola', element: <ColaPage /> },
            ],
          },
          { path: '/spotify', element: <Movida to="/fuentes/spotify" /> },
          { path: '/beatport', element: <Movida to="/fuentes/beatport" /> },
          {
            element: <RequireMenu menu="crates" />,
            children: [
              { path: '/playlists', element: <CratesPage /> },
              { path: '/playlists/:crateId', element: <CrateDetailPage /> },
              { path: '/crates', element: <CrateViejo /> },
              { path: '/crates/:crateId', element: <CrateViejo /> },
            ],
          },
          { element: <RequireMenu menu="listen" />, children: [{ path: '/listen', element: <ListenPage /> }] },
          {
            element: <RequireMenu menu="podcasts" />,
            children: [
              { path: '/podcasts', element: <PodcastsPage /> },
              { path: '/podcasts/:channelId', element: <PodcastChannelPage /> },
            ],
          },
          { element: <RequireMenu menu="downloads" />, children: [{ path: '/downloads', element: <DownloadsPage /> }] },
          { element: <RequireMenu menu="tags" />, children: [{ path: '/tags', element: <TagsPage /> }] },
          { path: '/account', element: <AccountPage /> },
          { path: '/android', element: <AndroidPage /> },
          {
            element: <RequireAdmin />,
            children: [{ path: '/users', element: <UsersPage /> }],
          },
          { path: '*', element: <NotFoundPage /> },
        ],
      },
    ],
  },
])
