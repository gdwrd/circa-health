package com.nsheremet.circa.ui

import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Settings as SettingsIcon
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.haze
import com.nsheremet.circa.Prefs.ownColors
import com.nsheremet.circa.Prefs.pureBlack
import com.nsheremet.circa.Prefs.themeMode
import com.nsheremet.circa.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.floor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.patrykandpatrick.vico.compose.common.fill

/** One-file design system: Material 3 Expressive roles as tokens, type scale, shapes, spacing and the shared composables. */

/** The colour tokens the screens read, all taken from the roles of [s]. */
@Immutable
class AppColors(s: ColorScheme) {
    /** A tone of `primary`: 0 is the track fill, 1 is `primary` itself. */
    private val step = { t: Float -> lerp(s.surfaceContainerHighest, s.primary, t) }

    val background = s.surface
    val card = s.surfaceContainer
    val label = s.onSurface
    val secondaryLabel = s.onSurfaceVariant
    val separator = s.outlineVariant
    val cardStroke = Color.Transparent
    val tint = s.primary
    /** Text and icons on [tint]. */
    val onTint = s.onPrimary
    /** Faults only (sync failed, wrong input), never a low score. */
    val error = s.error
    val tabBar = s.surfaceContainer
    /** Unfilled capsule segment. */
    val emptySegment = s.surfaceContainerHighest

    val sleep = s.primary
    val readiness = s.primary
    val activity = s.primary
    val heart = s.primary
    val hrv = s.primary
    val breathe = s.primary
    val sleepLight = s.primary
    val readinessLight = s.primary
    val breatheLight = s.primary
    val pill = s.primary
    val energy = s.primary

    /** Mind, Mood and the feelings: the second series beside [energy]. */
    val mind = s.tertiary
    val mood = s.tertiary
    val overstimulated = s.tertiary
    val numb = s.tertiary
    val anxious = s.tertiary
    val irritable = s.tertiary
    val focused = s.tertiary
    val foggy = s.tertiary

    val stageAwake = s.outline
    val stageRem = s.tertiary
    val stageCore = step(0.5f)
    val stageDeep = s.primary
    val zoneRestored = step(0.25f)
    val zoneRelaxed = step(0.5f)
    val zoneEngaged = step(0.75f)
    val zoneStressed = s.primary
    val signalCalm = step(0.35f)
    val signalElevated = step(0.65f)
    val signalHigh = s.primary

    /** Alpha of the blurred glow under large rings. */
    val glow = 0.35f
    val moodGood = Color.Transparent
    val moodFair = Color.Transparent
    val moodLow = Color.Transparent
    val nightTop = Color.Transparent
    val nightBottom = Color.Transparent
    val pushWash = Color.Transparent
    val steadyWash = Color.Transparent
    val easyWash = Color.Transparent
    val restWash = Color.Transparent
    /** The regularity median band and the settling span on the heart chart. */
    val sleepBand = s.primary.copy(alpha = 0.15f)
    /** A change up or down is not a verdict: its sign or arrow says the direction. */
    val goodText = s.onSurface
    val badText = s.onSurface
    /** Launcher icon background (res ic_launcher bg), for the mark shown as the app icon. */
    val brandTile = Color(0xFF0B0B10)

    /** Gradient partner of a colour (the arc head): flat, every colour pairs with itself. */
    fun light(c: Color): Color = c
}

