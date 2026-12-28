package com.sproutmemo.android.ui.note

import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import com.sproutmemo.android.data.local.TokenManager
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.remote.SessionMetadataRepository
import com.sproutmemo.android.data.remote.model.UserDto
import com.sproutmemo.android.data.sync.CreateNoteOutboxPayload
import com.sproutmemo.android.data.sync.ExistingAttachmentMetaPayload
import com.sproutmemo.android.data.sync.MediaStageState
import com.sproutmemo.android.data.sync.NoteSyncManager
import com.sproutmemo.android.data.sync.OutboxMediaIdPolicy
import com.sproutmemo.android.data.sync.OutboxMediaItem
import com.sproutmemo.android.data.sync.OutboxOperationType
import com.sproutmemo.android.data.sync.OutboxPayloadCodec
import com.sproutmemo.android.data.sync.OutboxTask
import com.sproutmemo.android.data.sync.UpdateNoteOutboxPayload
import com.sproutmemo.android.media.MediaCompressor
import com.sproutmemo.android.ui.components.LocalMediaItem
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

internal object NoteOutboxMapper {
    private val gson = Gson()

    suspend fun resolveTargetStudentId(context: Context, form: NoteFormViewModel, explicitStudentId: String? = null): String {
        if (!explicitStudentId.isNullOrBlank()) return explicitStudentId
        val tm = ApiClient.getTokenManager(context)
        val role = tm.getUserRoleSync()
        if (role == "PARENT") {
            val cachedChild = runCatching {
                SessionMetadataRepository.getBoundChildren(ApiClient.getService(context))?.firstOrNull()?.id
            }.getOrNull()
            if (!cachedChild.isNullOrBlank()) return cachedChild
            val boundJson = tm.boundStudentsJsonFlow.value
            if (!boundJson.isNullOrBlank()) {
                val parsed = runCatching { gson.fromJson(boundJson, Array<UserDto>::class.java)?.firstOrNull()?.id }.getOrNull()
                if (!parsed.isNullOrBlank()) return parsed
            }
        }
        return tm.getUserIdSync() ?: tm.getCachedAnchorUserIdSync() ?: ""
    }

    suspend fun buildCreateOutboxTask(
        context: Context,
        form: NoteFormViewModel,
        compressor: MediaCompressor,
        existingTaskId: String?,
        existingNoteId: String?
    ): OutboxTask {
        val tm = ApiClient.getTokenManager(context)
        val taskId = existingTaskId ?: UUID.randomUUID().toString()
        val noteId = existingNoteId ?: UUID.randomUUID().toString()
        val targetStudentId = resolveTargetStudentId(context, form)
        val mediaItems = buildNewOrReplacedOutboxMedia(
            context = context,
            compressor = compressor,
            taskId = taskId,
            items = form.localMediaItems.value,
            defaultRoleId = form.defaultAttachmentRoleId(),
            targetVideoQuality = form.selectedVideoResolution.value
        )

        val subjectName = form.subjects.value
            .firstOrNull { it.subject_id == form.selectedSubjectId.value }
            ?.subject?.subject_name ?: ""
        val bookName = form.books.value
            .firstOrNull { it.id == form.selectedQuestionSourceId.value }
            ?.name ?: ""
        val unitName = form.units.value
            .firstOrNull { it.id == form.selectedUnitCode.value }
            ?.name ?: ""
        val semesterName = form.semesters.value
            .firstOrNull { it.id == form.selectedSemesterId.value }
            ?.name ?: ""

        val payload = CreateNoteOutboxPayload(
            semesterId = form.selectedSemesterId.value,
            semesterName = semesterName,
            stageId = form.selectedStageId.value,
            subjectId = form.selectedSubjectId.value,
            subjectName = subjectName,
            sourceType = form.sourceType.value,
            questionSourceId = if (form.sourceType.value == "BOOK") form.selectedQuestionSourceId.value else null,
            questionSourceName = bookName,
            paperCategory = if (form.sourceType.value == "PAPER") form.paperCategory.value else null,
            sourcePaperName = if (form.sourceType.value == "PAPER") form.sourcePaperName.value.trim() else null,
            unitCode = form.selectedUnitCode.value.toIntOrNull() ?: 999,
            unitName = unitName,
            pageNumber = if (form.sourceType.value == "BOOK") form.pageNumber.value.trim() else null,
            auxiliaryText = form.auxiliaryText.value.trim().ifBlank { null },
            answerText = form.answerText.value.trim().ifBlank { null },
            difficultyStars = form.difficultyStars.value.toFloat(),
            masteryLevel = form.masteryLevel.value,
            excludeFromReview = !form.inReviewPool.value
        )
        val sourceTitle = if (payload.sourceType == "PAPER") {
            payload.sourcePaperName.orEmpty().ifBlank { "试卷错题" }
        } else {
            bookName.ifBlank { "习题册" }
        }
        val title = listOfNotNull(subjectName.takeIf { it.isNotBlank() }, sourceTitle).joinToString(" · ")

        return OutboxTask(
            taskId = taskId,
            clientRequestId = UUID.randomUUID().toString(),
            serverId = tm.getActiveServerIdSync() ?: tm.getCachedAnchorServerIdSync() ?: "",
            userId = tm.getUserIdSync() ?: tm.getCachedAnchorUserIdSync() ?: "",
            targetStudentId = targetStudentId,
            operationType = OutboxOperationType.CREATE_NOTE,
            noteId = noteId,
            syncBaseTime = null,
            payloadJson = OutboxPayloadCodec.encodeCreate(payload),
            mediaItems = mediaItems,
            displayTitle = title.ifBlank { "新建错题" }
        )
    }

