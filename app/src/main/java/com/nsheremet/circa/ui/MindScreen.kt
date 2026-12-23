package com.nsheremet.circa.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.nsheremet.circa.SampleStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull
private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull
private fun day(e: JsonElement?) = (e as? JsonPrimitive)?.contentOrNull?.let(LocalDate::parse)

/** The questionnaire results (ts s, total) of a `/mind` or `/mind/phq` answer, oldest first, 90 days; null when it did not come. */
private fun phqList(j: JsonElement?) = (j.obj()?.get("phq") as? JsonArray)?.mapNotNull { o ->
    val p = o.obj() ?: return@mapNotNull null
    (p["ts"].num() ?: return@mapNotNull null) to (p["total"].num() ?: return@mapNotNull null)
}

private fun medicationStarted(settings: JsonElement?) = settings.obj()?.get("medication_started").str()?.takeIf { it.isNotBlank() }

/** The 30 days to [today], oldest first, whatever day [days] ends on: a day it lacks has only its date. Empty without an answer. */
internal fun moodDays(days: List<JsonObject>, today: LocalDate): List<JsonObject> {
    val known = days.associateBy { day(it["date"]) }
    return if (days.isEmpty()) days else (29 downTo 0).map { back ->
        today.minusDays(back.toLong()).let { known[it] ?: JsonObject(mapOf("date" to JsonPrimitive(it.toString()))) }
    }
}

