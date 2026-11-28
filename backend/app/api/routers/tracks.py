from pathlib import Path

from fastapi import (
    APIRouter,
    BackgroundTasks,
    File,
    Form,
    HTTPException,
    Query,
    Response,
    UploadFile,
    status,
)
from fastapi.responses import FileResponse
from sqlalchemy import select
from starlette.background import BackgroundTask

from app.api.deps import CurrentUser, DbSession, SessionFactory
from app.core.config import settings
from app.core.time import utcnow
from app.models.artist import EnrichmentStatus
from app.models.track import Track, TrackStatus
from app.schemas.artist import TrackArtistsUpdate
from app.schemas.track import (
    CrateSuggestion,
    LinkPreview,
    SearchHistoryOut,
    SearchCandidate,
    SearchResults,
    TrackCrateMove,
    TrackExport,
    TrackFromSearch,
    TrackFromUrl,
    TrackOut,
    TrackPage,
    TrackTagsUpdate,
    TrackUpdate,
    WaveformOut,
)
from app.services import crate_suggestions as crate_suggestions_service
from app.services import search_history, soundcloud
from app.services import (
    artist_service,
    crate_service,
    downloader,
    mp3_service,
    preview,
    tag_service,
    track_service,
    waveform as waveform_service,
    zip_export,
)
from app.services.audio_file import AudioFileError
from app.services.downloader import DownloadError, ProtegidoError
from app.services.tag_service import TagError
from app.services.track_service import DuplicateTrackError

router = APIRouter(prefix="/tracks", tags=["tracks"])


def _schedule(background: BackgroundTasks, session_factory, track_id: int) -> None:
    """La descarga arranca cuando la respuesta ya ha salido, con su propia
    sesion de base de datos (la de la peticion ya estara cerrada)."""
    background.add_task(track_service.run_download, session_factory, track_id)


@router.get("", response_model=TrackPage)
def list_tracks(
    current_user: CurrentUser,
    db: DbSession,
    search: str | None = None,
    status_filter: TrackStatus | None = Query(default=None, alias="status"),
    tag_ids: list[int] = Query(default=[], alias="tag_id"),
    energy_min: int | None = Query(default=None, ge=1, le=5),
    energy_max: int | None = Query(default=None, ge=1, le=5),
    bpm_min: int | None = Query(default=None, ge=20, le=400),
    bpm_max: int | None = Query(default=None, ge=20, le=400),
    crate_id: int | None = None,
    sort: str = Query(default="recent", pattern="^(recent|energy|energy_asc|bpm|title|crate)$"),
    limit: int = Query(default=100, ge=1, le=500),
    offset: int = Query(default=0, ge=0),
) -> TrackPage:
    # Filtrar por una playlist ajena seria otra forma de verla
    if crate_id is not None and crate_service.get_visible(db, crate_id, current_user) is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Playlist no encontrada.")
    items, total = track_service.list_tracks(
        db,
        search=search,
        status=status_filter,
        tag_ids=tag_ids,
        energy_min=energy_min,
        energy_max=energy_max,
        bpm_min=bpm_min,
        bpm_max=bpm_max,
        crate_id=crate_id,
        sort=sort,
        limit=limit,
        offset=offset,
    )
    return TrackPage(
        items=[TrackOut.model_validate(t) for t in items],
        total=total,
        limit=limit,
        offset=offset,
    )


@router.post("/from-url", response_model=TrackOut, status_code=status.HTTP_202_ACCEPTED)
def add_from_url(
    payload: TrackFromUrl,
    background: BackgroundTasks,
    current_user: CurrentUser,
    db: DbSession,
    session_factory: SessionFactory,
) -> TrackOut:
    try:
        track = track_service.create_from_url(
            db, current_user, payload.url, crate_id=payload.crate_id
        )
    except LookupError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc
    except DuplicateTrackError as exc:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    db.commit()
    db.refresh(track)
    result = TrackOut.model_validate(track)
    _schedule(background, session_factory, track.id)
    return result


