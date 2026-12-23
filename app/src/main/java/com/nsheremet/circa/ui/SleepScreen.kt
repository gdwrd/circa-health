package com.nsheremet.circa.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.nsheremet.circa.Prefs.lastSyncMs
import com.nsheremet.circa.Prefs.sleepNeedHours
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DayStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull

internal data class Seg(val startS: Double, val endS: Double, val stage: Int)
internal data class HrPt(val t: Double, val bpm: Double)

private class Stage(val id: Int, val name: String, val tone: Tone, val info: String)

/** The sleep stages in the order of their lanes, the top one first. */
private val STAGES = listOf(
    Stage(
        4, "Awake", Tone.OUTLINE,
        "Minutes awake after you first fell asleep, including brief wakes you do not remember. Under about 20 minutes a night is typical.",
    ),
    Stage(
        3, "REM", Tone.TERTIARY,
        "Rapid eye movement sleep, when most dreaming happens. It supports memory and mood, is typically 20 to " +
            "25 percent of the night, and comes mostly toward morning.",
    ),
    Stage(
        1, "Light", Tone.PALE,
        "The stage between waking and deeper sleep, usually about half the night. Heart rate and breathing slow down here.",
    ),
    Stage(
        2, "Deep", Tone.PRIMARY,
        "The most restorative stage, when the body repairs itself and heart rate is lowest. Most of it comes in the " +
            "first half of the night. 60 to 90 minutes is typical.",
    ),
)

/** Minutes in each of [STAGES]; REM and Deep are null when the ring did not measure them. */
private fun stageMinutes(ses: JsonObject): List<Double?> {
    val rem = ses["rem_min"].num()
    val deep = ses["deep_min"].num()
    return listOf(ses["awake_min"].num() ?: 0.0, rem, ((ses["total_min"].num() ?: 0.0) - (rem ?: 0.0) - (deep ?: 0.0)).coerceAtLeast(0.0), deep)
}
private fun JsonObject.hasStages() = (this["rem_min"].num() ?: 0.0) + (this["deep_min"].num() ?: 0.0) > 0

/** "1:10 – 1:45 PM": AM/PM once when both ends share it (24 h: "13:10 – 13:45"). */
private fun span(a: Double, b: Double): String {
    val x = clock(a)
    val y = clock(b)
    val ap = y.substringAfterLast(' ', "")
    return (if (ap.isNotEmpty() && x.endsWith(" $ap")) x.removeSuffix(" $ap") else x) + " – " + y
}

/** Local minutes after noon, as the backend's _after_noon. */
private fun afterNoon(sec: Double): Int = Instant.ofEpochSecond(sec.toLong()).atZone(ZoneId.systemDefault()).let { (it.hour * 60 + it.minute + 720) % 1440 }
private fun noonClock(min: Double): String = clock(LocalTime.NOON.plusMinutes(min.roundToInt().toLong()))
private fun median(v: List<Int>): Double = v.sorted().let { s -> if (s.size % 2 == 1) s[s.size / 2].toDouble() else (s[s.size / 2 - 1] + s[s.size / 2]) / 2.0 }

/** Words on an axis from [lo] to [hi], both full hours in minutes after noon: the ends and the hours between them. */
private fun noonTicks(lo: Double, hi: Double): List<Tick> {
    val step = if (hi - lo > 720) 240 else if (hi - lo > 300) 120 else 60
    return (lo.toInt()..hi.toInt()).filter { it.toDouble() == lo || it.toDouble() == hi || it % step == 0 }
        .map { Tick(((it - lo) / (hi - lo)).toFloat(), clockHour((it / 60 + 12) % 24)) }
}

/** The full hours of the clock between two moments, right on a night of 23 or 25 hours too. */
private fun fullHours(startS: Double, endS: Double): List<ZonedDateTime> =
    generateSequence(Instant.ofEpochSecond(startS.toLong()).atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.HOURS).plusHours(1)) { it.plusHours(1) }
        .takeWhile { it.toEpochSecond() < endS }.toList()

/** The real start and end of the night and the even hours between them. */
internal fun nightAxis(startS: Double, endS: Double): List<Tick> = listOf(Tick(0f, clock(startS))) +
    fullHours(startS, endS).filter { it.hour % 2 == 0 }.map { Tick(((it.toEpochSecond() - startS) / (endS - startS)).toFloat(), clockHour(it.hour)) } +
    Tick(1f, clock(endS))

/** "Awake 2 times, most deep sleep before 02:00"; a part that cannot be said is left out. Most is two thirds, and only the first half of the night counts as early. */
internal fun nightSentence(segs: List<Seg>, startS: Double, endS: Double): String {
    val wakes = segs.count { it.stage == 4 }
    val deep = segs.filter { it.stage == 2 }
    val early = fullHours(startS, (startS + endS) / 2).firstOrNull { h ->
        deep.isNotEmpty() && deep.sumOf { (minOf(it.endS, h.toEpochSecond().toDouble()) - it.startS).coerceAtLeast(0.0) } >= deep.sumOf { it.endS - it.startS } * 2 / 3
    }
    return listOfNotNull(
        when (wakes) { 0 -> null; 1 -> "awake once"; else -> "awake $wakes times" },
        early?.let { "most deep sleep before ${clock(it.toEpochSecond().toDouble())}" },
    ).joinToString(", ").replaceFirstChar { it.uppercase() }
}

/** "Fri 27 Nov". */
internal fun dayName(day: LocalDate) = day.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))

/** Points at their place between [startS] and [endS]; more than [gapS] without a reading (ring off) breaks the line. */
private fun points(data: List<Pair<Double, Double>>, startS: Double, endS: Double, gapS: Int): List<At> = data.flatMapIndexed { i, (t, v) ->
    val at = At(((t - startS) / (endS - startS)).toFloat(), v)
    if (i > 0 && t - data[i - 1].first > gapS) listOf(At(at.x, null), at) else listOf(at)
}

