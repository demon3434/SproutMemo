package com.sproutmemo.android.ui.components.voice

import android.Manifest
import android.content.pm.PackageManager
import com.sproutmemo.android.ui.components.RegisterToastBottomAvoidance
import com.sproutmemo.android.ui.components.SproutToastController
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.sproutmemo.android.data.remote.DiagnosticLogger
import com.sproutmemo.android.stt.SttCoordinator
import com.sproutmemo.android.stt.SttStartOutcome
import com.sproutmemo.android.stt.TooShortAudioException
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.theme.LocalAppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot

private enum class GestureReleaseIntent {
    NONE,
    CANCEL,
    LOCK_HANDS_FREE,
    STOP_AND_TRANSCRIBE
}

/**
 * Reusable floating Voice Island overlay supporting multi-target and single-target modes,
 * <250ms tap-to-lock and >=250ms hold-to-talk gestures without obstructing underlying scroll/inputs.
 */
@Composable
fun BoxScope.VoiceIslandOverlay(
    targets: List<VoiceTargetField>,
    voiceController: VoiceFormController,
    sttCoordinator: SttCoordinator,
    canStartSession: () -> String? = { null },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    val themeColors = LocalAppColors.current
    val palette = remember(themeColors) { buildVoiceIslandPalette(themeColors) }

    val sttUiState by sttCoordinator.uiState.collectAsState()
    RegisterToastBottomAvoidance(if (sttUiState.isFeatureEnabled) 96 else 20)
    val liveAmplitude by sttCoordinator.liveAmplitudeFlow.collectAsState()

    LaunchedEffect(Unit) {
        sttCoordinator.prepareForEditor()
    }

    LaunchedEffect(targets) {
        if (targets.isNotEmpty() && targets.none { it.id == voiceController.activeTargetField.id }) {
            voiceController.activeTargetField = targets.first()
            voiceController.targetSelectorExpanded = false
        }
    }

    if (!sttUiState.isFeatureEnabled || targets.isEmpty()) {
        return
    }

    val isMultiTarget = targets.size > 1
    val activeTargetField = voiceController.activeTargetField
    val targetSelectorExpanded = voiceController.targetSelectorExpanded && isMultiTarget

    var mode by remember { mutableStateOf(VoiceIslandMode.IDLE) }
    var hoverTarget by remember { mutableStateOf(VoiceHoverTarget.NONE) }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    var lockedSessionTarget by remember { mutableStateOf(activeTargetField) }

    val currentTargetRef by rememberUpdatedState(activeTargetField)
    val canStartRef by rememberUpdatedState(canStartSession)

    BackHandler(enabled = targetSelectorExpanded) {
        voiceController.targetSelectorExpanded = false
    }

    val isTimerRunning = mode == VoiceIslandMode.PRESSING_WARMUP ||
        mode == VoiceIslandMode.HOLD_TALKING ||
        mode == VoiceIslandMode.LOCKED_HANDS_FREE

    LaunchedEffect(isTimerRunning) {
        if (isTimerRunning) {
            elapsedSeconds = 0
            while (true) {
                delay(1000L)
                elapsedSeconds += 1
            }
        } else {
            elapsedSeconds = 0
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            voiceController.targetSelectorExpanded = false
            scope.launch {
                sttCoordinator.cancelSession()
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            SproutToastController.success("已获取麦克风权限，轻点或按住即可说话～")
        } else {
            DiagnosticLogger.log("VoiceIsland", "W", "RECORD_AUDIO permission denied")
            SproutToastController.warning("语音输入需要麦克风录音权限哦！")
        }
    }

    fun cancelActiveVoiceSession() {
        scope.launch {
            sttCoordinator.cancelSession()
            hoverTarget = VoiceHoverTarget.NONE
            mode = VoiceIslandMode.IDLE
        }
    }

    fun finishAndTranscribeSession(targetFieldForSession: VoiceTargetField) {
        scope.launch {
            hoverTarget = VoiceHoverTarget.NONE
            mode = VoiceIslandMode.TRANSCRIBING
            try {
                val outcome = sttCoordinator.stopAndTranscribe()
                withContext(Dispatchers.Main) {
                    outcome.onSuccess { rawText ->
                        val trimmed = rawText.trim()
                        val cleanText = trimmed.replace(Regex("^[?。.,！!？\\s]+$"), "")
                        if (cleanText.isNotBlank()) {
                            voiceController.appendVoiceText(targetFieldForSession, trimmed)
                        } else {
                            SproutToastController.info("没听清，再说一次试试吧～")
                        }
                    }.onFailure { err ->
                        if (err is TooShortAudioException) {
                            SproutToastController.info("说话时间太短啦，轻点可免提长录、按住可对讲哦～")
                        } else {
                            DiagnosticLogger.log("VoiceIsland", "E", "STT failed: ${err.message}", err)
                            SproutToastController.error("语音识别失败: ${err.message}")
                        }
                    }
                }
            } finally {
                withContext(Dispatchers.Main) {
                    mode = VoiceIslandMode.IDLE
                }
            }
        }
    }

    Box(
        modifier = modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.BottomEnd
    ) {
        AnimatedVisibility(
            visible = mode != VoiceIslandMode.IDLE,
            enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AnimatedVisibility(
                    visible = mode == VoiceIslandMode.HOLD_TALKING,
                    enter = fadeIn() + slideInVertically(initialOffsetY = { it / 3 }),
                    exit = fadeOut()
                ) {
                    VoiceSpatialTargetsRow(
                        hoverTarget = hoverTarget,
                        palette = palette
                    )
                }

                ExpandedVoiceIslandBar(
                    mode = mode,
                    activeTarget = lockedSessionTarget,
                    showTargetLabel = isMultiTarget,
                    hoverTarget = hoverTarget,
                    palette = palette,
                    amplitude = liveAmplitude,
                    elapsedSeconds = elapsedSeconds,
                    onCancelLocked = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        cancelActiveVoiceSession()
                    },
                    onFinishLocked = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        finishAndTranscribeSession(lockedSessionTarget)
                    }
                )
            }
        }

        if (mode == VoiceIslandMode.IDLE ||
            mode == VoiceIslandMode.PRESSING_WARMUP ||
            mode == VoiceIslandMode.HOLD_TALKING
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier
                    .padding(end = 18.dp, bottom = 14.dp)
                    .onGloballyPositioned { coords ->
                        voiceController.selectorSafeBoundsInRoot = coords.boundsInRoot()
                    }
                    .alpha(if (mode == VoiceIslandMode.IDLE) 1f else 0f)
            ) {
                if (isMultiTarget) {
                    FloatingTargetPickerBubble(
                        visible = targetSelectorExpanded && mode == VoiceIslandMode.IDLE,
                        targets = targets,
                        activeTarget = activeTargetField,
                        palette = palette,
                        onSelectTarget = { selected ->
                            focusManager.clearFocus()
                            keyboardController?.hide()
                            voiceController.selectTargetSilently(selected)
                        },
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = palette.islandBg,
                    border = BorderStroke(1.5.dp, palette.islandBorder),
                    shadowElevation = 10.dp
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = if (isMultiTarget) 0.dp else 4.dp, end = 4.dp)
                    ) {
                        if (isMultiTarget) {
                            SilentTargetFieldTrigger(
                                activeTarget = activeTargetField,
                                expanded = targetSelectorExpanded,
                                palette = palette,
                                onToggleExpand = {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                    voiceController.targetSelectorExpanded = !targetSelectorExpanded
                                }
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = palette.actionPillBg,
                            shadowElevation = 2.dp,
                            modifier = Modifier
                                .padding(vertical = 4.dp)
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        if (mode != VoiceIslandMode.IDLE) {
                                            return@awaitEachGesture
                                        }
                                        down.consume()

                                        val blockReason = canStartRef()
                                        if (blockReason != null) {
                                            SproutToastController.warning(blockReason)
                                            return@awaitEachGesture
                                        }

                                        voiceController.targetSelectorExpanded = false
                                        val sessionTarget = currentTargetRef
                                        lockedSessionTarget = sessionTarget
                                        voiceController.captureLatch(sessionTarget)
                                        focusManager.clearFocus()
                                        keyboardController?.hide()

                                        val hasPerm = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (!hasPerm) {
                                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            return@awaitEachGesture
                                        }

                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        val downTimeMs = System.currentTimeMillis()
                                        hoverTarget = VoiceHoverTarget.NONE
                                        mode = VoiceIslandMode.PRESSING_WARMUP

                                        var startOutcome: SttStartOutcome? = null
                                        var gestureReleased = false
                                        var releaseIntent = GestureReleaseIntent.NONE

                                        val startJob = scope.launch {
                                            val outcome = sttCoordinator.startSession()
                                            startOutcome = outcome
                                            when (outcome) {
                                                SttStartOutcome.STARTED -> {
                                                    if (gestureReleased) {
                                                        when (releaseIntent) {
                                                            GestureReleaseIntent.CANCEL -> cancelActiveVoiceSession()
                                                            GestureReleaseIntent.STOP_AND_TRANSCRIBE -> {
                                                                finishAndTranscribeSession(sessionTarget)
                                                            }
                                                            GestureReleaseIntent.LOCK_HANDS_FREE,
                                                            GestureReleaseIntent.NONE -> {
                                                                mode = VoiceIslandMode.LOCKED_HANDS_FREE
                                                            }
                                                        }
                                                    }
                                                }
                                                SttStartOutcome.NO_AVAILABLE_ENGINE -> {
                                                    mode = VoiceIslandMode.IDLE
                                                    SproutToastController.warning("当前未配置可用语音引擎，请前往「设置 → 语音输入设置」下载启用离线模型")
                                                }
                                                SttStartOutcome.FEATURE_DISABLED -> {
                                                    mode = VoiceIslandMode.IDLE
                                                }
                                                SttStartOutcome.DEVICE_START_FAILED -> {
                                                    mode = VoiceIslandMode.IDLE
                                                    SproutToastController.error("无法启动录音或语音服务")
                                                }
                                            }
                                        }

                                        val warmupJob = scope.launch {
                                            delay(250L)
                                            if (!gestureReleased && mode == VoiceIslandMode.PRESSING_WARMUP) {
                                                mode = VoiceIslandMode.HOLD_TALKING
                                            }
                                        }

                                        var totalDragPx = Offset.Zero
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id }
                                            if (change == null || !change.pressed) {
                                                break
                                            }
                                            totalDragPx += change.positionChange()
                                            change.consume()

                                            val dragDpX = with(density) { totalDragPx.x.toDp().value }
                                            val dragDpY = with(density) { totalDragPx.y.toDp().value }

                                            if (mode == VoiceIslandMode.PRESSING_WARMUP &&
                                                (dragDpY < -34f || dragDpX <= -34f)
                                            ) {
                                                mode = VoiceIslandMode.HOLD_TALKING
                                            }

                                            val detectedHover = when {
                                                dragDpX <= -44f && dragDpY > -95f -> VoiceHoverTarget.LOCK
                                                dragDpY < -46f -> VoiceHoverTarget.CANCEL
                                                else -> VoiceHoverTarget.NONE
                                            }
                                            if (detectedHover != hoverTarget) {
                                                hoverTarget = detectedHover
                                                if (detectedHover != VoiceHoverTarget.NONE) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                }
                                            }
                                        }

                                        gestureReleased = true
                                        warmupJob.cancel()

                                        val pressDurationMs = System.currentTimeMillis() - downTimeMs
                                        val totalDragDpX = with(density) { totalDragPx.x.toDp().value }
                                        val totalDragDpY = with(density) { totalDragPx.y.toDp().value }
                                        val totalMoveDp = hypot(totalDragDpX, totalDragDpY)

                                        if (startOutcome != null && startOutcome != SttStartOutcome.STARTED) {
                                            startJob.cancel()
                                            hoverTarget = VoiceHoverTarget.NONE
                                            mode = VoiceIslandMode.IDLE
                                            return@awaitEachGesture
                                        }

                                        when {
                                            hoverTarget == VoiceHoverTarget.CANCEL -> {
                                                releaseIntent = GestureReleaseIntent.CANCEL
                                                if (startOutcome == SttStartOutcome.STARTED) {
                                                    cancelActiveVoiceSession()
                                                } else {
                                                    mode = VoiceIslandMode.IDLE
                                                }
                                            }

                                            hoverTarget == VoiceHoverTarget.LOCK ||
                                                (pressDurationMs < 250L && totalMoveDp < 18f) -> {
                                                releaseIntent = GestureReleaseIntent.LOCK_HANDS_FREE
                                                hoverTarget = VoiceHoverTarget.NONE
                                                mode = VoiceIslandMode.LOCKED_HANDS_FREE
                                            }

                                            else -> {
                                                releaseIntent = GestureReleaseIntent.STOP_AND_TRANSCRIBE
                                                if (startOutcome == SttStartOutcome.STARTED) {
                                                    finishAndTranscribeSession(sessionTarget)
                                                } else {
                                                    mode = VoiceIslandMode.TRANSCRIBING
                                                }
                                            }
                                        }
                                    }
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                            ) {
                                StationeryIcon(name = "mic", size = 14.dp, tint = palette.onActionPill)
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "说话",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = palette.onActionPill
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

