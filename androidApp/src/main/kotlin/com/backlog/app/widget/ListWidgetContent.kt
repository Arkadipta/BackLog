package com.backlog.app.widget

import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.Visibility
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.CheckBox
import androidx.glance.appwidget.CheckboxDefaults
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.visibility
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.backlog.app.R
import com.backlog.app.capture.QuickAddActivity
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.theme.ListIcon
import com.backlog.app.ui.theme.listIcon
import com.backlog.model.ListColor
import com.backlog.model.StatusCategory
import kotlinx.coroutines.flow.flowOf
import java.util.UUID

/**
 * The list widget's three layouts (D50), chosen by the size the launcher
 * gives it. Glance draws one per size in [sizes] and the launcher shows the
 * biggest that fits, so the layout follows from [LocalSize].
 */
enum class ListWidgetLayout {
    /** 2×2, or any narrow widget: a small header, plain rows, then "+N more". */
    COMPACT,

    /** 4×2: the header and the first two grouped rows, not scrolling. */
    MEDIUM,

    /** 4×3 and up: the header and every row, scrolling. */
    LARGE;

    companion object {
        /** A widget at least this wide takes the medium or large layout; a narrower one, the compact. */
        val WIDE = 240.dp

        /** A wide widget at least this tall takes the large layout. */
        val TALL = 280.dp

        /** The compact layout shows at most this many rows, as a Glance column holds at most ten. */
        const val MAX_COMPACT_ROWS = 10

        // The compact layout: 14 dp padding, the 32 dp header and a 6 dp gap; the rows; then 4 dp, the
        // 16 dp footer and 12 dp padding.
        private val COMPACT_ROW = 26.dp
        private val COMPACT_CHROME = 84.dp

        /** How many of the compact layout's rows fit in [height], with room for the "+N more". */
        fun compactRows(height: Dp): Int =
            ((height - COMPACT_CHROME) / COMPACT_ROW).toInt().coerceIn(1, MAX_COMPACT_ROWS)

        /**
         * Every size the widget is drawn for. Of those that fit, Android shows
         * the one nearest the widget's size (squared distance), so the wide
         * layouts get sizes at several heights, to always be nearer for a wide
         * widget than a compact size is. A narrow, tall widget takes the compact
         * layout with as many rows as fit (D50), so that gets a size per row
         * count. Android takes at most 16.
         */
        val sizes: Set<DpSize> = buildSet {
            for (rows in listOf(1, 2, 3, 4, 5, 6, 7, 8, MAX_COMPACT_ROWS)) add(DpSize(110.dp, COMPACT_CHROME + COMPACT_ROW * rows))
            add(DpSize(WIDE, 110.dp))
            add(DpSize(WIDE, 200.dp))
            add(DpSize(WIDE, TALL))
            add(DpSize(WIDE, 420.dp))
        }

        /** The picker's preview, at the handoff's three sizes. */
        val previewSizes: Set<DpSize> = setOf(DpSize(171.dp, 171.dp), DpSize(358.dp, 201.dp), DpSize(358.dp, 378.dp))

        fun of(size: DpSize): ListWidgetLayout = when {
            size.width < WIDE -> COMPACT
            size.height < TALL -> MEDIUM
            else -> LARGE
        }
    }
}

@Composable
internal fun FollowingWidget(graph: AppGraph, target: WidgetTarget, first: WidgetData?, formats: DateFormats, appWidgetId: Int) {
    val ticked = graph.widgets?.ticked ?: flowOf(emptySet())
    val flow = remember(target) { graph.data.widgetData(target, ticked) }
    val data by flow.collectAsState(first?.takeIf { it.target == target })
    val shown = data ?: return Frame(ListWidgetLayout.of(LocalSize.current)) {}
    ListWidgetContent(WidgetView.of(shown, formats), appWidgetId)
}

/** The widget for [view], in the layout its size calls for. */
@Composable
fun ListWidgetContent(view: WidgetView, appWidgetId: Int, layout: ListWidgetLayout = ListWidgetLayout.of(LocalSize.current)) {
    Frame(layout) {
        if (layout == ListWidgetLayout.COMPACT) Compact(view, appWidgetId, ListWidgetLayout.compactRows(LocalSize.current.height)) else Wide(view, appWidgetId, layout)
    }
}