/** A segment runs until the next sample with a different stage; stage 0 ends the night. */
internal fun segments(stages: JsonArray?, endS: Double): List<Seg> {
    val pts = stages?.mapNotNull { s -> s.obj()?.let { o -> o["t"].num()?.let { t -> t to (o["stage"].num()?.toInt() ?: 0) } } }
        ?.sortedBy { it.first } ?: return emptyList()
    val out = mutableListOf<Seg>()
    pts.forEachIndexed { i, (t, st) ->
        val prev = pts.getOrNull(i - 1)
        if (st !in 1..4 || prev?.second == st) return@forEachIndexed
        val next = pts.drop(i + 1).firstOrNull { it.second != st }?.first ?: endS
        out += Seg(t, next, st)
    }
    return out
}

/** An estimated duration to 5 minutes; under 5 it stays, so that a short wake does not read as none. */
internal fun rough(min: Double): Int = min.roundToInt().let { if (it < 5) it else (it / 5.0).roundToInt() * 5 }

private fun JsonObject?.edited() = (this?.get("edited") as? JsonPrimitive)?.contentOrNull == "true"

/** Minutes asleep as the screen writes them: to 5 minutes, or exact once the user has set the night's times. */
private fun asleep(d: JsonObject?): Int? = d?.get("session").obj()?.get("total_min").num()?.let { if (d.edited()) it.roundToInt() else rough(it) }

/** "7 h 05", "45 min" under an hour. */
private fun hm(min: Int) = if (min < 60) "$min min" else "%d h %02d".format(min / 60, min % 60)

/** "Night of 21 to 22 December": the night that ends on [date]. */
internal fun nightLabel(date: LocalDate): String {
    val bed = date.minusDays(1)
    fun f(p: String, d: LocalDate) = d.format(DateTimeFormatter.ofPattern(p, Locale.getDefault()))
    return "Night of ${f(if (bed.month == date.month) "d" else "d MMMM", bed)} to ${f("d MMMM", date)}"
}

private fun ones(v: Double) = v.roundToInt().toDouble()
private fun tenths(v: Double) = (v * 10).roundToInt() / 10.0

/** The `/trends` series behind the usual ranges, each with the rounding the screen writes it in, so that a word never disagrees with its figures. */
private val SERIES = listOf<Pair<String, (Double) -> Double>>("sleep_min" to { rough(it).toDouble() }, "temp" to ::tenths, "rhr" to ::ones, "hrv" to ::ones)

/** What one load of the night ending on [date] brought; [d] is its `/sleep` answer, null when that did not come. */
private data class SleepPage(
    val date: LocalDate,
    val d: JsonObject?,
    val nights: List<Pair<LocalDate, JsonObject?>>, // the seven `/sleep` answers up to [date]; null: did not come
    val past: Map<String, List<Pair<LocalDate, Double>>>, // [SERIES] up to [date]; a series that did not come is left out
    val segs: List<Seg>,
    val hr: List<HrPt>,
    val temp: List<Pair<Double, Double>>,
    val stagesUsual: List<ClosedFloatingPointRange<Double>?>, // minutes in each of [STAGES] over [nights]
)

