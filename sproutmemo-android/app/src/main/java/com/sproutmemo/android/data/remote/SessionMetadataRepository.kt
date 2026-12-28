package com.sproutmemo.android.data.remote

import android.content.Context
import com.sproutmemo.android.data.local.OfflineMetadataDiskCache
import com.sproutmemo.android.data.local.OfflineMetadataSnapshot
import com.sproutmemo.android.data.local.SessionGenerationGate
import com.sproutmemo.android.data.local.StorageDirs
import com.sproutmemo.android.data.remote.model.ApiResponse
import com.sproutmemo.android.data.remote.model.AttachmentRoleDto
import com.sproutmemo.android.data.remote.model.PaginatedData
import com.sproutmemo.android.data.remote.model.PaperCategoryDto
import com.sproutmemo.android.data.remote.model.QuestionBookDto
import com.sproutmemo.android.data.remote.model.SemesterDto
import com.sproutmemo.android.data.remote.model.SemesterSubjectMappingDto
import com.sproutmemo.android.data.remote.model.StageDto
import com.sproutmemo.android.data.remote.model.UnitDto
import com.sproutmemo.android.data.remote.model.UserDto
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import retrofit2.Response
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Stale-While-Revalidate 测试可注入核心仓库：
 * 支持按 `(serverId, userId)` 读写 L3 磁盘快照，离线冷启动直接恢复全部下拉与角色字典。
 */
