package com.nsheremet.circa.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.HorizontalRule
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Sick
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.WineBar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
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
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull
private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull

/** One load of Insights; a part that did not come is null. */
private data class InsightsPage(
    val felt: Boolean, // Guess first is on (from /today)
    val kinds: List<Pair<String, JsonObject>>?, // logged at least once; never-logged kinds would all read "log 3 more days"
    val experiments: JsonObject?, // `/experiments`
    val things: List<JsonObject>?, // `/marks.things` that have marks
)

private suspend fun loadInsights(ctx: Context): InsightsPage = withContext(Dispatchers.Default) {
    val today = async { Api.today(ctx).obj() }
    val insights = async { Api.insights(ctx).obj() }
    val experiments = async { Api.experiments(ctx).obj() }
    val marks = Api.marks(ctx).obj()
    val kinds = insights.await()?.get("kinds").obj()
    InsightsPage(
        today.await()?.get("guess").obj()?.get("on").str() == "true",
        kinds?.let { k -> AFFECT_KINDS.mapNotNull { kind -> k[kind].obj()?.takeIf { it["status"].str() == "ok" || (it["n_with"].num() ?: 0.0) > 0 }?.let { kind to it } } },
        experiments.await(),
        (marks?.get("things") as? JsonArray)?.mapNotNull { it.obj() }?.filter { (it["n"].num() ?: 0.0) > 0 },
    )
}

/** Trends › Insights: the experiment, What affects you and what comes before each thing you mark. */
@Composable
fun InsightsScreen(header: @Composable () -> Unit) {
    val ctx = LocalContext.current
    var page by remember { mutableStateOf<InsightsPage?>(null) }
    var testing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var loadedAt by remember { mutableIntStateOf(0) }
    var saves by remember { mutableIntStateOf(0) } // a load that began before a save would bring the old experiment back
    LoadWhenShown(refresh, saves) { val at = refresh; page = loadInsights(ctx); loadedAt = at }
    /** Runs [call] unless one still runs: its reply is the new `/experiments`, no reply says [failed]. */
    fun save(failed: String, call: suspend () -> JsonObject?) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                val reply = call() ?: return@launch Toast.makeText(ctx, failed, Toast.LENGTH_SHORT).show()
                page = page?.copy(experiments = reply)
                testing = false
                saves++
            } finally { saving = false }
        }
    }
    fun start(kind: String, metric: String) = save("Could not start the test") { Api.startExperiment(ctx, kind, metric) }
    LargeTitleScaffold("Trends", refreshing = refresh > loadedAt, onRefresh = { refresh++ }, subtitle = trendsSubtitle(ctx)) {
        item { Box(Modifier.padding(bottom = AppSpace.m)) { header() } }
        val p = page ?: return@LargeTitleScaffold loading()
        val exp = p.experiments?.get("active").obj()
        exp?.let { x ->
            item {
                ExperimentCard(
                    x,
                    onAgain = { start(x["kind"].str().orEmpty(), x["metric"].str().orEmpty()) },
                    onDone = { x["id"].num()?.toInt()?.let { id -> save("Could not end the test") { Api.stopExperiment(ctx, id) } } },
                )
            }
        }
        // One experiment at a time: the entry row hides while one is on the card, or may be.
        if (!p.kinds.isNullOrEmpty()) item { WhatAffectsYou(p.kinds, if (p.experiments != null && exp == null) ({ testing = true }) else null) }
        if (!p.things.isNullOrEmpty()) item {
            Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                SectionTitle("Things you mark", "last 90 days")
                p.things.forEach { MarkInsight(it) }
            }
        }
        if (p.kinds == null || p.kinds.isEmpty() && p.things == null) loadFailed()
        else if (p.kinds.isEmpty() && p.things?.isEmpty() == true) item { InsetCard { NothingYet() } }
    }
    if (testing && LocalTabShown.current()) TestDialog(page?.felt == true, { testing = false }, ::start)
}

/** What will stand here and what it needs: the server compares from 3 days with a thing and 3 without it. */
@Composable
internal fun NothingYet() = EmptyState(
    Icons.Rounded.Lightbulb, "What affects you will appear here",
    "Log alcohol, a late meal or a workout in Fill in on Today. It takes 3 days with one and 3 without.",
)

private val AFFECT_KINDS = listOf("alcohol", "caffeine_late", "late_meal", "workout", "stress", "travel", "sick", "breathe")

