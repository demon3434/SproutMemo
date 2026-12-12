package com.sproutmemo.android.ui.components

import com.sproutmemo.android.data.remote.model.AttachmentRoleDto

/**
 * 笔记题目侧与答案侧元素计数结果。
 */
data class NoteElementCounts(
    val hasQuestionText: Boolean,
    val hasAnswerText: Boolean,
    val questionMediaCount: Int,
    val answerMediaCount: Int
) {
    val questionElementCount: Int get() = (if (hasQuestionText) 1 else 0) + questionMediaCount
    val answerElementCount: Int get() = (if (hasAnswerText) 1 else 0) + answerMediaCount
    val hasQuestion: Boolean get() = questionElementCount > 0
    val hasAnswer: Boolean get() = answerElementCount > 0
}

/**
 * 附件角色切换决策结果。
 */
sealed class RoleSwitchDecision {
    data class Allowed(val nextRole: AttachmentRoleDto) : RoleSwitchDecision()
    data class Blocked(val message: String) : RoleSwitchDecision()
}

/**
 * 统计题目侧与答案侧元素数量，完全依据元数据表 [AttachmentRoleDto.is_spoiler] 判定，不做任何硬编码。
 */
fun countNoteElements(
    auxiliaryText: String,
    answerText: String,
    attachmentRoleIds: List<Int?>,
    roles: List<AttachmentRoleDto>
): NoteElementCounts {
    var questionMedia = 0
    var answerMedia = 0
    attachmentRoleIds.forEach { roleId ->
        val role = findRoleById(roles, roleId)
        if (role?.is_spoiler == true) {
            answerMedia += 1
        } else {
            questionMedia += 1
        }
    }
    return NoteElementCounts(
        hasQuestionText = auxiliaryText.isNotBlank(),
        hasAnswerText = answerText.isNotBlank(),
        questionMediaCount = questionMedia,
        answerMediaCount = answerMedia
    )
}

/**
 * 评估点击切换指定附件角色是否允许：
 * 阻止把最后一个无文本兜底的题目元素切换为答案，或把最后一个无文本兜底的答案元素切换为题目。
 */
fun evaluateRoleSwitch(
    targetIndex: Int,
    auxiliaryText: String,
    answerText: String,
    attachmentRoleIds: List<Int?>,
    roles: List<AttachmentRoleDto>
): RoleSwitchDecision? {
    if (targetIndex !in attachmentRoleIds.indices || roles.isEmpty()) return null
    val currentRole = findRoleById(roles, attachmentRoleIds[targetIndex]) ?: return null
    val nextRole = nextAttachmentRole(roles, currentRole.id) ?: return null
    if (nextRole.is_spoiler == currentRole.is_spoiler) {
        return RoleSwitchDecision.Allowed(nextRole)
    }

    val counts = countNoteElements(auxiliaryText, answerText, attachmentRoleIds, roles)
    if (!currentRole.is_spoiler && nextRole.is_spoiler) {
        if (!counts.hasQuestionText && counts.questionMediaCount <= 1) {
            return RoleSwitchDecision.Blocked("题目内容不能为空，请保留至少 1 个题目附件或填写文字描述")
        }
    } else if (currentRole.is_spoiler && !nextRole.is_spoiler) {
        if (!counts.hasAnswerText && counts.answerMediaCount <= 1) {
            return RoleSwitchDecision.Blocked("答案内容不能为空，请保留至少 1 个答案附件或填写参考答案")
        }
    }
    return RoleSwitchDecision.Allowed(nextRole)
}

/**
 * 提交前对称完整性校验：题目侧元素与答案侧元素必须同时 ≥ 1。
 */
fun validateNoteElementsForSubmit(
    auxiliaryText: String,
    answerText: String,
    attachmentRoleIds: List<Int?>,
    roles: List<AttachmentRoleDto>
): String? {
    val counts = countNoteElements(auxiliaryText, answerText, attachmentRoleIds, roles)
    if (!counts.hasQuestion) {
        return "题目内容不能为空，请填写题干文字或上传至少 1 个题目附件"
    }
    if (!counts.hasAnswer) {
        return "答案内容不能为空，请填写参考答案或将至少 1 个附件切换为「答」"
    }
    return null
}