/** The answers ([raw], in the order MindScreen asks for them) and all that the page draws from them. */
private class MindPage(val raw: List<JsonElement?>, val today: LocalDate) {
    val settings = raw[0].obj()
    val mood = moodDays((raw[1].obj()?.get("days") as? JsonArray)?.mapNotNull { it.obj() }.orEmpty(), today)
    val hasMood = mood.any { it["energy"].num() != null || it["valence"].num() != null }
    val phq = phqList(raw[1])
    val med = raw[2].obj()?.get("kinds").obj()?.get("medication").obj()
    val rhr90 = (raw[3].obj()?.get("points") as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
    val started = medicationStarted(raw[0])
    val firstStep = settings?.let { Api.doseSteps(it).firstOrNull() }
}

/**
 * Removes the questionnaire result at [ts] here and on the server; true when the server does not list it any more.
 * The phone's copy goes first: after a lost reply "Send all history" would push it back.
 */
private suspend fun removeResult(ctx: Context, ts: Double): Boolean {
    withContext(Dispatchers.IO) {
        SampleStore.get(ctx).writableDatabase.delete("samples", "name IN ('phq9_total', 'phq9_item9') AND ts = ?", arrayOf(Math.round(ts * 1000).toString()))
    }
    // No good reply: it was lost, or the result was gone already. The list then tells.
    val left = phqList(Api.deletePhq(ctx, ts)) ?: phqList(Api.mind(ctx, 90))
    return left != null && left.none { it.first == ts }
}

/**
 * Body › Mind: mood over the last 7 days, the mood chart (30 days), questionnaire results with "Answer now", medication
 * by dose and the titration PDF. A part with nothing to show does not draw; with none of them, one empty state.
 */
@Composable
fun MindScreen(backend: Boolean?, header: @Composable () -> Unit) {
    if (backend != true) return NoBackendTab("Body", backend)
    val ctx = LocalContext.current
    val activity = ctx as ComponentActivity
    val haptic = LocalHapticFeedback.current
    var page by remember { mutableStateOf<MindPage?>(null) }
    var gone by remember { mutableStateOf(emptySet<Double>()) } // results removed here: a load that began before must not show them again
    var phqOpen by remember { mutableStateOf(false) }
    var removePhq by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var sharing by remember { mutableStateOf(false) }
    var again by remember { mutableIntStateOf(0) } // raised by a pull; [done] follows when that load has ended
    var done by remember { mutableIntStateOf(0) }
    val refreshing = done < again
    LoadWhenShown(again) {
        val old = page
        val main = answers(old?.raw, { Api.settings(ctx) }, { Api.mind(ctx, 90) })
        val raw = main + if (medicationStarted(main[0]) == null) listOf(null, null)
            else answers(old?.raw?.drop(2), { Api.insights(ctx) }, { Api.trends(ctx, "rhr", 90) })
        val today = LocalDate.now()
        page = withContext(Dispatchers.Default) { if (old?.raw == raw && old.today == today) old else MindPage(raw, today) }
        done = again
    }

    LargeTitleScaffold("Body", refreshing = refreshing, onRefresh = { again++ }, subtitle = bodySubtitle(ctx, LocalDate.now())) {
        item { Box(Modifier.padding(bottom = AppSpace.m)) { header() } }
        val p = page ?: return@LargeTitleScaffold loading()
        val phq = p.phq.orEmpty().filter { it.first !in gone }
        val showPhq = p.settings?.get("phq").str() == "1" || phq.isNotEmpty()
        val nothing = !p.hasMood && !showPhq && p.started == null
        if (p.phq == null || nothing && p.settings == null) loadFailed()
        else if (nothing) item {
            InsetCard { EmptyState(Icons.Rounded.Psychology, "Nothing here yet", "Your mood check-ins, questionnaire results and medication by dose will show here.") }
        }
        if (p.hasMood) item { MoodHero(p.mood) }
        if (!nothing && p.mood.isNotEmpty()) item { MoodCard(p.mood) }
        if (showPhq) item { Questionnaire(phq, { removePhq = it }) { haptic.tick(); phqOpen = true } }
        p.started?.let { st -> item { MedicationCard(p.med, st, p.rhr90) } }
        if (p.settings != null && p.started != null && p.firstStep != null) item {
            Group {
                GroupRow("Titration summary (PDF)", icon = Icons.Rounded.Description, enabled = !sharing) {
                    haptic.tick()
                    shareFile(activity, "circa-titration.pdf", "application/pdf", { sharing = it }) { loadTitration(ctx, p.settings, p.firstStep) }
                }
            }
        }
    }
    // A sheet lies over the whole window, so it is not drawn while another tab is on the screen.
    if (phqOpen && LocalTabShown.current()) PhqSheet { phqOpen = false; again++; done = again } // read again, without the pull indicator
    removePhq?.let { r ->
        AlertDialog(
            onDismissRequest = { removePhq = null },
            title = { Text("Remove this result?") },
            text = { Text(phqTitle(r), style = AppType.body) },
            confirmButton = {
                TextButton({
                    removePhq = null
                    activity.lifecycleScope.launch {
                        // Leaving the page or the app does not stop it half way.
                        if (withContext(NonCancellable) { removeResult(ctx, r.first) }) gone += r.first
                        else Toast.makeText(ctx, "Could not remove the result", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton({ removePhq = null }) { Text("Cancel") } },
        )
    }
}

private fun phqDay(r: Pair<Double, Double>): String {
    val d = Instant.ofEpochMilli((r.first * 1000).toLong()).atZone(ZoneId.systemDefault()).toLocalDate()
    return d.format(DateTimeFormatter.ofPattern(if (d.year == LocalDate.now().year) "d MMM" else "d MMM yyyy", Locale.getDefault()))
}
private fun phqTitle(r: Pair<Double, Double>) = "${phqDay(r)} · ${r.second.toInt()} of 27"

/** The results of [phq] (ts s, total; oldest first), latest on top: a tap opens one in place, its menu removes it. */
@Composable
internal fun Questionnaire(phq: List<Pair<Double, Double>>, onRemove: (Pair<Double, Double>) -> Unit, onAnswer: () -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    var open by rememberSaveable { mutableStateOf<Double?>(null) } // the ts of the opened result
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        SectionTitle("Questionnaire", "PHQ-9")
        Group {
            phq.indices.reversed().forEach { i ->
                val r = phq[i]
                val total = r.second.toInt()
                key(r.first) {
                    Column {
                        GroupRow(phqTitle(r), phqBand(total), lead = { Notch() }, trailing = {
                            ExpandChevron(open == r.first)
                            Box {
                                var menu by remember { mutableStateOf(false) }
                                IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "More for ${phqTitle(r)}", tint = c.secondaryLabel) }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem({ Text("Remove") }, { menu = false; haptic.tick(); onRemove(r) })
                                }
                            }
                        }) { haptic.tick(); open = if (open == r.first) null else r.first }
                        if (open == r.first) Column(
                            Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l),
                            verticalArrangement = Arrangement.spacedBy(AppSpace.s),
                        ) {
                            Column {
                                // Over its own part of the line; the scale speaks it.
                                Text(phqBand(total), style = AppType.footnote, modifier = Modifier.align(BiasAlignment.Horizontal(total / 27f * 2 - 1)).clearAndSetSemantics {})
                                PhqScale(total)
                            }
                            phq.getOrNull(i - 1)?.let { Text(phqChange(total, it.second.toInt(), phqDay(it)), style = AppType.subhead) }
                            Text(PHQ_NOTE, style = AppType.footnote, color = c.secondaryLabel)
                        }
                    }
                }
            }
            Column(Modifier.padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.m)) {
                if (phq.isNotEmpty()) Text("To correct a result, remove it and answer again.", style = AppType.footnote, color = c.secondaryLabel)
                TintButton("Answer now", onClick = onAnswer)
            }
        }
    }
}

