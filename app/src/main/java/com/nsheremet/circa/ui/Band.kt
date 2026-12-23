package com.nsheremet.circa.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** The usual band (DESIGN.md, "2. The usual band"): its range and word, then lying in a row. */

/** Where the last 14 [values] usually fall: without the two lowest and the two highest; null under 7 values (7 still leave three). */
internal fun usualRange(values: List<Double>): ClosedFloatingPointRange<Double>? =
    values.takeLast(14).takeIf { it.size >= 7 }?.sorted()?.let { it[2]..it[it.size - 3] }

/** "A little above" ends half the band's own width over the band; over a band of zero width everything is "above your usual". */
internal fun usualWord(value: Double, usual: ClosedFloatingPointRange<Double>): String = when {
    value < usual.start -> "below your usual"
    value <= usual.endInclusive -> "in your usual"
    value <= usual.endInclusive + (usual.endInclusive - usual.start) / 2 -> "a little above"
    else -> "above your usual"
}

/** [value] on a track from 0 to 1 whose middle third is [usual]; a value more than one band's width outside stops at the end. */
internal fun bandPosition(value: Double, usual: ClosedFloatingPointRange<Double>): Float {
    val width = usual.endInclusive - usual.start
    if (width <= 0) return if (value < usual.start) 0f else if (value > usual.start) 1f else 0.5f
    return ((1 + (value - usual.start) / width) / 3).coerceIn(0.0, 1.0).toFloat()
}

internal fun whole(v: Double) = "%,d".format(v.roundToInt())

/** "52–57", or "54" when both limits read the same; minutes name their unit once, "0–30 min". */
internal fun rangeText(usual: ClosedFloatingPointRange<Double>, format: (Double) -> String = ::whole): String {
    val (lo, hi) = format(usual.start) to format(usual.endInclusive)
    val minutes = listOf(lo, hi).all { it.endsWith(" min") && 'h' !in it }
    return if (lo == hi) lo else (if (minutes) lo.removeSuffix(" min") else lo) + "–" + hi
}

/** "In your usual · 52–57", or "Learning your usual" without a range. */
internal fun usualText(value: Double?, usual: ClosedFloatingPointRange<Double>?, format: (Double) -> String = ::whole): String = when {
    usual == null -> "Learning your usual"
    value == null -> "Your usual · ${rangeText(usual, format)}"
    else -> "${usualWord(value, usual).replaceFirstChar { it.uppercase() }} · ${rangeText(usual, format)}"
}

/** What a screen reader says for a band: "Resting heart rate, 54 bpm, in your usual, 52 to 57". */
internal fun usualSpoken(title: String, figure: String, value: Double?, usual: ClosedFloatingPointRange<Double>?, format: (Double) -> String = ::whole): String =
    "$title, $figure, " + usualText(value, usual, format).replaceFirstChar { it.lowercase() }.replace(" · ", ", ").replace("–", " to ")

/**
 * The swell of docs/design/m3/kit.js: a 2 dp hairline that thickens to [thick] dp between [a] and [b], along y = [c].
 * [dp] is one dp in px.
 */
