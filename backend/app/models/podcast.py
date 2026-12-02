from datetime import datetime

from sqlalchemy import (
    BigInteger,
    Boolean,
    DateTime,
    Float,
    ForeignKey,
    Index,
    Integer,
    String,
    Text,
    UniqueConstraint,
)
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.core.time import utcnow
from app.db.base import Base

# Estados de un episodio. "none": se conoce pero no se ha pedido bajar
NONE, PENDING, DOWNLOADING, READY, ERROR = "none", "pending", "downloading", "ready", "error"


class PodcastChannel(Base):
    """Un canal de YouTube que un usuario sigue como podcast."""

    __tablename__ = "podcast_channels"
    __table_args__ = (
        UniqueConstraint("user_id", "youtube_id", name="uq_podcast_channel_user"),
        {"mysql_engine": "InnoDB"},
    )

    id: Mapped[int] = mapped_column(primary_key=True)
    user_id: Mapped[int] = mapped_column(
        Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True
    )
    youtube_id: Mapped[str] = mapped_column(String(64), nullable=False)
    url: Mapped[str] = mapped_column(String(300), nullable=False)
    title: Mapped[str] = mapped_column(String(300), nullable=False)
    avatar_url: Mapped[str | None] = mapped_column(String(600), nullable=True)
    # Bajar solos los episodios nuevos, ademas de avisar
    auto_download: Mapped[bool] = mapped_column(Boolean, nullable=False, default=True)
    last_checked_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime, nullable=False, default=utcnow)

    episodes: Mapped[list["PodcastEpisode"]] = relationship(
        back_populates="channel", cascade="all, delete-orphan", passive_deletes=True
    )


class PodcastEpisode(Base):
    """Un video del canal. Lleva tambien lo del oyente (por donde va, si lo ha
    oido): el canal es de un solo usuario, asi que no hace falta otra tabla."""

    __tablename__ = "podcast_episodes"
    __table_args__ = (
        UniqueConstraint("channel_id", "video_id", name="uq_podcast_episode_video"),
        Index("ix_podcast_episodes_status", "status"),
        {"mysql_engine": "InnoDB"},
    )

    id: Mapped[int] = mapped_column(primary_key=True)
    channel_id: Mapped[int] = mapped_column(
        Integer, ForeignKey("podcast_channels.id", ondelete="CASCADE"), nullable=False, index=True
    )
    video_id: Mapped[str] = mapped_column(String(64), nullable=False)
    title: Mapped[str] = mapped_column(String(300), nullable=False)
    duration_seconds: Mapped[int | None] = mapped_column(Integer, nullable=True)
    thumbnail_url: Mapped[str | None] = mapped_column(String(600), nullable=True)
    published_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True)
    # Puesto en el canal: mayor es mas nuevo. La fecha del listado es
    # aproximada ("hace 3 dias") y no sirve para ordenar; el orden en que los
    # da YouTube, si
    rank: Mapped[int] = mapped_column(Integer, nullable=False, default=0)

    status: Mapped[str] = mapped_column(String(16), nullable=False, default=NONE)
    error_message: Mapped[str | None] = mapped_column(Text, nullable=True)
    file_path: Mapped[str | None] = mapped_column(String(500), nullable=True)
    file_size: Mapped[int | None] = mapped_column(BigInteger, nullable=True)

    position_seconds: Mapped[float] = mapped_column(Float, nullable=False, default=0)
    listened: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)
    listened_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True)
    # Ha salido despues de dar de alta el canal y aun no se ha visto: el aviso
    is_new: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)

    created_at: Mapped[datetime] = mapped_column(DateTime, nullable=False, default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, nullable=False, default=utcnow, onupdate=utcnow
    )

    channel: Mapped[PodcastChannel] = relationship(back_populates="episodes")