    suspend fun buildUpdateOutboxTask(
        context: Context,
        editVm: NoteEditViewModel,
        compressor: MediaCompressor,
        force: Boolean,
        targetStudentIdHint: String?,
        existingTaskId: String?
    ): OutboxTask {
        val tm = ApiClient.getTokenManager(context)
        val taskId = existingTaskId ?: UUID.randomUUID().toString()
        val targetStudentId = resolveTargetStudentId(context, editVm, targetStudentIdHint)
        val defaultRoleId = editVm.defaultAttachmentRoleId()

        val allItems = editVm.localMediaItems.value
        val existingMeta = mutableListOf<ExistingAttachmentMetaPayload>()
        allItems.forEachIndexed { idx, item ->
            if (item.id != null) {
                existingMeta.add(
                    ExistingAttachmentMetaPayload(
                        id = item.id,
                        title = item.name,
                        sortOrder = idx,
                        roleId = item.roleId ?: defaultRoleId,
                        rotation = if (item.isReplacedRemote) 0 else ((item.rotation.toInt() % 360) + 360) % 360,
                        remoteUrl = (item.originalUri ?: item.uri).toString(),
                        fileType = item.type.uppercase()
                    )
                )
            }
        }

        val itemsToUpload = allItems.mapIndexedNotNull { idx, item ->
            if (item.id == null || item.isReplacedRemote) idx to item else null
        }
        val outboxMedia = itemsToUpload.mapNotNull { (idx, item) ->
            materialiseOneMedia(
                context = context,
                compressor = compressor,
                taskId = taskId,
                item = item,
                sortOrder = idx,
                replaceAttachmentId = if (item.isReplacedRemote) item.id else null,
                defaultRoleId = defaultRoleId,
                targetVideoQuality = editVm.selectedVideoResolution.value
            )
        }

        val auxTrimmed = editVm.auxiliaryText.value.trim()
        val ansTrimmed = editVm.answerText.value.trim()
        val subjectName = editVm.subjects.value
            .firstOrNull { it.subject_id == editVm.selectedSubjectId.value }
            ?.subject?.subject_name ?: ""
        val bookName = editVm.books.value
            .firstOrNull { it.id == editVm.selectedQuestionSourceId.value }
            ?.name ?: ""
        val payload = UpdateNoteOutboxPayload(
            semesterId = editVm.selectedSemesterId.value,
            semesterName = editVm.semesters.value.firstOrNull { it.id == editVm.selectedSemesterId.value }?.name ?: "",
            stageId = editVm.selectedStageId.value,
            subjectId = editVm.selectedSubjectId.value,
            subjectName = subjectName,
            sourceType = editVm.sourceType.value,
            questionSourceId = if (editVm.sourceType.value == "BOOK") editVm.selectedQuestionSourceId.value else "",
            questionSourceName = bookName,
            sourcePaperName = if (editVm.sourceType.value == "PAPER") editVm.sourcePaperName.value.trim() else "",
            paperCategory = if (editVm.sourceType.value == "PAPER") editVm.paperCategory.value else null,
            unitCode = editVm.selectedUnitCode.value.toIntOrNull() ?: 999,
            unitName = editVm.units.value.firstOrNull { it.id == editVm.selectedUnitCode.value }?.name ?: "",
            pageNumber = if (editVm.sourceType.value == "BOOK") editVm.pageNumber.value.trim() else "",
            auxiliaryText = auxTrimmed.ifBlank { null },
            answerText = ansTrimmed.ifBlank { null },
            clearAuxiliaryText = auxTrimmed.isEmpty(),
            clearAnswerText = ansTrimmed.isEmpty(),
            difficultyStars = editVm.difficultyStars.value.toFloat(),
            masteryLevel = editVm.masteryLevel.value,
            excludeFromReview = !editVm.inReviewPool.value,
            deleteAttachmentIds = editVm.deleteAttachmentIds.toList(),
            attachmentMetadata = existingMeta
        )
        val sourceTitle = if (editVm.sourceType.value == "PAPER") {
            editVm.sourcePaperName.value.trim().ifBlank { "试卷修改" }
        } else {
            bookName.ifBlank { "编辑错题" }
        }
        return OutboxTask(
            taskId = taskId,
            clientRequestId = UUID.randomUUID().toString(),
            serverId = tm.getActiveServerIdSync() ?: tm.getCachedAnchorServerIdSync() ?: "",
            userId = tm.getUserIdSync() ?: tm.getCachedAnchorUserIdSync() ?: "",
            targetStudentId = targetStudentId,
            operationType = OutboxOperationType.UPDATE_NOTE,
            noteId = editVm.noteId.value,
            syncBaseTime = editVm.syncBaseTime.value.ifBlank { null },
            forceOverwrite = force,
            payloadJson = OutboxPayloadCodec.encodeUpdate(payload),
            mediaItems = outboxMedia,
            displayTitle = listOfNotNull(subjectName.takeIf { it.isNotBlank() }, sourceTitle).joinToString(" · ")
                .ifBlank { "编辑错题" }
        )
    }

