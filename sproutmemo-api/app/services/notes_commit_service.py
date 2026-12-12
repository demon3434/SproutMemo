import json
import os
import uuid
from datetime import datetime, timezone
from typing import Dict, List, Optional

import nh3
from sqlalchemy.orm import Session

from app.api.v1.source_books import validate_parent_child_binding
from app.core.config import settings
from app.core.exceptions import AppException, ConflictException, NotFoundException
from app.models.note import Attachment, Note
from app.models.sync import StagedMedia
from app.models.system import SystemUnit
from app.models.user import Student, User
from app.schemas.media import (
    NoteCommitCreateRequest,
    NoteCommitUpdateRequest,
    StagedAttachmentItem,
)
from app.services.attachment_role_service import (
    apply_attachment_metadata,
    assert_note_access,
    delete_note_attachments,
    normalize_note_attachment_order,
    remove_files_quietly,
    resolve_attachment_role_id,
    validate_note_content_integrity,
)
from app.services.idempotency_service import (
    get_cached_idempotent_response,
    record_idempotent_response,
)
from app.services.note_media_service import (
    build_note_out,
    note_eager_load_options,
    resolve_or_create_question_source,
    rotate_attachment_file,
    validate_semester_subject_active,
)
from app.services.thumbnail_service import resolve_upload_abs_path


def _load_valid_staged_map(
    db: Session,
    student_id: uuid.UUID,
    staged_ids: List[str],
) -> Dict[str, StagedMedia]:
    if not staged_ids:
        return {}
    if len(set(staged_ids)) != len(staged_ids):
        raise AppException(code=400, message="存在重复的 staged_media_id")
    parsed_ids: List[uuid.UUID] = []
    for raw_id in staged_ids:
        try:
            parsed_ids.append(uuid.UUID(raw_id))
        except ValueError:
            raise AppException(code=400, message=f"staged_media_id 格式无效: {raw_id}")

    rows = (
        db.query(StagedMedia)
        .filter(StagedMedia.id.in_(parsed_ids), StagedMedia.student_id == student_id)
        .all()
    )
    by_id = {str(r.id): r for r in rows}
    now = datetime.now(timezone.utc)
    for raw_id in staged_ids:
        row = by_id.get(raw_id)
        if not row:
            raise NotFoundException("暂存媒体不存在或不属于目标学生")
        if row.status != "STAGED":
            raise AppException(code=400, message=f"暂存媒体状态无效: {row.status}")
        exp = row.expires_at.replace(tzinfo=timezone.utc) if row.expires_at.tzinfo is None else row.expires_at
        if exp <= now:
            raise AppException(code=400, message="暂存媒体已过期，请重新上传")
        abs_path = resolve_upload_abs_path(row.storage_path)
        if not abs_path or not os.path.exists(abs_path):
            raise NotFoundException("暂存媒体物理文件不存在，请重新上传")
    return by_id


def _validate_staged_counts(
    existing_attachments: List[Attachment],
    staged_rows: List[StagedMedia],
) -> None:
    img = sum(1 for a in existing_attachments if a.file_type == "IMAGE") + sum(
        1 for s in staged_rows if s.file_type == "IMAGE"
    )
    aud = sum(1 for a in existing_attachments if a.file_type == "AUDIO") + sum(
        1 for s in staged_rows if s.file_type == "AUDIO"
    )
    vid = sum(1 for a in existing_attachments if a.file_type == "VIDEO") + sum(
        1 for s in staged_rows if s.file_type == "VIDEO"
    )
    if img > 9:
        raise AppException(code=400, message=f"图片数量超过9张限制 (总计 {img})")
    if aud > 6:
        raise AppException(code=400, message=f"音频数量超过6个限制 (总计 {aud})")
    if vid > 3:
        raise AppException(code=400, message=f"视频数量超过3个限制 (总计 {vid})")


