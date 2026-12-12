package com.sproutmemo.android.ui.note

import com.sproutmemo.android.data.remote.model.AttachmentDto
import com.sproutmemo.android.data.remote.model.AttachmentRoleDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteListCardSummaryTest {

    private fun role(isSpoiler: Boolean): AttachmentRoleDto = AttachmentRoleDto(
        id = if (isSpoiler) 2 else 1,
        code = if (isSpoiler) "ANSWER" else "QUESTION",
        name = if (isSpoiler) "答案" else "题目",
        short_label = if (isSpoiler) "答" else "题",
        color_token = if (isSpoiler) "success" else "ink",
        is_default = !isSpoiler,
        is_spoiler = isSpoiler,
        sort_order = if (isSpoiler) 20 else 10
    )

    private fun att(
        id: String,
        fileType: String,
        storagePath: String,
        thumbnailPath: String? = null,
        isSpoiler: Boolean = false
    ): AttachmentDto = AttachmentDto(
        id = id,
        file_type = fileType,
        storage_path = storagePath,
        thumbnail_path = thumbnailPath,
        role_id = if (isSpoiler) 2 else 1,
        role = role(isSpoiler)
    )

    @Test
    fun `spoiler-only answer image hides cover thumbnail but counts towards totalImageCount`() {
        val summary = resolveNoteCardMediaSummary(
            listOf(
                att("a1", "IMAGE", "2026/12/08/answer.jpg", "2026/12/08/answer_thumb.jpg", isSpoiler = true)
            )
        )

        assertTrue(summary.coverImages.isEmpty())
        assertNull(summary.coverThumbnailRelativePath)
        assertEquals(1, summary.totalImageCount)
    }

    @Test
    fun `mixed attachments filter spoiler images from covers while counting all media`() {
        val summary = resolveNoteCardMediaSummary(
            listOf(
                att("q1", "IMAGE", "2026/12/08/q1.jpg", "2026/12/08/q1_thumb.jpg", isSpoiler = false),
                att("a1", "IMAGE", "2026/12/08/a1.jpg", "2026/12/08/a1_thumb.jpg", isSpoiler = true),
                att("q2", "IMAGE", "2026/12/08/q2.jpg", null, isSpoiler = false),
                att("aud1", "AUDIO", "2026/12/08/aud1.m4a", isSpoiler = true),
                att("vid1", "VIDEO", "2026/12/08/vid1.mp4", isSpoiler = false)
            )
        )

        assertEquals(listOf("q1", "q2"), summary.coverImages.map { it.id })
        assertEquals(3, summary.totalImageCount)
        assertEquals(1, summary.audiosCount)
        assertEquals(1, summary.videosCount)
        assertEquals("2026/12/08/q1_thumb.jpg", summary.coverThumbnailRelativePath)
    }

    @Test
    fun `cover thumbnail falls back to storage_path when thumbnail_path is null or blank`() {
        val nullThumbSummary = resolveNoteCardMediaSummary(
            listOf(att("q1", "IMAGE", "2026/12/08/orig.jpg", null, isSpoiler = false))
        )
        assertEquals("2026/12/08/orig.jpg", nullThumbSummary.coverThumbnailRelativePath)

        val blankThumbSummary = resolveNoteCardMediaSummary(
            listOf(att("q2", "IMAGE", "2026/12/08/orig2.jpg", "   ", isSpoiler = false))
        )
        assertEquals("2026/12/08/orig2.jpg", blankThumbSummary.coverThumbnailRelativePath)
    }
}

