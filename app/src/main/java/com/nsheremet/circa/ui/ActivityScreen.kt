package com.nsheremet.circa.ui

import android.content.Context
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsBike
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nsheremet.circa.Prefs.lastSyncMs
import com.nsheremet.circa.Prefs.stepGoal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull
private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull

private const val SLOT_S = 300.0

internal data class Hour(val h: Int, val steps: Double, val worn: Boolean)

/** What one load of [date] brought; [rows] is null when `/activity` did not come, [day] when `/today` did not, [steps] when the 30 days did not. */
private data class ActivityPage(
    val date: LocalDate,
    val rows: List<Hour>?,
    val total: Double,
    val kcal: Double,
    val km: Double,
    val day: JsonObject?,
    val workouts: List<JsonObject>,
    val hr: List<Pair<Double, Double>>,
    val steps: List<Pair<Double, Double>>?,
)

/** `/hr?date=` as (epoch s, bpm) in time order, without the reading at the next midnight that the server sends along. */
internal fun hrOf(json: JsonObject?, date: LocalDate): List<Pair<Double, Double>> {
    val end = date.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    return (json?.get("points") as? JsonArray)
        ?.mapNotNull { o -> o.obj()?.let { p -> p["t"].num()?.let { t -> p["bpm"].num()?.let { t to it } } } }
        ?.filter { it.first < end }?.sortedBy { it.first }.orEmpty()
}

