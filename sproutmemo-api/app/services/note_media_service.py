import os
import shutil
import subprocess
import uuid
import logging
from datetime import datetime
from typing import List, Optional, Tuple
from fastapi import Request, UploadFile
from sqlalchemy.orm import Session, joinedload, selectinload

from app.core.config import settings
from app.core.exceptions import AppException, NotFoundException
from app.models.user import User
from app.models.note import Note, Attachment
from app.models.system import QuestionSource, PaperCategory, Semester, Subject, SemesterSubject
from app.schemas.note import NoteOut
from app.services.attachment_role_service import resolve_attachment_role_id
from app.services.media_io_utils import (
    apply_mp4_faststart_if_needed,
    compute_file_sha256,
    is_mp4_faststart,
    stream_copy_fileobj,
)
from app.services.thumbnail_service import generate_image_thumbnail, resolve_upload_abs_path

logger = logging.getLogger(__name__)


def validate_web_upload_constraints(
    request: Request,
    audios: List[UploadFile],
    videos: List[UploadFile],
) -> None:
    user_agent = request.headers.get("user-agent", "").lower()
    origin = request.headers.get("origin")
    is_web = origin or "mozilla" in user_agent or "chrome" in user_agent or "safari" in user_agent
    if is_web and (len(audios) > 0 or len(videos) > 0):
        raise AppException(code=400, message="Web端只允许上传图片，不支持上传音频或视频")


def save_uploaded_file_with_meta(
    student_id: uuid.UUID,
    semester_slug: str,
    note_id: uuid.UUID,
    file_type: str,  # IMAGE, AUDIO, VIDEO
    upload_file: UploadFile
) -> Tuple[str, int, str]:
    """Stream uploaded file to disk in 64KB chunks and return (relative_path, file_size, sha256)."""
    orig_name = upload_file.filename or "file"
    _, ext = os.path.splitext(orig_name)
    secure_name = f"{uuid.uuid4().hex}{ext.lower()}"

    now = datetime.now()
    date_path = now.strftime("%Y/%m/%d")
    relative_path = os.path.join(date_path, secure_name).replace("\\", "/")

    absolute_dir = os.path.join(settings.UPLOAD_DIR, date_path)
    absolute_path = os.path.join(absolute_dir, secure_name)

    os.makedirs(absolute_dir, exist_ok=True)

    file_size, sha256_hex = stream_copy_fileobj(upload_file.file, absolute_path)

    if file_type == "VIDEO" and (
        orig_name.lower().endswith(".mp4")
        or (upload_file.content_type and upload_file.content_type == "video/mp4")
    ):
        apply_mp4_faststart_if_needed(absolute_path)
        if os.path.exists(absolute_path):
            file_size = os.path.getsize(absolute_path)
            sha256_hex = compute_file_sha256(absolute_path)

    return relative_path, file_size, sha256_hex


def save_uploaded_file(
    student_id: uuid.UUID,
    semester_slug: str,
    note_id: uuid.UUID,
    file_type: str,  # IMAGE, AUDIO, VIDEO
    upload_file: UploadFile
) -> str:
    """Save upload file to local disk and return storage path"""
    rel_path, _, _ = save_uploaded_file_with_meta(
        student_id, semester_slug, note_id, file_type, upload_file
    )
    return rel_path


