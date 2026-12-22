package com.nsheremet.circa.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.fill
import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.core.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.core.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.core.cartesian.data.ColumnCartesianLayerModel
import com.patrykandpatrick.vico.core.cartesian.data.columnSeries
import com.patrykandpatrick.vico.core.common.data.ExtraStore
import com.patrykandpatrick.vico.core.cartesian.data.lineSeries
import com.patrykandpatrick.vico.core.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.core.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.core.common.shape.CorneredShape
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull


private val LEVELS = listOf(
    "limited" to "Your body has had little room to recover lately.",
    "adequate" to "Recovery and daytime load are roughly in balance.",
    "solid" to "You are recovering well from your daily load.",
    "strong" to "Recovery is keeping comfortably ahead of your daily load.",
    "exceptional" to "Recovery is consistently well ahead of your daily load.",
)

@Composable
fun StressScreen(backend: Boolean?, date: LocalDate, onDate: (LocalDate) -> Unit, header: @Composable () -> Unit) {
    if (backend != true) return NoBackendTab("Body", backend)
    val ctx = LocalContext.current
    var detail by remember { mutableStateOf(false) }
    if (detail) return ResilienceDetail { detail = false }
    var data by remember { mutableStateOf<JsonObject?>(null) }
    var today by remember { mutableStateOf<JsonObject?>(null) } // resilience is 14-day: never follows the picker
    var samples by remember { mutableStateOf<List<Pair<Int, Double>>>(emptyList()) }
    var starts by remember { mutableStateOf<List<Double>>(emptyList()) }
    var loads by remember { mutableStateOf<Trend?>(null) } // stress load in minutes
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val scores = dayScores("readiness", refreshing)
    suspend fun load() {
        Api.today(ctx, date).obj()?.let { data = it }
        val midnight = date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        // 30-min slot since midnight (0..47) and the stress value.
        Api.stress(ctx, date).obj()?.let { s ->
            samples = (s["points"] as? JsonArray)?.mapNotNull { o ->
                o.obj()?.let { p -> p["t"].num()?.let { t -> p["v"].num()?.let { ((t - midnight) / 1800).roundToInt() to it } } }
            }.orEmpty()
        }
        // Breathing session starts in the same 30-min slot x.
        Api.hr(ctx, date).obj()?.let { h ->
            starts = (h["breaths"] as? JsonArray)?.mapNotNull { it.obj()?.get("start").num()?.let { t -> (t - midnight) / 1800 } }.orEmpty()
        }
    }
    LaunchedEffect(date) { data = null; samples = emptyList(); starts = emptyList(); load() }
    suspend fun loadLong() {
        Api.today(ctx).obj()?.let { today = it }
        trend(Api.trends(ctx, "stress_load", 105))?.let { t -> loads = Trend(t.first, t.value.map { it.first to it.second * 60 }, emptyList()) }
    }
    LaunchedEffect(Unit) { loadLong() }

    val c = AppTheme.colors
    LargeTitleScaffold("Body", subtitle = bodySubtitle(ctx, date), refreshing = refreshing, onRefresh = {
        scope.launch { refreshing = true; try { load(); loadLong() } finally { refreshing = false } }
    }) {
        item { Box(Modifier.padding(bottom = AppSpace.m)) { header() } }
        item { DayPicker(date, scores, "readiness", onChange = onDate) }
        val d = data ?: return@LargeTitleScaffold loading()
        val st = d["stress"].obj()
        val zones = c.zones().map { (name, col) -> Triple(name, (st?.get(name.lowercase()).num() ?: 0.0).roundToInt() * 30, col) }
        item { DayZones(date, zones, samples, starts) }
        val stressed = st?.get("stressed_hours").num()?.let { it * 60 }?.takeIf { it > 0 }
        val restorative = d["inputs"].obj()?.get("restorative_min").num()?.takeIf { it > 0 }
        val mindful = d["breathe"].obj()?.takeIf { (it["today_min"].num() ?: 0.0) > 0 }
        if (stressed != null || restorative != null || mindful != null) item {
            Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                SectionTitle("Load and recovery")
                Group {
                    if (stressed != null) {
                        val isToday = date == LocalDate.now()
                        // Today's load is still being counted, so it gets the range without a word.
                        BandRow(
                            "Daytime stress load", stressed.takeIf { !isToday }, duration(stressed.roundToInt()), "", usualOn(loads, date, today = false).second,
                            estimate = true, format = { duration(it.roundToInt()) },
                        )
                    }
                    if (restorative != null) GroupRow("Calm and still", "Calm heart rate, little movement", trailing = { Text(circa(duration(restorative.roundToInt())), style = AppType.headline) })
                    if (mindful != null) GroupRow("Mindful minutes", "${mindful["week_min"].num()?.roundToInt() ?: 0} min this week", value = duration(mindful["today_min"].num()!!.roundToInt()))
                }
            }
        }
        today?.let { t -> item { Resilience(t) { detail = true } } }
    }
}