private suspend fun loadSleep(ctx: Context, date: LocalDate): SleepPage = withContext(Dispatchers.Default) {
    val days = (6 downTo 0).map { date.minusDays(it.toLong()) }
    val nights = days.map { day -> async { Api.sleep(ctx, day.toString()).obj() } }
    // Far enough back for the oldest day of the strip.
    val series = SERIES.map { (k, round) ->
        async { Api.trends(ctx, k, 105)?.let { j -> k to trend(j)?.let { t -> t.value.map { (x, v) -> t.first.plusDays(x.toLong()) to round(v) }.filter { it.first <= date } }.orEmpty() } }
    }
    val all = nights.awaitAll()
    val d = all.last()
    val staged = all.mapNotNull { it?.get("session").obj()?.takeIf { s -> s.hasStages() }?.let(::stageMinutes) }
    SleepPage(
        date, d, days.zip(all), series.awaitAll().filterNotNull().toMap(),
        segments(d?.get("stages") as? JsonArray, d?.get("session").obj()?.get("end").num() ?: 0.0),
        (d?.get("hr") as? JsonArray)?.mapNotNull { it.obj()?.hrPt() }.orEmpty(),
        (d?.get("temp") as? JsonArray)?.mapNotNull { p -> p.obj()?.let { o -> o["t"].num()?.let { s -> o["c"].num()?.let { s to it } } } }.orEmpty(),
        STAGES.indices.map { i -> usualRange(staged.mapNotNull { n -> n[i]?.let { rough(it).toDouble() } }) },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SleepScreen(backend: Boolean?, date: LocalDate = LocalDate.now(), onDate: (LocalDate) -> Unit = {}) {
    if (backend != true) return NoBackendTab("Sleep", backend)
    val ctx = LocalContext.current
    val shown = LocalTabShown.current
    var loaded by remember { mutableStateOf<SleepPage?>(null) }
    val page = loaded?.takeIf { it.date == date }
    var refresh by remember { mutableIntStateOf(0) }
    var refreshed by remember { mutableIntStateOf(0) } // the [refresh] whose load has ended
    val refreshing = refresh != refreshed && shown()
    LoadWhenShown(date, refresh) {
        val asked = refresh
        val new = loadSleep(ctx, date)
        if (new.d != null || loaded?.date != date) loaded = new // a failed load keeps what is shown
        refreshed = asked
    }
    val need = remember { ctx.sleepNeedHours }
    val scope = rememberCoroutineScope()
    val scores = dayScores("sleep", refreshing) // reads the strip again when [refreshing] ends
    var editing by remember(date) { mutableStateOf(false) }

    val haptic = LocalHapticFeedback.current
    // Only when the last sync is more than an hour old: Today always says it.
    val synced = ctx.lastSyncMs.takeIf { it > 0 && System.currentTimeMillis() - it > 3_600_000 }?.let {
        val day = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate()
        " · synced " + if (day == LocalDate.now()) clock(it / 1000.0) else day.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
    }.orEmpty()
    LargeTitleScaffold("Sleep", action = {
        FilledTonalIconButton({ haptic.tick(); editing = true }, IconButtonDefaults.shapes(), enabled = page?.d != null) { Icon(Icons.Rounded.Edit, "Edit this night") }
    }, refreshing = refreshing, onRefresh = { refresh++ }, subtitle = nightLabel(date) + synced, day = date) {
        item { DayPicker(date, scores, "sleep", onChange = onDate) }
        if (page == null) return@LargeTitleScaffold if (shown()) loading() else Unit
        val d = page.d ?: return@LargeTitleScaffold loadFailed()
        // A night that did not load is left out, not drawn as a night without sleep.
        val week = page.nights.filter { it.second != null }.map { (day, n) -> day to n?.get("session").obj() }
        val ses = d["session"].obj()
        val extra = d["sleep_extra"].obj()
        val today = date == LocalDate.now()
        if (ses == null) {
            item {
                InsetCard {
                    if (today) EmptyState(Icons.Rounded.Bedtime, "No sleep recorded", "Wear the ring to bed; last night appears after the morning sync. Or add it yourself with Edit.")
                    else EmptyState(Icons.Rounded.Bedtime, "No sleep recorded for this night", "Wear the ring to bed and sync in the morning. Or add it yourself with Edit.")
                }
            }
        } else {
            val startS = ses["start"].num() ?: 0.0
            val endS = ses["end"].num() ?: startS
            item {
                Hero(d, startS, endS, page.past["sleep_min"]?.map { it.second }) {
                    scope.launch {
                        if (Api.clearSleep(ctx, date) != null) refresh++
                        else Toast.makeText(ctx, "Could not go back to the ring's times", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            item { Night(d, ses, startS, endS, page) }
            item { Vitals(d, page, startS, endS) }
        }
        // Under 30 min the clock is steady and the card has nothing to say.
        d["jetlag"].obj()?.takeIf { abs(it["delta_min"].num()?.roundToInt() ?: 0) >= 30 }?.let { j -> item { BodyClock(j) } }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(AppSpace.m)) {
                SectionTitle("Your pattern")
                // The window and the plan are from today, whatever night is shown.
                if (today) d["bedtime"].obj()?.let { b -> Bedtime(b, week, d["plan"].obj()) }
                Regularity(d["contributors"].obj()?.get("regularity").num(), week, extra?.get("regularity").obj())
                LastNights(page.nights, need, d["debt"].obj(), today)
            }
        }
    }
    if (editing) page?.d?.let { d ->
        EditNight(d["session"].obj(), date, { editing = false }) { start, end ->
            (Api.setSleep(ctx, date, start, end) != null).also { if (it) { refresh++; editing = false } }
        }
    }
}

/** Time asleep, then the score ring; the bed and wake times with what is known about them; where the time falls in [past], once that has arrived. */
@Composable
private fun Hero(d: JsonObject, startS: Double, endS: Double, past: List<Double>?, onRingTimes: () -> Unit) {
    val c = AppTheme.colors
    val min = asleep(d) ?: 0
    val edited = d.edited()
    val score = d["score"].num()?.roundToInt()
    val usual = past?.let { usualRange(it) }
    val naps = (d["naps"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
    val phoneMin = d["phone_min"].num()?.roundToInt() ?: 0
    Column(Modifier.padding(horizontal = AppSpace.xs), verticalArrangement = Arrangement.spacedBy(AppSpace.m)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val figure = buildAnnotatedString {
                val unit = SpanStyle(fontSize = 0.5.em)
                if (min >= 60) { append("${min / 60}"); withStyle(unit) { append(" h ") }; append("%02d".format(min % 60)) }
                else { append("$min"); withStyle(unit) { append(" min") } }
            }
            val spoken = "Time asleep, ${if (edited) "" else "about "}${duration(min)}" + if (past != null && usual == null) ", learning your usual" else ""
            Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = spoken }) {
                Text("Time asleep", style = AppType.subhead, color = c.secondaryLabel)
                Text(if (edited) figure else circa("", AppType.display) + figure, style = AppType.display)
            }
            ScoreRing(
                (score ?: 0) / 100f, Modifier.size(88.dp), if (score == null) RingState.EMPTY else RingState.SOLID,
                label = "Sleep score, ${spokenScore(score)}",
            ) {
                // The ring does not grow with the font, so its words grow only as far as they fit.
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) { Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(score?.let { circa("$it") } ?: AnnotatedString("—"), style = AppType.title)
                    Text("Score", style = AppType.tab, color = c.secondaryLabel)
                } }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpace.s), verticalArrangement = Arrangement.spacedBy(AppSpace.xs), itemVerticalAlignment = Alignment.CenterVertically) {
            Text("${clock(startS)} – ${clock(endS)}", style = AppType.body)
            if (edited) Tag("Edited by you")
            if (phoneMin > 0) Tag("Phone in bed · $phoneMin min")
            d["off_gap"].obj()?.let { g -> Tag("Ring was off ${span(g["start"].num() ?: 0.0, g["end"].num() ?: 0.0)}") }
            naps.forEach { n -> Tag("Nap ${span(n["start"].num() ?: 0.0, n["end"].num() ?: 0.0)} · +${(n["total_min"].num() ?: 0.0).roundToInt()} min") }
            if (naps.size > 1) Tag("+${naps.sumOf { it["total_min"].num() ?: 0.0 }.roundToInt()} min of naps")
        }
        if (usual != null) {
            val range = rangeText(usual) { v -> hm(v.roundToInt()) }
            // The words go under the band when they do not fit beside it.
            FlowRow(
                Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "${usualWord(min.toDouble(), usual).replaceFirstChar { it.uppercase() }}, usual ${range.replace("–", " to ")}" },
                horizontalArrangement = Arrangement.spacedBy(AppSpace.m), verticalArrangement = Arrangement.spacedBy(AppSpace.xs), itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    UsualBand(min.toDouble(), usual)
                    Text("usual $range", style = AppType.footnote, color = c.secondaryLabel)
                }
                usualNews(min.toDouble(), usual)?.let { Text(it, style = AppType.title) }
            }
        }
        if (edited) TintButton("Use the ring's times", onClick = onRingTimes)
    }
}