private fun oneDecimal(v: Double) = "%.1f".format(v)

/** Mean of scale [k] over the last 7 of [days], to one decimal as shown; null without an entry. */
internal fun weekMean(days: List<JsonObject>, k: String): Double? =
    days.takeLast(7).mapNotNull { it[k].num() }.takeIf { it.isNotEmpty() }?.average()?.let { (it * 10).roundToInt() / 10.0 }

/** Mood over the last 7 days: the figure, then where it falls in the usual daily range. */
@Composable
internal fun MoodHero(days: List<JsonObject>) {
    val c = AppTheme.colors
    val mood = weekMean(days, "valence")
        ?: return Text("No mood logged in the last 7 days.", style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.padding(horizontal = AppSpace.xs))
    val energy = weekMean(days, "energy")?.let { "Energy ${oneDecimal(it)}" }
    val usual = usualRange(days.mapNotNull { d -> d["valence"].num()?.let { (it * 10).roundToInt() / 10.0 } })
    val spoken = listOfNotNull(usualSpoken("Mood, last 7 days", "${oneDecimal(mood)} of 5", mood, usual, ::oneDecimal), energy).joinToString(", ")
    Row(
        Modifier.fillMaxWidth().padding(horizontal = AppSpace.xs).clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(AppSpace.xl), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text("Mood, last 7 days", style = AppType.footnote, color = c.secondaryLabel)
            Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                Text(oneDecimal(mood), style = AppType.display, modifier = Modifier.alignByBaseline())
                Text("of 5", style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.alignByBaseline())
            }
        }
        Column(Modifier.weight(1f)) {
            Text(usualText(mood, usual, ::oneDecimal).substringBefore(" · "), style = AppType.title)
            if (energy != null) Text(energy, style = AppType.subhead, color = c.secondaryLabel)
            if (usual != null) {
                UsualBand(mood, usual)
                Text("usual ${rangeText(usual, ::oneDecimal)}", style = AppType.footnote, color = c.secondaryLabel)
            }
        }
    }
}

/** The stretches of one dose in [days]: first day, last day, mg (null before the first dose). A day without an answer is in none. */
internal fun doseRuns(days: List<JsonObject>): List<Triple<Int, Int, Double?>> =
    days.indices.filter { "mg" in days[it] }.fold(emptyList()) { runs, i ->
        val mg = days[i]["mg"].num()
        val last = runs.lastOrNull()
        if (last != null && last.second == i - 1 && last.third == mg) runs.dropLast(1) + last.copy(second = i) else runs + Triple(i, i, mg)
    }

/** The mean of each 7 days, counted back from the last one: first day, last day, mean. Under 3 days with a value there is none. */
internal fun weekMeans(values: List<Double?>): List<Triple<Int, Int, Double>> = values.indices.reversed().chunked(7).mapNotNull { week ->
    week.mapNotNull { values[it] }.takeIf { it.size >= 3 }?.let { Triple(week.last(), week.first(), it.average()) }
}

/** "Last 7 days: mood 3.8, energy 3.3" and "The 7 before: mood 3.1, energy 3.3"; [days] end today. */
internal fun weekLines(days: List<JsonObject>): List<String> = listOf("Last 7 days" to days, "The 7 before" to days.dropLast(7)).map { (name, until) ->
    val means = listOf("mood" to "valence", "energy" to "energy").mapNotNull { (word, k) -> weekMean(until, k)?.let { "$word ${oneDecimal(it)}" } }
    "$name: " + means.ifEmpty { listOf("nothing logged") }.joinToString(", ")
}

/**
 * Is mood or energy changing, and did the dose matter? A panel each for mood and energy (1..5) over [days] (oldest first, to today),
 * a dot per logged day and a stroke at the mean of each 7 days, over one strip with the dose.
 */