def rotate_attachment_file(att: Attachment, angle: int) -> None:
    """Rotate an existing IMAGE attachment on disk by a multiple of 90 degrees.
    Generates a new storage_path UUID filename so client HTTP/Coil caches bust automatically.
    """
    if (att.file_type or "").upper() != "IMAGE":
        raise AppException(code=400, message="仅支持旋转图片附件")

    norm_angle = int(angle) % 360
    if norm_angle == 0:
        return
    if norm_angle not in (90, 180, 270):
        raise AppException(code=400, message="旋转角度必须是 90 度的整数倍")

    old_abs_path = os.path.join(settings.UPLOAD_DIR, att.storage_path)
    if not os.path.exists(old_abs_path):
        raise NotFoundException("图片文件不存在")
    old_thumb_abs = resolve_upload_abs_path(att.thumbnail_path)

    _, ext = os.path.splitext(att.storage_path)
    if not ext:
        ext = ".jpg"
    secure_name = f"{uuid.uuid4().hex}{ext.lower()}"
    date_path = datetime.now().strftime("%Y/%m/%d")
    new_relative_path = os.path.join(date_path, secure_name).replace("\\", "/")
    new_abs_dir = os.path.join(settings.UPLOAD_DIR, date_path)
    new_abs_path = os.path.join(new_abs_dir, secure_name)
    os.makedirs(new_abs_dir, exist_ok=True)

    vf_map = {
        90: "transpose=1",
        180: "transpose=1,transpose=1",
        270: "transpose=2",
    }
    vf = vf_map[norm_angle]
    ffmpeg_cmd = [
        "ffmpeg", "-y", "-i", old_abs_path,
        "-vf", vf,
        "-q:v", "2",
        "-map_metadata", "-1",
        new_abs_path
    ]
    try:
        res = subprocess.run(ffmpeg_cmd, capture_output=True, check=False)
        if res.returncode != 0 or not os.path.exists(new_abs_path):
            shutil.copyfile(old_abs_path, new_abs_path)
    except Exception:
        shutil.copyfile(old_abs_path, new_abs_path)

    try:
        if os.path.exists(old_abs_path) and os.path.abspath(old_abs_path) != os.path.abspath(new_abs_path):
            os.remove(old_abs_path)
    except Exception as e:
        logger.warning(f"Failed to remove old rotated file {old_abs_path}: {e}")

    att.storage_path = new_relative_path
    new_thumb_rel = generate_image_thumbnail(new_relative_path)
    att.thumbnail_path = new_thumb_rel
    new_thumb_abs = resolve_upload_abs_path(new_thumb_rel)
    try:
        if (
            old_thumb_abs
            and os.path.exists(old_thumb_abs)
            and (not new_thumb_abs or os.path.abspath(old_thumb_abs) != os.path.abspath(new_thumb_abs))
        ):
            os.remove(old_thumb_abs)
    except Exception as e:
        logger.warning(f"Failed to remove old rotated thumbnail {old_thumb_abs}: {e}")
    try:
        att.file_size = os.path.getsize(new_abs_path)
        att.sha256 = compute_file_sha256(new_abs_path)
    except Exception:
        pass


def append_attachments_to_note(
    db: Session,
    note_id: uuid.UUID,
    student_id: uuid.UUID,
    semester_folder: str,
    file_type: str,
    files: List[UploadFile],
    titles: List[str],
    start_sort_order: int = 0,
    role_ids: Optional[List[int]] = None
) -> List[str]:
    """Save and attach uploaded files to a note, returning saved absolute paths for rollback cleanup."""
    saved_paths: List[str] = []
    for idx, f in enumerate(files):
        if not f.filename:
            continue
        requested_role_id = role_ids[idx] if role_ids and idx < len(role_ids) else None
        resolved_role_id = resolve_attachment_role_id(db, requested_role_id)

        path, actual_size, file_sha256 = save_uploaded_file_with_meta(
            student_id, semester_folder, note_id, file_type, f
        )
        saved_paths.append(os.path.join(settings.UPLOAD_DIR, path))
        thumb_rel: Optional[str] = None
        if (file_type or "").upper() == "IMAGE":
            thumb_rel = generate_image_thumbnail(path)
            thumb_abs = resolve_upload_abs_path(thumb_rel)
            if thumb_abs:
                saved_paths.append(thumb_abs)
        custom_title = titles[idx].strip() if idx < len(titles) and titles[idx] else None
        if not custom_title:
            custom_title = None

        att = Attachment(
            note_id=note_id,
            role_id=resolved_role_id,
            file_type=file_type,
            storage_path=path,
            thumbnail_path=thumb_rel,
            original_name=f.filename,
            title=custom_title,
            file_size=actual_size or (f.size or 0),
            sha256=file_sha256,
            sort_order=start_sort_order + idx
        )
        db.add(att)
    return saved_paths


