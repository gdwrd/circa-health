package com.nsheremet.circa.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.HorizontalRule
import androidx.compose.material.icons.rounded.Medication
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.nsheremet.circa.Prefs.hiddenTiles
import com.nsheremet.circa.SampleStore
import com.nsheremet.circa.mark
import com.nsheremet.circa.pushSample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull
private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull

/**
 * One thing logged on a day: [metric] is the sample (`moment_<kind>`, `mood_energy`, `mood_valence`, `mark_<slot>`) or "dose" (medication journal row [id]);
 * [v] a scale's 1..5. [wait] = shown at once but not stored yet: its tile ignores taps until it is.
 */
internal class DayEntry(val ts: Long, val metric: String, val v: Int? = null, val id: Int? = null, val wait: Boolean = false)

/** The ring's day for the body lane, epoch s: asleep stretches, wake, pulse, high-stress stretches, walks and workouts (start, end, name). */
internal class DayBody(val sleep: List<Pair<Long, Long>>, val wake: Long?, val hr: List<Pair<Long, Double>>, val stress: List<Pair<Long, Long>>, val moves: List<Triple<Long, Long, String>>) {
    // The pulse axis: the day's own range, at least 40 bpm wide, so a quiet day is not a flat line.
    val low = hr.minOfOrNull { it.second } ?: 46.0
    val span = maxOf((hr.maxOfOrNull { it.second } ?: low) - low, 40.0)
}

/** The day's entries, for My day and the sheet alike: moments from [d] (`/today` of [date]), scale taps and marks from the phone's store, doses from [journal]. */
internal suspend fun dayEntries(ctx: Context, date: LocalDate, d: JsonObject?, journal: List<Entry>): List<DayEntry> {
    val zone = ZoneId.systemDefault()
    val from = date.atStartOfDay(zone).toInstant().toEpochMilli()
    // Scale taps and marks are not in `/today.moments`; a cancel (9; 2 for a mark) overwrote its tap in the store.
    val taps = withContext(Dispatchers.IO) {
        SampleStore.get(ctx).readableDatabase.rawQuery(
            "SELECT ts, name, value FROM samples WHERE ((name IN ('mood_energy', 'mood_valence') AND value <= 5) OR (name IN ('mark_1', 'mark_2', 'mark_3') AND value = 1)) AND ts >= ? AND ts < ? ORDER BY ts",
            arrayOf(from.toString(), (from + 86_400_000).toString()),
        ).use { q -> buildList { while (q.moveToNext()) add(DayEntry(q.getLong(0), q.getString(1), q.getInt(2).takeIf { !q.getString(1).startsWith("mark_") })) } }
    }
    val doses = journal.filter { it.date == date.toString() && it.kind == "medication" }.mapNotNull { e ->
        val t = runCatching { LocalTime.parse(e.value.orEmpty()) }.getOrNull() ?: return@mapNotNull null
        DayEntry(date.atTime(t).atZone(zone).toInstant().toEpochMilli(), "dose", id = e.id)
    }
    val moments = (d?.get("moments") as? JsonArray).orEmpty().mapNotNull { it.obj() }.mapNotNull { m ->
        DayEntry(((m["ts"].num() ?: return@mapNotNull null) * 1000).toLong(), "moment_" + m["kind"].str().orEmpty())
    }
    return (taps + doses + moments).sortedBy { it.ts }
}

/** The body lane of [date]; [d] = its `/today` (workouts). A failed call leaves its part empty. */
internal suspend fun dayBody(ctx: Context, date: LocalDate, d: JsonObject?): DayBody {
    val mid = date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    val end = mid + 86_400
    fun session(j: JsonElement?) = j.obj()?.get("session").obj()?.let { s -> (s["start"].num() ?: return@let null).toLong() to (s["end"].num() ?: return@let null).toLong() }
    val own = session(Api.sleep(ctx, date.toString()))
    // The night that starts this evening belongs to the next wake date.
    val next = if (date < LocalDate.now()) session(Api.sleep(ctx, date.plusDays(1).toString())) else null
    val hr = (Api.hr(ctx, date).obj()?.get("points") as? JsonArray).orEmpty().mapNotNull { o ->
        o.obj()?.let { p -> (p["t"].num() ?: return@let null).toLong() to (p["bpm"].num() ?: return@let null) }
    }.sortedBy { it.first }
    // 30-min readings above 75 are the "stressed" zone (backend scoring.stress_zones); neighbours merge into one stretch.
    val stress = mutableListOf<Pair<Long, Long>>()
    (Api.stress(ctx, date).obj()?.get("points") as? JsonArray).orEmpty().mapNotNull { o ->
        o.obj()?.let { p -> p["t"].num()?.takeIf { (p["v"].num() ?: 0.0) > 75 }?.toLong() }
    }.sorted().forEach { t -> if (stress.isNotEmpty() && t <= stress.last().second + 60) stress[stress.lastIndex] = stress.last().first to t + 1800 else stress += t to t + 1800 }
    val moves = (d?.get("workouts") as? JsonArray).orEmpty().mapNotNull { it.obj() }.mapNotNull { w ->
        val s = w["start"].num()?.toLong() ?: return@mapNotNull null
        Triple(s, s + ((w["minutes"].num() ?: 0.0) * 60).toLong(), w["kind"].str().orEmpty().replaceFirstChar { it.uppercase() })
    }
    return DayBody(
        listOfNotNull(own, next).map { (a, b) -> maxOf(a, mid) to minOf(b, end) }.filter { it.first < it.second },
        own?.second?.takeIf { it in mid until end }, hr, stress, moves,
    )
}

