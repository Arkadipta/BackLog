package com.backlog.app.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.backlog.app.R
import com.backlog.app.ui.ContextRoute
import com.backlog.app.ui.ListRoute
import com.backlog.app.ui.common.ContextIconBadge
import com.backlog.app.ui.common.CountBadge
import com.backlog.app.ui.common.ListIconBadge
import com.backlog.app.ui.common.ReorderState
import com.backlog.app.ui.common.SegmentPosition
import com.backlog.app.ui.common.SegmentedRow
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.animateMotionDp
import com.backlog.app.ui.common.animatedShape
import com.backlog.app.ui.common.dragAfterLongPress
import com.backlog.app.ui.common.inOrder
import com.backlog.app.ui.common.rememberReorderState
import com.backlog.app.ui.common.reorderable
import com.backlog.app.ui.common.segmentGap
import com.backlog.app.ui.common.segmentedItems
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.listIcon
import com.backlog.model.ContextSummary
import com.backlog.model.ListSummary
import kotlin.math.roundToInt

/** Home's two pages, in the toggle's order. */
internal enum class HomeTab(val title: String) { LISTS("Lists"), CONTEXTS("Contexts") }

/** The Contexts page shows the quick-add hint while there are at most this many contexts. */
internal const val FEW_CONTEXTS = 3

/**
 * The Lists | Contexts toggle (D41): a pill that slides along a track as the
 * [pager] moves, so a swipe and a tap look the same. Each side has its count.
 * Material's connected button group has gaps between its buttons, not a
 * track, so it's built here.
 */
@Composable
internal fun HomeTabs(pager: PagerState, counts: Map<HomeTab, Int>, modifier: Modifier = Modifier, onSelect: (HomeTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val gap = 4.dp
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .background(colors.surfaceContainer, RoundedCornerShape(28.dp))
            .padding(gap),
    ) {
        val segment = (maxWidth - gap) / 2
        val step = with(LocalDensity.current) { (segment + gap).toPx() }
        // How far the pager is toward the Contexts page, 0 to 1.
        val position = { (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, 1f) }
        Box(Modifier.height(IntrinsicSize.Min)) {
            Box(
                Modifier
                    .offset { IntOffset((position() * step).roundToInt(), 0) }
                    .width(segment)
                    .fillMaxHeight()
                    .background(colors.primary, BackLogShapes.Pill),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(gap), modifier = Modifier.selectableGroup()) {
                for (tab in HomeTab.entries) {
                    // 1 while this side is chosen, 0 while the other is, in between during a swipe.
                    val chosen = if (tab == HomeTab.LISTS) 1f - position() else position()
                    TabSegment(tab, counts[tab] ?: 0, chosen, pager.targetPage == tab.ordinal, Modifier.weight(1f)) { onSelect(tab) }
                }
            }
        }
    }
}

@Composable
private fun TabSegment(tab: HomeTab, count: Int, chosen: Float, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(BackLogShapes.Pill)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            tab.title,
            style = MaterialTheme.typography.labelLarge,
            fontSize = 15.sp,
            fontWeight = if (chosen > 0.5f) FontWeight(650) else FontWeight(550),
            color = lerp(colors.onSurfaceVariant, colors.onPrimary, chosen),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        CountBadge(
            count,
            container = lerp(colors.surfaceContainerHighest, colors.onPrimary, chosen),
            content = lerp(colors.onSurface, colors.onPrimaryContainer, chosen),
            height = 22.dp,
        )
    }
}

/** A page's search pill, with the 48 dp button that makes a new list or context beside it. */
@Composable
private fun SearchRow(query: TextFieldState, prompt: String, newLabel: String, onNew: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(12.dp),
    ) {
        SearchPill(query, prompt, Modifier.weight(1f))
        Surface(onClick = onNew, shape = RoundedCornerShape(16.dp), color = colors.surfaceContainerHigh, modifier = Modifier.size(48.dp)) {
            Box(contentAlignment = Alignment.Center) { SymbolIcon(R.drawable.ic_add, newLabel, Modifier.size(22.dp)) }
        }
    }
}