/** The widget's own background, clipped to the launcher's corner radius. */
@Composable
private fun Frame(layout: ListWidgetLayout, content: @Composable ColumnScope.() -> Unit) {
    Column(
        // The medium layout doesn't scroll, so a taller widget than the handoff's centres it.
        verticalAlignment = if (layout == ListWidgetLayout.MEDIUM) Alignment.CenterVertically else Alignment.Top,
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .cornerRadius(android.R.dimen.system_app_widget_background_radius)
            .background(WidgetTheme.colors.background)
            .then(
                if (layout == ListWidgetLayout.COMPACT) {
                    // 9 dp at the start: the glyphs' touch areas reach 5 dp past their edge, and the rest is indented to match.
                    GlanceModifier.padding(start = 9.dp, end = 14.dp, top = 14.dp, bottom = 12.dp)
                } else {
                    GlanceModifier.padding(12.dp)
                },
            ),
    ) { content() }
}

/** A widget not set up yet, or one that can't reach the database. */
@Composable
internal fun WidgetNotice(text: String, intent: Intent) {
    Frame(ListWidgetLayout.MEDIUM) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity(intent)),
        ) {
            Text(text, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp))
        }
    }
}

// The medium and large layouts.

@Composable
private fun Wide(view: WidgetView, appWidgetId: Int, layout: ListWidgetLayout) {
    val context = LocalContext.current
    Header(view, compact = false)
    Spacer(GlanceModifier.height(10.dp))
    when {
        view.missing -> MessageRow(
            "This list was deleted. Tap to choose another.",
            ListWidgetConfigureActivity.intent(context, appWidgetId),
        )
        view.rows.isEmpty() -> MessageRow(WidgetView.ALL_CLEAR, WidgetIntents.openTarget(context, view.target))
        layout == ListWidgetLayout.MEDIUM -> Column(modifier = GlanceModifier.fillMaxWidth()) {
            val shown = view.rows.take(2)
            shown.forEachIndexed { index, row ->
                if (index > 0) Spacer(GlanceModifier.height(ROW_GAP))
                GroupedRow(row, RowShape.of(index, shown.size))
            }
        }
        else -> LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
            items(view.rows, itemId = { it.itemId }) { row ->
                val index = view.rows.indexOf(row)
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    if (index > 0) Spacer(GlanceModifier.height(ROW_GAP))
                    GroupedRow(row, RowShape.of(index, view.rows.size))
                }
            }
            if (view.more > 0) {
                item(itemId = MORE_ID) {
                    Text(
                        "+${view.more} more",
                        style = TextStyle(color = GlanceTheme.colors.outline, fontSize = 13.sp),
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, top = 10.dp, bottom = 4.dp)
                            .clickable(actionStartActivity(WidgetIntents.openTarget(context, view.target))),
                    )
                }
            }
        }
    }
}

private val ROW_GAP = 3.dp

/** Where a row sits in its group, which sets its corners (D50). */
private enum class RowShape(@param:DrawableRes val drawable: Int) {
    TOP(R.drawable.widget_row_top),
    MIDDLE(R.drawable.widget_row_middle),
    BOTTOM(R.drawable.widget_row_bottom),
    SINGLE(R.drawable.widget_row_single);

    companion object {
        fun of(index: Int, count: Int) = when {
            count == 1 -> SINGLE
            index == 0 -> TOP
            index == count - 1 -> BOTTOM
            else -> MIDDLE
        }
    }
}

/** A row of the group: the glyph ticks the task, and the rest of the row opens it. */
@Composable
private fun GroupedRow(row: WidgetRow, shape: RowShape) {
    val context = LocalContext.current
    val colors = GlanceTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(shape.drawable, WidgetTheme.colors.row)
            .padding(start = 4.dp, end = 14.dp, top = 5.dp, bottom = 5.dp)
            .clickable(actionStartActivity(WidgetIntents.openTask(context, row.id))),
    ) {
        StatusGlyph(row, glyph = 22.dp, target = 44.dp)
        Text(
            row.title,
            maxLines = 2,
            style = TextStyle(
                color = if (row.ticked) colors.onSurfaceVariant else colors.onSurface,
                fontSize = 15.sp,
                textDecoration = if (row.ticked) TextDecoration.LineThrough else TextDecoration.None,
            ),
            modifier = GlanceModifier.defaultWeight().padding(start = 4.dp, end = 8.dp),
        )
        row.tag?.let { Tag(it) }
    }
}