private suspend fun loadActivity(ctx: Context, date: LocalDate): ActivityPage = withContext(Dispatchers.Default) {
    val activity = async { Api.activity(ctx, date).obj() }
    val today = async { Api.today(ctx, date).obj() }
    val hr = async { hrOf(Api.hr(ctx, date).obj(), date) }
    val steps = async { Api.trends(ctx, "steps", 30)?.let { trend(it)?.value.orEmpty() } }
    val hours = activity.await()?.let { a -> (a["hours"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty() }
    fun sum(k: String) = hours.orEmpty().sumOf { it[k].num() ?: 0.0 }
    val day = today.await()
    ActivityPage(
        date, hours?.mapNotNull { o -> o["h"].num()?.let { Hour(it.toInt(), o["steps"].num() ?: 0.0, o["worn"].str() == "true") } },
        sum("steps"), sum("calories"), sum("distance_m") / 1000,
        day, (day?.get("workouts") as? JsonArray)?.mapNotNull { it.obj() }.orEmpty(), hr.await(), steps.await(),
    )
}

@Composable
fun ActivityScreen(backend: Boolean?, date: LocalDate = LocalDate.now(), onDate: (LocalDate) -> Unit = {}, linkDate: String? = null, onLinkHandled: () -> Unit = {}) {
    if (backend != true) return NoBackendTab("Activity", backend)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val shown = LocalTabShown.current
    var loaded by remember { mutableStateOf<ActivityPage?>(null) }
    val page = loaded?.takeIf { it.date == date }
    var refresh by remember { mutableIntStateOf(0) }
    var refreshed by remember { mutableIntStateOf(0) } // the [refresh] whose load has ended
    val refreshing = refresh != refreshed && shown()
    LoadWhenShown(date, refresh) {
        val asked = refresh
        val new = loadActivity(ctx, date)
        if (new.rows != null || loaded?.date != date) loaded = new // a failed load keeps what is shown
        refreshed = asked
    }
    var linked by remember { mutableStateOf(false) } // the notification's row still has to open
    // "Was this a workout?" notification: show the day it asks about, read anew, as the guess may be younger than the page.
    LaunchedEffect(linkDate) {
        if (linkDate != null) {
            runCatching { LocalDate.parse(linkDate) }.getOrNull()?.let { linked = true; loaded = null; refresh++; onDate(it) }
            onLinkHandled()
        }
    }
    var removing by remember(date) { mutableStateOf<JsonObject?>(null) }
    var adding by remember(date) { mutableStateOf(false) }
    var moving by remember(date) { mutableStateOf<JsonObject?>(null) } // manual workout in the edit sheet
    var open by remember(date) { mutableStateOf<Double?>(null) } // start of the expanded workout row
    val scores = dayScores("activity", refreshing) // reads the strip again when [refreshing] ends
    // The notification names only the day, so its row opens when that day has a single guess.
    LaunchedEffect(linked, page) {
        if (linked && page != null && page.workouts.isNotEmpty()) { linked = false; open = page.workouts.singleOrNull { it["confirmed"].str() != "true" }?.get("start").num() }
    }

    val c = AppTheme.colors
    val openTrend = LocalOpenTrend.current
    val today = date == LocalDate.now()
    fun relabel(w: JsonObject, kind: String) {
        val start = w["start"].num()?.toLong() ?: return
        scope.launch {
            if (Api.setWorkoutKind(ctx, date, start, kind) != null) refresh++
            else Toast.makeText(ctx, if (kind == "none") "Could not remove the workout" else "Could not save the workout", Toast.LENGTH_SHORT).show()
        }
    }
    val synced = ctx.lastSyncMs.takeIf { DateUtils.isToday(it) }?.let { " · synced ${clock(it / 1000.0)}" }.orEmpty()
    LargeTitleScaffold("Activity", refreshing = refreshing, onRefresh = { refresh++ }, subtitle = date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())) + synced) {
        item { DayPicker(date, scores, "activity") { linked = false; onDate(it) } }
        if (page == null) return@LargeTitleScaffold if (shown()) loading() else Unit
        val rows = page.rows ?: return@LargeTitleScaffold loadFailed()
        val total = page.total
        val day = page.day
        if (total <= 0.0) item {
            InsetCard {
                EmptyState(
                    Icons.Rounded.DirectionsWalk, if (today) "No steps yet today" else "No activity for this day",
                    "Steps are read every hour while you wear the ring.",
                )
            }
        } else {
            item { StepsHero(total, ctx.stepGoal, day) }
            item {
                InsetCard {
                    CardTitle("Through the day", modifier = Modifier.padding(start = AppSpace.l, top = AppSpace.l, end = AppSpace.l))
                    HourlySteps(rows, now = if (today) LocalTime.now().hour else 24)
                }
            }
            item {
                val inactive = inactiveHours(rows, if (today) LocalTime.now().hour else 24)
                Group {
                    FigureRow("Distance", if (page.km > 0) circa("%.1f km".format(page.km)) else null)
                    FigureRow("Calories", if (page.kcal > 0) circa("${whole(page.kcal)} kcal") else null)
                    FigureRow("Inactive hours", inactive?.let { AnnotatedString("$it") }, "Under 50 steps with the ring on, ${clock(LocalTime.of(8, 0))} to ${clock(LocalTime.of(22, 0))}")
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                SectionTitle("Workouts")
                Group {
                    if (day == null) GroupRow("Could not load the workouts", "Pull down to try again.")
                    else if (page.workouts.isEmpty()) GroupRow(if (today) "No workouts yet today" else "No workouts on this day")
                    page.workouts.forEach { w ->
                        val start = w["start"].num()
                        val isOpen = start != null && start == open
                        Column {
                            WorkoutRow(w, isOpen) { open = if (isOpen) null else start }
                            if (isOpen) WorkoutHr(w, page.hr, if (w["manual"].str() == "true") ({ moving = w }) else null, { removing = w }) { relabel(w, it) }
                        }
                    }
                }
                TintButton("Add workout") { adding = true }
            }
        }
        val cardio = day?.get("cardio").obj()
        if (total > 0.0 && cardio != null && (cardio["load"].num() != null || cardio["status"].str() != "ok")) item { CardioLoad(cardio, today) }
        day?.get("motion").obj()?.let { mo -> item { Movement(mo) } }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                SectionTitle("Your pattern", "last 30 days")
                Group { StepsPattern(page.steps) { openTrend("steps") } }
            }
        }
    }
    removing?.let { w ->
        val manual = w["manual"].str() == "true"
        AlertDialog(properties = GlassDialog,
            onDismissRequest = { removing = null },
            containerColor = c.card,
            title = { Text(if (manual) "Remove this workout?" else "Not a workout?") },
            text = { Text("It leaves this day's list.") },
            // "none" drops a detected session and deletes one entered by hand
            confirmButton = { TextButton({ removing = null; relabel(w, "none") }) { Text(if (manual) "Remove" else "Not a workout") } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } },
        )
    }
    if (adding) AddWorkout(date, { adding = false }) { on, start, end, kind ->
        (Api.addWorkout(ctx, on, start, end, kind) != null).also { if (it) { refresh++; adding = false } }
    }
    moving?.let { w ->
        val old = w["start"].num()?.toLong() ?: return@let
        // the sheet's day is the end's: a manual workout is listed on its start day, which the sheet derives
        val endDay = Instant.ofEpochSecond(w["end"].num()?.toLong() ?: old).atZone(ZoneId.systemDefault()).toLocalDate()
        AddWorkout(endDay, { moving = null }, w) { on, start, end, kind ->
            (Api.moveWorkout(ctx, date, old, on, start, end, kind) != null).also {
                if (it) { open = start.toDouble(); refresh++; moving = null }
            }
        }
    }
}

