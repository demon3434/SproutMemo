package com.sproutmemo.android.ui.components.voice

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.sproutmemo.android.ui.theme.AppThemeColors

@Immutable
internal data class VoiceIslandPalette(
    val islandBg: Color,
    val cancelIslandBg: Color,
    val islandBorder: Color,
    val actionPillBg: Color,
    val onActionPill: Color,
    val onIslandPrimary: Color,
    val onIslandSecondary: Color,
    val accentPrimary: Color,
    val accentSuccess: Color,
    val accentDanger: Color,
    val accentLock: Color,
    val targetBubbleIdleBg: Color
)

private fun ensureBrightOnDarkIsland(color: Color, minLuminance: Float = 0.36f): Color {
    return if (color.luminance() < minLuminance) {
        lerp(color, Color.White, 0.32f)
    } else {
        color
    }
}

internal fun buildVoiceIslandPalette(theme: AppThemeColors): VoiceIslandPalette {
    val deepAnchor = Color(0xFF10131E)
    val islandBg = if (theme.isDark) {
        lerp(theme.cardBg, theme.neonBlue, 0.12f).copy(alpha = 0.96f)
    } else {
        lerp(theme.textPrimary, deepAnchor, 0.26f).copy(alpha = 0.95f)
    }

    val accentPrimary = ensureBrightOnDarkIsland(theme.neonBlue)
    val accentSuccess = ensureBrightOnDarkIsland(theme.neonGreen)
    val accentDanger = ensureBrightOnDarkIsland(
        if (theme.isDark) theme.neonRed else lerp(theme.neonRed, Color(0xFFFF3B5C), 0.35f),
        minLuminance = 0.28f
    )
    val accentLock = ensureBrightOnDarkIsland(theme.neonAmber)

    val actionPillBg = if (theme.neonBlue.luminance() < 0.12f) accentPrimary else theme.neonBlue
    val onActionPill = if (actionPillBg.luminance() > 0.46f) Color(0xFF151824) else Color.White

    return VoiceIslandPalette(
        islandBg = islandBg,
        cancelIslandBg = lerp(islandBg, Color(0xFF7A1020), 0.62f),
        islandBorder = accentPrimary.copy(alpha = if (theme.isDark) 0.85f else 0.72f),
        actionPillBg = actionPillBg,
        onActionPill = onActionPill,
        onIslandPrimary = Color.White,
        onIslandSecondary = Color.White.copy(alpha = 0.78f),
        accentPrimary = accentPrimary,
        accentSuccess = accentSuccess,
        accentDanger = accentDanger,
        accentLock = accentLock,
        targetBubbleIdleBg = lerp(islandBg, Color.Black, 0.15f).copy(alpha = 0.90f)
    )
}