/** A small fact on its own tone, beside the bed and wake times. */
@Composable
private fun Tag(text: String) = Text(
    text, style = AppType.footnote, color = AppTheme.colors.secondaryLabel,
    modifier = Modifier.background(AppTheme.colors.emptySegment, RoundedCornerShape(8.dp)).padding(horizontal = AppSpace.s, vertical = AppSpace.xs),
)

/** Stages and heart rate on one clock under the night's first finding, the rest of the words behind a tap; then the time in each stage on its usual band. */
@Composable
private fun Night(d: JsonObject, ses: JsonObject, startS: Double, endS: Double, page: SleepPage) = Section("The night") {
    val answer = remember(page) { nightSentence(page.segs, startS, endS) }
    val awake = ses["awake_min"].num() ?: 0.0
    val staged = page.segs.isNotEmpty() || ses.hasStages()
    val title = when {
        !staged -> "No stages measured"
        answer.isNotEmpty() -> answer.substringBefore(", ")
        page.hr.isEmpty() -> "Sleep stages"
        page.segs.isEmpty() -> "Heart rate"
        else -> "Stages and heart rate"
    }
    val low = d["hr_low"].obj()?.hrPt()
    Opening(title, face = { if (page.segs.isNotEmpty() || page.hr.isNotEmpty()) Hypnogram(page.segs, startS, endS, page.hr, low) }) {
        // The hero shows the range once there is one.
        page.past["sleep_min"]?.let { past -> if (usualRange(past.map { it.second }) == null) Note("Time asleep: learning your usual.") }
        answer.substringAfter(", ", "").let { if (it.isNotEmpty()) Note("${it.replaceFirstChar { ch -> ch.uppercase() }}.") }
        if (page.hr.isNotEmpty()) Note((if (low != null) "Heart rate settled by ${clock(low.t)}. " else "") + "The circle on the line is the lowest heart rate.")
        Note(
            "The ring estimates stages from movement and heart rate." +
                if (staged) " This is an approximation, not a sleep lab." else if (awake > 0) " Awake for about ${duration(rough(awake))}." else "",
        )
    }
    if (staged) StageRows(stageMinutes(ses), page.stagesUsual)
}

/** Minutes in each of [STAGES] on its [usual] band; a tap opens the range, the share of the night and what the stage is. */
@Composable
internal fun StageRows(minutes: List<Double?>, usual: List<ClosedFloatingPointRange<Double>?>) {
    val night = minutes.filterNotNull().sum()
    STAGES.forEachIndexed { i, s ->
        val v = minutes[i]?.let(::rough)
        val figure = { m: Double -> hm(m.roundToInt()).replace(' ', '\u00A0') } // a figure never breaks over two lines
        Opening({
            Row(Modifier.padding(start = AppSpace.l), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.of(s.tone), RoundedCornerShape(2.dp)))
                BandRow(s.name, v?.toDouble(), v?.let(::hm) ?: "—", "", usual[i], estimate = v != null && v > 0, quiet = true, format = figure)
            }
        }) {
            val share = minutes[i]?.takeIf { night > 0 }?.let { "${(it / night * 100).roundToInt()} % of this night. " }.orEmpty()
            Note("${usualText(null, usual[i], figure)}. $share${s.info}")
        }
    }
}

/** A row of the night's vitals; a tap opens its range in words, and what its [remark] counts. */
@Composable
private fun Vital(name: String, v: Double, unit: String, usual: ClosedFloatingPointRange<Double>?, remark: Remark? = null, format: (Double) -> String = ::whole) =
    Opening({ BandRow(name, v, format(v), unit, usual, remark = remark, format = format) }) {
        Note(usualText(null, usual, format) + if (usual != null) " $unit" else "")
        if (remark != null) Note("The count is of hourly readings.")
    }

