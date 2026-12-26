package com.backlog.app.ui

import kotlinx.serialization.Serializable

/** Every screen. Navigation saves them with the back stack, so they hold ids, never models. */
sealed interface Route

@Serializable data object HomeRoute : Route

@Serializable data object TodayRoute : Route

@Serializable data object PlannedRoute : Route

@Serializable data object CalendarRoute : Route

@Serializable data class ListRoute(val listId: String) : Route

@Serializable data class ContextRoute(val contextId: String) : Route

@Serializable data class TaskRoute(val taskId: String) : Route

@Serializable data object SearchRoute : Route

@Serializable data object SettingsRoute : Route

@Serializable data object SyncSettingsRoute : Route

@Serializable data object ContextsSettingsRoute : Route

@Serializable data object StatusesSettingsRoute : Route

@Serializable data object LicencesRoute : Route

@Serializable data class LicenceRoute(val libraryId: String) : Route
