package com.nsheremet.circa.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.nsheremet.circa.Prefs.lastSyncMs
import com.nsheremet.circa.Prefs.sleepNeedHours
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.fill
import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.core.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.core.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.core.cartesian.data.ColumnCartesianLayerModel
import com.patrykandpatrick.vico.core.cartesian.data.columnSeries
import com.patrykandpatrick.vico.core.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.core.common.data.ExtraStore
import com.patrykandpatrick.vico.core.common.shape.CorneredShape
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DayStyle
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

private val STAGE_NAME = mapOf(4 to "Awake", 3 to "REM", 1 to "Light", 2 to "Deep")
private val STAGE_INFO = mapOf(
    "Awake" to "Minutes awake after you first fell asleep, including brief wakes you do not remember. Under about " +
        "20 minutes a night is typical.",
    "REM" to "Rapid eye movement sleep, when most dreaming happens. It supports memory and mood, is typically 20 to " +
        "25 percent of the night, and comes mostly toward morning.",
    "Light" to "The stage between waking and deeper sleep, usually about half the night. Heart rate and breathing slow " +
        "down here.",
    "Deep" to "The most restorative stage, when the body repairs itself and heart rate is lowest. Most of it comes in the " +
        "first half of the night. 60 to 90 minutes is typical.",
)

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
)

private suspend fun loadSleep(ctx: Context, date: LocalDate): SleepPage = withContext(Dispatchers.Default) {
    val days = (6 downTo 0).map { date.minusDays(it.toLong()) }
    val nights = days.map { day -> async { Api.sleep(ctx, day.toString()).obj() } }
    // Far enough back for the oldest day of the strip.
    val series = SERIES.map { (k, round) ->
        async { Api.trends(ctx, k, 105)?.let { j -> k to trend(j)?.let { t -> t.value.map { (x, v) -> t.first.plusDays(x.toLong()) to round(v) }.filter { it.first <= date } }.orEmpty() } }
    }
    val d = nights.last().await()
    SleepPage(
        date, d, days.zip(nights.awaitAll()), series.awaitAll().filterNotNull().toMap(),
        segments(d?.get("stages") as? JsonArray, d?.get("session").obj()?.get("end").num() ?: 0.0),
        (d?.get("hr") as? JsonArray)?.mapNotNull { it.obj()?.hrPt() }.orEmpty(),
        (d?.get("temp") as? JsonArray)?.mapNotNull { p -> p.obj()?.let { o -> o["t"].num()?.let { s -> o["c"].num()?.let { s to it } } } }.orEmpty(),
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
    val synced = ctx.lastSyncMs.takeIf { it > 0 }?.let {
        val day = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate()
        " · synced " + if (day == LocalDate.now()) clock(it / 1000.0) else day.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
    }.orEmpty()
    LargeTitleScaffold("Sleep", action = {
        FilledTonalIconButton({ haptic.tick(); editing = true }, IconButtonDefaults.shapes(), enabled = page?.d != null) { Icon(Icons.Rounded.Edit, "Edit this night") }
    }, refreshing = refreshing, onRefresh = { refresh++ }, subtitle = nightLabel(date) + synced) {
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
            item { Night(d, ses, startS, endS, page.segs, page.hr) }
            item { Vitals(d, page) }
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
            val spoken = "Time asleep, ${if (edited) "" else "about "}${duration(min)}"
            Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = spoken }) {
                Text("Time asleep", style = AppType.subhead, color = c.secondaryLabel)
                Text(if (edited) figure else circa("", AppType.display) + figure, style = AppType.display)
            }
            ScoreRing(
                (score ?: 0) / 100f, Modifier.size(88.dp), if (score == null) RingState.EMPTY else RingState.SOLID,
                label = "Sleep score, ${spokenScore(score)}",
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(score?.let { circa("$it") } ?: AnnotatedString("—"), style = AppType.title)
                    Text("Score", style = AppType.tab, color = c.secondaryLabel)
                }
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
        if (past != null) {
            val word = if (usual == null) "Learning your usual" else usualWord(min.toDouble(), usual).replaceFirstChar { it.uppercase() }
            val range = usual?.let { rangeText(it) { v -> hm(v.roundToInt()) } }
            Row(
                Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = word + (range?.let { ", usual ${it.replace("–", " to ")}" } ?: "") },
                horizontalArrangement = Arrangement.spacedBy(AppSpace.m), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(word, style = AppType.title, modifier = Modifier.weight(1f))
                if (usual != null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    UsualBand(min.toDouble(), usual)
                    Text("usual $range", style = AppType.footnote, color = c.secondaryLabel)
                }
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

/** Stages and heart rate on one clock, then the time in each stage. */
@Composable
private fun Night(d: JsonObject, ses: JsonObject, startS: Double, endS: Double, segs: List<Seg>, hr: List<HrPt>) = Section("The night", "stages are estimated") {
    val c = AppTheme.colors
    if (segs.isNotEmpty() || hr.size > 1) Hypnogram(segs, startS, endS, hr, d["hr_low"].obj()?.hrPt())
    val total = ses["total_min"].num() ?: 0.0
    val awake = ses["awake_min"].num() ?: 0.0
    val rem = ses["rem_min"].num()
    val deep = ses["deep_min"].num()
    val staged = segs.isNotEmpty() || (rem ?: 0.0) + (deep ?: 0.0) > 0
    if (staged) {
        val stages = listOf(
            Triple("Awake", awake, c.stageAwake), Triple("REM", rem, c.stageRem),
            Triple("Light", (total - (rem ?: 0.0) - (deep ?: 0.0)).coerceAtLeast(0.0), c.stageCore), Triple("Deep", deep, c.stageDeep),
        )
        // One stacked bar of the night, then the list.
        Row(Modifier.fillMaxWidth().padding(horizontal = AppSpace.l, vertical = AppSpace.s).height(12.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            stages.forEach { (_, v, color) -> if (v != null && v > 0) Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(color)) }
        }
        var expanded by remember { mutableStateOf<String?>(null) }
        stages.forEach { (name, v, color) ->
            Column(Modifier.fillMaxWidth().clickable { expanded = if (expanded == name) null else name }.padding(horizontal = AppSpace.l, vertical = AppSpace.m)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(color, CircleShape))
                    Text(name, style = AppType.body, modifier = Modifier.weight(1f).padding(start = AppSpace.m))
                    if (v != null && total + awake > 0) Text(
                        "${(v / (total + awake) * 100).roundToInt()} %", style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(end = AppSpace.m),
                    )
                    Text(v?.let { circa(duration(rough(it))) } ?: AnnotatedString("—"), style = AppType.headline)
                    ExpandChevron(expanded == name, Modifier.padding(start = AppSpace.xs))
                }
                AnimatedVisibility(expanded == name) {
                    Text(STAGE_INFO[name].orEmpty(), style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(top = AppSpace.xs))
                }
            }
        }
    }
    Text(
        if (staged) "The ring estimates stages from movement and heart rate. This is an approximation, not a sleep lab."
        else "No stages were measured for this night." + if (awake > 0) " Awake for about ${duration(rough(awake))}." else "",
        style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(AppSpace.l),
    )
}

