from fastapi.testclient import TestClient

from app.core.config import settings
from app.core.rate_limit import login_rate_limiter
from tests.conftest import ADMIN_PASSWORD, USER_PASSWORD, auth_headers, login


def test_login_correcto_devuelve_par_de_tokens(client: TestClient, admin_user) -> None:
    data = login(client, "enguillem", ADMIN_PASSWORD)
    assert data["access_token"]
    assert data["refresh_token"]
    assert data["token_type"] == "bearer"
    assert data["expires_in"] == settings.access_token_expire_minutes * 60


def test_login_con_el_correo_en_vez_del_usuario(client: TestClient, admin_user) -> None:
    for correo in ("admin@example.com", " Admin@Example.com "):
        assert login(client, correo, ADMIN_PASSWORD)["access_token"]
    respuesta = client.post(
        "/auth/login", json={"username": "admin@example.com", "password": "noEsLaBuena123"}
    )
    assert respuesta.status_code == 401


def test_login_con_contrasena_incorrecta(client: TestClient, admin_user) -> None:
    response = client.post(
        "/auth/login", json={"username": "enguillem", "password": "noEsLaBuena123"}
    )
    assert response.status_code == 401


def test_login_con_usuario_inexistente(client: TestClient) -> None:
    response = client.post(
        "/auth/login", json={"username": "fantasma", "password": "loQueSea1234"}
    )
    assert response.status_code == 401


def test_login_de_usuario_desactivado(client: TestClient, normal_user, db) -> None:
    from app.models.user import User

    user = db.get(User, normal_user.id)
    user.is_active = False
    db.commit()

    response = client.post(
        "/auth/login", json={"username": "dj_pepe", "password": USER_PASSWORD}
    )
    assert response.status_code == 401


def test_rate_limit_tras_varios_fallos(client: TestClient, admin_user) -> None:
    login_rate_limiter.clear()
    for _ in range(settings.login_rate_limit_attempts):
        response = client.post(
            "/auth/login", json={"username": "enguillem", "password": "malaClave123"}
        )
        assert response.status_code == 401

    bloqueado = client.post(
        "/auth/login", json={"username": "enguillem", "password": ADMIN_PASSWORD}
    )
    assert bloqueado.status_code == 429
    assert "Retry-After" in bloqueado.headers


def test_me_sin_token_es_401(client: TestClient) -> None:
    assert client.get("/auth/me").status_code == 401


def test_me_con_token_invalido_es_401(client: TestClient) -> None:
    response = client.get("/auth/me", headers=auth_headers("esto.no.es.un.jwt"))
    assert response.status_code == 401


def test_me_devuelve_el_usuario_autenticado(client: TestClient, admin_user) -> None:
    tokens = login(client, "enguillem", ADMIN_PASSWORD)
    response = client.get("/auth/me", headers=auth_headers(tokens["access_token"]))
    assert response.status_code == 200
    body = response.json()
    assert body["username"] == "enguillem"
    assert body["role"] == "admin"
    assert "password_hash" not in body


def test_refresh_mantiene_el_token_y_se_puede_repetir(client: TestClient, admin_user) -> None:
    tokens = login(client, "enguillem", ADMIN_PASSWORD)

    # Aunque la respuesta de una renovacion se pierda, el mismo token sigue valiendo
    for _ in range(3):
        renovado = client.post("/auth/refresh", json={"refresh_token": tokens["refresh_token"]})
        assert renovado.status_code == 200
        nuevos = renovado.json()
        assert nuevos["refresh_token"] == tokens["refresh_token"]
        cabecera = {"Authorization": f"Bearer {nuevos['access_token']}"}
        assert client.get("/auth/me", headers=cabecera).status_code == 200


def test_refresh_alarga_el_plazo_de_la_sesion(client: TestClient, admin_user, db) -> None:
    from datetime import timedelta

    from app.core.time import utcnow
    from app.models.refresh_token import RefreshToken

    tokens = login(client, "enguillem", ADMIN_PASSWORD)
    guardado = db.query(RefreshToken).one()
    guardado.expires_at = utcnow() + timedelta(hours=1)
    db.commit()

    assert (
        client.post("/auth/refresh", json={"refresh_token": tokens["refresh_token"]}).status_code
        == 200
    )
    db.refresh(guardado)
    assert guardado.expires_at > utcnow() + timedelta(days=365)


def test_logout_revoca_el_refresh_token(client: TestClient, admin_user) -> None:
    tokens = login(client, "enguillem", ADMIN_PASSWORD)
    assert (
        client.post("/auth/logout", json={"refresh_token": tokens["refresh_token"]}).status_code
        == 204
    )
    assert (
        client.post("/auth/refresh", json={"refresh_token": tokens["refresh_token"]}).status_code
        == 401
    )


def test_cambio_de_contrasena_con_actual_incorrecta(client: TestClient, admin_user) -> None:
    tokens = login(client, "enguillem", ADMIN_PASSWORD)
    response = client.patch(
        "/auth/me/password",
        json={"current_password": "meLaInvento123", "new_password": "NuevaClave1234"},
        headers=auth_headers(tokens["access_token"]),
    )
    assert response.status_code == 400