    private fun buildNewOrReplacedOutboxMedia(
        context: Context,
        compressor: MediaCompressor,
        taskId: String,
        items: List<LocalMediaItem>,
        defaultRoleId: Int?,
        targetVideoQuality: String
    ): List<OutboxMediaItem> {
        return items.mapIndexedNotNull { idx, item ->
            materialiseOneMedia(
                context = context,
                compressor = compressor,
                taskId = taskId,
                item = item,
                sortOrder = idx,
                replaceAttachmentId = null,
                defaultRoleId = defaultRoleId,
                targetVideoQuality = targetVideoQuality
            )
        }
    }

    private fun materialiseOneMedia(
        context: Context,
        compressor: MediaCompressor,
        taskId: String,
        item: LocalMediaItem,
        sortOrder: Int,
        replaceAttachmentId: String?,
        defaultRoleId: Int?,
        targetVideoQuality: String
    ): OutboxMediaItem? {
        val taskDir = NoteSyncManager.allocateTaskMediaDir(context, taskId)
        val mediaType = item.type.uppercase()
        var needsTranscode = false

        val finalFile: File = when (item.type.lowercase()) {
            "image" -> {
                val compressedFile = item.compressedUri?.path?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                if (compressedFile != null && (item.id != null || item.rotation % 360f == 0f)) {
                    NoteSyncManager.copyFileIntoTaskMedia(context, taskId, compressedFile)
                } else {
                    val comp = compressor.compressImage(item.uri, item.rotation, taskDir)
                    if (comp != null && comp.exists() && comp.length() > 0L) {
                        comp
                    } else {
                        copyUriToTaskDir(context, item.uri, taskDir, "IMG_${UUID.randomUUID()}.jpg")
                    }
                }
            }
            "video" -> {
                val compressedFile = item.compressedUri?.path?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                if (compressedFile != null) {
                    NoteSyncManager.copyFileIntoTaskMedia(context, taskId, compressedFile)
                } else {
                    needsTranscode = true
                    val rawFile = (item.originalUri ?: item.uri).path?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                    if (rawFile != null) {
                        NoteSyncManager.copyFileIntoTaskMedia(context, taskId, rawFile)
                    } else {
                        copyUriToTaskDir(context, item.uri, taskDir, "VID_${UUID.randomUUID()}.mp4")
                    }
                }
            }
            else -> {
                val existingAudio = (item.compressedUri ?: item.uri).path?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                if (existingAudio != null) {
                    NoteSyncManager.copyFileIntoTaskMedia(context, taskId, existingAudio)
                } else {
                    copyUriToTaskDir(context, item.uri, taskDir, "AUD_${UUID.randomUUID()}.m4a")
                }
            }
        } ?: return null

        val len = finalFile.length()
        return OutboxMediaItem(
            clientMediaId = OutboxMediaIdPolicy.newClientMediaId(),
            localPath = finalFile.absolutePath,
            originalName = OutboxMediaIdPolicy.normalizeOriginalName(finalFile.name),
            fileType = mediaType,
            fileSize = len,
            title = item.name.takeIf { it.isNotBlank() },
            roleId = item.roleId ?: defaultRoleId,
            sortOrder = sortOrder,
            replaceAttachmentId = replaceAttachmentId,
            needsTranscode = needsTranscode,
            targetVideoQuality = if (needsTranscode) targetVideoQuality else null,
            totalBytes = len,
            stageState = MediaStageState.PENDING
        )
    }

