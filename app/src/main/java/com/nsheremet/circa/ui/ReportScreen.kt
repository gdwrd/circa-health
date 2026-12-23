package com.nsheremet.circa.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.DirectionsBike
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.HorizontalRule
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SelfImprovement
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.work.WorkManager
import com.nsheremet.circa.SyncWorker
import com.nsheremet.circa.Prefs.cloudKey
import com.nsheremet.circa.Prefs.reportProvider
import com.nsheremet.circa.Prefs.reportWriter
import com.nsheremet.circa.writerReady
import com.nsheremet.circa.writeReports
import com.nsheremet.circa.writeWeek
import com.nsheremet.circa.updateSince
import com.nsheremet.circa.updates
import com.nsheremet.circa.writeUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

// AI6: the Reports page. Each `/report` card shows its written note (reports.json, when its hash still matches) or its fallback.

/** [written] is the model's note, null when the card shows its [fallback]; [pending]: reports.json has no entry (not written yet); [date]: the report's day; [writer]: the stored entry's, null when unknown. */
internal data class ReportCard(val kind: String, val verdict: String?, val advice: List<String>, val fallback: String, val written: String?, val pending: Boolean, val date: LocalDate, val facts: List<String> = emptyList(), val writer: String? = null) {
    val note get() = written ?: fallback
}

private val pageOrder = listOf("today", "night", "yesterday", "tonight", "body")

/** Writer off or not ready (no model, no key or no cloud model): every card shows its fallback (PLAN12 "Empty and off states"). */
internal fun reportsOff(ctx: Context) = !ctx.reportWriter || !writerReady(ctx)

/** `/report` cards in page order (`body` second when it says `watch`) with their notes from `filesDir/reports.json`. Blocking I/O. */
internal fun reportCards(ctx: Context, reply: JsonElement?): List<ReportCard> {
    val o = reply as? JsonObject ?: return emptyList()
    val date = (o["date"] as? JsonPrimitive)?.content ?: return emptyList()
    return cardsOf(o, date, if (reportsOff(ctx)) null else savedReports(ctx))
        .sortedBy { if (it.kind == "body" && it.verdict == "watch") 0.5 else pageOrder.indexOf(it.kind).let { i -> if (i < 0) 99.0 else i.toDouble() } }
}

/** LW5: `/report/week` cards in the backend's order with their notes from `filesDir/weeks.json`; advice lines end with a full stop. Blocking I/O. */
internal fun weekCards(ctx: Context, reply: JsonObject?, start: String? = null): List<ReportCard> {
    val day = (reply?.get("start") as? JsonPrimitive)?.content ?: start ?: return emptyList()
    val saved = if (reportsOff(ctx)) null else savedReports(ctx, "weeks.json")
    // PW1: no reply (offline): the week's stored entries, in stored order, without graphs.
    val o = reply ?: JsonObject(mapOf("cards" to JsonArray(saved.orEmpty().filterKeys { it.startsWith("$day/") }
        .mapNotNull { (k, e) -> (e as? JsonObject)?.let { JsonObject(it + ("kind" to JsonPrimitive(k.substringAfter("/")))) } })))
    return cardsOf(o, day, saved)
        .map { c -> c.copy(advice = c.advice.map { if (it.trimEnd().endsWith(".")) it else it.trimEnd() + "." }) }
}

/** PW1: the week starts in weeks.json other than [last], newest first, each with its stored focus line. Blocking I/O. */
private fun pastWeeks(ctx: Context, last: String): List<Pair<String, String?>> {
    val s = savedReports(ctx, "weeks.json")
    return s.keys.map { it.substringBefore("/") }.distinct().filter { it != last }.sortedDescending().map { d ->
        d to ((s["$d/week_overview"] as? JsonObject)?.get("advice") as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.content }
    }
}

/** "9 to 15 Nov"; across months "30 Nov to 6 Dec"; another year "2 to 8 Nov 2025". */
private fun weekRange(start: String): String {
    val s = LocalDate.parse(start)
    val e = s.plusDays(6)
    val m = java.time.format.DateTimeFormatter.ofPattern("MMM", Locale.getDefault())
    return "${s.dayOfMonth}${if (s.month != e.month) " " + s.format(m) else ""} to ${e.dayOfMonth} ${e.format(m)}" +
        if (e.year != LocalDate.now().year) " ${e.year}" else ""
}

