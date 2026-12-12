package com.sproutmemo.android.ui.components.voice

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect

@Immutable
data class VoiceTargetField(
    val id: String,
    val shortLabel: String,
    val fullLabel: String,
    val isTitleLike: Boolean = false
)

enum class VoiceIslandMode {
    IDLE,
    PRESSING_WARMUP,
    HOLD_TALKING,
    LOCKED_HANDS_FREE,
    TRANSCRIBING
}

enum class VoiceHoverTarget {
    NONE,
    CANCEL,
    LOCK
}

data class VoiceInputLatch(
    val targetFieldId: String,
    val isFocusedTargetField: Boolean,
    val cursorOffset: Int?
)

/**
 * Decoupled state coordinator between floating VoiceIslandOverlay and text inputs.
 */
class VoiceFormController(initialTarget: VoiceTargetField) {
    var activeTargetField by mutableStateOf(initialTarget)
    var focusedFieldId by mutableStateOf<String?>(null)
    var targetSelectorExpanded by mutableStateOf(false)
    var selectorSafeBoundsInRoot by mutableStateOf(Rect.Zero)

    var captureLatchDelegate: ((VoiceTargetField) -> Unit)? = null
    var appendVoiceTextDelegate: ((VoiceTargetField, String) -> Unit)? = null

    fun selectTargetSilently(target: VoiceTargetField) {
        activeTargetField = target
        targetSelectorExpanded = false
    }

    fun onFieldFocusChanged(field: VoiceTargetField, isFocused: Boolean) {
        if (isFocused) {
            focusedFieldId = field.id
            activeTargetField = field
            targetSelectorExpanded = false
        } else if (focusedFieldId == field.id) {
            focusedFieldId = null
        }
    }

    fun captureLatch(target: VoiceTargetField) {
        captureLatchDelegate?.invoke(target)
    }

    fun appendVoiceText(target: VoiceTargetField, recognizedText: String) {
        appendVoiceTextDelegate?.invoke(target, recognizedText)
    }
}