/** Circa's own palettes: the `circa` blocks of docs/design/m3/kit.css, role by role. */
internal val CircaLight = lightColorScheme(
    primary = Color(0xFF595992), onPrimary = Color(0xFFFFFFFF), primaryContainer = Color(0xFFE2DFFF), onPrimaryContainer = Color(0xFF414178),
    inversePrimary = Color(0xFFC2C1FF), secondary = Color(0xFF5D5C71), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE2E0F9), onSecondaryContainer = Color(0xFF454559), tertiary = Color(0xFF795369),
    onTertiary = Color(0xFFFFFFFF), tertiaryContainer = Color(0xFFFFD8EB), onTertiaryContainer = Color(0xFF5F3C51), error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF), errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF93000A), surfaceDim = Color(0xFFDCD9E0),
    surface = Color(0xFFFCF8FF), surfaceBright = Color(0xFFFCF8FF), surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F2FA), surfaceContainer = Color(0xFFF0ECF4), surfaceContainerHigh = Color(0xFFEAE7EF),
    surfaceContainerHighest = Color(0xFFE4E1E9), onSurface = Color(0xFF1B1B21), onSurfaceVariant = Color(0xFF47464F),
    surfaceVariant = Color(0xFFE4E1EC), outline = Color(0xFF777680), outlineVariant = Color(0xFFC8C5D0), inverseSurface = Color(0xFF303036),
    inverseOnSurface = Color(0xFFF3EFF7), surfaceTint = Color(0xFF595992), background = Color(0xFFFCF8FF), onBackground = Color(0xFF1B1B21),
    scrim = Color(0xFF000000), primaryFixed = Color(0xFFE2DFFF), primaryFixedDim = Color(0xFFC2C1FF), onPrimaryFixed = Color(0xFF15134A),
    onPrimaryFixedVariant = Color(0xFF414178), secondaryFixed = Color(0xFFE2E0F9), secondaryFixedDim = Color(0xFFC6C4DD),
    onSecondaryFixed = Color(0xFF1A1A2C), onSecondaryFixedVariant = Color(0xFF454559), tertiaryFixed = Color(0xFFFFD8EB),
    tertiaryFixedDim = Color(0xFFE9B9D2), onTertiaryFixed = Color(0xFF2F1124), onTertiaryFixedVariant = Color(0xFF5F3C51),
)
internal val CircaDark = darkColorScheme(
    primary = Color(0xFFC2C1FF), onPrimary = Color(0xFF2A2A60), primaryContainer = Color(0xFF414178), onPrimaryContainer = Color(0xFFE2DFFF),
    inversePrimary = Color(0xFF595992), secondary = Color(0xFFC6C4DD), onSecondary = Color(0xFF2F2F42),
    secondaryContainer = Color(0xFF454559), onSecondaryContainer = Color(0xFFE2E0F9), tertiary = Color(0xFFE9B9D2),
    onTertiary = Color(0xFF47263A), tertiaryContainer = Color(0xFF5F3C51), onTertiaryContainer = Color(0xFFFFD8EB), error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005), errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6), surfaceDim = Color(0xFF131318),
    surface = Color(0xFF131318), surfaceBright = Color(0xFF39383F), surfaceContainerLowest = Color(0xFF0E0E13),
    surfaceContainerLow = Color(0xFF1B1B21), surfaceContainer = Color(0xFF1F1F25), surfaceContainerHigh = Color(0xFF2A292F),
    surfaceContainerHighest = Color(0xFF35343A), onSurface = Color(0xFFE4E1E9), onSurfaceVariant = Color(0xFFC8C5D0),
    surfaceVariant = Color(0xFF47464F), outline = Color(0xFF918F9A), outlineVariant = Color(0xFF47464F), inverseSurface = Color(0xFFE4E1E9),
    inverseOnSurface = Color(0xFF303036), surfaceTint = Color(0xFFC2C1FF), background = Color(0xFF131318), onBackground = Color(0xFFE4E1E9),
    scrim = Color(0xFF000000), primaryFixed = Color(0xFFE2DFFF), primaryFixedDim = Color(0xFFC2C1FF), onPrimaryFixed = Color(0xFF15134A),
    onPrimaryFixedVariant = Color(0xFF414178), secondaryFixed = Color(0xFFE2E0F9), secondaryFixedDim = Color(0xFFC6C4DD),
    onSecondaryFixed = Color(0xFF1A1A2C), onSecondaryFixedVariant = Color(0xFF454559), tertiaryFixed = Color(0xFFFFD8EB),
    tertiaryFixedDim = Color(0xFFE9B9D2), onTertiaryFixed = Color(0xFF2F1124), onTertiaryFixedVariant = Color(0xFF5F3C51),
)

/** True when the app is dark: the theme setting (system, light, dark) wins over [systemDark]. */
internal fun isDark(systemDark: Boolean, theme: String): Boolean = when (theme) { "light" -> false; "dark" -> true; else -> systemDark }

/** The scheme the three theme settings name; [wallpaper] gives the system's dynamic one, dark or light. */
internal fun chooseScheme(systemDark: Boolean, theme: String, ownColors: Boolean, pureBlack: Boolean, wallpaper: (Boolean) -> ColorScheme): ColorScheme {
    val dark = isDark(systemDark, theme)
    val s = if (!ownColors) wallpaper(dark) else if (dark) CircaDark else CircaLight
    // Only the page goes black: the containers keep their tone and so still separate from it.
    return if (dark && pureBlack) s.copy(surface = Color.Black, background = Color.Black, surfaceDim = Color.Black, surfaceContainerLowest = Color.Black) else s
}

