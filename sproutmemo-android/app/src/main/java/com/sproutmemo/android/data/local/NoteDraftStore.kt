package com.sproutmemo.android.data.local

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.sproutmemo.android.data.sync.OutboxOperationType
import com.sproutmemo.android.data.sync.OutboxStore
import com.sproutmemo.android.data.sync.OutboxTask
import java.io.File
import java.net.URI

data class UnsyncedDraftSummary(
    val createDraftCount: Int = 0,
    val editDraftCount: Int = 0,
    val outboxCreateCount: Int = 0,
    val outboxUpdateCount: Int = 0,
    val outboxQuickOpCount: Int = 0
) {
    val totalDraftCount: Int get() = createDraftCount + editDraftCount
    val totalOutboxCount: Int get() = outboxCreateCount + outboxUpdateCount + outboxQuickOpCount
    val totalCount: Int get() = totalDraftCount + totalOutboxCount
    val hasUnsyncedDrafts: Boolean get() = totalCount > 0

    fun formatBulletLines(): List<String> = buildList {
        if (createDraftCount > 0) add("• 有 $createDraftCount 篇未提交的新建草稿")
        if (editDraftCount > 0) add("• 有 $editDraftCount 篇编辑中草稿")
        if (outboxCreateCount > 0) add("• 有 $outboxCreateCount 篇待同步的新建笔记")
        if (outboxUpdateCount > 0) add("• 有 $outboxUpdateCount 篇待同步的笔记修改")
        if (outboxQuickOpCount > 0) add("• 有 $outboxQuickOpCount 项待同步的快捷修改/旋转/删除")
    }
}

data class DraftMediaSnapshot(
    val localKey: String = "",
    val id: String? = null,
    val uriString: String = "",
    val originalUriString: String? = null,
    val compressedUriString: String? = null,
    val remoteStoragePath: String? = null,
    val type: String = "image",
    val rotation: Float = 0f,
    val name: String = "",
    val size: Long = 0L,
    val roleId: Int? = null,
    val isReplacedRemote: Boolean = false
)

