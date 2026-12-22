package com.nsheremet.circa.ui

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.fill
import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.core.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.core.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.core.cartesian.data.columnSeries
import com.patrykandpatrick.vico.core.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.core.common.shape.CorneredShape
import com.nsheremet.circa.Prefs.sleepNeedHours
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.LocalDate
import java.time.format.TextStyle as DayStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull

internal class Seg(val startS: Double, val endS: Double, val stage: Int)
internal class HrPt(val t: Double, val bpm: Double)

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

@Composable
fun SleepScreen(backend: Boolean?, date: LocalDate = LocalDate.now(), onDate: (LocalDate) -> Unit = {}) {
    if (backend != true) return NoBackendTab("Sleep", backend)
    val ctx = LocalContext.current
    var data by remember { mutableStateOf<JsonObject?>(null) }
    var trend by remember { mutableStateOf<List<Pair<String, Double?>>?>(null) }
    var week by remember { mutableStateOf<List<Pair<LocalDate, JsonObject?>>>(emptyList()) }
    val producer = remember { CartesianChartModelProducer() }
    val need = remember { ctx.sleepNeedHours }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val scores = dayScores("sleep", refreshing)
    suspend fun load() {
        val days = (6 downTo 0).map { date.minusDays(it.toLong()) }
        val all = coroutineScope { days.map { day -> async { Api.sleep(ctx, day.toString()).obj() } }.awaitAll() }
        if (all.all { it == null }) return // failed load: keep what is shown
        week = days.zip(all.map { it?.get("session").obj() })
        all.last()?.let { data = it }
        val t = week.map { (day, s) -> day.toString() to s?.get("total_min").num() }
        trend = t
        producer.runTransaction { columnSeries { series(t.map { (it.second ?: 0.0) / 60 }) } }
    }
    LaunchedEffect(date) { data = null; week = emptyList(); trend = null; load() }
    var editing by remember { mutableStateOf(false) }

    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    LargeTitleScaffold("Sleep", action = {
        Box(
            Modifier.heightIn(min = 44.dp).clip(CircleShape).clickable(role = Role.Button) { haptic.tick(); editing = true }.padding(horizontal = AppSpace.s),
            contentAlignment = Alignment.Center,
        ) { Text("Edit", style = AppType.body, color = c.tint) }
    }, refreshing = refreshing, onRefresh = {
        scope.launch { refreshing = true; try { load() } finally { refreshing = false } }
    }) {
        item { DayPicker(date, scores, "sleep", onChange = onDate) }
        val d = data ?: return@LargeTitleScaffold
        val ses = d["session"].obj()
        // Under 30 min the clock is steady and the card has nothing to say.
        val shifted = d["jetlag"].obj()?.takeIf { abs(it["delta_min"].num()?.roundToInt() ?: 0) >= 30 }
        if (ses == null) {
            item {
                InsetCard {
                    if (date == LocalDate.now()) EmptyState(Icons.Rounded.Bedtime, "No sleep recorded", "Wear the ring to bed; last night appears after the morning sync. Or add it yourself with Edit.")
                    else EmptyState(Icons.Rounded.Bedtime, "No sleep recorded for this night", "Wear the ring to bed and sync in the morning. Or add it yourself with Edit.")
                }
            }
            shifted?.let { j -> item { BodyClock(j) } }
        } else {
            val startS = ses["start"].num() ?: 0.0
            val endS = ses["end"].num() ?: startS
            val total = ses["total_min"].num() ?: 0.0
            val awake = ses["awake_min"].num() ?: 0.0
            val rem = ses["rem_min"].num() ?: 0.0
            val deep = ses["deep_min"].num() ?: 0.0
            val score = d["score"].num()
            val naps = (d["naps"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
            val napMin = naps.sumOf { it["total_min"].num() ?: 0.0 }
            val hr = (d["hr"] as? JsonArray)?.mapNotNull { it.obj()?.hrPt() }.orEmpty()
            val phoneMin = d["phone_min"].num()?.roundToInt() ?: 0
            val edited = (d["edited"] as? JsonPrimitive)?.contentOrNull == "true"
            item {
                InsetCard {
                    Row(
                        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(c.nightTop, c.nightBottom))).padding(AppSpace.l),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Time asleep", style = AppType.subhead, color = c.secondaryLabel)
                            Text(
                                buildAnnotatedString {
                                    val unit = SpanStyle(fontSize = 17.sp, color = c.secondaryLabel)
                                    append((total / 60).toInt().toString()); withStyle(unit) { append(" h ") }
                                    append((total % 60).roundToInt().toString()); withStyle(unit) { append(" min") }
                                },
                                style = AppType.largeTitle,
                            )
                            Text("${clock(startS)} – ${clock(endS)}", style = AppType.subhead, color = c.secondaryLabel)
                            if (edited) Text("Edited by you", style = AppType.footnote, color = c.secondaryLabel)
                            if (phoneMin > 0) Text("Phone in bed · $phoneMin min", style = AppType.footnote, color = c.secondaryLabel)
                            d["off_gap"].obj()?.let { g -> Text("Ring was off ${span(g["start"].num() ?: 0.0, g["end"].num() ?: 0.0)}", style = AppType.footnote, color = c.secondaryLabel) }
                            if (napMin > 0) Text("+${napMin.roundToInt()} min nap", style = AppType.subhead, color = c.sleep)
                        }
                        ScoreRing(
                            (score ?: 0.0).toFloat() / 100f, Modifier.size(64.dp), if (score == null) RingState.EMPTY else RingState.SOLID,
                            label = "Sleep score, ${spokenScore(score?.roundToInt())}",
                        ) {
                            Text(score?.let { circa("${it.roundToInt()}") } ?: AnnotatedString("—"), style = AppType.headline)
                        }
                    }
                    naps.forEach { n ->
                        Hairline(Modifier.padding(start = AppSpace.l))
                        Text(
                            "Nap ${span(n["start"].num() ?: 0.0, n["end"].num() ?: 0.0)} · ${(n["total_min"].num() ?: 0.0).roundToInt()} min",
                            style = AppType.body, modifier = Modifier.padding(AppSpace.l),
                        )
                    }
                    if (edited) {
                        TintButton("Use the ring's times", Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l)) {
                            scope.launch { if (Api.clearSleep(ctx, date) != null) load() }
                        }
                    }
                }
            }
            shifted?.let { j -> item { BodyClock(j) } }
            item { Section("Stages") { Hypnogram(segments(d["stages"] as? JsonArray, endS), startS, endS, hr, d["hr_low"].obj()?.hrPt()) } }
            item {
                val light = (total - rem - deep).coerceAtLeast(0.0)
                val stages = listOf(
                    "Awake" to (awake to c.stageAwake), "REM" to (rem to c.stageRem),
                    "Light" to (light to c.stageCore), "Deep" to (deep to c.stageDeep),
                )
                var expanded by remember { mutableStateOf<String?>(null) }
                Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                Section("Time in stages") {
                    // One stacked bar of the night, then the list.
                    Row(Modifier.fillMaxWidth().padding(AppSpace.l).height(12.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        stages.filter { it.second.first > 0 }.forEach { (_, v) -> Box(Modifier.weight(v.first.toFloat()).fillMaxHeight().background(v.second)) }
                    }
                    stages.forEach { (name, v) ->
                        Hairline(Modifier.padding(start = AppSpace.l))
                        Column(Modifier.fillMaxWidth().clickable { expanded = if (expanded == name) null else name }.padding(AppSpace.l)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).background(v.second, CircleShape))
                                Text(name, style = AppType.body, modifier = Modifier.weight(1f).padding(start = AppSpace.m))
                                Text(duration(v.first.roundToInt()), style = AppType.body, color = c.secondaryLabel)
                                ExpandChevron(expanded == name, Modifier.padding(start = AppSpace.xs))
                            }
                            AnimatedVisibility(expanded == name) {
                                Text(STAGE_INFO[name].orEmpty(), style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(top = AppSpace.xs))
                            }
                        }
                    }
                }
                Text(
                    "The ring estimates stages from movement and heart rate. This is an approximation, not a sleep lab.",
                    style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(horizontal = AppSpace.xs),
                )
                }
            }
            if (d.containsKey("sleep_extra")) item { BloodOxygen(d["sleep_extra"].obj()?.get("spo2").obj(), date != LocalDate.now()) }
            d["sleep_extra"].obj()?.get("temp").obj()?.let { t -> item { SkinTemp(t, d["temp"] as? JsonArray) } }
        }
        // A group label over Bedtime, Regularity and Last 7 nights: smaller than their titles so the two do not stack as equals.
        item { Text("Your pattern", style = AppType.headline, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.xs)) }
        // The window is from today, not this night, so it shows on an empty night too.
        d["bedtime"].obj()?.let { b -> item { Bedtime(b, week, d["plan"].obj()) } }
        if (week.any { it.second != null }) item { Regularity(d["contributors"].obj()?.get("regularity").num(), week, d["sleep_extra"].obj()?.get("regularity").obj()) }
        val t = trend ?: return@LargeTitleScaffold
        item {
                Section("Last 7 nights") {
                    Text(
                        "Hours asleep · goal $need h", style = AppType.footnote, color = c.secondaryLabel,
                        modifier = Modifier.padding(start = AppSpace.l, top = AppSpace.l),
                    )
                    d["debt"].obj()?.let { debt ->
                        val owe = debt["debt_min"].num()?.roundToInt() ?: 0
                        val sug = debt["suggest_min"].num()?.roundToInt() ?: 0
                        val r = if (owe > 0) sug.toDouble() / owe else 0.0
                        // Share of the debt the suggestion clears; the backend caps it at 60 min, so long debts get smaller words.
                        val part = when { r >= 0.45 -> "about half"; r >= 0.28 -> "about a third"; r >= 0.2 -> "about a quarter"; else -> "part of it" }
                        val text = if (owe >= 30) "Over the last 7 nights against your ${duration((need * 60).roundToInt())} need." +
                            (if (sug > 0) " An extra $sug min " + (if (date == LocalDate.now()) "tonight clears $part." else "the next night would have cleared $part.") else "")
                        else "You've slept close to your need this week."
                        Text(if (owe >= 30) "${duration(owe)} behind" else "Caught up", style = AppType.headline, modifier = Modifier.padding(start = AppSpace.l, top = AppSpace.s, end = AppSpace.l))
                        Text(text, style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.l, top = AppSpace.xs, end = AppSpace.l))
                    }
                    val day ={ x: Double -> runCatching { LocalDate.parse(t[x.toInt()].first).dayOfWeek.getDisplayName(DayStyle.SHORT, Locale.getDefault()) }.getOrDefault("") }
                    ScrubChartHost(
                        rememberCartesianChart(
                            rememberColumnCartesianLayer(
                                ColumnCartesianLayer.ColumnProvider.series(
                                    rememberLineComponent(fill = fill(c.sleep), thickness = 18.dp, shape = CorneredShape.rounded(topLeftPercent = 30, topRightPercent = 30)),
                                ),
                                rangeProvider = CartesianLayerRangeProvider.fixed(minY = 0.0, maxY = maxOf(9.0, need + 1.5)),
                            ),
                            startAxis = startAxis(3.0),
                            bottomAxis = bottomAxis(CartesianValueFormatter { _, x, _ -> day(x) }),
                            marker = rememberScrubMarker(c.sleep) { x ->
                                val min = t.getOrNull(x.toInt())?.second?.toInt() ?: 0
                                "${duration(min)} · ${day(x)}"
                            },
                            decorations = listOf(dashedLine(need.toDouble(), c.secondaryLabel)),
                        ),
                        producer, 200.dp,
                    )
                }
        }
    }
    if (editing) EditNight(data?.get("session").obj(), date, { editing = false }) { start, end ->
        (Api.setSleep(ctx, date, start, end) != null).also { if (it) { load(); editing = false } }
    }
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

