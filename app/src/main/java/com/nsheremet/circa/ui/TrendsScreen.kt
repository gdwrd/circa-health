package com.nsheremet.circa.ui

import androidx.compose.ui.platform.LocalDensity
import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nsheremet.circa.Prefs.lastSyncMs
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
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs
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

/** The values of a metric by their day, as precise as they are shown; [usual] is where the last 14 of them usually fall, [base] the server's newest baseline. */
private class Series(val byDay: Map<LocalDate, Double>, val usual: ClosedFloatingPointRange<Double>?, val base: Double?)

/** Null without any value. */
private fun parse(json: JsonElement?, m: Metric): Series? {
    val points = (json.obj()?.get("points") as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
    val v = points.mapNotNull { o -> day(o["date"])?.let { d -> o["value"].num()?.let { d to m.shown(it / m.div) } } }
    return if (v.isEmpty()) null else Series(v.toMap(), usualRange(v.map { it.second }), points.mapNotNull { it["baseline"].num() }.lastOrNull()?.let { m.shown(it / m.div) })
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
    val monthOpen = rememberSaveable { mutableStateOf(openMonth) }
    var ym by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    LaunchedEffect(openMonth) { if (openMonth) { seg = 0; monthOpen.value = true; ym = YearMonth.now().toString(); onLinkHandled() } }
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
        if (o == null) loading() else if (o.week == null) loadFailed() else item(key = "week") { WeekCard(o.week) { m = it; days = 30; door = true } }
        item(key = "month") { MonthCard(monthNow?.json, monthNow != null, YearMonth.parse(ym), monthOpen) { to -> ym = to.toString() } }
        item(key = "explore") { Explorer(m, { m = it }, days, { days = it }, o?.hasTemp == true, exploredNow) }
    }
}

/** "Last 7 days" ([week] null: it could not be loaded), and whether a ring has sent a night of temperature, which gives that metric its chip. */
private data class Overview(val week: Week?, val hasTemp: Boolean)
private data class Week(val json: JsonObject, val start: LocalDate, val rows: List<WeekLine>)

/** One row of the week: the average of its days (from three on), the usual range and the change against the seven days before. */
private data class WeekLine(val m: Metric, val mean: Double?, val usual: ClosedFloatingPointRange<Double>?, val change: Remark?)

/** The answer for the month [ym]; [json] null: it could not be loaded. */
private data class Month(val ym: String, val json: JsonObject?)

/** The answer for [m] over [days]; [view] null: no values yet, or not loaded when [failed]. */
private class Explored(val m: Metric, val days: Int, val failed: Boolean, val view: View?)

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

private fun weekLine(m: Metric, t: Series, start: LocalDate): WeekLine {
    // Today's steps are still being counted, so a week of them is its finished days.
    val end = if (m.key in OF_THE_NIGHT) start.plusDays(6) else minOf(start.plusDays(6), LocalDate.now().minusDays(1))
    fun mean(from: LocalDate, to: LocalDate) = t.byDay.filterKeys { it in from..to }.values.takeIf { it.size >= 3 }?.average()?.let { m.shown(it) }
    val now = mean(start, end)
    val before = mean(start.minusDays(7), start.minusDays(1))
    return WeekLine(m, now, t.usual, if (now == null || before == null) null else m.change(now - before))
}

/** A difference without its sign and unit. */
private fun Metric.size(d: Double) = if (key == "sleep_min") duration((abs(d) * 60).roundToInt()) else format(abs(d))

/** "Latest: 2 bpm below your baseline of 56." */
private fun Metric.against(base: Double, latest: Double): String {
    val by = size(latest - base)
    return "Latest: " + (if (by == size(0.0)) "at" else "$by $unit".trim() + if (latest < base) " below" else " above") + " your baseline of ${format(base)}."
}