/** What the ring measured in the night, each on its usual band; the temperature curve opens under the last row. */
@Composable
private fun Vitals(d: JsonObject, page: SleepPage, startS: Double, endS: Double) = Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
    fun oxygen(n: JsonObject?) = n?.get("sleep_extra").obj()?.get("spo2").obj()
    val spo2 = oxygen(d)
    val temp = d["sleep_extra"].obj()?.get("temp").obj()?.takeIf { it["median"].num() != null }
    val tenth = { v: Double -> "%.1f".format(v) }
    SectionTitle("Night vitals")
    Group {
        if (spo2 == null) Opening({ GroupRow("Blood oxygen", "Not measured") }) {
            Note("The ring's periodic SpO₂ may be off.")
        }
        else listOf("Blood oxygen" to "mean", "Lowest oxygen" to "min").forEach { (name, k) ->
            // `/trends` has no blood oxygen: its band comes from the seven nights at hand.
            spo2[k].num()?.let(::ones)?.let { v -> Vital(name, v, "%", usualRange(page.nights.mapNotNull { oxygen(it.second)?.get(k).num()?.let(::ones) }), if (k == "min") dipRemark(spo2) else null) }
        }
        temp?.get("median").num()?.let(::tenths)?.let { v ->
            val s = page.past["temp"]
            // Without the series there is no word about the usual: "learning" would be false.
            if (s == null) GroupRow("Skin temperature", value = "${tenth(v)} °C")
            else Vital("Skin temperature", v, "°C", usualRange(s.map { it.second }), format = tenth)
        }
        listOf(Triple("rhr", "Resting heart rate", "bpm"), Triple("hrv", "HRV", "ms")).forEach { (k, name, unit) ->
            val s = page.past[k].orEmpty()
            s.lastOrNull()?.takeIf { it.first == page.date }?.second?.let { v -> Vital(name, v, unit, usualRange(s.map { it.second })) }
        }
        if (temp != null) {
            val caption = tempCaption(temp)
            val title = "Skin temperature through the night"
            val learning = caption?.startsWith(LEARNING) == true
            Opening({
                Box(Modifier.clearAndSetSemantics { contentDescription = listOfNotNull(title, caption).joinToString() }) {
                    GroupRow(title, if (learning) caption.replace("$LEARNING:", "Learning ·") else null)
                }
            }) {
                if (caption != null && !learning) Note("$caption.")
                SkinTemp(temp["usual"].num()?.let(::tenths), page.temp, startS, endS)
            }
        }
    }
}

/** "2 of 8 hourly readings were under 90 %"; null without one. `/sleep` gives counts and not hours, so there is nothing to draw. */
internal fun dipText(spo2: JsonObject): String? {
    val n = spo2["n"].num()?.roundToInt() ?: 0
    val low = (spo2["low_count"].num()?.roundToInt() ?: 0).coerceAtMost(n)
    return if (low > 0) "$low of $n hourly readings ${if (low == 1) "was" else "were"} under 90 %" else null
}

/** [dipText], short for its row: "2 of 8 under 90 %". */
private fun dipRemark(spo2: JsonObject) = dipText(spo2)?.let { Remark(it.replace(Regex("hourly readings (was|were) "), ""), it) }

/** Title of a card of "Your pattern" with its figure on the right. */
@Composable
private fun CardHead(title: String, value: AnnotatedString?) = TitleAndFigure(
    { Text(title, style = AppType.headline, modifier = Modifier.semantics { heading() }) }, { if (value != null) Text(value, style = AppType.headline) },
    Modifier.fillMaxWidth().padding(AppSpace.l),
)

/** What stands under a [CardHead], which has its own space below. */
private fun Modifier.underHead() = padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l)

/** Hours asleep of the seven [nights] as columns against the sleep need, the shown night in full colour, and what the week owes. */
@Composable
internal fun LastNights(nights: List<Pair<LocalDate, JsonObject?>>, need: Float, debt: JsonObject?, today: Boolean) = InsetCard {
    val owe = debt?.get("debt_min").num()?.roundToInt() ?: 0
    val sug = debt?.get("suggest_min").num()?.roundToInt() ?: 0
    val r = if (owe > 0) sug.toDouble() / owe else 0.0
    // Share of the debt the suggestion clears; the backend caps it at 60 min, so long debts get smaller words.
    val part = when { r >= 0.45 -> "about half"; r >= 0.28 -> "about a third"; r >= 0.2 -> "about a quarter"; else -> "part of it" }
    val needMin = (need * 60).roundToInt()
    val mins = remember(nights) { nights.map { asleep(it.second) } }
    val known = mins.filterNotNull()
    val reached = "${known.count { it >= needMin }} of ${known.size} ${if (known.size == 1) "night" else "nights"} reached your need"
    val extra = if (owe >= 30 && sug > 0) " An extra $sug min " + (if (today) "tonight clears $part." else "the next night would have cleared $part.") else ""
    val head = @Composable { CardHead("Last 7 nights", if (debt == null) null else if (owe >= 30) circa("${hm(rough(owe.toDouble()))} behind") else AnnotatedString("Caught up")) }
    if (known.isEmpty()) {
        head()
        return@InsetCard EmptyPlot("No sleep recorded in these 7 nights", Modifier.underHead())
    }
    fun said(i: Int) = mins[i]?.let(::duration) ?: if (nights[i].second == null) "not loaded" else "no sleep recorded"
    val panels = remember(mins, needMin) {
        listOf(Panel(120.dp, Scale(0.0, maxOf(needMin, known.max()) / 60.0, refs = listOf(YLabel(needMin / 60.0, "need\n${clockless(needMin)}")), under = false)) {
            columns(mins.map { it?.div(60.0) }, chosen = mins.lastIndex) { i -> clockless(mins[i]!!) }
        })
    }
    Opening(head, face = {
        Plot(
            "Hours asleep: " + nights.indices.joinToString { "${dayName(nights[it].first)} ${said(it)}" } +
                ". $reached of ${duration(needMin)}." + if (debt != null && owe < 30) " Over the week you slept close to it." else extra,
            panels, nights.mapIndexed { i, (day, _) -> Tick(slot(i, nights.size), shortDay(day)) }, Modifier.underHead(),
            read = { x, _ -> (x * nights.size).toInt().coerceAtMost(nights.lastIndex).let { i -> Reading(slot(i, nights.size), "${dayName(nights[i].first)}, ${said(i)}") } },
        )
    }) {
        Note("$reached.$extra") // the need and "Caught up" stand on the card
        Note("The columns are hours asleep.")
    }
}

/** Minutes as "7:12", for the narrow places on a chart. */
private fun clockless(min: Int) = "%d:%02d".format(min / 60, min % 60)
internal fun shortDay(day: LocalDate): String = day.dayOfWeek.getDisplayName(DayStyle.SHORT, Locale.getDefault())