def test_cambio_de_contrasena_demasiado_corta(client: TestClient, admin_user) -> None:
    tokens = login(client, "enguillem", ADMIN_PASSWORD)
    response = client.patch(
        "/auth/me/password",
        json={"current_password": ADMIN_PASSWORD, "new_password": "corta"},
        headers=auth_headers(tokens["access_token"]),
    )
    assert response.status_code == 400


def test_cambio_de_contrasena_correcto(client: TestClient, admin_user) -> None:
    tokens = login(client, "enguillem", ADMIN_PASSWORD)
    nueva = "OtraClaveMejor2024"

    response = client.patch(
        "/auth/me/password",
        json={"current_password": ADMIN_PASSWORD, "new_password": nueva},
        headers=auth_headers(tokens["access_token"]),
    )
    assert response.status_code == 200
    nuevos = response.json()

    # El par devuelto sirve, el refresh anterior ya no, y la clave vieja falla.
    assert (
        client.get("/auth/me", headers=auth_headers(nuevos["access_token"])).status_code == 200
    )
    assert (
        client.post("/auth/refresh", json={"refresh_token": tokens["refresh_token"]}).status_code
        == 401
    )
    assert (
        client.post(
            "/auth/login", json={"username": "enguillem", "password": ADMIN_PASSWORD}
        ).status_code
        == 401
    )
    login(client, "enguillem", nueva)


def test_cambio_de_contrasena_invalida_el_access_token_anterior(
    client: TestClient, admin_user
) -> None:
    tokens = login(client, "enguillem", ADMIN_PASSWORD)
    import time

    time.sleep(1.1)  # el corte se compara con precision de segundos
    client.patch(
        "/auth/me/password",
        json={"current_password": ADMIN_PASSWORD, "new_password": "OtraClaveMejor2024"},
        headers=auth_headers(tokens["access_token"]),
    )
    response = client.get("/auth/me", headers=auth_headers(tokens["access_token"]))
    assert response.status_code == 401


def test_actualizar_email_propio(client: TestClient, normal_user) -> None:
    tokens = login(client, "dj_pepe", USER_PASSWORD)
    response = client.patch(
        "/auth/me/email",
        json={"email": "pepe@example.com"},
        headers=auth_headers(tokens["access_token"]),
    )
    assert response.status_code == 200
    assert response.json()["email"] == "pepe@example.com"


def test_email_duplicado_da_conflicto(client: TestClient, admin_user, normal_user) -> None:
    tokens = login(client, "dj_pepe", USER_PASSWORD)
    response = client.patch(
        "/auth/me/email",
        json={"email": admin_user.email},
        headers=auth_headers(tokens["access_token"]),
    )
    assert response.status_code == 409


# --- Entrar con Google desde la app movil ------------------------------------

SECRETO_APP = "s" * 43


def _google_de_mentira(monkeypatch, correo: str) -> None:
    from app.services import google_auth

    monkeypatch.setattr(google_auth, "verify_id_token", lambda credential: correo)


def _codigo_app(client: TestClient, secreto: str = SECRETO_APP):
    from app.core.security import app_login_challenge

    return client.post(
        "/auth/google/app",
        json={"credential": "token-de-google", "challenge": app_login_challenge(secreto)},
    )


def test_app_entra_con_google_por_el_navegador(client: TestClient, admin_user, monkeypatch) -> None:
    _google_de_mentira(monkeypatch, "admin@example.com")
    codigo = _codigo_app(client)
    assert codigo.status_code == 200

    entrada = client.post(
        "/auth/app", json={"code": codigo.json()["code"], "verifier": SECRETO_APP}
    )
    assert entrada.status_code == 200
    cabecera = {"Authorization": f"Bearer {entrada.json()['access_token']}"}
    assert client.get("/auth/me", headers=cabecera).json()["username"] == "enguillem"


def test_el_codigo_de_la_app_no_vale_sin_su_secreto(client: TestClient, admin_user, monkeypatch) -> None:
    _google_de_mentira(monkeypatch, "admin@example.com")
    codigo = _codigo_app(client).json()["code"]

    otro = client.post("/auth/app", json={"code": codigo, "verifier": "x" * 43})
    assert otro.status_code == 401
    # Tampoco vale como token de sesion
    assert client.get("/auth/me", headers={"Authorization": f"Bearer {codigo}"}).status_code == 401


def test_el_codigo_de_la_app_caduca(client: TestClient, admin_user, monkeypatch) -> None:
    from app.core import security

    _google_de_mentira(monkeypatch, "admin@example.com")
    monkeypatch.setattr(security, "APP_LOGIN_MINUTES", -1)
    codigo = _codigo_app(client).json()["code"]
    assert (
        client.post("/auth/app", json={"code": codigo, "verifier": SECRETO_APP}).status_code == 401
    )


def test_app_con_google_de_una_cuenta_sin_aprobar(client: TestClient, monkeypatch) -> None:
    _google_de_mentira(monkeypatch, "nuevo@example.com")
    assert _codigo_app(client).status_code == 403


def test_el_reto_se_calcula_como_en_la_app() -> None:
    # El ejemplo de la RFC 7636 (PKCE), el mismo que comprueba el test de Android
    from app.core.security import app_login_challenge

    assert (
        app_login_challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")
        == "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
    )