private val AFTER = mapOf(
    "alcohol" to "after alcohol", "caffeine_late" to "after late caffeine", "late_meal" to "after a late meal",
    "workout" to "after a workout", "stress" to "after a stressful day", "travel" to "after travel",
    "breathe" to "after breathing", "phone_in_bed" to "after using your phone in bed",
)

private val KIND_ICON = mapOf(
    "alcohol" to Icons.Rounded.WineBar, "caffeine_late" to Icons.Rounded.Coffee, "late_meal" to Icons.Rounded.Restaurant,
    "workout" to Icons.Rounded.FitnessCenter, "stress" to Icons.Rounded.Bolt, "travel" to Icons.Rounded.Flight,
    "sick" to Icons.Rounded.Sick, "breathe" to Icons.Rounded.Air, "phone_in_bed" to Icons.Rounded.Smartphone,
)

// 1 = higher is better, -1 = lower is better (wind_down: later is worse); bedtime is neither.
private val BETTER = mapOf("sleep_score" to 1, "deep_min" to 1, "rem_min" to 1, "hrv" to 1, "total_min" to 1, "rhr" to -1, "awake_min" to -1, "strain" to -1, "day_hr" to -1, "stress" to -1, "wind_down" to -1, "felt" to 1, "stress_load" to -1, "steps" to 1)

/** Pill / change colour: good, bad or neutral for this metric. */
@Composable
internal fun effectColor(metric: String, delta: Double): Color {
    val c = AppTheme.colors
    val dir = if (kotlin.math.abs(delta) < (if (metric == "strain" || metric == "stress_load") 0.05 else 0.5)) 0.0 else (BETTER[metric] ?: 0) * delta
    return if (dir > 0) c.goodText else if (dir < 0) c.badText else c.secondaryLabel
}

private fun sentence(kind: String, e: JsonObject): String? {
    val m = e["metric"].str() ?: return null
    val w = e["with"].num() ?: return null
    val wo = e["without"].num() ?: return null
    val (a, b) = effectValues(m, w, wo)
    if (kind == "sick") return "Around days you logged feeling unwell, your strain index averaged $a vs $b on other nights."
    val on = "On nights ${AFTER[kind]}"
    return if (m == "bed_start") "$on you tended to fall asleep at $a vs $b."
    else if (m == "wind_down") "$on your body started to settle at $a vs $b."
    else if (m == "felt") "The morning ${AFTER[kind]} you felt $a vs $b out of 100."
    else "$on your ${METRIC[m]?.second ?: m} averaged $a vs $b."
}

/** One effect in words: "Deep sleep 20 min shorter", "Bedtime 25 min later", "HRV 6 % lower". */
internal fun effectWords(metric: String, d: Double, pct: Double?): String {
    val by = metricDelta(metric, d, pct)
    if (by[0] != '+' && by[0] != '−') return "${effectName(metric)} about the same"
    val (up, down) = when (metric) {
        "bed_start", "wind_down" -> "later" to "earlier"
        "deep_min", "rem_min", "total_min", "awake_min" -> "longer" to "shorter"
        else -> "higher" to "lower"
    }
    return "${effectName(metric)} ${by.drop(1)} ${if (d > 0) up else down}"
}

private fun effectWords(e: JsonObject) = effectWords(e["metric"].str().orEmpty(), e["delta"].num() ?: 0.0, e["pct"].num())

private fun effectName(metric: String) = if (metric == "felt") "Felt" else (METRIC[metric]?.second ?: metric).replaceFirstChar { it.uppercase() }

/** The averages with and without a thing as they are written: "1 h 23 min", "57 bpm". */
internal fun effectValues(metric: String, with: Double, without: Double): Pair<String, String> {
    fun text(v: Double) = if (metric.endsWith("_min")) duration(v.roundToInt()) else metricValue(metric, v)
    // A clear difference in resting heart rate can be under one beat, and would read as the same number twice.
    return if (metric == "rhr" && text(with) == text(without)) "%.1f bpm".format(with) to "%.1f bpm".format(without) else text(with) to text(without)
}

// How much the whole line of a metric is, in its own unit: 12 times the smallest spread the server counts (insights.FLOORS),
// so that the dots of the smallest clear difference still stand apart and an hour is equally long for every factor.
private val LINE_SPAN = mapOf(
    "sleep_score" to 36.0, "deep_min" to 60.0, "rem_min" to 60.0, "total_min" to 180.0, "awake_min" to 120.0, "hrv" to 60.0, "rhr" to 18.0,
    "bed_start" to 180.0, "wind_down" to 180.0, "strain" to 60.0, "felt" to 60.0, "temp" to 6.6,
)

