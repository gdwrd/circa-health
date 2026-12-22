package com.nsheremet.circa.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.rounded.LinearScale
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * [v] a scale's 1..5. [end] (ms) = when it is thought to wear off, an estimate. [wait] = shown at once but not stored yet: its tile ignores taps until it is.
 */
internal class DayEntry(val ts: Long, val metric: String, val v: Int? = null, val id: Int? = null, val end: Long? = null, val wait: Boolean = false)

/** The ring's day, epoch s: asleep stretches within the day, wake, pulse, walks and workouts (start, end, name); [bed] = when the night before began. */
internal class DayBody(val sleep: List<Pair<Long, Long>>, val wake: Long?, val hr: List<Pair<Long, Double>>, val moves: List<Triple<Long, Long, String>>, val bed: Long? = null) {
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
    val now = d?.get("now").obj() // the latest dose of today and when it wears off
    val doses = journal.filter { it.date == date.toString() && it.kind == "medication" }.mapNotNull { e ->
        val t = runCatching { LocalTime.parse(e.value.orEmpty()) }.getOrNull() ?: return@mapNotNull null
        fun ms(on: LocalDate, at: LocalTime) = on.atTime(at).atZone(zone).toInstant().toEpochMilli()
        val end = now?.get("dose_end").str()?.takeIf { now?.get("dose").str() == e.value }?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
        DayEntry(ms(date, t), "dose", id = e.id, end = end?.let { ms(if (it > t) date else date.plusDays(1), it) })
    }
    val moments = (d?.get("moments") as? JsonArray).orEmpty().mapNotNull { it.obj() }.mapNotNull { m ->
        DayEntry(((m["ts"].num() ?: return@mapNotNull null) * 1000).toLong(), "moment_" + m["kind"].str().orEmpty())
    }
    return (taps + doses + moments).sortedBy { it.ts }
}