internal class SessionMetadataRepoCore(
    private val backgroundDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val generationProvider: () -> Long = { SessionGenerationGate.currentGeneration() },
    private val isGenerationCurrent: (Long) -> Boolean = { SessionGenerationGate.isCurrent(it) }
) {
    private val cache = SessionMetadataCache()
    private val bgScope = CoroutineScope(SupervisorJob() + backgroundDispatcher)
    private val bgJobs = ConcurrentHashMap<String, Job>()
    private val hydrateLock = Any()

    @Volatile
    private var diskCache: OfflineMetadataDiskCache? = null

    @Volatile
    private var scopeProvider: (() -> String?)? = null

    @Volatile
    private var lastHydratedScope: String? = null

    fun bindDiskCache(cacheRootDir: File, scopeProvider: () -> String?) {
        this.diskCache = OfflineMetadataDiskCache(cacheRootDir)
        this.scopeProvider = scopeProvider
        this.lastHydratedScope = null
    }

    private fun currentScope(): String? = scopeProvider?.invoke()?.takeIf { it.isNotBlank() }

    private fun ensureDiskHydratedLocked(): String? {
        val scope = currentScope() ?: return null
        val dc = diskCache ?: return scope
        synchronized(hydrateLock) {
            if (lastHydratedScope != scope) {
                cache.clear()
                dc.loadSnapshot(scope)?.let { snap ->
                    cache.hydrateFromSnapshot(snap)
                }
                lastHydratedScope = scope
            }
        }
        return scope
    }

    private fun launchRevalidate(
        tag: String,
        scope: String,
        gen: Long,
        block: suspend () -> Unit
    ) {
        if (bgJobs[tag]?.isActive == true) return
        bgJobs[tag] = bgScope.launch {
            if (!isGenerationCurrent(gen) || currentScope() != scope) return@launch
            runCatching { block() }
        }
    }

    private fun persistIfValid(scope: String?, gen: Long, update: (OfflineMetadataSnapshot) -> OfflineMetadataSnapshot) {
        if (scope.isNullOrBlank()) return
        if (!isGenerationCurrent(gen) || currentScope() != scope) return
        diskCache?.updateSnapshot(scope, update)
    }

    private suspend inline fun <T> safePaginated(
        crossinline call: suspend () -> Response<ApiResponse<PaginatedData<T>>>
    ): List<T>? {
        return try {
            val res = call()
            if (res.isSuccessful && res.body()?.code == 200) res.body()?.data?.items else null
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun <T> swrGet(
        tag: String,
        forceRefresh: Boolean,
        peek: () -> T?,
        fetchCache: suspend (Boolean, suspend () -> T?) -> T?,
        networkFetch: suspend () -> T?,
        diskWrite: (OfflineMetadataSnapshot, T) -> OfflineMetadataSnapshot
    ): T? {
        val scope = ensureDiskHydratedLocked()
        val gen = generationProvider()
        if (!forceRefresh) {
            val cached = peek()
            if (cached != null) {
                if (scope != null && diskCache != null) {
                    launchRevalidate(tag, scope, gen) {
                        val fresh = fetchCache(true) { networkFetch() }
                        if (fresh != null) {
                            persistIfValid(scope, gen) { diskWrite(it, fresh) }
                        }
                    }
                }
                return cached
            }
        }
        return fetchCache(forceRefresh) {
            val fetched = networkFetch()
            if (fetched != null) {
                persistIfValid(scope, gen) { diskWrite(it, fetched) }
            }
            fetched
        }
    }

    suspend fun getStages(apiService: ApiService, forceRefresh: Boolean = false): List<StageDto>? =
        swrGet(
            tag = "stages",
            forceRefresh = forceRefresh,
            peek = { cache.peekStages() },
            fetchCache = { force, f -> cache.getStages(force, f) },
            networkFetch = { safePaginated { apiService.getStages() } },
            diskWrite = { s, v -> s.copy(stages = v) }
        )

    suspend fun getSemesters(apiService: ApiService, forceRefresh: Boolean = false): List<SemesterDto>? =
        swrGet(
            tag = "semesters",
            forceRefresh = forceRefresh,
            peek = { cache.peekSemesters() },
            fetchCache = { force, f -> cache.getSemesters(force, f) },
            networkFetch = { safePaginated { apiService.getSemesters() } },
            diskWrite = { s, v -> s.copy(semesters = v) }
        )

    suspend fun getUnits(apiService: ApiService, forceRefresh: Boolean = false): List<UnitDto>? =
        swrGet(
            tag = "units",
            forceRefresh = forceRefresh,
            peek = { cache.peekUnits() },
            fetchCache = { force, f -> cache.getUnits(force, f) },
            networkFetch = { safePaginated { apiService.getUnits() } },
            diskWrite = { s, v -> s.copy(units = v) }
        )

    suspend fun getPaperCategories(apiService: ApiService, forceRefresh: Boolean = false): List<PaperCategoryDto>? =
        swrGet(
            tag = "paper_categories",
            forceRefresh = forceRefresh,
            peek = { cache.peekPaperCategories() },
            fetchCache = { force, f -> cache.getPaperCategories(force, f) },
            networkFetch = { safePaginated { apiService.getPaperCategories() } },
            diskWrite = { s, v -> s.copy(paperCategories = v) }
        )

    suspend fun getAttachmentRoles(apiService: ApiService, forceRefresh: Boolean = false): List<AttachmentRoleDto>? =
        swrGet(
            tag = "attachment_roles",
            forceRefresh = forceRefresh,
            peek = { cache.peekAttachmentRoles() },
            fetchCache = { force, f -> cache.getAttachmentRoles(force, f) },
            networkFetch = { safePaginated { apiService.getAttachmentRoles() } },
            diskWrite = { s, v -> s.copy(attachmentRoles = v) }
        )

    suspend fun getCurrentUser(apiService: ApiService, forceRefresh: Boolean = false): UserDto? =
        swrGet(
            tag = "current_user",
            forceRefresh = forceRefresh,
            peek = { cache.peekCurrentUser() },
            fetchCache = { force, f -> cache.getCurrentUser(force, f) },
            networkFetch = {
                try {
                    val res = apiService.getCurrentUser()
                    if (res.isSuccessful && res.body()?.code == 200) res.body()?.data else null
                } catch (_: Exception) {
                    null
                }
            },
            diskWrite = { s, v -> s.copy(currentUser = v) }
        )

    suspend fun getBoundChildren(apiService: ApiService, forceRefresh: Boolean = false): List<UserDto>? =
        swrGet(
            tag = "bound_children",
            forceRefresh = forceRefresh,
            peek = { cache.peekBoundChildren() },
            fetchCache = { force, f -> cache.getBoundChildren(force, f) },
            networkFetch = { safePaginated { apiService.getBoundChildren() } },
            diskWrite = { s, v -> s.copy(boundChildren = v) }
        )

    suspend fun getSemesterSubjects(
        apiService: ApiService,
        semesterId: String,
        forceRefresh: Boolean = false
    ): List<SemesterSubjectMappingDto>? {
        if (semesterId.isBlank()) return emptyList()
        return swrGet(
            tag = "subjects:$semesterId",
            forceRefresh = forceRefresh,
            peek = { cache.peekSemesterSubjects(semesterId) },
            fetchCache = { force, f -> cache.getSemesterSubjects(semesterId, force, f) },
            networkFetch = { safePaginated { apiService.getSemesterSubjects(semesterId = semesterId) } },
            diskWrite = { s, v -> s.copy(subjectsBySemester = s.subjectsBySemester + (semesterId to v)) }
        )
    }

    suspend fun getQuestionBooks(
        apiService: ApiService,
        semesterId: String,
        subjectId: String,
        studentId: String? = null,
        forceRefresh: Boolean = false
    ): List<QuestionBookDto>? {
        if (semesterId.isBlank() || subjectId.isBlank()) return emptyList()
        val bookKey = OfflineMetadataDiskCache.bookCacheKey(semesterId, subjectId, studentId)
        return swrGet(
            tag = "books:$bookKey",
            forceRefresh = forceRefresh,
            peek = { cache.peekQuestionBooks(bookKey) },
            fetchCache = { force, f -> cache.getQuestionBooks(bookKey, force, f) },
            networkFetch = {
                safePaginated {
                    apiService.getQuestionBooks(
                        semesterId = semesterId,
                        subjectId = subjectId,
                        studentId = studentId
                    )
                }
            },
            diskWrite = { s, v -> s.copy(questionBooksByKey = s.questionBooksByKey + (bookKey to v)) }
        )
    }

    suspend fun refreshAllInBackground(apiService: ApiService) {
        val gen = generationProvider()
        val scope = currentScope()
        if (!isGenerationCurrent(gen) || (scopeProvider != null && scope == null)) return
        getStages(apiService, forceRefresh = true)
        getSemesters(apiService, forceRefresh = true)
        getUnits(apiService, forceRefresh = true)
        getPaperCategories(apiService, forceRefresh = true)
        getAttachmentRoles(apiService, forceRefresh = true)
        val me = getCurrentUser(apiService, forceRefresh = true)
        if (me?.role == "PARENT") {
            getBoundChildren(apiService, forceRefresh = true)
        }
    }

    suspend fun awaitPendingBackgroundRefreshes() {
        bgJobs.values.toList().forEach { runCatching { it.join() } }
    }

    fun invalidateCurrentUser() = cache.invalidateCurrentUser()
    fun invalidateBoundChildren() = cache.invalidateBoundChildren()
    fun markNoteListDirty() = cache.markNoteListDirty()
    fun consumeNoteListDirty(): Boolean = cache.consumeNoteListDirty()

    fun clear(clearDisk: Boolean = false) {
        bgJobs.values.forEach { it.cancel() }
        bgJobs.clear()
        synchronized(hydrateLock) {
            cache.clear()
            lastHydratedScope = null
            if (clearDisk) {
                diskCache?.clearAll()
            }
        }
    }
}

/**
 * 全局共享会话级元数据仓库：支持 Stale-While-Revalidate 磁盘快照与并发单飞去重。
 */
object SessionMetadataRepository {
    private val core = SessionMetadataRepoCore()

    fun init(context: Context) {
        val appCtx = context.applicationContext
        val tm = ApiClient.getTokenManager(appCtx)
        core.bindDiskCache(StorageDirs.metadataCacheDir(appCtx)) {
            OfflineMetadataDiskCache.buildScopeKey(
                serverId = tm.getActiveServerIdSync() ?: tm.getCachedAnchorServerIdSync(),
                userId = tm.getUserIdSync() ?: tm.getCachedAnchorUserIdSync()
            )
        }
    }

    suspend fun getStages(apiService: ApiService, forceRefresh: Boolean = false): List<StageDto>? =
        core.getStages(apiService, forceRefresh)

    suspend fun getSemesters(apiService: ApiService, forceRefresh: Boolean = false): List<SemesterDto>? =
        core.getSemesters(apiService, forceRefresh)

    suspend fun getUnits(apiService: ApiService, forceRefresh: Boolean = false): List<UnitDto>? =
        core.getUnits(apiService, forceRefresh)

    suspend fun getPaperCategories(apiService: ApiService, forceRefresh: Boolean = false): List<PaperCategoryDto>? =
        core.getPaperCategories(apiService, forceRefresh)

    suspend fun getAttachmentRoles(apiService: ApiService, forceRefresh: Boolean = false): List<AttachmentRoleDto>? =
        core.getAttachmentRoles(apiService, forceRefresh)

    suspend fun getCurrentUser(apiService: ApiService, forceRefresh: Boolean = false): UserDto? =
        core.getCurrentUser(apiService, forceRefresh)

    suspend fun getBoundChildren(apiService: ApiService, forceRefresh: Boolean = false): List<UserDto>? =
        core.getBoundChildren(apiService, forceRefresh)

    suspend fun getSemesterSubjects(
        apiService: ApiService,
        semesterId: String,
        forceRefresh: Boolean = false
    ): List<SemesterSubjectMappingDto>? = core.getSemesterSubjects(apiService, semesterId, forceRefresh)

    suspend fun getQuestionBooks(
        apiService: ApiService,
        semesterId: String,
        subjectId: String,
        studentId: String? = null,
        forceRefresh: Boolean = false
    ): List<QuestionBookDto>? = core.getQuestionBooks(apiService, semesterId, subjectId, studentId, forceRefresh)

    suspend fun refreshAllInBackground(apiService: ApiService) = core.refreshAllInBackground(apiService)

    fun invalidateCurrentUser() = core.invalidateCurrentUser()
    fun invalidateBoundChildren() = core.invalidateBoundChildren()
    fun markNoteListDirty() = core.markNoteListDirty()
    fun consumeNoteListDirty(): Boolean = core.consumeNoteListDirty()

    fun clear(clearDisk: Boolean = false) = core.clear(clearDisk)
}
