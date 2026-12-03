import hashlib
import hmac
import json
import time
from datetime import timedelta
from urllib.parse import urlencode

import pytest
from fastapi.testclient import TestClient

from app.core.config import settings
from app.core.time import utcnow
from app.models.user import User
from tests.conftest import ADMIN_PASSWORD, USER_PASSWORD, auth_headers, login

TOKEN = "123456:token-de-prueba"
BOT = "djlib_prueba_bot"
TELEGRAM_ID = 5_000_000_001  # no cabe en 32 bits, como los ids nuevos


@pytest.fixture(autouse=True)
def telegram(monkeypatch):
    monkeypatch.setattr(settings, "telegram_bot_token", TOKEN)
    monkeypatch.setattr(settings, "telegram_bot_username", BOT)


def init_data(token: str = TOKEN, telegram_id: int = TELEGRAM_ID, start_param: str | None = None, **cambios) -> str:
    """Lo que Telegram le pasa a la Mini App, firmado como lo firma Telegram."""
    campos = {
        "auth_date": str(int(time.time())),
        "query_id": "AAF-prueba",
        "user": json.dumps({"id": telegram_id, "first_name": "Guillem", "username": "enguillem"}),
    }
    if start_param:
        campos["start_param"] = start_param
    campos.update({k: v for k, v in cambios.items()})
    texto = "\n".join(f"{k}={v}" for k, v in sorted(campos.items()))
    clave = hmac.new(b"WebAppData", token.encode(), hashlib.sha256).digest()
    campos["hash"] = hmac.new(clave, texto.encode(), hashlib.sha256).hexdigest()
    return urlencode(campos)


def entrar(client: TestClient, datos: str):
    return client.post("/auth/telegram", json={"init_data": datos})


def pedir_codigo(client: TestClient, username: str, password: str) -> str:
    acceso = login(client, username, password)["access_token"]
    respuesta = client.post("/auth/me/telegram", headers=auth_headers(acceso))
    assert respuesta.status_code == 200, respuesta.text
    url = respuesta.json()["url"]
    assert url.startswith(f"https://t.me/{BOT}?startapp=")
    return url.split("startapp=")[1]


def test_config_dice_el_bot(client: TestClient, monkeypatch) -> None:
    assert client.get("/auth/config").json()["telegram_bot"] == BOT
    monkeypatch.setattr(settings, "telegram_bot_token", "")
    assert client.get("/auth/config").json()["telegram_bot"] is None


def test_vincular_y_entrar(client: TestClient, admin_user) -> None:
    codigo = pedir_codigo(client, "enguillem", ADMIN_PASSWORD)
    # Los caracteres que admite un enlace t.me/...?startapp=
    assert codigo.replace("-", "").replace("_", "").isalnum() and len(codigo) <= 64

    respuesta = entrar(client, init_data(start_param=codigo))
    assert respuesta.status_code == 200, respuesta.text
    me = client.get("/auth/me", headers=auth_headers(respuesta.json()["access_token"])).json()
    assert me["username"] == "enguillem"
    assert me["telegram_linked"] is True

    # Ya vinculado, entra sin codigo, y tambien si reabre el enlace viejo
    assert entrar(client, init_data()).status_code == 200
    assert entrar(client, init_data(start_param=codigo)).status_code == 200


def test_telegram_sin_vincular_no_entra_ni_crea_usuario(client: TestClient, admin_user, db) -> None:
    respuesta = entrar(client, init_data())
    assert respuesta.status_code == 404
    assert "Mi cuenta" in respuesta.json()["detail"]
    assert db.query(User).count() == 1


def test_el_codigo_vale_una_sola_vez(client: TestClient, admin_user) -> None:
    codigo = pedir_codigo(client, "enguillem", ADMIN_PASSWORD)
    assert entrar(client, init_data(start_param=codigo)).status_code == 200
    # Otro Telegram con el mismo enlace no se queda la cuenta
    assert entrar(client, init_data(telegram_id=777, start_param=codigo)).status_code == 404


def test_pedir_otro_codigo_anula_el_anterior(client: TestClient, admin_user) -> None:
    viejo = pedir_codigo(client, "enguillem", ADMIN_PASSWORD)
    nuevo = pedir_codigo(client, "enguillem", ADMIN_PASSWORD)
    assert entrar(client, init_data(start_param=viejo)).status_code == 404
    assert entrar(client, init_data(start_param=nuevo)).status_code == 200