/** Bed / Wake rows; wake is on [date], bed the day before when its time is later than wake. [save] returns false to keep the dialog open. */
@Composable
private fun EditNight(ses: JsonObject?, date: LocalDate, onDismiss: () -> Unit, save: suspend (Long, Long) -> Boolean) {
    val c = AppTheme.colors
    val zone = ZoneId.systemDefault()
    fun local(k: String, def: LocalTime) = ses?.get(k).num()?.let { Instant.ofEpochSecond(it.toLong()).atZone(zone).toLocalTime().withSecond(0).withNano(0) } ?: def
    var bed by remember { mutableStateOf(local("start", LocalTime.of(23, 0))) }
    var wake by remember { mutableStateOf(local("end", LocalTime.of(7, 0))) }
    var picking by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(properties = GlassDialog,
        onDismissRequest = onDismiss, containerColor = c.card,
        title = { Text("Edit this night") },
        text = {
            Column {
                listOf("Bed" to bed, "Wake" to wake).forEach { (name, t) ->
                    Row(Modifier.fillMaxWidth().clickable { picking = name }.padding(vertical = AppSpace.m)) {
                        Text(name, style = AppType.body, modifier = Modifier.weight(1f))
                        Text(clock(t), style = AppType.body, color = c.tint)
                    }
                }
                if (failed) Text("Couldn't save. Check the times and the connection.", style = AppType.footnote, color = c.error)
            }
        },
        confirmButton = {
            TextButton({
                val end = date.atTime(wake).atZone(zone).toEpochSecond()
                val start = (if (bed > wake) date.minusDays(1) else date).atTime(bed).atZone(zone).toEpochSecond()
                scope.launch { failed = !save(start, end) }
            }) { Text("Save", color = c.tint) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = c.tint) } },
    )
    picking?.let { which ->
        TimePickDialog((if (which == "Bed") bed else wake).toString(), { picking = null }) { hhmm ->
            LocalTime.parse(hhmm).let { if (which == "Bed") bed = it else wake = it }
            picking = null
        }
    }
}

private fun JsonObject.hrPt(): HrPt? = this["t"].num()?.let { t -> this["bpm"].num()?.let { HrPt(t, it) } }

/** Stages, and under them the heart rate, on the clock of the night. [low] is the server's first reading near the minimum: when the heart had settled. */
@Composable
internal fun Hypnogram(segs: List<Seg>, startS: Double, endS: Double, hr: List<HrPt>, low: HrPt?, lane: Dp = 24.dp) {
    if (endS <= startS) return
    val row = lane * LocalDensity.current.fontScale.coerceAtLeast(1f) // the names of the lanes stand one above the other
    fun part(t: Double) = ((t - startS) / (endS - startS)).toFloat()
    val lowest = hr.minByOrNull { it.bpm }
    val settled = lowest?.let { "Heart rate ${if (low != null) "settled by ${clock(low.t)}, " else ""}lowest ${whole(it.bpm)}" }
    val panels = remember(segs, hr, startS, endS, row) {
        val blocks = segs.map { s -> STAGES.indexOfFirst { it.id == s.stage }.let { Block(part(s.startS), part(s.endS), STAGES[it].tone, lane = it) } }
        // Over 5 minutes without a stage: the ring was off or did not measure.
        val gaps = (listOf(startS) + segs.map { it.endS }).zip(segs.map { it.startS } + endS).filter { (a, b) -> b - a > 300 }
            .map { (a, b) -> Block(part(a), part(b), Tone.OFF, "not measured", 0, STAGES.size) }
        val line = points(hr.map { it.t to it.bpm }, startS, endS, 1800)
        listOfNotNull(
            if (segs.isEmpty()) null else Panel(row * STAGES.size, laneScale(STAGES.map { it.name }, under = gaps.isNotEmpty())) { blocks(gaps); blocks(blocks, 14.dp, joined = true) },
            lowest?.let {
                Panel(80.dp, valueScale(hr.map { it.bpm })) {
                    label("Heart rate, bpm", area.left, area.top, 4.dp)
                    line(line, width = 2.dp)
                    mark(whole(it.bpm), x(part(it.t)), y(it.bpm), below = true)
                }
            },
        )
    }
    val spoken = remember(segs, startS, endS, settled) {
        val night = nightSentence(segs, startS, endS).replaceFirstChar { it.lowercase() }
        listOfNotNull("Asleep ${clock(startS)} to ${clock(endS)}" + if (night.isEmpty()) "" else ", $night", settled).joinToString(". ")
    }
    Plot(
        spoken, panels, remember(startS, endS) { nightAxis(startS, endS) }, Modifier.underHead(),
        read = { x, _ ->
            val t = startS + x * (endS - startS)
            val seg = segs.firstOrNull { t >= it.startS && t < it.endS }
            val stage = seg?.let { s -> "${STAGES.first { it.id == s.stage }.name}, ${duration(((s.endS - s.startS) / 60).roundToInt())}" }
            val bpm = hr.minByOrNull { abs(it.t - t) }?.takeIf { abs(it.t - t) <= 600 }?.let { "${whole(it.bpm)} bpm" }
            Reading(x, listOfNotNull(clock(t), stage ?: "not measured".takeIf { segs.isNotEmpty() || bpm == null }, bpm).joinToString(", "))
        },
    )
}

