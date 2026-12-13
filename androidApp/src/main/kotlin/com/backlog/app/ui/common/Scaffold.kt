package com.backlog.app.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.backlog.app.R
import com.backlog.app.data.AppGraph

/** The open database's graph. Provided below the root once it's open. */
val LocalGraph = staticCompositionLocalOf<AppGraph> { error("the database isn't open") }

/** The app's one snackbar host, shown by whichever screen is up, so a snackbar survives navigation. */
val LocalSnackbars = staticCompositionLocalOf<SnackbarHostState> { error("no snackbar host") }

/**
 * A screen: a top bar that tints as content scrolls under it, and the app's
 * snackbars. [onBack] null has no back arrow. [button] floats over the content;
 * leave [BUTTON_SPACE] below the last row for it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackLogScaffold(
    title: @Composable () -> Unit,
    onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
    button: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val scroll = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = title,
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) { SymbolIcon(R.drawable.ic_arrow_back, "Back") }
                    }
                },
                actions = actions,
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = button,
        snackbarHost = { SnackbarHost(LocalSnackbars.current) },
        content = content,
    )
}

/** A floating button's height and margins, and a little air. */
val BUTTON_SPACE = 96.dp

/** The same for the task screens' 80 dp button. */
val MEDIUM_BUTTON_SPACE = 112.dp

/** A Material Symbol from `res/drawable`. [label] null is decoration, which TalkBack skips. */
@Composable
fun SymbolIcon(
    @DrawableRes drawable: Int,
    label: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) = Icon(painterResource(drawable), label, modifier, tint)
