package com.nsheremet.circa.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.core.content.ContextCompat
import com.nsheremet.circa.Prefs.ringAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Row
import kotlinx.serialization.json.contentOrNull
import java.time.LocalTime
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.nsheremet.circa.Prefs.lastSyncMs

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull
private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull

private const val SLOT_S = 300.0
private const val HALF_S = 1800.0

/** How many of the answers of [HeartPage] belong to its day; the others are the same for every day. */
private const val DAY_ANSWERS = 3

/** A named stretch of time in epoch seconds. */
internal class Stretch(val from: Double, val until: Double, val word: String)

/** The readings of one half hour: the lowest and the highest bpm, and whether the night's sleep covers its middle. */
internal class HalfHour(val low: Int, val high: Int, val asleep: Boolean)

/** The answers for [date] ([raw], in the order HeartScreen asks for them) and all that the page draws from them. [synced] is the phone's last sync with the ring; all times are epoch seconds. */
internal class HeartPage(val date: LocalDate, val raw: List<JsonElement?>, val synced: Double) {
    val t0 = midnight(date)
    val t1 = midnight(date.plusDays(1))
    val count = ((t1 - t0) / HALF_S).roundToInt() // 48, but 46 or 50 when the clocks change

    /** (epoch s, bpm); null when the answer did not come. The server adds the reading of the next midnight, which is not this day's. */
    val beats = (raw[0].obj()?.get("points") as? JsonArray)
        ?.mapNotNull { o -> o.obj()?.let { p -> p["t"].num()?.let { t -> p["bpm"].num()?.let { t to it } } } }
        ?.filter { it.first >= t0 && it.first < t1 }?.sortedBy { it.first }
    val breaths = (raw[0].obj()?.get("breaths") as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
    val rhr = trend(raw[3])
    val hrv = trend(raw[4])
    val resting = usualOn(rhr, date)
    private val windowH = raw[5].obj()?.get("medication_window_h").num() ?: 6.0
    private val entries = (raw[6].obj()?.get("entries") as? JsonArray)?.mapNotNull { it.obj() }?.reversed() // oldest first

    /** One reading per day (the last one). Null when the journal did not come. */
    val bp = entries?.filter { it["kind"].str() == "bp" }?.mapNotNull { e ->
        val v = e["value"].str()?.split("/")?.mapNotNull { it.toIntOrNull() }
        if (v?.size == 2) runCatching { Triple(LocalDate.parse(e["date"].str()), v[0], v[1]) }.getOrNull() else null
    }?.associateBy { it.first }?.values?.toList()

    /** Doses whose active window reaches into the day. */
    val doses = entries.orEmpty().filter { it["kind"].str() == "medication" }.mapNotNull {
        runCatching { LocalDate.parse(it["date"].str()).atTime(LocalTime.parse(it["value"].str())).atZone(ZoneId.systemDefault()).toEpochSecond().toDouble() }.getOrNull()
    }.map { Stretch(it, it + windowH * 3600, "dose active") }.filter { it.from <= System.currentTimeMillis() / 1000 && it.touches(t0, t1) }.sortedBy { it.from }

    private val nights = listOf(raw[1] to date.minusDays(1), raw[2] to date) // the night that ended on [date] and the one that began on it, by their evenings
    val asleep = night("bed_start", "bed_end", "Asleep")
    val settling = night("wind_down", "bed_start", "settling")
    val moves = (raw[1].obj()?.get("workouts") as? JsonArray)?.mapNotNull { it.obj() }.orEmpty().mapNotNull { o -> span(o, o["kind"].str() ?: "workout") }
    val breathing = breaths.mapNotNull { span(it, "breathing") }

    /** One per half hour of the day; null without a reading. */
    val halves = beats.orEmpty().groupBy { ((it.first - t0) / HALF_S).toInt() }.let { by ->
        List(count) { i ->
            val middle = t0 + (i + 0.5) * HALF_S
            by[i]?.map { it.second.roundToInt() }?.let { b -> HalfHour(b.min(), b.max(), asleep.any { middle >= it.from && middle < it.until }) }
        }
    }

    /** Where the ring was off: holes in the readings up to the last sync, less the time asleep, which the ring did measure. Past the last sync nothing is known. */
    val off = heartHoles(
        beats.orEmpty().map { floor((it.first - t0) / SLOT_S) }.distinct(), 0.0,
        (minOf(synced, t1) - t0).takeIf { beats.orEmpty().isNotEmpty() && it + t0 >= beats!!.last().first }?.let { it / SLOT_S },
    ).map { (a, b) -> Stretch(t0 + a * SLOT_S, t0 + b * SLOT_S, "ring off") }.without(asleep)

    fun x(t: Double) = ((t - t0) / (t1 - t0)).coerceIn(0.0, 1.0).toFloat()

    /** What happens in half hour [i] seen from [now]: "15:00–15:30, 68–114 bpm, walk". */
    fun read(i: Int, now: Double): String {
        val from = t0 + i * HALF_S
        val until = from + HALF_S
        val h = halves[i]
        val value = when {
            h != null -> rangeText(h.low.toDouble()..h.high.toDouble()) + " bpm"
            from >= now -> "still ahead"
            off.any { it.touches(from, until) } -> "ring off"
            from >= synced -> "not synced yet"
            else -> "no reading"
        }
        val what = (moves + breathing + doses).filter { it.touches(from, until) }.map { it.word }.distinct()
        return (listOf("${clock(from)}–${clock(until)}", value) + listOfNotNull("asleep".takeIf { h?.asleep == true }) + what).joinToString(", ")
    }

    private fun span(o: JsonObject, word: String) = o["start"].num()?.let { s -> o["end"].num()?.let { e -> Stretch(s, e, word) } }

    /** From [start] to [end] of both nights, as far as they reach into the day. The server counts minutes on the clock from noon of the evening, so they are added to the clock time. */
    private fun night(start: String, end: String, word: String) = nights.mapNotNull { (answer, evening) ->
        val n = answer.obj()?.get("inputs").obj()
        fun at(k: String) = n?.get(k).num()?.let { evening.atTime(12, 0).plusMinutes(it.toLong()).atZone(ZoneId.systemDefault()).toEpochSecond().toDouble() }
        at(start)?.let { a -> at(end)?.takeIf { it > a }?.let { Stretch(a, it, word) } }
    }.filter { it.touches(t0, t1) }
}

internal fun Stretch.touches(a: Double, b: Double) = from < b && until > a

/** What [cuts] leave of these stretches, as far as it is longer than 20 minutes. */
private fun List<Stretch>.without(cuts: List<Stretch>) = cuts.fold(this) { left, c ->
    left.flatMap { listOf(Stretch(it.from, minOf(it.until, c.from), it.word), Stretch(maxOf(it.from, c.until), it.until, it.word)) }
}.filter { it.until - it.from > 4 * SLOT_S }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HeartScreen(backend: Boolean?, date: LocalDate, onDate: (LocalDate) -> Unit, header: @Composable () -> Unit) {
    if (backend != true) return NoBackendTab("Body", backend)
    val ctx = LocalContext.current
    var page by remember { mutableStateOf<HeartPage?>(null) }
    var addBp by remember { mutableStateOf(false) }
    var again by remember { mutableIntStateOf(0) } // raised by a pull; [done] follows when that load has ended
    var done by remember { mutableIntStateOf(0) }
    val refreshing = done < again
    val scores = dayScores("readiness", refreshing)
    LoadWhenShown(date, again) {
        val old = page
        val raw = answers(
            old?.let { if (it.date == date) it.raw else List(DAY_ANSWERS) { null } + it.raw.drop(DAY_ANSWERS) },
            { Api.hr(ctx, date) },
            { Api.today(ctx, date) },
            { if (date < LocalDate.now()) Api.today(ctx, date.plusDays(1)) else null }, // the night that starts on [date] belongs to the next wake date
            { Api.trends(ctx, "rhr", 105) }, // the 14 nights before the oldest day of the strip too
            { Api.trends(ctx, "hrv", 30) },
            { Api.settings(ctx) },
            { Api.journal(ctx, 91) }, // as far back as the day strip goes, so a day's doses and its blood pressure reading are known
        )
        val synced = ctx.lastSyncMs / 1000.0
        page = withContext(Dispatchers.Default) { if (old?.date == date && old.raw == raw && old.synced == synced) old else HeartPage(date, raw, synced) }
        done = again
    }
    val day = page?.takeIf { it.date == date }

    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    var measure by remember { mutableStateOf(false) }
    LargeTitleScaffold("Body", subtitle = bodySubtitle(ctx, date), refreshing = refreshing, onRefresh = { again++ }) {
        item { Box(Modifier.padding(bottom = AppSpace.m)) { header() } }
        item { DayPicker(date, scores, "readiness", onChange = onDate) }
        val beats = day?.beats.orEmpty()
        if (day != null && beats.isNotEmpty()) item {
            val (resting, usual) = day.resting
            BodyHero(
                (if (date == LocalDate.now()) "Latest, " else "Last, ") + clock(beats.last().first),
                "${dayLabel(date)} · ${beats.minOf { it.second }.roundToInt()}–${beats.maxOf { it.second }.roundToInt()} bpm",
                figure = {
                    Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                        Text("${beats.last().second.roundToInt()}", style = AppType.display, modifier = Modifier.alignByBaseline())
                        Text("bpm", style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.alignByBaseline())
                    }
                },
            ) { if (resting != null) BandRow("Resting", resting, whole(resting), "bpm", usual) }
        }
        if (day != null && day.beats == null) {
            loadFailed()
            item { TintButton("Measure now") { haptic.tick(); measure = true } }
        } else item {
            Section("Through the day") {
                if (day == null) { if (!Api.unreachable.value) Loading() } else {
                    HeartDay(day, Modifier.padding(start = AppSpace.l, end = AppSpace.l, top = AppSpace.l, bottom = AppSpace.s))
                    if (day.off.isNotEmpty() && beats.isNotEmpty()) Text(
                        "Ring off " + day.off.joinToString { "${clock(it.from)}–${clock(it.until)}" } + ". Blank, not zero.",
                        style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.s),
                    )
                    if (beats.isNotEmpty()) (day.settling.map { "Settling ${clock(it.from)} · asleep ${clock(it.until)}" } +
                        day.doses.map { "Dose ${clock(it.from)} · active until c. ${clock(it.until)}" }).forEach {
                        Text(it, style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.s))
                    }
                }
                TintButton("Measure now", Modifier.padding(AppSpace.l)) { haptic.tick(); measure = true }
            }
        }
        if (!day?.breaths.isNullOrEmpty()) item { BreathingCard(day.breaths) }
        page?.bp?.let { bp -> item { BloodPressureCard(bp.filter { it.first > LocalDate.now().minusDays(30) }) { haptic.tick(); addBp = true } } }
        page?.let { p ->
            item {
                Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                    SectionTitle("Last 30 days", "opens in Trends")
                    Group {
                        MonthRow("Resting heart rate", p.rhr, p.raw[3] == null, "bpm", "rhr", limits = true)
                        MonthRow("Heart rate variability", p.hrv, p.raw[4] == null, "ms", "hrv")
                    }
                }
            }
        }
    }
    // A sheet lies over the whole window, so it is not drawn while another tab is on the screen.
    if (addBp && LocalTabShown.current()) ModalBottomSheet(
        onDismissRequest = { addBp = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        AddReading(date, page?.bp?.firstOrNull { it.first == date }?.let { it.second to it.third }) { text ->
            // Then the page loads again, without the pull indicator.
            (Api.addJournal(ctx, date.toString(), "bp", text) != null).also { if (it) { addBp = false; again++; done = again } }
        }
    }
    if (measure && LocalTabShown.current()) ModalBottomSheet(
        onDismissRequest = { measure = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Box(Modifier.padding(horizontal = AppSpace.l).padding(bottom = AppSpace.xl)) { Section("Heart rate now") { MeasureNow() } }
    }
}

/** The day's heart rate: a bar per half hour from its lowest to its highest reading, over named rows of what happened then. */
@Composable
internal fun HeartDay(day: HeartPage, modifier: Modifier = Modifier) {
    val now = System.currentTimeMillis() / 1000.0
    val beats = day.beats.orEmpty()
    if (beats.isEmpty()) return EmptyPlot(
        if (day.t1 > now) "No readings yet" else if (day.synced < day.t1) "Not synced yet" else "No readings: the ring was off this day.", modifier,
    )
    val low = beats.minBy { it.second }
    val high = beats.maxBy { it.second }
    val move = day.moves.firstOrNull { high.first >= it.from && high.first < it.until }?.let { " during a ${it.word}" }.orEmpty()
    val air = rememberVectorPainter(Icons.Rounded.Air)
    val panels = remember(day, air) {
        val n = day.count
        val spans = day.halves.mapIndexedNotNull { i, h -> h?.let { Span(slot(i, n), it.low.toDouble(), it.high.toDouble(), if (it.asleep) Tone.PALE else Tone.PRIMARY) } }
        // Each word stands at the bar it belongs to.
        fun at(b: Pair<Double, Double>) = At(slot(((b.first - day.t0) / HALF_S).toInt(), n), b.second)
        val (top, bottom) = at(high) to at(low)
        fun block(s: Stretch, tone: Tone, word: String = s.word) = Block(day.x(s.from), day.x(s.until), tone, word)
        val unknown = Stretch(maxOf(day.synced, beats.last().first), minOf(now, day.t1), "not synced")
        // Of each kind only the longest is named, so that the words stay under their own blocks.
        fun named(some: List<Stretch>, tone: Tone) = some.groupBy { it.word }.flatMap { (word, same) ->
            val longest = same.maxBy { minOf(it.until, day.t1) - maxOf(it.from, day.t0) }
            same.map { block(it, tone, if (it === longest) word else "") }
        }
        val events = named(day.asleep, Tone.PALE) + named((day.off + unknown).without(day.asleep + day.moves), Tone.OFF) +
            day.moves.map { m -> block(m, Tone.TERTIARY, m.word.replaceFirstChar { it.uppercase() }) }
        listOfNotNull(
            // At least 40 bpm high, so that a quiet day does not look like a wild one.
            Panel(144.dp, valueScale(listOf(low.second, maxOf(high.second, low.second + 40)))) {
                capsules(spans)
                highLow(listOf(top, bottom)) { if (it === top) "${whole(high.second)} at ${clock(high.first)}" else "${whole(low.second)} at ${clock(low.first)}" }
            },
            if (events.isEmpty()) null else Panel(16.dp, laneScale(listOf("Day"), under = true)) { blocks(events) },
            if (day.doses.isEmpty()) null else Panel(8.dp, laneScale(listOf("Dose"), under = true)) {
                // Windows that overlap read as one.
                blocks(day.doses.mapIndexed { i, d -> block(d, Tone.TERTIARY, if (i > 0 && day.doses[i - 1].until >= d.from) "" else "active") })
            },
            if (day.breathing.isEmpty()) null else Panel(16.dp, laneScale(listOf("Breathe"))) {
                val side = 16.dp.toPx()
                val tint = ColorFilter.tint(colors.onSurface)
                notchXs(day.breathing.map { x(day.x(it.from)) }, side, area.right - side).forEach {
                    translate(it, area.top) { with(air) { draw(Size(side, side), colorFilter = tint) } }
                }
            },
        )
    }
    // 25 hours still have their 06 at six o'clock.
    val ticks = remember(day) { (0..4).map { Tick(day.x(if (it == 4) day.t1 else day.date.atTime(it * 6, 0).atZone(ZoneId.systemDefault()).toEpochSecond().toDouble()), clockHour(it * 6)) } }
    Plot(
        "Heart rate through the day, lowest ${whole(low.second)} bpm at ${clock(low.first)}, highest ${whole(high.second)} bpm at ${clock(high.first)}$move",
        panels, ticks, modifier,
        lines = if (now < day.t1) listOf(VLine(day.x(now), "now", now = true)) else emptyList(),
        rest = "Bar: low to high in half an hour",
        read = { x, _ -> minOf((x * day.count).toInt(), day.count - 1).let { Reading(slot(it, day.count), day.read(it, now)) } },
    )
}

/**
 * Holes in the day's readings at [slots] (5-min slots, ascending): over 20 minutes, and over three times the ring's own interval when that is long.
 * [from] and [to] are where readings should begin and end, when that is known.
 */
internal fun heartHoles(slots: List<Double>, from: Double? = null, to: Double? = null): List<Pair<Double, Double>> {
    val steps = slots.zipWithNext { a, b -> b - a }.sorted()
    val usual = steps.getOrElse(steps.size / 2) { 0.0 }
    return (listOfNotNull(from) + slots + listOfNotNull(to)).zipWithNext().filter { (a, b) -> b - a > maxOf(4.0, 3 * usual) }
}

/** "2 bpm below your baseline of 56". */
internal fun changeText(latest: Int, base: Int, unit: String): String =
    if (latest == base) "At your baseline of $base" else "${abs(latest - base)} $unit ${if (latest < base) "below" else "above"} your baseline of $base"

/** The last 30 days of [metric] as one row that opens it in Trends: the latest value on the usual band and its change from the baseline. [limits] as in [BandRow]. */
@Composable
internal fun MonthRow(title: String, t: Trend?, failed: Boolean, unit: String, metric: String, limits: Boolean = false) {
    val open = LocalOpenTrend.current
    val from = LocalDate.now().minusDays(29)
    val days = t?.value.orEmpty().associate { (x, v) -> t!!.first.plusDays(x.toLong()) to v.roundToInt().toDouble() }.filterKeys { it >= from }
    if (failed) return GroupRow(title, "Could not load. Pull down to try again.") { open(metric) }
    if (days.isEmpty()) return GroupRow(title, "Not enough data yet. Keep the ring on; this fills in after a few syncs.") { open(metric) }
    val (last, latest) = days.entries.last()
    val change = t?.base?.lastOrNull()?.let { changeText(latest.roundToInt(), it.second.roundToInt(), unit) }
    val old = if (last < LocalDate.now()) "Last value: ${dayLabel(last)}" else null
    BandRow(
        title, latest, whole(latest), unit, usualRange(days.values.toList()), limits = limits,
        remark = listOfNotNull(change, old).joinToString("\n").ifEmpty { null },
    ) { open(metric) }
}

/** Blood pressure for [date], checked as the Fill in sheet checks it; the server keeps one reading a day, so [old] is shown and replaced. */
@Composable
internal fun AddReading(date: LocalDate, old: Pair<Int, Int>?, onSave: suspend (String) -> Boolean) {
    val c = AppTheme.colors
    val scope = rememberCoroutineScope()
    var sys by remember { mutableStateOf(old?.first?.toString().orEmpty()) }
    var dia by remember { mutableStateOf(old?.second?.toString().orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val text = "$sys/$dia"
    Column(Modifier.padding(horizontal = AppSpace.l).padding(bottom = AppSpace.xl)) {
        Section("Blood pressure", dayLabel(date)) {
            Column(Modifier.fillMaxWidth().padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.m)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NumField(sys, "SYS") { sys = it }
                    Text(" / ", style = AppType.body, color = c.secondaryLabel)
                    NumField(dia, "DIA") { dia = it }
                    Text(" mmHg", style = AppType.body, color = c.secondaryLabel)
                }
                Text(
                    if (old == null) "From a cuff reading; the ring cannot measure blood pressure." else "One reading is kept for each day. Saving replaces ${old.first}/${old.second}.",
                    style = AppType.footnote, color = c.secondaryLabel,
                )
                if (sys.isNotEmpty() && dia.isNotEmpty() && !bpOk(text)) Text("Enter both numbers, for example 120 / 80.", style = AppType.footnote, color = c.error)
                if (failed) Text("Not saved. Check the connection and try again.", style = AppType.footnote, color = c.error)
                Button(
                    { scope.launch { saving = true; failed = false; failed = !onSave(text); saving = false } },
                    Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = bpOk(text) && !saving,
                ) { Text(if (saving) "Saving…" else "Save") }
            }
        }
    }
}

/** On-demand live reading: connects to the ring, streams ~12-30 s, shows the bpm. Closing the sheet cancels it. */
@Composable
private fun MeasureNow() {
    val ctx = LocalContext.current
    val c = AppTheme.colors
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var bpm by remember { mutableStateOf<Int?>(null) }
    var light by remember { mutableStateOf<List<Int>>(emptyList()) } // grows all measurement: PulseWave slides on growth
    var status by remember { mutableStateOf("Tap to read your heart rate from the ring.") }
    val sweep = remember { Animatable(0f) }
    val measuring = job?.isActive == true
    // Ring breathes 1 -> 1.03 while measuring; still under reduce-motion.
    val pulse = remember { Animatable(1f) }
    val reduce = LocalReduceMotion.current
    LaunchedEffect(measuring) {
        if (!measuring || reduce) { pulse.animateTo(1f); return@LaunchedEffect }
        val soft = spring<Float>(Spring.DampingRatioNoBouncy, Spring.StiffnessVeryLow)
        while (true) { pulse.animateTo(1.03f, soft); pulse.animateTo(1f, soft) }
    }

    fun start() {
        if (measuring) return
        val address = ctx.ringAddress
        val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        status = when {
            address.isNullOrBlank() -> return run { status = "Set the ring address in Settings first." }
            !granted -> return run { status = "Allow Bluetooth for Circa first (Settings > Apps)." }
            else -> "Connecting to ring…"
        }
        bpm = null
        job = scope.launch {
            launch { sweep.snapTo(0f); sweep.animateTo(1f, tween(30_000, easing = LinearEasing)) }
            val result = runLiveHr(ctx.applicationContext, address!!, onBpm = { bpm = it }, onLight = { light = light + it }) { p ->
                status = if (p.startsWith("♥")) "Measuring… keep your hand still" else p
            }
            light = emptyList()
            status = if (result.startsWith("♥")) "Just now" else result
            sweep.animateTo(if (result.startsWith("♥")) 1f else 0f, tween(300))
            job = null
        }
    }

    Column(
        Modifier.fillMaxWidth().padding(AppSpace.l),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(AppSpace.m),
    ) {
        MeasureRing(sweep.value, pulse.value, bpm, light)
        Text(status, style = AppType.subhead, color = c.secondaryLabel, textAlign = TextAlign.Center)
        Button(::start, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !measuring) {
            Text(if (measuring) "Measuring…" else if (bpm != null) "Measure again" else "Measure now")
        }
    }
}

/** The measurement's ring-shaped progress and, while light readings arrive, the pulse wave under it. */
@Composable
internal fun MeasureRing(sweep: Float, pulse: Float, bpm: Int?, light: List<Int>) {
    val c = AppTheme.colors
    val reduce = LocalReduceMotion.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        ScoreRing(sweep, Modifier.size(160.dp).graphicsLayer { scaleX = pulse; scaleY = pulse }, RingState.PROGRESS, animate = false) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                bpm?.let { Text("$it", style = AppType.largeTitle) } ?: Text("—", style = AppType.largeTitle, color = c.secondaryLabel)
                Text("bpm", style = AppType.footnote, color = c.secondaryLabel)
            }
        }
        // the gap sits inside so it grows and shrinks with the strip
        AnimatedVisibility(
            light.isNotEmpty(),
            enter = if (reduce) EnterTransition.None else fadeIn() + expandVertically(),
            exit = if (reduce) ExitTransition.None else fadeOut() + shrinkVertically(),
        ) {
            PulseWave(light, Modifier.padding(top = AppSpace.m).fillMaxWidth().height(56.dp))
        }
    }
}

