"""Podcasts: canales de YouTube que se siguen y cuyos videos se oyen como
episodios.

Al dar de alta un canal se bajan (solo el audio, en mp3) los mas nuevos; el
resto se listan a peticion y se bajan o no. Un hilo del backend hace las
descargas pendientes y mira cada cierto tiempo si los canales han publicado
algo: lo nuevo se marca para avisar. Todo el estado esta en la base de datos.
"""

from __future__ import annotations

import logging
import threading
from datetime import datetime, timedelta, timezone
from pathlib import Path

from sqlalchemy import select, update
from sqlalchemy.orm import Session

from app.core.config import settings
from app.core.time import utcnow
from app.models.podcast import (
    DOWNLOADING,
    ERROR,
    NONE,
    PENDING,
    READY,
    PodcastChannel,
    PodcastEpisode,
)
from app.models.user import User
from app.services import downloader
from app.services.downloader import ChannelVideo, DownloadError

logger = logging.getLogger(__name__)

ESPERA_SEGUNDOS = 5.0
# Al mirar si hay algo nuevo se piden los primeros del canal
MIRAR = 10


class PodcastError(ValueError):
    """Algo que se le puede explicar al usuario."""


def _fecha(epoch: int | None) -> datetime | None:
    if not epoch:
        return None
    return datetime.fromtimestamp(epoch, timezone.utc).replace(tzinfo=None)


# --- Consulta ----------------------------------------------------------------


def channels(db: Session, user: User) -> list[PodcastChannel]:
    return list(
        db.scalars(
            select(PodcastChannel)
            .where(PodcastChannel.user_id == user.id)
            .order_by(PodcastChannel.title)
        )
    )


def channel(db: Session, user: User, channel_id: int) -> PodcastChannel | None:
    canal = db.get(PodcastChannel, channel_id)
    return canal if canal is not None and canal.user_id == user.id else None


def episode(db: Session, user_id: int, episode_id: int) -> PodcastEpisode | None:
    ep = db.get(PodcastEpisode, episode_id)
    return ep if ep is not None and ep.channel.user_id == user_id else None


def ordered(episodes: list[PodcastEpisode]) -> list[PodcastEpisode]:
    """Del mas nuevo al mas viejo, en el orden en que los da YouTube."""
    return sorted(episodes, key=lambda e: (-e.rank, e.id))


def news(db: Session, user: User) -> list[PodcastEpisode]:
    return list(
        db.scalars(
            select(PodcastEpisode)
            .join(PodcastChannel)
            .where(PodcastChannel.user_id == user.id, PodcastEpisode.is_new.is_(True))
            .order_by(PodcastEpisode.created_at.desc(), PodcastEpisode.id)
            .limit(50)
        )
    )


# --- Canales -----------------------------------------------------------------


def _anadir(
    db: Session,
    canal: PodcastChannel,
    videos: list[ChannelVideo],
    status: str,
    is_new: bool,
    delante: bool = False,
) -> list[PodcastEpisode]:
    """Mete los videos que no se conocian (vienen del mas nuevo al mas viejo),
    por detras de los que hay o, con `delante`, por delante. Devuelve los que
    ha metido."""
    filas = db.execute(
        select(PodcastEpisode.video_id, PodcastEpisode.rank).where(
            PodcastEpisode.channel_id == canal.id
        )
    ).all()
    conocidos = {video_id for video_id, _ in filas}
    faltan = [v for v in videos if v.video_id not in conocidos]
    puestos = [rank for _, rank in filas]
    # El primero de la tanda, el mas nuevo, se lleva el puesto mas alto
    primero = (max(puestos, default=0) + len(faltan)) if delante else (min(puestos, default=0) - 1)
    nuevos = []
    for i, video in enumerate(faltan):
        if video.video_id in conocidos:
            continue
        conocidos.add(video.video_id)
        ep = PodcastEpisode(
            channel_id=canal.id,
            video_id=video.video_id,
            title=video.title[:300],
            duration_seconds=video.duration_seconds,
            thumbnail_url=video.thumbnail_url,
            published_at=_fecha(video.published_at),
            rank=primero - i,
            status=status,
            is_new=is_new,
        )
        db.add(ep)
        nuevos.append(ep)
    return nuevos


