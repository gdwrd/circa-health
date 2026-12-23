package com.nsheremet.circa.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The chart kit (DESIGN.md, "Charts"). A [Plot] is one or more [Panel]s over one shared x axis; each panel draws its data with
 * the marks of [PanelScope]. x is a fraction of the axis from 0 to 1 everywhere. All is drawn in the first frame and nothing moves.
 */

// ---- Tokens ----

/** What a mark is painted with; [NIGHT] is time that is not counted, [OFF] is time that was not measured (a dashed edge, no fill). */
internal enum class Tone { PRIMARY, PALE, TERTIARY, OUTLINE, NIGHT, OFF }

/** `primary` mixed half with the card: everything on a chart that is not the one thing to look at. */
internal val ColorScheme.pale: Color get() = lerp(surfaceContainer, primary, 0.5f)

internal fun ColorScheme.of(tone: Tone): Color = when (tone) {
    Tone.PRIMARY -> primary
    Tone.PALE -> pale
    Tone.TERTIARY -> tertiary
    Tone.OUTLINE, Tone.OFF -> outline
    Tone.NIGHT -> outlineVariant
}

/** Text inside a block of [tone]; null where no role reads at 4.5:1 in both themes, so that the word goes under the block. */
private fun ColorScheme.on(tone: Tone): Color? = when (tone) {
    Tone.PRIMARY -> onPrimary
    Tone.TERTIARY -> onTertiary
    Tone.NIGHT -> onSurface
    Tone.OFF -> onSurfaceVariant
    Tone.PALE, Tone.OUTLINE -> null
}

// ---- Data ----

/** A value at [x]; without a [y] it is missing, and a line breaks there. */
internal class At(val x: Float, val y: Double?)

/** A word on the x axis. */
internal class Tick(val x: Float, val text: String)

/** A word beside a panel at the height [y]; a line break is allowed ("need\n7:30"). */
internal class YLabel(val y: Double, val text: String)

/** A vertical line through all panels with its word above them: dashed for a usual time, solid `primary` for [now]. */
internal class VLine(val x: Float, val text: String, val now: Boolean = false)

/** What the line above the plot says for the chosen place, and where the guide stands; without an [x] there is no guide. */
internal class Reading(val x: Float?, val text: String)

/** A stretch of time on lane [lane] (0 is the top one), [lanes] lanes high. */
internal class Block(val from: Float, val to: Float, val tone: Tone, val word: String = "", val lane: Int = 0, val lanes: Int = 1)

/** One capsule from [lo] to [hi]. */
internal class Span(val x: Float, val lo: Double, val hi: Double, val tone: Tone = Tone.PRIMARY)

/** A dot with its word on a rail. */
internal class Mark(val x: Float, val text: String, val tone: Tone = Tone.PRIMARY, val hollow: Boolean = false)

/**
 * The y axis of a panel. [left] are the words in the left margin, with a gridline each when [grid]; [right] stand in the right margin
 * (a lane's total). [refs] are dashed reference lines, named in the right margin. [above] and [under] keep room for one line of labels.
 */
internal class Scale(
    val lo: Double = 0.0, val hi: Double = 1.0, val left: List<YLabel> = emptyList(), val right: List<YLabel> = emptyList(),
    val refs: List<YLabel> = emptyList(), val grid: Boolean = false, val above: Boolean = true, val under: Boolean = true,
)

/** One row of a [Plot]; [height] is that of the drawing itself, without the room for labels. */
internal class Panel(val height: Dp, val scale: Scale, val draw: PanelScope.() -> Unit)

/** Three or four labelled round gridlines round [values] and [refs]; [zero] for columns. */
internal fun valueScale(
    values: List<Double?>, zero: Boolean = false, minutes: Boolean = false, refs: List<YLabel> = emptyList(), format: (Double) -> String = ::whole,
): Scale {
    val all = values.filterNotNull() + refs.map { it.y }
    if (all.isEmpty()) return Scale()
    val (lo, hi, step) = roundTicks(all, zero, minutes)
    val n = ((hi - lo) / step).roundToInt()
    val marks = (0..n step if (n == 4) 2 else 1).map { lo + it * step }
    // Half steps would otherwise read as the same whole number twice.
    val text: (Double) -> String = if (step < 1) { v -> "%.1f".format(v) } else format
    return Scale(lo, hi, marks.map { YLabel(it, text(it)) }, refs = refs, grid = true, under = !zero)
}

/** Named lanes for blocks, the first on top, with an optional total at the right end of each; [under] keeps a line for words that do not fit. */
internal fun laneScale(names: List<String>, totals: List<String> = emptyList(), under: Boolean = false): Scale {
    fun at(i: Int, text: String) = YLabel(names.size - i - 0.5, text)
    return Scale(0.0, names.size.toDouble(), names.mapIndexed(::at), totals.mapIndexed(::at), above = false, under = under)
}

