import json
import logging
import os
import uuid
from typing import Callable, List, Optional
from fastapi import Request, UploadFile
from sqlalchemy.orm import Session

from app.core.config import settings
from app.core.exceptions import AppException, ForbiddenException
from app.models.note import Attachment, AttachmentRole, Note
from app.models.user import ParentStudentRelation, User

logger = logging.getLogger(__name__)


def list_active_attachment_roles(db: Session) -> list[AttachmentRole]:
    """Return all active attachment roles ordered by sort_order and id."""
    return (
        db.query(AttachmentRole)
        .filter(AttachmentRole.is_active == True)
        .order_by(AttachmentRole.sort_order.asc(), AttachmentRole.id.asc())
        .all()
    )


def get_default_attachment_role(db: Session) -> AttachmentRole:
    """Resolve the active default role from the database without hardcoding."""
    role = (
        db.query(AttachmentRole)
        .filter(AttachmentRole.is_active == True, AttachmentRole.is_default == True)
        .order_by(AttachmentRole.sort_order.asc(), AttachmentRole.id.asc())
        .first()
    )
    if not role:
        role = (
            db.query(AttachmentRole)
            .filter(AttachmentRole.is_active == True)
            .order_by(AttachmentRole.sort_order.asc(), AttachmentRole.id.asc())
            .first()
        )
    if not role:
        raise AppException(code=500, message="附件角色维度表未初始化，请联系管理员")
    return role


def resolve_attachment_role_id(db: Session, requested_role_id: Optional[int]) -> int:
    """Validate an explicit role_id against active roles or resolve the database default."""
    if requested_role_id is None:
        return get_default_attachment_role(db).id

    role = (
        db.query(AttachmentRole)
        .filter(AttachmentRole.id == requested_role_id, AttachmentRole.is_active == True)
        .first()
    )
    if not role:
        raise AppException(code=400, message="指定的附件角色无效或已停用")
    return role.id


def remove_files_quietly(paths: List[str]) -> None:
    """Remove physical upload files safely without raising if missing or locked."""
    for abs_path in paths:
        if abs_path and os.path.exists(abs_path):
            try:
                os.remove(abs_path)
            except Exception as exc:
                logger.warning(f"Failed to delete physical file {abs_path}: {exc}")


def _load_attachment_roles_map(db: Session, attachments: List[Attachment]) -> dict[int, AttachmentRole]:
    role_ids = {att.role_id for att in attachments if att.role_id is not None}
    if not role_ids:
        return {}
    roles = db.query(AttachmentRole).filter(AttachmentRole.id.in_(role_ids)).all()
    return {r.id: r for r in roles}


def is_note_content_touched(
    submitted_form_keys: set[str],
    delete_attachment_ids: List[str],
    replace_attachment_ids: List[str],
    replace_images: List[UploadFile],
    attachment_metadata: Optional[str],
    images: List[UploadFile],
    audios: List[UploadFile],
    videos: List[UploadFile],
) -> bool:
    """Return True when a PUT request modifies question/answer text or attachments."""
    if "auxiliary_text" in submitted_form_keys or "answer_text" in submitted_form_keys:
        return True
    if any(
        (
            delete_attachment_ids,
            replace_attachment_ids,
            replace_images,
            images,
            audios,
            videos,
        )
    ):
        return True
    if attachment_metadata:
        try:
            meta_list = json.loads(attachment_metadata)
            if isinstance(meta_list, list) and any(
                isinstance(item, dict) and item.get("role_id") is not None
                for item in meta_list
            ):
                return True
        except Exception:
            pass
    return False


def validate_note_content_integrity(
    db: Session,
    note: Note,
    require_question: bool = True,
    require_answer: bool = True,
) -> None:
    """Ensure note retains at least one question element and one answer element (text or media role)."""
    attachments = db.query(Attachment).filter(Attachment.note_id == note.id).all()
    roles_by_id = _load_attachment_roles_map(db, attachments)

    has_question_text = bool(note.auxiliary_text and note.auxiliary_text.strip())
    has_answer_text = bool(note.answer_text and note.answer_text.strip())
    has_question_att = any(
        (role := roles_by_id.get(att.role_id)) is not None and not role.is_spoiler
        for att in attachments
    )
    has_answer_att = any(
        (role := roles_by_id.get(att.role_id)) is not None and role.is_spoiler
        for att in attachments
    )

    if require_question and not (has_question_text or has_question_att):
        raise AppException(code=400, message="请至少保留一个题目内容（题目正文或题目附件）")
    if require_answer and not (has_answer_text or has_answer_att):
        raise AppException(code=400, message="请至少填写答案解析或上传一个答案附件")