def _attach_staged_items(
    db: Session,
    note_id: uuid.UUID,
    items: List[StagedAttachmentItem],
    staged_map: Dict[str, StagedMedia],
    start_sort_order: int,
) -> None:
    for idx, item in enumerate(items):
        row = staged_map[item.staged_media_id]
        role_id = resolve_attachment_role_id(db, item.role_id)
        clean_title = item.title.strip() if item.title else None
        if not clean_title:
            clean_title = None
        att = Attachment(
            note_id=note_id,
            role_id=role_id,
            file_type=row.file_type,
            storage_path=row.storage_path or "",
            thumbnail_path=row.thumbnail_path,
            original_name=row.original_name,
            title=clean_title,
            file_size=row.file_size,
            sha256=row.sha256,
            sort_order=item.sort_order if item.sort_order is not None else (start_sort_order + idx),
        )
        db.add(att)
        row.status = "ATTACHED"


def commit_create_note(
    db: Session,
    current_user: User,
    req: NoteCommitCreateRequest,
    idempotency_key: Optional[str],
) -> dict:
    """Atomically commit a new note referencing pre-staged media with idempotency protection."""
    effective_key = idempotency_key or req.client_request_id
    cached = get_cached_idempotent_response(db, current_user.id, effective_key)
    if cached is not None:
        return cached

    if current_user.role == "STUDENT":
        target_student_id = current_user.id
    elif current_user.role == "PARENT":
        if not req.student_id:
            raise AppException(code=400, message="家长角色创建笔记时，必填 student_id")
        target_student_id = uuid.UUID(req.student_id)
        validate_parent_child_binding(db, current_user.id, target_student_id)
    else:
        raise AppException(code=403, message="当前角色无权创建笔记")

    student = db.query(Student).filter(Student.user_id == target_student_id).first()
    if not student:
        raise NotFoundException("未找到该学生的注册信息，无法创建笔记")

    resolved_semester_id = uuid.UUID(req.semester_id)
    resolved_subject_id = uuid.UUID(req.subject_id)
    validate_semester_subject_active(db, resolved_semester_id, resolved_subject_id)

    staged_ids = [item.staged_media_id for item in req.staged_attachments]
    with db.begin_nested():
        staged_map = _load_valid_staged_map(db, target_student_id, staged_ids)
        _validate_staged_counts([], list(staged_map.values()))

        resolved_source_id = resolve_or_create_question_source(
            db, target_student_id, resolved_semester_id, resolved_subject_id,
            req.question_source_id, req.source_paper_name, req.paper_category,
        )
        unit_code = req.unit_code
        if not db.query(SystemUnit).filter(SystemUnit.id == unit_code).first():
            unit_code = 999

        clean_text = nh3.clean(req.auxiliary_text) if req.auxiliary_text else None
        clean_answer = nh3.clean(req.answer_text) if req.answer_text and req.answer_text.strip() else None

        note_id = uuid.uuid4()
        note = Note(
            id=note_id,
            student_id=target_student_id,
            semester_id=resolved_semester_id,
            subject_id=resolved_subject_id,
            question_source_id=resolved_source_id,
            source_paper_name=req.source_paper_name,
            unit_code=unit_code,
            page_number=req.page_number,
            auxiliary_text=clean_text,
            answer_text=clean_answer,
            difficulty_stars=req.difficulty_stars,
            mastery_level=req.mastery_level,
            exclude_from_review=req.exclude_from_review,
        )
        db.add(note)
        db.flush()

        _attach_staged_items(db, note_id, req.staged_attachments, staged_map, start_sort_order=0)
        db.flush()
        validate_note_content_integrity(db, note, require_question=True, require_answer=True)
        normalize_note_attachment_order(db, note_id)

    db.flush()
    reloaded = db.query(Note).options(*note_eager_load_options()).filter(Note.id == note.id).first()
    note_out_dict = build_note_out(reloaded or note, db).model_dump()
    record_idempotent_response(
        db, current_user.id, effective_key, "CREATE_NOTE", str(note.id), note_out_dict
    )
    db.commit()
    return note_out_dict


