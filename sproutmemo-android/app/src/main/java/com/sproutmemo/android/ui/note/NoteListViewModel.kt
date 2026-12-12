package com.sproutmemo.android.ui.note

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.remote.DiagnosticLogger
import com.sproutmemo.android.data.remote.SessionMetadataRepository
import com.sproutmemo.android.data.remote.model.*
import com.sproutmemo.android.data.sync.DeleteNoteOutboxPayload
import com.sproutmemo.android.data.sync.GraceEnqueueResult
import com.sproutmemo.android.data.sync.NoteSyncManager
import com.sproutmemo.android.data.sync.OptimisticNoteOverlay
import com.sproutmemo.android.data.sync.OutboxOperationType
import com.sproutmemo.android.data.sync.OutboxPayloadCodec
import com.sproutmemo.android.data.sync.OutboxTask
import com.sproutmemo.android.data.sync.PatchNoteFieldsOutboxPayload
import com.sproutmemo.android.ui.components.SproutToastController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

internal fun resolveFilterInitKey(role: String, activeChildId: String?): String =
    if (role == "STUDENT") "STUDENT:SELF" else "PARENT:${activeChildId ?: "NONE"}"

class NoteListViewModel(application: Application) : AndroidViewModel(application) {

    private val apiService = ApiClient.getService(application)
    private val tokenManager = ApiClient.getTokenManager(application)