@router.post("/search/preview", response_model=SearchResults)
def preview_search(
    payload: TrackFromSearch, current_user: CurrentUser, db: DbSession
) -> SearchResults:
    """Devuelve los candidatos de YouTube para que el usuario elija cual quiere.

    Sincrono a proposito: el usuario esta esperando el listado. Es rapido
    porque solo pide el listado, no los metadatos completos de cada video.
    """
    try:
        resultados = downloader.search(payload.title, payload.artist, payload.version, payload.source)
    except DownloadError as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY, detail=str(exc)
        ) from exc

    ya_estan = track_service.existing_by_video_id(db, [r.video_id for r in resultados])
    limite = settings.max_song_duration_seconds
    search_history.record(
        db, current_user, payload.title, payload.artist, payload.version, len(resultados), payload.source
    )
    db.commit()

    return SearchResults(
        query=downloader.search_query(payload.title, payload.artist, payload.version, payload.source),
        candidates=[
            SearchCandidate(
                video_id=r.video_id,
                title=r.title,
                channel=r.channel,
                duration_seconds=r.duration_seconds,
                url=r.url,
                thumbnail_url=r.thumbnail_url,
                too_long=bool(r.duration_seconds and r.duration_seconds > limite),
                matches_version=downloader.es_version(r.title, payload.version),
                **track_service.library_fields(ya_estan.get(r.video_id)),
            )
            for r in resultados
        ],
    )


@router.post("/link/preview", response_model=SearchResults)
def preview_link(payload: LinkPreview, current_user: CurrentUser, db: DbSession) -> SearchResults:
    """Lo que hay detras de un enlace (una cancion o una playlist entera) para
    elegir que bajar, como los resultados de una busqueda."""
    aviso = None
    try:
        resultados = downloader.list_link(payload.url)
    except ProtegidoError as exc:
        # Protegido con DRM: no se salta. Se busca el mismo tema en YouTube,
        # que es lo que hacen las webs de "SoundCloud a mp3" con estos temas
        datos = soundcloud.titulo_y_artista(payload.url) if "soundcloud" in payload.url else None
        if datos is None:
            raise HTTPException(status_code=status.HTTP_502_BAD_GATEWAY, detail=str(exc)) from exc
        titulo, artista = datos
        try:
            resultados = downloader.search(titulo, artista)
        except DownloadError as exc2:
            raise HTTPException(status_code=status.HTTP_502_BAD_GATEWAY, detail=str(exc2)) from exc2
        nombre = f"{artista} – {titulo}" if artista else titulo
        aviso = (
            f"«{nombre}» está protegido con DRM en SoundCloud (es de una discográfica) y no "
            "se puede bajar de allí. Esto es lo que hay del mismo tema en YouTube."
        )
    except DownloadError as exc:
        raise HTTPException(status_code=status.HTTP_502_BAD_GATEWAY, detail=str(exc)) from exc
    ya_estan = track_service.existing_by_video_id(db, [r.video_id for r in resultados])
    limite = settings.max_song_duration_seconds
    return SearchResults(
        query=payload.url,
        notice=aviso,
        candidates=[
            SearchCandidate(
                video_id=r.video_id,
                title=r.title,
                channel=r.channel,
                duration_seconds=r.duration_seconds,
                url=r.url,
                thumbnail_url=r.thumbnail_url,
                too_long=bool(r.duration_seconds and r.duration_seconds > limite),
                **track_service.library_fields(ya_estan.get(r.video_id)),
            )
            for r in resultados
        ],
    )


@router.get("/search/history", response_model=list[SearchHistoryOut])
def search_history_list(
    current_user: CurrentUser,
    db: DbSession,
    limit: int = Query(30, ge=1, le=100),
    source: str | None = Query(None, pattern="^(youtube|soundcloud)$"),
) -> list[SearchHistoryOut]:
    """Las ultimas busquedas, la mas reciente primero; de un sitio si se pide."""
    return [
        SearchHistoryOut.model_validate(h) for h in search_history.recent(db, current_user, limit, source)
    ]