/** "↑ 2", said as "Up 2 on the week before"; both averages are already as precise as they are shown. */
private fun Metric.change(d: Double): Remark {
    val figure = size(d)
    val by = if (key == "steps") figure else "$figure $unit".trim()
    return changeRemark(d, figure, if (abs(d) < 1e-6) "The same as the week before" else "${if (d > 0) "Up" else "Down"} $by on the week before")
}

/** One place on the x axis: a day, seven days or a month. [n] of its days have a value; [value] is their average, null when they are too few. */
internal class TrendSpan(val from: LocalDate, val to: LocalDate, val n: Int, val value: Double?)

/** [byDay] from [first] to [last] for the range [days]: each day of 30, the average of every seven days up to [last] for 90 (from 4 values on), of each calendar month for a year (from 10). */
internal fun stretches(byDay: Map<LocalDate, Double>, first: LocalDate, last: LocalDate, days: Int): List<TrendSpan> {
    val starts = when (days) {
        30 -> generateSequence(last) { it.minusDays(1) }
        90 -> generateSequence(last.minusDays(6)) { it.minusDays(7) }
        else -> generateSequence(last.withDayOfMonth(1)) { it.minusMonths(1) }
    }
    val least = if (days == 30) 1 else if (days == 90) 4 else 10
    val out = mutableListOf<TrendSpan>()
    var to = last
    for (from in starts) {
        val v = byDay.filterKeys { it in from..to }.values
        out += TrendSpan(from, to, v.size, v.takeIf { it.size >= least }?.average())
        to = from.minusDays(1)
        if (from <= first) break
    }
    return out.reversed()
}

/** Where [date] stands on the axis of [this], 0 to 1; each stretch is equally wide. */
internal fun List<TrendSpan>.place(date: LocalDate): Float {
    val i = indexOfFirst { date <= it.to }.coerceAtLeast(0)
    val s = this[i]
    val long = s.to.toEpochDay() - s.from.toEpochDay() + 1
    return (i + (date.toEpochDay() - s.from.toEpochDay() + 0.5f) / long) / size
}

/** Whether [line] rose or fell between its ends by more than a quarter of the width of [usual] (averages move less than single days); null while the ends are less than [apart] places from each other. */
internal fun direction(line: List<Double?>, usual: ClosedFloatingPointRange<Double>?, apart: Int): String? {
    val a = line.indexOfFirst { it != null }
    val b = line.indexOfLast { it != null }
    if (usual == null || a < 0 || b - a < apart) return null
    val d = line[b]!! - line[a]!!
    return if (abs(d) <= (usual.endInclusive - usual.start) / 4) "Steady" else if (d > 0) "Going up" else "Going down"
}

/** A logged [kind] with 3 days or more on both sides: the days of the metric it could affect ([on]), their average and that of the [others] days without it. */
private class Compared(val kind: String, val on: List<LocalDate>, val with: Double, val without: Double, val others: Int)

/**
 * The days of [values] with and without [kind], split as the backend's insights.py does it: a thing [logged] on a day from [since] to yesterday
 * belongs to [tagDay], and the days beside one of feeling unwell are on neither side.
 */
internal fun splitDays(kind: String, metric: String, logged: Set<LocalDate>, values: Set<LocalDate>, since: LocalDate, today: LocalDate): Pair<List<LocalDate>, List<LocalDate>> {
    val (with, without) = generateSequence(since) { it.plusDays(1) }.takeWhile { it < today }.partition { it in logged }
    fun near(d: LocalDate) = kind == "sick" && (d.minusDays(1) in logged || d.plusDays(1) in logged)
    fun List<LocalDate>.valued() = map { tagDay(it, kind, metric) }.filter { it in values }
    return with.valued() to without.filterNot(::near).valued()
}

/** What the explorer draws. [average] leaves out a today that is still being counted; [line] is the 7-day average of the 30 days. */
private class View(
    val places: List<TrendSpan>, val line: List<Double?>, val today: Int?, val running: Boolean, val average: Double?, val count: String, val missing: Boolean,
    val latest: Pair<LocalDate, Double>?, val usual: ClosedFloatingPointRange<Double>?, val base: Double?, val direction: String?, val tags: List<Compared>, val few: String?,
)

