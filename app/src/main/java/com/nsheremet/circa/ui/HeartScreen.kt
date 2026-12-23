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
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.core.content.ContextCompat
import com.nsheremet.circa.Prefs.ringAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.toArgb
import kotlinx.serialization.json.contentOrNull
import java.time.LocalTime

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull
private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull

private const val SLOT_S = 300.0

/** How many of the answers of [HeartPage] belong to its day; the others are the same for every day. */
private const val DAY_ANSWERS = 3

/** The answers for [date] ([raw], in the order HeartScreen asks for them) and all that the page draws from them. Chart x = 5-min slots since midnight. */
private class HeartPage(val date: LocalDate, val raw: List<JsonElement?>) {
    val t0 = midnight(date)
    private val t1 = midnight(date.plusDays(1))
    val slots = (t1 - t0) / SLOT_S // 288, but 276 or 300 when the clocks change

    /** (epoch s, bpm); null when the answer did not come. The server adds the reading of the next midnight, which is not this day's. */
    val beats = (raw[0].obj()?.get("points") as? JsonArray)
        ?.mapNotNull { o -> o.obj()?.let { p -> p["t"].num()?.let { t -> p["bpm"].num()?.let { t to it } } } }
        ?.filter { it.first < t1 }?.sortedBy { it.first }
    val breaths = (raw[0].obj()?.get("breaths") as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
    val rhr = trend(raw[3])
    val hrv = trend(raw[4])
    val resting = usualOn(rhr, date)
    private val windowH = raw[5].obj()?.get("medication_window_h").num() ?: 6.0
    private val entries = (raw[6].obj()?.get("entries") as? JsonArray)?.mapNotNull { it.obj() }?.reversed() // oldest first

    /** One point per day (the last reading): a line series needs distinct x values. Null when the journal did not come. */
    val bp = entries?.filter { it["kind"].str() == "bp" }?.mapNotNull { e ->
        val v = e["value"].str()?.split("/")?.mapNotNull { it.toIntOrNull() }
        if (v?.size == 2) runCatching { Triple(LocalDate.parse(e["date"].str()), v[0], v[1]) }.getOrNull() else null
    }?.associateBy { it.first }?.values?.toList()

    /** Doses whose active window reaches into the day, (from, until) in epoch s. */
    val doses = entries.orEmpty().filter { it["kind"].str() == "medication" }.mapNotNull {
        runCatching { LocalDate.parse(it["date"].str()).atTime(LocalTime.parse(it["value"].str())).atZone(ZoneId.systemDefault()).toEpochSecond().toDouble() }.getOrNull()
    }.map { it to it + windowH * 3600 }.filter { it.first <= System.currentTimeMillis() / 1000 && it.first < t1 && it.second > t0 }

    // Snapped to the slot (last reading wins): a live reading lands off the 5 min grid and Vico rejects x finer than 4 decimals.
    val byX = beats.orEmpty().associate { floor(x(it.first)) to it.second }
    val holes = heartHoles(byX.keys.toList())

    /** Each stretch between two holes is its own line, so a time without readings stays blank. */
    val runs = (listOf(-1.0) + holes.map { it.first } + slots).zipWithNext { a, b -> byX.toList().filter { it.first > a && it.first <= b } }.filter { it.isNotEmpty() }
    val windows = doses.map { x(it.first) to x(it.second) }
    val spans = (raw[1].obj()?.get("workouts") as? JsonArray)?.mapNotNull { it.obj() }.orEmpty().mapNotNull(::span)
    val breathSpans = breaths.mapNotNull(::span)

    /** "Settling" to asleep, for the night that ended on [date] and the one that began on it. */
    val settling = listOf(raw[1] to date.minusDays(1), raw[2] to date).mapNotNull { (answer, evening) ->
        val n = answer.obj()?.get("inputs").obj()
        n?.get("wind_down").num()?.let { w -> n?.get("bed_start").num()?.takeIf { it > w }?.let { b -> x(afterNoon(evening, w)) to x(afterNoon(evening, b)) } }
    }.filter { it.second > 0 && it.first < slots }

    private fun x(t: Double) = (t - t0) / SLOT_S
    private fun span(o: JsonObject) = o["start"].num()?.let { s -> o["end"].num()?.let { e -> x(s) to x(e) } }

    /** The server counts [minutes] on the clock from noon of [evening], so they are added to the clock time. */
    private fun afterNoon(evening: LocalDate, minutes: Double) =
        evening.atTime(12, 0).plusMinutes(minutes.toLong()).atZone(ZoneId.systemDefault()).toEpochSecond().toDouble()
}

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
        page = withContext(Dispatchers.Default) { if (old?.date == date && old.raw == raw) old else HeartPage(date, raw) }
        done = again
    }
    val day = page?.takeIf { it.date == date }

    val c = AppTheme.colors
    val second = MaterialTheme.colorScheme.tertiary // doses and workouts, beside the pulse line in primary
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
                if (day == null) { if (!Api.unreachable.value) Loading() } else if (beats.isEmpty()) Empty() else {
                    val t0 = day.t0
                    val pts = beats
                    val (low, high) = pts.minBy { it.second } to pts.maxBy { it.second }
                    val spoken = "Heart rate through the day, lowest ${low.second.roundToInt()} bpm at ${clock(low.first)}, highest ${high.second.roundToInt()} bpm at ${clock(high.first)}"
                    Box(Modifier.semantics { contentDescription = spoken }) { Chart(
                        day.runs, c.heart, 72, 0, x = 0.0..day.slots - 1,
                        decorations = listOfNotNull(
                            day.settling.takeIf { it.isNotEmpty() }?.let { DoseWindows(it, c.sleepBand.toArgb(), alpha = (c.sleepBand.alpha * 255).roundToInt(), line = false) },
                            day.spans.takeIf { it.isNotEmpty() }?.let { DoseWindows(it, second.toArgb(), alpha = 31, line = false) },
                            // A 2-min session is under 1 px wide on the 24 h axis: the start line makes it visible.
                            day.breathSpans.takeIf { it.isNotEmpty() }?.let { DoseWindows(it, c.breathe.toArgb(), alpha = 31) },
                            day.windows.takeIf { it.isNotEmpty() }?.let { DoseWindows(it, second.toArgb()) },
                        ),
                        marker = { x -> "${day.byX[x]?.roundToInt()} bpm · ${clock(t0 + x * SLOT_S)}" },
                    ) { x -> clock(t0 + x * SLOT_S).replace(":00 ", " ") } }
                    // Key to the bands, each swatch painted as DoseWindows paints its band: fill alpha, start line where it has one.
                    val legend = listOfNotNull(
                        day.windows.takeIf { it.isNotEmpty() }?.let { Triple("Dose", second to 20, true) },
                        day.spans.takeIf { it.isNotEmpty() }?.let { Triple("Workout", second to 31, false) },
                        day.breathSpans.takeIf { it.isNotEmpty() }?.let { Triple("Breathing", c.breathe to 31, true) },
                        day.settling.takeIf { it.isNotEmpty() }?.let { Triple("Settling", c.sleepBand to (c.sleepBand.alpha * 255).roundToInt(), false) },
                    )
                    if (legend.isNotEmpty()) FlowRow(
                        Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.s),
                        horizontalArrangement = Arrangement.spacedBy(AppSpace.m),
                    ) {
                        legend.forEach { (name, paint, line) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                                Box(Modifier.size(12.dp).background(paint.first.copy(alpha = paint.second / 255f))) {
                                    if (line) Box(Modifier.width(1.5.dp).fillMaxHeight().background(paint.first.copy(alpha = 200 / 255f)))
                                }
                                Text(name, style = AppType.footnote, color = c.secondaryLabel)
                            }
                        }
                    }
                    if (day.holes.isNotEmpty()) Text(
                        "No readings " + day.holes.joinToString { (a, b) -> "${clock(t0 + a * SLOT_S)}–${clock(t0 + b * SLOT_S)}" } + ". Blank, not zero.",
                        style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.s),
                    )
                    day.settling.forEach { (a, b) ->
                        Text(
                            "Settling ${clock(t0 + a * SLOT_S)} · asleep ${clock(t0 + b * SLOT_S)}", style = AppType.footnote, color = c.secondaryLabel,
                            modifier = Modifier.padding(start = AppSpace.l, bottom = AppSpace.s),
                        )
                    }
                    day.doses.forEach { (from, until) ->
                        Text(
                            "Dose ${clock(from)} · active until c. ${clock(until)}", style = AppType.footnote, color = c.secondaryLabel,
                            modifier = Modifier.padding(start = AppSpace.l, bottom = AppSpace.s),
                        )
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
                        MonthRow("Resting heart rate", p.rhr, p.raw[3] == null, "bpm", "rhr")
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

/** Holes in the day's readings at [slots] (5-min slots, ascending): over 20 minutes, and over three times the ring's own interval when that is long. */
internal fun heartHoles(slots: List<Double>): List<Pair<Double, Double>> {
    val steps = slots.zipWithNext { a, b -> b - a }.sorted()
    return slots.zipWithNext().filter { (a, b) -> b - a > maxOf(4.0, 3 * steps[steps.size / 2]) }
}

/** "2 bpm below your baseline of 56". */
internal fun changeText(latest: Int, base: Int, unit: String): String =
    if (latest == base) "At your baseline of $base" else "${abs(latest - base)} $unit ${if (latest < base) "below" else "above"} your baseline of $base"

/** The last 30 days of [metric] as one row that opens it in Trends: the latest value, its change from the baseline and a sparkline. */
@Composable
private fun MonthRow(title: String, t: Trend?, failed: Boolean, unit: String, metric: String) {
    val open = LocalOpenTrend.current
    val from = LocalDate.now().minusDays(29)
    val days = t?.value.orEmpty().associate { (x, v) -> t!!.first.plusDays(x.toLong()) to v.roundToInt().toDouble() }.filterKeys { it >= from }
    if (failed) return GroupRow(title, "Could not load. Pull down to try again.") { open(metric) }
    if (days.isEmpty()) return GroupRow(title, "Not enough data yet. Keep the ring on; this fills in after a few syncs.") { open(metric) }
    val latest = days.values.last()
    val usual = usualRange(days.values.toList())
    val change = t?.base?.lastOrNull()?.let { "\n" + changeText(latest.roundToInt(), it.second.roundToInt(), unit) }.orEmpty()
    GroupRow(title, usualText(latest, usual) + change, trailing = {
        Column(horizontalAlignment = Alignment.End) {
            Text("${whole(latest)} $unit", style = AppType.headline)
            Sparkline((0L..29L).map { days[from.plusDays(it)] }, usual)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = AppTheme.colors.secondaryLabel)
    }) { open(metric) }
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

@Composable
private fun Empty() = EmptyState(Icons.Rounded.MonitorHeart, "Not enough data yet", "Keep the ring on; this fills in after a few syncs.")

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
                val pts = remember(b) {
                    (b["points"] as? JsonArray)?.mapNotNull { o -> o.obj()?.let { p -> p["t"].num()?.let { t -> p["bpm"].num()?.let { (t - start).roundToInt().toDouble() to it } } } }
                        ?.distinctBy { it.first }?.sortedBy { it.first }.orEmpty()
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
                    if (open && pts.isNotEmpty()) {
                        val byX = pts.toMap() // points are 5 s apart (backend step): label every 30 s
                        Chart(listOf(pts), c.breathe, 6, 0, height = 120.dp, marker = { x -> "${byX[x]?.roundToInt()} bpm · ${x.roundToInt()} s" }) { x -> "${x.roundToInt()} s" }
                    }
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

/** The five [FACES] in words, as Breathe names them. */
private val FELT = listOf("Very bad", "Bad", "Okay", "Good", "Very good")

@Composable
internal fun BloodPressureCard(pts: List<Triple<LocalDate, Int, Int>>, onAdd: () -> Unit) {
    val c = AppTheme.colors
    if (pts.isEmpty()) return Section("Blood pressure", "from your cuff") {
        Text(
            "No reading in the last 30 days. The ring cannot measure blood pressure; add what a cuff shows.",
            style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.l, end = AppSpace.l, top = AppSpace.l),
        )
        TintButton("Add reading", Modifier.padding(AppSpace.l), onClick = onAdd)
    }
    val last = pts.last()
    val fmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    Section("Blood pressure", "from your cuff") {
        Text(
            "Latest · ${last.first.format(fmt)}", style = AppType.footnote, color = c.secondaryLabel,
            modifier = Modifier.padding(start = AppSpace.l, top = AppSpace.l),
        )
        Text(
            buildAnnotatedString {
                append("${last.second}/${last.third}")
                withStyle(SpanStyle(fontSize = 17.sp, color = c.secondaryLabel)) { append(" mmHg") }
            },
            style = AppType.largeTitle, modifier = Modifier.padding(start = AppSpace.l),
        )
        Row(Modifier.padding(start = AppSpace.l), horizontalArrangement = Arrangement.spacedBy(AppSpace.m), verticalAlignment = Alignment.CenterVertically) {
            listOf("Systolic" to c.heart, "Diastolic" to MaterialTheme.colorScheme.tertiary).forEach { (name, col) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(col))
                    Text(name, style = AppType.footnote, color = c.secondaryLabel)
                }
            }
        }
        val first = pts.first().first
        val byX = pts.associateBy { (it.first.toEpochDay() - first.toEpochDay()).toDouble() }
        if (pts.size < 2) Text("Log another reading to see the trend.", style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(AppSpace.l))
        else Chart(
            listOf(pts.map { (it.first.toEpochDay() - first.toEpochDay()).toDouble() to it.second.toDouble() },
                pts.map { (it.first.toEpochDay() - first.toEpochDay()).toDouble() to it.third.toDouble() }),
            c.heart, 7, 0, second = MaterialTheme.colorScheme.tertiary,
            marker = { x -> "${byX[x]?.let { "${it.second}/${it.third} mmHg" } ?: "—"} · ${first.plusDays(x.toLong()).format(fmt)}" },
        ) { x -> first.plusDays(x.toLong()).format(fmt) }
        Text(
            (if (pts.size == 1) "1 day" else "${pts.size} days") + " with a reading in the last 30.", style = AppType.footnote, color = c.secondaryLabel,
            modifier = Modifier.padding(start = AppSpace.l, end = AppSpace.l),
        )
        TintButton("Add reading", Modifier.padding(AppSpace.l), onClick = onAdd)
    }
}
