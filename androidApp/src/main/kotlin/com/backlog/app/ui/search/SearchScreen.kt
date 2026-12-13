package com.backlog.app.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.backlog.app.R
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.Route
import com.backlog.app.ui.TaskRoute
import com.backlog.app.ui.common.BackLogScaffold
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.lists.NoTasks
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.tasks.DueChip
import com.backlog.app.ui.tasks.MetaChip
import com.backlog.app.ui.tasks.StatusCheckbox
import com.backlog.app.ui.tasks.plainCategory
import com.backlog.app.ui.common.SegmentPosition
import com.backlog.app.ui.common.SegmentedRow
import com.backlog.app.ui.common.segmentedItems
import com.backlog.app.ui.tasks.RowContext
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.tasks.rowContext
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.listIcon
import com.backlog.model.SearchHit
import com.backlog.model.TextSpan
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** The hits for [query], which lags the field by the time a search takes. */
data class SearchState(val query: String, val hits: List<SearchHit>, val context: RowContext)

/** Searches every list's titles and notes (1.4). The results follow the database, so an edited hit changes in place. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(graph: AppGraph) : ViewModel() {
    var query by mutableStateOf("")

    val state: StateFlow<SearchState?> = combine(
        snapshotFlow { query }.flatMapLatest { text -> graph.data.tasks.search(text).map { text to it } },
        graph.data.rowContext(),
    ) { (text, hits), context -> SearchState(text, hits, context) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun SearchScreen(open: (Route) -> Unit, onBack: () -> Unit) {
    val model = graphViewModel { SearchViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    val formats = rememberDateFormats()
    val column = rememberLazyListState()
    val focus = remember { FocusRequester() }
    // Only on opening: coming back from a result shows the results, not the keyboard.
    var opened by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!opened) focus.requestFocus()
        opened = true
    }
    // The best hits are at the top, so a new search starts there.
    var shownFor by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(state?.query) {
        val query = state?.query ?: return@LaunchedEffect
        if (query != shownFor) column.scrollToItem(0)
        shownFor = query
    }
    BackLogScaffold(
        title = { SearchField(model, focus) },
        onBack = onBack,
        actions = {
            if (model.query.isNotEmpty()) {
                IconButton(
                    onClick = {
                        model.query = ""
                        focus.requestFocus()
                    },
                ) { SymbolIcon(R.drawable.ic_close, "Clear search") }
            }
        },
    ) { padding ->
        val direction = LocalLayoutDirection.current
        val (query, hits, context) = state ?: return@BackLogScaffold
        LazyColumn(
            state = column,
            contentPadding = PaddingValues(
                start = padding.calculateStartPadding(direction) + 8.dp,
                end = padding.calculateEndPadding(direction) + 8.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (hits.isEmpty()) {
                item("none") {
                    val blank = query.isBlank()
                    NoTasks(
                        R.drawable.ic_search,
                        MaterialTheme.colorScheme.onSurfaceVariant,
                        if (blank) "Search all lists" else "No results for “${query.trim()}”",
                        detail = "Titles and notes, by the start of each word.",
                    )
                }
            }
            segmentedItems(hits, key = { it.task.id }) { hit, position ->
                HitRow(hit, context, formats, position, Modifier.animateItem()) { open(TaskRoute(hit.task.id)) }
            }
        }
    }
}

@Composable
private fun SearchField(model: SearchViewModel, focus: FocusRequester) {
    val style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface)
    val manager = LocalFocusManager.current
    BasicTextField(
        value = model.query,
        onValueChange = { model.query = it },
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
        // The results are already there; this only puts the keyboard away.
        keyboardActions = KeyboardActions(onSearch = { manager.clearFocus() }),
        decorationBox = { field ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (model.query.isEmpty()) {
                    Text("Search titles and notes", style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                field()
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .focusRequester(focus)
            .semantics { contentDescription = "Search titles and notes" },
    )
}

/** A result, as a row of one segmented group. Its checkbox only shows the state: search opens tasks, it doesn't tick them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HitRow(
    hit: SearchHit,
    context: RowContext,
    formats: DateFormats,
    position: SegmentPosition,
    modifier: Modifier,
    onOpen: () -> Unit,
) {
    val task = hit.task
    val list = context.lists[task.listId]
    val colors = MaterialTheme.colorScheme
    val mark = SpanStyle(color = colors.primary, fontWeight = FontWeight.Bold)
    SegmentedRow(position, modifier) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .clickable(onClick = onOpen)
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        ) {
            StatusCheckbox(
                task.plainCategory,
                list?.color?.color ?: colors.onSurfaceVariant,
                onToggle = null,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .then(if (task.isCompleted) Modifier.semantics { contentDescription = "Done" } else Modifier),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    highlighted(task.title, hit.titleHighlights, mark),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (task.isCompleted) colors.onSurfaceVariant else colors.onSurface,
                    textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                hit.notesSnippet?.let { snippet ->
                    Text(
                        highlighted(snippet.text, snippet.highlights, mark),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    task.dueDate?.let { DueChip(task, it, context.today, formats) }
                    if (list != null) MetaChip(list.name, icon = list.listIcon.drawable, iconTint = list.color.color, maxWidth = 140.dp)
                    if (task.isSubtask) MetaChip("Sub-task", icon = R.drawable.ic_checklist)
                }
            }
        }
    }
}

internal fun highlighted(text: String, spans: List<TextSpan>, style: SpanStyle): AnnotatedString = AnnotatedString(
    text,
    spans.filter { it.start in 0..<it.end && it.end <= text.length }.map { AnnotatedString.Range(style, it.start, it.end) },
)