@Composable
internal fun MoodCard(days: List<JsonObject>) {
    val first = day(days.firstOrNull()?.get("date")) ?: return
    val n = days.size
    val rows = remember(days) {
        listOf(
            Triple("Mood", "valence", Tone.TERTIARY) to ("low" to "good"),
            Triple("Energy", "energy", Tone.PRIMARY) to ("flat" to "wired"),
        ).map { (row, words) -> Triple(row, words, days.map { it[row.second].num() }) }
    }
    val (logged, missing) = rows.partition { (_, _, values) -> values.any { it != null } }
    val doses = remember(days) { doseRuns(days) }
    fun date(i: Int, pattern: String) = first.plusDays(i.toLong()).format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
    fun steps(pattern: String) = doses.drop(1).filter { it.third != null }.map { (from, _, mg) -> "${Api.mgLabel(mg!!)} from ${date(from, pattern)}" }
    val panels = remember(days) {
        logged.map { (row, words, values) ->
            val (name, _, tone) = row
            Panel(72.dp, Scale(1.0, 5.0, listOf(YLabel(5.0, "5 ${words.second}"), YLabel(3.0, "3"), YLabel(1.0, "1 ${words.first}")), grid = true)) {
                label(name, area.left, area.top)
                weekMeans(values).forEach { (from, to, mean) ->
                    drawLine(colors.of(tone), Offset(x(slot(from, n)), y(mean)), Offset(x(slot(to, n)), y(mean)), 2.dp.toPx())
                }
                days(slots(values), tone = tone)
            }
        } + if (doses.none { it.third != null }) emptyList() else listOf(Panel(20.dp, laneScale(listOf("Dose"), under = true)) {
            blocks(doses.mapIndexed { i, (from, to, mg) ->
                val tone = if (mg == null) Tone.OFF else if (i == doses.lastIndex) Tone.PRIMARY else Tone.NIGHT
                // The small gap keeps two earlier doses apart.
                Block(from / n.toFloat(), (to + 1) / n.toFloat() - 0.005f, tone, mg?.let(Api::mgLabel) ?: "no dose")
            })
        })
    }
    InsetCard {
        Column(Modifier.padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            Text("Mood and energy, 30 days", style = AppType.headline)
            if (logged.isEmpty()) EmptyPlot("No mood or energy logged in these 30 days. Log mood in Fill in.")
            else {
                val weeks = remember(days) { weekLines(days) }
                val strokes = logged.any { (_, _, values) -> weekMeans(values).isNotEmpty() }
                Text(weeks.joinToString("\n").replace("energy ", "energy\u00A0"), style = AppType.subhead)
                Plot(
                    (listOf("Mood and energy, 30 days, averages from 1 to 5") + weeks + steps("d MMMM")).joinToString(". "), panels,
                    dateTicks(first, n).dropLast(1) + Tick(slot(n - 1, n), "today"), rest = if (strokes) "Dot: a day. Stroke: average of 7 days" else "Dot: a day",
                    read = { x, _ ->
                        val i = (x * n).toInt().coerceIn(days.indices)
                        val said = logged.mapNotNull { (row, _, v) -> v[i]?.let { "${row.first.lowercase()} ${if (it % 1 == 0.0) whole(it) else oneDecimal(it)}" } }
                        val dose = doses.takeIf { d -> d.any { it.third != null } }?.firstOrNull { i in it.first..it.second }
                        Reading(slot(i, n), (listOf(date(i, "EEE d MMM")) + said.ifEmpty { listOf("nothing logged") } +
                            listOfNotNull(dose?.let { d -> d.third?.let(Api::mgLabel) ?: "no dose" })).joinToString(", "))
                    },
                )
                missing.forEach { (row) -> EmptyPlot("No ${row.first.lowercase()} logged in these 30 days.") }
                // No-break spaces: a line breaks only after a "·", never inside one step.
                steps("d MMM").takeIf { it.isNotEmpty() }?.let { s ->
                    Text(s.joinToString("\u00A0· ") { it.replace(' ', '\u00A0') }, style = AppType.footnote, color = AppTheme.colors.secondaryLabel)
                }
            }
        }
    }
}

/**
 * Left edge of the label of each notch at [xs] (ascending), or null where it has no room: right of the notch when it ends
 * before the next one, else left of it when nothing stands there. The mood chart no longer draws notches, so only its test calls this.
 */
internal fun labelSpots(xs: List<Float>, widths: List<Float>, gap: Float, left: Float, right: Float): List<Float?> {
    var free = left
    return xs.mapIndexed { i, x ->
        val w = widths[i]
        val spot = if (x + gap + w <= xs.getOrElse(i + 1) { right }) x + gap else (x - gap - w).takeIf { it >= free }
        free = maxOf(x, (spot ?: x) + w) + gap
        spot
    }
}

private val MED_ROWS = listOf("day_hr", "rhr", "hrv", "bed_start", "total_min")

