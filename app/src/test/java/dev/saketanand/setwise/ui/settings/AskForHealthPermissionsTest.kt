package dev.saketanand.setwise.ui.settings

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import dev.saketanand.setwise.domain.health.HealthFeature
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AskForHealthPermissionsTest {

    @get:Rule val compose = createComposeRule()

    /** Health Connect's permission screen: stays open until [answer]. As on Android 14, a second request meanwhile is refused at once. */
    private class PermissionScreen : ActivityResultRegistry(), ActivityResultRegistryOwner {
        override val activityResultRegistry = this
        var open: Int? = null
        var shown = 0

        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            if (open != null) {
                dispatchResult(requestCode, emptySet<String>())
            } else {
                open = requestCode
                shown++
            }
        }

        fun answer() {
            val code = checkNotNull(open) { "not open" }
            open = null
            dispatchResult(code, setOf("allowed"))
        }
    }

    @Test
    fun `tapping a switch twice asks once, and its answer counts`() {
        val screen = PermissionScreen()
        val events = Channel<SettingsEvent>(Channel.BUFFERED)
        val answers = mutableListOf<HealthFeature>()
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides screen) {
                AskForHealthPermissions(events.receiveAsFlow(), onAnswer = { answers += it })
            }
        }
        fun tap() {
            events.trySend(SettingsEvent.AskForHealthPermissions(HealthFeature.SaveWorkouts, setOf("write")))
            compose.waitForIdle()
        }

        tap()
        tap()
        assertEquals(emptyList<HealthFeature>(), answers) // nothing is answered yet
        compose.runOnIdle { screen.answer() }
        assertEquals(listOf(HealthFeature.SaveWorkouts), answers)

        tap() // later on it asks again
        compose.runOnIdle { screen.answer() }
        assertEquals(listOf(2, 2), listOf(screen.shown, answers.size))
    }
}