/** What the ring measured in the night, each on its usual band; the oxygen dips and the temperature curve open under the last row. */
@Composable
private fun Vitals(d: JsonObject, page: SleepPage) = Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
    fun oxygen(n: JsonObject?) = n?.get("sleep_extra").obj()?.get("spo2").obj()
    val spo2 = oxygen(d)
    val temp = d["sleep_extra"].obj()?.get("temp").obj()?.takeIf { it["median"].num() != null }
    SectionTitle("Night vitals", "thick is your usual")
    Group {
        if (spo2 == null) GroupRow("Blood oxygen", "No SpO₂ ${if (page.date == LocalDate.now()) "last" else "that"} night — the ring's periodic SpO₂ may be off.")
        else listOf("Blood oxygen" to "mean", "Lowest oxygen" to "min").forEach { (name, k) ->
            // `/trends` has no blood oxygen: its band comes from the seven nights at hand.
            spo2[k].num()?.let(::ones)?.let { v -> BandRow(name, v, whole(v), "%", usualRange(page.nights.mapNotNull { oxygen(it.second)?.get(k).num()?.let(::ones) })) }
        }
        temp?.get("median").num()?.let(::tenths)?.let { v ->
            val s = page.past["temp"]
            // Without the series there is no word about the usual: "learning" would be false.
            if (s == null) GroupRow("Skin temperature", trailing = { Text("%.1f °C".format(v), style = AppType.headline) })
            else BandRow("Skin temperature", v, "%.1f".format(v), "°C", usualRange(s.map { it.second }), format = { "%.1f".format(it) })
        }
        listOf(Triple("rhr", "Resting heart rate", "bpm"), Triple("hrv", "HRV", "ms")).forEach { (k, name, unit) ->
            val s = page.past[k].orEmpty()
            s.lastOrNull()?.takeIf { it.first == page.date }?.second?.let { v -> BandRow(name, v, whole(v), unit, usualRange(s.map { it.second })) }
        }
        val dips = spo2?.get("low_count").num()?.roundToInt() ?: 0
        if (dips > 0 || temp != null) {
            var open by remember { mutableStateOf(false) }
            GroupRow(
                "Through the night", listOfNotNull("$dips ${if (dips == 1) "dip" else "dips"} below 90 %".takeIf { dips > 0 }, "Skin temperature".takeIf { temp != null }).joinToString(" · "),
                trailing = { ExpandChevron(open) },
            ) { open = !open }
            AnimatedVisibility(open) {
                Column(Modifier.padding(vertical = AppSpace.m)) {
                    val n = spo2?.get("n").num()?.roundToInt() ?: 0
                    if (dips > 0 && n > 0) Column(Modifier.padding(horizontal = AppSpace.l, vertical = AppSpace.xs)) {
                        Text("Blood oxygen", style = AppType.subhead)
                        Spo2Dots(n, dips.coerceAtMost(n))
                    }
                    temp?.let { SkinTemp(it, page.temp) }
                }
            }
        }
    }
}

