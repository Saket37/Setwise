package dev.saketanand.setwise.ui.designsystem.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.saketanand.setwise.R
import dev.saketanand.setwise.ui.designsystem.preview.PreviewComponents
import dev.saketanand.setwise.ui.designsystem.preview.SetwisePreview

/** Something the user should know, with one button: "Backup saved", "That isn't a Setwise backup". */
@Composable
fun SetwiseMessageDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            SetwiseButton(
                text = stringResource(R.string.ok),
                onClick = onDismiss,
                style = SetwiseButtonStyle.Text,
                size = SetwiseButtonSize.Medium,
            )
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

@PreviewComponents
@Composable
private fun SetwiseMessageDialogPreview() = SetwisePreview {
    SetwiseMessageDialog(title = "Backup saved", message = "42 workouts, 3 templates and your settings.", onDismiss = {})
}
