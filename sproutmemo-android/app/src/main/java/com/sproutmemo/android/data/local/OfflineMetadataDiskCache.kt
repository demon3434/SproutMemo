package com.sproutmemo.android.data.local

import android.util.Log
import com.google.gson.Gson
import com.sproutmemo.android.data.remote.model.AttachmentRoleDto
import com.sproutmemo.android.data.remote.model.PaperCategoryDto
import com.sproutmemo.android.data.remote.model.QuestionBookDto
import com.sproutmemo.android.data.remote.model.SemesterDto
import com.sproutmemo.android.data.remote.model.SemesterSubjectMappingDto
import com.sproutmemo.android.data.remote.model.StageDto
import com.sproutmemo.android.data.remote.model.UnitDto
import com.sproutmemo.android.data.remote.model.UserDto
import java.io.File

data class OfflineMetadataSnapshot(
    val scopeKey: String = "",
    val stages: List<StageDto>? = null,
    val semesters: List<SemesterDto>? = null,
    val units: List<UnitDto>? = null,
    val paperCategories: List<PaperCategoryDto>? = null,
    val attachmentRoles: List<AttachmentRoleDto>? = null,
    val currentUser: UserDto? = null,
    val boundChildren: List<UserDto>? = null,
    val subjectsBySemester: Map<String, List<SemesterSubjectMappingDto>> = emptyMap(),
    val questionBooksByKey: Map<String, List<QuestionBookDto>> = emptyMap(),
    val savedAtEpochMs: Long = 0L
)

/**
 * 按 `(serverId, userId)` 作用域隔离的 L3 元数据磁盘快照存储。
 * 采用 `.tmp` + rename 原子写盘，保证离线冷启动可秒级恢复下拉与角色字典。
 */
class OfflineMetadataDiskCache(
    private val cacheRootDir: File
) {
    private val gson = Gson()
    private val fileLock = Any()

    companion object {
        private val UNSAFE_CHARS = Regex("[^A-Za-z0-9._-]")

        fun buildScopeKey(serverId: String?, userId: String?): String? {
            val cleanUser = userId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val cleanServer = serverId?.trim()?.takeIf { it.isNotEmpty() } ?: "default_server"
            val sPart = UNSAFE_CHARS.replace(cleanServer, "_")
            val uPart = UNSAFE_CHARS.replace(cleanUser, "_")
            return "${sPart}_${uPart}"
        }

        fun bookCacheKey(semesterId: String, subjectId: String, studentId: String?): String {
            return "${semesterId.trim()}::${subjectId.trim()}::${studentId?.trim().orEmpty()}"
        }
    }

    private fun snapshotFile(scopeKey: String): File {
        val safeName = UNSAFE_CHARS.replace(scopeKey, "_")
        return File(cacheRootDir, "$safeName.json")
    }

    fun loadSnapshot(scopeKey: String?): OfflineMetadataSnapshot? {
        if (scopeKey.isNullOrBlank()) return null
        return synchronized(fileLock) {
            val target = snapshotFile(scopeKey)
            if (!target.exists() || !target.isFile) return@synchronized null
            try {
                val parsed = gson.fromJson(target.readText(Charsets.UTF_8), OfflineMetadataSnapshot::class.java)
                if (parsed == null || parsed.scopeKey != scopeKey) null else parsed
            } catch (e: Exception) {
                runCatching { Log.w("MetadataDiskCache", "Failed to read snapshot: ${e.message}") }
                null
            }
        }
    }

    fun updateSnapshot(
        scopeKey: String?,
        transform: (OfflineMetadataSnapshot) -> OfflineMetadataSnapshot
    ) {
        if (scopeKey.isNullOrBlank()) return
        synchronized(fileLock) {
            if (!cacheRootDir.exists()) {
                cacheRootDir.mkdirs()
            }
            val current = loadSnapshotLocked(scopeKey) ?: OfflineMetadataSnapshot(scopeKey = scopeKey)
            val next = transform(current).copy(
                scopeKey = scopeKey,
                savedAtEpochMs = System.currentTimeMillis()
            )
            writeAtomicLocked(snapshotFile(scopeKey), gson.toJson(next))
        }
    }

    fun clearScope(scopeKey: String?) {
        if (scopeKey.isNullOrBlank()) return
        synchronized(fileLock) {
            runCatching { snapshotFile(scopeKey).delete() }
        }
    }

    fun clearAll() {
        synchronized(fileLock) {
            if (cacheRootDir.exists()) {
                cacheRootDir.deleteRecursively()
            }
        }
    }

    private fun loadSnapshotLocked(scopeKey: String): OfflineMetadataSnapshot? {
        val target = snapshotFile(scopeKey)
        if (!target.exists() || !target.isFile) return null
        return runCatching {
            val parsed = gson.fromJson(target.readText(Charsets.UTF_8), OfflineMetadataSnapshot::class.java)
            if (parsed == null || parsed.scopeKey != scopeKey) null else parsed
        }.getOrNull()
    }

    private fun writeAtomicLocked(target: File, json: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        try {
            tmp.writeText(json, Charsets.UTF_8)
            if (target.exists() && !target.delete()) {
                runCatching { Log.w("MetadataDiskCache", "Could not remove old snapshot before rename") }
            }
            if (!tmp.renameTo(target)) {
                target.writeText(json, Charsets.UTF_8)
                runCatching { tmp.delete() }
            }
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            runCatching { Log.w("MetadataDiskCache", "Failed to write metadata snapshot: ${e.message}") }
        }
    }
}

