package com.backlog.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.ListIcon
import com.backlog.model.ListColor

/**
 * Where a row sits in a segmented group, which sets its corners: the group's
 * outer corners are round (24 dp) and the ones between rows nearly square
 * (6 dp), with a 3 dp gap between rows.
 */
@Immutable
enum class SegmentPosition(val shape: Shape) {
    SINGLE(RoundedCornerShape(BackLogShapes.GroupOuter)),
    FIRST(RoundedCornerShape(BackLogShapes.GroupOuter, BackLogShapes.GroupOuter, BackLogShapes.GroupInner, BackLogShapes.GroupInner)),
    MIDDLE(RoundedCornerShape(BackLogShapes.GroupInner)),
    LAST(RoundedCornerShape(BackLogShapes.GroupInner, BackLogShapes.GroupInner, BackLogShapes.GroupOuter, BackLogShapes.GroupOuter)),
    ;

    /** A row after the first leaves the gap above it. */
    val startsGroup: Boolean get() = this == SINGLE || this == FIRST

    val endsGroup: Boolean get() = this == SINGLE || this == LAST

    companion object {
        fun of(index: Int, count: Int): SegmentPosition = when {
            count <= 1 -> SINGLE
            index == 0 -> FIRST
            index == count - 1 -> LAST
            else -> MIDDLE
        }
    }
}

/**
 * [SegmentPosition.shape], with its corners easing to the new position as
 * rows join and leave the group around it (5.4). [outer] and [inner] are the
 * group's radii; a card's group inside a card uses smaller outer ones.
 */
@Composable
fun SegmentPosition.animatedShape(outer: Dp = BackLogShapes.GroupOuter, inner: Dp = BackLogShapes.GroupInner): Shape {
    val top = animateMotionDp(if (startsGroup) outer else inner)
    val bottom = animateMotionDp(if (endsGroup) outer else inner)
    return remember(top, bottom) { RoundedCornerShape(top, top, bottom, bottom) }
}

/** The gap above a row that doesn't start its group. Put it outside anything that draws the row. */
fun Modifier.segmentGap(position: SegmentPosition): Modifier =
    if (position.startsGroup) this else padding(top = BackLogShapes.GroupGap)

/**
 * One row of a segmented group: [content] on `surfaceContainer`, shaped by
 * its [position]. It adds the gap above itself, so a group needs no spacing
 * of its own and can be lazy (see [segmentedItems]).
 */
@Composable
fun SegmentedRow(
    position: SegmentPosition,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable () -> Unit,
) {
    Surface(shape = position.animatedShape(), color = color, modifier = modifier.segmentGap(position), content = content)
}

/** A short group, laid out at once: Home's few rows, a card's. For a long one use [segmentedItems]. */
@Composable
fun <T> SegmentedGroup(
    items: List<T>,
    modifier: Modifier = Modifier,
    row: @Composable (item: T, position: SegmentPosition) -> Unit,
) {
    Column(modifier) {
        items.forEachIndexed { index, item -> row(item, SegmentPosition.of(index, items.size)) }
    }
}

/**
 * A segmented group in a lazy column: each item is told its position, from
 * its place in [items]. Give each row's modifier `animateItem()` (or a
 * reorder's), and draw it with [SegmentedRow] or a row that uses
 * [SegmentPosition.shape] and [segmentGap] the same way.
 */
inline fun <T> LazyListScope.segmentedItems(
    items: List<T>,
    noinline key: (T) -> Any,
    noinline contentType: (T) -> Any? = { null },
    crossinline row: @Composable LazyItemScope.(item: T, position: SegmentPosition) -> Unit,
) = itemsIndexed(items, key = { _, item -> key(item) }, contentType = { _, item -> contentType(item) }) { index, item ->
    row(item, SegmentPosition.of(index, items.size))
}

@Preview(name = "Segmented group", widthDp = 390)
@Composable
internal fun SegmentedGroupPreview() = PreviewSurface {
    val rows = listOf(ListColor.SKY to "Inbox", ListColor.MINT to "Personal", ListColor.ROSE to "Work", ListColor.AMBER to "Wishlist")
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SegmentedGroup(rows) { (color, name), position ->
            SegmentedRow(position) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.heightIn(min = 60.dp).padding(start = 12.dp, end = 16.dp),
                ) {
                    ListIconBadge(color, previewIcon(name))
                    Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(start = 14.dp))
                    CountBadge(name.length)
                }
            }
        }
        SegmentedGroup(listOf("A single row")) { text, position ->
            SegmentedRow(position) {
                Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                    Text(text, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

@Preview(name = "Segmented group, lazy", widthDp = 390, heightDp = 400)
@Composable
internal fun LazySegmentedPreview() = PreviewSurface {
    LazyColumn(Modifier.padding(horizontal = 12.dp)) {
        segmentedItems((1..300).toList(), key = { it }) { n, position ->
            SegmentedRow(position, Modifier.animateItem()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Row $n", style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

private fun previewIcon(name: String) = when (name) {
    "Inbox" -> ListIcon.TRAY
    "Personal" -> ListIcon.HOUSE
    "Work" -> ListIcon.BRIEFCASE
    else -> ListIcon.GIFT
}
