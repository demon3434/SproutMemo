import hashlib
import json
import os
import shutil
import uuid
from datetime import datetime, timezone
from typing import List, Optional

from fastapi import UploadFile
from sqlalchemy.orm import Session

from app.core.config import settings
from app.core.exceptions import AppException, NotFoundException
from app.models.note import Attachment
from app.models.sync import StagedMedia
from app.models.user import User
from app.schemas.media import ChunkInitRequest, ChunkInitResponse, StagedMediaOut
from app.services.attachment_role_service import remove_files_quietly
from app.services.media_io_utils import (
    STREAM_CHUNK_SIZE,
    apply_mp4_faststart_if_needed,
    compute_file_sha256,
    stream_copy_fileobj,
)
from app.services.staged_media_service import (
    allocate_relative_upload_path,
    ensure_utc,
    new_expires_at,
    resolve_media_target_student,
    upsert_staged_row,
)
from app.services.thumbnail_service import generate_image_thumbnail, resolve_upload_abs_path


def chunks_dir(upload_id: str) -> str:
    return os.path.join(settings.UPLOAD_DIR, "_chunks", upload_id)


def _scan_existing_chunks(upload_id: str, total_chunks: int) -> List[int]:
    cdir = chunks_dir(upload_id)
    if not os.path.isdir(cdir):
        return []
    found: List[int] = []
    for idx in range(total_chunks):
        part_path = os.path.join(cdir, f"{idx}.part")
        if os.path.isfile(part_path) and os.path.getsize(part_path) > 0:
            found.append(idx)
    return found


def init_chunked_upload(
    db: Session,
    current_user: User,
    req: ChunkInitRequest,
) -> ChunkInitResponse:
    """Initialize or resume a 2MB-chunked upload session for a staged media item."""
    student_id = resolve_media_target_student(db, current_user, req.student_id)
    clean_sha = req.sha256.strip().lower()
    now = datetime.now(timezone.utc)

    existing = (
        db.query(StagedMedia)
        .filter(
            StagedMedia.student_id == student_id,
            StagedMedia.client_media_id == req.client_media_id,
        )
        .first()
    )
    if (
        existing
        and existing.status == "STAGED"
        and ensure_utc(existing.expires_at) > now
        and existing.sha256 == clean_sha
        and existing.file_type == req.file_type
        and (abs_path := resolve_upload_abs_path(existing.storage_path))
        and os.path.exists(abs_path)
    ):
        existing.expires_at = new_expires_at()
        db.commit()
        return ChunkInitResponse(
            upload_id=existing.upload_id or uuid.uuid4().hex,
            staged_media_id=str(existing.id),
            already_staged=True,
            received_chunks=list(range(existing.total_chunks)),
        )

    if (
        existing
        and existing.status == "UPLOADING"
        and existing.upload_id
        and existing.sha256 == clean_sha
        and existing.total_chunks == req.total_chunks
        and existing.file_size == req.file_size
        and ensure_utc(existing.expires_at) > now
    ):
        received = _scan_existing_chunks(existing.upload_id, req.total_chunks)
        existing.received_chunks_json = json.dumps(received)
        existing.expires_at = new_expires_at()
        os.makedirs(chunks_dir(existing.upload_id), exist_ok=True)
        db.commit()
        return ChunkInitResponse(
            upload_id=existing.upload_id,
            staged_media_id=str(existing.id),
            already_staged=False,
            received_chunks=received,
        )

    new_upload_id = uuid.uuid4().hex
    os.makedirs(chunks_dir(new_upload_id), exist_ok=True)
    row = upsert_staged_row(
        db, current_user.id, student_id, req.client_media_id, clean_sha, req.file_type,
        req.original_name, req.file_size, None, None, new_upload_id, req.total_chunks, [], "UPLOADING"
    )
    db.commit()
    db.refresh(row)
    return ChunkInitResponse(
        upload_id=new_upload_id,
        staged_media_id=str(row.id),
        already_staged=False,
        received_chunks=[],
    )


def _get_authorized_upload_row(db: Session, current_user: User, upload_id: str) -> StagedMedia:
    row = db.query(StagedMedia).filter(StagedMedia.upload_id == upload_id).first()
    if not row:
        raise NotFoundException("分片上传会话不存在或已过期")
    resolve_media_target_student(db, current_user, str(row.student_id))
    return row


def save_chunk_part(
    db: Session,
    current_user: User,
    upload_id: str,
    chunk_index: int,
    chunk_file: UploadFile,
) -> List[int]:
    """Stream one 2MB chunk atomically to temporary chunk storage."""
    row = _get_authorized_upload_row(db, current_user, upload_id)
    if row.status == "STAGED":
        return list(range(row.total_chunks))
    if chunk_index < 0 or chunk_index >= row.total_chunks:
        raise AppException(code=400, message=f"分片索引越界: {chunk_index} / {row.total_chunks}")

    cdir = chunks_dir(upload_id)
    os.makedirs(cdir, exist_ok=True)
    tmp_path = os.path.join(cdir, f"{chunk_index}.part.tmp")
    final_path = os.path.join(cdir, f"{chunk_index}.part")
    stream_copy_fileobj(chunk_file.file, tmp_path)
    os.replace(tmp_path, final_path)

    received = _scan_existing_chunks(upload_id, row.total_chunks)
    row.received_chunks_json = json.dumps(received)
    row.updated_at = datetime.now(timezone.utc)
    db.commit()
    return received


