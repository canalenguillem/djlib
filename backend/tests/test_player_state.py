"""La cola del reproductor se guarda para seguir donde se dejo."""

from fastapi.testclient import TestClient

from tests.conftest import USER_PASSWORD, auth_headers, login
from tests.test_batches import headers
from tests.test_energy_export import crear_track


def test_guardar_y_recuperar(client: TestClient, admin_user, normal_user, fake_downloader) -> None:
    h = headers(client)
    assert client.get("/me/player", headers=h).json() is None
    ids = [crear_track(client, h, f"aaaaaaaaaa{i}", f"T{i}", fake_downloader) for i in range(3)]

    r = client.put(
        "/me/player",
        json={"track_ids": ids, "orden": [2, 0, 1], "puesto": 1, "posicion": 73.5, "origen": "Warm-up", "aleatorio": True},
        headers=h,
    )
    assert r.status_code == 204
    estado = client.get("/me/player", headers=h).json()
    assert [t["id"] for t in estado["tracks"]] == ids
    assert estado["orden"] == [2, 0, 1] and estado["puesto"] == 1
    assert estado["posicion"] == 73.5 and estado["origen"] == "Warm-up" and estado["aleatorio"]

    # Cada uno tiene la suya
    otro = auth_headers(login(client, "dj_pepe", USER_PASSWORD)["access_token"])
    assert client.get("/me/player", headers=otro).json() is None

    # Si se borra la que sonaba, sigue por la siguiente de la cola
    client.delete(f"/tracks/{ids[0]}", headers=h)
    estado = client.get("/me/player", headers=h).json()
    assert [t["id"] for t in estado["tracks"]] == ids[1:]
    assert estado["orden"] == [1, 0]
    # En la cola iban T2, T0 (sonando), T1: sigue T1
    assert estado["tracks"][estado["orden"][estado["puesto"]]]["id"] == ids[1]
    assert estado["posicion"] == 0


def test_estado_incoherente(client: TestClient, admin_user) -> None:
    h = headers(client)
    r = client.put("/me/player", json={"track_ids": [1, 2], "orden": [0, 0], "puesto": 0}, headers=h)
    assert r.status_code == 422
