"""update_stt_default_sources

Revision ID: 202608030001
Revises: 202608020001
Create Date: 2026-12-08 10:00:00.000000

"""
import json
from datetime import datetime, timezone
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = "202608030001"
down_revision: Union[str, Sequence[str], None] = "202608020001"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

OLD_MANIFEST_URLS = [
    "https://gh-proxy.com/https://raw.githubusercontent.com/zixidaxian/DinoRoar/main/stt_models_manifest.json",
    "https://raw.githubusercontent.com/zixidaxian/DinoRoar/main/stt_models_manifest.json",
]

NEW_MANIFEST_URLS = [
    "https://gh-proxy.com/https://raw.githubusercontent.com/demon3434/SproutMemo/main/stt_models_manifest.json",
    "https://raw.githubusercontent.com/demon3434/SproutMemo/main/stt_models_manifest.json",
]

TAR_FALLBACK_PATCHES = {
    "sensevoice_small_int8": (
        "https://gh-proxy.com/https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
        "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
        "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
    ),
    "paraformer_zh_small_int8": (
        "https://gh-proxy.com/https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
        "sherpa-onnx-paraformer-zh-small-2024-03-09.tar.bz2",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
        "sherpa-onnx-paraformer-zh-small-2024-03-09.tar.bz2",
    ),
}


def upgrade() -> None:
    conn = op.get_bind()
    now = datetime.now(timezone.utc)

    conn.execute(
        sa.text("DELETE FROM stt_manifest_sources WHERE url LIKE :pat"),
        {"pat": "%zixidaxian/DinoRoar%"},
    )
    remaining = conn.execute(sa.text("SELECT COUNT(*) FROM stt_manifest_sources")).scalar() or 0
    if remaining == 0:
        for idx, url in enumerate(NEW_MANIFEST_URLS):
            conn.execute(
                sa.text(
                    """
                    INSERT INTO stt_manifest_sources (url, sort_order, created_at)
                    VALUES (:url, :sort_order, :created_at)
                    """
                ),
                {"url": url, "sort_order": (idx + 1) * 10, "created_at": now},
            )

    for model_id, (proxy_url, raw_url) in TAR_FALLBACK_PATCHES.items():
        row = conn.execute(
            sa.text("SELECT fallback_tar_bz2_urls_json FROM stt_models WHERE id = :id"),
            {"id": model_id},
        ).fetchone()
        if not row:
            continue
        try:
            urls = json.loads(row[0] or "[]")
        except Exception:
            urls = []
        if not isinstance(urls, list) or proxy_url in urls:
            continue
        if raw_url in urls:
            urls.insert(urls.index(raw_url), proxy_url)
        else:
            urls.append(proxy_url)
        conn.execute(
            sa.text(
                "UPDATE stt_models SET fallback_tar_bz2_urls_json = :urls_json, updated_at = :now WHERE id = :id"
            ),
            {"urls_json": json.dumps(urls, ensure_ascii=False), "now": now, "id": model_id},
        )


def downgrade() -> None:
    conn = op.get_bind()
    now = datetime.now(timezone.utc)

    conn.execute(
        sa.text("DELETE FROM stt_manifest_sources WHERE url LIKE :pat"),
        {"pat": "%demon3434/SproutMemo%"},
    )
    remaining = conn.execute(sa.text("SELECT COUNT(*) FROM stt_manifest_sources")).scalar() or 0
    if remaining == 0:
        for idx, url in enumerate(OLD_MANIFEST_URLS):
            conn.execute(
                sa.text(
                    """
                    INSERT INTO stt_manifest_sources (url, sort_order, created_at)
                    VALUES (:url, :sort_order, :created_at)
                    """
                ),
                {"url": url, "sort_order": (idx + 1) * 10, "created_at": now},
            )

    for model_id, (proxy_url, _raw_url) in TAR_FALLBACK_PATCHES.items():
        row = conn.execute(
            sa.text("SELECT fallback_tar_bz2_urls_json FROM stt_models WHERE id = :id"),
            {"id": model_id},
        ).fetchone()
        if not row:
            continue
        try:
            urls = json.loads(row[0] or "[]")
        except Exception:
            urls = []
        if isinstance(urls, list) and proxy_url in urls:
            urls = [u for u in urls if u != proxy_url]
            conn.execute(
                sa.text(
                    "UPDATE stt_models SET fallback_tar_bz2_urls_json = :urls_json, updated_at = :now WHERE id = :id"
                ),
                {"urls_json": json.dumps(urls, ensure_ascii=False), "now": now, "id": model_id},
            )