/** The middle of place [i] of [n] equal places, such as days. */
internal fun slot(i: Int, n: Int): Float = (i + 0.5f) / n

/** One value per day, each in the middle of its day. */
internal fun slots(values: List<Double?>): List<At> = values.mapIndexed { i, v -> At(slot(i, values.size), v) }

/** 00, 06, 12, 18, 24, or 12 AM, 6 AM, … as the phone writes times. */
internal val DayTicks get() = (0..4).map { Tick(it / 4f, clockHour(it * 6)) }

/** The first and the last of [days] days and two between them. */
internal fun dateTicks(first: LocalDate, days: Int): List<Tick> {
    val format = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    return listOf(0, (days - 1) / 3, (days - 1) * 2 / 3, days - 1).distinct().map { Tick(slot(it, days), first.plusDays(it.toLong()).format(format)) }
}

/** The real start and end of a night of [minutes] minutes from [start], and the even hours between them. */
internal fun nightTicks(start: LocalTime, minutes: Int): List<Tick> {
    val from = start.hour * 60 + start.minute
    val even = ((from / 120 + 1) * 120 until from + minutes step 120).map { Tick((it - from) / minutes.toFloat(), clockHour(it / 60 % 24)) }
    return listOf(Tick(0f, clock(start))) + even + Tick(1f, clock(start.plusMinutes(minutes.toLong())))
}

/** The mean of each day and the six before it, null with fewer than 4 values among them. */
internal fun average7(values: List<Double?>): List<Double?> = values.indices.map { i ->
    values.subList(maxOf(0, i - 6), i + 1).filterNotNull().takeIf { it.size >= 4 }?.average()
}

/** The index of the point with a value nearest to [x]; null when there is none. */
internal fun nearest(points: List<At>, x: Float): Int? = points.indices.filter { points[it].y != null }.minByOrNull { abs(points[it].x - x) }

// ---- Placing words ----

/** A drawn line that words keep clear of, through [points], [half] px to each side. */
internal class Trace(val points: List<Offset>, val half: Float)

/** Whether the straight piece from [a] to [b] touches [r]. */
private fun crosses(a: Offset, b: Offset, r: Rect): Boolean {
    if (maxOf(a.x, b.x) < r.left || minOf(a.x, b.x) > r.right || maxOf(a.y, b.y) < r.top || minOf(a.y, b.y) > r.bottom) return false
    fun side(x: Float, y: Float) = (b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x)
    val corners = floatArrayOf(side(r.left, r.top), side(r.right, r.top), side(r.left, r.bottom), side(r.right, r.bottom))
    return corners.any { it <= 0 } && corners.any { it >= 0 }
}

/**
 * The one rule for a word on a plot: where a word of [size] stands for the point [at], [gap] px from it. It tries above and below (below first with
 * [below]), centred and then moved sideways by [reach] at most, then beside the point. The first place wins that stays inside [bounds] and [margin] px clear
 * of every box and line drawn; null when there is none, and then the word is left out. All in px.
 */
internal fun place(
    size: Size, at: Offset, gap: Float, margin: Float, bounds: Rect, boxes: List<Rect>, traces: List<Trace> = emptyList(),
    below: Boolean = false, reach: Float = size.width / 2 + gap,
): Rect? {
    val rows = listOf(at.y - gap - size.height, at.y + gap).let { if (below) it.reversed() else it }
    val centre = at.x - size.width / 2
    val columns = (listOf(0f, size.width / 2, -size.width / 2, reach, -reach).map { centre + it } + boxes.flatMap { listOf(it.right + margin, it.left - margin - size.width) })
        .map { it.coerceIn(bounds.left, maxOf(bounds.left, bounds.right - size.width)) }
        .filter { abs(it - centre) <= reach + 0.5f }.distinct().sortedBy { abs(it - centre) }
    val beside = listOf(at.x + gap, at.x - gap - size.width).map { Offset(it, at.y - size.height / 2) }
    return (rows.flatMap { y -> columns.map { Offset(it, y) } } + beside).map { Rect(it, size) }.firstOrNull { r ->
        r.left >= bounds.left - 0.5f && r.right <= bounds.right + 0.5f && r.top >= bounds.top - 0.5f && r.bottom <= bounds.bottom + 0.5f &&
            r.inflate(margin - 0.5f).let { clear -> boxes.none(clear::overlaps) } &&
            traces.none { t -> r.inflate(margin + t.half - 0.5f).let { clear -> t.points.size == 1 && clear.contains(t.points[0]) || (1..t.points.lastIndex).any { crosses(t.points[it - 1], t.points[it], clear) } } }
    }
}

