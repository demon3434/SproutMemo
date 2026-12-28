package com.sproutmemo.android.data.sync

internal data class DerivedSyncOverlays(
    val pendingCreateTasks: List<OutboxTask>,
    val pendingDeletedNoteIds: Set<String>,
    val optimisticPatches: Map<String, OptimisticNoteOverlay>,
    val optimisticRotations: Map<String, Float>,
    val cloudState: CloudSyncUiState
)

internal fun deriveSyncOverlays(tasks: List<OutboxTask>): DerivedSyncOverlays {
    val pendingCreates = tasks.filter { it.operationType == OutboxOperationType.CREATE_NOTE }.reversed()
    val deleted = mutableSetOf<String>()
    val overlays = mutableMapOf<String, OptimisticNoteOverlay>()
    val rotations = mutableMapOf<String, Float>()

    tasks.forEach { task ->
        when (task.operationType) {
            OutboxOperationType.DELETE_NOTE -> deleted.add(task.noteId)
            OutboxOperationType.PATCH_NOTE_FIELDS -> {
                val p = OutboxPayloadCodec.decodePatch(task.payloadJson)
                val prev = overlays[task.noteId] ?: OptimisticNoteOverlay()
                overlays[task.noteId] = prev.copy(
                    difficultyStars = p?.difficultyStars?.toInt() ?: prev.difficultyStars,
                    masteryLevel = p?.masteryLevel ?: prev.masteryLevel,
                    excludeFromReview = p?.excludeFromReview ?: prev.excludeFromReview,
                    hasPendingSync = true
                )
            }
            OutboxOperationType.UPDATE_NOTE -> {
                val p = OutboxPayloadCodec.decodeUpdate(task.payloadJson)
                val prev = overlays[task.noteId] ?: OptimisticNoteOverlay()
                overlays[task.noteId] = prev.copy(
                    difficultyStars = p?.difficultyStars?.toInt() ?: prev.difficultyStars,
                    masteryLevel = p?.masteryLevel ?: prev.masteryLevel,
                    excludeFromReview = p?.excludeFromReview ?: prev.excludeFromReview,
                    hasPendingSync = true
                )
            }
            OutboxOperationType.ROTATE_ATTACHMENT -> {
                val r = OutboxPayloadCodec.decodeRotate(task.payloadJson)
                if (r != null && r.attachmentId.isNotBlank()) {
                    val prev = rotations[r.attachmentId] ?: 0f
                    rotations[r.attachmentId] = ((prev + r.angle) % 360f + 360f) % 360f
                }
                val prevOverlay = overlays[task.noteId] ?: OptimisticNoteOverlay()
                overlays[task.noteId] = prevOverlay.copy(hasPendingSync = true)
            }
            OutboxOperationType.CREATE_NOTE -> {}
        }
    }

    val attentionCount = tasks.count { it.status.isAttention }
    val syncingCount = tasks.count { it.status.isInFlight }
    val waitingWifiCount = tasks.count { it.status == OutboxTaskStatus.WAITING_WIFI }
    val waitingCount = tasks.count {
        it.status == OutboxTaskStatus.PENDING ||
            it.status == OutboxTaskStatus.WAITING_WIFI ||
            it.status == OutboxTaskStatus.FAILED_RETRYABLE
    }
    val stage = when {
        attentionCount > 0 -> CloudSyncStage.ATTENTION
        syncingCount > 0 -> CloudSyncStage.SYNCING
        tasks.isNotEmpty() -> CloudSyncStage.WAITING
        else -> CloudSyncStage.IDLE
    }
    val totalB = tasks.sumOf { it.totalBytes }
    val uploadedB = tasks.sumOf { it.uploadedBytes }
    val aggProgress = if (totalB > 0L) (uploadedB.toFloat() / totalB.toFloat()).coerceIn(0f, 1f) else 0f

    val cloudState = CloudSyncUiState(
        stage = stage,
        totalCount = tasks.size,
        syncingCount = syncingCount,
        waitingCount = waitingCount,
        waitingWifiCount = waitingWifiCount,
        attentionCount = attentionCount,
        aggregateProgress = aggProgress,
        hasWaitingVideo = tasks.any { it.status == OutboxTaskStatus.WAITING_WIFI && it.hasPendingVideoUpload },
        waitingVideoBytes = tasks.filter { it.status == OutboxTaskStatus.WAITING_WIFI }.sumOf { it.totalPendingVideoBytes }
    )

    return DerivedSyncOverlays(
        pendingCreateTasks = pendingCreates,
        pendingDeletedNoteIds = deleted,
        optimisticPatches = overlays,
        optimisticRotations = rotations,
        cloudState = cloudState
    )
}