/** Where the dots with and without a thing stand on their line, 0 to 1, their middle in the middle of it; a difference too large for the line widens it. */
internal fun effectSpots(metric: String, with: Double, without: Double): Pair<Float, Float> {
    val gap = with - without
    val half = gap / maxOf(LINE_SPAN[metric] ?: 0.0, kotlin.math.abs(gap) * 1.25, 1e-6) / 2
    return (0.5 + half).toFloat() to (0.5 - half).toFloat()
}

private const val EARLY = "Early, few days"

/**
 * How large the difference is; null when the server calls it no clear effect ([strong] is more than half the usual spread of the days without).
 * [z] is the difference in such spreads: from 1 on it is large, under it moderate. With under 5 nights on either side it is only early.
 */
internal fun effectStrength(strong: Boolean, z: Double, nWith: Int, nWithout: Int): String? = when {
    !strong -> null
    minOf(nWith, nWithout) < 5 -> EARLY
    kotlin.math.abs(z) >= 1 -> "Large difference"
    else -> "Moderate difference"
}

private val FACTOR_INDENT = 56.dp // the notch, the icon and the gaps after them

/** Two dots on one line in the metric's own unit: hollow without the thing, filled with it. [basis], how sure the difference is, is only said. */
@Composable
private fun EffectRail(kind: String, metric: String, with: Double, without: Double, basis: String) {
    val (a, b) = effectValues(metric, with, without)
    val (x, y) = effectSpots(metric, with, without)
    val marks = listOf(Mark(x, "with ${shortHours(a)}"), Mark(y, "without ${shortHours(b)}", Tone.OUTLINE, hollow = true))
    val measurer = rememberTextMeasurer()
    val style = directStyle
    val words = marks.sumOf { measurer.measure(it.text, style).size.width } + with(LocalDensity.current) { RAIL_GAP.roundToPx() }
    // Only when the two words do not fit in one row does the second stand under the line, which then keeps room for it.
    BoxWithConstraints { Plot(
        "${(AFTER[kind] ?: "around days you felt unwell").replaceFirstChar { it.uppercase() }}, ${METRIC[metric]?.second ?: metric} $a instead of $b. $basis.",
        listOf(Panel(20.dp, Scale(under = words > constraints.maxWidth)) { rail(marks) }),
        emptyList(),
    ) }
}

/** A row led by something the user said: the notch, its plain icon, [title] over [detail]. It brings its own padding, but none at its end: a chevron follows, and an effect needs the width. */
@Composable
private fun SaidRow(icon: ImageVector, title: String, detail: String) {
    val c = AppTheme.colors
    Row(Modifier.padding(start = AppSpace.l, top = AppSpace.l, bottom = AppSpace.l), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.m)) {
        Box(Modifier.width(8.dp), contentAlignment = Alignment.Center) { Notch() }
        Icon(icon, null, Modifier.size(24.dp), tint = c.label)
        Column(Modifier.weight(1f)) {
            Text(title, style = AppType.body)
            Text(detail, style = AppType.subhead, color = c.secondaryLabel)
        }
    }
}

@Composable
internal fun WhatAffectsYou(kinds: List<Pair<String, JsonObject>>, onTest: (() -> Unit)?) {
    val haptic = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        SectionTitle("What affects you", "last 90 days")
        Group { kinds.forEach { (kind, k) -> key(kind) { FactorRow(kind, k) } } }
        if (onTest != null) TintButton("Test it yourself") { haptic.tick(); onTest() }
    }
}

