"""Cliente de Spotify.

Dos niveles de acceso, con usos distintos:

- **Credenciales de aplicacion**: sirven para consultar el catalogo publico, y
  con eso se sacan los generos de un artista. No hace falta que nadie inicie
  sesion.
- **Autorizacion del usuario**: hace falta para leer lo que ha escuchado, que es
  informacion suya. Se guarda el refresh token para no volver a pedirle permiso.

Nota sobre lo que NO se puede: `audio-features` (danceability, energy, tempo)
quedo restringido para las apps registradas desde noviembre de 2024, asi que el
tempo lo seguimos midiendo nosotros con soundstretch.
"""

from __future__ import annotations

import base64
import logging
import secrets
import threading
import time
from dataclasses import dataclass
from datetime import timedelta
from urllib.parse import urlencode

import httpx

from app.core.config import settings
from app.core.time import utcnow

logger = logging.getLogger(__name__)

CUENTAS = "https://accounts.spotify.com"
API = "https://api.spotify.com/v1"

# Lo minimo para leer lo escuchado y la playlist de Shazam. Cuantos menos
# permisos se pidan, menos reparos al autorizar.
PLAYLIST_SCOPE = "playlist-read-private"
SCOPES = f"user-read-recently-played user-top-read {PLAYLIST_SCOPE}"

# La playlist que crea Shazam al conectarlo con Spotify
SHAZAM_PLAYLIST = "my shazam tracks"
# Basta con lo ultimo: la playlist crece sin fin y lo viejo ya se habra mirado
SHAZAM_LIMITE = 100
# Tope de canciones al leer una lista entera: de sobra para un set, y acota
# las llamadas (100 por pagina)
PLAYLIST_LIMITE = 500


class SpotifyError(RuntimeError):
    pass


class SpotifyNotConfigured(SpotifyError):
    pass


class SpotifyCredencialesMal(SpotifyError):
    """El Client ID o el Client Secret no son validos."""


class SpotifyNotFound(SpotifyError):
    pass


@dataclass(frozen=True)
class Tokens:
    access_token: str
    refresh_token: str | None
    expires_in: int
    scope: str | None


@dataclass(frozen=True)
class PlaylistInfo:
    id: str
    name: str
    total: int
    owner: str | None
    image_url: str | None


@dataclass(frozen=True)
class PlayedTrack:
    title: str
    artist: str
    album: str | None
    played_at: str | None
    spotify_url: str | None
    image_url: str | None

    @property
    def search_terms(self) -> str:
        return f"{self.artist} {self.title}".strip()


@dataclass(frozen=True)
class Credenciales:
    """Client ID y Secret de una app de Spotify: la del usuario o la del servidor."""

    client_id: str
    client_secret: str
    # True si son las del propio usuario; False, las del .env
    propias: bool = False


def credenciales_servidor() -> Credenciales | None:
    """Las del .env, si las hay (respaldo y generos de artistas)."""
    if settings.spotify_client_id and settings.spotify_client_secret:
        return Credenciales(settings.spotify_client_id, settings.spotify_client_secret)
    return None


def is_enabled() -> bool:
    """Si el servidor tiene su propia app (la usan los generos de artistas)."""
    return credenciales_servidor() is not None


def _check(cred: Credenciales | None) -> Credenciales:
    if cred is None:
        raise SpotifyNotConfigured(
            "Falta tu app de Spotify: pon su Client ID y Client Secret en esta página."
        )
    if not settings.spotify_redirect_uri:
        raise SpotifyNotConfigured("Falta SPOTIFY_REDIRECT_URI en el servidor.")
    return cred


def _basic(cred: Credenciales) -> str:
    par = f"{cred.client_id}:{cred.client_secret}"
    return base64.b64encode(par.encode()).decode()


def _post_token(datos: dict, cred: Credenciales) -> dict:
    try:
        respuesta = httpx.post(
            f"{CUENTAS}/api/token",
            data=datos,
            headers={"Authorization": f"Basic {_basic(cred)}"},
            timeout=settings.spotify_timeout_seconds,
        )
    except httpx.HTTPError as exc:
        raise SpotifyError(f"No se pudo contactar con Spotify: {exc}") from exc

    payload = respuesta.json() if respuesta.content else {}
    if respuesta.status_code >= 400:
        descripcion = payload.get("error_description") or payload.get("error") or ""
        if respuesta.status_code == 400 and "redirect_uri" in str(descripcion):
            raise SpotifyError(
                "Spotify rechaza la redirect URI. Tiene que estar registrada en tu app "
                f"de Spotify exactamente así: {settings.spotify_redirect_uri}"
            )
        if respuesta.status_code in (400, 401) and payload.get("error") == "invalid_client":
            raise SpotifyCredencialesMal(
                "Spotify no acepta ese Client ID y Client Secret. Cópialos otra vez de tu app."
            )
        raise SpotifyError(f"Spotify ha devuelto un error: {descripcion or respuesta.status_code}")
    return payload


