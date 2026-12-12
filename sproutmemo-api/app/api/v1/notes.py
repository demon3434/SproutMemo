import os
import json
import uuid
import nh3
import logging
from datetime import datetime, timezone
from typing import List, Optional
from fastapi import APIRouter, Depends, UploadFile, File, Form, Request
from sqlalchemy import func
from sqlalchemy.orm import Session

from app.db.session import get_db
from app.models.user import User, Student, ParentStudentRelation
from app.models.note import Note, Attachment
from app.models.system import Semester, Subject, QuestionSource, SemesterSubject, SystemUnit
from app.schemas.note import NoteListResponse, AttachmentRoleOut
from app.core.deps import get_current_user, require_student_or_parent
from app.core.exceptions import AppException, ForbiddenException, NotFoundException, ConflictException
from app.core.response import ok
from app.core.config import settings
from app.services.semester_service import get_semester_folder_slug
from app.services.attachment_role_service import (
    list_active_attachment_roles,
    delete_note_attachments,
    apply_attachment_metadata,
    get_submitted_form_keys,
    assert_note_access,
    is_note_content_touched,
    validate_note_content_integrity,
    normalize_note_attachment_order,
    remove_files_quietly,
)
from app.services.note_media_service import (
    save_uploaded_file,
    rotate_attachment_file,
    append_attachments_to_note,
    replace_note_attachments,
    validate_web_upload_constraints,
    validate_attachment_count_limits,
    resolve_or_create_question_source,
    validate_semester_subject_active,
    note_eager_load_options,
    build_note_out,
)
from app.api.v1.source_books import validate_parent_child_binding
from app.services.idempotency_service import (
    extract_idempotency_key,
    get_cached_idempotent_response,
    record_idempotent_response,
)

logger = logging.getLogger(__name__)
router = APIRouter(prefix="/notes", tags=["Notes Management"])


def _get_active_note_or_404(db: Session, note_id: uuid.UUID, eager: bool = False) -> Note:
    query = db.query(Note)
    if eager:
        query = query.options(*note_eager_load_options())
    note = query.filter(Note.id == note_id, Note.is_deleted == False).first()
    if not note:
        raise NotFoundException("笔记不存在")
    return note


@router.post("", response_model=dict)
def create_note(
    request: Request,
    semester_id: str = Form(...),
    subject_id: str = Form(...),
    question_source_id: Optional[str] = Form(None),
    source_paper_name: Optional[str] = Form(None),
    paper_category: Optional[str] = Form(None),
    unit_code: int = Form(999),
    page_number: Optional[str] = Form(None),
    auxiliary_text: Optional[str] = Form(None),
    answer_text: Optional[str] = Form(None),
    difficulty_stars: float = Form(1.0),
    mastery_level: str = Form(...),
    exclude_from_review: bool = Form(False),
    student_id: Optional[str] = Form(None),
    client_request_id: Optional[str] = Form(None),
    images: List[UploadFile] = File([]),
    image_titles: List[str] = Form([]),
    image_role_ids: List[int] = Form([]),
    audios: List[UploadFile] = File([]),
    audio_titles: List[str] = Form([]),
    audio_role_ids: List[int] = Form([]),
    videos: List[UploadFile] = File([]),
    video_titles: List[str] = Form([]),
    video_role_ids: List[int] = Form([]),
    current_user: User = Depends(require_student_or_parent),
    db: Session = Depends(get_db)
):
    """Create a new note with optional attachments (form upload)"""
    idem_key = extract_idempotency_key(request, client_request_id)
    if (cached := get_cached_idempotent_response(db, current_user.id, idem_key)) is not None:
        return ok(data=cached, msg="笔记创建成功")
    target_student_id = None
    if current_user.role == "STUDENT":
        target_student_id = current_user.id
    elif current_user.role == "PARENT":
        if not student_id:
            raise AppException(code=400, message="家长角色创建笔记时，必填 student_id")
        target_student_id = uuid.UUID(student_id)
        validate_parent_child_binding(db, current_user.id, target_student_id)

    student = db.query(Student).filter(Student.user_id == target_student_id).first()
    if not student:
        raise NotFoundException("未找到该学生的注册信息，无法创建笔记")

    validate_web_upload_constraints(request, audios, videos)

    if len(images) > 9:
        raise AppException(code=400, message="图片数量不能超过9张")
    if len(audios) > 6:
        raise AppException(code=400, message="音频文件不能超过6个")
    if len(videos) > 3:
        raise AppException(code=400, message="视频文件不能超过3个")

    mastery_level = mastery_level.upper()
    if mastery_level not in ["CLUELESS", "PARTIAL", "MASTERED"]:
        raise AppException(code=400, message="掌握程度参数不合法")

    resolved_semester_id = uuid.UUID(semester_id)
    resolved_subject_id = uuid.UUID(subject_id)
    validate_semester_subject_active(db, resolved_semester_id, resolved_subject_id)

    new_file_paths: List[str] = []
    try:
        with db.begin_nested():
            resolved_source_id = resolve_or_create_question_source(
                db, target_student_id, resolved_semester_id, resolved_subject_id,
                question_source_id, source_paper_name, paper_category
            )
            unit_exists = db.query(SystemUnit).filter(SystemUnit.id == unit_code).first()
            if not unit_exists:
                unit_code = 999
            clean_text = nh3.clean(auxiliary_text) if auxiliary_text else None
            clean_answer_text = nh3.clean(answer_text) if answer_text and answer_text.strip() else None

            note_id = uuid.uuid4()
            note = Note(
                id=note_id,
                student_id=target_student_id,
                semester_id=resolved_semester_id,
                subject_id=resolved_subject_id,
                question_source_id=resolved_source_id,
                source_paper_name=source_paper_name,
                unit_code=unit_code,
                page_number=page_number,
                auxiliary_text=clean_text,
                answer_text=clean_answer_text,
                difficulty_stars=difficulty_stars,
                mastery_level=mastery_level,
                exclude_from_review=exclude_from_review,
            )
            db.add(note)
            db.flush()

            semester_folder = get_semester_folder_slug(student.enrollment_year, student.semester_offset)
            new_file_paths.extend(append_attachments_to_note(db, note_id, target_student_id, semester_folder, "IMAGE", images, image_titles, 0, image_role_ids))
            new_file_paths.extend(append_attachments_to_note(db, note_id, target_student_id, semester_folder, "AUDIO", audios, audio_titles, len(images), audio_role_ids))
            new_file_paths.extend(append_attachments_to_note(db, note_id, target_student_id, semester_folder, "VIDEO", videos, video_titles, len(images) + len(audios), video_role_ids))
            db.flush()
            validate_note_content_integrity(db, note, require_question=True, require_answer=True)
            normalize_note_attachment_order(db, note_id)
        db.commit()
    except Exception:
        remove_files_quietly(new_file_paths)
        raise
    db.refresh(note)
    note_out_dict = build_note_out(note, db).model_dump()
    if idem_key:
        record_idempotent_response(db, current_user.id, idem_key, "CREATE_NOTE", str(note.id), note_out_dict)
        db.commit()
    return ok(data=note_out_dict, msg="笔记创建成功")


