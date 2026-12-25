package com.backlog.app.ui.home

import androidx.activity.compose.ReportDrawnWhen
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.R
import com.backlog.app.ui.CalendarRoute
import com.backlog.app.ui.ContextRoute
import com.backlog.app.ui.ListRoute
import com.backlog.app.ui.PlannedRoute
import com.backlog.app.ui.Route
import com.backlog.app.ui.SearchRoute
import com.backlog.app.ui.SettingsRoute
import com.backlog.app.ui.SyncSettingsRoute
import com.backlog.app.ui.TodayRoute
import com.backlog.app.ui.common.IconBadge
import com.backlog.app.ui.common.LocalGraph
import com.backlog.app.ui.common.LocalSnackbars
import com.backlog.app.ui.common.MEDIUM_BUTTON_SPACE
import com.backlog.app.ui.common.NameDialog
import com.backlog.app.ui.common.PreviewSurface
import com.backlog.app.ui.common.RollingText
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.SyncDot
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.title
import com.backlog.app.ui.lists.ListActionsHost
import com.backlog.app.ui.lists.ListActionsViewModel
import com.backlog.app.ui.quickadd.NewTaskButton
import com.backlog.app.ui.quickadd.QuickAddButton
import com.backlog.app.ui.quickadd.QuickAddScreen
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.Tone
import com.backlog.app.ui.theme.tabular
import com.backlog.model.ContextItem
import com.backlog.model.ContextSummary
import com.backlog.model.ListColor
import com.backlog.model.ListSummary
import com.backlog.model.TaskList
import com.backlog.sync.SyncStatus
import kotlinx.coroutines.launch

/** What Home asks of the app, so previews can stand in for it. */
internal interface HomeActions {
    fun open(route: Route)
    fun newList()
    fun newContext()

    /** A list was dropped at its place in `order`. */
    fun moveList(id: String, order: List<String>)

    /** One place up or down, for TalkBack. */
    fun moveList(id: String, by: Int)
    fun editList(list: TaskList)
    fun deleteList(id: String)
}

/**
 * Home (D41): the header, the Today and Planned tiles, then the Lists |
 * Contexts toggle over a pager. Only the pager scrolls, so 300 lists never
 * push the contexts out of reach. The page shown, each page's search and
 * scroll are kept while Home is in the back stack.
 */
@Composable
fun HomeScreen(open: (Route) -> Unit) {
    val home = graphViewModel { HomeViewModel(it) }
    val listActions = graphViewModel { ListActionsViewModel(it) }
    val state by home.state.collectAsStateWithLifecycle()
    val sync = LocalGraph.current.sync?.status?.collectAsStateWithLifecycle()?.value
    // The app has started once the lists and counts show, not the empty frame before them (8.5 measures it).
    ReportDrawnWhen { state != null }
    var namingContext by rememberSaveable { mutableStateOf(false) }
    val actions = object : HomeActions {
        override fun open(route: Route) = open(route)
        override fun newList() = listActions.startCreating()
        override fun newContext() { namingContext = true }
        override fun moveList(id: String, order: List<String>) = home.moveList(id, order)
        override fun moveList(id: String, by: Int) = home.moveList(id, by)
        override fun editList(list: TaskList) = listActions.startEditing(list)
        override fun deleteList(id: String) = listActions.requestDeletion(id)
    }
    HomePage(state, sync, actions, button = { if (state != null) QuickAddButton(QuickAddScreen.Home, medium = true) })
    ListActionsHost(listActions, onCreated = { open(ListRoute(it)) })
    if (namingContext) {
        NameDialog(
            title = "New context",
            confirm = "Create",
            capitalization = KeyboardCapitalization.None,
            onConfirm = { name ->
                namingContext = false
                home.createContext(name) { open(ContextRoute(it)) }
            },
            onDismiss = { namingContext = false },
        )
    }
}

