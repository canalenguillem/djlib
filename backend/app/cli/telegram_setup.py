"""Deja el bot de Telegram listo: comprueba el token y pone en el chat el boton
que abre la Mini App. Idempotente: se puede repetir.

El token se toma de TELEGRAM_BOT_TOKEN; nunca esta en el codigo.
Uso:  python -m app.cli.telegram_setup
"""

import sys

import httpx

from app.core.config import settings


def _llamar(metodo: str, datos: dict | None = None) -> dict:
    respuesta = httpx.post(
        f"https://api.telegram.org/bot{settings.telegram_bot_token}/{metodo}",
        json=datos or {},
        timeout=settings.telegram_timeout_seconds,
    )
    cuerpo = respuesta.json()
    if not cuerpo.get("ok"):
        raise RuntimeError(cuerpo.get("description") or f"error {respuesta.status_code}")
    return cuerpo["result"]


def main() -> int:
    if not settings.telegram_bot_token:
        print("[telegram] ERROR: falta TELEGRAM_BOT_TOKEN en el entorno (.env).", file=sys.stderr)
        return 1
    if not settings.telegram_webapp_url.startswith("https://"):
        print("[telegram] ERROR: TELEGRAM_WEBAPP_URL tiene que ser una direccion https.", file=sys.stderr)
        return 1
    try:
        bot = _llamar("getMe")
        nombre = bot["username"]
        _llamar(
            "setChatMenuButton",
            {
                "menu_button": {
                    "type": "web_app",
                    "text": "Abrir",
                    "web_app": {"url": settings.telegram_webapp_url},
                }
            },
        )
        _llamar(
            "setMyDescription",
            {"description": "Tu biblioteca de DJ Library: playlists y podcasts dentro de Telegram."},
        )
    except (httpx.HTTPError, RuntimeError, ValueError, KeyError) as exc:
        # Sin el texto de httpx: lleva la direccion, y con ella el token
        motivo = str(exc) if isinstance(exc, RuntimeError) else type(exc).__name__
        print(f"[telegram] ERROR: Telegram no ha aceptado la peticion ({motivo}).", file=sys.stderr)
        return 1

    print(f"[telegram] El token vale: es el bot @{nombre}.")
    print(f"[telegram] Boton del chat puesto: abre {settings.telegram_webapp_url}")
    if nombre.lower() != settings.telegram_bot_username.lower():
        print(
            f"[telegram] AVISO: TELEGRAM_BOT_USERNAME vale '{settings.telegram_bot_username}' "
            f"y deberia ser '{nombre}'. Corrigelo en .env y vuelve a desplegar.",
            file=sys.stderr,
        )
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
