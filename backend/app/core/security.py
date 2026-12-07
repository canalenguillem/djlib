import base64
import hashlib
import secrets
import uuid
from datetime import timedelta
from typing import Any

import jwt
from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError, VerifyMismatchError

from app.core.config import settings
from app.core.time import to_epoch, utcnow

_hasher = PasswordHasher()

ACCESS_TOKEN_TYPE = "access"


def hash_password(password: str) -> str:
    return _hasher.hash(password)


def verify_password(password: str, password_hash: str) -> bool:
    try:
        return _hasher.verify(password_hash, password)
    except (VerifyMismatchError, VerificationError, InvalidHashError):
        return False


def create_access_token(user_id: int, role: str) -> tuple[str, int]:
    """Devuelve (token, segundos_hasta_expirar)."""
    now = utcnow()
    expires_delta = timedelta(minutes=settings.access_token_expire_minutes)
    payload: dict[str, Any] = {
        "sub": str(user_id),
        "role": role,
        "type": ACCESS_TOKEN_TYPE,
        "iat": int(to_epoch(now)),
        "exp": int(to_epoch(now + expires_delta)),
        "jti": uuid.uuid4().hex,
    }
    token = jwt.encode(payload, settings.jwt_secret_key, algorithm=settings.jwt_algorithm)
    return token, int(expires_delta.total_seconds())


def decode_access_token(token: str) -> dict[str, Any] | None:
    try:
        payload = jwt.decode(
            token, settings.jwt_secret_key, algorithms=[settings.jwt_algorithm]
        )
    except jwt.PyJWTError:
        return None
    if payload.get("type") != ACCESS_TOKEN_TYPE:
        return None
    return payload


def generate_refresh_token() -> tuple[str, str]:
    """Devuelve (token_en_claro, hash). En la base de datos solo guardamos el
    hash, igual que con una contrasena: si alguien lee la tabla no obtiene
    credenciales utilizables."""
    raw = secrets.token_urlsafe(48)
    return raw, hash_refresh_token(raw)


def hash_refresh_token(raw: str) -> str:
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


MEDIA_TOKEN_TYPE = "podcast-audio"
MEDIA_TOKEN_HOURS = 12


def create_media_token(user_id: int, episode_id: int) -> str:
    """Pase para oir UN episodio desde <audio src>, donde el navegador no puede
    mandar la cabecera con la sesion. Solo vale para ese fichero y caduca."""
    payload = {
        "sub": str(user_id),
        "ep": episode_id,
        "type": MEDIA_TOKEN_TYPE,
        "exp": int(to_epoch(utcnow() + timedelta(hours=MEDIA_TOKEN_HOURS))),
    }
    return jwt.encode(payload, settings.jwt_secret_key, algorithm=settings.jwt_algorithm)


def decode_media_token(token: str, episode_id: int) -> int | None:
    """El usuario al que se le dio el pase, o None si no vale para ese episodio."""
    try:
        payload = jwt.decode(token, settings.jwt_secret_key, algorithms=[settings.jwt_algorithm])
        if payload.get("type") != MEDIA_TOKEN_TYPE or payload.get("ep") != episode_id:
            return None
        return int(payload["sub"])
    except (jwt.PyJWTError, KeyError, TypeError, ValueError):
        return None


APP_LOGIN_TOKEN_TYPE = "app-login"
APP_LOGIN_MINUTES = 3


def app_login_challenge(verifier: str) -> str:
    """El reto que la app manda al navegador: el hash de un secreto que solo
    ella conoce (como PKCE)."""
    resumen = hashlib.sha256(verifier.encode("ascii", errors="replace")).digest()
    return base64.urlsafe_b64encode(resumen).rstrip(b"=").decode("ascii")


def create_app_login_code(user_id: int, challenge: str) -> str:
    """Codigo con el que la app movil termina de entrar despues de identificarse
    en el navegador. Viaja por un enlace que otra app podria interceptar, asi
    que solo sirve junto al secreto de la app que lo pidio, y caduca enseguida."""
    payload = {
        "sub": str(user_id),
        "ch": challenge,
        "type": APP_LOGIN_TOKEN_TYPE,
        "exp": int(to_epoch(utcnow() + timedelta(minutes=APP_LOGIN_MINUTES))),
    }
    return jwt.encode(payload, settings.jwt_secret_key, algorithm=settings.jwt_algorithm)


def redeem_app_login_code(code: str, verifier: str) -> int | None:
    """El usuario del codigo, o None si no vale o el secreto no es el suyo."""
    try:
        payload = jwt.decode(code, settings.jwt_secret_key, algorithms=[settings.jwt_algorithm])
        if payload.get("type") != APP_LOGIN_TOKEN_TYPE:
            return None
        if not secrets.compare_digest(str(payload["ch"]), app_login_challenge(verifier)):
            return None
        return int(payload["sub"])
    except (jwt.PyJWTError, KeyError, TypeError, ValueError):
        return None