/** A message in place of the rows, in one row of the group: "All clear", or a deleted list. */
@Composable
private fun MessageRow(text: String, intent: Intent) {
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = GlanceModifier
            .fillMaxWidth()
            .height(54.dp)
            .background(RowShape.SINGLE.drawable, WidgetTheme.colors.row)
            .padding(horizontal = 18.dp)
            .clickable(actionStartActivity(intent)),
    ) {
        Text(text, maxLines = 2, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 15.sp))
    }
}

/** The row's one tag (D50). */
@Composable
private fun Tag(tag: WidgetTag) {
    val colors = GlanceTheme.colors
    val extra = WidgetTheme.colors
    val (container, content) = when (tag.kind) {
        TagKind.OVERDUE -> WidgetSurface.Fixed(extra.overdueTag) to extra.onOverdueTag
        TagKind.TODAY -> WidgetSurface.Fixed(colors.primaryContainer) to colors.onPrimaryContainer
        TagKind.DATE, TagKind.PROGRESS -> extra.tag to colors.onSurfaceVariant
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = GlanceModifier.height(22.dp).cornerRadius(7.dp).background(container).padding(horizontal = 7.dp),
    ) {
        if (tag.kind == TagKind.PROGRESS) {
            Image(
                ImageProvider(R.drawable.ic_checklist),
                contentDescription = "Sub-tasks done",
                colorFilter = ColorFilter.tint(content),
                modifier = GlanceModifier.size(13.dp),
            )
            Spacer(GlanceModifier.width(4.dp))
        }
        Text(
            tag.text,
            maxLines = 1,
            style = TextStyle(
                color = content,
                fontSize = 12.sp,
                fontWeight = if (tag.kind == TagKind.OVERDUE || tag.kind == TagKind.TODAY) FontWeight.Medium else FontWeight.Normal,
            ),
        )
    }
}

// The compact layout.

@Composable
private fun ColumnScope.Compact(view: WidgetView, appWidgetId: Int, fits: Int) {
    val context = LocalContext.current
    Header(view, compact = true)
    Spacer(GlanceModifier.height(6.dp))
    when {
        view.missing -> CompactLine(
            "This list was deleted. Tap to choose another.",
            ListWidgetConfigureActivity.intent(context, appWidgetId),
        )
        view.rows.isEmpty() -> CompactLine(WidgetView.ALL_CLEAR, WidgetIntents.openTarget(context, view.target))
        else -> {
            // The footer's room takes a row only when it's needed.
            val shown = (if (view.total <= fits + 1) view.rows.take(fits + 1) else view.rows.take(fits))
                .take(ListWidgetLayout.MAX_COMPACT_ROWS)
            // Every compact size draws the same slots and footer, hiding what it doesn't fill. Android 12
            // switches between a widget's sizes by applying the new size's views onto the old ones,
            // and adds no rows on the way: a widget made taller would keep its old rows (5.23's Notes).
            Column(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                repeat(ListWidgetLayout.MAX_COMPACT_ROWS) { CompactRow(shown.getOrNull(it)) }
            }
            val more = view.total - shown.size
            Text(
                "+$more more",
                maxLines = 1,
                style = TextStyle(color = GlanceTheme.colors.outline, fontSize = 12.sp),
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .padding(start = COMPACT_INDENT, top = 4.dp)
                    .visibility(if (more > 0) Visibility.Visible else Visibility.Gone)
                    .clickable(actionStartActivity(WidgetIntents.openTarget(context, view.target))),
            )
        }
    }
}

/**
 * A plain row: the 16 dp glyph in a larger touch area, which ticks the task
 * (D50), and the title, which opens it. With no [task], an empty slot, hidden.
 */
