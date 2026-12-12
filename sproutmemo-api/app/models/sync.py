import uuid
from datetime import datetime, timedelta, timezone
from sqlalchemy import (
    BigInteger,
    DateTime,
    ForeignKey,
    Index,
    Integer,
    String,
    Text,
    UniqueConstraint,
    Uuid,
)
from sqlalchemy.orm import Mapped, mapped_column

from app.db.session import Base


def _default_expires_at() -> datetime:
    return datetime.now(timezone.utc) + timedelta(days=7)


class StagedMedia(Base):
    """独立媒体暂存与分片续传记录表（严格按 student_id 隔离，避免跨账号碰撞泄露）"""
    __tablename__ = "staged_media"

    id: Mapped[uuid.UUID] = mapped_column(Uuid, primary_key=True, default=uuid.uuid4)
    owner_user_id: Mapped[uuid.UUID] = mapped_column(
        Uuid, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True
    )
    student_id: Mapped[uuid.UUID] = mapped_column(
        Uuid, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True
    )
    client_media_id: Mapped[str] = mapped_column(String(64), nullable=False)
    sha256: Mapped[str] = mapped_column(String(64), nullable=False)
    file_type: Mapped[str] = mapped_column(String(20), nullable=False)  # IMAGE, AUDIO, VIDEO
    original_name: Mapped[str] = mapped_column(String(255), nullable=False)
    file_size: Mapped[int] = mapped_column(BigInteger, nullable=False, default=0)
    storage_path: Mapped[str | None] = mapped_column(String(255), nullable=True)
    thumbnail_path: Mapped[str | None] = mapped_column(String(255), nullable=True)
    upload_id: Mapped[str | None] = mapped_column(String(64), unique=True, nullable=True)
    total_chunks: Mapped[int] = mapped_column(Integer, nullable=False, default=1)
    received_chunks_json: Mapped[str] = mapped_column(Text, nullable=False, default="[]")
    status: Mapped[str] = mapped_column(
        String(20), nullable=False, default="UPLOADING"
    )  # UPLOADING, STAGED, ATTACHED, EXPIRED
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc), nullable=False
    )
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        default=lambda: datetime.now(timezone.utc),
        onupdate=lambda: datetime.now(timezone.utc),
        nullable=False,
    )
    expires_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=_default_expires_at, nullable=False
    )

    __table_args__ = (
        UniqueConstraint("student_id", "client_media_id", name="uq_staged_media_student_client_id"),
        Index("ix_staged_media_student_sha256", "student_id", "sha256"),
        Index("ix_staged_media_status_expires", "status", "expires_at"),
    )


class SyncIdempotencyRecord(Base):
    """离线队列写操作幂等去重表（保护创建、编辑、快捷修改、删除与旋转重试不重复落库）"""
    __tablename__ = "sync_idempotency_records"

    id: Mapped[uuid.UUID] = mapped_column(Uuid, primary_key=True, default=uuid.uuid4)
    user_id: Mapped[uuid.UUID] = mapped_column(
        Uuid, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True
    )
    request_key: Mapped[str] = mapped_column(String(128), nullable=False)
    operation_type: Mapped[str] = mapped_column(String(32), nullable=False)
    target_id: Mapped[str | None] = mapped_column(String(64), nullable=True)
    response_json: Mapped[str] = mapped_column(Text, nullable=False)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc), nullable=False
    )
    expires_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=_default_expires_at, nullable=False
    )

    __table_args__ = (
        UniqueConstraint("user_id", "request_key", name="uq_sync_idempotency_user_key"),
        Index("ix_sync_idempotency_expires", "expires_at"),
    )

