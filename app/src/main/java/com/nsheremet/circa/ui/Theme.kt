package com.nsheremet.circa.ui

import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import android.content.Context
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Settings as SettingsIcon
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.contentColorFor
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.nsheremet.circa.Prefs.backdrop
import com.nsheremet.circa.Prefs.ownColors
import com.nsheremet.circa.Prefs.pureBlack
import com.nsheremet.circa.Prefs.themeMode
import com.nsheremet.circa.R
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.flow.first
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** One-file design system: Material 3 Expressive roles as tokens, type scale, shapes, spacing and the shared composables. */

/** The colour tokens the screens read, all taken from the roles of [s]; [glass] is false on the background None, where every surface is solid. */
@Immutable
class AppColors(s: ColorScheme, val glass: Boolean) {
    /** A tone of `primary`: 0 is the track fill, 1 is `primary` itself. */
    private val step = { t: Float -> lerp(s.surfaceContainerHighest, s.primary, t) }

    val background = s.surface
    /** The solid tone of dialogs and of whatever is mixed with a card; a card itself is drawn by [glass]. */
    val card = s.surfaceContainer
    val cardFill = if (glass) card.copy(alpha = 0.7f) else card
    val cardEdge = if (glass) s.outlineVariant else Color.Transparent
    val label = s.onSurface
    val secondaryLabel = s.onSurfaceVariant
    val separator = s.outlineVariant
    val tint = s.primary
    /** Text and icons on [tint]. */
    val onTint = s.onPrimary
    /** Faults only (sync failed, wrong input), never a low score. */
    val error = s.error
    /** Unfilled capsule segment. */
    val emptySegment = s.surfaceContainerHighest

    val sleep = s.primary
    val readiness = s.primary
    val activity = s.primary
    val heart = s.primary
    val breathe = s.primary
    val pill = s.primary
    val energy = s.primary

    /** Mood: the second series beside [energy]. */
    val mood = s.tertiary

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

    /** The regularity median band and the settling span on the heart chart. */
    val sleepBand = s.primary.copy(alpha = 0.15f)
    /** A change up or down is not a verdict: its sign or arrow says the direction. */
    val goodText = s.onSurface
    val badText = s.onSurface
    /** Launcher icon background (res ic_launcher bg), for the mark shown as the app icon. */
    val brandTile = Color(0xFF0B0B10)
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
internal var is24h = false

/** Clock pattern in the device's 12/24 h setting. */
fun clockFormat(): DateTimeFormatter = DateTimeFormatter.ofPattern(if (is24h) "HH:mm" else "h:mm a", Locale.getDefault())

/** Clock time of an epoch second. */
fun clock(epochS: Double): String = Instant.ofEpochSecond(epochS.toLong()).atZone(ZoneId.systemDefault()).format(clockFormat())

/** A LocalTime or a stored "HH:MM" (journal medication) in the device format; unparsable text is returned as is. */
fun clock(t: LocalTime): String = t.format(clockFormat())
/** A full hour on an axis, "06" or "6 AM" as the phone writes times; 24 is the end of the day. */
internal fun clockHour(h: Int): String = if (is24h) "%02d".format(h) else clock(LocalTime.of(h % 24, 0)).replace(":00", "")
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

private val LocalColors = staticCompositionLocalOf<AppColors> { error("AppColors outside AppTheme") }

/** True when the system animator scale is 0 (Settings > Accessibility > Remove animations). */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** The setting behind [LocalReduceMotion] as it is now. */
internal fun animationsOff(ctx: Context) = Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** Light selection tick for selection changes and measurement lock. */
fun HapticFeedback.tick() = performHapticFeedback(HapticFeedbackType.TextHandleMove)

/** Height of the tab bar the content scrolls under (App provides it). */
val LocalBottomBar = compositionLocalOf { 0.dp }

/** Opens Settings (App provides it); LargeTitleScaffold puts a gear on every screen without a back link. */
val LocalOpenSettings = compositionLocalOf<(() -> Unit)?> { null }

/** Opens Breathe (App provides it, only with the backend); Stress and the "I feel…" reply card use it. */
val LocalOpenBreathe = compositionLocalOf<(() -> Unit)?> { null }

/** Opens Trends, Charts, with the metric of that `/trends` key chosen (App provides it). */
val LocalOpenTrend = compositionLocalOf<(String) -> Unit> { {} }

/** Opens Reports, on the last finished week when true (App provides it). */
val LocalOpenReports = compositionLocalOf<(Boolean) -> Unit> { {} }

object AppTheme {
    val colors: AppColors @Composable get() = LocalColors.current
}

/** [dark] is the system's theme; the three theme settings in Prefs decide what is made of it, and a change shows at once. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = chooseScheme(dark, ctx.themeMode, ctx.ownColors, ctx.pureBlack) { if (it) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx) }
    is24h = DateFormat.is24HourFormat(ctx)
    val reduceMotion = remember { animationsOff(ctx) }
    MaterialExpressiveTheme(colorScheme = scheme, typography = AppTypography) {
        CompositionLocalProvider(
            LocalColors provides AppColors(scheme, BackdropKind.of(ctx.backdrop) != BackdropKind.None),
            LocalContentColor provides scheme.onSurface,
            LocalReduceMotion provides reduceMotion,
            content = content,
        )
    }
}

/** Separator between rows of a card; inside a [Group] the gap between rows does its work and it draws nothing. */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    if (!LocalInGroup.current) Box(modifier.fillMaxWidth().height(0.5.dp).background(AppTheme.colors.separator))
}

