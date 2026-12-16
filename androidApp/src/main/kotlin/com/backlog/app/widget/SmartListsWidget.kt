package com.backlog.app.widget

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.preview.ExperimentalGlancePreviewApi
import androidx.glance.preview.Preview
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.backlog.app.R
import com.backlog.app.appContainer
import com.backlog.app.capture.QuickAddActivity
import com.backlog.app.ui.home.taskCount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * The smart-lists widget (D50, 5.24): a 4×1 pill of three joined buttons.
 * Today and Planned show Home's tiles' counts and open those screens in the
 * app; `+` opens the quick-add window with no preset. It shows data, so
 * `ListWidgets` follows it with the list widgets: when the counts change, at
 * midnight, and from the background paths.
 */
class SmartListsWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Responsive(SmartListsLayout.sizes)

    override val previewSizeMode = SizeMode.Responsive(setOf(SmartListsLayout.PREVIEW))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = context.appContainer
        val graph = withContext(Dispatchers.Main) {
            try {
                container.graph()
            } catch (e: IllegalStateException) {
                Log.e("Widgets", "No database for the smart-lists widget", e)
                null
            }
        }
        // A widget just placed: from now on the app follows its counts.
        graph?.widgets?.targetsChanged()
        // Read before the first frame, so it never draws zeros on the way.
        val first = graph?.data?.smartCounts()?.first()
        provideContent {
            val wallpaperColors by container.settings.wallpaperColors.collectAsState()
            WidgetTheme(wallpaperColors) {
                val counts = if (graph == null) {
                    null
                } else {
                    val flow = remember { graph.data.smartCounts() }
                    flow.collectAsState(first).value
                }
                SmartListsContent(counts)
            }
        }
    }

    /** The widget picker's preview on Android 15 and later; earlier ones show `widget_preview_smart_lists.xml`. */
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val wallpaperColors = context.appContainer.settings.wallpaperColors.value
        provideContent { WidgetTheme(wallpaperColors) { SmartListsContent(SAMPLE) } }
    }

    companion object {
        /** The handoff's sample. */
        val SAMPLE = SmartCounts(today = 2, planned = 5)
    }
}

class SmartListsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SmartListsWidget()
}

/** Two layouts by width: a narrower widget leaves the icons out, so the counts and names keep their room. */
enum class SmartListsLayout {
    NARROW,
    FULL;

    companion object {
        /** At least this wide shows the icons: two buttons of icon, count and "Planned", and the `+`. */
        val FULL_WIDTH = 330.dp

        val sizes: Set<DpSize> = setOf(DpSize(180.dp, 56.dp), DpSize(FULL_WIDTH, 56.dp))

        /** The handoff's size. */
        val PREVIEW = DpSize(358.dp, 80.dp)

        fun of(size: DpSize) = if (size.width < FULL_WIDTH) NARROW else FULL
    }
}

/** The widget for [counts]; null when the database couldn't be opened, which leaves the counts out. */
@Composable
fun SmartListsContent(counts: SmartCounts?, layout: SmartListsLayout = SmartListsLayout.of(LocalSize.current)) {
    val context = LocalContext.current
    val colors = GlanceTheme.colors
    Box(contentAlignment = Alignment.Center, modifier = GlanceModifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(80.dp)
                .appWidgetBackground()
                .cornerRadius(40.dp)
                .background(WidgetTheme.colors.background)
                .padding(horizontal = 8.dp),
        ) {
            SmartButton(
                name = "Today",
                count = counts?.today,
                icon = R.drawable.ic_sunny,
                segment = R.drawable.widget_segment_start,
                container = colors.primaryContainer,
                content = colors.onPrimaryContainer,
                iconContainer = colors.primary,
                onIcon = colors.onPrimary,
                round = true,
                layout = layout,
                intent = WidgetIntents.openTarget(context, WidgetTarget.Today),
            )
            Spacer(GlanceModifier.width(6.dp))
            SmartButton(
                name = "Planned",
                count = counts?.planned,
                icon = R.drawable.ic_calendar_clock,
                segment = R.drawable.widget_segment_middle,
                container = colors.tertiaryContainer,
                content = colors.onTertiaryContainer,
                iconContainer = colors.tertiary,
                onIcon = colors.onTertiary,
                round = false,
                layout = layout,
                intent = WidgetIntents.openTarget(context, WidgetTarget.Planned),
            )
            Spacer(GlanceModifier.width(6.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = GlanceModifier
                    .size(64.dp)
                    .background(ImageProvider(R.drawable.widget_segment_end), colorFilter = ColorFilter.tint(colors.primary))
                    .semantics { contentDescription = "New task" }
                    .clickable(actionStartActivity(QuickAddActivity.intent(context))),
            ) {
                Image(
                    ImageProvider(R.drawable.ic_add),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(colors.onPrimary),
                    modifier = GlanceModifier.size(28.dp),
                )
            }
        }
    }
}

/** Today or Planned: its icon, then the count over the name, on its segment of the group. */
@Composable
private fun RowScope.SmartButton(
    name: String,
    count: Int?,
    @DrawableRes icon: Int,
    @DrawableRes segment: Int,
    container: ColorProvider,
    content: ColorProvider,
    iconContainer: ColorProvider,
    onIcon: ColorProvider,
    /** Today's icon sits in a circle, Planned's in a rounded square, as Home's tiles. */
    round: Boolean,
    layout: SmartListsLayout,
    intent: Intent,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = GlanceModifier
            .defaultWeight()
            .height(64.dp)
            .background(ImageProvider(segment), colorFilter = ColorFilter.tint(container))
            .padding(start = if (layout == SmartListsLayout.FULL) 10.dp else 16.dp, end = 10.dp)
            // As TalkBack reads Home's tiles.
            .semantics { contentDescription = if (count == null) name else "$name, ${taskCount(count)}" }
            .clickable(actionStartActivity(intent)),
    ) {
        if (layout == SmartListsLayout.FULL) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = GlanceModifier.size(40.dp).cornerRadius(if (round) 20.dp else 13.dp).background(iconContainer),
            ) {
                Image(ImageProvider(icon), contentDescription = null, colorFilter = ColorFilter.tint(onIcon), modifier = GlanceModifier.size(22.dp))
            }
            Spacer(GlanceModifier.width(10.dp))
        }
        Column(verticalAlignment = Alignment.CenterVertically, modifier = GlanceModifier.fillMaxHeight()) {
            if (count != null) {
                Text(count.toString(), maxLines = 1, style = TextStyle(color = content, fontSize = 22.sp, fontWeight = FontWeight.Bold))
            }
            Text(name, maxLines = 1, style = TextStyle(color = content, fontSize = 12.sp))
        }
    }
}

// Previews, in BackLog's own scheme as the handoff's screenshot.

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 358, heightDp = 80)
@Composable
private fun SmartListsPreview() = WidgetTheme(wallpaperColors = false) { SmartListsContent(SmartListsWidget.SAMPLE) }

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 266, heightDp = 80)
@Composable
private fun SmartListsNarrowPreview() = WidgetTheme(wallpaperColors = false) { SmartListsContent(SmartCounts(today = 12, planned = 140)) }

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 358, heightDp = 80)
@Composable
private fun SmartListsWallpaperPreview() = WidgetTheme(wallpaperColors = true) { SmartListsContent(SmartListsWidget.SAMPLE) }
