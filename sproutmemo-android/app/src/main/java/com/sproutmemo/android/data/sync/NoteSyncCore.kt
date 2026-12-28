package com.sproutmemo.android.data.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap

internal class NoteSyncCore(
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val queueLock = Any()
    private val drainMutex = Mutex()
    private val completions = ConcurrentHashMap<String, SyncCompletionEvent>()

    @Volatile private var store: OutboxStore? = null
    @Volatile private var executor: SyncTaskExecutor? = null
    @Volatile private var isOnlineProvider: () -> Boolean = { true }
    @Volatile private var isExtranetProvider: () -> Boolean = { false }
    @Volatile private var isUnmeteredWifiProvider: () -> Boolean = { true }
    @Volatile private var wifiOnlyVideoProvider: () -> Boolean = { true }
    @Volatile private var scheduleWorker: (requireUnmeteredOnly: Boolean) -> Unit = {}
    @Volatile private var cancelWorker: () -> Unit = {}

    @Volatile private var activeDrainJob: Job? = null
    @Volatile private var authPaused: Boolean = false
    @Volatile private var cellularOverrideUntilDrainEnd: Boolean = false
    @Volatile private var cancelledForReset: Boolean = false

    private val _tasksFlow = MutableStateFlow<List<OutboxTask>>(emptyList())
    val tasksFlow: StateFlow<List<OutboxTask>> = _tasksFlow.asStateFlow()

    private val _cloudStateFlow = MutableStateFlow(CloudSyncUiState())
    val cloudStateFlow: StateFlow<CloudSyncUiState> = _cloudStateFlow.asStateFlow()

    private val _pendingCreateTasksFlow = MutableStateFlow<List<OutboxTask>>(emptyList())
    val pendingCreateTasksFlow: StateFlow<List<OutboxTask>> = _pendingCreateTasksFlow.asStateFlow()

    private val _optimisticPatchesFlow = MutableStateFlow<Map<String, OptimisticNoteOverlay>>(emptyMap())
    val optimisticPatchesFlow: StateFlow<Map<String, OptimisticNoteOverlay>> = _optimisticPatchesFlow.asStateFlow()

    private val _optimisticRotationsFlow = MutableStateFlow<Map<String, Float>>(emptyMap())
    val optimisticRotationsFlow: StateFlow<Map<String, Float>> = _optimisticRotationsFlow.asStateFlow()

    private val _pendingDeletedNoteIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    val pendingDeletedNoteIdsFlow: StateFlow<Set<String>> = _pendingDeletedNoteIdsFlow.asStateFlow()

    private val _syncCompletedEvents = MutableSharedFlow<SyncCompletionEvent>(extraBufferCapacity = 32)
    val syncCompletedEvents: SharedFlow<SyncCompletionEvent> = _syncCompletedEvents.asSharedFlow()

    fun configure(
        outboxRootDir: File,
        executor: SyncTaskExecutor,
        isOnline: () -> Boolean,
        isExtranet: () -> Boolean,
        isUnmeteredWifi: () -> Boolean,
        wifiOnlyVideo: () -> Boolean,
        scheduleWorker: (Boolean) -> Unit,
        cancelWorker: () -> Unit
    ) {
        val outboxStore = OutboxStore(outboxRootDir)
        this.store = outboxStore
        this.executor = executor
        this.isOnlineProvider = isOnline
        this.isExtranetProvider = isExtranet
        this.isUnmeteredWifiProvider = isUnmeteredWifi
        this.wifiOnlyVideoProvider = wifiOnlyVideo
        this.scheduleWorker = scheduleWorker
        this.cancelWorker = cancelWorker
        this.cancelledForReset = false
        publishQueueState(outboxStore.loadAndRecover())
    }

    fun taskMediaDir(taskId: String): File? = store?.taskMediaDir(taskId)
    fun getTaskById(taskId: String): OutboxTask? = _tasksFlow.value.firstOrNull { it.taskId == taskId }

    fun getCellularPendingInfo(): CellularPendingInfo {
        val tasks = _tasksFlow.value
        val videoTasks = tasks.filter { it.hasPendingVideoUpload && !it.status.isAttention }
        val nonVideoCount = tasks.count { !it.hasPendingVideoUpload && !it.status.isAttention }
        return CellularPendingInfo(
            videoCount = videoTasks.size,
            videoTotalBytes = videoTasks.sumOf { it.totalPendingVideoBytes },
            nonVideoCount = nonVideoCount
        )
    }

    fun shouldSkipVideoByPolicy(task: OutboxTask): Boolean {
        return task.hasPendingVideoUpload &&
            !isUnmeteredWifiProvider() &&
            wifiOnlyVideoProvider() &&
            !cellularOverrideUntilDrainEnd
    }

    fun refreshDerivedStates() = publishQueueState(_tasksFlow.value)

    suspend fun enqueueAndAwaitGrace(
        rawTask: OutboxTask,
        onProgress: (OutboxProgressSnapshot) -> Unit = {},
        manualHandoffSignal: CompletableDeferred<Unit>? = null
    ): GraceEnqueueResult {
        cancelledForReset = false
        val waitingWifi = shouldSkipVideoByPolicy(rawTask)
        val initialStatus = if (waitingWifi) OutboxTaskStatus.WAITING_WIFI else OutboxTaskStatus.PENDING
        val normalizedTask = OutboxStore.recomputeByteTotals(rawTask.copy(status = initialStatus))

        val plan = synchronized(queueLock) {
            val nextPlan = OutboxCoalescer.enqueue(_tasksFlow.value, normalizedTask)
            store?.saveTasks(nextPlan.nextTasks)
            store?.cleanupTaskDirs(nextPlan.removedTaskIds)
            publishQueueState(nextPlan.nextTasks)
            nextPlan
        }

        val effectiveId = plan.effectiveTaskId ?: return GraceEnqueueResult.SyncedImmediately()
        completions.remove(effectiveId)

        val isOnline = isOnlineProvider()
        val graceMs = SyncGracePolicy.computeInitialGraceMs(
            isOnline = isOnline,
            isWaitingWifi = waitingWifi,
            operationType = normalizedTask.operationType,
            isExtranet = isExtranetProvider(),
            totalMediaBytes = normalizedTask.totalBytes
        )

        if (isOnline && !authPaused) {
            triggerDrainAsync()
        } else if (!authPaused) {
            scheduleWorker(waitingWifi && _tasksFlow.value.all { it.hasPendingVideoUpload })
        }

        if (waitingWifi) return GraceEnqueueResult.WaitingWifi(effectiveId)
        if (graceMs <= 0L) return GraceEnqueueResult.HandedOffToBackground(effectiveId)

        val startMs = System.currentTimeMillis()
        var deadlineMs = startMs + graceMs
        var extended = false
        var bytesAtExtensionCheck = 0L

        while (true) {
            val done = completions.remove(effectiveId)
            if (done != null) {
                return GraceEnqueueResult.SyncedImmediately(done.serverNote, done.deletedNoteId)
            }
            val current = _tasksFlow.value.firstOrNull { it.taskId == effectiveId }
                ?: return GraceEnqueueResult.SyncedImmediately()
            val nowMs = System.currentTimeMillis()
            val elapsedMs = nowMs - startMs

            onProgress(
                OutboxProgressSnapshot(
                    taskId = effectiveId,
                    status = current.status,
                    uploadedBytes = current.uploadedBytes,
                    totalBytes = current.totalBytes,
                    elapsedMs = elapsedMs,
                    allowManualHandoff = elapsedMs >= SyncGracePolicy.HANDOFF_BUTTON_REVEAL_MS
                )
            )

            when (current.status) {
                OutboxTaskStatus.FAILED_CONFLICT ->
                    return GraceEnqueueResult.Conflict(effectiveId, current.lastError ?: "检测到云端版本冲突")
                OutboxTaskStatus.FAILED_PERMANENT ->
                    return GraceEnqueueResult.PermanentError(effectiveId, current.lastError ?: "提交失败")
                OutboxTaskStatus.WAITING_WIFI ->
                    return GraceEnqueueResult.WaitingWifi(effectiveId)
                else -> {}
            }

            if (manualHandoffSignal?.isCompleted == true) {
                return GraceEnqueueResult.HandedOffToBackground(effectiveId)
            }
            if (SyncGracePolicy.shouldBailOutOnZeroByteStall(current.totalBytes > 0L, current.uploadedBytes, elapsedMs)) {
                return GraceEnqueueResult.HandedOffToBackground(effectiveId)
            }
            if (nowMs >= deadlineMs) {
                val shouldExtend = SyncGracePolicy.shouldExtendGraceWindow(
                    progressFraction = current.progressFraction,
                    bytesAdvancedSinceCheck = current.uploadedBytes > bytesAtExtensionCheck,
                    alreadyExtended = extended
                )
                if (shouldExtend) {
                    extended = true
                    bytesAtExtensionCheck = current.uploadedBytes
                    deadlineMs += SyncGracePolicy.EXTENSION_MS
                } else {
                    return GraceEnqueueResult.HandedOffToBackground(effectiveId)
                }
            } else {
                bytesAtExtensionCheck = current.uploadedBytes
            }
            delay(50L)
        }
    }

    fun triggerDrainAsync() {
        if (authPaused || cancelledForReset) return
        if (activeDrainJob?.isActive == true) return
        activeDrainJob = scope.launch { drainOnce() }
    }

    fun triggerManualSync(allowCellularVideo: Boolean) {
        if (authPaused || cancelledForReset) return
        cellularOverrideUntilDrainEnd = allowCellularVideo
        synchronized(queueLock) {
            val next = _tasksFlow.value.map { task ->
                val wakeRetry = task.status == OutboxTaskStatus.FAILED_RETRYABLE
                val wakeWifi = task.status == OutboxTaskStatus.WAITING_WIFI &&
                    (allowCellularVideo || isUnmeteredWifiProvider() || !wifiOnlyVideoProvider())
                if (wakeRetry || wakeWifi) task.copy(status = OutboxTaskStatus.PENDING, nextRetryAtMs = 0L) else task
            }
            store?.saveTasks(next)
            publishQueueState(next)
        }
        triggerDrainAsync()
    }

    fun wakeWaitingWifiTasks() {
        var woke = false
        synchronized(queueLock) {
            val next = _tasksFlow.value.map { task ->
                if (task.status == OutboxTaskStatus.WAITING_WIFI) {
                    woke = true
                    task.copy(status = OutboxTaskStatus.PENDING, nextRetryAtMs = 0L)
                } else {
                    task
                }
            }
            if (woke) {
                store?.saveTasks(next)
                publishQueueState(next)
            }
        }
        if (woke) triggerDrainAsync()
    }

    fun retryTask(taskId: String) {
        synchronized(queueLock) {
            val next = _tasksFlow.value.map {
                if (it.taskId == taskId && !it.status.isInFlight) {
                    it.copy(
                        status = if (shouldSkipVideoByPolicy(it)) OutboxTaskStatus.WAITING_WIFI else OutboxTaskStatus.PENDING,
                        nextRetryAtMs = 0L,
                        lastError = null,
                        httpCode = null
                    )
                } else it
            }
            store?.saveTasks(next)
            publishQueueState(next)
        }
        triggerDrainAsync()
    }

    fun forceOverwriteConflict(taskId: String) {
        synchronized(queueLock) {
            val next = _tasksFlow.value.map {
                if (it.taskId == taskId && it.status == OutboxTaskStatus.FAILED_CONFLICT) {
                    it.copy(
                        forceOverwrite = true,
                        status = OutboxTaskStatus.PENDING,
                        nextRetryAtMs = 0L,
                        lastError = null,
                        httpCode = null
                    )
                } else it
            }
            store?.saveTasks(next)
            publishQueueState(next)
        }
        triggerDrainAsync()
    }

    fun cancelTask(taskId: String) {
        synchronized(queueLock) {
            val next = _tasksFlow.value.filterNot { it.taskId == taskId }
            store?.saveTasks(next)
            store?.cleanupTaskMedia(taskId)
            publishQueueState(next)
        }
    }

    fun pauseForAuthExpired() {
        authPaused = true
        activeDrainJob?.cancel()
        synchronized(queueLock) {
            val reset = _tasksFlow.value.map {
                if (it.status.isInFlight) it.copy(status = OutboxTaskStatus.PENDING) else it
            }
            store?.saveTasks(reset)
            publishQueueState(reset)
        }
    }

    fun resumeAfterReauth() {
        authPaused = false
        cancelledForReset = false
        if (_tasksFlow.value.isNotEmpty()) triggerDrainAsync()
    }

    suspend fun cancelAllAndAwaitIdle() {
        cancelledForReset = true
        cancelWorker()
        val job = activeDrainJob
        job?.cancel()
        runCatching { job?.join() }
        drainMutex.withLock {
            synchronized(queueLock) {
                val reset = _tasksFlow.value.map {
                    if (it.status.isInFlight) it.copy(status = OutboxTaskStatus.PENDING) else it
                }
                store?.saveTasks(reset)
                publishQueueState(reset)
            }
        }
    }

    suspend fun clearAll() {
        cancelAllAndAwaitIdle()
        synchronized(queueLock) {
            completions.clear()
            store?.clearAll()
            publishQueueState(emptyList())
        }
    }

    suspend fun drainOnce(): Boolean = drainMutex.withLock {
        val exec = executor ?: return@withLock false
        val outboxStore = store ?: return@withLock false
        try {
            while (!cancelledForReset && !authPaused && isOnlineProvider()) {
                val skipVideos = !isUnmeteredWifiProvider() && wifiOnlyVideoProvider() && !cellularOverrideUntilDrainEnd
                val nowMs = System.currentTimeMillis()
                val nextTask = synchronized(queueLock) {
                    val adjusted = _tasksFlow.value.map { t ->
                        if (skipVideos && t.hasPendingVideoUpload && t.status == OutboxTaskStatus.PENDING) {
                            t.copy(status = OutboxTaskStatus.WAITING_WIFI)
                        } else if (!skipVideos && t.status == OutboxTaskStatus.WAITING_WIFI) {
                            t.copy(status = OutboxTaskStatus.PENDING)
                        } else {
                            t
                        }
                    }
                    if (adjusted != _tasksFlow.value) {
                        outboxStore.saveTasks(adjusted)
                        publishQueueState(adjusted)
                    }
                    val picked = OutboxCoalescer.pickNextRunnableTask(adjusted, nowMs, skipVideoTasks = skipVideos)
                    if (picked != null) {
                        val started = picked.copy(status = OutboxTaskStatus.UPLOADING, updatedAt = nowMs)
                        val updatedList = adjusted.map { if (it.taskId == picked.taskId) started else it }
                        outboxStore.saveTasks(updatedList)
                        publishQueueState(updatedList)
                        started
                    } else null
                } ?: break

                var lastSavedTask = nextTask
                val outcome = exec.execute(nextTask) { checkpoint ->
                    synchronized(queueLock) {
                        val updated = _tasksFlow.value.map { if (it.taskId == checkpoint.taskId) checkpoint else it }
                        if (OutboxStore.hasDurableCheckpointChange(lastSavedTask, checkpoint)) {
                            lastSavedTask = checkpoint
                            outboxStore.saveTasks(updated)
                        }
                        publishQueueState(updated)
                    }
                }

                if (cancelledForReset) break
                handleExecutionOutcome(outboxStore, nextTask, outcome)
                if (outcome is TaskExecutionOutcome.AuthExpired401) break
            }
        } finally {
            cellularOverrideUntilDrainEnd = false
        }

        val current = _tasksFlow.value
        val hasRetryable = current.any { it.status == OutboxTaskStatus.FAILED_RETRYABLE }
        val hasWork = current.any {
            it.status == OutboxTaskStatus.PENDING ||
                it.status == OutboxTaskStatus.FAILED_RETRYABLE ||
                it.status == OutboxTaskStatus.WAITING_WIFI
        }
        if (hasWork && !authPaused && !cancelledForReset) {
            val unmeteredOnly = current.all { it.status == OutboxTaskStatus.WAITING_WIFI || it.status.isAttention }
            scheduleWorker(unmeteredOnly)
        }
        return@withLock hasRetryable
    }

    private fun handleExecutionOutcome(
        outboxStore: OutboxStore,
        finished: OutboxTask,
        outcome: TaskExecutionOutcome
    ) {
        val now = System.currentTimeMillis()
        when (outcome) {
            is TaskExecutionOutcome.Success -> {
                synchronized(queueLock) {
                    val remaining = _tasksFlow.value.filterNot { it.taskId == finished.taskId }
                    val advanced = OutboxCoalescer.advanceDownstreamSyncBaseTime(
                        remaining,
                        noteId = finished.noteId,
                        newSyncBaseTime = outcome.serverNote?.updated_at
                    )
                    outboxStore.saveTasks(advanced)
                    outboxStore.cleanupTaskMedia(finished.taskId)
                    publishQueueState(advanced)
                }
                val evt = SyncCompletionEvent(
                    taskId = finished.taskId,
                    operationType = finished.operationType,
                    noteId = finished.noteId,
                    serverNote = outcome.serverNote,
                    deletedNoteId = outcome.deletedNoteId
                )
                completions[finished.taskId] = evt
                _syncCompletedEvents.tryEmit(evt)
            }
            is TaskExecutionOutcome.Conflict409 -> updateFinishedTask(outboxStore, finished.taskId) {
                it.copy(status = OutboxTaskStatus.FAILED_CONFLICT, httpCode = 409, lastError = outcome.message, updatedAt = now)
            }
            is TaskExecutionOutcome.Permanent400 -> updateFinishedTask(outboxStore, finished.taskId) {
                it.copy(status = OutboxTaskStatus.FAILED_PERMANENT, httpCode = outcome.httpCode, lastError = outcome.message, updatedAt = now)
            }
            is TaskExecutionOutcome.AuthExpired401 -> pauseForAuthExpired()
            is TaskExecutionOutcome.RetryableFailure -> updateFinishedTask(outboxStore, finished.taskId) {
                val nextAttempts = it.attemptCount + 1
                it.copy(
                    status = OutboxTaskStatus.FAILED_RETRYABLE,
                    attemptCount = nextAttempts,
                    nextRetryAtMs = now + SyncGracePolicy.computeRetryBackoffMs(nextAttempts),
                    httpCode = outcome.httpCode,
                    lastError = outcome.message,
                    updatedAt = now
                )
            }
        }
    }

    private fun updateFinishedTask(
        outboxStore: OutboxStore,
        taskId: String,
        transform: (OutboxTask) -> OutboxTask
    ) {
        synchronized(queueLock) {
            val next = _tasksFlow.value.map { if (it.taskId == taskId) transform(it) else it }
            outboxStore.saveTasks(next)
            publishQueueState(next)
        }
    }

    private fun publishQueueState(tasks: List<OutboxTask>) {
        val derived = deriveSyncOverlays(tasks)
        _tasksFlow.value = tasks
        _pendingCreateTasksFlow.value = derived.pendingCreateTasks
        _pendingDeletedNoteIdsFlow.value = derived.pendingDeletedNoteIds
        _optimisticPatchesFlow.value = derived.optimisticPatches
        _optimisticRotationsFlow.value = derived.optimisticRotations
        _cloudStateFlow.value = derived.cloudState
    }
}

