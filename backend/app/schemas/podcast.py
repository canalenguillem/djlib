from datetime import datetime

from pydantic import BaseModel, ConfigDict, Field


class ChannelIn(BaseModel):
    url: str = Field(min_length=2, max_length=300)


class ChannelPatch(BaseModel):
    auto_download: bool


class EpisodeOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    channel_id: int
    channel_title: str
    video_id: str
    title: str
    duration_seconds: int | None
    thumbnail_url: str | None
    published_at: datetime | None
    # none | pending | downloading | ready | error
    status: str
    error_message: str | None
    position_seconds: float
    listened: bool
    is_new: bool


class ChannelOut(BaseModel):
    id: int
    title: str
    url: str
    avatar_url: str | None
    auto_download: bool
    last_checked_at: datetime | None
    episodes_count: int
    # Bajados y sin escuchar
    unheard_count: int
    new_count: int


class ChannelDetail(ChannelOut):
    episodes: list[EpisodeOut]


class MoreOut(BaseModel):
    # Cuantos episodios mas se han encontrado: 0 es que no hay mas
    added: int
    channel: ChannelDetail


class ProgressIn(BaseModel):
    position_seconds: float = Field(ge=0)
    # Lo que dura de verdad el audio, que el reproductor si lo sabe
    duration_seconds: float | None = Field(default=None, gt=0)


class EpisodePatch(BaseModel):
    listened: bool


class AudioUrl(BaseModel):
    # Ruta de la API, con su pase: vale unas horas y solo para este episodio
    path: str


class Novedades(BaseModel):
    count: int
    episodes: list[EpisodeOut]
