package com.backlog.app.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The handoff's shapes. Material's own scale already has its 28 dp
 * (`extraLarge`) and 8 dp (`small`); these are the ones it doesn't name.
 */
object BackLogShapes {
    /** Smart tiles, property tiles and cards. */
    val Tile: Shape = RoundedCornerShape(28.dp)

    /** A segmented group's outer corners: the top of its first row and the bottom of its last. */
    val GroupOuter: Dp = 24.dp

    /** The corners where two rows of a segmented group meet. */
    val GroupInner: Dp = 6.dp

    /** The space between a segmented group's rows. */
    val GroupGap: Dp = 3.dp

    /** A list's icon container is a rounded square: 14 dp at 40 dp, in proportion at other sizes. */
    fun iconContainer(size: Dp): Shape = RoundedCornerShape(size * 0.35f)

    /** A context's or a reminder's icon container. */
    val RoundContainer: Shape = CircleShape

    /** A task row's due, reminder and progress chips. */
    val MetaChip: Shape = RoundedCornerShape(8.dp)

    /** An unchosen filter chip: the quick status chips and the filter sheet's Due group. Chosen, it's a [Pill]. */
    val FilterChip: Shape = RoundedCornerShape(10.dp)

    /** Context chips and the status pill. */
    val Pill: Shape = CircleShape

    /** The 80 dp new-task button. */
    val MediumFab: Shape = RoundedCornerShape(28.dp)

    /** Task details' Mark done button. */
    val ExtendedFab: Shape = RoundedCornerShape(20.dp)
}
