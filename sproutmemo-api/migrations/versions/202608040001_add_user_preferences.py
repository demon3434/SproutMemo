"""add_user_preferences

Revision ID: 202608040001
Revises: 202608030001
Create Date: 2026-12-08 15:10:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = "202608040001"
down_revision: Union[str, Sequence[str], None] = "202608030001"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    conn = op.get_bind()
    inspector = sa.inspect(conn)
    existing_cols = {col["name"] for col in inspector.get_columns("users")}

    if "theme_id" not in existing_cols:
        op.add_column(
            "users",
            sa.Column("theme_id", sa.Integer(), nullable=False, server_default="18"),
        )
    if "video_quality" not in existing_cols:
        op.add_column(
            "users",
            sa.Column("video_quality", sa.String(length=16), nullable=False, server_default="720p"),
        )


def downgrade() -> None:
    conn = op.get_bind()
    inspector = sa.inspect(conn)
    existing_cols = {col["name"] for col in inspector.get_columns("users")}

    if "video_quality" in existing_cols:
        op.drop_column("users", "video_quality")
    if "theme_id" in existing_cols:
        op.drop_column("users", "theme_id")

