package com.backlog.app.ui.tasks

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.backlog.app.R
import com.backlog.app.ui.common.PreviewTones
import com.backlog.app.ui.common.RollingText
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.contextPalette
import com.backlog.app.ui.theme.tabular
import com.backlog.model.ListColor
import com.backlog.model.StatusCategory
import com.backlog.model.TaskStatus

/** How much a [MetaChip] stands out. */
enum class ChipEmphasis {
    /** On `surfaceContainerHigh`: most chips. */
    PLAIN,

    /** Due today: `primaryContainer`. */
    TODAY,

    /** Due before today: `errorContainer`. */
    OVERDUE,

    /** A context: the purple pair, as a pill (D41). */
    CONTEXT,
}

/**
 * One of a task row's details: its due date, reminder time, sub-task
 * progress, list, a context, the notes mark or the field count (D47). Empty
 * [text] draws the icon alone. Tabular figures, so a count or a time doesn't
 * jitter as it changes. [iconTint] colours the icon alone, such as a list's.
 * [trailingIcons] are marks after the text, such as repeat, and [trailing]
 * anything else there, drawn in the chip's content colour. [leading] goes
 * before the text where an icon would, such as an event's calendar dot.
 * [container] and [content], when given, replace the emphasis's colours,
 * as an event's time tag does with its calendar's pair (D53).
 */
@Composable
fun MetaChip(
    text: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    emphasis: ChipEmphasis = ChipEmphasis.PLAIN,
    trailingIcons: List<Int> = emptyList(),
    iconTint: Color? = null,
    maxWidth: Dp = 160.dp,
    rolls: Boolean = false,
    container: Color = Color.Unspecified,
    content: Color = Color.Unspecified,
    leading: (@Composable (tint: Color) -> Unit)? = null,
    trailing: (@Composable (tint: Color) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val (emphasisContainer, emphasisContent) = when (emphasis) {
        ChipEmphasis.PLAIN -> colors.surfaceContainerHigh to colors.onSurfaceVariant
        ChipEmphasis.TODAY -> colors.primaryContainer to colors.onPrimaryContainer
        ChipEmphasis.OVERDUE -> colors.errorContainer to colors.onErrorContainer
        ChipEmphasis.CONTEXT -> contextPalette.let { it.container to it.onContainer }
    }
    val container = container.takeOrElse { emphasisContainer }
    val content = content.takeOrElse { emphasisContent }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .heightIn(min = 26.dp)
            .background(container, if (emphasis == ChipEmphasis.CONTEXT) BackLogShapes.Pill else BackLogShapes.MetaChip)
            .padding(horizontal = if (emphasis == ChipEmphasis.CONTEXT) 9.dp else 8.dp, vertical = 2.dp),
    ) {
        leading?.invoke(content)
        if (icon != null) SymbolIcon(icon, label = null, Modifier.size(14.dp), iconTint ?: content)
        val weight = if (emphasis == ChipEmphasis.PLAIN) FontWeight.Normal else FontWeight.SemiBold
        if (rolls) {
            // A count, such as sub-task progress: its numbers roll as they change (5.4).
            RollingText(text, style = MaterialTheme.typography.labelMedium.tabular(), color = content, fontWeight = weight)
        } else if (text.isNotEmpty()) {
            Text(
                text,
                style = MaterialTheme.typography.labelMedium.tabular(),
                fontWeight = weight,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = maxWidth),
            )
        }
        for (mark in trailingIcons) SymbolIcon(mark, label = null, Modifier.size(14.dp), content)
        trailing?.invoke(content)
    }
}

/**
 * A status other than TODO and DONE, on the right of a task's row (D41): 12 sp
 * capitals in a pill, coloured by category. A closed task's is muted.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StatusPill(status: TaskStatus, closed: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when {
        closed || status.category.isClosed -> colors.surfaceContainerHighest to colors.onSurfaceVariant
        status.category == StatusCategory.ACTIVE -> colors.primary to colors.onPrimary
        status.category == StatusCategory.STALLED -> colors.tertiary to colors.onTertiary
        else -> colors.secondaryContainer to colors.onSecondaryContainer
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.heightIn(min = 26.dp).background(container, BackLogShapes.Pill).padding(horizontal = 10.dp, vertical = 3.dp),
    ) {
        Text(
            status.name.uppercase(),
            style = MaterialTheme.typography.labelSmallEmphasized,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 112.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Preview(name = "Meta chips and status pills", widthDp = 390)
@Composable
internal fun MetaChipPreview() = PreviewTones {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MetaChip("Today", icon = R.drawable.ic_sunny, emphasis = ChipEmphasis.TODAY)
            MetaChip("Tomorrow", icon = R.drawable.ic_calendar_month, trailingIcons = listOf(R.drawable.ic_notifications, R.drawable.ic_repeat))
            MetaChip("Yesterday", icon = R.drawable.ic_calendar_month, emphasis = ChipEmphasis.OVERDUE)
            MetaChip("3:00 pm", icon = R.drawable.ic_notifications)
            MetaChip("0/1", icon = R.drawable.ic_checklist)
            MetaChip("Inbox", icon = R.drawable.ic_inbox, iconTint = ListColor.SKY.color)
            MetaChip("@home", emphasis = ChipEmphasis.CONTEXT)
            MetaChip("", icon = R.drawable.ic_notes)
            MetaChip("2", icon = R.drawable.ic_sell)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((name, category) in listOf(
                "PLANNING" to StatusCategory.OPEN,
                "ONGOING" to StatusCategory.ACTIVE,
                "WAITING" to StatusCategory.STALLED,
                "Shipped" to StatusCategory.DONE,
            )) {
                StatusPill(TaskStatus(name, name, category, "a"), closed = category.isClosed)
            }
        }
    }
}
