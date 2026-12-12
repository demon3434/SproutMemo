package com.sproutmemo.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.ui.theme.LocalAppColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * 通用底部悬浮气泡提示语义级别。
 */
enum class ToastTone {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

/**
 * 单条悬浮气泡提示消息实体。
 */
data class SproutToastMessage(
    val id: Long,
    val text: String,
    val tone: ToastTone
)

/**
 * 可由局部容器覆写的基础底部避让间距。
 */
val LocalToastBottomOffset = compositionLocalOf { 20.dp }

/**
 * 全局统一悬浮气泡提示控制器。
 * 通过单调递增 id 保证连续触发时即时替换文本并重置消失计时，
 * 并通过宿主栈保证存在多个 Window（如全屏 Dialog）时仅最顶层宿主显示，避免双影。
 */
object SproutToastController {
    private val nextId = AtomicLong(0L)

    private val _currentToast = MutableStateFlow<SproutToastMessage?>(null)
    val currentToast: StateFlow<SproutToastMessage?> = _currentToast

    private val _hostStack = MutableStateFlow<List<String>>(emptyList())
    val hostStack: StateFlow<List<String>> = _hostStack

    private val _bottomAvoidanceStack = MutableStateFlow<List<Pair<String, Int>>>(emptyList())
    val bottomAvoidanceStack: StateFlow<List<Pair<String, Int>>> = _bottomAvoidanceStack

    fun show(text: String, tone: ToastTone = ToastTone.INFO) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val id = nextId.incrementAndGet()
        _currentToast.value = SproutToastMessage(id = id, text = trimmed, tone = tone)
    }

    fun info(text: String) = show(text, ToastTone.INFO)

    fun success(text: String) = show(text, ToastTone.SUCCESS)

    fun warning(text: String) = show(text, ToastTone.WARNING)

    fun error(text: String) = show(text, ToastTone.ERROR)

    fun dismiss(id: Long? = null) {
        _currentToast.update { current ->
            if (id == null || current?.id == id) null else current
        }
    }

    fun registerHost(hostId: String) {
        _hostStack.update { stack ->
            stack.filterNot { it == hostId } + hostId
        }
    }

    fun unregisterHost(hostId: String) {
        _hostStack.update { stack ->
            val idx = stack.indexOfLast { it == hostId }
            if (idx >= 0) stack.toMutableList().apply { removeAt(idx) } else stack
        }
    }

    fun setBottomAvoidance(key: String, offsetDp: Int) {
        _bottomAvoidanceStack.update { stack ->
            stack.filterNot { it.first == key } + (key to offsetDp.coerceAtLeast(0))
        }
    }

    fun clearBottomAvoidance(key: String) {
        _bottomAvoidanceStack.update { stack ->
            stack.filterNot { it.first == key }
        }
    }
}

/**
 * 供底部常驻浮层（如语音输入浮岛）声明自身避让高度，使悬浮气泡自动上移防遮挡。
 */
@Composable
fun RegisterToastBottomAvoidance(offsetDp: Int) {
    val avoidanceKey = remember { UUID.randomUUID().toString() }
    DisposableEffect(avoidanceKey, offsetDp) {
        SproutToastController.setBottomAvoidance(avoidanceKey, offsetDp)
        onDispose {
            SproutToastController.clearBottomAvoidance(avoidanceKey)
        }
    }
}

/**
 * 暖纸手账风格底部悬浮气泡提示宿主组件。
 * 不占据底层布局空间，且不拦截气泡区域之外的任意触摸事件。
 */
@Composable
fun BoxScope.SproutToastHost(
    modifier: Modifier = Modifier,
    bottomOffset: Dp = LocalToastBottomOffset.current,
    applySystemInsetPadding: Boolean = true
) {
    val colors = LocalAppColors.current
    val hostId = remember { UUID.randomUUID().toString() }
    DisposableEffect(hostId) {
        SproutToastController.registerHost(hostId)
        onDispose {
            SproutToastController.unregisterHost(hostId)
        }
    }

    val hostStack by SproutToastController.hostStack.collectAsState()
    val avoidanceStack by SproutToastController.bottomAvoidanceStack.collectAsState()
    val currentToast by SproutToastController.currentToast.collectAsState()

    val isTopmostHost = hostStack.lastOrNull() == hostId
    val avoidanceDp = avoidanceStack.lastOrNull()?.second ?: 0
    val effectiveBottomOffset = maxOf(bottomOffset, avoidanceDp.dp)

    LaunchedEffect(currentToast?.id, isTopmostHost) {
        val active = currentToast
        if (isTopmostHost && active != null) {
            val durationMs = when (active.tone) {
                ToastTone.WARNING, ToastTone.ERROR -> 3200L
                ToastTone.INFO, ToastTone.SUCCESS -> 2600L
            }
            delay(durationMs)
            SproutToastController.dismiss(active.id)
        }
    }

    val visibleToast = if (isTopmostHost) currentToast else null
    var positionModifier = modifier.align(Alignment.BottomCenter)
    if (applySystemInsetPadding) {
        positionModifier = positionModifier
            .navigationBarsPadding()
            .imePadding()
    }
    positionModifier = positionModifier.padding(
        start = 20.dp,
        end = 20.dp,
        bottom = effectiveBottomOffset
    )

    Box(modifier = positionModifier) {
        AnimatedVisibility(
            visible = visibleToast != null,
            enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 })
        ) {
            visibleToast?.let { toast ->
                val (accentColor, iconName) = when (toast.tone) {
                    ToastTone.INFO -> colors.neonBlue to "sprout"
                    ToastTone.SUCCESS -> colors.neonGreen to "check"
                    ToastTone.WARNING -> colors.neonAmber to "mastery-partial"
                    ToastTone.ERROR -> colors.neonRed to "close"
                }
                val dismissInteraction = remember { MutableInteractionSource() }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.cardBg.copy(alpha = 0.98f),
                    border = BorderStroke(1.5.dp, accentColor.copy(alpha = 0.72f)),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .clickable(
                            interactionSource = dismissInteraction,
                            indication = null
                        ) {
                            SproutToastController.dismiss(toast.id)
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(accentColor.copy(alpha = 0.14f))
                        ) {
                            StationeryIcon(
                                name = iconName,
                                size = 14.dp,
                                tint = accentColor
                            )
                        }
                        Text(
                            text = toast.text,
                            color = colors.textPrimary,
                            fontSize = 13.5.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

