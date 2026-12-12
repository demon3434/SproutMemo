package com.sproutmemo.android.ui.review

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.data.remote.model.AttachmentRoleDto
import com.sproutmemo.android.ui.components.SpoilerRoleGroup
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.components.StationeryLinedNoteBox
import com.sproutmemo.android.ui.components.StationeryPrimaryButton
import com.sproutmemo.android.ui.components.resolveRoleColor
import com.sproutmemo.android.ui.theme.LocalAppColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

data class EnvelopeVerticalBounds(
    val topPx: Int,
    val bottomPx: Int
)

data class FloatingCollapseState(
    val group: SpoilerRoleGroup,
    val label: String,
    val expandedGroupIds: List<Int>
)

@Composable
fun rememberFloatingCollapseState(
    spoilerGroups: List<SpoilerRoleGroup>,
    revealedRoleIds: Map<Int, Boolean>,
    envelopeBounds: Map<Int, EnvelopeVerticalBounds>,
    scrollState: ScrollState,
    viewportHeightPx: Int
): State<FloatingCollapseState?> {
    val density = LocalDensity.current
    val headerOffsetPx = with(density) { 44.dp.roundToPx() }
    val footerOffsetPx = with(density) { 48.dp.roundToPx() }

    return remember(
        spoilerGroups,
        revealedRoleIds,
        envelopeBounds,
        scrollState,
        viewportHeightPx,
        headerOffsetPx,
        footerOffsetPx
    ) {
        derivedStateOf {
            if (viewportHeightPx <= 0) return@derivedStateOf null
            val expandedGroups = spoilerGroups.filter { revealedRoleIds[it.role.id] == true }
            if (expandedGroups.isEmpty()) return@derivedStateOf null

            val viewportTop = scrollState.value
            val viewportBottom = viewportTop + viewportHeightPx

            val activeGroup = expandedGroups.firstOrNull { grp ->
                val bounds = envelopeBounds[grp.role.id] ?: return@firstOrNull false
                (viewportTop > bounds.topPx + headerOffsetPx) &&
                    ((bounds.bottomPx - footerOffsetPx) > viewportBottom)
            } ?: return@derivedStateOf null

            val label = if (expandedGroups.size == 1) {
                "收起${activeGroup.role.name}"
            } else {
                "收起全部"
            }

            FloatingCollapseState(
                group = activeGroup,
                label = label,
                expandedGroupIds = expandedGroups.map { it.role.id }
            )
        }
    }
}

fun collapseEnvelopesWithSmoothScroll(
    roleIdsToCollapse: List<Int>,
    revealedRoleIds: MutableMap<Int, Boolean>,
    envelopeBounds: Map<Int, EnvelopeVerticalBounds>,
    scrollState: ScrollState,
    coroutineScope: CoroutineScope,
    topMarginPx: Int
) {
    val anchorTopPx = roleIdsToCollapse.mapNotNull { envelopeBounds[it]?.topPx }.minOrNull()
    roleIdsToCollapse.forEach { revealedRoleIds[it] = false }
    if (anchorTopPx != null) {
        val targetY = (anchorTopPx - topMarginPx).coerceAtLeast(0)
        if (scrollState.value > targetY) {
            coroutineScope.launch {
                scrollState.animateScrollTo(targetY, animationSpec = tween(220))
            }
        }
    }
}