/** Title of a card of "Your pattern" with its figure on the right. */
@Composable
private fun CardHead(title: String, value: AnnotatedString?) = Row(
    Modifier.fillMaxWidth().padding(start = AppSpace.l, top = AppSpace.l, end = AppSpace.l), horizontalArrangement = Arrangement.spacedBy(AppSpace.m),
) {
    Text(title, style = AppType.headline, modifier = Modifier.weight(1f).alignByBaseline())
    if (value != null) Text(value, style = AppType.headline, modifier = Modifier.alignByBaseline())
}

/** Hours asleep of the seven [nights] as columns against the sleep need, the shown night in full colour, and what the week owes. */
@Composable
private fun LastNights(nights: List<Pair<LocalDate, JsonObject?>>, need: Float, debt: JsonObject?, today: Boolean) = InsetCard {
    val c = AppTheme.colors
    val owe = debt?.get("debt_min").num()?.roundToInt() ?: 0
    val sug = debt?.get("suggest_min").num()?.roundToInt() ?: 0
    val r = if (owe > 0) sug.toDouble() / owe else 0.0
    // Share of the debt the suggestion clears; the backend caps it at 60 min, so long debts get smaller words.
    val part = when { r >= 0.45 -> "about half"; r >= 0.28 -> "about a third"; r >= 0.2 -> "about a quarter"; else -> "part of it" }
    val needText = duration((need * 60).roundToInt())
    val text = if (owe >= 30) "Over the last 7 nights against your $needText need." +
        (if (sug > 0) " An extra $sug min " + (if (today) "tonight clears $part." else "the next night would have cleared $part.") else "")
    else "You've slept close to your need this week."
    CardHead("Last 7 nights", if (debt == null) null else if (owe >= 30) circa("${hm(rough(owe.toDouble()))} behind") else AnnotatedString("Caught up"))
    if (debt != null) Text(text, style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.l, top = AppSpace.xs, end = AppSpace.l))
    val mins = nights.map { asleep(it.second) }
    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(mins) { producer.runTransaction { columnSeries { series(mins.map { (it ?: 0) / 60.0 }) } } }
    val day = { x: Double -> nights.getOrNull(x.toInt())?.first?.dayOfWeek?.getDisplayName(DayStyle.SHORT, Locale.getDefault()) ?: "–" }
    val round = CorneredShape.rounded(allPercent = 50)
    val past = rememberLineComponent(fill = fill(c.stageCore), thickness = 12.dp, shape = round)
    val shown = rememberLineComponent(fill = fill(c.sleep), thickness = 12.dp, shape = round)
    val spoken = "Hours asleep: " + nights.indices.joinToString { "${day(it.toDouble())} ${mins[it]?.let(::duration) ?: if (nights[it].second == null) "not loaded" else "no sleep recorded"}" }
    // Above the plot, over their columns: beside the columns the dashed line would cross them.
    Row(Modifier.fillMaxWidth().padding(start = AppSpace.l, top = AppSpace.l, end = AppSpace.l).clearAndSetSemantics {}) {
        mins.forEachIndexed { i, m ->
            val last = i == mins.lastIndex
            Text(
                m?.let { "%d:%02d".format(it / 60, it % 60) } ?: "–", style = AppType.tab, color = if (last) c.label else c.secondaryLabel, maxLines = 1,
                fontWeight = if (last) FontWeight.SemiBold else null, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
            )
        }
    }
    Box(Modifier.semantics { contentDescription = spoken }) {
        ScrubChartHost(
            rememberCartesianChart(
                rememberColumnCartesianLayer(
                    remember(past, shown, nights.size) {
                        object : ColumnCartesianLayer.ColumnProvider {
                            override fun getColumn(entry: ColumnCartesianLayerModel.Entry, seriesIndex: Int, extraStore: ExtraStore) = if (entry.x.toInt() == nights.lastIndex) shown else past
                            override fun getWidestSeriesColumn(seriesIndex: Int, extraStore: ExtraStore) = shown
                        }
                    },
                    rangeProvider = CartesianLayerRangeProvider.fixed(minY = 0.0, maxY = maxOf(9.0, need + 1.5)),
                ),
                bottomAxis = bottomAxis(CartesianValueFormatter { _, x, _ -> day(x) }),
                marker = rememberScrubMarker(c.sleep) { x -> "${mins.getOrNull(x.toInt())?.let(::duration) ?: "—"} · ${day(x)}" },
                decorations = listOf(dashedLine(need.toDouble(), c.secondaryLabel)),
            ),
            producer, 180.dp,
        )
    }
    Text(
        "Hours asleep. The dashed line is your sleep need, $needText a night.", style = AppType.footnote, color = c.secondaryLabel,
        modifier = Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l),
    )
}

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
    AlertDialog(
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

/** [lane]: height of one stage lane; the stage part is 4 lanes (none without [segs]) plus 44 dp of padding and hour labels. */
@Composable
internal fun Hypnogram(segs: List<Seg>, startS: Double, endS: Double, hr: List<HrPt>, low: HrPt?, lane: Dp = 24.dp) {
    val c = AppTheme.colors
    val measurer = rememberTextMeasurer()
    val label = AppType.footnote.copy(color = c.secondaryLabel)
    val lanes = if (segs.isEmpty()) emptyList() else listOf("Awake" to 4, "REM" to 3, "Light" to 1, "Deep" to 2)
    val colors = mapOf(4 to c.stageAwake, 3 to c.stageRem, 1 to c.stageCore, 2 to c.stageDeep)
    val line = c.separator
    val hrH = if (hr.size > 1) 84.dp else 0.dp
    var touch by remember { mutableStateOf<Float?>(null) }
    val spoken = (if (segs.isEmpty()) "Heart rate" else if (hr.size > 1) "Sleep stages and heart rate" else "Sleep stages") +
        " from ${clock(startS)} to ${clock(endS)}" + if (low != null && hr.size > 1) ", lowest ${low.bpm.roundToInt()} bpm at ${clock(low.t)}" else ""
    Canvas(
        Modifier.fillMaxWidth().height(lane * lanes.size + 44.dp + hrH).semantics { contentDescription = spoken }.padding(horizontal = AppSpace.l, vertical = AppSpace.m).pointerInput(Unit) {
            awaitEachGesture {
                touch = awaitFirstDown().position.x
                do {
                    val e = awaitPointerEvent()
                    e.changes.firstOrNull()?.let { touch = it.position.x }
                } while (e.changes.any { it.pressed })
                touch = null
            }
        },
    ) {
        val laneH = lane.toPx()
        val top = laneH * lanes.size
        val left = (lanes.map { it.first } + "Heart").maxOf { measurer.measure(it, label).size.width } + 10.dp.toPx()
        val span = (endS - startS).coerceAtLeast(1.0)
        fun x(s: Double) = left + ((s - startS) / span * (size.width - left)).toFloat()
        lanes.forEachIndexed { i, (name, _) ->
            val cy = laneH * i + laneH / 2
            drawLine(line, Offset(left, cy), Offset(size.width, cy), 0.5.dp.toPx())
            val m = measurer.measure(name, label)
            drawText(m, topLeft = Offset(0f, cy - m.size.height / 2f))
        }
        val barH = 10.dp.toPx()
        segs.forEach { s ->
            val i = lanes.indexOfFirst { it.second == s.stage }
            val cy = laneH * i + laneH / 2
            val x0 = x(s.startS)
            val w = (x(s.endS) - x0).coerceAtLeast(3.dp.toPx())
            drawRoundRect(colors.getValue(s.stage), Offset(x0, cy - barH / 2), Size(w, barH), CornerRadius(barH / 2))
        }
        // Heart-rate lane under the stages, same x-axis, min–max scaled.
        if (hr.size > 1) {
            val y0 = top + 8.dp.toPx()
            val y1 = top + hrH.toPx() - 30.dp.toPx()
            val lo = hr.minOf { it.bpm }
            val hi = hr.maxOf { it.bpm }.coerceAtLeast(lo + 1)
            fun y(b: Double) = y1 - ((b - lo) / (hi - lo) * (y1 - y0)).toFloat()
            val m = measurer.measure("Heart", label)
            drawText(m, topLeft = Offset(0f, (y0 + y1) / 2 - m.size.height / 2f))
            val path = Path()
            hr.forEachIndexed { i, p ->  // ring samples every 15 min; a gap over 30 min (ring off) breaks the line
                if (i == 0 || p.t - hr[i - 1].t > 1800) path.moveTo(x(p.t), y(p.bpm)) else path.lineTo(x(p.t), y(p.bpm))
            }
            drawPath(path, c.heart, style = Stroke(1.5.dp.toPx()))
            low?.let { p ->
                val o = Offset(x(p.t), y(p.bpm))
                drawCircle(c.card, 5.dp.toPx(), o)
                drawCircle(c.heart, 3.5.dp.toPx(), o)
                val lm = measurer.measure("${p.bpm.roundToInt()} bpm at ${clock(p.t)}", label.copy(color = c.label, fontWeight = FontWeight.SemiBold))
                drawText(lm, topLeft = Offset((o.x - lm.size.width / 2f).coerceAtMost(size.width - lm.size.width).coerceAtLeast(left), y1 + 7.dp.toPx()))
            }
        }
        val step = if (span > 6 * 3600) 2 else 1
        var t = ceil(startS / 3600).toLong() * 3600
        var n = 0
        while (t <= endS) {
            if (n++ % step == 0) {
                val m = measurer.measure(clock(t.toDouble()).replace(":00 ", " "), label)
                val tx = (x(t.toDouble()) - m.size.width / 2f).coerceAtMost(size.width - m.size.width).coerceAtLeast(left)
                drawText(m, topLeft = Offset(tx, size.height - m.size.height))
            }
            t += 3600
        }
        // Touch: hairline guide + floating "time · stage · bpm" label.
        touch?.let { tx ->
            val px = tx.coerceAtMost(size.width).coerceAtLeast(left)
            val at = startS + (px - left) / (size.width - left) * span
            val stage = segs.firstOrNull { at >= it.startS && at < it.endS }?.let { STAGE_NAME[it.stage] }
            val bpm = hr.minByOrNull { abs(it.t - at) }?.takeIf { abs(it.t - at) <= 600 }
            val text = listOfNotNull(clock(at), stage, bpm?.let { "${it.bpm.roundToInt()} bpm" }).joinToString(" · ")
            drawLine(c.secondaryLabel, Offset(px, 0f), Offset(px, top + hrH.toPx()), 1.dp.toPx())
            val m = measurer.measure(text, label.copy(color = c.label))
            val pad = 6.dp.toPx()
            val w = m.size.width + pad * 2
            val bx = (px - w / 2).coerceAtMost(size.width - w).coerceAtLeast(0f)
            drawRoundRect(c.background, Offset(bx, 0f), Size(w, m.size.height + pad), CornerRadius(8.dp.toPx()))
            drawText(m, topLeft = Offset(bx + pad, pad / 2))
        }
    }
}

/** The shared usual band laid on an hour axis: its thick middle third runs [from]..[to], measured from the left edge of the box. */
@Composable
private fun BandOnAxis(from: Dp, to: Dp, top: Dp) = UsualBand(
    null, 0.0..1.0, Modifier.wrapContentWidth(Alignment.Start, unbounded = true).offset(from - (to - from) - 7.5.dp, top).width((to - from) * 3 + 15.dp),
)

/** 7 nights from bed to wake, the last in full colour, the usual night lying under them. [framed] false: the strip alone (inside a report card). */
@Composable
internal fun Regularity(score: Double?, week: List<Pair<LocalDate, JsonObject?>>, reg: JsonObject?, accent: Color = AppTheme.colors.sleep, framed: Boolean = true) {
    val c = AppTheme.colors
    val rows = week.map { (day, s) ->
        day to s?.let {
            val a = afterNoon(it["start"].num() ?: 0.0)
            val b = afterNoon(it["end"].num() ?: 0.0)
            a to if (b < a) 1440 else b // up after noon: the axis ends there
        }
    }
    val have = rows.mapNotNull { it.second }
    if (have.isEmpty()) return
    // Medians and learning are the backend's (sleep_extra.regularity); the local median is only a fallback for older rows.
    val bed = reg?.get("bed_start_median").num() ?: median(have.map { it.first })
    val up = reg?.get("bed_end_median").num() ?: median(have.map { it.second })
    val nights = reg?.get("nights").num()?.toInt() ?: have.size
    val learning = if (reg != null) reg["sd_min"].num() == null else have.size < 4
    val measurer = rememberTextMeasurer()
    val label = AppType.footnote.copy(color = c.secondaryLabel)
    val strip = @Composable {
        val lo = floor(minOf(bed, have.minOf { it.first }.toDouble()) / 60) * 60
        val hi = ceil(maxOf(up, have.maxOf { it.second }.toDouble()) / 60) * 60
        val left = 44.dp
        val rowH = 18.dp
        val bandTop = rowH * rows.size
        fun part(m: Double) = ((m - lo) / (hi - lo)).toFloat()
        val spoken = "Bed and wake times: " + rows.joinToString { (day, n) ->
            day.dayOfWeek.getDisplayName(DayStyle.FULL, Locale.getDefault()) + " " + (n?.let { (a, b) -> "${noonClock(a.toDouble())} to ${noonClock(b.toDouble())}" } ?: "none")
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = AppSpace.l, vertical = AppSpace.m).height(bandTop + 44.dp).semantics { contentDescription = spoken }) {
            val plot = maxWidth - left
            if (!learning && up > bed) Box(Modifier.padding(start = left).fillMaxSize().clipToBounds()) { BandOnAxis(plot * part(bed), plot * part(up), bandTop) }
            Canvas(Modifier.fillMaxSize()) {
                val barH = 8.dp.toPx()
                fun x(m: Double) = left.toPx() + part(m) * plot.toPx()
                // While learning there is no usual night to name: the ends of the axis say its scale.
                (if (learning) listOf(lo, hi) else listOf(bed, up)).forEach { m ->
                    val lm = measurer.measure(noonClock(m), label.copy(color = c.label))
                    drawText(lm, topLeft = Offset((x(m) - lm.size.width / 2f).coerceAtMost(size.width - lm.size.width).coerceAtLeast(left.toPx()), size.height - lm.size.height))
                }
                rows.forEachIndexed { i, (day, n) ->
                    val cy = rowH.toPx() * (i + 0.5f)
                    val shown = i == rows.lastIndex
                    val dm = measurer.measure(day.dayOfWeek.getDisplayName(DayStyle.SHORT, Locale.getDefault()), if (shown) label.copy(color = c.label, fontWeight = FontWeight.SemiBold) else label)
                    drawText(dm, topLeft = Offset(0f, cy - dm.size.height / 2f))
                    drawLine(c.separator, Offset(left.toPx(), cy), Offset(size.width, cy), 1.dp.toPx())
                    n?.let { (a, b) ->
                        val x0 = x(a.toDouble())
                        drawRoundRect(if (shown) accent else lerp(c.emptySegment, accent, 0.5f), Offset(x0, cy - barH / 2), Size((x(b.toDouble()) - x0).coerceAtLeast(barH), barH), CornerRadius(barH / 2))
                    }
                }
            }
        }
    }
    if (!framed) return strip()
    InsetCard {
        CardHead("Regularity", score?.let { circa("${it.roundToInt()}") })
        if (learning) Text(
            "Learning your rhythm · $nights/4 nights. Regularity needs 4 of the last 7.",
            style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.l, top = AppSpace.xs, end = AppSpace.l),
        )
        strip()
        Text(
            "Bed around ${noonClock(bed)}, up around ${noonClock(up)}." + if (learning) "" else " The band is your usual night.",
            style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l),
        )
    }
}

