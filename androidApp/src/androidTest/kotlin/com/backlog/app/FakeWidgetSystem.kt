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
}
