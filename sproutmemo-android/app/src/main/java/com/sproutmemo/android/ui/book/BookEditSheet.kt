package com.sproutmemo.android.ui.book

import com.sproutmemo.android.ui.components.SproutToastController
import com.sproutmemo.android.ui.components.SproutToastHost
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.sproutmemo.android.ui.components.ConfigureDialogImeResize
import com.sproutmemo.android.ui.components.LocalImeScrollExtraBottomPadding
import com.sproutmemo.android.ui.components.SproutOutlinedTextField
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sproutmemo.android.stt.SproutSttHolder
import com.sproutmemo.android.ui.components.RequiredLabel
import com.sproutmemo.android.ui.components.StationeryCard
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.components.gridPaper
import com.sproutmemo.android.ui.components.voice.VoiceFormController
import com.sproutmemo.android.ui.components.voice.VoiceInputLatch
import com.sproutmemo.android.ui.components.voice.VoiceIslandOverlay
import com.sproutmemo.android.ui.components.voice.VoiceTargetField
import com.sproutmemo.android.ui.components.voice.smartMergeVoiceText
import com.sproutmemo.android.ui.theme.LocalAppColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full-screen slide-in editor for renaming an existing workbook with unified bottom Voice Island support.
 */
@Composable
fun BookEditSheet(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val sttCoordinator = remember(context) { SproutSttHolder.getCoordinator(context) }
    val bookNameTarget = remember { VoiceTargetField("book_edit_name", "名称", "习题册名称", isTitleLike = true) }
    val voiceTargets = remember { listOf(bookNameTarget) }
    val voiceController = remember { VoiceFormController(bookNameTarget) }

    var nameState by remember {
        mutableStateOf(TextFieldValue(text = initialName, selection = TextRange(initialName.length)))
    }
    var latchedVoiceInput by remember { mutableStateOf<VoiceInputLatch?>(null) }

    SideEffect {
        voiceController.captureLatchDelegate = { target ->
            val isFocused = voiceController.focusedFieldId == target.id
            val offset = if (isFocused) nameState.selection.min.coerceIn(0, nameState.text.length) else null
            latchedVoiceInput = VoiceInputLatch(target.id, isFocused, offset)
        }
        voiceController.appendVoiceTextDelegate = { target, recognizedText ->
            val latch = latchedVoiceInput
            val insertOffset = if (latch != null && latch.targetFieldId == target.id && latch.isFocusedTargetField) {
                latch.cursorOffset
            } else null
            val merged = smartMergeVoiceText(
                existing = nameState.text,
                incoming = recognizedText,
                isTitleLike = true,
                insertOffset = insertOffset
            )
            nameState = TextFieldValue(text = merged.text, selection = TextRange(merged.cursorOffset))
            latchedVoiceInput = null
        }
    }

    var isVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        isVisible = true
    }

    val handleDismiss = {
        isVisible = false
        coroutineScope.launch {
            delay(250)
            onDismiss()
        }
    }

    val handleConfirm = {
        val trimmed = nameState.text.trim()
        if (trimmed.isEmpty()) {
            SproutToastController.warning("习题册名称不能为空")
        } else {
            isVisible = false
            coroutineScope.launch {
                delay(250)
                onConfirm(trimmed)
            }
        }
    }

    BackHandler {
        handleDismiss()
    }

    Dialog(
        onDismissRequest = { handleDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        ConfigureDialogImeResize()
        AnimatedVisibility(
            visible = isVisible,
            enter = slideInHorizontally(
                initialOffsetX = { it },
                animationSpec = tween(durationMillis = 250)
            ),
            exit = slideOutHorizontally(
                targetOffsetX = { it },
                animationSpec = tween(durationMillis = 250)
            ),
            modifier = Modifier.fillMaxSize()
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = colors.darkBg
            ) {
                CompositionLocalProvider(LocalImeScrollExtraBottomPadding provides 96.dp) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding()
                            .imePadding()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .gridPaper(colors.darkBg, colors.rule)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .statusBarsPadding()
                                    .height(56.dp)
                                    .background(colors.cardBg)
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { handleDismiss() }) {
                                    StationeryIcon(name = "chevron-left", size = 22.dp, tint = colors.textPrimary)
                                }
                                Text(
                                    text = "编辑习题册名称",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                            HorizontalDivider(color = colors.rule, thickness = 1.5.dp)

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp)
                            ) {
                                StationeryCard(cornerRadius = 16.dp, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text(
                                            text = "修改当前习题册名称（支持下方语音输入）",
                                            fontSize = 13.5.sp,
                                            color = colors.textSecondary
                                        )
                                        Spacer(modifier = Modifier.height(12.dp))
                                        SproutOutlinedTextField(
                                            value = nameState,
                                            onValueChange = { nameState = it },
                                            label = { RequiredLabel("习题册名称", isRequired = true) },
                                            singleLine = true,
                                            shape = RoundedCornerShape(12.dp),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedTextColor = colors.textPrimary,
                                                unfocusedTextColor = colors.textPrimary,
                                                focusedBorderColor = colors.neonBlue,
                                                unfocusedBorderColor = colors.textSecondary.copy(alpha = 0.35f)
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .onFocusChanged { voiceController.onFieldFocusChanged(bookNameTarget, it.isFocused) }
                                        )
                                        Spacer(modifier = Modifier.height(20.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = { handleDismiss() },
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, colors.edge),
                                                modifier = Modifier.weight(0.4f).height(46.dp)
                                            ) {
                                                Text("取消", fontWeight = FontWeight.Bold, color = colors.textPrimary)
                                            }
                                            Button(
                                                onClick = { handleConfirm() },
                                                shape = RoundedCornerShape(12.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = colors.neonBlue),
                                                modifier = Modifier.weight(0.6f).height(46.dp)
                                            ) {
                                                Text("保存修改", fontWeight = FontWeight.Bold, color = Color.White)
                                            }
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(104.dp))
                            }
                        }

                        VoiceIslandOverlay(
                            targets = voiceTargets,
                            voiceController = voiceController,
                            sttCoordinator = sttCoordinator
                        )
                        SproutToastHost(applySystemInsetPadding = false)
                    }
                }
            }
        }
    }
}

