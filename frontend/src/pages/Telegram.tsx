import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'

import { ApiError } from '../api/client'
import { Alert } from '../components/Alert'
import { Loading } from '../components/Loading'
import { useAuth } from '../auth/useAuth'
import { telegramWebApp } from '../lib/telegram'

/** La puerta de la Mini App: Telegram abre esta direccion dentro del chat del
 *  bot, se entra con la cuenta vinculada a ese Telegram y se pasa a la app. */
export function TelegramPage() {
  const { signInWithTelegram, loading } = useAuth()
  const navigate = useNavigate()
  const [error, setError] = useState<string | null>(null)
  const [fuera, setFuera] = useState(false)
  // En desarrollo React monta dos veces: el enlace de vincular vale una sola
  const intentado = useRef(false)

  useEffect(() => {
    // Hasta que no se sabe si la sesion guardada vale: si caduca justo ahora,
    // al limpiarse se llevaria por delante la que se abre aqui
    if (loading || intentado.current) return
    intentado.current = true
    void (async () => {
      const app = await telegramWebApp()
      if (!app) {
        setFuera(true)
        return
      }
      app.ready()
      app.expand()
      try {
        await signInWithTelegram(app.initData)
        navigate('/', { replace: true })
      } catch (err) {
        if (err instanceof ApiError && err.status === 429) {
          setError('Demasiados intentos fallidos. Espera unos minutos y vuelve a abrir la app.')
        } else {
          setError(err instanceof Error ? err.message : 'No se ha podido entrar.')
        }
      }
    })()
  }, [loading, signInWithTelegram, navigate])

  if (!error && !fuera) return <Loading />

  return (
    <div className="login">
      <div className="card login__card">
        <h1 className="login__title">
          <span className="topbar__logo" aria-hidden="true" />
          DJ Library
        </h1>
        {fuera ? (
          <p className="muted">
            Esta página se abre desde Telegram, con el botón del chat del bot. Para vincular tu
            cuenta, entra en la web y ve a Mi cuenta.
          </p>
        ) : (
          <Alert kind="error">{error}</Alert>
        )}
      </div>
    </div>
  )
}