/** Google Sans Flex (OFL, docs/licenses), a variable font cut down to its weight and roundness axes; no Cyrillic, the system font fills in. */
@OptIn(ExperimentalTextApi::class)
private fun flex(round: Float) = FontFamily(
    listOf(400, 500, 600, 700).map {
        Font(R.font.google_sans_flex, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it), FontVariation.Setting("ROND", round)))
    },
)
private val Flex = flex(0f)
private val FlexRound = flex(100f)

/** The Material type scale in Google Sans Flex; the emphasized styles are weight 600. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val Base = Typography(Flex)

/** Names of the styles the screens use, on the Material scale; tabular figures, so numbers line up and do not shake. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
object AppType {
    private const val TABULAR = "tnum"
    /** Hero figure: 45 sp, rounded terminals. */
    val display = Base.displayMediumEmphasized.copy(fontFamily = FlexRound, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR)
    val largeTitle = Base.headlineLargeEmphasized.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR)
    val title = Base.titleLargeEmphasized.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR)
    val headline = Base.titleMediumEmphasized.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR)
    val body = Base.bodyLarge.copy(fontFeatureSettings = TABULAR)
    val subhead = Base.bodyMedium.copy(fontFeatureSettings = TABULAR)
    val footnote = Base.bodySmall.copy(fontFeatureSettings = TABULAR)
    val tab = Base.labelSmall.copy(fontFeatureSettings = TABULAR)
    /** Reports notes: the app's body font with looser lines (the serif was dropped, user 2026-11-15). */
    val note = Base.bodyLarge.copy(lineHeight = 25.sp)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val AppTypography = Base.copy(
    displayMediumEmphasized = AppType.display, headlineLargeEmphasized = AppType.largeTitle,
    titleLargeEmphasized = AppType.title, titleMediumEmphasized = AppType.headline,
    bodyLarge = AppType.body, bodyMedium = AppType.subhead, bodySmall = AppType.footnote, labelSmall = AppType.tab,
)

// shortcut: read when AppTheme composes; a 12/24 h switch shows on the next app start, fine for a rarely changed setting.
private var is24h = false

/** Clock pattern in the device's 12/24 h setting. */
fun clockFormat(): DateTimeFormatter = DateTimeFormatter.ofPattern(if (is24h) "HH:mm" else "h:mm a", Locale.getDefault())

/** Clock time of an epoch second. */
fun clock(epochS: Double): String = Instant.ofEpochSecond(epochS.toLong()).atZone(ZoneId.systemDefault()).format(clockFormat())

/** A LocalTime or a stored "HH:MM" (journal medication) in the device format; unparsable text is returned as is. */
fun clock(t: LocalTime): String = t.format(clockFormat())
fun clock(hhmm: String): String = runCatching { clock(LocalTime.parse(hhmm)) }.getOrDefault(hhmm)

/** Each "HH:MM" in a written text (report notes, advice) in the device format; one already followed by am/pm is left alone. */
fun clockText(text: String): String = Regex("""\b\d{2}:\d{2}\b(?!\s?[AaPp]\.?[Mm])""").replace(text) { clock(it.value) }

/** "7 h 15 min", "1 h" when the minutes are 0, "45 min" under an hour. */
fun duration(min: Int): String = when {
    min < 60 -> "$min min"
    min % 60 == 0 -> "${min / 60} h"
    else -> "${min / 60} h ${min % 60} min"
}

object AppShape {
    val card = RoundedCornerShape(28.dp)
    val small = RoundedCornerShape(12.dp)
}

object AppSpace {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 20.dp
}

/** The default is what the two widgets read outside AppTheme: Circa's light palette, its grey one step paler to read on their dark tile too. */
private val LocalColors = staticCompositionLocalOf { AppColors(CircaLight.copy(onSurfaceVariant = CircaLight.outline)) }

/** True when the system animator scale is 0 (Settings > Accessibility > Remove animations). */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** Light selection tick for selection changes and measurement lock. */
fun HapticFeedback.tick() = performHapticFeedback(HapticFeedbackType.TextHandleMove)

/** Height of the tab bar the content scrolls under (App provides it). */
val LocalBottomBar = compositionLocalOf { 0.dp }

