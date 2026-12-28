from typing import Optional
from fastapi import APIRouter, Depends, File, Form, UploadFile
from sqlalchemy.orm import Session

from app.core.deps import require_student_or_parent
from app.core.response import ok
from app.db.session import get_db
from app.models.user import User
from app.schemas.media import (
    ChunkCompleteRequest,
    ChunkInitRequest,
    ChunkUploadResponse,
    MediaCheckRequest,
)
from app.services.chunked_media_service import (
    complete_chunked_upload,
    init_chunked_upload,
    save_chunk_part,
)
from app.services.staged_media_service import (
    check_or_dedup_staged_media,
    upload_single_staged_media,
)

router = APIRouter(prefix="/media", tags=["Media Staging"])


@router.post("/check", response_model=dict)
def media_check(
    payload: MediaCheckRequest,
    current_user: User = Depends(require_student_or_parent),
    db: Session = Depends(get_db),
):
    """Check if media can be deduplicated/resumed within the target student scope."""
    res = check_or_dedup_staged_media(db, current_user, payload)
    return ok(data=res.model_dump())


@router.post("/upload", response_model=dict)
def media_upload(
    file: UploadFile = File(...),
    client_media_id: str = Form(..., min_length=1, max_length=64),
    file_type: str = Form(...),
    sha256: Optional[str] = Form(None),
    student_id: Optional[str] = Form(None),
    current_user: User = Depends(require_student_or_parent),
    db: Session = Depends(get_db),
):
    """Stream a single media file (<= 2MB recommended) to staged storage."""
    res = upload_single_staged_media(
        db=db,
        current_user=current_user,
        file=file,
        client_media_id=client_media_id,
        file_type=file_type,
        sha256=sha256,
        student_id=student_id,
    )
    return ok(data=res.model_dump())


@router.post("/chunks/init", response_model=dict)
def media_chunks_init(
    payload: ChunkInitRequest,
    current_user: User = Depends(require_student_or_parent),
    db: Session = Depends(get_db),
):
    """Initialize or resume a 2MB-chunked upload session."""
    res = init_chunked_upload(db, current_user, payload)
    return ok(data=res.model_dump())


@router.put("/chunks/{upload_id}/{chunk_index}", response_model=dict)
def media_chunk_put(
    upload_id: str,
    chunk_index: int,
    file: UploadFile = File(...),
    current_user: User = Depends(require_student_or_parent),
    db: Session = Depends(get_db),
):
    """Upload one 2MB chunk part atomically."""
    received = save_chunk_part(db, current_user, upload_id, chunk_index, file)
    res = ChunkUploadResponse(upload_id=upload_id, chunk_index=chunk_index, received_chunks=received)
    return ok(data=res.model_dump())


@router.post("/chunks/{upload_id}/complete", response_model=dict)
def media_chunks_complete(
    upload_id: str,
    payload: Optional[ChunkCompleteRequest] = None,
    current_user: User = Depends(require_student_or_parent),
    db: Session = Depends(get_db),
):
    """Merge uploaded chunks, verify SHA-256, and finalize staged media."""
    res = complete_chunked_upload(
        db=db,
        current_user=current_user,
        upload_id=upload_id,
        expected_sha256=payload.sha256 if payload else None,
    )
    return ok(data=res.model_dump())
