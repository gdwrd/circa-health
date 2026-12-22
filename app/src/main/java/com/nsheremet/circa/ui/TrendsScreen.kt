package com.nsheremet.circa.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.core.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.core.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.core.cartesian.data.columnSeries
import com.patrykandpatrick.vico.core.cartesian.data.lineSeries
import com.patrykandpatrick.vico.core.cartesian.layer.CartesianLayer
import com.patrykandpatrick.vico.core.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.core.cartesian.layer.LineCartesianLayer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.coroutines.launch
import java.text.DecimalFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull

/** [div] converts the wire value to the displayed unit (minutes -> hours). */
private class Metric(
    val key: String, val label: String, val chip: String, val unit: String,
    val color: (AppColors) -> Color, val columns: Boolean = false, val div: Double = 1.0, val note: String? = null,
)

private val METRICS = listOf(
    Metric("sleep", "Sleep score", "Sleep", "", { it.sleep }),
    Metric("readiness", "Readiness score", "Readiness", "", { it.readiness }),
    Metric("activity", "Activity score", "Activity", "", { it.activity }),
    Metric("rhr", "Resting heart rate", "Resting HR", "bpm", { it.heart }),
    Metric("hrv", "Heart rate variability", "HRV", "ms", { it.hrv }),
    Metric("temp", "Skin temperature", "Skin temp", "°C", { it.zoneEngaged }),
    Metric("steps", "Steps", "Steps", "steps", { it.activity }, true),
    Metric("sleep_min", "Time asleep", "Time asleep", "h", { it.sleep }, true, 60.0),
    Metric("cardio_load", "Cardio load", "Load", "", { it.activity }, columns = true, note = "Heart-rate zone minutes, weighted by zone."),
    Metric("restorative_min", "Calm and still", "Calm and still", "min", { it.readiness }, columns = true, note = "Awake time with a calm heart rate and little movement."),
    Metric("breath_min", "Mindful minutes", "Mindful min", "min", { it.breathe }, columns = true, note = "Minutes of guided breathing per day."),
    Metric("fitness", "Fitness estimate", "Fitness", "", { it.heart }, note = "Estimated from resting heart rate and age. A trend, not a measurement."),
)

/** x = days since [first]; null values are already dropped. */
private class Pts(val first: LocalDate, val last: LocalDate, val v: List<Pair<Double, Double>>)

private fun parse(json: JsonElement?, div: Double): Pts? {
    val pts = (json.obj()?.get("points") as? JsonArray)?.mapNotNull { e -> e.obj()?.let { o -> day(o["date"])?.let { it to o } } } ?: return null
    // From the first day with a value, as trend() in Theme.kt.
    val first = pts.firstOrNull { it.second["value"].num() != null }?.first ?: return null
    fun col(k: String) = pts.filter { it.first >= first }.mapNotNull { (d, o) -> o[k].num()?.let { (d.toEpochDay() - first.toEpochDay()).toDouble() to it / div } }
    return Pts(first, pts.last().first, col("value"))
}

private fun Metric.format(v: Double) = when (key) {
    "steps" -> "%,d".format(v.roundToInt())
    "sleep_min", "temp" -> "%.1f".format(v)
    else -> v.roundToInt().toString()
}

/** [v] at the precision [format] shows, so that a word never disagrees with the figures beside it. */
private fun Metric.shown(v: Double) = if (key == "sleep_min" || key == "temp") (v * 10).roundToInt() / 10.0 else v.roundToInt().toDouble()

private val MARKER_AXIS = 49.dp // approx. width of the chart's y-axis labels, so markers align with the plot

