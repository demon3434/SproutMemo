package com.sproutmemo.android.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NoteDraftStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun saveAndLoadDraft_preservesFieldsAndValidMedia() {
        val baseDir = tempFolder.newFolder("note_drafts")
        val localImg = tempFolder.newFile("orig_photo.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val compressedImg = tempFolder.newFile("comp_photo.jpg").apply { writeBytes(byteArrayOf(5, 6)) }

        val snapshot = NoteDraftSnapshot(
            scopeKey = "create_user1",
            selectedStageId = "stage-1",
            selectedSemesterId = "sem-3",
            selectedSubjectId = "sub-math",
            sourceType = "PAPER",
            paperCategory = "UNIT_TEST",
            sourcePaperName = "第三单元测试卷",
            selectedUnitCode = "3",
            pageNumber = "18",
            difficultyStars = 4,
            masteryLevel = "PARTIAL",
            inReviewPool = false,
            auxiliaryText = "求解一元二次方程",
            answerText = "x = 2",
            syncBaseTime = "2026-12-07T10:00:00Z",
            deleteAttachmentIds = listOf("att-del-1"),
            hasUserContent = true,
            mediaItems = listOf(
                DraftMediaSnapshot(
                    localKey = "k1",
                    id = null,
                    uriString = localImg.toURI().toString(),
                    originalUriString = localImg.toURI().toString(),
                    compressedUriString = compressedImg.toURI().toString(),
                    type = "image",
                    rotation = 90f,
                    name = "题干图",
                    size = 4L,
                    roleId = 1,
                    isReplacedRemote = false
                ),
                DraftMediaSnapshot(
                    localKey = "k2",
                    id = "att-remote-2",
                    uriString = "https://example.com/uploads/2026/12/07/old.jpg",
                    originalUriString = "https://example.com/uploads/2026/12/07/old.jpg",
                    type = "image",
                    name = "答案图",
                    roleId = 2
                )
            )
        )

        NoteDraftStore.saveDraftInDir(baseDir, snapshot)
        val loaded = NoteDraftStore.loadDraftFromDir(baseDir, "create_user1")
        assertNotNull(loaded)
        loaded!!

        assertEquals("stage-1", loaded.selectedStageId)
        assertEquals("sem-3", loaded.selectedSemesterId)
        assertEquals("sub-math", loaded.selectedSubjectId)
        assertEquals("PAPER", loaded.sourceType)
        assertEquals("第三单元测试卷", loaded.sourcePaperName)
        assertEquals("求解一元二次方程", loaded.auxiliaryText)
        assertEquals("x = 2", loaded.answerText)
        assertEquals(4, loaded.difficultyStars)
        assertEquals("PARTIAL", loaded.masteryLevel)
        assertEquals(false, loaded.inReviewPool)
        assertEquals(listOf("att-del-1"), loaded.deleteAttachmentIds)
        assertEquals(2, loaded.mediaItems.size)
        assertEquals("k1", loaded.mediaItems[0].localKey)
        assertEquals(90f, loaded.mediaItems[0].rotation)
        assertEquals("att-remote-2", loaded.mediaItems[1].id)
    }

    @Test
    fun loadDraft_prunesMissingLocalFilesAndFallsBackToOriginal() {
        val baseDir = tempFolder.newFolder("note_drafts")
        val missingLocal = tempFolder.newFile("missing.jpg").also { it.delete() }
        val brokenCompressed = tempFolder.newFile("broken_comp.jpg").also { it.delete() }
        val existingOrig = tempFolder.newFile("existing_orig.jpg").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        val brokenEdited = tempFolder.newFile("broken_edit.jpg").also { it.delete() }

        val snapshot = NoteDraftSnapshot(
            scopeKey = "edit_u1_n9",
            auxiliaryText = "保留的文字",
            hasUserContent = true,
            mediaItems = listOf(
                DraftMediaSnapshot(
                    localKey = "missing-item",
                    uriString = missingLocal.toURI().toString(),
                    type = "image"
                ),
                DraftMediaSnapshot(
                    localKey = "fallback-item",
                    uriString = brokenEdited.toURI().toString(),
                    originalUriString = existingOrig.toURI().toString(),
                    compressedUriString = brokenCompressed.toURI().toString(),
                    type = "image",
                    rotation = 180f,
                    isReplacedRemote = true
                )
            )
        )

        NoteDraftStore.saveDraftInDir(baseDir, snapshot)
        val loaded = NoteDraftStore.loadDraftFromDir(baseDir, "edit_u1_n9")!!

        assertEquals(1, loaded.mediaItems.size)
        val recovered = loaded.mediaItems[0]
        assertEquals("fallback-item", recovered.localKey)
        assertEquals(existingOrig.toURI().toString(), recovered.uriString)
        assertNull(recovered.compressedUriString)
        assertEquals(false, recovered.isReplacedRemote)
        assertEquals(0f, recovered.rotation)
    }

    @Test
    fun scopeIsolationAndDeleteDraft_workIndependently() {
        val baseDir = tempFolder.newFolder("note_drafts")
        NoteDraftStore.saveDraftInDir(
            baseDir,
            NoteDraftSnapshot(scopeKey = "create_u1", auxiliaryText = "草稿A", hasUserContent = true)
        )
        NoteDraftStore.saveDraftInDir(
            baseDir,
            NoteDraftSnapshot(scopeKey = "create_u2", auxiliaryText = "草稿B", hasUserContent = true)
        )
        NoteDraftStore.saveDraftInDir(
            baseDir,
            NoteDraftSnapshot(scopeKey = "edit_u1_note1", auxiliaryText = "编辑C", hasUserContent = true)
        )

        NoteDraftStore.deleteDraftInDir(baseDir, "create_u1")

        assertNull(NoteDraftStore.loadDraftFromDir(baseDir, "create_u1"))
        assertEquals("草稿B", NoteDraftStore.loadDraftFromDir(baseDir, "create_u2")?.auxiliaryText)
        assertEquals("编辑C", NoteDraftStore.loadDraftFromDir(baseDir, "edit_u1_note1")?.auxiliaryText)
    }
}
