package com.backlog.app

import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.app.ui.settings.libraries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Settings › Open-source licences (8.6). */
@RunWith(AndroidJUnit4::class)
class LicencesTest : AppHarness() {
    @Test fun everyLibraryHasALicenceToRead() {
        val libraries = context.resources.libraries()
        assertEquals(libraries.size, libraries.map { it.id }.toSet().size)
        // From a POM, from licences/, and from inside Google's.
        for (id in listOf("io.ktor:ktor-client-core", "com.google.fonts:material-symbols", "org.publicsuffix:list", "google-notice:Dagger")) {
            assertTrue(id, libraries.any { it.id == id })
        }
        for (library in libraries) {
            assertTrue(library.id, library.licences.isNotEmpty())
            for (licence in library.licences) assertTrue("${library.id}: ${licence.name}", licence.text != null || licence.url != null)
        }
        // Only Google's terms are a link; every open-source licence is here in full.
        val linked = libraries.filter { library -> library.licences.any { it.text == null } }
        assertTrue(linked.toString(), linked.all { it.id.startsWith("com.google.") })
        assertTrue(libraries.single { it.id == "org.slf4j:slf4j-api" }.licences.single().text!!.contains("QOS.ch"))
    }

    @Test fun settingsOpensALibrarysLicence() {
        launch()
        compose.onNodeWithContentDescription("Settings").performClick()
        shown("Open-source licences").performScrollTo().performClick()
        shown("Libraries")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Public Suffix List"))
        compose.onNodeWithText("Public Suffix List").performClick()
        shown("Mozilla Public License 2.0")
        compose.onNodeWithText("https://publicsuffix.org/list/").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        shown("Public Suffix List")
    }
}