/** The reply's cards with their stored notes, `saved` keyed `"<day>/<kind>"`. */
internal fun cardsOf(o: JsonObject, day: String, saved: JsonObject?): List<ReportCard> =
    (o["cards"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { c ->
        val kind = (c["kind"] as? JsonPrimitive)?.content.orEmpty()
        val fallback = (c["fallback"] as? JsonPrimitive)?.content.orEmpty()
        // DT1: a stored note stays whatever the card's hash is now (written once a day).
        val e = saved?.get("$day/$kind") as? JsonObject
        ReportCard(kind, (c["verdict"] as? JsonPrimitive)?.contentOrNull, (c["advice"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
            fallback, (e?.get("text") as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() && it != fallback }, e == null || (e["text"] as? JsonPrimitive)?.content.isNullOrEmpty(), LocalDate.parse(day),
            (c["facts"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(), (e?.get("writer") as? JsonPrimitive)?.contentOrNull)
    }

/** Whether the phone wrote a note among [cards] and [updates] and no cloud model had a part in the others ("none": a fallback). An unknown writer counts as cloud. */
internal fun writtenOnPhone(cards: List<ReportCard>, updates: List<JsonObject>): Boolean {
    val writers = cards.filter { !it.pending }.map { it.writer } + updates.map { (it["writer"] as? JsonPrimitive)?.contentOrNull }
    return "phone" in writers && writers.all { it == "phone" || it == "none" }
}

/** [date]'s cards, or null when the backend gave nothing (not even a cached reply). */
internal suspend fun loadReport(ctx: Context, date: LocalDate = LocalDate.now()): Pair<JsonElement, List<ReportCard>>? =
    Api.report(ctx, date)?.let { r -> r to withContext(Dispatchers.IO) { reportCards(ctx, r) } }

/** App provides both so the Today hero can grow into the page's first card. */
@OptIn(ExperimentalSharedTransitionApi::class)
internal val LocalShared = compositionLocalOf<SharedTransitionScope?> { null }
internal val LocalNavScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.hero(): Modifier {
    val s = LocalShared.current ?: return this
    val a = LocalNavScope.current ?: return this
    return with(s) { this@hero.sharedBounds(rememberSharedContentState("report-hero"), a, resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds) }
}

private fun title(kind: String): Pair<String, ImageVector> = when (kind) {
    "today" -> "Today" to Icons.Rounded.WbSunny
    "night" -> "Last night" to Icons.Rounded.Bedtime
    "yesterday" -> "Yesterday" to Icons.Rounded.DirectionsWalk
    "tonight" -> "Tonight" to Icons.Rounded.NightsStay
    "week_overview" -> "Overview" to Icons.Rounded.DateRange
    "week_sleep" -> "Sleep" to Icons.Rounded.Bedtime
    "week_activity" -> "Activity" to Icons.Rounded.DirectionsWalk
    "week_body" -> "Body" to Icons.Rounded.MonitorHeart
    "week_mind" -> "Mind" to Icons.Rounded.SelfImprovement
    "week_effects" -> "What went with what" to Icons.Rounded.Flag
    else -> "Body signals" to Icons.Rounded.MonitorHeart
}

/**
 * One card. [writing]: a write is running, so a [ReportCard.pending] card shows [Loading] until its note lands.
 * [rail] (DT4, the page's hero): the note becomes the timeline's morning node written at [morningAt]; [after] draws the rest of the rail.
 */
@Composable
internal fun ReportCardView(
    card: ReportCard, modifier: Modifier = Modifier, writing: Boolean = false,
    rail: Boolean = false, morningAt: Long? = null, after: (@Composable () -> Unit)? = null, week: JsonObject? = null,
) {
    val waiting = writing && card.pending
    val c = AppTheme.colors
    val hero = card.kind == "today"
    InsetCard(modifier) {
        Column(Modifier.fillMaxWidth().padding(AppSpace.l)) {
            val (title, icon) = title(card.kind)
            // DT4: an earlier day's first card is named by its weekday, not "Today".
            val name = if (hero && card.date != LocalDate.now()) card.date.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault()) else title
            Row(verticalAlignment = Alignment.CenterVertically) {
                LeadIcon(icon, 28.dp)
                Text(name, style = AppType.subhead.copy(fontWeight = FontWeight.SemiBold), color = c.tint, modifier = Modifier.padding(start = AppSpace.s).weight(1f))
            }
            if (hero) Text(card.verdict.orEmpty().replaceFirstChar { it.titlecase(Locale.getDefault()) }, style = AppType.largeTitle, modifier = Modifier.padding(top = AppSpace.m, bottom = AppSpace.s))
            if (rail) {
                // DT4: the morning note is the rail's first node; [after] adds the day's events, updates and the pill.
                RailRow(first = true, last = after == null, node = 28.dp, nodeTop = 0.dp, dot = { LeadIcon(Icons.Rounded.WbSunny, 28.dp) }) {
                    Column {
                        NodeHeader(morningAt?.toDouble(), "Morning")
                        CardBody(card, waiting, hero, week)
                    }
                }
                after?.invoke()
            } else CardBody(card, waiting, hero, week)
        }
    }
}

@Composable
private fun CardBody(card: ReportCard, waiting: Boolean, hero: Boolean, week: JsonObject?) {
    val c = AppTheme.colors
    Column {
            // LW6: the effects card shows its facts as rows in place of the note.
            if (card.kind == "week_effects" && card.facts.isNotEmpty()) Column(Modifier.padding(top = AppSpace.xs)) {
                card.facts.forEachIndexed { i, f ->
                    if (i > 0) Hairline()
                    Text(clockText(if (f.trimEnd().endsWith(".")) f else f.trimEnd() + "."), style = AppType.note, modifier = Modifier.padding(vertical = AppSpace.m))
                }
            } else
            // While writing: the loading ring (null) first, the written note cross-fades in.
            Crossfade(
                if (waiting) null else card.note,
                // Capped measure: the full-width hero on an unfolded screen would run ~100 characters a line.
                Modifier.padding(top = if (hero) AppSpace.xs else AppSpace.m).widthIn(max = 640.dp).animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
                spring(stiffness = Spring.StiffnessMediumLow), label = "note",
            ) { if (it == null) Loading() else Text(clockText(it), style = AppType.note) }
            // The fallback already ends with the advice lines: show a row only for a line it does not contain.
            val advice = card.advice.filter { card.written != null || waiting || !card.fallback.contains(it.trim().removeSuffix("."), ignoreCase = true) }
            if (advice.isNotEmpty()) {
                Hairline(Modifier.padding(top = AppSpace.l, bottom = AppSpace.m))
                AdviceRows(advice)
            }
            // Fixed text from the app, never the model's (PLAN12: Body signals keeps today's rules).
            if (card.kind == "body" && card.verdict == "watch") Text(
                "See a doctor if you feel unwell.", style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(top = AppSpace.m),
            )
            val ctx = LocalContext.current
            var graph by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
            LaunchedEffect(card.kind, card.verdict, card.date) { graph = runCatching { graphFor(ctx, card, week) }.getOrNull() }
            graph?.let { g ->
                Hairline(Modifier.padding(top = AppSpace.l, bottom = AppSpace.m))
                g()
            }
    }
}

@Composable
private fun AdviceRows(advice: List<String>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(AppSpace.m)) {
        advice.forEach { line ->
            Row {
                Icon(Icons.Rounded.CheckCircle, null, tint = AppTheme.colors.tint, modifier = Modifier.size(20.dp))
                Text(clockText(line), style = AppType.subhead.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(start = AppSpace.s))
            }
        }
    }
}

/**
 * One timeline entry: a 28 dp gutter holding [dot] ([node] tall, [nodeTop] down) on the rail, then [content].
 * Rows touch, so each draws its own rail segments above and below its node and the rail reads as one line.
 */
@Composable
private fun RailRow(first: Boolean, last: Boolean, node: Dp, nodeTop: Dp, dot: @Composable () -> Unit, content: @Composable () -> Unit) {
    val gap = if (first) 0.dp else AppSpace.l
    val rail = AppTheme.colors.separator
    Row(
        Modifier.fillMaxWidth().drawBehind {
            val x = 14.dp.toPx()
            val top = (gap + nodeTop).toPx()
            val pad = 4.dp.toPx()
            if (!first) drawLine(rail, Offset(x, 0f), Offset(x, top - pad), 2.dp.toPx())
            if (!last) drawLine(rail, Offset(x, top + node.toPx() + pad), Offset(x, size.height), 2.dp.toPx()) // butt ends: segments meet without darker seams
        }.padding(top = gap),
    ) {
        Box(Modifier.width(28.dp).padding(top = nodeTop), contentAlignment = Alignment.TopCenter) { dot() }
        Box(Modifier.weight(1f).padding(start = AppSpace.m)) { content() }
    }
}

/** A note's first line, 28 dp tall to sit level with its node: the time in the time column, then what it is. */
@Composable
private fun NodeHeader(at: Double?, what: String) {
    Row(Modifier.height(28.dp), verticalAlignment = Alignment.CenterVertically) {
        if (at != null) TimeCol(at)
        Text(what, style = AppType.footnote.copy(fontWeight = FontWeight.SemiBold), color = AppTheme.colors.tint)
    }
}

@Composable
private fun TimeCol(at: Double) =
    Text(clock(at), style = AppType.footnote.copy(fontFeatureSettings = "tnum"), color = AppTheme.colors.secondaryLabel, modifier = Modifier.width(if (clock(0.0).length > 5) 72.dp else 48.dp)) // "12:55 PM" needs more than "12:55"

private fun JsonObject.t() = this["t"].num() ?: 0.0
private fun JsonObject.isEvening() = (this["evening"] as? JsonPrimitive)?.content == "true"

/** `/timeline` events in rows: an event within half an hour of a row's first event joins that row. */
internal fun halfHours(events: List<JsonObject>): List<List<JsonObject>> =
    events.sortedBy { it.t() }.fold(mutableListOf<MutableList<JsonObject>>()) { rows, e ->
        if (rows.isNotEmpty() && e.t() - rows.last().first().t() < 1800) rows.last() += e else rows += mutableListOf(e)
        rows
    }

private fun JsonObject.kind() = (this["kind"] as? JsonPrimitive)?.content.orEmpty()

/** The event kinds the ring or the phone saw; every other kind is something the user said. */
private val MEASURED = mapOf(
    "wake" to Icons.Rounded.WbTwilight, "walk" to Icons.Rounded.DirectionsWalk, "steps" to Icons.Rounded.DirectionsWalk,
    "run" to Icons.Rounded.DirectionsRun, "ride" to Icons.Rounded.DirectionsBike, "workout" to Icons.Rounded.FitnessCenter,
)

@Composable
private fun eventIcon(kind: String): ImageVector =
    MEASURED[kind] ?: FEELING_ICONS[kind] ?: INTAKES.firstOrNull { it.first == kind }?.third ?: Icons.Rounded.HorizontalRule

/** On the rail: a notch across it for a row with something the user said, else the block of a measured entry, as in [EntryRow]. */
@Composable
private fun EventMark(row: List<JsonObject>) = Box(Modifier.size(14.dp, 8.dp), contentAlignment = Alignment.Center) {
    if (row.any { it.kind() !in MEASURED }) Notch(Modifier.size(14.dp, 2.dp))
    else Box(Modifier.size(10.dp, 8.dp).background(MaterialTheme.colorScheme.tertiary))
}

/** One quiet row: time, the icons, the labels. */
@Composable
private fun EventRow(row: List<JsonObject>) {
    Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        TimeCol(row.first().t())
        Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) { row.forEach { Icon(eventIcon(it.kind()), null, tint = AppTheme.colors.label, modifier = Modifier.size(20.dp)) } }
        Text(
            row.joinToString(", ") { (it["label"] as? JsonPrimitive)?.content.orEmpty() },
            style = AppType.subhead, color = AppTheme.colors.secondaryLabel, modifier = Modifier.padding(start = AppSpace.s),
        )
    }
}

/** An update entry; no `text` = being written ([Loading]), the note cross-fades in when it lands. */
@Composable
private fun UpdateEntry(u: JsonObject, what: String) {
    Column {
        NodeHeader(u["at"].num() ?: (System.currentTimeMillis() / 1000.0), what)
        Crossfade(
            (u["text"] as? JsonPrimitive)?.content,
            Modifier.padding(top = AppSpace.xs).widthIn(max = 640.dp).animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
            spring(stiffness = Spring.StiffnessMediumLow), label = "update",
        ) { if (it == null) Loading() else Text(clockText(it), style = AppType.note) }
        val advice = (u["advice"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
        if (advice.isNotEmpty()) AdviceRows(advice, Modifier.padding(top = AppSpace.m))
    }
}

/** Ring sync first, as Settings' "Sync now" ([SyncWorker.runNow]), then wait for that run to end, at most 90 s. */
private suspend fun syncAndWait(ctx: Context) {
    val wm = WorkManager.getInstance(ctx)
    val flow = wm.getWorkInfosForUniqueWorkFlow("ring_sync")
    val before = flow.first().map { it.id }.toSet()
    SyncWorker.runNow(ctx)
    withTimeoutOrNull(90_000) {
        val mine = flow.first { l -> l.any { it.id !in before } }.filter { it.id !in before }
        // Two new runs: ours already ended and chained the next one (its REPLACE deletes ours, hence null).
        if (mine.size == 1) wm.getWorkInfoByIdFlow(mine[0].id).first { it == null || it.state.isFinished }
    }
}

private fun savedReports(ctx: Context, name: String = "reports.json"): JsonObject =
    runCatching { Json.parseToJsonElement(File(ctx.filesDir, name).readText()) as JsonObject }.getOrDefault(JsonObject(emptyMap()))

private val GRAPH = 120.dp

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull
private fun JsonElement?.list() = (this as? JsonArray).orEmpty().mapNotNull { it.obj() }

/** The `/sleep` answers of the seven nights up to [end]; one that did not come is left out. */
private suspend fun nights(ctx: Context, end: LocalDate): List<Pair<LocalDate, JsonObject>> = coroutineScope {
    (6L downTo 0).map { end.minusDays(it) }.map { d -> async { Api.sleep(ctx, d.toString()).obj()?.let { d to it } } }.awaitAll().filterNotNull()
}

private fun sessions(nights: List<Pair<LocalDate, JsonObject>>) = nights.map { (d, n) -> d to n["session"].obj() }

/** `/trends` of [metric] by day up to [end], in whole numbers as the tabs write them, far enough back for the usual range; null when it did not come. */
private suspend fun series(ctx: Context, metric: String, end: LocalDate): Map<LocalDate, Double>? =
    Api.trends(ctx, metric, ChronoUnit.DAYS.between(end, LocalDate.now()).toInt() + 30)?.let { j ->
        trend(j)?.let { t -> t.value.map { (x, v) -> t.first.plusDays(x.toLong()) to v.roundToInt().toDouble() }.filter { it.first <= end }.toMap() }.orEmpty()
    }

/** PLAN12 Cards table: the card's graph from the endpoint its own screen uses; null when there is nothing to draw it from. */
private suspend fun graphFor(ctx: Context, card: ReportCard, week: JsonObject?): (@Composable () -> Unit)? = withContext(Dispatchers.Default) {
    val today = card.date
    // LW5/LW6: week sections draw from the week page's own reply (one `/report/week` request per page open).
    if (card.kind.startsWith("week_")) {
        val days = week?.get("days").list()
        if (days.size != 7) return@withContext null
        val first = LocalDate.parse((days[0]["date"] as JsonPrimitive).content)
        return@withContext when (card.kind) {
            "week_sleep" -> { -> WeekSleep(first, days) }
            "week_activity" -> { -> WeekSteps(first, days, card.facts.firstOrNull { "workout" in it.lowercase() && it !in card.note }) }
            "week_body" -> {
                val (rhr, hrv) = coroutineScope { listOf("rhr", "hrv").map { async { series(ctx, it, first.plusDays(6)) } }.awaitAll() }
                val body: @Composable () -> Unit = { WeekBody(first, days, rhr, hrv) }
                body
            }
            "week_mind" -> { -> WeekMind(first, days) }
            else -> null
        }
    }
    // /trends and the bedtime plan are of today: an earlier day shows only its night and yesterday graphs.
    if (today != LocalDate.now() && card.kind != "night" && card.kind != "yesterday") return@withContext null
    when (card.kind) {
        "today" -> series(ctx, "readiness", today)?.let { r -> { -> ReadinessWeek(r, today) } }
        "night" -> {
            val d = Api.sleep(ctx, today.toString()).obj()
            val s = d?.get("session").obj()
            val start = s?.get("start").num()
            val end = s?.get("end").num()
            if (start == null || end == null) return@withContext null
            val segs = segments(d?.get("stages") as? JsonArray, end);
            { -> NightStages(segs, start, end) }
        }
        "yesterday" -> {
            val day = today.minusDays(1)
            val stress = coroutineScope {
                val points = async { Api.stress(ctx, day) }
                val asleep = listOf(day, today).map { async { Api.sleep(ctx, it.toString()).obj() } }.awaitAll()
                stressDay(day, points.await(), asleep)
            }
            if (stress.minutes.sum() > 0) return@withContext { -> YesterdayStress(stress) }
            val hours = Api.activity(ctx, day).obj()?.get("hours") ?: return@withContext null
            val rows = hours.list().mapNotNull { o -> o["h"].num()?.let { Hour(it.toInt(), o["steps"].num() ?: 0.0, (o["worn"] as? JsonPrimitive)?.content == "true") } };
            { -> YesterdaySteps(rows) }
        }
        "tonight" -> {
            val week = nights(ctx, today)
            val d = week.lastOrNull()?.takeIf { it.first == today }?.second
            val b = d?.get("bedtime").obj()
            if (b == null || (b["status"] as? JsonPrimitive)?.content != "ok" || b["start_min"].num() == null || b["end_min"].num() == null) return@withContext null
            { -> Bedtime(b, sessions(week), d?.get("plan").obj(), framed = false) }
        }
        "body" -> series(ctx, "strain", today)?.let { r -> { -> BodySignals14(r, today) } }
        else -> null
    }
}

/** The stress of [day] from its `/stress` answer. [nights]: the `/sleep` answers of the day and the day after; without both, sleep is not known and nothing is totalled. */
internal fun stressDay(day: LocalDate, stress: JsonElement?, nights: List<JsonObject?>) = StressDay(
    day,
    stress.obj()?.get("points").list().mapNotNull { p -> p["t"].num()?.let { t -> p["v"].num()?.let { t to it } } },
    if (null in nights) null else nights.flatMap { listOfNotNull(it!!["session"].obj()) + it["naps"].list() }.mapNotNull { s -> s["start"].num()?.let { a -> s["end"].num()?.let { a to it } } },
    emptyList(), System.currentTimeMillis() / 1000.0,
)

/** The charts of the other screens bring the padding of their card with them: here they reach back over the one of this card. */
private fun Modifier.bleed() = layout { child, limits ->
    val side = AppSpace.l.roundToPx()
    val p = child.measure(limits.copy(minWidth = 0, maxWidth = limits.maxWidth + 2 * side))
    layout(p.width - 2 * side, p.height) { p.place(-side, 0) }
}

/** A chart under its title, which opens the [notes] on it; without any it is a title only. */
@Composable
private fun ChartPart(title: String, notes: List<String> = emptyList(), chart: @Composable () -> Unit) {
    if (notes.isEmpty()) Column {
        Text(title, Modifier.padding(bottom = AppSpace.l), style = AppType.headline)
        chart()
    } else Opening(title, Modifier.bleed(), face = { Box(Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.m)) { chart() } }) { Notes(notes) }
}

/** No-break spaces keep "7 h 30 min" on one line. */
@Composable
private fun Notes(notes: List<String>) = notes.forEach { Note(it.replace(Regex("(?<=\\d) (?=h |min)|(?<=\\d h) (?=\\d)"), "\u00A0")) }

/** Readiness of the last seven days as one figure on its usual band: from three days on, as in Trends. */
@Composable
internal fun ReadinessWeek(past: Map<LocalDate, Double>, today: LocalDate) {
    val week = past.filterKeys { it > today.minusDays(7) }.values
    if (week.size < 3) return EmptyPlot("The average readiness of a week needs 3 days with a score.")
    val mean = week.average().roundToInt().toDouble()
    val usual = usualRange(past.values.toList())
    Opening({ BandRow("7-day readiness", mean, whole(mean), "", usual, estimate = true, remark = Remark("", "average of ${count(week.size, "day")}")) }, Modifier.bleed()) {
        Note(usualText(null, usual))
        Note("Average of ${count(week.size, "day")}")
    }
}

@Composable
internal fun NightStages(segs: List<Seg>, start: Double, end: Double) {
    if (segs.isEmpty()) return EmptyPlot("No stages were measured for this night.")
    ChartPart("Sleep stages", listOf(remember(segs) { nightSentence(segs, start, end) }).filter { it.isNotEmpty() }) {
        Box(Modifier.bleed()) { Hypnogram(segs, start, end, emptyList(), null, lane = 19.dp) }
    }
}

@Composable
internal fun YesterdayStress(day: StressDay) = ChartPart("Stress through the day") { StressLanes(day, 112.dp) }

@Composable
internal fun YesterdaySteps(rows: List<Hour>) {
    if (rows.sumOf { it.steps } <= 0) return EmptyPlot(if (rows.any { it.worn }) "No steps on this day." else "The ring was off on this day.")
    ChartPart("Steps by hour") { Box(Modifier.bleed()) { HourlySteps(rows, GRAPH) } }
}

/** The body signals of the 14 days to [today]: how far the night's readings were from the usual, 0 to 100; the server calls them raised from 25. */
@Composable
internal fun BodySignals14(past: Map<LocalDate, Double>, today: LocalDate) {
    val first = today.minusDays(13)
    DayDots("Body signals", "of 100", first, List(14) { past[first.plusDays(it.toLong())] }, past, YLabel(25.0, "raised\nfrom 25"), today, onlyAbove = true)
}

/**
 * A dot per day from [first] under the average on its usual band; only the highest and the lowest are named and a day outside the usual is marked.
 * [past] gives the usual range (the last 14 values), null when it did not come. A week's dots are joined by a pale line; with [today]
 * the days run up to it, the line is the 7-day average and the row says that its figure is an average, as a mark in the chart is a day. With [onlyAbove] a low value is a good one, so only the days above the usual are marked.
 */
@Composable
internal fun DayDots(name: String, unit: String, first: LocalDate, values: List<Double?>, past: Map<LocalDate, Double>?, ref: YLabel? = null, today: LocalDate? = null, onlyAbove: Boolean = false) {
    val known = values.filterNotNull()
    if (known.isEmpty()) return EmptyPlot("$name: no readings in these days.")
    val mean = known.average().roundToInt().toDouble()
    val usual = remember(past) { past?.let { usualRange(it.values.toList()) } }
    val quiet = if (onlyAbove) usual?.let { Double.NEGATIVE_INFINITY..it.endInclusive } else usual // no mark in here
    val mark = if (onlyAbove) "above" else "outside"
    val out = values.indices.filter { i -> quiet != null && values[i]?.let { it !in quiet } == true }
    val average = remember(values) { if (today == null) emptyList() else average7(values) }
    val last = values.lastIndex.takeIf { today != null }
    val panels = remember(values, usual) {
        val points = slots(values)
        listOf(Panel(96.dp, valueScale(values, refs = listOfNotNull(ref))) {
            if (today == null) line(points, Tone.PALE)
            days(points, quiet, last)
            if (today != null) line(slots(average))
            highLow(points, last) { whole(it.y!!) }
        })
    }
    fun date(i: Int) = dayName(first.plusDays(i.toLong()))
    val days = "Average of ${count(known.size, "day")}"
    val notes = listOfNotNull(
        if (past != null) usualText(null, usual) else null, days, "No day $mark your usual".takeIf { usual != null && out.isEmpty() },
        "Coloured dot: a day $mark your usual".takeIf { out.isNotEmpty() }, "Line: 7-day average".takeIf { average.any { it != null } },
    )
    val plot = @Composable {
        Plot(
            "$name, ${known.size} of ${values.size} days measured, average ${whole(mean)} $unit, " + when {
                past == null -> "highest ${whole(known.max())}, lowest ${whole(known.min())}"
                usual == null -> "learning your usual"
                out.isEmpty() -> "no day $mark your usual"
                else -> "$mark your usual: " + out.joinToString { "${date(it)} ${whole(values[it]!!)}" }
            },
            panels, if (today == null) weekTicks(first) else dateTicks(first, values.size).dropLast(1) + Tick(slot(values.lastIndex, values.size), "today"),
            read = { x, _ ->
                val i = (x * values.size).toInt().coerceAtMost(values.lastIndex)
                val v = values[i]
                Reading(slot(i, values.size), "${date(i)}, " + if (v == null) "no reading" else "${whole(v)} $unit" + usual?.let { ", ${usualWord(v, it)}" }.orEmpty())
            },
        )
    }
    if (past == null) ChartPart("$name · ${whole(mean)} $unit", notes) { plot() }
    else Opening(
        { BandRow(name, mean, whole(mean), if (today == null) unit else "average", usual, remark = Remark("", days.replaceFirstChar { it.lowercase() })) }, Modifier.bleed(),
        face = { Box(Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.m)) { plot() } },
    ) { Notes(notes) }
}

private fun weekTicks(first: LocalDate) = List(7) { Tick(slot(it, 7), shortDay(first.plusDays(it.toLong()))) }

private fun weekday(day: LocalDate) = day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault())

/** Seven columns Mon to Sun with their values, [best] in full colour. The [answer] is only said; [note] opens, for what the columns do not show. [said] is a day's value in full. */
@Composable
private fun WeekColumns(
    title: String, answer: String, first: LocalDate, values: List<Double?>, best: Int?, ref: YLabel? = null, note: String? = null, word: (Double) -> String, said: (Int) -> String,
) = ChartPart(title, listOfNotNull(note)) {
    val panels = remember(values, ref?.y) {
        listOf(Panel(GRAPH, Scale(0.0, maxOf(values.filterNotNull().max(), ref?.y ?: 0.0, 1.0), refs = listOfNotNull(ref), under = false)) {
            columns(values, best) { i -> word(values[i]!!) }
        })
    }
    fun day(i: Int) = dayName(first.plusDays(i.toLong()))
    Plot(
        "$title. $answer " + values.indices.joinToString { "${day(it)} ${said(it)}" }, panels, weekTicks(first),
        read = { x, _ -> (x * 7).toInt().coerceAtMost(6).let { Reading(slot(it, 7), "${day(it)}, ${said(it)}") } },
    )
}

/** Hours asleep against the need, as Last 7 nights on the Sleep tab. */
@Composable
internal fun WeekSleep(first: LocalDate, days: List<JsonObject>) {
    val mins = days.map { d -> d["sleep_min"].num()?.let { rough(it).toDouble() } }
    val known = mins.filterNotNull()
    if (known.isEmpty()) return EmptyPlot("No sleep recorded in this week.")
    val need = days.firstNotNullOfOrNull { it["need_min"].num() }
    val longest = mins.indexOf(known.max())
    WeekColumns(
        "Time asleep",
        if (need == null) "Longest on ${weekday(first.plusDays(longest.toLong()))}, ${duration(known.max().roundToInt())}."
        else "${known.count { it >= need }} of ${known.size} ${if (known.size == 1) "night" else "nights"} reached your need of ${duration(need.roundToInt())}.",
        first, mins, null, need?.let { YLabel(it, "need\n${hoursMinutes(it)}") }, need?.let { n -> "${known.count { it >= n }} of ${count(known.size, "night")} reached your need" }, ::hoursMinutes,
    ) { i -> mins[i]?.let { duration(it.roundToInt()) } ?: "no sleep recorded" }
}

/** "7.7k", or the number itself under a thousand. */
internal fun thousands(v: Double) = if (v < 1000) whole(v) else "%.1fk".format(v / 1000)

/** Steps by day; [workouts] is the server's line on them, when the note does not already say it. */
@Composable
internal fun WeekSteps(first: LocalDate, days: List<JsonObject>, workouts: String?) = Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
    val steps = days.map { it["steps"].num() }
    val most = steps.filterNotNull().maxOrNull() ?: 0.0
    if (most <= 0) EmptyPlot("No steps recorded in this week.")
    else WeekColumns(
        "Steps", "Most on ${weekday(first.plusDays(steps.indexOf(most).toLong()))}, ${whole(most)}.", first, steps, steps.indexOf(most), word = ::thousands,
    ) { i ->
        (steps[i]?.let(::whole) ?: "no reading") + (days[i]["workout_min"].num() ?: 0.0).roundToInt().let { if (it > 0) ", workouts ${duration(it)}" else "" }
    }
    if (workouts != null) Text(workouts, style = AppType.subhead)
}

