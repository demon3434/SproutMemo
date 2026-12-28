package com.sproutmemo.android.data.sync

import android.content.Context
import android.net.Uri
import com.sproutmemo.android.data.local.StorageDirs
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.remote.ConnectionStatus
import com.sproutmemo.android.data.remote.NetworkProbeManager
import com.sproutmemo.android.media.MediaCompressor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/**
 * 全局 Outbox 离线提交管理器：协调 Mode 2 前台优雅等待、媒体分片暂存、同笔记因果保序与后台续传。
 */
object NoteSyncManager {
    private val core = NoteSyncCore()
    private val initLock = Any()
    private val observerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var initialized = false
    @Volatile private var observersStarted = false

    val tasksFlow: StateFlow<List<OutboxTask>> = core.tasksFlow
    val cloudStateFlow: StateFlow<CloudSyncUiState> = core.cloudStateFlow
    val pendingCreateTasksFlow: StateFlow<List<OutboxTask>> = core.pendingCreateTasksFlow
    val optimisticPatchesFlow: StateFlow<Map<String, OptimisticNoteOverlay>> = core.optimisticPatchesFlow
    val optimisticRotationsFlow: StateFlow<Map<String, Float>> = core.optimisticRotationsFlow
    val pendingDeletedNoteIdsFlow: StateFlow<Set<String>> = core.pendingDeletedNoteIdsFlow
    val syncCompletedEvents: SharedFlow<SyncCompletionEvent> = core.syncCompletedEvents

    fun init(context: Context) {
        val appCtx = context.applicationContext
        synchronized(initLock) {
            if (initialized) return
            val tm = ApiClient.getTokenManager(appCtx)
            val compressor = MediaCompressor(appCtx)
            core.configure(
                outboxRootDir = StorageDirs.noteOutboxDir(appCtx),
                executor = NetworkSyncTaskExecutor(
                    getApi = { ApiClient.getService(appCtx) },
                    getUploadApi = { ApiClient.getUploadService(appCtx) },
                    resolveTaskMediaDir = { tid -> core.taskMediaDir(tid) ?: StorageDirs.noteOutboxDir(appCtx) },
                    transcodeVideoFn = { src, quality, outDir ->
                        compressor.compressVideo(Uri.fromFile(src), quality, outDir)
                    }
                ),
                isOnline = { NetworkProbeManager.status.value != ConnectionStatus.OFFLINE },
                isExtranet = { NetworkProbeManager.status.value == ConnectionStatus.EXTRANET },
                isUnmeteredWifi = { NetworkProbeManager.isUnmeteredWifiNow(appCtx) },
                wifiOnlyVideo = { tm.isWifiOnlyVideoUploadSync() },
                scheduleWorker = { unmeteredOnly -> NoteSyncWorker.schedule(appCtx, unmeteredOnly) },
                cancelWorker = { NoteSyncWorker.cancelAll(appCtx) }
            )
            initialized = true
        }
        startNetworkObserversOnce(appCtx)
        if (core.tasksFlow.value.isNotEmpty() && NetworkProbeManager.status.value != ConnectionStatus.OFFLINE) {
            core.triggerDrainAsync()
        }
    }

    fun ensureInitialized(context: Context) {
        if (!initialized) init(context)
    }

    private fun startNetworkObserversOnce(appCtx: Context) {
        if (observersStarted) return
        synchronized(initLock) {
            if (observersStarted) return
            observersStarted = true
        }
        observerScope.launch {
            NetworkProbeManager.routeReadyEvents.collect { status ->
                if (status != ConnectionStatus.OFFLINE && core.tasksFlow.value.isNotEmpty()) {
                    if (NetworkProbeManager.isUnmeteredWifiNow(appCtx)) {
                        core.wakeWaitingWifiTasks()
                    } else {
                        core.triggerDrainAsync()
                    }
                }
            }
        }
        observerScope.launch {
            NetworkProbeManager.isUnmeteredWifiFlow.collect { isUnmetered ->
                if (isUnmetered && NetworkProbeManager.status.value != ConnectionStatus.OFFLINE) {
                    core.wakeWaitingWifiTasks()
                } else {
                    core.refreshDerivedStates()
                }
            }
        }
    }