/**
 * The left edges of words that all stay, [items] being their centres and widths in order: each as near to its centre as the others allow,
 * [gap] apart and between [from] and [to]. Null when they are too long together.
 */
internal fun spread(items: List<Pair<Float, Float>>, from: Float, to: Float, gap: Float): List<Float>? {
    // Without the words before it, each word's place may only grow; neighbours that would touch share the mean of their places.
    val before = items.runningFold(0f) { sum, it -> sum + it.second + gap }
    if (before.last() - gap > to - from) return null
    val groups = mutableListOf<List<Float>>()
    items.forEachIndexed { i, (centre, w) ->
        var group = listOf(centre - w / 2 - before[i])
        while (groups.isNotEmpty() && groups.last().average() > group.average()) group = groups.removeAt(groups.lastIndex) + group
        groups += group
    }
    val most = to - (before.last() - gap)
    return groups.flatMap { g -> g.map { g.average().toFloat().coerceIn(from, maxOf(from, most)) } }.mapIndexed { i, z -> z + before[i] }
}

/** The left edges of words in one row, [items] being their centres and widths: the first and the last win, one that would touch another is null. */
internal fun fitRow(items: List<Pair<Float, Float>>, width: Float, gap: Float): List<Float?> {
    val out = arrayOfNulls<Float>(items.size)
    (listOf(0, items.lastIndex) + items.indices).distinct().filter { it in items.indices }.forEach { i ->
        val (centre, w) = items[i]
        val left = (centre - w / 2).coerceIn(0f, maxOf(0f, width - w))
        if (items.indices.none { j -> out[j]?.let { left < it + items[j].second + gap && it < left + w + gap } == true }) out[i] = left
    }
    return out.toList()
}

/** What is left of a line from [from] to [to] when it stops at each of [stops]. */
internal fun pieces(from: Float, to: Float, stops: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
    var at = from
    return (stops.sortedBy { it.first } + (to to to)).mapNotNull { (stop, next) ->
        (at to stop).takeIf { stop > at }.also { at = maxOf(at, next) }
    }
}

/** What is left of a level line at [y] from [from] to [to] that stops [margin] px short of each of [words] it would run through. */
internal fun besideWords(y: Float, from: Float, to: Float, words: List<Rect>, margin: Float) =
    pieces(from, to, words.filter { y in it.top..it.bottom }.map { it.left - margin to it.right + margin })

// ---- The plot ----

/** The words of a panel with the place each got; they are placed once for the data and the size, never on every frame. */
private typealias Placed = List<Pair<TextLayoutResult, Rect>>

/** The style of the words by the data and of the line of a reading. */
internal val directStyle: TextStyle @Composable get() = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")

/** The space between two words that share the row over a [PanelScope.rail]. */
internal val RAIL_GAP = 8.dp

/** The measured text of a plot: [axis] style for the margins, [direct] for words by the data. */
internal class PlotText(val measurer: TextMeasurer, private val axis: TextStyle, private val direct: TextStyle) {
    fun axis(text: String) = measurer.measure(text, axis)
    fun direct(text: String) = measurer.measure(text, direct)
    /** Wrapped to [width] px. */
    fun direct(text: String, width: Int) = measurer.measure(text, direct.copy(textAlign = TextAlign.Center), constraints = Constraints(maxWidth = width))
}

/** Where everything stands, in px: the margins, the room for one line of labels, the top and bottom of each drawing, and the whole height. */
private class Frame(val left: Float, val right: Float, val line: Float, val areas: List<Pair<Float, Float>>, val height: Float) {
    val top = areas.first().first
    val bottom = areas.last().second
    fun x(px: Float, width: Float) = ((px - left) / (width - left - right)).coerceIn(0f, 1f)
    fun y(py: Float) = ((py - top) / (bottom - top)).coerceIn(0f, 1f)
}

/**
 * A chart: [panels] under each other on one x axis with [ticks], read out as [spoken] and one element for TalkBack.
 * With [read] the whole plot answers a tap or a horizontal drag: it gets the place as fractions (x along the axis, y down all panels),
 * and what it returns is shown in a fixed line above the plot. That line says [rest] until a place is chosen; the same place tapped
 * again clears it. Without a [rest] that line is the only space under the title, whose own space it takes: whatever stands above the plot keeps 16 dp free
 * below its words. [onTap] is called as well, for a tap only.
 */