/**
 * Tonight: the best-bedtime window (from today) on an 8 PM–2 AM line, the time to be in bed as its dot, this week's bedtimes as small dots above.
 * [framed] false: the strip alone, drawn only when the window is known.
 */
@Composable
internal fun Bedtime(b: JsonObject, week: List<Pair<LocalDate, JsonObject?>>, plan: JsonObject?, accent: Color = AppTheme.colors.sleep, framed: Boolean = true) {
    val c = AppTheme.colors
    val nights = b["nights"].num()?.roundToInt() ?: 0
    val start = b["start_min"].num()
    val end = b["end_min"].num()
    val status = (b["status"] as? JsonPrimitive)?.contentOrNull
    val ok = status == "ok" && start != null && end != null
    val inBed = plan?.get("in_bed_by_min").num()
    val measurer = rememberTextMeasurer()
    val card = if (framed) MaterialTheme.colorScheme.primaryContainer else c.card
    val outline = MaterialTheme.colorScheme.outline
    val strip = @Composable {
        val label = AppType.footnote.copy(color = c.secondaryLabel)
        val dots = week.mapNotNull { (_, s) -> s?.get("start").num()?.let { afterNoon(it).toDouble() } }
        // 8 PM–2 AM, stretched to whole hours when the window or a bedtime falls outside.
        val lo = (listOf(480.0, start!!) + dots + listOfNotNull(inBed)).min().let { floor(it / 60) * 60 }
        val hi = (listOf(840.0, end!!) + dots + listOfNotNull(inBed)).max().let { ceil(it / 60) * 60 }
        fun part(m: Double) = ((m - lo) / (hi - lo)).toFloat()
        val spoken = "Best window ${noonClock(start)} to ${noonClock(end)}" + (inBed?.let { ", in bed by about ${noonClock(it)}" } ?: "")
        BoxWithConstraints(
            Modifier.fillMaxWidth().padding(top = AppSpace.s).height(54.dp).clipToBounds().semantics { contentDescription = spoken }
                .drawBehind { drawLine(outline, Offset(0f, 20.dp.toPx()), Offset(size.width, 20.dp.toPx()), 2.dp.toPx()) },
        ) {
            BandOnAxis(maxWidth * part(start), maxWidth * part(end), 10.dp)
            Canvas(Modifier.fillMaxSize()) {
                fun x(m: Double, r: Dp) = (part(m) * size.width).coerceAtMost(size.width - r.toPx()).coerceAtLeast(r.toPx())
                dots.forEach { m -> drawCircle(accent.copy(alpha = 0.6f), 2.5.dp.toPx(), Offset(x(m, 2.5.dp), 5.dp.toPx())) }
                inBed?.let {
                    val o = Offset(x(it, 7.dp), 20.dp.toPx())
                    drawCircle(card, 7.dp.toPx(), o)
                    drawCircle(accent, 4.5.dp.toPx(), o)
                }
                listOf(lo, (lo + hi) / 2, hi).forEachIndexed { i, m ->
                    val lm = measurer.measure(noonClock(m).replace(":00 ", " "), label)
                    val lx = when (i) { 0 -> 0f; 1 -> (size.width - lm.size.width) / 2f; else -> size.width - lm.size.width }
                    drawText(lm, topLeft = Offset(lx, size.height - lm.size.height))
                }
            }
        }
    }
    if (!framed) { if (ok) strip(); return }
    InsetCard(color = card) {
        Column(Modifier.padding(AppSpace.l)) {
            Text("Tonight", style = AppType.footnote, color = c.secondaryLabel)
            // The time is the headline: when to be in bed, else the best window; the state is the small line.
            val time = if (inBed != null) buildAnnotatedString { append("In bed by "); append(circa(noonClock(inBed))) }
            else if (ok) circa("${noonClock(start!!)}–${noonClock(end!!)}") else null
            val sub = if (inBed != null) "Up at ${noonClock(plan?.get("wake_min").num() ?: 0.0)}" else if (ok) "Your best nights start in this window" else null
            val line = when {
                ok -> (if (inBed != null) "Thick is your best window, ${noonClock(start!!)}–${noonClock(end!!)}. " else "") +
                    "Sleep quality ${b["score_in"].num()?.roundToInt()} in that window · ${b["score_out"].num()?.roundToInt()} outside · $nights nights. Small dots are this week's bedtimes."
                status == "flat" -> "No clear best bedtime yet · similar at every bedtime over $nights nights"
                else -> "Learning your best bedtime · $nights/14 nights"
            }
            time?.let { Text(it, style = AppType.title) }
            sub?.let { Text(it, style = AppType.subhead) }
            if (ok) strip()
            if (time == null) Text(line, style = AppType.headline)
            else Text(line, style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(top = AppSpace.s))
        }
    }
}

