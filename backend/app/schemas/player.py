from pydantic import BaseModel, Field, model_validator

from app.schemas.track import TrackOut

# Una cola mas larga no tiene sentido y engordaria cada guardado
MAX_COLA = 2000


class PlayerStateIn(BaseModel):
    track_ids: list[int] = Field(default_factory=list, max_length=MAX_COLA)
    orden: list[int] = Field(default_factory=list, max_length=MAX_COLA)
    puesto: int | None = None
    posicion: float = Field(default=0, ge=0)
    origen: str | None = Field(default=None, max_length=200)
    aleatorio: bool = False

    @model_validator(mode="after")
    def coherente(self) -> "PlayerStateIn":
        if sorted(self.orden) != list(range(len(self.track_ids))):
            raise ValueError("El orden no corresponde a la lista.")
        if self.puesto is not None and not 0 <= self.puesto < len(self.orden):
            raise ValueError("El puesto esta fuera de la cola.")
        return self


class PlayerStateOut(BaseModel):
    tracks: list[TrackOut]
    orden: list[int]
    puesto: int | None
    posicion: float
    origen: str | None
    aleatorio: bool
