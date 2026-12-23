package com.nsheremet.circa.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import androidx.compose.ui.semantics.clearAndSetSemantics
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
    "Log things like alcohol, a late meal or a workout in Fill in on Today. After 3 days with one and 3 without it, you see how your nights differ. Your own marks are compared the same way.",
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
    if (kind == "sick") return "Around days you logged feeling unwell, your strain index averaged ${metricValue(m, w)} vs ${metricValue(m, wo)} on other nights."
    val on = "On nights ${AFTER[kind]}"
    return if (m == "bed_start") "$on you tended to fall asleep at ${bedClock(w)} vs ${bedClock(wo)}."
    else if (m == "wind_down") "$on your body started to settle at ${bedClock(w)} vs ${bedClock(wo)}."
    else if (m == "felt") "The morning ${AFTER[kind]} you felt ${metricValue(m, w)} vs ${metricValue(m, wo)} out of 100."
    else "$on your ${METRIC[m]?.second ?: m} averaged ${metricValue(m, w)} vs ${metricValue(m, wo)}."
}

/** One effect in words: "Deep sleep c. 20 min less", "Bedtime c. 25 min later", "HRV c. 6 % lower". */
internal fun effectWords(metric: String, d: Double, pct: Double?): String {
    val by = metricDelta(metric, d, pct)
    if (by[0] != '+' && by[0] != '−') return "${effectName(metric)} about the same"
    val (up, down) = when (metric) {
        "bed_start", "wind_down" -> "later" to "earlier"
        "deep_min", "rem_min", "total_min", "awake_min" -> "more" to "less"
        else -> "higher" to "lower"
    }
    return "${effectName(metric)} c. ${by.drop(1)} ${if (d > 0) up else down}"
}

private fun effectName(metric: String) = if (metric == "felt") "Felt" else (METRIC[metric]?.second ?: metric).replaceFirstChar { it.uppercase() }

/** Where the dot stands on the line, 0 to 1 with no difference at 0.5; [z] counts the usual spread of the days without, two of them reach the end. */
internal fun effectSpot(z: Double): Float = (0.5 + z.coerceIn(-2.0, 2.0) / 4).toFloat()

/** How large the difference is beside the usual spread; null when the server calls it no clear effect. It is a size, not a certainty. */
internal fun effectStrength(strong: Boolean, z: Double): String? = if (!strong) null else if (kotlin.math.abs(z) >= 1) "Strong" else "Moderate"

private val EFFECT_LINE = 112.dp
private val FACTOR_INDENT = 56.dp // the notch, the icon and the gaps after them

/** The average difference as a dot on a hairline that is crossed at zero. The server sends no range, so none is drawn. */
@Composable
private fun EffectLine(z: Double, faint: Boolean, describe: String) {
    val s = MaterialTheme.colorScheme
    Canvas(Modifier.size(EFFECT_LINE, 20.dp).semantics { contentDescription = describe }) {
        val r = 3.dp.toPx()
        val y = size.height / 2
        drawLine(s.outlineVariant, Offset(r, y), Offset(size.width - r, y), 2.dp.toPx(), StrokeCap.Round)
        drawLine(s.outline, Offset(size.width / 2, 2.dp.toPx()), Offset(size.width / 2, size.height - 2.dp.toPx()), 1.dp.toPx())
        drawCircle(s.primary.copy(alpha = if (faint) 0.5f else 1f), r, Offset(r + (size.width - 2 * r) * effectSpot(z), y))
    }
}

/** A row led by something the user said: the notch, its plain icon, [title] over [detail], then [end]. */
@Composable
private fun SaidRow(icon: ImageVector, title: String, detail: String?, end: @Composable () -> Unit) {
    val c = AppTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.m)) {
        Box(Modifier.width(8.dp), contentAlignment = Alignment.Center) { Notch() }
        Icon(icon, null, Modifier.size(24.dp), tint = c.label)
        Column(Modifier.weight(1f)) {
            Text(title, style = AppType.body)
            if (detail != null) Text(detail, style = AppType.subhead, color = c.secondaryLabel)
        }
        end()
    }
}

