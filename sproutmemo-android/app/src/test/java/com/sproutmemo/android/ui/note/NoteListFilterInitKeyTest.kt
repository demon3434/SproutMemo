package com.sproutmemo.android.ui.note

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NoteListFilterInitKeyTest {

    @Test
    fun `student role produces stable non-null init key even when activeChildId is null`() {
        val first = resolveFilterInitKey("STUDENT", null)
        val second = resolveFilterInitKey("STUDENT", null)
        val withExtra = resolveFilterInitKey("STUDENT", "ignored-id")

        assertEquals("STUDENT:SELF", first)
        assertEquals(first, second)
        assertEquals(first, withExtra)
    }

    @Test
    fun `parent role distinguishes distinct selected children`() {
        val childA = resolveFilterInitKey("PARENT", "child-a")
        val childB = resolveFilterInitKey("PARENT", "child-b")
        val none = resolveFilterInitKey("PARENT", null)

        assertEquals("PARENT:child-a", childA)
        assertEquals("PARENT:child-b", childB)
        assertEquals("PARENT:NONE", none)
        assertNotEquals(childA, childB)
        assertNotEquals(childA, none)
    }
}

