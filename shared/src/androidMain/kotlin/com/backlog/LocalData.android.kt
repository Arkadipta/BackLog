package com.backlog

import android.content.Context
import com.backlog.db.DATABASE_FILE_NAME
import com.backlog.db.createAndroidDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Opens `backlog.db` in the app's private database directory, creating,
 * migrating and seeding it as needed. An app opens one per process.
 */
suspend fun openLocalData(context: Context): LocalData = open(context, DATABASE_FILE_NAME)

/** A fresh in-memory database, for the app's instrumented tests (4.1). */
suspend fun openInMemoryLocalData(context: Context): LocalData = open(context, null)

private suspend fun open(context: Context, name: String?): LocalData = withContext(Dispatchers.IO) {
    LocalData.open(createAndroidDriver(context.applicationContext, name))
}
