package com.sproutmemo.android.ui.note

import android.content.Context
import android.net.Uri
import com.sproutmemo.android.data.local.DraftMediaSnapshot
import com.sproutmemo.android.data.local.DraftMediaStore
import com.sproutmemo.android.data.local.NoteDraftSnapshot
import com.sproutmemo.android.data.local.StorageDirs
import com.sproutmemo.android.data.remote.ApiService
import com.sproutmemo.android.data.remote.SessionMetadataRepository
import com.sproutmemo.android.data.remote.model.AttachmentRoleDto
import com.sproutmemo.android.data.remote.model.PaperCategoryDto
import com.sproutmemo.android.data.remote.model.SemesterDto
import com.sproutmemo.android.data.remote.model.StageDto
import com.sproutmemo.android.data.remote.model.StudentProfileDto
import com.sproutmemo.android.data.remote.model.UnitDto
import com.sproutmemo.android.media.MediaCompressor
import com.sproutmemo.android.ui.components.LocalMediaItem
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.util.Calendar
import java.util.UUID

/**
 * 根据学生入学年份与学期偏移量推算当前学期名称（如 "小三下"）。
 */
internal fun calculateCurrentSemesterName(enrollmentYear: Int, semesterOffset: Int = 0): String {
    val now = Calendar.getInstance()
    val currentYear = now.get(Calendar.YEAR)
    val currentMonth = now.get(Calendar.MONTH) + 1

    val isFirstTerm: Boolean
    val calculationYear: Int
    if (currentMonth >= 9) {
        isFirstTerm = true
        calculationYear = currentYear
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
        1 to "小一", 2 to "小二", 3 to "小三",
        4 to "小四", 5 to "小五", 6 to "小六",
        7 to "初一", 8 to "初二", 9 to "初三",
        10 to "高一", 11 to "高二", 12 to "高三"
    )

    val gradeIndex = (termSequence - 1) / 2 + 1
    val isUpper = termSequence % 2 == 1
    val gradeName = grades[gradeIndex] ?: "第${gradeIndex}学级"
    val termName = if (isUpper) "上" else "下"
    return "$gradeName$termName"
}

/**
 * 按来源类型（BOOK/PAPER）与试卷分类过滤可选章节单元列表。
 */
internal fun filterUnitsForSource(
    allUnits: List<UnitDto>,
    sourceType: String,
    paperCategory: String
): List<UnitDto> {
    if (allUnits.isEmpty()) return emptyList()
    if (sourceType == "BOOK") return allUnits
    return when (paperCategory) {
        "DAILY_HW" -> allUnits
        "UNIT_TEST" -> allUnits.filter {
            val idNum = it.id.toIntOrNull()
            idNum != null && (idNum <= 12 || idNum == 999)
        }
        "MIDTERM" -> allUnits.filter { it.id == "101" }
        "FINAL" -> allUnits.filter { it.id == "102" }
        "OTHER" -> allUnits.filter { it.id == "999" }
        else -> allUnits
    }
}

internal fun LocalMediaItem.toDraftSnapshot(): DraftMediaSnapshot {
    return DraftMediaSnapshot(
        localKey = localKey,
        id = id,
        uriString = uri.toString(),
        originalUriString = originalUri?.toString(),
        compressedUriString = compressedUri?.toString(),
        remoteStoragePath = remoteStoragePath,
        type = type,
        rotation = rotation,
        name = name,
        size = size,
        roleId = roleId,
        isReplacedRemote = isReplacedRemote
    )
}

internal fun DraftMediaSnapshot.toLocalMediaItem(activeServerUrl: String = ""): LocalMediaItem? {
    if (uriString.isBlank() && remoteStoragePath.isNullOrBlank()) return null
    val resolvedRemoteUri = if (!remoteStoragePath.isNullOrBlank() && activeServerUrl.isNotBlank()) {
        Uri.parse(
            com.sproutmemo.android.data.remote.ApiClient.buildFullAttachmentUrl(
                activeServerUrl,
                remoteStoragePath
            )
        )
    } else null

    val effectiveUri = when {
        isReplacedRemote && uriString.isNotBlank() -> Uri.parse(uriString)
        resolvedRemoteUri != null -> resolvedRemoteUri
        else -> Uri.parse(uriString)
    }
    val effectiveOriginalUri = resolvedRemoteUri
        ?: originalUriString?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }

    return LocalMediaItem(
        uri = effectiveUri,
        type = type,
        rotation = rotation,
        name = name,
        compressedUri = compressedUriString?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) },
        id = id,
        size = size,
        roleId = roleId,
        localKey = localKey.ifBlank { UUID.randomUUID().toString() },
        originalUri = effectiveOriginalUri,
        isReplacedRemote = isReplacedRemote,
        remoteStoragePath = remoteStoragePath
    )
}

