package com.sproutmemo.android.data.sync

import com.google.gson.Gson
import com.sproutmemo.android.data.remote.model.NoteDto
import java.security.MessageDigest
import java.util.UUID

enum class OutboxOperationType {
    CREATE_NOTE,
    UPDATE_NOTE,
    PATCH_NOTE_FIELDS,
    DELETE_NOTE,
    ROTATE_ATTACHMENT
}

enum class OutboxTaskStatus {
    PENDING,
    WAITING_WIFI,
    UPLOADING,
    COMMITTING,
    FAILED_RETRYABLE,
    FAILED_CONFLICT,
    FAILED_PERMANENT;

    val isInFlight: Boolean
        get() = this == UPLOADING || this == COMMITTING

    val isAttention: Boolean
        get() = this == FAILED_CONFLICT || this == FAILED_PERMANENT

    val isWaiting: Boolean
        get() = this == WAITING_WIFI || this == FAILED_RETRYABLE
}

enum class MediaStageState {
    PENDING,
    TRANSCODING,
    UPLOADING,
    STAGED
}

object OutboxMediaIdPolicy {
    const val MAX_CLIENT_MEDIA_ID_LENGTH = 64
    const val MAX_ORIGINAL_NAME_LENGTH = 255

    fun newClientMediaId(): String = UUID.randomUUID().toString()