/** One row per breathing session; tap shows its heart rate (x = seconds since start) and how it felt. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BreathingCard(breaths: List<JsonObject>) {
    val c = AppTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        SectionTitle("Breathing")
        Group {
            breaths.forEach { b ->
                val start = b["start"].num() ?: return@forEach
                val secs = ((b["end"].num() ?: start) - start).roundToInt()
                var open by remember(start) { mutableStateOf(false) }
                // Points are 5 s apart (backend step); a longer silence breaks the line.
                val pts = remember(b) {
                    val all = (b["points"] as? JsonArray)?.mapNotNull { o -> o.obj()?.let { p -> p["t"].num()?.let { t -> p["bpm"].num()?.let { t - start to it } } } }
                        ?.sortedBy { it.first }.orEmpty()
                    val length = maxOf(secs.toDouble(), all.lastOrNull()?.first ?: 0.0, 1.0)
                    all.flatMapIndexed { i, (t, v) -> listOfNotNull(At((t / length).toFloat(), null).takeIf { i > 0 && t - all[i - 1].first > 15 }, At((t / length).toFloat(), v)) }
                }
                val hr0 = b["hr_start"].num()
                val hr1 = b["hr_end"].num()
                val s0 = b["stress_before"].num()
                val s1 = b["stress_after"].num()
                val felt = listOf("before" to "feel_before", "after" to "feel_after").mapNotNull { (at, k) -> b[k].num()?.roundToInt()?.takeIf { it in 1..FACES.size }?.let { at to it - 1 } }
                val more = pts.isNotEmpty() || felt.isNotEmpty()
                Column {
                    GroupRow(
                        "${clock(start)} · ${count(b["rounds"].num()?.roundToInt() ?: 0, "round")} · ${secs / 60}:%02d".format(secs % 60),
                        (if (hr0 != null && hr1 != null) "Heart rate ${hr0.roundToInt()} to ${hr1.roundToInt()} bpm" else "No heart rate") +
                            if (s0 != null && s1 != null) "\nStress ${s0.roundToInt()} to ${s1.roundToInt()}" else "",
                        lead = {
                            Notch()
                            Icon(Icons.Rounded.Air, null)
                        },
                        trailing = { if (more) ExpandChevron(open) },
                        onClick = if (more) ({ open = !open }) else null,
                    )
                    if (open && pts.isNotEmpty()) BreathPlot(pts, secs, Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l))
                    if (open && felt.isNotEmpty()) FlowRow(
                        Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l), horizontalArrangement = Arrangement.spacedBy(AppSpace.l),
                    ) {
                        felt.forEach { (at, f) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                                Icon(FACES[f], null, modifier = Modifier.size(24.dp))
                                Text("${FELT[f]} $at", style = AppType.subhead)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The heart rate of one session of [secs] seconds, its first and its last value named; [pts] as fractions of the session. */