/** A pane of a card or a grouped row: the fill and a 1 dp edge inside it, two plain draws without a layer or a blur. */
internal fun DrawScope.pane(c: AppColors, shape: Shape, at: Offset = Offset.Zero, size: Size = this.size) = translate(at.x, at.y) {
    drawOutline(shape.createOutline(size, layoutDirection, this), c.cardFill)
    val line = 1.dp.toPx()
    if (c.glass && size.minDimension > line) translate(line / 2, line / 2) {
        drawOutline(shape.createOutline(Size(size.width - line, size.height - line), layoutDirection, this), c.cardEdge, style = Stroke(line))
    }
}

/** What a card stands on, for one that is not an [InsetCard] or a [Group]: use it in place of `clip(shape).background(card)`. */
@Composable
internal fun Modifier.glass(shape: Shape = AppShape.card): Modifier = AppTheme.colors.let { c -> clip(shape).drawBehind { pane(c, shape) } }

internal val BLUR_BEHIND = 10.dp

/** For the `properties` of every dialog: the page behind it is blurred where the phone can do that, else only dimmed. */
internal val GlassDialog = DialogProperties(blurBehindRadius = BLUR_BEHIND)

/** Rounded card: glass over the page's background, or solid on [color] when that is a container role, as the one emphasised card of a screen; its text follows. */
@Composable
fun InsetCard(modifier: Modifier = Modifier, color: Color = AppTheme.colors.card, content: @Composable ColumnScope.() -> Unit) {
    CompositionLocalProvider(LocalContentColor provides contentColorFor(color)) {
        val back = if (color == AppTheme.colors.card) Modifier.glass() else Modifier.clip(AppShape.card).background(color)
        Column(modifier.fillMaxWidth().then(back), content = content)
    }
}

/**
 * What a bar over scrolling content stands on: a tone above the cards', over a real blur of the content of [haze]. Without the blur (battery saver,
 * animations off, before API 32) the tone alone, and solid on the background None.
 */
@Composable
internal fun Modifier.barGlass(haze: HazeState, key: Any? = null): Modifier {
    val scheme = MaterialTheme.colorScheme
    val tone = scheme.surfaceContainerHighest
    val ctx = LocalContext.current
    // shortcut: battery saver is asked for when [key] changes only, listen to its broadcast if the blur then costs too much.
    val calm = remember(key) { still(ctx) }
    val style = remember(scheme) {
        HazeBlurStyle {
            blurRadius(20.dp)
            noiseFactor(0f)
            backgroundColor(scheme.surface) // or the sharp content shows through where the page is bare
            colorEffects(listOf(HazeColorEffect.tint(tone.copy(alpha = 0.75f))))
        }
    }
    return if (!AppTheme.colors.glass) background(tone)
    else if (calm || Build.VERSION.SDK_INT < 32) background(tone.copy(alpha = 0.95f))
    else hazeBlur(HazeInput.Sources(haze), style)
}

