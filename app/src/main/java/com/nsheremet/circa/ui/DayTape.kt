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
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.CloudOff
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
import androidx.compose.ui.geometry.Rect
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
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.nsheremet.circa.Prefs.hiddenTiles
import com.nsheremet.circa.Metric
import com.nsheremet.circa.SampleStore
import com.nsheremet.circa.pushSample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull
private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull

/**
 * A day of the phone's time zone, from midnight to the next midnight (epoch s): 23 or 25 hours when the clocks change. Minutes along it are minutes
 * passed since midnight; they become clock time, and clock time becomes them, only here.
 */
internal data class DaySpan(val date: LocalDate, val zone: ZoneId = ZoneId.systemDefault()) {
    val from = date.atStartOfDay(zone).toEpochSecond()
    val to = date.plusDays(1).atStartOfDay(zone).toEpochSecond()
    val length = (to - from) / 60f
    fun clock(min: Float): LocalTime = Instant.ofEpochSecond(from + (min * 60).toLong()).atZone(zone).toLocalTime()
    fun minute(t: LocalTime) = (date.atTime(t).atZone(zone).toEpochSecond() - from) / 60f
    fun minute(ms: Long) = (ms / 1000 - from) / 60f
}

// ── Writing what the user says ─────────────────────────────────────────

/** One scope of the process: a write goes on after the page that asked for it is gone. Main, not its immediate twin, so that writes start in tap order. */
internal val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
private val storing = Mutex()
private val sending = Mutex()

/** [store] (on the phone, at once) after every store before it, then [send] (the network, which may take its 10 s) after every send before it. */
internal suspend fun inOrder(store: suspend () -> Unit = {}, send: suspend () -> Unit) {
    storing.withLock { store() }
    sending.withLock { send() }
}

/** On the phone only; [pushSample] with the same values sends it on, and a sync does when that fails. All [rows] or none. */
internal suspend fun storeSamples(ctx: Context, vararg rows: Metric) = withContext(Dispatchers.IO) { SampleStore.get(ctx).add(rows.asList()) }

/** Stores a tap at [at], or at the first second after it that holds nothing of [metric] (a cancel wins at its own second). Returns the second it got. */
internal suspend fun storeTap(ctx: Context, metric: String, value: Double, at: Long): Long = withContext(Dispatchers.IO) {
    val store = SampleStore.get(ctx)
    var ts = at
    while (store.readableDatabase.rawQuery("SELECT 1 FROM samples WHERE name = ? AND ts = ?", arrayOf(metric, ts.toString())).use { it.moveToFirst() }) ts += 1000
    store.add(listOf(Metric(metric, value = value, timestampMs = ts)))
    ts
}

/** Stores a rating of [day] at [at], but later than the day's last one, as the latest stamp counts, and inside the day. Returns its stamp. */
internal suspend fun storeRating(ctx: Context, metric: String, value: Double, at: Long, day: DaySpan): Long = withContext(Dispatchers.IO) {
    val store = SampleStore.get(ctx)
    val last = store.readableDatabase.rawQuery(
        "SELECT MAX(ts) FROM samples WHERE name = ? AND ts >= ? AND ts < ?", arrayOf(metric, (day.from * 1000).toString(), (day.to * 1000).toString()),
    ).use { q -> if (q.moveToFirst()) q.getLong(0) else 0L }
    val ts = minOf(maxOf(at, last + 1000), day.to * 1000 - 1000)
    store.add(listOf(Metric(metric, value = value, timestampMs = ts)))
    ts
}

/**
 * One thing logged on a day: [metric] is the sample (`moment_<kind>`, `mood_energy`, `mood_valence`, `mark_<slot>`) or "dose" (medication journal row [id]);
 * [v] a scale's 1..5. [end] (ms) = when it is thought to wear off, an estimate. [wait] = shown at once but not stored yet: its tile ignores taps until it is.
 */
internal data class DayEntry(val ts: Long, val metric: String, val v: Int? = null, val id: Int? = null, val end: Long? = null, val wait: Boolean = false)

/** The ring's day, epoch s: asleep stretches within the day, wake, pulse, walks and workouts (start, end, name); [bed] = when the night before began; [read] false = the pulse did not load. */
internal data class DayBody(val sleep: List<Pair<Long, Long>>, val wake: Long?, val hr: List<Pair<Long, Double>>, val moves: List<Triple<Long, Long, String>>, val bed: Long? = null, val read: Boolean = true) {
    // The pulse axis: the day's own range, at least 40 bpm wide, so a quiet day is not a flat line.
    val low = hr.minOfOrNull { it.second } ?: 46.0
    val span = maxOf((hr.maxOfOrNull { it.second } ?: low) - low, 40.0)
}

/**
 * The day's entries, for My day and the sheet alike: scale taps, marks and moments from the phone's store, the moments only the server has from [d]
 * (`/today` of [date]), doses from [journal].
 */