internal fun resolveOrCompressMediaFile(
    context: Context,
    compressor: MediaCompressor,
    item: LocalMediaItem,
    videoResolution: String,
    outputDir: File?
): File? {
    return when (item.type) {
        "image" -> {
            val cUri = item.compressedUri
            if (cUri != null && cUri.scheme == "file" && item.rotation % 360f == 0f) {
                val file = File(cUri.path ?: "")
                if (file.exists() && file.length() > 0L) file else compressor.compressImage(item.uri, item.rotation, outputDir)
            } else {
                compressor.compressImage(item.uri, item.rotation, outputDir)
            }
        }
        "video" -> {
            val cUri = item.compressedUri
            if (cUri != null && cUri.scheme == "file") {
                val file = File(cUri.path ?: "")
                if (file.exists() && file.length() > 0L) file else compressor.compressVideo(item.uri, videoResolution, outputDir)
            } else {
                compressor.compressVideo(item.uri, videoResolution, outputDir)
            }
        }
        else -> {
            val cUri = item.compressedUri
            if (cUri != null && cUri.scheme == "file") {
                val file = File(cUri.path ?: "")
                if (file.exists() && file.length() > 0L) return file
            }
            if (item.uri.scheme == "file") {
                val orig = File(item.uri.path ?: "")
                if (orig.exists() && orig.length() > 0L) return orig
            }
            val targetDir = (outputDir ?: StorageDirs.userMediaCacheDir(context)).apply { if (!exists()) mkdirs() }
            val tempFile = File(targetDir, "AUD_${System.currentTimeMillis()}.m4a")
            context.contentResolver.openInputStream(item.uri)?.use { input ->
                tempFile.outputStream().use { output -> input.copyTo(output) }
            }
            if (tempFile.exists() && tempFile.length() > 0L) tempFile else null
        }
    }
}

internal fun appendNewMediaParts(
    context: Context,
    compressor: MediaCompressor,
    items: List<LocalMediaItem>,
    videoResolution: String,
    outputDir: File?,
    defaultRoleId: Int?,
    parts: MutableList<MultipartBody.Part>
) {
    val uploadedItems = mutableListOf<LocalMediaItem>()
    items.forEach { item ->
        val compressedFile = resolveOrCompressMediaFile(context, compressor, item, videoResolution, outputDir)
        if (compressedFile != null && compressedFile.exists()) {
            val (partName, mimeType) = when (item.type) {
                "video" -> Pair("videos", "video/mp4")
                "audio" -> Pair("audios", "audio/aac")
                else -> Pair("images", "image/jpeg")
            }
            val reqBody = compressedFile.asRequestBody(mimeType.toMediaTypeOrNull())
            parts.add(MultipartBody.Part.createFormData(partName, compressedFile.name, reqBody))
            uploadedItems.add(item)
        }
    }
    listOf(
        Triple("image", "image_titles", "image_role_ids"),
        Triple("audio", "audio_titles", "audio_role_ids"),
        Triple("video", "video_titles", "video_role_ids")
    ).forEach { (type, titleKey, roleKey) ->
        uploadedItems.filter { it.type == type }.forEach { item ->
            parts.add(MultipartBody.Part.createFormData(titleKey, item.name))
            (item.roleId ?: defaultRoleId)?.let { rId ->
                parts.add(MultipartBody.Part.createFormData(roleKey, rId.toString()))
            }
        }
    }
}

internal suspend fun fetchTargetStudentProfile(apiService: ApiService): StudentProfileDto? {
    val user = SessionMetadataRepository.getCurrentUser(apiService) ?: return null
    if (user.role == "STUDENT") {
        return user.student_profile ?: StudentProfileDto(
            user.enrollment_year ?: 2024, user.semester_offset ?: 0
        )
    }
    if (user.role == "PARENT") {
        val child = user.bound_students?.firstOrNull()
            ?: SessionMetadataRepository.getBoundChildren(apiService)?.firstOrNull()
            ?: return null
        return child.student_profile ?: StudentProfileDto(
            child.enrollment_year ?: 2024, child.semester_offset ?: 0
        )
    }
    return null
}

