from pydantic import BaseModel, Field


class SpotifyStatus(BaseModel):
    """Que puede ofrecer el frontend: conectar, o ya conectado."""

    enabled: bool
    connected: bool
    display_name: str | None = None
    # La app de desarrollador con la que se conecta: la propia o la del servidor
    own_app: bool = False
    own_client_id: str | None = None
    server_app: bool = False
    # La que hay que poner en la app de Spotify, tal cual
    redirect_uri: str = ""


class SpotifyAppIn(BaseModel):
    client_id: str = Field(min_length=1, max_length=100)
    client_secret: str = Field(min_length=1, max_length=100)


class SpotifyAuthUrl(BaseModel):
    url: str


class PlayedTrackOut(BaseModel):
    title: str
    artist: str
    album: str | None = None
    played_at: str | None = None
    spotify_url: str | None = None
    image_url: str | None = None
    # Para no volver a bajar lo que ya esta
    already_in_library: bool = False


class RecentlyPlayed(BaseModel):
    items: list[PlayedTrackOut] = []


class ShazamTracks(BaseModel):
    """Lo guardado por Shazam en Spotify. Sin `playlist`, no se ha encontrado."""

    playlist: str | None = None
    items: list[PlayedTrackOut] = []


class PlaylistOut(BaseModel):
    id: str
    name: str
    total: int
    owner: str | None = None
    image_url: str | None = None


class PlaylistTracks(BaseModel):
    name: str
    items: list[PlayedTrackOut] = []
