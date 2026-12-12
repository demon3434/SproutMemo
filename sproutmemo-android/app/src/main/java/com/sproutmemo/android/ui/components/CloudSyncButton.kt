package com.sproutmemo.android.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.data.sync.CloudSyncStage
import com.sproutmemo.android.data.sync.CloudSyncUiState
import com.sproutmemo.android.ui.theme.LocalAppColors

/**
 * 顶栏常驻四态云同步按钮（学生/家长双角色可用）：
 * - IDLE：云朵对勾（静默健康）
 * - SYNCING：脉冲动效 + 进行中任务角标
 * - WAITING：琥珀色等待（含仅 Wi-Fi 视频暂停或等待重连）
 * - ATTENTION：红点警告（冲突/永久失败需用户介入）
 */
@Composable
fun CloudSyncButton(
    cloudState: CloudSyncUiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    val pulseTransition = rememberInfiniteTransition(label = "cloud_sync_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.45f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cloud_pulse_alpha"
    )

    val (iconName, iconTint, badgeBg, badgeCount) = when (cloudState.stage) {
        CloudSyncStage.IDLE -> Quadruple(
            "cloud-check",
            colors.neonGreen,
            colors.neonGreen,
            0
        )
        CloudSyncStage.SYNCING -> Quadruple(
            "cloud",
            colors.neonBlue,
            colors.neonBlue,
            cloudState.totalCount.coerceAtLeast(1)
        )
        CloudSyncStage.WAITING -> Quadruple(
            "cloud",
            colors.neonAmber,
            colors.neonAmber,
            cloudState.totalCount.coerceAtLeast(1)
        )
        CloudSyncStage.ATTENTION -> Quadruple(
            "cloud-alert",
            colors.neonRed,
            colors.neonRed,
            cloudState.attentionCount.coerceAtLeast(cloudState.totalCount).coerceAtLeast(1)
        )
    }

    IconButton(
        onClick = onClick,
        modifier = modifier
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(32.dp)
        ) {
            StationeryIcon(
                name = iconName,
                size = 21.dp,
                tint = iconTint,
                modifier = Modifier.alpha(
                    if (cloudState.stage == CloudSyncStage.SYNCING) pulseAlpha else 1f
                )
            )
            if (badgeCount > 0) {
                val badgeText = if (badgeCount > 99) "99+" else badgeCount.toString()
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 3.dp, y = (-2).dp)
                        .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                        .background(badgeBg, CircleShape)
                        .border(1.dp, colors.cardBg, CircleShape)
                        .padding(horizontal = 4.dp)
                ) {
                    Text(
                        text = badgeText,
                        color = Color.White,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 10.sp
                    )
                }
            }
        }
    }
}

private data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)

