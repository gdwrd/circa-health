package com.nsheremet.circa.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.nsheremet.circa.Prefs.lastSyncMs
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.core.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.core.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.core.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.core.cartesian.data.columnSeries
import com.patrykandpatrick.vico.core.cartesian.data.lineSeries
import com.patrykandpatrick.vico.core.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.core.cartesian.layer.CartesianLayer
import com.patrykandpatrick.vico.core.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.core.cartesian.layer.LineCartesianLayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.coroutines.withContext
import java.text.DecimalFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.roundToInt

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull

/** One metric of `/trends`; [group] is its line of chips in the explorer, [div] converts the wire value to the displayed unit (minutes -> hours), [estimate] puts "c." before a figure. */
private class Metric(
    val key: String, val group: String, val label: String, val chip: String, val unit: String,
    val estimate: Boolean = false, val columns: Boolean = false, val div: Double = 1.0, val note: String? = null,
)

private val METRICS = listOf(
    Metric("sleep", "Sleep", "Sleep score", "Sleep score", "", estimate = true),
    Metric("sleep_min", "Sleep", "Time asleep", "Time asleep", "", estimate = true, columns = true, div = 60.0),
    Metric("readiness", "Recovery", "Readiness score", "Readiness", "", estimate = true),
    Metric("rhr", "Recovery", "Resting heart rate", "Resting heart rate", "bpm"),
    Metric("hrv", "Recovery", "Heart rate variability", "HRV", "ms"),
    Metric("temp", "Recovery", "Skin temperature", "Skin temperature", "°C"),
    Metric("activity", "Activity", "Activity score", "Activity score", "", estimate = true),
    Metric("steps", "Activity", "Steps", "Steps", "steps", columns = true),
    Metric("cardio_load", "Activity", "Cardio load", "Load", "", columns = true, note = "Heart-rate zone minutes, weighted by zone."),
    Metric("fitness", "Activity", "Fitness estimate", "Fitness", "", estimate = true, note = "Estimated from resting heart rate and age. A trend, not a measurement."),
    Metric("restorative_min", "Mind", "Calm and still", "Calm and still", "min", estimate = true, columns = true, note = "Awake time with a calm heart rate and little movement."),
    Metric("breath_min", "Mind", "Mindful minutes", "Mindful minutes", "min", columns = true, note = "Minutes of guided breathing per day."),
)

/** The rows of "Last 7 days", in this order. */
private val WEEK = listOf("sleep", "readiness", "activity", "rhr", "hrv", "sleep_min", "steps").map { k -> METRICS.first { it.key == k } }

/** x = days since [first]; null values are already dropped, and there is at least one other. */
private data class Pts(val first: LocalDate, val last: LocalDate, val v: List<Pair<Double, Double>>, val avg: Double, val usual: ClosedFloatingPointRange<Double>?)

private fun parse(json: JsonElement?, m: Metric): Pts? {
    val pts = (json.obj()?.get("points") as? JsonArray)?.mapNotNull { e -> e.obj()?.let { o -> day(o["date"])?.let { it to o } } } ?: return null
    // From the first day with a value, as trend() in Charts.kt.
    val first = pts.firstOrNull { it.second["value"].num() != null }?.first ?: return null
    val v = pts.mapNotNull { (d, o) -> o["value"].num()?.let { (d.toEpochDay() - first.toEpochDay()).toDouble() to it / m.div } }
    return Pts(first, pts.last().first, v, v.map { it.second }.average(), usualRange(v.map { m.shown(it.second) }))
}

private fun Metric.format(v: Double) = when (key) {
    "steps" -> "%,d".format(v.roundToInt())
    "sleep_min" -> hoursText(v)
    "temp" -> "%.1f".format(v)
    else -> v.roundToInt().toString()
}

/** "7 h 10": [hours] to the nearest five minutes, which is all an estimated night is known to. */
internal fun hoursText(hours: Double): String = ((hours * 12).roundToInt() * 5).let { "${it / 60} h ${"%02d".format(it % 60)}" }

/** [v] at the precision [format] shows, so that a word never disagrees with the figures beside it. */
private fun Metric.shown(v: Double) = when (key) {
    "sleep_min" -> (v * 12).roundToInt() / 12.0
    "temp" -> (v * 10).roundToInt() / 10.0
    else -> v.roundToInt().toDouble()
}

