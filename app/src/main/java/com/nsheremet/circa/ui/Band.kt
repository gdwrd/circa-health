package com.nsheremet.circa.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import kotlin.math.abs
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

/** "52–57", or "54" when both limits read the same; hours go through [shortHours], "5 h 05–6 h 40", and minutes name their unit once, "0–30 min". */
internal fun rangeText(usual: ClosedFloatingPointRange<Double>, format: (Double) -> String = ::whole): String {
    val (lo, hi) = shortHours(format(usual.start)) to shortHours(format(usual.endInclusive))
    val minutes = listOf(lo, hi).all { it.endsWith(" min") }
    return if (lo == hi) lo else (if (minutes) lo.removeSuffix(" min") else lo) + "–" + hi
}

/** A [duration] without its last word, for a narrow place: "1 h 03", but "45 min" and "2 h". */
internal fun shortHours(v: String) = if (" h " in v) v.removeSuffix(" min").split(" h ").let { (h, min) -> "$h h ${min.padStart(2, '0')}" } else v

/** "In your usual · 52–57", or "Learning your usual" without a range. */
internal fun usualText(value: Double?, usual: ClosedFloatingPointRange<Double>?, format: (Double) -> String = ::whole): String = when {
    usual == null -> "Learning your usual"
    value == null -> "Your usual · ${rangeText(usual, format)}"
    else -> "${usualWord(value, usual).replaceFirstChar { it.uppercase() }} · ${rangeText(usual, format)}"
}

/** What the surface says about [value]: two words outside the usual; nothing inside it, as the band shows that, and nothing while there is no usual yet. */
internal fun usualNews(value: Double?, usual: ClosedFloatingPointRange<Double>?): String? = when {
    usual == null || value == null || value in usual -> null
    else -> if (value < usual.start) "Below usual" else "Above usual"
}

/** A short [text] in a [BandRow], such as "↑ 2", and the sentence a screen reader says for it. Without a [text] it is only said. */
internal data class Remark(val text: String, val spoken: String = text)

/** A change by [d], written as an arrow and its [figure] without the sign; no change shows nothing. */
internal fun changeRemark(d: Double, figure: String, spoken: String) = Remark(if (abs(d) < 1e-6) "" else "${if (d > 0) "↑" else "↓"} $figure", spoken)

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

/** The band alone, without a spoken text: whoever draws it says [usualSpoken], as [BandRow] does. */
@Composable
internal fun UsualBand(value: Double?, usual: ClosedFloatingPointRange<Double>, modifier: Modifier = Modifier) {
    val s = MaterialTheme.colorScheme
    Canvas(modifier.size(104.dp, 20.dp)) {
        val pad = 7.5.dp.toPx() // the dot and its ring stay inside at both ends
        val y = 10.dp.toPx()
        fun x(f: Float) = pad + f * (size.width - 2 * pad)
        val dot = value?.let { Offset(x(bandPosition(it, usual)), y) }
        around(listOfNotNull(dot), 7.dp.toPx()) {
            drawLine(s.outline, Offset(x(0f), y), Offset(x(1f), y), 2.dp.toPx(), StrokeCap.Round)
            drawPath(swell(x(1 / 3f), x(2 / 3f), y, 9f, density), s.outline)
        }
        if (dot != null) drawCircle(s.primary, 4.5.dp.toPx(), dot)
    }
}

/**
 * A row of a vitals list: name, figure and band, with [usualNews] and the [remark] beside the band; without a [usual] only name and figure. The range,
 * or that the usual is still being learned, is only said, by [format]; it is written in an opened part ([usualText]) or on the page [onClick] leads to. [estimate] puts "c." before the figure, or with [quiet] only says "about" to a
 * screen reader: for a list of like rows, which also hears [name] for a [title] that is short because of where it stands.
 */
@Composable
internal fun BandRow(
    title: String, value: Double?, text: String, unit: String, usual: ClosedFloatingPointRange<Double>?, modifier: Modifier = Modifier,
    estimate: Boolean = false, quiet: Boolean = false, remark: Remark? = null, name: String = title, format: (Double) -> String = ::whole, onClick: (() -> Unit)? = null,
) {
    val c = AppTheme.colors
    val spoken = usualSpoken(name, "${if (estimate) "about " else ""}$text $unit".trim(), value, usual, format) + remark?.let { ", ${it.spoken}" }.orEmpty()
    Row(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .clearAndSetSemantics { contentDescription = spoken }
            .heightIn(min = 48.dp).padding(horizontal = AppSpace.l, vertical = AppSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val news = listOfNotNull(usualNews(value, usual), remark?.text?.ifEmpty { null }).joinToString(" · ")
        // Two columns centred on each other: a name without words under it stands in the middle of the row.
        TitleAndFigure({
            Column {
                Text(title, style = AppType.body)
                if (news.isNotEmpty()) Text(news, style = AppType.subhead, color = c.secondaryLabel)
            }
        }, { Column(horizontalAlignment = Alignment.End) {
            Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                if (estimate && !quiet) Text("c.", style = AppType.footnote, color = c.secondaryLabel, softWrap = false, modifier = Modifier.alignByBaseline())
                Text(text, style = AppType.headline, softWrap = false, modifier = Modifier.alignByBaseline())
                if (unit.isNotEmpty()) Text(unit, style = AppType.footnote, color = c.secondaryLabel, softWrap = false, modifier = Modifier.alignByBaseline())
            }
            // At a large font the band gives room to the name.
            if (usual != null) UsualBand(value, usual, if (LocalDensity.current.fontScale >= 1.3f) Modifier.width(80.dp) else Modifier)
        } }, Modifier.weight(1f), AppSpace.s, centred = true)
        if (onClick != null) Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.s).size(20.dp),
        )
    }
}
