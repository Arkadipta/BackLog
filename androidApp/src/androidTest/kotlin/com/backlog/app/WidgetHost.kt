package com.backlog.app

import android.app.Activity
import android.app.Instrumentation
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.io.FileInputStream

/**
 * One widget of [receiver]'s, drawn by Glance into a host made here, as a
 * launcher would, on a plain screen (5.24). Closed with [close].
 */
class WidgetHost(receiver: Class<*>, hostId: Int) : AutoCloseable {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context = instrumentation.targetContext
    private val manager = AppWidgetManager.getInstance(context)
    private val host = AppWidgetHost(context, hostId)
    private val appWidgetId: Int
    private var window: ActivityScenario<ComponentActivity>? = null
    lateinit var view: AppWidgetHostView
        private set

    init {
        shell("appwidget grantbind --package ${context.packageName} --user 0")
        host.startListening()
        appWidgetId = host.allocateAppWidgetId()
        assertTrue(manager.bindAppWidgetIdIfAllowed(appWidgetId, ComponentName(context, receiver)))
    }

    /** Shows it [width] by [height] dp inside the host's padding. */
    fun show(width: Int, height: Int): WidgetHost {
        window = ActivityScenario.launch(ComponentActivity::class.java).onActivity { activity ->
            view = host.createView(activity, appWidgetId, manager.getAppWidgetInfo(appWidgetId))
            val density = view.resources.displayMetrics.density
            val params = FrameLayout.LayoutParams(
                (width * density).toInt() + view.paddingLeft + view.paddingRight,
                (height * density).toInt() + view.paddingTop + view.paddingBottom,
            )
            activity.setContentView(FrameLayout(activity).apply { addView(view, params) })
        }
        return this
    }

    override fun close() {
        window?.close()
        host.deleteAppWidgetId(appWidgetId)
        host.stopListening()
    }

    fun texts(): List<String> = onMain {
        view.all().filterIsInstance<TextView>().filter { it.isShown && it !is CompoundButton }.map { it.text.toString() }.toList()
    }

    fun descriptions(): List<String> = onMain { view.all().mapNotNull { it.contentDescription?.toString() }.toList() }

    fun waitFor(what: String, timeout: Long = 10_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeout
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for $what; the widget shows ${texts()} and ${descriptions()}")
            Thread.sleep(100)
        }
    }

    /**
     * Taps the view TalkBack reads as [description], or the nearest clickable
     * view holding it, and returns the activity of [type] that the tap
     * started in this process.
     */
    fun <A : Activity> tap(description: String, type: Class<A>): A {
        val monitor = instrumentation.addMonitor(type.name, null, false)
        try {
            onMain {
                val target = view.all().firstOrNull { it.contentDescription?.toString() == description }
                    ?: throw AssertionError("Nothing reads “$description”; the widget has ${descriptions()}")
                var clickable: View? = target
                while (clickable != null && !clickable.hasOnClickListeners()) clickable = clickable.parent as? View
                assertNotNull("“$description” isn't tappable", clickable)
                clickable!!.performClick()
            }
            @Suppress("UNCHECKED_CAST")
            return (instrumentation.waitForMonitorWithTimeout(monitor, 10_000) as A?)
                ?: throw AssertionError("Tapping “$description” started no ${type.simpleName}")
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun shell(command: String) {
        instrumentation.uiAutomation.executeShellCommand(command).use { FileInputStream(it.fileDescriptor).readBytes() }
    }

    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun View.all(): Sequence<View> = sequence {
        yield(this@all)
        if (this@all is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).all())
    }
}

/** Finishes [activity] and waits until it's gone, so the next tap starts a new one. */
fun finishAndWait(activity: Activity) {
    val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    instrumentation.runOnMainSync { activity.finish() }
    val end = System.currentTimeMillis() + 5_000
    while (!activity.isDestroyed && System.currentTimeMillis() < end) Thread.sleep(50)
}