@Composable
fun TrendsScreen(backend: Boolean?, openMonth: Boolean, openInsights: Boolean = false, openMetric: String? = null, onMetricOpened: () -> Unit = {}, onLinkHandled: () -> Unit) {
    var seg by rememberSaveable { mutableIntStateOf(0) } // Charts · Insights, as Body's Heart · Stress
    var monthOpen by rememberSaveable { mutableStateOf(openMonth) }
    var ym by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    LaunchedEffect(openMonth) { if (openMonth) { seg = 0; monthOpen = true; ym = YearMonth.now().toString(); onLinkHandled() } }
    var m by remember { mutableStateOf(METRICS.firstOrNull { it.key == openMetric } ?: METRICS[0]) }
    var door by remember { mutableStateOf(false) } // a metric was handed over: its card is still to be scrolled into view
    LaunchedEffect(openMetric) { if (openMetric != null) { seg = 0; METRICS.firstOrNull { it.key == openMetric }?.let { m = it; door = true }; onMetricOpened() } }
    LaunchedEffect(openInsights) { if (openInsights) { seg = 1; onLinkHandled() } }
    if (backend != true) return NoBackendTab("Trends", backend)
    val header = @Composable { Segmented(listOf("Charts", "Insights"), seg) { seg = it } }
    if (seg == 1) return InsightsScreen(header)
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var overview by remember { mutableStateOf<Overview?>(null) }
    var month by remember { mutableStateOf<Month?>(null) }
    var explored by remember { mutableStateOf<Explored?>(null) }
    var days by remember { mutableIntStateOf(30) }
    // The last refresh each part has answered; the indicator shows until all three have.
    var overviewAt by remember { mutableIntStateOf(0) }
    var monthAt by remember { mutableIntStateOf(0) }
    var exploredAt by remember { mutableIntStateOf(0) }
    LoadWhenShown(refresh) { val at = refresh; overview = loadOverview(ctx); overviewAt = at }
    LoadWhenShown(ym, refresh) { val at = refresh; val asked = ym; month = Month(asked, Api.month(ctx, asked).obj()); monthAt = at }
    LoadWhenShown(m, days, refresh) { val at = refresh; explored = loadExplored(ctx, m, days); exploredAt = at }
    val monthNow = month?.takeIf { it.ym == ym }
    val exploredNow = explored?.takeIf { it.m == m && it.days == days }
    val list = rememberLazyListState()
    LaunchedEffect(door) {
        if (!door) return@LaunchedEffect
        // Cards that arrive above would push the explorer down again, so all of them come first.
        snapshotFlow { overview != null && month?.ym == ym && explored?.let { it.m == m && it.days == days } == true }.first { it }
        repeat(2) { withFrameNanos {} } // composed, then laid out
        list.scrollToItem(list.layoutInfo.totalItemsCount - 1) // the explorer is the last item
        door = false
    }

    LargeTitleScaffold("Trends", refreshing = refresh > minOf(overviewAt, monthAt, exploredAt), onRefresh = { refresh++ }, subtitle = trendsSubtitle(ctx), listState = list) {
        item { header() }
        val o = overview
        if (o == null) loading() else if (o.week == null) loadFailed() else item(key = "week") { WeekCard(o.week) }
        item(key = "month") { MonthCard(monthNow?.json, monthNow != null, YearMonth.parse(ym), monthOpen, { monthOpen = !monthOpen }) { to -> ym = to.toString() } }
        item(key = "explore") { Explorer(m, { m = it }, days, { days = it }, o?.hasTemp == true, exploredNow) }
    }
}

/** "Last 7 days" ([week] null: it could not be loaded), and whether a ring has sent a night of temperature, which gives that metric its chip. */
private data class Overview(val week: Week?, val hasTemp: Boolean)
private data class Week(val json: JsonObject, val start: LocalDate, val rows: List<WeekLine>)

/** One row of the week: the seven days, their average (from three days on) and the usual range. */
private data class WeekLine(val m: Metric, val days: List<Double?>, val mean: Double?, val usual: ClosedFloatingPointRange<Double>?)

/** The answer for the month [ym]; [json] null: it could not be loaded. */
private data class Month(val ym: String, val json: JsonObject?)

/** The answer for [m] over [days]; [d] null: no values yet, or not loaded when [failed]. [tags]: what was logged, with its days. */
private data class Explored(val m: Metric, val days: Int, val failed: Boolean, val d: Pts?, val tags: List<Pair<String, List<LocalDate>>>)

