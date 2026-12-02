"""Podcasts: canales de YouTube y sus episodios, y el menu

Revision ID: 0026
Revises: 0025
"""

import json

import sqlalchemy as sa
from alembic import op

revision = "0026"
down_revision = "0025"
branch_labels = None
depends_on = None

users = sa.table("users", sa.column("id", sa.Integer), sa.column("menus", sa.JSON))


def _cambiar(cambio) -> None:
    conexion = op.get_bind()
    for id_, menus in conexion.execute(sa.select(users.c.id, users.c.menus)).all():
        # Vacio es todos: a esos les llega el menu nuevo sin hacer nada
        if menus is None:
            continue
        if isinstance(menus, str):
            menus = json.loads(menus)
        nuevos = cambio(menus)
        if nuevos != menus:
            conexion.execute(users.update().where(users.c.id == id_).values(menus=nuevos))


def upgrade() -> None:
    op.create_table(
        "podcast_channels",
        sa.Column("id", sa.Integer, primary_key=True),
        sa.Column("user_id", sa.Integer, sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False),
        sa.Column("youtube_id", sa.String(64), nullable=False),
        sa.Column("url", sa.String(300), nullable=False),
        sa.Column("title", sa.String(300), nullable=False),
        sa.Column("avatar_url", sa.String(600), nullable=True),
        sa.Column("auto_download", sa.Boolean, nullable=False, server_default=sa.true()),
        sa.Column("last_checked_at", sa.DateTime, nullable=True),
        sa.Column("created_at", sa.DateTime, nullable=False),
        sa.UniqueConstraint("user_id", "youtube_id", name="uq_podcast_channel_user"),
        mysql_engine="InnoDB",
    )
    op.create_index("ix_podcast_channels_user_id", "podcast_channels", ["user_id"])
    op.create_table(
        "podcast_episodes",
        sa.Column("id", sa.Integer, primary_key=True),
        sa.Column(
            "channel_id",
            sa.Integer,
            sa.ForeignKey("podcast_channels.id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.Column("video_id", sa.String(64), nullable=False),
        sa.Column("title", sa.String(300), nullable=False),
        sa.Column("duration_seconds", sa.Integer, nullable=True),
        sa.Column("thumbnail_url", sa.String(600), nullable=True),
        sa.Column("published_at", sa.DateTime, nullable=True),
        sa.Column("rank", sa.Integer, nullable=False, server_default="0"),
        sa.Column("status", sa.String(16), nullable=False, server_default="none"),
        sa.Column("error_message", sa.Text, nullable=True),
        sa.Column("file_path", sa.String(500), nullable=True),
        sa.Column("file_size", sa.BigInteger, nullable=True),
        sa.Column("position_seconds", sa.Float, nullable=False, server_default="0"),
        sa.Column("listened", sa.Boolean, nullable=False, server_default=sa.false()),
        sa.Column("listened_at", sa.DateTime, nullable=True),
        sa.Column("is_new", sa.Boolean, nullable=False, server_default=sa.false()),
        sa.Column("created_at", sa.DateTime, nullable=False),
        sa.Column("updated_at", sa.DateTime, nullable=False),
        sa.UniqueConstraint("channel_id", "video_id", name="uq_podcast_episode_video"),
        mysql_engine="InnoDB",
    )
    op.create_index("ix_podcast_episodes_channel_id", "podcast_episodes", ["channel_id"])
    op.create_index("ix_podcast_episodes_status", "podcast_episodes", ["status"])
    # Quien podia escuchar, puede oir podcasts
    _cambiar(lambda m: m + ["podcasts"] if "listen" in m and "podcasts" not in m else m)


def downgrade() -> None:
    _cambiar(lambda m: [x for x in m if x != "podcasts"])
    op.drop_table("podcast_episodes")
    op.drop_table("podcast_channels")