data class NoteDraftSnapshot(
    val scopeKey: String = "",
    val selectedStageId: String = "",
    val selectedSemesterId: String = "",
    val selectedSubjectId: String = "",
    val sourceType: String = "BOOK",
    val selectedQuestionSourceId: String = "",
    val paperCategory: String = "MIDTERM",
    val sourcePaperName: String = "",
    val selectedUnitCode: String = "",
    val pageNumber: String = "",
    val difficultyStars: Int = 3,
    val masteryLevel: String = "CLUELESS",
    val inReviewPool: Boolean = true,
    val auxiliaryText: String = "",
    val answerText: String = "",
    val syncBaseTime: String = "",
    val mediaItems: List<DraftMediaSnapshot> = emptyList(),
    val deleteAttachmentIds: List<String> = emptyList(),
    val hasUserContent: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * 基于原子 JSON 文件的笔记草稿读写器。
 * 接收 `baseDir: File` 以保持纯 JVM 可测试性，同时提供接收 `Context` 的便捷重载。
 */
object NoteDraftStore {
    private const val TAG = "NoteDraftStore"
    private const val DRAFT_FILE_NAME = "draft.json"
    private val gson = Gson()
    private val ioLock = Any()

    fun saveDraft(context: Context, snapshot: NoteDraftSnapshot) {
        saveDraftInDir(DraftMediaStore.getRootDir(context), snapshot)
    }

    fun loadDraft(context: Context, scopeKey: String): NoteDraftSnapshot? {
        return loadDraftFromDir(DraftMediaStore.getRootDir(context), scopeKey)
    }

    fun buildServerDraftKey(activeServerId: String?, activeServerUrl: String?): String {
        val raw = activeServerId?.trim()?.takeIf { it.isNotEmpty() }
            ?: com.sproutmemo.android.data.remote.normalizeServerUrl(activeServerUrl)
                .removePrefix("http://")
                .removePrefix("https://")
                .ifBlank { "default" }
        return raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    }

    fun summarizeDrafts(context: Context): UnsyncedDraftSummary {
        return summarizeDraftsInDir(DraftMediaStore.getRootDir(context))
    }

    fun summarizeAllUnsyncedWork(context: Context): UnsyncedDraftSummary {
        val draftDir = DraftMediaStore.getRootDir(context)
        val outboxTasks = OutboxStore(StorageDirs.noteOutboxDir(context)).loadAndRecover()
        return summarizeAllUnsyncedWorkInDirs(draftDir, outboxTasks)
    }

    fun summarizeAllUnsyncedWorkInDirs(
        draftDir: File,
        outboxTasks: List<OutboxTask>
    ): UnsyncedDraftSummary {
        val drafts = summarizeDraftsInDir(draftDir)
        var outboxCreate = 0
        var outboxUpdate = 0
        var outboxQuick = 0
        outboxTasks.forEach { task ->
            when (task.operationType) {
                OutboxOperationType.CREATE_NOTE -> outboxCreate++
                OutboxOperationType.UPDATE_NOTE -> outboxUpdate++
                OutboxOperationType.PATCH_NOTE_FIELDS,
                OutboxOperationType.DELETE_NOTE,
                OutboxOperationType.ROTATE_ATTACHMENT -> outboxQuick++
            }
        }
        return drafts.copy(
            outboxCreateCount = outboxCreate,
            outboxUpdateCount = outboxUpdate,
            outboxQuickOpCount = outboxQuick
        )
    }

    fun summarizeDraftsInDir(baseDir: File): UnsyncedDraftSummary {
        if (!baseDir.exists() || !baseDir.isDirectory) return UnsyncedDraftSummary()
        var createCount = 0
        var editCount = 0
        val children = baseDir.listFiles() ?: return UnsyncedDraftSummary()
        children.forEach { dir ->
            if (!dir.isDirectory || dir.name == "captures") return@forEach
            val snapshot = loadDraftFromDir(baseDir, dir.name) ?: return@forEach
            if (!snapshot.hasUserContent) return@forEach
            when {
                dir.name.startsWith("create_") -> createCount++
                dir.name.startsWith("edit_") -> editCount++
            }
        }
        return UnsyncedDraftSummary(
            createDraftCount = createCount,
            editDraftCount = editCount
        )
    }

    fun deleteDraft(context: Context, scopeKey: String) {
        deleteDraftInDir(DraftMediaStore.getRootDir(context), scopeKey)
    }

    fun saveDraftInDir(baseDir: File, snapshot: NoteDraftSnapshot) {
        if (snapshot.scopeKey.isBlank()) return
        synchronized(ioLock) {
            val scopeDir = resolveScopeDir(baseDir, snapshot.scopeKey).apply {
                if (!exists()) mkdirs()
            }
            val targetFile = File(scopeDir, DRAFT_FILE_NAME)
            val tmpFile = File(scopeDir, "$DRAFT_FILE_NAME.tmp")
            try {
                val json = gson.toJson(snapshot)
                tmpFile.writeText(json, Charsets.UTF_8)
                if (targetFile.exists() && !targetFile.delete()) {
                    Log.w(TAG, "Could not delete existing draft before replace")
                }
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save draft for ${snapshot.scopeKey}: ${e.message}", e)
                tmpFile.delete()
            }
            Unit
        }
    }

    fun loadDraftFromDir(baseDir: File, scopeKey: String): NoteDraftSnapshot? {
        if (scopeKey.isBlank()) return null
        synchronized(ioLock) {
            val draftFile = File(resolveScopeDir(baseDir, scopeKey), DRAFT_FILE_NAME)
            if (!draftFile.exists() || !draftFile.isFile) return null
            return try {
                val raw = draftFile.readText(Charsets.UTF_8)
                if (raw.isBlank()) return null
                val parsed = gson.fromJson(raw, NoteDraftSnapshot::class.java) ?: return null
                if (!parsed.hasUserContent) return null

                val sanitizedMedia = parsed.mediaItems.mapNotNull { sanitizeMediaSnapshot(it) }
                parsed.copy(mediaItems = sanitizedMedia)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load draft for $scopeKey: ${e.message}", e)
                null
            }
        }
    }

    fun deleteDraftInDir(baseDir: File, scopeKey: String) {
        if (scopeKey.isBlank()) return
        synchronized(ioLock) {
            val scopeDir = resolveScopeDir(baseDir, scopeKey)
            if (scopeDir.exists()) {
                scopeDir.deleteRecursively()
            }
            Unit
        }
    }

    private fun resolveScopeDir(baseDir: File, scopeKey: String): File {
        return File(baseDir, DraftMediaStore.sanitizeScopeKey(scopeKey))
    }

    private fun sanitizeMediaSnapshot(item: DraftMediaSnapshot): DraftMediaSnapshot? {
        val validOrig = validateLocalUriIfFile(item.originalUriString)
        val validCompressed = validateLocalUriIfFile(item.compressedUriString)
        val primaryValid = validateLocalUriIfFile(item.uriString)

        return if (primaryValid != null) {
            item.copy(
                uriString = primaryValid,
                originalUriString = validOrig,
                compressedUriString = validCompressed
            )
        } else if (validOrig != null) {
            item.copy(
                uriString = validOrig,
                originalUriString = validOrig,
                compressedUriString = validCompressed,
                isReplacedRemote = false,
                rotation = 0f
            )
        } else {
            null
        }
    }

    private fun validateLocalUriIfFile(uriString: String?): String? {
        if (uriString.isNullOrBlank()) return null
        if (!uriString.startsWith("file:", ignoreCase = true)) {
            return uriString
        }
        val path = extractLocalFilePath(uriString) ?: return null
        val file = File(path)
        return if (file.exists() && file.length() > 0L) uriString else null
    }

    private fun extractLocalFilePath(uriString: String): String? {
        return try {
            URI(uriString).path ?: uriString.removePrefix("file://")
        } catch (_: Exception) {
            uriString.removePrefix("file://")
        }
    }
}
