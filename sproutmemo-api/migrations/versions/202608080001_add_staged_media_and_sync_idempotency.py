"""add_staged_media_and_sync_idempotency

Revision ID: 202608080001
Revises: 202608070001
Create Date: 2026-12-10 23:20:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = "202608080001"
down_revision: Union[str, Sequence[str], None] = "202608070001"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def _has_table(conn, table_name: str) -> bool:
    inspector = sa.inspect(conn)
    return table_name in inspector.get_table_names()


def _has_column(conn, table_name: str, column_name: str) -> bool:
    inspector = sa.inspect(conn)
    return any(col.get("name") == column_name for col in inspector.get_columns(table_name))


def _has_index(conn, table_name: str, index_name: str) -> bool:
    inspector = sa.inspect(conn)
    return any(idx.get("name") == index_name for idx in inspector.get_indexes(table_name))


def upgrade() -> None:
    conn = op.get_bind()

    if not _has_column(conn, "attachments", "sha256"):
        op.add_column("attachments", sa.Column("sha256", sa.String(length=64), nullable=True))
    if not _has_index(conn, "attachments", "ix_attachments_sha256"):
        op.create_index("ix_attachments_sha256", "attachments", ["sha256"], unique=False)

    if not _has_table(conn, "staged_media"):
        op.create_table(
            "staged_media",
            sa.Column("id", sa.Uuid(), nullable=False),
            sa.Column("owner_user_id", sa.Uuid(), nullable=False),
            sa.Column("student_id", sa.Uuid(), nullable=False),
            sa.Column("client_media_id", sa.String(length=64), nullable=False),
            sa.Column("sha256", sa.String(length=64), nullable=False),
            sa.Column("file_type", sa.String(length=20), nullable=False),
            sa.Column("original_name", sa.String(length=255), nullable=False),
            sa.Column("file_size", sa.BigInteger(), nullable=False, server_default="0"),
            sa.Column("storage_path", sa.String(length=255), nullable=True),
            sa.Column("thumbnail_path", sa.String(length=255), nullable=True),
            sa.Column("upload_id", sa.String(length=64), nullable=True),
            sa.Column("total_chunks", sa.Integer(), nullable=False, server_default="1"),
            sa.Column("received_chunks_json", sa.Text(), nullable=False, server_default="[]"),
            sa.Column("status", sa.String(length=20), nullable=False, server_default="UPLOADING"),
            sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
            sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
            sa.Column("expires_at", sa.DateTime(timezone=True), nullable=False),
            sa.ForeignKeyConstraint(["owner_user_id"], ["users.id"], ondelete="CASCADE"),
            sa.ForeignKeyConstraint(["student_id"], ["users.id"], ondelete="CASCADE"),
            sa.PrimaryKeyConstraint("id"),
            sa.UniqueConstraint("upload_id"),
            sa.UniqueConstraint("student_id", "client_media_id", name="uq_staged_media_student_client_id"),
        )
    if not _has_index(conn, "staged_media", "ix_staged_media_owner_user_id"):
        op.create_index("ix_staged_media_owner_user_id", "staged_media", ["owner_user_id"], unique=False)
    if not _has_index(conn, "staged_media", "ix_staged_media_student_id"):
        op.create_index("ix_staged_media_student_id", "staged_media", ["student_id"], unique=False)
    if not _has_index(conn, "staged_media", "ix_staged_media_student_sha256"):
        op.create_index("ix_staged_media_student_sha256", "staged_media", ["student_id", "sha256"], unique=False)
    if not _has_index(conn, "staged_media", "ix_staged_media_status_expires"):
        op.create_index("ix_staged_media_status_expires", "staged_media", ["status", "expires_at"], unique=False)

    if not _has_table(conn, "sync_idempotency_records"):
        op.create_table(
            "sync_idempotency_records",
            sa.Column("id", sa.Uuid(), nullable=False),
            sa.Column("user_id", sa.Uuid(), nullable=False),
            sa.Column("request_key", sa.String(length=128), nullable=False),
            sa.Column("operation_type", sa.String(length=32), nullable=False),
            sa.Column("target_id", sa.String(length=64), nullable=True),
            sa.Column("response_json", sa.Text(), nullable=False),
            sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
            sa.Column("expires_at", sa.DateTime(timezone=True), nullable=False),
            sa.ForeignKeyConstraint(["user_id"], ["users.id"], ondelete="CASCADE"),
            sa.PrimaryKeyConstraint("id"),
            sa.UniqueConstraint("user_id", "request_key", name="uq_sync_idempotency_user_key"),
        )
    if not _has_index(conn, "sync_idempotency_records", "ix_sync_idempotency_records_user_id"):
        op.create_index("ix_sync_idempotency_records_user_id", "sync_idempotency_records", ["user_id"], unique=False)
    if not _has_index(conn, "sync_idempotency_records", "ix_sync_idempotency_expires"):
        op.create_index("ix_sync_idempotency_expires", "sync_idempotency_records", ["expires_at"], unique=False)


def downgrade() -> None:
    conn = op.get_bind()
    if _has_table(conn, "sync_idempotency_records"):
        op.drop_table("sync_idempotency_records")
    if _has_table(conn, "staged_media"):
        op.drop_table("staged_media")
    if _has_index(conn, "attachments", "ix_attachments_sha256"):
        op.drop_index("ix_attachments_sha256", table_name="attachments")
    if _has_column(conn, "attachments", "sha256"):
        op.drop_column("attachments", "sha256")

