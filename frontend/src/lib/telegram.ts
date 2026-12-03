/** Lo minimo de la Mini App de Telegram: la web se abre dentro del chat del
 *  bot y Telegram le pasa, firmado, quien la abre. */

interface TelegramWebApp {
  initData: string
  ready: () => void
  expand: () => void
}

declare global {
  interface Window {
    Telegram?: { WebApp?: TelegramWebApp }
  }
}

const SCRIPT = 'https://telegram.org/js/telegram-web-app.js'

let cargando: Promise<TelegramWebApp | null> | null = null

/** Carga la libreria de Telegram solo aqui, no en toda la web. Devuelve null
 *  si no se puede cargar o si la pagina no esta abierta desde Telegram. */
export function telegramWebApp(): Promise<TelegramWebApp | null> {
  if (!cargando) {
    cargando = new Promise((resolve) => {
      const listo = () => {
        const app = window.Telegram?.WebApp
        resolve(app && app.initData ? app : null)
      }
      const script = document.createElement('script')
      script.src = SCRIPT
      script.onload = listo
      script.onerror = () => resolve(null)
      document.head.appendChild(script)
    })
  }
  return cargando
}
