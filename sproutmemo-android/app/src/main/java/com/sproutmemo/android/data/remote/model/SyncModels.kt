package com.sproutmemo.android.data.remote.model

data class MediaCheckRequestDto(
    val client_media_id: String,
    val sha256: String,
    val file_size: Long,
    val file_type: String,
    val original_name: String = "file",
    val student_id: String? = null
)

data class MediaCheckResponseDto(
    val hit: Boolean = false,
    val staged_media_id: String? = null,
    val status: String? = null,
    val storage_path: String? = null,
    val thumbnail_path: String? = null,
    val file_size: Long = 0L
)

data class ChunkInitRequestDto(
    val client_media_id: String,
    val sha256: String,
    val file_size: Long,
    val file_type: String,
    val original_name: String = "file",
    val total_chunks: Int,
    val student_id: String? = null
)

data class ChunkInitResponseDto(
    val upload_id: String,
    val staged_media_id: String,
    val already_staged: Boolean = false,
    val received_chunks: List<Int> = emptyList()
)

data class ChunkUploadResponseDto(
    val upload_id: String,
    val chunk_index: Int,
    val received_chunks: List<Int> = emptyList()
)

data class ChunkCompleteRequestDto(
    val sha256: String? = null
)

data class StagedMediaOutDto(
    val staged_media_id: String,
    val client_media_id: String,
    val sha256: String,
    val file_type: String,
    val file_size: Long,
    val storage_path: String,
    val thumbnail_path: String? = null,
    val status: String
)

data class StagedAttachmentItemDto(
    val staged_media_id: String,
    val title: String? = null,
    val role_id: Int? = null,
    val sort_order: Int? = null
)

data class ReplaceStagedAttachmentItemDto(
    val attachment_id: String,
    val staged_media_id: String
)

data class AttachmentMetaUpdateItemDto(
    val id: String,
    val title: String? = null,
    val sort_order: Int? = null,
    val role_id: Int? = null,
    val rotation: Int = 0
)

data class NoteCommitCreateRequestDto(
    val client_request_id: String,
    val semester_id: String,
    val subject_id: String,
    val question_source_id: String? = null,
    val source_paper_name: String? = null,
    val paper_category: String? = null,
    val unit_code: Int = 999,
    val page_number: String? = null,
    val auxiliary_text: String? = null,
    val answer_text: String? = null,
    val difficulty_stars: Float = 1f,
    val mastery_level: String,
    val exclude_from_review: Boolean = false,
    val student_id: String? = null,
    val staged_attachments: List<StagedAttachmentItemDto> = emptyList()
)

data class NoteCommitUpdateRequestDto(
    val client_request_id: String,
    val sync_base_time: String,
    val force: Boolean = false,
    val semester_id: String? = null,
    val subject_id: String? = null,
    val question_source_id: String? = null,
    val source_paper_name: String? = null,
    val paper_category: String? = null,
    val unit_code: Int? = null,
    val page_number: String? = null,
    val auxiliary_text: String? = null,
    val answer_text: String? = null,
    val difficulty_stars: Float? = null,
    val mastery_level: String? = null,
    val exclude_from_review: Boolean? = null,
    val delete_attachment_ids: List<String> = emptyList(),
    val attachment_metadata: List<AttachmentMetaUpdateItemDto> = emptyList(),
    val staged_attachments: List<StagedAttachmentItemDto> = emptyList(),
    val replace_staged_attachments: List<ReplaceStagedAttachmentItemDto> = emptyList()
)

data class RotateAttachmentRequestDto(
    val angle: Int,
    val client_request_id: String? = null
)
