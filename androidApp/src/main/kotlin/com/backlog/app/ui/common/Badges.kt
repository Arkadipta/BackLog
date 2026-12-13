package com.backlog.app.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.backlog.app.R
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.ListIcon
import com.backlog.app.ui.theme.contextPalette
import com.backlog.app.ui.theme.palette
import com.backlog.app.ui.theme.tabular
import com.backlog.model.ListColor

/** An icon in its accent on a tonal container. Decoration: the row beside it says what it is. */
@Composable
fun IconBadge(
    @DrawableRes icon: Int,
    accent: Color,
    container: Color,
    shape: Shape,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    Box(contentAlignment = Alignment.Center, modifier = modifier.size(size).background(container, shape)) {
        SymbolIcon(icon, label = null, Modifier.size(size * 0.55f), accent)
    }
}

/** A list's icon in its colour (D41): a rounded square, 40 dp in rows and 52 dp beside a list's title. */
@Composable
fun ListIconBadge(color: ListColor, icon: ListIcon, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val palette = color.palette
    IconBadge(icon.drawable, palette.accent, palette.container, BackLogShapes.iconContainer(size), modifier, size)
}

/** A context's badge: the purple pair in a circle (D41). */
@Composable
fun ContextIconBadge(modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val palette = contextPalette
    IconBadge(R.drawable.ic_alternate_email, palette.accent, palette.container, BackLogShapes.RoundContainer, modifier, size)
}

/** A count in a 28 dp pill, beside a list or a context. Tabular, so it doesn't jitter as it changes. */
@Composable
fun CountBadge(
    count: Int,
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    content: Color = MaterialTheme.colorScheme.onSurface,
    height: Dp = 28.dp,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = height, minHeight = height)
            .background(container, BackLogShapes.Pill)
            .padding(horizontal = 8.dp),
    ) {
        Text(
            "$count",
            style = MaterialTheme.typography.labelLarge.tabular(),
            fontWeight = FontWeight.SemiBold,
            fontSize = if (height < 28.dp) 12.sp else 14.sp,
            color = content,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Preview(name = "Badges", widthDp = 390)
@Composable
internal fun BadgesPreview() = PreviewTones {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val icons = listOf(ListIcon.TRAY, ListIcon.HOUSE, ListIcon.BRIEFCASE, ListIcon.RUN, ListIcon.TOOLS, ListIcon.GIFT, ListIcon.BOOK, ListIcon.LEAF)
            ListColor.entries.zip(icons).forEach { (color, icon) -> ListIconBadge(color, icon) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ListIconBadge(ListColor.SKY, ListIcon.TRAY, size = 52.dp)
            ContextIconBadge()
            CountBadge(5)
            CountBadge(15)
            CountBadge(300)
        }
    }
}
