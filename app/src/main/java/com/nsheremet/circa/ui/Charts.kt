package com.nsheremet.circa.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisLabelComponent
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberBottom
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberStart
import androidx.compose.animation.core.tween
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.component.rememberShapeComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import com.patrykandpatrick.vico.compose.common.component.shadow
import com.patrykandpatrick.vico.compose.common.component.shapeComponent
import com.patrykandpatrick.vico.compose.common.fill
import com.patrykandpatrick.vico.compose.common.insets
import com.patrykandpatrick.vico.compose.common.shader.verticalGradient
import com.patrykandpatrick.vico.compose.common.shape.dashedShape
import com.patrykandpatrick.vico.compose.common.shape.markerCorneredShape
import com.patrykandpatrick.vico.compose.common.shape.rounded
import com.patrykandpatrick.vico.core.cartesian.CartesianChart
import com.patrykandpatrick.vico.core.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.core.cartesian.CartesianMeasuringContext
import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModel
import com.patrykandpatrick.vico.core.cartesian.layer.CartesianLayerDimensions
import com.patrykandpatrick.vico.core.cartesian.layer.CartesianLayerMargins
import com.patrykandpatrick.vico.core.cartesian.Zoom
import com.patrykandpatrick.vico.core.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.core.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.core.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.core.cartesian.decoration.HorizontalLine
import com.patrykandpatrick.vico.core.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.core.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.core.cartesian.marker.DefaultCartesianMarker
import com.patrykandpatrick.vico.core.common.shader.ShaderProvider
import com.patrykandpatrick.vico.core.common.shape.CorneredShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.ceil
import kotlin.math.floor
import androidx.compose.material.icons.rounded.MonitorHeart
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.core.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.core.cartesian.data.columnSeries
import com.patrykandpatrick.vico.core.cartesian.data.lineSeries
import com.patrykandpatrick.vico.core.cartesian.layer.CartesianLayer
import com.patrykandpatrick.vico.core.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.core.cartesian.decoration.Decoration
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** Shared Vico pieces: scrub marker, axes, 2.5 dp lines with a faded area, and the host every chart uses. */

/**
 * Press-and-drag marker: hairline guideline, a card label floating over the plot by the point, a dot on each opaque line.
 * [format] gets the chart x under the finger and returns e.g. "72 bpm · 3:15 PM". Ticks the haptics when x changes.
 */
@Composable
fun rememberScrubMarker(color: Color, format: (Double) -> CharSequence): CartesianMarker {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val label = rememberTextComponent(
        color = c.label, textSize = 13.sp, lineCount = 1,
        padding = insets(8.dp, 4.dp), margins = insets(4.dp),
        background = rememberShapeComponent(
            fill(c.card), markerCorneredShape(CorneredShape.rounded(8.dp)),
            strokeFill = fill(c.cardStroke), strokeThickness = 1.dp,
            shadow = shadow(radius = 6.dp, y = 1.dp, color = c.secondaryLabel.copy(alpha = 0.3f)),
        ),
    )
    val hairline = with(LocalDensity.current) { 1.toDp() }
    val guideline = rememberLineComponent(fill(c.secondaryLabel), hairline)
    val dot = shapeComponent(fill(color), CorneredShape.Pill, strokeFill = fill(c.card), strokeThickness = 2.dp)
    val none = shapeComponent(fill(Color.Transparent))
    return remember(label, guideline, dot, format) {
        object : DefaultCartesianMarker(
            label = label,
            valueFormatter = { _, targets -> format(targets.first().x) },
            labelPosition = LabelPosition.AroundPoint,
            // Translucent series (baseline bands) get no dot.
            indicator = { argb -> if (Color(argb).alpha < 0.5f) none else dot },
            indicatorSizeDp = 10f,
            guideline = guideline,
        ) {
            // Float the label over the plot; the default reserves the label's height above every chart.
            override fun updateLayerMargins(
                context: CartesianMeasuringContext, layerMargins: CartesianLayerMargins,
                layerDimensions: CartesianLayerDimensions, model: CartesianChartModel,
            ) = Unit

            private var lastX = Double.NaN
            private var lastTick = 0L

            override fun drawOverLayers(context: CartesianDrawingContext, targets: List<CartesianMarker.Target>) {
                super.drawOverLayers(context, targets)
                val x = targets.firstOrNull()?.x ?: return
                val now = System.nanoTime()
                // 5-min HR slots pass under the finger faster than a tick feels distinct; cap at ~25 per second.
                if (x != lastX && now - lastTick > 40_000_000) {
                    haptic.tick()
                    lastTick = now
                }
                lastX = x
            }
        }
    }
}

