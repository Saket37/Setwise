package dev.saketanand.setwise.ui.designsystem

import android.view.inspector.WindowInspector
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.core.view.drawToBitmap
import dev.saketanand.setwise.ui.designsystem.components.SetwiseTimePickerDialog
import dev.saketanand.setwise.ui.designsystem.theme.SetwiseTheme
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class SetwiseTimePickerDialogTest {

    @get:Rule val compose = createComposeRule()

    private val message = "That's later than now. Pick an earlier time."

    @Test
    fun aTimeThatIsNotAllowedSaysWhyAndCantBeConfirmed() {
        compose.setContent {
            SetwiseTheme {
                SetwiseTimePickerDialog(
                    title = "Start time",
                    initial = LocalTime.of(23, 0),
                    onConfirm = {},
                    onDismiss = {},
                    isAllowed = { it.isBefore(LocalTime.of(18, 30)) },
                    notAllowedMessage = message,
                )
            }
        }
        compose.onNodeWithText(message).assertExists()
        compose.onNodeWithText("OK").assertIsNotEnabled()
    }

    /** Orange means a personal record, so the chosen half of the day is green like the hour (#218). */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theChosenHalfOfTheDayHasTheColourOfTheHour() {
        var dark by mutableStateOf(false)
        var chosen = Color.Unspecified
        compose.setContent {
            SetwiseTheme(darkTheme = dark) {
                chosen = MaterialTheme.colorScheme.primaryContainer
                SetwiseTimePickerDialog(title = "Start time", initial = LocalTime.of(17, 45), onConfirm = {}, onDismiss = {})
            }
        }
        for (isDark in listOf(false, true)) {
            dark = isDark
            compose.waitForIdle()
            val pm = compose.onNodeWithText("PM").fetchSemanticsNode().boundsInRoot
            // The dialog's own window, drawn here: captureToImage can't see it in these tests.
            val picture = compose.runOnIdle { WindowInspector.getGlobalWindowViews().last().drawToBitmap() }
            assertEquals("dark: $isDark", chosen.toArgb(), picture.getPixel(pm.center.x.toInt(), (pm.top + pm.height / 8).toInt()))
        }
    }

    @Test
    fun anAllowedTimeCanBeConfirmed() {
        compose.setContent {
            SetwiseTheme {
                SetwiseTimePickerDialog(
                    title = "Start time",
                    initial = LocalTime.of(17, 45),
                    onConfirm = {},
                    onDismiss = {},
                    isAllowed = { it.isBefore(LocalTime.of(18, 30)) },
                    notAllowedMessage = message,
                )
            }
        }
        compose.onNodeWithText(message).assertDoesNotExist()
        compose.onNodeWithText("OK").assertIsEnabled()
    }
}
