package com.nsheremet.circa.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import android.os.Build
import com.nsheremet.circa.R
import com.nsheremet.circa.Prefs.goalsPushed
import com.nsheremet.circa.Prefs.hasStoredGoals
import com.nsheremet.circa.Prefs.sleepNeedHours
import com.nsheremet.circa.Prefs.stepGoal
import com.nsheremet.circa.Prefs.vmUrl
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToInt
import java.time.LocalDate

/** [icon] null = the app's own mark, the open ring. */
internal enum class TabItem(val route: String, val label: String, val icon: ImageVector?) {
    Today("today", "Today", null),
    Sleep("sleep", "Sleep", Icons.Outlined.Bedtime),
    Activity("activity", "Activity", Icons.Outlined.DirectionsWalk),
    Body("body", "Body", Icons.Outlined.MonitorHeart),
    Trends("trends", "Trends", Icons.AutoMirrored.Outlined.ShowChart),
}

/** The graph's empty first destination: only the tabs are on the screen. */
private const val TABS = "tabs"

/** The chosen day when the app comes back: a [date] that was today when the app was [left] is today again, any other stays. */
internal fun dayOnReturn(date: LocalDate, left: LocalDate, now: LocalDate): LocalDate = if (date == left) now else date

/** Sends goals the server does not hold yet, then copies the server's down. Goals changed on the phone while an answer is on its way are newer than it, and stay. */
internal suspend fun loadGoals(ctx: Context) {
    if (ctx.vmUrl.isBlank()) return
    fun goals() = ctx.stepGoal to ctx.sleepNeedHours
    val before = goals()
    if (!ctx.goalsPushed && ctx.hasStoredGoals) {
        val sent = Api.patchSettings(ctx, mapOf(
            "step_goal" to JsonPrimitive(ctx.stepGoal.coerceIn(1000, 100000)),
            "sleep_need_min" to JsonPrimitive((ctx.sleepNeedHours * 60).roundToInt().coerceIn(240, 720)),
        )) != null
        if (sent && goals() == before) ctx.goalsPushed = true
    }
    val s = Api.settings(ctx) ?: return
    if (goals() != before) return
    if (!ctx.hasStoredGoals) ctx.goalsPushed = true
    if (ctx.goalsPushed) {
        (s["step_goal"] as? JsonPrimitive)?.doubleOrNull?.let { ctx.stepGoal = it.roundToInt() }
        (s["sleep_need_min"] as? JsonPrimitive)?.doubleOrNull?.let { ctx.sleepNeedHours = it.toFloat() / 60 }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun App(hasPermissions: () -> Boolean, requestPermissions: () -> Unit, link: Pair<String, String?>?, onLinkHandled: () -> Unit) {
    AppTheme {
        val ctx = LocalContext.current
        val nav = rememberNavController()
        val route = nav.currentBackStackEntryAsState().value?.destination?.route
        val home = route == null || route == TABS // no page of the graph is over the tabs
        var tab by rememberSaveable { mutableStateOf(TabItem.Today) }
        var backend by remember { mutableStateOf(Api.cached(ctx)) }
        // Re-detect on every tab change so a URL/token edited in Settings takes effect.
        LaunchedEffect(route, tab) { backend = Api.cached(ctx) ?: Api.hasBackend(ctx) }
        // Same steps as Settings › You, once at start, so Activity shows the server's goal without opening Settings.
        LaunchedEffect(Unit) { saves.withLock { loadGoals(ctx) } }
        fun go(t: TabItem) {
            nav.popBackStack(TABS, inclusive = false) // whatever stands over the tabs, Settings on top of Reports too
            tab = t
        }
        // One day for Sleep, Activity and Body; a cold start begins at today. Reports and Trends keep their own.
        var date by rememberSaveable { mutableStateOf(LocalDate.now()) }
        var left by rememberSaveable { mutableStateOf(LocalDate.now()) } // the day it was when the app was left
        LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { left = LocalDate.now() }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { date = dayOnReturn(date, left, LocalDate.now()) }
        var phq by remember { mutableStateOf(false) } // the questionnaire, opened by the `phq` notification
        if (phq) PhqSheet { phq = false }
        var reportsWeek by remember { mutableStateOf(false) } // Reports opens on the last week
        // Today consumes a journal link once its sheet opens (it may still be waiting for the backend check).
        LaunchedEffect(link) {
            when (link?.first) {
                "trends" -> { go(TabItem.Trends); onLinkHandled() }
                "sleep" -> { date = LocalDate.now(); go(TabItem.Sleep); onLinkHandled() } // last night, not the day chosen before
                "body" -> go(TabItem.Body) // Body consumes it once its segment is chosen
                "month" -> go(TabItem.Trends) // Trends consumes it once the month card is open
                "insights" -> go(TabItem.Trends) // Trends consumes it once Insights is selected
                "journal" -> { go(TabItem.Today); if (link.second == null) onLinkHandled() }
                "workout" -> go(TabItem.Activity) // Activity consumes it once it shows that day
                "today" -> { go(TabItem.Today); onLinkHandled() }
                "reports" -> { go(TabItem.Today); reportsWeek = false; nav.navigate("reports") { launchSingleTop = true }; onLinkHandled() }
                "phq" -> { phq = true; onLinkHandled() }
                null -> {}
                else -> onLinkHandled()
            }
        }
        val journalDate = link?.takeIf { it.first == "journal" }?.second
        var settingsPage by remember { mutableStateOf<String?>(null) } // the page Settings opens on: Today's setup rows and Reports set it, the gear clears it
        var settingsSeen by remember { mutableIntStateOf(0) }
        fun settings(page: String?) { settingsPage = page; settingsSeen++; nav.navigate("settings") { launchSingleTop = true } }

        var trend by remember { mutableStateOf<String?>(null) } // the metric Trends opens on; Trends clears it

        val haze = rememberHazeState()
        Backdrop { Scaffold(
            containerColor = Color.Transparent, // the backdrop is the page
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                // Only the five tabs draw the bar; Reports, Breathe and Settings keep just the system bar's inset.
                if (home) TabBar(tab.route, haze) { go(it) }
                else Spacer(Modifier.navigationBarsPadding())
            },
        ) { inner ->
            val bottom = inner.calculateBottomPadding()
            // The tabs keep the toolbar's room while a page is over them, or a list scrolled to its end would move.
            val room = remember { mutableStateOf(bottom) }
            if (home) room.value = bottom
            CompositionLocalProvider(
                LocalBottomBar provides bottom,
                LocalOpenSettings provides { settings(null) },
                LocalOpenTrend provides { trend = it; go(TabItem.Trends) },
                LocalOpenReports provides { reportsWeek = it; nav.navigate("reports") { launchSingleTop = true } },
                LocalOpenBreathe provides (if (backend == true) ({ nav.navigate("breathe") { launchSingleTop = true } }) else null),
            ) {
            // The pages without the backdrop: its motion must not make the toolbar blur anew.
            SharedTransitionLayout(Modifier.hazeSource(haze)) { CompositionLocalProvider(LocalShared provides this) {
                TabHost(tab.takeIf { home }, settingsSeen, { tab = TabItem.Today }) {
                    CompositionLocalProvider(LocalBottomBar provides room.value) {
                        when (it) {
                            TabItem.Today -> TodayScreen(backend, { nav.navigate("breathe") }, journalDate, onLinkHandled, { p -> settings(p) }) {
                                reportsWeek = false; nav.navigate("reports") { launchSingleTop = true }
                            }
                            TabItem.Sleep -> SleepScreen(backend, date, { d -> date = d })
                            TabItem.Activity -> ActivityScreen(backend, date, { d -> date = d }, link?.takeIf { l -> l.first == "workout" }?.second, onLinkHandled)
                            TabItem.Body -> BodyScreen(backend, date, { d -> date = d }, link?.takeIf { l -> l.first == "body" }?.let { l -> l.second ?: "heart" }, onLinkHandled)
                            TabItem.Trends -> TrendsScreen(backend, link?.first == "month", link?.first == "insights", trend, { trend = null }, onLinkHandled)
                        }
                    }
                }
                // The pages over the tabs. One after the other: the default draws both for 700 ms.
                NavHost(nav, startDestination = TABS, enterTransition = { fadeIn(tween(120, delayMillis = 60)) }, exitTransition = { fadeOut(tween(60)) }) {
                    composable(TABS) {}
                    composable("reports") { CompositionLocalProvider(LocalNavScope provides this) { ReportScreen(backend, reportsWeek, { settings("Reports") }) { nav.popBackStack() } } }
                    composable("breathe") { BreatheScreen { nav.popBackStack() } }
                    composable("settings") { SettingsScreen(hasPermissions, requestPermissions, settingsPage) { nav.popBackStack() } }
                }
            } }
            }
        } }
    }
}

/** The five tabs as a floating toolbar: the selected one is a pill with its name, the rest are icons that carry theirs. It is glass that blurs the content of [haze]. */
@Composable
internal fun TabBar(current: String?, haze: HazeState? = null, onSelect: (TabItem) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val reduce = LocalReduceMotion.current
    // Cards scroll under it: a tone above theirs marks its edge, in dark too.
    val tone = scheme.surfaceContainerHighest
    val glass = AppTheme.colors.glass
    val ctx = LocalContext.current
    // shortcut: battery saver is asked for at a tab change only, listen to its broadcast if the blur then costs too much.
    val blur = glass && haze != null && Build.VERSION.SDK_INT >= 32 && remember(current) { !still(ctx) }
    val style = remember(scheme) {
        HazeBlurStyle {
            blurRadius(20.dp)
            noiseFactor(0f)
            backgroundColor(scheme.surface) // or the sharp content shows through where the page is bare
            colorEffects(listOf(HazeColorEffect.tint(tone.copy(alpha = 0.75f))))
        }
    }
    val back = if (blur) Modifier.shadow(6.dp, FloatingToolbarDefaults.ContainerShape).hazeBlur(HazeInput.Sources(haze), style) else Modifier
    val shadow = if (blur) 0.dp else 6.dp
    Box(
        Modifier.fillMaxWidth().navigationBarsPadding()
            .padding(start = FloatingToolbarDefaults.ScreenOffset, end = FloatingToolbarDefaults.ScreenOffset, bottom = FloatingToolbarDefaults.ScreenOffset),
        contentAlignment = Alignment.Center,
    ) {
        HorizontalFloatingToolbar(
            expanded = true, modifier = back.selectableGroup(),
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(toolbarContainerColor = if (blur) Color.Transparent else if (glass) tone.copy(alpha = 0.95f) else tone),
            expandedShadowElevation = shadow, collapsedShadowElevation = shadow,
        ) {
            TabItem.entries.forEach { t ->
                val selected = current == t.route
                Surface(
                    selected = selected,
                    onClick = { if (!selected) haptic.tick(); onSelect(t) },
                    // The pill takes what the four icons leave, so a large font shrinks its name to fit and never pushes an icon out.
                    // The stock toolbar gives every item a "collapse" action for TalkBack; nothing here collapses.
                    modifier = (if (selected) Modifier.weight(1f, fill = false) else Modifier)
                        .semantics { role = Role.Tab; contentDescription = t.label; customActions = emptyList() },
                    shape = CircleShape,
                    color = if (selected) scheme.primary else Color.Transparent,
                    contentColor = if (selected) scheme.onPrimary else scheme.onSurfaceVariant,
                ) {
                    Row(
                        Modifier.animateContentSize(if (reduce) snap() else FloatingToolbarDefaults.animationSpec())
                            .heightIn(min = 48.dp).padding(start = if (selected) 16.dp else 12.dp, end = if (selected) 20.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(t.icon?.let { rememberVectorPainter(it) } ?: painterResource(R.drawable.ic_stat_circa), null, Modifier.size(24.dp))
                        if (selected) Text(
                            t.label, Modifier.padding(start = 8.dp).clearAndSetSemantics {}, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            autoSize = TextAutoSize.StepBased(9.sp, MaterialTheme.typography.labelLarge.fontSize, 0.5.sp),
                            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}
