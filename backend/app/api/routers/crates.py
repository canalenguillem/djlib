from fastapi import APIRouter, HTTPException, Response, status
from fastapi.responses import FileResponse
from sqlalchemy import select
from starlette.background import BackgroundTask

from app.api.deps import CurrentUser, DbSession
from app.core.time import utcnow
from app.models.crate import Crate
from app.models.user import User
from app.schemas.crate import (
    CrateCreate,
    CrateDetail,
    CrateReorder,
    CrateShares,
    CrateSummary,
    CrateTrackAdd,
    CrateUpdate,
    ShareCandidate,
)
from app.schemas.track import TrackOut
from app.services import crate_service, zip_export
from app.services.crate_service import CrateError

router = APIRouter(prefix="/crates", tags=["crates"])


def _completar(resumen: CrateSummary, crate: Crate, user: User) -> None:
    resumen.track_count = len(crate.entries)
    resumen.total_seconds = crate.total_seconds
    resumen.owner_username = crate.owner.username if crate.owner else None
    resumen.is_owner = crate_service.es_dueno(crate, user)
    resumen.shared_with = sorted(s.user.username for s in crate.shares)


def _summary(crate: Crate, user: User) -> CrateSummary:
    resumen = CrateSummary.model_validate(crate)
    _completar(resumen, crate, user)
    return resumen


def _detail(crate: Crate, user: User) -> CrateDetail:
    detalle = CrateDetail.model_validate(crate)
    _completar(detalle, crate, user)
    detalle.tracks = [TrackOut.model_validate(t) for t in crate.tracks]
    return detalle


def _get_or_404(db, crate_id: int, user: User) -> Crate:
    """Las de otros que no te han compartido no existen para ti."""
    crate = crate_service.get_visible(db, crate_id, user)
    if crate is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Playlist no encontrada.")
    return crate


def _del_dueno(db, crate_id: int, user: User) -> Crate:
    crate = _get_or_404(db, crate_id, user)
    if not crate_service.es_dueno(crate, user):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Solo quien creó la playlist puede renombrarla, borrarla o compartirla.",
        )
    return crate


def _conflicto(exc: CrateError) -> HTTPException:
    return HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(exc))


@router.get("", response_model=list[CrateSummary])
def list_crates(current_user: CurrentUser, db: DbSession):
    return [_summary(c, current_user) for c in crate_service.list_crates(db, current_user)]


@router.get("/share-candidates", response_model=list[ShareCandidate])
def share_candidates(current_user: CurrentUser, db: DbSession) -> list[ShareCandidate]:
    """Con quien se puede compartir: los demas usuarios activos."""
    usuarios = db.scalars(
        select(User).where(User.is_active.is_(True), User.id != current_user.id).order_by(User.username)
    )
    return [ShareCandidate(id=u.id, username=u.username) for u in usuarios]


@router.post("", response_model=CrateDetail, status_code=status.HTTP_201_CREATED)
def create_crate(payload: CrateCreate, current_user: CurrentUser, db: DbSession) -> CrateDetail:
    try:
        crate = crate_service.create_crate(
            db,
            name=payload.name,
            user=current_user,
            description=payload.description,
            track_ids=payload.track_ids,
        )
        db.commit()
    except CrateError as exc:
        db.rollback()
        raise _conflicto(exc) from exc
    db.refresh(crate)
    return _detail(crate, current_user)


@router.get("/{crate_id}", response_model=CrateDetail)
def get_crate(crate_id: int, current_user: CurrentUser, db: DbSession) -> CrateDetail:
    return _detail(_get_or_404(db, crate_id, current_user), current_user)


@router.patch("/{crate_id}", response_model=CrateDetail)
def update_crate(
    crate_id: int, payload: CrateUpdate, current_user: CurrentUser, db: DbSession
) -> CrateDetail:
    crate = _del_dueno(db, crate_id, current_user)
    datos = payload.model_dump(exclude_unset=True)
    try:
        if "name" in datos and datos["name"]:
            crate_service.rename_crate(db, crate, datos["name"])
        if "description" in datos:
            crate.description = (datos["description"] or "").strip() or None
            crate.updated_at = utcnow()
        db.commit()
    except CrateError as exc:
        db.rollback()
        raise _conflicto(exc) from exc
    db.refresh(crate)
    return _detail(crate, current_user)


@router.delete("/{crate_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_crate(crate_id: int, current_user: CurrentUser, db: DbSession) -> Response:
    crate = _del_dueno(db, crate_id, current_user)
    db.delete(crate)
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.get("/{crate_id}/export")
def export_crate(crate_id: int, current_user: CurrentUser, db: DbSession):
    """Descarga el crate entero en un zip, numerado en orden.

    Es el puente con la noche del bolo: se descomprime en el USB y las
    canciones quedan en el orden del set, listas para rekordbox o un CDJ.
    """
    crate = _get_or_404(db, crate_id, current_user)
    listas = set(zip_export.descargadas(crate.tracks))
    entradas = [
        (f"{posicion:02d} - ", track)
        for posicion, track in enumerate(crate.tracks, start=1)
        if track in listas
    ]
    if not entradas:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="La playlist no tiene ninguna cancion descargada.",
        )

    destino = zip_export.build_zip(entradas)
    return FileResponse(
        destino,
        media_type="application/zip",
        filename=f"{zip_export.nombre_seguro(crate.name)}.zip",
        background=BackgroundTask(destino.unlink, missing_ok=True),
    )


@router.post("/{crate_id}/tracks", response_model=CrateDetail)
def add_track(
    crate_id: int, payload: CrateTrackAdd, current_user: CurrentUser, db: DbSession
) -> CrateDetail:
    crate = _get_or_404(db, crate_id, current_user)
    try:
        crate_service.add_track(db, crate, payload.track_id)
        db.commit()
    except CrateError as exc:
        db.rollback()
        raise _conflicto(exc) from exc
    db.refresh(crate)
    return _detail(crate, current_user)


@router.delete("/{crate_id}/tracks/{track_id}", response_model=CrateDetail)
def remove_track(
    crate_id: int, track_id: int, current_user: CurrentUser, db: DbSession
) -> CrateDetail:
    crate = _get_or_404(db, crate_id, current_user)
    try:
        crate_service.remove_track(db, crate, track_id)
        db.commit()
    except CrateError as exc:
        db.rollback()
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc
    db.refresh(crate)
    return _detail(crate, current_user)


@router.put("/{crate_id}/order", response_model=CrateDetail)
def reorder_crate(
    crate_id: int, payload: CrateReorder, current_user: CurrentUser, db: DbSession
) -> CrateDetail:
    """Fija el orden mandando la lista completa: dos reordenaciones seguidas no
    pueden dejar el crate en un estado a medias."""
    crate = _get_or_404(db, crate_id, current_user)
    try:
        crate_service.reorder(db, crate, payload.track_ids)
        db.commit()
    except CrateError as exc:
        db.rollback()
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    db.refresh(crate)
    return _detail(crate, current_user)


@router.put("/{crate_id}/shares", response_model=CrateDetail)
def set_shares(
    crate_id: int, payload: CrateShares, current_user: CurrentUser, db: DbSession
) -> CrateDetail:
    """Comparte la playlist con estos usuarios (y deja de compartirla con los
    demas). Solo el dueño."""
    crate = _del_dueno(db, crate_id, current_user)
    try:
        crate_service.set_shares(db, crate, payload.user_ids)
        db.commit()
    except CrateError as exc:
        db.rollback()
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    db.refresh(crate)
    return _detail(crate, current_user)
