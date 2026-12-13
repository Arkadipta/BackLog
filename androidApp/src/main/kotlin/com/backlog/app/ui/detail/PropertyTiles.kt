package com.backlog.app.ui.detail

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.backlog.app.R
import com.backlog.app.ui.common.IconBadge
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.quickadd.title
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.tabular
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.TaskItem
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** A property tile's colours: a scheme role pair, so they follow the wallpaper (D41). */
internal enum class TileTone {
    UNSET, DUE, OVERDUE, REMINDER, SET;

    fun container(colors: ColorScheme): Color = when (this) {
        UNSET -> colors.surfaceContainer
        DUE -> colors.primaryContainer
        OVERDUE -> colors.errorContainer
        REMINDER -> colors.tertiaryContainer
        SET -> colors.secondaryContainer
    }

    fun content(colors: ColorScheme): Color = when (this) {
        UNSET -> colors.onSurfaceVariant
        DUE -> colors.onPrimaryContainer
        OVERDUE -> colors.onErrorContainer
        REMINDER -> colors.onTertiaryContainer
        SET -> colors.onSecondaryContainer
    }

    /** The icon badge's fill and its icon. */
    fun badge(colors: ColorScheme): Pair<Color, Color> = when (this) {
        UNSET -> colors.surfaceContainerHigh to colors.onSurfaceVariant
        DUE -> colors.primary to colors.onPrimary
        OVERDUE -> colors.error to colors.onError
        REMINDER -> colors.tertiary to colors.onTertiary
        SET -> colors.secondary to colors.onSecondary
    }
}

/**
 * Task details' Due, Reminder, Priority and Repeat (D41), two by two. A tap
 * opens the field's picker, and a set field's × clears it. [warning] is what
 * the reminder tile has no room for.
 */
@Composable
internal fun PropertyTiles(
    task: TaskItem,
    today: LocalDate,
    nowMillis: Long,
    formats: DateFormats,
    edits: TaskDetailEdits,
    warning: String?,
    modifier: Modifier = Modifier,
) {
    val zone = TimeZone.currentSystemDefault()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TileRow {
            val date = task.dueDate
            PropertyTile(
                icon = R.drawable.ic_calendar_month,
                value = date?.let { formats.due(it, null, today) } ?: "None",
                label = if (date == null) "Due" else "Due · ${task.dueTime?.let(formats::time) ?: "All day"}",
                tone = when {
                    date == null -> TileTone.UNSET
                    date < today && !task.isCompleted -> TileTone.OVERDUE
                    else -> TileTone.DUE
                },
                badgeShape = BackLogShapes.iconContainer(40.dp),
                name = "due date",
                onClear = if (date == null) null else ({ edits.setDue(null, null) }),
                modifier = Modifier.weight(1f),
            ) { edits.prompt = DetailPrompt.PickDueDate }
            val reminder = task.reminder
            val words = reminder?.let { reminderWords(it, nowMillis, zone, formats) }
            PropertyTile(
                icon = R.drawable.ic_notifications,
                value = words?.value ?: "None",
                label = words?.detail ?: "Reminder",
                tone = if (reminder == null) TileTone.UNSET else TileTone.REMINDER,
                badgeShape = BackLogShapes.RoundContainer,
                name = "reminder",
                onClear = if (reminder == null) null else ({ edits.pickReminder(ReminderChoice.None) }),
                modifier = Modifier.weight(1f),
            ) { edits.prompt = DetailPrompt.PickReminder }
        }
        TileRow {
            val priority = task.priority
            PropertyTile(
                icon = R.drawable.ic_flag,
                value = priority.title,
                label = "Priority",
                tone = if (priority == Priority.NONE) TileTone.UNSET else TileTone.SET,
                name = "priority",
                onClear = if (priority == Priority.NONE) null else ({ edits.setPriority(Priority.NONE) }),
                modifier = Modifier.weight(1f),
            ) { edits.prompt = DetailPrompt.PickPriority }
            val rule = remember(task.rrule) { task.repeatRule }
            PropertyTile(
                icon = R.drawable.ic_repeat,
                value = rule?.describe() ?: "Never",
                label = if (rule != null && task.repeatFrom == RepeatFrom.COMPLETION) "Repeat · from when done" else "Repeat",
                tone = if (rule == null) TileTone.UNSET else TileTone.SET,
                name = "repeat",
                onClear = if (rule == null) null else ({ edits.setRepeat(task, null, RepeatFrom.DUE, today) }),
                modifier = Modifier.weight(1f),
            ) { edits.prompt = DetailPrompt.PickRepeat }
        }
        if (warning != null) {
            Text(
                warning,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

/** Two tiles of one height: the taller one's, when large text makes one grow. */
@Composable
private fun TileRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

/**
 * One property: its icon in a badge at the top, the value (20 sp) over its
 * label at the bottom, and a clear (×) at the top right once it's set. At
 * least 120 dp tall; it grows with large text rather than clip. TalkBack
 * reads the value and label, then "change [name]", since a set reminder's
 * label doesn't name it.
 */
@Composable
internal fun PropertyTile(
    @DrawableRes icon: Int,
    value: String,
    label: String,
    tone: TileTone,
    name: String,
    onClear: (() -> Unit)?,
    modifier: Modifier = Modifier,
    badgeShape: Shape = RoundedCornerShape(12.dp),
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val content = tone.content(colors)
    val (badge, badgeIcon) = tone.badge(colors)
    val unset = tone == TileTone.UNSET
    CompositionLocalProvider(LocalContentColor provides content) {
        Column(
            modifier
                .fillMaxHeight()
                .heightIn(min = 120.dp)
                .clip(BackLogShapes.Tile)
                .background(tone.container(colors))
                .clickable(onClickLabel = "Change $name", role = Role.Button, onClick = onClick)
                .padding(start = 16.dp, top = 14.dp, end = 10.dp, bottom = 16.dp),
        ) {
            Box(Modifier.fillMaxWidth()) {
                IconBadge(icon, badgeIcon, badge, if (unset) RoundedCornerShape(12.dp) else badgeShape)
                if (onClear != null) {
                    IconButton(onClick = onClear, modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp)) {
                        SymbolIcon(R.drawable.ic_close, "Clear $name", Modifier.size(20.dp))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Spacer(Modifier.weight(1f))
            Text(
                value,
                style = MaterialTheme.typography.titleLarge.tabular(),
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = if (unset) FontWeight.Medium else FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 6.dp),
            )
            Text(
                label,
                style = MaterialTheme.typography.labelMedium.tabular(),
                fontWeight = FontWeight.Normal,
                color = if (unset) colors.outline else content.copy(alpha = 0.8f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 6.dp),
            )
        }
    }
}
