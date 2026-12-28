package com.sproutmemo.android.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OutboxStoreAndCoalescerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `atomic save load recovers interrupted in-flight tasks back to PENDING`() {
        val root = tempFolder.newFolder("outbox")
        val store = OutboxStore(root)
        val mediaSrc = File(tempFolder.newFolder("src"), "pic.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val copied = store.copyFileIntoTaskMedia("t-1", mediaSrc)

        val t1 = OutboxTask(
            taskId = "t-1",
            clientRequestId = "req-1",
            serverId = "srv-1",
            userId = "u-1",
            targetStudentId = "u-1",
            operationType = OutboxOperationType.CREATE_NOTE,
            noteId = "local-1",
            status = OutboxTaskStatus.UPLOADING,
            payloadJson = OutboxPayloadCodec.encodeCreate(CreateNoteOutboxPayload(semesterId = "s", subjectId = "sub")),
            mediaItems = listOf(
                OutboxMediaItem(
                    clientMediaId = "cm-1",
                    localPath = copied.absolutePath,
                    originalName = "pic.jpg",
                    fileType = "IMAGE",
                    fileSize = 4L,
                    stageState = MediaStageState.UPLOADING
                )
            )
        )
        store.saveTasks(listOf(t1))

        val reloaded = OutboxStore(root).loadAndRecover()
        assertEquals(1, reloaded.size)
        assertEquals(OutboxTaskStatus.PENDING, reloaded[0].status)
        assertEquals(MediaStageState.PENDING, reloaded[0].mediaItems[0].stageState)
        assertEquals(4L, reloaded[0].totalBytes)
    }

    @Test
    fun `consecutive rotations coalesce modulo 360 and cancel out when summing to zero`() {
        val rot90 = OutboxTask(
            taskId = "r1",
            clientRequestId = "c1",
            operationType = OutboxOperationType.ROTATE_ATTACHMENT,
            noteId = "n-1",
            payloadJson = OutboxPayloadCodec.encodeRotate(RotateAttachmentOutboxPayload("att-1", 90))
        )
        val p1 = OutboxCoalescer.enqueue(emptyList(), rot90)
        assertEquals(1, p1.nextTasks.size)

        val rot180 = rot90.copy(
            taskId = "r2",
            clientRequestId = "c2",
            payloadJson = OutboxPayloadCodec.encodeRotate(RotateAttachmentOutboxPayload("att-1", 180))
        )
        val p2 = OutboxCoalescer.enqueue(p1.nextTasks, rot180)
        assertEquals(1, p2.nextTasks.size)
        assertEquals(270, OutboxPayloadCodec.decodeRotate(p2.nextTasks[0].payloadJson)?.angle)
        assertNotEquals("c1", p2.nextTasks[0].clientRequestId)

        val rotPlus90 = rot90.copy(
            taskId = "r3",
            clientRequestId = "c3",
            payloadJson = OutboxPayloadCodec.encodeRotate(RotateAttachmentOutboxPayload("att-1", 90))
        )
        val p3 = OutboxCoalescer.enqueue(p2.nextTasks, rotPlus90)
        assertTrue(p3.nextTasks.isEmpty())
        assertEquals(listOf("r1"), p3.removedTaskIds)
    }

    @Test
    fun `patch merges fields and delete collapses local create vs remote mutations`() {
        val patch1 = OutboxTask(
            taskId = "p1",
            clientRequestId = "cp1",
            operationType = OutboxOperationType.PATCH_NOTE_FIELDS,
            noteId = "srv-note-1",
            syncBaseTime = "2026-12-01T00:00:00Z",
            payloadJson = OutboxPayloadCodec.encodePatch(PatchNoteFieldsOutboxPayload(difficultyStars = 4f))
        )
        val patch2 = OutboxTask(
            taskId = "p2",
            clientRequestId = "cp2",
            operationType = OutboxOperationType.PATCH_NOTE_FIELDS,
            noteId = "srv-note-1",
            syncBaseTime = "2026-12-01T00:00:05Z",
            payloadJson = OutboxPayloadCodec.encodePatch(PatchNoteFieldsOutboxPayload(masteryLevel = "MASTERED"))
        )
        val resPatch = OutboxCoalescer.enqueue(listOf(patch1), patch2)
        assertEquals(1, resPatch.nextTasks.size)
        val merged = OutboxPayloadCodec.decodePatch(resPatch.nextTasks[0].payloadJson)
        assertEquals(4f, merged?.difficultyStars)
        assertEquals("MASTERED", merged?.masteryLevel)
        assertEquals("2026-12-01T00:00:00Z", resPatch.nextTasks[0].syncBaseTime)

        // Delete on local CREATE_NOTE removes everything without server call
        val localCreate = OutboxTask(
            taskId = "c1",
            operationType = OutboxOperationType.CREATE_NOTE,
            noteId = "local-99"
        )
        val delLocal = OutboxTask(
            taskId = "d1",
            operationType = OutboxOperationType.DELETE_NOTE,
            noteId = "local-99"
        )
        val collapsedLocal = OutboxCoalescer.enqueue(listOf(localCreate), delLocal)
        assertTrue(collapsedLocal.nextTasks.isEmpty())
        assertEquals(listOf("c1"), collapsedLocal.removedTaskIds)

        // Delete on server note cancels earlier PATCH and keeps only DELETE
        val delServer = OutboxTask(
            taskId = "d2",
            operationType = OutboxOperationType.DELETE_NOTE,
            noteId = "srv-note-1"
        )
        val collapsedServer = OutboxCoalescer.enqueue(resPatch.nextTasks, delServer)
        assertEquals(1, collapsedServer.nextTasks.size)
        assertEquals(OutboxOperationType.DELETE_NOTE, collapsedServer.nextTasks[0].operationType)
        assertEquals(listOf("p1"), collapsedServer.removedTaskIds)
    }

    @Test
    fun `advanceDownstreamSyncBaseTime and pickNextRunnableTask enforce per-note FIFO and video skip`() {
        val tVideoCreate = OutboxTask(
            taskId = "t-vid",
            operationType = OutboxOperationType.CREATE_NOTE,
            noteId = "n-a",
            status = OutboxTaskStatus.WAITING_WIFI,
            mediaItems = listOf(OutboxMediaItem("m1", "/tmp/v.mp4", "v.mp4", "VIDEO", 5_000_000L))
        )
        val tPatchBlocked = OutboxTask(
            taskId = "t-patch-a",
            operationType = OutboxOperationType.PATCH_NOTE_FIELDS,
            noteId = "n-a",
            syncBaseTime = "old-ts"
        )
        val tPatchOtherNote = OutboxTask(
            taskId = "t-patch-b",
            operationType = OutboxOperationType.PATCH_NOTE_FIELDS,
            noteId = "n-b",
            syncBaseTime = "ts-b"
        )

        val picked = OutboxCoalescer.pickNextRunnableTask(
            tasks = listOf(tVideoCreate, tPatchBlocked, tPatchOtherNote),
            skipVideoTasks = true
        )
        assertEquals("t-patch-b", picked?.taskId)

        val advanced = OutboxCoalescer.advanceDownstreamSyncBaseTime(
            listOf(tPatchBlocked, tPatchOtherNote),
            noteId = "n-a",
            newSyncBaseTime = "new-ts"
        )
        assertEquals("new-ts", advanced[0].syncBaseTime)
        assertEquals("ts-b", advanced[1].syncBaseTime)
    }
}