@Composable
fun TrendsScreen(backend: Boolean?, openMonth: Boolean, openInsights: Boolean = false, onLinkHandled: () -> Unit) {
    var seg by rememberSaveable { mutableIntStateOf(0) } // Charts · Insights, as Body's Heart · Stress
    var monthOpen by rememberSaveable { mutableStateOf(openMonth) }
    var ym by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    LaunchedEffect(openMonth) { if (openMonth) { seg = 0; monthOpen = true; ym = YearMonth.now().toString(); onLinkHandled() } }
    LaunchedEffect(openInsights) { if (openInsights) { seg = 1; onLinkHandled() } }
    if (backend != true) return NoBackendTab("Trends", backend)
    val header = @Composable { Segmented(listOf("Charts", "Insights"), seg) { seg = it } }
    if (seg == 1) return InsightsScreen(header)
    val ctx = LocalContext.current
    var month by remember { mutableStateOf<JsonObject?>(null) }
    LaunchedEffect(ym) { month = runCatching { Api.month(ctx, ym).obj() }.getOrNull() }
    var m by remember { mutableStateOf(METRICS[0]) }
    // The temperature chip only once a ring has sent a night of it.
    var hasTemp by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { hasTemp = runCatching { parse(Api.trends(ctx, "temp", 365), 1.0)?.v?.isNotEmpty() == true }.getOrDefault(false) }
    var days by remember { mutableIntStateOf(30) }
    var data by remember { mutableStateOf<Pts?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var journal by remember { mutableStateOf<List<Pair<LocalDate, String>>>(emptyList()) }
    var week by remember { mutableStateOf<JsonObject?>(null) }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    suspend fun load() {
        Api.week(ctx).obj()?.let { week = it }
        runCatching {
            (Api.journal(ctx, days).obj()?.get("entries") as JsonArray).mapNotNull { it.obj() }.map {
                LocalDate.parse((it["date"] as JsonPrimitive).content) to (it["kind"] as JsonPrimitive).content
            }
        }.getOrNull()?.let { journal = it }
        runCatching { parse(Api.trends(ctx, m.key, days), m.div) }.getOrNull()?.let { data = it }
    }
    LaunchedEffect(m, days) {
        loaded = false
        data = null // another metric/range: never show the previous one's chart under the new label
        load()
        loaded = true
    }

    val c = AppTheme.colors
    LargeTitleScaffold("Trends", refreshing = refreshing, onRefresh = {
        scope.launch {
            refreshing = true
            try { load(); Api.month(ctx, ym).obj()?.let { month = it } } finally { refreshing = false }
        }
    }) {
        item { Box(Modifier.padding(bottom = AppSpace.m)) { header() } }
        item {
            androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(AppSpace.m)) {
                val ranges = listOf(30, 90, 365)
                Segmented(listOf("30 D", "90 D", "1 Y"), ranges.indexOf(days)) { days = ranges[it] }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                    METRICS.filter { it.key != "temp" || hasTemp }.forEach { x ->
                        val sel = x == m
                        Text(
                            x.chip, style = AppType.subhead.copy(fontWeight = FontWeight.Medium),
                            color = if (sel) c.onTint else c.label,
                            modifier = Modifier.clip(RoundedCornerShape(50))
                                .background(if (sel) Brush.horizontalGradient(listOf(x.color(c), c.light(x.color(c)))) else SolidColor(c.card))
                                .clickable { m = x }.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }
        item {
            InsetCard {
                val d = data
                if (!loaded) return@InsetCard Box(Modifier.height(300.dp))
                if (d == null || d.v.isEmpty()) return@InsetCard Text(
                    "Not enough data yet", style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(AppSpace.l),
                )
                val avg = d.v.map { it.second }.average()
                val dateFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
                Text(m.label, style = AppType.headline, modifier = Modifier.padding(start = AppSpace.l, top = AppSpace.l))
                Text("Average", style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.l))
                Text(
                    buildAnnotatedString {
                        append(m.format(avg))
                        if (m.unit.isNotEmpty()) withStyle(SpanStyle(fontSize = 17.sp, color = c.secondaryLabel)) { append(" ${m.unit}") }
                    },
                    style = AppType.largeTitle, modifier = Modifier.padding(start = AppSpace.l),
                )
                Text(
                    "${d.first.format(dateFmt)} – ${d.last.format(dateFmt)}", style = AppType.subhead, color = c.secondaryLabel,
                    modifier = Modifier.padding(start = AppSpace.l),
                )
                val usual = usualRange(d.v.map { m.shown(it.second) })
                val latest = m.shown(d.v.last().second)
                val figure = "${m.format(latest)} ${m.unit}".trim()
                Text(
                    // Columns are counts and today's is not finished, so they get the range without a word.
                    if (usual == null) "Learning your usual" else if (m.columns) "Usual ${rangeText(usual, m::format)} ${m.unit}".trim()
                    else "Latest $figure · ${usualText(latest, usual, m::format).replaceFirstChar { it.lowercase() }}",
                    style = AppType.subhead, color = c.secondaryLabel,
                    modifier = Modifier.padding(horizontal = AppSpace.l).semantics {
                        if (usual != null && !m.columns) contentDescription = usualSpoken(m.label, "latest $figure", latest, usual, m::format)
                    },
                )
                androidx.compose.runtime.key(m, days) { TrendChart(d, m, m.color(c), avg, usual) }
                val inPeriod = journal.filter { it.first >= d.first && it.first <= d.last }
                if (inPeriod.isNotEmpty()) {
                    val span = maxOf(d.last.toEpochDay() - d.first.toEpochDay(), 1L)
                    val dot = c.secondaryLabel
                    Canvas(Modifier.fillMaxWidth().height(10.dp).padding(start = AppSpace.l + MARKER_AXIS, end = AppSpace.l + (usual?.let { bandRoom(it, m::format, m.columns) } ?: 0.dp))) {
                        inPeriod.forEach {
                            val f = (it.first.toEpochDay() - d.first.toEpochDay()).toDouble() / span
                            drawCircle(dot, 2.5.dp.toPx(), Offset((f * size.width).toFloat(), size.height / 2))
                        }
                    }
                    Text(
                        "In your journal: " + inPeriod.groupingBy { it.second }.eachCount().entries.joinToString(", ") { "${KIND_LABEL[it.key] ?: it.key} ×${it.value}" },
                        style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(AppSpace.l),
                    )
                }
                m.note?.let {
                    Text(
                        it, style = AppType.footnote, color = c.secondaryLabel,
                        modifier = Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l, top = if (inPeriod.isEmpty()) AppSpace.l else 0.dp),
                    )
                }
            }
        }
        week?.let { item { WeekCard(it) } }
        month?.let { item { MonthCard(it, YearMonth.parse(ym), monthOpen, { monthOpen = !monthOpen }) { ym = it.toString() } } }
    }
}

private fun day(e: JsonElement?) = (e as? JsonPrimitive)?.contentOrNull?.let(LocalDate::parse)

/** Seven readiness rings, score means with ▲/▼ vs the previous week, best/worst night, steps + sleep; learning under 3 scored days; "Read the week" opens Reports. */
@Composable
private fun WeekCard(w: JsonObject) {
    val c = AppTheme.colors
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val days = (w["days"] as? JsonArray)?.mapNotNull { it.obj() } ?: return
    val fmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    val dow = DateTimeFormatter.ofPattern("EEE", Locale.getDefault())
    val scored = w["scored_days"].num()?.toInt() ?: 0
    InsetCard {
        Column(Modifier.padding(start = AppSpace.l, top = AppSpace.l, end = AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.m)) {
            Column {
                Text("Last 7 days", style = AppType.headline)
                Text("${day(w["start"])?.format(fmt)} – ${day(w["end"])?.format(fmt)}", style = AppType.footnote, color = c.secondaryLabel)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                days.forEach { d ->
                    val r = d["readiness"].num()
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ScoreRing(((r ?: 0.0) / 100).toFloat(), Modifier.size(28.dp), if (r == null) RingState.EMPTY else RingState.SOLID, label = "Readiness, ${spokenScore(r?.roundToInt())}") {
                            Text(
                                r?.roundToInt()?.toString() ?: "–", style = AppType.tab.copy(fontWeight = FontWeight.SemiBold),
                                color = if (r == null) c.secondaryLabel else c.label,
                            )
                        }
                        Text(
                            day(d["date"])?.dayOfWeek?.getDisplayName(java.time.format.TextStyle.NARROW, Locale.getDefault()).orEmpty(),
                            style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(top = AppSpace.xs),
                        )
                    }
                }
            }
            if (scored < 3) return@Column Text(
                "Learning your week · $scored/3 days scored. Your summary appears after 3.", style = AppType.subhead, color = c.secondaryLabel,
            )
            MeansRow(w)
            Text("▲▼ against the week before", style = AppType.footnote, color = c.secondaryLabel)
            val best = day(w["best_night"].obj()?.get("date"))
            val worst = day(w["worst_night"].obj()?.get("date"))?.takeIf { it != best }
            if (best != null) Text(listOfNotNull("Best night ${best.format(dow)}", worst?.let { "Worst ${it.format(dow)}" }).joinToString(" · "), style = AppType.subhead)
            val steps = w["steps_total"].num()
            val line = listOfNotNull(
                steps?.let { "Steps " + stepsText(it) },
                w["sleep_avg_min"].num()?.let { "Sleep ${duration(it.roundToInt())} avg" },
            ).joinToString(" · ")
            if (line.isNotEmpty()) Text(line, style = AppType.subhead)
        }
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) {
                haptic.tick()
                // Same route as Today's "Experiment today" row: MainActivity is singleTop.
                ctx.startActivity(android.content.Intent(ctx, com.nsheremet.circa.MainActivity::class.java).putExtra("open", "reports"))
            }.padding(AppSpace.l),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Read the week", style = AppType.body, color = c.tint, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Open Reports", tint = c.secondaryLabel)
        }
    }
}