/** One factor: its clearest effect in words, with "early" after few days, and as two dots on a line; how sure that is and all else opens. Below the minimum only the count of its days; what the server knows before it has an effect opens. */
@Composable
private fun FactorRow(kind: String, k: JsonObject) {
    val name = if (kind == "sick") "Feeling unwell" else KIND_LABEL[kind] ?: kind
    val icon = KIND_ICON[kind] ?: Icons.Rounded.HorizontalRule
    val nWith = k["n_with"].num()?.roundToInt() ?: 0
    val nWithout = k["n_without"].num()?.roundToInt() ?: 0
    val known = listOfNotNull(
        // Breathe only: the ring's stress in the hour after vs before a session.
        k["stress"].obj()?.let { s -> s["delta"].num()?.roundToInt()?.let { r ->
            "Stress ${if (r < 0) "−" else "+"}${kotlin.math.abs(r)} in the hour after · ${s["n"].num()?.roundToInt() ?: 0} sessions"
        } },
        // Sick only: days the strain index was already raised before the logged day (median over episodes).
        k["lead"].obj()?.get("days").num()?.roundToInt()?.takeIf { it > 0 }?.coerceAtMost(7)?.let { n ->
            "Your body signals rose about $n ${if (n == 1) "day" else "days"} before you felt sick."
        },
        // Kinds with 3 finished episodes of their own: the median raised nights after one.
        k["cost"].obj()?.takeIf { it["status"].str() == "ok" }?.let { p -> p["nights"].num()?.let { v ->
            (if (v == 0.0) "Usually no extra nights" else "Usually costs you ${nightsText(v)}") + " · ${p["n"].num()?.roundToInt() ?: 0} times"
        } },
    )
    if (k["status"].str() != "ok") {
        val row = @Composable { SaidRow(icon, name, if (nWith < 3) "$nWith of 3 days" else "$nWithout of 3 days without it") }
        return if (known.isEmpty()) row() else Opening(row) { Column(Modifier.padding(start = FACTOR_INDENT)) { known.forEach { Note(it) } } }
    }
    val all = (k["all"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
    val top = (k["top"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
    val e = top.firstOrNull()
    val strength = effectStrength(e != null, e?.get("z").num() ?: 0.0, e?.get("n_with").num()?.roundToInt() ?: nWith, e?.get("n_without").num()?.roundToInt() ?: nWithout)
    val early = strength == EARLY
    val nights = "$nWith ${if (kind == "sick") "days" else "nights"} with, $nWithout without"
    val with = e?.get("with").num()
    val without = e?.get("without").num()
    Opening({
        Column {
            SaidRow(icon, name, e?.let { effectWords(it) + if (early) " ·\u00A0early" else "" } ?: "No clear difference so far")
            if (e != null && with != null && without != null) Box(Modifier.underTitle().padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l)) {
                EffectRail(kind, e["metric"].str().orEmpty(), with, without, listOfNotNull(strength, nights).joinToString(", "))
            }
        }
    }) {
        Column(Modifier.padding(start = FACTOR_INDENT)) {
            Note(listOfNotNull(strength.takeIf { !early }, nights).joinToString(" · "))
            known.forEach { Note(it) }
        }
        // The two dots have the averages of the clearest effect; only a row says that a feeling is of the morning after, out of 100.
        EffectTable(kind, top, (top + all).distinct().filter { it != e || it["metric"].str() == "felt" })
        Box(Modifier.padding(start = FACTOR_INDENT)) { Note("Averages from your own nights. Other things may play a part.") }
    }
}

/** [effects] as rows of their averages with and without the thing, the clear ones ([top]) in the main colour; TalkBack reads each as a sentence. It starts at the card's edge as the line with two dots does: the names need the width. */
@Composable
private fun EffectTable(kind: String, top: List<JsonObject>, effects: List<JsonObject>) {
    val c = AppTheme.colors
    val rows = effects.mapNotNull { e -> sentence(kind, e)?.let { e to it } }
    if (rows.isNotEmpty()) Column(Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.m), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        TableHead(Modifier.clearAndSetSemantics {})
        rows.forEach { (e, spoken) ->
            val metric = e["metric"].str().orEmpty()
            val (with, without) = effectValues(metric, e["with"].num() ?: 0.0, e["without"].num() ?: 0.0)
            TableRow(
                if (metric == "felt") "Felt the morning after, out of 100" else effectName(metric), AnnotatedString(shortHours(with)), AnnotatedString(shortHours(without)),
                Modifier.clearAndSetSemantics { contentDescription = spoken }, if (e in top) c.label else c.secondaryLabel,
            )
        }
    }
}

// Experiment kinds (backend insights.experiment) as the "do it" day's instruction; a "skip it" day reads "No …".
internal val TEST_ON = mapOf(
    "alcohol" to "Alcohol", "caffeine_late" to "Coffee after 14:00", "late_meal" to "Late meal", "workout" to "Workout",
    "breathe" to "Breathing session", "phone_in_bed" to "Phone in bed",
)
private val TEST_METRICS = listOf("sleep_score", "deep_min", "rem_min", "hrv", "rhr", "total_min", "awake_min", "bed_start")

/** Pick a habit and what to watch; [onStart] gets (kind, metric). [felt]: Guess first is on. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TestDialog(felt: Boolean, onDismiss: () -> Unit, onStart: (String, String) -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    var kind by remember { mutableStateOf<String?>(null) }
    var metric by remember { mutableStateOf("deep_min") }
    @Composable fun chips(options: List<Pair<String, String>>, selected: String?, pick: (String) -> Unit) = FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AppSpace.s),
    ) {
        options.forEach { (k, label) -> Chip(label, k == selected, { haptic.tick(); pick(k) }) }
    }
    AlertDialog(properties = GlassDialog,
        onDismissRequest = onDismiss,
        title = { Text("Test it yourself", style = AppType.title) },
        confirmButton = {
            TextButton({ haptic.tick(); kind?.let { onStart(it, metric) } }, enabled = kind != null) { Text("Start") }
        },
        dismissButton = { TextButton({ haptic.tick(); onDismiss() }) { Text("Cancel") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                Text("Habit", style = AppType.footnote, color = c.secondaryLabel)
                chips(TEST_ON.map { (k, label) -> k to clockText(label) }, kind) { kind = it }
                Text("What to watch", style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(top = AppSpace.s))
                // "felt" needs morning guesses: offered only while Guess first is on.
                chips((if (felt) TEST_METRICS + "felt" else TEST_METRICS).map { m -> m to METRIC.getValue(m).second.replaceFirstChar { it.uppercase() } }, metric) { metric = it }
                Text(
                    "14 days: 7 with it and 7 without, in a random order. A day counts when your journal matches the plan.",
                    style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(top = AppSpace.s),
                )
            }
        },
    )
}

/** `/experiments.active`: running = today's instruction over the plan; done = the delta, "Run again" / "Done". What was counted, how to read the plan and "Stop" open. */
@Composable
internal fun ExperimentCard(x: JsonObject, onAgain: () -> Unit, onDone: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val kind = x["kind"].str().orEmpty()
    val metric = x["metric"].str().orEmpty()
    val plan = x["plan"].str().orEmpty()
    val on = clockText(TEST_ON[kind] ?: kind)
    val name = METRIC[metric]?.second ?: metric
    val done = x["status"].str() == "done"
    fun days(k: String) = (x[k] as? JsonArray)?.mapNotNull { it.num()?.toInt() }.orEmpty().toSet()
    // Yesterday is listed as skipped until its night has synced: not a miss yet.
    val start = runCatching { LocalDate.parse(x["start"].str()) }.getOrNull()
    val pending = start?.let { ChronoUnit.DAYS.between(it, LocalDate.now()).toInt() - 1 }
    val kept = days("kept")
    val crossed = days("skipped") - setOfNotNull(pending)
    val today = if (done) null else (x["day"].num()?.toInt() ?: 1) - 1
    val counted = "${kept.size} of ${kept.size + crossed.size} days counted"
    val instruction = (if (x["today"].str() == "on") "" else "no ") + on.replaceFirstChar { it.lowercase() }
    val e = if (done) (x["result"].obj()?.get("all") as? JsonArray)?.firstOrNull().obj() else null
    val ends = start?.takeIf { !done }?.plusDays(plan.length - 1L)?.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
    val foot = listOfNotNull(if (kept.size + crossed.size > 0) counted else null, ends?.let { "ends $it" }).joinToString(" · ")
    InsetCard(color = MaterialTheme.colorScheme.primaryContainer) {
        Opening({
            Row(Modifier.padding(AppSpace.l), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.m)) {
                Icon(KIND_ICON[kind] ?: Icons.Rounded.Science, null, Modifier.size(24.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (done) "Experiment · finished" else "Experiment", style = AppType.footnote)
                    Text(if (done) on else "Today: $instruction", style = AppType.headline)
                }
            }
        }, face = {
            Column(Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                Text((if (today != null) "Day ${today + 1} of ${plan.length}" else "${plan.length} days") + " · $name", style = AppType.subhead)
                if (done) {
                    val d = e?.get("delta").num()
                    val strong = e?.get("strong").str() == "true"
                    if (d != null) (if (strong) AppType.display else AppType.title).let { Text(circa(metricDelta(metric, d, e?.get("pct").num()), it), style = it) }
                    // Under three counted days a side the server sends no comparison.
                    if (!strong) Text(if (d == null) "Too few days counted to compare." else "No clear difference in this test.", style = AppType.subhead)
                }
                PlanCells(
                    plan, kept, crossed, today, start,
                    (if (today != null) "Day ${today + 1} of ${plan.length}, today: $instruction" else "${plan.length}-day plan") +
                        if (kept.size + crossed.size > 0) ". $counted, ${crossed.size} skipped." else ".",
                )
                if (done) Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.s), verticalAlignment = Alignment.CenterVertically) {
                    TintButton("Run again", Modifier.weight(1f), main = true) { haptic.tick(); onAgain() }
                    TextButton({ haptic.tick(); onDone() }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Done") }
                }
            }
        }) {
            if (foot.isNotEmpty()) Note(foot.replaceFirstChar { it.uppercase() })
            e?.let { sentence(kind, it) }?.let { Note(it) }
            if (plan.isNotEmpty()) Note("Filled: ${on.replaceFirstChar { it.lowercase() }}. Outlined: without it." + if (crossed.isEmpty()) "" else " Crossed: not counted.")
            // Ends the test the same way "Done" does, so a mis-started one does not block the next for 14 days.
            if (!done) TextButton({ haptic.tick(); onDone() }, Modifier.padding(start = AppSpace.xs, bottom = AppSpace.s)) { Text("Stop") }
        }
    }
}