// Time-zone simile by whole hours of shift (1 to 5 or more).
private val CITIES = listOf("Athens", "Istanbul", "Dubai", "Delhi", "Bangkok")

/** `/sleep.jetlag` (28 days), drawn only when shifted 30 min or more: weekday and weekend sleep midpoints (minutes after noon) as two dots on a night band, the shift as a flight arc. */
@Composable
private fun BodyClock(j: JsonObject) {
    val c = AppTheme.colors
    val wd = j["weekday_min"].num() ?: return
    val we = j["weekend_min"].num() ?: return
    val delta = j["delta_min"].num()?.roundToInt() ?: return
    val shift = abs(delta)
    val weekend = MaterialTheme.colorScheme.tertiary
    val city = CITIES[(shift / 60.0).roundToInt().coerceIn(1, 5) - 1]
    val reduce = LocalReduceMotion.current
    // One 600 ms ease: the weekend dot flies the arc while the number counts up.
    val fly = remember(wd, we) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(fly) { fly.animateTo(1f, tween(600)) }
    val measurer = rememberTextMeasurer()
    val label = AppType.footnote.copy(color = c.secondaryLabel)
    val fs = LocalDensity.current.fontScale
    Section("Body clock") {
        Column(Modifier.padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            Text(duration((shift * fly.value).roundToInt()), style = AppType.title)
            // Two footnote lines (flight label, hours) scale with the system font; the band and the arc do not.
            Canvas(
                Modifier.fillMaxWidth().height((36 * fs + 42).dp)
                    .semantics { contentDescription = "Middle of your sleep: ${noonClock(wd)} on weekdays, ${noonClock(we)} on weekends." },
            ) {
                val lo = floor((minOf(wd, we) - 90) / 60) * 60
                val hi = ceil((maxOf(wd, we) + 90) / 60) * 60
                fun x(m: Double) = ((m - lo) / (hi - lo) * size.width).toFloat()
                val bandH = 20.dp.toPx()
                val hours = listOf(lo, (lo + hi) / 2, hi).map { measurer.measure(noonClock(it).replace(":00 ", " "), label) }
                val cy = size.height - hours[0].size.height - 4.dp.toPx() - bandH / 2
                drawRoundRect(c.emptySegment, Offset(0f, cy - bandH / 2), Size(size.width, bandH), CornerRadius(bandH / 2))
                hours.forEachIndexed { i, m ->
                    drawText(m, topLeft = Offset(listOf(0f, (size.width - m.size.width) / 2f, size.width - m.size.width)[i], size.height - m.size.height))
                }
                val a = Offset(x(wd), cy)
                val b = Offset(x(we), cy)
                val to = measurer.measure("to $city", label)
                val top = Offset((a.x + b.x) / 2, 2 * (to.size.height + 4.dp.toPx()) - cy) // control point: the arc peaks just under the label
                fun at(t: Float) = a * ((1 - t) * (1 - t)) + top * (2 * (1 - t) * t) + b * (t * t)
                val head = at(fly.value)
                val arc = Path().apply { moveTo(a.x, a.y); for (i in 1..24) at(fly.value * i / 24).let { lineTo(it.x, it.y) } }
                drawPath(arc, weekend, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))))
                drawText(to, topLeft = Offset((top.x - to.size.width / 2f).coerceAtMost(size.width - to.size.width).coerceAtLeast(0f), 0f), alpha = fly.value)
                listOf(a to c.sleep, head to weekend).forEach { (o, col) ->
                    drawCircle(c.card, 7.dp.toPx(), o)
                    drawCircle(col, 5.dp.toPx(), o)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.m)) {
                listOf("Weekdays" to c.sleep, "Weekends" to weekend).forEach { (name, col) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                        Box(Modifier.size(8.dp).background(col, CircleShape))
                        Text(name, style = AppType.footnote, color = c.secondaryLabel)
                    }
                }
            }
            Text(
                "Your weekends run ${duration(shift)} ${if (delta > 0) "later" else "earlier"}, like flying to $city every Friday.",
                style = AppType.subhead,
            )
        }
    }
}