private suspend fun loadExplored(ctx: Context, m: Metric, days: Int): Explored = withContext(Dispatchers.Default) {
    val journal = async { Api.journal(ctx, days).obj() }
    val answer = Api.trends(ctx, m.key, days)
    val series = parse(answer, m) ?: return@withContext Explored(m, days, answer == null, null)
    val now = LocalDate.now()
    val today = maxOf(now, series.byDay.keys.max())
    // A year is twelve calendar months, so what is left of the thirteenth goes.
    val all = if (days == 365) series.byDay.filterKeys { it >= today.withDayOfMonth(1).minusMonths(11) } else series.byDay
    val first = all.keys.minOrNull() ?: return@withContext Explored(m, days, false, null)
    val running = m.key !in OF_THE_NIGHT && today in all
    val done = if (running) all - today else all
    val places = stretches(if (days == 30) all else done, first, today, days)
    val line = if (days == 30) average7(places.map { done[it.from] }) else places.map { it.value }

    // A quick look at the phone in bed and a dose without a time are not counted, as in insights.py.
    val logged = (journal.await()?.get("entries") as? JsonArray).orEmpty().mapNotNull { it.obj() }.mapNotNull { e ->
        val kind = e["kind"].text() ?: return@mapNotNull null
        val value = e["value"].text().orEmpty()
        if (kind == "bp" || kind == "note" || kind == "medication" && value.isEmpty() || kind == "phone_in_bed" && (value.toIntOrNull() ?: 0) < 20) null
        else day(e["date"])?.let { kind to it }
    }.groupBy({ it.first }, { it.second })
    val since = now.minusDays(days - 1L)
    // Days before the medication began are another baseline.
    val started = if ("medication" in logged) day(Api.settings(ctx)?.get("medication_started")) else null
    val split = logged.map { (kind, on) ->
        kind to splitDays(kind, m.key, on.toSet(), done.keys, if (kind == "medication" && started != null) maxOf(since, started) else since, now)
    }.filter { it.second.first.isNotEmpty() }.sortedByDescending { it.second.first.size }
    val (enough, few) = split.partition { (_, d) -> d.first.size >= 3 && d.second.size >= 3 }
    fun mean(d: List<LocalDate>) = m.shown(d.map { done.getValue(it) }.average())
    val span = (today.toEpochDay() - first.toEpochDay()).toInt() + if (running) 0 else 1
    Explored(
        m, days, false,
        View(
            places, line, places.lastIndex.takeIf { days == 30 && today in all }, running, done.values.takeIf { it.isNotEmpty() }?.average(),
            "${done.size} of ${count(span, "day")}", done.size < span,
            done.maxByOrNull { it.key }?.toPair(), series.usual, series.base, direction(line, series.usual, if (days == 30) 7 else 1),
            enough.map { (kind, d) -> Compared(kind, d.first, mean(d.first), mean(d.second), d.second.size) },
            few.joinToString { (kind, d) -> "${KIND_LABEL[kind] ?: kind} (${count(d.first.size, "day")} with, ${d.second.size} without)" }.ifEmpty { null },
        ),
    )
}

/** Metrics dated by the morning a night ended. */
private val OF_THE_NIGHT = setOf("sleep", "sleep_min", "readiness", "rhr", "hrv", "temp", "fitness")

/** The day of [metric] that a thing logged on [date] belongs to: the night after it is dated a day later. Feeling unwell is about the day itself, as in the backend's insights.py. */
internal fun tagDay(date: LocalDate, kind: String, metric: String): LocalDate = if (metric in OF_THE_NIGHT && kind != "sick") date.plusDays(1) else date

