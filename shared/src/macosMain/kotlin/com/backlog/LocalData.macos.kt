package com.backlog

import com.backlog.db.applicationSupportDirectory
import com.backlog.db.createMacDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/**
 * Opens `backlog.db` in [directory], which must exist, creating, migrating
 * and seeding it as needed. Null is the app's own directory,
 * `Application Support/BackLog`; tests and UI checks pass another.
 */
@Throws(Exception::class)
suspend fun openLocalData(directory: String?): LocalData = withContext(Dispatchers.IO) {
    LocalData.open(createMacDriver(directory ?: applicationSupportDirectory()))
}
