"""widen_refresh_token_column

Revision ID: 202608050001
Revises: 202608040001
Create Date: 2026-12-08 20:45:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = "202608050001"
down_revision: Union[str, Sequence[str], None] = "202608040001"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def _get_token_column(conn):
    inspector = sa.inspect(conn)
    for col in inspector.get_columns("refresh_tokens"):
        if col["name"] == "token":
            return col
    return None


def upgrade() -> None:
    conn = op.get_bind()
    token_col = _get_token_column(conn)
    if not token_col:
        return

    col_type = token_col["type"]
    if not (isinstance(col_type, sa.String) and col_type.length is not None and col_type.length < 1024):
        return

    if conn.dialect.name == "sqlite":
        with op.batch_alter_table("refresh_tokens") as batch_op:
            batch_op.alter_column(
                "token",
                existing_type=sa.String(length=col_type.length),
                type_=sa.String(length=1024),
                existing_nullable=False,
            )
    else:
        op.alter_column(
            "refresh_tokens",
            "token",
            existing_type=sa.String(length=col_type.length),
            type_=sa.String(length=1024),
            existing_nullable=False,
        )


def downgrade() -> None:
    conn = op.get_bind()
    token_col = _get_token_column(conn)
    if not token_col:
        return

    col_type = token_col["type"]
    if not (isinstance(col_type, sa.String) and (col_type.length is None or col_type.length > 255)):
        return

    existing_length = col_type.length or 1024
    if conn.dialect.name == "sqlite":
        with op.batch_alter_table("refresh_tokens") as batch_op:
            batch_op.alter_column(
                "token",
                existing_type=sa.String(length=existing_length),
                type_=sa.String(length=255),
                existing_nullable=False,
            )
    else:
        op.alter_column(
            "refresh_tokens",
            "token",
            existing_type=sa.String(length=existing_length),
            type_=sa.String(length=255),
            existing_nullable=False,
        )