internal data class PersistedMediaResult(
    val persistedFile: File?,
    val persistedUri: Uri,
    val compressedFile: File?
)

internal fun persistAndCompressAddedMedia(
    context: Context,
    compressor: MediaCompressor,
    scopeKey: String?,
    sourceUri: Uri,
    type: String,
    videoResolution: String
): PersistedMediaResult {
    val mediaDir = scopeKey?.let { DraftMediaStore.getMediaDir(context, it) }
    val persistedFile = scopeKey?.let {
        DraftMediaStore.persistToDraftMedia(context, it, sourceUri, type, "ORIG")
    }
    val persistedUri = persistedFile?.let { Uri.fromFile(it) } ?: sourceUri
    val compressedFile: File? = when (type) {
        "image" -> compressor.compressImage(persistedUri, 0f, mediaDir)
        "video" -> compressor.compressVideo(persistedUri, videoResolution, mediaDir)
        "audio" -> {
            if (persistedFile != null && persistedFile.exists() && persistedFile.length() > 0L) {
                persistedFile
            } else {
                val targetDir = (mediaDir ?: StorageDirs.userMediaCacheDir(context)).apply { if (!exists()) mkdirs() }
                val tempFile = File(targetDir, "AUD_${System.currentTimeMillis()}.m4a")
                context.contentResolver.openInputStream(persistedUri)?.use { input ->
                    tempFile.outputStream().use { output -> input.copyTo(output) }
                }
                if (tempFile.exists() && tempFile.length() > 0L) tempFile else null
            }
        }
        else -> null
    }
    return PersistedMediaResult(persistedFile, persistedUri, compressedFile)
}

internal fun NoteFormViewModel.exportDraftSnapshot(
    scopeKey: String,
    hasContent: Boolean,
    syncBaseTime: String,
    deleteIds: List<String>
): NoteDraftSnapshot {
    return NoteDraftSnapshot(
        scopeKey = scopeKey,
        selectedStageId = selectedStageId.value,
        selectedSemesterId = selectedSemesterId.value,
        selectedSubjectId = selectedSubjectId.value,
        sourceType = sourceType.value,
        selectedQuestionSourceId = selectedQuestionSourceId.value,
        paperCategory = paperCategory.value,
        sourcePaperName = sourcePaperName.value,
        selectedUnitCode = selectedUnitCode.value,
        pageNumber = pageNumber.value,
        difficultyStars = difficultyStars.value,
        masteryLevel = masteryLevel.value,
        inReviewPool = inReviewPool.value,
        auxiliaryText = auxiliaryText.value,
        answerText = answerText.value,
        syncBaseTime = syncBaseTime,
        mediaItems = localMediaItems.value.map { it.toDraftSnapshot() },
        deleteAttachmentIds = deleteIds,
        hasUserContent = hasContent,
        updatedAt = System.currentTimeMillis()
    )
}

internal fun NoteFormViewModel.restoreFormFieldsFromSnapshot(snapshot: NoteDraftSnapshot, activeServerUrl: String = "") {
    selectedStageId.value = snapshot.selectedStageId
    selectedSemesterId.value = snapshot.selectedSemesterId
    selectedSubjectId.value = snapshot.selectedSubjectId
    sourceType.value = snapshot.sourceType.ifBlank { "BOOK" }
    selectedQuestionSourceId.value = snapshot.selectedQuestionSourceId
    paperCategory.value = snapshot.paperCategory.ifBlank { "MIDTERM" }
    sourcePaperName.value = snapshot.sourcePaperName
    selectedUnitCode.value = snapshot.selectedUnitCode
    pageNumber.value = snapshot.pageNumber
    difficultyStars.value = snapshot.difficultyStars
    masteryLevel.value = snapshot.masteryLevel.ifBlank { "CLUELESS" }
    inReviewPool.value = snapshot.inReviewPool
    auxiliaryText.value = snapshot.auxiliaryText
    answerText.value = snapshot.answerText
    localMediaItems.value = snapshot.mediaItems.mapNotNull { it.toLocalMediaItem(activeServerUrl) }
}

internal data class BaseMetadataBundle(
    val stages: List<StageDto>?,
    val semesters: List<SemesterDto>?,
    val units: List<UnitDto>?,
    val paperCategories: List<PaperCategoryDto>?,
    val roles: List<AttachmentRoleDto>?
)