@Composable
internal fun Plot(
    spoken: String, panels: List<Panel>, ticks: List<Tick>, modifier: Modifier = Modifier, lines: List<VLine> = emptyList(),
    rest: String = "", read: ((x: Float, y: Float) -> Reading?)? = null, onTap: ((x: Float) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(64)
    val direct = directStyle
    val text = remember(measurer, scheme, direct) {
        PlotText(measurer, AppType.tab.copy(color = scheme.onSurfaceVariant), direct.copy(color = scheme.onSurface))
    }
    val frame = remember(panels, ticks, lines, text, density) {
        with(density) {
            fun margin(words: List<YLabel>) = words.maxOfOrNull { text.axis(it.text).size.width + 6.dp.toPx() } ?: 0f
            val row = text.axis("0").size.height
            val label = text.direct("0").size.height + 10.dp.toPx() // the ring of a mark and the space round its word
            // Half of a gridline's word stands over the first line and under the last.
            fun over(s: Scale) = if (s.grid && !s.above) row / 2f else 0f
            fun below(s: Scale) = if (s.grid && !s.under) row / 2f else 0f
            var y = (if (lines.isEmpty()) 0f else row + 2.dp.toPx()) + over(panels.first().scale)
            val areas = panels.mapIndexed { i, p ->
                if (i > 0) y += maxOf(8.dp.toPx(), below(panels[i - 1].scale) + over(p.scale))
                if (p.scale.above) y += label
                val top = y
                y += p.height.toPx()
                val bottom = y
                if (p.scale.under) y += label
                top to bottom
            }
            y += if (ticks.isNotEmpty()) maxOf(4.dp.toPx(), below(panels.last().scale)) + row else below(panels.last().scale)
            Frame(panels.maxOf { margin(it.scale.left) }, panels.maxOf { margin(it.scale.right + it.scale.refs) }, label, areas, y)
        }
    }
    val placed = remember(frame) { mutableMapOf<Size, List<Placed>>() }
    var reading by remember(spoken) { mutableStateOf<Reading?>(null) }
    val haptic = LocalHapticFeedback.current
    fun show(r: Reading?) {
        if (r?.text != reading?.text) haptic.tick()
        reading = r
    }
    val now by rememberUpdatedState(Triple(frame, read, onTap))
    val touch = if (read == null) Modifier else Modifier.pointerInput(spoken) {
        detectTapGestures { p ->
            val (f, r, tap) = now
            val x = f.x(p.x, size.width.toFloat())
            show(r?.invoke(x, f.y(p.y)).takeIf { it?.text != reading?.text })
            tap?.invoke(x)
        }
    }.pointerInput(spoken) {
        // Only a sideways drag is taken, so the page still scrolls when the finger starts on a chart.
        detectHorizontalDragGestures { change, _ ->
            val (f, r) = now
            r?.invoke(f.x(change.position.x, size.width.toFloat()), f.y(change.position.y))?.let(::show)
        }
    }
    Column((if (read != null && rest.isEmpty()) Modifier.intoSpaceAbove() else Modifier).then(modifier).fillMaxWidth().clearAndSetSemantics { contentDescription = spoken; reading?.let { stateDescription = it.text } }) {
        if (read != null || rest.isNotEmpty()) Box(Modifier.padding(bottom = AppSpace.xs)) {
            // It keeps its room under a reading, so the plot does not move. At a large font a reading may need two lines.
            val rows = if (density.fontScale > LARGE_FONT) 2 else 1
            Text(
                buildAnnotatedString {
                    append(rest)
                    rest.indexOf('●').let { if (it >= 0) addStyle(SpanStyle(scheme.tertiary), it, it + 1) }
                },
                Modifier.alpha(if (reading == null) 1f else 0f), style = direct, color = scheme.onSurfaceVariant, minLines = rows,
            )
            reading?.let { Text(it.text, style = direct, color = scheme.onSurface, maxLines = rows, overflow = TextOverflow.Ellipsis) }
        }
        Box(Modifier.fillMaxWidth().height(with(density) { frame.height.toDp() }).then(touch)) {
            Canvas(Modifier.matchParentSize()) {
                val right = size.width - frame.right
                fun px(x: Float) = frame.left + x * (right - frame.left)
                fun row(words: List<Pair<Float, TextLayoutResult>>, y: Float): Placed =
                    fitRow(words.map { (x, t) -> px(x) to t.size.width.toFloat() }, size.width, 6.dp.toPx())
                        .mapIndexedNotNull { i, left -> left?.let { words[i].second to Rect(Offset(it, y), words[i].second.size.toSize()) } }
                val floor = size.height - if (ticks.isEmpty()) 0 else text.axis("0").size.height
                val names = row(lines.map { it.x to text.axis(it.text) }, 0f)
                fun DrawScope.panels(upright: List<Rect>, kept: List<Placed>?) = panels.mapIndexed { i, p ->
                    val (top, bottom) = frame.areas[i]
                    val area = Rect(frame.left, top, right, bottom)
                    val bounds = Rect(area.left, if (p.scale.above) top - frame.line else top, right, if (p.scale.under) bottom + frame.line else bottom)
                    PanelScope(this, area, bounds, p.scale, scheme, text, upright, kept?.get(i), floor).apply { frame(p.draw) }
                }
                // The gridlines lie under the data and stop for words that are known only after it, so new data or a new size is drawn once to nowhere.
                val kept = placed[size] ?: run {
                    val upright = names.map { it.second } + lines.map { l -> px(l.x).let { Rect(it - 0.5.dp.toPx(), 0f, it + 0.5.dp.toPx(), frame.height) } } // down past the words under a strip: none reaches into the time ahead
                    lateinit var found: List<Placed>
                    CanvasDrawScope().draw(this, layoutDirection, androidx.compose.ui.graphics.Canvas(ImageBitmap(1, 1)), size) { found = panels(upright, null).map { it.words } }
                    placed.clear()
                    found.also { placed[size] = it }
                }
                val scopes = panels(emptyList(), kept)
                val words = scopes.flatMap { it.inside + it.words.map { w -> w.second } }
                lines.forEach { l ->
                    val x = px(l.x)
                    val stops = words.filter { x > it.left - CLEAR.toPx() && x < it.right + CLEAR.toPx() }.map { it.top to it.bottom }
                    pieces(text.axis("0").size.height + 2.dp.toPx(), frame.bottom, stops).forEach { (a, b) ->
                        drawLine(if (l.now) scheme.primary else scheme.outline, Offset(x, a), Offset(x, b), 1.dp.toPx(), pathEffect = if (l.now) null else dashes())
                    }
                }
                (names + row(ticks.map { it.x to text.axis(it.text) }, floor)).forEach { (t, r) -> drawText(t, topLeft = r.topLeft) }
            }
            // Its own layer, so that a drag redraws the guide and not the chart.
            Canvas(Modifier.matchParentSize().graphicsLayer()) {
                val x = reading?.x ?: return@Canvas
                val px = frame.left + x * (size.width - frame.left - frame.right)
                drawLine(scheme.outline, Offset(px, frame.top), Offset(px, frame.bottom), 1.dp.toPx())
            }
        }
    }
}

/** One sentence in the place of a plot that has nothing to show. */
@Composable
internal fun EmptyPlot(sentence: String, modifier: Modifier = Modifier) =
    Text(sentence, modifier.fillMaxWidth(), style = AppType.subhead, color = MaterialTheme.colorScheme.onSurfaceVariant)

// ---- Drawing in a panel ----

/** The space round every word on a plot. */
private val CLEAR = 4.dp

/**
 * The empty line of a reading reaches up into the space a title keeps below it, so that it is the only space between the two. The title's 16 dp leave
 * 4 dp free above it at every font size, and so does an opened part; a [BandRow] ends 12 dp below its words, so there it follows them directly.
 */
private fun Modifier.intoSpaceAbove() = layout { child, limits ->
    val p = child.measure(limits)
    val up = AppSpace.m.roundToPx()
    layout(p.width, p.height - up) { p.place(0, -up) }
}

/** The top of a word [height] px high beside the plot at the height [y]: centred on it, but inside the plot and not down among the words of the x axis, which begin at [floor]. */
internal fun besideTop(y: Float, height: Float, floor: Float): Float = (y - height / 2).coerceIn(0f, maxOf(0f, floor - height))

private fun DrawScope.dashes() = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))

