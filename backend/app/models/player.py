from datetime import datetime

from sqlalchemy import JSON, Boolean, DateTime, Float, ForeignKey, Integer, String
from sqlalchemy.orm import Mapped, mapped_column

from app.core.time import utcnow
from app.db.base import Base


class PlayerState(Base):
    """Donde se quedo el reproductor de cada usuario: la cola, cual sonaba y
    por que segundo iba. Asi al volver, al dia siguiente o desde otro
    dispositivo, sigue donde lo dejo."""

    __tablename__ = "player_states"
    __table_args__ = ({"mysql_engine": "InnoDB"},)

    user_id: Mapped[int] = mapped_column(
        Integer, ForeignKey("users.id", ondelete="CASCADE"), primary_key=True
    )
    # Las canciones en su orden original, y el orden en que suenan (posiciones
    # en la lista: distinto si esta el aleatorio)
    track_ids: Mapped[list[int]] = mapped_column(JSON, nullable=False)
    orden: Mapped[list[int]] = mapped_column(JSON, nullable=False)
    puesto: Mapped[int | None] = mapped_column(Integer, nullable=True)
    posicion: Mapped[float] = mapped_column(Float, nullable=False, default=0)
    origen: Mapped[str | None] = mapped_column(String(200), nullable=True)
    aleatorio: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, nullable=False, default=utcnow, onupdate=utcnow
    )
