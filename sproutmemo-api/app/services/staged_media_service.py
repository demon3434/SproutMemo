import json
import logging
import os
import shutil
import uuid
from datetime import datetime, timedelta, timezone
from typing import List, Optional, Tuple

from fastapi import UploadFile
from sqlalchemy.orm import Session

from app.api.v1.source_books import validate_parent_child_binding
from app.core.config import settings
from app.core.exceptions import AppException, ForbiddenException, NotFoundException
from app.models.note import Attachment, Note
from app.models.sync import StagedMedia
from app.models.user import User
from app.schemas.media import MediaCheckRequest, MediaCheckResponse, StagedMediaOut
from app.services.attachment_role_service import remove_files_quietly
from app.services.media_io_utils import (
    apply_mp4_faststart_if_needed,
    compute_file_sha256,
    stream_copy_fileobj,
)
from app.services.thumbnail_service import generate_image_thumbnail, resolve_upload_abs_path

logger = logging.getLogger(__name__)
STAGED_TTL_DAYS = 7


def ensure_utc(dt: datetime) -> datetime:
    return dt.replace(tzinfo=timezone.utc) if dt.tzinfo is None else dt


def new_expires_at() -> datetime:
    return datetime.now(timezone.utc) + timedelta(days=STAGED_TTL_DAYS)


def allocate_relative_upload_path(original_name: str, file_type: str) -> Tuple[str, str]:
    _, ext = os.path.splitext(original_name or "")
    if not ext:
        ext = ".jpg" if file_type == "IMAGE" else ".mp4" if file_type == "VIDEO" else ".m4a"
    secure_name = f"{uuid.uuid4().hex}{ext.lower()}"
    date_path = datetime.now().strftime("%Y/%m/%d")
    rel_path = os.path.join(date_path, secure_name).replace("\\", "/")
    abs_dir = os.path.join(settings.UPLOAD_DIR, date_path)
    os.makedirs(abs_dir, exist_ok=True)
    return rel_path, os.path.join(abs_dir, secure_name)


def resolve_media_target_student(
    db: Session,
    current_user: User,
    student_id: Optional[str],
) -> uuid.UUID:
    """Strictly verify media ownership or bound parent-student authorization."""
    if current_user.role == "STUDENT":
        if student_id:
            try:
                parsed = uuid.UUID(student_id)
            except ValueError:
                raise AppException(code=400, message="student_id 格式无效")
            if parsed != current_user.id:
                raise ForbiddenException("学生无权操作其他学生的媒体资源")
        return current_user.id
    if current_user.role == "PARENT":
        if not student_id:
            raise AppException(code=400, message="家长操作媒体资源时必须指定 student_id")
        try:
            target_id = uuid.UUID(student_id)
        except ValueError:
            raise AppException(code=400, message="student_id 格式无效")
        validate_parent_child_binding(db, current_user.id, target_id)
        return target_id
    raise ForbiddenException("当前角色无权上传学习笔记媒体")


def clone_physical_file_isolated(src_rel_path: str, file_type: str, original_name: str) -> Tuple[str, Optional[str], int]:
    """Create an isolated date-partitioned physical copy (os.link preferred, copy2 fallback)."""
    src_abs = resolve_upload_abs_path(src_rel_path)
    if not src_abs or not os.path.exists(src_abs):
        raise NotFoundException("源文件不存在")
    dest_rel, dest_abs = allocate_relative_upload_path(original_name or src_rel_path, file_type)
    try:
        os.link(src_abs, dest_abs)
    except OSError:
        shutil.copy2(src_abs, dest_abs)
    thumb_rel = generate_image_thumbnail(dest_rel) if file_type == "IMAGE" else None
    return dest_rel, thumb_rel, os.path.getsize(dest_abs)


def upsert_staged_row(
    db: Session,
    owner_user_id: uuid.UUID,
    student_id: uuid.UUID,
    client_media_id: str,
    sha256: str,
    file_type: str,
    original_name: str,
    file_size: int,
    storage_path: Optional[str],
    thumbnail_path: Optional[str],
    upload_id: Optional[str],
    total_chunks: int,
    received_chunks: List[int],
    status: str,
) -> StagedMedia:
    row = (
        db.query(StagedMedia)
        .filter(StagedMedia.student_id == student_id, StagedMedia.client_media_id == client_media_id)
        .first()
    )
    now = datetime.now(timezone.utc)
    expires = new_expires_at()
    if row is None:
        row = StagedMedia(
            owner_user_id=owner_user_id,
            student_id=student_id,
            client_media_id=client_media_id,
            sha256=sha256,
            file_type=file_type,
            original_name=original_name,
            file_size=file_size,
            storage_path=storage_path,
            thumbnail_path=thumbnail_path,
            upload_id=upload_id,
            total_chunks=total_chunks,
            received_chunks_json=json.dumps(received_chunks),
            status=status,
            expires_at=expires,
        )
        db.add(row)
    else:
        if row.upload_id and row.upload_id != upload_id:
            shutil.rmtree(os.path.join(settings.UPLOAD_DIR, "_chunks", row.upload_id), ignore_errors=True)
        row.owner_user_id = owner_user_id
        row.sha256 = sha256
        row.file_type = file_type
        row.original_name = original_name
        row.file_size = file_size
        row.storage_path = storage_path
        row.thumbnail_path = thumbnail_path
        row.upload_id = upload_id
        row.total_chunks = total_chunks
        row.received_chunks_json = json.dumps(received_chunks)
        row.status = status
        row.updated_at = now
        row.expires_at = expires
    return row


