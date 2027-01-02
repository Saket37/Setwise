package dev.saketanand.setwise.ui.home

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dev.saketanand.setwise.domain.model.Measure
import dev.saketanand.setwise.domain.model.PlateauFact
import dev.saketanand.setwise.domain.model.WeekFacts
import dev.saketanand.setwise.ui.designsystem.theme.SetwiseTheme
import java.time.Duration
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WeeklySummaryCardTest {

    @get:Rule val compose = createComposeRule()

    private fun show(name: String, measure: Measure, volumeChange: Int? = null) = compose.setContent {
        val facts = WeekFacts(LocalDate.of(2026, 9, 28), 4, Duration.ofMinutes(274), 0, 38_200.0, volumeChange, null, null, PlateauFact(1, name, 4, measure))
        SetwiseTheme { WeeklySummaryCard(WeeklySummaryUi(facts, recap = null, isGeneratingRecap = false), onAction = {}) }
    }

    @Test
    fun aStalledLiftHasItsLighterPlan() {
        show("Overhead Press", Measure.Weight)
        compose.onNodeWithText("Overhead Press estimated 1RM").assertExists()
        compose.onNodeWithText("lighter, higher-rep plan", substring = true).assertExists()
    }

    @Test
    fun aStalledBodyweightExerciseGoesByReps() {
        show("Pull-up", Measure.Reps)
        compose.onNodeWithText("Pull-up most reps").assertExists()
        compose.onNodeWithText("Pull-up is still flat. A harder variation", substring = true).assertExists()
    }

    @Test
    fun theSameVolumeIsSaidInWords() {
        show("Plank", Measure.Seconds, volumeChange = 0)
        compose.onNodeWithText("Volume was the same as the week before.", substring = true).assertExists()
    }

    @Test
    fun aChangeInVolumeIsAPercentage() {
        show("Plank", Measure.Seconds, volumeChange = 8)
        compose.onNodeWithText("Volume was +8% on the week before.", substring = true).assertExists()
    }

    @Test
    fun aStalledHoldGoesByTime() {
        show("Plank", Measure.Seconds)
        compose.onNodeWithText("Plank longest hold").assertExists()
        compose.onNodeWithText("Plank is still flat. A harder variation", substring = true).assertExists()
    }
}