/** Times asleep and bedtimes are estimates. */
@Composable
private fun medValue(metric: String, v: Double?): AnnotatedString = when {
    v == null -> AnnotatedString("—")
    metric == "total_min" -> circa("${v.roundToInt() / 60} h ${"%02d".format(v.roundToInt() % 60)}") // short enough for its column
    metric == "bed_start" -> circa(metricValue(metric, v))
    else -> AnnotatedString(metricValue(metric, v))
}

/** The comparison covers the last 90 days (`DAYS` in the server's insights.py), so an older start is not what it counts from. */
private fun startedBefore90Days(started: String) = runCatching { LocalDate.parse(started) < LocalDate.now().minusDays(90) }.getOrDefault(false)

/** [med] null: the comparison did not come. */
@Composable
internal fun MedicationCard(med: JsonObject?, started: String, rhr: List<JsonObject>) {
    val c = AppTheme.colors
    val since = runCatching { LocalDate.parse(started).format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())) }.getOrDefault(started)
    val all = (med?.get("all") as? JsonArray)?.mapNotNull { it.obj() }?.associateBy { it["metric"].str() }.orEmpty()
    val nWith = med?.get("n_with").num()?.roundToInt() ?: 0
    val nWithout = med?.get("n_without").num()?.roundToInt() ?: 0
    Section("Medication") {
        Column(Modifier.fillMaxWidth().padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            if (med?.get("status").str() == "ok" && all.isNotEmpty()) {
                Text("Days with medication vs without", style = AppType.headline)
                Row {
                    Spacer(Modifier.weight(1f))
                    listOf("With" to 84.dp, "Without" to 84.dp, "Change" to 64.dp).forEach { (name, width) ->
                        Text(name, style = AppType.footnote, color = c.secondaryLabel, textAlign = TextAlign.End, modifier = Modifier.width(width))
                    }
                }
                MED_ROWS.forEach { m ->
                    val e = all[m] ?: return@forEach
                    val w = e["with"].num()
                    val wo = e["without"].num()
                    // From the displayed (whole-number) values, so "65 / 65" never reads "+1".
                    val d = if (w != null && wo != null) (w.roundToInt() - wo.roundToInt()).toDouble() else e["delta"].num() ?: 0.0
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(METRIC[m]?.first ?: m, style = AppType.subhead, modifier = Modifier.weight(1f))
                        Text(medValue(m, w), style = AppType.subhead, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.width(84.dp))
                        Text(medValue(m, wo), style = AppType.subhead, color = c.secondaryLabel, textAlign = TextAlign.End, modifier = Modifier.width(84.dp))
                        Text(metricDelta(m, d, null), style = AppType.subhead, color = effectColor(m, d), textAlign = TextAlign.End, modifier = Modifier.width(64.dp))
                    }
                }
                Text("$nWith days with a dose, $nWithout without, ${if (startedBefore90Days(started)) "in the last 90 days" else "since $since"}.", style = AppType.footnote, color = c.secondaryLabel)
                val bt = med?.get("by_time").obj()
                val later = (bt?.get("all") as? JsonArray)?.mapNotNull { it.obj() }?.firstOrNull { it["metric"].str() == "bed_start" }?.get("delta").num()
                if (bt?.get("status").str() == "ok" && later != null && kotlin.math.abs(later) >= 5) Text(
                    "Doses after ${clock(bt?.get("split").str().orEmpty())}: you tended to fall asleep ${kotlin.math.abs(later).roundToInt()} min ${if (later > 0) "later" else "earlier"}.",
                    style = AppType.subhead,
                )
            } else {
                val before = rhr.lastOrNull { (it["date"].str() ?: "") < started && it["baseline"].num() != null }?.get("baseline").num()
                val after = rhr.lastOrNull { it["baseline"].num() != null }?.takeIf { (it["date"].str() ?: "") >= started }?.get("baseline").num()
                Text(
                    if (before != null && after != null) "Since you started ($since): resting HR from ${before.roundToInt()} to ${after.roundToInt()} bpm" else "Since you started ($since)",
                    style = AppType.headline,
                )
                Text(
                    if (med == null) "The comparison of days with and without a dose could not be loaded. Pull down to try again."
                    else "Days with and without a dose are compared once there are 3 of each. ${if (startedBefore90Days(started)) "In the last 90 days" else "So far"}: $nWith with, $nWithout without.",
                    style = AppType.subhead, color = c.secondaryLabel,
                )
            }
            val levels = Api.doseLevels(med).filter { it.n > 0 } // a step with no dose days has nothing to show
            if (levels.isNotEmpty()) {
                var open by rememberSaveable { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().clip(AppShape.small).clickable(role = Role.Button) { open = !open }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("By dose", style = AppType.headline, modifier = Modifier.weight(1f))
                    ExpandChevron(open)
                }
                if (open) ByDose(levels)
            }
            Text("Averages from your own data. Other things may play a part. Not medical advice.", style = AppType.footnote, color = c.secondaryLabel)
        }
    }
}