/** What a word was asked for: the arguments of [place]. */
private class Ask(val text: TextLayoutResult, val at: Offset, val gap: Float, val below: Boolean, val bounds: Rect, val reach: Float?)

/**
 * A [DrawScope] that knows its panel: [x] and [y] turn data into px inside [area]. [label] and [mark] only ask for a word: it is placed by [place] once
 * all of the panel is drawn, clear of everything the marks of this kit drew. [kept] are the words placed for the same data and size: null in the pass
 * that finds them. The words of the x axis begin at [floor].
 */
internal class PanelScope(
    draw: DrawScope, val area: Rect, private val bounds: Rect, val scale: Scale, val colors: ColorScheme, private val texts: PlotText,
    upright: List<Rect>, private val kept: List<Pair<TextLayoutResult, Rect>>?, private val floor: Float,
) : DrawScope by draw {
    private val boxes = upright.toMutableList()
    private val traces = mutableListOf<Trace>()
    private val asks = mutableListOf<Ask>()
    /** The words by the data, placed. */
    internal var words = kept.orEmpty()
        private set
    /** Where words stand in their blocks. */
    internal val inside = mutableListOf<Rect>()

    private fun box(r: Rect) { if (kept == null) boxes += r }
    private fun trace(points: List<Offset>, half: Float) { if (kept == null) traces += Trace(points, half) }

    fun x(f: Float): Float = area.left + f * area.width
    fun y(v: Double): Float = area.bottom - ((v - scale.lo) / (scale.hi - scale.lo)).toFloat() * area.height

    /** Writes [word] by the point ([x], [y]) in px, clear of what stands there with the radius [r]; the first caller gets the best place, a word without a free place is left out. */
    fun label(word: String, x: Float, y: Float, r: Dp = 0.dp, below: Boolean = false) {
        if (kept == null) asks += Ask(texts.direct(word), Offset(x, y), (r + CLEAR).toPx(), below, bounds, null)
    }

    /** The mark of a point on a line, a ring open to the card, with its number ([word]) beside it. */
    fun mark(word: String, x: Float, y: Float, below: Boolean = false) {
        val at = Offset(x, y)
        drawCircle(colors.surfaceContainer, 4.dp.toPx(), at)
        drawCircle(colors.primary, 4.dp.toPx(), at, style = Stroke(2.dp.toPx()))
        box(Rect(at, 5.dp.toPx()))
        label(word, x, y, 5.dp, below)
    }

    /** Gridlines and margins, then the data, then the reference lines. Both kinds of line are no obstacle to a word and stop for it. */
    internal fun frame(draw: PanelScope.() -> Unit) {
        val gap = 6.dp.toPx()
        fun level(l: YLabel, color: Color, width: Dp, effect: PathEffect? = null) = y(l.y).let { at ->
            besideWords(at, area.left, area.right, words.map { it.second }, CLEAR.toPx()).forEach { (a, b) -> drawLine(color, Offset(a, at), Offset(b, at), width.toPx(), pathEffect = effect) }
        }
        if (scale.grid) scale.left.forEach { level(it, colors.outlineVariant, 0.5.dp) }
        fun beside(l: YLabel, right: Boolean) {
            val t = texts.axis(l.text)
            drawText(t, topLeft = Offset(if (right) area.right + gap else area.left - gap - t.size.width, besideTop(y(l.y), t.size.height.toFloat(), floor)))
        }
        scale.left.forEach { beside(it, false) }
        (scale.right + scale.refs).forEach { beside(it, true) }
        draw()
        if (kept == null) words = buildList {
            asks.forEach { a ->
                val size = a.text.size.toSize()
                place(size, a.at, a.gap, CLEAR.toPx(), a.bounds, boxes, traces, a.below, a.reach ?: (size.width / 2 + a.gap))?.let {
                    add(a.text to it)
                    // Two names in one row under a strip stand further apart than two words of a sentence.
                    boxes += if (a.reach == null) it else Rect(it.left - CLEAR.toPx(), it.top, it.right + CLEAR.toPx(), it.bottom)
                }
            }
        }
        words.forEach { (t, r) -> drawText(t, topLeft = r.topLeft) }
        scale.refs.forEach { level(it, colors.outline, 1.dp, dashes()) }
    }

    /**
     * Columns from zero, one per value; [slots] is how many places the axis has, so that hours still to come stay empty. [chosen] is `primary`
     * and the others pale. A missing value is a "–" among up to 7 places and a dashed baseline among more. [outside] get a dot above them.
     */
    fun columns(values: List<Double?>, chosen: Int? = null, slots: Int = values.size, outside: Set<Int> = emptySet(), text: (Int) -> String? = { null }) {
        val place = area.width / slots
        val w = minOf(place * 0.64f, 28.dp.toPx())
        val base = area.bottom
        values.forEachIndexed { i, v ->
            val mid = x(slot(i, slots))
            if (v == null && slots > 7) drawLine(colors.outline, Offset(mid - place / 2, base), Offset(mid + place / 2, base), 1.dp.toPx(), pathEffect = dashes())
            if (v != null && v > 0) {
                val r = CornerRadius(minOf(3.dp.toPx(), w / 2, base - y(v)))
                drawPath(Path().apply { addRoundRect(RoundRect(Rect(mid - w / 2, y(v), mid + w / 2, base), r, r)) }, if (i == chosen) colors.primary else colors.pale)
                box(Rect(mid - w / 2, y(v), mid + w / 2, base))
            }
            if (v != null && i in outside) Offset(mid, y(v) - 7.dp.toPx()).let { drawCircle(colors.tertiary, 3.5.dp.toPx(), it); box(Rect(it, 3.5.dp.toPx())) }
        }
        // The chosen one's words first, so that at a large font it is another's that gives way.
        (listOfNotNull(chosen) + values.indices).distinct().filter { it in values.indices }.forEach { i ->
            val v = values[i]
            val word = if (v != null) text(i) else if (slots <= 7) "–" else null
            if (word != null) label(word, x(slot(i, slots)), (if (v == null) base else y(v)) - if (v != null && i in outside) 10.5.dp.toPx() else 0f)
        }
    }

    /** A dot per day: [tone], or `tertiary` and larger outside [usual]; the one at index [today] stands in a ring. */
    fun days(points: List<At>, usual: ClosedFloatingPointRange<Double>? = null, today: Int? = null, tone: Tone = Tone.PALE) {
        points.forEachIndexed { i, p ->
            val v = p.y ?: return@forEachIndexed
            val at = Offset(x(p.x), y(v))
            val out = usual != null && v !in usual
            box(Rect(at, (if (i == today) 7.25.dp else if (out) 3.5.dp else 2.5.dp).toPx()))
            if (i == today) {
                drawCircle(if (out) colors.tertiary else colors.primary, 4.dp.toPx(), at)
                drawCircle(colors.primary, 6.5.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
            } else drawCircle(if (out) colors.tertiary else colors.of(tone), (if (out) 3.5.dp else 2.5.dp).toPx(), at)
        }
    }

    /** A line point to point that breaks at a missing value; a value alone between two gaps is a dot. [dots] marks every point. */
    fun line(points: List<At>, tone: Tone = Tone.PRIMARY, width: Dp = 2.5.dp, dots: Boolean = false) {
        val path = Path()
        var run = mutableListOf<Offset>()
        points.forEachIndexed { i, p ->
            val v = p.y
            if (kept == null) if (v != null) run += Offset(x(p.x), y(v)) else if (run.isNotEmpty()) { trace(run, width.toPx() / 2); run = mutableListOf() }
            if (v == null) return@forEachIndexed
            val before = points.getOrNull(i - 1)?.y != null
            if (before) path.lineTo(x(p.x), y(v)) else path.moveTo(x(p.x), y(v))
            if (dots || !before && points.getOrNull(i + 1)?.y == null) drawCircle(colors.of(tone), 3.dp.toPx(), Offset(x(p.x), y(v)))
        }
        if (run.isNotEmpty()) trace(run, width.toPx() / 2)
        drawPath(path, colors.of(tone), style = Stroke(width.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    /**
     * Names only the point at [today], the highest (above it) and the lowest (under it), each once; one word when all are equal. [ring]: the
     * highest and the lowest lie on a line, so each gets its [mark].
     */
    fun highLow(points: List<At>, today: Int? = null, ring: Boolean = false, text: (At) -> String) {
        val known = points.filter { it.y != null }
        val high = known.maxByOrNull { it.y!! } ?: return
        val low = known.minBy { it.y!! }
        val now = today?.let(points::getOrNull)?.takeIf { it.y != null }
        fun name(p: At, below: Boolean) = if (ring) mark(text(p), x(p.x), y(p.y!!), below) else label(text(p), x(p.x), y(p.y!!), 3.5.dp, below)
        if (now != null) label(text(now), x(now.x), y(now.y!!), 7.25.dp, below = now.y == low.y && low.y != high.y)
        if (now?.y != high.y) name(high, false)
        if (low.y != high.y && now?.y != low.y) name(low, true)
    }

    /** Upright bars from the lowest to the highest value of a stretch of time, at least 4 dp high. */
    fun capsules(spans: List<Span>, width: Dp = 4.dp) = spans.forEach { s ->
        val w = width.toPx()
        val tall = maxOf(y(s.lo) - y(s.hi), 4.dp.toPx())
        val r = Rect(Offset(x(s.x) - w / 2, (y(s.lo) + y(s.hi) - tall) / 2), Size(w, tall))
        drawRoundRect(colors.of(s.tone), r.topLeft, r.size, CornerRadius(w / 2))
        box(r)
    }

    /**
     * Blocks of time on the lanes of a [laneScale], [height] high or as high as the lane. A word stands in its block where it fits and reads,
     * else under it; of two that would touch there the longer block keeps its word. [joined] ties neighbours in time together with a thin upright line, so that a night reads as one.
     */
    fun blocks(blocks: List<Block>, height: Dp? = null, joined: Boolean = false) {
        val lane = area.height / scale.hi.toFloat()
        fun mid(b: Block) = area.top + (b.lane + b.lanes / 2f) * lane
        if (joined) blocks.zipWithNext { a, b ->
            if (abs(b.from - a.to) < 0.002f) drawLine(colors.outline, Offset(x(b.from), mid(a)), Offset(x(b.from), mid(b)), 1.dp.toPx())
        }
        val outside = mutableListOf<Pair<Block, Rect>>()
        blocks.forEach { b ->
            val tall = height?.toPx() ?: (b.lanes * lane - if (scale.hi > 1) 4.dp.toPx() else 0f)
            val r = Rect(x(b.from), mid(b) - tall / 2, maxOf(x(b.to), x(b.from) + 2.dp.toPx()), mid(b) + tall / 2)
            val corner = CornerRadius(2.dp.toPx())
            if (b.tone == Tone.OFF) drawRoundRect(colors.outline, r.topLeft, r.size, corner, Stroke(1.dp.toPx(), pathEffect = dashes()))
            else drawRoundRect(colors.of(b.tone), r.topLeft, r.size, corner)
            box(r)
            if (b.word.isEmpty()) return@forEach
            val on = colors.on(b.tone)
            val room = (r.width - 8.dp.toPx()).toInt()
            val t = if (on != null && room > 0) texts.direct(b.word, room) else null
            if (t != null && t.size.height <= r.height && t.multiParagraph.intrinsics.minIntrinsicWidth <= room) {
                val at = Offset(r.center.x - t.size.width / 2, r.center.y - t.size.height / 2)
                drawText(t, on!!, at)
                inside += Rect(at, t.size.toSize())
            } else outside += b to r
        }
        if (kept == null) outside.sortedByDescending { it.first.to - it.first.from }.forEach { (b, r) ->
            val t = texts.direct(b.word)
            // Under its block and nowhere else: no higher than the block's lower edge, and always under some part of it.
            asks += Ask(t, Offset(r.center.x, r.bottom), CLEAR.toPx(), true, Rect(bounds.left, r.bottom, bounds.right, bounds.bottom), maxOf(t.size.width.toFloat(), r.width) / 2)
        }
    }

    /**
     * One lying line with named dots on it, along the middle of the panel: times or values on their own scale. [thick] swells it over a range,
     * [join] ties the first dot to the last in `tertiary`, [bracket] is a thin named bracket under the line.
     */
    fun rail(marks: List<Mark>, thick: ClosedFloatingPointRange<Float>? = null, join: Boolean = false, bracket: Block? = null) {
        val y = area.center.y
        val dots = marks.map { Offset(x(it.x), y) }
        around(dots, 7.dp.toPx()) {
            drawLine(colors.outline, Offset(area.left, y), Offset(area.right, y), 2.dp.toPx(), StrokeCap.Round)
            if (thick != null) drawPath(swell(x(thick.start), x(thick.endInclusive), y, 9f, density), colors.outline)
            if (join && marks.size > 1) drawLine(colors.tertiary, dots.first(), dots.last(), 4.dp.toPx())
        }
        trace(listOf(Offset(area.left, y), Offset(area.right, y)), (if (thick == null) 1.dp else 4.5.dp).toPx())
        dots.forEach { box(Rect(it, 5.dp.toPx())) }
        val low = y + 12.dp.toPx()
        if (bracket != null) {
            val path = Path().apply {
                moveTo(x(bracket.from), low - 4.dp.toPx()); lineTo(x(bracket.from), low); lineTo(x(bracket.to), low); lineTo(x(bracket.to), low - 4.dp.toPx())
            }
            drawPath(path, colors.of(bracket.tone), style = Stroke(1.5.dp.toPx()))
            trace(listOf(Offset(x(bracket.from), low), Offset(x(bracket.to), low)), 0.75.dp.toPx())
        }
        marks.forEachIndexed { i, m ->
            // Of two dots that touch, the later one cuts the earlier.
            around(dots.drop(i + 1), 7.dp.toPx()) {
                if (m.hollow) drawCircle(colors.of(m.tone), 4.dp.toPx(), dots[i], style = Stroke(2.dp.toPx())) else drawCircle(colors.of(m.tone), 5.dp.toPx(), dots[i])
            }
        }
        // Words that fit in one row over the line all stay there, each as near to its dot as the others allow.
        val widths = marks.map { texts.direct(it.text).size.width.toFloat() }
        val order = marks.indices.sortedBy { marks[it].x }
        val lefts = spread(order.map { x(marks[it].x) to widths[it] }, area.left, area.right, RAIL_GAP.toPx())
        marks.forEachIndexed { i, m -> label(m.text, lefts?.get(order.indexOf(i))?.plus(widths[i] / 2) ?: x(m.x), y, 5.dp) }
        if (bracket != null) label(bracket.word, x((bracket.from + bracket.to) / 2), low, 0.75.dp, below = true)
    }

    /** One upright stroke per thing the user logged; two at one time stand side by side. */
    fun notches(xs: List<Float>) {
        notchXs(xs.sorted().map(::x), 4.dp.toPx(), area.right).forEach {
            drawLine(colors.onSurface, Offset(it, area.top), Offset(it, area.bottom), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}
