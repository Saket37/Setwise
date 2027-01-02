package dev.saketanand.setwise.ui.workout

import android.os.SystemClock
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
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
class RestTimerBarTest {

    @get:Rule val compose = createComposeRule()

    @Test
    fun aLongNextExerciseShowsInFull() {
        show(nextExercise = "Lateral Raise (Dumbbell)")

        compose.onNodeWithText("REST · NEXT: LATERAL RAISE (DUMBBELL)").assertTextNotCut()
        compose.onNodeWithText("1:30").assertTextNotCut()
        compose.onNodeWithText("Skip").assertIsDisplayed()
    }

    private fun show(nextExercise: String) {
        // The bar ticks for as long as it shows.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            SetwiseTheme {
                RestTimerBar(
                    rest = RestUi(SystemClock.elapsedRealtime() + 90_000, totalMillis = 90_000, nextSetNumber = null, nextExerciseName = nextExercise),
                    onAction = {},
                    modifier = Modifier.width(360.dp),
                )
            }
        }
    }
}