private fun AppColors.zones() = listOf("Restored" to zoneRestored, "Relaxed" to zoneRelaxed, "Engaged" to zoneEngaged, "Stressed" to zoneStressed)

/** The day in one word, then its [zones] (name, minutes, tone) as a bar, in figures and through the day. */
@Composable
internal fun DayZones(date: LocalDate, zones: List<Triple<String, Int, Color>>, samples: List<Pair<Int, Double>>, starts: List<Double>) {
    val c = AppTheme.colors
    val read = zones.sumOf { it.second }
    if (read == 0) return InsetCard {
        EmptyState(Icons.Rounded.Spa, if (date == LocalDate.now()) "No stress data yet today" else "No stress data for this day", "Stress is read every 30 minutes while you wear the ring.")
    }
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.xl)) {
        val most = zones.maxBy { it.second }
        BodyHero("Stress · ${dayLabel(date)}", "${duration(most.second)} of the ${duration(read)} read while awake", "Mostly ${most.first.lowercase()}")
        Section("The day in zones") {
            Row(Modifier.fillMaxWidth().padding(AppSpace.l), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                zones.filter { it.second > 0 }.forEach { (_, min, col) -> Box(Modifier.weight(min.toFloat()).height(16.dp).clip(CircleShape).background(col)) }
            }
            zones.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.m), horizontalArrangement = Arrangement.spacedBy(AppSpace.m)) {
                    pair.forEach { (name, min, col) ->
                        Row(Modifier.weight(1f).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                            Box(Modifier.padding(top = 5.dp).size(10.dp).background(col, CircleShape))
                            Column {
                                Text(name, style = AppType.subhead, color = c.secondaryLabel)
                                Text(if (min == 0) AnnotatedString(duration(0)) else circa(duration(min)), style = AppType.headline)
                            }
                        }
                    }
                }
            }
            if (samples.isNotEmpty()) ThroughTheDay(samples, starts)
        }
    }
}

/** `/today.resilience` (14-day, never follows the picker); a tap opens the detail; the Breathe button above it when Breathe can open. */
@Composable
internal fun Resilience(t: JsonObject, onDetail: () -> Unit) {
    val c = AppTheme.colors
    val openBreathe = LocalOpenBreathe.current
    val level = (t["resilience"] as? JsonPrimitive)?.contentOrNull
    val idx = LEVELS.indexOfFirst { it.first == level }
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.xl)) {
        openBreathe?.let { open -> TintButton("Breathe") { open() } }
        Section("Last 14 days") {
            Row(Modifier.clickable(onClick = onDetail), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                    Text("Resilience", style = AppType.body)
                    if (idx < 0) {
                        Text(
                            "Learning · ${(t["baseline_days"] as? JsonPrimitive)?.contentOrNull ?: "?"} days",
                            style = AppType.headline,
                        )
                        Text("Resilience appears once 5 of the last 14 days have data.", style = AppType.subhead, color = c.secondaryLabel)
                    } else {
                        Text(circa(LEVELS[idx].first.replaceFirstChar { it.uppercase() }, AppType.largeTitle), style = AppType.largeTitle)
                        Capsules(idx)
                        Text(LEVELS[idx].second, style = AppType.subhead, color = c.secondaryLabel)
                    }
                }
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight, null,
                    tint = c.secondaryLabel, modifier = Modifier.padding(end = AppSpace.m),
                )
            }
        }
    }
}

private fun zoneOf(v: Double) = if (v <= 25) 0 else if (v <= 50) 1 else if (v <= 75) 2 else 3

