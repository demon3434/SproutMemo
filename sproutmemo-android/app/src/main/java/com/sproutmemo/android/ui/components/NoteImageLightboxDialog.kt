package com.sproutmemo.android.ui.components

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.sproutmemo.android.data.remote.model.NoteDto
import com.sproutmemo.android.data.sync.GraceEnqueueResult
import com.sproutmemo.android.data.sync.NoteSyncManager
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages persistent asynchronous image rotation via NoteSyncManager Outbox so rotating
 * an image in View Mode updates UI immediately, survives Lightbox dismissal & App restart,
 * and persists reliably even across weak/offline networks.
 */
object NoteAttachmentRotator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pendingAngles = ConcurrentHashMap<String, Int>()
    private val debounceJobs = ConcurrentHashMap<String, Job>()
    private val mutexes = ConcurrentHashMap<String, Mutex>()

    @Volatile
    private var syncedFromOutboxStarted = false
    @Volatile
    private var outboxRotationsCache: Map<String, Float> = emptyMap()

    val optimisticRotations = mutableStateMapOf<String, Float>()

    private fun ensureOutboxObserver() {
        if (syncedFromOutboxStarted) return
        syncedFromOutboxStarted = true
        scope.launch {
            NoteSyncManager.optimisticRotationsFlow.collect { outboxMap ->
                outboxRotationsCache = outboxMap
                recomputeAllOptimistic()
            }
        }
    }

    private fun recomputeOptimisticFor(attachmentId: String) {
        val outboxDeg = outboxRotationsCache[attachmentId] ?: 0f
        val debounceDeg = (pendingAngles[attachmentId] ?: 0).toFloat()
        val sum = ((outboxDeg + debounceDeg) % 360f + 360f) % 360f
        if (sum == 0f && outboxDeg == 0f && debounceDeg == 0f) {
            optimisticRotations.remove(attachmentId)
        } else {
            optimisticRotations[attachmentId] = sum
        }
    }

    private fun recomputeAllOptimistic() {
        val allIds = (outboxRotationsCache.keys + pendingAngles.keys + optimisticRotations.keys).toSet()
        allIds.forEach { recomputeOptimisticFor(it) }
    }

    fun rotate(
        context: Context,
        noteId: String,
        attachmentId: String,
        deltaDegrees: Int,
        onNoteUpdated: (NoteDto) -> Unit
    ) {
        if (noteId.isBlank() || attachmentId.isBlank()) return
        ensureOutboxObserver()
        val appContext = context.applicationContext

        val accumulated = (((pendingAngles[attachmentId] ?: 0) + deltaDegrees) % 360 + 360) % 360
        pendingAngles[attachmentId] = accumulated
        recomputeOptimisticFor(attachmentId)

        debounceJobs[attachmentId]?.cancel()
        debounceJobs[attachmentId] = scope.launch {
            delay(280)
            executePendingRotation(appContext, noteId, attachmentId, onNoteUpdated)
        }
    }

    fun flush(
        context: Context,
        noteId: String,
        attachmentId: String,
        onNoteUpdated: (NoteDto) -> Unit
    ) {
        if (noteId.isBlank() || attachmentId.isBlank()) return
        ensureOutboxObserver()
        val hasPending = (pendingAngles[attachmentId] ?: 0) % 360 != 0
        if (!hasPending) return
        val appContext = context.applicationContext
        debounceJobs[attachmentId]?.cancel()
        scope.launch {
            executePendingRotation(appContext, noteId, attachmentId, onNoteUpdated)
        }
    }

    private suspend fun executePendingRotation(
        appContext: Context,
        noteId: String,
        attachmentId: String,
        onNoteUpdated: (NoteDto) -> Unit
    ) {
        val mutex = mutexes.getOrPut(attachmentId) { Mutex() }
        mutex.withLock {
            val rawDelta = pendingAngles.remove(attachmentId) ?: 0
            val normAngle = ((rawDelta % 360) + 360) % 360
            if (normAngle == 0) {
                recomputeOptimisticFor(attachmentId)
                return
            }
            try {
                val res = NoteSyncManager.enqueueRotateAttachment(
                    context = appContext,
                    noteId = noteId,
                    attachmentId = attachmentId,
                    deltaDegrees = normAngle
                )
                recomputeOptimisticFor(attachmentId)
                if (res is GraceEnqueueResult.SyncedImmediately && res.serverNote != null) {
                    onNoteUpdated(res.serverNote)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                recomputeOptimisticFor(attachmentId)
            }
        }
    }

    fun cancelAllAndClear() {
        debounceJobs.values.forEach { it.cancel() }
        debounceJobs.clear()
        pendingAngles.clear()
        mutexes.clear()
        outboxRotationsCache = emptyMap()
        optimisticRotations.clear()
    }
}

@Composable
fun NoteImageLightboxDialog(
    imageUrls: List<String>,
    initialIndex: Int = 0,
    noteId: String? = null,
    attachmentIds: List<String> = emptyList(),
    onNoteUpdated: ((NoteDto) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    if (imageUrls.isEmpty()) return

    val context = LocalContext.current
    val lockedUrls = remember { imageUrls.toList() }
    val lockedAttachmentIds = remember { attachmentIds.toList() }

    var selectedIndex by remember {
        mutableIntStateOf(initialIndex.coerceIn(0, lockedUrls.lastIndex))
    }
    val sessionRotations = remember { mutableStateMapOf<Int, Float>() }

    val selectedAttId = lockedAttachmentIds.getOrNull(selectedIndex)
    val persistedAngle = if (!selectedAttId.isNullOrBlank()) {
        NoteAttachmentRotator.optimisticRotations[selectedAttId] ?: 0f
    } else {
        sessionRotations[selectedIndex] ?: 0f
    }
    val currentRotation = persistedAngle
    val currentUrl = lockedUrls.getOrElse(selectedIndex) { "" }

    val handleDismiss = {
        if (!noteId.isNullOrBlank() && onNoteUpdated != null) {
            lockedAttachmentIds.forEach { attId ->
                NoteAttachmentRotator.flush(context, noteId, attId, onNoteUpdated)
            }
        }
        onDismiss()
    }

    val triggerRotate = { deltaDegrees: Int ->
        val updated = ((currentRotation + deltaDegrees) % 360f + 360f) % 360f
        sessionRotations[selectedIndex] = updated
        val attId = lockedAttachmentIds.getOrNull(selectedIndex)
        if (!noteId.isNullOrBlank() && !attId.isNullOrBlank() && onNoteUpdated != null) {
            NoteAttachmentRotator.rotate(
                context = context,
                noteId = noteId,
                attachmentId = attId,
                deltaDegrees = deltaDegrees,
                onNoteUpdated = onNoteUpdated
            )
        }
    }

    val hasMultiple = lockedUrls.size > 1
    ImmersiveImagePreviewShell(
        imageModel = currentUrl,
        contentDescription = "预览大图",
        rotationDegrees = currentRotation,
        resetKey = selectedIndex,
        pageIndicator = if (hasMultiple) "${selectedIndex + 1} / ${lockedUrls.size}" else null,
        canPrevPage = selectedIndex > 0,
        canNextPage = selectedIndex < lockedUrls.lastIndex,
        onPrevPage = if (hasMultiple) {
            { if (selectedIndex > 0) selectedIndex-- }
        } else null,
        onNextPage = if (hasMultiple) {
            { if (selectedIndex < lockedUrls.lastIndex) selectedIndex++ }
        } else null,
        onRotateLeft = { triggerRotate(-90) },
        onRotateRight = { triggerRotate(90) },
        onDismiss = handleDismiss
    )
}

