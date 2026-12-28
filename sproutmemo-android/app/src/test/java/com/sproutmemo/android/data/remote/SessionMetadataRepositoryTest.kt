package com.sproutmemo.android.data.remote

import com.sproutmemo.android.data.local.OfflineMetadataDiskCache
import com.sproutmemo.android.data.remote.model.ApiResponse
import com.sproutmemo.android.data.remote.model.AttachmentRoleDto
import com.sproutmemo.android.data.remote.model.PaginatedData
import com.sproutmemo.android.data.remote.model.PaperCategoryDto
import com.sproutmemo.android.data.remote.model.QuestionBookDto
import com.sproutmemo.android.data.remote.model.SemesterDto
import com.sproutmemo.android.data.remote.model.SemesterSubjectMappingDto
import com.sproutmemo.android.data.remote.model.StageDto
import com.sproutmemo.android.data.remote.model.SubjectDto
import com.sproutmemo.android.data.remote.model.UnitDto
import com.sproutmemo.android.data.remote.model.UserDto
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Response
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger

class SessionMetadataRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `concurrent callers share single in-flight fetch and hit memory cache afterward`() = runBlocking {
        val cache = SessionMetadataCache()
        val fetchCount = AtomicInteger(0)
        val expected = listOf(StageDto(id = "s1", name = "小学", display_order = 1))

        val firstWave = (1..6).map {
            async {
                cache.getStages {
                    fetchCount.incrementAndGet()
                    delay(40)
                    expected
                }
            }
        }.awaitAll()

        assertEquals(1, fetchCount.get())
        firstWave.forEach { assertEquals(expected, it) }