internal suspend fun fetchBaseMetadataBundle(apiService: ApiService): BaseMetadataBundle = coroutineScope {
    val stagesDef = async { SessionMetadataRepository.getStages(apiService) }
    val semsDef = async { SessionMetadataRepository.getSemesters(apiService) }
    val unitsDef = async { SessionMetadataRepository.getUnits(apiService) }
    val catsDef = async { SessionMetadataRepository.getPaperCategories(apiService) }
    val rolesDef = async { SessionMetadataRepository.getAttachmentRoles(apiService) }
    BaseMetadataBundle(
        stages = stagesDef.await(),
        semesters = semsDef.await(),
        units = unitsDef.await(),
        paperCategories = catsDef.await(),
        roles = rolesDef.await()
    )
}

internal fun appendReplacementImageParts(
    context: Context,
    compressor: MediaCompressor,
    items: List<LocalMediaItem>,
    videoResolution: String,
    outputDir: File?,
    parts: MutableList<MultipartBody.Part>
) {
    items.filter { it.id != null && it.isReplacedRemote }.forEach { item ->
        val file = resolveOrCompressMediaFile(context, compressor, item, videoResolution, outputDir)
        if (file != null && file.exists()) {
            parts.add(MultipartBody.Part.createFormData("replace_attachment_ids", item.id!!))
            val reqBody = file.asRequestBody("image/jpeg".toMediaTypeOrNull())
            parts.add(MultipartBody.Part.createFormData("replace_images", file.name, reqBody))
        }
    }
}

internal data class CapturedImagePersistResult(
    val finalUri: Uri,
    val originalUri: Uri,
    val compressedUri: Uri?,
    val sizeBytes: Long
)

internal fun persistCapturedImageToDraft(
    context: Context,
    compressor: MediaCompressor,
    scopeKey: String?,
    mediaDir: File?,
    capturedUri: Uri,
    editedFileUri: Uri?
): CapturedImagePersistResult {
    val persistedOrig = scopeKey?.let {
        DraftMediaStore.persistToDraftMedia(context, it, capturedUri, "image", "ORIG")
    }
    val origUri = persistedOrig?.let { Uri.fromFile(it) } ?: capturedUri
    val editedFile = editedFileUri?.path?.let { File(it) }?.takeIf { it.exists() }
    val finalCompFile = editedFile ?: compressor.compressImage(origUri, 0f, mediaDir)
    val finalUri = editedFileUri ?: origUri
    val sizeBytes = editedFile?.length() ?: persistedOrig?.length() ?: 0L
    DraftMediaStore.deleteOwnedFileIfExists(context, capturedUri)
    return CapturedImagePersistResult(
        finalUri = finalUri,
        originalUri = origUri,
        compressedUri = finalCompFile?.takeIf { it.exists() }?.let { Uri.fromFile(it) },
        sizeBytes = sizeBytes
    )
}

internal fun applyImageEditToItem(
    old: LocalMediaItem,
    editedFileUri: Uri?,
    isResetToOriginal: Boolean
): LocalMediaItem {
    if (isResetToOriginal) {
        val orig = old.originalUri ?: old.uri
        return old.copy(
            uri = orig,
            rotation = 0f,
            compressedUri = null,
            isReplacedRemote = false,
            size = if (orig.scheme == "file") File(orig.path ?: "").length() else old.size
        )
    }
    if (editedFileUri == null) return old
    val editedFile = File(editedFileUri.path ?: "")
    return old.copy(
        uri = editedFileUri,
        compressedUri = editedFileUri,
        rotation = 0f,
        originalUri = old.originalUri ?: old.uri,
        size = if (editedFile.exists()) editedFile.length() else old.size,
        isReplacedRemote = (old.id != null)
    )
}

internal fun reorderItemsWithinType(
    current: List<LocalMediaItem>,
    type: String,
    fromGroupIndex: Int,
    toGroupIndex: Int
): List<LocalMediaItem>? {
    if (fromGroupIndex == toGroupIndex) return null
    val absoluteIndices = current.indices.filter { current[it].type == type }
    if (fromGroupIndex !in absoluteIndices.indices || toGroupIndex !in absoluteIndices.indices) return null
    val result = current.toMutableList()
    val groupItems = absoluteIndices.map { result[it] }.toMutableList()
    val moved = groupItems.removeAt(fromGroupIndex)
    groupItems.add(toGroupIndex, moved)
    absoluteIndices.forEachIndexed { idx, absIdx -> result[absIdx] = groupItems[idx] }
    return result
}





