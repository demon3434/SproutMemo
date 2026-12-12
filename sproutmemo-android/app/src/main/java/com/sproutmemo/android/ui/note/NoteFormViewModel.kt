package com.sproutmemo.android.ui.note

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sproutmemo.android.data.local.DraftMediaStore
import com.sproutmemo.android.data.local.NoteDraftSnapshot
import com.sproutmemo.android.data.local.NoteDraftStore
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.remote.model.*
import com.sproutmemo.android.media.MediaCompressor
import com.sproutmemo.android.ui.components.LocalMediaItem
import com.sproutmemo.android.ui.components.RoleSwitchDecision
import com.sproutmemo.android.ui.components.SproutToastController
import com.sproutmemo.android.ui.components.evaluateRoleSwitch
import com.sproutmemo.android.ui.components.sortByAttachmentRole
import com.sproutmemo.android.ui.components.validateNoteElementsForSubmit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

sealed class CreateNoteState {
    object Idle : CreateNoteState()
    object Submitting : CreateNoteState()
    object Success : CreateNoteState()
    data class HandedOff(val isWaitingWifi: Boolean = false) : CreateNoteState()
    data class Conflict(val message: String) : CreateNoteState()
    data class Error(val message: String) : CreateNoteState()
}

abstract class NoteFormViewModel(
    application: Application,
    protected val autoSelectDefaults: Boolean = true,
    autoLoadInInit: Boolean = true
) : AndroidViewModel(application) {

    abstract val submitState: StateFlow<CreateNoteState>
    abstract fun submitNote()
    protected abstract fun resolveDraftScopeKey(): String?

    protected val apiService = ApiClient.getService(application)
    protected val compressor = MediaCompressor(application)
    protected val tokenManager = ApiClient.getTokenManager(application)

    val stages = MutableStateFlow<List<StageDto>>(emptyList())
    val semesters = MutableStateFlow<List<SemesterDto>>(emptyList())
    val subjects = MutableStateFlow<List<SemesterSubjectMappingDto>>(emptyList())
    val books = MutableStateFlow<List<QuestionBookDto>>(emptyList())
    val units = MutableStateFlow<List<UnitDto>>(emptyList())
    val filteredUnits = MutableStateFlow<List<UnitDto>>(emptyList())
    val paperCategories = MutableStateFlow<List<PaperCategoryDto>>(emptyList())

    val selectedStageId = MutableStateFlow("")
    val selectedSemesterId = MutableStateFlow("")
    val selectedSubjectId = MutableStateFlow("")
    val sourceType = MutableStateFlow("BOOK") // BOOK, PAPER
    val selectedQuestionSourceId = MutableStateFlow("")
    val paperCategory = MutableStateFlow("MIDTERM")
    val sourcePaperName = MutableStateFlow("")
    val selectedUnitCode = MutableStateFlow("")
    val pageNumber = MutableStateFlow("")
    val difficultyStars = MutableStateFlow(3)
    val masteryLevel = MutableStateFlow("CLUELESS")
    val inReviewPool = MutableStateFlow(true)
    val auxiliaryText = MutableStateFlow("")
    val answerText = MutableStateFlow("")
    val attachmentRoles = MutableStateFlow<List<AttachmentRoleDto>>(emptyList())
    val localMediaItems = MutableStateFlow<List<LocalMediaItem>>(emptyList())
    val selectedVideoResolution = MutableStateFlow("720p")

    val paperSuggestions = MutableStateFlow<List<QuestionBookDto>>(emptyList())
    val showSuggestions = MutableStateFlow(false)

    val hasDraftContent = MutableStateFlow(false)
    val restoredFromDraft = MutableStateFlow(false)
    protected var isHydrating = false
    protected var userModifiedForm = false
    protected var draftPersistenceSuppressed = false

    private val rotationCompressionJobs = mutableMapOf<String, Job>()
    private var autoSaveObserveJob: Job? = null
    private var draftDebounceJob: Job? = null

    init {
        if (autoLoadInInit) {
            loadMetadata(preserveExistingSelections = false)
        }
        viewModelScope.launch {
            tokenManager.videoQualityFlow.collect { quality ->
                selectedVideoResolution.value = quality
            }
        }
        viewModelScope.launch {
            combine(units, sourceType, paperCategory) { _, _, _ -> }.collect {
                updateFilteredUnits()
            }
        }
    }

    fun getDraftMediaDir(): File? {
        val scope = resolveDraftScopeKey() ?: return null
        return DraftMediaStore.getMediaDir(getApplication(), scope)
    }

    protected fun startDraftAutoSave() {
        if (autoSaveObserveJob != null) return
        val observedFlows = listOf(
            selectedStageId, selectedSemesterId, selectedSubjectId, sourceType,
            selectedQuestionSourceId, paperCategory, sourcePaperName, selectedUnitCode,
            pageNumber, difficultyStars, masteryLevel, inReviewPool,
            auxiliaryText, answerText, localMediaItems
        )
        autoSaveObserveJob = viewModelScope.launch {
            combine(observedFlows) { Unit }.drop(1).collect {
                if (!isHydrating) scheduleDraftSave()
            }
        }
    }

    protected open fun resolveDeleteAttachmentIds(): List<String> = emptyList()
    protected open fun resolveSyncBaseTime(): String = ""

    protected open fun computeHasUserContent(): Boolean {
        return userModifiedForm ||
            restoredFromDraft.value ||
            auxiliaryText.value.isNotBlank() ||
            answerText.value.isNotBlank() ||
            localMediaItems.value.isNotEmpty() ||
            pageNumber.value.isNotBlank() ||
            sourcePaperName.value.isNotBlank() ||
            difficultyStars.value != 3 ||
            masteryLevel.value != "CLUELESS" ||
            !inReviewPool.value
    }

    fun markUserModified() {
        userModifiedForm = true
        scheduleDraftSave()
    }

    protected fun scheduleDraftSave() {
        if (draftPersistenceSuppressed) return
        draftDebounceJob?.cancel()
        draftDebounceJob = viewModelScope.launch {
            delay(300L)
            persistDraftInternal()
        }
    }

    fun flushDraftNow() {
        if (draftPersistenceSuppressed) return
        draftDebounceJob?.cancel()
        persistDraftInternal()
    }

    protected fun persistDraftInternal() {
        if (draftPersistenceSuppressed) return
        val scopeKey = resolveDraftScopeKey() ?: return
        val hasContent = computeHasUserContent()
        hasDraftContent.value = hasContent
        if (!hasContent) {
            NoteDraftStore.deleteDraft(getApplication(), scopeKey)
            return
        }
        val snapshot = buildDraftSnapshot(scopeKey, hasContent = true) ?: return
        NoteDraftStore.saveDraft(getApplication(), snapshot)
    }

    protected fun buildDraftSnapshot(scopeKey: String, hasContent: Boolean): NoteDraftSnapshot? {
        return exportDraftSnapshot(scopeKey, hasContent, resolveSyncBaseTime(), resolveDeleteAttachmentIds())
    }

    protected open fun applyDraftSnapshot(snapshot: NoteDraftSnapshot) {
        isHydrating = true
        try {
            restoreFormFieldsFromSnapshot(snapshot, tokenManager.getActiveServerUrlSync())
            userModifiedForm = true
        } finally {
            isHydrating = false
        }
    }

    open fun clearDraft(suppressFutureSaves: Boolean = false) {
        if (suppressFutureSaves) draftPersistenceSuppressed = true
        draftDebounceJob?.cancel()
        val scopeKey = resolveDraftScopeKey()
        if (scopeKey != null) {
            NoteDraftStore.deleteDraft(getApplication(), scopeKey)
            DraftMediaStore.cleanupScope(getApplication(), scopeKey)
        }
        hasDraftContent.value = false
        restoredFromDraft.value = false
        userModifiedForm = false
    }

    protected fun pruneUnusedDraftMedia() {
        val scopeKey = resolveDraftScopeKey() ?: return
        val referenced = localMediaItems.value.flatMap { item ->
            listOfNotNull(item.uri, item.originalUri, item.compressedUri)
                .filter { it.scheme == "file" && !it.path.isNullOrBlank() }
                .map { it.path!! }
        }.toSet()
        DraftMediaStore.pruneUnreferencedFiles(getApplication(), scopeKey, referenced)
    }

    fun updateMediaName(index: Int, name: String) {
        val current = localMediaItems.value.toMutableList()
        if (index in current.indices) {
            current[index] = current[index].copy(name = name)
            localMediaItems.value = current
        }
    }

    fun fetchPaperSuggestions(query: String) {
        if (selectedSemesterId.value.isBlank() || selectedSubjectId.value.isBlank()) return
        viewModelScope.launch {
            try {
                val studentId = tokenManager.getUserIdSync() ?: ""
                val res = apiService.getQuestionBooks(
                    studentId = studentId,
                    semesterId = selectedSemesterId.value,
                    subjectId = selectedSubjectId.value,
                    sourceType = "PAPER",
                    categoryCode = paperCategory.value,
                    unitCode = selectedUnitCode.value.ifBlank { null },
                    nameQuery = query.trim().ifBlank { null }
                )
                if (res.isSuccessful && res.body()?.code == 200) {
                    paperSuggestions.value = res.body()?.data?.items ?: emptyList()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    protected fun loadMetadata(preserveExistingSelections: Boolean = false) {
        viewModelScope.launch { loadMetadataSuspend(preserveExistingSelections) }
    }

    protected suspend fun loadMetadataSuspend(preserveExistingSelections: Boolean = false) {
        loadFormMetadata(apiService, autoSelectDefaults, preserveExistingSelections)
    }

    fun onStageChanged(stageId: String) {
        userModifiedForm = true
        selectedStageId.value = stageId
        val filteredSems = semesters.value.filter { it.stage_id == stageId }
        if (filteredSems.isNotEmpty()) {
            selectedSemesterId.value = filteredSems[0].id
            onSemesterChanged(filteredSems[0].id)
        } else {
            selectedSemesterId.value = ""; subjects.value = emptyList(); selectedSubjectId.value = ""
            books.value = emptyList(); selectedQuestionSourceId.value = ""
        }
    }

    fun onSemesterChanged(semesterId: String) {
        userModifiedForm = true
        selectedSemesterId.value = semesterId
        if (semesterId.isBlank()) {
            subjects.value = emptyList(); selectedSubjectId.value = ""
            books.value = emptyList(); selectedQuestionSourceId.value = ""
            return
        }
        viewModelScope.launch { fetchSubjectsAndBooks(apiService, semesterId, preserveSelection = false) }
    }

    fun onSubjectChanged(subjectId: String) {
        userModifiedForm = true
        selectedSubjectId.value = subjectId
        if (subjectId.isBlank()) { books.value = emptyList(); selectedQuestionSourceId.value = ""; return }
        viewModelScope.launch { fetchBooksForSubject(apiService, selectedSemesterId.value, subjectId, preserveSelection = false) }
    }

    protected suspend fun fetchBooksForSubject(semesterId: String, subjectId: String, preserveSelection: Boolean) {
        fetchBooksForSubject(apiService, semesterId, subjectId, preserveSelection)
    }

    internal fun normalizeLocalMediaOrder() {
        val roles = attachmentRoles.value
        if (roles.isEmpty() || localMediaItems.value.size <= 1) return
        localMediaItems.value = sortByAttachmentRole(localMediaItems.value, roles) { it.roleId }
    }

    fun validateNoteElementsError(): String? = validateNoteElementsForSubmit(
        auxiliaryText.value, answerText.value, localMediaItems.value.map { it.roleId }, attachmentRoles.value
    )

    fun defaultAttachmentRoleId(): Int? =
        attachmentRoles.value.let { list -> (list.firstOrNull { it.is_default } ?: list.firstOrNull())?.id }

    fun cycleMediaRole(index: Int) {
        val current = localMediaItems.value.toMutableList()
        val roles = attachmentRoles.value
        if (index !in current.indices || roles.isEmpty()) return
        when (val decision = evaluateRoleSwitch(
            targetIndex = index,
            auxiliaryText = auxiliaryText.value,
            answerText = answerText.value,
            attachmentRoleIds = current.map { it.roleId },
            roles = roles
        )) {
            is RoleSwitchDecision.Blocked -> SproutToastController.warning(decision.message)
            is RoleSwitchDecision.Allowed -> {
                current[index] = current[index].copy(roleId = decision.nextRole.id)
                localMediaItems.value = current
                normalizeLocalMediaOrder()
                scheduleDraftSave()
            }
            null -> Unit
        }
    }

    fun addMediaItem(uri: Uri, type: String) {
        val current = localMediaItems.value.toMutableList()
        if (current.any { it.uri == uri || it.originalUri == uri }) return
        val limit = when (type) { "image" -> 9; "audio" -> 6; "video" -> 3; else -> 9 }
        if (current.count { it.type == type } >= limit) return

        val key = UUID.randomUUID().toString()
        val newItem = LocalMediaItem(
            uri = uri, type = type, roleId = defaultAttachmentRoleId(),
            localKey = key, originalUri = uri
        )
        current.add(newItem)
        localMediaItems.value = current
        normalizeLocalMediaOrder()
        scheduleDraftSave()

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val result = persistAndCompressAddedMedia(
                    context = getApplication(),
                    compressor = compressor,
                    scopeKey = resolveDraftScopeKey(),
                    sourceUri = uri,
                    type = type,
                    videoResolution = selectedVideoResolution.value
                )
                updateItemByKey(key) { old ->
                    old.copy(
                        uri = result.persistedUri,
                        originalUri = result.persistedUri,
                        size = result.persistedFile?.length() ?: old.size,
                        compressedUri = result.compressedFile?.takeIf { it.exists() }?.let { Uri.fromFile(it) } ?: old.compressedUri
                    )
                }
                persistDraftInternal()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    protected fun updateItemByKey(localKey: String, transform: (LocalMediaItem) -> LocalMediaItem) {
        val current = localMediaItems.value.toMutableList()
        val index = current.indexOfFirst { it.localKey == localKey }
        if (index != -1) {
            current[index] = transform(current[index])
            localMediaItems.value = current
        }
    }

    fun rotateMediaBy90(index: Int) {
        localMediaItems.value.getOrNull(index)?.let { updateMediaRotation(index, (it.rotation + 90f) % 360f) }
    }

    fun updateMediaRotation(index: Int, degrees: Float) {
        val current = localMediaItems.value.toMutableList()
        if (index in current.indices) {
            val old = current[index]
            val normalizedDegrees = ((degrees % 360f) + 360f) % 360f
            current[index] = old.copy(rotation = normalizedDegrees)
            localMediaItems.value = current
            scheduleDraftSave()

            if (old.type == "image" && old.id == null) {
                rotationCompressionJobs[old.localKey]?.cancel()
                rotationCompressionJobs[old.localKey] = viewModelScope.launch(Dispatchers.IO) {
                    val compressedFile = compressor.compressImage(old.uri, normalizedDegrees, getDraftMediaDir())
                    if (compressedFile != null && compressedFile.exists()) {
                        updateItemByKey(old.localKey) { it.copy(compressedUri = Uri.fromFile(compressedFile)) }
                        persistDraftInternal()
                    }
                }
            }
        }
    }

    fun applyEditedImage(index: Int, editedFileUri: Uri?, isResetToOriginal: Boolean) {
        val current = localMediaItems.value.toMutableList()
        if (index !in current.indices) return
        val old = current[index]
        val updated = applyImageEditToItem(old, editedFileUri, isResetToOriginal)
        current[index] = updated
        localMediaItems.value = current
        pruneUnusedDraftMedia()
        if (isResetToOriginal && old.id == null && old.type == "image") {
            viewModelScope.launch(Dispatchers.IO) {
                compressor.compressImage(updated.uri, 0f, getDraftMediaDir())?.takeIf { it.exists() }?.let { comp ->
                    updateItemByKey(old.localKey) { it.copy(compressedUri = Uri.fromFile(comp)) }
                    persistDraftInternal()
                }
            }
            scheduleDraftSave()
        } else {
            persistDraftInternal()
        }
    }

    fun addCapturedEditedImage(capturedUri: Uri, editedFileUri: Uri?) {
        val current = localMediaItems.value.toMutableList()
        if (current.count { it.type == "image" } >= 9) return
        val key = UUID.randomUUID().toString()
        val item = LocalMediaItem(
            uri = editedFileUri ?: capturedUri,
            type = "image",
            rotation = 0f,
            compressedUri = editedFileUri,
            size = editedFileUri?.path?.let { File(it).length() } ?: 0L,
            roleId = defaultAttachmentRoleId(),
            localKey = key,
            originalUri = capturedUri
        )
        current.add(item)
        localMediaItems.value = current
        normalizeLocalMediaOrder()
        scheduleDraftSave()

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val res = persistCapturedImageToDraft(
                    getApplication(), compressor, resolveDraftScopeKey(), getDraftMediaDir(), capturedUri, editedFileUri
                )
                updateItemByKey(key) { old ->
                    old.copy(
                        uri = res.finalUri,
                        originalUri = res.originalUri,
                        compressedUri = res.compressedUri ?: old.compressedUri,
                        size = if (res.sizeBytes > 0L) res.sizeBytes else old.size
                    )
                }
                persistDraftInternal()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    open fun removeMediaItem(index: Int) {
        val current = localMediaItems.value.toMutableList()
        if (index in current.indices) {
            current.removeAt(index)
            localMediaItems.value = current
            pruneUnusedDraftMedia()
            scheduleDraftSave()
        }
    }

    fun moveMediaItemWithinType(type: String, itemIndexInGroup: Int, direction: Int) {
        reorderMediaItemWithinType(type, itemIndexInGroup, itemIndexInGroup + direction)
    }

    fun reorderMediaItemWithinType(type: String, fromGroupIndex: Int, toGroupIndex: Int) {
        val updated = reorderItemsWithinType(localMediaItems.value, type, fromGroupIndex, toGroupIndex) ?: return
        localMediaItems.value = updated
        normalizeLocalMediaOrder()
        scheduleDraftSave()
    }

    private fun updateFilteredUnits() {
        val allUnits = units.value
        if (allUnits.isEmpty()) {
            filteredUnits.value = emptyList()
            return
        }
        val filtered = filterUnitsForSource(allUnits, sourceType.value, paperCategory.value)
        filteredUnits.value = filtered
        if (isHydrating) return
        if (filtered.isNotEmpty()) {
            if (!filtered.any { it.id == selectedUnitCode.value }) {
                selectedUnitCode.value = filtered[0].id
            }
        } else {
            selectedUnitCode.value = ""
        }
    }
}
