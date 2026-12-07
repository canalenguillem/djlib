import type { TokenPair, User } from '../types/api'
import { apiFetch, tokenStore } from './client'

export function login(username: string, password: string): Promise<TokenPair> {
  return apiFetch<TokenPair>('/auth/login', {
    method: 'POST',
    body: { username, password },
    auth: false,
  })
}

export function loginWithGoogle(credential: string): Promise<TokenPair> {
  return apiFetch<TokenPair>('/auth/google', {
    method: 'POST',
    body: { credential },
    auth: false,
  })
}

/** Para la app Android: comprueba la cuenta de Google y devuelve el codigo
 *  con el que la app termina de entrar. */
export function appCodeWithGoogle(credential: string, challenge: string): Promise<{ code: string }> {
  return apiFetch('/auth/google/app', {
    method: 'POST',
    body: { credential, challenge },
    auth: false,
  })
}

/** Entra quien abre la Mini App: `initData` es lo que firma Telegram. */
export function loginWithTelegram(initData: string): Promise<TokenPair> {
  return apiFetch<TokenPair>('/auth/telegram', {
    method: 'POST',
    body: { init_data: initData },
    auth: false,
  })
}

/** Enlace de un solo uso que vincula el Telegram de quien lo abra. */
export function telegramLink(): Promise<{ url: string; expires_in: number }> {
  return apiFetch('/auth/me/telegram', { method: 'POST' })
}

export function telegramUnlink(): Promise<User> {
  return apiFetch<User>('/auth/me/telegram', { method: 'DELETE' })
}

export interface AuthConfig {
  google_client_id: string | null
  /** Nombre del bot; null si entrar desde Telegram no esta configurado */
  telegram_bot: string | null
}

export function getAuthConfig(): Promise<AuthConfig> {
  return apiFetch('/auth/config', { auth: false })
}

export function getMe(): Promise<User> {
  return apiFetch<User>('/auth/me')
}

export function changePassword(
  currentPassword: string,
  newPassword: string,
): Promise<TokenPair> {
  return apiFetch<TokenPair>('/auth/me/password', {
    method: 'PATCH',
    body: { current_password: currentPassword, new_password: newPassword },
  })
}

export function updateEmail(email: string | null): Promise<User> {
  return apiFetch<User>('/auth/me/email', { method: 'PATCH', body: { email } })
}

export async function logout(): Promise<void> {
  const refreshToken = tokenStore.refresh
  if (refreshToken) {
    await apiFetch<void>('/auth/logout', {
      method: 'POST',
      body: { refresh_token: refreshToken },
      auth: false,
    }).catch(() => undefined)
  }
  tokenStore.clear()
}