def replace_note_attachments(
    db: Session,
    note_id: uuid.UUID,
    student_id: uuid.UUID,
    semester_folder: str,
    replace_ids: List[str],
    replace_files: List[UploadFile],
    delete_ids: Optional[List[str]] = None,
) -> Tuple[set[str], List[str], List[str]]:
    """In-place replace physical IMAGE files for existing attachments, preserving metadata."""
    if len(replace_ids) != len(replace_files):
        raise AppException(code=400, message="替换附件ID与图片文件数量不一致")
    if len(set(replace_ids)) != len(replace_ids):
        raise AppException(code=400, message="存在重复的替换附件ID")

    delete_set = set(delete_ids or [])
    replaced_ids: set[str] = set()
    new_saved_paths: List[str] = []
    old_paths_to_delete: List[str] = []

    for att_id_str, upload_file in zip(replace_ids, replace_files):
        if att_id_str in delete_set:
            raise AppException(code=400, message="待替换的附件不能同时出现在删除列表中")
        try:
            att_id = uuid.UUID(att_id_str)
        except ValueError:
            raise AppException(code=400, message="替换附件ID格式无效")

        att = (
            db.query(Attachment)
            .filter(Attachment.id == att_id, Attachment.note_id == note_id)
            .first()
        )
        if not att:
            raise NotFoundException("待替换的附件不存在")
        if (att.file_type or "").upper() != "IMAGE":
            raise AppException(code=400, message="仅支持原地替换图片附件")
        if not upload_file.filename:
            raise AppException(code=400, message="替换图片文件不能为空")

        old_abs_path = os.path.join(settings.UPLOAD_DIR, att.storage_path)
        old_thumb_abs = resolve_upload_abs_path(att.thumbnail_path)
        new_rel_path, actual_size, new_sha256 = save_uploaded_file_with_meta(
            student_id, semester_folder, note_id, "IMAGE", upload_file
        )
        new_abs_path = os.path.join(settings.UPLOAD_DIR, new_rel_path)
        new_thumb_rel = generate_image_thumbnail(new_rel_path)
        new_thumb_abs = resolve_upload_abs_path(new_thumb_rel)

        att.storage_path = new_rel_path
        att.thumbnail_path = new_thumb_rel
        att.sha256 = new_sha256
        try:
            att.file_size = os.path.getsize(new_abs_path)
        except Exception:
            att.file_size = actual_size or (upload_file.size or 0)

        replaced_ids.add(str(att.id))
        new_saved_paths.append(new_abs_path)
        if new_thumb_abs:
            new_saved_paths.append(new_thumb_abs)
        old_paths_to_delete.append(old_abs_path)
        if old_thumb_abs:
            old_paths_to_delete.append(old_thumb_abs)

    return replaced_ids, new_saved_paths, old_paths_to_delete


def validate_attachment_count_limits(
    current_attachments: List[Attachment],
    images: List[UploadFile],
    audios: List[UploadFile],
    videos: List[UploadFile],
) -> None:
    img_count = sum(1 for a in current_attachments if a.file_type == "IMAGE")
    aud_count = sum(1 for a in current_attachments if a.file_type == "AUDIO")
    vid_count = sum(1 for a in current_attachments if a.file_type == "VIDEO")
    if img_count + len(images) > 9:
        raise AppException(code=400, message=f"图片数量超过限制，当前已有 {img_count} 张")
    if aud_count + len(audios) > 6:
        raise AppException(code=400, message=f"音频文件数量超过限制，当前已有 {aud_count} 个")
    if vid_count + len(videos) > 3:
        raise AppException(code=400, message=f"视频文件数量超过限制，当前已有 {vid_count} 个")


