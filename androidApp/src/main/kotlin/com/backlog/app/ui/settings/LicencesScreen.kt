package com.backlog.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.backlog.app.ui.LicenceRoute
import com.backlog.app.ui.Route
import com.backlog.app.ui.common.BackLogScaffold
import com.backlog.app.ui.common.PreviewSurface
import com.backlog.app.ui.theme.Tone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Every library in the app, null until read. */
@Composable
private fun rememberLibraries(): List<Library>? {
    val resources = LocalContext.current.applicationContext.resources
    val libraries by produceState<List<Library>?>(null) { value = withContext(Dispatchers.IO) { resources.libraries() } }
    return libraries
}

/** Settings › Open-source licences (8.6, D55). */
@Composable
fun LicencesScreen(open: (Route) -> Unit, onBack: () -> Unit) = Licences(rememberLibraries(), open, onBack)

@Composable
private fun Licences(libraries: List<Library>?, open: (Route) -> Unit, onBack: () -> Unit) {
    BackLogScaffold(title = { Text("Open-source licences") }, onBack = onBack) { padding ->
        val (inGoogles, own) = libraries.orEmpty().partition { it.inGoogles }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding.plusBottom()) {
            if (libraries == null) return@LazyColumn
            item { SettingsHeader("Libraries") }
            items(own, key = { it.id }) { LibraryRow(it, open) }
            item { SettingsHeader("Inside Google’s libraries") }
            items(inGoogles, key = { it.id }) { LibraryRow(it, open) }
        }
    }
}

@Composable
private fun LibraryRow(library: Library, open: (Route) -> Unit) {
    val licences = library.licences.joinToString { it.name }
    ListItem(
        supportingContent = if (library.inGoogles) null else {
            { Text(listOfNotNull(library.version, licences).joinToString(" · ")) }
        },
        colors = rowColors(),
        modifier = Modifier.clickable { open(LicenceRoute(library.id)) },
    ) { Text(library.name) }
}

/** One library's licences, in full. */
@Composable
fun LicenceScreen(libraryId: String, onBack: () -> Unit) = Licence(rememberLibraries()?.find { it.id == libraryId }, onBack)

@Composable
private fun Licence(library: Library?, onBack: () -> Unit) {
    BackLogScaffold(title = { Text(library?.name.orEmpty()) }, onBack = onBack) { padding ->
        if (library == null) return@BackLogScaffold
        val text = MaterialTheme.typography.bodyMedium
        SelectionContainer {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = padding.plusBottom()) {
                item {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        library.description?.takeIf { it != library.name }?.let { Text(it, style = text) }
                        library.website?.let { Link(it) }
                    }
                }
                for (licence in library.licences) {
                    item { SettingsHeader(licence.name) }
                    if (licence.text == null) {
                        licence.url?.let { url -> item { Column(Modifier.padding(horizontal = 16.dp)) { Link(url) } } }
                    } else {
                        // Kotlin's runs to 100 KB: laid out a paragraph at a time.
                        items(licence.text.paragraphs()) {
                            Text(it, style = text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Link(url: String) {
    val styles = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
    Text(
        buildAnnotatedString { withLink(LinkAnnotation.Url(url, styles)) { append(url) } },
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

@Composable
private fun PaddingValues.plusBottom(): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(calculateStartPadding(direction), calculateTopPadding(), calculateEndPadding(direction), calculateBottomPadding() + 24.dp)
}

@Preview(name = "Open-source licences, dark", widthDp = 390, heightDp = 880)
@Composable
internal fun LicencesDark() = PreviewSurface { Licences(LocalContext.current.resources.libraries(), {}, {}) }

@Preview(name = "Open-source licences, light", widthDp = 390, heightDp = 880)
@Composable
internal fun LicencesLight() = PreviewSurface(Tone.LIGHT) { Licences(LocalContext.current.resources.libraries(), {}, {}) }

@Preview(name = "A library's licence, dark", widthDp = 390, heightDp = 880)
@Composable
internal fun LicenceDark() = PreviewSurface {
    Licence(LocalContext.current.resources.libraries().find { it.id == "org.slf4j:slf4j-api" }, {})
}
