package com.backlog.app

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.backlog.app.data.AppGraph
import com.backlog.app.data.AppSettings
import com.backlog.app.ui.settings.BackupOutcome
import com.backlog.app.ui.settings.BackupViewModel
import com.backlog.openInMemoryLocalData
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class BackupTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.cacheDir, "export.json").apply { delete() }

    private fun graph() = runBlocking {
        AppGraph(openInMemoryLocalData(context), AppSettings(context, "test-settings"), CoroutineScope(Dispatchers.Main))
    }

    private fun BackupViewModel.result(start: BackupViewModel.() -> Unit): BackupOutcome = runBlocking {
        start()
        withTimeout(10_000) { outcome.filterNotNull().first() }
    }

    @Test fun anExportImportsOnAnotherDevice() {
        val from = graph()
        val to = graph()
        runBlocking {
            val list = from.data.lists.create("Café 🏠").id
            from.data.contexts.attachNamed(from.data.tasks.create(list, TaskDraft("Pay rent")).id, "errands")
        }
        assertTrue(BackupViewModel(from, context.contentResolver).result { exportTo(Uri.fromFile(file)) }.ok)

        val importer = BackupViewModel(to, context.contentResolver)
        val first = importer.result { importFrom(Uri.fromFile(file)) }
        assertTrue(first.text, first.ok && first.text.startsWith("Imported "))
        runBlocking {
            assertEquals(from.data.lists.lists().first(), to.data.lists.lists().first())
            assertEquals(from.data.contexts.contexts().first(), to.data.contexts.contexts().first())
            assertEquals(from.data.dump(), to.data.dump())
        }
    }

    @Test fun refusesWhatIsNotAnExport() {
        val graph = graph()
        for (bytes in listOf("hello".toByteArray(), byteArrayOf(0xFF.toByte(), 0xD8.toByte()))) {
            file.writeBytes(bytes)
            val outcome = BackupViewModel(graph, context.contentResolver).result { importFrom(Uri.fromFile(file)) }
            assertFalse(outcome.ok)
            assertEquals("That file isn’t a BackLog export. Nothing was imported.", outcome.text)
        }
    }

    @Test fun aMissingFileIsReported() {
        val outcome = BackupViewModel(graph(), context.contentResolver).result { importFrom(Uri.fromFile(file)) }
        assertFalse(outcome.ok)
    }
}
