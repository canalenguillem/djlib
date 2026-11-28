"""La cola del reproductor de cada usuario, para seguir donde lo dejo."""

from fastapi import APIRouter, Response, status
from sqlalchemy import select

from app.api.deps import CurrentUser, DbSession
from app.models.player import PlayerState
from app.models.track import Track
from app.schemas.player import PlayerStateIn, PlayerStateOut
from app.schemas.track import TrackOut

router = APIRouter(prefix="/me/player", tags=["player"])


@router.get("", response_model=PlayerStateOut | None)
def ver(current_user: CurrentUser, db: DbSession) -> PlayerStateOut | None:
    """La cola guardada, con las canciones enteras. Las que se hayan borrado
    desde entonces se quitan, y el orden y el puesto se ajustan."""
    estado = db.get(PlayerState, current_user.id)
    if estado is None or not estado.track_ids:
        return None
    existen = {t.id: t for t in db.scalars(select(Track).where(Track.id.in_(estado.track_ids)))}
    # Posicion vieja en la lista -> posicion nueva, para las que siguen
    nuevas: dict[int, int] = {}
    tracks: list[Track] = []
    for vieja, track_id in enumerate(estado.track_ids):
        if track_id in existen:
            nuevas[vieja] = len(tracks)
            tracks.append(existen[track_id])
    if not tracks:
        return None
    orden = [nuevas[i] for i in estado.orden if i in nuevas]
    puesto = estado.puesto
    posicion = estado.posicion
    if puesto is not None:
        sonaba = estado.orden[puesto] if puesto < len(estado.orden) else None
        if sonaba in nuevas:
            puesto = orden.index(nuevas[sonaba])
        else:
            # La que sonaba ya no esta: se sigue por la siguiente que quede
            restantes = [nuevas[i] for i in estado.orden[puesto:] if i in nuevas]
            puesto = orden.index(restantes[0]) if restantes else None
            posicion = 0
    return PlayerStateOut(
        tracks=[TrackOut.model_validate(t) for t in tracks],
        orden=orden,
        puesto=puesto,
        posicion=posicion,
        origen=estado.origen,
        aleatorio=estado.aleatorio,
    )


@router.put("", status_code=status.HTTP_204_NO_CONTENT)
def guardar(payload: PlayerStateIn, current_user: CurrentUser, db: DbSession) -> Response:
    estado = db.get(PlayerState, current_user.id)
    if estado is None:
        estado = PlayerState(user_id=current_user.id)
        db.add(estado)
    estado.track_ids = payload.track_ids
    estado.orden = payload.orden
    estado.puesto = payload.puesto
    estado.posicion = payload.posicion
    estado.origen = payload.origen
    estado.aleatorio = payload.aleatorio
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)
