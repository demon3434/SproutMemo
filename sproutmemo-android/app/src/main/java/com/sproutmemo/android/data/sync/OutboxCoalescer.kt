package com.sproutmemo.android.data.sync

import java.util.UUID

data class EnqueuePlan(
    val nextTasks: List<OutboxTask>,
    val removedTaskIds: List<String> = emptyList(),
    val effectiveTaskId: String? = null
)

/**
 * Outbox 纯逻辑合并与因果保序器：
 * - 同 `noteId` 按 FIFO 严格保序（前序成功再执行后序）；
 * - 连续 `PATCH_NOTE_FIELDS` 合并并轮转 `clientRequestId`；
 * - 同附件 `ROTATE_ATTACHMENT` 角度模 360° 累加，归零自动消去；
 * - `DELETE_NOTE` 命中未同步本地 `CREATE_NOTE` 时直接坍缩消除，命中服务端笔记时取消前序未执行修改。
 */
object OutboxCoalescer {

    fun enqueue(existing: List<OutboxTask>, incoming: OutboxTask): EnqueuePlan {
        val now = System.currentTimeMillis()
        // Re-editing an existing task in-place keeps queue order intact and resets error state
        val sameTaskIndex = existing.indexOfFirst { it.taskId == incoming.taskId }
        if (sameTaskIndex >= 0 && !existing[sameTaskIndex].status.isInFlight) {
            val next = existing.toMutableList()
            next[sameTaskIndex] = incoming.copy(
                clientRequestId = UUID.randomUUID().toString(),
                status = OutboxTaskStatus.PENDING,
                attemptCount = 0,
                nextRetryAtMs = 0L,
                lastError = null,
                httpCode = null,
                updatedAt = now
            )
            return EnqueuePlan(nextTasks = next, effectiveTaskId = incoming.taskId)
        }

        return when (incoming.operationType) {
            OutboxOperationType.ROTATE_ATTACHMENT -> coalesceRotate(existing, incoming, now)
            OutboxOperationType.PATCH_NOTE_FIELDS -> coalescePatch(existing, incoming, now)
            OutboxOperationType.DELETE_NOTE -> coalesceDelete(existing, incoming, now)
            OutboxOperationType.CREATE_NOTE, OutboxOperationType.UPDATE_NOTE -> EnqueuePlan(
                nextTasks = existing + incoming.copy(updatedAt = now),
                effectiveTaskId = incoming.taskId
            )
        }
    }

    private fun coalesceRotate(
        existing: List<OutboxTask>,
        incoming: OutboxTask,
        now: Long
    ): EnqueuePlan {
        val inPayload = OutboxPayloadCodec.decodeRotate(incoming.payloadJson)
            ?: return EnqueuePlan(existing + incoming, effectiveTaskId = incoming.taskId)
        val delta = ((inPayload.angle % 360) + 360) % 360
        if (delta == 0) {
            return EnqueuePlan(nextTasks = existing, effectiveTaskId = null)
        }

        val matchIdx = existing.indexOfLast { task ->
            task.noteId == incoming.noteId &&
                task.operationType == OutboxOperationType.ROTATE_ATTACHMENT &&
                !task.status.isInFlight &&
                OutboxPayloadCodec.decodeRotate(task.payloadJson)?.attachmentId == inPayload.attachmentId
        }
        if (matchIdx < 0) {
            return EnqueuePlan(
                nextTasks = existing + incoming.copy(
                    payloadJson = OutboxPayloadCodec.encodeRotate(inPayload.copy(angle = delta)),
                    updatedAt = now
                ),
                effectiveTaskId = incoming.taskId
            )
        }

        val target = existing[matchIdx]
        val existingAngle = OutboxPayloadCodec.decodeRotate(target.payloadJson)?.angle ?: 0
        val combined = ((existingAngle + delta) % 360 + 360) % 360
        val next = existing.toMutableList()
        return if (combined == 0) {
            next.removeAt(matchIdx)
            EnqueuePlan(
                nextTasks = next,
                removedTaskIds = listOf(target.taskId),
                effectiveTaskId = null
            )
        } else {
            next[matchIdx] = target.copy(
                clientRequestId = UUID.randomUUID().toString(),
                status = OutboxTaskStatus.PENDING,
                attemptCount = 0,
                nextRetryAtMs = 0L,
                lastError = null,
                httpCode = null,
                updatedAt = now,
                payloadJson = OutboxPayloadCodec.encodeRotate(
                    RotateAttachmentOutboxPayload(attachmentId = inPayload.attachmentId, angle = combined)
                )
            )
            EnqueuePlan(nextTasks = next, effectiveTaskId = target.taskId)
        }
    }