@Composable
fun startAxis(step: Double, formatter: CartesianValueFormatter = CartesianValueFormatter.decimal()) = VerticalAxis.rememberStart(
    itemPlacer = VerticalAxis.ItemPlacer.step({ step }),
    guideline = rememberLineComponent(fill = fill(AppTheme.colors.separator), thickness = 0.5.dp),
    label = rememberAxisLabelComponent(color = AppTheme.colors.secondaryLabel),
    valueFormatter = formatter,
    line = null, tick = null,
)

@Composable
fun bottomAxis(formatter: CartesianValueFormatter, spacing: Int = 1, offset: Int = 0) = HorizontalAxis.rememberBottom(
    label = rememberAxisLabelComponent(color = AppTheme.colors.secondaryLabel),
    guideline = null, line = null, tick = null,
    valueFormatter = formatter,
    itemPlacer = HorizontalAxis.ItemPlacer.aligned({ spacing }, { offset }),
)

/** 2.5 dp cubic line in [color]; [area] adds a 20 % → 0 % vertical fade under it. */
@Composable
fun chartLine(color: Color, area: Boolean = false) = LineCartesianLayer.rememberLine(
    fill = LineCartesianLayer.LineFill.single(fill(color)),
    stroke = LineCartesianLayer.LineStroke.Continuous(thicknessDp = 2.5f),
    areaFill = if (area) LineCartesianLayer.AreaFill.single(
        fill(ShaderProvider.verticalGradient(arrayOf(color.copy(alpha = 0.2f), color.copy(alpha = 0f)))),
    ) else null,
    pointConnector = LineCartesianLayer.PointConnector.cubic(),
)

/** Dashed reference line (period average, sleep goal) at [y]. */
@Composable
fun dashedLine(y: Double, color: Color) = HorizontalLine(
    y = { y },
    line = rememberLineComponent(fill(color.copy(alpha = 0.7f)), 1.dp, dashedShape(dashLength = 4.dp, gapLength = 3.dp)),
)

/** Fits all content, no scroll (so a drag scrubs), no diff animation under reduce-motion. */
@Composable
fun ScrubChartHost(chart: CartesianChart, producer: CartesianChartModelProducer, height: Dp) {
    val reduce = LocalReduceMotion.current
    CartesianChartHost(
        chart, producer, Modifier.fillMaxWidth().height(height).padding(AppSpace.l),
        scrollState = rememberVicoScrollState(scrollEnabled = false),
        zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = remember { Zoom.Content }),
        animationSpec = if (reduce) null else tween(500), // Vico's default diff spec
        animateIn = !reduce,
    )
}

internal class Trend(val first: LocalDate, val value: List<Pair<Double, Double>>, val base: List<Pair<Double, Double>>)

/** `/trends` points as day offsets from the first date. */
internal fun trend(json: JsonElement?): Trend? {
    val pts = ((json as? JsonObject)?.get("points") as? JsonArray)?.mapNotNull { e ->
        (e as? JsonObject)?.let { o -> (o["date"] as? JsonPrimitive)?.takeIf { it.isString }?.let { LocalDate.parse(it.content) to o } }
    } ?: return null
    // The x axis starts at the first day with a value; leading empty days are dropped, gaps inside stay gaps.
    val first = pts.firstOrNull { (it.second["value"] as? JsonPrimitive)?.doubleOrNull != null }?.first ?: return null
    fun col(k: String) = pts.filter { it.first >= first }
        .mapNotNull { (d, o) -> (o[k] as? JsonPrimitive)?.doubleOrNull?.let { (d.toEpochDay() - first.toEpochDay()).toDouble() to it } }
    return Trend(first, col("value"), col("baseline"))
}

