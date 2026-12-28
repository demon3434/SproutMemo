package com.sproutmemo.android.data.sync

import com.sproutmemo.android.data.remote.ApiService
import com.sproutmemo.android.data.remote.model.ApiResponse
import com.sproutmemo.android.data.remote.model.ChunkInitRequestDto
import com.sproutmemo.android.data.remote.model.ChunkInitResponseDto
import com.sproutmemo.android.data.remote.model.ChunkUploadResponseDto
import com.sproutmemo.android.data.remote.model.MediaCheckRequestDto
import com.sproutmemo.android.data.remote.model.MediaCheckResponseDto
import com.sproutmemo.android.data.remote.model.StagedMediaOutDto
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Response
import java.io.File
import java.lang.reflect.Proxy
import java.util.UUID

class OutboxMediaUploadHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `OutboxMediaIdPolicy enforces length bounds deterministically and stops recursive growth`() {
        val fresh = OutboxMediaIdPolicy.newClientMediaId()
        assertEquals(36, fresh.length)
        assertTrue(fresh.length <= OutboxMediaIdPolicy.MAX_CLIENT_MEDIA_ID_LENGTH)

        val valid = "valid-id-123"
        assertEquals(valid, OutboxMediaIdPolicy.normalizeClientMediaId("  $valid  "))

        val legacy82 = "${UUID.randomUUID()}_${UUID.randomUUID()}_${UUID.randomUUID().toString().take(8)}"
        val legacy86 = "${UUID.randomUUID()}_att-${UUID.randomUUID()}_${UUID.randomUUID().toString().take(8)}"
        assertEquals(82, legacy82.length)
        assertEquals(86, legacy86.length)

        val norm82a = OutboxMediaIdPolicy.normalizeClientMediaId(legacy82)
        val norm82b = OutboxMediaIdPolicy.normalizeClientMediaId(legacy82)
        val norm86 = OutboxMediaIdPolicy.normalizeClientMediaId(legacy86)
        assertEquals(64, norm82a.length)
        assertEquals(norm82a, norm82b)
        assertEquals(64, norm86.length)
        assertNotEquals(norm82a, norm86)
        assertTrue(norm82a.all { it in '0'..'9' || it in 'a'..'f' })

        val fromBlank = OutboxMediaIdPolicy.normalizeClientMediaId("   ")
        assertTrue(fromBlank.isNotBlank() && fromBlank.length <= 64)

        val longVideoName = "v".repeat(300) + ".mp4"
        val cappedName = OutboxMediaIdPolicy.normalizeOriginalName(longVideoName)
        assertEquals(OutboxMediaIdPolicy.MAX_ORIGINAL_NAME_LENGTH, cappedName.length)
        assertTrue(cappedName.endsWith(".mp4"))

        val longNoExt = "x".repeat(280)
        assertEquals(255, OutboxMediaIdPolicy.normalizeOriginalName(longNoExt).length)
        assertEquals("file", OutboxMediaIdPolicy.normalizeOriginalName("   "))