# --- Autorizacion del usuario -----------------------------------------------


def authorize_url(state: str, cred: Credenciales | None) -> str:
    cred = _check(cred)
    parametros = {
        "client_id": cred.client_id,
        "response_type": "code",
        "redirect_uri": settings.spotify_redirect_uri,
        "scope": SCOPES,
        "state": state,
        # Fuerza la pantalla de permisos: si no, reconectar no hace nada visible
        "show_dialog": "true",
    }
    return f"{CUENTAS}/authorize?{urlencode(parametros)}"


def exchange_code(code: str, cred: Credenciales | None) -> Tokens:
    cred = _check(cred)
    payload = _post_token(
        {
            "grant_type": "authorization_code",
            "code": code,
            "redirect_uri": settings.spotify_redirect_uri,
        },
        cred,
    )
    return Tokens(
        access_token=payload["access_token"],
        refresh_token=payload.get("refresh_token"),
        expires_in=int(payload.get("expires_in") or 3600),
        scope=payload.get("scope"),
    )


def refresh_tokens(refresh_token: str, cred: Credenciales | None) -> Tokens:
    cred = _check(cred)
    payload = _post_token({"grant_type": "refresh_token", "refresh_token": refresh_token}, cred)
    return Tokens(
        access_token=payload["access_token"],
        # Spotify no siempre devuelve uno nuevo: se conserva el que ya habia
        refresh_token=payload.get("refresh_token") or refresh_token,
        expires_in=int(payload.get("expires_in") or 3600),
        scope=payload.get("scope"),
    )


def expires_at(expires_in: int):
    return utcnow() + timedelta(seconds=expires_in)


# --- Credenciales de aplicacion ---------------------------------------------

_app_token: tuple[str, float] | None = None
_app_lock = threading.Lock()


def comprobar_credenciales(cred: Credenciales) -> None:
    """Que Spotify acepta el par (pide un token de aplicacion, no gasta nada)."""
    _post_token({"grant_type": "client_credentials"}, cred)


def app_token() -> str:
    """Token de aplicacion del servidor, cacheado hasta que caduca."""
    global _app_token
    cred = credenciales_servidor()
    if cred is None:
        raise SpotifyNotConfigured("El servidor no tiene app de Spotify.")
    with _app_lock:
        if _app_token and _app_token[1] > time.monotonic() + 60:
            return _app_token[0]
        payload = _post_token({"grant_type": "client_credentials"}, cred)
        token = payload["access_token"]
        _app_token = (token, time.monotonic() + int(payload.get("expires_in") or 3600))
        return token


# --- Llamadas a la API ------------------------------------------------------


def _get(ruta: str, token: str, params: dict | None = None) -> dict:
    try:
        respuesta = httpx.get(
            f"{API}{ruta}",
            headers={"Authorization": f"Bearer {token}"},
            params=params,
            timeout=settings.spotify_timeout_seconds,
        )
    except httpx.HTTPError as exc:
        raise SpotifyError(f"No se pudo contactar con Spotify: {exc}") from exc

    if respuesta.status_code == 401:
        raise SpotifyError("El permiso de Spotify ha caducado. Vuelve a conectar la cuenta.")
    if respuesta.status_code == 403:
        detalle = respuesta.text or ""
        # Una app nueva nace en modo desarrollo: solo pueden usarla las cuentas
        # anadidas a mano en el panel. Es la causa habitual de este 403, y el
        # mensaje generico mandaba a mirar los permisos, que no es el problema.
        if "not registered" in detalle:
            raise SpotifyError(
                "Tu cuenta de Spotify no esta dada de alta en la aplicacion. La app "
                "esta en modo desarrollo: entra en developer.spotify.com/dashboard, "
                "abre la app, ve a Settings > User Management y anade el nombre y el "
                "correo de tu cuenta de Spotify."
            )
        raise SpotifyError(
            "Spotify ha denegado el acceso. Puede que el permiso pedido no este "
            "concedido para esta cuenta."
        )
    if respuesta.status_code == 404:
        raise SpotifyNotFound("Spotify no encuentra lo pedido.")
    if respuesta.status_code == 429:
        raise SpotifyError("Spotify esta limitando las peticiones. Prueba en un minuto.")
    if respuesta.status_code >= 400:
        raise SpotifyError(f"Spotify ha devuelto un error ({respuesta.status_code}).")
    return respuesta.json() if respuesta.content else {}