/** The line under a night's skin temperature: the difference from usual, or how far learning has got; null with neither (older days). */
internal fun tempCaption(t: JsonObject): String? {
    val median = t["median"].num() ?: return null
    if ((t["status"] as? JsonPrimitive)?.contentOrNull == "learning")
        return "Learning your usual: ${t["nights"].num()?.roundToInt() ?: 0} of ${t["need"].num()?.roundToInt() ?: 7} nights"
    return t["usual"].num()?.let { "%.1f".format(kotlin.math.abs(median - it)).let { s -> if (s.trimStart('0', '.', ',').isEmpty()) "same as your usual" else "${if (median < it) "−" else "+"}$s °C from your usual" } }
}

/** [xy]: `/sleep`'s half-hour `temp` points (epoch s, °C); the curve draws from 2 of them, with your usual (one figure, not a range) standing at its end. */
@Composable
private fun SkinTemp(t: JsonObject, xy: List<Pair<Double, Double>>) {
    val median = t["median"].num() ?: return
    val c = AppTheme.colors
    Column {
        Column(Modifier.padding(horizontal = AppSpace.l, vertical = AppSpace.xs)) {
            Text("Skin temperature · ${"%.1f".format(median)} °C", style = AppType.subhead)
            tempCaption(t)?.let { Text(it, style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(top = AppSpace.xs)) }
        }
        if (xy.size >= 2) {
            val t0 = xy.first().first
            // x = half hours since the first point, snapped: Vico rejects x finer than 4 decimals.
            val byX = xy.associate { ((it.first - t0) / 1800).roundToInt().toDouble() to it.second }
            val line = byX.toList()
            val end = maxOf(line.last().first, 1.0)
            val usual = t["usual"].num()
            Chart(
                listOf(line), c.zoneEngaged, 4, 0, x = 0.0..end, usual = usual?.let { it..it }, format = { "%.1f".format(it) },
                marker = { x -> "${byX[x]?.let { "%.1f".format(it) } ?: "—"} °C · ${clock(t0 + x * 1800)}" },
            ) { x -> clock(t0 + x * 1800).replace(":00 ", " ") }
        }
    }
}