/**
 * Kind, start and end on [date] for a workout the ring missed; an end before the start means it began the evening
 * before, and [save] gets that day. [save] returns false to keep the dialog open. With [edit] (a manual workout,
 * [date] its end's day) the sheet starts from its kind and times.
 */
@Composable
private fun AddWorkout(date: LocalDate, onDismiss: () -> Unit, edit: JsonObject? = null, save: suspend (LocalDate, Long, Long, String) -> Boolean) {
    val c = AppTheme.colors
    val zone = ZoneId.systemDefault()
    val now = remember { LocalTime.now().withSecond(0).withNano(0) }
    fun at(k: String) = edit?.get(k).num()?.let { Instant.ofEpochSecond(it.toLong()).atZone(zone).toLocalTime() }
    var kind by remember { mutableStateOf(edit?.get("kind").str() ?: "ride") }
    var start by remember { mutableStateOf(at("start") ?: now.minusMinutes(30)) }
    var end by remember { mutableStateOf(at("end") ?: now) }
    var picking by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val on = if (end < start) date.minusDays(1) else date
    val s = on.atTime(start).atZone(zone).toEpochSecond()
    val e = date.atTime(end).atZone(zone).toEpochSecond()
    val future = e > Instant.now().epochSecond
    AlertDialog(properties = GlassDialog,
        onDismissRequest = onDismiss, containerColor = c.card,
        title = { Text(if (edit != null) "Edit workout" else "Add a workout") },
        text = {
            Column {
                KINDS.forEach { (k, name) ->
                    PickRow(name, k == kind) { kind = k }
                }
                Hairline()
                listOf("Start" to start, "End" to end).forEach { (name, t) ->
                    Row(Modifier.fillMaxWidth().clickable { picking = name }.padding(vertical = AppSpace.m)) {
                        Text(name, style = AppType.body, modifier = Modifier.weight(1f))
                        Text(clock(t), style = AppType.body, color = c.tint)
                    }
                }
                Text(
                    if (future) "That time has not happened yet."
                    else if (failed) "Couldn't save. It must last 5 minutes to 12 hours, and the server must be reachable."
                    else if (end < start) "It starts the evening before and is listed on that day."
                    else "Heart rate and load show only what the ring measured in that time.",
                    style = AppType.footnote, color = c.secondaryLabel,
                )
                // spelled out with the day and both AM/PM markers: the 12-hour picker makes AM vs PM easy to miss
                Text(
                    "${dayLabel(on)} · ${clock(start)} – ${clock(end)}", style = AppType.subhead, color = c.label,
                    modifier = Modifier.padding(top = AppSpace.m),
                )
            }
        },
        confirmButton = {
            TextButton({ scope.launch { failed = !save(on, s, e, kind) } }, enabled = !future) {
                Text("Save", color = if (future) c.secondaryLabel else c.tint)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = c.tint) } },
    )
    picking?.let { which ->
        TimePickDialog((if (which == "Start") start else end).toString(), { picking = null }) { hhmm ->
            LocalTime.parse(hhmm).let { if (which == "Start") start = it else end = it }
            picking = null
        }
    }
}