/** Minutes to the nearest five, as the ring only estimates them: 431 is "7:10". */
internal fun hoursMinutes(min: Double): String = ((min / 5).roundToInt() * 5).let { "%d:%02d".format(it / 60, it % 60) }

/** LW6: resting heart rate and HRV on their usual range ([rhr], [hrv]: their values up to the end of the week), then the stressed time. */
@Composable
internal fun WeekBody(first: LocalDate, days: List<JsonObject>, rhr: Map<LocalDate, Double>?, hrv: Map<LocalDate, Double>?) {
    fun of(k: String) = days.map { it[k].num()?.roundToInt()?.toDouble() }
    if (listOf("rhr", "hrv", "stressed_min").all { k -> of(k).all { it == null } }) return EmptyPlot("No readings in this week.")
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.l)) {
        DayDots("Resting heart rate", "bpm", first, of("rhr"), rhr)
        DayDots("HRV", "ms", first, of("hrv"), hrv)
        WeekStress(first, of("stressed_min"))
    }
}

/** Stressed minutes by day: with two different values or fewer, a sentence says it better than columns. */
@Composable
internal fun WeekStress(first: LocalDate, values: List<Double?>) {
    val known = values.filterNotNull()
    if (known.distinct().size <= 2) return ChartPart("Time stressed") { Text(stressSentence(first, values), style = AppType.subhead) }
    val most = values.indexOf(known.max())
    WeekColumns(
        "Minutes stressed a day", "Most on ${weekday(first.plusDays(most.toLong()))}, about ${duration(known.max().roundToInt())}.", first, values, most, word = ::whole,
    ) { i -> values[i]?.let { duration(it.roundToInt()) } ?: "no reading" }
}

