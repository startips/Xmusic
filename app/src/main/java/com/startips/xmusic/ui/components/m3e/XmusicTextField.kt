package com.startips.xmusic.ui.components.m3e

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/**
 * Borderless Material 3 Expressive filled text input using tonal container separation
 * instead of harsh rectangular outlines.
 */
@Composable
fun XmusicFilledTextField(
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
  suffix: @Composable (() -> Unit)? = null,
  isError: Boolean = false,
  visualTransformation: VisualTransformation = VisualTransformation.None,
  keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
  keyboardActions: KeyboardActions = KeyboardActions.Default,
  singleLine: Boolean = true,
  maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
  minLines: Int = 1,
) {
  val scheme = MaterialTheme.colorScheme
  TextField(
    value = value,
    onValueChange = onValueChange,
    modifier = modifier,
    enabled = enabled,
    readOnly = readOnly,
    textStyle = textStyle,
    label = label,
    placeholder = placeholder,
    leadingIcon = leadingIcon,
    trailingIcon = trailingIcon,
    suffix = suffix,
    isError = isError,
    visualTransformation = visualTransformation,
    keyboardOptions = keyboardOptions,
    keyboardActions = keyboardActions,
    singleLine = singleLine,
    maxLines = maxLines,
    minLines = minLines,
    shape = RoundedCornerShape(14.dp),
    colors = TextFieldDefaults.colors(
      focusedContainerColor = scheme.surfaceContainerHighest.copy(alpha = 0.84f),
      unfocusedContainerColor = scheme.surfaceContainerHighest.copy(alpha = 0.66f),
      disabledContainerColor = scheme.surfaceContainerHigh.copy(alpha = 0.60f),
      errorContainerColor = scheme.errorContainer.copy(alpha = 0.45f),
      focusedIndicatorColor = Color.Transparent,
      unfocusedIndicatorColor = Color.Transparent,
      disabledIndicatorColor = Color.Transparent,
      errorIndicatorColor = Color.Transparent,
      cursorColor = scheme.primary,
      focusedTextColor = scheme.onSurface,
      unfocusedTextColor = scheme.onSurface,
      focusedLabelColor = scheme.primary,
      unfocusedLabelColor = scheme.onSurfaceVariant,
      focusedPlaceholderColor = scheme.onSurfaceVariant.copy(alpha = 0.75f),
      unfocusedPlaceholderColor = scheme.onSurfaceVariant.copy(alpha = 0.75f),
    ),
  )
}
