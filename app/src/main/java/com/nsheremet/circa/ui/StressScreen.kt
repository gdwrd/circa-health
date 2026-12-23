package com.nsheremet.circa.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull


private val LEVELS = listOf(
    "limited" to "Your body has had little room to recover lately.",
    "adequate" to "Recovery and daytime load are roughly in balance.",
    "solid" to "You are recovering well from your daily load.",
    "strong" to "Recovery is keeping comfortably ahead of your daily load.",
    "exceptional" to "Recovery is consistently well ahead of your daily load.",
)

private const val SLOT_S = 1800.0

/** How many of the answers of [StressPage] belong to its day; the others are the same for every day. */
private const val DAY_ANSWERS = 5

/** The answers for [date] ([raw], in the order StressScreen asks for them) and all that the page draws from them, as of [now] (epoch s). */
private class StressPage(val date: LocalDate, val raw: List<JsonElement?>, now: Double) {
    val day = raw[0].obj()

    /** The day is not over, so its picture changes with the clock. */
    val open = now < midnight(date.plusDays(1))

    /** Null when the readings or one of the nights did not come: a reading of the night would then pass for one of the day. */
    val stress = if (raw[1] == null || raw[3] == null || raw[4] == null) null else StressDay(
        date,
        (raw[1].obj()?.get("points") as? JsonArray).orEmpty().mapNotNull { o -> o.obj()?.let { p -> p["t"].num()?.let { t -> p["v"].num()?.let { t to it } } } },
        (listOf(raw[3], raw[4]).map { it.obj()?.get("session") } + (raw[3].obj()?.get("naps") as? JsonArray).orEmpty() + (raw[4].obj()?.get("naps") as? JsonArray).orEmpty())
            .mapNotNull { o -> o.obj()?.let { s -> s["start"].num()?.let { a -> s["end"].num()?.let { a to it } } } },
        (raw[2].obj()?.get("breaths") as? JsonArray).orEmpty().mapNotNull { it.obj()?.get("start").num() },
        now,
    )
    val latest = raw[5].obj() // resilience is 14-day: never follows the picker
    /** Where the stress load, in minutes, usually falls. */
    val usual = usualOn(trend(raw[6])?.let { t -> Trend(t.first, t.value.map { it.first to it.second * 60 }, emptyList()) }, date, today = false).second
}

/** What a half hour is, besides 0 to 3 for its zone. */
private const val ASLEEP = 4
private const val GAP = 5
private const val AHEAD = 6

/** The zones from the lowest stress to the highest, as the server divides them (`scoring.stress_zones`). */
private val ZONES = listOf("Restored", "Relaxed", "Engaged", "Stressed")

private fun zoneOf(v: Double) = if (v <= 25) 0 else if (v <= 50) 1 else if (v <= 75) 2 else 3

/**
 * One day of stress in half hours from its midnight, 46 or 50 of them when the clocks change. [points] are (epoch s, 0 to 100) and [sleeps] are
 * (start, end); a reading in a sleep is not counted, as on the server (`main._score_day`). Null [sleeps]: not known, so nothing is totalled.
 */
internal class StressDay(date: LocalDate, points: List<Pair<Double, Double>>, private val sleeps: List<Pair<Double, Double>>?, breaths: List<Double>, private val now: Double) {
    private val t0 = midnight(date)
    private val t1 = midnight(date.plusDays(1))
    private val n = ((t1 - t0) / SLOT_S).toInt()
    /** By half hour. The server also sends the reading of the next midnight, which is not this day's. */
    private val read = points.filter { it.first >= t0 && it.first < t1 }.associateBy { ((it.first - t0) / SLOT_S).toInt() }
    private fun time(slot: Int) = t0 + slot * SLOT_S
    private fun x(t: Double) = ((t - t0) / (t1 - t0)).toFloat()
    private fun sleepAt(slot: Int) = (read[slot]?.first ?: time(slot)).let { t -> sleeps?.firstOrNull { t >= it.first && t < it.second } }

    private val kinds = (if (now >= t1) n else (read.keys.maxOrNull() ?: -1) + 1).let { known ->
        List(n) { i -> if (sleepAt(i) != null) ASLEEP else read[i]?.let { zoneOf(it.second) } ?: if (i < known) GAP else AHEAD }
    }
    /** Stretches of one kind: (kind, first half hour, the one after the last). */
    private val runs = kinds.indices.filter { it == 0 || kinds[it] != kinds[it - 1] }.let { s -> s.mapIndexed { i, a -> Triple(kinds[a], a, s.getOrElse(i + 1) { n }) } }