/** "16 Dec – 22 Dec": the week Trends starts with; " · synced 19:32", or the day of it, only when that is more than an hour ago. */
internal fun trendsSubtitle(ctx: Context): String {
    val today = LocalDate.now()
    val dates = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    val synced = ctx.lastSyncMs.takeIf { it > 0 && System.currentTimeMillis() - it > DateUtils.HOUR_IN_MILLIS }?.let {
        " · synced " + if (DateUtils.isToday(it)) clock(it / 1000.0) else Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(dates)
    }.orEmpty()
    return "${today.minusDays(6).format(dates)} – ${today.format(dates)}$synced"
}

private val RANGES = listOf(30, 90, 365)

/** One metric over time: its chip, the range, the average and the latest day over the plot, and one logged thing at a time to compare with; its name opens what the plot shows in words. */
@Composable
private fun Explorer(
    m: Metric, onMetric: (Metric) -> Unit, days: Int, onDays: (Int) -> Unit, hasTemp: Boolean, now: Explored?,
) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    var compare by rememberSaveable { mutableStateOf<String?>(null) }
    val open = rememberSaveable { mutableStateOf(false) } // here, as the card below it goes away while a metric loads
    val metrics = remember(hasTemp) { METRICS.filter { it.key != "temp" || hasTemp } }
    val chips = rememberLazyListState(metrics.indexOf(m).coerceAtLeast(0))
    LaunchedEffect(m, metrics) { // a metric from another tab or from the week: its chip comes into view
        val i = metrics.indexOf(m)
        val l = chips.layoutInfo
        if (i >= 0 && l.visibleItemsInfo.none { it.index == i && it.offset >= 0 && it.offset + it.size <= l.viewportEndOffset }) chips.scrollToItem(i)
    }
    Section("Explore") {
        LazyRow(Modifier.padding(top = AppSpace.s), chips, PaddingValues(horizontal = AppSpace.l), horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            items(metrics, { it.key }) { x -> Chip(x.chip, x == m, { haptic.tick(); onMetric(x) }) }
        }
        Box(Modifier.padding(horizontal = AppSpace.l)) { Segmented(listOf("30 D", "90 D", "1 Y"), RANGES.indexOf(days)) { onDays(RANGES[it]) } }
        if (now == null) return@Section Box(Modifier.height(300.dp), contentAlignment = Alignment.Center) { Loading() }
        val v = now.view ?: return@Section EmptyPlot(if (now.failed) "Could not load this metric. Pull down to try again." else "Not enough data yet", Modifier.padding(AppSpace.l))
        val chosen = v.tags.firstOrNull { it.kind == compare }
        Opening(m.label, state = open, face = {
            v.average?.let { Average(m, it, v) }
            // A day that is still being counted has no word yet, so this is the last finished one.
            v.latest?.let { (on, value) -> BandRow("Latest · ${dayLabel(on)}", value, m.format(value), m.unit, v.usual, estimate = m.estimate, format = m::format) }
            Box(Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.m)) { TrendPlot(m, days, v, chosen?.takeUnless { crowded(it.on, days) }) }
        }) {
            val dates = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
            Note((usualText(null, v.usual, m::format) + if (v.usual != null) " ${m.unit}" else "").trim())
            if (v.base != null && v.latest != null) Note(m.against(v.base, v.latest.second))
            // The count and the direction only where [Average] leaves them out.
            Note(
                listOfNotNull(
                    "${v.places.first().from.format(dates)} – ${v.places.last().to.format(dates)}",
                    "${v.count} with a value".takeIf { !v.missing || v.average == null }, v.direction?.takeIf { it == "Steady" }?.lowercase(),
                ).joinToString(" · "),
            )
            m.legend(v, days)?.let { Note(it) }
            m.note?.let { Note(it) }
            v.few?.let { Note("Too few days to compare yet: $it.") }
        }
        if (v.tags.isNotEmpty()) Column(Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l)) {
            Text("Compare with", style = AppType.subhead)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                v.tags.forEach { t -> Chip(KIND_LABEL[t.kind] ?: t.kind, t == chosen, { haptic.tick(); compare = if (t == chosen) null else t.kind }) }
            }
            if (chosen != null) Text(m.sentence(chosen, days), Modifier.padding(top = AppSpace.s), style = AppType.body)
        }
    }
}

