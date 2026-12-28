package com.sproutmemo.android.data.sync

import com.sproutmemo.android.data.remote.model.NoteDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SyncGracePolicyAndManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `SyncGracePolicy thresholds and stall or extension rules match Mode 2 spec`() {
        assertEquals(
            0L,
            SyncGracePolicy.computeInitialGraceMs(false, false, OutboxOperationType.CREATE_NOTE, false, 100L)
        )
        assertEquals(
            0L,
            SyncGracePolicy.computeInitialGraceMs(true, true, OutboxOperationType.CREATE_NOTE, false, 5_000_000L)
        )
        assertEquals(
            1_500L,
            SyncGracePolicy.computeInitialGraceMs(true, false, OutboxOperationType.PATCH_NOTE_FIELDS, true, 0L)
        )
        assertEquals(
            3_000L,
            SyncGracePolicy.computeInitialGraceMs(true, false, OutboxOperationType.CREATE_NOTE, false, 500_000L)
        )
        assertEquals(
            6_000L,
            SyncGracePolicy.computeInitialGraceMs(true, false, OutboxOperationType.CREATE_NOTE, false, 5_000_000L)
        )
        assertEquals(
            10_000L,
            SyncGracePolicy.computeInitialGraceMs(true, false, OutboxOperationType.UPDATE_NOTE, false, 25_000_000L)
        )
        assertEquals(
            4_000L,
            SyncGracePolicy.computeInitialGraceMs(true, false, OutboxOperationType.CREATE_NOTE, true, 500_000L)
        )
        assertEquals(
            8_000L,
            SyncGracePolicy.computeInitialGraceMs(true, false, OutboxOperationType.CREATE_NOTE, true, 5_000_000L)
        )
        assertEquals(
            12_000L,
            SyncGracePolicy.computeInitialGraceMs(true, false, OutboxOperationType.UPDATE_NOTE, true, 25_000_000L)
        )

        assertTrue(SyncGracePolicy.shouldExtendGraceWindow(0.80f, bytesAdvancedSinceCheck = true, alreadyExtended = false))
        assertFalse(SyncGracePolicy.shouldExtendGraceWindow(0.80f, bytesAdvancedSinceCheck = true, alreadyExtended = true))
        assertFalse(SyncGracePolicy.shouldExtendGraceWindow(0.50f, bytesAdvancedSinceCheck = true, alreadyExtended = false))
        assertTrue(SyncGracePolicy.shouldBailOutOnZeroByteStall(true, 0L, 4_000L))
        assertFalse(SyncGracePolicy.shouldBailOutOnZeroByteStall(true, 1024L, 4_000L))
    }

    @Test
    fun `NoteSyncCore advances syncBaseTime across chained mutations and isolates 409 conflict`() = runBlocking {
        val outboxDir = tempFolder.newFolder("outbox_chain")
        val seenSyncTimes = mutableListOf<String?>()
        val fakeExecutor = object : SyncTaskExecutor {
            override suspend fun execute(
                task: OutboxTask,
                onTaskUpdated: (OutboxTask) -> Unit
            ): TaskExecutionOutcome {
                seenSyncTimes.add(task.syncBaseTime)
                return when (task.taskId) {
                    "t-upd-1" -> TaskExecutionOutcome.Success(
                        serverNote = NoteDto(
                            id = task.noteId,
                            student_id = "stu-1",
                            stage_id = "st-1",
                            semester_id = "sem-1",
                            subject_id = "sub-1",
                            source_type = "BOOK",
                            updated_at = "2026-12-10T10:00:00Z"
                        )
                    )
                    "t-conflict" -> TaskExecutionOutcome.Conflict409("版本冲突")
                    "t-other-note" -> TaskExecutionOutcome.Success(
                        serverNote = NoteDto(
                            id = task.noteId,
                            student_id = "stu-1",
                            stage_id = "st-1",
                            semester_id = "sem-1",
                            subject_id = "sub-1",
                            source_type = "BOOK",
                            updated_at = "2026-12-10T10:05:00Z"
                        )
                    )
                    else -> TaskExecutionOutcome.Success()
                }
            }
        }

        val core = NoteSyncCore()
        core.configure(
            outboxRootDir = outboxDir,
            executor = fakeExecutor,
            isOnline = { false }, // enqueue all before draining
            isExtranet = { false },
            isUnmeteredWifi = { true },
            wifiOnlyVideo = { true },
            scheduleWorker = {},
            cancelWorker = {}
        )

        core.enqueueAndAwaitGrace(
            OutboxTask(
                taskId = "t-upd-1",
                clientRequestId = "r1",
                operationType = OutboxOperationType.UPDATE_NOTE,
                noteId = "n-1",
                syncBaseTime = "t0",
                payloadJson = OutboxPayloadCodec.encodeUpdate(UpdateNoteOutboxPayload())
            )
        )
        core.enqueueAndAwaitGrace(
            OutboxTask(
                taskId = "t-patch-2",
                clientRequestId = "r2",
                operationType = OutboxOperationType.PATCH_NOTE_FIELDS,
                noteId = "n-1",
                syncBaseTime = "t0",
                payloadJson = OutboxPayloadCodec.encodePatch(PatchNoteFieldsOutboxPayload(difficultyStars = 5f))
            )
        )
        core.enqueueAndAwaitGrace(
            OutboxTask(
                taskId = "t-conflict",
                clientRequestId = "r3",
                operationType = OutboxOperationType.PATCH_NOTE_FIELDS,
                noteId = "n-conflict",
                syncBaseTime = "old",
                payloadJson = OutboxPayloadCodec.encodePatch(PatchNoteFieldsOutboxPayload(masteryLevel = "MASTERED"))
            )
        )
        core.enqueueAndAwaitGrace(
            OutboxTask(
                taskId = "t-other-note",
                clientRequestId = "r4",
                operationType = OutboxOperationType.PATCH_NOTE_FIELDS,
                noteId = "n-other",
                syncBaseTime = "t-x",
                payloadJson = OutboxPayloadCodec.encodePatch(PatchNoteFieldsOutboxPayload(excludeFromReview = true))
            )
        )

        // Flip online and drain
        core.configure(
            outboxRootDir = outboxDir,
            executor = fakeExecutor,
            isOnline = { true },
            isExtranet = { false },
            isUnmeteredWifi = { true },
            wifiOnlyVideo = { true },
            scheduleWorker = {},
            cancelWorker = {}
        )
        core.drainOnce()

        assertEquals(listOf("t0", "2026-12-10T10:00:00Z", "old", "t-x"), seenSyncTimes)
        assertEquals(1, core.tasksFlow.value.size)
        assertEquals("t-conflict", core.tasksFlow.value[0].taskId)
        assertEquals(OutboxTaskStatus.FAILED_CONFLICT, core.tasksFlow.value[0].status)
        assertEquals(CloudSyncStage.ATTENTION, core.cloudStateFlow.value.stage)
    }

    @Test
    fun `WAITING_WIFI skips video on cellular wakes on WiFi and manual handoff keeps upload running`() = runBlocking {
        val outboxDir = tempFolder.newFolder("outbox_wifi")
        val videoFile = File(tempFolder.newFolder("vid"), "sample.mp4").apply { writeBytes(ByteArray(1024) { 1 }) }
        var unmeteredWifi = false
        val slowGate = CompletableDeferred<Unit>()
        val completedIds = mutableListOf<String>()

        val fakeExecutor = object : SyncTaskExecutor {
            override suspend fun execute(
                task: OutboxTask,
                onTaskUpdated: (OutboxTask) -> Unit
            ): TaskExecutionOutcome {
                if (task.taskId == "t-video") {
                    slowGate.await()
                }
                completedIds.add(task.taskId)
                return TaskExecutionOutcome.Success()
            }
        }

        val core = NoteSyncCore()
        core.configure(
            outboxRootDir = outboxDir,
            executor = fakeExecutor,
            isOnline = { true },
            isExtranet = { true },
            isUnmeteredWifi = { unmeteredWifi },
            wifiOnlyVideo = { true },
            scheduleWorker = {},
            cancelWorker = {}
        )

        val videoRes = core.enqueueAndAwaitGrace(
            OutboxTask(
                taskId = "t-video",
                clientRequestId = "rv",
                operationType = OutboxOperationType.CREATE_NOTE,
                noteId = "local-v",
                payloadJson = OutboxPayloadCodec.encodeCreate(CreateNoteOutboxPayload()),
                mediaItems = listOf(
                    OutboxMediaItem("mv1", videoFile.absolutePath, "sample.mp4", "VIDEO", 1024L, needsTranscode = true)
                )
            )
        )
        assertTrue(videoRes is GraceEnqueueResult.WaitingWifi)
        assertEquals(OutboxTaskStatus.WAITING_WIFI, core.tasksFlow.value.first().status)

        // Switching to Wi-Fi wakes task; user manual handoff returns HandedOffToBackground while underlying upload finishes
        unmeteredWifi = true
        core.wakeWaitingWifiTasks()
        delay(80)
        slowGate.complete(Unit)
        delay(80)
        assertTrue("t-video" in completedIds)
        assertTrue(core.tasksFlow.value.isEmpty())

        // Test manual handoff signal does NOT cancel underlying execution
        val handoffSignal = CompletableDeferred<Unit>()
        val secondGate = CompletableDeferred<Unit>()
        val handoffCore = NoteSyncCore()
        val handoffDone = mutableListOf<String>()
        handoffCore.configure(
            outboxRootDir = tempFolder.newFolder("outbox_handoff"),
            executor = object : SyncTaskExecutor {
                override suspend fun execute(task: OutboxTask, onTaskUpdated: (OutboxTask) -> Unit): TaskExecutionOutcome {
                    secondGate.await()
                    handoffDone.add(task.taskId)
                    return TaskExecutionOutcome.Success()
                }
            },
            isOnline = { true },
            isExtranet = { false },
            isUnmeteredWifi = { true },
            wifiOnlyVideo = { true },
            scheduleWorker = {},
            cancelWorker = {}
        )
        handoffSignal.complete(Unit)
        val res2 = handoffCore.enqueueAndAwaitGrace(
            OutboxTask(
                taskId = "t-fast-handoff",
                clientRequestId = "rfh",
                operationType = OutboxOperationType.CREATE_NOTE,
                noteId = "local-2",
                payloadJson = OutboxPayloadCodec.encodeCreate(CreateNoteOutboxPayload())
            ),
            manualHandoffSignal = handoffSignal
        )
        assertTrue(res2 is GraceEnqueueResult.HandedOffToBackground)
        secondGate.complete(Unit)
        delay(80)
        assertEquals(listOf("t-fast-handoff"), handoffDone)
        assertTrue(handoffCore.tasksFlow.value.isEmpty())
    }
}