/** The ring's [date]; [d] = its `/today` (workouts). A failed call leaves its part empty. */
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
    val moves = (d?.get("workouts") as? JsonArray).orEmpty().mapNotNull { it.obj() }.mapNotNull { w ->
        val s = w["start"].num()?.toLong() ?: return@mapNotNull null
        Triple(s, s + ((w["minutes"].num() ?: 0.0) * 60).toLong(), w["kind"].str().orEmpty().replaceFirstChar { it.uppercase() })
    }
    return DayBody(
        listOfNotNull(own, next).map { (a, b) -> maxOf(a, mid) to minOf(b, end) }.filter { it.first < it.second },
        own?.second?.takeIf { it in mid until end }, hr, moves, own?.first,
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

/** The times without a reading, between [from] and [to] (epoch s): holes over 20 minutes in the reading times [hr], less the time asleep in [sleep]. */
// shortcut: assumes the ring reads the heart every few minutes, take the step from the readings if a slower interval is ever offered.
internal fun ringOff(hr: List<Long>, sleep: List<Pair<Long, Long>>, from: Long, to: Long): List<Pair<Long, Long>> = if (hr.isEmpty()) emptyList() else
    (listOf(from) + hr.filter { it in from..to } + to).zipWithNext().filter { (a, b) -> b - a > 1200 }.flatMap { hole ->
        sleep.fold(listOf(hole)) { parts, (s, e) -> parts.flatMap { (a, b) -> listOf(a to minOf(b, s), maxOf(a, e) to b) } }
    }.filter { (a, b) -> b - a > 1200 }

/** Where the notches stand (px along the line) for entries at [at], ascending: order kept, [step] apart, none past [end]; the step shrinks only when they cannot fit. */
internal fun notchXs(at: List<Float>, step: Float, end: Float): List<Float> {
    val last = end.coerceAtLeast(0f)
    val s = minOf(step, last / (at.size - 1).coerceAtLeast(1))
    val xs = at.toFloatArray()
    for (i in 1 until xs.size) xs[i] = maxOf(xs[i], xs[i - 1] + s)
    for (i in xs.indices.reversed()) xs[i] = minOf(xs[i], last - (xs.lastIndex - i) * s, if (i < xs.lastIndex) xs[i + 1] - s else last)
    return xs.toList()
}

/**
 * The height (0 = lowest) of each label on the tall line, for notches at [xs] with labels [widths] wide to their right: an earlier label stands above
 * every later one it reaches, so no notch cuts a word. Null = no level under [max] is left, the notch stands without its word.
 */
internal fun labelLevels(xs: List<Float>, widths: List<Float>, max: Int): List<Int?> {
    val out = arrayOfNulls<Int>(xs.size)
    for (i in xs.indices.reversed())
        out[i] = ((i + 1..xs.lastIndex).filter { xs[it] < xs[i] + widths[i] }.maxOfOrNull { out[it] ?: -1 }?.plus(1) ?: 0).takeIf { it < max }
    return out.toList()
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

// ── The day line and the notch ─────────────────────────────────────────

/** An entry's plain icon and its word; [things] = the names of the marks. */
@Composable
private fun words(things: List<String>): (DayEntry) -> Pair<ImageVector, String> {
    val feel = feelingLooks()
    return { e ->
        val k = e.metric.removePrefix("moment_")
        when {
            e.metric == "mood_energy" -> Icons.Rounded.LinearScale to "Energy ${e.v}"
            e.metric == "mood_valence" -> Icons.Rounded.LinearScale to "Mood ${e.v}"
            e.metric.startsWith("mark_") -> Icons.Rounded.Flag to things.getOrNull(e.metric.removePrefix("mark_").toInt() - 1).orEmpty().ifBlank { "Mark" }
            else -> (feel[k]?.first ?: INTAKES.firstOrNull { it.first == k }?.third ?: Icons.Rounded.HorizontalRule) to intakeLabel(k)
        }
    }
}

private fun minute(ms: Long, mid: Long) = (ms / 1000 - mid) / 60f
private fun hhmm(min: Int) = clock(LocalTime.of(min / 60 % 24, min % 60))

/** Something the user said: a 2 dp stroke. It leads a row, 24 dp tall unless [modifier] says otherwise. */
@Composable
internal fun Notch(modifier: Modifier = Modifier) = Box(modifier.size(2.dp, 24.dp).background(MaterialTheme.colorScheme.onSurface, CircleShape))

/** One entry of a day: the notch, a plain [icon], [title] over [detail], [time] at the end. [measured] = the ring or phone saw it, so the day line's workout block leads it. */
@Composable
internal fun EntryRow(icon: ImageVector, title: String, detail: String?, time: String, measured: Boolean = false, onTap: (() -> Unit)? = null) {
    val s = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().then(if (onTap != null) Modifier.clip(AppShape.small).clickable(role = Role.Button, onClick = onTap) else Modifier)
            .semantics(mergeDescendants = true) {}.heightIn(min = 48.dp).padding(vertical = AppSpace.xs),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.m),
    ) {
        Box(Modifier.width(8.dp), contentAlignment = Alignment.Center) { if (measured) Box(Modifier.size(8.dp, 10.dp).background(s.tertiary)) else Notch() }
        Icon(icon, null, tint = s.onSurface, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = AppType.body)
            detail?.let { Text(it, style = AppType.subhead, color = s.onSurfaceVariant) }
        }
        Text(time, style = AppType.headline)
    }
}

/** The day line in words: "Asleep 23:33 to 06:21, now 19:40, 13 entries, ring off 13:20 to 13:55". [off] as [ringOff] gives it; one that reaches now is only a late sync. */
private fun dayText(b: DayBody?, mid: Long, now: Float, count: Int, off: List<Pair<Long, Long>>): String {
    fun span(p: Pair<Long, Long>) = "${clock(p.first.toDouble())} to ${clock(p.second.toDouble())}"
    val end = mid + (now * 60).toLong()
    val today = now < 1440f
    return (
        b?.sleep.orEmpty().map { (a, z) -> "asleep " + span((if (a == mid) b?.bed ?: a else a) to z) } +
            listOfNotNull(if (today) "now ${hhmm(now.toInt())}" else null, if (count == 1) "1 entry" else "$count entries") +
            b?.moves.orEmpty().map { (a, z, n) -> "$n ${span(a to z)}" } +
            off.map { if (today && it.second == end) "no readings since ${clock(it.first.toDouble())}" else "ring off ${span(it)}" }
        ).joinToString(", ").replaceFirstChar { it.uppercase() }
}

/** Heights of the day line in px, top to bottom: the line itself at [y], the names under it, the pulse, the hours. The text rows grow with the font size. */
private class DayRows(d: Density, tall: Boolean) {
    val row = with(d) { 16.sp.toPx() }
    val y = with(d) { if (tall) 18.dp.toPx() + LEVELS * row else 18.dp.toPx() }
    val names = y + with(d) { (if (tall) 20 else 9).dp.toPx() }
    val pulse = names + row + with(d) { 2.dp.toPx() }
    val pulseEnd = pulse + with(d) { (if (tall) 40 else 26).dp.toPx() }
    val hours = pulseEnd + with(d) { (if (tall) 8 else 4).dp.toPx() }
    val height = hours + row
}
private const val LEVELS = 4 // rows of words over the tall line
private val TALL_HOUR = 90.dp