/** The average of the whole range as the figure, and beside it whether it is going up or down and how many days it knows, when some are missing; the rest is said. */
@Composable
private fun Average(m: Metric, value: Double, v: View) {
    val c = AppTheme.colors
    val spoken = "Average ${if (m.estimate) "about " else ""}${m.format(value)} ${m.unit}".trim() + listOfNotNull(v.count, v.direction?.lowercase()).joinToString("") { ", $it" }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = AppSpace.l).clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(AppSpace.m), verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
            Text(m.figure(value, AppType.largeTitle), style = AppType.largeTitle, modifier = Modifier.alignByBaseline())
            if (m.unit.isNotEmpty()) Text(m.unit, style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.alignByBaseline())
        }
        Column {
            v.direction?.takeIf { it != "Steady" }?.let { Text(it, style = AppType.headline) }
            Text(if (v.missing) "Average · ${v.count}" else "Average", style = AppType.footnote, color = c.secondaryLabel)
        }
    }
}

/** What was logged, as it reads after "after" and "on days with". */
private val TAG_WORDS = mapOf("late_meal" to "a late meal", "workout" to "a workout", "medication" to "a dose", "breathe" to "guided breathing")

/** "after alcohol", or "on days with alcohol" for what is measured on the same day. */
private fun Metric.tagWords(kind: String): String = when {
    kind == "sick" -> "on days you felt unwell"
    else -> (if (key in OF_THE_NIGHT) "after " else "on days with ") + (TAG_WORDS[kind] ?: (KIND_LABEL[kind] ?: kind).lowercase())
}

/** "Sleep score in the last 30 days: c. 74 after alcohol (5 days), c. 89 otherwise (22 days)." "What affects you" counts 90 days, so the range is named. */
private fun Metric.sentence(t: Compared, days: Int): String {
    fun figure(v: Double) = "${if (estimate) "c. " else ""}${format(v)} $unit".trim()
    return "$label in the last ${if (days == 365) "12 months" else "$days days"}: ${figure(t.with)} ${tagWords(t.kind)} (${count(t.on.size, "day")}), ${figure(t.without)} otherwise (${count(t.others, "day")})."
}

/** Whether most dots of [on] would touch the next one: a dot is as wide as a day of 90, and as three days of a year on a phone. The sentence says it all then. */
internal fun crowded(on: List<LocalDate>, days: Int): Boolean {
    val gaps = on.zipWithNext { a, b -> b.toEpochDay() - a.toEpochDay() }.sorted()
    return gaps.isNotEmpty() && gaps[gaps.size / 2] <= if (days == 30) 0 else if (days == 90) 1 else 3
}

/** What stands in the place of a plot that has nothing to draw; null when it has. */
private fun Metric.nothing(v: View, days: Int): String? = when {
    v.places.all { it.value == null } -> if (days == 90) "No week has the 4 days an average needs. 30 D shows each day." else "No month has the 10 days an average needs. 30 D shows each day."
    columns && v.places.all { (it.value ?: 0.0) == 0.0 } -> "0 $unit".trim() + " on every day shown."
    else -> null
}

/** The finished days of [v] outside the usual. */
private fun Metric.outside(v: View): Set<TrendSpan> =
    if (v.usual == null) emptySet() else v.places.filterIndexed { i, p -> p.value != null && !(v.running && i == v.today) && shown(p.value) !in v.usual }.toSet()

/** How to read the plot, for the opened part; null when there is nothing to explain. */
private fun Metric.legend(v: View, days: Int): String? = when {
    nothing(v, days) != null -> null
    days != 30 -> "Each ${if (columns) "column" else "point"}: the average of ${if (days == 90) "7 days" else "a month"}."
    else -> listOfNotNull(
        "Line: the average of 7 days.".takeIf { !columns && v.line.any { it != null } },
        (if (columns) "Dot over a column: outside your usual." else "Large dot: outside your usual.").takeIf { outside(v).isNotEmpty() },
    ).joinToString(" ").ifEmpty { null }
}

