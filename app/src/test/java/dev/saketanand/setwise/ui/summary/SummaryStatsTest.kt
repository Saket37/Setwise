package dev.saketanand.setwise.ui.summary

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dev.saketanand.setwise.ui.designsystem.theme.SetwiseTheme
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The four tiles: lifting shows volume and sets, only cardio its distance and time (#221). */
@RunWith(RobolectricTestRunner::class)
class SummaryStatsTest {

    @get:Rule val compose = createComposeRule()

    @Test
    fun liftingShowsVolumeAndSets() {
        show(WorkoutSummaryUiState(duration = 62.minutes, volumeKg = 4_860.0, completedSets = 18, exerciseCount = 5))

        shows("Volume", "4,860 kg", "Sets", "18")
        doesNotShow("Distance", "Time on cardio")
    }

    @Test
    fun onlyCardioShowsDistanceAndTime() {
        show(WorkoutSummaryUiState(duration = 90.minutes, cardioOnly = CardioTotalsUi(5_000.seconds, 12.5), exerciseCount = 2))

        shows("Distance", "12.5 km", "Time on cardio", "1:23:20")
        doesNotShow("Volume", "Sets")
    }

    @Test
    fun withoutADistanceItCountsTheExercises() {
        show(WorkoutSummaryUiState(duration = 30.minutes, cardioOnly = CardioTotalsUi(600.seconds, 0.0), exerciseCount = 1))

        shows("Exercises", "1", "Time on cardio", "10:00")
        doesNotShow("Distance", "Volume", "Sets")
    }

    private fun show(uiState: WorkoutSummaryUiState) = compose.setContent { SetwiseTheme { SummaryStats(uiState, onAddBodyWeight = {}) } }

    private fun shows(vararg texts: String) = texts.forEach { compose.onNodeWithText(it, useUnmergedTree = true).assertExists() }

    private fun doesNotShow(vararg texts: String) = texts.forEach { compose.onNodeWithText(it, useUnmergedTree = true).assertDoesNotExist() }
}