// Rows of the By dose table: label and the value as shown ("—" when null: under 3 dose days).
internal val BY_DOSE:List<Pair<String, (Map<String, Double?>) -> String?>> = listOf(
    "Resting HR" to { m -> m["rhr"]?.let { "${it.roundToInt()} bpm" } },
    "Time asleep" to { m -> m["total_min"]?.roundToInt()?.let { "${it / 60} h ${"%02d".format(it % 60)}" } },
    "Bedtime" to { m -> m["bed_start"]?.let(::bedClock) },
    "Energy" to { m -> m["energy"]?.let { "%.1f".format(it) } },
    "Mood" to { m -> m["valence"]?.let { "%.1f".format(it) } },
    "Focus" to { m -> m["focus"]?.let { "%.1f".format(it) } },
    "Appetite" to { m -> m["appetite"]?.let { "%.1f".format(it) } },
    "Crash" to { m -> m["crash"]?.let { "%.1f".format(it) } },
    "Blood pressure" to { m -> m["sys"]?.let { s -> m["dia"]?.let { d -> "${s.roundToInt()}/${d.roundToInt()}" } } },
)

private val ESTIMATED = setOf("Time asleep", "Bedtime")

/**
 * Steps as columns, measures as rows (as the with / without table above). The label column stays put; the step
 * columns share one scroll state, so from three steps on they slide together and open at the latest.
 */
@Composable
private fun ByDose(levels: List<Api.DoseLevel>) {
    val c = AppTheme.colors
    val scroll = rememberScrollState()
    LaunchedEffect(scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    val fmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    val min = (12 + 84 * LocalDensity.current.fontScale).dp // "11:37 PM" plus a gap, at any text size
    BoxWithConstraints {
        // Narrow screen or large text: a label beside the values would leave room for one step only, so it goes above them.
        val stack = levels.size > 1 && (maxWidth - 112.dp) / min < 2f
        val room = if (stack) maxWidth else maxWidth - 112.dp
        // Whole columns only at rest: when the steps overflow, the visible ones widen to fill the space exactly.
        val fit = maxOf(1, (room / min).toInt())
        val col = Modifier.width(if (levels.size <= fit) min else room / fit)
        Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            @Composable
            fun Line(label: String, cells: @Composable (Api.DoseLevel) -> Unit) {
                @Composable
                fun Values(m: Modifier) = Row(m.horizontalScroll(scroll), horizontalArrangement = Arrangement.End) {
                    levels.forEach { Box(col, contentAlignment = Alignment.CenterEnd) { cells(it) } }
                }
                if (stack) Column {
                    if (label.isNotEmpty()) Text(label, style = AppType.footnote, color = c.secondaryLabel)
                    Values(Modifier.fillMaxWidth())
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.width(112.dp))
                    Values(Modifier.weight(1f))
                }
            }
            Line("") { l ->
                Column(horizontalAlignment = Alignment.End) {
                    Text(Api.mgLabel(l.mg), style = AppType.headline, maxLines = 1)
                    Text(l.from.format(fmt), style = AppType.footnote, color = c.secondaryLabel, maxLines = 1)
                }
            }
            Line("Dose days") { Text(it.n.toString(), style = AppType.subhead, fontWeight = FontWeight.SemiBold) }
            BY_DOSE.filter { (_, value) -> levels.any { value(it.means) != null } }.forEach { (label, value) ->
                Hairline()
                Line(label) { l ->
                    val v = value(l.means)
                    Text(if (v != null && label in ESTIMATED) circa(v) else AnnotatedString(v ?: "—"), style = AppType.subhead, color = if (v == null) c.secondaryLabel else c.label, maxLines = 1)
                }
            }
            Text(
                (if (levels.size > fit) "Swipe the table for earlier steps. " else "") +
                    "Each step runs from the date under it. Scales are 1 to 5. “—”: under 3 dose days on that step in the last 90 days.",
                style = AppType.footnote, color = c.secondaryLabel,
            )
        }
    }
}
