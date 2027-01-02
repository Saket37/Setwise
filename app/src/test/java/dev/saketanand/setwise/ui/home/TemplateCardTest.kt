package dev.saketanand.setwise.ui.home

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import dev.saketanand.setwise.testing.assertTextNotCut
import dev.saketanand.setwise.ui.designsystem.theme.SetwiseTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TemplateCardTest {

    @get:Rule val compose = createComposeRule()

    @Test
    fun longExerciseNamesLeaveRoomForHowManyMoreAndWhen() {
        show(template(listOf("Back Squat", "Romanian Deadlift", "Leg Press"), more = 2, lastUsedDaysAgo = 2))

        compose.onNodeWithText("Back Squat · Romanian Deadlift · Leg Press", useUnmergedTree = true).assertExists()
        compose.onNodeWithText(" · +2 · 2 days ago", useUnmergedTree = true).assertTextNotCut()
    }

    @Test
    fun aNewTemplateWithFewExercisesShowsOnlyThose() {
        show(template(listOf("Plank"), more = 0, lastUsedDaysAgo = null))

        compose.onNodeWithText("Plank", useUnmergedTree = true).assertTextNotCut()
        compose.onNodeWithText(" · ", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    /** Its only exercise was deleted from the library. */
    @Test
    fun aTemplateLeftWithoutExercisesShowsOnlyWhen() {
        show(template(emptyList(), more = 0, lastUsedDaysAgo = 4))

        compose.onNodeWithText("4 days ago", useUnmergedTree = true).assertExists()
    }

    private fun show(template: TemplateUi) = compose.setContent {
        SetwiseTheme { TemplateCard(template, onAction = {}, modifier = Modifier.width(320.dp)) }
    }

    private fun template(exercises: List<String>, more: Int, lastUsedDaysAgo: Int?) = TemplateUi(
        id = 1,
        name = "Leg Day",
        category = "LEGS",
        exercisePreview = exercises,
        moreExerciseCount = more,
        exerciseCount = exercises.size + more,
        setCount = 12,
        estimatedMinutes = 50,
        lastUsedDaysAgo = lastUsedDaysAgo,
    )
}