        var key = legacy82
        repeat(5) {
            key = OutboxMediaIdPolicy.resolveReEditLocalKey(key)
            assertTrue(key.isNotBlank() && key.length <= 64)
        }
        assertNotEquals(legacy82, key)
    }

    @Test
    fun `OutboxStore loadAndRecover self-heals legacy IDs and resets interrupted chunked video without false STAGED`() {
        val root = tempFolder.newFolder("outbox_recover")
        val store = OutboxStore(root)
        val videoFile = File(tempFolder.newFolder("media"), "clip.mp4").apply { writeBytes(ByteArray(4096) { 7 }) }
        val imgFile = File(videoFile.parentFile, "pic.jpg").apply { writeBytes(ByteArray(512) { 3 }) }
        val legacy82 = "${UUID.randomUUID()}_${UUID.randomUUID()}_${UUID.randomUUID().toString().take(8)}"
        val longName = "a".repeat(280) + ".mp4"

        val task = OutboxTask(
            taskId = "t-recover",
            clientRequestId = "req-recover",
            operationType = OutboxOperationType.CREATE_NOTE,
            noteId = "n-recover",
            status = OutboxTaskStatus.UPLOADING,
            mediaItems = listOf(
                OutboxMediaItem(
                    clientMediaId = "img-ok",
                    localPath = imgFile.absolutePath,
                    originalName = "pic.jpg",
                    fileType = "IMAGE",
                    fileSize = 512L,
                    stagedMediaId = "srv-img-1",
                    stageState = MediaStageState.STAGED
                ),
                OutboxMediaItem(
                    clientMediaId = legacy82,
                    localPath = videoFile.absolutePath,
                    originalName = longName,
                    fileType = "VIDEO",
                    fileSize = 4096L,
                    sha256 = "c".repeat(64),
                    uploadId = "up-1",
                    stagedMediaId = "premature-srv-id",
                    uploadedBytes = 1024L,
                    totalBytes = 4096L,
                    stageState = MediaStageState.UPLOADING
                ),
                OutboxMediaItem(
                    clientMediaId = "bad-staged-blank",
                    localPath = imgFile.absolutePath,
                    originalName = "bad.jpg",
                    fileType = "IMAGE",
                    fileSize = 512L,
                    stagedMediaId = "",
                    stageState = MediaStageState.STAGED
                )
            )
        )
        store.saveTasks(listOf(task))

        val loaded = OutboxStore(root).loadAndRecover()
        assertEquals(1, loaded.size)
        val recovered = loaded[0]
        assertEquals(OutboxTaskStatus.PENDING, recovered.status)

        val img = recovered.mediaItems[0]
        assertEquals(MediaStageState.STAGED, img.stageState)
        assertEquals("srv-img-1", img.stagedMediaId)
        assertEquals(512L, img.uploadedBytes)

        val vid = recovered.mediaItems[1]
        assertEquals(OutboxMediaIdPolicy.normalizeClientMediaId(legacy82), vid.clientMediaId)
        assertEquals(64, vid.clientMediaId.length)
        assertEquals(255, vid.originalName.length)
        assertTrue(vid.originalName.endsWith(".mp4"))
        assertEquals(MediaStageState.PENDING, vid.stageState)
        assertNull(vid.stagedMediaId)
        assertEquals("up-1", vid.uploadId)
        assertEquals("c".repeat(64), vid.sha256)
        assertTrue(vid.uploadedBytes < vid.totalBytes)
        assertTrue(recovered.hasPendingVideoUpload)
        assertEquals(4096L, recovered.totalPendingVideoBytes)

        val badImg = recovered.mediaItems[2]
        assertEquals(MediaStageState.PENDING, badImg.stageState)
        assertNull(badImg.stagedMediaId)

        val loadedAgain = OutboxStore(root).loadAndRecover()
        assertEquals(vid.clientMediaId, loadedAgain[0].mediaItems[1].clientMediaId)
        assertEquals(vid.originalName, loadedAgain[0].mediaItems[1].originalName)
    }

    @Test
    fun `MediaStageUploader normalizes legacy fields and keeps stagedMediaId null until chunk complete`() = runBlocking {
        val dir = tempFolder.newFolder("chunk_upload")
        val fileSize = (2L * 1024L * 1024L + 512L * 1024L).toInt()
        val videoFile = File(dir, "big.mp4").apply { writeBytes(ByteArray(fileSize) { (it % 251).toByte() }) }
        val legacy82 = "${UUID.randomUUID()}_${UUID.randomUUID()}_${UUID.randomUUID().toString().take(8)}"
        val longName = "v".repeat(280) + ".mp4"

        var seenCheckReq: MediaCheckRequestDto? = null
        var seenInitReq: ChunkInitRequestDto? = null
        val uploadedChunks = mutableListOf<Int>()
        val checkpoints = mutableListOf<OutboxMediaItem>()
        var completeCalled = false

        val fakeApi = Proxy.newProxyInstance(
            ApiService::class.java.classLoader,
            arrayOf(ApiService::class.java)
        ) { _, method, args ->
            when (method.name) {
                "checkMedia" -> {
                    seenCheckReq = args[0] as MediaCheckRequestDto
                    Response.success(ApiResponse(200, "ok", MediaCheckResponseDto(hit = false)))
                }
                "initChunkedUpload" -> {
                    seenInitReq = args[0] as ChunkInitRequestDto
                    Response.success(
                        ApiResponse(
                            200,
                            "ok",
                            ChunkInitResponseDto(
                                upload_id = "up-chunk-1",
                                staged_media_id = "premature-id",
                                already_staged = false,
                                received_chunks = emptyList()
                            )
                        )
                    )
                }
                "uploadMediaChunk" -> {
                    val idx = args[1] as Int
                    uploadedChunks.add(idx)
                    Response.success(
                        ApiResponse(
                            200,
                            "ok",
                            ChunkUploadResponseDto("up-chunk-1", idx, uploadedChunks.toList())
                        )
                    )
                }
                "completeChunkedUpload" -> {
                    completeCalled = true
                    Response.success(
                        ApiResponse(
                            200,
                            "ok",
                            StagedMediaOutDto(
                                staged_media_id = "final-staged-id",
                                client_media_id = seenInitReq!!.client_media_id,
                                sha256 = seenInitReq!!.sha256,
                                file_type = "VIDEO",
                                file_size = fileSize.toLong(),
                                storage_path = "2026/12/28/final.mp4",
                                status = "STAGED"
                            )
                        )
                    )
                }
                else -> throw UnsupportedOperationException("Unexpected call: ${method.name}")
            }
        } as ApiService

        val result = MediaStageUploader().stageMediaItem(
            uploadApi = fakeApi,
            targetStudentId = "stu-1",
            initialItem = OutboxMediaItem(
                clientMediaId = legacy82,
                localPath = videoFile.absolutePath,
                originalName = longName,
                fileType = "VIDEO",
                fileSize = fileSize.toLong(),
                totalBytes = fileSize.toLong()
            ),
            taskMediaDir = dir,
            transcodeVideoFn = { _, _, _ -> null },
            onItemCheckpoint = { checkpoints.add(it) }
        )

        assertNotNull(seenCheckReq)
        assertNotNull(seenInitReq)
        assertEquals(64, seenCheckReq!!.client_media_id.length)
        assertEquals(64, seenInitReq!!.client_media_id.length)
        assertTrue(seenCheckReq!!.original_name.length <= 255)
        assertTrue(seenInitReq!!.original_name.length <= 255)
        assertTrue(seenInitReq!!.original_name.endsWith(".mp4"))
        assertEquals(listOf(0, 1), uploadedChunks)
        assertTrue(completeCalled)

        val preCompleteCheckpoints = checkpoints.dropLast(1)
        assertTrue(preCompleteCheckpoints.isNotEmpty())
        preCompleteCheckpoints.forEach { cp ->
            assertNull(cp.stagedMediaId)
            assertNotEquals(MediaStageState.STAGED, cp.stageState)
        }
        assertTrue(checkpoints.any { it.uploadId == "up-chunk-1" && it.uploadedBytes < fileSize.toLong() })

        assertEquals("final-staged-id", result.stagedMediaId)
        assertEquals(MediaStageState.STAGED, result.stageState)
        assertEquals(fileSize.toLong(), result.uploadedBytes)
    }

    @Test
    fun `NoteSyncCore persists transcode localPath checkpoint before failure and cancelTask unblocks 409 force retry`() = runBlocking {
        val outboxDir = tempFolder.newFolder("outbox_durability")
        val mediaDir = File(outboxDir, "t-transcode/media").apply { mkdirs() }
        val rawFile = File(mediaDir, "raw.mp4").apply { writeBytes(ByteArray(1024) { 1 }) }
        val transcodedFile = File(mediaDir, "comp.mp4").apply { writeBytes(ByteArray(512) { 2 }) }
        var persistedPathMidRun: String? = null
        var persistedNeedsTranscodeMidRun: Boolean? = null

        val core = NoteSyncCore()
        core.configure(
            outboxRootDir = outboxDir,
            executor = object : SyncTaskExecutor {
                override suspend fun execute(task: OutboxTask, onTaskUpdated: (OutboxTask) -> Unit): TaskExecutionOutcome {
                    val updatedItem = task.mediaItems[0].copy(
                        localPath = transcodedFile.absolutePath,
                        originalName = transcodedFile.name,
                        needsTranscode = false,
                        fileSize = 512L,
                        totalBytes = 512L,
                        stageState = MediaStageState.UPLOADING
                    )
                    onTaskUpdated(task.copy(mediaItems = listOf(updatedItem)))
                    val snap = OutboxStore(outboxDir).loadAndRecover().firstOrNull { it.taskId == task.taskId }
                    persistedPathMidRun = snap?.mediaItems?.firstOrNull()?.localPath
                    persistedNeedsTranscodeMidRun = snap?.mediaItems?.firstOrNull()?.needsTranscode
                    return TaskExecutionOutcome.RetryableFailure(503, "simulated crash")
                }
            },
            isOnline = { true },
            isExtranet = { false },
            isUnmeteredWifi = { true },
            wifiOnlyVideo = { true },
            scheduleWorker = {},
            cancelWorker = {}
        )

        val enqueued = OutboxTask(
            taskId = "t-transcode",
            clientRequestId = "req-transcode",
            operationType = OutboxOperationType.CREATE_NOTE,
            noteId = "n-transcode",
            payloadJson = OutboxPayloadCodec.encodeCreate(CreateNoteOutboxPayload()),
            mediaItems = listOf(
                OutboxMediaItem(
                    clientMediaId = OutboxMediaIdPolicy.newClientMediaId(),
                    localPath = rawFile.absolutePath,
                    originalName = rawFile.name,
                    fileType = "VIDEO",
                    fileSize = 1024L,
                    needsTranscode = true,
                    totalBytes = 1024L
                )
            )
        )
        core.enqueueAndAwaitGrace(enqueued)
        assertEquals(transcodedFile.absolutePath, persistedPathMidRun)
        assertEquals(false, persistedNeedsTranscodeMidRun)

        // Simulate foreground 409 rollback followed by immediate forceOverwrite retry on the same noteId
        val conflictDir = tempFolder.newFolder("outbox_conflict")
        val conflictStore = OutboxStore(conflictDir)
        val conflictCore = NoteSyncCore()
        var attempt = 0
        conflictCore.configure(
            outboxRootDir = conflictDir,
            executor = object : SyncTaskExecutor {
                override suspend fun execute(task: OutboxTask, onTaskUpdated: (OutboxTask) -> Unit): TaskExecutionOutcome {
                    attempt++
                    return if (task.forceOverwrite) {
                        TaskExecutionOutcome.Success()
                    } else {
                        TaskExecutionOutcome.Conflict409("版本冲突")
                    }
                }
            },
            isOnline = { true },
            isExtranet = { false },
            isUnmeteredWifi = { true },
            wifiOnlyVideo = { true },
            scheduleWorker = {},
            cancelWorker = {}
        )

        val firstMediaDir = conflictStore.taskMediaDir("t-edit-1")
        File(firstMediaDir, "tmp.jpg").writeBytes(byteArrayOf(9, 9))
        val res1 = conflictCore.enqueueAndAwaitGrace(
            OutboxTask(
                taskId = "t-edit-1",
                clientRequestId = "req-edit-1",
                operationType = OutboxOperationType.UPDATE_NOTE,
                noteId = "n-shared",
                syncBaseTime = "t0",
                payloadJson = OutboxPayloadCodec.encodeUpdate(UpdateNoteOutboxPayload())
            )
        )
        assertTrue(res1 is GraceEnqueueResult.Conflict)
        conflictCore.cancelTask((res1 as GraceEnqueueResult.Conflict).taskId)
        assertFalse(conflictStore.taskDir("t-edit-1").exists())
        assertTrue(conflictCore.tasksFlow.value.isEmpty())

        val res2 = conflictCore.enqueueAndAwaitGrace(
            OutboxTask(
                taskId = "t-edit-2",
                clientRequestId = "req-edit-2",
                operationType = OutboxOperationType.UPDATE_NOTE,
                noteId = "n-shared",
                syncBaseTime = "t0",
                forceOverwrite = true,
                payloadJson = OutboxPayloadCodec.encodeUpdate(UpdateNoteOutboxPayload())
            )
        )
        assertTrue(res2 is GraceEnqueueResult.SyncedImmediately)
        assertEquals(2, attempt)
        assertTrue(conflictCore.tasksFlow.value.isEmpty())
    }
}

