package dev.saketanand.setwise.ui.designsystem

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import dev.saketanand.setwise.ui.designsystem.components.SetwiseTextField
import dev.saketanand.setwise.ui.designsystem.theme.SetwiseTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The field against a caller that answers late, as a ViewModel does. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class SetwiseTextFieldTest {

    @get:Rule val compose = createComposeRule()

    /** The caller's text. It only gets what's [reported] when the test says so. */
    private var value by mutableStateOf("")
    private val reported = mutableListOf<String>()

    private val field get() = compose.onNode(hasSetTextAction())
    private val text get() = field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private val cursor get() = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]

    private fun show(initial: String = "") {
        value = initial
        compose.setContent { SetwiseTheme { SetwiseTextField(value = value, onValueChange = { reported += it }, label = "Name") } }
    }

    private fun callerHas(text: String) {
        value = text
        compose.waitForIdle()
    }

    @Test
    fun lettersTypedBeforeTheCallerAnswersStay() {
        show()
        for (letter in listOf("N", "o", "r", "d")) field.performTextInput(letter)
        assertEquals(listOf("N", "No", "Nor", "Nord"), reported)

        callerHas("N")
        assertEquals("Nord", text)
        field.performTextInput("i")
        callerHas("Nor") // "No" was skipped
        assertEquals("Nordi", text)
        callerHas("Nordi")
        field.performTextInput("c")
        assertEquals("Nordic", text)
        assertEquals("Nordic", reported.last())
    }

    @Test
    fun theCursorStaysWhereItIsWhenTheCallerAnswers() {
        show("Nordc")
        field.performTextInputSelection(TextRange(4))
        field.performTextInput("i")
        callerHas("Nordic")
        assertEquals("Nordic", text)
        assertEquals(TextRange(5), cursor)
    }

    @Test
    fun aTextFromTheCallerReplacesIt() {
        show()
        callerHas("Bench Press") // loaded, when editing
        assertEquals("Bench Press", text)
        assertEquals(TextRange(11), cursor)

        // Also one that was typed here once, if it's not that one coming back.
        field.performTextClearance()
        field.performTextInput("Row")
        callerHas("")
        callerHas("Row")
        callerHas("Bench Press")
        assertEquals("Bench Press", text)
        callerHas("Row")
        assertEquals("Row", text)
    }

    @Test
    fun aCallerThatChangesTheTextIsFollowed() {
        show()
        field.performTextInput("bench")
        callerHas("Bench") // not what was typed
        assertEquals("Bench", text)
    }
}
