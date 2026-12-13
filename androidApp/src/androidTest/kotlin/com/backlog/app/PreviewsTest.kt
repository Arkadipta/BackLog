package com.backlog.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.backlog.app.ui.common.BadgesPreview
import com.backlog.app.ui.common.LazySegmentedPreview
import com.backlog.app.ui.common.SegmentedGroupPreview
import com.backlog.app.ui.tasks.MetaChipPreview
import com.backlog.app.ui.tasks.StatusCheckboxPreview
import com.backlog.app.ui.tasks.TaskRowsBlack
import com.backlog.app.ui.tasks.TaskRowsDark
import com.backlog.app.ui.tasks.TaskRowsLargeText
import com.backlog.app.ui.tasks.TaskRowsLight
import com.backlog.app.ui.theme.title
import com.backlog.model.StatusCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * The redesign's `@Preview`s (5.5), drawn on a device: each one composes, at
 * the handoff's 390 dp, and shows what it's for. Each is also saved as a PNG
 * in the app's external files (`previews/`). `connectedAndroidTest`
 * uninstalls the app, and them with it; to look at them, run this class with
 * `adb shell am instrument` and `adb pull` the folder (5.5's Notes).
 */
class PreviewsTest {
    @get:Rule val compose = createComposeRule()

    private class Shown(val name: String, val height: Dp?, val content: @Composable () -> Unit)

    private val previews = listOf(
        Shown("status-checkbox", null) { StatusCheckboxPreview() },
        Shown("meta-chips", null) { MetaChipPreview() },
        Shown("badges", null) { BadgesPreview() },
        Shown("segmented-group", null) { SegmentedGroupPreview() },
        Shown("segmented-group-300", 400.dp) { LazySegmentedPreview() },
        Shown("task-rows-dark", 700.dp) { TaskRowsDark() },
        Shown("task-rows-light", 780.dp) { TaskRowsLight() },
        Shown("task-rows-black", 700.dp) { TaskRowsBlack() },
        Shown("task-rows-large-text", 900.dp) { TaskRowsLargeText() },
    )

    @Test fun theStatusCheckboxPreviewShowsAllFiveCategories() {
        compose.setContent { StatusCheckboxPreview() }
        // Two sizes, in light, dark and black.
        for (category in StatusCategory.entries) {
            assertEquals(category.title, 6, compose.onAllNodesWithContentDescription(category.title).fetchSemanticsNodes().size)
        }
    }

    @Test fun everyPreviewDraws() {
        var shown by mutableIntStateOf(0)
        compose.setContent {
            val preview = previews[shown]
            val size = Modifier.width(390.dp).let { if (preview.height != null) it.height(preview.height) else it }
            Box(size) { preview.content() }
        }
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "previews").apply { mkdirs() }
        for ((index, preview) in previews.withIndex()) {
            shown = index
            compose.waitForIdle()
            when (preview.name) {
                "segmented-group" -> assertTrue(isShown("Wishlist"))
                "segmented-group-300" -> assertTrue(isShown("Row 1"))
                "meta-chips" -> assertTrue(isShown("@home"))
                "task-rows-dark", "task-rows-light", "task-rows-black", "task-rows-large-text" -> {
                    assertTrue(isShown("Hello Test Task."))
                    assertTrue(isShown("ONGOING"))
                }
            }
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            File(folder, "${preview.name}.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun isShown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
}
