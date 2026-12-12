import json
import uuid
from datetime import datetime, timedelta, timezone
from typing import Optional

from fastapi import Request
from fastapi.encoders import jsonable_encoder
from sqlalchemy.orm import Session

from app.models.sync import SyncIdempotencyRecord

IDEMPOTENCY_TTL_DAYS = 7


def _ensure_utc(dt: datetime) -> datetime:
    return dt.replace(tzinfo=timezone.utc) if dt.tzinfo is None else dt


def extract_idempotency_key(request: Optional[Request], explicit_key: Optional[str] = None) -> Optional[str]:
    """Resolve client idempotency key from explicit payload/form value or X-Idempotency-Key header."""
    candidate = explicit_key.strip() if explicit_key else None
    if not candidate and request is not None:
        header_val = request.headers.get("X-Idempotency-Key") or request.headers.get("x-idempotency-key")
        if header_val:
            candidate = header_val.strip()
    if not candidate:
        return None
    return candidate[:128]


def get_cached_idempotent_response(
    db: Session,
    user_id: uuid.UUID,
    request_key: Optional[str],
) -> Optional[dict]:
    """Return cached serialized NoteOut dict when the same (user_id, request_key) already succeeded."""
    if not request_key:
        return None
    row = (
        db.query(SyncIdempotencyRecord)
        .filter(
            SyncIdempotencyRecord.user_id == user_id,
            SyncIdempotencyRecord.request_key == request_key,
        )
        .first()
    )
    if not row:
        return None
    if _ensure_utc(row.expires_at) <= datetime.now(timezone.utc):
        db.delete(row)
        db.flush()
        return None
    try:
        return json.loads(row.response_json)
    except Exception:
        return None


def record_idempotent_response(
    db: Session,
    user_id: uuid.UUID,
    request_key: Optional[str],
    operation_type: str,
    target_id: Optional[str],
    response_payload: object,
) -> None:
    """Persist response JSON under (user_id, request_key) in the active transaction."""
    if not request_key:
        return
    existing = (
        db.query(SyncIdempotencyRecord)
        .filter(
            SyncIdempotencyRecord.user_id == user_id,
            SyncIdempotencyRecord.request_key == request_key,
        )
        .first()
    )
    encoded = json.dumps(jsonable_encoder(response_payload), ensure_ascii=False)
    expires = datetime.now(timezone.utc) + timedelta(days=IDEMPOTENCY_TTL_DAYS)
    if existing is None:
        db.add(
            SyncIdempotencyRecord(
                user_id=user_id,
                request_key=request_key,
                operation_type=operation_type,
                target_id=target_id,
                response_json=encoded,
                expires_at=expires,
            )
        )
    else:
        existing.operation_type = operation_type
        existing.target_id = target_id
        existing.response_json = encoded
        existing.expires_at = expires


def cleanup_expired_idempotency_records(db: Session) -> int:
    """Remove expired idempotency records."""
    now = datetime.now(timezone.utc)
    deleted = (
        db.query(SyncIdempotencyRecord)
        .filter(SyncIdempotencyRecord.expires_at < now)
        .delete(synchronize_session=False)
    )
    if deleted:
        db.commit()
    return int(deleted)

