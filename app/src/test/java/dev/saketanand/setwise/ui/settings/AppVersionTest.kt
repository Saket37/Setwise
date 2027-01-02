package dev.saketanand.setwise.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import dev.saketanand.setwise.ui.designsystem.theme.SetwiseTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The version in Settings: which build someone has, when they say something is wrong. */
@RunWith(RobolectricTestRunner::class)
class AppVersionTest {

    @get:Rule val compose = createComposeRule()

    @Test
    fun `it's the installed app's name and number`() {
        assertEquals("1.0 (1)", appVersion(ApplicationProvider.getApplicationContext()))
    }

    @Test
    fun `it's at the end of Settings`() {
        compose.setContent { SetwiseTheme { SettingsScreen(uiState = SampleSettingsState, onAction = {}, version = "1.0 (812)") } }

        compose.onNodeWithText("Setwise 1.0 (812)").performScrollTo().assertIsDisplayed()
    }
}