@Composable
fun FloatingAnswerCollapsePill(
    state: FloatingCollapseState?,
    onClick: (FloatingCollapseState) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    var lastState by remember { mutableStateOf(state) }
    if (state != null) {
        lastState = state
    }
    val renderState = state ?: lastState

    AnimatedVisibility(
        visible = state != null,
        enter = fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 2 },
        exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 },
        modifier = modifier
    ) {
        if (renderState != null) {
            val accentColor = resolveRoleColor(colors, renderState.group.role.color_token)
            val inkOnAccent = Color(0xFFFEFDF9)
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = accentColor,
                contentColor = inkOnAccent,
                shadowElevation = 6.dp,
                border = BorderStroke(1.5.dp, inkOnAccent.copy(alpha = 0.88f))
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onClick(renderState) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StationeryIcon(name = "eye-off", size = 15.dp, tint = inkOnAccent)
                    Text(
                        text = renderState.label,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = inkOnAccent,
                        maxLines = 1
                    )
                    StationeryIcon(name = "chevron-up", size = 15.dp, tint = inkOnAccent)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReviewAnswerEnvelope(
    group: SpoilerRoleGroup,
    allRoles: List<AttachmentRoleDto>,
    expanded: Boolean,
    imageHeight: Dp = 240.dp,
    videoHeight: Dp = 160.dp,
    onToggle: () -> Unit,
    onOpenScopedImages: (imageUrls: List<String>, attachmentIds: List<String>, initialIndex: Int) -> Unit,
    onOpenVideo: (String) -> Unit,
    onCollapseFromBottom: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    val accentColor = resolveRoleColor(colors, group.role.color_token)

    val summaryChips = remember(group) {
        buildList {
            if (!group.answerText.isNullOrBlank()) add("文字解析")
            val imgs = group.attachments.count { it.file_type?.equals("IMAGE", ignoreCase = true) == true }
            val auds = group.attachments.count { it.file_type?.equals("AUDIO", ignoreCase = true) == true }
            val vids = group.attachments.count { it.file_type?.equals("VIDEO", ignoreCase = true) == true }
            if (imgs > 0) add("${imgs} 张图片")
            if (auds > 0) add("${auds} 段录音")
            if (vids > 0) add("${vids} 个视频")
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = tween(220))
    ) {
        if (!expanded) {
            val dashColor = colors.edge
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.paper3)
                    .drawBehind {
                        drawRoundRect(
                            color = dashColor,
                            cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                            style = Stroke(
                                width = 2.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                            )
                        )
                    }
                    .padding(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(accentColor.copy(alpha = 0.14f))
                                .border(1.dp, accentColor.copy(alpha = 0.45f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            StationeryIcon(name = "lock", size = 14.dp, tint = accentColor)
                        }
                        Text(
                            text = "${group.role.name}已折叠",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = colors.textPrimary
                        )
                    }

                    if (summaryChips.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            summaryChips.forEach { chip ->
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = colors.cardBg,
                                    border = BorderStroke(1.dp, colors.rule)
                                ) {
                                    Text(
                                        text = chip,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textSecondary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }

                    StationeryPrimaryButton(
                        text = "揭晓${group.role.name}",
                        iconName = "eye",
                        onClick = onToggle,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else {
            val collapseLabel = "收起${group.role.name}"
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = colors.cardBg,
                border = BorderStroke(1.5.dp, accentColor.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(accentColor)
                            )
                            Text(
                                text = group.role.name,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = accentColor
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(accentColor.copy(alpha = 0.14f))
                                .border(1.5.dp, accentColor.copy(alpha = 0.72f), RoundedCornerShape(999.dp))
                                .clickable { onToggle() }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            StationeryIcon(name = "eye-off", size = 14.dp, tint = accentColor)
                            Text(
                                text = collapseLabel,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = accentColor
                            )
                        }
                    }

                    if (!group.answerText.isNullOrBlank()) {
                        StationeryLinedNoteBox(
                            text = group.answerText,
                            emptyPlaceholder = ""
                        )
                    }

                    if (group.attachments.isNotEmpty()) {
                        ReviewMediaSection(
                            attachments = group.attachments,
                            roles = allRoles,
                            showRoleBadge = true,
                            imageHeight = imageHeight,
                            videoHeight = videoHeight,
                            onOpenScopedImages = onOpenScopedImages,
                            onOpenVideo = onOpenVideo
                        )
                    }

                    val edgeColor = colors.edge
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .drawBehind {
                                drawLine(
                                    color = edgeColor,
                                    start = Offset(0f, 0.5f),
                                    end = Offset(size.width, 0.5f),
                                    strokeWidth = 1.5.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                                )
                            }
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(accentColor.copy(alpha = 0.30f))
                            .padding(bottom = 2.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.cardBg)
                                .background(accentColor.copy(alpha = 0.14f))
                                .border(1.5.dp, accentColor.copy(alpha = 0.78f), RoundedCornerShape(12.dp))
                                .clickable { (onCollapseFromBottom ?: onToggle)() }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StationeryIcon(name = "eye-off", size = 16.dp, tint = accentColor)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = collapseLabel,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = accentColor
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            StationeryIcon(name = "chevron-up", size = 16.dp, tint = accentColor)
                        }
                    }
                }
            }
        }
    }
}