def commit_update_note(
    db: Session,
    note_id: uuid.UUID,
    current_user: User,
    req: NoteCommitUpdateRequest,
    idempotency_key: Optional[str],
) -> dict:
    """Atomically update a note referencing staged media with optimistic lock & idempotency."""
    effective_key = idempotency_key or req.client_request_id
    cached = get_cached_idempotent_response(db, current_user.id, effective_key)
    if cached is not None:
        return cached

    note = db.query(Note).filter(Note.id == note_id, Note.is_deleted == False).first()
    if not note:
        raise NotFoundException("笔记不存在")
    assert_note_access(db, note.student_id, current_user, "无权修改其他学生的笔记")

    try:
        sync_time = datetime.fromisoformat(req.sync_base_time.replace("Z", "+00:00"))
    except ValueError:
        raise AppException(code=400, message="sync_base_time 时间格式不正确 (应为ISO格式)")

    db_updated = note.updated_at.replace(tzinfo=timezone.utc) if note.updated_at.tzinfo is None else note.updated_at
    if sync_time.tzinfo is None:
        sync_time = sync_time.replace(tzinfo=timezone.utc)
    if not req.force and db_updated > sync_time:
        raise ConflictException(
            f"笔记在 {db_updated.isoformat()} 已被修改，您的修改基准时间是 {sync_time.isoformat()}。请刷新或使用 force=true 强制覆盖"
        )

    fields_set = req.model_fields_set
    paths_to_delete: List[str] = []

    with db.begin_nested():
        with db.no_autoflush:
            old_sem_id = note.semester_id
            old_sub_id = note.subject_id
            curr_sem_id = uuid.UUID(req.semester_id) if req.semester_id is not None else note.semester_id
            curr_sub_id = uuid.UUID(req.subject_id) if req.subject_id is not None else note.subject_id
            validate_semester_subject_active(
                db, curr_sem_id, curr_sub_id,
                check_semester=(req.semester_id is not None),
                check_subject=(req.subject_id is not None),
            )
            note.semester_id = curr_sem_id
            note.subject_id = curr_sub_id
            if curr_sem_id != old_sem_id or curr_sub_id != old_sub_id:
                note.question_source_id = None

            if req.question_source_id is not None:
                note.question_source_id = (
                    None
                    if req.question_source_id == ""
                    else resolve_or_create_question_source(
                        db, note.student_id, curr_sem_id, curr_sub_id, req.question_source_id, None, None
                    )
                )
            if req.source_paper_name is not None:
                note.source_paper_name = req.source_paper_name
                if req.source_paper_name.strip():
                    note.question_source_id = resolve_or_create_question_source(
                        db, note.student_id, curr_sem_id, curr_sub_id,
                        None, req.source_paper_name, req.paper_category,
                    )
                elif req.question_source_id is None:
                    note.question_source_id = None
            if req.unit_code is not None:
                if not db.query(SystemUnit).filter(SystemUnit.id == req.unit_code).first():
                    raise AppException(code=400, message="指定的单元大纲编码无效")
                note.unit_code = req.unit_code
            if req.page_number is not None:
                note.page_number = req.page_number
            if "auxiliary_text" in fields_set:
                note.auxiliary_text = nh3.clean(req.auxiliary_text) if req.auxiliary_text and req.auxiliary_text.strip() else None
            if "answer_text" in fields_set:
                note.answer_text = nh3.clean(req.answer_text) if req.answer_text and req.answer_text.strip() else None
            if req.difficulty_stars is not None:
                note.difficulty_stars = req.difficulty_stars
            if req.mastery_level:
                note.mastery_level = req.mastery_level
            if req.exclude_from_review is not None:
                note.exclude_from_review = req.exclude_from_review

        if req.delete_attachment_ids:
            paths_to_delete.extend(delete_note_attachments(db, note.id, req.delete_attachment_ids))

        all_staged_ids = [r.staged_media_id for r in req.replace_staged_attachments] + [
            a.staged_media_id for a in req.staged_attachments
        ]
        staged_map = _load_valid_staged_map(db, note.student_id, all_staged_ids)

        delete_set = set(req.delete_attachment_ids)
        replaced_ids: set[str] = set()
        for rep in req.replace_staged_attachments:
            if rep.attachment_id in delete_set:
                raise AppException(code=400, message="待替换的附件不能同时出现在删除列表中")
            att = db.query(Attachment).filter(
                Attachment.id == uuid.UUID(rep.attachment_id), Attachment.note_id == note.id
            ).first()
            if not att:
                raise NotFoundException("待替换的附件不存在")
            if (att.file_type or "").upper() != "IMAGE":
                raise AppException(code=400, message="仅支持原地替换图片附件")
            staged_row = staged_map[rep.staged_media_id]
            if staged_row.file_type != "IMAGE":
                raise AppException(code=400, message="替换媒体必须是图片")
            old_abs = resolve_upload_abs_path(att.storage_path)
            old_thumb = resolve_upload_abs_path(att.thumbnail_path)
            if old_abs:
                paths_to_delete.append(old_abs)
            if old_thumb:
                paths_to_delete.append(old_thumb)
            att.storage_path = staged_row.storage_path or ""
            att.thumbnail_path = staged_row.thumbnail_path
            att.sha256 = staged_row.sha256
            att.file_size = staged_row.file_size
            staged_row.status = "ATTACHED"
            replaced_ids.add(str(att.id))

        if req.attachment_metadata:
            meta_json = json.dumps([m.model_dump() for m in req.attachment_metadata])
            apply_attachment_metadata(
                db, note.id, meta_json, rotate_fn=rotate_attachment_file, skip_rotation_ids=replaced_ids
            )

        current_attachments = db.query(Attachment).filter(Attachment.note_id == note.id).all()
        new_staged_rows = [staged_map[item.staged_media_id] for item in req.staged_attachments]
        _validate_staged_counts(current_attachments, new_staged_rows)

        next_sort = max((a.sort_order for a in current_attachments), default=-1) + 1
        _attach_staged_items(db, note.id, req.staged_attachments, staged_map, start_sort_order=next_sort)

        db.flush()
        content_touched = (
            "auxiliary_text" in fields_set
            or "answer_text" in fields_set
            or bool(req.delete_attachment_ids)
            or bool(req.replace_staged_attachments)
            or bool(req.staged_attachments)
            or any(m.role_id is not None for m in req.attachment_metadata)
        )
        if content_touched:
            validate_note_content_integrity(db, note, require_question=True, require_answer=True)
        normalize_note_attachment_order(db, note.id)
        now_utc = datetime.now(timezone.utc)
        note.sync_base_time = now_utc
        note.updated_at = now_utc

    db.flush()
    reloaded = db.query(Note).options(*note_eager_load_options()).filter(Note.id == note.id).first()
    note_out_dict = build_note_out(reloaded or note, db).model_dump()
    record_idempotent_response(
        db, current_user.id, effective_key, "UPDATE_NOTE", str(note.id), note_out_dict
    )
    db.commit()
    remove_files_quietly(paths_to_delete)
    return note_out_dict


