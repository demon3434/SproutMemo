"""add_notes_list_composite_index

Revision ID: 202608060001
Revises: 202608050001
Create Date: 2026-12-08 22:10:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = "202608060001"
down_revision: Union[str, Sequence[str], None] = "202608050001"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

INDEX_NAME = "ix_notes_student_deleted_sem_created"


def _has_index(conn, table_name: str, index_name: str) -> bool:
    inspector = sa.inspect(conn)
    return any(idx.get("name") == index_name for idx in inspector.get_indexes(table_name))


def upgrade() -> None:
    conn = op.get_bind()
    if not _has_index(conn, "notes", INDEX_NAME):
        op.create_index(
            INDEX_NAME,
            "notes",
            ["student_id", "is_deleted", "semester_id", "created_at"],
            unique=False,
        )


def downgrade() -> None:
    conn = op.get_bind()
    if _has_index(conn, "notes", INDEX_NAME):
        op.drop_index(INDEX_NAME, table_name="notes")

