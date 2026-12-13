package com.backlog.app.ui.lists

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.backlog.app.ui.common.BUTTON_SPACE
import com.backlog.app.ui.common.BackLogScaffold
import com.backlog.app.ui.common.SymbolIcon

/** What the list, Today, Planned and context screens share: the title with its icon, and a column of rows. [button] is its quick-add button. */
@Composable
internal fun TaskScreen(
    @DrawableRes icon: Int?,
    tint: Color,
    title: String,
    onBack: () -> Unit,
    menu: @Composable () -> Unit = {},
    button: @Composable () -> Unit = {},
    column: LazyListState = rememberLazyListState(),
    rows: LazyListScope.() -> Unit,
) {
    BackLogScaffold(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (icon != null) SymbolIcon(icon, label = null, tint = tint)
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        onBack = onBack,
        actions = { menu() },
        button = button,
    ) { padding ->
        val direction = LocalLayoutDirection.current
        LazyColumn(
            state = column,
            contentPadding = PaddingValues(
                start = padding.calculateStartPadding(direction) + 12.dp,
                end = padding.calculateEndPadding(direction) + 12.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + BUTTON_SPACE,
            ),
            modifier = Modifier.fillMaxSize(),
            content = rows,
        )
    }
}

/** Above a group of rows: 14 sp semibold, in `primary` unless it warns (D41). */
@Composable
internal fun GroupHeader(title: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = color,
        modifier = modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() },
    )
}

/** Where the rows would be. */
@Composable
internal fun NoTasks(@DrawableRes icon: Int, tint: Color, title: String, modifier: Modifier = Modifier, detail: String? = null) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 64.dp),
    ) {
        SymbolIcon(icon, label = null, Modifier.size(48.dp), tint = tint)
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (detail != null) {
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}
