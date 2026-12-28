package com.sproutmemo.android.data.sync

import android.util.Log
import com.google.gson.Gson
import java.io.File

/**
 * 基于原子 `.tmp` 重命名写盘的 Outbox 持久化存储，兼管每条任务的媒体隔离目录与崩溃恢复。
 */
class OutboxStore(
    private val outboxRootDir: File
) {
    private val gson = Gson()
    private val ioLock = Any()

    companion object {
        private const val QUEUE_FILE_NAME = "queue.json"
        private val SAFE_CHARS = Regex("[^A-Za-z0-9._-]")

        fun sanitizeId(raw: String): String {
            return SAFE_CHARS.replace(raw.trim().ifBlank { "task" }, "_")
        }

        fun recomputeByteTotals(task: OutboxTask): OutboxTask {
            val fixedMedia = task.mediaItems.map { item ->
                val fileLen = runCatching {
                    val f = File(item.localPath)
                    if (f.exists() && f.isFile) f.length() else item.fileSize
                }.getOrDefault(item.fileSize)
                val resolvedTotal = when {
                    item.totalBytes > 0L -> item.totalBytes
                    fileLen > 0L -> fileLen
                    else -> item.fileSize
                }
                val resolvedUploaded = when {
                    item.stageState == MediaStageState.STAGED && !item.stagedMediaId.isNullOrBlank() -> resolvedTotal
                    else -> item.uploadedBytes.coerceIn(0L, resolvedTotal)
                }
                item.copy(
                    fileSize = if (fileLen > 0L) fileLen else item.fileSize,
                    totalBytes = resolvedTotal,
                    uploadedBytes = resolvedUploaded
                )
            }
            val total = fixedMedia.sumOf { it.totalBytes }
            val uploaded = fixedMedia.sumOf { it.uploadedBytes }
            return task.copy(
                mediaItems = fixedMedia,
                totalBytes = total,
                uploadedBytes = uploaded
            )
        }

        fun hasDurableCheckpointChange(prev: OutboxTask, next: OutboxTask): Boolean {
            if (next.status == OutboxTaskStatus.COMMITTING && prev.status != OutboxTaskStatus.COMMITTING) {
                return true
            }
            if (prev.mediaItems.size != next.mediaItems.size) {
                return true
            }
            for (i in next.mediaItems.indices) {
                val a = prev.mediaItems[i]
                val b = next.mediaItems[i]
                if ((a.stageState == MediaStageState.STAGED) != (b.stageState == MediaStageState.STAGED) ||
                    a.stagedMediaId != b.stagedMediaId ||
                    a.localPath != b.localPath ||
                    a.needsTranscode != b.needsTranscode ||
                    a.sha256 != b.sha256 ||
                    a.uploadId != b.uploadId ||
                    a.clientMediaId != b.clientMediaId ||
                    a.originalName != b.originalName
                ) {
                    return true
                }
            }
            return false
        }
    }

    private fun queueFile(): File = File(outboxRootDir, QUEUE_FILE_NAME)

    fun taskDir(taskId: String): File = File(outboxRootDir, sanitizeId(taskId))

    fun taskMediaDir(taskId: String): File {
        val dir = File(taskDir(taskId), "media")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun copyFileIntoTaskMedia(taskId: String, srcFile: File, targetFileName: String? = null): File {
        val mediaDir = taskMediaDir(taskId)
        val cleanName = SAFE_CHARS.replace((targetFileName ?: srcFile.name).ifBlank { "media.bin" }, "_")
        var dest = File(mediaDir, cleanName)
        if (dest.absolutePath == srcFile.absolutePath) return dest
        if (dest.exists()) {
            dest = File(mediaDir, "${System.currentTimeMillis()}_$cleanName")
        }
        srcFile.inputStream().use { input ->
            dest.outputStream().use { output ->
                input.copyTo(output, bufferSize = 65536)
            }
        }
        return dest
    }

    fun loadAndRecover(): List<OutboxTask> {
        return synchronized(ioLock) {
            val file = queueFile()
            if (!file.exists() || !file.isFile) return@synchronized emptyList()
            val parsed = runCatching {
                gson.fromJson(file.readText(Charsets.UTF_8), OutboxQueueFile::class.java)
            }.getOrNull() ?: return@synchronized emptyList()

            var changed = false
            val recovered = parsed.tasks.map { task ->
                val resetStatus = when (task.status) {
                    OutboxTaskStatus.UPLOADING, OutboxTaskStatus.COMMITTING -> {
                        changed = true
                        OutboxTaskStatus.PENDING
                    }
                    else -> task.status
                }
                val resetMedia = task.mediaItems.map { item ->
                    val normalizedId = OutboxMediaIdPolicy.normalizeClientMediaId(item.clientMediaId)
                    val normalizedName = OutboxMediaIdPolicy.normalizeOriginalName(item.originalName)
                    val idOrNameChanged = normalizedId != item.clientMediaId || normalizedName != item.originalName
                    val (nextState, nextStagedId, stateChanged) = when (item.stageState) {
                        MediaStageState.TRANSCODING, MediaStageState.UPLOADING ->
                            Triple(MediaStageState.PENDING, null, true)
                        MediaStageState.STAGED ->
                            if (item.stagedMediaId.isNullOrBlank()) {
                                Triple(MediaStageState.PENDING, null, true)
                            } else {
                                Triple(MediaStageState.STAGED, item.stagedMediaId, false)
                            }
                        MediaStageState.PENDING ->
                            if (!item.stagedMediaId.isNullOrBlank()) {
                                Triple(MediaStageState.PENDING, null, true)
                            } else {
                                Triple(MediaStageState.PENDING, null, false)
                            }
                    }
                    if (idOrNameChanged || stateChanged) {
                        changed = true
                        item.copy(
                            clientMediaId = normalizedId,
                            originalName = normalizedName,
                            stageState = nextState,
                            stagedMediaId = nextStagedId
                        )
                    } else {
                        item
                    }
                }
                recomputeByteTotals(task.copy(status = resetStatus, mediaItems = resetMedia))
            }
            if (changed) {
                writeQueueAtomicLocked(recovered)
            }
            recovered
        }
    }

    fun saveTasks(tasks: List<OutboxTask>) {
        synchronized(ioLock) {
            writeQueueAtomicLocked(tasks.map { recomputeByteTotals(it) })
        }
    }

    fun cleanupTaskMedia(taskId: String) {
        synchronized(ioLock) {
            val dir = taskDir(taskId)
            if (dir.exists()) {
                dir.deleteRecursively()
            }
        }
    }

    fun cleanupTaskDirs(taskIds: Collection<String>) {
        if (taskIds.isEmpty()) return
        synchronized(ioLock) {
            taskIds.forEach { id ->
                val dir = taskDir(id)
                if (dir.exists()) {
                    dir.deleteRecursively()
                }
            }
        }
    }

    fun clearAll() {
        synchronized(ioLock) {
            if (outboxRootDir.exists()) {
                outboxRootDir.deleteRecursively()
            }
        }
    }

    private fun writeQueueAtomicLocked(tasks: List<OutboxTask>) {
        if (!outboxRootDir.exists()) {
            outboxRootDir.mkdirs()
        }
        val target = queueFile()
        val tmp = File(outboxRootDir, "$QUEUE_FILE_NAME.tmp")
        val json = gson.toJson(OutboxQueueFile(version = 1, tasks = tasks))
        try {
            tmp.writeText(json, Charsets.UTF_8)
            if (target.exists() && !target.delete()) {
                runCatching { Log.w("OutboxStore", "Failed removing previous queue.json") }
            }
            if (!tmp.renameTo(target)) {
                target.writeText(json, Charsets.UTF_8)
                runCatching { tmp.delete() }
            }
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            runCatching { Log.w("OutboxStore", "Failed writing Outbox queue: ${e.message}") }
        }
    }
}

