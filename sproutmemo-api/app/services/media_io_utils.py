import hashlib
import logging
import os
import struct
import subprocess
from typing import Tuple

logger = logging.getLogger(__name__)

STREAM_CHUNK_SIZE = 65536


def stream_copy_fileobj(src_file, dest_abs_path: str, chunk_size: int = STREAM_CHUNK_SIZE) -> Tuple[int, str]:
    """Stream a file-like object to disk in bounded 64KB chunks while computing byte size and SHA-256."""
    hasher = hashlib.sha256()
    total_bytes = 0
    with open(dest_abs_path, "wb") as buffer:
        while True:
            chunk = src_file.read(chunk_size)
            if not chunk:
                break
            buffer.write(chunk)
            hasher.update(chunk)
            total_bytes += len(chunk)
    return total_bytes, hasher.hexdigest()


def compute_file_sha256(abs_path: str, chunk_size: int = STREAM_CHUNK_SIZE) -> str:
    """Compute SHA-256 hex digest of a local file using bounded 64KB reads."""
    hasher = hashlib.sha256()
    with open(abs_path, "rb") as f:
        while True:
            chunk = f.read(chunk_size)
            if not chunk:
                break
            hasher.update(chunk)
    return hasher.hexdigest()


def is_mp4_faststart(abs_path: str) -> bool:
    """Inspect top-level ISO BMFF/MP4 atoms; return True iff moov precedes mdat."""
    try:
        file_size = os.path.getsize(abs_path)
        if file_size < 16:
            return False
        with open(abs_path, "rb") as f:
            offset = 0
            while offset + 8 <= file_size:
                f.seek(offset)
                header = f.read(8)
                if len(header) < 8:
                    break
                box_size, box_type = struct.unpack(">I4s", header)
                header_len = 8
                if box_size == 1:
                    ext = f.read(8)
                    if len(ext) < 8:
                        break
                    box_size = struct.unpack(">Q", ext)[0]
                    header_len = 16
                elif box_size == 0:
                    box_size = file_size - offset
                if box_size < header_len:
                    break
                if box_type == b"moov":
                    return True
                if box_type == b"mdat":
                    return False
                offset += box_size
    except Exception as exc:
        logger.debug(f"MP4 faststart header check failed for {abs_path}: {exc}")
    return False


def apply_mp4_faststart_if_needed(absolute_path: str) -> None:
    """Run ffmpeg -movflags +faststart only when moov is not already before mdat."""
    if is_mp4_faststart(absolute_path):
        return
    optimized_path = absolute_path + ".faststart.mp4"
    ffmpeg_cmd = [
        "ffmpeg", "-y", "-i", absolute_path,
        "-c", "copy",
        "-movflags", "+faststart",
        optimized_path,
    ]
    try:
        res = subprocess.run(ffmpeg_cmd, capture_output=True)
        if res.returncode == 0 and os.path.exists(optimized_path) and os.path.getsize(optimized_path) > 0:
            os.replace(optimized_path, absolute_path)
        elif os.path.exists(optimized_path):
            os.remove(optimized_path)
    except Exception:
        if os.path.exists(optimized_path):
            try:
                os.remove(optimized_path)
            except Exception:
                pass

