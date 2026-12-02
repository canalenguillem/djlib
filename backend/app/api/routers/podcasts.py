"""Podcasts: canales de YouTube que se siguen, sus episodios y por donde va
cada uno."""

from pathlib import Path
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, Response, status
from fastapi.responses import FileResponse
from fastapi.security import HTTPAuthorizationCredentials

from app.api.deps import CurrentUser, DbSession, bearer_scheme, get_current_user, require_menu
from app.core.security import create_media_token, decode_media_token
from app.models.podcast import READY, PodcastChannel, PodcastEpisode
from app.models.user import Menu
from app.schemas.podcast import (
    AudioUrl,
    ChannelDetail,
    ChannelIn,
    ChannelOut,
    ChannelPatch,
    EpisodeOut,
    EpisodePatch,
    MoreOut,
    Novedades,
    ProgressIn,
)
from app.services import podcast_service, user_service
from app.services.podcast_service import PodcastError

router = APIRouter(
    prefix="/podcasts", tags=["podcasts"], dependencies=[require_menu(Menu.podcasts)]
)
# El audio va aparte: <audio src> no manda la sesion, entra con su pase
audio_router = APIRouter(prefix="/podcasts", tags=["podcasts"])


def _episodio(ep: PodcastEpisode) -> EpisodeOut:
    return EpisodeOut(
        id=ep.id,
        channel_id=ep.channel_id,
        channel_title=ep.channel.title,
        video_id=ep.video_id,
        title=ep.title,
        duration_seconds=ep.duration_seconds,
        thumbnail_url=ep.thumbnail_url,
        published_at=ep.published_at,
        status=ep.status,
        error_message=ep.error_message,
        position_seconds=ep.position_seconds,
        listened=ep.listened,
        is_new=ep.is_new,
    )


def _resumen(canal: PodcastChannel) -> dict:
    return dict(
        id=canal.id,
        title=canal.title,
        url=canal.url,
        avatar_url=canal.avatar_url,
        auto_download=canal.auto_download,
        last_checked_at=canal.last_checked_at,
        episodes_count=len(canal.episodes),
        unheard_count=sum(1 for e in canal.episodes if e.status == READY and not e.listened),
        new_count=sum(1 for e in canal.episodes if e.is_new),
    )


def _detalle(canal: PodcastChannel) -> ChannelDetail:
    return ChannelDetail(
        **_resumen(canal),
        episodes=[_episodio(e) for e in podcast_service.ordered(canal.episodes)],
    )


def _canal_o_404(db, user, channel_id: int) -> PodcastChannel:
    canal = podcast_service.channel(db, user, channel_id)
    if canal is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Canal no encontrado.")
    return canal


def _episodio_o_404(db, user_id: int, episode_id: int) -> PodcastEpisode:
    ep = podcast_service.episode(db, user_id, episode_id)
    if ep is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Episodio no encontrado.")
    return ep


# --- Canales -----------------------------------------------------------------


@router.get("/channels", response_model=list[ChannelOut])
def list_channels(current_user: CurrentUser, db: DbSession) -> list[ChannelOut]:
    return [ChannelOut(**_resumen(c)) for c in podcast_service.channels(db, current_user)]


@router.post("/channels", response_model=ChannelDetail, status_code=status.HTTP_201_CREATED)
def add_channel(payload: ChannelIn, current_user: CurrentUser, db: DbSession) -> ChannelDetail:
    """Da de alta un canal de YouTube y deja bajando sus episodios mas nuevos."""
    try:
        canal = podcast_service.add_channel(db, current_user, payload.url)
    except PodcastError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    return _detalle(canal)


@router.get("/channels/{channel_id}", response_model=ChannelDetail)
def get_channel(channel_id: int, current_user: CurrentUser, db: DbSession) -> ChannelDetail:
    return _detalle(_canal_o_404(db, current_user, channel_id))


@router.patch("/channels/{channel_id}", response_model=ChannelDetail)
def patch_channel(
    channel_id: int, payload: ChannelPatch, current_user: CurrentUser, db: DbSession
) -> ChannelDetail:
    canal = _canal_o_404(db, current_user, channel_id)
    canal.auto_download = payload.auto_download
    db.commit()
    return _detalle(canal)