@Composable
internal fun BreathPlot(pts: List<At>, secs: Int, modifier: Modifier = Modifier) {
    val (first, last) = pts.first() to pts.last()
    fun time(x: Float) = (x * secs).roundToInt().let { "${it / 60}:%02d".format(it % 60) }
    val ticks = (0..secs step maxOf(60, secs / 240 * 60)).map { Tick(it / maxOf(secs, 1).toFloat(), "${it / 60}:00") } + Tick(1f, time(1f))
    Plot(
        "Heart rate while breathing, ${whole(first.y!!)} at the start, ${whole(last.y!!)} at the end, over ${time(1f)} minutes",
        listOf(Panel(120.dp, valueScale(pts.map { it.y })) {
            line(pts)
            // On the side away from the line beside it.
            fun name(p: At) = label(whole(p.y!!), x(p.x), y(p.y), below = pts.filter { abs(it.x - p.x) < 0.08f }.mapNotNull { it.y }.average() > p.y)
            name(last)
            if (last !== first) name(first)
        }),
        ticks, modifier, rest = "Beats per minute, from start to end",
        read = { x, _ -> nearest(pts, x)?.let { Reading(pts[it].x, "${time(pts[it].x)}, ${whole(pts[it].y!!)} bpm") } },
    )
}

/** The five [FACES] in words, as Breathe names them. */
private val FELT = listOf("Very bad", "Bad", "Okay", "Good", "Very good")