        val cachedAgain = cache.getStages {
            fetchCount.incrementAndGet()
            expected
        }
        assertEquals(expected, cachedAgain)
        assertEquals(1, fetchCount.get())
    }

    @Test
    fun `null result does not poison cache and allows retry`() = runBlocking {
        val cache = SessionMetadataCache()
        val calls = AtomicInteger(0)

        val first = cache.getStages {
            calls.incrementAndGet()
            null
        }
        assertNull(first)
        assertEquals(1, calls.get())

        val recovered = listOf(StageDto(id = "s2", name = "初中", display_order = 2))
        val second = cache.getStages {
            calls.incrementAndGet()
            recovered
        }
        assertEquals(recovered, second)
        assertEquals(2, calls.get())
    }

    @Test
    fun `semester subjects are cached per semester and reset cleanly on clear`() = runBlocking {
        val cache = SessionMetadataCache()
        val semAFetches = AtomicInteger(0)
        val semBFetches = AtomicInteger(0)
        val mathSub = SubjectDto(subject_id = "sub-1", subject_name = "数学", display_order = 1)
        val semAMappings = listOf(
            SemesterSubjectMappingDto(
                id = "m1",
                semester_id = "sem-a",
                subject_id = "sub-1",
                subject = mathSub,
                display_order = 1
            )
        )

        assertEquals(semAMappings, cache.getSemesterSubjects("sem-a") {
            semAFetches.incrementAndGet()
            semAMappings
        })
        assertEquals(semAMappings, cache.getSemesterSubjects("sem-a") {
            semAFetches.incrementAndGet()
            semAMappings
        })
        assertEquals(emptyList<SemesterSubjectMappingDto>(), cache.getSemesterSubjects("sem-b") {
            semBFetches.incrementAndGet()
            emptyList()
        })

        assertEquals(1, semAFetches.get())
        assertEquals(1, semBFetches.get())

        cache.markNoteListDirty()
        assertTrue(cache.consumeNoteListDirty())
        assertFalse(cache.consumeNoteListDirty())

        cache.markNoteListDirty()
        cache.clear()
        assertFalse(cache.consumeNoteListDirty())

        cache.getSemesterSubjects("sem-a") {
            semAFetches.incrementAndGet()
            semAMappings
        }
        assertEquals(2, semAFetches.get())
    }

    @Test
    fun `offline cold start restores dictionaries and question books from scoped disk cache and SWR refreshes online`() = runBlocking {
        val diskRoot = tempFolder.newFolder("meta_cache")
        var currentScope: String? = OfflineMetadataDiskCache.buildScopeKey("srv-186", "u-1")
        var online = true
        var serverStageName = "小学-旧"

        fun createFakeApi(): ApiService {
            return Proxy.newProxyInstance(
                ApiService::class.java.classLoader,
                arrayOf(ApiService::class.java)
            ) { _, method, _ ->
                if (!online) throw IOException("offline")
                when (method.name) {
                    "getStages" -> Response.success(
                        ApiResponse(200, "ok", PaginatedData(items = listOf(StageDto("st-1", serverStageName, 1))))
                    )
                    "getSemesters" -> Response.success(
                        ApiResponse(200, "ok", PaginatedData(items = listOf(SemesterDto("sem-1", "小三上", "st-1"))))
                    )
                    "getUnits" -> Response.success(
                        ApiResponse(200, "ok", PaginatedData(items = listOf(UnitDto("1", "第一单元", 1))))
                    )
                    "getPaperCategories" -> Response.success(
                        ApiResponse(200, "ok", PaginatedData(items = listOf(PaperCategoryDto("DAILY_HW", "日常练习", 1))))
                    )
                    "getAttachmentRoles" -> Response.success(
                        ApiResponse(
                            200,
                            "ok",
                            PaginatedData(items = listOf(AttachmentRoleDto(1, "QUESTION", "题目", "题", "ink", true, false, 10)))
                        )
                    )
                    "getCurrentUser" -> Response.success(
                        ApiResponse(200, "ok", UserDto(id = "u-1", username = "alice", role = "STUDENT"))
                    )
                    "getSemesterSubjects" -> Response.success(
                        ApiResponse(
                            200,
                            "ok",
                            PaginatedData(
                                items = listOf(
                                    SemesterSubjectMappingDto("m-1", "sem-1", "sub-1", SubjectDto("sub-1", "数学", 1), 1)
                                )
                            )
                        )
                    )
                    "getQuestionBooks" -> Response.success(
                        ApiResponse(
                            200,
                            "ok",
                            PaginatedData(items = listOf(QuestionBookDto("b-1", "口算大通关", "u-1", "sem-1", "sub-1")))
                        )
                    )
                    else -> throw UnsupportedOperationException("Unexpected call: ${method.name}")
                }
            } as ApiService
        }

        // Boot 1 (online): populate memory & write disk snapshot
        val repo1 = SessionMetadataRepoCore()
        repo1.bindDiskCache(diskRoot) { currentScope }
        val api = createFakeApi()
        assertEquals("小学-旧", repo1.getStages(api)?.firstOrNull()?.name)
        assertEquals("小三上", repo1.getSemesters(api)?.firstOrNull()?.name)
        assertEquals("第一单元", repo1.getUnits(api)?.firstOrNull()?.name)
        assertEquals("日常练习", repo1.getPaperCategories(api)?.firstOrNull()?.name)
        assertEquals("QUESTION", repo1.getAttachmentRoles(api)?.firstOrNull()?.code)
        assertEquals("alice", repo1.getCurrentUser(api)?.username)
        assertEquals("数学", repo1.getSemesterSubjects(api, "sem-1")?.firstOrNull()?.subject?.subject_name)
        assertEquals("口算大通关", repo1.getQuestionBooks(api, "sem-1", "sub-1")?.firstOrNull()?.name)

        // Boot 2 (cold offline): fresh repo instance restores immediately from disk
        online = false
        val repo2 = SessionMetadataRepoCore()
        repo2.bindDiskCache(diskRoot) { currentScope }
        assertEquals("小学-旧", repo2.getStages(api)?.firstOrNull()?.name)
        assertEquals("小三上", repo2.getSemesters(api)?.firstOrNull()?.name)
        assertEquals("alice", repo2.getCurrentUser(api)?.username)
        assertEquals("口算大通关", repo2.getQuestionBooks(api, "sem-1", "sub-1")?.firstOrNull()?.name)
        assertEquals("日常练习", repo2.getPaperCategories(api)?.firstOrNull()?.name)
        repo2.awaitPendingBackgroundRefreshes()

        // Different scope must NOT read u-1's snapshot
        currentScope = OfflineMetadataDiskCache.buildScopeKey("srv-186", "u-2")
        val repo3 = SessionMetadataRepoCore()
        repo3.bindDiskCache(diskRoot) { currentScope }
        assertNull(repo3.getStages(api))

        // Back to u-1 online: SWR returns stale cache then updates disk in background
        currentScope = OfflineMetadataDiskCache.buildScopeKey("srv-186", "u-1")
        online = true
        serverStageName = "小学-新"
        val repo4 = SessionMetadataRepoCore()
        repo4.bindDiskCache(diskRoot) { currentScope }
        assertEquals("小学-旧", repo4.getStages(api)?.firstOrNull()?.name)
        repo4.awaitPendingBackgroundRefreshes()
        val updatedSnap = OfflineMetadataDiskCache(diskRoot).loadSnapshot(currentScope)
        assertNotNull(updatedSnap)
        assertEquals("小学-新", updatedSnap?.stages?.firstOrNull()?.name)

        // clear(clearDisk = true) wipes disk snapshot completely
        repo4.clear(clearDisk = true)
        assertNull(OfflineMetadataDiskCache(diskRoot).loadSnapshot(currentScope))
    }
}