/** The step count with the goal in words, and the day's score ring. */
@Composable
private fun StepsHero(total: Double, goal: Int, day: JsonObject?) {
    val c = AppTheme.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = AppSpace.xs), horizontalArrangement = Arrangement.spacedBy(AppSpace.m), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                buildAnnotatedString {
                    append(whole(total))
                    withStyle(AppType.body.toSpanStyle().copy(color = c.secondaryLabel)) { append(" steps") }
                },
                style = AppType.display,
            )
            Text("${(total / goal * 100).roundToInt()}% of your ${"%,d".format(goal)} goal", style = AppType.subhead, color = c.secondaryLabel)
        }
        day?.get("activity").obj()?.get("score").num()?.let { s ->
            val sure = ringState(day?.get("confidence").obj()?.get("activity").str())
            ScoreRing(s.toFloat() / 100f, Modifier.size(96.dp), sure ?: RingState.SOLID, label = "Activity score, ${spokenScore(s.roundToInt(), sure)}") {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(circa(s.roundToInt().toString()), style = AppType.title)
                    Text("Activity", style = AppType.tab, color = c.secondaryLabel)
                }
            }
        }
    }
}

/** Worn hours from 08:00 to 22:00 (the notify rule) under 50 steps, before the unfinished hour [now]; null when the ring was off all that time. */
internal fun inactiveHours(rows: List<Hour>, now: Int): Int? =
    rows.filter { it.counts(now) }.takeIf { it.isNotEmpty() }?.count { it.steps < 50 }

/** Whether the hour can be an inactive one at all. */
private fun Hour.counts(now: Int) = worn && h in 8..21 && h < now

@Composable
private fun FigureRow(title: String, figure: AnnotatedString?, supporting: String? = null) =
    GroupRow(title, supporting, trailing = { Text(figure ?: AnnotatedString("—"), style = AppType.headline) })

/** Title inside a card, with an optional small [note] on the right. */
@Composable
private fun CardTitle(title: String, note: String? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth()) {
        Text(title, style = AppType.headline, modifier = Modifier.weight(1f).alignByBaseline().semantics { heading() })
        if (note != null) Text(note, style = AppType.footnote, color = AppTheme.colors.secondaryLabel, modifier = Modifier.alignByBaseline())
    }
}

/** Steps of the last 30 days as one row: average and usual range; a tap opens them in Trends. */
@Composable
internal fun StepsPattern(t: List<Pair<Double, Double>>?, onOpen: () -> Unit) {
    if (t == null) return GroupRow("Steps", "Could not load the last 30 days. Pull down to try again.")
    if (t.isEmpty()) return GroupRow("Steps", "Not enough data yet. This fills in after a few syncs.")
    val all = t.map { it.second }
    // The average, not today: today's steps are still being counted, so a word about them would mislead.
    BandRow("Steps", all.average(), whole(all.average()), "average", usualRange(all), onClick = onOpen)
}

/** `/today.motion`: the still and moving minutes of the ring's motion log as one bar split in two; nothing when it recorded neither. */
@Composable
internal fun Movement(mo: JsonObject) {
    val c = AppTheme.colors
    val still = mo["still_min"].num() ?: 0.0
    val moving = mo["moving_min"].num() ?: 0.0
    if (still + moving <= 0) return
    fun text(min: Double) = duration((min / 5).roundToInt() * 5)
    InsetCard {
        Column(Modifier.fillMaxWidth().padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            CardTitle("Movement")
            // Each name stands over its own end of the bar; the bar speaks for both.
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("Still" to still, "Moving" to moving).forEach { (label, min) ->
                    Column(horizontalAlignment = if (label == "Still") Alignment.Start else Alignment.End) {
                        Text(label, style = AppType.subhead, color = c.secondaryLabel)
                        Text(circa(text(min)), style = AppType.title)
                    }
                }
            }
            val split = (still / (still + moving)).toFloat()
            Plot("Still about ${text(still)}, moving about ${text(moving)}", listOf(Panel(20.dp, Scale(above = false, under = false)) {
                blocks(listOf(Block(0f, split, Tone.PALE), Block(split, 1f, Tone.PRIMARY)).filter { it.to > it.from })
            }), emptyList())
            Text(
                "Your waking time, as far as the ring's motion log covers it. Moving means your hand was moving, not steps.",
                style = AppType.footnote, color = c.secondaryLabel,
            )
        }
    }
}

private val ZONES = listOf("Easy", "Light", "Moderate", "Hard", "Max")
private val COACH = mapOf(
    "recovered" to "Recovered — room for a bigger day.",
    "steady" to "Steady — a normal day keeps you balanced.",
    "easy" to "Take it easy — recovery first.",
)

