from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from app.core.config import settings
from app.services import downloader, podcast_service
from app.services.downloader import ChannelListing, ChannelVideo, DownloadError
from tests.conftest import ADMIN_PASSWORD, USER_PASSWORD, TestingSessionLocal, auth_headers, login

CANAL = "https://www.youtube.com/@JuanSotoIvarsYtb"


class CanalFalso:
    """Un canal de YouTube de mentira: `videos` del mas nuevo al mas viejo."""

    def __init__(self, carpeta: Path) -> None:
        self.carpeta = carpeta
        self.videos = [self.video(n) for n in range(30, 0, -1)]
        self.pedidos: list[tuple[int, int]] = []
        self.bajados: list[str] = []
        self.error: Exception | None = None

    @staticmethod
    def video(n: int) -> ChannelVideo:
        return ChannelVideo(
            video_id=f"video{n:03d}",
            title=f"Episodio {n}",
            duration_seconds=3600,
            url=f"https://www.youtube.com/watch?v=video{n:03d}",
            thumbnail_url=None,
            published_at=1_700_000_000 + n * 86_400,
        )

    def channel_videos(self, url: str, desde: int = 1, hasta: int = 5) -> ChannelListing:
        if self.error is not None:
            raise self.error
        downloader.channel_videos_url(url)
        self.pedidos.append((desde, hasta))
        return ChannelListing(
            channel_id="UCeAE2Zs3xmDYlcs",
            title="Juan Soto Ivars",
            url=CANAL,
            avatar_url="https://yt3.googleusercontent.com/avatar.jpg",
            videos=self.videos[desde - 1 : hasta],
        )

    def download_podcast(self, video_id: str, destination_dir: Path):
        if self.error is not None:
            raise self.error
        self.bajados.append(video_id)
        destination_dir.mkdir(parents=True, exist_ok=True)
        fichero = destination_dir / f"{video_id}.mp3"
        fichero.write_bytes(b"ID3" + b"\x00" * 2000)
        return fichero, None


@pytest.fixture
def canal(tmp_path, monkeypatch) -> CanalFalso:
    falso = CanalFalso(tmp_path / "podcasts")
    monkeypatch.setattr(settings, "podcast_dir", str(falso.carpeta))
    monkeypatch.setattr(downloader, "channel_videos", falso.channel_videos)
    monkeypatch.setattr(downloader, "download_podcast", falso.download_podcast)
    return falso


def headers(client: TestClient) -> dict[str, str]:
    return auth_headers(login(client, "enguillem", ADMIN_PASSWORD)["access_token"])


def alta(client: TestClient, h: dict) -> dict:
    respuesta = client.post("/podcasts/channels", json={"url": CANAL}, headers=h)
    assert respuesta.status_code == 201, respuesta.text
    return respuesta.json()


def bajar_todo() -> None:
    while podcast_service.process_next(TestingSessionLocal):
        pass


def test_alta_deja_bajando_los_cinco_mas_nuevos(client, admin_user, canal) -> None:
    h = headers(client)
    detalle = alta(client, h)
    assert detalle["title"] == "Juan Soto Ivars"
    assert [e["title"] for e in detalle["episodes"]] == [f"Episodio {n}" for n in range(30, 25, -1)]
    assert {e["status"] for e in detalle["episodes"]} == {"pending"}
    assert canal.pedidos == [(1, 5)]

    bajar_todo()
    detalle = client.get(f"/podcasts/channels/{detalle['id']}", headers=h).json()
    assert {e["status"] for e in detalle["episodes"]} == {"ready"}
    assert len(canal.bajados) == 5
    assert detalle["unheard_count"] == 5
    assert all((canal.carpeta / f"{v}.mp3").exists() for v in canal.bajados)


def test_alta_dos_veces_no_duplica(client, admin_user, canal) -> None:
    h = headers(client)
    primero = alta(client, h)
    segundo = alta(client, h)
    assert segundo["id"] == primero["id"]
    assert len(client.get("/podcasts/channels", headers=h).json()) == 1


@pytest.mark.parametrize("mala", ["hola", "https://vimeo.com/canal", "https://www.youtube.com/watch?v=abc"])
def test_alta_con_algo_que_no_es_un_canal(client, admin_user, mala) -> None:
    respuesta = client.post("/podcasts/channels", json={"url": mala}, headers=headers(client))
    assert respuesta.status_code == 400
    assert "canal" in respuesta.json()["detail"]


@pytest.mark.parametrize(
    ("entrada", "salida"),
    [
        ("https://www.youtube.com/@JuanSotoIvarsYtb", "https://www.youtube.com/@JuanSotoIvarsYtb/videos"),
        ("https://youtube.com/@JuanSotoIvarsYtb/streams?x=1", "https://www.youtube.com/@JuanSotoIvarsYtb/videos"),
        ("@JuanSotoIvarsYtb", "https://www.youtube.com/@JuanSotoIvarsYtb/videos"),
        ("youtube.com/channel/UCeAE2Zs3xmDYlcs_-LAESRA", "https://www.youtube.com/channel/UCeAE2Zs3xmDYlcs_-LAESRA/videos"),
    ],
)
def test_direccion_de_los_videos(entrada, salida) -> None:
    assert downloader.channel_videos_url(entrada) == salida


