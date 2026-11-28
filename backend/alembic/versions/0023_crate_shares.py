"""Playlists con dueño: cada uno ve las suyas y las que le comparten

Revision ID: 0023
Revises: 0022
"""

import sqlalchemy as sa
from alembic import op

revision = "0023"
down_revision = "0022"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "crate_shares",
        sa.Column("crate_id", sa.Integer, sa.ForeignKey("crates.id", ondelete="CASCADE"), primary_key=True),
        sa.Column("user_id", sa.Integer, sa.ForeignKey("users.id", ondelete="CASCADE"), primary_key=True),
        sa.Column("created_at", sa.DateTime, nullable=False),
        mysql_engine="InnoDB",
    )
    # El nombre ya no es unico en toda la aplicacion, sino por dueño
    op.create_unique_constraint("uq_crates_owner_slug", "crates", ["created_by_user_id", "slug"])
    op.drop_constraint("uq_crates_slug", "crates", type_="unique")


def downgrade() -> None:
    op.create_unique_constraint("uq_crates_slug", "crates", ["slug"])
    op.drop_constraint("uq_crates_owner_slug", "crates", type_="unique")
    op.drop_table("crate_shares")