def resolve_or_create_question_source(
    db: Session,
    student_id: uuid.UUID,
    semester_id: uuid.UUID,
    subject_id: uuid.UUID,
    question_source_id: Optional[str],
    source_paper_name: Optional[str],
    paper_category: Optional[str]
) -> Optional[uuid.UUID]:
    """Validate an existing question source or dynamically create a PAPER QuestionSource."""
    if question_source_id:
        resolved_source_id = uuid.UUID(question_source_id)
        source = db.query(QuestionSource).filter(QuestionSource.id == resolved_source_id).first()
        if not source:
            raise NotFoundException("指定的题目来源不存在")
        if source.student_id != student_id or source.semester_id != semester_id or source.subject_id != subject_id:
            raise AppException(code=400, message="指定的题目来源与笔记的学期或科目不一致")
        return resolved_source_id

    if source_paper_name and source_paper_name.strip():
        stripped_name = source_paper_name.strip()
        source = db.query(QuestionSource).filter(
            QuestionSource.name == stripped_name,
            QuestionSource.student_id == student_id,
            QuestionSource.semester_id == semester_id,
            QuestionSource.subject_id == subject_id,
            QuestionSource.is_deleted == False
        ).first()

        if not source:
            cat_code = paper_category or "DAILY_HW"
            category_exists = db.query(PaperCategory).filter(PaperCategory.code == cat_code).first()
            if not category_exists:
                cat_code = "DAILY_HW"

            source = QuestionSource(
                id=uuid.uuid4(),
                student_id=student_id,
                semester_id=semester_id,
                subject_id=subject_id,
                name=stripped_name,
                category_code=cat_code,
                source_type="PAPER",
                is_active=True,
                is_deleted=False,
                sort_order=0
            )
            db.add(source)
        return source.id

    return None


def validate_semester_subject_active(
    db: Session,
    semester_id: uuid.UUID,
    subject_id: uuid.UUID,
    check_semester: bool = True,
    check_subject: bool = True,
) -> None:
    """Validate semester/subject existence and active curriculum association."""
    if check_semester and not db.query(Semester).filter(Semester.id == semester_id).first():
        raise NotFoundException("指定的学期不存在")
    if check_subject and not db.query(Subject).filter(Subject.id == subject_id).first():
        raise NotFoundException("指定的科目不存在")
    assoc = db.query(SemesterSubject).filter(
        SemesterSubject.semester_id == semester_id,
        SemesterSubject.subject_id == subject_id,
        SemesterSubject.is_active == True,
    ).first()
    if not assoc:
        raise AppException(code=400, message="该学科在此学期未开设或已被管理员停用，无法录入笔记")


def note_eager_load_options() -> tuple:
    """Eager-load all relationships required by NoteOut in constant SQL queries."""
    return (
        joinedload(Note.student),
        joinedload(Note.semester).joinedload(Semester.stage),
        joinedload(Note.subject),
        joinedload(Note.question_source).joinedload(QuestionSource.category),
        joinedload(Note.unit),
        selectinload(Note.attachments).joinedload(Attachment.role),
    )


def build_note_out(n: Note, db: Session) -> NoteOut:
    """Populate NoteOut using preloaded relationships without per-row N+1 queries."""
    student_user = n.student
    student_name = (student_user.nickname or student_user.username) if student_user else None

    semester_name = n.semester.name if n.semester else None
    subject_name = n.subject.subject_name if n.subject else None

    source_name = None
    source_type = "BOOK"
    paper_category = None
    paper_category_name = None
    source = n.question_source
    if source:
        source_name = source.name
        source_type = source.source_type
        paper_category = source.category_code
        if source.category:
            paper_category_name = source.category.name

    note_out = NoteOut.model_validate(n)
    note_out.student_name = student_name
    note_out.semester_name = semester_name
    note_out.stage_id = n.semester.stage_id if n.semester else None
    note_out.stage_name = n.semester.stage.name if (n.semester and n.semester.stage) else None
    note_out.subject_name = subject_name
    note_out.question_source_name = source_name
    note_out.source_type = source_type
    note_out.paper_category = paper_category
    note_out.paper_category_name = paper_category_name
    note_out.unit_name = n.unit.name if n.unit else None
    return note_out

