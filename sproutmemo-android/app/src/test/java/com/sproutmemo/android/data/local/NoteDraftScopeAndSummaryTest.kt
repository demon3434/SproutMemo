package com.sproutmemo.android.data.local

import com.sproutmemo.android.data.sync.OutboxOperationType
import com.sproutmemo.android.data.sync.OutboxTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class NoteDraftScopeAndSummaryTest {

    @Test
    fun `buildServerDraftKey isolates identical userId and noteId across servers while staying stable across intra extra URLs`() {
        val srv186Intra = NoteDraftStore.buildServerDraftKey("srv-186", "http://192.168.7.186:8070")
        val srv186Extra = NoteDraftStore.buildServerDraftKey("srv-186", "https://test.sprout.example.com")
        val srv194 = NoteDraftStore.buildServerDraftKey("srv-194", "https://prod.sprout.example.com")

        assertEquals(srv186Intra, srv186Extra)
        assertNotEquals(srv186Intra, srv194)

        val scope186 = "edit_${srv186Intra}_user1_note1"
        val scope194 = "edit_${srv194}_user1_note1"
        assertNotEquals(scope186, scope194)
    }

    @Test
    fun `remoteStoragePath survives draft save and load round trip`() {
        val tempDir = Files.createTempDirectory("sprout_draft_relpath").toFile()
        try {
            val scopeKey = "edit_srv-186_u1_n1"
            val draft = NoteDraftSnapshot(
                scopeKey = scopeKey,
                answerText = "解析内容",
                mediaItems = listOf(
                    DraftMediaSnapshot(
                        localKey = "att-1",
                        id = "1",
                        uriString = "http://192.168.7.186:8070/uploads/notes/img1.jpg",
                        remoteStoragePath = "notes/img1.jpg",
                        type = "image"
                    )
                ),
                hasUserContent = true
            )
            NoteDraftStore.saveDraftInDir(tempDir, draft)
            val loaded = NoteDraftStore.loadDraftFromDir(tempDir, scopeKey)
            assertNotNull(loaded)
            assertEquals(1, loaded!!.mediaItems.size)
            assertEquals("notes/img1.jpg", loaded.mediaItems.first().remoteStoragePath)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `summarizeDraftsInDir counts active create and edit drafts ignoring empty and captures`() {
        val tempDir = Files.createTempDirectory("sprout_draft_summary").toFile()
        try {
            // captures directory should be ignored even if containing a file
            val capturesDir = tempDir.resolve("captures")
            capturesDir.mkdirs()
            capturesDir.resolve("tmp.jpg").writeText("ignored")

            // 1 active create draft
            NoteDraftStore.saveDraftInDir(
                tempDir,
                NoteDraftSnapshot(
                    scopeKey = "create_srv-186_u1",
                    auxiliaryText = "未提交错题",
                    hasUserContent = true
                )
            )

            // 2 active edit drafts
            NoteDraftStore.saveDraftInDir(
                tempDir,
                NoteDraftSnapshot(
                    scopeKey = "edit_srv-186_u1_noteA",
                    answerText = "编辑中 A",
                    hasUserContent = true
                )
            )
            NoteDraftStore.saveDraftInDir(
                tempDir,
                NoteDraftSnapshot(
                    scopeKey = "edit_srv-186_u1_noteB",
                    answerText = "编辑中 B",
                    hasUserContent = true
                )
            )

            // 1 inactive/empty draft (hasUserContent = false)
            NoteDraftStore.saveDraftInDir(
                tempDir,
                NoteDraftSnapshot(
                    scopeKey = "edit_srv-186_u1_noteEmpty",
                    answerText = "",
                    hasUserContent = false
                )
            )

            val summary = NoteDraftStore.summarizeDraftsInDir(tempDir)
            assertEquals(1, summary.createDraftCount)
            assertEquals(2, summary.editDraftCount)
            assertEquals(3, summary.totalCount)
            assertTrue(summary.hasUnsyncedDrafts)
            assertEquals(
                listOf(
                    "• 有 1 篇未提交的新建草稿",
                    "• 有 2 篇编辑中草稿"
                ),
                summary.formatBulletLines()
            )

            val emptySummary = NoteDraftStore.summarizeDraftsInDir(tempDir.resolve("nonexistent"))
            assertFalse(emptySummary.hasUnsyncedDrafts)
            assertEquals(0, emptySummary.totalCount)

            val combined = NoteDraftStore.summarizeAllUnsyncedWorkInDirs(
                tempDir,
                listOf(
                    OutboxTask(taskId = "o1", operationType = OutboxOperationType.CREATE_NOTE, noteId = "n1"),
                    OutboxTask(taskId = "o2", operationType = OutboxOperationType.UPDATE_NOTE, noteId = "n2"),
                    OutboxTask(taskId = "o3", operationType = OutboxOperationType.ROTATE_ATTACHMENT, noteId = "n3")
                )
            )
            assertEquals(1, combined.outboxCreateCount)
            assertEquals(1, combined.outboxUpdateCount)
            assertEquals(1, combined.outboxQuickOpCount)
            assertEquals(6, combined.totalCount)
            assertEquals(5, combined.formatBulletLines().size)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