def _artistas(item: dict) -> str:
    nombres = [a.get("name") for a in (item.get("artists") or []) if a.get("name")]
    return ", ".join(nombres)


def _portada(item: dict) -> str | None:
    imagenes = ((item.get("album") or {}).get("images") or [])
    if not imagenes:
        return None
    # La mas pequena vale: es para una lista, no para una portada grande
    return min(imagenes, key=lambda i: i.get("width") or 999)["url"]


def recently_played(token: str, limit: int | None = None) -> list[PlayedTrack]:
    """Lo ultimo que ha sonado en la cuenta, de mas reciente a mas antiguo."""
    datos = _get(
        "/me/player/recently-played",
        token,
        {"limit": min(limit or settings.spotify_recent_limit, 50)},
    )
    canciones: list[PlayedTrack] = []
    vistas: set[str] = set()
    for entrada in datos.get("items") or []:
        pista = entrada.get("track") or {}
        titulo = (pista.get("name") or "").strip()
        if not titulo:
            continue
        artista = _artistas(pista)
        # La misma cancion puede aparecer varias veces si se ha repetido
        clave = f"{artista.lower()}|{titulo.lower()}"
        if clave in vistas:
            continue
        vistas.add(clave)
        canciones.append(
            PlayedTrack(
                title=titulo,
                artist=artista,
                album=(pista.get("album") or {}).get("name"),
                played_at=entrada.get("played_at"),
                spotify_url=(pista.get("external_urls") or {}).get("spotify"),
                image_url=_portada(pista),
            )
        )
    return canciones


def _mis_playlists(token: str):
    """Las playlists de la cuenta, propias y seguidas, pagina a pagina."""
    ruta: str | None = "/me/playlists"
    params: dict | None = {"limit": 50}
    # Diez paginas son 500 playlists: de sobra, y acota las llamadas
    for _ in range(10):
        if ruta is None:
            return
        datos = _get(ruta, token, params)
        for playlist in datos.get("items") or []:
            if playlist:
                yield playlist
        siguiente = datos.get("next")
        ruta = siguiente.removeprefix(API) if siguiente else None
        params = None  # la URL siguiente ya lleva los suyos


def _total(playlist: dict) -> int | None:
    return (playlist.get("tracks") or {}).get("total")


def list_playlists(token: str) -> list[PlaylistInfo]:
    """Las listas de la cuenta, en el orden en que las muestra Spotify."""
    listas: list[PlaylistInfo] = []
    for playlist in _mis_playlists(token):
        imagenes = playlist.get("images") or []
        listas.append(
            PlaylistInfo(
                id=playlist["id"],
                name=(playlist.get("name") or "").strip() or "Sin nombre",
                total=_total(playlist) or 0,
                owner=(playlist.get("owner") or {}).get("display_name"),
                # La ultima es la mas pequena
                image_url=imagenes[-1]["url"] if imagenes else None,
            )
        )
    return listas


def _entradas(token: str, playlist_id: str, desde: int, hasta: int) -> list[dict]:
    """Las entradas de la lista entre dos posiciones, pidiendo de 100 en 100."""
    ruta = f"/playlists/{playlist_id}/tracks"
    entradas: list[dict] = []
    while desde < hasta:
        datos = _get(ruta, token, {"limit": min(100, hasta - desde), "offset": desde})
        lote = datos.get("items") or []
        if not lote:
            break
        entradas.extend(lote)
        desde += len(lote)
    return entradas


def _canciones(entradas: list[dict]) -> list[PlayedTrack]:
    """Pasa las entradas de una lista a canciones, sin repetidas ni huecos
    (podcasts o temas retirados vienen sin nombre)."""
    canciones: list[PlayedTrack] = []
    vistas: set[str] = set()
    for entrada in entradas:
        pista = entrada.get("track") or {}
        titulo = (pista.get("name") or "").strip()
        if not titulo:
            continue
        artista = _artistas(pista)
        clave = f"{artista.lower()}|{titulo.lower()}"
        if clave in vistas:
            continue
        vistas.add(clave)
        canciones.append(
            PlayedTrack(
                title=titulo,
                artist=artista,
                album=(pista.get("album") or {}).get("name"),
                played_at=entrada.get("added_at"),
                spotify_url=(pista.get("external_urls") or {}).get("spotify"),
                image_url=_portada(pista),
            )
        )
    return canciones


