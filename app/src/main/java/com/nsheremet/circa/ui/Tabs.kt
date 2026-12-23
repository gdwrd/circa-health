package com.nsheremet.circa.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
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

/**
 * The tabs. A visited one stays composed, so coming back builds nothing and keeps its scroll position and open cards; hidden, it is not placed, drawn or
 * spoken, and its [LocalTabShown] is false. [tab] is null while a page of the graph is over them. One page goes, then the next comes, as in the graph.
 * [fresh] counts what a page reads without being told of a change (Settings): after a new value a page is composed again when it is next shown.
 */
@Composable
internal fun TabHost(tab: TabItem?, fresh: Int, toToday: () -> Unit, page: @Composable (TabItem) -> Unit) {
    val now by rememberUpdatedState(tab)
    val visited = remember { mutableStateListOf<TabItem>() }
    if (tab != null && tab !in visited) visited += tab
    var drawn by remember { mutableStateOf(tab) }
    val alpha = remember { Animatable(1f) }
    LaunchedEffect(tab) {
        if (drawn != tab) {
            alpha.animateTo(0f, tween(60))
            drawn = tab
        }
        if (tab != null) alpha.animateTo(1f, tween(120))
    }
    Box(Modifier.fillMaxSize()) {
        TabItem.entries.filter { it in visited }.forEach { t ->
            key(t.route) {
                val seen = remember { intArrayOf(fresh) }
                if (t == tab) seen[0] = fresh
                val shown = remember(seen[0]) { { now == t } }
                val scope = if (t == TabItem.Today) todayScope(tab == t) else null
                Box(
                    Modifier.fillMaxSize()
                        .layout { m, c -> m.measure(c).let { p -> layout(p.width, p.height) { if (drawn == t) p.placeWithLayer(0, 0) { this.alpha = alpha.value } } } }
                        .then(if (tab == t) Modifier else Modifier.clearAndSetSemantics {}),
                ) { CompositionLocalProvider(LocalTabShown provides shown, LocalNavScope provides scope) { page(t) } }
            }
        }
    }
    // After the pages, so that it comes before what a hidden one has registered.
    BackHandler(tab != null && tab != TabItem.Today) { toToday() }
}

/** What the graph gives its own pages: Today's hero grows into the first card of Reports. */
@Composable
private fun todayScope(shown: Boolean): AnimatedVisibilityScope {
    val transition = updateTransition(if (shown) EnterExitState.Visible else EnterExitState.PostExit, label = "today")
    return remember(transition) { object : AnimatedVisibilityScope { override val transition = transition } }
}
