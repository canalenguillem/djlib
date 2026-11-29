"""La app de Spotify de cada usuario: guardarla, quitarla y elegir con cual
se conecta (la suya; si no tiene, la del servidor)."""

from __future__ import annotations

import re

from sqlalchemy.orm import Session

from app.models.spotify import SpotifyAccount, SpotifyApp
from app.models.user import User
from app.services import spotify
from app.services.ai_keys import _cifrar, _descifrar
from app.services.spotify import Credenciales

# Los de Spotify son 32 caracteres hexadecimales
_FORMATO = re.compile(r"^[0-9a-fA-F]{32}$")


class SpotifyAppError(ValueError):
    """Algo que se le puede explicar al usuario."""


def propia(db: Session, user_id: int) -> SpotifyApp | None:
    return db.get(SpotifyApp, user_id)


def credenciales(db: Session, user_id: int) -> Credenciales | None:
    """Con las que se conecta este usuario: las suyas o las del servidor."""
    app = propia(db, user_id)
    if app is not None:
        secreto = _descifrar(app.client_secret_cifrado)
        # Si cambio JWT_SECRET_KEY no se puede descifrar: hay que ponerla otra vez
        if secreto:
            return Credenciales(app.client_id, secreto, propias=True)
        return None
    return spotify.credenciales_servidor()


def _desconectar(db: Session, user_id: int) -> None:
    """La conexion es de una app concreta: al cambiar de app hay que reconectar."""
    cuenta = db.get(SpotifyAccount, user_id)
    if cuenta is not None:
        db.delete(cuenta)


def guardar(db: Session, user: User, client_id: str, client_secret: str) -> None:
    client_id, client_secret = client_id.strip(), client_secret.strip()
    if not _FORMATO.match(client_id) or not _FORMATO.match(client_secret):
        raise SpotifyAppError(
            "El Client ID y el Client Secret son 32 letras y números cada uno. Cópialos otra vez."
        )
    if client_id.lower() == client_secret.lower():
        raise SpotifyAppError("Has puesto lo mismo en los dos campos.")
    # Antes de guardar, que Spotify los acepte
    spotify.comprobar_credenciales(Credenciales(client_id, client_secret))

    app = propia(db, user.id)
    if app is not None and app.client_id == client_id and _descifrar(app.client_secret_cifrado) == client_secret:
        return
    if app is None:
        app = SpotifyApp(user_id=user.id, client_id=client_id, client_secret_cifrado=_cifrar(client_secret))
        db.add(app)
    else:
        app.client_id = client_id
        app.client_secret_cifrado = _cifrar(client_secret)
    _desconectar(db, user.id)


def borrar(db: Session, user: User) -> None:
    app = propia(db, user.id)
    if app is not None:
        db.delete(app)
        _desconectar(db, user.id)
