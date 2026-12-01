package com.backlog

import app.cash.sqldelight.db.SqlDriver
import com.backlog.backup.BackupRepository
import com.backlog.db.LocalDatabase
import com.backlog.remind.ReminderRepository
import com.backlog.repo.DateViewRepository
import com.backlog.repo.ListRepository
import com.backlog.repo.Store
import com.backlog.repo.TaskRepository
import com.backlog.repo.UndoRepository
import com.backlog.sync.ChangeEngine
import com.backlog.time.Clock
import com.backlog.time.SystemClock

/**
 * The open local database and every repository over it. They share one
 * [Store], so one change engine and one write lock. An app opens one per
 * process and keeps it until it quits: `openLocalData` on each platform.
 */
class LocalData internal constructor(internal val store: Store) {
    val lists = ListRepository(store)
    val tasks = TaskRepository(store)
    val undo = UndoRepository(store)
    val dates = DateViewRepository(store)
    val reminders = ReminderRepository(store)
    val backups = BackupRepository(store)

    internal companion object {
        /**
         * Seeds the database behind [driver] (D5) and builds the repositories.
         * If that fails the driver is closed, so a retry starts clean.
         */
        fun open(driver: SqlDriver, clock: Clock = SystemClock): LocalData = try {
            val db = LocalDatabase.open(driver, clock)
            LocalData(Store(db, ChangeEngine(db, clock), clock))
        } catch (e: Throwable) {
            driver.close()
            throw e
        }
    }
}