/** A 48 dp pill that filters a page by name. Its text is kept while Home is in the back stack. */
@Composable
private fun SearchPill(query: TextFieldState, prompt: String, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, color = colors.onSurface)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .heightIn(min = 48.dp)
            .background(colors.surfaceContainer, BackLogShapes.Pill)
            .padding(start = 16.dp, end = if (query.text.isEmpty()) 16.dp else 0.dp),
    ) {
        SymbolIcon(R.drawable.ic_search, label = null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
        BasicTextField(
            state = query,
            textStyle = style,
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Search),
            onKeyboardAction = { keyboard?.hide() },
            decorator = { field ->
                Box(Modifier.padding(vertical = 12.dp)) {
                    if (query.text.isEmpty()) Text(prompt, style = style, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
            },
            modifier = Modifier.weight(1f).semantics { contentDescription = prompt },
        )
        if (query.text.isNotEmpty()) {
            IconButton(onClick = { query.clearText() }) {
                SymbolIcon(R.drawable.ic_close, "Clear search", Modifier.size(20.dp), tint = colors.onSurfaceVariant)
            }
        }
    }
}

/** What a page's search matches: names that contain the text, ignoring case. */
internal fun <T> List<T>.matching(query: String, name: (T) -> String): List<T> {
    val text = query.trim()
    return if (text.isEmpty()) this else filter { name(it).contains(text, ignoreCase = true) }
}

/**
 * The Lists page: the search, New list, then the lists in sidebar order.
 * A long press lifts a list to reorder it, or without moving opens its Edit
 * and Delete menu. While the search has text, a long press only opens the
 * menu: the rows shown aren't all the lists, so there's no place to drop.
 */
@Composable
internal fun ListsPage(
    lists: List<ListSummary>,
    query: TextFieldState,
    column: LazyListState,
    bottom: Dp,
    actions: HomeActions,
) {
    val text = query.text.toString().trim()
    val searching = text.isNotEmpty()
    val reorder = rememberReorderState(column, lists.map { it.list.id }) { id, order -> actions.moveList(id, order) }
    Column(Modifier.fillMaxSize()) {
        SearchRow(query, "Search lists", "New list", actions::newList)
        LazyColumn(
            state = column,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = bottom),
            modifier = Modifier.fillMaxSize(),
        ) {
            val shown = if (searching) lists.matching(text) { it.list.name } else lists.inOrder(reorder.order) { it.list.id }
            segmentedItems(shown, key = { it.list.id }, contentType = { "list" }) { summary, position ->
                ListRow(summary, position, reorder, canDrag = !searching, actions)
            }
            when {
                searching && shown.isEmpty() -> item("none") { NoMatch("No lists match “$text”.", Modifier.animateItem()) }
                lists.isEmpty() -> item("none") { NoMatch("No lists yet. Tap + beside the search to make one.", Modifier.animateItem()) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LazyItemScope.ListRow(
    summary: ListSummary,
    position: SegmentPosition,
    reorder: ReorderState,
    canDrag: Boolean,
    actions: HomeActions,
) {
    val list = summary.list
    val colors = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    val lifted = reorder.draggedKey == list.id
    val lift = animateMotionDp(if (lifted) 6.dp else 0.dp)
    val open = { actions.open(ListRoute(list.id)) }
    Surface(
        shape = position.animatedShape(),
        shadowElevation = lift,
        color = if (lifted) colors.surfaceContainerHigh else colors.surfaceContainer,
        modifier = Modifier.reorderable(this, reorder, list.id).segmentGap(position),
    ) {
        Box {
            HomeRow(
                badge = { ListIconBadge(list.color, list.listIcon) },
                title = list.name,
                count = summary.openCount,
                modifier = Modifier
                    .semantics {
                        customActions = buildList {
                            if (canDrag) {
                                add(CustomAccessibilityAction("Move up") { actions.moveList(list.id, -1); true })
                                add(CustomAccessibilityAction("Move down") { actions.moveList(list.id, 1); true })
                            }
                            add(CustomAccessibilityAction("Edit list") { actions.editList(list); true })
                            if (!list.isInbox) {
                                add(CustomAccessibilityAction("Delete list") { actions.deleteList(list.id); true })
                            }
                        }
                    }
                    .then(
                        if (canDrag) {
                            Modifier.clickable(onClick = open).dragAfterLongPress(reorder, list.id) { menuOpen = true }
                        } else {
                            Modifier.combinedClickable(onLongClickLabel = "Edit or delete", onLongClick = { menuOpen = true }, onClick = open)
                        },
                    ),
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("Edit list") },
                    leadingIcon = { SymbolIcon(R.drawable.ic_edit, label = null) },
                    onClick = {
                        menuOpen = false
                        actions.editList(list)
                    },
                )
                if (!list.isInbox) {
                    DropdownMenuItem(
                        text = { Text("Delete list") },
                        leadingIcon = { SymbolIcon(R.drawable.ic_delete, label = null) },
                        onClick = {
                            menuOpen = false
                            actions.deleteList(list.id)
                        },
                    )
                }
            }
        }
    }
}

/**
 * The Contexts page: the search, New context, then every context by name
 * (D31), each "Across all lists". While there are few, a line under them says
 * how quick-add makes one.
 */
@Composable
internal fun ContextsPage(
    contexts: List<ContextSummary>,
    query: TextFieldState,
    column: LazyListState,
    bottom: Dp,
    actions: HomeActions,
) {
    // "@home" finds home, as in the filter sheet.
    val text = query.text.toString().trim().removePrefix("@")
    val searching = text.isNotEmpty()
    Column(Modifier.fillMaxSize()) {
        SearchRow(query, "Search contexts", "New context", actions::newContext)
        LazyColumn(
            state = column,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = bottom),
            modifier = Modifier.fillMaxSize(),
        ) {
            val shown = contexts.matching(text) { it.context.name }
            segmentedItems(shown, key = { it.context.id }, contentType = { "context" }) { summary, position ->
                SegmentedRow(position, Modifier.animateItem()) {
                    HomeRow(
                        badge = { ContextIconBadge() },
                        title = summary.context.name,
                        subtitle = "Across all lists",
                        count = summary.openCount,
                        modifier = Modifier.clickable { actions.open(ContextRoute(summary.context.id)) },
                    )
                }
            }
            if (searching && shown.isEmpty()) {
                item("none") { NoMatch("No contexts match “$text”.", Modifier.animateItem()) }
            } else if (!searching && contexts.size <= FEW_CONTEXTS) {
                item("hint") {
                    Text(
                        "Type @ in quick add to tag a task with a context.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 16.dp),
                    )
                }
            }
        }
    }
}

/** A list's or a context's row: its badge, its name and the count of open tasks. A count of 0 isn't shown. */
@Composable
private fun HomeRow(
    badge: @Composable () -> Unit,
    title: String,
    count: Int,
    modifier: Modifier,
    subtitle: String? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
    ) {
        badge()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (count > 0) CountBadge(count, Modifier.clearAndSetSemantics { contentDescription = taskCount(count) })
    }
}

@Composable
private fun NoMatch(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
    )
}