@router.delete("/search/history", status_code=status.HTTP_204_NO_CONTENT)
def search_history_clear(current_user: CurrentUser, db: DbSession) -> None:
    search_history.clear(db, current_user)
    db.commit()


@router.post("/search", response_model=TrackOut, status_code=status.HTTP_202_ACCEPTED)
def add_from_search(
    payload: TrackFromSearch,
    background: BackgroundTasks,
    current_user: CurrentUser,
    db: DbSession,
    session_factory: SessionFactory,
) -> TrackOut:
    try:
        track = track_service.create_from_search(db, current_user, payload.title, payload.artist)
    except DuplicateTrackError as exc:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    db.commit()
    db.refresh(track)
    result = TrackOut.model_validate(track)
    _schedule(background, session_factory, track.id)
    return result


@router.get("/preview")
def preview_candidate(
    current_user: CurrentUser, url: str = Query(..., description="URL del video")
):
    """Un fragmento de audio del candidato, para saber si es la version buena
    sin descargar la cancion entera."""
    if not downloader.is_supported_url(url):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST, detail="URL no valida."
        )
    try:
        fragmento = preview.build(url)
    except DownloadError as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY, detail=str(exc)
        ) from exc

    return FileResponse(
        fragmento,
        media_type="audio/mp4",
        filename="fragmento.m4a",
        content_disposition_type="inline",
    )


@router.post("/upload", response_model=TrackOut, status_code=status.HTTP_201_CREATED)
def upload_track(
    background: BackgroundTasks,
    current_user: CurrentUser,
    db: DbSession,
    session_factory: SessionFactory,
    audio: UploadFile = File(..., description="Fichero de audio propio"),
    title: str | None = Form(default=None),
    artist: str | None = Form(default=None),
) -> TrackOut:
    """Anade un fichero que ya tiene el usuario: una compra en Bandcamp o
    Beatport, una descarga de un record pool.

    No hay nada que descargar, asi que entra directamente como lista.
    """
    contenido = audio.file.read(settings.upload_max_bytes + 1)
    if len(contenido) > settings.upload_max_bytes:
        limite = settings.upload_max_bytes // (1024 * 1024)
        raise HTTPException(
            status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
            detail=f"El fichero supera el limite de {limite} MB.",
        )
    if not contenido:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST, detail="El fichero esta vacio."
        )

    try:
        track = track_service.create_from_upload(
            db,
            current_user,
            contenido=contenido,
            filename=audio.filename or "audio",
            title=title,
            artist=artist,
        )
    except DuplicateTrackError as exc:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(exc)) from exc
    except AudioFileError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

    artistas = artist_service.link_track_artists(db, track)
    nuevos = [a.id for a in artistas if a.enrichment_status == EnrichmentStatus.pending]
    db.commit()
    db.refresh(track)
    resultado = TrackOut.model_validate(track)
    if nuevos:
        background.add_task(artist_service.run_enrichment, session_factory, nuevos)
    background.add_task(track_service.analyze_bpm, session_factory, track.id)
    background.add_task(track_service.compute_waveform, session_factory, track.id)
    background.add_task(track_service.prepare_mp3, session_factory, track.id)
    return resultado


def _get_or_404(db, track_id: int):
    track = track_service.get_by_id(db, track_id)
    if track is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Cancion no encontrada.")
    return track


@router.get("/{track_id}", response_model=TrackOut)
def get_track(track_id: int, current_user: CurrentUser, db: DbSession) -> TrackOut:
    return TrackOut.model_validate(_get_or_404(db, track_id))