private suspend fun loadOverview(ctx: Context): Overview = withContext(Dispatchers.Default) {
    // Side by side, so that a server that is down costs one timeout. A month of each: the usual range needs the last 14 values.
    val week = async { Api.week(ctx).obj() }
    val temp = async { Api.trends(ctx, "temp", 365) }
    val answers = WEEK.map { async { Api.trends(ctx, it.key, 30) } }.awaitAll()
    val json = week.await()
    val start = day(json?.get("start"))
    val rows = if (start == null) emptyList() else WEEK.zip(answers).mapNotNull { (m, a) -> parse(a, m)?.let { weekLine(m, it, start) } }
    Overview(if (json == null || start == null) null else Week(json, start, rows), parse(temp.await(), METRICS.first { it.key == "temp" }) != null)
}

private fun weekLine(m: Metric, t: Pts, start: LocalDate): WeekLine {
    val byDay = t.v.associate { (x, v) -> t.first.plusDays(x.toLong()) to m.shown(v) }
    val days = (0L..6).map { byDay[start.plusDays(it)] }
    return WeekLine(m, days, days.filterNotNull().takeIf { it.size >= 3 }?.average()?.let { m.shown(it) }, t.usual)
}

private suspend fun loadExplored(ctx: Context, m: Metric, days: Int): Explored = withContext(Dispatchers.Default) {
    val journal = async { Api.journal(ctx, days).obj() }
    val answer = Api.trends(ctx, m.key, days)
    val d = parse(answer, m)
    val tags = (journal.await()?.get("entries") as? JsonArray).orEmpty().mapNotNull { e ->
        val kind = (e.obj()?.get("kind") as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        day(e.obj()?.get("date"))?.let { kind to tagDay(it, kind, m.key) }
    }.filter { d != null && it.second >= d.first && it.second <= d.last }
        .groupBy({ it.first }, { it.second }).mapValues { it.value.distinct() }.toList().sortedByDescending { it.second.size }
    Explored(m, days, answer == null, d, tags)
}

/** Metrics dated by the morning a night ended. */
private val OF_THE_NIGHT = setOf("sleep", "sleep_min", "readiness", "rhr", "hrv", "temp", "fitness")

/** The day of [metric] that a thing logged on [date] belongs to: the night after it is dated a day later. Feeling unwell is about the day itself, as in the backend's insights.py. */
internal fun tagDay(date: LocalDate, kind: String, metric: String): LocalDate = if (metric in OF_THE_NIGHT && kind != "sick") date.plusDays(1) else date

/** "16 Dec – 22 Dec · synced 19:32": the week Trends starts with. */
internal fun trendsSubtitle(ctx: Context): String {
    val today = LocalDate.now()
    val dates = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    val synced = ctx.lastSyncMs.takeIf { DateUtils.isToday(it) }?.let { " · synced ${clock(it / 1000.0)}" }.orEmpty()
    return "${today.minusDays(6).format(dates)} – ${today.format(dates)}$synced"
}

private val RANGES = listOf(30, 90, 365)

/** One metric over time: its chip, the range, the chart with its usual band standing at the end, and what was logged on those days. */
@Composable
private fun Explorer(
    m: Metric, onMetric: (Metric) -> Unit, days: Int, onDays: (Int) -> Unit, hasTemp: Boolean, now: Explored?,
) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    Section("Explore", "one metric over time") {
        Column(Modifier.padding(start = AppSpace.l, top = AppSpace.l, end = AppSpace.l)) {
            METRICS.filter { it.key != "temp" || hasTemp }.groupBy { it.group }.forEach { (group, metrics) ->
                Text(group, style = AppType.footnote, color = c.secondaryLabel)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                    metrics.forEach { x -> Chip(x.chip, x == m, { haptic.tick(); onMetric(x) }) }
                }
            }
            Box(Modifier.padding(top = AppSpace.s)) { Segmented(listOf("30 D", "90 D", "1 Y"), RANGES.indexOf(days)) { onDays(RANGES[it]) } }
        }
        if (now == null) return@Section Box(Modifier.height(300.dp), contentAlignment = Alignment.Center) { Loading() }
        val d = now.d ?: return@Section Text(
            if (now.failed) "Could not load this metric. Pull down to try again." else "Not enough data yet", style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(AppSpace.l),
        )
        val dateFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
        Row(Modifier.padding(start = AppSpace.l, top = AppSpace.l, end = AppSpace.l), horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            Text(m.label, style = AppType.headline, modifier = Modifier.weight(1f).alignByBaseline())
            Text("${d.first.format(dateFmt)} – ${d.last.format(dateFmt)}", style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.alignByBaseline())
        }
        val avg = d.avg
        val usual = d.usual
        var plot by remember(m, days) { mutableStateOf<Pair<Float, Float>?>(null) }
        androidx.compose.runtime.key(m, days) { TrendChart(d, m, c.tint, avg, usual) { plot = it } }
        Column(Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            val span = maxOf(d.last.toEpochDay() - d.first.toEpochDay(), 1L)
            now.tags.forEach { (kind, on) -> NotchRow(KIND_LABEL[kind] ?: kind, on.map { (it.toEpochDay() - d.first.toEpochDay()).toFloat() / span }, plot) }
            val latest = m.shown(d.v.last().second)
            val figure = "${m.format(latest)} ${m.unit}".trim()
            val about = if (m.estimate) "about " else ""
            // Columns are counts and today's is not finished, so they get the range without a word.
            val word = if (usual == null) "Learning your usual" else if (m.columns) "Usual ${rangeText(usual, m::format)} ${m.unit}".trim()
            else "Latest ${if (m.estimate) "c. " else ""}$figure · ${usualText(latest, usual, m::format).replaceFirstChar { it.lowercase() }}"
            val count = "${d.v.size} of ${d.last.toEpochDay() - d.first.toEpochDay() + 1} days"
            val spoken = "${m.label}, average $about${m.format(avg)} ${m.unit}".trim() + ". " +
                (if (usual == null || m.columns) word.replace("–", " to ") else usualSpoken("Latest", "$about$figure", latest, usual, m::format)) + ". $count"
            Row(
                Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
                horizontalArrangement = Arrangement.spacedBy(AppSpace.m), verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                    Text(m.figure(avg, AppType.largeTitle), style = AppType.largeTitle, modifier = Modifier.alignByBaseline())
                    if (m.unit.isNotEmpty()) Text(m.unit, style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.alignByBaseline())
                }
                Text("Average of $count\n$word", style = AppType.footnote, color = c.secondaryLabel)
            }
            m.note?.let { Text(it, style = AppType.footnote, color = c.secondaryLabel) }
        }
    }
}

