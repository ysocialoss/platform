package cc.ysocial.android.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import cc.ysocial.android.ui.theme.Corners
import cc.ysocial.android.ui.theme.Radius

val FieldShape: Shape = Corners.lg

@Composable
fun ringColor(): Color = if (MaterialTheme.colorScheme.background.luminanceBelow(0.2f)) Color(0xFF8F8F8F) else Color(0xFF808080)

private fun Color.luminanceBelow(limit: Float) = (red * 0.2126f + green * 0.7152f + blue * 0.0722f) < limit

@Composable
fun caretBrush(): SolidColor = SolidColor(MaterialTheme.colorScheme.onSurface)

@Composable
fun fieldSelectionColors(): TextSelectionColors {
    val color = MaterialTheme.colorScheme.onSurface
    return remember(color) { TextSelectionColors(handleColor = color, backgroundColor = color.copy(alpha = 0.22f)) }
}

@Composable
fun fieldColors(): TextFieldColors {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminanceBelow(0.2f)
    val container = if (dark) colors.outline.copy(alpha = 0.3f) else colors.background
    return OutlinedTextFieldDefaults.colors(
        focusedBorderColor = ringColor(),
        unfocusedBorderColor = colors.outline,
        disabledBorderColor = colors.outline.copy(alpha = 0.5f),
        errorBorderColor = colors.error,
        focusedContainerColor = container,
        unfocusedContainerColor = container,
        disabledContainerColor = colors.outline.copy(alpha = if (dark) 0.8f else 0.5f),
        errorContainerColor = container,
        cursorColor = colors.onSurface,
        errorCursorColor = colors.onSurface,
        focusedPlaceholderColor = colors.onSurfaceVariant,
        unfocusedPlaceholderColor = colors.onSurfaceVariant,
        focusedLabelColor = colors.onSurfaceVariant,
        unfocusedLabelColor = colors.onSurfaceVariant,
        focusedLeadingIconColor = colors.onSurfaceVariant,
        unfocusedLeadingIconColor = colors.onSurfaceVariant,
        focusedTrailingIconColor = colors.onSurfaceVariant,
        unfocusedTrailingIconColor = colors.onSurfaceVariant,
        selectionColors = fieldSelectionColors(),
    )
}

@Composable
private fun Modifier.focusRing(focused: Boolean, error: Boolean, shape: Shape): Modifier {
    val ring = (if (error) MaterialTheme.colorScheme.error.copy(alpha = 0.25f) else ringColor().copy(alpha = 0.5f))
    val radius = when (shape) {
        Corners.sm -> Radius.sm
        Corners.md -> Radius.md
        Corners.xl -> Radius.xl
        Corners.xxl -> Radius.xxl
        else -> Radius.lg
    }
    return drawBehind {
        if (!focused && !error) return@drawBehind
        val width = 3.dp.toPx()
        val r = radius.toPx() + width / 2
        drawRoundRect(
            color = ring,
            topLeft = Offset(-width / 2, -width / 2),
            size = Size(size.width + width, size.height + width),
            cornerRadius = CornerRadius(r, r),
            style = Stroke(width),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current.copy(textAlign = TextAlign.Unspecified),
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    prefix: @Composable (() -> Unit)? = null,
    suffix: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    shape: Shape = FieldShape,
    interactionSource: MutableInteractionSource? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val colors = fieldColors()
    val style = textStyle.merge(TextStyle(color = MaterialTheme.colorScheme.onSurface))
    CompositionLocalProvider(LocalTextSelectionColors provides fieldSelectionColors()) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier
                .focusRing(focused, isError && focused, shape)
                .defaultMinSize(OutlinedTextFieldDefaults.MinWidth, MinHeight),
            enabled = enabled,
            readOnly = readOnly,
            textStyle = style,
            cursorBrush = caretBrush(),
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            interactionSource = source,
            singleLine = singleLine,
            maxLines = maxLines,
            minLines = minLines,
            decorationBox = { inner ->
                OutlinedTextFieldDefaults.DecorationBox(
                    value = value.text,
                    innerTextField = inner,
                    enabled = enabled,
                    singleLine = singleLine,
                    visualTransformation = visualTransformation,
                    interactionSource = source,
                    isError = isError,
                    label = label,
                    placeholder = placeholder,
                    leadingIcon = leadingIcon,
                    trailingIcon = trailingIcon,
                    prefix = prefix,
                    suffix = suffix,
                    supportingText = supportingText,
                    colors = colors,
                    contentPadding = if (label == null) Padding else OutlinedTextFieldDefaults.contentPadding(),
                    container = {
                        OutlinedTextFieldDefaults.Container(
                            enabled = enabled,
                            isError = isError,
                            interactionSource = source,
                            colors = colors,
                            shape = shape,
                            focusedBorderThickness = 1.dp,
                            unfocusedBorderThickness = 1.dp,
                        )
                    },
                )
            },
        )
    }
}

@Composable
fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current.copy(textAlign = TextAlign.Unspecified),
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    prefix: @Composable (() -> Unit)? = null,
    suffix: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    shape: Shape = FieldShape,
    interactionSource: MutableInteractionSource? = null,
) {
    var state by remember { mutableStateOf(TextFieldValue(value)) }
    val current = if (state.text == value) state else state.copy(text = value)
    AppTextField(
        value = current,
        onValueChange = { next ->
            state = next
            if (next.text != value) onValueChange(next.text)
        },
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        prefix = prefix,
        suffix = suffix,
        supportingText = supportingText,
        isError = isError,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        shape = shape,
        interactionSource = interactionSource,
    )
}

private val MinHeight = 48.dp
private val Padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 12.dp)