@router.patch("/{track_id}", response_model=TrackOut)
def update_track(
    track_id: int,
    payload: TrackUpdate,
    background: BackgroundTasks,
    current_user: CurrentUser,
    db: DbSession,
    session_factory: SessionFactory,
) -> TrackOut:
    track = _get_or_404(db, track_id)
    nombre_antes = (track.title, track.artist_text)
    if payload.title is not None:
        track.title = payload.title.strip()
    if payload.artist_text is not None:
        track.artist_text = payload.artist_text.strip() or None
    if payload.energy is not None:
        track.energy = payload.energy
    if payload.bpm is not None:
        track.bpm = payload.bpm
    track.updated_at = utcnow()
    db.commit()
    db.refresh(track)
    # El mp3 lleva el titulo y el artista dentro: con otros, se rehace
    if (track.title, track.artist_text) != nombre_antes:
        mp3_service.forget(track.file_path)
        background.add_task(track_service.prepare_mp3, session_factory, track.id)
    return TrackOut.model_validate(track)


@router.get("/{track_id}/crate-suggestions", response_model=list[CrateSuggestion])
def crate_suggestions(track_id: int, current_user: CurrentUser, db: DbSession) -> list[CrateSuggestion]:
    """Hasta tres crates donde encajaria, por lo que ya hay dentro de cada uno."""
    track = _get_or_404(db, track_id)
    return [
        CrateSuggestion(crate_id=s.crate.id, name=s.crate.name, reasons=s.motivos)
        for s in crate_suggestions_service.suggest(db, track, current_user)
    ]


@router.put("/{track_id}/crate", response_model=TrackOut)
def move_track_to_crate(
    track_id: int, payload: TrackCrateMove, current_user: CurrentUser, db: DbSession
) -> TrackOut:
    track = _get_or_404(db, track_id)
    try:
        track_service.move_to_crate(db, track, payload.crate_id, payload.from_crate_id, current_user)
    except LookupError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc
    db.commit()
    db.refresh(track)
    return TrackOut.model_validate(track)


@router.put("/{track_id}/tags", response_model=TrackOut)
def set_track_tags(
    track_id: int, payload: TrackTagsUpdate, current_user: CurrentUser, db: DbSession
) -> TrackOut:
    track = _get_or_404(db, track_id)
    try:
        tags = tag_service.get_many(db, payload.tag_ids)
    except TagError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    track_service.set_tags(db, track, tags)
    db.commit()
    db.refresh(track)
    return TrackOut.model_validate(track)


@router.put("/{track_id}/artists", response_model=TrackOut)
def set_track_artists(
    track_id: int,
    payload: TrackArtistsUpdate,
    background: BackgroundTasks,
    current_user: CurrentUser,
    db: DbSession,
    session_factory: SessionFactory,
) -> TrackOut:
    """Corrige a mano quien toca la cancion. Los artistas que no existieran se
    crean y se mandan a enriquecer."""
    track = _get_or_404(db, track_id)
    nombres = [n.strip() for n in payload.names if n.strip()]
    try:
        artists = artist_service.set_track_artists(db, track, nombres)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    nuevos = [a.id for a in artists if a.enrichment_status == EnrichmentStatus.pending]
    db.commit()
    db.refresh(track)
    result = TrackOut.model_validate(track)
    if nuevos:
        background.add_task(artist_service.run_enrichment, session_factory, nuevos)
    return result


@router.post("/{track_id}/analyze", response_model=TrackOut)
def analyze_track_bpm(
    track_id: int, current_user: CurrentUser, db: DbSession, session_factory: SessionFactory
) -> TrackOut:
    """Vuelve a medir el tempo, pisando el que hubiera.

    Sincrono a proposito: lo lanza el usuario desde la fila y quiere ver el
    numero. Tarda unos segundos.
    """
    track = _get_or_404(db, track_id)
    if track.status != TrackStatus.ready:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="La cancion todavia no esta descargada.",
        )
    track_service.analyze_bpm(session_factory, track_id, force=True)
    # El analisis escribe desde otra sesion. InnoDB trabaja en REPEATABLE READ,
    # asi que esta seguiria viendo su instantanea anterior: hay que cerrar la
    # transaccion para leer el valor nuevo.
    db.commit()
    db.refresh(track)
    return TrackOut.model_validate(track)