@Composable
private fun CompactRow(task: WidgetRow?) {
    val context = LocalContext.current
    val colors = GlanceTheme.colors
    val row = task ?: EMPTY_SLOT
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = GlanceModifier
            .fillMaxWidth()
            .height(26.dp)
            .visibility(if (task == null) Visibility.Gone else Visibility.Visible)
            .clickable(actionStartActivity(WidgetIntents.openTask(context, row.id))),
    ) {
        StatusGlyph(row, glyph = 16.dp, target = 26.dp)
        Text(
            row.title,
            maxLines = 1,
            style = TextStyle(
                color = if (row.ticked) colors.onSurfaceVariant else colors.onSurface,
                fontSize = 13.sp,
                textDecoration = if (row.ticked) TextDecoration.LineThrough else TextDecoration.None,
            ),
            modifier = GlanceModifier.defaultWeight().padding(start = 3.dp),
        )
    }
}

@Composable
private fun ColumnScope.CompactLine(text: String, intent: Intent) {
    Text(
        text,
        maxLines = 3,
        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
        modifier = GlanceModifier.fillMaxWidth().defaultWeight().padding(start = COMPACT_INDENT).clickable(actionStartActivity(intent)),
    )
}

/** What a hidden slot holds, so it has a row's views. */
private val EMPTY_SLOT = WidgetRow(id = "", title = "", tag = null, category = StatusCategory.OPEN, ticked = false, color = ListColor.SKY)

/** Lines the compact layout's header and text up with its glyphs, inside their touch areas. */
private val COMPACT_INDENT = 5.dp

// Shared by the layouts.

/**
 * The badge and name, which open the target in the app, "N open · M
 * overdue", and `+`, which opens quick-add with the target's preset (D50).
 * The compact header gives the count alone.
 */
@Composable
private fun Header(view: WidgetView, compact: Boolean) {
    val context = LocalContext.current
    val colors = GlanceTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = GlanceModifier.fillMaxWidth().padding(start = if (compact) COMPACT_INDENT else 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = GlanceModifier
                .defaultWeight()
                .semantics { contentDescription = "${view.title}, ${view.count} open. Opens in BackLog" }
                .clickable(actionStartActivity(WidgetIntents.openTarget(context, view.target))),
        ) {
            Badge(view, if (compact) 28.dp else 40.dp)
            Spacer(GlanceModifier.width(if (compact) 8.dp else 10.dp))
            if (compact) {
                Text(
                    view.title,
                    maxLines = 1,
                    style = TextStyle(color = colors.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold),
                    modifier = GlanceModifier.defaultWeight(),
                )
                if (!view.missing && view.count > 0) {
                    Text(
                        view.count.toString(),
                        style = TextStyle(color = colors.onSurfaceVariant, fontSize = 13.sp),
                        modifier = GlanceModifier.padding(horizontal = 6.dp),
                    )
                }
            } else {
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        view.title,
                        maxLines = 1,
                        style = TextStyle(color = colors.onSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold),
                    )
                    // Left out at 0, where the "All clear" row says it.
                    if (!view.missing && view.count > 0) {
                        Row {
                            Text("${view.count} open", maxLines = 1, style = TextStyle(color = colors.onSurfaceVariant, fontSize = 12.sp))
                            if (view.overdue > 0) {
                                Text(" · ", maxLines = 1, style = TextStyle(color = colors.onSurfaceVariant, fontSize = 12.sp))
                                Text("${view.overdue} overdue", maxLines = 1, style = TextStyle(color = colors.error, fontSize = 12.sp))
                            }
                        }
                    }
                }
            }
        }
        if (!view.missing) AddButton(view, compact)
    }
}

/**
 * The list's icon in its accent on its container, as the app's badges; Today's
 * sun and Planned's calendar in the scheme's colours, as Home's tiles (D41).
 */
