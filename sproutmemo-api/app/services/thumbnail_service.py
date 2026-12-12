import logging
import os
import subprocess
from typing import Optional

from app.core.config import settings

logger = logging.getLogger(__name__)

DEFAULT_THUMBNAIL_MAX_EDGE = 320


def derive_thumbnail_relative_path(storage_path: str) -> str:
    """Derive a same-directory JPEG thumbnail relative path from an image storage_path."""
    normalized = storage_path.replace("\\", "/")
    stem, _ = os.path.splitext(normalized)
    return f"{stem}_thumb.jpg"


def resolve_upload_abs_path(relative_path: Optional[str]) -> Optional[str]:
    """Resolve a storage or thumbnail relative path under UPLOAD_DIR."""
    if not relative_path or not str(relative_path).strip():
        return None
    return os.path.join(settings.UPLOAD_DIR, relative_path)


def _cleanup_partial_file(path: str) -> None:
    try:
        if os.path.exists(path):
            os.remove(path)
    except Exception:
        pass


def generate_image_thumbnail(
    relative_image_path: str,
    max_edge: int = DEFAULT_THUMBNAIL_MAX_EDGE,
) -> Optional[str]:
    """Generate a scaled, EXIF-stripped JPEG thumbnail via ffmpeg.

    Returns the relative thumbnail path on success, or None on any failure so
    uploads and legacy rows degrade gracefully without blocking note writes.
    """
    src_abs = resolve_upload_abs_path(relative_image_path)
    if not src_abs or not os.path.isfile(src_abs):
        return None

    thumb_rel = derive_thumbnail_relative_path(relative_image_path)
    thumb_abs = resolve_upload_abs_path(thumb_rel)
    if not thumb_abs:
        return None

    os.makedirs(os.path.dirname(thumb_abs), exist_ok=True)
    cmd = [
        "ffmpeg",
        "-y",
        "-i",
        src_abs,
        "-vf",
        f"scale='min({max_edge},iw)':'min({max_edge},ih)':force_original_aspect_ratio=decrease",
        "-frames:v",
        "1",
        "-map_metadata",
        "-1",
        "-q:v",
        "4",
        thumb_abs,
    ]
    try:
        res = subprocess.run(cmd, capture_output=True, check=False, timeout=15)
        if res.returncode == 0 and os.path.isfile(thumb_abs) and os.path.getsize(thumb_abs) > 0:
            return thumb_rel
        logger.warning(
            "Thumbnail generation failed for %s (returncode=%s)",
            relative_image_path,
            res.returncode,
        )
    except Exception as exc:
        logger.warning("Thumbnail generation failed for %s: %s", relative_image_path, exc)

    _cleanup_partial_file(thumb_abs)
    return None

