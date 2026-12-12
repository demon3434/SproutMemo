from pydantic import BaseModel, Field, field_validator
from typing import List, Optional


class MediaCheckRequest(BaseModel):
    client_media_id: str = Field(..., min_length=1, max_length=64)
    sha256: str = Field(..., min_length=16, max_length=64)
    file_size: int = Field(..., ge=0)
    file_type: str = Field(..., description="IMAGE, AUDIO, VIDEO")
    original_name: str = Field("file", max_length=255)
    student_id: Optional[str] = None

    @field_validator("file_type")
    @classmethod
    def validate_file_type(cls, v: str) -> str:
        upper = v.strip().upper()
        if upper not in ("IMAGE", "AUDIO", "VIDEO"):
            raise ValueError("file_type 必须是 IMAGE, AUDIO 或 VIDEO")
        return upper


class MediaCheckResponse(BaseModel):
    hit: bool
    staged_media_id: Optional[str] = None
    status: Optional[str] = None
    storage_path: Optional[str] = None
    thumbnail_path: Optional[str] = None
    file_size: int = 0


class ChunkInitRequest(BaseModel):
    client_media_id: str = Field(..., min_length=1, max_length=64)
    sha256: str = Field(..., min_length=16, max_length=64)
    file_size: int = Field(..., ge=0)
    file_type: str
    original_name: str = Field("file", max_length=255)
    total_chunks: int = Field(..., ge=1, le=2048)
    student_id: Optional[str] = None

    @field_validator("file_type")
    @classmethod
    def validate_file_type(cls, v: str) -> str:
        upper = v.strip().upper()
        if upper not in ("IMAGE", "AUDIO", "VIDEO"):
            raise ValueError("file_type 必须是 IMAGE, AUDIO 或 VIDEO")
        return upper


class ChunkInitResponse(BaseModel):
    upload_id: str
    staged_media_id: str
    already_staged: bool = False
    received_chunks: List[int] = []


class ChunkUploadResponse(BaseModel):
    upload_id: str
    chunk_index: int
    received_chunks: List[int]


class ChunkCompleteRequest(BaseModel):
    sha256: Optional[str] = None


class StagedMediaOut(BaseModel):
    staged_media_id: str
    client_media_id: str
    sha256: str
    file_type: str
    file_size: int
    storage_path: str
    thumbnail_path: Optional[str] = None
    status: str


class StagedAttachmentItem(BaseModel):
    staged_media_id: str
    title: Optional[str] = None
    role_id: Optional[int] = None
    sort_order: Optional[int] = None


class ReplaceStagedAttachmentItem(BaseModel):
    attachment_id: str
    staged_media_id: str


class AttachmentMetaUpdateItem(BaseModel):
    id: str
    title: Optional[str] = None
    sort_order: Optional[int] = None
    role_id: Optional[int] = None
    rotation: int = 0


class NoteCommitCreateRequest(BaseModel):
    client_request_id: str = Field(..., min_length=1, max_length=128)
    semester_id: str
    subject_id: str
    question_source_id: Optional[str] = None
    source_paper_name: Optional[str] = Field(None, max_length=150)
    paper_category: Optional[str] = None
    unit_code: int = 999
    page_number: Optional[str] = Field(None, max_length=50)
    auxiliary_text: Optional[str] = None
    answer_text: Optional[str] = None
    difficulty_stars: float = Field(1.0, ge=1.0, le=5.0)
    mastery_level: str
    exclude_from_review: bool = False
    student_id: Optional[str] = None
    staged_attachments: List[StagedAttachmentItem] = []

    @field_validator("mastery_level")
    @classmethod
    def validate_mastery(cls, v: str) -> str:
        upper = v.strip().upper()
        if upper not in ("CLUELESS", "PARTIAL", "MASTERED"):
            raise ValueError("mastery_level 必须是 CLUELESS, PARTIAL 或 MASTERED")
        return upper


class NoteCommitUpdateRequest(BaseModel):
    client_request_id: str = Field(..., min_length=1, max_length=128)
    sync_base_time: str
    force: bool = False
    semester_id: Optional[str] = None
    subject_id: Optional[str] = None
    question_source_id: Optional[str] = None
    source_paper_name: Optional[str] = None
    paper_category: Optional[str] = None
    unit_code: Optional[int] = None
    page_number: Optional[str] = None
    auxiliary_text: Optional[str] = None
    answer_text: Optional[str] = None
    difficulty_stars: Optional[float] = Field(None, ge=1.0, le=5.0)
    mastery_level: Optional[str] = None
    exclude_from_review: Optional[bool] = None
    delete_attachment_ids: List[str] = []
    attachment_metadata: List[AttachmentMetaUpdateItem] = []
    staged_attachments: List[StagedAttachmentItem] = []
    replace_staged_attachments: List[ReplaceStagedAttachmentItem] = []

    @field_validator("mastery_level")
    @classmethod
    def validate_mastery(cls, v: Optional[str]) -> Optional[str]:
        if v is None:
            return None
        upper = v.strip().upper()
        if upper not in ("CLUELESS", "PARTIAL", "MASTERED"):
            raise ValueError("mastery_level 必须是 CLUELESS, PARTIAL 或 MASTERED")
        return upper


class RotateAttachmentRequest(BaseModel):
    angle: int
    client_request_id: Optional[str] = Field(None, max_length=128)