@Composable
private fun Metric.figure(v: Double, style: TextStyle? = null) = format(v).let { if (estimate) circa(it, style) else AnnotatedString(it) }

/** What was logged as [name], on a hairline of its own under the plot: a notch at each of [at] (0..1) along [plot], where the chart has its first and last day in px (null until it is drawn). */
@Composable
private fun NotchRow(name: String, at: List<Float>, plot: Pair<Float, Float>?) {
    val c = AppTheme.colors
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            Text(name, style = AppType.footnote.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
            Text(count(at.size, "day"), style = AppType.footnote, color = c.secondaryLabel)
        }
        Box(Modifier.fillMaxWidth().height(14.dp), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.separator))
            plot?.let { (from, to) -> at.forEach { f -> Notch(Modifier.offset { IntOffset((from + f * (to - from) - 1.dp.toPx()).roundToInt(), 0) }.height(14.dp)) } }
        }
    }
}

private fun day(e: JsonElement?) = (e as? JsonPrimitive)?.contentOrNull?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** Each metric of [WEEK] as its average and seven days on its usual band, the change against the week before, best and worst night; "Read the week" opens Reports. */
@Composable
private fun WeekCard(week: Week) {
    val w = week.json
    val start = week.start
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val openReports = LocalOpenReports.current
    val fmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    val dow = DateTimeFormatter.ofPattern("EEE", Locale.getDefault())
    val scored = w["scored_days"].num()?.toInt() ?: 0
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        SectionTitle("Last 7 days", "average · ${start.format(dow)} to ${start.plusDays(6).format(dow)}")
        Group {
            week.rows.forEach { WeekRow(it, start) }
            Column(Modifier.padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                if (scored < 3) return@Column Text(
                    "Learning your week · $scored/3 days scored. Your summary appears after 3.", style = AppType.subhead, color = c.secondaryLabel,
                )
                changes(w)?.let { Text("Against the week before: $it", style = AppType.subhead) }
                val best = day(w["best_night"].obj()?.get("date"))
                val worst = day(w["worst_night"].obj()?.get("date"))?.takeIf { it != best }
                val line = listOfNotNull(
                    best?.let { "Best night ${it.format(dow)}" }, worst?.let { "Worst ${it.format(dow)}" },
                    w["steps_total"].num()?.let { "${stepsText(it)} steps in all" },
                ).joinToString(" · ")
                if (line.isNotEmpty()) Text(line, style = AppType.subhead)
            }
            // The last finished Monday to Sunday, the week Reports opens on.
            val monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1)
            GroupRow("Read the week", "Week report · ${monday.format(fmt)} – ${monday.plusDays(6).format(fmt)}", Icons.Rounded.Description) { haptic.tick(); openReports(true) }
        }
    }
}