private fun stepsText(v: Double) = if (v >= 10_000) "${(v / 1000).roundToInt()} k" else "%,d".format(v.roundToInt())

/** Sleep / Readiness / Activity means of [w] with ▲/▼ vs its `previous` block (week and month). */
@Composable
private fun MeansRow(w: JsonObject) {
    val c = AppTheme.colors
    val means = w["means"].obj()
    val prev = w["previous"].obj()?.get("means").obj()
    Row(Modifier.fillMaxWidth()) {
        listOf("sleep" to "Sleep", "readiness" to "Readiness", "activity" to "Activity").forEach { (k, label) ->
            val v = means?.get(k).num()?.roundToInt()
            val p = prev?.get(k).num()?.roundToInt()
            val delta = if (v != null && p != null) v - p else 0
            Column(Modifier.weight(1f)) {
                Text(label, style = AppType.footnote, color = c.secondaryLabel)
                Text(
                    buildAnnotatedString {
                        append(v?.toString() ?: "–")
                        // Every score here is better when higher, so up is good.
                        if (delta != 0) withStyle(SpanStyle(fontSize = 13.sp, color = if (delta > 0) c.goodText else c.badText)) {
                            append(if (delta > 0) " ▲$delta" else " ▼${-delta}")
                        }
                    },
                    style = AppType.headline,
                )
            }
        }
    }
}