@Composable
private fun Badge(view: WidgetView, size: Dp) {
    val colors = GlanceTheme.colors
    val (icon, tint, container) = when {
        view.target == WidgetTarget.Today -> Triple(R.drawable.ic_sunny, colors.onPrimaryContainer, colors.primaryContainer)
        view.target == WidgetTarget.Planned -> Triple(R.drawable.ic_calendar_clock, colors.onTertiaryContainer, colors.tertiaryContainer)
        else -> {
            val color = view.color ?: com.backlog.model.ListColor.SLATE
            Triple(view.list?.listIcon?.drawable ?: ListIcon.BULLETS.drawable, color.widgetAccent, color.widgetContainer)
        }
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = GlanceModifier.size(size).cornerRadius(size * 0.35f).background(container),
    ) {
        Image(
            ImageProvider(icon),
            contentDescription = null,
            colorFilter = ColorFilter.tint(tint),
            modifier = GlanceModifier.size(size * 0.55f),
        )
    }
}

@Composable
private fun AddButton(view: WidgetView, compact: Boolean) {
    val context = LocalContext.current
    val intent = when (val target = view.target) {
        WidgetTarget.Today -> QuickAddActivity.intent(context, dueToday = true)
        // As Planned's own button: no preset.
        WidgetTarget.Planned -> QuickAddActivity.intent(context)
        is WidgetTarget.OneList -> QuickAddActivity.intent(context, listId = target.listId)
    }
    val size = if (compact) 32.dp else 52.dp
    Box(
        contentAlignment = Alignment.Center,
        modifier = GlanceModifier
            .size(size)
            .cornerRadius(if (compact) 11.dp else 18.dp)
            .background(GlanceTheme.colors.primary)
            .semantics { contentDescription = if (view.target == WidgetTarget.Planned) "New task" else "New task in ${view.title}" }
            .clickable(actionStartActivity(intent)),
    ) {
        Image(
            ImageProvider(R.drawable.ic_add),
            contentDescription = null,
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimary),
            modifier = GlanceModifier.size(if (compact) 18.dp else 26.dp),
        )
    }
}

/**
 * The task's status glyph (D50), in its list's accent: StatusCheckbox's five
 * categories as drawables, a closed one's mark cut out of its disc so what's
 * behind shows through. On top lies a checkbox with no colour, so a tap ticks
 * the task through [TickAction] (D40) and TalkBack reads a checkbox, not an
 * image. Glance can't set a state description, so it says "checked" and
 * "not checked", not the app's "Done" and "Not done".
 */
@Composable
private fun StatusGlyph(row: WidgetRow, glyph: Dp, target: Dp) {
    val accent = row.color.widgetAccent
    Box(contentAlignment = Alignment.Center, modifier = GlanceModifier.size(target)) {
        val glyphImage = when (row.category) {
            StatusCategory.OPEN -> R.drawable.widget_status_open
            StatusCategory.ACTIVE -> R.drawable.widget_status_active
            StatusCategory.STALLED -> R.drawable.widget_status_stalled
            StatusCategory.DONE -> R.drawable.widget_status_done
            StatusCategory.CANCELLED -> R.drawable.widget_status_cancelled
        }
        Image(ImageProvider(glyphImage), contentDescription = null, colorFilter = ColorFilter.tint(accent), modifier = GlanceModifier.size(glyph))
        // Glance puts a checkbox's content description on a wrapper TalkBack doesn't focus, so the
        // title is the checkbox's own text, drawn clear: TalkBack reads "<title>, not checked, checkbox".
        CheckBox(
            checked = row.ticked,
            onCheckedChange = actionRunCallback<TickAction>(actionParametersOf(TickAction.TASK_ID to row.id)),
            text = row.title,
            style = TextStyle(color = CLEAR, fontSize = 1.sp),
            colors = CheckboxDefaults.colors(checkedColor = CLEAR, uncheckedColor = CLEAR),
            maxLines = 1,
            modifier = GlanceModifier.size(target),
        )
    }
}

private val CLEAR = ColorProvider(Color.Transparent)

/** Stable across redraws. UUIDs give 63 random-enough bits; any other id falls back to its hash. */
private val WidgetRow.itemId: Long
    get() = try {
        UUID.fromString(id).leastSignificantBits and Long.MAX_VALUE
    } catch (_: IllegalArgumentException) {
        id.hashCode().toLong() and Long.MAX_VALUE
    }

private const val MORE_ID = 0L
