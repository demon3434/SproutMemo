package com.sproutmemo.android.data.sync

import com.sproutmemo.android.data.remote.ApiService
import com.sproutmemo.android.data.remote.model.AttachmentMetaUpdateItemDto
import com.sproutmemo.android.data.remote.model.NoteCommitCreateRequestDto
import com.sproutmemo.android.data.remote.model.NoteCommitUpdateRequestDto
import com.sproutmemo.android.data.remote.model.NoteDto
import com.sproutmemo.android.data.remote.model.ReplaceStagedAttachmentItemDto
import com.sproutmemo.android.data.remote.model.RotateAttachmentRequestDto
import com.sproutmemo.android.data.remote.model.StagedAttachmentItemDto
import retrofit2.Response
import java.io.File
import java.io.IOException

sealed class TaskExecutionOutcome {
    data class Success(
        val serverNote: NoteDto? = null,
        val deletedNoteId: String? = null
    ) : TaskExecutionOutcome()

    data class Conflict409(val message: String) : TaskExecutionOutcome()
    data class Permanent400(val httpCode: Int, val message: String) : TaskExecutionOutcome()
    object AuthExpired401 : TaskExecutionOutcome()
    data class RetryableFailure(val httpCode: Int? = null, val message: String) : TaskExecutionOutcome()
}

internal interface SyncTaskExecutor {
    suspend fun execute(
        task: OutboxTask,
        onTaskUpdated: (OutboxTask) -> Unit
    ): TaskExecutionOutcome
}

