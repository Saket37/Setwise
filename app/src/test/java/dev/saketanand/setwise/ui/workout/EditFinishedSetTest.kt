package dev.saketanand.setwise.ui.workout

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import dev.saketanand.setwise.ui.designsystem.theme.SetwiseTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A set row while editing a finished workout: its fields stay open after the tick (#202). */
@RunWith(RobolectricTestRunner::class)
class EditFinishedSetTest {

    @get:Rule val compose = createComposeRule()

    private val saved = mutableListOf<Pair<String, String>>()

    /** The row, with ticks and edits stored as the ViewModel would. */
    private fun show(start: SetUi, kind: SetKind = SetKind.WeightReps) {
        var set by mutableStateOf(start)
        compose.setContent {
            SetwiseTheme {
                SetRow(
                    set = set,
                    kind = kind,
                    editableWhenDone = true,
                    onAction = { action ->
                        when (action) {
                            is ActiveWorkoutAction.OnSetDoneToggle ->
                                set = if (set.isCompleted) {
                                    set.copy(isCompleted = false)
                                } else {
                                    set.copy(isCompleted = true, weight = action.weight.ifBlank { set.weightHint }, reps = action.reps.ifBlank { set.repsHint })
                                }
                            is ActiveWorkoutAction.OnSetValuesChange -> {
                                saved += action.weight to action.reps
                                set = set.copy(weight = action.weight, reps = action.reps)
                            }
                            else -> Unit
                        }
                    },
                )
            }
        }
    }

    private fun weight() = compose.onNodeWithContentDescription("Weight in kg, set 1")
    private fun reps() = compose.onNodeWithContentDescription("Reps, set 1")

    @Test
    fun aSetTickedWithItsHintsShowsThemAndKeepsItsReps() {
        show(SetUi(1, 1, previous = null, weight = "", reps = "", weightHint = "60", repsHint = "5", isCompleted = false, isPr = false))

        compose.onNodeWithContentDescription("Set 1 done").performClick()
        reps().assertTextEquals("5")

        weight().performTextReplacement("62.5")
        compose.waitForIdle()
        assertEquals("62.5" to "5", saved.last())
    }

    @Test
    fun emptyingTheRepsOfATickedSetKeepsWhatWasLogged() {
        show(SetUi(1, 1, previous = null, weight = "60", reps = "12", weightHint = "55", repsHint = "8", isCompleted = true, isPr = false))

        reps().performTextReplacement("1")
        compose.waitForIdle()
        reps().performTextClearance()
        compose.waitForIdle()

        assertEquals("60" to "12", saved.last())
    }

    @Test
    fun emptyingTheWeightOfATickedSetKeepsWhatWasLogged() {
        show(SetUi(1, 1, previous = null, weight = "60", reps = "5", weightHint = "55", repsHint = "8", isCompleted = true, isPr = false))

        weight().performTextClearance()
        compose.waitForIdle()

        assertEquals("60" to "5", saved.last())
    }

    @Test
    fun aWeightThatCannotBeReadMeansWhatWasLogged() {
        show(SetUi(1, 1, previous = null, weight = "60", reps = "5", weightHint = "55", repsHint = "8", isCompleted = true, isPr = false))

        weight().performTextReplacement("6")
        compose.waitForIdle()
        weight().performTextReplacement(".")
        compose.waitForIdle()
        assertEquals("60" to "5", saved.last())

        // 0 is a real answer: the movement without load.
        weight().performTextReplacement("0")
        compose.waitForIdle()
        assertEquals("0" to "5", saved.last())
    }

    @Test
    fun aSetLoggedWithoutAWeightGoesBackToNone() {
        show(SetUi(1, 1, previous = null, weight = "", reps = "5", weightHint = "55", repsHint = "8", isCompleted = true, isPr = false))

        weight().performTextReplacement("60")
        compose.waitForIdle()
        weight().performTextClearance()
        compose.waitForIdle()

        assertEquals("" to "5", saved.last())
    }

    @Test
    fun aBodyweightSetsExtraWeightCanBeCleared() {
        show(SetUi(1, 1, previous = null, weight = "5", reps = "10", weightHint = "5", repsHint = "10", isCompleted = true, isPr = false), SetKind.Bodyweight)

        weight().performTextClearance()
        compose.waitForIdle()

        assertEquals("" to "10", saved.last())
    }

    @Test
    fun emptyingASecondsFieldKeepsTheTimeLogged() {
        show(SetUi(1, 1, previous = null, weight = "", reps = "45", weightHint = "", repsHint = "30", isCompleted = true, isPr = false), SetKind.Duration)

        compose.onNodeWithContentDescription("Seconds, set 1").performTextClearance()
        compose.waitForIdle()

        assertEquals("" to "45", saved.last())
    }

    @Test
    fun aReopenedSetKeepsItsValuesAndCanBeEmptiedAgain() {
        show(SetUi(1, 1, previous = null, weight = "60", reps = "12", weightHint = "55", repsHint = "8", isCompleted = true, isPr = false))

        compose.onNodeWithContentDescription("Set 1 done").performClick()
        reps().assertTextEquals("12")
        reps().performTextClearance()
        compose.waitForIdle()

        assertEquals("60" to "", saved.last())
    }
}