/** Opens Settings (App provides it); LargeTitleScaffold puts a gear on every screen without a back link. */
val LocalOpenSettings = compositionLocalOf<(() -> Unit)?> { null }

/** Opens Breathe (App provides it, only with the backend); Stress and the "I feel…" reply card use it. */
val LocalOpenBreathe = compositionLocalOf<(() -> Unit)?> { null }

object AppTheme {
    val colors: AppColors @Composable get() = LocalColors.current
    /** Blurred bar material: background blur under a lighter tabBar tint (haze falls back to the tint alone). */
    val bar: HazeStyle @Composable get() = colors.let { HazeStyle(it.background, HazeTint(it.tabBar.copy(alpha = 0.7f)), blurRadius = 24.dp, noiseFactor = 0f) }
}

/** [dark] is the system's theme; the three theme settings in Prefs decide what is made of it, and a change shows at once. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = chooseScheme(dark, ctx.themeMode, ctx.ownColors, ctx.pureBlack) { if (it) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx) }
    is24h = DateFormat.is24HourFormat(ctx)
    val resolver = ctx.contentResolver
    val reduceMotion = remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    MaterialExpressiveTheme(colorScheme = scheme, typography = AppTypography) {
        CompositionLocalProvider(
            LocalColors provides AppColors(scheme),
            LocalContentColor provides scheme.onSurface,
            LocalReduceMotion provides reduceMotion,
            content = content,
        )
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(0.5.dp).background(AppTheme.colors.separator))
}

/** Rounded group on the card tone; no elevation. */
@Composable
fun InsetCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(AppShape.card).background(AppTheme.colors.card)
            .border(1.dp, AppTheme.colors.cardStroke, AppShape.card),
        content = content,
    )
}

/** iOS large-title screen: 34 sp bold title that collapses into a blurred 44 dp bar on scroll; pull to refresh when [onRefresh] is set. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LargeTitleScaffold(
    title: String,
    back: (@Composable () -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
    refreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val open = LocalOpenSettings.current.takeIf { back == null }
    val action: (@Composable () -> Unit)? = if (open == null) action else ({
        Row(verticalAlignment = Alignment.CenterVertically) {
            action?.invoke()
            open.let { o ->
                Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { haptic.tick(); o() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.SettingsIcon, "Settings", tint = c.tint, modifier = Modifier.size(24.dp))
                }
            }
        }
    })
    val state = rememberLazyListState()
    val haze = remember { HazeState() }
    val collapsed by remember {
        derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 60 }
    }
    val barAlpha by animateFloatAsState(
        if (collapsed) 1f else 0f, spring(stiffness = Spring.StiffnessMediumLow), label = "bar",
    )
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val list = @Composable {
        LazyColumn(
            Modifier.fillMaxSize().haze(haze),
            state = state,
            contentPadding = PaddingValues(start = AppSpace.l, end = AppSpace.l, top = statusTop + AppSpace.s, bottom = AppSpace.xl + LocalBottomBar.current),
            verticalArrangement = Arrangement.spacedBy(AppSpace.xl),
        ) {
            item {
                Column(Modifier.padding(top = AppSpace.xl)) {
                    back?.invoke()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = AppType.largeTitle, modifier = Modifier.weight(1f).padding(start = AppSpace.xs))
                        action?.invoke()
                    }
                    val stale = Api.stale.value?.let { ms ->
                        val now = System.currentTimeMillis()
                        val ago = if (now - ms < 60_000) "just now" else DateUtils.getRelativeTimeSpanString(ms, now, DateUtils.MINUTE_IN_MILLIS)
                        "Showing data from $ago · server unreachable"
                    } ?: "Server unreachable".takeIf { Api.unreachable.value }
                    stale?.let {
                        Text(it, style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.xs, top = AppSpace.xs))
                        Hairline(Modifier.padding(top = AppSpace.s))
                    }
                }
            }
            content()
        }
    }
    Box(Modifier.fillMaxSize().background(c.background)) {
        if (onRefresh == null) list() else {
            val pull = rememberPullToRefreshState()
            PullToRefreshBox(
                refreshing, onRefresh, Modifier.fillMaxSize(), state = pull,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        pull, refreshing, Modifier.align(Alignment.TopCenter).padding(top = statusTop), containerColor = c.card, color = c.tint,
                    )
                },
            ) { list() }
        }
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .graphicsLayer { alpha = barAlpha }.hazeChild(haze, AppTheme.bar).statusBarsPadding().height(44.dp),
        ) {
            Text(title, style = AppType.headline, modifier = Modifier.align(Alignment.Center), textAlign = TextAlign.Center)
            back?.let { Box(Modifier.align(Alignment.CenterStart).padding(start = AppSpace.l)) { it() } }
            action?.let { Box(Modifier.align(Alignment.CenterEnd).padding(end = AppSpace.l)) { it() } }
            Hairline(Modifier.align(Alignment.BottomCenter))
        }
    }
}

/** No-data content for a card: 56 dp rounded icon tile on secondaryLabel 12 %, a title and one line, centred. */
@Composable
fun EmptyState(icon: ImageVector, title: String, line: String) {
    val c = AppTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = AppSpace.xl, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(56.dp).background(c.secondaryLabel.copy(alpha = 0.12f), RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = c.secondaryLabel, modifier = Modifier.size(28.dp))
        }
        Text(title, style = AppType.headline, textAlign = TextAlign.Center, modifier = Modifier.padding(top = AppSpace.m))
        Text(line, style = AppType.subhead, color = c.secondaryLabel, textAlign = TextAlign.Center, modifier = Modifier.padding(top = AppSpace.xs))
    }
}

