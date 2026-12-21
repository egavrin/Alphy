package com.alpha.assistant.ui

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation

/**
 * The one text field of the app (stage S2 of docs/superpowers/plans/2026-12-01-system-fixes.md). It has the look of the input bar
 * (Composer.kt), which the owner approved: the card color and the soft card line when idle. A focused field gets the accent line, which
 * reads at 3 to 1 on the page, and an error gets the error tone. StyleSheetTest fails on a raw Material field in any other file.
 */
@Composable internal fun AlphaField(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current, label: (@Composable () -> Unit)? = null, placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null, isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None, keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default, singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE, minLines: Int = 1,
) = OutlinedTextField(value = value, onValueChange = onValueChange, modifier = modifier, enabled = enabled, readOnly = readOnly,
    textStyle = textStyle, label = label, placeholder = placeholder, leadingIcon = leadingIcon, trailingIcon = trailingIcon,
    supportingText = supportingText, isError = isError, visualTransformation = visualTransformation, keyboardOptions = keyboardOptions,
    keyboardActions = keyboardActions, singleLine = singleLine, maxLines = maxLines, minLines = minLines, colors = alphaFieldColors())

/** The field of a text that keeps its selection, such as the note text of the reviewed context. */
@Composable internal fun AlphaField(value: TextFieldValue, onValueChange: (TextFieldValue) -> Unit, modifier: Modifier = Modifier,
    label: (@Composable () -> Unit)? = null) =
    OutlinedTextField(value = value, onValueChange = onValueChange, modifier = modifier, label = label, colors = alphaFieldColors())

/** The colors of [AlphaField], also for a Material part that draws its own field, such as the date input of a date picker. */
@Composable internal fun alphaFieldColors(): TextFieldColors = MaterialTheme.colorScheme.run {
    OutlinedTextFieldDefaults.colors(focusedContainerColor = surfaceContainer, unfocusedContainerColor = surfaceContainer,
        disabledContainerColor = surfaceVariant, errorContainerColor = surfaceContainer,
        disabledTextColor = onSurfaceVariant, disabledLabelColor = onSurfaceVariant, disabledPlaceholderColor = onSurfaceVariant,
        disabledLeadingIconColor = onSurfaceVariant, disabledTrailingIconColor = onSurfaceVariant, disabledBorderColor = outlineVariant,
        focusedBorderColor = primary, unfocusedBorderColor = outlineVariant, errorBorderColor = error)
}
