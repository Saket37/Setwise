package dev.saketanand.setwise.ui.designsystem.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.flow.first

/**
 * For a dialog's text field: focuses it and opens the keyboard as soon as the dialog is there.
 * Call it inside the dialog's content, for the dialog's own window. Waits until that window has
 * the focus: asked for earlier, the field is focused but the keyboard stays closed (#220).
 */
@Composable
fun rememberFocusOnOpen(): FocusRequester {
    val requester = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(requester, window, keyboard) {
        snapshotFlow { window.isWindowFocused }.first { it }
        requester.requestFocus()
        keyboard?.show()
    }
    return requester
}
