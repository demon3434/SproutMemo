package com.sproutmemo.android.ui.note

import com.sproutmemo.android.data.remote.ApiService
import com.sproutmemo.android.data.remote.SessionMetadataRepository

internal suspend fun NoteFormViewModel.loadFormMetadata(
    apiService: ApiService,
    autoSelectDefaults: Boolean,
    preserveExistingSelections: Boolean
) {
    try {
        val bundle = fetchBaseMetadataBundle(apiService)
        bundle.stages?.let { list ->
            stages.value = list
            if (!preserveExistingSelections && autoSelectDefaults && list.isNotEmpty() && selectedStageId.value.isBlank()) {
                selectedStageId.value = list[0].id
            }
        }
        bundle.semesters?.let { semesters.value = it }
        bundle.units?.let { list ->
            units.value = list
            if (!preserveExistingSelections && autoSelectDefaults && list.isNotEmpty() && selectedUnitCode.value.isBlank()) {
                selectedUnitCode.value = list[0].id
            }
        }
        bundle.paperCategories?.let { list ->
            paperCategories.value = list
            if (!preserveExistingSelections && autoSelectDefaults && list.isNotEmpty() && paperCategory.value.isBlank()) {
                paperCategory.value = list[0].code
            }
        }
        bundle.roles?.let { roles ->
            attachmentRoles.value = roles
            val defId = defaultAttachmentRoleId()
            if (defId != null && localMediaItems.value.any { it.roleId == null }) {
                localMediaItems.value = localMediaItems.value.map {
                    if (it.roleId == null) it.copy(roleId = defId) else it
                }
            }
            normalizeLocalMediaOrder()
        }

        if (preserveExistingSelections) {
            val semId = selectedSemesterId.value
            if (semId.isNotBlank()) {
                fetchSubjectsAndBooks(apiService, semId, preserveSelection = true)
            }
            return
        }
        if (!autoSelectDefaults) return

        val studentProfile = fetchTargetStudentProfile(apiService)
        if (semesters.value.isNotEmpty() && selectedSemesterId.value.isBlank()) {
            val targetSem = if (studentProfile != null) {
                val name = calculateCurrentSemesterName(studentProfile.enrollment_year, studentProfile.semester_offset)
                semesters.value.find { it.name == name } ?: semesters.value[0]
            } else {
                semesters.value[0]
            }
            selectedStageId.value = targetSem.stage_id
            selectedSemesterId.value = targetSem.id
            fetchSubjectsAndBooks(apiService, targetSem.id, preserveSelection = false)
        } else if (selectedSemesterId.value.isNotBlank()) {
            fetchSubjectsAndBooks(apiService, selectedSemesterId.value, preserveSelection = true)
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

internal suspend fun NoteFormViewModel.fetchSubjectsAndBooks(
    apiService: ApiService,
    semesterId: String,
    preserveSelection: Boolean
) {
    try {
        val list = SessionMetadataRepository.getSemesterSubjects(apiService, semesterId) ?: return
        subjects.value = list
        val targetSubjectId = when {
            preserveSelection && selectedSubjectId.value.isNotBlank() -> selectedSubjectId.value
            list.isNotEmpty() -> list[0].subject_id
            else -> ""
        }
        if (targetSubjectId.isNotBlank()) {
            selectedSubjectId.value = targetSubjectId
            fetchBooksForSubject(apiService, semesterId, targetSubjectId, preserveSelection)
        } else {
            selectedSubjectId.value = ""
            books.value = emptyList()
            selectedQuestionSourceId.value = ""
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

internal suspend fun NoteFormViewModel.fetchBooksForSubject(
    apiService: ApiService,
    semesterId: String,
    subjectId: String,
    preserveSelection: Boolean
) {
    try {
        val list = SessionMetadataRepository.getQuestionBooks(
            apiService = apiService,
            semesterId = semesterId,
            subjectId = subjectId
        ) ?: return
        books.value = list
        if (preserveSelection && selectedQuestionSourceId.value.isNotBlank()) return
        selectedQuestionSourceId.value = if (list.isNotEmpty()) list[0].id else ""
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