/** Every screen: a large title with an optional [subtitle] that collapses on scroll, a back arrow or the Settings gear; pull to refresh when [onRefresh] is set. The list runs under the collapsed title, which is then glass. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
@Composable
fun LargeTitleScaffold(
    title: String,
    back: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
    refreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    subtitle: String? = null,
    listState: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val open = LocalOpenSettings.current.takeIf { back == null }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val haze = rememberHazeState()
    // Written and read while the page is laid out, so collapsing the title composes nothing.
    val under = remember { mutableIntStateOf(0) } // the part of the list that lies under the collapsed title and the server line
    val lower = remember { mutableIntStateOf(0) } // how much lower the list stands while the title is large; that much of it is below the screen
    val density = LocalDensity.current
    val padding = LocalBottomBar.current.let { bar ->
        remember(density, bar) {
            object : PaddingValues {
                override fun calculateLeftPadding(layoutDirection: LayoutDirection) = AppSpace.l
                override fun calculateRightPadding(layoutDirection: LayoutDirection) = AppSpace.l
                override fun calculateTopPadding() = with(density) { under.intValue.toDp() } + AppSpace.s
                override fun calculateBottomPadding() = with(density) { lower.intValue.toDp() } + AppSpace.xl + bar
            }
        }
    }
    val stock = LocalBringIntoViewSpec.current
    val intoView = remember(stock, listState) {
        object : BringIntoViewSpec {
            // A field that got the focus has to come out from under the title. The rows inside the list ask here too and keep the stock answer.
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                if (containerSize.roundToInt() != listState.layoutInfo.viewportSize.height) return stock.calculateScrollDistance(offset, size, containerSize)
                return stock.calculateScrollDistance(offset - under.intValue, size, containerSize - under.intValue - lower.intValue)
            }
        }
    }
    val line = @Composable {
        // Above the list and not in it: the client writes these from its own threads, and an item that goes in the middle of a measure is a crash;
        // one that comes would also move the items under it, so that a text field loses what was typed.
        val stale = Api.stale.value?.let { ms ->
            val now = System.currentTimeMillis()
            val ago = if (now - ms < 60_000) "just now" else DateUtils.getRelativeTimeSpanString(ms, now, DateUtils.MINUTE_IN_MILLIS)
            "Showing data from $ago · ${Api.trouble.replaceFirstChar { it.lowercase() }}"
        } ?: Api.trouble.takeIf { Api.unreachable.value }
        Box {
            stale?.let { Text(it, style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(horizontal = AppSpace.l + AppSpace.xs, vertical = AppSpace.s)) }
        }
    }
    val list = @Composable {
        CompositionLocalProvider(LocalBringIntoViewSpec provides intoView) {
            LazyColumn(
                // Inside the pull box, so a pull first opens the title and only then refreshes.
                Modifier.fillMaxSize().hazeSource(haze).nestedScroll(scroll.nestedScrollConnection), listState,
                contentPadding = padding, verticalArrangement = Arrangement.spacedBy(AppSpace.xl), content = content,
            )
        }
    }
    val inset = TopAppBarDefaults.windowInsets
    Layout({
        LargeFlexibleTopAppBar(
            title = { Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            subtitle = subtitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            navigationIcon = { back?.let { IconButton(it) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } } },
            actions = {
                action?.invoke()
                open?.let { o ->
                    FilledTonalIconButton({ haptic.tick(); o() }, IconButtonDefaults.shapes(), Modifier.padding(end = AppSpace.s)) { Icon(Icons.Rounded.SettingsIcon, "Settings") }
                }
            },
            modifier = Modifier.semantics { isTraversalGroup = true; traversalIndex = -1f }, // read before what lies under it
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
            scrollBehavior = scroll,
        )
        line()
        // Clear until something lies under it; a tap on it does not reach the card below.
        TitleGlass(listState, haze)
        if (onRefresh == null) list() else {
            val pull = rememberPullToRefreshState()
            PullToRefreshBox(
                refreshing, onRefresh, Modifier.fillMaxSize(), state = pull,
                indicator = { PullToRefreshDefaults.Indicator(pull, refreshing, Modifier.align(Alignment.TopCenter).offset { IntOffset(0, under.intValue) }, containerColor = c.card, color = c.tint) },
            ) { list() }
        }
    }, Modifier.fillMaxSize()) { (barM, lineM, glassM, listM), c ->
        val bar = barM.measure(c.copy(minHeight = 0))
        val server = lineM.measure(c.copy(minHeight = 0))
        val glass = glassM.measure(Constraints.fixed(c.maxWidth, bar.height + server.height))
        val small = TopAppBarDefaults.LargeAppBarCollapsedHeight.roundToPx() + inset.getTop(this)
        under.intValue = small + server.height
        lower.intValue = bar.height - small
        val page = listM.measure(c)
        layout(c.maxWidth, c.maxHeight) {
            page.place(0, bar.height - small)
            glass.place(0, 0)
            bar.place(0, 0)
            server.place(0, bar.height)
        }
    }
}

/** Behind the title: clear until the list has scrolled under it. A tap on it does not reach the card below. */
@Composable
private fun TitleGlass(list: LazyListState, haze: HazeState) = Box(Modifier.pointerInput(Unit) {}) {
    if (list.canScrollBackward) Box(Modifier.fillMaxSize().barGlass(haze))
}

