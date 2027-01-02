package dev.saketanand.setwise.ui.designsystem

import android.view.inspector.WindowInspector
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.view.drawToBitmap
import dev.saketanand.setwise.ui.designsystem.components.SetwiseBodyWeightDialog
import dev.saketanand.setwise.ui.designsystem.components.SetwiseTextInputDialog
import dev.saketanand.setwise.ui.designsystem.components.SetwiseValueDialog
import dev.saketanand.setwise.ui.designsystem.components.ValueKind
import dev.saketanand.setwise.ui.designsystem.theme.SetwiseTheme
import dev.saketanand.setwise.ui.exercises.ManageExerciseDialog
import dev.saketanand.setwise.ui.exercises.ManageExerciseUi
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Dialogs with a field: typing replaces what was there, and the field's box can be seen (#220).
 * Not that the field has the focus and the keyboard opens (rememberFocusOnOpen): a test's window
 * focuses its first field anyway, and has no keyboard. That needs a phone or an emulator.
 */
@RunWith(RobolectricTestRunner::class)
class DialogFieldsTest {

    @get:Rule val compose = createComposeRule()

    private var saved: String? = null

    @Test
    fun aNewNameReplacesTheWorkoutsOldOne() = typingReplaces("Name", typed = "Legs") { RenameDialog() }

    @Test
    fun aNewNameReplacesTheOldOne() = typingReplaces(NAME_HINT, typed = "Sam") { NameDialog() }

    @Test
    fun aNewHeightReplacesTheOldOne() = typingReplaces("Height", typed = "181") {
        SetwiseValueDialog(title = "Height", current = "178", kind = ValueKind.Integer, unit = "cm", onSave = { saved = it }, onDismiss = {})
    }

    @Test
    fun aNewBodyWeightReplacesTheOldOne() = typingReplaces("Body weight in kg", typed = "81.5") {
        SetwiseBodyWeightDialog(current = 82.4, isInvalid = false, onSave = { saved = it }, onDismiss = {})
    }

    @Test
    fun theKeyboardsDoneSavesTheWorkoutsNewName() {
        compose.setContent { SetwiseTheme { RenameDialog() } }

        compose.onNodeWithContentDescription("Name").performTextReplacement(" Legs ")
        compose.onNodeWithContentDescription("Name").performImeAction()
        assertEquals("Legs", saved)
    }

    @Test
    fun theKeyboardsDoneDoesntSaveAnEmptyName() {
        compose.setContent { SetwiseTheme { RenameDialog() } }

        compose.onNodeWithContentDescription("Name").performTextReplacement("  ")
        compose.onNodeWithContentDescription("Name").performImeAction()
        assertNull(saved)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theNamesBoxStandsOutInTheDialog() = boxStandsOut(NAME_HINT) { NameDialog() }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theRenameBoxStandsOutInTheDialog() = boxStandsOut("Name") { RenameDialog() }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theSearchForAnExerciseToMergeIntoStandsOutInTheDialog() = boxStandsOut("Search exercises") {
        ManageExerciseDialog("Bnech press", ManageExerciseUi.Merge(workouts = 2, query = "", candidates = persistentListOf(), selectedId = null), onAction = {})
    }

    private fun typingReplaces(field: String, typed: String, dialog: @Composable () -> Unit) {
        compose.setContent { SetwiseTheme(content = dialog) }

        compose.onNodeWithContentDescription(field).performTextInput(typed)
        compose.onNodeWithText("Save").performClick()
        assertEquals(typed, saved)
    }

    /** The field's box has another colour than the dialog just above it. */
    private fun boxStandsOut(field: String, dialog: @Composable () -> Unit) {
        compose.setContent { SetwiseTheme(content = dialog) }

        val box = compose.onNodeWithContentDescription(field).fetchSemanticsNode().boundsInRoot
        val picture = compose.runOnIdle { WindowInspector.getGlobalWindowViews().last().drawToBitmap() }
        val x = box.center.x.toInt()
        assertNotEquals("the box can't be seen", picture.getPixel(x, box.top.toInt() - 3), picture.getPixel(x, box.top.toInt() + 5))
    }

    @Composable
    private fun RenameDialog() =
        SetwiseTextInputDialog(title = "Rename workout", label = "Name", initialText = "Workout", onConfirm = { saved = it }, onDismiss = {})

    @Composable
    private fun NameDialog() =
        SetwiseValueDialog(title = "Name", current = "Alex", kind = ValueKind.Text, placeholder = NAME_HINT, onSave = { saved = it }, onDismiss = {})

    private companion object {
        const val NAME_HINT = "What should Setwise call you?"
    }
}