/** Bed and wake of the seven nights as bars, the last in full colour, with the usual times as two lines through them all. */
@Composable
internal fun Regularity(score: Double?, week: List<Pair<LocalDate, JsonObject?>>, reg: JsonObject?) = InsetCard {
    val rows = remember(week) {
        week.map { (day, s) ->
            day to s?.let {
                val a = afterNoon(it["start"].num() ?: 0.0)
                val b = afterNoon(it["end"].num() ?: 0.0)
                a to if (b < a) b + 1440 else b // up after noon
            }
        }
    }
    val have = rows.mapNotNull { it.second }
    if (have.isEmpty()) {
        CardHead("Regularity", score?.let { circa("${it.roundToInt()}") })
        return@InsetCard EmptyPlot("Needs 4 of the last 7 nights", Modifier.underHead())
    }
    // Medians and learning are the backend's (sleep_extra.regularity); the local median is only a fallback for older rows.
    val bed = reg?.get("bed_start_median").num() ?: median(have.map { it.first })
    val up = (reg?.get("bed_end_median").num() ?: median(have.map { it.second })).let { if (it < bed) it + 1440 else it }
    val nights = reg?.get("nights").num()?.toInt() ?: have.size
    val learning = if (reg != null) reg["sd_min"].num() == null else have.size < 4
    // The same sentence with what the card shows, for a screen reader, and without it, for the opened part.
    fun text(count: String, usualBed: String) =
        if (learning) "Learning your rhythm$count. Regularity needs 4 of the last 7${if (count.isEmpty()) " nights" else ""}. So far bed around ${noonClock(bed)}, up around ${noonClock(up)}."
        else "Bed within 30 min of $usualBed on ${have.count { abs(it.first - bed) <= 30 }} of ${have.size} nights."
    val counted = " · $nights/4 nights"
    fun said(n: Pair<Int, Int>?) = n?.let { (a, b) -> "${noonClock(a.toDouble())}–${noonClock(b.toDouble())}" } ?: "no sleep recorded"
    val lo = floor(minOf(bed, have.minOf { it.first }.toDouble()) / 120) * 120
    val hi = ceil(maxOf(up, have.maxOf { it.second }.toDouble()) / 120) * 120
    fun part(m: Double) = ((m - lo) / (hi - lo)).toFloat()
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f) // the word of a night stands in its bar
    val panels = remember(rows, bed, up, scale) {
        val blocks = rows.mapIndexed { i, (_, n) ->
            val last = i == rows.lastIndex
            if (n == null) Block(part(bed), part(up), Tone.OFF, "not recorded", i)
            else Block(part(n.first.toDouble()), part(n.second.toDouble()), if (last) Tone.PRIMARY else Tone.PALE, if (last) said(n) else "", i)
        }
        listOf(Panel(24.dp * scale * rows.size, laneScale(rows.map { shortDay(it.first) })) { blocks(blocks) })
    }
    Opening({ CardHead("Regularity", score?.let { circa("${it.roundToInt()}") } ?: if (learning) AnnotatedString("$nights of 4 nights") else null) }, face = {
        Plot(
            "Bed and wake times: " + rows.joinToString { (day, n) -> "${dayName(day)} ${said(n).replace("–", " to ")}" } + ". ${text(counted, noonClock(bed))}",
            panels, noonTicks(lo, hi), Modifier.underHead(),
            lines = if (learning) emptyList() else listOf(VLine(part(bed), noonClock(bed)), VLine(part(up), noonClock(up))),
            read = { _, y -> rows[(y * rows.size).toInt().coerceAtMost(rows.lastIndex)].let { (day, n) -> Reading(null, "${dayName(day)}, ${said(n)}") } },
        )
    }) {
        Note(text(if (score == null) "" else counted, "the usual time"))
        if (!learning) Note("The dashed lines are your usual bed and wake times.")
    }
}

/**
 * Tonight in one line, the time to be in bed. A tap opens that time as a dot on an evening line, this week's bedtimes as a bracket under it, and the best-bedtime window as a sentence.
 * [framed] false (a report's card): the line alone, which then names the window.
 */
@Composable
internal fun Bedtime(
    b: JsonObject, week: List<Pair<LocalDate, JsonObject?>>, plan: JsonObject?, framed: Boolean = true,
) {
    val nights = b["nights"].num()?.roundToInt() ?: 0
    val start = b["start_min"].num()
    val end = b["end_min"].num()
    val status = (b["status"] as? JsonPrimitive)?.contentOrNull
    val window = if (status == "ok" && start != null && end != null) "${noonClock(start)}–${noonClock(end)}" else null
    val inBed = plan?.get("in_bed_by_min").num()
    val scheme = MaterialTheme.colorScheme
    val card = if (framed) scheme.primaryContainer else scheme.surfaceContainer
    val beds = remember(week) { week.mapNotNull { (_, s) -> s?.get("start").num()?.let { afterNoon(it).toDouble() } } }
    val all = beds + listOfNotNull(inBed)
    // 8 PM–2 AM, stretched to whole hours when a time falls outside.
    val lo = floor(minOf(480.0, all.minOrNull() ?: 480.0) / 60) * 60
    val hi = ceil(maxOf(840.0, all.maxOrNull() ?: 840.0) / 60) * 60
    fun part(m: Double) = ((m - lo) / (hi - lo)).toFloat()
    val from = beds.minOrNull()
    val to = beds.maxOrNull()
    val span = if (from == null || to == null) null else noonClock(from) + if (from == to) "" else "–${noonClock(to)}"
    val against = when {
        inBed == null || from == null || to == null -> null
        inBed < from -> "earlier than every night this week"
        inBed > to -> "later than every night this week"
        else -> "among this week's bedtimes"
    }
    val goal = inBed?.let { "In bed by about ${noonClock(it)}" }
    // On the Sleep page the title says the time to be in bed, and the strip only the rest.
    val spoken = listOfNotNull(
        goal.takeIf { !framed || against == null }, against, span?.let { "this week in bed ${it.replace("–", " to ")}" }, window?.takeIf { !framed }?.let { "best window ${it.replace("–", " to ")}" },
    ).joinToString().replaceFirstChar { it.uppercase() }
    val strip = @Composable {
        // The kit cuts its dots out of `surfaceContainer`; here the card has another tone.
        MaterialTheme(scheme.copy(surfaceContainer = card)) {
            Plot(
                spoken, listOf(Panel(28.dp, Scale()) {
                    rail(listOfNotNull(inBed?.let { Mark(part(it), if (framed) "tonight" else "tonight ${noonClock(it)}") }), bracket = span?.let { Block(part(from!!), part(to!!), Tone.OUTLINE, "this week $it") })
                }), noonTicks(lo, hi), if (framed) Modifier.underHead() else Modifier.padding(top = AppSpace.s), rest = if (framed) "" else "Best window $window",
            )
        }
    }
    if (!framed) { if (window != null) strip(); return }
    val wake = plan?.get("wake_min").num()?.let(::noonClock)
    val title = when {
        inBed != null -> buildAnnotatedString { append("Tonight · in bed by "); append(circa(noonClock(inBed))) }
        window != null -> buildAnnotatedString { append("Tonight · "); append(circa(window)) }
        status == "flat" -> AnnotatedString("No clear best bedtime yet")
        else -> AnnotatedString("Best bedtime · $nights of 14 nights")
    }
    InsetCard(color = card) {
        Opening({
            Text(title, Modifier.padding(AppSpace.l).semantics {
                heading()
                if (goal != null) contentDescription = "Tonight. $goal"
            }, style = AppType.headline)
        }) {
            if (inBed != null) {
                if (wake != null) Note("Up at $wake.")
                strip()
            }
            Note(
                when {
                    window != null -> "Your best nights started ${if (inBed == null) "in this window" else "between ${window.replace("–", " and ")}"}: sleep quality ${b["score_in"].num()?.roundToInt()}, against ${b["score_out"].num()?.roundToInt()} at other times, over $nights nights."
                    status == "flat" -> if (inBed == null) "Similar at every bedtime over $nights nights." else "No clear best bedtime yet · similar at every bedtime over $nights nights"
                    else -> "Learning your best bedtime" + if (inBed == null) "." else " · $nights/14 nights"
                },
            )
        }
    }
}

