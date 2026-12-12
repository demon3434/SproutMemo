package com.sproutmemo.android.ui.components

import com.sproutmemo.android.data.remote.model.AttachmentRoleDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteElementIntegrityTest {

    private val roles = listOf(
        AttachmentRoleDto(
            id = 1,
            code = "QUESTION",
            name = "题目附件",
            short_label = "题",
            color_token = "accent",
            is_spoiler = false,
            is_default = true,
            sort_order = 1
        ),
        AttachmentRoleDto(
            id = 2,
            code = "ANSWER",
            name = "答案附件",
            short_label = "答",
            color_token = "success",
            is_spoiler = true,
            is_default = false,
            sort_order = 2
        )
    )

    @Test
    fun `blocks switching last question media to answer when question text is blank`() {
        val decision = evaluateRoleSwitch(
            targetIndex = 0,
            auxiliaryText = "   ",
            answerText = "参考答案",
            attachmentRoleIds = listOf(1, 2),
            roles = roles
        )
        assertTrue(decision is RoleSwitchDecision.Blocked)
    }

    @Test
    fun `blocks switching last answer media to question when answer text is blank`() {
        val decision = evaluateRoleSwitch(
            targetIndex = 1,
            auxiliaryText = "已知三角形 ABC",
            answerText = "",
            attachmentRoleIds = listOf(1, 2),
            roles = roles
        )
        assertTrue(decision is RoleSwitchDecision.Blocked)
    }

    @Test
    fun `allows switching single question media to answer when question text exists`() {
        val decision = evaluateRoleSwitch(
            targetIndex = 0,
            auxiliaryText = "已知 x + y = 5",
            answerText = "",
            attachmentRoleIds = listOf(1),
            roles = roles
        )
        assertTrue(decision is RoleSwitchDecision.Allowed)
        assertEquals(2, (decision as RoleSwitchDecision.Allowed).nextRole.id)
    }

    @Test
    fun `allows switching single answer media to question when answer text exists`() {
        val decision = evaluateRoleSwitch(
            targetIndex = 1,
            auxiliaryText = "",
            answerText = "解：x = 3",
            attachmentRoleIds = listOf(1, 2),
            roles = roles
        )
        assertTrue(decision is RoleSwitchDecision.Allowed)
        assertEquals(1, (decision as RoleSwitchDecision.Allowed).nextRole.id)
    }

    @Test
    fun `allows switching when multiple question media remain`() {
        val decision = evaluateRoleSwitch(
            targetIndex = 0,
            auxiliaryText = "",
            answerText = "",
            attachmentRoleIds = listOf(1, 1, 2),
            roles = roles
        )
        assertTrue(decision is RoleSwitchDecision.Allowed)
        assertEquals(2, (decision as RoleSwitchDecision.Allowed).nextRole.id)
    }

    @Test
    fun `submit validation allows text question with answer attachment and rejects missing side`() {
        assertNull(
            validateNoteElementsForSubmit(
                auxiliaryText = "口述题意文本",
                answerText = "",
                attachmentRoleIds = listOf(2),
                roles = roles
            )
        )
        assertNull(
            validateNoteElementsForSubmit(
                auxiliaryText = "",
                answerText = "书面解析文本",
                attachmentRoleIds = listOf(1),
                roles = roles
            )
        )
        val noAnswerErr = validateNoteElementsForSubmit(
            auxiliaryText = "题干",
            answerText = "  ",
            attachmentRoleIds = listOf(1),
            roles = roles
        )
        assertTrue(!noAnswerErr.isNullOrBlank())

        val noQuestionErr = validateNoteElementsForSubmit(
            auxiliaryText = "",
            answerText = "解析",
            attachmentRoleIds = listOf(2),
            roles = roles
        )
        assertTrue(!noQuestionErr.isNullOrBlank())
    }
}