@router.post("/{track_id}/retry", response_model=TrackOut, status_code=status.HTTP_202_ACCEPTED)
def retry_track(
    track_id: int,
    background: BackgroundTasks,
    current_user: CurrentUser,
    db: DbSession,
    session_factory: SessionFactory,
) -> TrackOut:
    track = _get_or_404(db, track_id)
    if track.status != TrackStatus.error:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Solo se pueden reintentar las descargas que han fallado.",
        )
    track.status = TrackStatus.pending
    track.error_message = None
    track.updated_at = utcnow()
    db.commit()
    db.refresh(track)
    result = TrackOut.model_validate(track)
    _schedule(background, session_factory, track.id)
    return result


@router.post("/export")
def export_tracks(payload: TrackExport, current_user: CurrentUser, db: DbSession):
    """Las canciones elegidas en un zip, en el orden en que llegan."""
    por_id = {
        t.id: t
        for t in db.scalars(select(Track).where(Track.id.in_(payload.track_ids)))
    }
    pedidas = [por_id[i] for i in dict.fromkeys(payload.track_ids) if i in por_id]
    tracks = zip_export.descargadas(pedidas)
    if not tracks:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Ninguna de esas canciones esta descargada en el servidor.",
        )

    destino = zip_export.build_zip([("", t) for t in tracks])
    return FileResponse(
        destino,
        media_type="application/zip",
        filename=f"djwill-{utcnow():%Y%m%d-%H%M}.zip",
        background=BackgroundTask(destino.unlink, missing_ok=True),
    )


@router.get("/{track_id}/file")
def get_track_file(track_id: int, current_user: CurrentUser, db: DbSession):
    """Sirve el mp3 para reproducir o descargar. Soporta peticiones Range, que
    es lo que permite mover la barra del reproductor sin bajar todo el fichero."""
    track = _get_or_404(db, track_id)
    if track.status != TrackStatus.ready or not track.file_path:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT, detail="La cancion todavia no esta lista."
        )
    path = Path(track.file_path)
    if not path.exists():
        raise HTTPException(
            status_code=status.HTTP_410_GONE,
            detail="El fichero ya no esta en el disco del servidor.",
        )
    return FileResponse(
        path,
        media_type=track_service.media_type(path),
        filename=track_service.download_filename(track),
        content_disposition_type="inline",
    )


@router.get("/{track_id}/mp3")
def get_track_mp3(track_id: int, current_user: CurrentUser, db: DbSession):
    """La cancion para guardarla, en mp3 como las del zip. Si no se puede
    convertir, va en su formato original."""
    track = _get_or_404(db, track_id)
    if track.status != TrackStatus.ready or not zip_export.descargadas([track]):
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="La cancion no esta descargada en el servidor.",
        )
    (path,) = mp3_service.as_mp3_many([track])
    nombre = Path(track_service.download_filename(track)).with_suffix(path.suffix).name
    return FileResponse(path, media_type=track_service.media_type(path), filename=nombre)


@router.get("/{track_id}/waveform", response_model=WaveformOut)
def get_track_waveform(
    track_id: int,
    current_user: CurrentUser,
    db: DbSession,
    session_factory: SessionFactory,
    response: Response,
) -> WaveformOut:
    """Forma de onda para pintar en la fila, como la vista general de un CDJ.

    Las canciones anteriores a esta funcion no la tienen: se calcula aqui la
    primera vez, en un segundo o dos, y ya queda guardada.
    """
    track = _get_or_404(db, track_id)
    if track.status != TrackStatus.ready:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT, detail="La cancion todavia no esta lista."
        )
    datos = track.waveform or track_service.compute_waveform(session_factory, track_id)
    if datos is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="No se ha podido calcular la forma de onda.",
        )
    # El audio de una cancion no cambia, y su onda tampoco
    response.headers["Cache-Control"] = "private, max-age=86400"
    bandas = waveform_service.decode(datos)
    return WaveformOut(bins=len(bandas["low"]), **bandas)


@router.delete("/{track_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_track(track_id: int, current_user: CurrentUser, db: DbSession) -> Response:
    track = _get_or_404(db, track_id)
    track_service.delete_track(db, track)
    return Response(status_code=status.HTTP_204_NO_CONTENT)
