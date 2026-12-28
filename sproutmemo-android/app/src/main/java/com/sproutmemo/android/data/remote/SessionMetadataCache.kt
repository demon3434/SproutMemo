package com.sproutmemo.android.data.remote

import com.sproutmemo.android.data.local.OfflineMetadataSnapshot
import com.sproutmemo.android.data.remote.model.AttachmentRoleDto
import com.sproutmemo.android.data.remote.model.PaperCategoryDto
import com.sproutmemo.android.data.remote.model.QuestionBookDto
import com.sproutmemo.android.data.remote.model.SemesterDto
import com.sproutmemo.android.data.remote.model.SemesterSubjectMappingDto
import com.sproutmemo.android.data.remote.model.StageDto
import com.sproutmemo.android.data.remote.model.UnitDto
import com.sproutmemo.android.data.remote.model.UserDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import java.util.concurrent.atomic.AtomicBoolean

private class SingleFlightSlot<T> {
    private val lock = Any()
    private var hasValue = false
    private var cachedValue: T? = null
    private var inFlight: Deferred<T?>? = null
    private var generation = 0L

    fun peek(): T? = synchronized(lock) { if (hasValue) cachedValue else null }

    fun seedIfEmpty(value: T?) {
        if (value == null) return
        synchronized(lock) {
            if (!hasValue) {
                cachedValue = value
                hasValue = true
            }
        }
    }

    fun overwrite(value: T?) {
        if (value == null) return
        synchronized(lock) {
            cachedValue = value
            hasValue = true
        }
    }

    suspend fun getOrFetch(fetcher: suspend () -> T?): T? {
        val currentGen: Long
        val deferred: CompletableDeferred<T?>
        var isOwner = false

        synchronized(lock) {
            if (hasValue) return cachedValue
            val active = inFlight
            if (active != null) {
                currentGen = generation
                @Suppress("UNCHECKED_CAST")
                deferred = active as CompletableDeferred<T?>
            } else {
                currentGen = generation
                deferred = CompletableDeferred()
                inFlight = deferred
                isOwner = true
            }
        }

        if (!isOwner) return deferred.await()

        return try {
            val result = fetcher()
            synchronized(lock) {
                if (generation == currentGen) {
                    if (result != null) {
                        cachedValue = result
                        hasValue = true
                    }
                    inFlight = null
                }
            }
            deferred.complete(result)
            result
        } catch (e: Throwable) {
            synchronized(lock) {
                if (generation == currentGen) inFlight = null
            }
            deferred.completeExceptionally(e)
            throw e
        }
    }

    fun invalidate() {
        synchronized(lock) {
            generation += 1L
            hasValue = false
            cachedValue = null
            inFlight = null
        }
    }
}

class SessionMetadataCache {
    private val stagesSlot = SingleFlightSlot<List<StageDto>>()
    private val semestersSlot = SingleFlightSlot<List<SemesterDto>>()
    private val unitsSlot = SingleFlightSlot<List<UnitDto>>()
    private val paperCategoriesSlot = SingleFlightSlot<List<PaperCategoryDto>>()
    private val attachmentRolesSlot = SingleFlightSlot<List<AttachmentRoleDto>>()
    private val currentUserSlot = SingleFlightSlot<UserDto>()
    private val boundChildrenSlot = SingleFlightSlot<List<UserDto>>()

    private val mapLock = Any()
    private val semesterSubjectsSlots = mutableMapOf<String, SingleFlightSlot<List<SemesterSubjectMappingDto>>>()
    private val questionBooksSlots = mutableMapOf<String, SingleFlightSlot<List<QuestionBookDto>>>()
    private val noteListDirty = AtomicBoolean(false)

    fun hydrateFromSnapshot(snapshot: OfflineMetadataSnapshot) {
        stagesSlot.seedIfEmpty(snapshot.stages)
        semestersSlot.seedIfEmpty(snapshot.semesters)
        unitsSlot.seedIfEmpty(snapshot.units)
        paperCategoriesSlot.seedIfEmpty(snapshot.paperCategories)
        attachmentRolesSlot.seedIfEmpty(snapshot.attachmentRoles)
        currentUserSlot.seedIfEmpty(snapshot.currentUser)
        boundChildrenSlot.seedIfEmpty(snapshot.boundChildren)
        synchronized(mapLock) {
            snapshot.subjectsBySemester.forEach { (semId, list) ->
                semesterSubjectsSlots.getOrPut(semId) { SingleFlightSlot() }.seedIfEmpty(list)
            }
            snapshot.questionBooksByKey.forEach { (key, list) ->
                questionBooksSlots.getOrPut(key) { SingleFlightSlot() }.seedIfEmpty(list)
            }
        }
    }