private fun count(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

/** Collapsed: month + score means (or learning). Open: MonthPicker, means vs previous month, best week, totals, workouts, journal effects. */
@Composable
private fun MonthCard(mo: JsonObject, ym: YearMonth, open: Boolean, onToggle: () -> Unit, onMonth: (YearMonth) -> Unit) {
    val c = AppTheme.colors
    val scored = mo["scored_days"].num()?.toInt() ?: 0
    val means = mo["means"].obj()
    val turn by animateFloatAsState(if (open) 90f else 0f, label = "chevron")
    InsetCard {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(AppSpace.l), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(ym.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, Locale.getDefault()), style = AppType.headline)
                Text(
                    if (scored < 10) "Learning · $scored/10 days"
                    else listOf("sleep" to "Sleep", "readiness" to "Readiness", "activity" to "Activity")
                        .joinToString(" · ") { (k, l) -> "$l ${means?.get(k).num()?.roundToInt() ?: "–"}" },
                    style = AppType.subhead, color = c.secondaryLabel,
                )
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, if (open) "Collapse" else "Expand", tint = c.secondaryLabel, modifier = Modifier.rotate(turn))
        }
        if (!open) return@InsetCard
        Column(Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.m)) {
            MonthPicker(ym, onMonth)
            if (scored > 0) MeansRow(mo)
            if (scored < 10) return@Column Text(
                "Learning your month · $scored/10 days scored. Your summary appears after 10.", style = AppType.subhead, color = c.secondaryLabel,
            )
            mo["best_week"].obj()?.let { b ->
                val s = day(b["start"]); val e = day(b["end"])
                if (s != null && e != null) Text(
                    "Best week ${s.dayOfMonth}–${e.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))} · Readiness ${b["readiness"].num()?.roundToInt() ?: "–"}",
                    style = AppType.subhead,
                )
            }
            val totals = listOfNotNull(
                mo["steps_total"].num()?.let { "Steps " + stepsText(it) },
                mo["sleep_avg_min"].num()?.let { "Sleep ${duration(it.roundToInt())} avg" },
                mo["restorative_avg_min"].num()?.let { "Calm and still ${duration(it.roundToInt())} avg" },
            ).joinToString(" · ")
            if (totals.isNotEmpty()) Text(totals, style = AppType.subhead)
            val wk = mo["workouts"].obj()
            val n = wk?.get("count").num()?.toInt() ?: 0
            if (wk != null && n > 0) {
                val by = wk["by_kind"].obj()
                Text(
                    (listOf("ride" to "ride", "walk" to "walk", "workout" to "workout").mapNotNull { (k, w) ->
                        by?.get(k).num()?.toInt()?.takeIf { it > 0 }?.let { count(it, w) }
                    } + listOf(duration(wk["minutes"].num()?.roundToInt() ?: 0), "load ${wk["load"].num()?.roundToInt() ?: 0}")).joinToString(" · "),
                    style = AppType.subhead,
                )
            }
            val effects = (mo["effects"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty().take(3)
            if (effects.isEmpty()) Text("Keep journaling to see what mattered this month.", style = AppType.subhead, color = c.secondaryLabel)
            else Column {
                Text("What held up:", style = AppType.subhead.copy(fontWeight = FontWeight.SemiBold))
                effects.forEach { e ->
                    val k = (e["kind"] as? JsonPrimitive)?.content ?: return@forEach
                    val met = (e["metric"] as? JsonPrimitive)?.content ?: return@forEach
                    val d = e["delta"].num() ?: return@forEach
                    val who = if (k == "sick") "Feeling unwell" else KIND_LABEL[k] ?: k
                    // Scores read as plain points ("sleep score −6"), the rest in their unit.
                    val change = if (met.endsWith("_score")) d.roundToInt().let { if (it < 0) "−${-it}" else "+$it" } else metricDelta(met, d, null)
                    Text(
                        "$who → ${METRIC[met]?.second ?: met.replace('_', ' ')} $change over ${count(e["n_with"].num()?.toInt() ?: 0, "night")}",
                        style = AppType.subhead,
                    )
                }
            }
        }
    }
}