@Composable
internal fun BloodPressureCard(pts: List<Triple<LocalDate, Int, Int>>, onAdd: () -> Unit) {
    val c = AppTheme.colors
    if (pts.isEmpty()) return Section("Blood pressure", "from your cuff") {
        EmptyPlot(
            "No reading in the last 30 days. The ring cannot measure blood pressure; add what a cuff shows.",
            Modifier.padding(start = AppSpace.l, end = AppSpace.l, top = AppSpace.l),
        )
        TintButton("Add reading", Modifier.padding(AppSpace.l), onClick = onAdd)
    }
    val last = pts.last()
    val few = pts.size < 3 // too few for a picture: the words say it all
    val from = LocalDate.now().minusDays(29)
    fun range(of: (Triple<LocalDate, Int, Int>) -> Int) = rangeText(pts.minOf(of).toDouble()..pts.maxOf(of).toDouble())
    Section("Blood pressure", "from your cuff") {
        Column(Modifier.padding(start = AppSpace.l, end = AppSpace.l, top = AppSpace.l).then(if (few) Modifier.clearAndSetSemantics { contentDescription = bpSpoken(pts) } else Modifier)) {
            Text("Latest · ${dayLabel(last.first)}", style = AppType.footnote, color = c.secondaryLabel)
            Text(
                buildAnnotatedString {
                    append("${last.second}/${last.third}")
                    withStyle(SpanStyle(fontSize = 17.sp, color = c.secondaryLabel)) { append(" mmHg") }
                },
                style = AppType.largeTitle,
            )
            if (few) pts.dropLast(1).forEach { Text("Before · ${dayLabel(it.first)} · ${it.second}/${it.third} mmHg", style = AppType.subhead, color = c.secondaryLabel) }
            Text(
                if (few) "A chart starts at 3 days with a reading." else "${pts.size} days with a reading in the last 30: ${range { it.second }} over ${range { it.third }}.",
                style = AppType.subhead, color = c.secondaryLabel,
            )
        }
        if (!few) {
            val at = pts.map { At(slot((it.first.toEpochDay() - from.toEpochDay()).toInt(), 30), it.second.toDouble()) }
            Plot(
                bpSpoken(pts),
                listOf(Panel(128.dp, valueScale(pts.flatMap { listOf(it.second.toDouble(), it.third.toDouble()) })) {
                    capsules(pts.mapIndexed { i, p -> Span(at[i].x, p.third.toDouble(), p.second.toDouble(), if (i == pts.lastIndex) Tone.PRIMARY else Tone.PALE) }, 6.dp)
                    label("${last.second}", x(at.last().x), y(last.second.toDouble()))
                    label("${last.third}", x(at.last().x), y(last.third.toDouble()), below = true)
                }),
                dateTicks(from, 30), Modifier.padding(start = AppSpace.l, end = AppSpace.l, top = AppSpace.m),
                rest = "Bar: lower to upper number",
                read = { x, _ -> nearest(at, x)?.let { Reading(at[it].x, "${dayLabel(pts[it].first)}, ${pts[it].second}/${pts[it].third} mmHg") } },
            )
        }
        TintButton("Add reading", Modifier.padding(AppSpace.l), onClick = onAdd)
    }
}

/** "122 over 78 on 22 December, 128 over 82 on 15 December before it". */
internal fun bpSpoken(pts: List<Triple<LocalDate, Int, Int>>): String {
    val day = DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault())
    fun one(p: Triple<LocalDate, Int, Int>) = "${p.second} over ${p.third} on ${p.first.format(day)}"
    return "Blood pressure, ${one(pts.last())}" + pts.getOrNull(pts.size - 2)?.let { ", ${one(it)} before it" }.orEmpty()
}
