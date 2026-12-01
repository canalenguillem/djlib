import { useState } from 'react'
import type { FormEvent } from 'react'

import * as spotifyApi from '../api/spotify'
import type { SpotifyStatus } from '../types/api'
import { Alert } from './Alert'

const PANEL = 'https://developer.spotify.com/dashboard'
const AYUDA = 'https://developer.spotify.com/documentation/web-api/concepts/apps'

/** La app de desarrollador de Spotify de cada usuario: los pasos para crearla
 *  y dónde pegar su Client ID y Client Secret. */
export function SpotifyAppPanel({
  status,
  onChange,
}: {
  status: SpotifyStatus
  onChange: (s: SpotifyStatus) => void
}) {
  const [clientId, setClientId] = useState('')
  const [secreto, setSecreto] = useState('')
  const [guardando, setGuardando] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [ok, setOk] = useState<string | null>(null)
  const [copiada, setCopiada] = useState(false)
  // Con la app ya puesta, el formulario solo se abre para cambiarla
  const [cambiando, setCambiando] = useState(false)
  const verFormulario = !status.own_app || cambiando

  async function guardar(e: FormEvent) {
    e.preventDefault()
    setGuardando(true)
    setError(null)
    setOk(null)
    try {
      const nuevo = await spotifyApi.saveSpotifyApp(clientId, secreto)
      setClientId('')
      setSecreto('')
      setCambiando(false)
      setOk('App guardada. Ahora pulsa «Conectar con Spotify».')
      onChange(nuevo)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'No se pudo guardar.')
    } finally {
      setGuardando(false)
    }
  }

  async function quitar() {
    if (!window.confirm('¿Quitar tu app de Spotify? Tendrás que volver a conectar la cuenta.')) return
    setError(null)
    try {
      onChange(await spotifyApi.deleteSpotifyApp())
      setOk('App quitada.')
    } catch (err) {
      setError(err instanceof Error ? err.message : 'No se pudo quitar.')
    }
  }

  async function copiar() {
    try {
      await navigator.clipboard.writeText(status.redirect_uri)
      setCopiada(true)
      window.setTimeout(() => setCopiada(false), 2000)
    } catch {
      // Sin permiso para el portapapeles: se selecciona a mano
    }
  }

  return (
    <section className="card stack">
      <h2>Tu app de Spotify</h2>
      {error && <Alert kind="error">{error}</Alert>}
      {ok && <Alert kind="success">{ok}</Alert>}

      {status.own_app ? (
        <div className="spotify__cuenta">
          <span>
            Usas tu propia app (Client ID <code>…{status.own_client_id?.slice(-6)}</code>).
          </span>
          {!cambiando && (
            <button type="button" className="btn btn--ghost" onClick={() => setCambiando(true)}>
              Cambiar
            </button>
          )}
          <button type="button" className="btn btn--ghost" onClick={() => void quitar()}>
            Quitar
          </button>
        </div>
      ) : status.server_app ? (
        <p className="muted">
          Ahora usas la app del servidor, que Spotify limita a 5 cuentas dadas de alta a mano. Con
          la tuya no dependes de eso: son cinco minutos.
        </p>
      ) : (
        <p className="muted">
          Para leer tus listas, lo último que has escuchado y lo que has guardado con Shazam, Spotify
          pide que cada uno use su propia «app de desarrollador». Es gratis y son cinco minutos.
        </p>
      )}

      {verFormulario && (
        <>
          <details open={!status.own_app}>
            <summary>Cómo conseguir el Client ID y el Client Secret</summary>
            <ol className="spotify__pasos">
              <li>
                Hace falta una cuenta <strong>Spotify Premium</strong>: desde febrero de 2026 Spotify la
                exige al dueño de la app.
              </li>
              <li>
                Entra en el{' '}
                <a href={PANEL} target="_blank" rel="noreferrer">
                  panel de desarrolladores de Spotify
                </a>{' '}
                con tu cuenta y acepta las condiciones la primera vez.
              </li>
              <li>
                Pulsa <strong>Create app</strong>. En nombre y descripción pon lo que quieras (por
                ejemplo «DJ Library»); la web puede quedar vacía.
              </li>
              <li>
                En <strong>Redirect URIs</strong> pega esta dirección, exactamente igual, y pulsa{' '}
                <strong>Add</strong>:
                <div className="spotify__uri">
                  <code>{status.redirect_uri}</code>
                  <button type="button" className="btn btn--ghost" onClick={() => void copiar()}>
                    {copiada ? 'Copiada' : 'Copiar'}
                  </button>
                </div>
              </li>
              <li>
                En <strong>Which API/SDKs are you planning to use?</strong> marca{' '}
                <strong>Web API</strong>, acepta las condiciones y pulsa <strong>Save</strong>. Si{' '}
                <strong>Web API</strong> sale en gris y no se puede marcar, la cuenta con la que has
                entrado no es Premium (o Spotify aún no lo ha detectado: cierra sesión en el panel y
                vuelve a entrar).
              </li>
              <li>
                Dentro de la app, entra en <strong>Settings</strong>. Copia el{' '}
                <strong>Client ID</strong> y, pulsando <strong>View client secret</strong>, el{' '}
                <strong>Client secret</strong>. Pégalos aquí abajo y guarda.
              </li>
              <li>
                Después, <strong>Conectar con Spotify</strong> y acepta los permisos.
              </li>
            </ol>
            <p className="muted">
              Spotify solo deja tener una app en modo desarrollo por cuenta: si ya tienes una, no
              crees otra, añade la dirección de arriba en sus <strong>Redirect URIs</strong> (Settings
              › Edit). Más información en la{' '}
              <a href={AYUDA} target="_blank" rel="noreferrer">
                ayuda de Spotify
              </a>
              .
            </p>
          </details>

          <form className="stack" onSubmit={guardar}>
            <label className="field">
              <span>Client ID</span>
              <input
                value={clientId}
                onChange={(e) => setClientId(e.target.value)}
                autoComplete="off"
                spellCheck={false}
                placeholder="32 letras y números"
              />
            </label>
            <label className="field">
              <span>Client Secret</span>
              <input
                type="password"
                value={secreto}
                onChange={(e) => setSecreto(e.target.value)}
                autoComplete="off"
                placeholder="32 letras y números"
              />
            </label>
            <p className="muted">
              Se comprueba con Spotify antes de guardar. El secreto se guarda cifrado y no se vuelve a
              mostrar.
              {status.connected && ' Al cambiar de app tendrás que volver a conectar la cuenta.'}
            </p>
            <div className="spotify__cuenta">
              <button type="submit" className="btn btn--primary" disabled={guardando || !clientId.trim() || !secreto.trim()}>
                {guardando ? 'Comprobando…' : 'Guardar'}
              </button>
              {cambiando && (
                <button type="button" className="btn btn--ghost" onClick={() => setCambiando(false)}>
                  Cancelar
                </button>
              )}
            </div>
          </form>
        </>
      )}
    </section>
  )
}
