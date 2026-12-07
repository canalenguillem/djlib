import { useState } from 'react'
import { useSearchParams } from 'react-router-dom'

import { appCodeWithGoogle } from '../api/auth'
import { Alert } from '../components/Alert'
import { GoogleButton } from '../components/GoogleButton'

/** Adonde vuelve el navegador: la app Android lo tiene registrado. */
const VUELTA = 'djlibrary://entrar'

/** La puerta de la app Android para entrar con Google: la app abre esta pagina
 *  en el navegador con su reto, aqui se elige la cuenta de Google y se vuelve a
 *  la app con un codigo que solo ella puede canjear. */
export function EntrarAppPage() {
  const [params] = useSearchParams()
  const reto = params.get('reto') ?? ''
  const [error, setError] = useState<string | null>(null)
  const [vuelta, setVuelta] = useState<string | null>(null)

  async function conGoogle(credential: string) {
    setError(null)
    try {
      const { code } = await appCodeWithGoogle(credential, reto)
      const enlace = `${VUELTA}?codigo=${encodeURIComponent(code)}`
      setVuelta(enlace)
      // Si el navegador no deja saltar solo a la app, queda el boton
      window.location.href = enlace
    } catch (err) {
      setError(err instanceof Error ? err.message : 'No se ha podido entrar.')
    }
  }

  return (
    <div className="login">
      <div className="card login__card">
        <h1 className="login__title">
          <span className="topbar__logo" aria-hidden="true" />
          DJ Library
        </h1>
        {error && <Alert kind="error">{error}</Alert>}
        {!reto ? (
          <Alert kind="error">Esta página se abre desde la app del móvil, con «Entrar con Google».</Alert>
        ) : vuelta ? (
          <>
            <p className="muted">Ya está. Vuelve a la app para terminar de entrar.</p>
            <a className="btn btn--primary" href={vuelta}>
              Abrir DJ Library
            </a>
          </>
        ) : (
          <>
            <p className="muted">Elige tu cuenta de Google para entrar en la app del móvil.</p>
            <GoogleButton onCredential={(c) => void conGoogle(c)} />
          </>
        )}
      </div>
    </div>
  )
}
