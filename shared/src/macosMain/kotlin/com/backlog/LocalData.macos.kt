package com.backlog

import com.backlog.db.applicationSupportDirectory
import com.backlog.db.createMacDriver
import com.backlog.time.TestClock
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

/**
 * The shared [TestClock] for the Mac app's tests (2.2), so they can cross
 * midnight without waiting for it. The app itself never uses one.
 */
class ManualClock(epochMillis: Long) {
    internal val clock = TestClock(epochMillis)

    /** Moves the clock. Call `DateViewRepository.timeChanged()` afterwards, as a platform signal would. */
    fun set(epochMillis: Long) = clock.set(epochMillis)
}

/** [openLocalData] on a clock that only moves when told to. */
@Throws(Exception::class)
suspend fun openLocalData(directory: String, clock: ManualClock): LocalData = withContext(Dispatchers.IO) {
    LocalData.open(createMacDriver(directory), clock.clock)
}
