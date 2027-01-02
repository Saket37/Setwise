package dev.saketanand.setwise.ui.navigation

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlin.reflect.KClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The tabs on a real back stack, started as the app starts: with Home, or with setup on the first run. */
@RunWith(RobolectricTestRunner::class)
class TabNavigationTest {

    @get:Rule val compose = createComposeRule()

    private lateinit var nav: NavHostController

    @Test
    fun rightAfterSetupBackFromAnyTabGoesHomeAndThenLeaves() {
        start(Route.Onboarding)
        go { navigate(Route.Home) { popUpTo<Route.Onboarding> { inclusive = true } } }

        backFromEveryTabGoesHomeAndThenLeaves()
    }

    @Test
    fun onLaterStartsToo() {
        start(Route.Home)

        backFromEveryTabGoesHomeAndThenLeaves()
    }

    @Test
    fun tappingTheTabItIsOnOpensItOnlyOnce() {
        start(Route.Home)

        go { navigateToTab(Route.Home) }
        assertOn(Route.Home::class, over = null)
        go { navigateToTab(Route.Settings) }
        go { navigateToTab(Route.Settings) }
        assertOn(Route.Settings::class, over = Route.Home::class)
    }

    @Test
    fun historyOpenedFromAnImportReplacesTheImport() {
        start(Route.Onboarding)
        go { navigate(Route.Home) { popUpTo<Route.Onboarding> { inclusive = true } } }
        go { navigateToTab(Route.Settings) }
        go { navigate(Route.ImportWorkouts()) }

        go { finishInTab(Route.History) }

        assertOn(Route.History::class, over = Route.Home::class)
        // The finished import doesn't come back with the tab it was opened from.
        go { navigateToTab(Route.Settings) }
        assertOn(Route.Settings::class, over = Route.Home::class)
    }

    @Test
    fun historyOpenedFromASharedWorkoutsImportReplacesItToo() {
        start(Route.Home)
        go { navigate(Route.ImportWorkouts()) }

        // Twice: a double tap on the button.
        go { finishInTab(Route.History) }
        go { finishInTab(Route.History) }

        assertOn(Route.History::class, over = Route.Home::class)
    }

    @Test
    fun aWorkoutSharedBeforeSetupIsFinishedLeavesSetupAtTheBottom() {
        start(Route.Onboarding)
        go { navigate(Route.ImportWorkouts()) }

        go { finishInTab(Route.History) }
        assertOn(Route.History::class, over = Route.Onboarding::class)
        go { navigateToTab(Route.Settings) }
        assertOn(Route.Settings::class, over = Route.Onboarding::class)

        // Home opened from there is the bottom for the other tabs.
        go { navigateToTab(Route.Home) }
        go { navigateToTab(Route.History) }
        go { navigateToTab(Route.Settings) }
        assertOn(Route.Settings::class, over = Route.Home::class)
    }

    private fun backFromEveryTabGoesHomeAndThenLeaves() {
        go { navigateToTab(Route.History) }
        go { navigateToTab(Route.Settings) }
        assertOn(Route.Settings::class, over = Route.Home::class)
        go { navigateToTab(Route.History) }
        go { navigateToTab(Route.Home) }
        assertOn(Route.Home::class, over = null)

        go { navigateToTab(Route.Settings) }
        go { assertTrue(popBackStack()) }
        assertOn(Route.Home::class, over = null)
    }

    private fun assertOn(screen: KClass<out Route>, over: KClass<out Route>?) = compose.runOnIdle {
        assertTrue("on ${nav.currentDestination?.route}", nav.currentDestination!!.hasRoute(screen))
        val below = nav.previousBackStackEntry?.destination
        if (over == null) assertEquals("nothing below", null, below?.route) else assertTrue("over ${below?.route}", below!!.hasRoute(over))
    }

    private fun go(action: NavHostController.() -> Unit) = compose.runOnIdle { nav.action() }

    private fun start(first: Route) = compose.setContent {
        nav = rememberNavController()
        NavHost(nav, startDestination = first) {
            composable<Route.Onboarding> {}
            composable<Route.Home> {}
            composable<Route.History> {}
            composable<Route.Settings> {}
            composable<Route.ImportWorkouts> {}
        }
    }
}
