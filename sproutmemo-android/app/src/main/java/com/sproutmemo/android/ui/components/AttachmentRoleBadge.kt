package com.sproutmemo.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.data.remote.model.AttachmentDto
import com.sproutmemo.android.data.remote.model.AttachmentRoleDto
import com.sproutmemo.android.data.remote.model.NoteDto
import com.sproutmemo.android.ui.theme.AppThemeColors
import com.sproutmemo.android.ui.theme.LocalAppColors

data class SpoilerRoleGroup(
    val role: AttachmentRoleDto,
    val attachments: List<AttachmentDto>,
    val answerText: String? = null
)

data class NoteRolePartitions(
    val nonSpoilerAttachments: List<AttachmentDto>,
    val spoilerGroups: List<SpoilerRoleGroup>
)

fun resolveRoleColor(colors: AppThemeColors, colorToken: String?): Color {
    return when (colorToken) {
        "ink" -> colors.textPrimary
        "muted" -> colors.textSecondary
        "accent" -> colors.neonBlue
        "accentDeep" -> colors.accentDeep
        "success" -> colors.neonGreen
        "danger" -> colors.neonRed
        "warning" -> colors.neonAmber
        else -> colors.textPrimary
    }
}

fun findRoleById(
    roles: List<AttachmentRoleDto>,
    roleId: Int?,
    fallbackRole: AttachmentRoleDto? = null
): AttachmentRoleDto? {
    if (roleId != null) {
        roles.firstOrNull { it.id == roleId }?.let { return it }
    }
    if (fallbackRole != null) return fallbackRole
    return roles.firstOrNull { it.is_default } ?: roles.firstOrNull()
}

fun nextAttachmentRole(roles: List<AttachmentRoleDto>, currentRoleId: Int?): AttachmentRoleDto? {
    if (roles.isEmpty()) return null
    val idx = roles.indexOfFirst { it.id == currentRoleId }
    return if (idx == -1) roles[0] else roles[(idx + 1) % roles.size]
}

fun <T> sortByAttachmentRole(
    items: List<T>,
    roles: List<AttachmentRoleDto>,
    roleIdSelector: (T) -> Int?
): List<T> {
    if (items.size <= 1 || roles.isEmpty()) return items
    val roleMap = roles.associateBy { it.id }
    val defaultRole = roles.firstOrNull { it.is_default } ?: roles.first()
    return items
        .mapIndexed { idx, item ->
            val role = roleIdSelector(item)?.let { roleMap[it] } ?: defaultRole
            Triple(item, idx, role)
        }
        .sortedWith(
            compareBy<Triple<T, Int, AttachmentRoleDto>> { it.third.sort_order }
                .thenBy { it.third.id }
                .thenBy { it.second }
        )
        .map { it.first }
}

fun validateAttachmentsHaveNonSpoiler(
    roleIds: List<Int?>,
    roles: List<AttachmentRoleDto>
): String? {
    if (roleIds.isEmpty() || roles.isEmpty()) return null
    val roleMap = roles.associateBy { it.id }
    val defaultRole = roles.firstOrNull { it.is_default } ?: roles.first()
    val hasNonSpoiler = roleIds.any { id ->
        val role = id?.let { roleMap[it] } ?: defaultRole
        !role.is_spoiler
    }
    return if (hasNonSpoiler) null else "不能仅包含答案附件，请至少保留一个题目附件"
}

fun partitionNoteByRole(note: NoteDto, roles: List<AttachmentRoleDto>): NoteRolePartitions {
    val knownRolesById = linkedMapOf<Int, AttachmentRoleDto>()
    roles.forEach { knownRolesById[it.id] = it }
    note.attachments.forEach { att ->
        att.role?.let { r -> knownRolesById.putIfAbsent(r.id, r) }
    }

    val nonSpoiler = mutableListOf<AttachmentDto>()
    val spoilerBuckets = linkedMapOf<Int, MutableList<AttachmentDto>>()

    for (att in note.attachments) {
        val role = att.role ?: att.role_id?.let { knownRolesById[it] }
        if (role != null && role.is_spoiler) {
            spoilerBuckets.getOrPut(role.id) { mutableListOf() }.add(att)
        } else {
            nonSpoiler.add(att)
        }
    }

    val orderedSpoilerRoles = knownRolesById.values
        .filter { it.is_spoiler }
        .sortedWith(compareBy<AttachmentRoleDto> { it.sort_order }.thenBy { it.id })

    val groups = mutableListOf<SpoilerRoleGroup>()
    for (sRole in orderedSpoilerRoles) {
        val bucket = spoilerBuckets.remove(sRole.id)
        if (!bucket.isNullOrEmpty()) {
            groups.add(SpoilerRoleGroup(role = sRole, attachments = bucket))
        }
    }
    spoilerBuckets.forEach { (roleId, bucket) ->
        val role = knownRolesById[roleId]
        if (role != null && bucket.isNotEmpty()) {
            groups.add(SpoilerRoleGroup(role = role, attachments = bucket))
        }
    }

    val cleanAnswer = note.answer_text?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanAnswer != null) {
        if (groups.isNotEmpty()) {
            val lastIdx = groups.lastIndex
            groups[lastIdx] = groups[lastIdx].copy(answerText = cleanAnswer)
        } else {
            orderedSpoilerRoles.lastOrNull()?.let { targetRole ->
                groups.add(
                    SpoilerRoleGroup(
                        role = targetRole,
                        attachments = emptyList(),
                        answerText = cleanAnswer
                    )
                )
            }
        }
    }

    return NoteRolePartitions(
        nonSpoilerAttachments = nonSpoiler,
        spoilerGroups = groups
    )
}

@Composable
fun AttachmentRoleBadge(
    role: AttachmentRoleDto?,
    compact: Boolean = true,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (role == null) return
    val colors = LocalAppColors.current
    val roleColor = resolveRoleColor(colors, role.color_token)
    val bgColor = roleColor.copy(alpha = 0.14f)
    val label = if (compact) role.short_label else role.name

    val shape = RoundedCornerShape(999.dp)
    val baseModifier = modifier
        .clip(shape)
        .background(colors.cardBg)
        .background(bgColor)
        .border(1.5.dp, roleColor, shape)
        .let { m -> if (onClick != null) m.clickable { onClick() } else m }
        .padding(horizontal = if (compact) 8.dp else 10.dp, vertical = 3.dp)

    Box(
        modifier = baseModifier,
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = roleColor,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