@Composable
internal fun WhatAffectsYou(kinds: List<Pair<String, JsonObject>>, onTest: (() -> Unit)?) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        SectionTitle("What affects you", "last 90 days")
        if (kinds.any { (_, k) -> (k["all"] as? JsonArray)?.isNotEmpty() == true }) Box(Modifier.padding(start = AppSpace.l + FACTOR_INDENT).width(EFFECT_LINE).clearAndSetSemantics {}) {
            Text("less", Modifier.align(Alignment.CenterStart), style = AppType.tab, color = c.secondaryLabel)
            Text("0", Modifier.align(Alignment.Center), style = AppType.tab, color = c.secondaryLabel)
            Text("more", Modifier.align(Alignment.CenterEnd), style = AppType.tab, color = c.secondaryLabel)
        }
        Group { kinds.forEach { (kind, k) -> key(kind) { FactorRow(kind, k) } } }
        if (onTest != null) InsetCard {
            Column(Modifier.padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.m)) {
                Text("Try one habit for 14 days and see what changes.", style = AppType.subhead, color = c.secondaryLabel)
                TintButton("Test it yourself") { haptic.tick(); onTest() }
            }
        }
    }
}

/** One factor: its clearest effect in words, on the line and with its day counts; below the minimum only the count. */
@Composable
private fun FactorRow(kind: String, k: JsonObject) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val ok = k["status"].str() == "ok"
    var open by remember { mutableStateOf(false) }
    val nWith = k["n_with"].num()?.roundToInt() ?: 0
    val nWithout = k["n_without"].num()?.roundToInt() ?: 0
    val all = (k["all"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
    val top = (k["top"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
    val e = if (ok) top.firstOrNull() ?: all.maxByOrNull { kotlin.math.abs(it["z"].num() ?: 0.0) } else null
    fun words(x: JsonObject) = effectWords(x["metric"].str().orEmpty(), x["delta"].num() ?: 0.0, x["pct"].num())
    val z = e?.get("z").num()
    val strength = effectStrength(top.isNotEmpty(), z ?: 0.0)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).clickable(enabled = ok, role = Role.Button) { haptic.tick(); open = !open }.padding(AppSpace.l),
        verticalArrangement = Arrangement.spacedBy(AppSpace.xs),
    ) {
        SaidRow(
            KIND_ICON[kind] ?: Icons.Rounded.HorizontalRule, if (kind == "sick") "Feeling unwell" else KIND_LABEL[kind] ?: kind,
            when {
                !ok -> if (nWith < 3) "$nWith of 3 days" else "$nWithout of 3 days without it"
                top.isNotEmpty() -> words(top[0])
                e != null -> "${effectName(e["metric"].str().orEmpty())} · no clear effect so far"
                else -> "No clear effect so far"
            },
        ) {
            if (strength != null) Text(strength, style = AppType.subhead.copy(fontWeight = FontWeight.SemiBold))
            if (ok) ExpandChevron(open)
        }
        Column(Modifier.padding(start = FACTOR_INDENT), verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
            if (ok) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.m)) {
                if (e != null && z != null) EffectLine(z, top.isEmpty(), "${words(e)}, ${strength?.lowercase() ?: "no clear effect"}")
                Text("$nWith with · $nWithout without", style = AppType.footnote, color = c.secondaryLabel)
            }
            top.drop(1).forEach { Text("Also: ${words(it)}", style = AppType.subhead, color = c.secondaryLabel) }
            // Breathe only: the ring's stress in the hour after vs before a session.
            k["stress"].obj()?.let { s -> s["delta"].num()?.roundToInt()?.let { r ->
                Text("Stress ${if (r < 0) "−" else "+"}${kotlin.math.abs(r)} in the hour after · ${s["n"].num()?.roundToInt() ?: 0} sessions", style = AppType.subhead)
            } }
            // Sick only: days the strain index was already raised before the logged day (median over episodes).
            k["lead"].obj()?.get("days").num()?.roundToInt()?.takeIf { it > 0 }?.coerceAtMost(7)?.let { n ->
                LeadStrip(n)
                Text("Your body signals rose about $n ${if (n == 1) "day" else "days"} before you felt sick.", style = AppType.subhead)
            }
            // Kinds with 3 finished episodes of their own: the median raised nights after one.
            k["cost"].obj()?.takeIf { it["status"].str() == "ok" }?.let { p -> p["nights"].num()?.let { v ->
                Text(
                    (if (v == 0.0) "Usually no extra nights" else "Usually costs you ${nightsText(v)}") + " · ${p["n"].num()?.roundToInt() ?: 0} times",
                    style = AppType.subhead, color = c.secondaryLabel,
                )
            } }
            AnimatedVisibility(open) {
                Column(Modifier.padding(top = AppSpace.xs), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                    all.mapNotNull { sentence(kind, it) }.forEach { Text(it, style = AppType.subhead) }
                    Text("Averages from your own nights. Other things may play a part.", style = AppType.footnote, color = c.secondaryLabel)
                }
            }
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Test it yourself", style = AppType.title) },
        confirmButton = {
            TextButton({ haptic.tick(); kind?.let { onStart(it, metric) } }, enabled = kind != null) { Text("Start") }
        },
        dismissButton = { TextButton({ haptic.tick(); onDismiss() }) { Text("Cancel") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                Text("Habit", style = AppType.footnote, color = c.secondaryLabel)
                chips(TEST_ON.toList(), kind) { kind = it }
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

/** `/experiments.active`: running = today's instruction over the plan strip; done = the delta, one sentence, "Run again" / "Done". */
@Composable
internal fun ExperimentCard(x: JsonObject, onAgain: () -> Unit, onDone: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val kind = x["kind"].str().orEmpty()
    val metric = x["metric"].str().orEmpty()
    val plan = x["plan"].str().orEmpty()
    val on = TEST_ON[kind] ?: kind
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
    InsetCard(color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.fillMaxWidth().padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.m)) {
                Icon(KIND_ICON[kind] ?: Icons.Rounded.Science, null, Modifier.size(24.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (done) "Experiment · finished" else "Experiment · running", style = AppType.footnote)
                    Text(if (done) "$on · $name" else "Today: $instruction", style = AppType.headline)
                }
                // Ends the test the same way "Done" does, so a mis-started one does not block the next for 14 days.
                if (!done) TextButton({ haptic.tick(); onDone() }) { Text("Stop") }
            }
            if (today != null) Text("Day ${today + 1} of ${plan.length} · watching $name", style = AppType.subhead)
            else {
                val e = (x["result"].obj()?.get("all") as? JsonArray)?.firstOrNull().obj()
                val d = e?.get("delta").num()
                val strong = e?.get("strong").str() == "true"
                if (e != null && d != null) {
                    (if (strong) AppType.display else AppType.title).let { Text(circa(metricDelta(metric, d, e["pct"].num()), it), style = it) }
                    sentence(kind, e)?.let { Text(it, style = AppType.subhead) }
                }
                // Under three counted days a side the server sends no comparison.
                if (!strong) Text(if (d == null) "Too few days counted to compare." else "No clear difference in this test.", style = AppType.subhead)
            }
            PlanStrip(
                plan, kept, crossed, today,
                (if (today != null) "Day ${today + 1} of ${plan.length}, today: $instruction" else "${plan.length}-day plan") +
                    if (kept.size + crossed.size > 0) ". $counted, ${crossed.size} skipped." else ".",
            )
            val ends = start?.takeIf { !done }?.plusDays(plan.length - 1L)?.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
            val foot = listOfNotNull(if (kept.size + crossed.size > 0) counted else null, ends?.let { "ends $it" }).joinToString(" · ")
            if (foot.isNotEmpty()) Text(foot.replaceFirstChar { it.uppercase() }, style = AppType.footnote)
            if (done) Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.s), verticalAlignment = Alignment.CenterVertically) {
                TintButton("Run again", Modifier.weight(1f), main = true) { haptic.tick(); onAgain() }
                TextButton({ haptic.tick(); onDone() }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Done") }
            }
        }
    }
}

