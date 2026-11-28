"""Cada uno ve sus playlists y las que le comparten."""

from fastapi.testclient import TestClient

from tests.conftest import USER_PASSWORD, auth_headers, login
from tests.test_batches import headers
from tests.test_energy_export import crear_track


def pepe(client: TestClient) -> dict:
    return auth_headers(login(client, "dj_pepe", USER_PASSWORD)["access_token"])


def test_solo_las_suyas(client: TestClient, admin_user, normal_user) -> None:
    yo, otro = headers(client), pepe(client)
    mia = client.post("/crates", json={"name": "Warm-up"}, headers=yo).json()
    # El otro puede tener la suya con el mismo nombre
    suya = client.post("/crates", json={"name": "Warm-up"}, headers=otro)
    assert suya.status_code == 201

    assert [c["id"] for c in client.get("/crates", headers=otro).json()] == [suya.json()["id"]]
    assert client.get(f"/crates/{mia['id']}", headers=otro).status_code == 404
    assert client.get("/tracks", params={"crate_id": mia["id"]}, headers=otro).status_code == 404
    assert client.post(f"/crates/{mia['id']}/tracks", json={"track_id": 1}, headers=otro).status_code == 404
    assert client.delete(f"/crates/{mia['id']}", headers=otro).status_code == 404
    # Y el mismo nombre dos veces para uno mismo, no
    assert client.post("/crates", json={"name": "warm up"}, headers=yo).status_code == 409


def test_compartir(client: TestClient, admin_user, normal_user, fake_downloader) -> None:
    yo, otro = headers(client), pepe(client)
    cancion = crear_track(client, yo, "aaaaaaaaaa1", "Uno", fake_downloader)
    mia = client.post("/crates", json={"name": "Que cabron", "track_ids": [cancion]}, headers=yo).json()
    assert mia["is_owner"] and mia["shared_with"] == []

    candidatos = client.get("/crates/share-candidates", headers=yo).json()
    assert [c["username"] for c in candidatos] == ["dj_pepe"]
    r = client.put(f"/crates/{mia['id']}/shares", json={"user_ids": [normal_user.id]}, headers=yo)
    assert r.json()["shared_with"] == ["dj_pepe"]

    # Quien la recibe la ve, la escucha y la edita...
    vista = client.get(f"/crates/{mia['id']}", headers=otro).json()
    assert vista["owner_username"] == "enguillem" and not vista["is_owner"]
    assert [t["id"] for t in vista["tracks"]] == [cancion]
    otra = crear_track(client, otro, "aaaaaaaaaa2", "Dos", fake_downloader)
    assert client.post(f"/crates/{mia['id']}/tracks", json={"track_id": otra}, headers=otro).status_code == 200
    assert client.put(f"/tracks/{otra}/crate", json={"crate_id": mia["id"], "from_crate_id": None}, headers=otro).status_code == 200

    # ...pero no la renombra, ni la borra, ni la comparte
    assert client.patch(f"/crates/{mia['id']}", json={"name": "Mia"}, headers=otro).status_code == 403
    assert client.delete(f"/crates/{mia['id']}", headers=otro).status_code == 403
    assert client.put(f"/crates/{mia['id']}/shares", json={"user_ids": []}, headers=otro).status_code == 403

    # Dejar de compartirla
    client.put(f"/crates/{mia['id']}/shares", json={"user_ids": []}, headers=yo)
    assert client.get(f"/crates/{mia['id']}", headers=otro).status_code == 404


def test_usuario_que_no_existe(client: TestClient, admin_user) -> None:
    yo = headers(client)
    mia = client.post("/crates", json={"name": "X"}, headers=yo).json()
    assert client.put(f"/crates/{mia['id']}/shares", json={"user_ids": [9999]}, headers=yo).status_code == 400
