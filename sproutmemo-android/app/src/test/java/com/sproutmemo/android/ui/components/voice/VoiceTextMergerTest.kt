package com.sproutmemo.android.ui.components.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTextMergerTest {

    @Test
    fun `smartMergeVoiceText inserts at cursor without duplicate punctuation`() {
        val merged = smartMergeVoiceText(
            existing = "已知，求证。",
            incoming = "，三角形全等，",
            isTitleLike = false,
            insertOffset = 3
        )
        assertEquals("已知，三角形全等，求证。", merged.text)
        assertEquals(9, merged.cursorOffset)
    }

    @Test
    fun `smartMergeVoiceText appends cleanly for body and title-like fields`() {
        val bodyMerged = smartMergeVoiceText(
            existing = "先求导数",
            incoming = "再求极值。",
            isTitleLike = false,
            insertOffset = null
        )
        assertEquals("先求导数，再求极值。", bodyMerged.text)

        val titleMerged = smartMergeVoiceText(
            existing = "",
            incoming = "2026年数学期末试卷。",
            isTitleLike = true,
            insertOffset = null
        )
        assertEquals("2026年数学期末试卷", titleMerged.text)
    }

    @Test
    fun `cleanVoicePageNumber strips punctuation and normalizes P prefix`() {
        assertEquals("45", cleanVoicePageNumber("45。"))
        assertEquals("P.45", cleanVoicePageNumber("p 45，"))
        assertEquals("P.102", cleanVoicePageNumber("P. 102！"))
    }

    @Test
    fun `appendVoiceSearchQuery appends terms with space and strips punctuation`() {
        assertEquals("二次函数", appendVoiceSearchQuery("", "二次函数。"))
        assertEquals("二次函数 最值问题", appendVoiceSearchQuery("二次函数", "最值问题？"))
    }
}