def test_buscar_mas_lista_sin_bajar(client, admin_user, canal) -> None:
    h = headers(client)
    detalle = alta(client, h)
    bajar_todo()
    respuesta = client.post(f"/podcasts/channels/{detalle['id']}/more", headers=h).json()
    assert respuesta["added"] == 20
    assert canal.pedidos[-1] == (6, 25)
    episodios = respuesta["channel"]["episodes"]
    assert len(episodios) == 25
    assert [e["status"] for e in episodios] == ["ready"] * 5 + ["none"] * 20

    # Se baja el que se pida, y solo ese
    elegido = episodios[10]
    assert client.post(f"/podcasts/episodes/{elegido['id']}/download", headers=h).json()["status"] == "pending"
    bajar_todo()
    assert client.get(f"/podcasts/episodes/{elegido['id']}", headers=h).json()["status"] == "ready"
    assert len(canal.bajados) == 6

    # Quedan cinco mas y luego ninguno
    assert client.post(f"/podcasts/channels/{detalle['id']}/more", headers=h).json()["added"] == 5
    assert client.post(f"/podcasts/channels/{detalle['id']}/more", headers=h).json()["added"] == 0


def test_posicion_y_escuchado(client, admin_user, canal) -> None:
    h = headers(client)
    ep = alta(client, h)["episodes"][0]
    bajar_todo()
    ruta = f"/podcasts/episodes/{ep['id']}"

    a_medias = client.put(f"{ruta}/progress", json={"position_seconds": 1234.5}, headers=h).json()
    assert a_medias["position_seconds"] == 1234.5
    assert a_medias["listened"] is False
    assert client.get(ruta, headers=h).json()["position_seconds"] == 1234.5

    # Cerca del final se da por escuchado
    final = client.put(
        f"{ruta}/progress", json={"position_seconds": 3590, "duration_seconds": 3601.2}, headers=h
    ).json()
    assert final["listened"] is True

    # Y se puede desmarcar: vuelve al principio
    otra_vez = client.patch(ruta, json={"listened": False}, headers=h).json()
    assert otra_vez["listened"] is False and otra_vez["position_seconds"] == 0
    assert client.patch(ruta, json={"listened": True}, headers=h).json()["listened"] is True


def test_video_nuevo_avisa_y_se_baja(client, admin_user, canal) -> None:
    h = headers(client)
    detalle = alta(client, h)
    bajar_todo()
    assert client.get("/podcasts/news", headers=h).json()["count"] == 0

    canal.videos.insert(0, canal.video(31))
    ruta = f"/podcasts/channels/{detalle['id']}"
    actualizado = client.post(f"{ruta}/refresh", headers=h).json()
    # Solo es nuevo el 31: del 25 al 21 salen en el listado pero son viejos
    assert len(actualizado["episodes"]) == 6
    assert actualizado["new_count"] == 1
    nuevo = actualizado["episodes"][0]
    assert (nuevo["title"], nuevo["is_new"], nuevo["status"]) == ("Episodio 31", True, "pending")

    novedades = client.get("/podcasts/news", headers=h).json()
    assert novedades["count"] == 1
    assert novedades["episodes"][0]["channel_title"] == "Juan Soto Ivars"

    # Mirar otra vez no lo repite
    assert client.post(f"{ruta}/refresh", headers=h).json()["new_count"] == 1
    assert client.post("/podcasts/news/seen", headers=h).status_code == 204
    assert client.get("/podcasts/news", headers=h).json()["count"] == 0


def test_la_ronda_mira_los_canales_que_tocan(client, admin_user, canal, monkeypatch) -> None:
    h = headers(client)
    detalle = alta(client, h)
    canal.videos.insert(0, canal.video(31))
    # Recien dado de alta no le toca
    assert podcast_service.check_due(TestingSessionLocal) == 0
    monkeypatch.setattr(settings, "podcast_check_minutes", 0)
    assert podcast_service.check_due(TestingSessionLocal) == 1
    assert client.get(f"/podcasts/channels/{detalle['id']}", headers=h).json()["new_count"] == 1


def test_sin_bajar_solos_solo_avisa(client, admin_user, canal) -> None:
    h = headers(client)
    detalle = alta(client, h)
    ruta = f"/podcasts/channels/{detalle['id']}"
    assert client.patch(ruta, json={"auto_download": False}, headers=h).json()["auto_download"] is False
    canal.videos.insert(0, canal.video(31))
    nuevo = client.post(f"{ruta}/refresh", headers=h).json()["episodes"][0]
    assert (nuevo["is_new"], nuevo["status"]) == (True, "none")


