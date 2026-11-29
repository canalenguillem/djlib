"""La app de Spotify de cada usuario (Client ID y Secret propios)."""

import pytest
from fastapi.testclient import TestClient

from app.core.config import settings
from app.models.spotify import SpotifyAccount, SpotifyApp
from app.services import spotify
from app.services.spotify import SpotifyCredencialesMal
from tests.conftest import ADMIN_PASSWORD, USER_PASSWORD, TestingSessionLocal, auth_headers, login

ID = "a" * 32
SECRETO = "b" * 32


def headers(client: TestClient) -> dict[str, str]:
    return auth_headers(login(client, "enguillem", ADMIN_PASSWORD)["access_token"])


@pytest.fixture
def spotify_acepta(monkeypatch) -> list:
    """Spotify acepta cualquier par salvo el que lleva ceros; se apunta cuales se comprueban."""
    comprobadas: list = []

    def comprobar(cred) -> None:
        comprobadas.append(cred)
        if cred.client_id.startswith("0"):
            raise SpotifyCredencialesMal("Spotify no acepta ese Client ID y Client Secret.")

    monkeypatch.setattr(spotify, "comprobar_credenciales", comprobar)
    monkeypatch.setattr(settings, "spotify_redirect_uri", "https://ejemplo/api/spotify/callback")
    return comprobadas


def test_sin_app_propia_ni_del_servidor_no_se_puede_conectar(client: TestClient, admin_user, spotify_acepta) -> None:
    estado = client.get("/spotify/status", headers=headers(client)).json()
    assert estado["enabled"] is False
    assert estado["redirect_uri"] == "https://ejemplo/api/spotify/callback"
    respuesta = client.post("/spotify/authorize", headers=headers(client))
    assert respuesta.status_code == 503
    assert "Client ID" in respuesta.json()["detail"]


def test_guardar_la_app_propia_y_conectar_con_ella(client: TestClient, admin_user, spotify_acepta) -> None:
    h = headers(client)
    estado = client.put("/spotify/app", headers=h, json={"client_id": f" {ID} ", "client_secret": SECRETO}).json()
    assert estado["enabled"] is True
    assert estado["own_app"] is True
    assert estado["own_client_id"] == ID
    assert spotify_acepta[0].client_id == ID  # se comprueba con Spotify antes de guardar
    url = client.post("/spotify/authorize", headers=h).json()["url"]
    assert f"client_id={ID}" in url


def test_el_secreto_se_guarda_cifrado(client: TestClient, admin_user, spotify_acepta) -> None:
    client.put("/spotify/app", headers=headers(client), json={"client_id": ID, "client_secret": SECRETO})
    with TestingSessionLocal() as db:
        app = db.get(SpotifyApp, admin_user.id)
        assert app is not None
        assert SECRETO not in app.client_secret_cifrado


def test_un_par_que_spotify_no_acepta_no_se_guarda(client: TestClient, admin_user, spotify_acepta) -> None:
    respuesta = client.put("/spotify/app", headers=headers(client), json={"client_id": "0" * 32, "client_secret": SECRETO})
    assert respuesta.status_code == 400
    assert "no acepta" in respuesta.json()["detail"]
    with TestingSessionLocal() as db:
        assert db.get(SpotifyApp, admin_user.id) is None


@pytest.mark.parametrize("client_id,secreto", [("corto", SECRETO), (ID, "z" * 32), (ID, ID)])
def test_formato_incorrecto(client: TestClient, admin_user, spotify_acepta, client_id, secreto) -> None:
    respuesta = client.put("/spotify/app", headers=headers(client), json={"client_id": client_id, "client_secret": secreto})
    assert respuesta.status_code == 400
    assert spotify_acepta == []  # ni se pregunta a Spotify


def test_cambiar_de_app_desconecta_la_cuenta(client: TestClient, admin_user, spotify_acepta) -> None:
    """La conexion es de la app con la que se hizo: con otra hay que reconectar."""
    with TestingSessionLocal() as db:
        db.add(SpotifyAccount(user_id=admin_user.id, refresh_token="r"))
        db.commit()
    estado = client.put("/spotify/app", headers=headers(client), json={"client_id": ID, "client_secret": SECRETO}).json()
    assert estado["connected"] is False


def test_quitar_la_app_propia_vuelve_a_la_del_servidor(
    client: TestClient, admin_user, spotify_acepta, monkeypatch
) -> None:
    monkeypatch.setattr(settings, "spotify_client_id", "c" * 32)
    monkeypatch.setattr(settings, "spotify_client_secret", "d" * 32)
    h = headers(client)
    client.put("/spotify/app", headers=h, json={"client_id": ID, "client_secret": SECRETO})
    estado = client.delete("/spotify/app", headers=h).json()
    assert estado["own_app"] is False
    assert estado["server_app"] is True
    assert estado["enabled"] is True
    assert "client_id=" + "c" * 32 in client.post("/spotify/authorize", headers=h).json()["url"]


def test_la_app_de_otro_no_se_usa(client: TestClient, admin_user, normal_user, spotify_acepta) -> None:
    client.put("/spotify/app", headers=headers(client), json={"client_id": ID, "client_secret": SECRETO})
    otro = auth_headers(login(client, normal_user.username, USER_PASSWORD)["access_token"])
    estado = client.get("/spotify/status", headers=otro).json()
    assert estado["own_app"] is False
    assert estado["enabled"] is False


def test_renovar_usa_la_app_del_usuario(admin_user, spotify_acepta, monkeypatch) -> None:
    from app.services import spotify_app

    usadas: list = []

    def renovar(refresh, cred):
        usadas.append(cred)
        return spotify.Tokens("nuevo", refresh, 3600, None)

    monkeypatch.setattr(spotify, "refresh_tokens", renovar)
    with TestingSessionLocal() as db:
        db.add(SpotifyApp(user_id=admin_user.id, client_id=ID, client_secret_cifrado=spotify_app._cifrar(SECRETO)))
        cuenta = SpotifyAccount(user_id=admin_user.id, refresh_token="r")
        db.add(cuenta)
        db.commit()
        from app.api.routers.spotify import _access_token

        assert _access_token(db, cuenta) == "nuevo"
    assert usadas[0].client_id == ID and usadas[0].client_secret == SECRETO and usadas[0].propias
