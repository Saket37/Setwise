package dev.saketanand.setwise.ui.settings

import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import dev.saketanand.setwise.domain.health.HealthAvailability
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
class OpenHealthConnectTest {

    private class Phone(private val refusal: RuntimeException? = null) : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
        val started = mutableListOf<Intent>()
        override fun startActivity(intent: Intent) {
            started += intent
            refusal?.let { throw it }
        }
    }

    @Test
    fun `it opens Health Connect, or the Play Store to install it`() {
        val phone = Phone()
        openHealthConnect(phone, HealthAvailability.Available)
        openHealthConnect(phone, HealthAvailability.NeedsInstall)

        assertEquals("android.health.connect.action.HEALTH_HOME_SETTINGS", phone.started[0].action)
        assertEquals("com.android.vending", phone.started[1].`package`)
    }

    @Test
    fun `a screen that isn't there, or that Android keeps to itself, says so instead of crashing`() {
        listOf(ActivityNotFoundException(), SecurityException("requires GRANT_RUNTIME_PERMISSIONS")).forEach { refusal ->
            ShadowToast.reset()
            openHealthConnect(Phone(refusal), HealthAvailability.Available)
            assertEquals("Couldn't open Health Connect", ShadowToast.getTextOfLatestToast())
        }
    }
}
