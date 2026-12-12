package com.sproutmemo.android.ui.components

import android.view.WindowManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.delay

/**
 * Extra vertical clearance kept beneath a focused input when scrolling above the soft keyboard.
 * Screens that float a bottom overlay (such as [VoiceIslandOverlay]) can override this to 96.dp.
 */
val LocalImeScrollExtraBottomPadding = compositionLocalOf { 28.dp }

/**
 * Configures a standalone Dialog window to resize when the IME opens so its scrollable content
 * shrinks instead of letting the soft keyboard cover focused text fields.
 */
@Composable
fun ConfigureDialogImeResize() {
    val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect {
        @Suppress("DEPRECATION")
        dialogWindow?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
}

/**
 * Automatically scrolls the nearest scrollable ancestor so the decorated composable (plus bottom
 * clearance below it) stays visible whenever focused while the software keyboard is open.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.keepVisibleAboveIme(
    extraBottomPadding: Dp? = null,
    scrollTriggerKey: Any? = null
): Modifier = composed {
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val density = LocalDensity.current
    val resolvedPadding = extraBottomPadding ?: LocalImeScrollExtraBottomPadding.current
    val extraPx = with(density) { resolvedPadding.toPx() }
    val imeBottomPx = WindowInsets.ime.getBottom(density)

    var isFocused by remember { mutableStateOf(false) }
    var fieldSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(isFocused, imeBottomPx, scrollTriggerKey) {
        if (!isFocused) return@LaunchedEffect
        val targetRect = if (fieldSize.width > 0 && fieldSize.height > 0) {
            Rect(
                left = 0f,
                top = 0f,
                right = fieldSize.width.toFloat(),
                bottom = fieldSize.height.toFloat() + extraPx
            )
        } else {
            null
        }
        bringIntoViewRequester.bringIntoView(targetRect)
        delay(140L)
        bringIntoViewRequester.bringIntoView(targetRect)
    }

    this
        .onGloballyPositioned { fieldSize = it.size }
        .bringIntoViewRequester(bringIntoViewRequester)
        .onFocusChanged { isFocused = it.isFocused }
}

@Composable
fun SproutOutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    shape: Shape = OutlinedTextFieldDefaults.shape,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
    extraImeBottomPadding: Dp? = null
) {
    val lineBreaks = value.count { it == '\n' }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.keepVisibleAboveIme(
            extraBottomPadding = extraImeBottomPadding,
            scrollTriggerKey = lineBreaks
        ),
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        isError = isError,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        shape = shape,
        colors = colors
    )
}

@Composable
fun SproutOutlinedTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    shape: Shape = OutlinedTextFieldDefaults.shape,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
    extraImeBottomPadding: Dp? = null
) {
    val lineBreaks = value.text.count { it == '\n' }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.keepVisibleAboveIme(
            extraBottomPadding = extraImeBottomPadding,
            scrollTriggerKey = lineBreaks
        ),
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        isError = isError,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        shape = shape,
        colors = colors
    )
}

@Composable
fun SproutBasicTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = TextStyle.Default,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    extraImeBottomPadding: Dp? = null,
    decorationBox: @Composable (innerTextField: @Composable () -> Unit) -> Unit =
        @Composable { innerTextField -> innerTextField() }
) {
    val lineBreaks = value.count { it == '\n' }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.keepVisibleAboveIme(
            extraBottomPadding = extraImeBottomPadding,
            scrollTriggerKey = lineBreaks
        ),
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        decorationBox = decorationBox
    )
}