/** The seven days from [start]: their average (from three days on) with its word, and the days themselves beside the usual band. */
@Composable
private fun WeekRow(line: WeekLine, start: LocalDate) {
    val c = AppTheme.colors
    val (m, days, mean, usual) = line
    val title = m.chip.removeSuffix(" score")
    // Today's steps are still being counted, so they get the range without a word.
    val word = if (m.key == "steps" && usual != null) "Usual ${rangeText(usual, m::format)}" else usualText(mean, usual, m::format)
    val dow = DateTimeFormatter.ofPattern("EEEE", Locale.getDefault())
    val spoken = "$title, last 7 days, average " + (mean?.let { "${if (m.estimate) "about " else ""}${m.format(it)} ${m.unit}".trim() } ?: "not known yet") + ". " +
        word.replace("–", " to ") + ". " + days.mapIndexed { i, v -> "${start.plusDays(i.toLong()).format(dow)} ${v?.let(m::format) ?: "no value"}" }.joinToString(", ")
    Box(Modifier.clearAndSetSemantics { contentDescription = spoken }) {
        GroupRow(title, word, trailing = {
            Column(horizontalAlignment = Alignment.End) {
                Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                    Text(mean?.let { m.figure(it) } ?: AnnotatedString("–"), style = AppType.headline, modifier = Modifier.alignByBaseline())
                    if (mean != null && m.unit.isNotEmpty() && m.key != "steps") Text(m.unit, style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.alignByBaseline())
                }
                Sparkline(days, usual)
            }
        })
    }
}

private fun stepsText(v: Double) = if (v >= 10_000) "${(v / 1000).roundToInt()} k" else "%,d".format(v.roundToInt())

private val SCORES = listOf("sleep" to "Sleep", "readiness" to "Readiness", "activity" to "Activity")

/** "Sleep up 2 · Readiness down 1 · Activity the same": the score means of [w] against its `previous` block (week and month); null without one to compare. */
internal fun changes(w: JsonObject): String? = SCORES.mapNotNull { (k, label) ->
    val v = w["means"].obj()?.get(k).num()?.roundToInt() ?: return@mapNotNull null
    val p = w["previous"].obj()?.get("means").obj()?.get(k).num()?.roundToInt() ?: return@mapNotNull null
    label + if (v > p) " up ${v - p}" else if (v < p) " down ${p - v}" else " the same"
}.joinToString(" · ").ifEmpty { null }

