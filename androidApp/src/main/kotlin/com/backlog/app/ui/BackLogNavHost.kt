package com.backlog.app.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.backlog.app.ui.home.HomeScreen
import com.backlog.app.ui.lists.ContextScreen
import com.backlog.app.ui.lists.DateScreen
import com.backlog.app.ui.lists.ListScreen
import com.backlog.app.ui.settings.ContextsSettingsScreen
import com.backlog.app.ui.settings.SettingsScreen
import com.backlog.app.ui.settings.StatusesSettingsScreen

private const val MOTION_MILLIS = 250

/**
 * The app's screens. `NavHost` drives the transitions from the predictive
 * back gesture, so a swipe from the edge previews the screen underneath.
 */
@Composable
fun BackLogNavHost() {
    val nav = rememberNavController()
    val open: (Route) -> Unit = { route -> nav.navigate(route) { launchSingleTop = true } }
    // A second tap on Back during the transition must not pop Home as well.
    val back: () -> Unit = { if (nav.previousBackStackEntry != null) nav.popBackStack() }
    NavHost(
        navController = nav,
        startDestination = HomeRoute,
        enterTransition = { slideInHorizontally(tween(MOTION_MILLIS)) { it / 6 } + fadeIn(tween(MOTION_MILLIS)) },
        exitTransition = { fadeOut(tween(MOTION_MILLIS)) },
        popEnterTransition = { fadeIn(tween(MOTION_MILLIS)) },
        popExitTransition = { slideOutHorizontally(tween(MOTION_MILLIS)) { it / 6 } + fadeOut(tween(MOTION_MILLIS)) },
    ) {
        composable<HomeRoute> { HomeScreen(open) }
        composable<TodayRoute> { DateScreen(planned = false, back) }
        composable<PlannedRoute> { DateScreen(planned = true, back) }
        composable<ListRoute> { ListScreen(it.toRoute<ListRoute>().listId, back) }
        composable<ContextRoute> { ContextScreen(it.toRoute<ContextRoute>().contextId, back) }
        composable<SettingsRoute> { SettingsScreen(open, back) }
        composable<ContextsSettingsRoute> { ContextsSettingsScreen(back) }
        composable<StatusesSettingsRoute> { StatusesSettingsScreen(back) }
    }
}
