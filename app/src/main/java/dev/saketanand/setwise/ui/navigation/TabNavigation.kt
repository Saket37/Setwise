package dev.saketanand.setwise.ui.navigation

import androidx.navigation.NavController

/**
 * Opens a tab. Home stays at the bottom of the back stack with at most one other tab on it, so
 * Back goes to Home and from there leaves the app. By Home's own route, not as the graph's start:
 * right after setup the start is the setup screen, which is gone by then (#219).
 *
 * @param restoreState the tab as it was left; false: from its top.
 */
fun NavController.navigateToTab(tab: Route, restoreState: Boolean = true) {
    navigate(tab) {
        popUpTo<Route.Home> { saveState = true }
        launchSingleTop = true
        this.restoreState = restoreState
    }
}

/**
 * Leaves the screen that's open, which is finished, for the top of a tab. It's closed first: it
 * would otherwise be saved with the tab it was opened from, and come back there (#223).
 */
fun NavController.finishInTab(tab: Route) {
    popBackStack()
    navigateToTab(tab, restoreState = false)
}
