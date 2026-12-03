import { useEffect, useState } from 'react'

import * as authApi from '../api/auth'
import { useAuth } from '../auth/useAuth'
import { Alert } from './Alert'

/** Vincular el Telegram de cada uno, para entrar desde la Mini App sin
 *  contraseña. No sale si el servidor no tiene bot. */
export function TelegramPanel() {
  const { user, setUser } = useAuth()
  const [bot, setBot] = useState<string | null>(null)
  const [enlace, setEnlace] = useState<{ url: string; minutos: number } | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [trabajando, setTrabajando] = useState(false)

  useEffect(() => {
    authApi
      .getAuthConfig()
      .then((config) => setBot(config.telegram_bot))
      .catch(() => setBot(null))
  }, [])

  // La vinculacion ocurre en Telegram, puede que en otro aparato: al volver a
  // esta ventana se mira si ya esta hecha
  useEffect(() => {
    if (!enlace) return
    const mirar = () => {
      if (document.visibilityState !== 'visible') return
      authApi
        .getMe()
        .then((me) => {
          if (me.telegram_linked) {
            setUser(me)
            setEnlace(null)
          }
        })
        .catch(() => undefined)
    }
    window.addEventListener('focus', mirar)
    document.addEventListener('visibilitychange', mirar)
    const cada = window.setInterval(mirar, 5000)
    return () => {
      window.removeEventListener('focus', mirar)
      document.removeEventListener('visibilitychange', mirar)
      window.clearInterval(cada)
    }
  }, [enlace, setUser])

  if (!user || !bot) return null

  async function hacer(accion: () => Promise<void>, fallo: string) {
    setError(null)
    setTrabajando(true)
    try {
      await accion()
    } catch (err) {
      setError(err instanceof Error ? err.message : fallo)
    } finally {
      setTrabajando(false)
    }
  }

  const vincular = () =>
    hacer(async () => {
      const { url, expires_in } = await authApi.telegramLink()
      setEnlace({ url, minutos: Math.round(expires_in / 60) })
    }, 'No se ha podido crear el enlace.')

  const desvincular = () =>
    hacer(async () => {
      setUser(await authApi.telegramUnlink())
      setEnlace(null)
    }, 'No se ha podido desvincular.')

  return (
    <section className="card">
      <h2>Telegram</h2>
      {error && <Alert kind="error">{error}</Alert>}
      {user.telegram_linked ? (
        <div className="stack">
          <p className="muted">
            Tu Telegram está vinculado: abre{' '}
            <a href={`https://t.me/${bot}`} target="_blank" rel="noreferrer">
              @{bot}
            </a>{' '}
            y entras sin contraseña.
          </p>
          <div>
            <button type="button" className="btn" disabled={trabajando} onClick={desvincular}>
              Desvincular
            </button>
          </div>
        </div>
      ) : (
        <div className="stack">
          <p className="muted">
            Vincula tu Telegram para abrir DJ Library dentro del chat de @{bot}, sin contraseña.
          </p>
          {enlace ? (
            <>
              <div>
                <a className="btn btn--primary" href={enlace.url} target="_blank" rel="noreferrer">
                  Abrir en Telegram
                </a>
              </div>
              <p className="muted">
                El enlace vale una sola vez y caduca en {enlace.minutos} minutos. Ábrelo con tu
                propio Telegram y no lo compartas: quien lo abra entra en tu cuenta.
              </p>
            </>
          ) : (
            <div>
              <button type="button" className="btn btn--primary" disabled={trabajando} onClick={vincular}>
                Vincular con Telegram
              </button>
            </div>
          )}
        </div>
      )}
    </section>
  )
}