/** "About 30 min on Monday, Friday and Sunday, none on the other days." */
internal fun stressSentence(first: LocalDate, values: List<Double?>): String {
    val gaps = if (null in values) " with readings" else ""
    val on = values.indices.filter { (values[it] ?: 0.0) > 0 }.groupBy { values[it]!! }.toSortedMap(reverseOrder()).map { (v, at) ->
        val names = at.map { weekday(first.plusDays(it.toLong())) }
        "${duration(v.roundToInt())} on " + if (names.size == 1) names[0] else names.dropLast(1).joinToString() + " and " + names.last()
    }
    return when {
        values.all { it == null } -> "No readings in this week."
        on.isEmpty() -> "None on any day$gaps."
        else -> "About " + on.joinToString("; ") + if (0.0 in values) ", none on the other days$gaps." else "."
    }
}

/** Mood and energy (1 to 5) in a panel each, as on Mind: a dot per logged day and a stroke at the week's average, from three days on. */
@Composable
internal fun WeekMind(first: LocalDate, days: List<JsonObject>) {
    val rows = remember(days) {
        listOf(Triple("Mood", "valence", Tone.TERTIARY) to ("low" to "good"), Triple("Energy", "energy", Tone.PRIMARY) to ("flat" to "wired"))
            .map { (row, ends) -> Triple(row, ends, days.map { it[row.second].num() }) }
    }
    val (logged, missing) = rows.partition { (_, _, v) -> v.any { it != null } }
    if (logged.isEmpty()) return EmptyPlot("No mood or energy logged in this week.")
    val answer = logged.joinToString { (row, _, v) -> "${row.first.lowercase()} %.1f".format(weekMean(days, row.second)) + " over ${count(v.count { it != null }, "day")}" }
        .replaceFirstChar { it.uppercase() } + "."
    val panels = remember(days) {
        logged.map { (row, ends, values) ->
            Panel(72.dp, Scale(1.0, 5.0, listOf(YLabel(5.0, "5 ${ends.second}"), YLabel(3.0, "3"), YLabel(1.0, "1 ${ends.first}")), grid = true)) {
                label(row.first, area.left, area.top, 4.dp)
                weekMeans(values).forEach { (_, _, mean) -> drawLine(colors.of(row.third), Offset(area.left, y(mean)), Offset(area.right, y(mean)), 2.dp.toPx()) }
                days(slots(values), tone = row.third)
            }
        }
    }
    Column {
        ChartPart("Mood and energy", listOf(answer, if (logged.any { weekMeans(it.third).isNotEmpty() }) "Dot: a day. Line: the week's average" else "Dot: a day")) { Plot(
            "Mood and energy from 1 to 5. $answer", panels, weekTicks(first),
            read = { x, _ ->
                val i = (x * 7).toInt().coerceAtMost(6)
                val said = logged.mapNotNull { (row, _, v) -> v[i]?.let { "${row.first.lowercase()} ${if (it % 1 == 0.0) whole(it) else "%.1f".format(it)}" } }
                Reading(slot(i, 7), (listOf(dayName(first.plusDays(i.toLong()))) + said.ifEmpty { listOf("nothing logged") }).joinToString())
            },
        ) }
        missing.forEach { (row) -> EmptyPlot("No ${row.first.lowercase()} logged in this week.", Modifier.padding(top = AppSpace.s)) }
    }
}

