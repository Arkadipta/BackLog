package com.backlog.app.widget

import androidx.compose.runtime.Composable
import androidx.glance.preview.ExperimentalGlancePreviewApi
import androidx.glance.preview.Preview
import com.backlog.app.capture.QuickAddActivity
import com.backlog.model.ListColor
import com.backlog.model.StatusCategory
import com.backlog.model.TaskList

/**
 * Made-up widgets: for the widget picker's preview (`providePreview`) and the
 * Glance previews below. The handoff's sample tasks, with its tags.
 */
object ListWidgetSamples {
    private val inboxList = TaskList("inbox", "Inbox", ListColor.SKY, "inbox", "a", isInbox = true)

    private fun row(id: String, title: String, tag: WidgetTag? = null, category: StatusCategory = StatusCategory.OPEN, color: ListColor = ListColor.SKY) =
        WidgetRow(id, title, tag, category, ticked = false, color)

    private val rows = listOf(
        row("1", "Hello Test Task.", WidgetTag(TagKind.OVERDUE, "14 Dec"), StatusCategory.ACTIVE),
        row("2", "Sync from android"),
        row("3", "Test task", WidgetTag(TagKind.OVERDUE, "14 Dec")),
        row("4", "Help", WidgetTag(TagKind.PROGRESS, "0/1")),
        row("5", "Test old task", WidgetTag(TagKind.OVERDUE, "14 Dec · 1:00 pm")),
    )

    val inbox = WidgetView(
        WidgetTarget.OneList("inbox"), "Inbox", ListColor.SKY, inboxList, rows,
        more = 0, count = 5, overdue = 3, missing = false,
    )

    val today = WidgetView(
        WidgetTarget.Today, "Today", null, null,
        listOf(
            row("1", "Pay rent", WidgetTag(TagKind.OVERDUE, "Yesterday"), color = ListColor.MINT),
            row("2", "Call the bank", WidgetTag(TagKind.TODAY, "5:00 pm"), color = ListColor.CORAL),
            row("3", "Water the plants", WidgetTag(TagKind.PROGRESS, "1/3"), StatusCategory.STALLED, ListColor.MINT),
            row("4", "Send the invoice", category = StatusCategory.DONE).copy(ticked = true),
        ),
        more = 0, count = 3, overdue = 1, missing = false,
    )

    val planned = WidgetView(
        WidgetTarget.Planned, "Planned", null, null,
        listOf(
            row("1", "Pay rent", WidgetTag(TagKind.OVERDUE, "Yesterday"), color = ListColor.MINT),
            row("2", "Call the bank", WidgetTag(TagKind.TODAY, "Today · 5:00 pm"), color = ListColor.CORAL),
            row("3", "Book flights", WidgetTag(TagKind.DATE, "Tomorrow"), color = ListColor.VIOLET),
            row("4", "Dentist", WidgetTag(TagKind.DATE, "Fri · 9:30 am"), StatusCategory.CANCELLED, ListColor.ROSE),
        ),
        more = 0, count = 4, overdue = 1, missing = false,
    )

    val empty = inbox.copy(rows = emptyList(), count = 0, overdue = 0)

    val deleted = WidgetView(
        WidgetTarget.OneList("gone"), "Deleted list", ListColor.SLATE, null, emptyList(),
        more = 0, count = 0, overdue = 0, missing = true,
    )
}

// The three layouts at the handoff's sizes, Today, Planned, and the empty,
// deleted-list and not-set-up states. BackLog's own scheme, as the screenshots.

@Composable
private fun Sample(view: WidgetView) = WidgetTheme(wallpaperColors = false) { ListWidgetContent(view, appWidgetId = 0) }

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 358, heightDp = 378)
@Composable
private fun LargePreview() = Sample(ListWidgetSamples.inbox)

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 358, heightDp = 201)
@Composable
private fun MediumPreview() = Sample(ListWidgetSamples.inbox)

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 171, heightDp = 171)
@Composable
private fun CompactPreview() = Sample(ListWidgetSamples.inbox)

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 140, heightDp = 360)
@Composable
private fun NarrowTallPreview() = Sample(ListWidgetSamples.inbox)

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 358, heightDp = 378)
@Composable
private fun TodayPreview() = Sample(ListWidgetSamples.today)

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 358, heightDp = 378)
@Composable
private fun PlannedPreview() = Sample(ListWidgetSamples.planned)

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 358, heightDp = 201)
@Composable
private fun EmptyPreview() = Sample(ListWidgetSamples.empty)

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 171, heightDp = 171)
@Composable
private fun EmptyCompactPreview() = Sample(ListWidgetSamples.empty)

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 358, heightDp = 201)
@Composable
private fun DeletedPreview() = Sample(ListWidgetSamples.deleted)

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 358, heightDp = 201)
@Composable
private fun NotSetUpPreview() = WidgetTheme(wallpaperColors = false) {
    WidgetNotice("Tap to choose a list", QuickAddActivity.intent(androidx.glance.LocalContext.current))
}