/**
 * Home without its view models, for previews. Nothing under the header shows
 * until [state] is read. [sync] null is a phone that isn't paired: no sync line.
 *
 * Side by side when the window is wide and short (a phone in landscape): the
 * header, tiles and toggle on the left, the pager on the right, as stacked
 * they'd leave the pager no room.
 */
@Composable
internal fun HomePage(
    state: HomeState?,
    sync: SyncStatus?,
    actions: HomeActions,
    button: @Composable () -> Unit,
    pager: PagerState = rememberPagerState { HomeTab.entries.size },
    listQuery: TextFieldState = rememberTextFieldState(),
    contextQuery: TextFieldState = rememberTextFieldState(),
) {
    val listsColumn = rememberLazyListState()
    val contextsColumn = rememberLazyListState()
    val scope = rememberCoroutineScope()
    Scaffold(
        floatingActionButton = button,
        snackbarHost = { SnackbarHost(LocalSnackbars.current) },
    ) { padding ->
        val direction = LocalLayoutDirection.current
        val edges = Modifier.padding(
            start = padding.calculateStartPadding(direction),
            end = padding.calculateEndPadding(direction),
            top = padding.calculateTopPadding(),
        )
        // Room for the button over the last row, or for the keyboard while searching.
        val ime = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
        val bottom = max(padding.calculateBottomPadding() + MEDIUM_BUTTON_SPACE, ime + 16.dp)
        val header = @Composable { HomeHeader(sync, actions::open) }
        val tiles = @Composable { modifier: Modifier ->
            if (state != null) SmartTiles(state.todayCount, state.plannedCount, actions::open, modifier)
        }
        val tabs = @Composable { modifier: Modifier ->
            if (state != null) {
                HomeTabs(pager, mapOf(HomeTab.LISTS to state.lists.size, HomeTab.CONTEXTS to state.contexts.size), modifier) {
                    scope.launch { pager.animateScrollToPage(it.ordinal) }
                }
            }
        }
        val pages = @Composable { modifier: Modifier ->
            if (state != null) {
                HomePager(state, pager, listQuery, contextQuery, listsColumn, contextsColumn, bottom, actions, modifier)
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (maxWidth >= 600.dp && maxWidth > maxHeight) {
                val side = min(maxWidth * 0.45f, 420.dp)
                Row(edges.fillMaxSize()) {
                    Column(
                        Modifier
                            .width(side)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = padding.calculateBottomPadding() + 16.dp),
                    ) {
                        header()
                        tiles(Modifier.padding(start = 12.dp, end = 12.dp, top = 20.dp))
                        tabs(Modifier.padding(start = 12.dp, end = 12.dp, top = 24.dp))
                    }
                    pages(Modifier.weight(1f).fillMaxHeight().padding(top = 8.dp))
                }
            } else {
                Column(edges.fillMaxSize()) {
                    header()
                    tiles(Modifier.padding(start = 12.dp, end = 12.dp, top = 20.dp))
                    tabs(Modifier.padding(start = 12.dp, end = 12.dp, top = 24.dp))
                    pages(Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun HomePager(
    state: HomeState,
    pager: PagerState,
    listQuery: TextFieldState,
    contextQuery: TextFieldState,
    listsColumn: LazyListState,
    contextsColumn: LazyListState,
    bottom: Dp,
    actions: HomeActions,
    modifier: Modifier,
) {
    HorizontalPager(pager, modifier, key = { HomeTab.entries[it] }, verticalAlignment = Alignment.Top) { page ->
        when (HomeTab.entries[page]) {
            HomeTab.LISTS -> ListsPage(state.lists, listQuery, listsColumn, bottom, actions)
            HomeTab.CONTEXTS -> ContextsPage(state.contexts, contextQuery, contextsColumn, bottom, actions)
        }
    }
}

/** "BackLog" at 32 sp with the sync line under it, then Calendar, Search and Settings. */
@Composable
private fun HomeHeader(sync: SyncStatus?, open: (Route) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "BackLog",
                style = MaterialTheme.typography.headlineLargeEmphasized,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (sync != null) SyncLine(sync) { open(SyncSettingsRoute) }
        }
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
            IconButton(onClick = { open(CalendarRoute) }) { SymbolIcon(R.drawable.ic_calendar_month, "Calendar") }
            IconButton(onClick = { open(SearchRoute) }) { SymbolIcon(R.drawable.ic_search, "Search") }
            IconButton(onClick = { open(SettingsRoute) }) { SymbolIcon(R.drawable.ic_settings, "Settings") }
        }
    }
}

/**
 * The 8 dp dot and the state in words, the Mac's ("Up to date"); a tap opens
 * Settings › Sync. It's 26 dp tall, and Compose widens a small target's touch
 * area to 48 dp.
 */
@Composable
private fun SyncLine(status: SyncStatus, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clip(BackLogShapes.Pill)
            .clickable(onClickLabel = "Open sync settings", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "Sync: ${status.title}" }
            .padding(vertical = 4.dp, horizontal = 2.dp),
    ) {
        SyncDot(status, size = 8.dp)
        Text(
            status.title,
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}

/** Today and Planned: two tiles of at least 128 dp, the same height as each other. */
@Composable
private fun SmartTiles(today: Int, planned: Int, open: (Route) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        SmartTile(
            "Today", R.drawable.ic_sunny, today, colors.primaryContainer, colors.onPrimaryContainer,
            badgeAccent = colors.onPrimary, badgeContainer = colors.primary, badgeShape = BackLogShapes.RoundContainer,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        ) { open(TodayRoute) }
        SmartTile(
            "Planned", R.drawable.ic_calendar_clock, planned, colors.tertiaryContainer, colors.onTertiaryContainer,
            badgeAccent = colors.onTertiary, badgeContainer = colors.tertiary, badgeShape = BackLogShapes.iconContainer(44.dp),
            modifier = Modifier.weight(1f).fillMaxHeight(),
        ) { open(PlannedRoute) }
    }
}

@Composable
private fun SmartTile(
    title: String,
    @DrawableRes icon: Int,
    count: Int,
    container: Color,
    content: Color,
    badgeAccent: Color,
    badgeContainer: Color,
    badgeShape: Shape,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = BackLogShapes.Tile,
        color = container,
        contentColor = content,
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = "$title, ${taskCount(count)}" },
    ) {
        Column(
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.heightIn(min = 128.dp).padding(start = 16.dp, top = 16.dp, end = 20.dp, bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                IconBadge(icon, badgeAccent, badgeContainer, badgeShape, size = 44.dp)
                // The count rolls as tasks come and go (5.4).
                Box(Modifier.weight(1f), contentAlignment = Alignment.TopEnd) {
                    RollingText("$count", style = MaterialTheme.typography.displaySmallEmphasized.tabular())
                }
            }
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

internal fun taskCount(count: Int): String = if (count == 1) "1 task" else "$count tasks"

/** The previews' data: the handoff's lists and context. */
internal object PreviewHome {
    private fun list(id: String, name: String, color: ListColor, icon: String, open: Int) =
        ListSummary(TaskList(id, name, color, icon, id, isInbox = id == "inbox"), open)

    private val inbox = list("inbox", "Inbox", ListColor.SKY, "tray", 5)

    val lists = listOf(
        inbox,
        list("personal", "Personal", ListColor.MINT, "house", 1),
        list("work", "Work", ListColor.ROSE, "briefcase", 3),
        list("habits", "Habits", ListColor.SKY, "figure.run", 3),
        list("backlog", "BackLog", ListColor.ROSE, "wrench.and.screwdriver", 15),
        list("wishlist", "Wishlist", ListColor.AMBER, "gift", 5),
    )

    val handoff = HomeState(2, 5, lists, listOf(ContextSummary(ContextItem("home", "home"), 1)))

    /** A new phone: the Inbox alone, nothing in it and no contexts. */
    val fresh = HomeState(0, 0, listOf(inbox.copy(openCount = 0)), emptyList())

    val threeHundred = handoff.copy(
        lists = (1..300).map { n ->
            val base = lists[n % lists.size]
            base.copy(list = base.list.copy(id = "list-$n", name = "List $n", sortKey = "$n".padStart(3, '0')), openCount = n % 17)
        },
    )

    val manyContexts = handoff.copy(
        contexts = listOf(
            "car", "calls", "computer", "deep work", "desk", "errands", "garden", "home", "kitchen", "meeting",
            "office", "online", "phone", "reading", "shop", "someday", "travel", "waiting", "weekend", "work",
        ).mapIndexed { i, name -> ContextSummary(ContextItem(name, name), (i * 7) % 12) },
    )

    val synced: SyncStatus = SyncStatus.Idle(lastSuccessAt = 1L)

    val actions = object : HomeActions {
        override fun open(route: Route) = Unit
        override fun newList() = Unit
        override fun newContext() = Unit
        override fun moveList(id: String, order: List<String>) = Unit
        override fun moveList(id: String, by: Int) = Unit
        override fun editList(list: TaskList) = Unit
        override fun deleteList(id: String) = Unit
    }
}

@Composable
private fun HomePreview(
    state: HomeState,
    tab: HomeTab = HomeTab.LISTS,
    tone: Tone = Tone.DARK,
    fontScale: Float = 1f,
    sync: SyncStatus? = PreviewHome.synced,
    query: String = "",
) = PreviewSurface(tone) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        val search = rememberTextFieldState(query)
        HomePage(
            state, sync, PreviewHome.actions,
            button = { NewTaskButton(medium = true) {} },
            pager = rememberPagerState(initialPage = tab.ordinal) { HomeTab.entries.size },
            listQuery = search,
            contextQuery = search,
        )
    }
}

@Preview(name = "Home, Lists, dark", widthDp = 390, heightDp = 880)
@Composable
internal fun HomeListsDark() = HomePreview(PreviewHome.handoff)

@Preview(name = "Home, Contexts, dark", widthDp = 390, heightDp = 880)
@Composable
internal fun HomeContextsDark() = HomePreview(PreviewHome.handoff, HomeTab.CONTEXTS)

@Preview(name = "Home, Lists, light", widthDp = 390, heightDp = 880)
@Composable
internal fun HomeListsLight() = HomePreview(PreviewHome.handoff, tone = Tone.LIGHT)

@Preview(name = "Home, Contexts, black", widthDp = 390, heightDp = 880)
@Composable
internal fun HomeContextsBlack() = HomePreview(PreviewHome.handoff, HomeTab.CONTEXTS, Tone.BLACK)

@Preview(name = "Home, Lists, 1.3× text", widthDp = 390, heightDp = 880)
@Composable
internal fun HomeLargeText() = HomePreview(PreviewHome.handoff, fontScale = 1.3f)

@Preview(name = "Home, no lists, not paired", widthDp = 390, heightDp = 880)
@Composable
internal fun HomeNoLists() = HomePreview(PreviewHome.fresh, sync = null)

@Preview(name = "Home, no contexts", widthDp = 390, heightDp = 880)
@Composable
internal fun HomeNoContexts() = HomePreview(PreviewHome.fresh, HomeTab.CONTEXTS, Tone.LIGHT)

@Preview(name = "Home, 300 lists", widthDp = 390, heightDp = 880)
@Composable
internal fun HomeThreeHundred() = HomePreview(PreviewHome.threeHundred)

@Preview(name = "Home, many contexts", widthDp = 390, heightDp = 880)
@Composable
internal fun HomeManyContexts() = HomePreview(PreviewHome.manyContexts, HomeTab.CONTEXTS)

@Preview(name = "Home, a search that matches nothing", widthDp = 390, heightDp = 880)
@Composable
internal fun HomeSearchNothing() = HomePreview(PreviewHome.handoff, query = "zzz")

@Preview(name = "Home, landscape", widthDp = 844, heightDp = 390)
@Composable
internal fun HomeLandscape() = HomePreview(PreviewHome.threeHundred)