/** No-data content for a card: an icon in a 56 dp circle, a title and one line, centred. */
@Composable
fun EmptyState(icon: ImageVector, title: String, line: String) {
    val c = AppTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = AppSpace.xl, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LeadIcon(icon, 56.dp)
        Text(title, style = AppType.headline, textAlign = TextAlign.Center, modifier = Modifier.padding(top = AppSpace.m))
        Text(line, style = AppType.subhead, color = c.secondaryLabel, textAlign = TextAlign.Center, modifier = Modifier.padding(top = AppSpace.xs))
    }
}

/** The one loading look: the open ring's gap travels round it once. */
@Composable
internal fun Loading() = Box(Modifier.fillMaxWidth().padding(vertical = AppSpace.m), contentAlignment = Alignment.Center) {
    ScoreRing(0f, Modifier.size(56.dp), RingState.LOADING, label = "Loading")
}

/** [Loading] as a page's item; empty once the server is known to be unreachable, as the scaffold's line says that. Only an item's own content may read [Api]'s states: the number of items must not depend on them. */
internal fun LazyListScope.loading() = item { if (!Api.unreachable.value) Loading() }

/** Tab without a backend: large title and the "Scores need the backend" empty state ([loading] while the probe runs). */
@Composable
fun NoBackendTab(title: String, backend: Boolean?, action: (@Composable () -> Unit)? = null) = LargeTitleScaffold(title, action = action) {
    // A configured server that is down is not "set the URL": the scaffold's "Server unreachable" line says it.
    if (backend == null) loading()
    else if (!backend) item { if (!Api.unreachable.value) InsetCard { EmptyState(Icons.Rounded.CloudOff, "Scores need the backend", "Set the server URL and token in Settings.") } }
}

fun dayLabel(date: LocalDate): String = LocalDate.now().let { today ->
    when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))
    }
}

/** The day scores of [metric] (a `/trends` key) as far back as [DayPicker] goes; empty until they arrive, read again after each pull to refresh. */
@Composable
internal fun dayScores(metric: String, refreshing: Boolean = false): Map<LocalDate, Int> {
    val ctx = LocalContext.current
    var scores by remember { mutableStateOf(emptyMap<LocalDate, Int>()) }
    LoadWhenShown(refreshing) {
        if (!refreshing) trend(Api.trends(ctx, metric, DAYS_BACK + 1))?.let { t -> scores = t.value.associate { (x, v) -> t.first.plusDays(x.toLong()) to v.roundToInt() } }
    }
    return scores
}

private const val DAYS_BACK = 90