/**
 * The day from midnight, one line for both places: night asleep thick, the waking day thinner, no reading a gap, a workout a crisp block, [now] the dot
 * (1440 = the day is over: no dot), the hours ahead a hairline; the notches of [entries] across it, the pulse and the hours below. The whole day in the
 * width; with [pos] (the minute in the middle) the tall one, [TALL_HOUR] an hour, whose notches carry their word and time ([things] names the marks).
 */
@Composable
internal fun DayLine(mid: Long, now: Float, entries: List<DayEntry>, body: DayBody?, modifier: Modifier = Modifier, things: List<String> = emptyList(), lens: String? = null, pos: (() -> Float)? = null) {
    val tall = pos != null
    val s = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val rows = remember(density, tall) { DayRows(density, tall) }
    val text = rememberTextMeasurer(cacheSize = 64) // every label of a drag frame comes from the cache
    val small = AppType.tab.copy(color = s.onSurfaceVariant)
    val es = remember(entries) { entries.sortedBy { it.ts } }
    val word = words(things)
    val icons = if (tall) es.map { rememberVectorPainter(word(it).first) } else emptyList()
    val labels = if (tall) es.map { e ->
        text.measure(buildAnnotatedString {
            withStyle(SpanStyle(color = s.onSurface, fontWeight = FontWeight.SemiBold)) { append(word(e).second) }
            append(" " + clock(e.ts / 1000.0))
        }, small)
    } else emptyList()
    val end = mid + (now * 60).toLong()
    val off = remember(body, end) { body?.let { b -> ringOff(b.hr.map { it.first }, b.sleep, mid, end) }.orEmpty() }
    val desc = listOfNotNull(lens, dayText(body, mid, now, es.size, off)).joinToString(". ")
    Spacer(
        modifier.fillMaxWidth().height(with(density) { rows.height.toDp() }).semantics { contentDescription = desc }.clipToBounds().drawBehind {
            val inset = 8.dp.toPx()
            val ppm = if (tall) TALL_HOUR.toPx() / 60 else (size.width - 2 * inset) / 1440
            val x0 = if (pos != null) size.width / 2 - pos() * ppm else inset
            val x = { m: Float -> x0 + m * ppm }
            val at = { t: Long -> x((t - mid) / 60f) }
            val y = rows.y
            val thick = (if (tall) 14 else 10).dp.toPx()
            val thin = (if (tall) 5 else 4).dp.toPx()
            val r = (if (tall) 7 else 6).dp.toPx()
            val today = now < 1440f
            fun line(a: Float, b: Float, color: Color, width: Float, cap: StrokeCap = StrokeCap.Butt) = drawLine(color, Offset(a, y), Offset(b, y), width, cap)
            // A short stretch still shows: at least 8 dp.
            fun wide(a: Float, b: Float) = 4.dp.toPx().let { h -> minOf(a, (a + b) / 2 - h) to maxOf(b, (a + b) / 2 + h) }

            // Nothing read yet is a hairline all day; else the hours ahead only.
            val known = !body?.hr.isNullOrEmpty()
            if (!known) line(x(0f), x(1440f), s.outlineVariant, 2.dp.toPx(), StrokeCap.Round)
            else {
                if (today) line(x(now) + r + 5.dp.toPx(), maxOf(x(1440f), x(now) + r + 5.dp.toPx()), s.outlineVariant, 2.dp.toPx(), StrokeCap.Round)
                line(x(0f) + if (body?.sleep?.firstOrNull()?.first == mid) thick / 2 else 0f, x(now), s.primary, thin) // square ends would show behind the round one
                off.forEach { (a, b) -> wide(at(a), at(b)).let { (p, q) -> line(p, q, s.surfaceContainer, thin + 2) } }
            }
            body?.sleep?.forEach { (a, b) -> line(at(a) + thick / 2, maxOf(at(b) - thick / 2, at(a) + thick / 2), s.primary, thick, StrokeCap.Round) }
            body?.moves?.forEach { (a, b, _) -> wide(at(a), at(b)).let { (p, q) -> line(p, q, s.tertiary, thick) } }

            // The names under the line; one that would run into the last is left out.
            var edge = Float.NEGATIVE_INFINITY
            (off.filter { !today || it.second < end }.map { (a, b) -> (at(a) + at(b)) / 2 to "ring off" } + if (tall) body?.moves.orEmpty().map { (a, b, n) -> (at(a) + at(b)) / 2 to n } else emptyList())
                .sortedBy { it.first }.forEach { (cx, name) ->
                    val l = text.measure(name, small)
                    if (cx - l.size.width / 2f < edge) return@forEach
                    drawText(l, topLeft = Offset(cx - l.size.width / 2f, rows.names))
                    edge = cx + l.size.width / 2f + 4.dp.toPx()
                }

            // The pulse: one path per worn stretch (a gap over 20 min breaks it).
            body?.let { b ->
                val path = Path()
                b.hr.forEachIndexed { i, (t, bpm) ->
                    val py = rows.pulseEnd - ((bpm - b.low) / b.span).toFloat() * (rows.pulseEnd - rows.pulse)
                    if (i == 0 || t - b.hr[i - 1].first > 1200) path.moveTo(at(t), py) else path.lineTo(at(t), py)
                }
                drawPath(path, s.primary, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            if (today) {
                drawCircle(s.surfaceContainer, r + 2.5.dp.toPx(), Offset(x(now), y))
                drawCircle(s.primary, r, Offset(x(now), y))
            }

            // The notches stop short of the dot, so one logged just now stands beside it.
            val xs = notchXs(es.map { minute(it.ts, mid) * ppm }, 4.dp.toPx(), if (today) now * ppm - r - 4.dp.toPx() else 1440 * ppm).map { x0 + it }
            val gap = 22.dp.toPx() // the notch's icon
            val levels = if (tall) labelLevels(xs, labels.map { gap + it.size.width + 4.dp.toPx() }, LEVELS) else emptyList()
            xs.forEach { drawRect(s.surfaceContainer, Offset(it - 3.dp.toPx(), y - 8.dp.toPx()), Size(6.dp.toPx(), 16.dp.toPx())) }
            es.forEachIndexed { i, e ->
                val nx = xs[i]
                val level = levels.getOrNull(i)
                val top = if (level != null) y - 10.dp.toPx() - (level + 1) * rows.row else y - 9.dp.toPx()
                val bottom = y + (if (tall) 10 else 9).dp.toPx()
                drawLine(s.onSurface, Offset(nx, top), Offset(nx, bottom), 2.dp.toPx(), StrokeCap.Round)
                if (level != null) {
                    val icon = 13.dp.toPx()
                    translate(nx + 6.dp.toPx(), top + (rows.row - icon) / 2) { with(icons[i]) { draw(Size(icon, icon), colorFilter = ColorFilter.tint(s.onSurface)) } }
                    drawText(labels[i], topLeft = Offset(nx + gap, top + (rows.row - labels[i].size.height) / 2))
                }
                // What lasts: a bracket from the notch, over the small line or under the tall one, ending in dots because its end is an estimate.
                e.end?.let { until ->
                    val xe = maxOf(x(minute(until, mid).coerceAtMost(1440f)), nx + 14.dp.toPx())
                    val by = if (tall) y + 15.dp.toPx() else y - 13.dp.toPx()
                    val k = 3.dp.toPx()
                    val path = Path().apply {
                        moveTo(nx, if (tall) bottom else top)
                        lineTo(nx, if (tall) by - k else by + k)
                        quadraticTo(nx, by, nx + k, by)
                        lineTo(xe - 11.dp.toPx(), by)
                    }
                    drawPath(path, s.onSurface, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
                    repeat(3) { drawCircle(s.onSurface, 0.75.dp.toPx(), Offset(xe - it * 3.5.dp.toPx(), by)) }
                    if (tall) text.measure("c. " + clock(until / 1000.0), small).let { drawText(it, topLeft = Offset(xe + 5.dp.toPx(), by - it.size.height / 2f)) }
                }
            }

            for (h in 0..24 step if (tall) 1 else 6) {
                val l = text.measure("%02d".format(h), small)
                drawText(l, topLeft = Offset(x(h * 60f) - l.size.width / 2f, rows.hours))
                if (tall) drawLine(s.outline, Offset(x(h * 60f), rows.hours - 5.dp.toPx()), Offset(x(h * 60f), rows.hours - 2.dp.toPx()), 1.dp.toPx())
            }
        },
    )
}

// ── Today: the My day card ─────────────────────────────────────────────

/** The day line over the [date]'s [entries] and [body], then the last entry and Fill in; the line and the button both open the sheet. */
@Composable
internal fun MyDayCard(date: LocalDate, entries: List<DayEntry>, body: DayBody?, onFill: () -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val mid = date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    val now = ((System.currentTimeMillis() / 1000 - mid) / 60f).coerceIn(0f, 1440f)
    val last = entries.lastOrNull()
    InsetCard {
        DayLine(
            mid, now, entries, body,
            Modifier.clickable(role = Role.Button, onClickLabel = "Fill in") { haptic.tick(); onFill() }.padding(start = AppSpace.s, end = AppSpace.s, top = 14.dp, bottom = AppSpace.s),
        )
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
                // A reload read before or during a write would drop that write's notch: it counts only if no write began or is on its way.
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
    val lensEntries = entries.filter { inLens(minute(it.ts, mid), lens, atNow) }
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
        onAdd(metric, v, at())
    }
    var picking by remember { mutableStateOf(false) }
    val ctx = LocalContext.current

    InsetCard {
        // Readout: the lens time on top of the lens, Now › at the end.
        Box(Modifier.fillMaxWidth().height(46.dp)) {
            Row(
                Modifier.align(Alignment.BottomCenter).testTag("lens")
                    .clip(RoundedCornerShape(50)).background(c.tint)
                    .clickable(role = Role.Button, onClickLabel = "Pick a time") { haptic.tick(); picking = true }
                    .padding(start = 14.dp, end = 14.dp, top = 5.dp, bottom = 6.dp),
                verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val m = lens.toInt()
                Text(if (atNow) "Now" else "≈ " + hhmm(m), style = AppType.headline.copy(fontFamily = AppType.title.fontFamily, fontWeight = FontWeight.Bold), color = c.onTint)
                Text(if (atNow) clock(LocalTime.now()) else partOfDay(m), style = AppType.footnote, color = c.onTint.copy(alpha = 0.85f))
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
        Tape(mid, today, nowMin, { pos }, lens, atNow, entries, body, things, ::move, ::go)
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
                    Text(if (today && i == PARTS.lastIndex) "Now" else p.name, style = AppType.footnote.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = if (lit) c.onTint else c.label, maxLines = 1, softWrap = false)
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

/** The day line sideways under the fixed lens: drag and fling to settle on the half hour, a tap brings that spot under the lens. */
@Composable
private fun Tape(mid: Long, today: Boolean, nowMin: Float, pos: () -> Float, lens: Float, atNow: Boolean, entries: List<DayEntry>, body: DayBody?, things: List<String>, move: (Float) -> Unit, go: (Float, Float) -> Unit) {
    val s = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val rows = remember(density) { DayRows(density, true) }
    val reduce = LocalReduceMotion.current
    val ppm = with(density) { TALL_HOUR.toPx() } / 60
    val limit = if (today) nowMin else null
    var drag by remember { mutableFloatStateOf(0f) } // the lens while a finger moves it
    val decay = remember { exponentialDecay<Float>() }
    val held = entries.count { inLens(minute(it.ts, mid), lens, atNow) }
    Box(Modifier.fillMaxWidth()) {
        DayLine(
            mid, if (today) nowMin else 1440f, entries, body,
            Modifier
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
                    customActions = listOf(
                        CustomAccessibilityAction("30 minutes earlier") { go(settle(lens - 30, limit), 0f); true },
                        CustomAccessibilityAction("30 minutes later") { go(settle(lens + 30, limit), 0f); true },
                    )
                },
            things, (if (atNow) "Day line, lens at now" else "Day line, lens at ${hhmm(lens.toInt())}") + ", $held entries in the lens", pos,
        )
        Spacer(
            Modifier.align(Alignment.TopCenter).size(46.dp, with(density) { rows.hours.toDp() } - 7.dp)
                .border(2.dp, s.primary, RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp))
                .drawBehind {
                    // A dotted notch where a new entry would stand; one already there, or the dot at now, is not covered.
                    if (atNow || held > 0) return@drawBehind
                    val cx = size.width / 2
                    drawRect(s.surfaceContainer, Offset(cx - 3.dp.toPx(), rows.y - 8.dp.toPx()), Size(6.dp.toPx(), 16.dp.toPx()))
                    drawLine(s.onSurface, Offset(cx, rows.y - 10.dp.toPx()), Offset(cx, rows.y + 10.dp.toPx()), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.6.dp.toPx())))
                },
        )
    }
}
