package com.nsheremet.circa.ui

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.DirectionsBike
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.nsheremet.circa.Prefs.lastSyncMs
import com.nsheremet.circa.Prefs.stepGoal
import kotlinx.coroutines.launch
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
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.floor
import kotlin.math.ceil
import kotlin.math.roundToInt

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull
private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull

private const val SLOT_S = 300.0

internal class Hour(val h: Int, val steps: Double, val worn: Boolean)

@Composable
fun ActivityScreen(backend: Boolean?, date: LocalDate = LocalDate.now(), onDate: (LocalDate) -> Unit = {}, linkDate: String? = null, onLinkHandled: () -> Unit = {}) {
    if (backend != true) return NoBackendTab("Activity", backend)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var linked by remember { mutableStateOf(false) } // the notification's row still has to open
    // "Was this a workout?" notification: show the day it asks about.
    LaunchedEffect(linkDate) {
        if (linkDate != null) { runCatching { LocalDate.parse(linkDate) }.getOrNull()?.let { linked = true; onDate(it) }; onLinkHandled() }
    }
    var hours by remember { mutableStateOf<List<JsonObject>?>(null) }
    var day by remember { mutableStateOf<JsonObject?>(null) }
    var hr by remember { mutableStateOf<List<Pair<Double, Double>>>(emptyList()) }
    var workouts by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var steps by remember { mutableStateOf<Trend?>(null) }
    var removing by remember { mutableStateOf<JsonObject?>(null) }
    var adding by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<JsonObject?>(null) } // manual workout in the edit sheet
    var open by remember { mutableStateOf<Double?>(null) } // start of the expanded workout row
    var refreshing by remember { mutableStateOf(false) }
    val scores = dayScores("activity", refreshing)
    suspend fun loadDay() {
        Api.activity(ctx, date).obj()?.let { a -> hours = (a["hours"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty() }
        Api.today(ctx, date).obj()?.let { d ->
            day = d
            workouts = (d["workouts"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
        }
        Api.hr(ctx, date).obj()?.let { h ->
            hr = (h["points"] as? JsonArray)
                ?.mapNotNull { o -> o.obj()?.let { p -> p["t"].num()?.let { t -> p["bpm"].num()?.let { t to it } } } }
                ?.sortedBy { it.first }.orEmpty()
        }
    }
    suspend fun load() { trend(Api.trends(ctx, "steps", 30))?.let { steps = it } }
    LaunchedEffect(Unit) { load() }
    LaunchedEffect(date) { open = null; hours = null; day = null; workouts = emptyList(); hr = emptyList(); loadDay() }
    // The notification names only the day, so its row opens when that day has a single guess.
    LaunchedEffect(linked, workouts) {
        if (linked && workouts.isNotEmpty()) { linked = false; open = workouts.singleOrNull { it["confirmed"].str() != "true" }?.get("start").num() }
    }
    // A day with a workout gets its journal entry once: POST /journal replaces the day's row (the backend's auto row would turn
    // manual), so read the journal window holding the day first.
    LaunchedEffect(workouts) {
        if (workouts.isEmpty()) return@LaunchedEffect
        val d = date.toString()
        val entries = Api.journal(ctx, ChronoUnit.DAYS.between(date, LocalDate.now()).toInt() + 1).obj()?.get("entries") as? JsonArray ?: return@LaunchedEffect
        if (entries.none { e -> e.obj()?.let { it["date"].str() == d && it["kind"].str() == "workout" } == true }) Api.addJournal(ctx, d, "workout")
    }

    val c = AppTheme.colors
    val openTrend = LocalOpenTrend.current
    val today = date == LocalDate.now()
    fun relabel(w: JsonObject, kind: String) {
        val start = w["start"].num()?.toLong() ?: return
        scope.launch {
            (Api.setWorkoutKind(ctx, date, start, kind)?.get("workouts") as? JsonArray)?.let { a -> workouts = a.mapNotNull { it.obj() } }
        }
    }
    val synced = ctx.lastSyncMs.takeIf { DateUtils.isToday(it) }?.let { " · synced ${clock(it / 1000.0)}" }.orEmpty()
    LargeTitleScaffold("Activity", refreshing = refreshing, onRefresh = {
        scope.launch { refreshing = true; try { load(); loadDay() } finally { refreshing = false } }
    }, subtitle = date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())) + synced) {
        item { DayPicker(date, scores, "activity") { linked = false; onDate(it) } }
        val hs = hours ?: return@LargeTitleScaffold
        val total = hs.sumOf { it["steps"].num() ?: 0.0 }
        val rows = hs.mapNotNull { o -> o["h"].num()?.let { Hour(it.toInt(), o["steps"].num() ?: 0.0, o["worn"].str() == "true") } }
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
                    val most = rows.maxByOrNull { it.steps }
                    Box(Modifier.semantics { if (most != null) contentDescription = "Steps by hour, most at ${clock(LocalTime.of(most.h, 0))}: ${whole(most.steps)}" }) { HourlySteps(rows) }
                }
            }
            item {
                val kcal = hs.sumOf { it["calories"].num() ?: 0.0 }
                val km = hs.sumOf { it["distance_m"].num() ?: 0.0 } / 1000
                val inactive = inactiveHours(rows, if (today) LocalTime.now().hour else 24)
                Group {
                    FigureRow("Distance", if (km > 0) circa("%.1f km".format(km)) else null)
                    FigureRow("Calories", if (kcal > 0) circa("${whole(kcal)} kcal") else null)
                    FigureRow("Inactive hours", inactive?.let { AnnotatedString("$it") }, "Under 50 steps with the ring on, ${clock(LocalTime.of(8, 0))} to ${clock(LocalTime.of(22, 0))}")
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                SectionTitle("Workouts")
                Group {
                    if (day != null && workouts.isEmpty()) GroupRow(if (today) "No workouts yet today" else "No workouts on this day")
                    workouts.forEach { w ->
                        val start = w["start"].num()
                        val isOpen = start != null && start == open
                        Column {
                            WorkoutRow(w, isOpen) { open = if (isOpen) null else start }
                            if (isOpen) WorkoutHr(w, hr, if (w["manual"].str() == "true") ({ moving = w }) else null, { removing = w }) { relabel(w, it) }
                        }
                    }
                }
                TintButton("Add workout") { adding = true }
            }
        }
        val cardio = day?.get("cardio").obj()
        if (total > 0.0 && cardio != null && (cardio["load"].num() != null || cardio["status"].str() != "ok")) item { CardioLoad(cardio, today) }
        day?.get("motion").obj()?.let { mo -> item { Movement(mo, today) } }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                SectionTitle("Your pattern", "last 30 days")
                Group { StepsPattern(steps) { openTrend("steps") } }
            }
        }
    }
    removing?.let { w ->
        val manual = w["manual"].str() == "true"
        AlertDialog(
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
        val a = Api.addWorkout(ctx, on, start, end, kind)?.get("workouts") as? JsonArray
        // the reply lists the start day's workouts: not the shown day's when the start is the evening before
        if (a != null) { if (on == date) workouts = a.mapNotNull { it.obj() }; adding = false }
        a != null
    }
    moving?.let { w ->
        val old = w["start"].num()?.toLong() ?: return@let
        // the sheet's day is the end's: a manual workout is listed on its start day, which the sheet derives
        val endDay = Instant.ofEpochSecond(w["end"].num()?.toLong() ?: old).atZone(ZoneId.systemDefault()).toLocalDate()
        AddWorkout(endDay, { moving = null }, w) { on, start, end, kind ->
            val a = Api.moveWorkout(ctx, date, old, on, start, end, kind)?.get("workouts") as? JsonArray
            if (a != null) {
                if (on == date) { workouts = a.mapNotNull { it.obj() }; open = start.toDouble() } else loadDay() // it left the shown day
                moving = null
            }
            a != null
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
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = c.card,
        title = { Text(if (edit != null) "Edit workout" else "Add a workout") },
        text = {
            Column {
                KINDS.forEach { (k, name) ->
                    Text(
                        name + if (k == kind) "  ✓" else "", style = AppType.body, color = if (k == kind) c.tint else c.label,
                        modifier = Modifier.fillMaxWidth().clickable { kind = k }.padding(vertical = AppSpace.m),
                    )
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
    rows.filter { it.worn && it.h in 8..21 && it.h < now }.takeIf { it.isNotEmpty() }?.count { it.steps < 50 }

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

/** Steps of the last 30 days as one row: average, usual range and a sparkline; a tap opens them in Trends. */
@Composable
private fun StepsPattern(t: Trend?, onOpen: () -> Unit) {
    if (t == null || t.value.isEmpty()) return GroupRow("Steps", "Not enough data yet. This fills in after a few syncs.")
    val c = AppTheme.colors
    // The range alone: today's steps are still being counted, so a word about them would mislead.
    val usual = usualRange(t.value.map { it.second })
    val byX = t.value.toMap()
    GroupRow("Steps", usual?.let { "Usual ${rangeText(it)}" } ?: "Learning your usual", onClick = onOpen, trailing = {
        Column(horizontalAlignment = Alignment.End) {
            Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                Text(whole(t.value.map { it.second }.average()), style = AppType.headline, modifier = Modifier.alignByBaseline())
                Text("average", style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.alignByBaseline())
            }
            Sparkline((0..t.value.last().first.toInt()).map { byX[it.toDouble()] }, usual)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.secondaryLabel)
    })
}

/** `/today.motion`: the ring's motion log, still / moving minutes and one piece of the strip per 10-minute slot of the day. */
@Composable
private fun Movement(mo: JsonObject, today: Boolean) {
    val c = AppTheme.colors
    val strip = mo["strip"].str().orEmpty()
    InsetCard {
        Column(Modifier.fillMaxWidth().padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            CardTitle("Movement")
            Row {
                listOf("Still" to "still_min", "Moving" to "moving_min").forEach { (label, k) ->
                    Column(Modifier.weight(1f)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (k == "still_min") Box(Modifier.size(14.dp, 4.dp).background(c.zoneRelaxed)) else Box(Modifier.size(6.dp, 12.dp).background(c.tint))
                            Text(label, style = AppType.subhead, color = c.secondaryLabel)
                        }
                        Text(circa(duration(((mo[k].num() ?: 0.0) / 5).roundToInt() * 5)), style = AppType.title)
                    }
                }
            }
            Canvas(Modifier.fillMaxWidth().height(16.dp).semantics { contentDescription = "Still and moving from midnight to midnight; a thin line where the ring recorded nothing" }) {
                val slots = maxOf(144, strip.length) // a full day (150 on a DST fall-back day); today's strip stops at now
                fun x(i: Int) = floor(size.width * i / slots) // whole pixels, so that neighbours leave no seam
                fun bar(from: Float, to: Float, thick: Float, color: Color) = drawRect(color, Offset(from, (size.height - thick) / 2), Size(to - from, thick))
                bar(0f, size.width, 2.dp.toPx(), c.separator)
                strip.forEachIndexed { i, ch ->
                    if (ch == 'm') bar(x(i), x(i + 1), 12.dp.toPx(), c.tint) else if (ch == 's') bar(x(i), x(i + 1), 4.dp.toPx(), c.zoneRelaxed)
                }
                if (today) Offset(x(strip.length).coerceIn(7.dp.toPx(), size.width - 7.dp.toPx()), size.height / 2).let {
                    drawCircle(c.card, 7.dp.toPx(), it)
                    drawCircle(c.tint, 4.5.dp.toPx(), it)
                }
            }
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("00", "06", "12", "18", "24").forEach { Text(it, style = AppType.tab, color = c.secondaryLabel) }
            }
            Text("From the ring's motion log. Moving means your hand was moving, not steps.", style = AppType.footnote, color = c.secondaryLabel)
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
private fun CardioLoad(cd: JsonObject, today: Boolean) {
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
            Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.l), verticalAlignment = Alignment.CenterVertically) {
                if (!below) Text(shown?.let(::whole) ?: "—", style = AppType.largeTitle)
                Column(Modifier.weight(1f)) {
                    if (word != null) Text(word, style = AppType.headline)
                    if (target != null) UsualBand(shown, target, Modifier.fillMaxWidth())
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
                    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                        Row {
                            Text("Zone ${i + 1} · ${ZONES[i]}", style = AppType.subhead, modifier = Modifier.weight(1f))
                            Text(duration(m), style = AppType.subhead, fontWeight = FontWeight.SemiBold)
                        }
                        if (m > 0) Box(Modifier.fillMaxWidth(m.toFloat() / minutes.max()).height(8.dp).background(c.tint.copy(alpha = 0.35f + 0.1625f * i), CircleShape))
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

/** 24 hourly step columns (Stress's ThroughTheDay style); a ring-off hour is a short muted stub, not an empty gap. */
@Composable
internal fun HourlySteps(rows: List<Hour>, height: Dp = 160.dp) {
    val c = AppTheme.colors
    val peak = rows.maxOfOrNull { it.steps } ?: 0.0
    val step = if (peak > 2000) 1000.0 else if (peak > 1000) 500.0 else 250.0
    val top = ceil(maxOf(500.0, peak) / step) * step
    val byX = rows.associateBy { it.h.toDouble() }
    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(rows) {
        producer.runTransaction {
            columnSeries { series(rows.map { it.h }, rows.map { if (it.worn) it.steps else maxOf(it.steps, top * 0.04) }) }
        }
    }
    val shape = CorneredShape.rounded(topLeftPercent = 30, topRightPercent = 30)
    val worn = rememberLineComponent(fill = fill(c.activity), thickness = 8.dp, shape = shape)
    val off = rememberLineComponent(fill = fill(c.secondaryLabel.copy(alpha = 0.35f)), thickness = 8.dp, shape = shape)
    val layer = rememberColumnCartesianLayer(
        object : ColumnCartesianLayer.ColumnProvider {
            override fun getColumn(entry: ColumnCartesianLayerModel.Entry, seriesIndex: Int, extraStore: ExtraStore) =
                if (byX[entry.x]?.worn != false) worn else off
            override fun getWidestSeriesColumn(seriesIndex: Int, extraStore: ExtraStore) = worn
        },
        columnCollectionSpacing = 2.dp,
        rangeProvider = CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = 23.0, minY = 0.0, maxY = top),
    )
    fun hour(x: Double) = clock(LocalTime.of(x.toInt(), 0)).replace(":00 ", " ")
    ScrubChartHost(
        rememberCartesianChart(
            layer,
            startAxis = startAxis(step),
            bottomAxis = bottomAxis(CartesianValueFormatter { _, x, _ -> hour(x) }, 6),
            marker = rememberScrubMarker(c.activity) { x ->
                byX[x]?.let { "${it.steps.roundToInt()} steps · ${hour(x)}" + if (it.worn) "" else " · not worn" } ?: "—"
            },
        ),
        producer, height,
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

/** Open workout row: the day's heart rate inside [start, end], then what it was, and its times when it was entered by hand ([onEdit]). */
@Composable
private fun WorkoutHr(w: JsonObject, hr: List<Pair<Double, Double>>, onEdit: (() -> Unit)?, onRemove: () -> Unit, onRelabel: (String) -> Unit) {
    val c = AppTheme.colors
    val s = w["start"].num() ?: return
    val e = w["end"].num() ?: return
    val xy = hr.filter { it.first in s..e && it.second > 0 }.associate { floor((it.first - s) / SLOT_S) to it.second }.toList() // snapped: see HeartScreen
    val name = (KINDS.firstOrNull { it.first == w["kind"].str() }?.second ?: "Workout").lowercase()
    Column(Modifier.padding(bottom = AppSpace.l)) {
        Text(
            w["avg_bpm"].num()?.let { "Heart rate during this $name: avg ${it.roundToInt()} · max ${w["max_bpm"].num()?.roundToInt()} bpm" }
                ?: "The ring recorded no heart rate during this $name.",
            style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(horizontal = AppSpace.l),
        )
        // what the row leaves out: any load (0 too) and who entered it
        val more = listOfNotNull(w["load"].num()?.let { "Load ${it.roundToInt()}" }, if (w["manual"].str() == "true") "Added by you" else null)
        if (more.isNotEmpty()) Text(more.joinToString(" · "), style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(horizontal = AppSpace.l))
        if (xy.isNotEmpty()) {
            val byX = xy.toMap()
            val slots = (e - s) / SLOT_S
            Chart(
                listOf(xy), c.heart, maxOf(1, (slots / 3).toInt()), 0, x = 0.0..slots, height = 120.dp,
                marker = { x -> "${byX[x]?.roundToInt()} bpm · ${clock(s + x * SLOT_S)}" },
            ) { x -> clock(s + x * SLOT_S) }
        }
        Text("What was this?", style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.l, top = AppSpace.s, end = AppSpace.l))
        FlowRow(Modifier.padding(horizontal = AppSpace.l), horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            // A guess stands unselected until a tap confirms it.
            KINDS.forEach { (k, label) -> Chip(label, w["confirmed"].str() == "true" && w["kind"].str() == k, { onRelabel(k) }) }
            Chip(if (w["manual"].str() == "true") "Remove" else "Not a workout", false, onRemove)
        }
        if (onEdit != null) TintButton("Edit", Modifier.padding(start = AppSpace.l, top = AppSpace.s, end = AppSpace.l)) { onEdit() }
    }
}