    private fun coalescePatch(
        existing: List<OutboxTask>,
        incoming: OutboxTask,
        now: Long
    ): EnqueuePlan {
        val inPatch = OutboxPayloadCodec.decodePatch(incoming.payloadJson)
            ?: return EnqueuePlan(existing + incoming, effectiveTaskId = incoming.taskId)
        val matchIdx = existing.indexOfLast { task ->
            task.noteId == incoming.noteId &&
                task.operationType == OutboxOperationType.PATCH_NOTE_FIELDS &&
                !task.status.isInFlight
        }
        if (matchIdx < 0) {
            return EnqueuePlan(nextTasks = existing + incoming.copy(updatedAt = now), effectiveTaskId = incoming.taskId)
        }

        val target = existing[matchIdx]
        val oldPatch = OutboxPayloadCodec.decodePatch(target.payloadJson) ?: PatchNoteFieldsOutboxPayload()
        val merged = PatchNoteFieldsOutboxPayload(
            difficultyStars = inPatch.difficultyStars ?: oldPatch.difficultyStars,
            masteryLevel = inPatch.masteryLevel ?: oldPatch.masteryLevel,
            excludeFromReview = inPatch.excludeFromReview ?: oldPatch.excludeFromReview
        )
        val next = existing.toMutableList()
        next[matchIdx] = target.copy(
            clientRequestId = UUID.randomUUID().toString(),
            status = OutboxTaskStatus.PENDING,
            attemptCount = 0,
            nextRetryAtMs = 0L,
            lastError = null,
            httpCode = null,
            syncBaseTime = target.syncBaseTime ?: incoming.syncBaseTime,
            forceOverwrite = target.forceOverwrite || incoming.forceOverwrite,
            updatedAt = now,
            payloadJson = OutboxPayloadCodec.encodePatch(merged)
        )
        return EnqueuePlan(nextTasks = next, effectiveTaskId = target.taskId)
    }

    private fun coalesceDelete(
        existing: List<OutboxTask>,
        incoming: OutboxTask,
        now: Long
    ): EnqueuePlan {
        val sameNoteTasks = existing.filter { it.noteId == incoming.noteId }
        val hasInFlightForNote = sameNoteTasks.any { it.status.isInFlight }
        val pendingLocalCreate = sameNoteTasks.any {
            it.operationType == OutboxOperationType.CREATE_NOTE && !it.status.isInFlight
        }

        if (pendingLocalCreate && !hasInFlightForNote) {
            val removedIds = sameNoteTasks.map { it.taskId }
            val remaining = existing.filterNot { it.noteId == incoming.noteId }
            return EnqueuePlan(
                nextTasks = remaining,
                removedTaskIds = removedIds,
                effectiveTaskId = null
            )
        }

        val removableIds = sameNoteTasks
            .filter { !it.status.isInFlight && it.operationType != OutboxOperationType.DELETE_NOTE }
            .map { it.taskId }
            .toSet()

        val kept = existing.filterNot { it.taskId in removableIds }
        val alreadyQueuedDelete = kept.any { it.noteId == incoming.noteId && it.operationType == OutboxOperationType.DELETE_NOTE }
        return if (alreadyQueuedDelete) {
            EnqueuePlan(
                nextTasks = kept,
                removedTaskIds = removableIds.toList(),
                effectiveTaskId = kept.first { it.noteId == incoming.noteId && it.operationType == OutboxOperationType.DELETE_NOTE }.taskId
            )
        } else {
            EnqueuePlan(
                nextTasks = kept + incoming.copy(updatedAt = now),
                removedTaskIds = removableIds.toList(),
                effectiveTaskId = incoming.taskId
            )
        }
    }

    /**
     * 前序同笔记写操作成功后，将下游排队的 `UPDATE_NOTE`/`PATCH_NOTE_FIELDS` 基准时间戳自动推进至最新服务端时间戳。
     */
    fun advanceDownstreamSyncBaseTime(
        tasks: List<OutboxTask>,
        noteId: String,
        newSyncBaseTime: String?
    ): List<OutboxTask> {
        val cleanTime = newSyncBaseTime?.trim()?.takeIf { it.isNotEmpty() } ?: return tasks
        return tasks.map { task ->
            if (task.noteId == noteId &&
                (task.operationType == OutboxOperationType.UPDATE_NOTE ||
                    task.operationType == OutboxOperationType.PATCH_NOTE_FIELDS)
            ) {
                task.copy(syncBaseTime = cleanTime)
            } else {
                task
            }
        }
    }

    /**
     * 查找当前可执行的队首任务：遵循全局 FIFO + 同 `noteId` 不并发（仅同 `noteId` 首位可执行）；
     * `blockCreateUpdateVideo` 为 true 时跳过携带未上传视频的任务，不阻塞其它纯文字/图片/快捷操作任务。
     */
    fun pickNextRunnableTask(
        tasks: List<OutboxTask>,
        nowMs: Long = System.currentTimeMillis(),
        skipVideoTasks: Boolean = false
    ): OutboxTask? {
        val blockedNoteIds = mutableSetOf<String>()
        for (task in tasks) {
            val isHeadForNote = blockedNoteIds.add(task.noteId)
            if (!isHeadForNote) continue

            if (task.status == OutboxTaskStatus.FAILED_CONFLICT || task.status == OutboxTaskStatus.FAILED_PERMANENT) {
                // Attention errors block downstream mutations on the same noteId, while allowing other notes to proceed
                continue
            }
            if (task.status == OutboxTaskStatus.UPLOADING || task.status == OutboxTaskStatus.COMMITTING) {
                continue
            }
            if (task.status == OutboxTaskStatus.WAITING_WIFI && skipVideoTasks && task.hasPendingVideoUpload) {
                continue
            }
            if (skipVideoTasks && task.hasPendingVideoUpload) {
                continue
            }
            if (task.status == OutboxTaskStatus.FAILED_RETRYABLE && task.nextRetryAtMs > nowMs) {
                continue
            }
            return task
        }
        return null
    }
}

