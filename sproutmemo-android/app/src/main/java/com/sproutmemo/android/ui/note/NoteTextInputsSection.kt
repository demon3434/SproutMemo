package com.sproutmemo.android.ui.note

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.ui.components.SproutOutlinedTextField
import com.sproutmemo.android.ui.components.voice.VoiceFormController
import com.sproutmemo.android.ui.components.voice.VoiceInputLatch
import com.sproutmemo.android.ui.components.voice.VoiceTargetField
import com.sproutmemo.android.ui.components.voice.smartMergeVoiceText
import com.sproutmemo.android.ui.theme.LocalAppColors
import com.sproutmemo.android.ui.theme.SproutTextScale

@Composable
internal fun NoteTextInputsSection(
    auxiliaryText: String,
    onAuxiliaryTextChange: (String) -> Unit,
    answerText: String,
    onAnswerTextChange: (String) -> Unit,
    voiceController: VoiceFormController,
    isVoiceEnabled: Boolean,
    bodyTarget: VoiceTargetField,
    answerTarget: VoiceTargetField
) {
    val colors = LocalAppColors.current

    val glowTransition = rememberInfiniteTransition(label = "note_voice_target_border")
    val glowAlpha by glowTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.90f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow_alpha"
    )

    var latchedVoiceInput by remember { mutableStateOf<VoiceInputLatch?>(null) }

    var bodyState by remember {
        mutableStateOf(TextFieldValue(text = auxiliaryText, selection = TextRange(auxiliaryText.length)))
    }
    var answerState by remember {
        mutableStateOf(TextFieldValue(text = answerText, selection = TextRange(answerText.length)))
    }

    LaunchedEffect(auxiliaryText) {
        if (auxiliaryText != bodyState.text) {
            bodyState = bodyState.copy(text = auxiliaryText, selection = TextRange(auxiliaryText.length))
        }
    }
    LaunchedEffect(answerText) {
        if (answerText != answerState.text) {
            answerState = answerState.copy(text = answerText, selection = TextRange(answerText.length))
        }
    }

    SideEffect {
        voiceController.captureLatchDelegate = { target ->
            val isSameFocused = (voiceController.focusedFieldId == target.id)
            val offset = if (isSameFocused) {
                when (target.id) {
                    bodyTarget.id -> bodyState.selection.min.coerceIn(0, bodyState.text.length)
                    answerTarget.id -> answerState.selection.min.coerceIn(0, answerState.text.length)
                    else -> null
                }
            } else null

            latchedVoiceInput = VoiceInputLatch(
                targetFieldId = target.id,
                isFocusedTargetField = isSameFocused,
                cursorOffset = offset
            )
        }

        voiceController.appendVoiceTextDelegate = { target, recognizedText ->
            val latch = latchedVoiceInput
            val insertOffset = if (
                latch != null &&
                latch.targetFieldId == target.id &&
                latch.isFocusedTargetField
            ) latch.cursorOffset else null

            when (target.id) {
                bodyTarget.id -> {
                    val merged = smartMergeVoiceText(
                        existing = bodyState.text,
                        incoming = recognizedText,
                        isTitleLike = false,
                        insertOffset = insertOffset
                    )
                    bodyState = TextFieldValue(text = merged.text, selection = TextRange(merged.cursorOffset))
                    onAuxiliaryTextChange(merged.text)
                }
                answerTarget.id -> {
                    val merged = smartMergeVoiceText(
                        existing = answerState.text,
                        incoming = recognizedText,
                        isTitleLike = false,
                        insertOffset = insertOffset
                    )
                    answerState = TextFieldValue(text = merged.text, selection = TextRange(merged.cursorOffset))
                    onAnswerTextChange(merged.text)
                }
            }
            latchedVoiceInput = null
        }
    }

    @Composable
    fun VoiceTargetBadge(targetId: String, accent: Color) {
        if (isVoiceEnabled && voiceController.activeTargetField.id == targetId) {
            Text(
                text = "● 语音目标",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = accent.copy(alpha = 0.9f)
            )
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("题目正文", fontSize = SproutTextScale.CardTitle, fontWeight = FontWeight.Bold, color = colors.textPrimary)
            VoiceTargetBadge(bodyTarget.id, colors.neonBlue)
        }
        Spacer(modifier = Modifier.height(8.dp))
        SproutOutlinedTextField(
            value = bodyState,
            onValueChange = { newVal ->
                bodyState = newVal
                onAuxiliaryTextChange(newVal.text)
            },
            textStyle = LocalTextStyle.current.copy(fontSize = SproutTextScale.Body),
            placeholder = {
                Text(
                    "在此输入题目正文、题干条件或需要注意的陷阱...",
                    fontSize = SproutTextScale.Body,
                    color = colors.textSecondary.copy(alpha = 0.5f)
                )
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = colors.textPrimary,
                unfocusedTextColor = colors.textPrimary,
                focusedBorderColor = colors.neonBlue,
                unfocusedBorderColor = if (isVoiceEnabled && voiceController.activeTargetField.id == bodyTarget.id) {
                    colors.neonBlue.copy(alpha = glowAlpha)
                } else {
                    colors.rule
                },
                focusedLabelColor = colors.neonBlue,
                unfocusedLabelColor = colors.textSecondary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(118.dp)
                .onFocusChanged { voiceController.onFieldFocusChanged(bodyTarget, it.isFocused) },
            shape = RoundedCornerShape(12.dp)
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("答案与解析（复习时默认折叠防剧透）", fontSize = SproutTextScale.Label, fontWeight = FontWeight.Bold, color = colors.neonGreen)
            VoiceTargetBadge(answerTarget.id, colors.neonGreen)
        }
        Spacer(modifier = Modifier.height(6.dp))
        SproutOutlinedTextField(
            value = answerState,
            onValueChange = { newVal ->
                answerState = newVal
                onAnswerTextChange(newVal.text)
            },
            textStyle = LocalTextStyle.current.copy(fontSize = SproutTextScale.Body),
            placeholder = {
                Text(
                    "在此输入参考答案、解题步骤或考点总结...",
                    fontSize = SproutTextScale.Body,
                    color = colors.textSecondary.copy(alpha = 0.5f)
                )
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = colors.textPrimary,
                unfocusedTextColor = colors.textPrimary,
                focusedBorderColor = colors.neonGreen,
                unfocusedBorderColor = if (isVoiceEnabled && voiceController.activeTargetField.id == answerTarget.id) {
                    colors.neonGreen.copy(alpha = glowAlpha)
                } else {
                    colors.neonGreen.copy(alpha = 0.45f)
                },
                focusedLabelColor = colors.neonGreen,
                unfocusedLabelColor = colors.textSecondary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(104.dp)
                .onFocusChanged { voiceController.onFieldFocusChanged(answerTarget, it.isFocused) },
            shape = RoundedCornerShape(12.dp)
        )
    }
}

