package com.sproutmemo.android.ui.components

import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import com.sproutmemo.android.ui.theme.LocalAppColors
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 全屏沉浸式图片预览公共壳组件（供编辑态与查看态大图预览复用）。
 * 支持 Edge-to-Edge 系统栏联动显隐、画布边界裁剪与平移约束、单击切换控件显隐及缩放手势唤醒。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ImmersiveImagePreviewShell(
    imageModel: Any,
    contentDescription: String,
    rotationDegrees: Float,
    resetKey: Any,
    pageIndicator: String? = null,
    canPrevPage: Boolean = false,
    canNextPage: Boolean = false,
    onPrevPage: (() -> Unit)? = null,
    onNextPage: (() -> Unit)? = null,
    onRotateLeft: () -> Unit,
    onRotateRight: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current
    var zoomScale by remember(resetKey) { mutableFloatStateOf(1f) }
    var panOffset by remember(resetKey) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    var controlsVisible by remember { mutableStateOf(true) }
    var interactionTick by remember { mutableLongStateOf(0L) }

    val wakeControls = {
        controlsVisible = true
        interactionTick++
    }

    LaunchedEffect(controlsVisible, interactionTick) {
        if (controlsVisible) {
            delay(2500L)
            controlsVisible = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        val view = LocalView.current
        val dialogWindow = (view.parent as? DialogWindowProvider)?.window

        SideEffect {
            dialogWindow?.let { win ->
                WindowCompat.setDecorFitsSystemWindows(win, false)
                win.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                win.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val targetMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                    if (win.attributes.layoutInDisplayCutoutMode != targetMode) {
                        win.attributes = win.attributes.apply {
                            layoutInDisplayCutoutMode = targetMode
                        }
                    }
                }
                win.setDimAmount(0f)
                win.setBackgroundDrawable(ColorDrawable(android.graphics.Color.BLACK))
                val controller = WindowCompat.getInsetsController(win, view)
                controller.isAppearanceLightStatusBars = false
                controller.isAppearanceLightNavigationBars = false
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
        }

        DisposableEffect(dialogWindow) {
            onDispose {
                dialogWindow?.let { win ->
                    WindowCompat.getInsetsController(win, view)
                        .show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clipToBounds()
        ) {
            // Zoomable & Pannable Image Layer
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .onSizeChanged { containerSize = it }
                    .pointerInput(resetKey) {
                        detectTapGestures(
                            onTap = {
                                controlsVisible = !controlsVisible
                                if (controlsVisible) {
                                    interactionTick++
                                }
                            },
                            onDoubleTap = {
                                if (zoomScale > 1.05f) {
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                } else {
                                    zoomScale = 2.4f
                                }
                                wakeControls()
                            }
                        )
                    }
                    .pointerInput(resetKey) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (zoomScale * zoom).coerceIn(0.5f, 5.0f)
                            zoomScale = newScale
                            if (abs(zoom - 1f) > 0.01f) {
                                wakeControls()
                            }
                            if (newScale > 1.0f) {
                                val maxX = ((containerSize.width * (newScale - 1f)) / 2f).coerceAtLeast(0f)
                                val maxY = ((containerSize.height * (newScale - 1f)) / 2f).coerceAtLeast(0f)
                                panOffset = Offset(
                                    x = (panOffset.x + pan.x).coerceIn(-maxX, maxX),
                                    y = (panOffset.y + pan.y).coerceIn(-maxY, maxY)
                                )
                            } else {
                                panOffset = Offset.Zero
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = imageModel,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = zoomScale
                            scaleY = zoomScale
                            translationX = panOffset.x
                            translationY = panOffset.y
                            rotationZ = rotationDegrees
                        }
                )
            }

            // Top Chrome Bar (Gradient + Page Indicator + Close)
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)
                            )
                        )
                        .displayCutoutPadding()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (pageIndicator != null) {
                        Text(
                            text = pageIndicator,
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(40.dp)
                            .background(colors.cardBg.copy(alpha = 0.88f), CircleShape)
                            .border(1.dp, colors.edge, CircleShape)
                    ) {
                        StationeryIcon(
                            name = "close",
                            size = 18.dp,
                            tint = colors.textPrimary
                        )
                    }
                }
            }

            // Bottom Floating Toolbar (Rotation + Zoom + Optional Pagination)
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))
                            )
                        )
                        .displayCutoutPadding()
                        .padding(horizontal = 12.dp, vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .background(colors.cardBg.copy(alpha = 0.94f), RoundedCornerShape(24.dp))
                            .border(1.dp, colors.edge, RoundedCornerShape(24.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (onPrevPage != null && onNextPage != null) {
                            TextButton(
                                onClick = {
                                    wakeControls()
                                    onPrevPage()
                                },
                                enabled = canPrevPage,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier.defaultMinSize(minWidth = 30.dp, minHeight = 32.dp)
                            ) {
                                StationeryIcon(
                                    name = "chevron-left",
                                    size = 16.dp,
                                    tint = if (canPrevPage) colors.textPrimary else colors.textSecondary.copy(alpha = 0.35f)
                                )
                            }
                            TextButton(
                                onClick = {
                                    wakeControls()
                                    onNextPage()
                                },
                                enabled = canNextPage,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier.defaultMinSize(minWidth = 30.dp, minHeight = 32.dp)
                            ) {
                                StationeryIcon(
                                    name = "chevron-right",
                                    size = 16.dp,
                                    tint = if (canNextPage) colors.textPrimary else colors.textSecondary.copy(alpha = 0.35f)
                                )
                            }
                            Text("|", color = colors.rule, fontSize = 14.sp)
                        }

                        // Rotate Left / Right integrated in bottom bar
                        TextButton(
                            onClick = {
                                wakeControls()
                                onRotateLeft()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.defaultMinSize(minWidth = 32.dp, minHeight = 32.dp)
                        ) {
                            PhotoFrameRotateIcon(
                                size = 18.dp,
                                tint = colors.textPrimary,
                                clockwise = false
                            )
                        }
                        TextButton(
                            onClick = {
                                wakeControls()
                                onRotateRight()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.defaultMinSize(minWidth = 32.dp, minHeight = 32.dp)
                        ) {
                            PhotoFrameRotateIcon(
                                size = 18.dp,
                                tint = colors.textPrimary,
                                clockwise = true
                            )
                        }

                        Text("|", color = colors.rule, fontSize = 14.sp)

                        TextButton(
                            onClick = {
                                wakeControls()
                                zoomScale = (zoomScale - 0.25f).coerceAtLeast(0.5f)
                                if (zoomScale <= 1.0f) panOffset = Offset.Zero
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.defaultMinSize(minWidth = 30.dp, minHeight = 32.dp)
                        ) {
                            StationeryIcon(name = "minus", size = 15.dp, tint = colors.textPrimary)
                        }
                        Text(
                            text = "${(zoomScale * 100).roundToInt()}%",
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 2.dp)
                        )
                        TextButton(
                            onClick = {
                                wakeControls()
                                zoomScale = (zoomScale + 0.25f).coerceAtMost(5.0f)
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.defaultMinSize(minWidth = 30.dp, minHeight = 32.dp)
                        ) {
                            StationeryIcon(name = "plus", size = 15.dp, tint = colors.textPrimary)
                        }
                        TextButton(
                            onClick = {
                                wakeControls()
                                zoomScale = 1f
                                panOffset = Offset.Zero
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.defaultMinSize(minWidth = 32.dp, minHeight = 32.dp)
                        ) {
                            Text("重置", color = colors.neonBlue, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