// Time-zone simile by whole hours of shift (1 to 5 or more).
private val CITIES = listOf("Athens", "Istanbul", "Dubai", "Delhi", "Bangkok")

/** `/sleep.jetlag` (28 days), drawn only when shifted 30 min or more: the middle of the sleep on weekdays and at weekends (minutes after noon) as two dots on one hour line. */
@Composable
internal fun BodyClock(j: JsonObject) {
    val wd = j["weekday_min"].num() ?: return
    val we = j["weekend_min"].num() ?: return
    val delta = j["delta_min"].num()?.roundToInt() ?: return
    val shift = abs(delta)
    val lo = floor((minOf(wd, we) - 90) / 60) * 60
    val hi = ceil((maxOf(wd, we) + 90) / 60) * 60
    fun part(m: Double) = ((m - lo) / (hi - lo)).toFloat()
    Section("Body clock") {
        val like = "Like flying to ${CITIES[(shift / 60.0).roundToInt().coerceIn(1, 5) - 1]} every Friday."
        Opening("${duration(shift)} ${if (delta > 0) "later" else "earlier"} at weekends", face = {
            Plot(
                "Middle of your sleep: ${noonClock(wd)} on weekdays, ${noonClock(we)} at weekends. $like",
                listOf(Panel(20.dp, Scale()) { rail(listOf(Mark(part(wd), "Weekdays ${noonClock(wd)}"), Mark(part(we), "Weekends ${noonClock(we)}")), join = true) }),
                noonTicks(lo, hi), Modifier.underHead(),
            )
        }) {
            Note(like)
            Note("The dots are the middle of your sleep.")
        }
    }
}

private const val LEARNING = "Learning your usual"

/** A night's skin temperature in words: the difference from usual, or how far learning has got; null with neither (older days). */
internal fun tempCaption(t: JsonObject): String? {
    val median = t["median"].num() ?: return null
    if ((t["status"] as? JsonPrimitive)?.contentOrNull == "learning")
        return "$LEARNING: ${t["nights"].num()?.roundToInt() ?: 0} of ${t["need"].num()?.roundToInt() ?: 7} nights"
    return t["usual"].num()?.let { "%.1f".format(abs(median - it)).let { s -> if (s.trimStart('0', '.', ',').isEmpty()) "Same as your usual" else "$s °C ${if (median < it) "below" else "above"} your usual" } }
}

/** [xy]: `/sleep`'s half-hour `temp` points (epoch s, °C) on the clock of the night, with [usual] as a dashed line. */
@Composable
internal fun SkinTemp(usual: Double?, xy: List<Pair<Double, Double>>, startS: Double, endS: Double) {
    if (xy.size < 2 || endS <= startS) return EmptyPlot("Too few readings", Modifier.padding(AppSpace.l))
    fun said(p: Pair<Double, Double>) = "${clock(p.first)}, ${"%.1f".format(p.second)} °C"
    val line = remember(xy, startS, endS) { points(xy, startS, endS, 5400) }
    val panels = remember(line, usual) {
        listOf(Panel(100.dp, valueScale(xy.map { it.second }, refs = listOfNotNull(usual?.let { YLabel(it, "your\nusual\n${"%.1f".format(it)}") }))) {
            label("°C", area.left, area.top, 4.dp)
            line(line)
        })
    }
    Plot(
        "Skin temperature from ${"%.1f".format(xy.minOf { it.second })} to ${"%.1f".format(xy.maxOf { it.second })} °C" + usual?.let { ", your usual ${"%.1f".format(it)}" }.orEmpty(),
        panels, remember(startS, endS) { nightAxis(startS, endS) }, Modifier.padding(top = AppSpace.s).underHead(), // a row has less space below than a title
        read = { x, _ -> nearest(line, x)?.let { i -> Reading(line[i].x, said(xy.minBy { abs(it.first - startS - line[i].x * (endS - startS)) })) } },
    )
}