/** [lane]: height of one stage lane; the stage part is 4 lanes plus 44 dp of padding and hour labels. */
@Composable
internal fun Hypnogram(segs: List<Seg>, startS: Double, endS: Double, hr: List<HrPt>, low: HrPt?, lane: Dp = 35.dp) {
    val c = AppTheme.colors
    val measurer = rememberTextMeasurer()
    val label = AppType.footnote.copy(color = c.secondaryLabel)
    val lanes = listOf("Awake" to 4, "REM" to 3, "Light" to 1, "Deep" to 2)
    val colors = mapOf(4 to c.stageAwake, 3 to c.stageRem, 1 to c.stageCore, 2 to c.stageDeep)
    val line = c.separator
    val hrH = if (hr.size > 1) 72.dp else 0.dp
    var touch by remember { mutableStateOf<Float?>(null) }
    Canvas(
        Modifier.fillMaxWidth().height(lane * 4 + 44.dp + hrH).padding(horizontal = AppSpace.l, vertical = AppSpace.m).pointerInput(Unit) {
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
        val left = 48.dp.toPx()
        val laneH = lane.toPx()
        val span = (endS - startS).coerceAtLeast(1.0)
        fun x(s: Double) = left + ((s - startS) / span * (size.width - left)).toFloat()
        lanes.forEachIndexed { i, (name, _) ->
            val cy = laneH * i + laneH / 2
            drawLine(line, Offset(left, cy), Offset(size.width, cy), 0.5.dp.toPx())
            val m = measurer.measure(name, label)
            drawText(m, topLeft = Offset(0f, cy - m.size.height / 2f))
        }
        val barH = 14.dp.toPx()
        segs.forEach { s ->
            val i = lanes.indexOfFirst { it.second == s.stage }
            val cy = laneH * i + laneH / 2
            val x0 = x(s.startS)
            val w = (x(s.endS) - x0).coerceAtLeast(3.dp.toPx())
            drawRoundRect(colors.getValue(s.stage), Offset(x0, cy - barH / 2), Size(w, barH), CornerRadius(barH / 2))
        }
        // Heart-rate lane under the stages, same x-axis, min–max scaled.
        if (hr.size > 1) {
            val top = laneH * 4
            val y0 = top + 8.dp.toPx()
            val y1 = top + hrH.toPx() - 22.dp.toPx()
            val lo = hr.minOf { it.bpm }
            val hi = hr.maxOf { it.bpm }.coerceAtLeast(lo + 1)
            fun y(b: Double) = y1 - ((b - lo) / (hi - lo) * (y1 - y0)).toFloat()
            drawLine(line, Offset(left, top), Offset(size.width, top), 0.5.dp.toPx())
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
                val lm = measurer.measure("Low ${p.bpm.roundToInt()} bpm · ${clock(p.t)}", label.copy(color = c.heart))
                drawText(lm, topLeft = Offset((o.x - lm.size.width / 2f).coerceIn(left, size.width - lm.size.width), y1 + 4.dp.toPx()))
            }
        }
        val step = if (span > 6 * 3600) 2 else 1
        var t = ceil(startS / 3600).toLong() * 3600
        var n = 0
        while (t <= endS) {
            if (n++ % step == 0) {
                val m = measurer.measure(clock(t.toDouble()).replace(":00 ", " "), label)
                val tx = (x(t.toDouble()) - m.size.width / 2f).coerceIn(left, size.width - m.size.width)
                drawText(m, topLeft = Offset(tx, size.height - m.size.height))
            }
            t += 3600
        }
        // Touch: hairline guide + floating "time · stage · bpm" label.
        touch?.let { tx ->
            val px = tx.coerceIn(left, size.width)
            val at = startS + (px - left) / (size.width - left) * span
            val stage = segs.firstOrNull { at >= it.startS && at < it.endS }?.let { STAGE_NAME[it.stage] }
            val bpm = hr.minByOrNull { abs(it.t - at) }?.takeIf { abs(it.t - at) <= 600 }
            val text = listOfNotNull(clock(at), stage, bpm?.let { "${it.bpm.roundToInt()} bpm" }).joinToString(" · ")
            drawLine(c.secondaryLabel, Offset(px, 0f), Offset(px, laneH * 4 + hrH.toPx()), 1.dp.toPx())
            val m = measurer.measure(text, label.copy(color = c.label))
            val pad = 6.dp.toPx()
            val w = m.size.width + pad * 2
            val bx = (px - w / 2).coerceIn(0f, size.width - w)
            drawRoundRect(c.background, Offset(bx, 0f), Size(w, m.size.height + pad), CornerRadius(8.dp.toPx()))
            drawText(m, topLeft = Offset(bx + pad, pad / 2))
        }
    }
}