internal suspend fun dayEntries(ctx: Context, date: LocalDate, d: JsonObject?, journal: List<Entry>): List<DayEntry> {
    val day = DaySpan(date)
    val stored = withContext(Dispatchers.IO) {
        SampleStore.get(ctx).readableDatabase.rawQuery(
            "SELECT ts, name, value FROM samples WHERE (name IN ('mood_energy', 'mood_valence', 'mark_1', 'mark_2', 'mark_3') OR name GLOB 'moment_*') AND ts >= ? AND ts < ? ORDER BY ts",
            arrayOf((day.from * 1000).toString(), (day.to * 1000).toString()),
        ).use { q -> buildList { while (q.moveToNext()) add(Metric(q.getString(1), value = q.getDouble(2), timestampMs = q.getLong(0))) } }
    }
    // A cancel (9; 2 for a mark or a moment) overwrote its tap in the store.
    val taps = stored.mapNotNull { m ->
        val scale = m.name.startsWith("mood_")
        if (m.value > if (scale) 5.0 else 1.0) null else DayEntry(m.timestampMs, m.name, if (scale) m.value.toInt() else null)
    }
    val now = d?.get("now").obj() // the latest dose of today and when it wears off
    val doses = journal.filter { it.date == date.toString() && it.kind == "medication" }.mapNotNull { e ->
        val t = runCatching { LocalTime.parse(e.value.orEmpty()) }.getOrNull() ?: return@mapNotNull null
        fun ms(on: LocalDate, at: LocalTime) = on.atTime(at).atZone(day.zone).toInstant().toEpochMilli()
        val end = now?.get("dose_end").str()?.takeIf { now?.get("dose").str() == e.value }?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
        DayEntry(ms(date, t), "dose", id = e.id, end = end?.let { ms(if (it > t) date else date.plusDays(1), it) })
    }
    // What the store holds at a second, a cancel included, is newer than the server's answer.
    val held = stored.mapTo(HashSet()) { it.name to it.timestampMs }
    val moments = (d?.get("moments") as? JsonArray).orEmpty().mapNotNull { it.obj() }.mapNotNull { m ->
        DayEntry(((m["ts"].num() ?: return@mapNotNull null) * 1000).toLong(), "moment_" + m["kind"].str().orEmpty())
    }.filter { (it.metric to it.ts) !in held }
    return (taps + doses + moments).sortedBy { it.ts }
}

/** The ring's [date]; [d] = its `/today` (workouts). A failed call leaves its part empty. */
internal suspend fun dayBody(ctx: Context, date: LocalDate, d: JsonObject?): DayBody = coroutineScope {
    val day = DaySpan(date)
    fun session(j: JsonElement?) = j.obj()?.get("session").obj()?.let { s -> (s["start"].num() ?: return@let null).toLong() to (s["end"].num() ?: return@let null).toLong() }
    val ownNight = async { session(Api.sleep(ctx, date.toString())) }
    // The night that starts this evening belongs to the next wake date.
    val nextNight = async { if (date < LocalDate.now()) session(Api.sleep(ctx, date.plusDays(1).toString())) else null }
    val pulse = Api.hr(ctx, date).obj()
    val hr = (pulse?.get("points") as? JsonArray).orEmpty().mapNotNull { o ->
        o.obj()?.let { p -> (p["t"].num() ?: return@let null).toLong() to (p["bpm"].num() ?: return@let null) }
    }.sortedBy { it.first }
    val moves = (d?.get("workouts") as? JsonArray).orEmpty().mapNotNull { it.obj() }.mapNotNull { w ->
        val s = w["start"].num()?.toLong() ?: return@mapNotNull null
        Triple(s, s + ((w["minutes"].num() ?: 0.0) * 60).toLong(), w["kind"].str().orEmpty().replaceFirstChar { it.uppercase() })
    }
    val own = ownNight.await()
    DayBody(
        listOfNotNull(own, nextNight.await()).map { (a, b) -> maxOf(a, day.from) to minOf(b, day.to) }.filter { it.first < it.second },
        own?.second?.takeIf { it in day.from until day.to }, hr, moves, own?.first, pulse != null,
    )
}

// ── Pure rules ─────────────────────────────────────────────────────────