/** 30-min stress columns across the day, each in its zone colour ([accent]: all in one). */
@Composable
internal fun ThroughTheDay(samples: List<Pair<Int, Double>>, starts: List<Double>, accent: Color? = null, height: Dp = 160.dp) {
    val c = AppTheme.colors
    val zones = c.zones()
    val byX = samples.associate { it.first.toDouble() to it.second }
    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(samples) {
        producer.runTransaction {
            columnSeries { series(samples.map { it.first }, samples.map { it.second }) }
        }
    }
    val cols = zones.map { (_, col) -> rememberLineComponent(fill = fill(accent ?: col), thickness = 4.dp, shape = CorneredShape.rounded(topLeftPercent = 30, topRightPercent = 30)) }
    val layer = rememberColumnCartesianLayer(
        object : ColumnCartesianLayer.ColumnProvider {
            override fun getColumn(entry: ColumnCartesianLayerModel.Entry, seriesIndex: Int, extraStore: ExtraStore) = cols[zoneOf(entry.y)]
            override fun getWidestSeriesColumn(seriesIndex: Int, extraStore: ExtraStore) = cols[0]
        },
        columnCollectionSpacing = 1.dp,
        rangeProvider = CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = 47.0, minY = 0.0, maxY = 100.0),
    )
    val most = samples.maxBy { it.second }
    val spoken = "Stress through the day, highest ${most.second.roundToInt()} of 100 at ${clock(LocalTime.of(most.first / 2, most.first % 2 * 30))}, ${zones[zoneOf(most.second)].first.lowercase()}"
    Box(Modifier.semantics { contentDescription = spoken }) {
        ScrubChartHost(
            rememberCartesianChart(
                layer,
                startAxis = startAxis(25.0),
                bottomAxis = bottomAxis(CartesianValueFormatter { _, x, _ -> clock(LocalTime.of(x.toInt() / 2, x.toInt() % 2 * 30)).replace(":00 ", " ") }, 12),
                marker = rememberScrubMarker(c.tint) { x ->
                    byX[x]?.let { "${zones[zoneOf(it)].first} ${it.roundToInt()} · ${clock(LocalTime.of(x.toInt() / 2, x.toInt() % 2 * 30))}" } ?: "—"
                },
                decorations = listOfNotNull(starts.takeIf { it.isNotEmpty() }?.let { s -> DoseWindows(s.map { it to it }, c.breathe.toArgb()) }),
            ),
            producer, height,
        )
    }
}

/** Five capsules; the first idx+1 fill one after another (600 ms total), at once under reduce-motion. */
@Composable
private fun Capsules(idx: Int) {
    val c = AppTheme.colors
    val reduce = LocalReduceMotion.current
    val fill = remember { Animatable(if (reduce) idx + 1f else 0f) }
    LaunchedEffect(idx) { if (reduce) fill.snapTo(idx + 1f) else fill.animateTo(idx + 1f, tween(600, easing = EaseOut)) }
    Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
        repeat(5) { i ->
            Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(c.readiness.copy(alpha = 0.2f))) {
                Box(Modifier.fillMaxWidth((fill.value - i).coerceIn(0f, 1f)).height(6.dp).background(c.readiness))
            }
        }
    }
}

private fun points(json: JsonElement?): List<Pair<LocalDate, Double?>> =
    (json.obj()?.get("points") as? JsonArray)?.mapNotNull { it.obj() }
        ?.map { LocalDate.parse((it["date"] as JsonPrimitive).content) to it["value"].num() }.orEmpty()

@Composable
private fun ResilienceDetail(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    var load by remember { mutableStateOf<List<Pair<LocalDate, Double?>>?>(null) }
    var ready by remember { mutableStateOf<List<Pair<LocalDate, Double?>>>(emptyList()) }
    LaunchedEffect(Unit) {
        ready = points(Api.trends(ctx, "readiness", 14))
        load = points(Api.trends(ctx, "stress_load", 14))
    }
    val c = AppTheme.colors
    LargeTitleScaffold(
        "Resilience",
        back = onBack,
    ) {
        val l = load ?: return@LargeTitleScaffold loading()
        val lv = l.mapNotNull { it.second }
        val rv = ready.mapNotNull { it.second }
        if (lv.size < 5 || rv.size < 5) {
            item {
                InsetCard {
                    Column(Modifier.padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                        Text("Learning · ${minOf(lv.size, rv.size)}/5 days", style = AppType.headline)
                        Text("Resilience needs 5 days of stress load and readiness in the last 14.", style = AppType.subhead, color = c.secondaryLabel)
                    }
                }
            }
            return@LargeTitleScaffold
        }
        val la = lv.average()
        val ra = rv.average()
        item {
            Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                Section("Contributors") {
                    Bar("Daytime stress (14-day avg)", String.format(Locale.US, "%.1f h", la), la / 8, c.zoneStressed)
                    Hairline(Modifier.padding(start = AppSpace.l))
                    Bar("Readiness (14-day avg)", ra.roundToInt().toString(), ra / 100, c.readiness)
                }
                Text(
                    "Resilience compares how much of your day is spent in the stressed zone with how well you recover. Lower stress and higher readiness raise it.",
                    style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(horizontal = AppSpace.xs),
                )
            }
        }
        item { MiniChart("Daytime stress load · hours", l, c.zoneStressed, true) }
        item { MiniChart("Readiness", ready, c.readiness, false) }
    }
}