/** y range and step for [ys] with 3 to 5 round ticks: 1-2-5 steps (from 5 once values reach 20), 15-30-60… for [minutes]; from 0 for [zero]. */
internal fun roundTicks(ys: List<Double>, zero: Boolean, minutes: Boolean = false): Triple<Double, Double, Double> {
    val min = if (zero) 0.0 else ys.min()
    val max = ys.max()
    val steps = if (minutes) generateSequence(15.0) { it * 2 } else generateSequence(1.0) { it * 10 }.flatMap { sequenceOf(it, it * 2, it * 5) }
    val s = steps.filter { it >= 5 || max < 20 }.first { ceil(max / it) - floor(min / it) <= 4 }
    var lo = floor(min / s) * s
    var hi = maxOf(ceil(max / s) * s, lo + s)
    if (hi - lo < 2 * s) if (zero || lo < s) hi += s else lo -= s // never fewer than 3 ticks
    return Triple(lo, hi, s)
}

/** Day-axis label spacing for [span] days: about four whole dates ("3 Nov") across the card. */
internal fun daySpacing(span: Double) = maxOf(1, ceil(span / 4).toInt())

/** 2.5 dp line drawn point to point (never dips past its values); [area] adds the 20 % → 0 % fade of `chartLine`. */
@Composable
internal fun pointLine(color: Color, area: Boolean = false) = LineCartesianLayer.rememberLine(
    fill = LineCartesianLayer.LineFill.single(fill(color)),
    stroke = LineCartesianLayer.LineStroke.Continuous(thicknessDp = 2.5f),
    areaFill = if (area) LineCartesianLayer.AreaFill.single(
        fill(ShaderProvider.verticalGradient(arrayOf(color.copy(alpha = 0.2f), color.copy(alpha = 0f)))),
    ) else null,
    pointConnector = LineCartesianLayer.PointConnector.Sharp,
)

/** A day column's 9 dp plus the 1 dp gap: a line layer drawn over [dayColumns] must use it as its point spacing. */
internal val BAR_SPACING = 10.dp

/** One column per day in [color]; the chart's fit-to-width zoom scales it, so a year still fits the card. */
@Composable
internal fun dayColumns(color: Color) = rememberLineComponent(
    fill = fill(color), thickness = 9.dp,
    shape = CorneredShape.rounded(topLeftPercent = 30, topRightPercent = 30),
)

@Composable
internal fun TrendCard(title: String, t: Trend?, unit: String, color: Color, bars: Boolean = false) {
    val c = AppTheme.colors
    Section(title) {
        if (t == null || t.value.isEmpty()) return@Section EmptyState(Icons.Rounded.MonitorHeart, "Not enough data yet", "Keep the ring on; this fills in after a few syncs.")
        Text(
            "Latest", style = AppType.footnote, color = c.secondaryLabel,
            modifier = Modifier.padding(start = AppSpace.l, top = AppSpace.l),
        )
        Value(t.value.last().second, unit, color)
        t.base.lastOrNull()?.let {
            Text(
                "Baseline ${"%,d".format(it.second.roundToInt())} $unit", style = AppType.subhead, color = c.secondaryLabel,
                modifier = Modifier.padding(start = AppSpace.l),
            )
        }
        val fmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
        val byX = t.value.toMap()
        // The first value is x 0 (see trend), so the axis starts at the first day with data.
        val span = maxOf(t.value.last().first, 1.0)
        Chart(
            listOf(t.value, t.base), color, false, daySpacing(span), 0, x = 0.0..span, bars = bars,
            marker = { x -> "${byX[x]?.let { "%,d".format(it.roundToInt()) + " $unit" } ?: "—"} · ${t.first.plusDays(x.toLong()).format(fmt)}" },
        ) { x -> t.first.plusDays(x.toLong()).format(fmt) }
    }
}