/** `/today.cardio`: load on the day's target band, zone minutes; tap → five zone rows. */
@Composable
internal fun CardioLoad(cd: JsonObject, today: Boolean) {
    val c = AppTheme.colors
    var open by remember { mutableStateOf(false) }
    val status = cd["status"].str()
    val load = cd["load"].num()
    val t = cd["target"].obj()
    val lo = t?.get("lo").num()
    val hi = t?.get("hi").num()
    val minutes = (cd["minutes"] as? JsonArray)?.map { it.num()?.roundToInt() ?: 0 }
    // A real 0 (UX4): heart rate never reached zone 1, so two zeros would read as a fault.
    val below = load?.roundToInt() == 0 && minutes != null && minutes.all { it == 0 }
    val target = if (lo != null && hi != null) lo..hi else null
    InsetCard {
        Column(Modifier.fillMaxWidth().padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            CardTitle("Cardio load", target?.let { "target ${rangeText(it)}" })
            if (status == "needs_age") {
                Text("Set your birth year in Settings to get heart-rate zones.", style = AppType.subhead, color = c.secondaryLabel)
                return@Column
            }
            // Rounded as shown, so that the word never disagrees with the figures beside it.
            val shown = load?.roundToInt()?.toDouble()
            val word = if (below) "Below your zones ${if (today) "today" else "that day"}"
                else if (shown != null && target != null) usualWord(shown, target).replace("usual", "target").replaceFirstChar { it.uppercase() } else null
            val spoken = if (shown == null) "No load yet" else "Load ${whole(shown)}" +
                target?.let { ", ${usualWord(shown, it).removeSuffix(" your usual")} your target of ${rangeText(it).replace("–", " to ")}" }.orEmpty() +
                if (below) ". $word" else ""
            Row(
                Modifier.clearAndSetSemantics { contentDescription = spoken },
                horizontalArrangement = Arrangement.spacedBy(AppSpace.l), verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!below) Text(shown?.let(::whole) ?: "—", style = AppType.largeTitle)
                Column(Modifier.weight(1f)) {
                    if (word != null) Text(word, style = AppType.headline)
                    if (target != null) UsualBand(shown, target, Modifier.fillMaxWidth(), limits = ::whole)
                }
            }
            if (status == "learning") Text("Learning your usual load · ${cd["days"].num()?.roundToInt() ?: 0}/5 days", style = AppType.subhead, color = c.secondaryLabel)
            if (target != null) COACH[t?.get("band").str()]?.let { Text(it, style = AppType.subhead, color = c.secondaryLabel) }
        }
        if (status == "needs_age" || minutes == null) return@InsetCard
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.heightIn(min = 48.dp).padding(horizontal = AppSpace.l, vertical = AppSpace.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${minutes.sum()} min in heart-rate zones", style = AppType.subhead, modifier = Modifier.weight(1f))
            ExpandChevron(open)
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.m)) {
                minutes.forEachIndexed { i, m ->
                    Column(Modifier.clearAndSetSemantics { contentDescription = "Zone ${i + 1}, ${ZONES[i]}, ${duration(m)}" }, verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                        Row {
                            Text("Zone ${i + 1} · ${ZONES[i]}", style = AppType.subhead, modifier = Modifier.weight(1f))
                            Text(duration(m), style = AppType.subhead, fontWeight = FontWeight.SemiBold)
                        }
                        if (m > 0) Box(Modifier.fillMaxWidth(m.toFloat() / minutes.max()).height(8.dp).background(c.tint, CircleShape))
                    }
                }
                Text(
                    "Zones are estimated from your age and resting heart rate. Each 5 minutes adds half its zone number to the load.",
                    style = AppType.footnote, color = c.secondaryLabel,
                )
            }
        }
    }
}

/**
 * Steps by hour from zero, with only the best hour named. A hollow square is an hour that counts as inactive before the unfinished hour
 * [now] (24 for a past day), a dashed baseline one with the ring off. Hours still to come stay empty.
 */
