package com.sproutmemo.android.ui.note

import android.app.Application
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.sproutmemo.android.data.local.NoteDraftSnapshot
import com.sproutmemo.android.data.local.NoteDraftStore
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.remote.SessionMetadataRepository
import com.sproutmemo.android.data.remote.model.NoteDto
import com.sproutmemo.android.data.sync.GraceEnqueueResult
import com.sproutmemo.android.data.sync.NoteSyncManager
import com.sproutmemo.android.data.sync.OutboxPayloadCodec
import com.sproutmemo.android.data.sync.OutboxProgressSnapshot
import com.sproutmemo.android.ui.components.LocalMediaItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NoteEditViewModel(application: Application) : NoteFormViewModel(
    application = application,
    autoSelectDefaults = false,
    autoLoadInInit = false
) {
    private val _submitState = MutableStateFlow<CreateNoteState>(CreateNoteState.Idle)
    override val submitState: StateFlow<CreateNoteState> = _submitState

    private val _graceProgress = MutableStateFlow<OutboxProgressSnapshot?>(null)
    val graceProgress: StateFlow<OutboxProgressSnapshot?> = _graceProgress.asStateFlow()

    val noteId = MutableStateFlow("")
    val syncBaseTime = MutableStateFlow("")
    val deleteAttachmentIds = mutableListOf<String>()
    val hasRestoredEditDraft = MutableStateFlow(false)

    private var loadedNoteId: String? = null
    private var loadedOutboxTaskId: String? = null
    private var loadedTargetStudentId: String? = null
    private var initialServerSnapshot: NoteDraftSnapshot? = null
    private var manualHandoffSignal: CompletableDeferred<Unit>? = null

    override fun resolveDraftScopeKey(): String? {
        val id = noteId.value.takeIf { it.isNotBlank() } ?: return null
        val serverKey = NoteDraftStore.buildServerDraftKey(
            tokenManager.getActiveServerIdSync(),
            tokenManager.getActiveServerUrlSync()
        )
        val userId = tokenManager.getUserIdSync() ?: "anon"
        return "edit_${serverKey}_${userId}_$id"
    }

    override fun resolveDeleteAttachmentIds(): List<String> = deleteAttachmentIds.toList()
    override fun resolveSyncBaseTime(): String = syncBaseTime.value

    override fun computeHasUserContent(): Boolean {
        val scopeKey = resolveDraftScopeKey() ?: return false
        if (hasRestoredEditDraft.value) return true
        val baseline = initialServerSnapshot ?: return false
        val current = buildDraftSnapshot(scopeKey, hasContent = true) ?: return false
        return current.copy(updatedAt = 0L) != baseline.copy(updatedAt = 0L)
    }

    override fun applyDraftSnapshot(snapshot: NoteDraftSnapshot) {
        super.applyDraftSnapshot(snapshot)
        deleteAttachmentIds.clear()
        deleteAttachmentIds.addAll(snapshot.deleteAttachmentIds)
        syncBaseTime.value = snapshot.syncBaseTime
    }

    override fun clearDraft(suppressFutureSaves: Boolean) {
        hasRestoredEditDraft.value = false
        super.clearDraft(suppressFutureSaves)
    }

    fun clearSubmitState() {
        _submitState.value = CreateNoteState.Idle
    }

    fun requestManualHandoff() {
        manualHandoffSignal?.complete(Unit)
    }

    fun loadNote(targetNoteId: String, forceServerReload: Boolean = false, outboxTaskId: String? = null) {
        if (!forceServerReload && loadedNoteId == targetNoteId && noteId.value == targetNoteId && outboxTaskId == loadedOutboxTaskId) {
            return
        }
        noteId.value = targetNoteId
        loadedNoteId = targetNoteId
        loadedOutboxTaskId = outboxTaskId
        draftPersistenceSuppressed = false

        viewModelScope.launch {
            if (!forceServerReload && !outboxTaskId.isNullOrBlank()) {
                val outboxTask = NoteSyncManager.getTaskById(outboxTaskId)
                val upPayload = outboxTask?.let { OutboxPayloadCodec.decodeUpdate(it.payloadJson) }
                if (outboxTask != null && upPayload != null) {
                    isHydrating = true
                    try {
                        loadedTargetStudentId = outboxTask.targetStudentId
                        syncBaseTime.value = outboxTask.syncBaseTime ?: ""
                        selectedStageId.value = upPayload.stageId
                        selectedSemesterId.value = upPayload.semesterId ?: ""
                        selectedSubjectId.value = upPayload.subjectId ?: ""
                        sourceType.value = upPayload.sourceType.ifBlank { "BOOK" }
                        selectedQuestionSourceId.value = upPayload.questionSourceId ?: ""
                        paperCategory.value = upPayload.paperCategory ?: "MIDTERM"
                        sourcePaperName.value = upPayload.sourcePaperName ?: ""
                        selectedUnitCode.value = (upPayload.unitCode ?: 999).toString()
                        pageNumber.value = upPayload.pageNumber ?: ""
                        difficultyStars.value = (upPayload.difficultyStars ?: 3f).toInt()
                        masteryLevel.value = upPayload.masteryLevel ?: "CLUELESS"
                        inReviewPool.value = !(upPayload.excludeFromReview ?: false)
                        auxiliaryText.value = if (upPayload.clearAuxiliaryText) "" else upPayload.auxiliaryText.orEmpty()
                        answerText.value = if (upPayload.clearAnswerText) "" else upPayload.answerText.orEmpty()
                        deleteAttachmentIds.clear()
                        deleteAttachmentIds.addAll(upPayload.deleteAttachmentIds)
                        localMediaItems.value = NoteOutboxMapper.outboxMediaToLocalItems(outboxTask, upPayload)
                        loadMetadataSuspend(preserveExistingSelections = true)
                        if (selectedSemesterId.value.isNotBlank()) {
                            subjects.value = SessionMetadataRepository.getSemesterSubjects(apiService, selectedSemesterId.value)
                                ?: emptyList()
                            if (selectedSubjectId.value.isNotBlank()) {
                                fetchBooksForSubject(selectedSemesterId.value, selectedSubjectId.value, preserveSelection = true)
                            }
                        }
                    } finally {
                        isHydrating = false
                    }
                    startDraftAutoSave()
                    return@launch
                }
            }

            val scopeKey = resolveDraftScopeKey()
            val draft = if (!forceServerReload && scopeKey != null) {
                NoteDraftStore.loadDraft(getApplication(), scopeKey)
            } else null

            if (draft != null) {
                applyDraftSnapshot(draft)
                hasRestoredEditDraft.value = true
                hasDraftContent.value = true
                isHydrating = true
                try {
                    loadMetadataSuspend(preserveExistingSelections = true)
                } finally {
                    isHydrating = false
                }
                startDraftAutoSave()
                return@launch
            }

            isHydrating = true
            try {
                loadMetadataSuspend(preserveExistingSelections = true)
                val res = apiService.getNoteDetail(targetNoteId)
                if (res.isSuccessful && res.body()?.code == 200) {
                    val note = res.body()?.data ?: return@launch
                    applyServerNote(note)
                    scopeKey?.let { key ->
                        initialServerSnapshot = buildDraftSnapshot(key, hasContent = true)?.copy(updatedAt = 0L)
                    }
                    hasRestoredEditDraft.value = false
                    hasDraftContent.value = false
                    userModifiedForm = false
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                isHydrating = false
            }
            startDraftAutoSave()
        }
    }

    private suspend fun applyServerNote(note: NoteDto) {
        loadedTargetStudentId = note.student_id
        selectedStageId.value = note.stage_id
        selectedSemesterId.value = note.semester_id
        subjects.value = SessionMetadataRepository.getSemesterSubjects(apiService, note.semester_id) ?: emptyList()
        selectedSubjectId.value = note.subject_id
        fetchBooksForSubject(note.semester_id, note.subject_id, preserveSelection = true)

        sourceType.value = note.source_type
        selectedQuestionSourceId.value = note.question_source_id ?: ""
        paperCategory.value = note.paper_category ?: "MIDTERM"
        sourcePaperName.value = note.source_paper_name ?: ""
        selectedUnitCode.value = note.unit_code ?: ""
        pageNumber.value = note.page_number ?: ""
        difficultyStars.value = note.difficulty_stars
        masteryLevel.value = note.mastery_level
        inReviewPool.value = note.in_review_pool
        auxiliaryText.value = note.auxiliary_text ?: ""
        answerText.value = note.answer_text ?: ""

        val items = note.attachments.sortedBy { it.display_order }.map { att ->
            val fullUrl = ApiClient.getFullAttachmentUrl(getApplication(), att.storage_path)
            val parsedUri = Uri.parse(fullUrl)
            LocalMediaItem(
                uri = parsedUri,
                type = when (att.file_type?.uppercase()) {
                    "VIDEO" -> "video"
                    "AUDIO" -> "audio"
                    else -> "image"
                },
                name = att.title ?: "",
                id = att.id,
                size = att.file_size,
                roleId = att.role_id ?: att.role?.id ?: defaultAttachmentRoleId(),
                localKey = "att-${att.id}",
                originalUri = parsedUri,
                remoteStoragePath = att.storage_path
            )
        }
        localMediaItems.value = items
        normalizeLocalMediaOrder()
        deleteAttachmentIds.clear()
        syncBaseTime.value = note.updated_at ?: ""
        noteId.value = note.id
    }

    fun discardDraftAndReloadFromServer() {
        val id = noteId.value
        if (id.isBlank()) return
        clearDraft()
        loadedOutboxTaskId = null
        loadNote(id, forceServerReload = true, outboxTaskId = null)
    }

    override fun removeMediaItem(index: Int) {
        val current = localMediaItems.value.toMutableList()
        if (index in current.indices) {
            val removed = current.removeAt(index)
            localMediaItems.value = current
            removed.id?.let { id ->
                if (id !in deleteAttachmentIds) deleteAttachmentIds.add(id)
            }
            pruneUnusedDraftMedia()
            scheduleDraftSave()
        }
    }

    override fun submitNote() = submitNote(force = false)

    fun submitNote(force: Boolean) {
        if (_submitState.value is CreateNoteState.Submitting) return
        val fieldError = validateFields()
        if (fieldError != null) {
            _submitState.value = CreateNoteState.Error(fieldError)
            return
        }
        validateNoteElementsError()?.let { err ->
            _submitState.value = CreateNoteState.Error(err)
            return
        }

        val handoffSignal = CompletableDeferred<Unit>()
        manualHandoffSignal = handoffSignal
        _graceProgress.value = null
        _submitState.value = CreateNoteState.Submitting

        viewModelScope.launch {
            try {
                val existingTaskId = loadedOutboxTaskId
                val wasNewTask = existingTaskId.isNullOrBlank()
                val task = withContext(Dispatchers.IO) {
                    NoteOutboxMapper.buildUpdateOutboxTask(
                        context = getApplication(),
                        editVm = this@NoteEditViewModel,
                        compressor = compressor,
                        force = force,
                        targetStudentIdHint = loadedTargetStudentId,
                        existingTaskId = existingTaskId
                    )
                }

                when (val result = NoteSyncManager.enqueueAndAwaitGrace(
                    context = getApplication(),
                    task = task,
                    onProgress = { snap -> _graceProgress.value = snap },
                    manualHandoffSignal = handoffSignal
                )) {
                    is GraceEnqueueResult.SyncedImmediately -> {
                        clearDraft(suppressFutureSaves = true)
                        _submitState.value = CreateNoteState.Success
                    }
                    is GraceEnqueueResult.HandedOffToBackground -> {
                        clearDraft(suppressFutureSaves = true)
                        _submitState.value = CreateNoteState.HandedOff(isWaitingWifi = false)
                    }
                    is GraceEnqueueResult.WaitingWifi -> {
                        clearDraft(suppressFutureSaves = true)
                        _submitState.value = CreateNoteState.HandedOff(isWaitingWifi = true)
                    }
                    is GraceEnqueueResult.Conflict -> {
                        if (wasNewTask) NoteSyncManager.cancelTask(getApplication(), result.taskId)
                        _submitState.value = CreateNoteState.Conflict(result.message)
                    }
                    is GraceEnqueueResult.PermanentError -> {
                        if (wasNewTask) NoteSyncManager.cancelTask(getApplication(), result.taskId)
                        _submitState.value = CreateNoteState.Error(result.message)
                    }
                }
            } catch (e: Exception) {
                _submitState.value = CreateNoteState.Error("保存失败: ${e.localizedMessage}")
            } finally {
                _graceProgress.value = null
                manualHandoffSignal = null
            }
        }
    }

    private fun validateFields(): String? {
        if (selectedStageId.value.isBlank()) return "请选择学习阶段"
        if (selectedSemesterId.value.isBlank()) return "请选择学期"
        if (selectedSubjectId.value.isBlank()) return "请选择学科"
        if (sourceType.value == "BOOK") {
            if (selectedQuestionSourceId.value.isBlank()) return "请选择关联的已存习题册"
            if (selectedUnitCode.value.isBlank()) return "请选择章节单元"
            if (pageNumber.value.isBlank()) return "请输入页码"
            if (!pageNumber.value.any { it.isDigit() }) return "页码格式不正确，必须包含数字数值"
        } else {
            if (paperCategory.value.isBlank()) return "请选择试卷分类"
            if (selectedUnitCode.value.isBlank()) return "请选择章节单元"
            if (sourcePaperName.value.isBlank()) return "请输入自定义来源/试卷名称"
        }
        return null
    }
}
