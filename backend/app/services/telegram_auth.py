"""Entrar desde la Mini App de Telegram.

Telegram pasa a la web que abre dentro del chat un texto (`initData`) con quien
la abre, firmado con el token del bot. Aqui se comprueba esa firma: quien no
tenga el token no puede hacerse pasar por otro. Igual que con Google, solo
sirve para entrar con una cuenta que ya existe: cada usuario vincula antes su
Telegram desde "Mi cuenta", con un enlace de un solo uso."""

import hashlib
import hmac
import json
import secrets
import time
from dataclasses import dataclass
from datetime import timedelta
from urllib.parse import parse_qsl

from sqlalchemy import select
from sqlalchemy.orm import Session

from app.core.config import settings
from app.core.time import utcnow
from app.models.user import User

# Un reloj algo adelantado en los servidores de Telegram no es un ataque
RELOJ_MARGEN_SEGUNDOS = 60


class TelegramAuthError(Exception):
    pass


@dataclass(frozen=True)
class TelegramLogin:
    telegram_id: int
    # Lo que venia en el enlace t.me/<bot>?startapp=...: el codigo para vincular
    start_param: str | None


def configurado() -> bool:
    return bool(settings.telegram_bot_token and settings.telegram_bot_username)


def verify_init_data(init_data: str) -> TelegramLogin:
    """Quien abre la Mini App, o TelegramAuthError si la firma no vale."""
    if not configurado():
        raise TelegramAuthError("Entrar con Telegram no esta configurado.")
    invalido = TelegramAuthError("Los datos de Telegram no son validos.")
    try:
        campos = dict(parse_qsl(init_data, keep_blank_values=True, strict_parsing=True))
    except ValueError as exc:
        raise invalido from exc
    firma = campos.pop("hash", "")
    if not firma or not campos:
        raise invalido

    # Asi lo define Telegram: los campos ordenados, uno por linea, firmados con
    # una clave que sale del token del bot
    texto = "\n".join(f"{clave}={valor}" for clave, valor in sorted(campos.items()))
    clave = hmac.new(b"WebAppData", settings.telegram_bot_token.encode(), hashlib.sha256).digest()
    esperada = hmac.new(clave, texto.encode(), hashlib.sha256).hexdigest()
    if not hmac.compare_digest(esperada, firma.lower()):
        raise invalido

    try:
        fecha = int(campos["auth_date"])
        usuario = json.loads(campos["user"])
        telegram_id = int(usuario["id"])
    except (KeyError, TypeError, ValueError) as exc:
        raise invalido from exc
    # Sin caducidad, unos datos copiados una vez valdrian para siempre
    edad = time.time() - fecha
    if edad > settings.telegram_auth_max_age_seconds or edad < -RELOJ_MARGEN_SEGUNDOS:
        raise TelegramAuthError("Los datos de Telegram han caducado. Cierra la app y vuelve a abrirla.")
    if usuario.get("is_bot"):
        raise invalido
    return TelegramLogin(telegram_id=telegram_id, start_param=campos.get("start_param") or None)


# --- Vincular una cuenta ----------------------------------------------------


def _hash(codigo: str) -> str:
    return hashlib.sha256(codigo.encode()).hexdigest()


def link_url(codigo: str) -> str:
    return f"https://t.me/{settings.telegram_bot_username}?startapp={codigo}"


def issue_link_code(user: User) -> str:
    """Codigo de un solo uso. Se guarda solo su hash, como los refresh tokens;
    pedir otro anula el anterior."""
    codigo = secrets.token_urlsafe(24)
    user.telegram_link_hash = _hash(codigo)
    user.telegram_link_expires_at = utcnow() + timedelta(minutes=settings.telegram_link_minutes)
    return codigo


def get_by_telegram_id(db: Session, telegram_id: int) -> User | None:
    return db.scalar(select(User).where(User.telegram_id == telegram_id))


def redeem_link_code(db: Session, codigo: str, telegram_id: int) -> User | None:
    """Vincula ese Telegram a la cuenta que pidio el codigo. None si el codigo
    no existe, ya se uso o ha caducado."""
    user = db.scalar(select(User).where(User.telegram_link_hash == _hash(codigo)))
    if user is None:
        return None
    caducado = user.telegram_link_expires_at is None or user.telegram_link_expires_at <= utcnow()
    user.telegram_link_hash = None
    user.telegram_link_expires_at = None
    if caducado:
        return None
    # Un Telegram abre una sola cuenta: si estaba en otra, se muda a esta
    anterior = get_by_telegram_id(db, telegram_id)
    if anterior is not None and anterior.id != user.id:
        anterior.telegram_id = None
        db.flush()
    user.telegram_id = telegram_id
    return user


def unlink(user: User) -> None:
    user.telegram_id = None
    user.telegram_link_hash = None
    user.telegram_link_expires_at = None