def playlist_tracks(token: str, playlist_id: str) -> tuple[str, list[PlayedTrack]]:
    """El nombre de una lista y sus canciones, en el orden de la lista."""
    try:
        cabecera = _get(f"/playlists/{playlist_id}", token, {"fields": "name,tracks.total"})
    except SpotifyNotFound as exc:
        # Desde finales de 2024 Spotify no deja a las apps nuevas leer sus
        # listas automaticas: es la causa habitual de este 404
        raise SpotifyError(
            "Spotify no deja leer esta lista. Pasa con las que genera el propio "
            "Spotify (Descubrimiento semanal, Radar de novedades, los mixes...): "
            "copia sus canciones a una lista tuya y abre esa."
        ) from exc
    total = _total(cabecera) or 0
    entradas = _entradas(token, playlist_id, 0, min(total, PLAYLIST_LIMITE))
    return (cabecera.get("name") or "").strip() or "Sin nombre", _canciones(entradas)


def _buscar_playlist_shazam(token: str) -> dict | None:
    """La playlist de Shazam entre las de la cuenta. Se prefiere la que se
    llama exactamente como la crea Shazam; si no, cualquiera con "shazam"."""
    parecida = None
    for playlist in _mis_playlists(token):
        nombre = (playlist.get("name") or "").strip().lower()
        if nombre == SHAZAM_PLAYLIST:
            return playlist
        if parecida is None and "shazam" in nombre:
            parecida = playlist
    return parecida


def shazam_tracks(token: str) -> tuple[str | None, list[PlayedTrack]]:
    """Lo reconocido con Shazam, si la cuenta lo guarda en Spotify: el nombre
    de la playlist y sus canciones, de la mas reciente a la mas antigua.
    Sin playlist devuelve (None, [])."""
    playlist = _buscar_playlist_shazam(token)
    if playlist is None:
        return None, []

    total = _total(playlist)
    if total is None:
        # Sin el total en el listado, se pregunta con una pagina minima
        total = _get(f"/playlists/{playlist['id']}/tracks", token, {"limit": 1}).get("total") or 0
    # Shazam las va anadiendo al final: se piden las ultimas
    entradas = _entradas(token, playlist["id"], max(0, total - SHAZAM_LIMITE), total)
    # Por fecha, por si el orden de la playlist no es el de alta
    entradas.sort(key=lambda e: e.get("added_at") or "", reverse=True)
    return playlist.get("name"), _canciones(entradas)[:SHAZAM_LIMITE]


def artist_genres(nombre: str) -> list[str]:
    """Generos de un artista, buscandolo por nombre.

    Usa credenciales de aplicacion: no hace falta que nadie haya conectado su
    cuenta. Cubre a los artistas urbanos recientes que MusicBrainz no tiene.
    """
    datos = _get("/search", app_token(), {"q": nombre, "type": "artist", "limit": 5})
    candidatos = ((datos.get("artists") or {}).get("items") or [])
    if not candidatos:
        return []

    buscado = nombre.strip().lower()
    exacto = next((c for c in candidatos if (c.get("name") or "").lower() == buscado), None)
    elegido = exacto or candidatos[0]
    # Sin coincidencia exacta solo se acepta al primero si Spotify lo considera
    # muy popular; si no, es facil acabar etiquetando con el artista equivocado.
    if exacto is None and (elegido.get("popularity") or 0) < 50:
        return []
    return [g.strip().lower() for g in (elegido.get("genres") or []) if g.strip()]


# --- Estados de la autorizacion ---------------------------------------------

_estados: dict[str, tuple[int, float]] = {}
_estados_lock = threading.Lock()
_ESTADO_TTL = 600


def crear_estado(user_id: int) -> str:
    """El `state` de OAuth ata la vuelta de Spotify al usuario que la pidio.

    Hace falta porque el navegador vuelve del callback sin cabecera de
    autenticacion: es una redireccion, no una llamada de la aplicacion.
    """
    valor = secrets.token_urlsafe(24)
    ahora = time.monotonic()
    with _estados_lock:
        caducados = [k for k, (_, t) in _estados.items() if ahora - t > _ESTADO_TTL]
        for k in caducados:
            _estados.pop(k, None)
        _estados[valor] = (user_id, ahora)
    return valor


def consumir_estado(valor: str) -> int | None:
    """Devuelve el usuario y lo invalida: un estado sirve una sola vez."""
    with _estados_lock:
        entrada = _estados.pop(valor, None)
    if entrada is None:
        return None
    user_id, creado = entrada
    if time.monotonic() - creado > _ESTADO_TTL:
        return None
    return user_id
