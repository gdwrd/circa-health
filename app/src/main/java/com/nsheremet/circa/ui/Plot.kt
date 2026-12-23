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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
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

/**
 * Where a word of [size] stands for the point [at]: above it (or under it first with [below]), moved sideways past what is [taken], then
 * beside it. It never leaves [bounds] and never touches another word, [apart] being the space between two in a row; null when there is no such place.
 */
internal fun place(size: Size, at: Offset, gap: Float, bounds: Rect, taken: List<Rect>, below: Boolean = false, apart: Float = gap): Rect? {
    val rows = listOf(at.y - gap - size.height, at.y + gap).let { if (below) it.reversed() else it }
    val centre = at.x - size.width / 2
    val columns = (listOf(centre) + taken.flatMap { listOf(it.right + apart, it.left - apart - size.width) })
        .map { it.coerceIn(bounds.left, maxOf(bounds.left, bounds.right - size.width)) }
        .filter { abs(it - centre) <= size.width }.sortedBy { abs(it - centre) }
    val beside = listOf(at.x + gap, at.x - gap - size.width).map { Offset(it, at.y - size.height / 2) }
    return (rows.flatMap { y -> columns.map { Offset(it, y) } } + beside).map { Rect(it, size) }.firstOrNull { r ->
        r.left >= bounds.left - 0.5f && r.right <= bounds.right + 0.5f && r.top >= bounds.top - 0.5f && r.bottom <= bounds.bottom + 0.5f &&
            taken.none { it.top < r.bottom && r.top < it.bottom && it.left - gap + 0.5f < r.right && r.left < it.right + gap - 0.5f }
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

// ---- The plot ----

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
 * again clears it. [onTap] is called as well, for a tap only.
 */
@Composable
internal fun Plot(
    spoken: String, panels: List<Panel>, ticks: List<Tick>, modifier: Modifier = Modifier, lines: List<VLine> = emptyList(),
    rest: String = "", read: ((x: Float, y: Float) -> Reading?)? = null, onTap: ((x: Float) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(64)
    val direct = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
    val text = remember(measurer, scheme, direct) {
        PlotText(measurer, AppType.tab.copy(color = scheme.onSurfaceVariant), direct.copy(color = scheme.onSurface))
    }
    val frame = remember(panels, ticks, lines, text, density) {
        with(density) {
            fun margin(words: List<YLabel>) = words.maxOfOrNull { text.axis(it.text).size.width + 6.dp.toPx() } ?: 0f
            val row = text.axis("0").size.height
            val label = text.direct("0").size.height + 6.dp.toPx()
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
    Column(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken; reading?.let { stateDescription = it.text } }) {
        if (read != null || rest.isNotEmpty()) Box(Modifier.padding(bottom = AppSpace.xs)) {
            // It wraps at a large font, and keeps its room under a reading, so the plot does not move.
            Text(
                buildAnnotatedString {
                    append(rest)
                    rest.indexOf('●').let { if (it >= 0) addStyle(SpanStyle(scheme.tertiary), it, it + 1) }
                },
                Modifier.alpha(if (reading == null) 1f else 0f), style = direct, color = scheme.onSurfaceVariant,
            )
            reading?.let { Text(it.text, style = direct, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Box(Modifier.fillMaxWidth().height(with(density) { frame.height.toDp() }).then(touch)) {
            Canvas(Modifier.matchParentSize()) {
                val right = size.width - frame.right
                fun px(x: Float) = frame.left + x * (right - frame.left)
                val words = mutableListOf<Rect>()
                panels.forEachIndexed { i, p ->
                    val (top, bottom) = frame.areas[i]
                    val area = Rect(frame.left, top, right, bottom)
                    val bounds = Rect(area.left, if (p.scale.above) top - frame.line else top, right, if (p.scale.under) bottom + frame.line else bottom)
                    PanelScope(this, area, bounds, p.scale, scheme, text).apply { frame(p.draw); words += taken }
                }
                fun row(words: List<Pair<Float, TextLayoutResult>>, y: Float) =
                    fitRow(words.map { (x, t) -> px(x) to t.size.width.toFloat() }, size.width, 6.dp.toPx())
                        .forEachIndexed { i, left -> if (left != null) drawText(words[i].second, topLeft = Offset(left, y)) }
                lines.forEach { l ->
                    val x = px(l.x)
                    val stops = words.filter { x > it.left - 2.dp.toPx() && x < it.right + 2.dp.toPx() }.map { it.top to it.bottom }
                    pieces(text.axis("0").size.height + 2.dp.toPx(), frame.bottom, stops).forEach { (a, b) ->
                        drawLine(if (l.now) scheme.primary else scheme.outline, Offset(x, a), Offset(x, b), 1.dp.toPx(), pathEffect = if (l.now) null else dashes())
                    }
                }
                row(lines.map { it.x to text.axis(it.text) }, 0f)
                row(ticks.map { it.x to text.axis(it.text) }, size.height - text.axis("0").size.height)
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

private fun DrawScope.dashes() = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))

/** A [DrawScope] that knows its panel: [x] and [y] turn data into px inside [area]; [label] places a word where no other stands. */
internal class PanelScope(
    draw: DrawScope, val area: Rect, private val bounds: Rect, val scale: Scale, val colors: ColorScheme, private val words: PlotText,
) : DrawScope by draw {
    /** Where words stand already. */
    internal val taken = mutableListOf<Rect>()

    fun x(f: Float): Float = area.left + f * area.width
    fun y(v: Double): Float = area.bottom - ((v - scale.lo) / (scale.hi - scale.lo)).toFloat() * area.height

    /** Writes [word] by the point ([x], [y]) in px; the first caller gets the best place, a word without a free place is left out. */
    fun label(word: String, x: Float, y: Float, gap: Dp = 5.dp, below: Boolean = false) {
        val t = words.direct(word)
        val size = Size(t.size.width.toFloat(), t.size.height.toFloat())
        place(size, Offset(x, y), gap.toPx(), bounds, taken, below, 8.dp.toPx())?.let { drawText(t, topLeft = it.topLeft); taken += it }
    }

    /** Gridlines and margins, then the data, then the reference lines, which stop at each word. */
    internal fun frame(draw: PanelScope.() -> Unit) {
        val gap = 6.dp.toPx()
        if (scale.grid) scale.left.forEach { drawLine(colors.outlineVariant, Offset(area.left, y(it.y)), Offset(area.right, y(it.y)), 0.5.dp.toPx()) }
        fun beside(l: YLabel, right: Boolean) {
            val t = words.axis(l.text)
            val top = (y(l.y) - t.size.height / 2f).coerceIn(0f, maxOf(0f, size.height - t.size.height))
            drawText(t, topLeft = Offset(if (right) area.right + gap else area.left - gap - t.size.width, top))
        }
        scale.left.forEach { beside(it, false) }
        (scale.right + scale.refs).forEach { beside(it, true) }
        draw()
        scale.refs.forEach { r ->
            val at = y(r.y)
            val stops = taken.filter { at in it.top..it.bottom }.map { it.left - 2.dp.toPx() to it.right + 2.dp.toPx() }
            pieces(area.left, area.right, stops).forEach { (a, b) -> drawLine(colors.outline, Offset(a, at), Offset(b, at), 1.dp.toPx(), pathEffect = dashes()) }
        }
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
            }
            if (v != null && i in outside) drawCircle(colors.tertiary, 3.5.dp.toPx(), Offset(mid, y(v) - 7.dp.toPx()))
        }
        // The chosen one's words first, so that at a large font it is another's that gives way.
        (listOfNotNull(chosen) + values.indices).distinct().filter { it in values.indices }.forEach { i ->
            val v = values[i]
            val word = if (v != null) text(i) else if (slots <= 7) "–" else null
            if (word != null) label(word, x(slot(i, slots)), (if (v == null) base else y(v)) - if (v != null && i in outside) 9.dp.toPx() else 0f, 4.dp)
        }
    }

    /** A dot per day: [tone], or `tertiary` and larger outside [usual]; the one at index [today] stands in a ring. */
    fun days(points: List<At>, usual: ClosedFloatingPointRange<Double>? = null, today: Int? = null, tone: Tone = Tone.PALE) {
        points.forEachIndexed { i, p ->
            val v = p.y ?: return@forEachIndexed
            val at = Offset(x(p.x), y(v))
            val out = usual != null && v !in usual
            if (i == today) {
                drawCircle(if (out) colors.tertiary else colors.primary, 4.dp.toPx(), at)
                drawCircle(colors.primary, 6.5.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
            } else drawCircle(if (out) colors.tertiary else colors.of(tone), (if (out) 3.5.dp else 2.5.dp).toPx(), at)
        }
    }

    /** A line point to point that breaks at a missing value; a value alone between two gaps is a dot. [dots] marks every point. */
    fun line(points: List<At>, tone: Tone = Tone.PRIMARY, width: Dp = 2.5.dp, dots: Boolean = false) {
        val path = Path()
        points.forEachIndexed { i, p ->
            val v = p.y ?: return@forEachIndexed
            val before = points.getOrNull(i - 1)?.y != null
            if (before) path.lineTo(x(p.x), y(v)) else path.moveTo(x(p.x), y(v))
            if (dots || !before && points.getOrNull(i + 1)?.y == null) drawCircle(colors.of(tone), 3.dp.toPx(), Offset(x(p.x), y(v)))
        }
        drawPath(path, colors.of(tone), style = Stroke(width.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    /** Names only the point at [today], the highest (above it) and the lowest (under it), each once; one word when all are equal. */
    fun highLow(points: List<At>, today: Int? = null, text: (At) -> String) {
        val known = points.filter { it.y != null }
        val high = known.maxByOrNull { it.y!! } ?: return
        val low = known.minBy { it.y!! }
        val now = today?.let(points::getOrNull)?.takeIf { it.y != null }
        if (now != null) label(text(now), x(now.x), y(now.y!!), 8.dp, below = now.y == low.y && low.y != high.y)
        if (now?.y != high.y) label(text(high), x(high.x), y(high.y!!), 6.dp)
        if (low.y != high.y && now?.y != low.y) label(text(low), x(low.x), y(low.y!!), 6.dp, below = true)
    }

    /** Upright bars from the lowest to the highest value of a stretch of time, at least 4 dp high. */
    fun capsules(spans: List<Span>, width: Dp = 4.dp) = spans.forEach { s ->
        val w = width.toPx()
        val tall = maxOf(y(s.lo) - y(s.hi), 4.dp.toPx())
        drawRoundRect(colors.of(s.tone), Offset(x(s.x) - w / 2, (y(s.lo) + y(s.hi) - tall) / 2), Size(w, tall), CornerRadius(w / 2))
    }

    /**
     * Blocks of time on the lanes of a [laneScale], [height] high or as high as the lane. A word stands in its block where it fits and reads,
     * else under it. [joined] ties neighbours in time together with a thin upright line, so that a night reads as one.
     */
    fun blocks(blocks: List<Block>, height: Dp? = null, joined: Boolean = false) {
        val lane = area.height / scale.hi.toFloat()
        fun mid(b: Block) = area.top + (b.lane + b.lanes / 2f) * lane
        if (joined) blocks.zipWithNext { a, b ->
            if (abs(b.from - a.to) < 0.002f) drawLine(colors.outline, Offset(x(b.from), mid(a)), Offset(x(b.from), mid(b)), 1.dp.toPx())
        }
        val outside = mutableListOf<Pair<Block, Offset>>()
        blocks.forEach { b ->
            val tall = height?.toPx() ?: (b.lanes * lane - if (scale.hi > 1) 4.dp.toPx() else 0f)
            val r = Rect(x(b.from), mid(b) - tall / 2, maxOf(x(b.to), x(b.from) + 2.dp.toPx()), mid(b) + tall / 2)
            val corner = CornerRadius(2.dp.toPx())
            if (b.tone == Tone.OFF) drawRoundRect(colors.outline, r.topLeft, r.size, corner, Stroke(1.dp.toPx(), pathEffect = dashes()))
            else drawRoundRect(colors.of(b.tone), r.topLeft, r.size, corner)
            if (b.word.isEmpty()) return@forEach
            val on = colors.on(b.tone)
            val room = (r.width - 8.dp.toPx()).toInt()
            val t = if (on != null && room > 0) words.direct(b.word, room) else null
            if (t != null && t.size.height <= r.height && t.multiParagraph.intrinsics.minIntrinsicWidth <= room)
                drawText(t, on!!, Offset(r.center.x - t.size.width / 2, r.center.y - t.size.height / 2))
            else outside += b to Offset(r.center.x, r.bottom)
        }
        outside.groupBy { it.second.y }.forEach { (bottom, row) ->
            val top = bottom + 3.dp.toPx()
            var some = row.sortedBy { it.second.x }
            while (some.isNotEmpty()) {
                val texts = some.map { words.direct(it.first.word) }
                if (top + texts[0].size.height > bounds.bottom + 0.5f) break // the scale keeps no line under the blocks
                val lefts = spread(some.mapIndexed { i, s -> s.second.x to texts[i].size.width.toFloat() }, area.left, area.right, 8.dp.toPx())
                if (lefts != null) {
                    lefts.forEachIndexed { i, left ->
                        drawText(texts[i], topLeft = Offset(left, top))
                        taken += Rect(left, top, left + texts[i].size.width, top + texts[i].size.height)
                    }
                    break
                }
                some = some - some.minBy { it.first.to - it.first.from } // too many words: the shortest stretch goes without
            }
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
        val low = y + 12.dp.toPx()
        if (bracket != null) {
            val path = Path().apply {
                moveTo(x(bracket.from), low - 4.dp.toPx()); lineTo(x(bracket.from), low); lineTo(x(bracket.to), low); lineTo(x(bracket.to), low - 4.dp.toPx())
            }
            drawPath(path, colors.of(bracket.tone), style = Stroke(1.5.dp.toPx()))
        }
        marks.forEachIndexed { i, m ->
            // Of two dots that touch, the later one cuts the earlier.
            around(dots.drop(i + 1), 7.dp.toPx()) {
                if (m.hollow) drawCircle(colors.of(m.tone), 4.dp.toPx(), dots[i], style = Stroke(2.dp.toPx())) else drawCircle(colors.of(m.tone), 5.dp.toPx(), dots[i])
            }
        }
        marks.forEach { label(it.text, x(it.x), y, 8.dp) }
        if (bracket != null) label(bracket.word, x((bracket.from + bracket.to) / 2), low, 2.dp, below = true)
    }

    /** One upright stroke per thing the user logged; two at one time stand side by side. */
    fun notches(xs: List<Float>) {
        notchXs(xs.sorted().map(::x), 4.dp.toPx(), area.right).forEach {
            drawLine(colors.onSurface, Offset(it, area.top), Offset(it, area.bottom), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}
