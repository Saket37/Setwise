package dev.saketanand.setwise.ui.exercises

import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performScrollToNode
import dev.saketanand.setwise.domain.model.Exercise
import dev.saketanand.setwise.domain.model.ExerciseSession
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.LoggedSet
import dev.saketanand.setwise.ui.designsystem.theme.SetwiseTheme
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** From what was logged to the plateau note on the exercise's page. */
@RunWith(RobolectricTestRunner::class)
class ExerciseDetailScreenTest {

    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.of(2026, 10, 2)

    /** Twice a week for 4 weeks. */
    private fun show(timed: Boolean, vararg sets: LoggedSet) {
        val exercise = Exercise(1, "Pull-up", ExerciseType.BODYWEIGHT, "Back", "Bodyweight", 90, timed, false, null, null, null)
        val sessions = (1L..9L).map { ExerciseSession(it, today.minusDays(it * 3).atTime(9, 0).toInstant(ZoneOffset.UTC), sets.toList()) }
        val state = exerciseDetailUi(exercise, sessions, today, ZoneOffset.UTC, today.atTime(12, 0).toInstant(ZoneOffset.UTC))
        compose.setContent { SetwiseTheme { ExerciseDetailScreen(uiState = state, onBack = {}, onSessionClick = {}) } }
    }

    private fun sees(text: String) {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true))
    }

    @Test
    fun repsWithWeightAfterAWarmUp() {
        show(timed = false, LoggedSet(null, 15, null, null), LoggedSet(20.0, 5, null, null), LoggedSet(20.0, 5, null, null), LoggedSet(20.0, 4, null, null))
        sees("Your most reps with +20 kg have held at about 5 for 3 weeks, over 9 sessions.")
    }

    @Test
    fun repsWithoutWeight() {
        show(timed = false, LoggedSet(null, 9, null, null), LoggedSet(null, 8, null, null))
        sees("Your most reps have held at about 9 for 3 weeks, over 9 sessions.")
    }

    @Test
    fun aHoldWithWeight() {
        show(timed = true, LoggedSet(2.5, null, 60, null), LoggedSet(2.5, null, 45, null))
        sees("Your longest hold with +2.5 kg has stayed at about 60 s for 3 weeks, over 9 sessions.")
    }

    @Test
    fun aHoldWithoutWeight() {
        show(timed = true, LoggedSet(null, null, 60, null), LoggedSet(null, null, 45, null))
        sees("Your longest hold has stayed at about 60 s for 3 weeks, over 9 sessions.")
    }
}
