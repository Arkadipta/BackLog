package com.backlog.app.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import com.backlog.app.ui.theme.BackLogTheme
import com.backlog.app.ui.theme.Tone

/**
 * A preview's background, in BackLog's own scheme (a preview has no
 * wallpaper). Dark by default, as the handoff's screenshots are. It has a
 * snackbar host, so whole screens can be previewed.
 */
@Composable
internal fun PreviewSurface(tone: Tone = Tone.DARK, content: @Composable () -> Unit) {
    BackLogTheme(wallpaperColors = false, blackBackground = tone == Tone.BLACK, dark = tone != Tone.LIGHT) {
        CompositionLocalProvider(LocalSnackbars provides remember { SnackbarHostState() }) {
            Surface(color = MaterialTheme.colorScheme.background, content = content)
        }
    }
}

/** [content] three times: light, dark and black (D41). */
@Composable
internal fun PreviewTones(content: @Composable () -> Unit) {
    Column {
        for (tone in Tone.entries) PreviewSurface(tone, content)
    }
}