def check_or_dedup_staged_media(
    db: Session,
    current_user: User,
    req: MediaCheckRequest,
) -> MediaCheckResponse:
    """Check staged or existing student-scoped media by client_media_id / SHA-256."""
    student_id = resolve_media_target_student(db, current_user, req.student_id)
    clean_sha = req.sha256.strip().lower()
    now = datetime.now(timezone.utc)

    direct = (
        db.query(StagedMedia)
        .filter(
            StagedMedia.student_id == student_id,
            StagedMedia.client_media_id == req.client_media_id,
        )
        .first()
    )
    if (
        direct
        and direct.status == "STAGED"
        and ensure_utc(direct.expires_at) > now
        and direct.sha256 == clean_sha
        and direct.file_type == req.file_type
        and (abs_path := resolve_upload_abs_path(direct.storage_path))
        and os.path.exists(abs_path)
    ):
        direct.expires_at = new_expires_at()
        db.commit()
        return MediaCheckResponse(
            hit=True,
            staged_media_id=str(direct.id),
            status=direct.status,
            storage_path=direct.storage_path,
            thumbnail_path=direct.thumbnail_path,
            file_size=direct.file_size,
        )

    staged_match = (
        db.query(StagedMedia)
        .filter(
            StagedMedia.student_id == student_id,
            StagedMedia.sha256 == clean_sha,
            StagedMedia.file_size == req.file_size,
            StagedMedia.file_type == req.file_type,
            StagedMedia.status == "STAGED",
        )
        .order_by(StagedMedia.updated_at.desc())
        .first()
    )
    if (
        staged_match
        and ensure_utc(staged_match.expires_at) > now
        and (abs_path := resolve_upload_abs_path(staged_match.storage_path))
        and os.path.exists(abs_path)
    ):
        rel_path, thumb_rel, cloned_size = clone_physical_file_isolated(
            staged_match.storage_path, req.file_type, req.original_name
        )
        row = upsert_staged_row(
            db, current_user.id, student_id, req.client_media_id, clean_sha, req.file_type,
            req.original_name, cloned_size, rel_path, thumb_rel, None, 1, [0], "STAGED"
        )
        db.commit()
        db.refresh(row)
        return MediaCheckResponse(
            hit=True,
            staged_media_id=str(row.id),
            status=row.status,
            storage_path=row.storage_path,
            thumbnail_path=row.thumbnail_path,
            file_size=row.file_size,
        )

    existing_att = (
        db.query(Attachment)
        .join(Note, Attachment.note_id == Note.id)
        .filter(
            Note.student_id == student_id,
            Note.is_deleted == False,
            Attachment.sha256 == clean_sha,
            Attachment.file_size == req.file_size,
            Attachment.file_type == req.file_type,
        )
        .first()
    )
    if (
        existing_att
        and (att_abs := resolve_upload_abs_path(existing_att.storage_path))
        and os.path.exists(att_abs)
    ):
        rel_path, thumb_rel, cloned_size = clone_physical_file_isolated(
            existing_att.storage_path, req.file_type, req.original_name
        )
        row = upsert_staged_row(
            db, current_user.id, student_id, req.client_media_id, clean_sha, req.file_type,
            req.original_name, cloned_size, rel_path, thumb_rel, None, 1, [0], "STAGED"
        )
        db.commit()
        db.refresh(row)
        return MediaCheckResponse(
            hit=True,
            staged_media_id=str(row.id),
            status=row.status,
            storage_path=row.storage_path,
            thumbnail_path=row.thumbnail_path,
            file_size=row.file_size,
        )

    return MediaCheckResponse(hit=False)


def upload_single_staged_media(
    db: Session,
    current_user: User,
    file: UploadFile,
    client_media_id: str,
    file_type: str,
    sha256: Optional[str] = None,
    student_id: Optional[str] = None,
) -> StagedMediaOut:
    """Stream a <= 2MB media file directly to staged storage with optional SHA-256 verification."""
    clean_type = (file_type or "").strip().upper()
    if clean_type not in ("IMAGE", "AUDIO", "VIDEO"):
        raise AppException(code=400, message="file_type 必须是 IMAGE, AUDIO 或 VIDEO")
    target_student_id = resolve_media_target_student(db, current_user, student_id)
    orig_name = file.filename or "file"
    rel_path, abs_path = allocate_relative_upload_path(orig_name, clean_type)
    file_size, computed_sha = stream_copy_fileobj(file.file, abs_path)

    if sha256 and sha256.strip().lower() != computed_sha:
        remove_files_quietly([abs_path])
        raise AppException(code=400, message="上传文件校验失败：SHA-256 不匹配")

    if clean_type == "VIDEO" and (
        orig_name.lower().endswith(".mp4")
        or (file.content_type and file.content_type == "video/mp4")
    ):
        apply_mp4_faststart_if_needed(abs_path)
        if os.path.exists(abs_path):
            file_size = os.path.getsize(abs_path)
            computed_sha = compute_file_sha256(abs_path)

    thumb_rel = generate_image_thumbnail(rel_path) if clean_type == "IMAGE" else None
    row = upsert_staged_row(
        db, current_user.id, target_student_id, client_media_id, computed_sha, clean_type,
        orig_name, file_size, rel_path, thumb_rel, None, 1, [0], "STAGED"
    )
    db.commit()
    db.refresh(row)
    return StagedMediaOut(
        staged_media_id=str(row.id),
        client_media_id=row.client_media_id,
        sha256=row.sha256,
        file_type=row.file_type,
        file_size=row.file_size,
        storage_path=row.storage_path or rel_path,
        thumbnail_path=row.thumbnail_path,
        status=row.status,
    )