/** DayPicker for months: ‹ "MMMM yyyy" ›, › dead at this month, ‹ dead 12 months back. */
@Composable
private fun MonthPicker(ym: YearMonth, onChange: (YearMonth) -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val now = YearMonth.now()
    @Composable
    fun Chevron(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, to: YearMonth, enabled: Boolean) =
        Box(
            Modifier.size(44.dp).clip(AppShape.small).clickable(enabled = enabled) { haptic.tick(); onChange(to) },
            contentAlignment = Alignment.Center,
        ) { Icon(icon, name, tint = if (enabled) c.tint else c.secondaryLabel) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Chevron(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous month", ym.minusMonths(1), ym.isAfter(now.minusMonths(12)))
        Text(ym.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())), style = AppType.headline, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        Chevron(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next month", ym.plusMonths(1), ym.isBefore(now))
    }
}

/** iOS segmented control: rounded gray track, raised thumb under the selected option. */
@Composable
internal fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val c = AppTheme.colors
    Row(Modifier.fillMaxWidth().clip(AppShape.small).background(c.secondaryLabel.copy(alpha = 0.16f)).padding(2.dp)) {
        options.forEachIndexed { i, o ->
            val sel = i == selected
            Box(
                Modifier.weight(1f).height(32.dp).clip(RoundedCornerShape(8.dp))
                    .then(if (sel) Modifier.background(c.tint) else Modifier).clickable { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(o, style = AppType.footnote.copy(fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium), color = if (sel) c.onTint else c.secondaryLabel)
            }
        }
    }
}

/** Line (scores, rhr, hrv) or columns (steps, time asleep) in [color] with the [usual] band standing at the end; the average is a dashed line until there is a band. */
@Composable
private fun TrendChart(p: Pts, m: Metric, color: Color, avg: Double, usual: ClosedFloatingPointRange<Double>?) {
    if (p.v.isEmpty()) return
    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(p) {
        producer.runTransaction {
            if (m.columns) columnSeries { series(p.v.map { it.first }, p.v.map { it.second }) }
            else lineSeries { series(p.v.map { it.first }, p.v.map { it.second }) }
        }
    }
    val (lo, hi, step) = roundTicks(p.v.map { it.second } + listOfNotNull(usual?.start, usual?.endInclusive), zero = m.columns, minutes = m.unit == "min")
    val span = maxOf(p.last.toEpochDay() - p.first.toEpochDay(), 1L).toDouble()
    // Fixed x span from the first day with data; keeps a lone column column-sized instead of chart-wide.
    val range = CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = span, minY = lo, maxY = hi)
    val layer: CartesianLayer<*> = if (m.columns) {
        rememberColumnCartesianLayer(
            ColumnCartesianLayer.ColumnProvider.series(dayColumns(color)),
            columnCollectionSpacing = 1.dp,
            rangeProvider = range,
        )
    } else rememberLineCartesianLayer(LineCartesianLayer.LineProvider.series(pointLine(color)), rangeProvider = range)
    val last = p.v.last()
    val band = usual?.let { rememberStandingBand(last.first.takeIf { !m.columns }, last.second, it, span >= MONTH, m::format) }
    val kFmt = DecimalFormat("0.#")
    val dateFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    val byX = p.v.toMap()
    val unit = if (m.unit.isEmpty()) "" else " ${m.unit}"
    ScrubChartHost(
        rememberCartesianChart(
            layer,
            startAxis = startAxis(step, CartesianValueFormatter { _, y, _ -> if (y >= 1000) kFmt.format(y / 1000) + "k" else kFmt.format(y) }),
            endAxis = usual?.let { bandAxis(bandRoom(it, m::format, m.columns)) },
            bottomAxis = bottomAxis(CartesianValueFormatter { _, x, _ -> p.first.plusDays(x.toLong()).format(dateFmt) }, daySpacing(span)),
            marker = rememberScrubMarker(color) { x -> "${byX[x]?.let { m.format(it) + unit } ?: "—"} · ${p.first.plusDays(x.toLong()).format(dateFmt)}" },
            decorations = listOf(band ?: dashedLine(avg, AppTheme.colors.secondaryLabel)),
        ),
        producer, 220.dp,
    )
}