@router.get("", response_model=dict)
def list_notes(
    student_id: Optional[uuid.UUID] = None,
    semester_id: Optional[uuid.UUID] = None,
    subject_id: Optional[uuid.UUID] = None,
    question_source_id: Optional[uuid.UUID] = None,
    unit_code: Optional[int] = None,
    mastery_level: Optional[str] = None,
    exclude_from_review: Optional[bool] = None,
    source_type: Optional[str] = None,
    paper_category: Optional[str] = None,
    difficulty_stars: Optional[int] = None,
    page: int = 1,
    size: int = 20,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    """Query and filter notes list with pagination"""
    query = db.query(Note).filter(Note.is_deleted == False)

    if current_user.role == "STUDENT":
        query = query.filter(Note.student_id == current_user.id)
    elif current_user.role == "PARENT":
        if student_id:
            validate_parent_child_binding(db, current_user.id, student_id)
            query = query.filter(Note.student_id == student_id)
        else:
            child_ids = [r.student_id for r in db.query(ParentStudentRelation).filter(
                ParentStudentRelation.parent_id == current_user.id
            ).all()]
            query = query.filter(Note.student_id.in_(child_ids))
    elif current_user.role == "ADMIN" and student_id:
        query = query.filter(Note.student_id == student_id)

    if semester_id:
        query = query.filter(Note.semester_id == semester_id)
    if subject_id:
        query = query.filter(Note.subject_id == subject_id)
    if question_source_id:
        query = query.filter(Note.question_source_id == question_source_id)
    if unit_code is not None:
        query = query.filter(Note.unit_code == unit_code)
    if mastery_level:
        query = query.filter(Note.mastery_level == mastery_level.upper())
    if exclude_from_review is not None:
        query = query.filter(Note.exclude_from_review == exclude_from_review)
    if source_type:
        if source_type.upper() == "BOOK":
            query = query.filter(Note.source_paper_name == None)
        elif source_type.upper() == "PAPER":
            query = query.filter(Note.source_paper_name != None)
    if paper_category:
        query = query.join(QuestionSource, Note.question_source_id == QuestionSource.id).filter(
            QuestionSource.category_code == paper_category
        )
    if difficulty_stars is not None:
        query = query.filter(func.round(Note.difficulty_stars) == difficulty_stars)

    total = query.with_entities(func.count(Note.id)).scalar() or 0
    offset = (page - 1) * size
    notes = (
        query.options(*note_eager_load_options())
        .order_by(Note.created_at.desc())
        .offset(offset)
        .limit(size)
        .all()
    )
    items = [build_note_out(n, db) for n in notes]

    res = NoteListResponse(total=total, page=page, size=size, items=items)
    return ok(data=res.model_dump())


@router.get("/attachment-roles", response_model=dict)
def get_attachment_roles(
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    """Retrieve all active attachment roles ordered by sort_order."""
    roles = list_active_attachment_roles(db)
    items = [AttachmentRoleOut.model_validate(r).model_dump() for r in roles]
    return ok(data={"items": items})


@router.get("/{id}", response_model=dict)
def get_note_details(
    id: uuid.UUID,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    """Retrieve details of a single note including attachments"""
    note = _get_active_note_or_404(db, id, eager=True)
    assert_note_access(db, note.student_id, current_user, "无权查看其他学生的笔记")

    return ok(data=build_note_out(note, db).model_dump())


@router.put("/{id}", response_model=dict)
def update_note(
    id: uuid.UUID,
    request: Request,
    semester_id: Optional[str] = Form(None),
    subject_id: Optional[str] = Form(None),
    question_source_id: Optional[str] = Form(None),
    source_paper_name: Optional[str] = Form(None),
    paper_category: Optional[str] = Form(None),
    unit_code: Optional[int] = Form(None),
    page_number: Optional[str] = Form(None),
    auxiliary_text: Optional[str] = Form(None),
    answer_text: Optional[str] = Form(None),
    difficulty_stars: Optional[float] = Form(None),
    mastery_level: Optional[str] = Form(None),
    exclude_from_review: Optional[bool] = Form(None),
    sync_base_time: str = Form(...),
    force: bool = Form(False),
    client_request_id: Optional[str] = Form(None),
    delete_attachment_ids: List[str] = Form([]),
    replace_attachment_ids: List[str] = Form([]),
    replace_images: List[UploadFile] = File([]),
    attachment_metadata: Optional[str] = Form(None),
    images: List[UploadFile] = File([]),
    image_titles: List[str] = Form([]),
    image_role_ids: List[int] = Form([]),
    audios: List[UploadFile] = File([]),
    audio_titles: List[str] = Form([]),
    audio_role_ids: List[int] = Form([]),
    videos: List[UploadFile] = File([]),
    video_titles: List[str] = Form([]),
    video_role_ids: List[int] = Form([]),
    submitted_form_keys: set[str] = Depends(get_submitted_form_keys),
    current_user: User = Depends(require_student_or_parent),
    db: Session = Depends(get_db)
):
    """Update a note with optimistic locking and media change support"""
    idem_key = extract_idempotency_key(request, client_request_id)
    if (cached := get_cached_idempotent_response(db, current_user.id, idem_key)) is not None:
        return ok(data=cached, msg="笔记更新成功")
    note = _get_active_note_or_404(db, id)
    assert_note_access(db, note.student_id, current_user, "无权修改其他学生的笔记")

    try:
        sync_time = datetime.fromisoformat(sync_base_time.replace("Z", "+00:00"))
    except ValueError:
        raise AppException(code=400, message="sync_base_time 时间格式不正确 (应为ISO格式)")

    db_updated = note.updated_at
    if db_updated.tzinfo is None:
        db_updated = db_updated.replace(tzinfo=timezone.utc)
    if sync_time.tzinfo is None:
        sync_time = sync_time.replace(tzinfo=timezone.utc)

    if not force and db_updated > sync_time:
        raise ConflictException(
            f"笔记在 {db_updated.isoformat()} 已被修改，您的修改基准时间是 {sync_time.isoformat()}。请刷新或使用 force=true 强制覆盖"
        )

    new_file_paths: List[str] = []
    paths_to_delete: List[str] = []
    try:
        with db.begin_nested():
            with db.no_autoflush:
                old_semester_id = note.semester_id
                old_subject_id = note.subject_id
                curr_semester_id = uuid.UUID(semester_id) if semester_id is not None else note.semester_id
                curr_subject_id = uuid.UUID(subject_id) if subject_id is not None else note.subject_id
                validate_semester_subject_active(
                    db,
                    curr_semester_id,
                    curr_subject_id,
                    check_semester=(semester_id is not None),
                    check_subject=(subject_id is not None),
                )
                note.semester_id = curr_semester_id
                note.subject_id = curr_subject_id

                if curr_semester_id != old_semester_id or curr_subject_id != old_subject_id:
                    note.question_source_id = None

                if question_source_id is not None:
                    if question_source_id == "":
                        note.question_source_id = None
                    else:
                        note.question_source_id = resolve_or_create_question_source(
                            db, note.student_id, curr_semester_id, curr_subject_id,
                            question_source_id, None, None
                        )

                if source_paper_name is not None:
                    note.source_paper_name = source_paper_name
                    if source_paper_name.strip():
                        note.question_source_id = resolve_or_create_question_source(
                            db, note.student_id, curr_semester_id, curr_subject_id,
                            None, source_paper_name, paper_category
                        )
                    elif question_source_id is None:
                        note.question_source_id = None

                if unit_code is not None:
                    if not db.query(SystemUnit).filter(SystemUnit.id == unit_code).first():
                        raise AppException(code=400, message="指定的单元大纲编码无效")
                    note.unit_code = unit_code
                if page_number is not None:
                    note.page_number = page_number
                if auxiliary_text is not None or "auxiliary_text" in submitted_form_keys:
                    note.auxiliary_text = nh3.clean(auxiliary_text) if auxiliary_text and auxiliary_text.strip() else None
                if answer_text is not None or "answer_text" in submitted_form_keys:
                    note.answer_text = nh3.clean(answer_text) if answer_text and answer_text.strip() else None
                if difficulty_stars is not None:
                    note.difficulty_stars = difficulty_stars
                if mastery_level:
                    note.mastery_level = mastery_level.upper()
                if exclude_from_review is not None:
                    note.exclude_from_review = exclude_from_review

            student = db.query(Student).filter(Student.user_id == note.student_id).first()
            semester_folder = get_semester_folder_slug(student.enrollment_year, student.semester_offset)

            paths_to_delete = delete_note_attachments(db, note.id, delete_attachment_ids) if delete_attachment_ids else []
            replaced_ids: set[str] = set()
            if replace_attachment_ids or replace_images:
                replaced_ids, rep_new, rep_old = replace_note_attachments(
                    db, note.id, note.student_id, semester_folder,
                    replace_attachment_ids, replace_images, delete_attachment_ids,
                )
                new_file_paths.extend(rep_new)
                paths_to_delete.extend(rep_old)
            if attachment_metadata:
                apply_attachment_metadata(
                    db, note.id, attachment_metadata,
                    rotate_fn=rotate_attachment_file,
                    skip_rotation_ids=replaced_ids,
                )

            current_attachments = db.query(Attachment).filter(Attachment.note_id == note.id).all()
            validate_web_upload_constraints(request, audios, videos)
            validate_attachment_count_limits(current_attachments, images, audios, videos)

            next_sort = max((a.sort_order for a in current_attachments), default=-1) + 1
            new_file_paths.extend(append_attachments_to_note(db, note.id, note.student_id, semester_folder, "IMAGE", images, image_titles, next_sort, image_role_ids))
            new_file_paths.extend(append_attachments_to_note(db, note.id, note.student_id, semester_folder, "AUDIO", audios, audio_titles, next_sort + len(images), audio_role_ids))
            new_file_paths.extend(append_attachments_to_note(db, note.id, note.student_id, semester_folder, "VIDEO", videos, video_titles, next_sort + len(images) + len(audios), video_role_ids))

            db.flush()
            if is_note_content_touched(
                submitted_form_keys, delete_attachment_ids, replace_attachment_ids,
                replace_images, attachment_metadata, images, audios, videos,
            ):
                validate_note_content_integrity(db, note, require_question=True, require_answer=True)
            normalize_note_attachment_order(db, note.id)
            note.sync_base_time = datetime.now(timezone.utc)
            note.updated_at = datetime.now(timezone.utc)
        db.commit()
    except Exception:
        remove_files_quietly(new_file_paths)
        raise

    remove_files_quietly(paths_to_delete)
    db.refresh(note)
    note_out_dict = build_note_out(note, db).model_dump()
    if idem_key:
        record_idempotent_response(db, current_user.id, idem_key, "UPDATE_NOTE", str(note.id), note_out_dict)
        db.commit()

    return ok(data=note_out_dict, msg="笔记更新成功")


@router.delete("/{id}", response_model=dict)
def delete_note(
    id: uuid.UUID,
    request: Request,
    current_user: User = Depends(require_student_or_parent),
    db: Session = Depends(get_db)
):
    """Soft delete a note with optional idempotency caching."""
    idem_key = extract_idempotency_key(request)
    if idem_key:
        cached = get_cached_idempotent_response(db, current_user.id, idem_key)
        if cached is not None:
            return ok(data=cached, msg="笔记删除成功")

    note = _get_active_note_or_404(db, id)
    assert_note_access(db, note.student_id, current_user, "无权删除其他学生的笔记")

    note.is_deleted = True
    note.updated_at = datetime.now(timezone.utc)
    if idem_key:
        record_idempotent_response(db, current_user.id, idem_key, "DELETE_NOTE", str(note.id), {"deleted": True})
    db.commit()

    return ok(msg="笔记删除成功")
