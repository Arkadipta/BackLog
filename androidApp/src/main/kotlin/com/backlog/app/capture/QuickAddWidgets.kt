package com.backlog.app.capture

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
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
import androidx.glance.text.FontFamily
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.backlog.app.R
import com.backlog.app.appContainer
import com.backlog.app.widget.WidgetTheme
import com.backlog.app.widget.background
import com.backlog.app.widget.colors

/*
 * The quick-add widgets (spec, Android app › Widgets; D50): the 1×1 cookie and
 * the 4×1 bar. Both only open the quick-add window, since Glance can't host a
 * text field. They show nothing from the database, so they're drawn again only
 * when the Wallpaper colours setting changes (`ListWidgets`), and take the
 * widgets' theme (`WidgetTheme`). The receivers are the ones placed widgets
 * have, so those take the new look after an update.
 */

/** 1×1: the 9-lobed cookie in primary with a `+`. */
class QuickAddIconWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val settings = context.appContainer.settings
        provideContent {
            val wallpaperColors by settings.wallpaperColors.collectAsState()
            WidgetTheme(wallpaperColors) { IconContent() }
        }
    }

    /** The widget picker's preview on Android 15 and later; earlier ones show `widget_preview_icon.xml`. */
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val wallpaperColors = context.appContainer.settings.wallpaperColors.value
        provideContent { WidgetTheme(wallpaperColors) { IconContent() } }
    }
}

/** 4×1: a pill that reads "New task" over a quick-add hint, with a mic that opens the window listening. */
class QuickAddBarWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val settings = context.appContainer.settings
        provideContent {
            val wallpaperColors by settings.wallpaperColors.collectAsState()
            WidgetTheme(wallpaperColors) { BarContent() }
        }
    }

    /** The widget picker's preview on Android 15 and later; earlier ones show `widget_preview_bar.xml`. */
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val wallpaperColors = context.appContainer.settings.wallpaperColors.value
        provideContent { WidgetTheme(wallpaperColors) { BarContent() } }
    }

    companion object {
        /** D50: a date such as `fri`, not the handoff's `due:`, which would make a field (5.14). */
        const val HINT = "@context +list fri"
    }
}

class QuickAddIconWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickAddIconWidget()
}

class QuickAddBarWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickAddBarWidget()
}

/** The cookie fills the cell's shorter side, as the handoff's 88 dp does a phone's cell. */
@Composable
internal fun IconContent() {
    val context = LocalContext.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = GlanceModifier
            .fillMaxSize()
            .semantics { contentDescription = "New task" }
            .clickable(actionStartActivity(QuickAddActivity.intent(context))),
    ) {
        Image(
            ImageProvider(R.drawable.widget_cookie),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
            modifier = GlanceModifier.fillMaxSize().appWidgetBackground(),
        )
        Image(
            ImageProvider(R.drawable.ic_add),
            contentDescription = null,
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimary),
            modifier = GlanceModifier.size(34.dp),
        )
    }
}

/**
 * The handoff's pill: `+` in a primaryContainer circle, "New task" over the
 * hint, and the mic in a rounded square. The mic opens the window listening,
 * any other tap opens it typing (D39).
 */
@Composable
internal fun BarContent() {
    val context = LocalContext.current
    val colors = GlanceTheme.colors
    Box(contentAlignment = Alignment.Center, modifier = GlanceModifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(72.dp)
                .appWidgetBackground()
                .cornerRadius(36.dp)
                .background(WidgetTheme.colors.background)
                .padding(horizontal = 10.dp)
                .semantics { contentDescription = "New task" }
                .clickable(actionStartActivity(QuickAddActivity.intent(context))),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = GlanceModifier.size(52.dp).cornerRadius(26.dp).background(colors.primaryContainer),
            ) {
                Image(
                    ImageProvider(R.drawable.ic_add),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(colors.onPrimaryContainer),
                    modifier = GlanceModifier.size(24.dp),
                )
            }
            Spacer(GlanceModifier.width(12.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text("New task", maxLines = 1, style = TextStyle(color = colors.onSurface, fontSize = 17.sp))
                Text(
                    QuickAddBarWidget.HINT,
                    maxLines = 1,
                    style = TextStyle(color = colors.outline, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                )
            }
            Spacer(GlanceModifier.width(12.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = GlanceModifier
                    .size(52.dp)
                    .cornerRadius(16.dp)
                    .background(WidgetTheme.colors.tag)
                    .semantics { contentDescription = "Speak a new task" }
                    .clickable(actionStartActivity(QuickAddActivity.intent(context, voice = true))),
            ) {
                Image(
                    ImageProvider(R.drawable.ic_mic),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(colors.onSurfaceVariant),
                    modifier = GlanceModifier.size(22.dp),
                )
            }
        }
    }
}

// Previews, in BackLog's own scheme as the handoff's screenshots.

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 358, heightDp = 80)
@Composable
private fun BarPreview() = WidgetTheme(wallpaperColors = false) { BarContent() }

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 358, heightDp = 80)
@Composable
private fun BarWallpaperPreview() = WidgetTheme(wallpaperColors = true) { BarContent() }

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 88, heightDp = 88)
@Composable
private fun IconPreview() = WidgetTheme(wallpaperColors = false) { IconContent() }

@OptIn(ExperimentalGlancePreviewApi::class)
@Preview(widthDp = 88, heightDp = 88)
@Composable
private fun IconWallpaperPreview() = WidgetTheme(wallpaperColors = true) { IconContent() }