/** Where the lens comes to rest for [min] (minutes of a day of [length]): the 30-minute grid; on today ([now] set) a half hour later than now minus 15 is now itself. */
internal fun settle(min: Float, now: Float?, length: Float = 1440f): Float {
    val g = (min.coerceIn(0f, now ?: (length - 30)) / 30).roundToInt() * 30f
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

/** The part buttons: name, range from..to (minutes of clock time, as all of these rules), where it takes the lens. The last is "Late" on an earlier day, "Now" on today. */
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

// ── The day and the notch ─────────────────────────────────────────

/** An entry's plain icon and its word; [things] = the names of the marks. */
private fun words(things: List<String>): (DayEntry) -> Pair<ImageVector, String> {
    return { e ->
        val k = e.metric.removePrefix("moment_")
        when {
            e.metric == "mood_energy" -> Icons.Rounded.LinearScale to "Energy ${e.v}"
            e.metric == "mood_valence" -> Icons.Rounded.LinearScale to "Mood ${e.v}"
            e.metric.startsWith("mark_") -> Icons.Rounded.Flag to things.getOrNull(e.metric.removePrefix("mark_").toInt() - 1).orEmpty().ifBlank { "Mark" }
            else -> (FEELING_ICONS[k] ?: INTAKES.firstOrNull { it.first == k }?.third ?: Icons.Rounded.HorizontalRule) to intakeLabel(k)
        }
    }
}

private fun LocalTime.minutes() = hour * 60 + minute

/** Something the user said: a 2 dp stroke. It leads a row, 24 dp tall unless [modifier] says otherwise. */
@Composable
internal fun Notch(modifier: Modifier = Modifier) = Box(modifier.size(2.dp, 24.dp).background(MaterialTheme.colorScheme.onSurface, CircleShape))

/** One entry of a day: the notch, a plain [icon], [title] over [detail], [time] at the end. [measured] = the ring or phone saw it, so the block of the Day row leads it. */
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

/** The day in words: "Asleep 23:33 to 06:21, now 19:40, 13 entries, ring off 13:20 to 13:55". [off] as [ringOff] gives it; one that reaches now is only a late sync. */
private fun dayText(b: DayBody?, day: DaySpan, now: Float, count: Int, off: List<Pair<Long, Long>>): String {
    fun span(p: Pair<Long, Long>) = "${clock(p.first.toDouble())} to ${clock(p.second.toDouble())}"
    val end = day.from + (now * 60).toLong()
    val today = now < day.length
    return (
        b?.sleep.orEmpty().map { (a, z) -> "asleep " + span((if (a == day.from) b?.bed ?: a else a) to z) } +
            listOfNotNull(if (today) "now ${clock(day.clock(now))}" else null, if (count == 1) "1 entry" else "$count entries") +
            b?.moves.orEmpty().map { (a, z, n) -> "$n ${span(a to z)}" } +
            off.map { if (today && it.second == end) "no readings since ${clock(it.first.toDouble())}" else "ring off ${span(it)}" }
        ).joinToString(", ").replaceFirstChar { it.uppercase() }
}

/** What the finger finds at minute [min] of the day: the minute the guide stands at, and the reading there with what was going on, "15:10 · 92 bpm · Walk". */
internal fun dayAt(min: Float, day: DaySpan, body: DayBody, off: List<Pair<Long, Long>>, end: Long): Pair<Float, String> {
    val at = minOf(day.from + (min * 60).toLong(), end)
    val hole = off.firstOrNull { at in it.first..it.second }
    val read = if (hole == null) body.hr.minByOrNull { abs(it.first - at) }?.takeIf { abs(it.first - at) <= 600 } else null
    val t = read?.first ?: at
    val what = listOfNotNull(
        read?.let { "${it.second.roundToInt()} bpm" },
        hole?.let { (a, b) -> if (b == end) "no readings since ${clock(a.toDouble())}" else "ring off ${clock(a.toDouble())}–${clock(b.toDouble())}" },
        if (body.sleep.any { t in it.first..it.second }) "asleep" else body.moves.firstOrNull { t in it.first..it.second }?.third,
    ).ifEmpty { listOf("no reading") }
    return (t - day.from) / 60f to (listOf(clock(t.toDouble())) + what).joinToString(" · ")
}

/** The entry at [i] of [es] in words, with its neighbours when they are within ten minutes: "18:00 Energy 3 · 18:01 Mood 3". */
internal fun loggedAt(es: List<DayEntry>, i: Int, word: (DayEntry) -> String): String =
    (i - 1..i + 1).mapNotNull(es::getOrNull).filter { abs(it.ts - es[i].ts) <= 600_000 }.groupBy { clock(it.ts / 1000.0) }
        .map { (time, e) -> "$time " + e.joinToString(", ", transform = word) }.joinToString(" · ")

/**
 * The day on Today, in three rows on one axis: the pulse, what the ring saw (worded blocks) and one notch per thing logged. [now] = minutes since midnight,
 * the day's length = it is over; [ringOff] = the server says the ring is off at this moment. A tap over the notches gives its entry to [onEntry].
 */
@Composable
internal fun DayChart(day: DaySpan, now: Float, entries: List<DayEntry>, body: DayBody?, things: List<String>, ringOff: Boolean, modifier: Modifier = Modifier, onEntry: (DayEntry) -> Unit) {
    val es = remember(entries) { entries.sortedBy { it.ts } }
    val b = body ?: DayBody(emptyList(), null, emptyList(), emptyList(), read = false)
    val end = day.from + (now * 60).toLong()
    val off = remember(body, end) { ringOff(b.hr.map { it.first }, b.sleep, day.from, end) }
    fun x(min: Float) = (min / day.length).coerceIn(0f, 1f)
    val xs = es.map { x(day.minute(it.ts)) }
    val step = remember { floatArrayOf(0f) } // how far apart the notches stand, as they were drawn: a finger finds the one it sees
    val panels = remember(body, off, es) {
        fun x(s: Long) = x((s - day.from) / 60f)
        // A null in every hole, so that the line breaks there.
        val pulse = b.hr.flatMapIndexed { i, (t, bpm) -> listOfNotNull(if (i > 0 && t - b.hr[i - 1].first > 1200) At(x(t), null) else null, At(x(t), bpm)) }
        val blocks = b.sleep.map { (a, z) -> Block(x(a), x(z), Tone.PALE, "Asleep") } +
            off.map { (a, z) -> Block(x(a), x(z), Tone.OFF, if (z == end && day.length > now && !ringOff) "no readings" else "ring off") } +
            b.moves.map { (a, z, name) -> Block(x(a), x(z), Tone.TERTIARY, name) }
        listOfNotNull(
            if (pulse.isEmpty()) null else Panel(56.dp, Scale(b.low, b.low + b.span, listOf(YLabel(b.low + b.span / 2, "Heart")))) {
                line(pulse, width = 1.5.dp)
                highLow(pulse, ring = true) { whole(it.y!!) }
            },
            if (blocks.isEmpty()) null else Panel(20.dp, laneScale(listOf("Day"), under = true)) { blocks(blocks) },
            Panel(20.dp, laneScale(listOf("You logged"), listOf("${es.size}"))) {
                step[0] = 4.dp.toPx() / area.width
                notches(xs)
            },
        )
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        if (b.hr.isEmpty()) EmptyPlot(if (b.read) "No heart rate readings yet" else "The ring's readings could not be loaded")
        if (b.hr.isEmpty() && b.sleep.isEmpty() && b.moves.isEmpty() && es.isEmpty()) return@Column
        val word = words(things)
        val chosen = remember { intArrayOf(-1) } // the notch under the finger; the plot calls [read] just before [onTap]
        Plot(
            dayText(body, day, now, es.size, off) + if (b.hr.isEmpty()) "" else ", heart rate ${whole(b.hr.minOf { it.second })} to ${whole(b.hr.maxOf { it.second })}",
            panels, listOf(0, 6, 12, 18).map { Tick(x(day.minute(LocalTime.of(it, 0))), clockHour(it)) } + Tick(1f, clockHour(24)),
            if (b.hr.isEmpty()) Modifier.padding(top = AppSpace.s) else Modifier, // under the sentence
            lines = if (now < day.length) listOf(VLine(x(now), "now", now = true)) else emptyList(),
            read = { at, y ->
                // The row of notches is the lowest: its share of the height, and the hours under it, belong to it.
                val shown = notchXs(xs, step[0], 1f)
                chosen[0] = if (y < when (panels.size) { 3 -> 0.8f; 2 -> 0.65f; else -> 0f }) -1 else shown.indices.minByOrNull { abs(shown[it] - at) } ?: -1
                if (chosen[0] >= 0) Reading(shown[chosen[0]], loggedAt(es, chosen[0]) { word(it).second })
                else dayAt(at * day.length, day, b, off, end).let { (m, text) -> Reading(x(m), text) }
            },
            onTap = { es.getOrNull(chosen[0])?.let(onEntry) },
        )
    }
}

/** Heights of the tape in px, top to bottom: the line itself at [y], the names under it, the pulse, the hours. The text rows grow with the font size. */
private class DayRows(d: Density) {
    val row = with(d) { 16.sp.toPx() }
    val y = with(d) { 18.dp.toPx() + LEVELS * row }
    val names = y + with(d) { 20.dp.toPx() }
    val pulse = names + row + with(d) { 2.dp.toPx() }
    val pulseEnd = pulse + with(d) { 40.dp.toPx() }
    val hours = pulseEnd + with(d) { 8.dp.toPx() }
    val height = hours + row
}
private const val LEVELS = 4 // rows of words over the line
private val TALL_HOUR = 90.dp

/**
 * The day from midnight as the sheet's tape, [TALL_HOUR] an hour with the minute [pos] in the middle: night asleep thick, the waking day thinner, no reading
 * a gap, a workout a crisp block, [now] the dot (the day's length = it is over: no dot), the hours ahead a hairline; the notches of [entries] across it with
 * their word and time ([things] names the marks), the pulse and the hours below. [lens] is said before the day in words.
 */
@Composable
private fun DayLine(day: DaySpan, now: Float, entries: List<DayEntry>, body: DayBody?, modifier: Modifier, things: List<String>, lens: String, pos: () -> Float) {
    val mid = day.from
    val length = day.length
    // Every hour of the day by its clock time (23 or 25 of them when the clocks change).
    val hours = remember(day) { (0..(length / 60).toInt()).map { h -> h * 60f to if (h * 60f == length) 24 else day.clock(h * 60f).hour } }
    val s = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val rows = remember(density) { DayRows(density) }
    val text = rememberTextMeasurer(cacheSize = 64) // every label of a drag frame comes from the cache
    val small = AppType.tab.copy(color = s.onSurfaceVariant)
    val es = remember(entries) { entries.sortedBy { it.ts } }
    val word = words(things)
    val icons = es.map { rememberVectorPainter(word(it).first) }
    val labels = es.map { e ->
        text.measure(buildAnnotatedString {
            withStyle(SpanStyle(color = s.onSurface, fontWeight = FontWeight.SemiBold)) { append(word(e).second) }
            append(" " + clock(e.ts / 1000.0))
        }, small)
    }
    val end = mid + (now * 60).toLong()
    val off = remember(body, end) { body?.let { b -> ringOff(b.hr.map { it.first }, b.sleep, mid, end) }.orEmpty() }
    val today = now < length
    val ppm = with(density) { TALL_HOUR.toPx() } / 60
    // Everything from here to the names is in px from midnight: a drag only moves it, so nothing is placed again on a frame.
    val r = with(density) { 7.dp.toPx() }
    // The notches stop short of the dot, so one logged just now stands beside it.
    val notches = remember(es, now, day, density) { with(density) { notchXs(es.map { day.minute(it.ts) * ppm }, 4.dp.toPx(), if (today) now * ppm - r - 4.dp.toPx() else length * ppm) } }
    // Where the bracket of an entry that lasts ends, and the time beside it.
    val ends = es.mapIndexed { i, e -> e.end?.let { maxOf(day.minute(it).coerceAtMost(length) * ppm, notches[i] + with(density) { 14.dp.toPx() }) to text.measure("c. " + clock(it / 1000.0), small) } }
    // The names under the line, the longest stretch first: one that finds no free place under its own stretch is left out.
    val names = remember(off, body, es, now, small, density) {
        with(density) {
            val clear = 4.dp.toPx()
            val boxes = ends.filterNotNull().map { (x, t) -> Rect(Offset(x + 5.dp.toPx(), rows.y + 15.dp.toPx() - t.size.height / 2f), t.size.toSize()) }.toMutableList()
            fun px(t: Long) = (t - mid) / 60f * ppm
            (off.filter { !today || it.second < end }.map { (a, b) -> Triple(a, b, "ring off") } + body?.moves.orEmpty()).sortedByDescending { it.second - it.first }.mapNotNull { (a, b, name) ->
                val t = text.measure(name, small)
                place(
                    t.size.toSize(), Offset((px(a) + px(b)) / 2, rows.names - clear), clear, clear, Rect(0f, rows.names, length * ppm, rows.names + t.size.height), boxes,
                    below = true, reach = maxOf(t.size.width.toFloat(), px(b) - px(a)) / 2,
                )?.let { boxes += it; t to it.topLeft }
            }
        }
    }
    val desc = "$lens. " + dayText(body, day, now, es.size, off)
    Spacer(
        modifier.fillMaxWidth().height(with(density) { rows.height.toDp() }).semantics { contentDescription = desc }.clipToBounds().drawBehind {
            val x0 = size.width / 2 - pos() * ppm
            val x = { m: Float -> x0 + m * ppm }
            val at = { t: Long -> x((t - mid) / 60f) }
            val y = rows.y
            val thick = 14.dp.toPx()
            val thin = 5.dp.toPx()
            fun line(a: Float, b: Float, color: Color, width: Float, cap: StrokeCap = StrokeCap.Butt) = drawLine(color, Offset(a, y), Offset(b, y), width, cap)
            // A short stretch still shows: at least 8 dp.
            fun wide(a: Float, b: Float) = 4.dp.toPx().let { h -> minOf(a, (a + b) / 2 - h) to maxOf(b, (a + b) / 2 + h) }

            // Nothing read yet is a hairline all day; else the hours ahead only.
            val known = !body?.hr.isNullOrEmpty()
            if (!known) line(x(0f), x(length), s.outlineVariant, 2.dp.toPx(), StrokeCap.Round)
            else {
                if (today) line(x(now) + r + 5.dp.toPx(), maxOf(x(length), x(now) + r + 5.dp.toPx()), s.outlineVariant, 2.dp.toPx(), StrokeCap.Round)
                line(x(0f) + if (body?.sleep?.firstOrNull()?.first == mid) thick / 2 else 0f, x(now), s.primary, thin) // square ends would show behind the round one
                off.forEach { (a, b) -> wide(at(a), at(b)).let { (p, q) -> line(p, q, s.surfaceContainer, thin + 2) } }
            }
            body?.sleep?.forEach { (a, b) -> line(at(a) + thick / 2, maxOf(at(b) - thick / 2, at(a) + thick / 2), s.primary, thick, StrokeCap.Round) }
            body?.moves?.forEach { (a, b, _) -> wide(at(a), at(b)).let { (p, q) -> line(p, q, s.tertiary, thick) } }

            names.forEach { (t, place) -> drawText(t, topLeft = Offset(x0 + place.x, place.y)) }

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

            val xs = notches.map { x0 + it }
            val gap = 22.dp.toPx() // the notch's icon
            val levels = labelLevels(xs, labels.map { gap + it.size.width + 4.dp.toPx() }, LEVELS)
            xs.forEach { drawRect(s.surfaceContainer, Offset(it - 3.dp.toPx(), y - 8.dp.toPx()), Size(6.dp.toPx(), 16.dp.toPx())) }
            es.indices.forEach { i ->
                val nx = xs[i]
                val level = levels[i]
                val top = if (level != null) y - 10.dp.toPx() - (level + 1) * rows.row else y - 9.dp.toPx()
                val bottom = y + 10.dp.toPx()
                drawLine(s.onSurface, Offset(nx, top), Offset(nx, bottom), 2.dp.toPx(), StrokeCap.Round)
                if (level != null) {
                    val icon = 13.dp.toPx()
                    translate(nx + 6.dp.toPx(), top + (rows.row - icon) / 2) { with(icons[i]) { draw(Size(icon, icon), colorFilter = ColorFilter.tint(s.onSurface)) } }
                    drawText(labels[i], topLeft = Offset(nx + gap, top + (rows.row - labels[i].size.height) / 2))
                }
                // What lasts: a bracket from the notch under the line, ending in dots because its end is an estimate.
                ends[i]?.let { (stop, time) ->
                    val xe = x0 + stop
                    val by = y + 15.dp.toPx()
                    val k = 3.dp.toPx()
                    val path = Path().apply {
                        moveTo(nx, bottom)
                        lineTo(nx, by - k)
                        quadraticTo(nx, by, nx + k, by)
                        lineTo(xe - 11.dp.toPx(), by)
                    }
                    drawPath(path, s.onSurface, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
                    repeat(3) { drawCircle(s.onSurface, 0.75.dp.toPx(), Offset(xe - it * 3.5.dp.toPx(), by)) }
                    drawText(time, topLeft = Offset(xe + 5.dp.toPx(), by - time.size.height / 2f))
                }
            }

            for ((m, h) in hours) {
                val l = text.measure("%02d".format(h), small)
                drawText(l, topLeft = Offset(x(m) - l.size.width / 2f, rows.hours))
                drawLine(s.outline, Offset(x(m), rows.hours - 5.dp.toPx()), Offset(x(m), rows.hours - 2.dp.toPx()), 1.dp.toPx())
            }
        },
    )
}

// ── The Fill-in sheet ──────────────────────────────────────────────────

/**
 * Fill in a day, all of it: [last] or the day before it, what its evening suggests, the tape under its lens with the chips that log at the lens time,
 * then the whole day ([DayForm]). It opens on [start] (1 = [last], 0 = the day before) and keeps these two dates while it is open: past midnight their
 * names change, not the days. [today] is the `/today` body and [journal] the journal Today holds. Writes go to [writeScope], so a pending note or blood
 * pressure is saved when the sheet closes. [onNote] saves a NowCard note (key, text) and says whether it worked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MyDaySheet(
    today: JsonObject, last: LocalDate, start: Int, journal: List<Entry>?, things: List<String>, medTime: String, medStarted: String?,
    onNote: suspend (String, String) -> Boolean, onBreathe: () -> Unit, onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var chosen by remember(start) { mutableIntStateOf(start) }
    val date = last.minusDays(1L - chosen)
    var now by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDate.now()
            delay((DaySpan(now).to * 1000 - System.currentTimeMillis()).coerceIn(1, 20_000)) // short, as the clock of a delay stops while the phone sleeps
        }
    }
    LifecycleResumeEffect(Unit) { now = LocalDate.now(); onPauseOrDispose {} }
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = AppSpace.l).padding(bottom = AppSpace.xl),
            verticalArrangement = Arrangement.spacedBy(AppSpace.m),
        ) {
            val names = remember(last, now) { listOf(dayLabel(last.minusDays(1)), dayLabel(last)) }
            Row(Modifier.fillMaxWidth().padding(horizontal = AppSpace.xs), verticalAlignment = Alignment.CenterVertically) {
                Text("My day", style = AppType.title, modifier = Modifier.weight(1f))
                Box(Modifier.width(200.dp)) { Segmented(names, chosen) { if (it != chosen) { chosen = it; haptic.tick() } } }
            }
            key(date) {
                var entries by remember { mutableStateOf<List<DayEntry>?>(null) }
                var body by remember { mutableStateOf<DayBody?>(null) }
                var es by remember { mutableStateOf(journal.orEmpty().filter { it.date == date.toString() }) }
                // The form takes its note and blood pressure from the journal once, so it waits for it; false = no journal came and none was saved.
                var loaded by remember { mutableStateOf<Boolean?>(null) }
                var pending by remember { mutableIntStateOf(0) }
                var writes by remember { mutableIntStateOf(0) }
                // A reload read before or during a write would drop that write's notch: it counts only if no write began or is on its way.
                suspend fun reload(): JsonObject? = coroutineScope {
                    val seen = writes
                    val answer = async { Api.today(ctx, date).obj() }
                    val j = Api.journal(ctx, journalDays(date))?.let(::parseJournal) ?: journal
                    val d = answer.await()
                    val read = dayEntries(ctx, date, d, j.orEmpty())
                    if (pending == 0 && seen == writes) {
                        entries = read
                        if (j != null) es = j.filter { it.date == date.toString() }
                        loaded = j != null || loaded == true
                    }
                    d
                }
                LaunchedEffect(Unit) { val d = reload(); body = dayBody(ctx, date, d) }
                fun write(store: suspend () -> Unit, send: suspend () -> Unit) {
                    pending++; writes++
                    writeScope.launch { try { inOrder(store, send) } finally { pending--; reload() } }
                }
                val failed = { Toast.makeText(ctx, "Not saved. Try again.", Toast.LENGTH_SHORT).show() }
                // `/today.suggest` belongs to the wake date; what it suggests happened the evening before.
                today["suggest"].obj()?.takeIf { today["date"].str() == date.plusDays(1).toString() }?.let { Suggestion(date.toString(), it, es) { b -> write({}, b) } }
                DayFill(
                    date, date == now, entries.orEmpty(), body, things, ctx.hiddenTiles,
                    onAdd = { metric, v, at ->
                        // On the tape at once; a dose waits for the server.
                        val e = DayEntry(at, metric, v, wait = true)
                        entries = entries.orEmpty() + e
                        val value = v?.toDouble() ?: 1.0
                        var ts = at
                        write({
                            if (metric != "dose") {
                                ts = storeTap(ctx, metric, value, at)
                                entries = entries.orEmpty().map { if (it === e) DayEntry(ts, metric, v) else it }
                            }
                        }) {
                            if (metric == "dose") {
                                val hm = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
                                val id = Api.addJournal(ctx, date.toString(), "medication", hm)
                                entries = if (id == null) entries.orEmpty().filter { it !== e } else entries.orEmpty().map { if (it === e) DayEntry(at, "dose", id = id) else it }
                                if (id == null) failed()
                            } else pushSample(ctx, metric, value, ts)
                        }
                    },
                    onRemove = { e ->
                        entries = entries.orEmpty().filter { it !== e }
                        val cancel = if (e.v != null) 9.0 else 2.0
                        write({ if (e.metric != "dose") storeSamples(ctx, Metric(e.metric, value = cancel, timestampMs = e.ts)) }) {
                            if (e.metric != "dose") pushSample(ctx, e.metric, cancel, e.ts) else if (!Api.deleteJournal(ctx, e.id!!)) failed()
                        }
                    },
                    nowCard = { f, close -> NowCard(f, today, { onNote("now_$f", it) }, { onDismiss(); onBreathe() }, close) },
                )
                when (loaded) {
                    true -> DayForm(date.toString(), es, medTime, medStarted) { b -> write({}, b) }
                    false -> InsetCard { EmptyState(Icons.Rounded.CloudOff, "Could not load the rest of this day", "What you log above is kept on the phone.") }
                    null -> Loading()
                }
            }
        }
    }
}

/** `/journal?days=` that reaches back to [date]: 2 for yesterday, more for a sheet left open past midnight. */
internal fun journalDays(date: LocalDate) = (ChronoUnit.DAYS.between(date, LocalDate.now()).toInt() + 1).coerceAtLeast(2)

/**
 * The timed part of the sheet for one [date]: readout, tape and part buttons, then "I felt" and "I had". [entries] and [body] are drawn as they are;
 * [onAdd] (metric, scale value, epoch ms) and [onRemove] do the writing. [nowCard] draws the reply card for a feeling (key, close).
 */
@Composable
internal fun DayFill(
    date: LocalDate, today: Boolean, entries: List<DayEntry>, body: DayBody?, things: List<String>, hidden: Set<String>,
    onAdd: (String, Int?, Long) -> Unit, onRemove: (DayEntry) -> Unit, nowCard: @Composable (String, () -> Unit) -> Unit,
) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val reduce = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val day = remember(date) { DaySpan(date) }
    fun clockNow() = day.minute(System.currentTimeMillis()).coerceIn(0f, day.length)
    var nowMin by remember { mutableFloatStateOf(clockNow()) }
    val limit = if (today) nowMin else null
    fun atWake(wake: Long) = (ceil(day.minute(wake * 1000) / 30) * 30).coerceAtMost(day.length - 30)
    var pos by remember { mutableFloatStateOf(if (today) nowMin else body?.wake?.let(::atWake) ?: day.minute(LocalTime.NOON)) }
    // Yesterday opens at wake: it may load after the sheet opened, so follow it until the lens is first moved.
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(body?.wake) { if (!today && !touched) body?.wake?.let { pos = atWake(it) } }
    var exact by remember { mutableStateOf(false) } // a time picked in the dialog stays to the minute
    // Read through derivedStateOf: a drag frame recomposes the sheet only when the lens enters another slot; the tape reads [pos] when it draws.
    val lens by remember(today) { derivedStateOf { if (exact) pos else settle(pos, if (today) nowMin else null, day.length) } }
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
            else animate(pos, to, velocity, spring(Spring.DampingRatioNoBouncy, Spring.StiffnessLow)) { v, _ -> pos = v.coerceIn(0f, limit ?: day.length) }
        }
    }
    // A tick each time the lens enters another half hour.
    LaunchedEffect(today) {
        snapshotFlow { if (today && lens >= nowMin - 0.5f) -1f else floor(lens / 30) }.distinctUntilChanged().drop(1).collect { haptic.tick() }
    }
    var reply by remember { mutableStateOf<Pair<String, String>?>(null) } // the NowCard's feeling and the metric it answers
    LaunchedEffect(atNow) { if (!atNow) reply = null }
    val lensEntries = entries.filter { inLens(day.minute(it.ts), lens, atNow) }
    fun held(metric: String) = lensEntries.lastOrNull { it.metric == metric }
    // At now too it stays inside the day the sheet names, should midnight pass under the finger.
    fun at(): Long = if (atNow) minOf(System.currentTimeMillis() / 1000, day.to - 1) * 1000 else (day.from + lens.toInt() * 60L) * 1000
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
                val t = day.clock(lens)
                Text(if (atNow) "Now" else "≈ " + clock(t), style = AppType.headline.copy(fontFamily = AppType.title.fontFamily, fontWeight = FontWeight.Bold), color = c.onTint)
                Text(if (atNow) clock(LocalTime.now()) else partOfDay(t.minutes()), style = AppType.footnote, color = c.onTint.copy(alpha = 0.85f))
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
        Tape(day, today, nowMin, { pos }, lens, atNow, entries, body, things, ::move, ::go)
        // Part buttons.
        Row(Modifier.fillMaxWidth().padding(start = AppSpace.m, end = AppSpace.m, top = AppSpace.s, bottom = AppSpace.m), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val on = partOn(day.clock(lens).minutes().toFloat(), atNow, today)
            val nowClock = if (today) day.clock(nowMin).let { it.toSecondOfDay() / 60f } else null
            val large = LocalDensity.current.fontScale > LARGE_FONT // then a long name needs more room than a short one
            PARTS.forEachIndexed { i, p ->
                val to = partTarget(i, nowClock)?.let { if (it == nowClock) nowMin else day.minute(LocalTime.ofSecondOfDay((it * 60).toLong())) }
                val lit = on == i
                Box(
                    Modifier.weight(if (large) p.name.length.coerceAtLeast(5).toFloat() else 1f).height(30.dp).graphicsLayer { alpha = if (to == null) 0.35f else 1f }
                        .clip(RoundedCornerShape(50)).background(if (lit) c.tint else c.emptySegment)
                        .clickable(enabled = to != null, role = Role.Button) { haptic.tick(); to?.let { go(it) } },
                    contentAlignment = Alignment.Center,
                ) {
                    val style = AppType.footnote.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                    Text(if (today && i == PARTS.lastIndex) "Now" else p.name, style = style, color = if (lit) c.onTint else c.label, maxLines = 1, softWrap = false, autoSize = shrinking(style))
                }
            }
        }
    }

    // The lens says the time; only a screen reader hears it again.
    val where = if (atNow) "right now" else "around " + clock(day.clock(lens))
    // Chosen when logged that day, with the time of the entry in the lens, else of the last one. A tap takes away only the entry in the lens.
    @Composable fun chip(metric: String, label: String, icon: ImageVector) {
        val e = held(metric) ?: entries.filter { it.metric == metric }.maxByOrNull { it.ts }
        Chip(label, e != null, { haptic.tick(); toggle(metric) }, icon, e?.let { clock(it.ts / 1000.0) })
    }
    Section("I felt", said = "I felt, $where") {
        Column(Modifier.padding(AppSpace.l)) {
            StopSlider("Energy", "flat to wired", held("mood_energy")?.v) { toggle("mood_energy", it) }
            StopSlider("Mood", "low to good", held("mood_valence")?.v) { toggle("mood_valence", it) }
            FlowRow(Modifier.padding(top = AppSpace.s), horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                FEELINGS.forEach { chip("moment_$it", intakeLabel(it), FEELING_ICONS.getValue(it)) }
                things.forEachIndexed { i, name -> if (name.isNotBlank()) chip("mark_${i + 1}", name, Icons.Rounded.Flag) }
            }
        }
    }
    // The reply card answers a feeling (or a low / wired scale) logged at now, while it stays in the lens.
    reply?.takeIf { atNow }?.let { (f, _) -> nowCard(f) { reply = null } }
    val intakes = INTAKES.filter { it.first !in hidden }
    if (intakes.isNotEmpty()) Section("I had", said = "I had, $where") {
        FlowRow(Modifier.padding(horizontal = AppSpace.l, vertical = AppSpace.s), horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            intakes.forEach { (k, label, icon) -> chip(if (k == "dose") "dose" else "moment_$k", label, icon) }
        }
    }
    if (picking) TimePickDialog(day.clock(lens).format(DateTimeFormatter.ofPattern("HH:mm")), { picking = false }) { hm ->
        picking = false
        val m = day.minute(LocalTime.parse(hm))
        if (today && m > nowMin) return@TimePickDialog Toast.makeText(ctx, "Pick a time earlier today.", Toast.LENGTH_SHORT).show()
        job?.cancel(); touched = true
        pos = m; exact = true
    }
}