/** One dot per hourly reading of the night; those under 90 % settle below the dashed line. `/sleep` gives counts, not hours, so the dips sit last, not at their time. */
@Composable
private fun Spo2Dots(n: Int, low: Int) {
    val c = AppTheme.colors
    val reduce = LocalReduceMotion.current
    // One 600 ms ease: the dips drop under the line.
    val drop = remember(n, low) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(drop) { drop.animateTo(1f, tween(600)) }
    val measurer = rememberTextMeasurer()
    val label = AppType.footnote.copy(color = c.secondaryLabel)
    Canvas(
        Modifier.padding(top = AppSpace.m).fillMaxWidth().height(36.dp)
            .semantics { contentDescription = "$n hourly readings, $low below 90 percent." },
    ) {
        val mark = measurer.measure("90 %", label)
        val r = 4.dp.toPx()
        val mid = size.height / 2
        val end = size.width - mark.size.width - 8.dp.toPx()
        val slot = minOf(end / n, 20.dp.toPx())
        drawLine(c.secondaryLabel.copy(alpha = 0.45f), Offset(0f, mid), Offset(end, mid), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        drawText(mark, topLeft = Offset(size.width - mark.size.width, mid - mark.size.height / 2f))
        for (i in 0 until n) {
            val dip = i >= n - low
            drawCircle(if (dip) c.signalElevated else c.sleep, r, Offset(slot * (i + 0.5f), mid + r * 2.2f * if (dip) 2 * drop.value - 1 else -1f))
        }
    }
}