/** 30 days as dots with their 7-day average, or as columns; 90 days and a year as weekly and monthly averages. [tag] puts a dot under each day it could affect. */
@Composable
private fun TrendPlot(m: Metric, days: Int, v: View, tag: Compared?) {
    val daily = days == 30
    val known = v.places.count { it.value != null }
    m.nothing(v, days)?.let { return EmptyPlot(it) }
    val outside = if (daily) m.outside(v) else emptySet()
    // A today that is still being counted would stretch the axis of a line far down, so only the words above the plot give it.
    val points = remember(v) { slots(v.places.mapIndexed { i, p -> p.value.takeUnless { !m.columns && v.running && i == v.today } }) }
    val words = tag?.let { m.tagWords(it.kind).replaceFirstChar { x -> x.uppercase() } }
    val panels = remember(m, v, tag) {
        val scale = valueScale(points.map { it.y }, zero = m.columns, minutes = m.unit == "min", format = { if (m.key == "sleep_min") "${whole(it)} h" else whole(it) })
            // Columns keep room for the dot and the word over the highest one.
            .let { if (m.columns) Scale(it.lo, it.hi * 1.1, it.left, grid = true, under = false) else it }
        listOfNotNull(
            Panel(160.dp, scale) {
                if (m.columns) {
                    val top = points.indices.filter { points[it].y != null }.maxBy { points[it].y!! }
                    columns(points.map { it.y }, if (daily) v.today else points.lastIndex, outside = v.places.indices.filter { v.places[it] in outside }.toSet()) { i ->
                        if (i == top) m.format(points[i].y!!) else null
                    }
                } else if (daily) {
                    days(points, v.usual, v.today)
                    line(slots(v.line))
                    highLow(points, v.today) { m.format(it.y!!) }
                } else {
                    line(points, dots = true)
                    highLow(points, ring = true) { m.format(it.y!!) }
                }
            },
            if (tag == null) null else Panel(8.dp, Scale(under = false)) {
                val r = (area.width / (v.places.last().to.toEpochDay() - v.places.first().from.toEpochDay() + 1) / 2).coerceIn(1.5.dp.toPx(), 3.dp.toPx())
                tag.on.forEach { drawCircle(colors.tertiary, r, Offset(x(v.places.place(it)), area.center.y)) }
                label(words.orEmpty(), area.left, area.top)
            },
        )
    }
    val spoken = listOfNotNull(
        "${m.label}, average ${v.average?.let { "${if (m.estimate) "about " else ""}${m.format(it)} ${m.unit}".trim() } ?: "not known yet"}",
        if (daily) count(v.places.size, "day") else count(known, if (days == 90) "weekly average" else "monthly average"), v.direction?.lowercase(),
        if (daily && v.usual != null) "${count(outside.size, "day")} outside your usual" else null,
        tag?.let { "${count(it.on.size, "day")} marked: $words" },
    ).joinToString(", ")
    Plot(
        spoken, panels, trendTicks(v.places, days),
        rest = if (daily && v.running) "Today so far: ${m.format(v.places.last().value!!)} ${m.unit}".trim() else "",
        read = { x, _ -> (x * v.places.size).toInt().coerceAtMost(v.places.lastIndex).let { i -> Reading(points[i].x, m.reading(v, i, days)) } },
    )
}

/** Dates under days and weeks (the last day of each), names under months. */
private fun trendTicks(places: List<TrendSpan>, days: Int): List<Tick> {
    if (days == 30) return dateTicks(places.first().from, places.size)
    val format = DateTimeFormatter.ofPattern(if (days == 90) "d MMM" else "LLL", Locale.getDefault())
    val last = places.lastIndex
    return listOf(0, last / 3, last * 2 / 3, last).distinct().map { Tick(slot(it, places.size), places[it].to.format(format)) }
}