/** The day line sideways under the fixed lens: drag and fling to settle on the half hour, a tap brings that spot under the lens. */
@Composable
private fun Tape(day: DaySpan, today: Boolean, nowMin: Float, pos: () -> Float, lens: Float, atNow: Boolean, entries: List<DayEntry>, body: DayBody?, things: List<String>, move: (Float) -> Unit, go: (Float, Float) -> Unit) {
    val s = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val rows = remember(density) { DayRows(density) }
    val reduce = LocalReduceMotion.current
    val ppm = with(density) { TALL_HOUR.toPx() } / 60
    val limit = if (today) nowMin else null
    var drag by remember { mutableFloatStateOf(0f) } // the lens while a finger moves it
    val decay = remember { exponentialDecay<Float>() }
    val held = entries.count { inLens(day.minute(it.ts), lens, atNow) }
    Box(Modifier.fillMaxWidth()) {
        DayLine(
            day, if (today) nowMin else day.length, entries, body,
            Modifier
                .draggable(
                    rememberDraggableState { d -> drag = (drag - d / ppm).coerceIn(0f, limit ?: day.length); move(drag) }, Orientation.Horizontal,
                    onDragStarted = { drag = pos(); move(drag) },
                    onDragStopped = { v ->
                        val vm = -v / ppm
                        go(settle(if (reduce) drag else decay.calculateTargetValue(drag, vm), limit, day.length), vm)
                    },
                )
                .pointerInput(limit) { detectTapGestures { o -> go(settle(pos() + (o.x - size.width / 2) / ppm, limit, day.length), 0f) } }
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction("30 minutes earlier") { go(settle(lens - 30, limit, day.length), 0f); true },
                        CustomAccessibilityAction("30 minutes later") { go(settle(lens + 30, limit, day.length), 0f); true },
                    )
                },
            things, (if (atNow) "Day line, lens at now" else "Day line, lens at ${clock(day.clock(lens))}") + ", $held entries in the lens", pos,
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
