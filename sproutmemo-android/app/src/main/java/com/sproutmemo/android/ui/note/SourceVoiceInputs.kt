package com.sproutmemo.android.ui.note

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.data.remote.model.QuestionBookDto
import com.sproutmemo.android.ui.components.SproutOutlinedTextField
import com.sproutmemo.android.ui.components.RequiredLabel
import com.sproutmemo.android.ui.components.voice.VoiceFormController
import com.sproutmemo.android.ui.components.voice.VoiceInputLatch
import com.sproutmemo.android.ui.components.voice.VoiceTargetField
import com.sproutmemo.android.ui.components.voice.cleanVoicePageNumber
import com.sproutmemo.android.ui.components.voice.smartMergeVoiceText
import com.sproutmemo.android.ui.theme.LocalAppColors

@Composable
internal fun SourceVoiceBinderAndFields(
    sourceType: String,
    pageNumber: String,
    onPageNumberChange: (String) -> Unit,
    sourcePaperName: String,
    onPaperNameChange: (String) -> Unit,
    paperSuggestions: List<QuestionBookDto>,
    showSuggestions: Boolean,
    onSelectSuggestion: (QuestionBookDto) -> Unit,
    onPaperVoicePopulated: (String) -> Unit,
    voiceController: VoiceFormController,
    isVoiceEnabled: Boolean,
    pageTarget: VoiceTargetField,
    paperTarget: VoiceTargetField,
    renderBookPageField: @Composable (
        value: TextFieldValue,
        onValueChange: (TextFieldValue) -> Unit,
        highlightBorderAlpha: Float?,
        onFocusChange: (Boolean) -> Unit
    ) -> Unit,
    renderPaperNameField: @Composable (
        value: TextFieldValue,
        onValueChange: (TextFieldValue) -> Unit,
        highlightBorderAlpha: Float?,
        onFocusChange: (Boolean) -> Unit
    ) -> Unit
) {
    val glowTransition = rememberInfiniteTransition(label = "source_voice_border")
    val glowAlpha by glowTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.90f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200),
            repeatMode = RepeatMode.Reverse
        ),
        label = "source_glow_alpha"
    )

    var latchedVoiceInput by remember { mutableStateOf<VoiceInputLatch?>(null) }

    var pageState by remember {
        mutableStateOf(TextFieldValue(text = pageNumber, selection = TextRange(pageNumber.length)))
    }
    var paperState by remember {
        mutableStateOf(TextFieldValue(text = sourcePaperName, selection = TextRange(sourcePaperName.length)))
    }

    LaunchedEffect(pageNumber) {
        if (pageNumber != pageState.text) {
            pageState = pageState.copy(text = pageNumber, selection = TextRange(pageNumber.length))
        }
    }
    LaunchedEffect(sourcePaperName) {
        if (sourcePaperName != paperState.text) {
            paperState = paperState.copy(text = sourcePaperName, selection = TextRange(sourcePaperName.length))
        }
    }

    SideEffect {
        voiceController.captureLatchDelegate = { target ->
            val isSameFocused = (voiceController.focusedFieldId == target.id)
            val offset = if (isSameFocused) {
                when (target.id) {
                    pageTarget.id -> pageState.selection.min.coerceIn(0, pageState.text.length)
                    paperTarget.id -> paperState.selection.min.coerceIn(0, paperState.text.length)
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
                pageTarget.id -> {
                    val cleaned = cleanVoicePageNumber(recognizedText)
                    val merged = smartMergeVoiceText(
                        existing = pageState.text,
                        incoming = cleaned,
                        isTitleLike = true,
                        insertOffset = insertOffset
                    )
                    pageState = TextFieldValue(text = merged.text, selection = TextRange(merged.cursorOffset))
                    onPageNumberChange(merged.text)
                }
                paperTarget.id -> {
                    val merged = smartMergeVoiceText(
                        existing = paperState.text,
                        incoming = recognizedText,
                        isTitleLike = true,
                        insertOffset = insertOffset
                    )
                    paperState = TextFieldValue(text = merged.text, selection = TextRange(merged.cursorOffset))
                    onPaperNameChange(merged.text)
                    onPaperVoicePopulated(merged.text)
                }
            }
            latchedVoiceInput = null
        }
    }

    if (sourceType == "BOOK") {
        val alpha = if (isVoiceEnabled) glowAlpha else null
        renderBookPageField(
            pageState,
            { newVal ->
                pageState = newVal
                onPageNumberChange(newVal.text)
            },
            alpha,
            { focused -> voiceController.onFieldFocusChanged(pageTarget, focused) }
        )
    } else {
        val alpha = if (isVoiceEnabled) glowAlpha else null
        Column(modifier = Modifier.fillMaxWidth()) {
            renderPaperNameField(
                paperState,
                { newVal ->
                    paperState = newVal
                    onPaperNameChange(newVal.text)
                },
                alpha,
                { focused -> voiceController.onFieldFocusChanged(paperTarget, focused) }
            )

            if (showSuggestions && paperSuggestions.isNotEmpty()) {
                val colors = LocalAppColors.current
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.cardBg),
                    border = BorderStroke(1.dp, colors.textSecondary.copy(alpha = 0.2f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .heightIn(max = 160.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(4.dp)
                    ) {
                        paperSuggestions.forEach { item ->
                            Text(
                                text = item.name,
                                color = colors.textPrimary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectSuggestion(item) }
                                    .padding(vertical = 10.dp, horizontal = 12.dp),
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SourceOutlinedField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    labelText: String,
    highlightBorderAlpha: Float?,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    SproutOutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { RequiredLabel(labelText, isRequired = true) },
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = colors.textPrimary,
            unfocusedTextColor = colors.textPrimary,
            focusedBorderColor = colors.neonBlue,
            unfocusedBorderColor = if (highlightBorderAlpha != null) {
                colors.neonBlue.copy(alpha = highlightBorderAlpha)
            } else {
                colors.textSecondary.copy(alpha = 0.3f)
            },
            focusedLabelColor = colors.neonBlue,
            unfocusedLabelColor = colors.textSecondary
        ),
        modifier = modifier.onFocusChanged { onFocusChange(it.isFocused) },
        shape = RoundedCornerShape(12.dp),
        singleLine = true
    )
}