/** [series] 0 is the main line with a faded area fill, or columns from 0 with [bars]; series 1 (optional) is a wide translucent band. */
@Composable
internal fun Chart(
    series: List<List<Pair<Double, Double>>>, color: Color, area: Boolean, spacing: Int, offset: Int,
    second: Color? = null, x: ClosedFloatingPointRange<Double>? = null, decorations: List<Decoration> = emptyList(), height: Dp = 180.dp,
    bars: Boolean = false, marker: (Double) -> CharSequence, label: (Double) -> String,
) {
    val producer = remember { CartesianChartModelProducer() }
    val lines = series.drop(if (bars) 1 else 0).filter { it.isNotEmpty() }
    LaunchedEffect(series) {
        producer.runTransaction {
            if (bars) columnSeries { series(series[0].map { it.first }, series[0].map { it.second }) }
            if (lines.isNotEmpty()) lineSeries { lines.forEach { s -> series(s.map { it.first }, s.map { it.second }) } }
        }
    }
    val main = pointLine(color, area)
    val band = if (second != null) pointLine(second) else LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(fill(color.copy(alpha = 0.18f))),
        stroke = LineCartesianLayer.LineStroke.Continuous(thicknessDp = 22f),
    )
    val (lo, hi, step) = roundTicks(series.flatten().map { it.second }, zero = bars)
    val range = CartesianLayerRangeProvider.fixed(minX = x?.start, maxX = x?.endInclusive, minY = lo, maxY = hi)
    val colLayer = if (bars) rememberColumnCartesianLayer(
        ColumnCartesianLayer.ColumnProvider.series(dayColumns(color)),
        columnCollectionSpacing = 1.dp, rangeProvider = range,
    ) else null
    val lineLayer = if (lines.isNotEmpty()) rememberLineCartesianLayer(
        if (bars) LineCartesianLayer.LineProvider.series(band) else LineCartesianLayer.LineProvider.series(main, band),
        pointSpacing = if (bars) BAR_SPACING else 32.dp, // the default 32 dp would set the bars' x spacing and thin them
        rangeProvider = range,
    ) else null
    ScrubChartHost(
        rememberCartesianChart(
            *listOfNotNull<CartesianLayer<*>>(colLayer, lineLayer).toTypedArray(),
            startAxis = startAxis(step, CartesianValueFormatter { _, y, _ -> "%,d".format(y.roundToInt()) }),
            bottomAxis = bottomAxis(CartesianValueFormatter { _, x, _ -> label(x) }, spacing, offset),
            marker = rememberScrubMarker(color, marker),
            decorations = decorations,
        ),
        producer, height,
    )
}

/** Spans shaded in [color] at [alpha] (8 % doses, 12 % workouts), a line at each start when [line]; [windows] are (start, end) in chart x. */
internal class DoseWindows(private val windows: List<Pair<Double, Double>>, private val color: Int, private val alpha: Int = 20, private val line: Boolean = true) : Decoration {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    override fun drawUnderLayers(context: CartesianDrawingContext) = with(context) {
        val b = layerBounds
        fun px(x: Double) = b.left + layerDimensions.startPadding + ((x - ranges.minX) / ranges.xStep).toFloat() * layerDimensions.xSpacing - scroll
        windows.forEach { (dose, end) ->
            paint.color = color
            paint.alpha = alpha
            canvas.drawRect(px(dose).coerceIn(b.left, b.right), b.top, px(end).coerceIn(b.left, b.right), b.bottom, paint)
            if (line && dose >= ranges.minX && dose <= ranges.maxX) {
                paint.alpha = 200
                paint.strokeWidth = dpToPx(1.5f)
                canvas.drawLine(px(dose), b.top, px(dose), b.bottom, paint)
            }
        }
    }
}