// ── Pure rules ─────────────────────────────────────────────────────────

/** Where the lens comes to rest for [min] (minutes of the day): the 30-minute grid; on today ([now] set) a half hour later than now minus 15 is now itself. */
internal fun settle(min: Float, now: Float?): Float {
    val g = (min.coerceIn(0f, now ?: 1410f) / 30).roundToInt() * 30f
    return if (now != null && g > now - 15) now else g
}

internal fun partOfDay(min: Int) = when {
    min < 360 -> "night"
    min < 720 -> "morning"
    min < 840 -> "midday"
    min < 1080 -> "afternoon"
    min < 1260 -> "evening"
    else -> "late evening"
}

/**
 * An entry at [entry] minutes is in the lens at [lens]: within 15 minutes (each entry in one half-hour slot). At now: the last 15 minutes,
 * and back to the end of the last half hour the lens can rest on, so no entry falls between the two.
 */
internal fun inLens(entry: Float, lens: Float, atNow: Boolean) =
    if (atNow) entry >= minOf(lens - 15, floor((lens - 15) / 30) * 30 + 15) else entry >= lens - 15 && entry < lens + 15

/** The mini tape's first hour: the whole hour at or before the earliest of [wake] and [first] (minutes), 6 when neither is known, 0 if [now] is earlier. */
internal fun miniStart(wake: Int?, first: Int?, now: Int): Int {
    val h = listOfNotNull(wake, first).minOrNull()?.div(60) ?: 6
    return if (now < h * 60) 0 else h
}

/** The part buttons: name, range from..to (minutes), where it takes the lens. The last is "Late" on an earlier day, "Now" on today. */
internal class DayPart(val name: String, val from: Int, val to: Int, val at: Int)
internal val PARTS = listOf(DayPart("Morning", 360, 720, 540), DayPart("Midday", 720, 840, 780), DayPart("Afternoon", 840, 1080, 960), DayPart("Evening", 1080, 1260, 1170), DayPart("Late", 1260, 1440, 1320))

/** Where part [i] takes the lens; null = disabled (today, the part has not begun). On today the last part is Now; a part under way goes to the last half hour not after now. */
internal fun partTarget(i: Int, now: Float?): Float? {
    val p = PARTS[i]
    if (now == null) return p.at.toFloat()
    if (i == PARTS.lastIndex) return now
    if (p.from > now) return null
    return settle(minOf(p.at.toFloat(), floor(now / 30) * 30), now)
}

/** The part button lit for the lens at [min]: the one whose range holds it; on today the last (Now) only at now. */
internal fun partOn(min: Float, atNow: Boolean, today: Boolean): Int? {
    if (atNow) return PARTS.lastIndex
    val i = PARTS.indexOfFirst { min >= it.from && min < it.to }
    return i.takeIf { it >= 0 && !(today && it == PARTS.lastIndex) }
}

// ── Looks ──────────────────────────────────────────────────────────────

/** A bead's look: [icon] null = the scale's number; [color] null = a quiet intake square (had lane). */
private class Look(val icon: ImageVector?, val color: Color?, val felt: Boolean, val order: Int)

@Composable
private fun looks(): (DayEntry) -> Look {
    val c = AppTheme.colors
    val feel = feelingLooks()
    return { e ->
        val k = e.metric.removePrefix("moment_")
        when {
            e.metric == "mood_energy" -> Look(null, c.energy, true, 0)
            e.metric == "mood_valence" -> Look(null, c.mood, true, 1)
            e.metric.startsWith("mark_") -> Look(Icons.Rounded.Flag, c.tint, true, 20)
            e.metric == "dose" -> Look(Icons.Rounded.Medication, null, false, 30)
            feel[k] != null -> Look(feel.getValue(k).first, feel.getValue(k).second, true, 2 + FEELINGS.indexOf(k).coerceAtLeast(0))
            else -> Look(INTAKES.firstOrNull { it.first == k }?.third ?: Icons.Rounded.HorizontalRule, null, false, 30 + INTAKES.indexOfFirst { it.first == k })
        }
    }
}

private fun minute(e: DayEntry, mid: Long) = (e.ts / 1000 - mid) / 60f
private fun hhmm(min: Int) = clock(LocalTime.of(min / 60 % 24, min % 60))