internal class NetworkSyncTaskExecutor(
    private val getApi: () -> ApiService,
    private val getUploadApi: () -> ApiService,
    private val resolveTaskMediaDir: (taskId: String) -> File,
    private val transcodeVideoFn: (srcFile: File, quality: String, outDir: File) -> File?,
    private val uploader: MediaStageUploader = MediaStageUploader()
) : SyncTaskExecutor {

    override suspend fun execute(
        task: OutboxTask,
        onTaskUpdated: (OutboxTask) -> Unit
    ): TaskExecutionOutcome {
        return try {
            when (task.operationType) {
                OutboxOperationType.CREATE_NOTE -> executeCreate(task, onTaskUpdated)
                OutboxOperationType.UPDATE_NOTE -> executeUpdate(task, onTaskUpdated)
                OutboxOperationType.PATCH_NOTE_FIELDS -> executePatch(task, onTaskUpdated)
                OutboxOperationType.DELETE_NOTE -> executeDelete(task, onTaskUpdated)
                OutboxOperationType.ROTATE_ATTACHMENT -> executeRotate(task, onTaskUpdated)
            }
        } catch (e: MediaStageHttpException) {
            mapHttpFailure(e.httpCode, e.message)
        } catch (e: MediaStageMissingFileException) {
            TaskExecutionOutcome.Permanent400(400, e.message)
        } catch (e: IOException) {
            TaskExecutionOutcome.RetryableFailure(null, e.message ?: "网络连接中断")
        } catch (e: Exception) {
            TaskExecutionOutcome.RetryableFailure(null, e.message ?: "同步异常")
        }
    }

    private suspend fun stageAllMedia(
        initialTask: OutboxTask,
        onTaskUpdated: (OutboxTask) -> Unit
    ): OutboxTask {
        if (initialTask.mediaItems.isEmpty()) return initialTask
        var currentTask = initialTask
        val uploadApi = getUploadApi()
        val mediaDir = resolveTaskMediaDir(currentTask.taskId)

        val updatedList = currentTask.mediaItems.toMutableList()
        for (idx in updatedList.indices) {
            val item = updatedList[idx]
            if (!item.stagedMediaId.isNullOrBlank() && item.stageState == MediaStageState.STAGED) {
                continue
            }
            val stagedItem = uploader.stageMediaItem(
                uploadApi = uploadApi,
                targetStudentId = currentTask.targetStudentId,
                initialItem = item,
                taskMediaDir = mediaDir,
                transcodeVideoFn = transcodeVideoFn
            ) { progressItem ->
                updatedList[idx] = progressItem
                currentTask = OutboxStore.recomputeByteTotals(currentTask.copy(mediaItems = updatedList.toList()))
                onTaskUpdated(currentTask)
            }
            updatedList[idx] = stagedItem
            currentTask = OutboxStore.recomputeByteTotals(currentTask.copy(mediaItems = updatedList.toList()))
            onTaskUpdated(currentTask)
        }
        return currentTask
    }

    private suspend fun executeCreate(
        initialTask: OutboxTask,
        onTaskUpdated: (OutboxTask) -> Unit
    ): TaskExecutionOutcome {
        val stagedTask = stageAllMedia(initialTask, onTaskUpdated)
        val payload = OutboxPayloadCodec.decodeCreate(stagedTask.payloadJson)
            ?: return TaskExecutionOutcome.Permanent400(400, "本地创建任务数据损坏")

        onTaskUpdated(stagedTask.copy(status = OutboxTaskStatus.COMMITTING))
        val stagedAttachments = stagedTask.mediaItems.map { item ->
            StagedAttachmentItemDto(
                staged_media_id = item.stagedMediaId
                    ?: return TaskExecutionOutcome.RetryableFailure(null, "媒体尚未完成暂存"),
                title = item.title?.takeIf { it.isNotBlank() },
                role_id = item.roleId,
                sort_order = item.sortOrder
            )
        }
        val req = NoteCommitCreateRequestDto(
            client_request_id = stagedTask.clientRequestId,
            semester_id = payload.semesterId,
            subject_id = payload.subjectId,
            question_source_id = payload.questionSourceId?.takeIf { it.isNotBlank() },
            source_paper_name = payload.sourcePaperName?.takeIf { it.isNotBlank() },
            paper_category = payload.paperCategory?.takeIf { it.isNotBlank() },
            unit_code = payload.unitCode,
            page_number = payload.pageNumber?.takeIf { it.isNotBlank() },
            auxiliary_text = payload.auxiliaryText,
            answer_text = payload.answerText,
            difficulty_stars = payload.difficultyStars,
            mastery_level = payload.masteryLevel,
            exclude_from_review = payload.excludeFromReview,
            student_id = stagedTask.targetStudentId.takeIf { it.isNotBlank() },
            staged_attachments = stagedAttachments
        )
        val res = getApi().commitCreateNote(stagedTask.clientRequestId, req)
        return handleNoteDtoResponse(res)
    }

    private suspend fun executeUpdate(
        initialTask: OutboxTask,
        onTaskUpdated: (OutboxTask) -> Unit
    ): TaskExecutionOutcome {
        val stagedTask = stageAllMedia(initialTask, onTaskUpdated)
        val payload = OutboxPayloadCodec.decodeUpdate(stagedTask.payloadJson)
            ?: return TaskExecutionOutcome.Permanent400(400, "本地修改任务数据损坏")

        onTaskUpdated(stagedTask.copy(status = OutboxTaskStatus.COMMITTING))
        val replaceList = mutableListOf<ReplaceStagedAttachmentItemDto>()
        val newList = mutableListOf<StagedAttachmentItemDto>()
        stagedTask.mediaItems.forEach { item ->
            val sid = item.stagedMediaId
                ?: return TaskExecutionOutcome.RetryableFailure(null, "媒体尚未完成暂存")
            val repId = item.replaceAttachmentId
            if (!repId.isNullOrBlank()) {
                replaceList.add(ReplaceStagedAttachmentItemDto(attachment_id = repId, staged_media_id = sid))
            } else {
                newList.add(
                    StagedAttachmentItemDto(
                        staged_media_id = sid,
                        title = item.title?.takeIf { it.isNotBlank() },
                        role_id = item.roleId,
                        sort_order = item.sortOrder
                    )
                )
            }
        }
        val metaUpdates = payload.attachmentMetadata.map { m ->
            AttachmentMetaUpdateItemDto(
                id = m.id,
                title = m.title,
                sort_order = m.sortOrder,
                role_id = m.roleId,
                rotation = m.rotation
            )
        }
        val auxValue = if (payload.clearAuxiliaryText) "" else payload.auxiliaryText
        val ansValue = if (payload.clearAnswerText) "" else payload.answerText
        val req = NoteCommitUpdateRequestDto(
            client_request_id = stagedTask.clientRequestId,
            sync_base_time = stagedTask.syncBaseTime ?: "",
            force = stagedTask.forceOverwrite,
            semester_id = payload.semesterId,
            subject_id = payload.subjectId,
            question_source_id = payload.questionSourceId,
            source_paper_name = payload.sourcePaperName,
            paper_category = payload.paperCategory,
            unit_code = payload.unitCode,
            page_number = payload.pageNumber,
            auxiliary_text = auxValue,
            answer_text = ansValue,
            difficulty_stars = payload.difficultyStars,
            mastery_level = payload.masteryLevel,
            exclude_from_review = payload.excludeFromReview,
            delete_attachment_ids = payload.deleteAttachmentIds,
            attachment_metadata = metaUpdates,
            staged_attachments = newList,
            replace_staged_attachments = replaceList
        )
        val res = getApi().commitUpdateNote(stagedTask.noteId, stagedTask.clientRequestId, req)
        return handleNoteDtoResponse(res)
    }

    private suspend fun executePatch(
        task: OutboxTask,
        onTaskUpdated: (OutboxTask) -> Unit
    ): TaskExecutionOutcome {
        val payload = OutboxPayloadCodec.decodePatch(task.payloadJson)
            ?: return TaskExecutionOutcome.Permanent400(400, "本地快捷修改数据损坏")
        onTaskUpdated(task.copy(status = OutboxTaskStatus.COMMITTING))
        val req = NoteCommitUpdateRequestDto(
            client_request_id = task.clientRequestId,
            sync_base_time = task.syncBaseTime ?: "",
            force = task.forceOverwrite,
            difficulty_stars = payload.difficultyStars,
            mastery_level = payload.masteryLevel,
            exclude_from_review = payload.excludeFromReview
        )
        val res = getApi().commitUpdateNote(task.noteId, task.clientRequestId, req)
        return handleNoteDtoResponse(res)
    }

    private suspend fun executeDelete(
        task: OutboxTask,
        onTaskUpdated: (OutboxTask) -> Unit
    ): TaskExecutionOutcome {
        onTaskUpdated(task.copy(status = OutboxTaskStatus.COMMITTING))
        val res = getApi().deleteNote(task.noteId, idempotencyKey = task.clientRequestId)
        if (res.isSuccessful && (res.body()?.code ?: 200) == 200) {
            return TaskExecutionOutcome.Success(deletedNoteId = task.noteId)
        }
        if (res.code() == 404) {
            // 已删除则视为幂等成功
            return TaskExecutionOutcome.Success(deletedNoteId = task.noteId)
        }
        return mapHttpFailure(res.code(), MediaStageUploader.extractErrorMessage(res, "删除笔记失败 (${res.code()})"))
    }

    private suspend fun executeRotate(
        task: OutboxTask,
        onTaskUpdated: (OutboxTask) -> Unit
    ): TaskExecutionOutcome {
        val payload = OutboxPayloadCodec.decodeRotate(task.payloadJson)
            ?: return TaskExecutionOutcome.Permanent400(400, "本地旋转任务数据损坏")
        onTaskUpdated(task.copy(status = OutboxTaskStatus.COMMITTING))
        val res = getApi().commitRotateAttachment(
            id = task.noteId,
            attachmentId = payload.attachmentId,
            idempotencyKey = task.clientRequestId,
            body = RotateAttachmentRequestDto(angle = payload.angle, client_request_id = task.clientRequestId)
        )
        return handleNoteDtoResponse(res)
    }

    private fun handleNoteDtoResponse(res: Response<com.sproutmemo.android.data.remote.model.ApiResponse<NoteDto>>): TaskExecutionOutcome {
        if (res.isSuccessful && res.body()?.code == 200 && res.body()?.data != null) {
            return TaskExecutionOutcome.Success(serverNote = res.body()!!.data)
        }
        val code = res.body()?.code?.takeIf { !res.isSuccessful || it != 200 } ?: res.code()
        val msg = res.body()?.msg ?: MediaStageUploader.extractErrorMessage(res, "请求失败 ($code)")
        return mapHttpFailure(code, msg)
    }

    private fun mapHttpFailure(httpCode: Int, message: String): TaskExecutionOutcome {
        return when (httpCode) {
            401 -> TaskExecutionOutcome.AuthExpired401
            409 -> TaskExecutionOutcome.Conflict409(message)
            400, 403, 404, 422 -> TaskExecutionOutcome.Permanent400(httpCode, message)
            else -> TaskExecutionOutcome.RetryableFailure(httpCode, message)
        }
    }
}