/** The week before a "sick" day, a stroke a day: calm on the line, the last [days] thick and walking up to the notch of the day itself. */
@Composable
private fun LeadStrip(days: Int) {
    val s = MaterialTheme.colorScheme
    val reduce = LocalReduceMotion.current
    val rise = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(rise) { rise.animateTo(1f, tween(600)) }
    Row(Modifier.fillMaxWidth().height(36.dp).semantics { contentDescription = "Seven days before feeling sick: signals raised on the last $days." }) {
        Canvas(Modifier.weight(1f).fillMaxHeight()) {
            val slot = size.width / 7
            val half = slot * 0.3f
            val pad = 3.dp.toPx()
            for (i in 0..6) {
                val step = (i - 6 + days).coerceAtLeast(0) // 0 = calm, days + 1 = the sick day
                val y = size.height - pad - (size.height - 2 * pad) * rise.value * step / (days + 1)
                val x = slot * (i + 0.5f)
                drawLine(if (step > 0) s.primary else s.outline, Offset(x - half, y), Offset(x + half, y), (if (step > 0) 6.dp else 2.dp).toPx(), StrokeCap.Round)
            }
        }
        Notch(Modifier.size(2.dp, 36.dp))
    }
}

/** One stroke per plan day, on the upper lane to do it and on the lower to skip it: counted days thick, days to come thin, a day that did not count a gap, today the dot. */
@Composable
private fun PlanStrip(plan: String, kept: Set<Int>, crossed: Set<Int>, today: Int?, describe: String) {
    val s = MaterialTheme.colorScheme
    Row(Modifier.height(IntrinsicSize.Min).clearAndSetSemantics { contentDescription = describe }, horizontalArrangement = Arrangement.spacedBy(AppSpace.m)) {
        Column { listOf("Do it", "Skip it").forEach { Text(it, style = AppType.footnote) } }
        Canvas(Modifier.weight(1f).fillMaxHeight()) {
            val slot = size.width / plan.length.coerceAtLeast(1)
            plan.forEachIndexed { i, p ->
                if (i in crossed) return@forEachIndexed
                val o = Offset(slot * (i + 0.5f), size.height * if (p == '1') 0.25f else 0.75f)
                if (i == today) return@forEachIndexed drawCircle(s.primary, 6.dp.toPx(), o)
                val half = Offset(slot * 0.28f, 0f)
                val known = i in kept
                drawLine(if (known) s.primary else s.outline, o - half, o + half, (if (known) 6.dp else 2.dp).toPx(), StrokeCap.Round)
            }
        }
    }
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

/** What comes before one thing the user named (`/marks.things[]`): its name, the clock line of its marks and the sentences. Read-only; marking is on Today. */
@Composable
internal fun MarkInsight(t: JsonObject) {
    val c = AppTheme.colors
    val times = (t["marks"] as? JsonArray)?.mapNotNull { it.num()?.toLong()?.times(1000) }.orEmpty()
    InsetCard {
        Column(Modifier.fillMaxWidth().padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            val n = t["n"].num()?.roundToInt() ?: times.size
            SaidRow(Icons.Rounded.Flag, t["name"].str().orEmpty(), null) { Text("$n ${if (n == 1) "time" else "times"}", style = AppType.headline) }
            if (times.isNotEmpty()) ClockLine(times)
            if (t["status"].str() != "ok") Text(
                "Mark it on 3 days to see what comes before. ${t["n_with"].num()?.roundToInt() ?: 0} so far.", style = AppType.subhead, color = c.secondaryLabel,
            ) else {
                val top = (t["top"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
                if (top.isEmpty()) Text("Nothing stands out before your marks so far.", style = AppType.subhead, color = c.secondaryLabel)
                top.mapNotNull(::markSentence).forEach { Text(it, style = AppType.subhead) }
                t["pattern"].obj()?.let { p ->
                    val hits = p["hits"].num()?.roundToInt() ?: return@let
                    val others = (p["alike"].num()?.roundToInt() ?: return@let) - hits // `alike` counts the hits too
                    Text(
                        "${if (p["metric"].str() in setOf("steps", "stress_load")) "Days" else "Nights"} like that came before $hits of your ${p["marked"].num()?.roundToInt() ?: return@let} marks. " +
                            if (others == 1) "1 other passed without one." else "${if (others == 0) "No" else others} others passed without one.",
                        style = AppType.subhead,
                    )
                }
                Text("From your own days. Other things may play a part.", style = AppType.footnote, color = c.secondaryLabel)
            }
        }
    }
}

/** The clock line: 24 hours left to right, a notch across it per mark at its time of day; marks close in time are counted upwards. */
@Composable
private fun ClockLine(times: List<Long>) {
    val c = AppTheme.colors
    // 32 slots of 45 minutes: marks in one slot stack, five at most.
    val stacks = times.groupingBy { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalTime().toSecondOfDay() / 2700 }.eachCount()
    val describe = "A 24-hour line with one notch per mark: ${times.size} ${if (times.size == 1) "mark" else "marks"}, the latest at ${clock(times.max() / 1000.0)}."
    val tall = 12.dp
    val step = 9.dp // a 6 dp stroke and its gap
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(tall + step * (stacks.values.max().coerceAtMost(5) - 1)).semantics { contentDescription = describe }) {
            Box(Modifier.align(Alignment.BottomStart).padding(bottom = tall / 2 - 1.dp).fillMaxWidth().height(2.dp).background(c.separator, CircleShape))
            stacks.forEach { (slot, n) ->
                repeat(n.coerceAtMost(5)) { i ->
                    Notch(Modifier.align(Alignment.BottomStart).offset(maxWidth * ((slot + 0.5f) / 32) - 1.dp, if (i == 0) 0.dp else -(tall + 3.dp + step * (i - 1))).size(2.dp, if (i == 0) tall else 6.dp))
                }
            }
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.SpaceBetween) {
            (if (android.text.format.DateFormat.is24HourFormat(LocalContext.current)) listOf("00", "06", "12", "18", "24") else listOf("12 AM", "6 AM", "12 PM", "6 PM", "12 AM"))
                .forEach { Text(it, style = AppType.tab, color = c.secondaryLabel) }
        }
    }
}