@Composable
internal fun HourlySteps(rows: List<Hour>, height: Dp = 128.dp, now: Int = 24) {
    val pad = Modifier.padding(AppSpace.l)
    val most = rows.maxByOrNull { it.steps }?.takeIf { it.steps > 0 }
        ?: return EmptyPlot(if (rows.any { it.worn }) "No steps yet" else "No readings yet", pad)
    val byHour = rows.associateBy { it.h }
    fun Hour?.known() = this != null && (worn || steps > 0)
    // Today the last hours may only wait for a sync, so they are left empty and not called "ring off".
    val end = if (now < 24) rows.last { it.known() }.h else 23
    val values = (0..end).map { h -> byHour[h]?.takeIf { it.known() }?.steps }
    val inactive = rows.filter { it.counts(now) && it.steps < 50 }.map { it.h }
    val top = maxOf(500.0, most.steps)
    val round = 10.0.pow(floor(log10(top))).let { floor(top / it) * it }
    fun hour(h: Int) = if (is24h) "%02d:00".format(h) else clockHour(h)
    val hours = "${inactive.size} inactive ${if (inactive.size == 1) "hour" else "hours"}"
    Plot(
        "Most steps at ${hour(most.h)}, ${whole(most.steps)}; $hours",
        listOf(Panel(height, Scale(0.0, top, listOf(0.0, round).map { YLabel(it, whole(it)) }, grid = true, under = false)) {
            columns(values, most.h, slots = 24) { if (it == most.h) "${whole(most.steps)} at ${hour(it)}" else null }
            // The kit's thin dashes are lost on the gridline at 0, so they are drawn stronger.
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
            values.forEachIndexed { h, v ->
                if (v == null) drawLine(colors.outline, Offset(x(h / 24f), area.bottom), Offset(x((h + 1) / 24f), area.bottom), 2.5.dp.toPx(), pathEffect = dash)
            }
            val side = 6.dp.toPx()
            inactive.forEach { drawRect(colors.outline, Offset(x(slot(it, 24)) - side / 2, area.bottom - side), Size(side, side), style = Stroke(1.5.dp.toPx())) }
        }),
        DayTicks, pad,
        rest = listOfNotNull(if (inactive.isEmpty()) null else "□ $hours", if (null in values) "dashed: ring off" else null).joinToString(" · "),
        read = { x, _ ->
            val h = (x * 24).toInt().coerceAtMost(23)
            val said = if (h > end) null else values[h]?.let { "${whole(it)} steps" + if (h in inactive) ", inactive" else "" } ?: "ring off"
            said?.let { Reading(slot(h, 24), "${hour(h)}–${hour(h + 1)} · $it") }
        },
    )
}

private val KINDS = listOf("walk" to "Walk", "ride" to "Ride", "workout" to "Workout")

/** "Walk · 42 min" / average bpm, then "2:10–2:52 PM · max 141 · load 6", " · guessed" until the user confirms the kind; load 0 and "added by you" are in [WorkoutHr]. */
@Composable
private fun WorkoutRow(w: JsonObject, open: Boolean, onClick: () -> Unit) {
    val c = AppTheme.colors
    val kind = w["kind"].str()
    val icon = when (kind) { "walk" -> Icons.Rounded.DirectionsWalk; "ride" -> Icons.Rounded.DirectionsBike; else -> Icons.Rounded.FitnessCenter }
    val a = clock(w["start"].num() ?: 0.0)
    val b = clock(w["end"].num() ?: 0.0)
    // "2:10–2:52 PM": drop the start's AM/PM when both share it.
    val span = (if (!a.last().isDigit() && a.takeLast(3) == b.takeLast(3)) a.dropLast(3) else a) + "–" + b
    // A workout entered by hand has bpm / load only where the ring measured something.
    val detail = listOfNotNull(
        span, w["max_bpm"].num()?.let { "max ${it.roundToInt()}" }, w["load"].num()?.roundToInt()?.takeIf { it > 0 }?.let { "load $it" },
        if (w["manual"].str() == "true") null else if (w["confirmed"].str() != "true") "guessed" else if (w["phone"].str() == "true") "noticed by your phone" else null,  // a phone ride the ring did not see is a guess
    ).joinToString(" · ")
    GroupRow(
        "${KINDS.firstOrNull { it.first == kind }?.second ?: "Workout"} · ${duration(w["minutes"].num()?.roundToInt() ?: 0)}", detail, icon,
        trailing = {
            w["avg_bpm"].num()?.let {
                Column(horizontalAlignment = Alignment.End) {
                    Text("${it.roundToInt()} bpm", style = AppType.headline)
                    Text("average", style = AppType.footnote, color = c.secondaryLabel)
                }
            }
            ExpandChevron(open)
        },
        onClick = onClick,
    )
}

