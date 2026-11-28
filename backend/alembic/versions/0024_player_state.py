"""Estado del reproductor de cada usuario (cola y posicion)

Revision ID: 0024
Revises: 0023
"""

import sqlalchemy as sa
from alembic import op

revision = "0024"
down_revision = "0023"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "player_states",
        sa.Column("user_id", sa.Integer, sa.ForeignKey("users.id", ondelete="CASCADE"), primary_key=True),
        sa.Column("track_ids", sa.JSON, nullable=False),
        sa.Column("orden", sa.JSON, nullable=False),
        sa.Column("puesto", sa.Integer, nullable=True),
        sa.Column("posicion", sa.Float, nullable=False, server_default="0"),
        sa.Column("origen", sa.String(200), nullable=True),
        sa.Column("aleatorio", sa.Boolean, nullable=False, server_default=sa.false()),
        sa.Column("updated_at", sa.DateTime, nullable=False),
        mysql_engine="InnoDB",
    )


def downgrade() -> None:
    op.drop_table("player_states")