/**
 * One cell per plan day: filled to do it, outlined to go without. Days to come are pale, a day that did not count is crossed, today stands
 * in a ring.
 */
@Composable
private fun PlanCells(plan: String, kept: Set<Int>, crossed: Set<Int>, today: Int?, start: LocalDate?, describe: String) {
    if (plan.isEmpty()) return EmptyPlot("No days planned yet")
    val n = plan.length
    fun date(i: Int, pattern: String) = start?.plusDays(i.toLong())?.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
    fun state(i: Int) = when {
        i in crossed -> "not counted"
        i in kept -> "counted"
        i == today -> "today"
        today != null && i > today -> "to come"
        else -> "not counted yet"
    }
    val ticks = listOfNotNull(0, today, n - 1).distinct().mapNotNull { i -> date(i, "d MMM")?.let { Tick(slot(i, n), it) } }
    Plot(
        describe,
        listOf(Panel(26.dp, Scale(above = today != null, under = false)) {
            val place = area.width / n
            val side = minOf(place - 6.dp.toPx(), 18.dp.toPx())
            plan.forEachIndexed { i, p ->
                val at = Offset(x(slot(i, n)), area.center.y)
                val ink = if (i in kept || i == today) colors.primary else colors.pale
                fun square(size: Float, color: Color, line: Float?) = drawRoundRect(
                    color, at - Offset(size / 2, size / 2), Size(size, size), CornerRadius(size / 5), if (line == null) Fill else Stroke(line),
                )
                val line = 2.dp.toPx()
                if (p == '1') square(side, ink, null) else square(side - line, ink, line)
                if (i == today) square(minOf(side + 6.dp.toPx(), place), colors.onSurface, 1.5.dp.toPx())
                if (i in crossed) {
                    val r = side / 2
                    drawLine(colors.onSurface, at - Offset(r, r), at + Offset(r, r), line, StrokeCap.Round)
                    drawLine(colors.onSurface, at + Offset(-r, r), at + Offset(r, -r), line, StrokeCap.Round)
                }
            }
            if (today != null) label("today", x(slot(today, n)), area.top)
        }),
        ticks, Modifier.padding(top = AppSpace.s),
        read = { at, _ ->
            val i = (at * n).toInt().coerceIn(0, n - 1)
            Reading(slot(i, n), listOfNotNull(date(i, "EEE d MMM") ?: "Day ${i + 1}", if (plan[i] == '1') "with it" else "without it", state(i)).joinToString(", "))
        },
    )
}

