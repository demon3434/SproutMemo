"""add_stt_model_tables

Revision ID: 202608020001
Revises: 202608010001
Create Date: 2026-08-02 10:00:00.000000

"""
import json
from datetime import datetime, timezone
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = "202608020001"
down_revision: Union[str, Sequence[str], None] = "202608010001"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

DEFAULT_MANIFEST_URLS = [
    "https://gh-proxy.com/https://raw.githubusercontent.com/demon3434/SproutMemo/main/stt_models_manifest.json",
    "https://raw.githubusercontent.com/demon3434/SproutMemo/main/stt_models_manifest.json",
]

DEFAULT_MODELS = [
    {
        "id": "sensevoice_small_int8",
        "name": "SenseVoiceSmall 中文增强版",
        "version": "2024-07-17",
        "engine_type": "offline_sensevoice",
        "badge": "推荐 · 中文高精",
        "description": "阿里通义多语种中文语音模型，普通话、方言与中英混杂准确率极高，原生自带中文标点与数字转换",
        "archive_name": "sensevoice_small_int8.zip",
        "approx_size_mb": 228,
        "recommended": True,
        "required_files_json": json.dumps(["model.int8.onnx", "tokens.txt"], ensure_ascii=False),
        "min_total_onnx_bytes": 150 * 1024 * 1024,
        "file_mirror_bases_json": json.dumps([
            "https://modelscope.cn/models/mariolux/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/master",
            "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main",
            "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main",
        ], ensure_ascii=False),
        "fallback_tar_bz2_urls_json": json.dumps([
            "https://gh-proxy.com/https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
        ], ensure_ascii=False),
        "prefer_tar_first": False,
        "sort_order": 10,
    },
    {
        "id": "paraformer_zh_small_int8",
        "name": "Paraformer 纯中文轻量版",
        "version": "2024-03-09",
        "engine_type": "offline_paraformer",
        "badge": "省空间 · 纯中文",
        "description": "阿里达摩院纯中文非自回归轻量模型，存储与运行内存占用极低，适合小内存或存储紧张机型",
        "archive_name": "paraformer_zh_small_int8.zip",
        "approx_size_mb": 75,
        "recommended": False,
        "required_files_json": json.dumps(["model.int8.onnx", "tokens.txt"], ensure_ascii=False),
        "min_total_onnx_bytes": 40 * 1024 * 1024,
        "file_mirror_bases_json": json.dumps([
            "https://hf-mirror.com/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main",
            "https://huggingface.co/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main",
        ], ensure_ascii=False),
        "fallback_tar_bz2_urls_json": json.dumps([
            "https://modelscope.cn/models/ZhaoChaoqun/sherpa-onnx-asr-models/resolve/master/sherpa-onnx-paraformer-zh-small-2024-03-09.tar.bz2",
            "https://gh-proxy.com/https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-paraformer-zh-small-2024-03-09.tar.bz2",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-paraformer-zh-small-2024-03-09.tar.bz2",
        ], ensure_ascii=False),
        "prefer_tar_first": True,
        "sort_order": 20,
    },
]


def upgrade() -> None:
    op.create_table(
        "stt_models",
        sa.Column("id", sa.String(length=64), nullable=False),
        sa.Column("name", sa.String(length=80), nullable=False),
        sa.Column("version", sa.String(length=40), nullable=False, server_default="1.0"),
        sa.Column("engine_type", sa.String(length=40), nullable=False),
        sa.Column("badge", sa.String(length=32), nullable=False, server_default=""),
        sa.Column("description", sa.String(length=300), nullable=False, server_default=""),
        sa.Column("archive_name", sa.String(length=128), nullable=False),
        sa.Column("approx_size_mb", sa.Integer(), nullable=False, server_default="50"),
        sa.Column("recommended", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("required_files_json", sa.Text(), nullable=False),
        sa.Column("min_total_onnx_bytes", sa.BigInteger(), nullable=False),
        sa.Column("file_mirror_bases_json", sa.Text(), nullable=False),
        sa.Column("fallback_tar_bz2_urls_json", sa.Text(), nullable=False),
        sa.Column("prefer_tar_first", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("sort_order", sa.Integer(), nullable=False, server_default="100"),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_table(
        "stt_manifest_sources",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("url", sa.String(length=500), nullable=False),
        sa.Column("sort_order", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("url", name="uq_stt_manifest_sources_url"),
    )

    conn = op.get_bind()
    now = datetime.now(timezone.utc)
    for item in DEFAULT_MODELS:
        exists = conn.execute(
            sa.text("SELECT id FROM stt_models WHERE id = :id"),
            {"id": item["id"]},
        ).fetchone()
        if not exists:
            conn.execute(
                sa.text(
                    """
                    INSERT INTO stt_models (
                        id, name, version, engine_type, badge, description, archive_name,
                        approx_size_mb, recommended, required_files_json, min_total_onnx_bytes,
                        file_mirror_bases_json, fallback_tar_bz2_urls_json, prefer_tar_first,
                        sort_order, created_at, updated_at
                    ) VALUES (
                        :id, :name, :version, :engine_type, :badge, :description, :archive_name,
                        :approx_size_mb, :recommended, :required_files_json, :min_total_onnx_bytes,
                        :file_mirror_bases_json, :fallback_tar_bz2_urls_json, :prefer_tar_first,
                        :sort_order, :created_at, :updated_at
                    )
                    """
                ),
                {**item, "created_at": now, "updated_at": now},
            )

    for idx, url in enumerate(DEFAULT_MANIFEST_URLS):
        exists = conn.execute(
            sa.text("SELECT id FROM stt_manifest_sources WHERE url = :url"),
            {"url": url},
        ).fetchone()
        if not exists:
            conn.execute(
                sa.text(
                    """
                    INSERT INTO stt_manifest_sources (url, sort_order, created_at)
                    VALUES (:url, :sort_order, :created_at)
                    """
                ),
                {"url": url, "sort_order": (idx + 1) * 10, "created_at": now},
            )


def downgrade() -> None:
    op.drop_table("stt_manifest_sources")
    op.drop_table("stt_models")