    private val serverNotes = MutableStateFlow<List<NoteDto>>(emptyList())
    val notes: StateFlow<List<NoteDto>> = combine(
        serverNotes,
        NoteSyncManager.pendingDeletedNoteIdsFlow,
        NoteSyncManager.optimisticPatchesFlow
    ) { list, deletedIds, overlays ->
        list.filterNot { it.id in deletedIds }.map { note -> applyOverlay(note, overlays[note.id]) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val loading = MutableStateFlow(false)
    val isRefreshing = MutableStateFlow(false)
    val page = MutableStateFlow(1)
    val totalPages = MutableStateFlow(1)
    val totalItems = MutableStateFlow(0)
    val scrollResetSeq = MutableStateFlow(0L)

    private val fetchSeq = AtomicLong(0L)
    private var fetchJob: Job? = null
    private var subjectLoadJob: Job? = null
    private var screenEnterJob: Job? = null
    private var lastInitializedFilterKey: String? = null

    val searchQuery = MutableStateFlow("")
    val selectedSubjectId = MutableStateFlow("")
    val selectedStageId = MutableStateFlow("")
    val selectedSemesterId = MutableStateFlow("")
    val selectedMastery = MutableStateFlow("")
    val selectedUnitCode = MutableStateFlow("")
    val selectedDifficulty = MutableStateFlow("")
    val sourceType = MutableStateFlow("")
    val studentId = MutableStateFlow<String?>(null)
    val boundChildren = MutableStateFlow<List<UserDto>>(emptyList())

    val stages = MutableStateFlow<List<StageDto>>(emptyList())
    val semesters = MutableStateFlow<List<SemesterDto>>(emptyList())
    val subjects = MutableStateFlow<List<SemesterSubjectMappingDto>>(emptyList())
    val systemUnits = MutableStateFlow<List<UnitDto>>(emptyList())
    val attachmentRoles = MutableStateFlow<List<AttachmentRoleDto>>(emptyList())
    val selectedNoteDetail = MutableStateFlow<NoteDto?>(null)
    val effectiveSelectedNoteDetail: StateFlow<NoteDto?> = combine(
        selectedNoteDetail,
        NoteSyncManager.pendingDeletedNoteIdsFlow,
        NoteSyncManager.optimisticPatchesFlow
    ) { detail, deletedIds, overlays ->
        if (detail == null || detail.id in deletedIds) null else applyOverlay(detail, overlays[detail.id])
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch {
            NoteSyncManager.syncCompletedEvents.collect { evt ->
                when (evt.operationType) {
                    OutboxOperationType.CREATE_NOTE -> fetchNotes(resetPage = false)
                    OutboxOperationType.DELETE_NOTE -> {
                        val delId = evt.deletedNoteId ?: evt.noteId
                        serverNotes.value = serverNotes.value.filterNot { it.id == delId }
                        if (selectedNoteDetail.value?.id == delId) selectedNoteDetail.value = null
                    }
                    OutboxOperationType.UPDATE_NOTE,
                    OutboxOperationType.PATCH_NOTE_FIELDS,
                    OutboxOperationType.ROTATE_ATTACHMENT -> {
                        evt.serverNote?.let { applyUpdatedNote(it) }
                    }
                }
            }
        }
    }

    private fun applyOverlay(note: NoteDto, overlay: OptimisticNoteOverlay?): NoteDto {
        if (overlay == null) return note
        return note.copy(
            difficulty_stars = overlay.difficultyStars ?: note.difficulty_stars,
            mastery_level = overlay.masteryLevel ?: note.mastery_level,
            exclude_from_review = overlay.excludeFromReview ?: note.exclude_from_review
        )
    }

    fun loadMetadata() {
        viewModelScope.launch { ensureMetadataLoaded() }
    }

    suspend fun ensureMetadataLoaded() {
        if (
            stages.value.isNotEmpty() &&
            semesters.value.isNotEmpty() &&
            systemUnits.value.isNotEmpty() &&
            attachmentRoles.value.isNotEmpty()
        ) {
            return
        }
        try {
            coroutineScope {
                val stageDef = async { SessionMetadataRepository.getStages(apiService) }
                val semDef = async { SessionMetadataRepository.getSemesters(apiService) }
                val unitDef = async { SessionMetadataRepository.getUnits(apiService) }
                val rolesDef = async { SessionMetadataRepository.getAttachmentRoles(apiService) }
                stageDef.await()?.let { stages.value = it }
                semDef.await()?.let { semesters.value = it }
                unitDef.await()?.let { systemUnits.value = it }
                rolesDef.await()?.let { attachmentRoles.value = it }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun onScreenEntered(role: String) {
        if (screenEnterJob?.isActive == true) return
        screenEnterJob = viewModelScope.launch {
            ensureMetadataLoaded()
            var activeChildId = studentId.value
            if (role == "PARENT" && activeChildId == null) {
                val list = SessionMetadataRepository.getBoundChildren(apiService) ?: emptyList()
                boundChildren.value = list
                activeChildId = list.firstOrNull()?.id
            }
            val initKey = resolveFilterInitKey(role, activeChildId)
            if (lastInitializedFilterKey != initKey) {
                initializeDefaultFiltersInternal(role, activeChildId, forceReinit = false)
            } else if (SessionMetadataRepository.consumeNoteListDirty()) {
                fetchNotes(resetPage = false)
            }
        }
    }

    fun onSemesterSelected(semesterId: String) {
        selectedSemesterId.value = semesterId
        selectedSubjectId.value = ""
        subjects.value = emptyList()

        subjectLoadJob?.cancel()
        subjectLoadJob = viewModelScope.launch {
            try {
                if (semesterId.isNotBlank()) {
                    subjects.value = SessionMetadataRepository.getSemesterSubjects(apiService, semesterId) ?: emptyList()
                } else {
                    val subRes = apiService.getSubjects()
                    if (subRes.isSuccessful && subRes.body()?.code == 200) {
                        subjects.value = subRes.body()?.data?.items?.map { sub ->
                            SemesterSubjectMappingDto(
                                id = "",
                                semester_id = "",
                                subject_id = sub.subject_id,
                                subject = sub,
                                display_order = sub.display_order
                            )
                        } ?: emptyList()
                    }
                }
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun setStudentIdFilter(id: String?) {
        studentId.value = id
        fetchNotes(resetPage = true)
    }

    fun fetchNotes(resetPage: Boolean = false, scrollToTop: Boolean = resetPage) {
        if (resetPage) page.value = 1
        fetchJob?.cancel()
        val token = fetchSeq.incrementAndGet()
        val showInitialLoading = notes.value.isEmpty()
        loading.value = showInitialLoading
        isRefreshing.value = !showInitialLoading

        fetchJob = viewModelScope.launch {
            val startMs = SystemClock.elapsedRealtime()
            try {
                val res = apiService.getNotes(
                    page = page.value,
                    pageSize = 10,
                    semesterId = selectedSemesterId.value.ifBlank { null },
                    subjectId = selectedSubjectId.value.ifBlank { null },
                    masteryLevel = selectedMastery.value.ifBlank { null },
                    unitCode = selectedUnitCode.value.ifBlank { null },
                    sourceType = sourceType.value.ifBlank { null },
                    difficultyStars = selectedDifficulty.value.toIntOrNull(),
                    studentId = studentId.value
                )
                val elapsedMs = SystemClock.elapsedRealtime() - startMs

                if (res.isSuccessful && res.body()?.code == 200) {
                    val paginated = res.body()?.data
                    if (paginated != null) {
                        serverNotes.value = paginated.items
                        totalPages.value = paginated.total_pages
                        totalItems.value = paginated.total
                        if (scrollToTop) {
                            scrollResetSeq.value += 1L
                        }
                        DiagnosticLogger.log(
                            "NoteList",
                            "I",
                            "getNotes page=${page.value} count=${paginated.items.size} elapsed=${elapsedMs}ms"
                        )
                    }
                }
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                if (token == fetchSeq.get()) {
                    loading.value = false
                    isRefreshing.value = false
                }
            }
        }
    }

    fun applyUpdatedNote(updatedNote: NoteDto) {
        if (selectedNoteDetail.value?.id == updatedNote.id) {
            selectedNoteDetail.value = updatedNote
        }
        serverNotes.value = serverNotes.value.map { if (it.id == updatedNote.id) updatedNote else it }
    }

    fun deleteNote(noteId: String) {
        viewModelScope.launch {
            val targetNote = serverNotes.value.firstOrNull { it.id == noteId } ?: selectedNoteDetail.value
            val title = targetNote?.question_source_name ?: targetNote?.source_paper_name ?: "错题笔记"
            if (selectedNoteDetail.value?.id == noteId) {
                selectedNoteDetail.value = null
            }
            val task = OutboxTask(
                taskId = UUID.randomUUID().toString(),
                clientRequestId = UUID.randomUUID().toString(),
                serverId = tokenManager.getActiveServerIdSync() ?: tokenManager.getCachedAnchorServerIdSync() ?: "",
                userId = tokenManager.getUserIdSync() ?: tokenManager.getCachedAnchorUserIdSync() ?: "",
                targetStudentId = targetNote?.student_id ?: "",
                operationType = OutboxOperationType.DELETE_NOTE,
                noteId = noteId,
                syncBaseTime = targetNote?.updated_at,
                payloadJson = OutboxPayloadCodec.encodeDelete(DeleteNoteOutboxPayload(noteTitle = title)),
                displayTitle = "删除 · $title"
            )
            when (val res = NoteSyncManager.enqueueAndAwaitGrace(getApplication(), task)) {
                is GraceEnqueueResult.SyncedImmediately -> {
                    serverNotes.value = serverNotes.value.filterNot { it.id == noteId }
                    SproutToastController.success("笔记已删除")
                }
                is GraceEnqueueResult.HandedOffToBackground,
                is GraceEnqueueResult.WaitingWifi -> {
                    SproutToastController.info("已加入待同步删除队列，将在联网后提交")
                }
                is GraceEnqueueResult.Conflict -> SproutToastController.warning(res.message)
                is GraceEnqueueResult.PermanentError -> SproutToastController.error(res.message)
            }
        }
    }

    fun updateNoteFields(
        noteId: String,
        difficultyStars: Float? = null,
        masteryLevel: String? = null,
        excludeFromReview: Boolean? = null,
        onSuccess: (NoteDto) -> Unit = {},
        onQueued: ((NoteDto) -> Unit)? = null,
        onError: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            val targetNote = serverNotes.value.firstOrNull { it.id == noteId } ?: selectedNoteDetail.value
            val task = OutboxTask(
                taskId = UUID.randomUUID().toString(),
                clientRequestId = UUID.randomUUID().toString(),
                serverId = tokenManager.getActiveServerIdSync() ?: tokenManager.getCachedAnchorServerIdSync() ?: "",
                userId = tokenManager.getUserIdSync() ?: tokenManager.getCachedAnchorUserIdSync() ?: "",
                targetStudentId = targetNote?.student_id ?: "",
                operationType = OutboxOperationType.PATCH_NOTE_FIELDS,
                noteId = noteId,
                syncBaseTime = targetNote?.updated_at ?: java.time.Instant.now().toString(),
                payloadJson = OutboxPayloadCodec.encodePatch(
                    PatchNoteFieldsOutboxPayload(
                        difficultyStars = difficultyStars,
                        masteryLevel = masteryLevel,
                        excludeFromReview = excludeFromReview
                    )
                ),
                displayTitle = "快捷修改 · ${targetNote?.subject_name ?: "笔记"}"
            )
            when (val res = NoteSyncManager.enqueueAndAwaitGrace(getApplication(), task)) {
                is GraceEnqueueResult.SyncedImmediately -> {
                    val updated = res.serverNote ?: applyOverlay(
                        targetNote ?: return@launch,
                        OptimisticNoteOverlay(
                            difficultyStars = difficultyStars?.toInt(),
                            masteryLevel = masteryLevel,
                            excludeFromReview = excludeFromReview
                        )
                    )
                    res.serverNote?.let { applyUpdatedNote(it) }
                    onSuccess(updated)
                }
                is GraceEnqueueResult.HandedOffToBackground,
                is GraceEnqueueResult.WaitingWifi -> {
                    val base = targetNote ?: return@launch
                    val optimistic = applyOverlay(
                        base,
                        OptimisticNoteOverlay(
                            difficultyStars = difficultyStars?.toInt(),
                            masteryLevel = masteryLevel,
                            excludeFromReview = excludeFromReview
                        )
                    )
                    (onQueued ?: onSuccess)(optimistic)
                }
                is GraceEnqueueResult.Conflict -> onError(res.message)
                is GraceEnqueueResult.PermanentError -> onError(res.message)
            }
        }
    }

    fun initializeDefaultFilters(role: String, targetStudentId: String?, forceReinit: Boolean = false) {
        viewModelScope.launch {
            ensureMetadataLoaded()
            initializeDefaultFiltersInternal(role, targetStudentId, forceReinit)
        }
    }

    private suspend fun initializeDefaultFiltersInternal(
        role: String,
        targetStudentId: String?,
        forceReinit: Boolean
    ) {
        try {
            var enrollYear: Int? = null
            var semOffset: Int? = null
            var activeChildId: String? = targetStudentId
            var profileLoaded = false

            if (role == "STUDENT") {
                val u = SessionMetadataRepository.getCurrentUser(apiService)
                profileLoaded = u != null
                enrollYear = u?.enrollment_year ?: u?.student_profile?.enrollment_year
                semOffset = u?.semester_offset ?: u?.student_profile?.semester_offset ?: 0
            } else if (role == "PARENT") {
                val list = SessionMetadataRepository.getBoundChildren(apiService)
                if (list != null) {
                    profileLoaded = true
                    boundChildren.value = list
                    activeChildId = targetStudentId ?: studentId.value ?: list.firstOrNull()?.id
                    studentId.value = activeChildId
                    val child = list.find { it.id == activeChildId }
                    enrollYear = child?.enrollment_year ?: child?.student_profile?.enrollment_year
                    semOffset = child?.semester_offset ?: child?.student_profile?.semester_offset ?: 0
                }
            } else {
                profileLoaded = true
            }

            val initKey = resolveFilterInitKey(role, activeChildId)
            if (!forceReinit && lastInitializedFilterKey == initKey) {
                SessionMetadataRepository.consumeNoteListDirty()
                fetchNotes(resetPage = true)
                return
            }
            if (profileLoaded && semesters.value.isNotEmpty()) {
                lastInitializedFilterKey = initKey
            }

            if (enrollYear != null) {
                val calculatedName = calculateCurrentSemesterName(enrollYear, semOffset ?: 0)
                val matchingSem = semesters.value.find { it.name == calculatedName }
                if (matchingSem != null) {
                    selectedSemesterId.value = matchingSem.id
                    selectedStageId.value = matchingSem.stage_id
                    onSemesterSelected(matchingSem.id)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        SessionMetadataRepository.consumeNoteListDirty()
        fetchNotes(resetPage = true)
    }

    private fun calculateCurrentSemesterName(enrollmentYear: Int, semesterOffset: Int): String {
        val now = java.util.Calendar.getInstance()
        val currentYear = now.get(java.util.Calendar.YEAR)
        val currentMonth = now.get(java.util.Calendar.MONTH) + 1 // 1-12

        var isFirstTerm = false
        var calculationYear = currentYear

        if (currentMonth >= 9) {
            isFirstTerm = true
        } else if (currentMonth == 1) {
            isFirstTerm = true
            calculationYear = currentYear - 1
        } else {
            isFirstTerm = false
            calculationYear = currentYear - 1
        }

        var termSequence = (calculationYear - enrollmentYear) * 2 + (if (isFirstTerm) 1 else 2)
        termSequence += semesterOffset

        if (termSequence < 1) termSequence = 1
        if (termSequence > 24) termSequence = 24

        val grades = mapOf(
            1 to "小一",
            2 to "小二",
            3 to "小三",
            4 to "小四",
            5 to "小五",
            6 to "小六",
            7 to "初一",
            8 to "初二",
            9 to "初三",
            10 to "高一",
            11 to "高二",
            12 to "高三"
        )

        val gradeIndex = (termSequence - 1) / 2 + 1
        val isUpper = termSequence % 2 == 1

        val gradeName = grades[gradeIndex] ?: "第${gradeIndex}学级"
        val termName = if (isUpper) "上" else "下"

        return "$gradeName$termName"
    }
}