/** Short name (pills, tables) and sentence name per insight metric. */
internal val METRIC = mapOf(
    "sleep_score" to ("Sleep score" to "sleep score"), "deep_min" to ("Deep" to "deep sleep"), "rem_min" to ("REM" to "REM sleep"),
    "hrv" to ("HRV" to "HRV"), "rhr" to ("Resting HR" to "resting heart rate"), "total_min" to ("Time asleep" to "time asleep"),
    "awake_min" to ("Awake" to "time awake"), "bed_start" to ("Bedtime" to "bedtime"), "strain" to ("Strain" to "strain index"),
    "day_hr" to ("Daytime HR" to "daytime heart rate"), "wind_down" to ("Settling" to "settling time"),
    "felt" to ("Felt" to "how recovered you felt"), "stress_load" to ("Stress" to "stress load"), "steps" to ("Steps" to "steps"),
    "temp" to ("Skin temperature" to "skin temperature"),
)


/** bed_start and wind_down are minutes from midnight (23:30 = -30). */
internal fun bedClock(m: Double): String = clock(LocalTime.MIDNIGHT.plusMinutes(m.roundToInt().toLong()))

/** A value in its unit: "52 min", "7 h 12 min", "11:40 PM", "58 bpm", "78". */
internal fun metricValue(metric: String, v: Double): String = when (metric) {
    "bed_start", "wind_down" -> bedClock(v)
    "total_min" -> duration(v.roundToInt())
    "strain" -> "%.1f".format(v)
    "stress_load" -> "%.1f h".format(v)
    "steps" -> "%,d".format(v.roundToInt())
    "sleep_score", "felt" -> v.roundToInt().toString()
    "hrv" -> "${v.roundToInt()} ms"
    "rhr", "day_hr" -> "${v.roundToInt()} bpm"
    "temp" -> "%.1f °C".format(v)
    else -> "${v.roundToInt()} min"
}

