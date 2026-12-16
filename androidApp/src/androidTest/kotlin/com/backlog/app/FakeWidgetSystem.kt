package com.backlog.app

import com.backlog.app.widget.WidgetSystem
import com.backlog.app.widget.WidgetTarget
import java.util.concurrent.atomic.AtomicInteger

/** Placed widgets showing [targets], counting how often they're drawn. */
class FakeWidgetSystem(@Volatile var targets: Set<WidgetTarget> = emptySet()) : WidgetSystem {
    val redraws = AtomicInteger()
    @Volatile var midnight = false

    override suspend fun targets() = targets
    override suspend fun redraw() { redraws.incrementAndGet() }
    override fun refreshAtMidnight(on: Boolean) { midnight = on }

    /** Every widget drawn again for a new scheme (D50). */
    val restyles = AtomicInteger()
    override suspend fun restyle() { restyles.incrementAndGet() }

    /** The schemes the picker's previews were given, in order. */
    val previews: MutableList<Boolean> = java.util.Collections.synchronizedList(mutableListOf())
    override suspend fun publishPreviews(wallpaperColors: Boolean) { previews += wallpaperColors }
}