def add_channel(db: Session, user: User, url: str) -> PodcastChannel:
    """Da de alta el canal y deja pendientes de bajar sus episodios mas
    nuevos. Si ya lo tenia, devuelve el que hay."""
    try:
        listado = downloader.channel_videos(url, 1, settings.podcast_initial_episodes)
    except DownloadError as exc:
        raise PodcastError(str(exc)) from exc
    canal = db.scalar(
        select(PodcastChannel).where(
            PodcastChannel.user_id == user.id, PodcastChannel.youtube_id == listado.channel_id
        )
    )
    if canal is None:
        canal = PodcastChannel(
            user_id=user.id,
            youtube_id=listado.channel_id,
            url=listado.url[:300],
            title=listado.title[:300],
            avatar_url=listado.avatar_url,
            last_checked_at=utcnow(),
        )
        db.add(canal)
        db.flush()
        _anadir(db, canal, listado.videos, PENDING, is_new=False)
    db.commit()
    db.refresh(canal)
    return canal


def more(db: Session, canal: PodcastChannel) -> int:
    """Lista los siguientes episodios, mas viejos que los que ya se conocen,
    sin bajarlos. Devuelve cuantos ha encontrado."""
    ya = len(canal.episodes)
    try:
        listado = downloader.channel_videos(canal.url, ya + 1, ya + settings.podcast_more_episodes)
    except DownloadError as exc:
        raise PodcastError(str(exc)) from exc
    nuevos = _anadir(db, canal, listado.videos, NONE, is_new=False)
    db.commit()
    db.refresh(canal)
    return len(nuevos)


def refresh(db: Session, canal: PodcastChannel) -> int:
    """Mira si el canal ha publicado algo. Nuevo es lo que sale por delante del
    primer video que ya se conocia: lo de detras es viejo, aunque no se haya
    listado nunca. Devuelve cuantos nuevos hay."""
    try:
        listado = downloader.channel_videos(canal.url, 1, MIRAR)
    except DownloadError as exc:
        canal.last_checked_at = utcnow()
        db.commit()
        raise PodcastError(str(exc)) from exc
    conocidos = {e.video_id for e in canal.episodes}
    delante: list[ChannelVideo] = []
    for video in listado.videos:
        if video.video_id in conocidos:
            break
        delante.append(video)
    nuevos = _anadir(
        db, canal, delante, PENDING if canal.auto_download else NONE, is_new=True, delante=True
    )
    canal.title = listado.title[:300] or canal.title
    canal.avatar_url = listado.avatar_url or canal.avatar_url
    canal.last_checked_at = utcnow()
    db.commit()
    db.refresh(canal)
    return len(nuevos)


def _borrar_fichero(db: Session, ep: PodcastEpisode) -> None:
    """Quita el mp3 del disco, salvo que lo use el episodio de otro usuario que
    sigue el mismo canal."""
    if not ep.file_path:
        return
    otros = db.scalar(
        select(PodcastEpisode.id)
        .where(PodcastEpisode.file_path == ep.file_path, PodcastEpisode.id != ep.id)
        .limit(1)
    )
    if otros is None:
        Path(ep.file_path).unlink(missing_ok=True)


def delete_channel(db: Session, canal: PodcastChannel) -> None:
    for ep in canal.episodes:
        _borrar_fichero(db, ep)
        # Para que el siguiente no lo cuente como "otro que lo usa"
        ep.file_path = None
    db.flush()
    db.delete(canal)
    db.commit()


# --- Episodios ---------------------------------------------------------------


def request_download(db: Session, ep: PodcastEpisode) -> None:
    if ep.status in (NONE, ERROR):
        ep.status = PENDING
        ep.error_message = None
    ep.is_new = False
    db.commit()


def remove_download(db: Session, ep: PodcastEpisode) -> None:
    """Quita el mp3 (o la descarga pendiente). El episodio sigue en la lista,
    con por donde iba."""
    if ep.status == DOWNLOADING:
        raise PodcastError("Se esta descargando ahora mismo: espera a que termine.")
    _borrar_fichero(db, ep)
    ep.status = NONE
    ep.file_path = None
    ep.file_size = None
    ep.error_message = None
    db.commit()


def save_progress(
    db: Session, ep: PodcastEpisode, position: float, duration: float | None
) -> None:
    """Por donde va. Cerca del final se da por escuchado."""
    dura = duration or ep.duration_seconds
    if duration and not ep.duration_seconds:
        ep.duration_seconds = int(duration)
    ep.position_seconds = position
    ep.is_new = False
    if dura and position >= dura - settings.podcast_listened_margin_seconds and not ep.listened:
        ep.listened = True
        ep.listened_at = utcnow()
    db.commit()


def set_listened(db: Session, ep: PodcastEpisode, listened: bool) -> None:
    ep.listened = listened
    ep.listened_at = utcnow() if listened else None
    ep.is_new = False
    if listened and ep.status == PENDING:
        # Ya oido no hace falta bajarlo: sale de la cola. Si se quiere, se
        # pide a mano con "Descargar"
        ep.status = NONE
    if not listened:
        # Para oirlo otra vez, desde el principio
        ep.position_seconds = 0
    db.commit()