@Composable
private fun Bar(name: String, value: String, frac: Double, color: Color) {
    val c = AppTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = AppSpace.l, vertical = AppSpace.m)) {
        Row {
            Text(name, style = AppType.body, modifier = Modifier.weight(1f))
            Text(value, style = AppType.body, color = c.secondaryLabel)
        }
        Box(Modifier.padding(top = AppSpace.s).fillMaxWidth().height(4.dp).clip(CircleShape).background(color.copy(alpha = 0.2f))) {
            Box(Modifier.fillMaxWidth(frac.coerceIn(0.0, 1.0).toFloat()).height(4.dp).clip(CircleShape).background(color))
        }
    }
}

/** [title] null: the chart alone (inside a report card). [unit] follows a column's value in the marker; [goal] draws a dashed line. [name] is what TalkBack calls it. */
@Composable
internal fun MiniChart(
    title: String?, pts: List<Pair<LocalDate, Double?>>, color: Color, column: Boolean,
    height: Dp = 140.dp, unit: String = " h", goal: Double? = null, name: String = title.orEmpty().substringBefore(" ·"),
) {
    val c = AppTheme.colors
    val first = pts.firstOrNull()?.first ?: return
    val xy = pts.mapNotNull { (d, v) -> v?.let { (d.toEpochDay() - first.toEpochDay()).toDouble() to it } }
    if (xy.isEmpty()) return
    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(pts) {
        producer.runTransaction {
            if (column) columnSeries { series(xy.map { it.first }, xy.map { it.second }) }
            else lineSeries { series(xy.map { it.first }, xy.map { it.second }) }
        }
    }
    val top = if (column) maxOf(2.0, ceil(xy.maxOf { it.second }), ceil(goal ?: 0.0)) else 100.0
    val range = CartesianLayerRangeProvider.fixed(minX = -0.5, maxX = pts.size - 0.5, minY = 0.0, maxY = top)
    val layer = if (column) {
        rememberColumnCartesianLayer(
            ColumnCartesianLayer.ColumnProvider.series(
                rememberLineComponent(fill = fill(color), thickness = 12.dp, shape = CorneredShape.rounded(topLeftPercent = 30, topRightPercent = 30)),
            ),
            rangeProvider = range,
        )
    } else {
        rememberLineCartesianLayer(
            LineCartesianLayer.LineProvider.series(
                chartLine(color),
            ),
            rangeProvider = range,
        )
    }
    val fmt = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())
    val byX = xy.toMap()
    // Rounded as shown, so that the word never disagrees with the figures.
    fun shown(v: Double) = if (column) (v * 10).roundToInt() / 10.0 else v.roundToInt().toDouble()
    val figure = { v: Double -> if (column) "%.1f$unit".format(v) else whole(v) }
    val days = xy.map { shown(it.second) }
    val spoken = usualSpoken("$name, last ${pts.size} days", "latest ${figure(days.last())}", days.last(), usualRange(days), figure)
    val chart = @Composable {
        Box(Modifier.semantics { contentDescription = spoken }) { ScrubChartHost(
            rememberCartesianChart(
                layer,
                startAxis = startAxis(top / 2),
                bottomAxis = bottomAxis(CartesianValueFormatter { _, x, _ -> first.plusDays(x.toLong()).format(fmt) }, 4),
                marker = rememberScrubMarker(color) { x ->
                    "${byX[x]?.let { if (column) "%.1f$unit".format(it) else it.roundToInt().toString() } ?: "—"} · ${first.plusDays(x.toLong()).format(fmt)}"
                },
                decorations = listOfNotNull(goal?.let { dashedLine(it, c.secondaryLabel) }),
            ),
            producer, height,
        ) }
    }
    if (title == null) return chart()
    Section(title) { chart() }
}
