import uuid
from fastapi import APIRouter, Depends, Request
from sqlalchemy.orm import Session

from app.core.deps import require_student_or_parent
from app.core.response import ok
from app.db.session import get_db
from app.models.user import User
from app.schemas.media import (
    NoteCommitCreateRequest,
    NoteCommitUpdateRequest,
    RotateAttachmentRequest,
)
from app.services.idempotency_service import extract_idempotency_key
from app.services.notes_commit_service import (
    commit_create_note,
    commit_rotate_attachment,
    commit_update_note,
)

router = APIRouter(prefix="/notes", tags=["Notes Commit"])


@router.post("/commit", response_model=dict)
def commit_note_create(
    request: Request,
    payload: NoteCommitCreateRequest,
    current_user: User = Depends(require_student_or_parent),
    db: Session = Depends(get_db),
):
    """Atomically create a note referencing staged_media_id attachments with idempotency."""
    idem_key = extract_idempotency_key(request, payload.client_request_id)
    data = commit_create_note(db, current_user, payload, idem_key)
    return ok(data=data, msg="笔记创建成功")


@router.put("/{id}/commit", response_model=dict)
def commit_note_update(
    id: uuid.UUID,
    request: Request,
    payload: NoteCommitUpdateRequest,
    current_user: User = Depends(require_student_or_parent),
    db: Session = Depends(get_db),
):
    """Atomically update a note referencing staged_media_id attachments with optimistic lock and idempotency."""
    idem_key = extract_idempotency_key(request, payload.client_request_id)
    data = commit_update_note(db, id, current_user, payload, idem_key)
    return ok(data=data, msg="笔记更新成功")


@router.post("/{id}/attachments/{attachment_id}/rotate", response_model=dict)
def rotate_note_attachment(
    id: uuid.UUID,
    attachment_id: uuid.UUID,
    request: Request,
    payload: RotateAttachmentRequest,
    current_user: User = Depends(require_student_or_parent),
    db: Session = Depends(get_db),
):
    """Persistently rotate an IMAGE attachment by a multiple of 90 degrees with optional idempotency."""
    idem_key = extract_idempotency_key(request, payload.client_request_id)
    data = commit_rotate_attachment(db, id, attachment_id, current_user, payload.angle, idem_key)
    return ok(data=data, msg="图片旋转成功")