/** The body lane between [top] and [bottom] px; [x] maps minutes of the day to px; [until] = where the pulse stops (now). [text] null = no labels (the mini tape). */
private fun DrawScope.drawBody(b: DayBody, mid: Long, x: (Float) -> Float, top: Float, bottom: Float, radius: Float, c: AppColors, text: TextMeasurer?, label: TextStyle) {
    fun m(t: Long) = (t - mid) / 60f
    val h = bottom - top
    clipPath(Path().apply { addRoundRect(RoundRect(0f, top, size.width, bottom, CornerRadius(radius))) }) {
        drawRect(c.emptySegment.copy(alpha = c.emptySegment.alpha * 0.75f), Offset(0f, top), Size(size.width, h))
        b.sleep.forEach { (a, z) -> drawRect(c.sleep.copy(alpha = 0.2f), Offset(x(m(a)), top), Size(x(m(z)) - x(m(a)), h)) }
        // The pulse: one path per worn stretch (a gap over 20 min breaks it).
        val y = { bpm: Double -> bottom - (((bpm - b.low) / b.span * 0.8 + 0.06) * h).toFloat() }
        var run = mutableListOf<Pair<Long, Double>>()
        fun flush() {
            if (run.size > 1) {
                val line = Path().apply { run.forEachIndexed { i, (t, v) -> if (i == 0) moveTo(x(m(t)), y(v)) else lineTo(x(m(t)), y(v)) } }
                val fill = Path().apply { addPath(line); lineTo(x(m(run.last().first)), bottom); lineTo(x(m(run.first().first)), bottom); close() }
                drawPath(fill, c.heart.copy(alpha = 0.14f))
                drawPath(line, c.heart, style = Stroke(if (text == null) 1.3.dp.toPx() else 1.7.dp.toPx()))
            }
            run = mutableListOf()
        }
        b.hr.forEach { p -> if (run.isNotEmpty() && p.first - run.last().first > 1200) flush(); run += p }
        flush()
        b.stress.forEach { (a, z) -> drawRect(c.zoneStressed, Offset(x(m(a)), top), Size(x(m(z)) - x(m(a)), if (text == null) 2.5.dp.toPx() else 4.dp.toPx())) }
        b.moves.forEach { (a, z, _) ->
            val bh = if (text == null) 6.dp.toPx() else 13.dp.toPx()
            drawRect(c.activity.copy(alpha = if (text == null) 0.5f else 0.28f), Offset(x(m(a)), bottom - bh), Size(x(m(z)) - x(m(a)), bh))
        }
    }
    if (text == null) return
    fun put(s: String, at: Float, yTop: Float, color: Color, anchor: Float = 0f) {
        val l = text.measure(s, label.copy(color = color))
        if (at - l.size.width * anchor > size.width || at - l.size.width * anchor + l.size.width < 0) return
        drawText(l, topLeft = Offset(at - l.size.width * anchor, yTop))
    }
    b.stress.forEach { (a, _) -> put("stress high", x(m(a)) + 3.dp.toPx(), top + 5.dp.toPx(), c.zoneStressed) }
    b.moves.forEach { (a, z, n) -> put(n, (x(m(a)) + x(m(z))) / 2, bottom - 13.dp.toPx(), c.activity, 0.5f) }
    // "asleep" sits at the block's inner end (beside waking, beside falling asleep): the middle of a night is off screen.
    b.sleep.forEach { (a, z) ->
        if (z - a > 1800) { if (a <= mid) put("asleep", x(m(z)) - 6.dp.toPx(), top + h / 2 - 7.dp.toPx(), c.sleep, 1f) else put("asleep", x(m(a)) + 6.dp.toPx(), top + h / 2 - 7.dp.toPx(), c.sleep) }
    }
    b.wake?.let { w ->
        val wx = x(m(w))
        drawLine(c.sleep, Offset(wx, top), Offset(wx, bottom), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())))
        put("woke " + clock(w.toDouble()), wx + 5.dp.toPx(), top + 4.dp.toPx(), c.secondaryLabel)
    }
}

/** Diagonal hatching from [from] px to the right edge, between [top] and [bottom]. */
private fun DrawScope.hatch(from: Float, top: Float, bottom: Float, color: Color, step: Float) {
    clipRect(left = from, top = top, bottom = bottom) {
        var x = from - (bottom - top)
        while (x < size.width) { drawLine(color, Offset(x, bottom), Offset(x + (bottom - top), top), step * 0.35f); x += step }
    }
}

private val laneCaption = TextStyle(fontSize = 9.5.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)

// ── Today: the My day card ─────────────────────────────────────────────

