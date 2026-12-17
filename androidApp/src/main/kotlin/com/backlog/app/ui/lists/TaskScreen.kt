package com.backlog.app.ui.lists

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.backlog.app.R
import com.backlog.app.ui.common.BackLogScaffold
import com.backlog.app.ui.common.ContextIconBadge
import com.backlog.app.ui.common.IconBadge
import com.backlog.app.ui.common.ListIconBadge
import com.backlog.app.ui.common.PreviewTones
import com.backlog.app.ui.common.RollingText
import com.backlog.app.ui.common.MEDIUM_BUTTON_SPACE
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.ListIcon
import com.backlog.app.ui.theme.tabular
import com.backlog.model.ListColor

/**
 * The top of a task screen (D41): an icon [badge] drawn at the size it's
 * given, the [title] at 32 sp and a line of counts under it.
 */
internal class TitleBlock(
    val title: String,
    val counts: String,
    val badge: @Composable (size: Dp) -> Unit,
)

/**
 * What the list, Today, Planned and context screens share: a top bar with
 * back and [menu], the [header]'s title block as the column's first item,
 * then [rows]. The bar shows the title once the block has scrolled away.
 * [button] is the screen's medium quick-add button. Until [header] is known
 * (null), the column is empty.
 */
@Composable
internal fun TaskScreen(
    header: TitleBlock?,
    onBack: () -> Unit,
    menu: @Composable () -> Unit = {},
    button: @Composable () -> Unit = {},
    column: LazyListState = rememberLazyListState(),
    rows: LazyListScope.() -> Unit,
) {
    val scrolledPast by remember(column) { derivedStateOf { column.firstVisibleItemIndex > 0 } }
    BackLogScaffold(
        title = {
            AnimatedVisibility(header != null && scrolledPast, enter = fadeIn(), exit = fadeOut()) {
                Text(header?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        onBack = onBack,
        actions = { menu() },
        button = button,
    ) { padding ->
        val direction = LocalLayoutDirection.current
        LazyColumn(
            state = column,
            contentPadding = PaddingValues(
                start = padding.calculateStartPadding(direction) + 12.dp,
                end = padding.calculateEndPadding(direction) + 12.dp,
                top = padding.calculateTopPadding() + 4.dp,
                bottom = padding.calculateBottomPadding() + MEDIUM_BUTTON_SPACE,
            ),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (header == null) return@LazyColumn
            item("title", contentType = "title") { TitleBlockView(header, Modifier.padding(bottom = 16.dp)) }
            rows()
        }
    }
}

/** The 52 dp badge, then the name and its counts. 8 dp in from the rows, as the handoff has it. */
@Composable
internal fun TitleBlockView(header: TitleBlock, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 8.dp),
    ) {
        header.badge(52.dp)
        Column(Modifier.weight(1f)) {
            Text(
                header.title,
                style = MaterialTheme.typography.headlineLargeEmphasized,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            // Each number rolls as tasks are done and added (5.4).
            RollingText(
                header.counts,
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "5 open · 1 done", or "5 open" where nothing done is shown. */
internal fun countsLine(open: Int, done: Int? = null): String =
    if (done == null) "$open open" else "$open open · $done done"

/**
 * Above a group of rows: 14 sp semibold, in `primary` unless it warns (D41). The first under the title block needs no [top] space.
 * [count], such as "3 open", follows in `onSurfaceVariant` and rolls as it changes (D53); [trailing], such as Today's
 * Hide and Show, sits at the end. The name and the count are read together, as a heading.
 */
@Composable
internal fun GroupHeader(
    title: String,
    color: Color,
    modifier: Modifier = Modifier,
    top: Dp = 20.dp,
    bottom: Dp = 8.dp,
    count: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    if (count == null && trailing == null) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = color,
            modifier = modifier.padding(start = 16.dp, top = top, bottom = bottom).semantics { heading() },
        )
        return
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = if (trailing == null) 16.dp else 6.dp, top = top, bottom = bottom),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            // All the room the trailing button leaves: the count never gives way to empty space.
            modifier = Modifier.weight(1f).semantics(mergeDescendants = true) { heading() },
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = color, maxLines = 1)
            if (count != null) {
                RollingText(
                    count,
                    style = MaterialTheme.typography.titleSmall.tabular(),
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        trailing?.invoke()
    }
}

/**
 * The label rows' spacing (D53), Today's and the calendar's agenda's: 22 dp above, 10 below; the first, under a
 * title block or heading that has its own space, 6 above.
 */
internal val LABEL_TOP = 22.dp
internal val LABEL_FIRST_TOP = 6.dp
internal val LABEL_BOTTOM = 10.dp

/** "1 task", "5 tasks": [noun] counted, in the singular for one. */
internal fun counted(n: Int, noun: String): String = if (n == 1) "1 $noun" else "$n ${noun}s"

/**
 * Today's line under its title (D53): "Thu 17 Dec · 5 tasks · 2 events". [tasks] are the open tasks shown, and
 * [events] the Schedule's, left out when it's hidden (0). The one place an event is counted.
 */
internal fun todayLine(date: String, tasks: Int, events: Int): String =
    listOfNotNull(date, counted(tasks, "task"), counted(events, "event").takeIf { events > 0 }).joinToString(" · ")

/** Where the rows would be. [action] goes under the text, such as a filter's Clear filter. */
@Composable
internal fun NoTasks(
    @DrawableRes icon: Int,
    tint: Color,
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
    ) {
        SymbolIcon(icon, label = null, Modifier.size(48.dp), tint = tint)
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (detail != null) {
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        action?.invoke()
    }
}

@Preview(name = "Title blocks", widthDp = 390)
@Composable
internal fun TitleBlocksPreview() = PreviewTones {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(vertical = 12.dp, horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        TitleBlockView(TitleBlock("Inbox", countsLine(5, 1)) { ListIconBadge(ListColor.SKY, ListIcon.TRAY, size = it) })
        TitleBlockView(TitleBlock("Today", todayLine("Thu 17 Dec", 5, 2)) { IconBadge(R.drawable.ic_sunny, colors.primary, colors.primaryContainer, BackLogShapes.iconContainer(it), size = it) })
        TitleBlockView(TitleBlock("Planned", countsLine(12)) { IconBadge(R.drawable.ic_calendar_clock, colors.tertiary, colors.tertiaryContainer, BackLogShapes.iconContainer(it), size = it) })
        TitleBlockView(TitleBlock("home", "${countsLine(2)} · across all lists") { ContextIconBadge(size = it) })
        TitleBlockView(TitleBlock("Things to sort out before the move in March", countsLine(140, 2_031)) { ListIconBadge(ListColor.AMBER, ListIcon.HOUSE, size = it) })
    }
}
