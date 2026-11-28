import { useEffect, useState } from 'react'

import * as cratesApi from '../api/crates'
import type { Crate } from '../types/api'
import { Alert } from './Alert'

/** El dueño elige con quien comparte la playlist. Quien la recibe la ve, la
 *  escucha, la descarga y puede añadir, quitar y ordenar canciones. */
export function CompartirPlaylist({ crate, onCambio }: { crate: Crate; onCambio: (crate: Crate) => void }) {
  const [usuarios, setUsuarios] = useState<{ id: number; username: string }[] | null>(null)
  const [guardando, setGuardando] = useState(false)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    cratesApi
      .shareCandidates()
      .then(setUsuarios)
      .catch((err) => setError(err instanceof Error ? err.message : 'No se pudieron cargar los usuarios.'))
  }, [])

  async function alternar(id: number, username: string) {
    if (!usuarios) return
    const actuales = usuarios.filter((u) => crate.shared_with.includes(u.username)).map((u) => u.id)
    const nuevos = crate.shared_with.includes(username) ? actuales.filter((x) => x !== id) : [...actuales, id]
    setGuardando(true)
    setError(null)
    try {
      onCambio(await cratesApi.setShares(crate.id, nuevos))
    } catch (err) {
      setError(err instanceof Error ? err.message : 'No se pudo compartir.')
    } finally {
      setGuardando(false)
    }
  }

  return (
    <section className="card stack">
      <h2>Compartir</h2>
      <p className="muted">
        Quien la reciba la verá en sus playlists, podrá escucharla, descargarla y añadir, quitar u
        ordenar canciones. Renombrarla, borrarla y compartirla sigue siendo solo tuyo.
      </p>
      {error && <Alert kind="error">{error}</Alert>}
      {usuarios === null ? (
        <p className="muted">Cargando usuarios...</p>
      ) : usuarios.length === 0 ? (
        <p className="muted">No hay más usuarios con los que compartirla.</p>
      ) : (
        <div className="chips">
          {usuarios.map((u) => {
            const on = crate.shared_with.includes(u.username)
            return (
              <button
                key={u.id}
                type="button"
                className={on ? 'chip chip--on' : 'chip'}
                aria-pressed={on}
                disabled={guardando}
                onClick={() => void alternar(u.id, u.username)}
              >
                {on ? '✓ ' : ''}
                {u.username}
              </button>
            )
          })}
        </div>
      )}
    </section>
  )
}