def commit_rotate_attachment(
    db: Session,
    note_id: uuid.UUID,
    attachment_id: uuid.UUID,
    current_user: User,
    angle: int,
    idempotency_key: Optional[str],
) -> dict:
    """Persistently rotate an IMAGE attachment on disk with optional idempotency caching."""
    cached = get_cached_idempotent_response(db, current_user.id, idempotency_key)
    if cached is not None:
        return cached

    note = db.query(Note).filter(Note.id == note_id, Note.is_deleted == False).first()
    if not note:
        raise NotFoundException("笔记不存在")
    assert_note_access(db, note.student_id, current_user, "无权操作其他学生的笔记")

    att = (
        db.query(Attachment)
        .filter(Attachment.id == attachment_id, Attachment.note_id == note.id)
        .first()
    )
    if not att:
        raise NotFoundException("附件不存在")

    rotate_attachment_file(att, angle)
    now_utc = datetime.now(timezone.utc)
    note.sync_base_time = now_utc
    note.updated_at = now_utc
    db.flush()

    reloaded = db.query(Note).options(*note_eager_load_options()).filter(Note.id == note.id).first()
    note_out_dict = build_note_out(reloaded or note, db).model_dump()
    if idempotency_key:
        record_idempotent_response(
            db, current_user.id, idempotency_key, "ROTATE_ATTACHMENT", f"{note.id}:{att.id}", note_out_dict
        )
    db.commit()
    return note_out_dict

