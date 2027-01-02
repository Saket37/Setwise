package dev.saketanand.setwise.ui.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.saketanand.setwise.ui.designsystem.preview.PreviewComponents
import dev.saketanand.setwise.ui.designsystem.preview.SetwisePreview

/**
 * A one-line text field with its [label] above ("Name") and a [placeholder] inside while empty.
 * Done on the keyboard just closes it.
 */
@Composable
fun SetwiseTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    maxLength: Int = 60,
) {
    // The field has the text and the selection; the caller only deals in text. What's typed comes
    // back as [value] a moment later, when there may be more of it already: only a text that wasn't
    // typed here (a loaded name) replaces the field's.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val typed = remember { mutableSetOf<String>() }
    LaunchedEffect(value) {
        if (value != field.text && value !in typed) field = TextFieldValue(value, TextRange(value.length))
        if (value == field.text) typed.clear() // the caller has caught up
    }
    SetwiseTextField(
        value = field,
        onValueChange = {
            val isNewText = it.text != field.text
            field = it
            if (isNewText) {
                typed += it.text
                onValueChange(it.text)
            }
        },
        label = label,
        modifier = modifier,
        placeholder = placeholder,
        maxLength = maxLength,
    )
}

/**
 * Same, with the selection in the caller's hands (e.g. a rename dialog that opens with the old
 * name selected), and [focusRequester] to focus it.
 */
@Composable
fun SetwiseTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    maxLength: Int = 60,
    focusRequester: FocusRequester? = null,
    /** Another one on a surface that has this colour itself, e.g. a dialog. */
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    /** The keyboard's ✓. On its own it only closes the keyboard. */
    onDone: (() -> Unit)? = null,
) {
    val focus = LocalFocusManager.current
    val textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BasicTextField(
            value = value,
            onValueChange = { if (it.text.length <= maxLength) onValueChange(it) },
            modifier = Modifier
                .fillMaxWidth()
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .semantics { contentDescription = label },
            textStyle = textStyle,
            singleLine = true,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone?.invoke() ?: focus.clearFocus() }),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .heightIn(min = 52.dp)
                        .background(containerColor, MaterialTheme.shapes.medium)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.text.isEmpty()) {
                        Text(placeholder, style = textStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    innerTextField()
                }
            },
        )
    }
}

@PreviewComponents
@Composable
private fun SetwiseTextFieldPreview() = SetwisePreview {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SetwiseTextField(value = "Push Day", onValueChange = {}, label = "Name")
        SetwiseTextField(value = "", onValueChange = {}, label = "Name", placeholder = "e.g. Push Day")
    }
}