/** Signed change: "−25 min", "+3 bpm"; HRV as a percent when [pct] is given. */
internal fun metricDelta(metric: String, d: Double, pct: Double?): String {
    val a = kotlin.math.abs(d)
    val body = when {
        metric == "hrv" && pct != null -> "${kotlin.math.abs(pct).roundToInt()} %"
        metric == "strain" -> "%.1f".format(a)
        metric == "sleep_score" || metric == "felt" -> "${a.roundToInt()} pts"
        metric == "bed_start" || metric == "wind_down" || metric == "total_min" -> "${a.roundToInt()} min"
        else -> metricValue(metric, a)
    }
    return if (body.startsWith("0 ") || body.startsWith("0.0") || body == "0") body else (if (d < 0) "−" else "+") + body // no "−0 ms"
}

/** One top effect of a marked thing against the user's other days: "The night before, you slept 52 min less than usual." */
private fun markSentence(e: JsonObject): String? {
    val m = e["metric"].str() ?: return null
    val d = e["delta"].num() ?: return null
    val a = kotlin.math.abs(d)
    val min = duration(a.roundToInt())
    val more = if (d > 0) "more" else "less"
    return when (m) {
        "total_min" -> "The night before, you slept $min $more than usual."
        "awake_min" -> "The night before, you were awake $min $more than usual."
        "deep_min" -> "The night before, you got $min $more deep sleep than usual."
        "bed_start" -> "The night before, you fell asleep $min ${if (d > 0) "later" else "earlier"} than usual."
        "steps" -> "The day before, you took ${metricValue(m, a)} ${if (d > 0) "more" else "fewer"} steps than usual."
        "felt" -> "That morning, you felt ${a.roundToInt()} pts $more recovered than usual."
        else -> "The ${if (m == "stress_load") "day" else "night"} before, your ${METRIC[m]?.second ?: m} was ${metricDelta(m, a, e["pct"].num()).removePrefix("+")} ${if (d > 0) "higher" else "lower"} than usual."
    }
}