    suspend fun getStages(forceRefresh: Boolean = false, fetcher: suspend () -> List<StageDto>?): List<StageDto>? =
        fetchWithForce(stagesSlot, forceRefresh, fetcher)

    suspend fun getSemesters(forceRefresh: Boolean = false, fetcher: suspend () -> List<SemesterDto>?): List<SemesterDto>? =
        fetchWithForce(semestersSlot, forceRefresh, fetcher)

    suspend fun getUnits(forceRefresh: Boolean = false, fetcher: suspend () -> List<UnitDto>?): List<UnitDto>? =
        fetchWithForce(unitsSlot, forceRefresh, fetcher)

    suspend fun getPaperCategories(
        forceRefresh: Boolean = false,
        fetcher: suspend () -> List<PaperCategoryDto>?
    ): List<PaperCategoryDto>? = fetchWithForce(paperCategoriesSlot, forceRefresh, fetcher)

    suspend fun getAttachmentRoles(
        forceRefresh: Boolean = false,
        fetcher: suspend () -> List<AttachmentRoleDto>?
    ): List<AttachmentRoleDto>? = fetchWithForce(attachmentRolesSlot, forceRefresh, fetcher)

    suspend fun getCurrentUser(forceRefresh: Boolean = false, fetcher: suspend () -> UserDto?): UserDto? =
        fetchWithForce(currentUserSlot, forceRefresh, fetcher)

    suspend fun getBoundChildren(forceRefresh: Boolean = false, fetcher: suspend () -> List<UserDto>?): List<UserDto>? =
        fetchWithForce(boundChildrenSlot, forceRefresh, fetcher)

    suspend fun getSemesterSubjects(
        semesterId: String,
        forceRefresh: Boolean = false,
        fetcher: suspend () -> List<SemesterSubjectMappingDto>?
    ): List<SemesterSubjectMappingDto>? {
        if (semesterId.isBlank()) return emptyList()
        val slot = synchronized(mapLock) { semesterSubjectsSlots.getOrPut(semesterId) { SingleFlightSlot() } }
        return fetchWithForce(slot, forceRefresh, fetcher)
    }

    suspend fun getQuestionBooks(
        bookKey: String,
        forceRefresh: Boolean = false,
        fetcher: suspend () -> List<QuestionBookDto>?
    ): List<QuestionBookDto>? {
        val slot = synchronized(mapLock) { questionBooksSlots.getOrPut(bookKey) { SingleFlightSlot() } }
        return fetchWithForce(slot, forceRefresh, fetcher)
    }

    fun peekStages(): List<StageDto>? = stagesSlot.peek()
    fun peekSemesters(): List<SemesterDto>? = semestersSlot.peek()
    fun peekUnits(): List<UnitDto>? = unitsSlot.peek()
    fun peekPaperCategories(): List<PaperCategoryDto>? = paperCategoriesSlot.peek()
    fun peekAttachmentRoles(): List<AttachmentRoleDto>? = attachmentRolesSlot.peek()
    fun peekCurrentUser(): UserDto? = currentUserSlot.peek()
    fun peekBoundChildren(): List<UserDto>? = boundChildrenSlot.peek()
    fun peekSemesterSubjects(semesterId: String): List<SemesterSubjectMappingDto>? =
        synchronized(mapLock) { semesterSubjectsSlots[semesterId]?.peek() }
    fun peekQuestionBooks(bookKey: String): List<QuestionBookDto>? =
        synchronized(mapLock) { questionBooksSlots[bookKey]?.peek() }

    private suspend fun <T> fetchWithForce(
        slot: SingleFlightSlot<T>,
        forceRefresh: Boolean,
        fetcher: suspend () -> T?
    ): T? {
        if (!forceRefresh) return slot.getOrFetch(fetcher)
        val fresh = fetcher()
        if (fresh != null) {
            slot.overwrite(fresh)
            return fresh
        }
        return slot.peek()
    }

    fun invalidateCurrentUser() = currentUserSlot.invalidate()
    fun invalidateBoundChildren() = boundChildrenSlot.invalidate()
    fun markNoteListDirty() { noteListDirty.set(true) }
    fun consumeNoteListDirty(): Boolean = noteListDirty.getAndSet(false)

    fun clear() {
        stagesSlot.invalidate()
        semestersSlot.invalidate()
        unitsSlot.invalidate()
        paperCategoriesSlot.invalidate()
        attachmentRolesSlot.invalidate()
        currentUserSlot.invalidate()
        boundChildrenSlot.invalidate()
        synchronized(mapLock) {
            semesterSubjectsSlots.values.forEach { it.invalidate() }
            semesterSubjectsSlots.clear()
            questionBooksSlots.values.forEach { it.invalidate() }
            questionBooksSlots.clear()
        }
        noteListDirty.set(false)
    }
}

