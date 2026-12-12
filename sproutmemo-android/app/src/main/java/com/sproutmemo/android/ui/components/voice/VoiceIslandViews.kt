package com.sproutmemo.android.ui.components.voice

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.ui.components.StationeryIcon
import kotlin.math.sin

internal fun formatVoiceDuration(seconds: Int): String {
    val mins = (seconds / 60).coerceAtLeast(0)
    val secs = (seconds % 60).coerceAtLeast(0)
    return "%02d:%02d".format(mins, secs)
}

@Composable
internal fun LiveVoiceWaveform(
    amplitude: Float,
    tint: Color,
    isPausedOrWarning: Boolean = false,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "sprout_voice_wave")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )

    val ampFactor = amplitude.coerceIn(0.15f, 1f)
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.height(24.dp)
    ) {
        val barWeights = listOf(0.55f, 0.85f, 1.0f, 0.75f, 0.95f, 0.6f)
        barWeights.forEachIndexed { idx, base ->
            val wave = if (isPausedOrWarning) {
                0.28f
            } else {
                val osc = ((sin(phase + idx * 0.95f) + 1f) * 0.5f)
                (0.25f + (0.35f + osc * 0.65f) * ampFactor * base).coerceIn(0.22f, 1f)
            }
            Box(
                modifier = Modifier
                    .width(3.5.dp)
                    .height((22f * wave).coerceIn(5f, 22f).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(tint)
            )
        }
    }
}

@Composable
internal fun FloatingTargetPickerBubble(
    visible: Boolean,
    targets: List<VoiceTargetField>,
    activeTarget: VoiceTargetField,
    palette: VoiceIslandPalette,
    onSelectTarget: (VoiceTargetField) -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.9f),
        exit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.9f),
        modifier = modifier
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = palette.islandBg,
            border = BorderStroke(1.2.dp, palette.islandBorder),
            shadowElevation = 10.dp
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp)
            ) {
                targets.forEach { field ->
                    val selected = field.id == activeTarget.id
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) palette.accentPrimary.copy(alpha = 0.26f) else Color.Transparent,
                        border = if (selected) BorderStroke(1.dp, palette.accentPrimary) else null,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelectTarget(field) }
                    ) {
                        Text(
                            text = field.shortLabel,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) palette.accentPrimary else palette.onIslandSecondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SilentTargetFieldTrigger(
    activeTarget: VoiceTargetField,
    expanded: Boolean,
    palette: VoiceIslandPalette,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp))
            .clickable { onToggleExpand() }
            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp)
    ) {
        StationeryIcon(name = "pen", size = 12.dp, tint = palette.accentPrimary)
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = "${activeTarget.shortLabel} ${if (expanded) "▴" else "▾"}",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = palette.accentPrimary
        )
    }
}