/** The day strip: seven days up to [today] as open rings with their [scores] inside, older ones by scrolling back; [score] names the score for TalkBack. */
@Composable
internal fun DayPicker(date: LocalDate, scores: Map<LocalDate, Int>, score: String, today: LocalDate = LocalDate.now(), onChange: (LocalDate) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val reduce = LocalReduceMotion.current
    val back = ChronoUnit.DAYS.between(date, today).toInt().coerceIn(0, DAYS_BACK)
    val middle = (back - 3).coerceAtLeast(0) // the first day on the right when the chosen one stands in the middle
    val list = rememberLazyListState(if (back > 6) middle else 0)
    LaunchedEffect(date) {
        snapshotFlow { list.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }.let { l ->
            if (l.visibleItemsInfo.any { it.index == back && it.offset >= 0 && it.offset + it.size <= l.viewportEndOffset }) return@LaunchedEffect
        }
        if (reduce) list.scrollToItem(middle) else list.animateScrollToItem(middle)
    }
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // Whole pixels, and a row of exactly seven of them: no part of an eighth day, at any width. It comes to rest on a whole day.
        val slot = with(LocalDensity.current) { (constraints.maxWidth / 7).toDp() }
        LazyRow(Modifier.width(slot * 7).selectableGroup(), list, reverseLayout = true, flingBehavior = rememberSnapFlingBehavior(list, SnapPosition.Start)) {
            items(DAYS_BACK + 1) { i ->
                val day = today.minusDays(i.toLong())
                val selected = day == date
                val value = scores[day]
                val spoken = day.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())) + if (value == null) ", no $score score" else ", $score score about $value"
                Column(
                    Modifier.width(slot).clip(CircleShape)
                        .selectable(selected, role = Role.Tab) { if (!selected) { haptic.tick(); onChange(day) } }
                        .semantics { contentDescription = spoken }
                        .padding(horizontal = 3.dp)
                        .background(if (selected) scheme.secondaryContainer else Color.Transparent, CircleShape)
                        .padding(top = AppSpace.s, bottom = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(AppSpace.xs),
                ) {
                    // Only today carries the dot; the stroke of a finished day runs up to its value.
                    val state = if (value == null) RingState.EMPTY else if (i == 0) RingState.SOLID else RingState.PROGRESS
                    ScoreRing((value ?: 0) / 100f, Modifier.size(32.dp), state, animate = false) {
                        Text(
                            value?.toString() ?: "–", Modifier.clearAndSetSemantics {}, style = AppType.tab, maxLines = 1,
                            fontSize = with(LocalDensity.current) { minOf(AppType.tab.fontSize.toPx(), 12.dp.toPx()).toSp() }, // the ring does not grow with the font
                            color = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
                        )
                    }
                    Text(
                        day.format(DateTimeFormatter.ofPattern(if (i < 7) "EEE" else "d MMM", Locale.getDefault())),
                        Modifier.clearAndSetSemantics {}, style = AppType.tab, maxLines = 1,
                        autoSize = TextAutoSize.StepBased(7.sp, AppType.tab.fontSize, 0.5.sp), // a date fits the pill at a large font too
                        fontWeight = if (selected) FontWeight.SemiBold else null,
                        color = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** A group's title, in primary above it, with an optional small [note] on the right. */
@Composable
internal fun SectionTitle(title: String, note: String? = null, said: String? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = AppSpace.xs), horizontalArrangement = Arrangement.spacedBy(AppSpace.m)) {
        Text(
            title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = AppTheme.colors.tint,
            modifier = Modifier.weight(1f).alignByBaseline().semantics { heading(); if (said != null) contentDescription = said },
        )
        if (note != null) Text(note, style = AppType.footnote, color = AppTheme.colors.secondaryLabel, modifier = Modifier.alignByBaseline())
    }
}

/** Card with a title above it, which a screen reader reads as [said]. */
@Composable
internal fun Section(title: String, note: String? = null, said: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        SectionTitle(title, note, said)
        InsetCard(content = content)
    }
}

/** Full-width tonal button; [main] fills it, for the one main action of a screen. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TintButton(text: String, modifier: Modifier = Modifier, main: Boolean = false, onClick: () -> Unit) {
    val size = modifier.fillMaxWidth().heightIn(min = 48.dp)
    val label = @Composable { Text(text, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
    if (main) Button(onClick, ButtonDefaults.shapes(), size) { label() } else FilledTonalButton(onClick, ButtonDefaults.shapes(), size) { label() }
}

/** How long a part takes to open in place, with its chevron. */
internal const val OPENING_MS = 180

/** Small chevron at the end of a row that expands: points down, turns up while [open]; at once when [still]. */
@Composable
internal fun ExpandChevron(open: Boolean, modifier: Modifier = Modifier, still: Boolean = LocalReduceMotion.current) {
    val turn by animateFloatAsState(if (open) 180f else 0f, if (still) snap() else tween(OPENING_MS), label = "chevron")
    Icon(
        Icons.Rounded.KeyboardArrowDown, if (open) "Collapse" else "Expand", tint = AppTheme.colors.secondaryLabel,
        modifier = modifier.size(20.dp).graphicsLayer { rotationZ = turn },
    )
}