    val empty = read.isEmpty()
    /** Minutes awake in each of [ZONES]. */
    val minutes = ZONES.indices.map { z -> kinds.count { it == z } * 30 }

    private val stressed = runs.filter { it.first == 3 }
    /** The answer in words, over the lanes. */
    val answer = stressed.maxByOrNull { it.third - it.second }?.let { (_, a, b) ->
        "${if (stressed.size == 1) "Stressed from" else "Longest stressed:"} ${clock(time(a))} to ${clock(time(b))}"
    } ?: if (sleeps == null) "Never stressed" else "Never stressed while awake"

    private val names = ZONES.reversed()
    // "9 h 30" without its last unit: the lanes get the width.
    val scale = laneScale(names, if (sleeps == null) emptyList() else minutes.reversed().map { m -> duration(m).let { if (m > 60) it.removeSuffix(" min") else it } }, under = true)
    val blocks = runs.filter { (kind, a, b) -> kind < GAP || kind == GAP && b - a > 1 }.sortedByDescending { it.first }.let { shown -> // sleep first, under the rest
        val named = listOf(ASLEEP, GAP).mapNotNull { k -> shown.filter { it.first == k }.maxByOrNull { it.third - it.second } }
        shown.map { r ->
            val (from, to) = r.second.toFloat() / n to r.third.toFloat() / n
            when (r.first) {
                ASLEEP -> Block(from, to, Tone.NIGHT, if (r in named) "asleep" else "", lanes = 4)
                GAP -> Block(from, to, Tone.OFF, if (r in named) "no reading" else "", lanes = 4)
                else -> Block(from, to, if (r.first == 3) Tone.PRIMARY else Tone.PALE, lane = 3 - r.first)
            }
        }
    }
    val ticks = (0..4).map { i -> Tick(if (i == 4) 1f else x(date.atTime(i * 6, 0).atZone(ZoneId.systemDefault()).toEpochSecond().toDouble()), clockHour(i * 6)) }
    val lines = breaths.filter { it >= t0 && it < t1 }.map { VLine(x(it), "breathing") } + listOfNotNull(if (now < t1) VLine(x(now), "now", now = true) else null)

    val spoken = buildList {
        add("Stress through the day")
        if (sleeps != null) names.forEachIndexed { i, z -> add("${z.lowercase()} ${duration(minutes[3 - i])}") }
        add(answer.replaceFirstChar { it.lowercase() })
        read.entries.filter { kinds[it.key] < ASLEEP }.maxByOrNull { it.value.second }?.let { add("highest ${whole(it.value.second)} of 100 at ${clock(time(it.key))}") }
        sleeps?.filter { it.second > t0 && it.first < t1 }?.sortedBy { it.first }?.forEach { add("asleep ${clock(it.first)} to ${clock(it.second)}, not counted") }
        breaths.filter { it >= t0 && it < t1 }.forEach { add("breathing at ${clock(it)}") }
    }.joinToString(", ")

    /** What the lanes say at [x]; null for hours still to come. */
    fun at(x: Float): Reading? {
        val i = (x * n).toInt().coerceIn(0, n - 1)
        if (time(i) > now) return null
        val sleep = sleepAt(i)
        val value = read[i]?.second
        return Reading(slot(i, n), when {
            sleep != null -> "Asleep ${clock(sleep.first)} to ${clock(sleep.second)}, not counted"
            value != null -> "${clock(time(i))}, ${ZONES[zoneOf(value)]}, ${whole(value)} of 100"
            else -> "${clock(time(i))}, no reading${if (kinds[i] == AHEAD) " yet" else ""}"
        })
    }
}