/** The day at a glance (felt / body / had) over the [date]'s [entries] and [body], then the last entry and Fill in; the tape and the button both open the sheet. */
@Composable
internal fun MyDayCard(date: LocalDate, entries: List<DayEntry>, body: DayBody?, onFill: () -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val look = looks()
    val text = rememberTextMeasurer()
    val mid = date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    val now = ((System.currentTimeMillis() / 1000 - mid) / 60f).coerceIn(0f, 1440f)
    val start = miniStart(body?.wake?.let { ((it - mid) / 60).toInt() }, entries.firstOrNull()?.let { minute(it, mid).toInt() }, now.toInt()) * 60f
    val last = entries.lastOrNull()
    InsetCard {
        Canvas(
            Modifier.fillMaxWidth().padding(start = AppSpace.l, end = AppSpace.l, top = 14.dp, bottom = AppSpace.xs).height(86.dp)
                .clickable(role = Role.Button, onClickLabel = "Fill in") { haptic.tick(); onFill() }
                .semantics { contentDescription = "Today at a glance: ${entries.size} entries" },
        ) {
            val lane = 30.dp.toPx()
            val k = (size.width - lane) / (1440f - start)
            val x = { m: Float -> lane + (m - start) * k }
            listOf("FELT" to 9, "BODY" to 38, "HAD" to 64).forEach { (s, yy) ->
                val l = text.measure(s, laneCaption.copy(fontSize = 8.5.sp, color = c.secondaryLabel))
                drawText(l, topLeft = Offset(0f, yy.dp.toPx() - l.size.height / 2f))
            }
            clipRect(left = lane) {
                body?.let { drawBody(it, mid, x, 18.dp.toPx(), 52.dp.toPx(), 7.dp.toPx(), c, null, laneCaption) }
                hatch(x(now), 18.dp.toPx(), 52.dp.toPx(), c.secondaryLabel.copy(alpha = 0.22f), 5.dp.toPx())
            }
            drawLine(c.label.copy(alpha = 0.55f), Offset(x(now), 2.dp.toPx()), Offset(x(now), 70.dp.toPx()), 1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.5.dp.toPx())))
            // Beads of one half hour sit side by side, 5.5 dp apart.
            entries.groupBy { look(it).felt to floor((minute(it, mid) + 15) / 30) }.values.forEach { g ->
                g.sortedBy { look(it).order }.forEachIndexed { i, e ->
                    val l = look(e)
                    val cx = x(minute(e, mid)) + (i - (g.size - 1) / 2f) * 5.5.dp.toPx()
                    if (l.felt) {
                        drawCircle(c.card, 4.8.dp.toPx(), Offset(cx, 9.dp.toPx()))
                        drawCircle(l.color ?: c.tint, 3.6.dp.toPx(), Offset(cx, 9.dp.toPx()))
                    } else {
                        val s = 6.8.dp.toPx()
                        drawRoundRect(c.card, Offset(cx - s / 2 - 1.2.dp.toPx(), 64.dp.toPx() - s / 2 - 1.2.dp.toPx()), Size(s + 2.4.dp.toPx(), s + 2.4.dp.toPx()), CornerRadius(3.dp.toPx()))
                        drawRoundRect(c.label.copy(alpha = 0.62f), Offset(cx - s / 2, 64.dp.toPx() - s / 2), Size(s, s), CornerRadius(2.2.dp.toPx()))
                    }
                }
            }
            var hr = ceil(start / 180).toInt() * 3
            while (hr < 24) {
                val l = text.measure("%02d".format(hr), AppType.footnote.copy(fontSize = 9.5.sp, color = c.secondaryLabel))
                drawText(l, topLeft = Offset(x(hr * 60f) - l.size.width / 2f, 86.dp.toPx() - l.size.height))
                hr += 3
            }
        }
        Hairline(Modifier.padding(start = AppSpace.l))
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { haptic.tick(); onFill() }.padding(start = AppSpace.l, end = AppSpace.l, top = AppSpace.m, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.m),
        ) {
            Column(Modifier.weight(1f)) {
                Text(if (last != null) "Last entry at ${clock(last.ts / 1000.0)}" else "Nothing logged yet today", style = AppType.subhead)
                Text("Add the rest any time.", style = AppType.footnote, color = c.secondaryLabel)
            }
            Text(
                "Fill in", style = AppType.subhead.copy(fontWeight = FontWeight.SemiBold), color = c.tint,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(c.tint.copy(alpha = 0.14f)).padding(horizontal = AppSpace.l, vertical = AppSpace.s),
            )
        }
    }
}

// ── The Fill-in sheet ──────────────────────────────────────────────────