/** 7-night bed→wake strip on a 6 PM–noon axis, median band behind it. [framed] false: the strip alone (inside a report card). */
@Composable
internal fun Regularity(score: Double?, week: List<Pair<LocalDate, JsonObject?>>, reg: JsonObject?, accent: Color = AppTheme.colors.sleep, framed: Boolean = true) {
    val c = AppTheme.colors
    val rows = week.map { (day, s) -> day to s?.let { afterNoon(it["start"].num() ?: 0.0) to afterNoon(it["end"].num() ?: 0.0) } }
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
            Canvas(Modifier.fillMaxWidth().height((7 * 18 + 20 + 2 * 12).dp).padding(horizontal = AppSpace.l, vertical = AppSpace.m)) {
                val left = 48.dp.toPx()
                val rowH = 18.dp.toPx()
                val barH = 8.dp.toPx()
                fun x(m: Double) = left + ((m.coerceIn(360.0, 1440.0) - 360) / 1080 * (size.width - left)).toFloat()
                drawRoundRect(c.sleepBand, Offset(x(bed), 0f), Size(x(up) - x(bed), rowH * 7), CornerRadius(4.dp.toPx()))
                listOf(360.0, 720.0, 1080.0, 1440.0).forEach { m ->
                    drawLine(c.separator, Offset(x(m), 0f), Offset(x(m), rowH * 7), 0.5.dp.toPx())
                    val lm = measurer.measure(noonClock(m).replace(":00 ", " "), label)
                    drawText(lm, topLeft = Offset((x(m) - lm.size.width / 2f).coerceIn(left, size.width - lm.size.width), size.height - lm.size.height))
                }
                rows.forEachIndexed { i, (day, n) ->
                    val cy = rowH * i + rowH / 2
                    val dm = measurer.measure(day.dayOfWeek.getDisplayName(DayStyle.SHORT, Locale.getDefault()), label)
                    drawText(dm, topLeft = Offset(0f, cy - dm.size.height / 2f))
                    n?.let { (a, b) ->
                        val x0 = x(a.toDouble())
                        drawRoundRect(accent, Offset(x0, cy - barH / 2), Size((x(b.toDouble()) - x0).coerceAtLeast(barH), barH), CornerRadius(barH / 2))
                    }
                }
            }
    }
    if (!framed) return strip()
    Section("Regularity") {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = AppType.headline.fontWeight)) { append("Regularity" + (score?.let { " ${it.roundToInt()}" } ?: "")) }
                    withStyle(SpanStyle(color = c.secondaryLabel)) { append(" · bed around ${noonClock(bed)}, up around ${noonClock(up)}") }
                },
                style = AppType.subhead, modifier = Modifier.padding(start = AppSpace.l, top = AppSpace.l, end = AppSpace.l),
            )
            if (learning) Text(
                "Learning your rhythm · $nights/4 nights. Regularity needs 4 of the last 7.",
                style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.l, top = AppSpace.xs, end = AppSpace.l),
            )
            strip()
    }
}

