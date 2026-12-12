from datetime import datetime, timezone
from sqlalchemy import BigInteger, Boolean, DateTime, Integer, String, Text
from sqlalchemy.orm import Mapped, mapped_column

from app.db.session import Base


class SttModel(Base):
    __tablename__ = "stt_models"

    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    name: Mapped[str] = mapped_column(String(80), nullable=False)
    version: Mapped[str] = mapped_column(String(40), nullable=False, default="1.0")
    engine_type: Mapped[str] = mapped_column(String(40), nullable=False)
    badge: Mapped[str] = mapped_column(String(32), nullable=False, default="")
    description: Mapped[str] = mapped_column(String(300), nullable=False, default="")
    archive_name: Mapped[str] = mapped_column(String(128), nullable=False)
    approx_size_mb: Mapped[int] = mapped_column(Integer, nullable=False, default=50)
    recommended: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)
    required_files_json: Mapped[str] = mapped_column(
        Text, nullable=False, default='["model.int8.onnx", "tokens.txt"]'
    )
    min_total_onnx_bytes: Mapped[int] = mapped_column(
        BigInteger, nullable=False, default=5 * 1024 * 1024
    )
    file_mirror_bases_json: Mapped[str] = mapped_column(Text, nullable=False, default="[]")
    fallback_tar_bz2_urls_json: Mapped[str] = mapped_column(Text, nullable=False, default="[]")
    prefer_tar_first: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)
    sort_order: Mapped[int] = mapped_column(Integer, nullable=False, default=100)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc), nullable=False
    )
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        default=lambda: datetime.now(timezone.utc),
        onupdate=lambda: datetime.now(timezone.utc),
        nullable=False,
    )


class SttManifestSource(Base):
    __tablename__ = "stt_manifest_sources"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    url: Mapped[str] = mapped_column(String(500), unique=True, nullable=False)
    sort_order: Mapped[int] = mapped_column(Integer, nullable=False, default=0)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc), nullable=False
    )

