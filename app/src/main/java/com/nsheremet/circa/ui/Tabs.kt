package com.nsheremet.circa.ui

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** False while a tab stays composed behind another one (App provides it): it then loads nothing, moves nothing and leaves Back alone. A function, so that a switch does not recompose the page. */
internal val LocalTabShown = staticCompositionLocalOf<() -> Boolean> { { true } }

/** Runs [load] while the tab is on the screen: at once for the first time and for new [keys], and quietly again when the tab comes back. A new key, or leaving the tab, cancels the load before it. */
@Composable
internal fun LoadWhenShown(vararg keys: Any?, load: suspend () -> Unit) {
    val shown = LocalTabShown.current
    val latest by rememberUpdatedState(load)
    LaunchedEffect(shown, *keys) {
        var loaded = false
        snapshotFlow { shown() }.collectLatest { on ->
            if (!on) return@collectLatest
            if (loaded) delay(400) // the switch itself comes first
            latest()
            loaded = true
        }
    }
}

/** In place of a page whose main answer did not come and was not saved before. */
internal fun LazyListScope.loadFailed() = item {
    InsetCard { EmptyState(Icons.Rounded.CloudOff, "Could not load this page", "Pull down to try again.") }
}