/** Best-bedtime window (from today) on an 8 PM–2 AM strip, this week's bedtimes as dots. [framed] false: the strip alone, drawn only when the window is known. */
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
    val label = AppType.footnote.copy(color = c.secondaryLabel)
    val strip = @Composable {
                    val dots = week.mapNotNull { (_, s) -> s?.get("start").num()?.let { afterNoon(it).toDouble() } }
                    // 8 PM–2 AM, stretched to whole hours when the window or a bedtime falls outside.
                    val lo = (listOf(480.0, start!!) + dots + listOfNotNull(inBed)).min().let { floor(it / 60) * 60 }
                    val hi = (listOf(840.0, end!!) + dots + listOfNotNull(inBed)).max().let { ceil(it / 60) * 60 }
                    Canvas(Modifier.fillMaxWidth().height(40.dp).padding(top = AppSpace.m)) {
                        val h = 8.dp.toPx()
                        val cy = h / 2 + 1.dp.toPx()
                        fun x(m: Double) = ((m - lo) / (hi - lo) * size.width).toFloat()
                        drawRoundRect(c.emptySegment, Offset(0f, cy - h / 2), Size(size.width, h), CornerRadius(h / 2))
                        drawRoundRect(accent.copy(alpha = 0.35f), Offset(x(start), cy - h / 2), Size(x(end) - x(start), h), CornerRadius(h / 2))
                        dots.forEach { m ->
                            drawCircle(c.card, 4.dp.toPx(), Offset(x(m), cy))
                            drawCircle(accent, 3.dp.toPx(), Offset(x(m), cy))
                        }
                        inBed?.let { drawLine(c.label, Offset(x(it), cy - h), Offset(x(it), cy + h), 2.dp.toPx(), StrokeCap.Round) }
                        listOf(lo, (lo + hi) / 2, hi).forEachIndexed { i, m ->
                            val lm = measurer.measure(noonClock(m).replace(":00 ", " "), label)
                            val lx = when (i) { 0 -> 0f; 1 -> x(m) - lm.size.width / 2f; else -> size.width - lm.size.width }
                            drawText(lm, topLeft = Offset(lx, size.height - lm.size.height))
                        }
                    }
    }
    if (!framed) { if (ok) strip(); return }
    Section("Bedtime") {
            Column(Modifier.padding(AppSpace.l)) {
                // The time is the headline: tonight's in-bed time, else the best window; the state is the small line.
                val time = inBed?.let { noonClock(it) } ?: if (ok) "${noonClock(start!!)}–${noonClock(end!!)}" else null
                val sub = if (inBed != null) "In bed tonight · up at ${noonClock(plan?.get("wake_min").num() ?: 0.0)}" else if (ok) "Your best nights start in this window" else null
                val line = when {
                    ok -> (if (inBed != null) "Best nights start ${noonClock(start!!)}–${noonClock(end!!)} · " else "") +
                        "Sleep quality ${b["score_in"].num()?.roundToInt()} in that window · ${b["score_out"].num()?.roundToInt()} outside · $nights nights"
                    status == "flat" -> "No clear best bedtime yet · similar at every bedtime over $nights nights"
                    else -> "Learning your best bedtime · $nights/14 nights"
                }
                time?.let { Text(it, style = AppType.title) }
                sub?.let { Text(it, style = AppType.subhead, color = c.secondaryLabel) }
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
                drawRoundRect(c.nightTop, Offset(0f, cy - bandH / 2), Size(size.width, bandH), CornerRadius(bandH / 2))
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
                drawText(to, topLeft = Offset((top.x - to.size.width / 2f).coerceIn(0f, size.width - to.size.width), 0f), alpha = fly.value)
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

@Composable
private fun BloodOxygen(sp: JsonObject?, past: Boolean) {
    val c = AppTheme.colors
    Section("Blood oxygen") {
            Column(Modifier.padding(AppSpace.l)) {
                if (sp == null) Text("No SpO₂ ${if (past) "that" else "last"} night — the ring's periodic SpO₂ may be off.", style = AppType.subhead, color = c.secondaryLabel)
                else {
                    val low = sp["low_count"].num()?.roundToInt() ?: 0
                    Text("Average ${sp["mean"].num()?.roundToInt()} % · lowest ${sp["min"].num()?.roundToInt()} %", style = AppType.headline)
                    // Without a dip the one line says it all; the dot row draws only with one.
                    if (low > 0) {
                        Text(
                            "$low ${if (low == 1) "dip" else "dips"} below 90 %",
                            style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(top = AppSpace.xs),
                        )
                        val n = sp["n"].num()?.roundToInt() ?: 0
                        if (n > 0) Spo2Dots(n, low.coerceAtMost(n))
                    }
                }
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

/** [pts]: `/sleep`'s half-hour `temp` points; the curve draws from 2 of them, with your usual (one figure, not a range) standing at its end. */
@Composable
private fun SkinTemp(t: JsonObject, pts: JsonArray?) {
    val median = t["median"].num() ?: return
    val c = AppTheme.colors
    val xy = pts?.mapNotNull { p -> p.obj()?.let { o -> o["t"].num()?.let { s -> o["c"].num()?.let { s to it } } } }.orEmpty()
    Section("Skin temperature") {
        Column(Modifier.padding(AppSpace.l)) {
            Text("${"%.1f".format(median)} °C", style = AppType.headline)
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