/**
 * Fill in a day: Yesterday / Today (the server's [today] `/today` body), the tape under its lens, and the tiles that log at the lens time.
 * Writes go to [scope] (outlives the sheet), as [CheckInSheet]'s. [onNote] saves a NowCard note (key, text); [onMore] opens the check-in sheet on day 0 / 1.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MyDaySheet(today: JsonObject, things: List<String>, scope: CoroutineScope, onNote: (String, String) -> Unit, onBreathe: () -> Unit, onMore: (Int) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val serverDay = runCatching { LocalDate.parse(today["date"].str()) }.getOrDefault(LocalDate.now())
    var day by remember { mutableIntStateOf(1) }
    val date = serverDay.minusDays(1L - day)
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.background, shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = AppSpace.l).padding(bottom = AppSpace.xl),
            verticalArrangement = Arrangement.spacedBy(AppSpace.m),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = AppSpace.xs), verticalAlignment = Alignment.CenterVertically) {
                Text("My day", style = AppType.title, modifier = Modifier.weight(1f))
                Box(Modifier.width(200.dp)) { Segmented(listOf("Yesterday", "Today"), day) { if (it != day) { day = it; haptic.tick() } } }
            }
            key(date) {
                var entries by remember { mutableStateOf<List<DayEntry>?>(null) }
                var body by remember { mutableStateOf<DayBody?>(null) }
                var pending by remember { mutableIntStateOf(0) }
                var writes by remember { mutableIntStateOf(0) }
                val lock = remember { Mutex() } // writes land in tap order: a scale's cancel before its new value
                // A reload read before or during a write would drop that write's bead: it counts only if no write began or is on its way.
                suspend fun reload(): JsonObject? {
                    val seen = writes
                    val d = Api.today(ctx, date).obj()
                    val j = parseJournal(Api.journal(ctx, 2))
                    val es = dayEntries(ctx, date, d, j)
                    if (pending == 0 && seen == writes) entries = es
                    return d
                }
                LaunchedEffect(Unit) { val d = reload(); body = dayBody(ctx, date, d) }
                fun write(block: suspend () -> Unit) {
                    pending++; writes++
                    scope.launch { try { lock.withLock { block() } } finally { pending--; reload() } }
                }
                val failed = { Toast.makeText(ctx, "Not saved. Try again.", Toast.LENGTH_SHORT).show() }
                DayFill(
                    date, date == serverDay, entries.orEmpty(), body, things, ctx.hiddenTiles,
                    onAdd = { metric, v, at ->
                        // On the tape at once; the write may wait for the one before it (a slow network).
                        val e = DayEntry(at, metric, v, wait = true)
                        entries = entries.orEmpty() + e
                        write {
                            if (metric == "dose") {
                                val hm = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
                                val id = Api.addJournal(ctx, date.toString(), "medication", hm)
                                entries = if (id == null) entries.orEmpty().filter { it !== e } else entries.orEmpty().map { if (it === e) DayEntry(at, "dose", id = id) else it }
                                if (id == null) failed()
                            } else {
                                // A second already held for this metric (a cancel wins there) moves the entry on, as in FixTapDialog.
                                var ts = at
                                while (withContext(Dispatchers.IO) {
                                        SampleStore.get(ctx).readableDatabase.rawQuery("SELECT 1 FROM samples WHERE name = ? AND ts = ?", arrayOf(metric, ts.toString())).use { it.moveToFirst() }
                                    }) ts += 1000
                                entries = entries.orEmpty().map { if (it === e) DayEntry(ts, metric, v) else it }
                                if (v != null) pushSample(ctx, metric, v.toDouble(), ts) else mark(ctx, metric, ts, false)
                            }
                        }
                    },
                    onRemove = { e ->
                        entries = entries.orEmpty().filter { it !== e }
                        write {
                            when {
                                e.metric == "dose" -> if (!Api.deleteJournal(ctx, e.id!!)) failed()
                                e.v != null -> pushSample(ctx, e.metric, 9.0, e.ts)
                                else -> mark(ctx, e.metric, e.ts, true)
                            }
                        }
                    },
                    nowCard = { f, close -> NowCard(f, today, { onNote("now_$f", it) }, { onDismiss(); onBreathe() }, close) },
                    onMore = { onMore(day) },
                )
            }
        }
    }
}

/**
 * The sheet's content for one [date]: readout, tape and part buttons, then "I felt" and "I had". [entries] and [body] are drawn as they are;
 * [onAdd] (metric, scale value, epoch ms) and [onRemove] do the writing. [nowCard] draws the reply card for a feeling (key, close).
 */