/** Tab without a backend: large title and the "Scores need the backend" empty state (blank while the probe runs). */
@Composable
fun NoBackendTab(title: String, backend: Boolean?, action: (@Composable () -> Unit)? = null) = LargeTitleScaffold(title, action = action) {
    // A configured server that is down is not "set the URL": the scaffold's "Server unreachable" line says it.
    if (backend == false && !Api.unreachable.value) item { InsetCard { EmptyState(Icons.Rounded.CloudOff, "Scores need the backend", "Set the server URL and token in Settings.") } }
}

fun dayLabel(date: LocalDate): String = LocalDate.now().let { today ->
    when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))
    }
}

/** ‹ label ›: "Today", "Yesterday" or "Tue 5 Nov"; › is dead at today, ‹ at the 90-day floor. */
@Composable
fun DayPicker(date: LocalDate, onChange: (LocalDate) -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val today = LocalDate.now()
    @Composable
    fun Chevron(icon: ImageVector, name: String, to: LocalDate, enabled: Boolean) =
        Box(
            Modifier.size(44.dp).clip(AppShape.small).clickable(enabled = enabled) { haptic.tick(); onChange(to) },
            contentAlignment = Alignment.Center,
        ) { Icon(icon, name, tint = if (enabled) c.tint else c.secondaryLabel) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Chevron(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous day", date.minusDays(1), date.isAfter(today.minusDays(90)))
        Text(dayLabel(date), style = AppType.headline, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        Chevron(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next day", date.plusDays(1), date.isBefore(today))
    }
}

/** Card with a title above it (Heart, Activity). */
@Composable
internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        Text(title, style = AppType.title, modifier = Modifier.padding(start = AppSpace.xs))
        InsetCard(content = content)
    }
}

@Composable
internal fun Value(v: Double, unit: String, color: Color) {
    Text(
        buildAnnotatedString {
            append("%,d".format(v.roundToInt()))
            withStyle(SpanStyle(fontSize = 17.sp, color = AppTheme.colors.secondaryLabel)) { append(" $unit") }
        },
        style = AppType.largeTitle, modifier = Modifier.padding(start = AppSpace.l),
    )
}

/** iOS tinted button: tint text on a faint tint fill. */
@Composable
internal fun TintButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = AppTheme.colors
    Text(
        text, style = AppType.headline, color = c.tint, textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().clip(AppShape.small).background(c.tint.copy(alpha = 0.12f)).clickable(onClick = onClick).padding(vertical = AppSpace.m),
    )
}

/** Small chevron at the end of a row that expands: points right, turns down while [open]. */
@Composable
internal fun ExpandChevron(open: Boolean, modifier: Modifier = Modifier) {
    val turn by animateFloatAsState(if (open) 90f else 0f, if (LocalReduceMotion.current) snap() else spring(), label = "chevron")
    Icon(
        Icons.AutoMirrored.Rounded.KeyboardArrowRight, if (open) "Collapse" else "Expand", tint = AppTheme.colors.secondaryLabel,
        modifier = modifier.size(20.dp).graphicsLayer { rotationZ = turn },
    )
}