def validate_note_attachment_roles(db: Session, note_id: uuid.UUID) -> None:
    """Backward-compatible wrapper validating note question/answer element integrity."""
    note = db.query(Note).filter(Note.id == note_id).first()
    if not note:
        return
    validate_note_content_integrity(db, note, require_question=True, require_answer=True)


def normalize_note_attachment_order(db: Session, note_id: uuid.UUID) -> None:
    """Stably reorder note attachments by role sort_order, role id, then existing order."""
    attachments = db.query(Attachment).filter(Attachment.note_id == note_id).all()
    if not attachments:
        return
    roles_by_id = _load_attachment_roles_map(db, attachments)

    def _sort_key(att: Attachment) -> tuple[int, int, int, float, str]:
        role = roles_by_id.get(att.role_id)
        r_order = role.sort_order if role is not None else 999999
        r_id = role.id if role is not None else 999999
        created_ts = att.created_at.timestamp() if att.created_at else 0.0
        return (r_order, r_id, att.sort_order, created_ts, str(att.id))

    for new_idx, att in enumerate(sorted(attachments, key=_sort_key)):
        att.sort_order = new_idx


def delete_note_attachments(
    db: Session,
    note_id: uuid.UUID,
    delete_attachment_ids: List[str],
) -> List[str]:
    """Delete specified note attachments from DB session and return disk paths to remove after commit."""
    paths_to_remove: List[str] = []
    for att_id_str in delete_attachment_ids:
        att_id = uuid.UUID(att_id_str)
        att = (
            db.query(Attachment)
            .filter(Attachment.id == att_id, Attachment.note_id == note_id)
            .first()
        )
        if not att:
            continue
        paths_to_remove.append(os.path.join(settings.UPLOAD_DIR, att.storage_path))
        if att.thumbnail_path:
            paths_to_remove.append(os.path.join(settings.UPLOAD_DIR, att.thumbnail_path))
        db.delete(att)
    return paths_to_remove


def apply_attachment_metadata(
    db: Session,
    note_id: uuid.UUID,
    attachment_metadata: Optional[str],
    rotate_fn: Optional[Callable[[Attachment, int], None]] = None,
    skip_rotation_ids: Optional[set[str]] = None,
) -> None:
    """Apply title, sort_order, role_id, and rotation updates from attachment_metadata JSON."""
    if not attachment_metadata:
        return

    try:
        meta_list = json.loads(attachment_metadata)
    except Exception as exc:
        logger.warning(f"Failed to parse attachment_metadata: {exc}")
        return

    if not isinstance(meta_list, list):
        return

    for item in meta_list:
        if not isinstance(item, dict):
            continue
        att_id_str = item.get("id")
        if not att_id_str:
            continue

        att_id = uuid.UUID(att_id_str)
        att = (
            db.query(Attachment)
            .filter(Attachment.id == att_id, Attachment.note_id == note_id)
            .first()
        )
        if not att:
            continue

        new_title = item.get("title")
        if new_title is not None:
            att.title = new_title

        new_order = item.get("sort_order")
        if new_order is not None:
            att.sort_order = new_order

        if "role_id" in item and item.get("role_id") is not None:
            att.role_id = resolve_attachment_role_id(db, int(item["role_id"]))

        rotation_deg = item.get("rotation")
        if (
            rotate_fn
            and rotation_deg is not None
            and int(rotation_deg) % 360 != 0
            and (not skip_rotation_ids or str(att.id) not in skip_rotation_ids)
        ):
            rotate_fn(att, int(rotation_deg))


async def get_submitted_form_keys(request: Request) -> set[str]:
    """Return submitted multipart/urlencoded field names so explicit empty clears are distinguishable."""
    form = await request.form()
    return set(form.keys())


def assert_note_access(
    db: Session,
    note_student_id: uuid.UUID,
    current_user: User,
    forbidden_message: str,
) -> None:
    """Verify student ownership or bound parent access for a note."""
    if current_user.role == "STUDENT":
        if note_student_id != current_user.id:
            raise ForbiddenException(forbidden_message)
    elif current_user.role == "PARENT":
        rel = db.query(ParentStudentRelation).filter(
            ParentStudentRelation.parent_id == current_user.id,
            ParentStudentRelation.student_id == note_student_id,
        ).first()
        if not rel:
            raise ForbiddenException("无权访问或修改未关联学生的笔记")