/** "Fri 27 Nov, 85, in your usual", "17 Dec – 23 Dec, average 86 of 6 days" or "November 2026, average 86 of 28 days". */
private fun Metric.reading(v: View, i: Int, days: Int): String {
    val p = v.places[i]
    val figure = p.value?.let { "${format(it)} $unit".trim() }
    if (days == 30) return "${dayLabel(p.from)}, " + when {
        figure == null -> "no value"
        v.running && i == v.today -> "$figure so far"
        v.usual == null -> figure
        else -> "$figure, ${usualWord(shown(p.value), v.usual)}"
    }
    val dates = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    val name = if (days == 90) "${p.from.format(dates)} – ${p.to.format(dates)}" else p.to.format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale.getDefault()))
    return "$name, " + if (figure != null) "average $figure of ${count(p.n, "day")}" else if (p.n == 0) "no values" else "only ${count(p.n, "day")}, no average"
}

@Composable
private fun Metric.figure(v: Double, style: TextStyle? = null) = format(v).let { if (estimate) circa(it, style) else AnnotatedString(it) }

private fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull
private fun day(e: JsonElement?) = e.text()?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** Each metric of [WEEK] as its average on its usual band with the change against the week before (a tap opens its days in the explorer), best and worst night; "Read the week" opens Reports. */
@Composable
private fun WeekCard(week: Week, onMetric: (Metric) -> Unit) {
    val w = week.json
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val openReports = LocalOpenReports.current
    val fmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    val dow = DateTimeFormatter.ofPattern("EEE", Locale.getDefault())
    val scored = w["scored_days"].num()?.toInt() ?: 0
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        SectionTitle("Last 7 days", "average")
        Group {
            week.rows.forEach { (m, mean, usual, change) ->
                BandRow(
                    m.chip.removeSuffix(" score"), mean, mean?.let(m::format) ?: "too few days", if (mean == null || m.key == "steps") "" else m.unit, usual,
                    estimate = m.estimate && mean != null, remark = change, format = m::format,
                ) { haptic.tick(); onMetric(m) }
            }
            Column(Modifier.padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                if (scored < 3) return@Column Text(
                    "Learning your week · $scored of 3 days", style = AppType.subhead, color = c.secondaryLabel,
                )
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
            GroupRow("Read the week", "${monday.format(fmt)} – ${monday.plusDays(6).format(fmt)}", Icons.Rounded.Description) { haptic.tick(); openReports(true) }
        }
    }
}

private fun stepsText(v: Double) = if (v >= 10_000) "${(v / 1000).roundToInt()} k" else "%,d".format(v.roundToInt())

private val SCORES = listOf("sleep" to "Sleep", "readiness" to "Readiness", "activity" to "Activity")

/** "up 2", "down 1" or "the same": the mean of [score] in [w] against its `previous` block; null without one to compare. */
internal fun change(w: JsonObject, score: String): String? {
    val v = w["means"].obj()?.get(score).num()?.roundToInt() ?: return null
    val p = w["previous"].obj()?.get("means").obj()?.get(score).num()?.roundToInt() ?: return null
    return if (v > p) "up ${v - p}" else if (v < p) "down ${p - v}" else "the same"
}