@Composable
fun StressScreen(backend: Boolean?, date: LocalDate, onDate: (LocalDate) -> Unit, header: @Composable () -> Unit) {
    if (backend != true) return NoBackendTab("Body", backend)
    val ctx = LocalContext.current
    var detail by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf<StressPage?>(null) }
    var again by remember { mutableIntStateOf(0) } // raised by a pull; [done] follows when that load has ended
    var done by remember { mutableIntStateOf(0) }
    val refreshing = done < again
    val scores = dayScores("readiness", refreshing)
    LoadWhenShown(date, again) {
        val old = page
        val raw = answers(
            old?.let { if (it.date == date) it.raw else List(DAY_ANSWERS) { null } + it.raw.drop(DAY_ANSWERS) },
            { Api.today(ctx, date) }, { Api.stress(ctx, date) }, { Api.hr(ctx, date) },
            { Api.sleep(ctx, date.toString()) },
            { if (date < LocalDate.now()) Api.sleep(ctx, date.plusDays(1).toString()) else JsonNull }, // the night that began on [date] belongs to the next one
            { Api.today(ctx) }, { Api.trends(ctx, "stress_load", 105) },
        )
        page = withContext(Dispatchers.Default) { if (old?.date == date && old.raw == raw && !old.open) old else StressPage(date, raw, System.currentTimeMillis() / 1000.0) }
        done = again
    }
    if (detail) return ResilienceDetail(levelOf(page?.latest)) { detail = false }

    LargeTitleScaffold("Body", subtitle = bodySubtitle(ctx, date), refreshing = refreshing, onRefresh = { again++ }) {
        item { Box(Modifier.padding(bottom = AppSpace.m)) { header() } }
        item { DayPicker(date, scores, "readiness", onChange = onDate) }
        val p = page?.takeIf { it.date == date }
        val d = p?.day
        if (p == null) loading() else if (d == null) loadFailed() else {
            val st = d["stress"].obj()
            item { DayZones(date, p.stress, ZONES.map { (st?.get(it.lowercase()).num() ?: 0.0).roundToInt() * 30 }) }
            val stressed = st?.get("stressed_hours").num()?.let { (it * 60).roundToInt() }
            val restorative = d["inputs"].obj()?.get("restorative_min").num()?.takeIf { it > 0 }
            val mindful = d["breathe"].obj()?.takeIf { (it["today_min"].num() ?: 0.0) > 0 }
            if (stressed != null || restorative != null || mindful != null) item {
                Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                    SectionTitle("Load and recovery")
                    Group {
                        if (stressed != null) {
                            // Today's load is still being counted, so it is not compared yet.
                            val format = { v: Double -> duration(v.roundToInt()) }
                            if (date == LocalDate.now()) Opening({
                                GroupRow("Stress load", trailing = { Text(if (stressed == 0) AnnotatedString(duration(0)) else circa(duration(stressed)), style = AppType.headline) })
                            }) { Note(p.usual?.let { "Usually ${rangeText(it, format)} by the end of the day" } ?: "Learning your usual") }
                            else Opening({ BandRow("Stress load", stressed.toDouble(), duration(stressed), "", p.usual, estimate = stressed > 0, format = format) }) {
                                Note(usualText(null, p.usual, format))
                            }
                        }
                        if (restorative != null) Opening({ GroupRow("Calm and still", trailing = { Text(circa(duration(restorative.roundToInt())), style = AppType.headline) }) }) {
                            Note("Calm heart rate, little movement")
                        }
                        if (mindful != null) GroupRow("Mindful minutes", "${mindful["week_min"].num()?.roundToInt() ?: 0} min this week", value = duration(mindful["today_min"].num()!!.roundToInt()))
                    }
                }
            }
        }
        page?.latest?.let { t -> item { Resilience(t) { detail = true } } }
    }
}

/** The day in one word, then [day] in lanes, or in words why there are none; without it (it did not load) the word comes from the server's [zones], minutes in the order of [ZONES]. */
@Composable
internal fun DayZones(date: LocalDate, day: StressDay?, zones: List<Int>) {
    val minutes = day?.minutes ?: zones
    val read = minutes.sum()
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.xl)) {
        if (read > 0) BodyHero("Stress") {
            Text("Mostly ${ZONES[minutes.indexOf(minutes.max())].lowercase()}", style = AppType.largeTitle)
            // The lanes have the time in each zone at their right end.
            if (day == null) Text("${duration(minutes.max())} of the ${duration(read)} read while awake", style = AppType.subhead, color = AppTheme.colors.secondaryLabel)
        }
        InsetCard {
            if (day != null && read > 0) return@InsetCard Opening(
                "Stress through the day", face = { StressLanes(day, 112.dp, Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l), rest = "") },
            ) {
                if (day.minutes[3] > 0) Note(day.answer)
                Note("Read every 30 minutes while you wear the ring. Sleep is not counted.")
            }
            CardTitle("Stress through the day")
            val modifier = Modifier.padding(AppSpace.l)
            when {
                day == null -> EmptyPlot("Could not load the readings. Pull down to try again.", modifier)
                !day.empty -> EmptyPlot("Read only while you were asleep, which is not counted.", modifier)
                else -> EmptyPlot("${if (date == LocalDate.now()) "No readings yet" else "No readings on this day"}. Stress is read every 30 minutes while you wear the ring.", modifier)
            }
        }
    }
}

