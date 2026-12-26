package com.backlog.app.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.backlog.app.ui.calendar.CalendarScreen
import com.backlog.app.ui.detail.TaskDetailScreen
import com.backlog.app.ui.home.HomeScreen
import com.backlog.app.ui.lists.ContextScreen
import com.backlog.app.ui.lists.DateScreen
import com.backlog.app.ui.lists.ListScreen
import com.backlog.app.ui.search.SearchScreen
import com.backlog.app.ui.settings.ContextsSettingsScreen
import com.backlog.app.ui.settings.LicenceScreen
import com.backlog.app.ui.settings.LicencesScreen
import com.backlog.app.ui.settings.SettingsScreen
import com.backlog.app.ui.settings.StatusesSettingsScreen
import com.backlog.app.ui.settings.SyncSettingsScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

private const val MOTION_MILLIS = 250

/**
 * The app's screens. `NavHost` drives the transitions from the predictive
 * back gesture, so a swipe from the edge previews the screen underneath.
 *
 * A screen put in [toOpen] opens on top of whatever is there.
 */
@Composable
fun BackLogNavHost(toOpen: MutableStateFlow<Route?>) {
    val nav = rememberNavController()
    val open: (Route) -> Unit = { route ->
        val top = nav.currentBackStackEntry
        // A second tap during the transition must not open the screen twice. But a
        // sub-task's parent is another screen, though "single top" would reuse this one.
        val otherTask = route is TaskRoute && top?.destination?.hasRoute<TaskRoute>() == true && top.toRoute<TaskRoute>() != route
        nav.navigate(route) { launchSingleTop = !otherTask }
    }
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
        composable<TodayRoute> { DateScreen(planned = false, open, back) }
        composable<PlannedRoute> { DateScreen(planned = true, open, back) }
        composable<CalendarRoute> { CalendarScreen(open, back) }
        composable<ListRoute> { ListScreen(it.toRoute<ListRoute>().listId, open, back) }
        composable<ContextRoute> { ContextScreen(it.toRoute<ContextRoute>().contextId, open, back) }
        composable<TaskRoute> { TaskDetailScreen(it.toRoute<TaskRoute>().taskId, open, back) }
        composable<SearchRoute> { SearchScreen(open, back) }
        composable<SettingsRoute> { SettingsScreen(open, back) }
        composable<SyncSettingsRoute> { SyncSettingsScreen(back) }
        composable<ContextsSettingsRoute> { ContextsSettingsScreen(back) }
        composable<StatusesSettingsRoute> { StatusesSettingsScreen(back) }
        composable<LicencesRoute> { LicencesScreen(open, back) }
        composable<LicenceRoute> { LicenceScreen(it.toRoute<LicenceRoute>().libraryId, back) }
    }
    // After NavHost, which sets the graph this navigates in.
    LaunchedEffect(nav, toOpen) {
        toOpen.filterNotNull().collect { route ->
            toOpen.value = null
            open(route)
        }
    }
}
