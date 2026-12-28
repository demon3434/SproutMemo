package com.sproutmemo.android.ui.note

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.sproutmemo.android.data.local.NoteDraftStore
import com.sproutmemo.android.data.sync.GraceEnqueueResult
import com.sproutmemo.android.data.sync.NoteSyncManager
import com.sproutmemo.android.data.sync.OutboxPayloadCodec
import com.sproutmemo.android.data.sync.OutboxProgressSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NoteCreateViewModel(application: Application) : NoteFormViewModel(
    application = application,
    autoSelectDefaults = true,
    autoLoadInInit = false
) {
    private val _submitState = MutableStateFlow<CreateNoteState>(CreateNoteState.Idle)
    override val submitState: StateFlow<CreateNoteState> = _submitState

    private val _graceProgress = MutableStateFlow<OutboxProgressSnapshot?>(null)
    val graceProgress: StateFlow<OutboxProgressSnapshot?> = _graceProgress.asStateFlow()

    val editingOutboxTaskId = MutableStateFlow<String?>(null)
    private var editingOutboxNoteId: String? = null
    private var manualHandoffSignal: CompletableDeferred<Unit>? = null

    private val scopeKey: String by lazy {
        val serverKey = NoteDraftStore.buildServerDraftKey(
            tokenManager.getActiveServerIdSync(),
            tokenManager.getActiveServerUrlSync()
        )
        "create_${serverKey}_${tokenManager.getUserIdSync() ?: "anon"}"
    }

    init {
        initializeCreateForm()
    }

    override fun resolveDraftScopeKey(): String = scopeKey

    private fun initializeCreateForm() {
        val draft = NoteDraftStore.loadDraft(getApplication(), scopeKey)
        if (draft != null) {
            applyDraftSnapshot(draft)
            restoredFromDraft.value = true
            hasDraftContent.value = true
            loadMetadata(preserveExistingSelections = true)
        } else {
            loadMetadata(preserveExistingSelections = false)
        }
        startDraftAutoSave()
    }

    fun loadPendingCreateTask(taskId: String?) {
        if (taskId.isNullOrBlank()) {
            if (editingOutboxTaskId.value != null) {
                clearFormFieldsAndDraft()
            }
            return
        }
        if (editingOutboxTaskId.value == taskId) return
        val task = NoteSyncManager.getTaskById(taskId) ?: return
        val payload = OutboxPayloadCodec.decodeCreate(task.payloadJson) ?: return
        editingOutboxTaskId.value = task.taskId
        editingOutboxNoteId = task.noteId

        isHydrating = true
        try {
            selectedStageId.value = payload.stageId
            selectedSemesterId.value = payload.semesterId
            selectedSubjectId.value = payload.subjectId
            sourceType.value = payload.sourceType.ifBlank { "BOOK" }
            selectedQuestionSourceId.value = payload.questionSourceId ?: ""
            paperCategory.value = payload.paperCategory ?: "MIDTERM"
            sourcePaperName.value = payload.sourcePaperName ?: ""
            selectedUnitCode.value = payload.unitCode.toString()
            pageNumber.value = payload.pageNumber ?: ""
            difficultyStars.value = payload.difficultyStars.toInt()
            masteryLevel.value = payload.masteryLevel
            inReviewPool.value = !payload.excludeFromReview
            auxiliaryText.value = payload.auxiliaryText ?: ""
            answerText.value = payload.answerText ?: ""
            localMediaItems.value = NoteOutboxMapper.outboxMediaToLocalItems(task)
            userModifiedForm = true
        } finally {
            isHydrating = false
        }
        loadMetadata(preserveExistingSelections = true)
    }

    fun requestManualHandoff() {
        manualHandoffSignal?.complete(Unit)
    }

    override fun submitNote() {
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
                val existingTaskId = editingOutboxTaskId.value
                val wasNewTask = existingTaskId.isNullOrBlank()
                val existingNoteId = editingOutboxNoteId
                val task = withContext(Dispatchers.IO) {
                    NoteOutboxMapper.buildCreateOutboxTask(
                        context = getApplication(),
                        form = this@NoteCreateViewModel,
                        compressor = compressor,
                        existingTaskId = existingTaskId,
                        existingNoteId = existingNoteId
                    )
                }

                when (val result = NoteSyncManager.enqueueAndAwaitGrace(
                    context = getApplication(),
                    task = task,
                    onProgress = { snap -> _graceProgress.value = snap },
                    manualHandoffSignal = handoffSignal
                )) {
                    is GraceEnqueueResult.SyncedImmediately -> {
                        clearFormFieldsAndDraft()
                        _submitState.value = CreateNoteState.Success
                    }
                    is GraceEnqueueResult.HandedOffToBackground -> {
                        clearFormFieldsAndDraft()
                        _submitState.value = CreateNoteState.HandedOff(isWaitingWifi = false)
                    }
                    is GraceEnqueueResult.WaitingWifi -> {
                        clearFormFieldsAndDraft()
                        _submitState.value = CreateNoteState.HandedOff(isWaitingWifi = true)
                    }
                    is GraceEnqueueResult.Conflict -> {
                        if (wasNewTask) NoteSyncManager.cancelTask(getApplication(), result.taskId)
                        _submitState.value = CreateNoteState.Error(result.message)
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

    private fun clearFormFieldsAndDraft() {
        isHydrating = true
        try {
            auxiliaryText.value = ""
            answerText.value = ""
            pageNumber.value = ""
            sourcePaperName.value = ""
            difficultyStars.value = 3
            masteryLevel.value = "CLUELESS"
            inReviewPool.value = true
            localMediaItems.value = emptyList()
            editingOutboxTaskId.value = null
            editingOutboxNoteId = null
        } finally {
            isHydrating = false
        }
        clearDraft()
    }

    fun clearSubmitState() {
        _submitState.value = CreateNoteState.Idle
    }

    fun resetState() {
        _submitState.value = CreateNoteState.Idle
        editingOutboxTaskId.value = null
        clearFormFieldsAndDraft()
    }

    fun discardDraftAndReset() {
        clearDraft()
        editingOutboxTaskId.value = null
        editingOutboxNoteId = null
        isHydrating = true
        try {
            sourceType.value = "BOOK"
            selectedStageId.value = ""
            selectedSemesterId.value = ""
            selectedSubjectId.value = ""
            selectedQuestionSourceId.value = ""
            paperCategory.value = "MIDTERM"
            sourcePaperName.value = ""
            selectedUnitCode.value = ""
            pageNumber.value = ""
            difficultyStars.value = 3
            masteryLevel.value = "CLUELESS"
            inReviewPool.value = true
            auxiliaryText.value = ""
            answerText.value = ""
            localMediaItems.value = emptyList()
        } finally {
            isHydrating = false
        }
        loadMetadata(preserveExistingSelections = false)
    }
}