def test_audio_con_sesion_con_pase_y_sin_nada(client, admin_user, canal) -> None:
    h = headers(client)
    episodios = alta(client, h)["episodes"]
    ep, otro = episodios[0], episodios[1]
    ruta = f"/podcasts/episodes/{ep['id']}/audio"
    assert client.get(ruta, headers=h).status_code == 409  # aun no esta
    bajar_todo()

    assert client.get(ruta).status_code == 401
    con_sesion = client.get(ruta, headers=h)
    assert con_sesion.status_code == 200 and con_sesion.headers["content-type"] == "audio/mpeg"

    con_pase = client.get(f"/podcasts/episodes/{ep['id']}/audio-url", headers=h).json()["path"]
    trozo = client.get(con_pase, headers={"Range": "bytes=0-9"})
    assert trozo.status_code == 206 and len(trozo.content) == 10
    # El pase de un episodio no abre otro, ni vale uno inventado
    pase = con_pase.split("?t=")[1]
    assert client.get(f"/podcasts/episodes/{otro['id']}/audio?t={pase}").status_code == 401
    assert client.get(f"{ruta}?t=inventado").status_code == 401


def test_quitar_la_descarga_y_borrar_el_canal(client, admin_user, canal) -> None:
    h = headers(client)
    detalle = alta(client, h)
    bajar_todo()
    ep = detalle["episodes"][0]
    fichero = canal.carpeta / f"{ep['video_id']}.mp3"
    assert fichero.exists()
    client.put(f"/podcasts/episodes/{ep['id']}/progress", json={"position_seconds": 50}, headers=h)

    quitado = client.delete(f"/podcasts/episodes/{ep['id']}/download", headers=h).json()
    assert quitado["status"] == "none" and quitado["position_seconds"] == 50
    assert not fichero.exists()

    assert client.delete(f"/podcasts/channels/{detalle['id']}", headers=h).status_code == 204
    assert client.get("/podcasts/channels", headers=h).json() == []
    assert list(canal.carpeta.glob("*.mp3")) == []


def test_cada_uno_sus_canales_y_el_mp3_se_comparte(client, admin_user, normal_user, canal) -> None:
    h = headers(client)
    mio = alta(client, h)
    bajar_todo()
    suyo_h = auth_headers(login(client, "dj_pepe", USER_PASSWORD)["access_token"])
    assert client.get("/podcasts/channels", headers=suyo_h).json() == []
    assert client.get(f"/podcasts/channels/{mio['id']}", headers=suyo_h).status_code == 404
    ep = mio["episodes"][0]
    assert client.get(f"/podcasts/episodes/{ep['id']}", headers=suyo_h).status_code == 404
    assert client.get(f"/podcasts/episodes/{ep['id']}/audio", headers=suyo_h).status_code == 404

    # El mismo canal para otro usuario no vuelve a bajar nada
    suyo = alta(client, suyo_h)
    assert suyo["id"] != mio["id"]
    bajar_todo()
    assert len(canal.bajados) == 5
    # Y si uno lo borra, al otro le sigue sonando
    client.delete(f"/podcasts/channels/{mio['id']}", headers=h)
    suyo_ep = client.get(f"/podcasts/channels/{suyo['id']}", headers=suyo_h).json()["episodes"][0]
    assert client.get(f"/podcasts/episodes/{suyo_ep['id']}/audio", headers=suyo_h).status_code == 200


def test_descarga_que_falla_se_puede_reintentar(client, admin_user, canal) -> None:
    h = headers(client)
    ep = alta(client, h)["episodes"][0]
    canal.error = DownloadError("El video es privado.")
    bajar_todo()
    fallado = client.get(f"/podcasts/episodes/{ep['id']}", headers=h).json()
    assert (fallado["status"], fallado["error_message"]) == ("error", "El video es privado.")
    canal.error = None
    assert client.post(f"/podcasts/episodes/{ep['id']}/download", headers=h).json()["status"] == "pending"
    bajar_todo()
    assert client.get(f"/podcasts/episodes/{ep['id']}", headers=h).json()["status"] == "ready"


def test_sin_el_menu_no_se_entra(client, admin_user, normal_user, db) -> None:
    from app.models.user import User

    usuario = db.get(User, normal_user.id)
    usuario.menus = ["library"]
    db.commit()
    h = auth_headers(login(client, "dj_pepe", USER_PASSWORD)["access_token"])
    assert client.get("/podcasts/channels", headers=h).status_code == 403


def test_marcado_como_escuchado_no_se_descarga(client, admin_user, canal) -> None:
    h = headers(client)
    episodios = alta(client, h)["episodes"]
    oido = episodios[0]
    marcado = client.patch(f"/podcasts/episodes/{oido['id']}", json={"listened": True}, headers=h).json()
    assert (marcado["listened"], marcado["status"]) == (True, "none")
    bajar_todo()
    assert oido["video_id"] not in canal.bajados
    assert len(canal.bajados) == 4

    # Pedirlo a mano si lo baja, aunque este escuchado
    client.post(f"/podcasts/episodes/{oido['id']}/download", headers=h)
    bajar_todo()
    assert client.get(f"/podcasts/episodes/{oido['id']}", headers=h).json()["status"] == "ready"
    # Y marcar uno ya bajado no le quita el mp3
    otro = episodios[1]
    assert client.patch(f"/podcasts/episodes/{otro['id']}", json={"listened": True}, headers=h).json()["status"] == "ready"