/** The readings of [hr] from [s] until [e] as a line that breaks where one of the ring's 5-minute readings is missing. */
internal fun workoutLine(hr: List<Pair<Double, Double>>, s: Double, e: Double): List<At> {
    val inside = hr.filter { it.first >= s && it.first < e && it.second > 0 }
    fun x(t: Double) = ((t - s) / (e - s)).toFloat()
    return inside.flatMapIndexed { i, (t, bpm) ->
        val gap = i > 0 && t - inside[i - 1].first > SLOT_S * 1.5
        listOfNotNull(if (gap) At(x(t), null) else null, At(x(t), bpm))
    }
}

/** Open workout row: the day's heart rate inside [start, end], then what it was, and its times when it was entered by hand ([onEdit]). */
@Composable
internal fun WorkoutHr(w: JsonObject, hr: List<Pair<Double, Double>>, onEdit: (() -> Unit)?, onRemove: () -> Unit, onRelabel: (String) -> Unit) {
    val c = AppTheme.colors
    val s = w["start"].num() ?: return
    val e = w["end"].num() ?: return
    val points = remember(hr, s, e) { workoutLine(hr, s, e) }
    val measured = points.mapNotNull { it.y }
    // The server gives no average for a session with a low heart rate, though the ring measured one.
    val avg = (w["avg_bpm"].num() ?: measured.takeIf { it.isNotEmpty() }?.average())?.roundToInt()
    val max = (w["max_bpm"].num() ?: measured.maxOrNull())?.roundToInt()
    val name = (KINDS.firstOrNull { it.first == w["kind"].str() }?.second ?: "Workout").lowercase()
    Column(Modifier.padding(bottom = AppSpace.l)) {
        Text(
            if (avg != null) "Heart rate during this $name: avg $avg · max $max bpm" else "The ring recorded no heart rate during this $name.",
            style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(horizontal = AppSpace.l),
        )
        // what the row leaves out: any load (0 too) and who entered it
        val more = listOfNotNull(w["load"].num()?.let { "Load ${it.roundToInt()}" }, if (w["manual"].str() == "true") "Added by you" else null)
        if (more.isNotEmpty()) Text(more.joinToString(" · "), style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(horizontal = AppSpace.l))
        if (measured.isNotEmpty()) Plot(
            "Heart rate during this $name, average $avg, highest $max",
            // No gridlines: the average and the highest value name the heights. 5 bpm of room keeps an even line in the middle.
            listOf(Panel(96.dp, Scale(minOf(measured.min(), avg!!.toDouble()) - 5, maxOf(measured.max(), avg.toDouble()) + 5, refs = listOf(YLabel(avg.toDouble(), "average\n$avg")), under = false)) {
                line(points)
                points.filter { it.y != null }.maxBy { it.y!! }.let { label("highest ${whole(it.y!!)}", x(it.x), y(it.y)) }
            }),
            listOf(Tick(0f, clock(s)), Tick(1f, clock(e))), Modifier.padding(horizontal = AppSpace.l, vertical = AppSpace.s),
            read = { x, _ -> nearest(points, x)?.let { Reading(points[it].x, "${clock(s + points[it].x * (e - s))} · ${whole(points[it].y!!)} bpm") } },
        ) else if (avg != null) EmptyPlot("No readings to draw for this $name", Modifier.padding(horizontal = AppSpace.l, vertical = AppSpace.s))
        Text("What was this?", style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.l, top = AppSpace.s, end = AppSpace.l))
        FlowRow(Modifier.padding(horizontal = AppSpace.l), horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            // A guess stands unselected until a tap confirms it.
            KINDS.forEach { (k, label) -> Chip(label, w["confirmed"].str() == "true" && w["kind"].str() == k, { onRelabel(k) }) }
            Chip(if (w["manual"].str() == "true") "Remove" else "Not a workout", false, onRemove)
        }
        if (onEdit != null) TintButton("Edit", Modifier.padding(start = AppSpace.l, top = AppSpace.s, end = AppSpace.l)) { onEdit() }
    }
}
