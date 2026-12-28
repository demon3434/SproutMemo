package com.sproutmemo.android.data.sync

import com.sproutmemo.android.data.remote.model.NoteDto

data class OutboxProgressSnapshot(
    val taskId: String,
    val status: OutboxTaskStatus,
    val uploadedBytes: Long,
    val totalBytes: Long,
    val elapsedMs: Long,
    val allowManualHandoff: Boolean
) {
    val progressFraction: Float
        get() = when {
            status == OutboxTaskStatus.COMMITTING -> 0.95f
            totalBytes > 0L -> (uploadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

sealed class GraceEnqueueResult {
    data class SyncedImmediately(
        val serverNote: NoteDto? = null,
        val deletedNoteId: String? = null
    ) : GraceEnqueueResult()

    data class HandedOffToBackground(val taskId: String) : GraceEnqueueResult()
    data class WaitingWifi(val taskId: String) : GraceEnqueueResult()
    data class Conflict(val taskId: String, val message: String) : GraceEnqueueResult()
    data class PermanentError(val taskId: String, val message: String) : GraceEnqueueResult()
}

data class OptimisticNoteOverlay(
    val difficultyStars: Int? = null,
    val masteryLevel: String? = null,
    val excludeFromReview: Boolean? = null,
    val hasPendingSync: Boolean = true
)

data class CellularPendingInfo(
    val videoCount: Int = 0,
    val videoTotalBytes: Long = 0L,
    val nonVideoCount: Int = 0
) {
    val hasPendingVideos: Boolean get() = videoCount > 0
}

