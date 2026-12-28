package com.sproutmemo.android.data.sync

/**
 * Mode 2 自适应前台等待窗口与降级后台策略：
 * 仅控制 UI 提交等待弹窗时长，绝不取消底层已发起的传输。
 */
object SyncGracePolicy {
    const val LIGHT_OP_GRACE_MS = 1_500L
    const val HANDOFF_BUTTON_REVEAL_MS = 2_000L
    const val ZERO_BYTE_STALL_TIMEOUT_MS = 4_000L
    const val EXTENSION_MS = 5_000L
    const val EXTENSION_MIN_PROGRESS = 0.75f

    const val SIZE_2MB_BYTES = 2L * 1024L * 1024L
    const val SIZE_20MB_BYTES = 20L * 1024L * 1024L

    fun computeInitialGraceMs(
        isOnline: Boolean,
        isWaitingWifi: Boolean,
        operationType: OutboxOperationType,
        isExtranet: Boolean,
        totalMediaBytes: Long
    ): Long {
        if (!isOnline || isWaitingWifi) return 0L
        return when (operationType) {
            OutboxOperationType.PATCH_NOTE_FIELDS,
            OutboxOperationType.DELETE_NOTE,
            OutboxOperationType.ROTATE_ATTACHMENT -> LIGHT_OP_GRACE_MS

            OutboxOperationType.CREATE_NOTE,
            OutboxOperationType.UPDATE_NOTE -> when {
                totalMediaBytes <= SIZE_2MB_BYTES -> if (isExtranet) 4_000L else 3_000L
                totalMediaBytes <= SIZE_20MB_BYTES -> if (isExtranet) 8_000L else 6_000L
                else -> if (isExtranet) 12_000L else 10_000L
            }
        }
    }

    fun shouldExtendGraceWindow(
        progressFraction: Float,
        bytesAdvancedSinceCheck: Boolean,
        alreadyExtended: Boolean
    ): Boolean {
        return !alreadyExtended && progressFraction >= EXTENSION_MIN_PROGRESS && bytesAdvancedSinceCheck
    }

    fun shouldBailOutOnZeroByteStall(
        hasPendingMediaUpload: Boolean,
        uploadedBytes: Long,
        elapsedMs: Long
    ): Boolean {
        return hasPendingMediaUpload && uploadedBytes <= 0L && elapsedMs >= ZERO_BYTE_STALL_TIMEOUT_MS
    }

    fun computeRetryBackoffMs(attemptCount: Int): Long {
        return when (attemptCount) {
            1 -> 5_000L
            2 -> 15_000L
            3 -> 45_000L
            else -> 120_000L
        }
    }
}