@Composable
internal fun StressLanes(day: StressDay, height: Dp, modifier: Modifier = Modifier, rest: String = day.answer) = Plot(
    day.spoken, remember(day, height) { listOf(Panel(height, day.scale) { blocks(day.blocks) }) }, day.ticks, modifier, day.lines, rest, { x, _ -> day.at(x) },
)

private fun levelOf(t: JsonObject?) = LEVELS.indexOfFirst { it.first == (t?.get("resilience") as? JsonPrimitive)?.contentOrNull }

/** `/today.resilience` (14-day, never follows the picker); a tap opens the detail; the Breathe button above it when Breathe can open. */
@Composable
internal fun Resilience(t: JsonObject, onDetail: () -> Unit) {
    val c = AppTheme.colors
    val openBreathe = LocalOpenBreathe.current
    val idx = levelOf(t)
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.xl)) {
        openBreathe?.let { open -> TintButton("Breathe") { open() } }
        Section("Last 14 days") {
            Row(Modifier.clickable(onClick = onDetail), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                    Text("Resilience", style = AppType.body)
                    if (idx < 0) {
                        Text(
                            "Learning · ${(t["baseline_days"] as? JsonPrimitive)?.contentOrNull ?: "?"} days",
                            style = AppType.headline,
                        )
                    } else {
                        Level(idx)
                    }
                }
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight, null,
                    tint = c.secondaryLabel, modifier = Modifier.padding(end = AppSpace.m),
                )
            }
        }
    }
}

/** The level [idx] of [LEVELS] by name, on five steps with both ends named; what it means is written with [meaning] and always said. */
@Composable
private fun Level(idx: Int, meaning: Boolean = false) {
    val c = AppTheme.colors
    val name = LEVELS[idx].first.replaceFirstChar { it.uppercase() }
    Column(
        Modifier.clearAndSetSemantics { contentDescription = "$name, level ${idx + 1} of ${LEVELS.size}. ${LEVELS[idx].second}" },
        verticalArrangement = Arrangement.spacedBy(AppSpace.s),
    ) {
        Text(circa(name, AppType.largeTitle), style = AppType.largeTitle)
        Column(verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
            Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                LEVELS.indices.forEach { i -> Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(if (i <= idx) c.readiness else c.readiness.copy(alpha = 0.2f))) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf(LEVELS.first(), LEVELS.last()).forEach { Text(it.first, style = AppType.tab, color = c.secondaryLabel) }
            }
        }
        if (meaning) Text(LEVELS[idx].second, style = AppType.subhead, color = c.secondaryLabel)
    }
}

/** The last 14 days up to today, with null for a day without a value; null when the answer did not come. */
private fun points(json: JsonElement?, factor: Double = 1.0): List<Pair<LocalDate, Double?>>? {
    val days = (json.obj()?.get("points") as? JsonArray ?: return null).mapNotNull { it.obj() }
        .associate { LocalDate.parse((it["date"] as JsonPrimitive).content) to it["value"].num()?.times(factor) }
    return (13L downTo 0).map { LocalDate.now().minusDays(it) }.map { it to days[it] }
}

@Composable
private fun ResilienceDetail(level: Int, onBack: () -> Unit) {
    BackHandler(enabled = LocalTabShown.current(), onBack = onBack)
    val ctx = LocalContext.current
    // Stress load in minutes and readiness by day, in one object; a null one did not come.
    var got by remember { mutableStateOf<Pair<List<Pair<LocalDate, Double?>>?, List<Pair<LocalDate, Double?>>?>?>(null) }
    var again by remember { mutableIntStateOf(0) }
    var done by remember { mutableIntStateOf(0) }
    LoadWhenShown(again) {
        val (load, ready) = answers(null, { Api.trends(ctx, "stress_load", 14) }, { Api.trends(ctx, "readiness", 14) })
        got = withContext(Dispatchers.Default) { (points(load, 60.0) ?: got?.first) to (points(ready) ?: got?.second) }
        done = again
    }
    val c = AppTheme.colors
    LargeTitleScaffold(
        "Resilience",
        back = onBack, refreshing = done < again, onRefresh = { again++ },
    ) {
        val (l, ready) = got ?: return@LargeTitleScaffold loading()
        if (l == null || ready == null) return@LargeTitleScaffold loadFailed()
        val lv = l.mapNotNull { it.second }
        val rv = ready.mapNotNull { it.second }
        if (lv.size < 5 || rv.size < 5) {
            item {
                InsetCard {
                    Column(Modifier.padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                        Text("Learning · ${minOf(lv.size, rv.size)}/5 days", style = AppType.headline)
                        Text("Resilience needs 5 days of stress load and readiness in the last 14.", style = AppType.subhead, color = c.secondaryLabel)
                    }
                }
            }
            return@LargeTitleScaffold
        }
        if (level >= 0) item { InsetCard { Box(Modifier.padding(AppSpace.l)) { Level(level, meaning = true) } } }
        item { MiniChart("Time stressed each day", l, c.zoneStressed, true) }
        item { MiniChart("Readiness", ready, c.readiness, false) }
        item {
            Text(
                "Resilience compares how much of your day is spent in the stressed zone with how well you recover. Lower stress and higher readiness raise it.",
                style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(horizontal = AppSpace.xs),
            )
        }
    }
}

