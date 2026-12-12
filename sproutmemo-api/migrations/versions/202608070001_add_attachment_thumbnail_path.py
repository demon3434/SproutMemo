"""add_attachment_thumbnail_path

Revision ID: 202608070001
Revises: 202608060001
Create Date: 2026-12-08 23:50:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = "202608070001"
down_revision: Union[str, Sequence[str], None] = "202608060001"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def _has_column(conn, table_name: str, column_name: str) -> bool:
    inspector = sa.inspect(conn)
    return any(col.get("name") == column_name for col in inspector.get_columns(table_name))


def upgrade() -> None:
    conn = op.get_bind()
    if not _has_column(conn, "attachments", "thumbnail_path"):
        op.add_column(
            "attachments",
            sa.Column("thumbnail_path", sa.String(length=255), nullable=True),
        )


def downgrade() -> None:
    conn = op.get_bind()
    if _has_column(conn, "attachments", "thumbnail_path"):
        op.drop_column("attachments", "thumbnail_path")