def mark_seen(db: Session, user: User, channel_id: int | None = None) -> None:
    ids = select(PodcastChannel.id).where(PodcastChannel.user_id == user.id)
    if channel_id is not None:
        ids = ids.where(PodcastChannel.id == channel_id)
    db.execute(
        update(PodcastEpisode)
        .where(PodcastEpisode.channel_id.in_(ids), PodcastEpisode.is_new.is_(True))
        .values(is_new=False)
    )
    db.commit()


# --- Trabajo en segundo plano ------------------------------------------------


def _reclamar(session_factory) -> int | None:
    with session_factory() as db:
        for ep_id in db.scalars(
            select(PodcastEpisode.id)
            .where(PodcastEpisode.status == PENDING)
            .order_by(PodcastEpisode.updated_at, PodcastEpisode.id)
            .limit(5)
        ).all():
            resultado = db.execute(
                update(PodcastEpisode)
                .where(PodcastEpisode.id == ep_id, PodcastEpisode.status == PENDING)
                .values(status=DOWNLOADING, updated_at=utcnow())
            )
            db.commit()
            if resultado.rowcount == 1:
                return ep_id
    return None


def process_next(session_factory) -> bool:
    """Baja un episodio pendiente, si lo hay. Devuelve si habia trabajo."""
    ep_id = _reclamar(session_factory)
    if ep_id is None:
        return False
    with session_factory() as db:
        ep = db.get(PodcastEpisode, ep_id)
        if ep is None:
            return True
        video_id = ep.video_id
        # Si otro usuario sigue el mismo canal y ya lo tiene, vale su mp3
        ya = db.scalar(
            select(PodcastEpisode)
            .where(
                PodcastEpisode.video_id == video_id,
                PodcastEpisode.status == READY,
                PodcastEpisode.file_path.is_not(None),
            )
            .limit(1)
        )
        ya_path = ya.file_path if ya is not None and Path(ya.file_path).exists() else None
    publicado = None
    error = None
    try:
        if ya_path:
            fichero = Path(ya_path)
        else:
            fichero, publicado = downloader.download_podcast(
                video_id, Path(settings.podcast_path)
            )
    except DownloadError as exc:
        error = str(exc)
    except Exception:  # pragma: no cover - salvavidas: el hilo no debe morir
        logger.exception("Fallo inesperado bajando el episodio %s", ep_id)
        error = "Error inesperado."
    with session_factory() as db:
        ep = db.get(PodcastEpisode, ep_id)
        if ep is None:
            return True
        if error is not None:
            ep.status = ERROR
            ep.error_message = error
        else:
            ep.status = READY
            ep.error_message = None
            ep.file_path = str(fichero)
            ep.file_size = fichero.stat().st_size
            if publicado:
                ep.published_at = _fecha(publicado)
        db.commit()
    return True


def check_due(session_factory) -> int:
    """Mira los canales a los que les toca. Devuelve cuantos episodios nuevos
    han salido."""
    limite = utcnow() - timedelta(minutes=settings.podcast_check_minutes)
    total = 0
    with session_factory() as db:
        ids = db.scalars(
            select(PodcastChannel.id).where(
                (PodcastChannel.last_checked_at.is_(None))
                | (PodcastChannel.last_checked_at < limite)
            )
        ).all()
    for canal_id in ids:
        with session_factory() as db:
            canal = db.get(PodcastChannel, canal_id)
            if canal is None:
                continue
            try:
                total += refresh(db, canal)
            except PodcastError as exc:
                logger.info("No se pudo mirar el canal %s: %s", canal_id, exc)
    return total


def recover(db: Session) -> int:
    """Al arrancar, lo que se estaba bajando vuelve a la cola."""
    resultado = db.execute(
        update(PodcastEpisode).where(PodcastEpisode.status == DOWNLOADING).values(status=PENDING)
    )
    db.commit()
    return resultado.rowcount


_parar = threading.Event()


def start_worker(session_factory) -> None:
    _parar.clear()

    def bucle() -> None:
        siguiente_mirada = 0.0
        import time

        while not _parar.is_set():
            hubo = False
            try:
                if time.monotonic() >= siguiente_mirada:
                    # Cada minuto se ve a que canales les toca ya
                    siguiente_mirada = time.monotonic() + 60
                    check_due(session_factory)
                hubo = process_next(session_factory)
            except Exception:  # pragma: no cover - p. ej. la base de datos caida
                logger.exception("Fallo en el trabajador de podcasts")
            if not hubo:
                _parar.wait(ESPERA_SEGUNDOS)

    threading.Thread(target=bucle, name="podcasts", daemon=True).start()


def stop_worker() -> None:
    _parar.set()