/** A value per day with its average: minutes as columns ([column]) or a score as dots. */
@Composable
internal fun MiniChart(title: String, pts: List<Pair<LocalDate, Double?>>, color: Color, column: Boolean) {
    val days = remember(pts) { Days(pts) }
    val figure = if (column) { v: Double -> duration(v.roundToInt()) } else ::whole
    InsetCard {
        val average = days.average
        if (average == null) {
            CardTitle(title)
            EmptyPlot("No readings yet", Modifier.padding(AppSpace.l))
        } else Opening(title, face = { Plot(
            days.spoken(title, figure),
            remember(days, column) {
                val height = 140.dp
                val refs = listOf(YLabel(average, "average\n${figure(average)}"))
                listOf(
                    if (column) Panel(height, valueScale(days.values, zero = true, minutes = true, refs = refs, format = figure)) {
                        val most = days.values.indexOf(days.values.filterNotNull().max())
                        columns(days.values, days.today) { i -> days.values[i]?.takeIf { i == most && it > 0 }?.let(figure) }
                    } else Panel(height, valueScale(days.values, refs = refs)) {
                        days(slots(days.values), today = days.today)
                        highLow(slots(days.values), days.today) { figure(it.y!!) }
                    },
                )
            },
            days.ticks, Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l), read = { x, _ -> days.at(x, figure) },
        ) }) { Note(days.measured) }
    }
}

/** The values of [pts] on every date from its first to its last, null where there is none. */
internal class Days(pts: List<Pair<LocalDate, Double?>>) {
    private val first = pts.minOfOrNull { it.first } ?: LocalDate.now()
    val values = pts.toMap().let { by -> List(pts.maxOfOrNull { (it.first.toEpochDay() - first.toEpochDay()).toInt() + 1 } ?: 0) { by[first.plusDays(it.toLong())] } }
    private val known = values.filterNotNull()
    /** As the server averages them (`scoring.baseline`): over the days that have a value. */
    val average = known.takeIf { it.isNotEmpty() }?.average()
    val today = values.lastIndex.takeIf { it >= 0 && first.plusDays(it.toLong()) == LocalDate.now() }
    val ticks = if (values.isEmpty()) emptyList() else dateTicks(first, values.size).let { if (today == null) it else it.dropLast(1) + Tick(slot(today, values.size), "today") }
    // Rounded as shown, so that the word never disagrees with the figures.
    private val usual = usualRange(known.map { it.roundToInt().toDouble() })

    val measured = "${known.size} of ${values.size} days measured"
    fun answer(figure: (Double) -> String) = "Average ${figure(average!!)}, " + if (known.size == values.size) "${values.size} days" else measured
    fun spoken(name: String, figure: (Double) -> String) =
        "$name, ${answer(figure).replaceFirstChar { it.lowercase() }}, lowest ${figure(known.min())}, highest ${figure(known.max())}" + today?.let(values::get)?.let { ", today ${figure(it)}" }.orEmpty()

    fun at(x: Float, figure: (Double) -> String): Reading {
        val i = (x * values.size).toInt().coerceIn(values.indices)
        val word = values[i]?.let { v -> figure(v) + usual?.let { ", " + usualWord(v.roundToInt().toDouble(), it) }.orEmpty() } ?: "nothing measured"
        return Reading(slot(i, values.size), "${first.plusDays(i.toLong()).format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))}, $word")
    }
}