@router.delete("/channels/{channel_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_channel(channel_id: int, current_user: CurrentUser, db: DbSession) -> Response:
    podcast_service.delete_channel(db, _canal_o_404(db, current_user, channel_id))
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/channels/{channel_id}/more", response_model=MoreOut)
def more_episodes(channel_id: int, current_user: CurrentUser, db: DbSession) -> MoreOut:
    """Busca episodios mas viejos. Solo los lista: se bajan los que se pidan."""
    canal = _canal_o_404(db, current_user, channel_id)
    try:
        encontrados = podcast_service.more(db, canal)
    except PodcastError as exc:
        raise HTTPException(status_code=status.HTTP_502_BAD_GATEWAY, detail=str(exc)) from exc
    return MoreOut(added=encontrados, channel=_detalle(canal))


@router.post("/channels/{channel_id}/refresh", response_model=ChannelDetail)
def refresh_channel(channel_id: int, current_user: CurrentUser, db: DbSession) -> ChannelDetail:
    """Mira ahora si el canal ha publicado algo, sin esperar a la ronda."""
    canal = _canal_o_404(db, current_user, channel_id)
    try:
        podcast_service.refresh(db, canal)
    except PodcastError as exc:
        raise HTTPException(status_code=status.HTTP_502_BAD_GATEWAY, detail=str(exc)) from exc
    return _detalle(canal)


# --- Novedades ---------------------------------------------------------------


@router.get("/news", response_model=Novedades)
def news(current_user: CurrentUser, db: DbSession) -> Novedades:
    """Los episodios que han salido y aun no se han visto: el aviso."""
    episodios = podcast_service.news(db, current_user)
    return Novedades(count=len(episodios), episodes=[_episodio(e) for e in episodios])


@router.post("/news/seen", status_code=status.HTTP_204_NO_CONTENT)
def news_seen(
    current_user: CurrentUser, db: DbSession, channel_id: int | None = None
) -> Response:
    podcast_service.mark_seen(db, current_user, channel_id)
    return Response(status_code=status.HTTP_204_NO_CONTENT)


# --- Episodios ---------------------------------------------------------------


@router.get("/episodes/{episode_id}", response_model=EpisodeOut)
def get_episode(episode_id: int, current_user: CurrentUser, db: DbSession) -> EpisodeOut:
    return _episodio(_episodio_o_404(db, current_user.id, episode_id))


@router.post("/episodes/{episode_id}/download", response_model=EpisodeOut)
def download_episode(episode_id: int, current_user: CurrentUser, db: DbSession) -> EpisodeOut:
    ep = _episodio_o_404(db, current_user.id, episode_id)
    podcast_service.request_download(db, ep)
    return _episodio(ep)


@router.delete("/episodes/{episode_id}/download", response_model=EpisodeOut)
def remove_download(episode_id: int, current_user: CurrentUser, db: DbSession) -> EpisodeOut:
    ep = _episodio_o_404(db, current_user.id, episode_id)
    try:
        podcast_service.remove_download(db, ep)
    except PodcastError as exc:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(exc)) from exc
    return _episodio(ep)


@router.put("/episodes/{episode_id}/progress", response_model=EpisodeOut)
def save_progress(
    episode_id: int, payload: ProgressIn, current_user: CurrentUser, db: DbSession
) -> EpisodeOut:
    ep = _episodio_o_404(db, current_user.id, episode_id)
    podcast_service.save_progress(db, ep, payload.position_seconds, payload.duration_seconds)
    return _episodio(ep)


@router.patch("/episodes/{episode_id}", response_model=EpisodeOut)
def patch_episode(
    episode_id: int, payload: EpisodePatch, current_user: CurrentUser, db: DbSession
) -> EpisodeOut:
    ep = _episodio_o_404(db, current_user.id, episode_id)
    podcast_service.set_listened(db, ep, payload.listened)
    return _episodio(ep)


@router.get("/episodes/{episode_id}/audio-url", response_model=AudioUrl)
def audio_url(episode_id: int, current_user: CurrentUser, db: DbSession) -> AudioUrl:
    """La direccion del mp3 para ponerla en un <audio>, con un pase que solo
    vale para este episodio y caduca."""
    ep = _episodio_o_404(db, current_user.id, episode_id)
    pase = create_media_token(current_user.id, ep.id)
    return AudioUrl(path=f"/podcasts/episodes/{ep.id}/audio?t={pase}")


@audio_router.get("/episodes/{episode_id}/audio")
def get_audio(
    episode_id: int,
    db: DbSession,
    t: Annotated[str | None, Query()] = None,
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(bearer_scheme)] = None,
):
    """El mp3, con peticiones Range para saltar sin bajarlo entero. Entra con
    la sesion (la app del movil) o con el pase de la direccion (la web)."""
    if t:
        user_id = decode_media_token(t, episode_id)
        user = user_service.get_by_id(db, user_id) if user_id is not None else None
        if user is None or not user.is_active:
            raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="El pase no vale.")
    else:
        user = get_current_user(db, credentials)
    if not user.can_use(Menu.podcasts):
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="No tienes acceso a este apartado.")
    ep = _episodio_o_404(db, user.id, episode_id)
    if ep.status != READY or not ep.file_path:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT, detail="El episodio todavia no esta descargado."
        )
    path = Path(ep.file_path)
    if not path.exists():
        raise HTTPException(
            status_code=status.HTTP_410_GONE,
            detail="El fichero ya no esta en el disco del servidor.",
        )
    return FileResponse(path, media_type="audio/mpeg", content_disposition_type="inline")
