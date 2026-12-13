package com.backlog.app.capture

import android.content.Context
import androidx.compose.runtime.Composable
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
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.backlog.app.R

/*
 * The quick-add widgets (spec, Android app › Widgets): a 1x1 icon and a 4x1
 * bar. Both only open the quick-add window; Glance can't host a text field.
 * They show nothing from the database, so they never need refreshing. Colours
 * are the wallpaper's (Glance's dynamic theme).
 */

/** 1x1: a round "+" button. */
class QuickAddIconWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { GlanceTheme { IconContent() } }
    }
}

/** 4x1: a search-bar-like pill that reads "New task", with a mic that opens the window listening. */
class QuickAddBarWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { GlanceTheme { BarContent() } }
    }
}

class QuickAddIconWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickAddIconWidget()
}

class QuickAddBarWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickAddBarWidget()
}

@Composable
private fun IconContent() {
    val context = LocalContext.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = GlanceModifier
            .fillMaxSize()
            .semantics { contentDescription = "New task" }
            .clickable(actionStartActivity(QuickAddActivity.intent(context))),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = GlanceModifier
                .size(56.dp)
                .appWidgetBackground()
                .cornerRadius(28.dp)
                .background(GlanceTheme.colors.primaryContainer),
        ) {
            Image(
                ImageProvider(R.drawable.ic_add),
                contentDescription = null,
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimaryContainer),
                modifier = GlanceModifier.size(30.dp),
            )
        }
    }
}

@Composable
private fun BarContent() {
    val context = LocalContext.current
    Box(contentAlignment = Alignment.Center, modifier = GlanceModifier.fillMaxSize().padding(horizontal = 4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = GlanceModifier
                .fillMaxWidth()
                .appWidgetBackground()
                .cornerRadius(28.dp)
                .background(GlanceTheme.colors.widgetBackground)
                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                .semantics { contentDescription = "New task" }
                .clickable(actionStartActivity(QuickAddActivity.intent(context))),
        ) {
            Image(
                ImageProvider(R.drawable.ic_add),
                contentDescription = null,
                colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
                modifier = GlanceModifier.size(24.dp),
            )
            Spacer(GlanceModifier.width(12.dp))
            Text(
                "New task",
                maxLines = 1,
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 16.sp),
                modifier = GlanceModifier.defaultWeight(),
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = GlanceModifier
                    .size(44.dp)
                    .cornerRadius(22.dp)
                    .background(GlanceTheme.colors.secondaryContainer)
                    .semantics { contentDescription = "Speak a new task" }
                    .clickable(actionStartActivity(QuickAddActivity.intent(context, voice = true))),
            ) {
                Image(
                    ImageProvider(R.drawable.ic_mic),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.onSecondaryContainer),
                    modifier = GlanceModifier.size(22.dp),
                )
            }
        }
    }
}