    fun getTaskById(taskId: String): OutboxTask? = core.getTaskById(taskId)

    fun allocateTaskMediaDir(context: Context, taskId: String): File {
        ensureInitialized(context)
        return OutboxStore(StorageDirs.noteOutboxDir(context)).taskMediaDir(taskId)
    }

    fun copyFileIntoTaskMedia(context: Context, taskId: String, srcFile: File, targetFileName: String? = null): File {
        ensureInitialized(context)
        return OutboxStore(StorageDirs.noteOutboxDir(context)).copyFileIntoTaskMedia(taskId, srcFile, targetFileName)
    }

    fun getCellularPendingInfo(context: Context): CellularPendingInfo {
        ensureInitialized(context)
        return core.getCellularPendingInfo()
    }

    fun isCellularNetworkNow(context: Context): Boolean {
        ensureInitialized(context)
        return NetworkProbeManager.status.value != ConnectionStatus.OFFLINE &&
            !NetworkProbeManager.isUnmeteredWifiNow(context)
    }

    suspend fun enqueueAndAwaitGrace(
        context: Context,
        task: OutboxTask,
        onProgress: (OutboxProgressSnapshot) -> Unit = {},
        manualHandoffSignal: CompletableDeferred<Unit>? = null
    ): GraceEnqueueResult {
        ensureInitialized(context)
        return core.enqueueAndAwaitGrace(task, onProgress, manualHandoffSignal)
    }

    suspend fun enqueueRotateAttachment(
        context: Context,
        noteId: String,
        attachmentId: String,
        deltaDegrees: Int
    ): GraceEnqueueResult {
        ensureInitialized(context)
        val tm = ApiClient.getTokenManager(context)
        val normDelta = ((deltaDegrees % 360) + 360) % 360
        val task = OutboxTask(
            taskId = UUID.randomUUID().toString(),
            clientRequestId = UUID.randomUUID().toString(),
            serverId = tm.getActiveServerIdSync() ?: tm.getCachedAnchorServerIdSync() ?: "",
            userId = tm.getUserIdSync() ?: tm.getCachedAnchorUserIdSync() ?: "",
            targetStudentId = "",
            operationType = OutboxOperationType.ROTATE_ATTACHMENT,
            noteId = noteId,
            payloadJson = OutboxPayloadCodec.encodeRotate(RotateAttachmentOutboxPayload(attachmentId, normDelta)),
            displayTitle = "旋转图片 (${normDelta}°)"
        )
        return core.enqueueAndAwaitGrace(task)
    }

    fun triggerManualSync(context: Context, allowCellularVideo: Boolean) {
        ensureInitialized(context)
        core.triggerManualSync(allowCellularVideo)
    }

    fun wakeWaitingWifiTasks(context: Context) {
        ensureInitialized(context)
        core.wakeWaitingWifiTasks()
    }

    fun retryTask(context: Context, taskId: String) {
        ensureInitialized(context)
        core.retryTask(taskId)
    }

    fun forceOverwriteConflict(context: Context, taskId: String) {
        ensureInitialized(context)
        core.forceOverwriteConflict(taskId)
    }

    fun cancelTask(context: Context, taskId: String) {
        ensureInitialized(context)
        core.cancelTask(taskId)
    }

    fun pauseForAuthExpired() = core.pauseForAuthExpired()

    fun resumeAfterReauth(context: Context) {
        ensureInitialized(context)
        core.resumeAfterReauth()
    }

    suspend fun drainOnceFromWorker(context: Context): Boolean {
        ensureInitialized(context)
        return core.drainOnce()
    }

    suspend fun cancelAllAndAwaitIdle() = core.cancelAllAndAwaitIdle()

    suspend fun clearAll(context: Context) {
        ensureInitialized(context)
        core.clearAll()
    }
}