internal fun count(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

/** [mo] null: still on its way, or not loaded when [loaded]. Closed: the month's three score means and their change (or learning). Open: MonthPicker, best week, totals, workouts, journal effects. */
@Composable
private fun MonthCard(mo: JsonObject?, loaded: Boolean, ym: YearMonth, open: Boolean, onToggle: () -> Unit, onMonth: (YearMonth) -> Unit) {
    val c = AppTheme.colors
    val scored = mo?.get("scored_days").num()?.toInt() ?: 0
    val now = ym == YearMonth.now()
    fun name(m: YearMonth) = m.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, Locale.getDefault())
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        SectionTitle(if (now) "This month" else "Month", mo?.let { "$scored of ${ym.lengthOfMonth()} days" })
        Group {
            Column(
                Modifier.clickable(role = Role.Button, onClick = onToggle).padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.m),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.s), verticalAlignment = Alignment.CenterVertically) {
                    Text(name(ym), style = AppType.headline, modifier = Modifier.weight(1f))
                    Text(if (now) "averages so far" else "averages", style = AppType.footnote, color = c.secondaryLabel)
                    ExpandChevron(open)
                }
                if (mo == null) return@Column if (loaded) Text("Could not load this month. Pull down to try again.", style = AppType.subhead, color = c.secondaryLabel) else Loading()
                if (scored >= 10 || open && scored > 0) {
                    Row(Modifier.fillMaxWidth()) {
                        SCORES.forEach { (k, label) ->
                            val v = mo["means"].obj()?.get(k).num()?.roundToInt()
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                                ScoreRing((v ?: 0) / 100f, Modifier.size(64.dp), if (v == null) RingState.EMPTY else RingState.PROGRESS, label = "$label, ${spokenScore(v)}") {
                                    Text(v?.let { circa("$it") } ?: AnnotatedString("–"), style = AppType.headline)
                                }
                                Text(label, Modifier.clearAndSetSemantics {}, style = AppType.footnote, color = c.secondaryLabel)
                            }
                        }
                    }
                    changes(mo)?.let { Text("Against ${name(ym.minusMonths(1))}: $it", style = AppType.subhead) }
                }
                if (scored < 10) Text(
                    "Learning your month · $scored/10 days scored. Your summary appears after 10.", style = AppType.subhead, color = c.secondaryLabel,
                )
            }
            if (!open) return@Group
            Box(Modifier.padding(horizontal = AppSpace.s)) { MonthPicker(ym, onMonth) }
            if (mo == null || scored < 10) return@Group
            mo["best_week"].obj()?.let { b ->
                val s = day(b["start"]); val e = day(b["end"])
                if (s != null && e != null) GroupRow(
                    "Best week · ${s.dayOfMonth}–${e.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))}",
                    "Readiness ${b["readiness"].num()?.let { "c. ${it.roundToInt()}" } ?: "–"}",
                )
            }
            mo["steps_total"].num()?.let { GroupRow("Steps", "in all", value = stepsText(it)) }
            mo["sleep_avg_min"].num()?.let { GroupRow("Time asleep", "a night, on average", trailing = { Text(circa(hoursText(it / 60)), style = AppType.headline) }) }
            mo["restorative_avg_min"].num()?.let { GroupRow("Calm and still", "a day, on average", trailing = { Text(circa(duration(it.roundToInt())), style = AppType.headline) }) }
            val wk = mo["workouts"].obj()
            val n = wk?.get("count").num()?.toInt() ?: 0
            if (wk != null && n > 0) {
                val by = wk["by_kind"].obj()
                GroupRow(
                    "Workouts",
                    (listOf("ride", "walk", "workout").mapNotNull { k ->
                        by?.get(k).num()?.toInt()?.takeIf { it > 0 }?.let { count(it, k) }
                    } + listOf(duration(wk["minutes"].num()?.roundToInt() ?: 0), "load ${wk["load"].num()?.roundToInt() ?: 0}")).joinToString(" · "),
                    value = "$n",
                )
            }
            val effects = (mo["effects"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty().take(3)
            if (effects.isEmpty()) Text("Keep journaling to see what mattered this month.", style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(AppSpace.l))
            else GroupRow("What held up", effects.mapNotNull { e ->
                val k = (e["kind"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                val met = (e["metric"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                val d = e["delta"].num() ?: return@mapNotNull null
                val who = if (k == "sick") "Feeling unwell" else KIND_LABEL[k] ?: k
                // Scores read as plain points ("sleep score −6"), the rest in their unit.
                val change = if (met.endsWith("_score")) d.roundToInt().let { if (it < 0) "−${-it}" else "+$it" } else metricDelta(met, d, null)
                "$who: ${METRIC[met]?.second ?: met.replace('_', ' ')} $change over ${count(e["n_with"].num()?.toInt() ?: 0, "night")}"
            }.joinToString("\n"))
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
            Modifier.size(48.dp).clip(AppShape.small).clickable(enabled = enabled) { haptic.tick(); onChange(to) },
            contentAlignment = Alignment.Center,
        ) { Icon(icon, name, tint = if (enabled) c.tint else c.secondaryLabel) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Chevron(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous month", ym.minusMonths(1), ym.isAfter(now.minusMonths(12)))
        Text(ym.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())), style = AppType.headline, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        Chevron(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next month", ym.plusMonths(1), ym.isBefore(now))
    }
}

/** Line (scores, rhr, hrv) or columns (steps, time asleep) in [color] with the [usual] band standing at the end; the average is a dashed line until there is a band. [onPlot] gets where the first and the last day stand, in px. */
@Composable
private fun TrendChart(p: Pts, m: Metric, color: Color, avg: Double, usual: ClosedFloatingPointRange<Double>?, onPlot: (Pair<Float, Float>) -> Unit) {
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
            decorations = listOf(band ?: dashedLine(avg, AppTheme.colors.secondaryLabel), remember { PlotEnds(onPlot) }),
        ),
        producer, 220.dp,
    )
}

/** Draws nothing: it tells where the chart has its first and last day, so that the notch rows under it line up. */
private class PlotEnds(private val onPlot: (Pair<Float, Float>) -> Unit) : Decoration {
    override fun drawUnderLayers(context: CartesianDrawingContext) = with(context) { onPlot(px(ranges.minX) to px(ranges.maxX)) }
}
