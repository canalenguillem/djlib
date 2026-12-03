"""Telegram vinculado a cada usuario, para entrar desde la Mini App

Revision ID: 0027
Revises: 0026
"""

import sqlalchemy as sa
from alembic import op

revision = "0027"
down_revision = "0026"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("users", sa.Column("telegram_id", sa.BigInteger, nullable=True))
    op.add_column("users", sa.Column("telegram_link_hash", sa.String(64), nullable=True))
    op.add_column("users", sa.Column("telegram_link_expires_at", sa.DateTime, nullable=True))
    op.create_unique_constraint("uq_users_telegram_id", "users", ["telegram_id"])
    op.create_unique_constraint("uq_users_telegram_link_hash", "users", ["telegram_link_hash"])


def downgrade() -> None:
    op.drop_constraint("uq_users_telegram_link_hash", "users", type_="unique")
    op.drop_constraint("uq_users_telegram_id", "users", type_="unique")
    op.drop_column("users", "telegram_link_expires_at")
    op.drop_column("users", "telegram_link_hash")
    op.drop_column("users", "telegram_id")