/** What comes before one thing the user named (`/marks.things[]`): its name with what stands out most and its marks by part of the day; the sentences open. Read-only; marking is on Today. */
@Composable
internal fun MarkInsight(t: JsonObject) {
    val times = (t["marks"] as? JsonArray)?.mapNotNull { it.num()?.toLong()?.times(1000) }.orEmpty()
    val n = t["n"].num()?.roundToInt() ?: times.size
    val ok = t["status"].str() == "ok"
    val top = (t["top"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
    val counts = remember(times) {
        val parts = times.groupingBy { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).hour / 6 }.eachCount()
        MARK_PARTS.indices.map { parts[it] ?: 0 }
    }
    val answer = marksWhen(counts, n > times.size)
    InsetCard {
        Opening({
            SaidRow(
                Icons.Rounded.Flag, t["name"].str().orEmpty(),
                "$n ${if (n == 1) "time" else "times"} · " +
                    if (!ok) "${t["n_with"].num()?.roundToInt() ?: 0} of 3 days" else top.firstOrNull()?.let { "Before: ${effectWords(it)}" } ?: "Nothing stands out so far",
            )
        }, face = {
            Box(Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l)) { if (times.isEmpty()) EmptyPlot("No marks yet") else MarkTimes(times, counts, answer) }
        }) {
            if (n > times.size && times.isNotEmpty()) Note("$answer.") // the chart shows the rest of it, but not that these are only the last ones
            if (!ok) Note("Mark it on 3 days to see what comes before.") else {
                // "Like that" is the clearest effect, which stands in the title row; only its sentence says that a feeling is of the same morning.
                top.firstOrNull()?.takeIf { it["metric"].str() == "felt" }?.let(::markSentence)?.let { Note(it) }
                t["pattern"].obj()?.let { p ->
                    val hits = p["hits"].num()?.roundToInt() ?: return@let
                    val others = (p["alike"].num()?.roundToInt() ?: return@let) - hits // `alike` counts the hits too
                    Note(
                        "${if (p["metric"].str() in setOf("steps", "stress_load")) "Days" else "Nights"} like that came before $hits of your ${p["marked"].num()?.roundToInt() ?: return@let} marks. " +
                            if (others == 1) "1 other passed without one." else "${if (others == 0) "No" else others} others passed without one.",
                    )
                }
                top.drop(1).mapNotNull(::markSentence).forEach { Note(it) }
                Note("From your own days. Other things may play a part.")
            }
        }
    }
}

private val MARK_PARTS = listOf("Night", "Morning", "Afternoon", "Evening") // six hours each, from midnight
private val IN_PART = listOf("at night", "in the morning", "in the afternoon", "in the evening")

/** When it happens, from the marks in each of [MARK_PARTS]: "All 5 in the afternoon", "3 of 5 in the evening", "At different times of day"; with [last] there were more before these. */
internal fun marksWhen(counts: List<Int>, last: Boolean = false): String {
    val all = counts.sum()
    val most = counts.max()
    val part = IN_PART[counts.indexOf(most)]
    return when {
        most * 2 <= all -> "At different times of day"
        last -> "${if (most == all) "All" else "$most"} of the last $all $part"
        all == 1 -> "Once, $part"
        most == all -> if (all == 2) "Both $part" else "All $all $part"
        else -> "$most of $all $part"
    }
}

/** A dot per mark, stacked over the part of the day it was made in; [counts] of [MARK_PARTS]. The server sends the last 20 [times]. */
@Composable
private fun MarkTimes(times: List<Long>, counts: List<Int>, answer: String) {
    val spread = if (counts.count { it > 0 } == 1) "" else MARK_PARTS.indices.filter { counts[it] > 0 }.joinToString(prefix = ": ") { "${MARK_PARTS[it].lowercase()} ${counts[it]}" }
    val across = (counts.max() + 5) / 6 // dots side by side, so that no stack is higher than six
    val rows = (counts.max() + across - 1) / across
    Plot(
        "$answer$spread. The latest at ${clock(times.max() / 1000.0)}.",
        listOf(Panel((rows * 11).dp, Scale(under = false)) {
            val step = 11.dp.toPx()
            drawLine(colors.outlineVariant, Offset(area.left, area.bottom), Offset(area.right, area.bottom), 1.dp.toPx())
            counts.forEachIndexed { part, count ->
                val mid = x(slot(part, MARK_PARTS.size))
                repeat(count) { i ->
                    val row = i / across
                    val inRow = minOf(across, count - row * across)
                    drawCircle(colors.tertiary, 4.dp.toPx(), Offset(mid + (i % across - (inRow - 1) / 2f) * step, area.bottom - (row + 0.5f) * step))
                }
                if (count > 0) label("$count", mid, area.bottom - (count + across - 1) / across * step)
            }
        }),
        MARK_PARTS.mapIndexed { i, name -> Tick(slot(i, MARK_PARTS.size), name) },
        read = { at, _ ->
            val i = (at * MARK_PARTS.size).toInt().coerceIn(0, MARK_PARTS.lastIndex)
            Reading(slot(i, MARK_PARTS.size), "${MARK_PARTS[i]}, ${clockHour(i * 6)}–${clockHour(i * 6 + 6)}: ${counts[i]} ${if (counts[i] == 1) "time" else "times"}")
        },
    )
}