def test_codigo_caducado(client: TestClient, admin_user, db) -> None:
    codigo = pedir_codigo(client, "enguillem", ADMIN_PASSWORD)
    usuario = db.get(User, admin_user.id)
    usuario.telegram_link_expires_at = utcnow() - timedelta(seconds=1)
    db.commit()
    respuesta = entrar(client, init_data(start_param=codigo))
    assert respuesta.status_code == 404
    assert "caducado" in respuesta.json()["detail"]


@pytest.mark.parametrize(
    "datos",
    [
        lambda: init_data(token="999:otro-bot"),
        lambda: init_data().replace("Guillem", "Otro"),
        lambda: init_data(auth_date=str(int(time.time()) - 2 * 86400)),
        lambda: init_data(auth_date=str(int(time.time()) + 3600)),
        lambda: init_data(user=json.dumps({"id": TELEGRAM_ID, "is_bot": True})),
        lambda: init_data(user="no-es-json"),
        lambda: "auth_date=1&user=%7B%7D",
        lambda: "basura",
    ],
    ids=["otro_bot", "manipulado", "caducado", "del_futuro", "es_un_bot", "usuario_roto", "sin_firma", "basura"],
)
def test_rechaza_datos_que_no_valen(client: TestClient, admin_user, db, datos) -> None:
    usuario = db.get(User, admin_user.id)
    usuario.telegram_id = TELEGRAM_ID
    db.commit()
    assert entrar(client, datos()).status_code == 401


def test_cambiar_el_id_rompe_la_firma(client: TestClient, admin_user, db) -> None:
    """Lo que importa: nadie entra como otro cambiando su id en los datos."""
    usuario = db.get(User, admin_user.id)
    usuario.telegram_id = TELEGRAM_ID
    db.commit()
    ajeno = init_data(telegram_id=777).replace("777", str(TELEGRAM_ID))
    assert entrar(client, ajeno).status_code == 401


def test_sin_configurar_no_entra_nadie(client: TestClient, admin_user, db, monkeypatch) -> None:
    usuario = db.get(User, admin_user.id)
    usuario.telegram_id = TELEGRAM_ID
    db.commit()
    datos = init_data()
    monkeypatch.setattr(settings, "telegram_bot_token", "")
    assert entrar(client, datos).status_code == 401
    acceso = login(client, "enguillem", ADMIN_PASSWORD)["access_token"]
    assert client.post("/auth/me/telegram", headers=auth_headers(acceso)).status_code == 503


def test_usuario_desactivado_no_entra(client: TestClient, admin_user, db) -> None:
    usuario = db.get(User, admin_user.id)
    usuario.telegram_id = TELEGRAM_ID
    usuario.is_active = False
    db.commit()
    assert entrar(client, init_data()).status_code == 403


def test_un_telegram_se_muda_de_cuenta(client: TestClient, admin_user, normal_user, db) -> None:
    assert entrar(client, init_data(start_param=pedir_codigo(client, "enguillem", ADMIN_PASSWORD))).status_code == 200
    respuesta = entrar(client, init_data(start_param=pedir_codigo(client, "dj_pepe", USER_PASSWORD)))
    assert respuesta.status_code == 200, respuesta.text
    me = client.get("/auth/me", headers=auth_headers(respuesta.json()["access_token"])).json()
    assert me["username"] == "dj_pepe"
    db.expire_all()
    assert db.get(User, admin_user.id).telegram_id is None


def test_desvincular(client: TestClient, admin_user) -> None:
    acceso = entrar(client, init_data(start_param=pedir_codigo(client, "enguillem", ADMIN_PASSWORD))).json()["access_token"]
    respuesta = client.delete("/auth/me/telegram", headers=auth_headers(acceso))
    assert respuesta.status_code == 200
    assert respuesta.json()["telegram_linked"] is False
    assert entrar(client, init_data()).status_code == 404


def test_vincular_pide_sesion(client: TestClient) -> None:
    assert client.post("/auth/me/telegram").status_code == 401
    assert client.delete("/auth/me/telegram").status_code == 401


def test_muchos_intentos_fallidos_bloquean(client: TestClient, admin_user) -> None:
    for _ in range(settings.login_rate_limit_attempts):
        assert entrar(client, init_data(token="999:otro-bot")).status_code == 401
    assert entrar(client, init_data()).status_code == 429