    private fun copyUriToTaskDir(context: Context, uri: Uri, taskDir: File, fallbackName: String): File? {
        val out = File(taskDir, fallbackName)
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(out).use { output -> input.copyTo(output, bufferSize = 65_536) }
            }
            out.takeIf { it.exists() && it.length() > 0L }
        } catch (_: Exception) {
            runCatching { out.delete() }
            null
        }
    }

    fun outboxMediaToLocalItems(
        task: OutboxTask,
        updatePayload: UpdateNoteOutboxPayload? = null
    ): List<LocalMediaItem> {
        val replacedIds = task.mediaItems.mapNotNull { it.replaceAttachmentId }.toSet()
        val combined = mutableListOf<Pair<Int, LocalMediaItem>>()
        updatePayload?.attachmentMetadata?.forEach { meta ->
            val repMedia = if (meta.id in replacedIds) {
                task.mediaItems.firstOrNull { it.replaceAttachmentId == meta.id }
            } else null
            val uri = repMedia?.let { Uri.fromFile(File(it.localPath)) }
                ?: Uri.parse(meta.remoteUrl ?: "")
            val typeStr = when (meta.fileType?.uppercase()) {
                "VIDEO" -> "video"
                "AUDIO" -> "audio"
                else -> "image"
            }
            combined.add(
                (meta.sortOrder ?: 0) to LocalMediaItem(
                    uri = uri,
                    type = typeStr,
                    rotation = if (repMedia != null) 0f else meta.rotation.toFloat(),
                    name = meta.title ?: "",
                    id = meta.id,
                    size = repMedia?.fileSize ?: 0L,
                    roleId = meta.roleId,
                    localKey = "att-${meta.id}",
                    originalUri = uri,
                    isReplacedRemote = repMedia != null
                )
            )
        }
        task.mediaItems.filter { it.replaceAttachmentId.isNullOrBlank() }.forEach { m ->
            val fUri = Uri.fromFile(File(m.localPath))
            combined.add(
                m.sortOrder to LocalMediaItem(
                    uri = fUri,
                    type = m.fileType.lowercase(),
                    name = m.title ?: "",
                    compressedUri = if (m.needsTranscode) null else fUri,
                    size = m.fileSize,
                    roleId = m.roleId,
                    localKey = OutboxMediaIdPolicy.resolveReEditLocalKey(m.clientMediaId),
                    originalUri = fUri
                )
            )
        }
        return combined.sortedBy { it.first }.map { it.second }
    }
}