/** LW5: the Reports page's Last week card: the date range, the overview note, the focus line as its close. */
@Composable
private fun LastWeekCard(overview: ReportCard, range: String, writing: Boolean, onOpen: () -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    InsetCard {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { haptic.tick(); onOpen() }.padding(AppSpace.l)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LeadIcon(Icons.Rounded.DateRange, 28.dp)
                TitleAndFigure(
                    { Text("Last week", style = AppType.subhead.copy(fontWeight = FontWeight.SemiBold), color = c.tint) },
                    { Text(range, style = AppType.footnote, color = c.secondaryLabel) }, Modifier.padding(start = AppSpace.s).weight(1f), 0.dp, centred = true,
                )
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Open last week", tint = c.secondaryLabel)
            }
            Crossfade(
                if (writing && overview.pending) null else overview.note,
                Modifier.padding(top = AppSpace.m).widthIn(max = 640.dp).animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
                spring(stiffness = Spring.StiffnessMediumLow), label = "week",
            ) { if (it == null) Loading() else Text(clockText(it), style = AppType.note) }
            overview.advice.firstOrNull()?.let {
                Hairline(Modifier.padding(top = AppSpace.l, bottom = AppSpace.m))
                AdviceRows(listOf(it))
            }
        }
    }
}

/** LW5: the week from [start] (a Monday): the overview, then one card per section with its note, advice and graph. [past] (PW1): titled by its range, back to the list, never written. */
@Composable
private fun WeekPage(start: String, writing: Boolean, past: Boolean = false, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    var reply by remember { mutableStateOf<JsonObject?>(null) }
    var cards by remember { mutableStateOf<List<ReportCard>?>(null) }
    // The bed and wake times of the week, which its own answer does not have.
    var nights by remember { mutableStateOf<List<Pair<LocalDate, JsonObject>>>(emptyList()) }
    LaunchedEffect(start) { nights = nights(ctx, LocalDate.parse(start).plusDays(6)) }
    LaunchedEffect(start, writing) {
        reply = Api.reportWeek(ctx, start)
        // While a write runs, re-read weeks.json as the notes land; the effect restarts once it ends.
        while (true) {
            cards = withContext(Dispatchers.IO) { weekCards(ctx, reply, start) }
            if (!writing) break
            delay(1500)
        }
    }
    LargeTitleScaffold(if (past) weekRange(start) else "Last week", back = onBack, subtitle = weekRange(start).takeIf { !past }) {
        if (cards == null) item { Loading() }
        cards?.forEach { card ->
            item(key = card.kind) { ReportCardView(card, writing = writing, week = reply) }
            if (card.kind == "week_sleep" && nights.any { it.second["session"].obj() != null }) item(key = "regularity") { WeekRegularity(nights) }
        }
    }
}