@Composable
internal fun DayFill(
    date: LocalDate, today: Boolean, entries: List<DayEntry>, body: DayBody?, things: List<String>, hidden: Set<String>,
    onAdd: (String, Int?, Long) -> Unit, onRemove: (DayEntry) -> Unit, nowCard: @Composable (String, () -> Unit) -> Unit, onMore: () -> Unit,
) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val reduce = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val mid = date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    fun clockNow() = ((System.currentTimeMillis() / 1000 - mid) / 60f).coerceIn(0f, 1440f)
    var nowMin by remember { mutableFloatStateOf(clockNow()) }
    val limit = if (today) nowMin else null
    var pos by remember {
        mutableFloatStateOf(if (today) nowMin else body?.wake?.let { ceil((it - mid) / 60f / 30) * 30 }?.coerceAtMost(1410f) ?: 720f)
    }
    // Yesterday opens at wake: it may load after the sheet opened, so follow it until the lens is first moved.
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(body?.wake) { if (!today && !touched) body?.wake?.let { pos = (ceil((it - mid) / 60f / 30) * 30).coerceAtMost(1410f) } }
    var exact by remember { mutableStateOf(false) } // a time picked in the dialog stays to the minute
    // Read through derivedStateOf: a drag frame recomposes the sheet only when the lens enters another slot; the tape reads [pos] when it draws.
    val lens by remember { derivedStateOf { if (exact) pos else settle(pos, if (today) nowMin else null) } }
    val atNow = today && lens >= nowMin - 0.5f
    val atNowNow by rememberUpdatedState(atNow)
    LaunchedEffect(today) {
        while (today) {
            delay(20_000)
            val was = atNowNow
            nowMin = clockNow()
            if (was) pos = nowMin
        }
    }
    var job by remember { mutableStateOf<Job?>(null) }
    fun move(to: Float) { touched = true; exact = false; job?.cancel(); pos = to }
    fun go(to: Float, velocity: Float = 0f) {
        touched = true; exact = false
        job?.cancel()
        job = scope.launch {
            if (reduce) pos = to
            else animate(pos, to, velocity, spring(Spring.DampingRatioNoBouncy, Spring.StiffnessLow)) { v, _ -> pos = v.coerceIn(0f, limit ?: 1440f) }
        }
    }
    // A tick each time the lens enters another half hour.
    LaunchedEffect(Unit) {
        snapshotFlow { if (today && lens >= nowMin - 0.5f) -1f else floor(lens / 30) }.distinctUntilChanged().drop(1).collect { haptic.tick() }
    }
    var reply by remember { mutableStateOf<Pair<String, String>?>(null) } // the NowCard's feeling and the metric it answers
    LaunchedEffect(atNow) { if (!atNow) reply = null }
    var fresh by remember { mutableStateOf<String?>(null) } // the metric just added: its bead pops in
    val lensEntries = entries.filter { inLens(minute(it, mid), lens, atNow) }
    fun held(metric: String) = lensEntries.lastOrNull { it.metric == metric }
    fun at(): Long = if (atNow) System.currentTimeMillis() / 1000 * 1000 else (mid + lens.toInt() * 60L) * 1000
    fun toggle(metric: String, v: Int? = null) {
        val old = held(metric)
        if (old != null) {
            if (old.wait) return
            onRemove(old)
            if (reply?.second == metric) reply = null
            if (v == null || old.v == v) return
        }
        if (atNow) {
            val f = if (v != null) replyFor(if (metric == "mood_energy") "energy" else "mood", v) else metric.removePrefix("moment_").takeIf { it in FEELINGS }
            if (f != null) reply = f to metric
        }
        fresh = metric
        onAdd(metric, v, at())
    }
    var picking by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val onTint = if (c.background.luminance() < 0.5f) c.label else c.card // white in both themes

    InsetCard {
        // Readout: the lens time over a small pointer, Now › at the end.
        Box(Modifier.fillMaxWidth().height(46.dp)) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).testTag("lens")
                    .drawBehind {
                        val s = 10.dp.toPx()
                        rotate(45f, Offset(size.width / 2, size.height)) { drawRoundRect(c.tint, Offset(size.width / 2 - s / 2, size.height - s / 2), Size(s, s), CornerRadius(2.dp.toPx())) }
                    }
                    .clip(RoundedCornerShape(50)).background(c.tint)
                    .clickable(role = Role.Button, onClickLabel = "Pick a time") { haptic.tick(); picking = true }
                    .padding(start = 14.dp, end = 14.dp, top = 5.dp, bottom = 6.dp),
                verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val m = lens.toInt()
                Text(if (atNow) "Now" else "≈ " + hhmm(m), style = AppType.headline.copy(fontFamily = AppType.title.fontFamily, fontWeight = FontWeight.Bold), color = onTint)
                Text(if (atNow) clock(LocalTime.now()) else partOfDay(m), style = AppType.footnote, color = onTint.copy(alpha = 0.85f))
            }
            if (today && !atNow) Row(
                Modifier.align(Alignment.BottomEnd).padding(end = AppSpace.s, bottom = 5.dp).clip(RoundedCornerShape(50))
                    .clickable(role = Role.Button) { haptic.tick(); nowMin = clockNow(); go(nowMin) }.padding(horizontal = AppSpace.xs, vertical = AppSpace.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Now", style = AppType.footnote.copy(fontWeight = FontWeight.SemiBold), color = c.tint)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.tint, modifier = Modifier.size(16.dp))
            }
        }
        Tape(mid, today, nowMin, { pos }, lens, atNow, entries, body, fresh, ::move, ::go)
        // Part buttons.
        Row(Modifier.fillMaxWidth().padding(start = AppSpace.m, end = AppSpace.m, top = AppSpace.s, bottom = AppSpace.m), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val on = partOn(lens, atNow, today)
            PARTS.forEachIndexed { i, p ->
                val to = partTarget(i, limit)
                val lit = on == i
                Box(
                    Modifier.weight(1f).height(30.dp).graphicsLayer { alpha = if (to == null) 0.35f else 1f }
                        .clip(RoundedCornerShape(50)).background(if (lit) c.tint else c.emptySegment)
                        .clickable(enabled = to != null, role = Role.Button) { haptic.tick(); to?.let { go(it) } },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (today && i == PARTS.lastIndex) "Now" else p.name, style = AppType.footnote.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = if (lit) onTint else c.label, maxLines = 1, softWrap = false)
                }
            }
        }
    }

    val where = if (atNow) "right now" else "around " + hhmm(lens.toInt())
    @Composable fun header(title: String) = Row(Modifier.fillMaxWidth().padding(start = AppSpace.l, end = AppSpace.l, top = 11.dp)) {
        Text(title, style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.weight(1f))
        Text(where, style = AppType.footnote, color = c.secondaryLabel)
    }
    val looks = feelingLooks()
    @Composable fun tiles(row: List<Triple<String, String, Pair<ImageVector, Color?>>>, cols: Int) = Row(Modifier.fillMaxWidth().padding(horizontal = AppSpace.s)) {
        row.forEach { (metric, label, look) ->
            NowTile(label, look.first, look.second, held(metric) != null, Modifier.weight(1f)) { toggle(metric) }
        }
        repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
    }
    InsetCard {
        header("I felt")
        Column(Modifier.fillMaxWidth().padding(top = AppSpace.s, bottom = AppSpace.m), verticalArrangement = Arrangement.spacedBy(AppSpace.m)) {
            DotScale("Energy", "Flat", "Wired", c.energy, held("mood_energy")?.v) { toggle("mood_energy", it) }
            DotScale("Mood", "Low", "Good", c.mood, held("mood_valence")?.v) { toggle("mood_valence", it) }
            FEELINGS.chunked(3).forEach { row -> tiles(row.map { k -> Triple("moment_$k", intakeLabel(k), looks.getValue(k)) }, 3) }
            things.withIndex().filter { it.value.isNotBlank() }.chunked(3).forEach { row ->
                tiles(row.map { (i, name) -> Triple("mark_${i + 1}", name, Icons.Rounded.Flag to c.tint) }, 3)
            }
        }
    }
    // The reply card answers a feeling (or a low / wired scale) logged at now, while it stays in the lens.
    reply?.takeIf { atNow }?.let { (f, _) -> nowCard(f) { reply = null } }
    val intakes = INTAKES.filter { it.first !in hidden }
    if (intakes.isNotEmpty()) InsetCard {
        header("I had")
        Column(Modifier.fillMaxWidth().padding(top = AppSpace.s, bottom = AppSpace.m), verticalArrangement = Arrangement.spacedBy(AppSpace.m)) {
            intakes.chunked(4).forEach { row ->
                tiles(row.map { (k, label, icon) -> Triple(if (k == "dose") "dose" else "moment_$k", label, icon to null) }, 4)
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().clip(AppShape.small).clickable(role = Role.Button) { haptic.tick(); onMore() }.padding(horizontal = AppSpace.xs, vertical = AppSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("More about this day", style = AppType.subhead, color = c.tint)
            Text("Sick, travel, stress, blood pressure, a note", style = AppType.footnote, color = c.secondaryLabel)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.secondaryLabel)
    }
    if (picking) TimePickDialog(lensHhmm(lens), { picking = false }) { hm ->
        picking = false
        val t = LocalTime.parse(hm)
        val m = t.hour * 60f + t.minute
        if (today && m > nowMin) return@TimePickDialog Toast.makeText(ctx, "Pick a time earlier today.", Toast.LENGTH_SHORT).show()
        job?.cancel(); touched = true
        pos = m; exact = true
    }
}

private fun lensHhmm(min: Float) = "%02d:%02d".format(min.toInt() / 60 % 24, min.toInt() % 60)

/** The day sideways under the fixed lens: 90 dp an hour, drag and fling to settle on the half hour, a tap brings that spot under the lens. */
@Composable
private fun Tape(mid: Long, today: Boolean, nowMin: Float, pos: () -> Float, lens: Float, atNow: Boolean, entries: List<DayEntry>, body: DayBody?, fresh: String?, move: (Float) -> Unit, go: (Float, Float) -> Unit) {
    val c = AppTheme.colors
    val text = rememberTextMeasurer(cacheSize = 32) // every label of a drag frame comes from the cache
    val look = looks()
    val reduce = LocalReduceMotion.current
    val ppm = with(LocalDensity.current) { 90.dp.toPx() } / 60
    val limit = if (today) nowMin else null
    var drag by remember { mutableFloatStateOf(0f) } // the lens while a finger moves it
    val decay = remember { exponentialDecay<Float>() }
    val desc = (if (atNow) "Day tape, lens at now" else "Day tape, lens at ${hhmm(lens.toInt())}") + ", ${entries.count { inLens(minute(it, mid), lens, atNow) }} entries in the lens"
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(168.dp).clipToBounds()
            .draggable(
                rememberDraggableState { d -> drag = (drag - d / ppm).coerceIn(0f, limit ?: 1440f); move(drag) }, Orientation.Horizontal,
                onDragStarted = { drag = pos(); move(drag) },
                onDragStopped = { v ->
                    val vm = -v / ppm
                    go(settle(if (reduce) drag else decay.calculateTargetValue(drag, vm), limit), vm)
                },
            )
            .pointerInput(limit) { detectTapGestures { o -> go(settle(pos() + (o.x - size.width / 2) / ppm, limit), 0f) } }
            .semantics {
                contentDescription = desc
                customActions = listOf(
                    CustomAccessibilityAction("30 minutes earlier") { go(settle(lens - 30, limit), 0f); true },
                    CustomAccessibilityAction("30 minutes later") { go(settle(lens + 30, limit), 0f); true },
                )
            }
            .drawBehind {
                val w = size.width
                val p = pos()
                val x = { m: Float -> w / 2 + (m - p) * ppm }
                val from = (p - w / 2 / ppm).coerceAtLeast(0f)
                val to = (p + w / 2 / ppm).coerceAtMost(1440f)
                val hour = AppType.footnote.copy(fontSize = 10.5.sp, color = c.secondaryLabel)
                var h = floor(from / 60).toInt()
                while (h * 60 <= to + 60 && h <= 24) {
                    val hx = x(h * 60f)
                    drawLine(c.separator.copy(alpha = c.separator.alpha * 0.3f), Offset(hx, 6.dp.toPx()), Offset(hx, 142.dp.toPx()), 1.dp.toPx())
                    if (h < 24) {
                        val l = text.measure("%02d".format(h), hour)
                        drawText(l, topLeft = Offset(hx - l.size.width / 2f, 161.dp.toPx() - l.size.height + 3.dp.toPx()))
                        drawLine(c.separator, Offset(x(h * 60f + 30), 148.dp.toPx()), Offset(x(h * 60f + 30), 151.dp.toPx()), 1.dp.toPx())
                    }
                    h++
                }
                val dots = PathEffect.dashPathEffect(floatArrayOf(1.5.dp.toPx(), 6.dp.toPx()))
                listOf(22, 124).forEach { yy -> drawLine(c.separator, Offset(x(0f), yy.dp.toPx()), Offset(x(1440f), yy.dp.toPx()), 1.5.dp.toPx(), StrokeCap.Round, dots) }
                clipRect(left = x(0f), right = x(1440f)) {
                    body?.let { drawBody(it, mid, x, 46.dp.toPx(), 104.dp.toPx(), 10.dp.toPx(), c, text, laneCaption.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)) }
                        ?: drawRoundRect(c.emptySegment.copy(alpha = c.emptySegment.alpha * 0.75f), Offset(x(0f), 46.dp.toPx()), Size(x(1440f) - x(0f), 58.dp.toPx()), CornerRadius(10.dp.toPx()))
                }
                if (today) {
                    hatch(x(nowMin), 0f, 144.dp.toPx(), c.secondaryLabel.copy(alpha = 0.2f), 7.dp.toPx())
                    val l = text.measure("later today", laneCaption.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp, color = c.secondaryLabel))
                    drawText(l, topLeft = Offset(x(nowMin) + 30.dp.toPx(), 75.dp.toPx() - l.size.height / 2f))
                }
            },
    ) {
        val w = constraints.maxWidth.toFloat()
        // Beads: one stack per lane and half hour; the stack in the lens grows and fans out.
        entries.groupBy { look(it).felt to floor((minute(it, mid) + 15) / 30) }.values.forEach { g ->
            val sorted = g.sortedBy { look(it).order }
            val anchor = sorted.map { minute(it, mid) }.average().toFloat()
            sorted.forEachIndexed { i, e ->
                key(e.metric, e.ts) {
                    val on = inLens(minute(e, mid), lens, atNow)
                    val spread by animateFloatAsState(if (on) 31f else 13f, if (reduce) snap() else spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow), label = "fan")
                    val grow by animateFloatAsState(if (on) 1.16f else 1f, if (reduce) snap() else spring(), label = "grow")
                    // A bead born in the lens pops in.
                    val pop = remember { Animatable(if (on && !reduce && e.metric == fresh) 1.5f else 1f) }
                    LaunchedEffect(Unit) { pop.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)) }
                    val l = look(e)
                    Box(
                        Modifier.offset {
                            val cx = w / 2 + (anchor - pos()) * ppm + (i - (sorted.size - 1) / 2f) * spread.dp.toPx()
                            IntOffset((cx - 13.dp.toPx()).roundToInt(), ((if (l.felt) 22 else 124) - 13).dp.roundToPx())
                        }.zIndex(if (on) 2f else 1f).size(26.dp).graphicsLayer { scaleX = grow * pop.value; scaleY = grow * pop.value }
                            .border(2.dp, c.card, if (l.color != null) CircleShape else RoundedCornerShape(8.5.dp))
                            .padding(1.dp)
                            .background(l.color ?: lerp(c.card, c.label, 0.1f), if (l.color != null) CircleShape else RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        val ink = if (l.color == null) c.label else if (c.background.luminance() < 0.5f) c.label else c.card // white on a colour in both themes
                        if (l.icon != null) Icon(l.icon, null, tint = ink, modifier = Modifier.size(15.dp))
                        else Text("${e.v}", style = AppType.footnote.copy(fontWeight = FontWeight.Bold), color = ink)
                    }
                }
            }
        }
        listOf("FELT" to 22, "BODY" to 75, "HAD" to 124).forEach { (s, yy) ->
            Text(s, style = laneCaption, color = c.secondaryLabel, modifier = Modifier.offset(9.dp, (yy - 6).dp).zIndex(3f))
        }
        Box(Modifier.width(34.dp).fillMaxHeight().padding(bottom = 22.dp).zIndex(2.5f).background(Brush.horizontalGradient(listOf(c.card, c.card, c.card.copy(alpha = 0f)))))
        Box(Modifier.align(Alignment.TopEnd).width(34.dp).fillMaxHeight().padding(bottom = 22.dp).zIndex(2.5f).background(Brush.horizontalGradient(listOf(c.card.copy(alpha = 0f), c.card))))
        Box(
            Modifier.align(Alignment.TopCenter).padding(top = 3.dp).zIndex(4f).size(46.dp, 140.dp)
                .drawBehind { drawRoundRect(c.tint.copy(alpha = 0.12f), Offset(-4.dp.toPx(), -4.dp.toPx()), Size(size.width + 8.dp.toPx(), size.height + 8.dp.toPx()), CornerRadius(18.dp.toPx())) }
                .clip(RoundedCornerShape(14.dp)).background(c.tint.copy(alpha = 0.08f)).border(2.dp, c.tint, RoundedCornerShape(14.dp)),
        )
    }
}