def complete_chunked_upload(
    db: Session,
    current_user: User,
    upload_id: str,
    expected_sha256: Optional[str] = None,
) -> StagedMediaOut:
    """Merge verified chunks into final date-partitioned file and transition to STAGED."""
    row = _get_authorized_upload_row(db, current_user, upload_id)
    if row.status == "STAGED" and row.storage_path:
        abs_existing = resolve_upload_abs_path(row.storage_path)
        if abs_existing and os.path.exists(abs_existing):
            return StagedMediaOut(
                staged_media_id=str(row.id),
                client_media_id=row.client_media_id,
                sha256=row.sha256,
                file_type=row.file_type,
                file_size=row.file_size,
                storage_path=row.storage_path,
                thumbnail_path=row.thumbnail_path,
                status=row.status,
            )

    cdir = chunks_dir(upload_id)
    missing = [
        idx for idx in range(row.total_chunks)
        if not os.path.isfile(os.path.join(cdir, f"{idx}.part"))
    ]
    if missing:
        raise AppException(code=400, message=f"缺少分片: {missing[:5]}")

    rel_path, abs_path = allocate_relative_upload_path(row.original_name, row.file_type)
    hasher = hashlib.sha256()
    merged_size = 0
    try:
        with open(abs_path, "wb") as out_f:
            for idx in range(row.total_chunks):
                part_path = os.path.join(cdir, f"{idx}.part")
                with open(part_path, "rb") as part_f:
                    while True:
                        buf = part_f.read(STREAM_CHUNK_SIZE)
                        if not buf:
                            break
                        out_f.write(buf)
                        hasher.update(buf)
                        merged_size += len(buf)
        computed_sha = hasher.hexdigest()
        target_sha = (expected_sha256 or row.sha256).strip().lower()
        if computed_sha != target_sha:
            remove_files_quietly([abs_path])
            raise AppException(code=400, message="分片合并校验失败：SHA-256 不匹配")

        if row.file_type == "VIDEO" and row.original_name.lower().endswith(".mp4"):
            apply_mp4_faststart_if_needed(abs_path)
            if os.path.exists(abs_path):
                merged_size = os.path.getsize(abs_path)
                computed_sha = compute_file_sha256(abs_path)

        thumb_rel = generate_image_thumbnail(rel_path) if row.file_type == "IMAGE" else None
    except Exception:
        remove_files_quietly([abs_path])
        raise

    try:
        with db.begin_nested():
            row.storage_path = rel_path
            row.thumbnail_path = thumb_rel
            row.file_size = merged_size
            row.sha256 = computed_sha
            row.status = "STAGED"
            row.received_chunks_json = json.dumps(list(range(row.total_chunks)))
            row.expires_at = new_expires_at()
            db.flush()
        db.commit()
        db.refresh(row)
    except Exception:
        remove_files_quietly([abs_path])
        raise

    shutil.rmtree(cdir, ignore_errors=True)
    return StagedMediaOut(
        staged_media_id=str(row.id),
        client_media_id=row.client_media_id,
        sha256=row.sha256,
        file_type=row.file_type,
        file_size=row.file_size,
        storage_path=rel_path,
        thumbnail_path=row.thumbnail_path,
        status=row.status,
    )


def cleanup_expired_staged_media(db: Session) -> int:
    """Remove expired UPLOADING/STAGED staged_media records, chunk dirs, and unreferenced files."""
    now = datetime.now(timezone.utc)
    expired = (
        db.query(StagedMedia)
        .filter(StagedMedia.status.in_(["UPLOADING", "STAGED"]), StagedMedia.expires_at < now)
        .all()
    )
    removed_count = 0
    for row in expired:
        if row.upload_id:
            shutil.rmtree(chunks_dir(row.upload_id), ignore_errors=True)
        paths_to_remove: List[str] = []
        if row.storage_path:
            still_used = db.query(Attachment.id).filter(Attachment.storage_path == row.storage_path).first()
            if not still_used:
                abs_file = resolve_upload_abs_path(row.storage_path)
                if abs_file:
                    paths_to_remove.append(abs_file)
        if row.thumbnail_path:
            still_thumb = db.query(Attachment.id).filter(Attachment.thumbnail_path == row.thumbnail_path).first()
            if not still_thumb:
                abs_thumb = resolve_upload_abs_path(row.thumbnail_path)
                if abs_thumb:
                    paths_to_remove.append(abs_thumb)
        remove_files_quietly(paths_to_remove)
        db.delete(row)
        removed_count += 1
    if removed_count > 0:
        db.commit()
    return removed_count