/** Regularity as the Sleep tab shows it on the last of these [nights]. */
@Composable
internal fun WeekRegularity(nights: List<Pair<LocalDate, JsonObject>>) {
    val last = nights.last().second
    Regularity(last["contributors"].obj()?.get("regularity").num(), remember(nights) { sessions(nights) }, last["sleep_extra"].obj()?.get("regularity").obj())
}

/** PW1: one row per stored past week, its range and, under it, its focus line. */
@Composable
private fun PastWeeksPage(weeks: List<Pair<String, String?>>, onOpen: (String) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val haptic = LocalHapticFeedback.current
    LargeTitleScaffold("Past weeks", back = onBack) {
        item {
            Group {
                weeks.forEach { (start, focus) ->
                    GroupRow(weekRange(start), focus?.let { if (it.trimEnd().endsWith(".")) it else it.trimEnd() + "." }) { haptic.tick(); onOpen(start) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ReportScreen(backend: Boolean?, onWeek: Boolean = false, onSettings: () -> Unit = {}, onBack: () -> Unit) {
    val c = AppTheme.colors
    val ctx = LocalContext.current
    if (backend != true) return LargeTitleScaffold("Reports", back = onBack) {
        if (backend == null) loading()
        else item { InsetCard { EmptyState(Icons.Rounded.CloudOff, "Reports need the backend", "Set the server URL and token in Settings.") } }
    }
    var cards by remember { mutableStateOf<List<ReportCard>?>(null) }
    var report by remember { mutableStateOf<JsonElement?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var off by remember { mutableStateOf(true) } // writer off or no model: every card shows its fallback
    var writing by remember { mutableStateOf(false) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    val scores = dayScores("readiness")
    val isToday = date == LocalDate.now()
    val scope = rememberCoroutineScope()
    // DT4: the timeline's events (`/timeline`) and reports.json (update entries, the morning note's time).
    var events by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var saved by remember { mutableStateOf(JsonObject(emptyMap())) }
    var updating by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    // LW5: the last finished week (its Last week card) and the week page's start while it is open.
    var week by remember { mutableStateOf<JsonObject?>(null) }
    var weekList by remember { mutableStateOf<List<ReportCard>>(emptyList()) }
    // The last finished week is the Monday before this week's.
    val lastMonday = LocalDate.now().with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).minusWeeks(1).toString()
    var openWeek by rememberSaveable { mutableStateOf(lastMonday.takeIf { onWeek }) }
    // PW1: the stored weeks before it (start, focus line) and whether their list is open.
    var past by remember { mutableStateOf<List<Pair<String, String?>>>(emptyList()) }
    var pastOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        week = Api.reportWeek(ctx)
        weekList = withContext(Dispatchers.IO) { weekCards(ctx, week) }
        val last = (week?.get("start") as? JsonPrimitive)?.content ?: lastMonday // offline
        past = withContext(Dispatchers.IO) { pastWeeks(ctx, last) }
    }
    suspend fun loadDay(d: LocalDate) {
        val ev = (Api.timeline(ctx, d)?.get("events") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val s = withContext(Dispatchers.IO) { if (reportsOff(ctx)) JsonObject(emptyMap()) else savedReports(ctx) }
        if (date == d) { events = ev; saved = s }
    }
    // "Update me": a ring sync, then one update note; a quiet line when there is nothing new or no answer.
    fun update() = scope.launch {
        updating = true
        status = null
        try {
            syncAndWait(ctx)
            val r = withContext(Dispatchers.Default) { runCatching { writeUpdate(ctx) }.getOrNull() }
            val day = LocalDate.now()
            loadDay(day)
            status = when {
                r == null -> "Could not update just now."
                (r["nothing_new"] as? JsonPrimitive)?.content == "true" -> "Nothing new since " + clock(updateSince(saved, day.toString()).toDouble())
                else -> null
            }
        } finally { updating = false }
    }
    // Writes today's notes, re-reading reports.json as they land; a model that fails to load ends it like a finished write.
    suspend fun write(r: JsonElement, force: Boolean) {
        writing = true
        try {
            // Only while today is shown: the user may have stepped to an earlier day meanwhile.
            suspend fun reread() {
                val l = withContext(Dispatchers.IO) { reportCards(ctx, r) }
                val s = withContext(Dispatchers.IO) { savedReports(ctx) }
                weekList = withContext(Dispatchers.IO) { weekCards(ctx, week) }
                if (date == LocalDate.now()) { cards = l; saved = s }
            }
            coroutineScope {
                val job = launch(Dispatchers.Default) {
                    runCatching { writeReports(ctx, force) }
                    runCatching { writeWeek(ctx, force) }
                }
                while (job.isActive) {
                    delay(1500)
                    reread()
                }
            }
            reread()
        } finally { writing = false }
    }
    LaunchedEffect(date) {
        cards = null
        loaded = false
        events = emptyList()
        saved = JsonObject(emptyMap())
        status = null
        val r = loadReport(ctx, date)
        off = withContext(Dispatchers.IO) { reportsOff(ctx) }
        report = r?.first
        cards = r?.second
        loaded = true
        loadDay(date)
        // Today only, once the night is in: the worker may have been killed before it wrote the missing notes. Earlier days never write.
        if (r != null && isToday && !off && r.second.any { it.kind == "night" } && r.second.any { it.pending }) write(r.first, false)
    }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val haptic = LocalHapticFeedback.current
    val regenerate: @Composable () -> Unit = {
        FilledTonalIconButton({
            haptic.tick()
            report?.let { r ->
                cards = cards?.map { it.copy(written = null, pending = true) } // the loading look at once, before the writer drops the file's entries
                weekList = weekList.map { it.copy(written = null, pending = true) }
                scope.launch { write(r, true) }
            }
        }, IconButtonDefaults.shapes(), Modifier.padding(end = AppSpace.s), enabled = !writing) { Icon(Icons.Rounded.Refresh, "Regenerate") }
    }
    openWeek?.let { s -> return if (pastOpen) WeekPage(s, false, past = true) { openWeek = null } else WeekPage(s, writing) { openWeek = null } }
    if (pastOpen) return PastWeeksPage(past, { openWeek = it }) { pastOpen = false }
    val weekWriting = writing
    val lastWeek: LazyListScope.() -> Unit = {
        weekList.firstOrNull { it.kind == "week_overview" }?.let { o ->
            item(key = "last_week") { LastWeekCard(o, weekRange(o.date.toString()), weekWriting) { openWeek = o.date.toString() } }
        }
        if (past.isNotEmpty()) item(key = "past_weeks") {
            Group { GroupRow("Past weeks", value = "${past.size}") { haptic.tick(); pastOpen = true } }
        }
    }
    LargeTitleScaffold(
        "Reports", back = onBack, action = regenerate.takeIf { isToday && !off && !cards.isNullOrEmpty() },
        subtitle = if (writing && isToday) "Writing…" else dayLabel(date), day = date,
    ) {
        item { DayPicker(date, scores, "readiness") { date = it } }
        val list = cards
        if (list.isNullOrEmpty()) {
            if (!loaded) loading()
            else item {
                InsetCard {
                    EmptyState(Icons.Rounded.AutoAwesome, if (isToday) "No report yet" else "No report for this day",
                        if (list == null) "It appears once the server can be reached." else if (isToday) "It fills in after the next sync." else "The ring has too little from this day.")
                }
            }
            lastWeek()
            return@LargeTitleScaffold
        }
        val writing = writing && isToday
        val hero = list.first()
        if (hero.kind != "today") item(key = hero.kind) { ReportCardView(hero, Modifier.hero(), writing = writing) }
        else item(key = hero.kind) {
            val day = date.toString()
            val morningAt = (saved["$day/today"] as? JsonObject)?.get("at").num()?.toLong()
            // Event rows and update entries by time, newest last; while updating, an entry with no text holds [Loading].
            // TL1: the morning node stays on top; the rail runs from the day's first wake (every event when there is none), never hiding an action.
            val wake = events.filter { (it["kind"] as? JsonPrimitive)?.content == "wake" }.minOfOrNull { it.t() } ?: 0.0
            val entries: List<Pair<Double, Any>> = (halfHours(events.filter { it.t() >= wake }).map { it.first().t() to it } + updates(saved, day).map { (it["at"].num() ?: 0.0) to it })
                .sortedBy { it.first } + if (updating && isToday) listOf(0.0 to JsonObject(emptyMap())) else emptyList()
            val pill = isToday && !off
            ReportCardView(hero, Modifier.hero(), writing = writing, rail = true, morningAt = morningAt, after = (@Composable {
                entries.forEachIndexed { i, (_, e) ->
                    val last = !pill && i == entries.lastIndex
                    // DT5: the automatic evening entry is an update with a moon
                    if (e is JsonObject) { val ev = e.isEvening()
                        RailRow(false, last, 28.dp, 0.dp, dot = { LeadIcon(if (ev) Icons.Rounded.NightsStay else Icons.Rounded.Update, 28.dp) }) { UpdateEntry(e, if (ev) "Evening" else "Update") } }
                    else {
                        @Suppress("UNCHECKED_CAST") val row = e as List<JsonObject>
                        RailRow(false, last, 8.dp, 10.dp, dot = { EventMark(row) }) { EventRow(row) }
                    }
                }
                if (pill) RailRow(false, true, 10.dp, 19.dp, dot = { Box(Modifier.size(10.dp).background(c.tint, CircleShape)) }) { // now
                    Column {
                        val busy = updating || writing
                        Button({ haptic.tick(); update() }, ButtonDefaults.shapes(), Modifier.heightIn(min = 48.dp), enabled = !busy) {
                            Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(18.dp))
                            Text(if (updating) "Updating…" else "Update me", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = AppSpace.s))
                        }
                        status?.let { Text(it, style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(top = AppSpace.s)) }
                    }
                }
            }).takeIf { entries.isNotEmpty() || pill })
        }
        // DT5: the Tonight card leaves the page once the day has its evening entry.
        val evening = updates(saved, date.toString()).any { it.isEvening() }
        val rest = list.drop(1).filter { !(evening && it.kind == "tonight") }
        // 600 dp and wider: the small cards flow in two columns under the full-width hero.
        if (wide) item {
            Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.l)) {
                listOf(0, 1).forEach { col ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AppSpace.l)) {
                        rest.filterIndexed { i, _ -> i % 2 == col }.forEach { ReportCardView(it, writing = writing) }
                    }
                }
            }
        } else rest.forEach { card -> item(key = card.kind) { ReportCardView(card, writing = writing) } }
        lastWeek()
        if (off) item {
            Group {
                GroupRow(
                    when {
                        !ctx.reportWriter -> "Turn on written reports"
                        ctx.reportProvider == "phone" -> "Download the model to get written notes"
                        ctx.cloudKey(ctx.reportProvider).isEmpty() -> "Add your API key to get written notes"
                        else -> "Choose a model to get written notes"
                    },
                    icon = Icons.Rounded.AutoAwesome, onClick = onSettings,
                )
            }
        }
        if (writtenOnPhone(listOf(hero) + rest + weekList.filter { it.kind == "week_overview" }, updates(saved, date.toString()))) item {
            Text(
                "Written on this phone by Gemma. Nothing left the device.", style = AppType.footnote, color = c.secondaryLabel,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = AppSpace.xl),
            )
        }
    }
}