internal fun swell(a: Float, b: Float, c: Float, thick: Float, dp: Float): Path {
    val taper = maxOf(6f, thick * 1.3f) * dp
    fun smooth(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    val from = a - taper / 2
    val to = b + taper / 2
    val n = ((to - from) / dp).roundToInt().coerceAtLeast(1)
    val along = List(n + 1) { from + (to - from) * it / n }
    val half = along.map { dp * (1 + (thick / 2 - 1) * smooth((it - from) / taper) * smooth((to - it) / taper)) }
    return Path().apply {
        fun point(s: Float, off: Float, first: Boolean = false) {
            if (first) moveTo(s, c + off) else lineTo(s, c + off)
        }
        along.forEachIndexed { i, s -> point(s, -half[i], i == 0) }
        along.indices.reversed().forEach { point(along[it], half[it]) }
        close()
    }
}

/** Draws [line] with a round gap of radius [r] at each of [dots]: a card is translucent, so a ring in its colour would show on it. */
internal inline fun DrawScope.around(dots: List<Offset>, r: Float, line: () -> Unit) =
    clipPath(Path().apply { dots.forEach { addOval(Rect(it, r)) } }, ClipOp.Difference) { line() }

/**
 * The band alone, without a spoken text: whoever draws it says [usualSpoken], as [BandRow] does. With [limits] the two ends of the
 * thick part are written under it.
 */
@Composable
internal fun UsualBand(value: Double?, usual: ClosedFloatingPointRange<Double>, modifier: Modifier = Modifier, limits: ((Double) -> String)? = null) {
    val s = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val style = AppType.tab.copy(color = s.onSurfaceVariant)
    val ends = limits?.let { f -> listOf(usual.start, usual.endInclusive).map(f).distinct().map { measurer.measure(it, style) } }.orEmpty()
    val under = with(LocalDensity.current) { (ends.maxOfOrNull { it.size.height } ?: 0).toDp() }
    Canvas(modifier.size(104.dp, 20.dp + under)) {
        val pad = 7.5.dp.toPx() // the dot and its ring stay inside at both ends
        val y = 10.dp.toPx()
        fun x(f: Float) = pad + f * (size.width - 2 * pad)
        val dot = value?.let { Offset(x(bandPosition(it, usual)), y) }
        around(listOfNotNull(dot), 7.dp.toPx()) {
            drawLine(s.outline, Offset(x(0f), y), Offset(x(1f), y), 2.dp.toPx(), StrokeCap.Round)
            drawPath(swell(x(1 / 3f), x(2 / 3f), y, 9f, density), s.outline)
        }
        if (dot != null) drawCircle(s.primary, 4.5.dp.toPx(), dot)
        ends.forEachIndexed { i, t ->
            val w = t.size.width
            val half = 3.dp.toPx()
            // Each centred under its end of the thick part, but never over the middle, where the other begins.
            val left = when {
                ends.size == 1 -> x(0.5f) - w / 2f
                i == 0 -> minOf(x(1 / 3f) - w / 2f, x(0.5f) - half - w)
                else -> maxOf(x(2 / 3f) - w / 2f, x(0.5f) + half)
            }
            drawText(t, topLeft = Offset(left, 20.dp.toPx()))
        }
    }
}

/**
 * A row of a vitals list: title and figure, then the word with the range and the band. [estimate] puts "c." before the figure, or with
 * [quiet] only says "about" to a screen reader: for a list of like rows.
 * [limits] writes the two limits under the band (the first row of a list, as its key), [remark] is a last line such as "up 2 on last week".
 */
@Composable
internal fun BandRow(
    title: String, value: Double?, text: String, unit: String, usual: ClosedFloatingPointRange<Double>?, modifier: Modifier = Modifier,
    estimate: Boolean = false, quiet: Boolean = false, limits: Boolean = false, remark: String? = null, format: (Double) -> String = ::whole, onClick: (() -> Unit)? = null,
) {
    val c = AppTheme.colors
    val spoken = usualSpoken(title, "${if (estimate) "about " else ""}$text $unit".trim(), value, usual, format) + remark?.let { ", $it" }.orEmpty()
    Row(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .clearAndSetSemantics { contentDescription = spoken }
            .heightIn(min = 48.dp).padding(horizontal = AppSpace.l, vertical = AppSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                Text(title, style = AppType.body, modifier = Modifier.weight(1f).alignByBaseline())
                Row(Modifier.alignByBaseline(), horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                    if (estimate && !quiet) Text("c.", style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.alignByBaseline())
                    Text(text, style = AppType.headline, modifier = Modifier.alignByBaseline())
                    if (unit.isNotEmpty()) Text(unit, style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.alignByBaseline())
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.s), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val line = usualText(value, usual, format)
                    val measurer = rememberTextMeasurer()
                    BoxWithConstraints {
                        // The range on its own line needs no dot before it.
                        val fits = measurer.measure(line, AppType.subhead).size.width <= constraints.maxWidth
                        Text(if (fits) line else line.replace(" · ", "\n"), style = AppType.subhead, color = c.secondaryLabel)
                    }
                    if (remark != null) Text(remark, style = AppType.subhead, color = c.secondaryLabel)
                }
                if (usual != null) UsualBand(value, usual, limits = format.takeIf { limits })
            }
        }
        if (onClick != null) Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.s).size(20.dp),
        )
    }
}