internal fun count(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

/** [mo] null: still on its way, or not loaded when [loaded]. Closed: the month's three score means, each with its change against the month before (or learning). Open: MonthPicker, best week, totals, workouts, journal effects. */
@Composable
private fun MonthCard(mo: JsonObject?, loaded: Boolean, ym: YearMonth, open: MutableState<Boolean>, onMonth: (YearMonth) -> Unit) {
    val c = AppTheme.colors
    val scored = mo?.get("scored_days").num()?.toInt() ?: 0
    val now = ym == YearMonth.now()
    val before = ym.minusMonths(1)
    val changes = SCORES.map { (k, _) -> mo?.let { change(it, k) } }
    fun name(m: YearMonth, style: java.time.format.TextStyle = java.time.format.TextStyle.FULL_STANDALONE) = m.month.getDisplayName(style, Locale.getDefault())
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        SectionTitle(if (now) "This month" else "Month", mo?.takeIf { scored < ym.lengthOfMonth() }?.let { "$scored of ${ym.lengthOfMonth()} days" })
        InsetCard {
            Opening({
                Column {
                    TitleAndFigure({ Text(name(ym), style = AppType.headline) }, {
                        Text(
                            "averages" + if (changes.any { it != null && it != "the same" }) " · vs ${name(before, java.time.format.TextStyle.SHORT_STANDALONE)}" else "",
                            style = AppType.footnote, color = c.secondaryLabel,
                        )
                    }, Modifier.padding(AppSpace.l), AppSpace.s)
                    Column(Modifier.underTitle().padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.m)) {
                        if (mo == null) return@Column if (loaded) Text("Could not load this month. Pull down to try again.", style = AppType.subhead, color = c.secondaryLabel)
                        // As high as the rings, so that the month picker below does not move away from the finger.
                        else Box(Modifier.heightIn(min = 108.dp), contentAlignment = Alignment.Center) { Loading() }
                        // At a large font a ring has its words beside it: a third of the card is too narrow for them.
                        val large = LocalDensity.current.fontScale > LARGE_FONT
                        if (scored >= 10 || open.value && scored > 0) FlowRow(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppSpace.m), maxItemsInEachRow = if (large) 1 else SCORES.size) {
                            SCORES.forEachIndexed { i, (k, label) ->
                                val v = mo["means"].obj()?.get(k).num()?.roundToInt()
                                val spoken = changes[i]?.let { ", $it ${if (it == "the same") "as" else "on"} ${name(before)}" }.orEmpty()
                                val ring = @Composable {
                                    ScoreRing((v ?: 0) / 100f, Modifier.size(64.dp), if (v == null) RingState.EMPTY else RingState.PROGRESS, label = "$label, ${spokenScore(v)}$spoken") {
                                        if (large && v != null) RingFigure(v, AppType.headline, 48.dp)
                                        else Text(v?.let { circa("$it") } ?: AnnotatedString("–"), style = AppType.headline)
                                    }
                                }
                                val words = @Composable {
                                    Text(label, Modifier.clearAndSetSemantics {}, style = AppType.subhead)
                                    changes[i]?.takeIf { it != "the same" }?.let {
                                        Text(it.replace("up", "↑").replace("down", "↓"), Modifier.clearAndSetSemantics {}, style = AppType.footnote, color = c.secondaryLabel)
                                    }
                                }
                                if (large) Row(Modifier.weight(1f), Arrangement.spacedBy(AppSpace.l), Alignment.CenterVertically) { ring(); Column { words() } }
                                else Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) { ring(); words() }
                            }
                        }
                        if (scored < 10) Text("Learning your month · $scored of 10 days", style = AppType.subhead, color = c.secondaryLabel)
                    }
                }
            }, state = open) {
                Box(Modifier.padding(horizontal = AppSpace.s)) { MonthPicker(ym, onMonth) }
                if (mo == null || scored < 10) return@Opening
                mo["best_week"].obj()?.let { b ->
                    val s = day(b["start"]); val e = day(b["end"])
                    if (s != null && e != null) GroupRow(
                        "Best week · ${s.dayOfMonth}–${e.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))}",
                        "Readiness ${b["readiness"].num()?.let { "c. ${it.roundToInt()}" } ?: "–"}",
                    )
                }
                mo["steps_total"].num()?.let { GroupRow("Steps", "in all", value = stepsText(it)) }
                mo["sleep_avg_min"].num()?.let { GroupRow("Time asleep", "a night, on average", value = circa(hoursText(it / 60))) }
                mo["restorative_avg_min"].num()?.let { GroupRow("Calm and still", "a day, on average", value = circa(duration(it.roundToInt()))) }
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
                if (effects.isEmpty()) Note("Keep journaling to see what mattered this month.")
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