    fun normalizeClientMediaId(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return newClientMediaId()
        if (trimmed.length <= MAX_CLIENT_MEDIA_ID_LENGTH) return trimmed
        val digest = MessageDigest.getInstance("SHA-256").digest(trimmed.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun normalizeOriginalName(raw: String, fallback: String = "file"): String {
        val trimmed = raw.trim().ifBlank { fallback }
        if (trimmed.length <= MAX_ORIGINAL_NAME_LENGTH) return trimmed
        val dotIdx = trimmed.lastIndexOf('.')
        if (dotIdx > 0 && dotIdx < trimmed.length - 1 && (trimmed.length - dotIdx) <= 16) {
            val ext = trimmed.substring(dotIdx)
            val stemLen = (MAX_ORIGINAL_NAME_LENGTH - ext.length).coerceAtLeast(1)
            return trimmed.substring(0, stemLen) + ext
        }
        return trimmed.take(MAX_ORIGINAL_NAME_LENGTH)
    }

    fun resolveReEditLocalKey(clientMediaId: String): String {
        return clientMediaId.trim()
            .takeIf { it.isNotEmpty() && it.length <= MAX_CLIENT_MEDIA_ID_LENGTH }
            ?: newClientMediaId()
    }
}

data class OutboxMediaItem(
    val clientMediaId: String,
    val localPath: String,
    val originalName: String,
    val fileType: String, // IMAGE, AUDIO, VIDEO
    val fileSize: Long = 0L,
    val sha256: String? = null,
    val title: String? = null,
    val roleId: Int? = null,
    val sortOrder: Int = 0,
    val replaceAttachmentId: String? = null,
    val needsTranscode: Boolean = false,
    val targetVideoQuality: String? = null,
    val stagedMediaId: String? = null,
    val uploadId: String? = null,
    val uploadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val stageState: MediaStageState = MediaStageState.PENDING
)

data class CreateNoteOutboxPayload(
    val semesterId: String = "",
    val semesterName: String = "",
    val stageId: String = "",
    val subjectId: String = "",
    val subjectName: String = "",
    val sourceType: String = "BOOK",
    val questionSourceId: String? = null,
    val questionSourceName: String = "",
    val paperCategory: String? = null,
    val sourcePaperName: String? = null,
    val unitCode: Int = 999,
    val unitName: String = "",
    val pageNumber: String? = null,
    val auxiliaryText: String? = null,
    val answerText: String? = null,
    val difficultyStars: Float = 3f,
    val masteryLevel: String = "CLUELESS",
    val excludeFromReview: Boolean = false
)

data class ExistingAttachmentMetaPayload(
    val id: String = "",
    val title: String? = null,
    val sortOrder: Int? = null,
    val roleId: Int? = null,
    val rotation: Int = 0,
    val remoteUrl: String? = null,
    val fileType: String? = null
)

data class UpdateNoteOutboxPayload(
    val semesterId: String? = null,
    val semesterName: String = "",
    val stageId: String = "",
    val subjectId: String? = null,
    val subjectName: String = "",
    val sourceType: String = "BOOK",
    val questionSourceId: String? = null,
    val questionSourceName: String = "",
    val sourcePaperName: String? = null,
    val paperCategory: String? = null,
    val unitCode: Int? = null,
    val unitName: String = "",
    val pageNumber: String? = null,
    val auxiliaryText: String? = null,
    val answerText: String? = null,
    val clearAuxiliaryText: Boolean = false,
    val clearAnswerText: Boolean = false,
    val difficultyStars: Float? = null,
    val masteryLevel: String? = null,
    val excludeFromReview: Boolean? = null,
    val deleteAttachmentIds: List<String> = emptyList(),
    val attachmentMetadata: List<ExistingAttachmentMetaPayload> = emptyList()
)

data class PatchNoteFieldsOutboxPayload(
    val difficultyStars: Float? = null,
    val masteryLevel: String? = null,
    val excludeFromReview: Boolean? = null
)

data class DeleteNoteOutboxPayload(
    val noteTitle: String = ""
)

data class RotateAttachmentOutboxPayload(
    val attachmentId: String = "",
    val angle: Int = 0
)

data class OutboxTask(
    val taskId: String = "",
    val clientRequestId: String = "",
    val serverId: String = "",
    val userId: String = "",
    val targetStudentId: String = "",
    val operationType: OutboxOperationType = OutboxOperationType.CREATE_NOTE,
    val noteId: String = "",
    val status: OutboxTaskStatus = OutboxTaskStatus.PENDING,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val attemptCount: Int = 0,
    val nextRetryAtMs: Long = 0L,
    val lastError: String? = null,
    val httpCode: Int? = null,
    val syncBaseTime: String? = null,
    val forceOverwrite: Boolean = false,
    val payloadJson: String = "{}",
    val mediaItems: List<OutboxMediaItem> = emptyList(),
    val uploadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val displayTitle: String = ""
) {
    val hasPendingVideoUpload: Boolean
        get() = mediaItems.any {
            it.fileType.equals("VIDEO", ignoreCase = true) &&
                (it.stageState != MediaStageState.STAGED || it.stagedMediaId.isNullOrBlank())
        }

    val totalPendingVideoBytes: Long
        get() = mediaItems
            .filter {
                it.fileType.equals("VIDEO", ignoreCase = true) &&
                    (it.stageState != MediaStageState.STAGED || it.stagedMediaId.isNullOrBlank())
            }
            .sumOf { if (it.totalBytes > 0L) it.totalBytes else it.fileSize }

    val progressFraction: Float
        get() = when {
            status == OutboxTaskStatus.COMMITTING -> 0.95f
            totalBytes > 0L -> (uploadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

data class OutboxQueueFile(
    val version: Int = 1,
    val tasks: List<OutboxTask> = emptyList()
)

enum class CloudSyncStage {
    IDLE,
    SYNCING,
    WAITING,
    ATTENTION
}

data class CloudSyncUiState(
    val stage: CloudSyncStage = CloudSyncStage.IDLE,
    val totalCount: Int = 0,
    val syncingCount: Int = 0,
    val waitingCount: Int = 0,
    val waitingWifiCount: Int = 0,
    val attentionCount: Int = 0,
    val aggregateProgress: Float = 0f,
    val hasWaitingVideo: Boolean = false,
    val waitingVideoBytes: Long = 0L
)

data class SyncCompletionEvent(
    val taskId: String,
    val operationType: OutboxOperationType,
    val noteId: String,
    val serverNote: NoteDto? = null,
    val deletedNoteId: String? = null
)

object OutboxPayloadCodec {
    private val gson = Gson()

    fun encodeCreate(p: CreateNoteOutboxPayload): String = gson.toJson(p)
    fun decodeCreate(json: String): CreateNoteOutboxPayload? =
        runCatching { gson.fromJson(json, CreateNoteOutboxPayload::class.java) }.getOrNull()

    fun encodeUpdate(p: UpdateNoteOutboxPayload): String = gson.toJson(p)
    fun decodeUpdate(json: String): UpdateNoteOutboxPayload? =
        runCatching { gson.fromJson(json, UpdateNoteOutboxPayload::class.java) }.getOrNull()

    fun encodePatch(p: PatchNoteFieldsOutboxPayload): String = gson.toJson(p)
    fun decodePatch(json: String): PatchNoteFieldsOutboxPayload? =
        runCatching { gson.fromJson(json, PatchNoteFieldsOutboxPayload::class.java) }.getOrNull()

    fun encodeDelete(p: DeleteNoteOutboxPayload): String = gson.toJson(p)
    fun decodeDelete(json: String): DeleteNoteOutboxPayload? =
        runCatching { gson.fromJson(json, DeleteNoteOutboxPayload::class.java) }.getOrNull()

    fun encodeRotate(p: RotateAttachmentOutboxPayload): String = gson.toJson(p)
    fun decodeRotate(json: String): RotateAttachmentOutboxPayload? =
        runCatching { gson.fromJson(json, RotateAttachmentOutboxPayload::class.java) }.getOrNull()
}
