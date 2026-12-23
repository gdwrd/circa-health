package com.nsheremet.circa.ui

import android.content.Context
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Sick
import androidx.compose.material.icons.rounded.TheaterComedy
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.nsheremet.circa.Prefs.hiddenTiles
import android.media.MediaMetadata
import android.widget.Toast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.ElectricBolt
import androidx.compose.material.icons.rounded.Hotel
import androidx.compose.material.icons.rounded.SmokingRooms
import com.nsheremet.circa.Prefs.ringAddress
import com.nsheremet.circa.Prefs.vmUrl
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.HorizontalRule
import androidx.compose.material.icons.rounded.Medication
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WineBar
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LinearScale
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.TrackChanges
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.produceState
import com.nsheremet.circa.Metric
import com.nsheremet.circa.pushSample
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.style.TextOverflow
import com.nsheremet.circa.Hold
import com.nsheremet.circa.PlaybackListener
import com.nsheremet.circa.Prefs.holdDismissed
import com.nsheremet.circa.Prefs.holdPlace
import com.nsheremet.circa.Prefs.notificationAccess
import com.nsheremet.circa.bookmark
import com.nsheremet.circa.Prefs.markNames
import com.nsheremet.circa.widget.MarkWidget
import androidx.compose.ui.draw.drawBehind
import java.time.Instant
import kotlin.math.ceil
import kotlin.math.floor
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import java.time.ZoneId
import com.nsheremet.circa.plays
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import com.nsheremet.circa.Prefs.todayJson
import com.nsheremet.circa.Prefs.todayJsonMs
import com.nsheremet.circa.widget.RingWidget
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.AnimatedVisibility
import com.nsheremet.circa.Prefs.suggestDismissed
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.nsheremet.circa.Prefs.lastSyncMs
import com.nsheremet.circa.Prefs.rings

private val NAMES = mapOf(
    "total" to "Total sleep", "efficiency" to "Efficiency", "restfulness" to "Restfulness", "rem" to "REM sleep",
    "deep" to "Deep sleep", "timing" to "Timing", "regularity" to "Regularity", "resting_hr" to "Resting heart rate", "hrv_balance" to "HRV balance",
    "sleep" to "Sleep", "sleep_balance" to "Sleep balance", "previous_day_activity" to "Previous day activity",
    "activity_balance" to "Activity balance", "recovery_index" to "Recovery index", "steps" to "Steps",
    "inactive_hours" to "Inactive hours", "calories" to "Calories", "goal_days" to "Goal days",
)

// Plain-language explanations shown when a score or contributor is tapped. Keep in sync with backend/app/scoring.py.
private val SCORE_INFO = mapOf(
    "sleep" to "How well you slept last night, from 0 to 100. It is the average of the contributors below: " +
        "time asleep against your sleep need, how much of the night you were asleep, minutes awake, REM and deep " +
        "sleep, whether the middle of your sleep fell between midnight and 3 AM and how regular your sleep times were.",
    "readiness" to "How recovered you are for today, from 0 to 100. It compares last night's resting heart rate " +
        "and HRV with your own 14-day baseline, and adds last night's sleep, your recent sleep and activity, " +
        "yesterday's steps and how quickly your heart rate settled overnight.",
    "activity" to "How active you have been today, from 0 to 100. It averages your steps against your step goal, " +
        "the awake hours you barely moved, your calories against your 7-day average and how many of the last " +
        "7 days reached your goal.",
)
private const val SCORE_SCALE = "80 or more is good, 60–79 fair, below 60 low. A contributor shows “—” until " +
    "there is enough data; the score uses the ones available. Scores are estimates from your ring, compared " +
    "with your own history, not medical advice. Tap a row for details."

private val CONTRIBUTOR_INFO = mapOf(
    "total" to "Time asleep against your sleep need (Settings). 100 at or above it, 0 at 4 hours.",
    "efficiency" to "Share of the night spent asleep rather than awake. 100 at 95% or more, 0 at 75%.",
    "restfulness" to "Minutes awake during the night. 100 at 10 minutes or less, 0 at an hour.",
    "rem" to "Minutes of REM (dream) sleep. 100 at 90 minutes or more.",
    "deep" to "Minutes of deep sleep. 100 at 90 minutes or more.",
    "timing" to "When the middle of your sleep fell. 100 between midnight and 3 AM, about 33 less per hour outside.",
    "regularity" to "How much the middle of your sleep moved over the last 7 nights. 100 within 30 minutes, 0 at 2 hours; needs 4 nights.",
    "resting_hr" to "Your low overnight heart rate against your 14-day baseline. 100 at or below it, 10 less per bpm above.",
    "hrv_balance" to "Your overnight heart rate variability against your 14-day baseline. 100 at or above it, 0 at 60% of it.",
    "sleep" to "Last night's sleep score.",
    "sleep_balance" to "Your average sleep over the last 14 days against your sleep need.",
    "previous_day_activity" to "Yesterday's steps against your goal. 100 between 80% and 120%, lower when far below or above.",
    "activity_balance" to "Your average daily steps over the last 14 days against your goal.",
    "recovery_index" to "How soon your heart rate settled overnight. 100 if it reached its low in the first half of the night.",
    "steps" to "Today's steps against your step goal (Settings).",
    "inactive_hours" to "Awake hours with fewer than 50 steps. 100 at 5 hours or fewer, 0 at 12.",
    "calories" to "Today's calories against your 7-day average. 100 at or above it.",
    "goal_days" to "Days in the last 7 that reached your step goal. 100 at 5 days or more.",
)

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.num() = (this as? JsonPrimitive)?.doubleOrNull

/** From 18:00 the day is there to be filled in: My day stands right under the scores. */
internal fun myDayFirst(now: LocalTime) = now.hour >= 18

/** "synced 19:32"; the date when it was not today. */
private fun synced(ms: Long): String {
    if (ms == 0L) return "never synced"
    val on = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
    return "synced " + if (on == LocalDate.now()) clock(ms / 1000.0) else on.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
}

/** Opens a tab the way a notification does; MainActivity is singleTop. [date] is the day, or for `body` the segment. */
private fun Context.openLink(open: String, date: String? = null) =
    startActivity(android.content.Intent(this, com.nsheremet.circa.MainActivity::class.java).putExtra("open", open).putExtra("date", date))

/** The day `/today` is about. */
private fun dayOf(d: JsonObject) = runCatching { LocalDate.parse(d["date"].str()) }.getOrNull() ?: LocalDate.now()

/**
 * One load of Today, shown as one change. [asked] is the phone's day it was made on; [d] is `/today`, null when it did not come and none was saved,
 * and so is [journal]. [past] = the last days of what stands on a usual band here, whole numbers as they are shown; [temps] the nights' skin temperature;
 * null where the answer did not come: then no word about the usual stands there.
 */
private data class TodayPage(
    val asked: LocalDate, val d: JsonObject?, val report: ReportCard?, val hold: Hold?, val journal: List<Entry>?, val entries: List<DayEntry>, val body: DayBody?,
    val things: List<String>, val medTime: String, val medStarted: String?, val birthSet: Boolean, val exp: JsonObject?,
    val past: Map<String, List<Double>?>, val temps: List<Double>?, val syncMs: Long,
)

private suspend fun loadToday(ctx: Context, asked: LocalDate): TodayPage = withContext(Dispatchers.Default) {
    val report = async { loadReport(ctx)?.second?.firstOrNull() } // the Reports page's first card, shown cut down on top
    val journal = async { Api.journal(ctx, 2)?.let(::parseJournal) }
    val settings = async { Api.settings(ctx) }
    val exp = async { Api.experiments(ctx).obj()?.get("active").obj() } // for the "Experiment today" row
    val past = listOf("readiness", "sleep", "rhr", "hrv").map { k -> async { k to Api.trends(ctx, k, 91)?.let { j -> trend(j)?.value.orEmpty().map { it.second.roundToInt().toDouble() } } } }
    val d = Api.today(ctx).obj()
    val body = async { d?.let { dayBody(ctx, dayOf(it), it) } }
    val temps = async { if (d?.get("temp").obj() == null) emptyList() else Api.trends(ctx, "temp", 30)?.let { j -> trend(j)?.value.orEmpty().map { it.second } } }
    // Hold my place: last night's sleep onset against the playback log. Read here, on the phone; nothing about it is sent.
    val hold = async {
        if (d == null || !ctx.holdPlace || !ctx.notificationAccess) null else Api.sleep(ctx, d["date"].str().orEmpty()).obj()?.get("session").obj()?.let { s ->
            val start = s["start"].num() ?: return@let null
            val end = s["end"].num() ?: return@let null
            bookmark(ctx.plays(), (start * 1000).toLong(), (end * 1000).toLong())
        }
    }
    val s = settings.await()
    val things = s?.let { (1..3).map { i -> it["mark_$i"].str().orEmpty() } } ?: ctx.markNames
    if (things != ctx.markNames) { ctx.markNames = things; writeScope.launch { MarkWidget().updateAll(ctx) } }
    val j = journal.await()
    TodayPage(
        asked, d, report.await(), hold.await(), j, d?.let { dayEntries(ctx, dayOf(it), it, j.orEmpty()) }.orEmpty(), body.await(),
        things, s?.get("medication_time").str() ?: "08:00", s?.get("medication_started").str(), !s?.get("birth_year").str().isNullOrBlank(), exp.await(),
        past.awaitAll().toMap(), temps.await(), ctx.lastSyncMs,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TodayScreen(backend: Boolean?, onBreathe: () -> Unit, journalDate: String? = null, onJournalOpened: () -> Unit = {}, onSetup: (String) -> Unit = {}, onReports: () -> Unit = {}) {
    val haptic = LocalHapticFeedback.current
    val ctx = LocalContext.current
    // First run: the setup card while the ring or the server is missing (Today recomposes on the way back from Settings).
    val ringSet = !ctx.ringAddress.isNullOrBlank()
    val serverSet = ctx.vmUrl.isNotBlank()
    if (backend != true) {
        if (ringSet && serverSet) return NoBackendTab("Today", backend)
        return LargeTitleScaffold("Today") { item { SetupCard(ringSet, serverSet, false, onSetup) } }
    }
    // The Settings gear comes from LargeTitleScaffold (via LocalOpenSettings); Breathe is on the reply card.
    var page by remember { mutableStateOf<TodayPage?>(null) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    var loads by remember { mutableIntStateOf(0) } // raised to load again
    var refreshing by remember { mutableStateOf(false) }
    var at by remember { mutableLongStateOf(System.currentTimeMillis()) } // the time of the last load, for what depends on the clock
    LoadWhenShown(today, loads) {
        page = loadToday(ctx, today)
        at = System.currentTimeMillis()
        refreshing = false // not in a finally: a pull that cancels the load before it keeps its indicator
    }
    /** A page of an earlier day is loaded again. */
    fun freshen() {
        today = LocalDate.now()
        if (page?.d?.let(::dayOf).let { it != null && it != today }) loads++
    }
    LifecycleResumeEffect(Unit) { freshen(); onPauseOrDispose {} }
    val evening by remember { derivedStateOf { myDayFirst(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalTime()) } }
    var why by remember { mutableStateOf(false) }
    BackHandler(why && LocalTabShown.current()) { why = false }
    var holdGone by remember { mutableStateOf(ctx.holdDismissed) }
    var fill by remember { mutableStateOf<Int?>(null) } // the My day sheet is asked for: the day it opens on, 0 Yesterday, 1 Today
    var sheet by remember { mutableStateOf<Pair<Int, LocalDate>?>(null) } // it is open: that, and the date of its later day
    var closed by remember { mutableIntStateOf(0) }
    LaunchedEffect(journalDate) {
        if (journalDate == null) return@LaunchedEffect
        fill = if (journalDate == LocalDate.now().toString()) 1 else 0
        onJournalOpened()
    }
    LaunchedEffect(fill) {
        val start = fill ?: return@LaunchedEffect
        freshen()
        snapshotFlow { page?.asked == today }.first { it }
        sheet = start to LocalDate.now()
    }
    // The entries at once from the phone's store; the rest with the next load.
    suspend fun stored() { page?.let { p -> if (p.d != null) dayEntries(ctx, dayOf(p.d), p.d, p.journal.orEmpty()).let { e -> page = page?.copy(entries = e) } } }
    // Closing the sheet leaves Today current, once its last writes are through.
    LaunchedEffect(closed) {
        if (closed == 0) return@LaunchedEffect
        stored()
        writeScope.launch { inOrder {} }.join()
        loads++
    }
    // Guess first: both routes answer with the new /today. [widget]: its stored snapshot follows, so it stops saying "Guess first" at once.
    suspend fun answered(r: JsonObject?, widget: Boolean): Boolean {
        if (r == null) { notSaved(ctx); return false }
        page = page?.copy(d = r)
        loads++ // a guess lets the backend send the `today` card
        if (widget) { ctx.todayJson = r.toString(); ctx.todayJsonMs = System.currentTimeMillis(); RingWidget().updateAll(ctx) }
        return true
    }

    val c = AppTheme.colors
    LargeTitleScaffold("Today", action = {
        FilledTonalIconButton({ haptic.tick(); onReports() }) { Icon(Icons.Rounded.Description, "Reports") }
    }, refreshing = refreshing, onRefresh = { refreshing = true; loads++ },
        subtitle = today.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())) + " · " + synced(page?.syncMs ?: ctx.lastSyncMs)) {
        val p = page?.takeIf { it.asked == today }
        if (!ringSet || !serverSet) item { SetupCard(ringSet, serverSet, p?.birthSet == true, onSetup) }
        if (p == null) return@LargeTitleScaffold loading()
        val d = p.d ?: return@LargeTitleScaffold loadFailed()
        val report = p.report
        // Until the 14-day baseline is full (backend "learning" ends at 5 days, when baselines start).
        val n = d["baseline_days"].str()?.substringBefore('/')?.toIntOrNull() ?: 0
        val day = d["date"].str().orEmpty() // the server's day, never the phone's clock
        fun androidx.compose.foundation.lazy.LazyListScope.myDay() = item {
            DaySoFar(d, p, evening, { at }, ::stored, { loads++ }) { fill = 1 }
        }
        val guess = d["guess"].obj()
        val calm = d["calm"].str() == "true"
        // Gate: nothing but My day is composed until the guess is in, so no ring, band or coach line gives the answer away.
        if (guess?.get("pending").str() == "true") {
            item { GuessCard(calm) { v -> writeScope.launch { inOrder { answered(Api.guess(ctx, day, v), true) } } } }
            myDay()
            return@LargeTitleScaffold
        }
        val said = guess?.get("value").num()?.roundToInt()
        item {
            Column {
                Hero(d, n, said, report, p.past["readiness"], why, { haptic.tick(); why = !why }) { haptic.tick(); onReports() }
                AnimatedVisibility(why) { Why(d, p.past, p.medStarted, Modifier.padding(top = AppSpace.m)) }
            }
        }
        item { TwoScores(d) }
        if (evening) myDay()
        // The "next" slot: the first two that have something to say, in this order; the rest do not draw.
        val next = mutableListOf<@Composable () -> Unit>()
        val signals = d["signals"].obj()?.takeIf { it["status"].str() != "learning" && listOf("elevated", "high").contains(it["level"].str()) }
        // An event logged today with no night, no earlier episode and no note has nothing to show yet.
        val lt = d["last_time"].obj()?.takeIf { (it["nights"].num() ?: 0.0) > 0 || it["before"].obj() != null || it["price"].obj()?.get("status").str() == "ok" || it["note"].str() != null }
        if (signals != null) next += {
            BodySignals(signals, d["temp"].obj(), lt) { text -> answered(Api.putNote(ctx, lt?.get("key").str().orEmpty(), text), false) }
        } else if (lt?.get("why").str() == "closed") next += {
            // The first calm night after an event: the notification that says so opens here.
            Section("Body signals") { LastTimeCard(lt!!) { text -> answered(Api.putNote(ctx, lt["key"].str().orEmpty(), text), false) } }
        }
        p.hold?.takeIf { holdGone != day }?.let { h -> next += { HoldCard(h) { ctx.holdDismissed = day; holdGone = day } } }
        // Evening verdict: which band the day turned out to be (0 / 1 / 2), asked once.
        if (said != null && guess?.get("verdict").num() == null && evening) next += {
            InsetCard {
                Column(Modifier.padding(start = AppSpace.l, end = AppSpace.l, top = AppSpace.l, bottom = AppSpace.s), verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                    Text("How did today actually go?", style = AppType.headline)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                        listOf("Drained", "OK", "Strong").forEachIndexed { i, label ->
                            Chip(label, false, { haptic.tick(); writeScope.launch { inOrder { answered(Api.verdict(ctx, day, i), false) } } })
                        }
                    }
                }
            }
        }
        val tonight = d["tonight"].obj()
        val plan = tonight?.get("plan").obj()
        if (evening && tonight != null && plan != null) next += { TonightCard(plan, tonight["bedtime"].obj(), tonight["wind_down_usual"].num(), tonight["what_if"].obj(), becauseEntries(d, "today").mapNotNull(::tonightLine)) }
        else if (evening && tonight != null) {
            val b = tonight["bedtime"].obj()?.takeIf { it["status"].str() == "ok" }
            val start = b?.get("start_min").num()
            val end = b?.get("end_min").num()
            val debt = tonight["debt"].obj()?.get("debt_min").num()?.roundToInt()
            // start/end are minutes after noon (600 = 22:00).
            val parts = listOfNotNull(
                if (start != null && end != null) "bed ${clock(LocalTime.NOON.plusMinutes(start.toLong()))}–${clock(LocalTime.NOON.plusMinutes(end.toLong()))} suits you" else null,
                debt?.let { if (it < 30) "sleep debt cleared" else "${duration(it)} sleep debt" },
            )
            if (parts.isNotEmpty()) next += {
                InsetCard { GroupRow("Tonight", parts.joinToString(" · ").replaceFirstChar { it.uppercase() }, Icons.Rounded.Bedtime) { ctx.openLink("sleep") } }
            }
        }
        // Today's experiment instruction; a tap opens Trends › Insights through the `insights` link.
        p.exp?.takeIf { it["status"].str() != "done" && it["today"].str() != null }?.let { x ->
            val on = x["kind"].str().orEmpty().let { TEST_ON[it] ?: it }.replaceFirstChar { it.lowercase() }
            next += {
                InsetCard {
                    GroupRow("Experiment today", clockText((if (x["today"].str() == "on") "" else "no ") + on).replaceFirstChar { it.uppercase() }, Icons.Rounded.Science) {
                        haptic.tick(); ctx.openLink("insights")
                    }
                }
            }
        }
        next.take(2).forEach { item { it() } }
        if (!evening) myDay()
        item { Vitals(d, p.past, p.temps, p.body?.takeIf { it.read }?.hr?.map { it.second }) }
        item {
            val ring = ctx.rings.firstOrNull { it.address == ctx.ringAddress }?.name?.substringBefore('_')
            Text(
                listOfNotNull(ring?.let { "Ring $it" }, synced(p.syncMs), "$n of 14 nights in your baseline").joinToString(" · ").replaceFirstChar { it.uppercase() },
                style = AppType.footnote, color = c.secondaryLabel, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    sheet?.let { (start, last) ->
        val p = page
        MyDaySheet(
            p?.d ?: JsonObject(emptyMap()), last, start, p?.journal, p?.things ?: ctx.markNames, p?.medTime ?: "08:00", p?.medStarted,
            { key, text -> answered(Api.putNote(ctx, key, text), false) }, onBreathe,
        ) { sheet = null; fill = null; closed++ }
    }
}

/** A figure inside a ring; it shrinks to [room], so a large font never runs over the stroke. */
@Composable
private fun RingFigure(score: Int?, style: TextStyle, room: Dp) = Text(
    if (score == null) AnnotatedString("—") else circa("$score", style), Modifier.widthIn(max = room), maxLines = 1, softWrap = false, style = style,
    autoSize = TextAutoSize.StepBased(6.sp, style.fontSize, 0.5.sp),
)

/** The answer first: the readiness ring, beside it the word, one sentence and the usual band; then "why" and the way into the day's report. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Hero(d: JsonObject, n: Int, said: Int?, report: ReportCard?, past: List<Double>?, why: Boolean, onWhy: () -> Unit, onReports: () -> Unit) {
    val c = AppTheme.colors
    val r = d["readiness"].obj()
    val score = r?.get("score").num()?.roundToInt()
    val calm = d["calm"].str() == "true"
    val sure = ringState(d["confidence"].obj()?.get("readiness").str())
    val usual = past?.let(::usualRange)
    Column {
        Row(
            Modifier.fillMaxWidth().clip(AppShape.card).clickable(onClickLabel = "Why this score", onClick = onWhy).padding(vertical = AppSpace.s),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.l),
        ) {
            // The ring's own spring is the reveal after a guess. Calm mode: the word, no figure.
            ScoreRing(
                (score ?: 0) / 100f, Modifier.size(150.dp), if (score == null) RingState.EMPTY else if (n < 14) RingState.LEARNING else sure ?: RingState.SOLID,
                nights = n, animate = !calm,
                label = "Readiness, ${if (calm) calmWord("readiness", score) else spokenScore(score, sure)}" + if (n < 14) ", learning your normal, $n of 14 nights" else "",
            ) {
                // The ring does not grow with the font, so its words grow only as far as they fit.
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(if (n < 14) 1f else 1.3f))) { Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (calm) Text(calmWord("readiness", score), style = AppType.title, textAlign = TextAlign.Center, modifier = Modifier.width(100.dp))
                    else RingFigure(score, AppType.display, 108.dp)
                    Text("Readiness", style = AppType.footnote, color = c.secondaryLabel)
                    if (n < 14) Text("$n of 14 nights", style = AppType.tab, color = c.secondaryLabel)
                } }
            }
            Column(Modifier.weight(1f).hero(), verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                // One verdict: the day's report replaces the coach line; the two never show together.
                val word = report?.takeIf { it.kind == "today" }?.verdict?.replaceFirstChar { it.titlecase(Locale.getDefault()) }
                    ?: score?.takeIf { !calm }?.let { if (it >= 80) "Ready" else if (it >= 60) "Steady" else "Easy" } // the bands of [coachLine]
                if (word != null && !(calm && word == calmWord("readiness", score))) Text(word, style = AppType.largeTitle)
                Text(
                    if (report != null) clockText(report.note.split(Regex("(?<=[.!?])\\s+")).first())
                    else if (score != null) coachLine(score, r?.get("contributors").obj()) else "No score for today yet.",
                    style = AppType.subhead,
                )
                if (said != null) Text("You said ${if (calm) calmWord("readiness", said) else said}.", style = AppType.subhead, color = c.secondaryLabel)
                if (score != null && usual != null) {
                    val place = usualWord(score.toDouble(), usual)
                    Column(Modifier.clearAndSetSemantics { contentDescription = place + if (calm) "" else ", " + rangeText(usual).replace("–", " to ") }) {
                        UsualBand(score.toDouble(), usual)
                        Text(if (calm) place else "usual ${rangeText(usual)}", style = AppType.footnote, color = c.secondaryLabel)
                    }
                } else if (score != null && past != null) Text("Learning your usual", style = AppType.footnote, color = c.secondaryLabel)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpace.s), itemVerticalAlignment = Alignment.CenterVertically) {
            AssistChip(onWhy, { Text("Why this score") }, leadingIcon = { ExpandChevron(why) })
            TextButton(onReports) { Text("Read today's report") }
        }
    }
}

/** Sleep and Activity: a small ring and one fact each; a tap opens the tab. Calm mode: the word instead of the figures. */
@Composable
private fun TwoScores(d: JsonObject) {
    val c = AppTheme.colors
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val calm = d["calm"].str() == "true"
    val inputs = d["inputs"].obj()
    // To 5 minutes: the ring estimates it.
    val asleep = inputs?.get("sleep_min").num()?.let { (it / 5).roundToInt() * 5 }?.let { if (it > 60) duration(it).removeSuffix(" min") else duration(it) }
    @Composable fun RowScope.half(key: String, name: String, fact: AnnotatedString?, unit: String, onOpen: () -> Unit) {
        val score = d[key].obj()?.get("score").num()?.roundToInt()
        val sure = ringState(d["confidence"].obj()?.get(key).str())
        val box = Modifier.weight(1f).fillMaxHeight().glass(if (key == "sleep") RoundedCornerShape(28.dp, 4.dp, 4.dp, 28.dp) else RoundedCornerShape(4.dp, 28.dp, 28.dp, 4.dp)).clickable(role = Role.Button, onClickLabel = "Open $name") { haptic.tick(); onOpen() }
            .padding(horizontal = AppSpace.m, vertical = AppSpace.l)
        val ring = @Composable {
            ScoreRing(
                (score ?: 0) / 100f, Modifier.size(56.dp), if (score == null) RingState.EMPTY else sure ?: RingState.SOLID, animate = !calm,
                label = if (calm) calmWord(key, score) else spokenScore(score, sure),
            ) { if (!calm) RingFigure(score, AppType.subhead.copy(fontWeight = FontWeight.SemiBold), 38.dp) }
        }
        val words = @Composable {
            Column {
                Text(name, style = AppType.footnote, color = c.secondaryLabel)
                if (calm) Text(calmWord(key, score), style = AppType.headline, modifier = Modifier.clearAndSetSemantics {}) // the ring says it
                else {
                    Text(fact ?: AnnotatedString("—"), style = AppType.headline)
                    Text(unit, style = AppType.footnote, color = c.secondaryLabel)
                }
            }
        }
        // Beside the ring a large font would break "Activity" and "7,420" in the middle.
        if (LocalDensity.current.fontScale >= 1.3f) Column(box, Arrangement.spacedBy(AppSpace.s)) { ring(); words() }
        else Row(box, Arrangement.spacedBy(AppSpace.m), Alignment.CenterVertically) { ring(); words() }
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(AppShape.card), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        half("sleep", "Sleep", asleep?.let { circa(it) }, "asleep") { ctx.openLink("sleep") }
        // The `workout` link is the one that opens Activity on a day.
        half("activity", "Activity", inputs?.get("steps").num()?.let { AnnotatedString(whole(it)) }, "steps") { ctx.openLink("workout", dayOf(d).toString()) }
    }
}

/** The last readings, each on its usual band where its days are known; a row opens its trend, blood oxygen the Sleep tab, heart rate and stress the Body tab. [hr] = today's pulse, null when it did not load. */
@Composable
private fun Vitals(d: JsonObject, past: Map<String, List<Double>?>, temps: List<Double>?, hr: List<Double>?) {
    val ctx = LocalContext.current
    val open = LocalOpenTrend.current
    val inputs = d["inputs"].obj()
    val now = d["vitals"].obj()
    // At the precision shown, so that the word never disagrees with the figures.
    fun tenth(v: Double) = (v * 10).roundToInt() / 10.0
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        SectionTitle("Vitals", "thick is your usual".takeIf { listOf(past["rhr"], past["hrv"], temps).any { it?.let(::usualRange) != null } })
        Group {
            listOf(Triple("rhr", "Resting heart rate", "bpm"), Triple("hrv", "HRV", "ms")).forEach { (k, name, unit) ->
                val v = inputs?.get(k).num()?.roundToInt()
                val days = past[k]
                if (days == null) GroupRow(name, value = v?.let { "$it $unit" } ?: "—") { open(k) }
                else BandRow(name, v?.toDouble(), v?.toString() ?: "—", unit, usualRange(days), limits = k == "rhr") { open(k) }
            }
            // `/today` sends null without a temperature ring, so nothing draws.
            d["temp"].obj()?.get("median").num()?.let { t ->
                if (temps == null) GroupRow("Skin temperature", value = "%.1f °C".format(t)) { open("temp") }
                else BandRow("Skin temperature", tenth(t), "%.1f".format(t), "°C", usualRange(temps.map(::tenth)), format = { "%.1f".format(it) }) { open("temp") }
            }
            val spo2 = now?.get("spo2").num()?.roundToInt()
            GroupRow("Blood oxygen", if (spo2 != null) "Latest reading" else "No reading in the last 24 hours", value = spo2?.let { "$it %" } ?: "—") { ctx.openLink("sleep") }
            val bpm = now?.get("hr").num()?.roundToInt()
            GroupRow(
                "Heart rate", if (hr == null) "Today's readings could not be loaded" else if (hr.isEmpty()) "No readings yet today" else "Today ${whole(hr.min())}–${whole(hr.max())}",
                value = bpm?.let { "$it bpm" } ?: "—",
            ) { ctx.openLink("body", "heart") }
            val st = d["stress"].obj()
            val most = listOf("restored", "relaxed", "engaged", "stressed").filter { (st?.get(it).num() ?: 0.0) > 0 }.maxByOrNull { st?.get(it).num() ?: 0.0 }
            val stressed = ((st?.get("stressed_hours").num() ?: 0.0) * 60).roundToInt()
            GroupRow("Stress", if (most == null) "No readings yet today" else "Mostly $most" + if (stressed > 0) " · stressed for ${duration(stressed)}" else "") { ctx.openLink("body", "stress") }
        }
    }
}

/** First run: three rows into Settings ([onOpen] gets the page name); a done row shows a tick in place of its chevron and stays tappable. */
@Composable
private fun SetupCard(ring: Boolean, server: Boolean, you: Boolean, onOpen: (String) -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    Section("Set up Circa") {
        listOf(Triple("Find your ring", ring, "Ring"), Triple("Connect the server", server, "Server and data"), Triple("About you", you, "You")).forEachIndexed { i, (label, done, page) ->
            if (i > 0) Hairline(Modifier.padding(start = AppSpace.l))
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { haptic.tick(); onOpen(page) }.padding(AppSpace.l),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = AppType.body, modifier = Modifier.weight(1f))
                if (done) Icon(Icons.Rounded.CheckCircle, "Done", tint = c.readiness)
                else Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.secondaryLabel)
            }
        }
    }
}

/** One My day line; [entry] = what was logged, null when the ring or phone saw it. [onTap] null = not tappable. */
private class DayRow(val ms: Long, val title: String, val detail: String?, val icon: ImageVector, val entry: DayEntry? = null, val onTap: (() -> Unit)? = null)

/**
 * Fix one tap: [label] and the time as the title, then "Change time" (the cancel value [cancel] at [tsMs], [value] at the picked time the same day,
 * never in the future) and "Remove" (the cancel value). Both go to the phone's store, then [stored], then to the server, then [reload].
 */
@Composable
private fun FixTapDialog(label: String, metric: String, tsMs: Long, value: Double, cancel: Double, stored: suspend () -> Unit, reload: () -> Unit, onDismiss: () -> Unit) {
    val c = AppTheme.colors
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var picking by remember { mutableStateOf(false) }
    var future by remember { mutableStateOf(false) }
    val at = Instant.ofEpochMilli(tsMs).atZone(ZoneId.systemDefault())
    fun write(to: Long?) {
        onDismiss()
        writeScope.launch {
            var ts = 0L
            inOrder({
                if (to != null) ts = storeTap(ctx, metric, value, to)
                storeSamples(ctx, Metric(metric, value = cancel, timestampMs = tsMs))
                stored()
            }) {
                pushSample(ctx, metric, cancel, tsMs)
                if (to != null) pushSample(ctx, metric, value, ts)
            }
            reload()
        }
    }
    AlertDialog(properties = GlassDialog,
        onDismissRequest = onDismiss, containerColor = c.card, titleContentColor = c.label,
        title = { Text("$label · ${clock(tsMs / 1000.0)}", style = AppType.title) },
        text = {
            Column {
                Text("Change time", style = AppType.body, color = c.tint, modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { haptic.tick(); picking = true }.padding(vertical = AppSpace.m))
                Text("Remove", style = AppType.body, color = c.tint, modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { haptic.tick(); write(null) }.padding(vertical = AppSpace.m))
                if (future) Text("That time has not happened yet.", style = AppType.footnote, color = c.secondaryLabel)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = c.tint) } },
    )
    if (picking) TimePickDialog(at.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm")), { picking = false }) { hhmm ->
        picking = false
        val ts = at.toLocalDate().atTime(LocalTime.parse(hhmm)).atZone(ZoneId.systemDefault()).toEpochSecond() * 1000
        future = ts > System.currentTimeMillis()
        if (!future && ts != tsMs) write(ts)
    }
}

/**
 * My day, one card: the day in three rows, in the [evening] a workout the ring saw and nobody confirmed, today's last entries (the rest open in place), the day
 * facts as chips and the one Fill in button. A tap on a notch brings its row in the list into view, the button opens the sheet ([onFill]). [at] = the time (ms) it is drawn for; [stored] reads the
 * entries again from the phone's store, [reload] everything.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun DaySoFar(d: JsonObject, p: TodayPage, evening: Boolean, at: () -> Long, stored: suspend () -> Unit, reload: () -> Unit, onFill: () -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val zone = ZoneId.systemDefault()
    val now = d["now"].obj()
    val had = INTAKES.associate { it.first to it.third }
    var fix by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    fun fixTap(label: String, metric: String, tsMs: Long, value: Double, cancel: Double): () -> Unit = {
        fix = { FixTapDialog(label, metric, tsMs, value, cancel, stored, reload) { fix = null } }
    }
    val ctx = LocalContext.current
    val date = dayOf(d)
    val day = DaySpan(date)
    val entries = p.entries
    val body = p.body
    val things = p.things
    val today = p.journal.orEmpty().filter { it.date == date.toString() }
    val workouts = (d["workouts"] as? JsonArray).orEmpty().mapNotNull { it.obj() }
    // One line per entry (not "Energy 2 · Mood 4"), so each can be fixed on its own.
    val lines = (entries.mapNotNull { e ->
        val k = e.metric.removePrefix("moment_")
        when {
            e.metric.startsWith("mark_") -> {
                val label = things.getOrNull(e.metric.removePrefix("mark_").toInt() - 1)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                DayRow(e.ts, label, null, Icons.Rounded.Flag, e, onTap = fixTap(label, e.metric, e.ts, 1.0, 2.0))
            }
            e.v != null -> {
                val label = (if (e.metric == "mood_energy") "Energy " else "Mood ") + e.v
                DayRow(e.ts, label, null, Icons.Rounded.LinearScale, e, onTap = fixTap(label, e.metric, e.ts, e.v.toDouble(), 9.0))
            }
            e.metric == "dose" -> DayRow(
                e.ts, "Dose", now?.get("dose_end").str()?.takeIf { Instant.ofEpochMilli(e.ts).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm")) == now?.get("dose").str() }?.let { "Active until c. ${clock(it)}" },
                Icons.Rounded.Medication, e, onTap = onFill,
            )
            else -> DayRow(e.ts, intakeLabel(k), null, FEELING_ICONS[k] ?: had[k] ?: Icons.Rounded.HorizontalRule, e, onTap = fixTap(intakeLabel(k), e.metric, e.ts, 1.0, 2.0))
        }
    } +
        workouts.mapNotNull { w ->
            val s = w["start"].num() ?: return@mapNotNull null
            DayRow(s.toLong() * 1000, w["kind"].str().orEmpty().replaceFirstChar { it.uppercase() }, w["minutes"].num()?.roundToInt()?.let { duration(it) }, Icons.Rounded.FitnessCenter)
        }
    ).sortedBy { it.ms }
    val facts = today.filter { it.kind != "medication" && it.kind != "breathe" && it.note != "auto" }
    val yesterday = if (Instant.ofEpochMilli(at()).atZone(zone).hour < 12) becauseEntries(d, "yesterday").mapNotNull { b ->
        val e = b["effect"].obj() ?: return@mapNotNull null
        val what = BECAUSE_WORDS[b["kind"].str()] ?: return@mapNotNull null
        "Yesterday: $what. After it ${effectTail(e)}."
    } else emptyList()

    val nowS = at() / 1000
    val offSince = d["wear"].obj()?.get("off_since").num()
    // A hole that reaches now is only a late sync, unless the server says the ring is off.
    val off = body?.let { b -> ringOff(b.hr.map { it.first }, b.sleep, day.from, minOf(nowS, day.to)).filter { it.second < nowS }.sumOf { it.second - it.first } / 60 }?.toInt() ?: 0
    val note = if (offSince != null) "Ring off since ${clock(offSince)}" else if (off > 0) "Ring off ${duration(off)}" else ""
    var all by rememberSaveable { mutableStateOf(false) }
    var picked by remember { mutableStateOf<DayEntry?>(null) } // the notch just tapped: its row comes into view and is marked for two seconds
    val row = remember { BringIntoViewRequester() }
    val room = with(LocalDensity.current) { (56.dp + LocalBottomBar.current).toPx() } // the row and the toolbar it would stand behind
    LaunchedEffect(picked) {
        if (picked == null) return@LaunchedEffect
        withFrameNanos {} // the row may only now be in the list
        row.bringIntoView(Rect(0f, 0f, 1f, room))
        delay(2000)
        picked = null
    }
    InsetCard {
        Row(Modifier.fillMaxWidth().padding(start = AppSpace.l, end = AppSpace.l, top = AppSpace.l), horizontalArrangement = Arrangement.spacedBy(AppSpace.m)) {
            Text("My day", style = AppType.headline, modifier = Modifier.alignByBaseline().semantics { heading() })
            Text(note, style = AppType.footnote, color = c.secondaryLabel, textAlign = TextAlign.End, modifier = Modifier.weight(1f).alignByBaseline())
        }
        DayChart(
            day, day.minute(at()).coerceIn(0f, day.length), entries.filter { e -> lines.any { it.entry == e } }, body, things, offSince != null,
            Modifier.padding(start = AppSpace.l, end = AppSpace.l, top = AppSpace.s, bottom = AppSpace.m),
        ) { if (lines.takeLast(3).none { l -> l.entry == it }) all = true; picked = it }
        Column(Modifier.fillMaxWidth().padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            yesterday.forEach { Text(it, style = AppType.subhead) }
            // As the notification asks: only a guess, and only ten minutes after its end, as a later sync may still extend it.
            var answered by remember { mutableStateOf<Double?>(null) }
            workouts.firstOrNull { w ->
                evening && w["confirmed"].str() == "false" && w["start"].num() != answered && w["end"].num().let { it != null && it < nowS - 600 }
            }?.let { w ->
                val start = w["start"].num() ?: return@let
                val kind = w["kind"].str().orEmpty()
                fun answer(k: String) {
                    haptic.tick(); answered = start
                    writeScope.launch { inOrder { if (Api.setWorkoutKind(ctx, date, start.toLong(), k) == null) { answered = null; notSaved(ctx) } else reload() } }
                }
                val name = "A " + if (kind == "walk" || kind == "ride") kind else "workout"
                Text("${clock(start)}, heart rate up for ${duration(w["minutes"].num()?.roundToInt() ?: 0)}. $name?", style = AppType.subhead)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                    Chip(name, false, { answer(kind) }, Icons.Rounded.FitnessCenter)
                    Chip("Other", false, { haptic.tick(); ctx.openLink("workout", date.toString()) }) // Activity changes the kind
                    Chip("No", false, { answer("none") })
                }
            }
            if (lines.isEmpty() && facts.isEmpty()) Text(if (p.journal == null) "What was logged today could not be loaded." else "Nothing logged yet today.", style = AppType.body)
            if (lines.isNotEmpty()) Column {
                (if (all) lines else lines.takeLast(3)).forEach { l ->
                    val here = l.entry != null && l.entry == picked
                    Box(if (here) Modifier.bringIntoViewRequester(row).drawBehind {
                        val out = AppSpace.s.toPx() // so that the time does not touch its edge
                        drawRoundRect(c.emptySegment, Offset(-out, 0f), Size(size.width + 2 * out, size.height), CornerRadius(12.dp.toPx()))
                    } else Modifier) {
                        EntryRow(l.icon, l.title, l.detail, clock(l.ms / 1000.0), l.entry == null, l.onTap)
                    }
                }
                if (lines.size > 3) TextButton({ haptic.tick(); all = !all }) { Text(if (all) "Show the last 3" else "Show all ${lines.size}") }
            }
            if (facts.isNotEmpty()) {
                Text("Also today", style = AppType.footnote, color = c.secondaryLabel)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpace.s), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                    facts.forEach { JournalChip(it.label()) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.m)) {
                Text("Add the rest any time.", style = AppType.subhead, color = c.secondaryLabel, modifier = Modifier.weight(1f))
                TintButton("Fill in", Modifier.widthIn(max = 120.dp), main = true) { haptic.tick(); onFill() }
            }
        }
    }
    fix?.invoke()
}

/** Why a score is what it is, for each of the three: its contributors, the lowest first, then how it is made; readiness adds your guesses and the medication note. */
@Composable
private fun Why(d: JsonObject, past: Map<String, List<Double>?>, medStarted: String?, modifier: Modifier) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val names = listOf("Readiness", "Sleep", "Activity")
    var at by rememberSaveable { mutableIntStateOf(0) }
    val name = names[at]
    val which = name.lowercase()
    val score = d[which].obj()?.get("score").num()?.roundToInt()
    // The contributors with a daily series behind them stand on their usual band; the others come only as a score.
    val inputs = d["inputs"].obj()
    val measured = if (which != "readiness") emptyMap() else mapOf(
        "resting_hr" to Triple(inputs?.get("rhr").num(), "rhr", "bpm"), "hrv_balance" to Triple(inputs?.get("hrv").num(), "hrv", "ms"),
        "sleep" to Triple(d["sleep"].obj()?.get("score").num(), "sleep", ""),
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        Segmented(names, at) { haptic.tick(); at = it }
        SectionTitle(if (score == null) "$name: no score yet" else "$name: about $score of 100", "lowest first")
        Group {
            (d[which].obj()?.get("contributors").obj() ?: JsonObject(emptyMap())).toList().sortedBy { it.second.num() ?: 101.0 }.forEach { (k, v) ->
                val m = measured[k]
                key(which, k) {
                    Contributor(
                        NAMES[k] ?: k, v.num()?.roundToInt(), CONTRIBUTOR_INFO[k], m?.first?.roundToInt(), m?.let { past[it.second] }?.let(::usualRange), m?.third.orEmpty(),
                        estimate = k == "sleep",
                    )
                }
            }
            val g = d["guess"].obj()?.takeIf { which == "readiness" && it["on"].str() == "true" }
            if (g != null) {
                Column(Modifier.padding(horizontal = AppSpace.l, vertical = AppSpace.m), verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                    Text("Your guesses", style = AppType.headline)
                    val st = g["stats"].obj()
                    val n = st?.get("n").num()?.roundToInt() ?: 0
                    val off = st?.get("off").num()?.roundToInt()
                    if (st?.get("status").str() != "ok" || off == null) Text("Guess on 5 mornings to see how close you get. $n so far.", style = AppType.subhead, color = c.secondaryLabel)
                    else {
                        Text("Usually within $off ${if (off == 1) "point" else "points"} of the ring, over $n mornings.", style = AppType.subhead)
                        val bias = st?.get("bias").num() ?: 0.0
                        if (kotlin.math.abs(bias) >= 3) Text(
                            "You tend to feel ${if (bias > 0) "better" else "worse"} than the ring says, by about ${kotlin.math.abs(bias).roundToInt()} points.", style = AppType.subhead,
                        )
                        val split = st?.get("split").num()?.roundToInt() ?: 0
                        if (split >= 3) Text(
                            "When you and the ring disagreed, your read fit the day ${st?.get("you").num()?.roundToInt() ?: 0} of $split times, the ring's ${st?.get("ring").num()?.roundToInt() ?: 0}.",
                            style = AppType.subhead,
                        )
                    }
                    val days = (g["days"] as? JsonArray)?.mapNotNull { p -> (p as? JsonArray)?.let { (it.getOrNull(0).num() ?: return@let null) to (it.getOrNull(1).num() ?: return@let null) } }.orEmpty()
                    GuessChart(days, g["value"].num() != null, off.takeIf { st?.get("status").str() == "ok" })
                }
            }
            val since = medStarted?.let { runCatching { ChronoUnit.DAYS.between(LocalDate.parse(it), LocalDate.now()) }.getOrNull() }
            if (which == "readiness" && since != null && since in 0..60) Text(
                "Resting HR is compared with your 14-day baseline, which now includes days on medication; it settles after about two weeks.",
                style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(horizontal = AppSpace.l, vertical = AppSpace.m),
            )
            Column(Modifier.padding(horizontal = AppSpace.l, vertical = AppSpace.m)) {
                Text("What is $name?", style = AppType.headline)
                Text(SCORE_INFO[which].orEmpty(), style = AppType.subhead, modifier = Modifier.padding(top = AppSpace.xs))
                Text(SCORE_SCALE, style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(top = AppSpace.s))
                // Days scored before the backend sent confidence have none: no line.
                val level = d["confidence"].obj()?.get(which).str()
                val sure = listOf("low", "medium", "high").indexOf(level)
                if (sure >= 0) {
                    val worn = d["wear"].obj()?.get("worn_hours").num()
                    val awake = d["wear"].obj()?.get("awake_hours").num()
                    // The wear sentence only when it agrees with the level (0.8 as backend scoring.confidence); a missing contributor can lower it too.
                    val what = if (which == "activity" && worn != null && awake != null && awake > 0 && (worn / awake >= 0.8) == (level == "high"))
                        "Ring worn ${worn.roundToInt()} of ${awake.roundToInt()} waking hours"
                    else if (level == "high") "The ring data behind this score is nearly complete" else "Some of the ring data behind this score is missing"
                    Text(
                        "$what, so this is a ${listOf("rough", "fair", "solid")[sure]} estimate.",
                        style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(top = AppSpace.s),
                    )
                }
            }
        }
    }
}

/** One contributor: [value] on its [usual] band when both are known, else its [score] with a word; a tap opens [info] under it. */
@Composable
private fun Contributor(name: String, score: Int?, info: String?, value: Int?, usual: ClosedFloatingPointRange<Double>?, unit: String, estimate: Boolean) {
    val c = AppTheme.colors
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Explain $name") { expanded = !expanded }) {
        if (value != null && usual != null) BandRow(name, value.toDouble(), "$value", unit, usual, estimate = estimate)
        else GroupRow(
            name, if (score == null) "Not available yet: needs more days of data." else if (score >= 80) "Good" else if (score >= 60) "Fair" else "Low",
            trailing = { if (score == null) Text("—", style = AppType.headline, color = c.secondaryLabel) else Text(circa("$score"), style = AppType.headline) },
        )
        AnimatedVisibility(expanded && info != null) {
            Text(info.orEmpty(), style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.m))
        }
    }
}

/**
 * Up to 14 mornings, oldest first, each as your guess less the ring's score round the line where both agree; [today] = the last one is today's.
 * [off] = the points you are usually within, once known. `/today` sends no dates, so a reading names the two figures.
 */
@Composable
internal fun GuessChart(days: List<Pair<Double, Double>>, today: Boolean, off: Int?) {
    if (days.isEmpty()) return EmptyPlot("The chart appears after your first guess.")
    val panels = remember(days, today) {
        val apart = days.map { (guess, ring) -> guess - ring }
        val most = maxOf(10, ceil(apart.maxOf(::abs) / 10).toInt() * 10)
        listOf(
            Panel(96.dp, Scale(-most.toDouble(), most.toDouble(), listOf(YLabel(most.toDouble(), "+$most"), YLabel(-most.toDouble(), "−$most")), refs = listOf(YLabel(0.0, "same as\nthe ring")), grid = true)) {
                days(slots(apart), today = days.lastIndex.takeIf { today })
                label("you felt better", area.left, area.top, 2.dp)
                label("you felt worse", area.left, area.bottom, 2.dp, below = true)
            },
        )
    }
    val said = { (guess, ring): Pair<Double, Double> -> "you said ${guess.roundToInt()}, the ring ${ring.roundToInt()}" }
    val points = slots(days.map { 0.0 })
    Plot(
        "Your guess against the ring on ${if (days.size == 1) "one morning" else "${days.size} mornings"}" + (if (off != null) ", usually within $off ${if (off == 1) "point" else "points"}" else "") + ". Latest: ${said(days.last())}.",
        panels, listOfNotNull(Tick(slot(0, days.size), "earliest").takeIf { days.size > 1 }, Tick(slot(days.lastIndex, days.size), if (today) "today" else "latest")),
        Modifier.padding(top = AppSpace.s), rest = "One dot per morning",
        read = { x, _ -> nearest(points, x)?.let { i -> Reading(points[i].x, said(days[i]).replaceFirstChar { it.uppercase() }) } },
    )
}

/** The gate of Guess first: shown instead of the scores until the morning's guess (or "Just show me" = null) is in. */
@Composable
private fun GuessCard(calm: Boolean, onGuess: (Int?) -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    var v by rememberSaveable { mutableStateOf<Int?>(null) }
    InsetCard {
        Column(Modifier.fillMaxWidth().padding(AppSpace.xl), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("How recovered do you feel?", style = AppType.title, textAlign = TextAlign.Center)
            GuessDial(v, calm, Modifier.padding(top = AppSpace.l)) { v = it }
            // TintButton has no disabled state: faded and inert until a dot is placed.
            TintButton("Lock it in", Modifier.padding(top = AppSpace.xl).alpha(if (v == null) 0.4f else 1f).semantics { if (v == null) disabled() }) {
                v?.let { haptic.tick(); onGuess(it) }
            }
            Text(
                "Just show me", style = AppType.subhead, color = c.tint,
                modifier = Modifier.padding(top = AppSpace.s).clip(AppShape.small).clickable(role = Role.Button) { haptic.tick(); onGuess(null) }.padding(AppSpace.m),
            )
        }
    }
}

/**
 * The guess (0..100) under a touch [x] right of and [y] above the middle of the dial, on the scale of [ScoreRing]: from 1 o'clock anticlockwise, 3° a
 * point; the open 60° belongs to the nearer end.
 */
internal fun guessAt(x: Float, y: Float): Int {
    val along = (390 - Math.toDegrees(kotlin.math.atan2(x, y).toDouble())) % 360
    return if (along <= RING_SPAN) (along / RING_SPAN * 100).roundToInt() else if (along < 330) 100 else 0
}

/** "Your dot": the readiness ring's empty track; a tap or drag on the ring places the guess, 0..100 as [guessAt] reads it. "?" and no dot until the first touch: a preset position would anchor the guess. */
@Composable
private fun GuessDial(value: Int?, calm: Boolean, modifier: Modifier, onChange: (Int) -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val now by rememberUpdatedState(value)
    fun set(v: Int) {
        if (v == now) return
        if (v / 5 != now?.div(5)) haptic.tick()
        onChange(v)
    }
    val word = value?.let { calmWord("readiness", it) }
    Box(
        modifier.size(220.dp).pointerInput(Unit) {
            // null in the middle of the dial, where the angle means nothing.
            fun at(p: Offset): Int? {
                val x = p.x - size.width / 2f
                val y = size.height / 2f - p.y
                if (kotlin.math.hypot(x, y) < size.width / 4f) return null
                return guessAt(x, y)
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                set(at(down.position) ?: return@awaitEachGesture) // a touch in the middle still scrolls the list
                drag(down.id) { ch ->
                    ch.consume() // keeps the list from scrolling under the finger
                    val cur = now ?: 0
                    // Only the ring's opening lies between 0 and 100: a drag stops there instead of jumping to the other end.
                    at(ch.position)?.let { set(if (cur > 75 && it < 25) 100 else if (cur < 25 && it > 75) 0 else it) }
                }
            }
        }.clearAndSetSemantics {
            contentDescription = "How recovered you feel, 0 to 100"
            stateDescription = if (value == null) "Not set" else if (calm) word.orEmpty() else "$value, $word"
            progressBarRangeInfo = ProgressBarRangeInfo((value ?: 0).toFloat(), 0f..100f)
            setProgress { set(it.roundToInt().coerceIn(0, 100)); true }
        },
        contentAlignment = Alignment.Center,
    ) {
        // No good or bad colour before the reveal; the hollow dot is yours.
        ScoreRing((value ?: 0) / 100f, Modifier.fillMaxSize(), if (value == null) RingState.EMPTY else RingState.PROGRESS, animate = false, mark = value?.let { it / 100f })
        if (value == null) Text("?", style = AppType.display, color = c.secondaryLabel)
        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // Calm mode: the word only.
            if (calm) Text(word.orEmpty(), style = AppType.largeTitle, textAlign = TextAlign.Center, modifier = Modifier.width(150.dp))
            else {
                Text("$value", style = AppType.display)
                Text(word.orEmpty(), style = AppType.subhead, color = c.secondaryLabel)
            }
        }
    }
}

// Calm-mode words per score: 85 or more, 70–84, below 70 (readiness as backend notify's band words).
private val CALM = mapOf(
    "readiness" to listOf("Ready", "Steady", "Take it easy"), "sleep" to listOf("Solid", "Fair", "Light"),
    "activity" to listOf("Active", "Moderate", "Light"),
)

/** The word shown instead of a score in calm mode (Today and the widget); "—" without a score. */
internal fun calmWord(key: String, score: Int?): String =
    if (score == null) "—" else CALM.getValue(key)[if (score >= 85) 0 else if (score >= 70) 1 else 2]

// Readiness contributors in words (app twin of backend notify.WORDS), said when that contributor is the lowest.
private val LOW_WORDS = mapOf(
    "resting_hr" to "Your resting heart rate is higher than usual.",
    "hrv_balance" to "Your heart rate variability is lower than usual.",
    "sleep" to "Last night's sleep was on the light side.",
    "sleep_balance" to "You have slept less than you need lately.",
    "previous_day_activity" to "Yesterday was far from your step goal.",
    "activity_balance" to "Your recent activity is off your goal.",
    "recovery_index" to "Your heart rate took a while to settle overnight.",
)

/** Band sentence, plus the lowest contributor when it is below 80. */
private fun coachLine(score: Int, contributors: JsonObject?): String {
    val band = if (score >= 80) "Well recovered. A good day to push." else if (score >= 60) "Recovered enough. Keep it steady." else "Take it easy today."
    val low = contributors?.mapNotNull { (k, v) -> v.num()?.let { k to it } }?.minByOrNull { it.second }?.takeIf { it.second < 80 }
    return listOfNotNull(band, low?.let { LOW_WORDS[it.first] }).joinToString(" ")
}

/** One journal row from `/journal`. */
internal data class Entry(val id: Int, val date: String, val kind: String, val value: String?, val note: String?) {
    fun label() = (KIND_LABEL[kind] ?: kind) + if (kind == "bp") " ${value.orEmpty()}" else if (kind == "medication" || kind == "breathe") " ${clock(value.orEmpty())}" else ""
}

private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull

internal fun parseJournal(json: JsonElement?): List<Entry> = (json.obj()?.get("entries") as? JsonArray)?.mapNotNull { it.obj() }?.filter { it["kind"].str() != "phone_in_bed" }?.mapNotNull { // auto row, not for the day list
    Entry(it["id"].str()?.toIntOrNull() ?: return@mapNotNull null, it["date"].str().orEmpty(), it["kind"].str().orEmpty(), it["value"].str(), it["note"].str())
} ?: emptyList()

/** Short names for chips and the Trends summary line. */
internal val KIND_LABEL = mapOf(
    "alcohol" to "Alcohol", "caffeine_late" to "Late caffeine", "late_meal" to "Late meal", "workout" to "Workout",
    "sick" to "Sick", "travel" to "Travel", "stress" to "Stress", "medication" to "Medication", "bp" to "BP", "note" to "Note",
    "breathe" to "Breathe", "load_social" to "Social load", "load_sensory" to "Sensory load", "load_masking" to "Masking",
    "phone_in_bed" to "Phone in bed",
)

private val LOAD = listOf(
    Triple("load_social", "Social", Icons.Rounded.Groups), Triple("load_sensory", "Sensory", Icons.Rounded.Hearing), Triple("load_masking", "Masking", Icons.Rounded.TheaterComedy),
)

private val QUESTIONS = listOf(
    Triple("sick", "Felt sick", Icons.Rounded.Sick), Triple("travel", "Travelled", Icons.Rounded.Flight), Triple("stress", "Stressful day", Icons.Rounded.Bolt),
    Triple("workout", "Workout", Icons.Rounded.FitnessCenter), Triple("late_meal", "Late meal", Icons.Rounded.Restaurant),
    Triple("alcohol", "Alcohol", Icons.Rounded.WineBar), Triple("caffeine_late", "Caffeine after 2 PM", Icons.Rounded.Coffee),
)

/**
 * The kinds the backend makes itself from every entry of an "I had" chip (`scoring.derived`), so their switch is not needed beside it. A late meal is not
 * one of them: only a meal from 21:00 counts there.
 */
private val CHIP_FOR = mapOf("alcohol" to "alcohol", "caffeine_late" to "coffee")

/** The switches of a day: without a kind its chip covers, unless that chip is [hidden] in Settings or the entry was made by hand, so it can be taken back. */
internal fun asked(es: List<Entry>, hidden: Set<String>): List<String> =
    QUESTIONS.map { it.first }.filter { k -> CHIP_FOR[k]?.let { it in hidden } ?: true || es.any { it.kind == k && it.note != "auto" } }

private val WHY = mapOf(
    "alcohol" to "Alcohol tends to raise your night-time heart rate and cut deep and REM sleep.",
    "caffeine_late" to "Caffeine stays in the body for 5–6 hours and can delay falling asleep.",
    "late_meal" to "Eating close to bedtime can keep your heart rate up overnight.",
    "workout" to "Hard training can show up in the next night's HRV and resting heart rate.",
    "sick" to "Being unwell can raise your resting heart rate and lower your HRV.",
    "travel" to "Travel and time-zone changes shift when you sleep.",
    "stress" to "A stressful day can lower your HRV and make sleep lighter.",
    "medication" to "Dose times let us mark doses on the Heart screen and compare days with and without a dose.",
    "bp" to "From a cuff reading; the ring cannot measure blood pressure.",
    "note" to "Anything else worth remembering about the day.",
    "breathe" to "Sessions log themselves; we compare the hour and the night after with the rest.",
    "load_social" to "People, calls and conversation take energy, even when they go well.",
    "load_sensory" to "Noise, light, crowds and busy places wear on you over the day.",
    "load_masking" to "Holding back how you would naturally act takes effort that adds up.",
)

@Composable
private fun JournalChip(text: String, auto: Boolean = false) {
    val c = AppTheme.colors
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(c.secondaryLabel.copy(alpha = 0.16f)).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(AppSpace.xs), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = AppType.footnote.copy(fontWeight = FontWeight.Medium), color = c.label)
        if (auto) Text("auto", style = AppType.tab, color = c.secondaryLabel)
    }
}

internal fun bpOk(s: String): Boolean {
    val n = s.split('/').map { it.toIntOrNull() ?: return false }
    return n.size == 2 && n[0] in 70..250 && n[1] in 40..150
}

/** What an unusual evening ([suggest], `/today.suggest`) may have been, as chips that log it for [date]; nothing once it is all logged or "Neither". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Suggestion(date: String, suggest: JsonObject, es: List<Entry>, write: (suspend () -> Unit) -> Unit) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    // Suggested kinds not yet logged when the sheet opens; a tapped chip stays, selected, until it closes.
    val offered = remember { (suggest["kinds"] as? JsonArray)?.mapNotNull { it.str() }?.filter { k -> es.none { it.kind == k } }.orEmpty() }
    val delta = suggest["delta"].num()?.roundToInt() ?: return
    var dismissed by remember { mutableStateOf(ctx.suggestDismissed == date) }
    if (offered.isNotEmpty() && !dismissed) InsetCard {
        Column(Modifier.padding(start = AppSpace.l, end = AppSpace.l, top = AppSpace.l, bottom = AppSpace.s), verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
            Text("Evening heart rate was +$delta bpm. Any of these?", style = AppType.subhead)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                offered.forEach { kind ->
                    val logged = es.any { it.kind == kind }
                    var on by remember(logged) { mutableStateOf(logged) } // flips at once; the journal re-keys it after the reload
                    Chip(KIND_LABEL[kind] ?: kind, on, { if (!on) { haptic.tick(); on = true; write { if (Api.addJournal(ctx, date, kind) == null) { on = false; notSaved(ctx) } } } })
                }
                Chip("Neither", false, { haptic.tick(); ctx.suggestDismissed = date; dismissed = true })
            }
        }
    }
}

private fun notSaved(ctx: Context) = Toast.makeText(ctx, "Not saved. Try again.", Toast.LENGTH_SHORT).show()

/** "The whole day": what needs no time. [es] = the journal rows of [date]; [write] queues a write and reads the day again after it. */
@Composable
internal fun DayForm(date: String, es: List<Entry>, medTime: String, medStarted: String?, write: (suspend () -> Unit) -> Unit) {
    val ctx = LocalContext.current
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val fails = remember { mutableStateMapOf<String, Int>() } // by kind: a failed write puts its switch back
    fun run(kind: String = "", block: suspend () -> Boolean) = write { if (!block()) { fails[kind] = (fails[kind] ?: 0) + 1; notSaved(ctx) } }
    // Removes the day's rows of [kind] as the server has them now: one added a moment ago is not on the screen yet. A saved copy is no answer.
    suspend fun remove(kind: String): Boolean = Api.journal(ctx, journalDays(LocalDate.parse(date)))?.takeIf { Api.stale.value == null }?.let(::parseJournal)
        ?.filter { it.date == date && it.kind == kind }?.map { Api.deleteJournal(ctx, it.id) }?.all { it } ?: false
    @Composable fun switches(rows: List<Triple<String, String, ImageVector>>) = rows.forEach { (kind, label, icon) ->
        val e = es.firstOrNull { it.kind == kind }
        WholeDayRow(label, kind, icon, e != null, { on -> run(kind) { if (on) Api.addJournal(ctx, date, kind) != null else remove(kind) } }, fails[kind] ?: 0)
    }
    val doses = es.filter { it.kind == "medication" }.sortedBy { it.value }
    var editing by remember { mutableStateOf<Entry?>(null) }
    var adding by remember { mutableStateOf(false) }
    editing?.let { d ->
        TimePickDialog(d.value ?: medTime, { editing = null }) { t ->
            editing = null
            // Add before delete so a failed write never loses the dose.
            if (t != d.value) run { Api.addJournal(ctx, date, "medication", t) != null && Api.deleteJournal(ctx, d.id) }
        }
    }
    if (adding) {
        val second = runCatching { LocalTime.parse(doses.first().value).plusHours(4).toString() }.getOrDefault(medTime)
        TimePickDialog(second, { adding = false }) { t -> adding = false; run { Api.addJournal(ctx, date, "medication", t) != null } }
    }

    // A day's rating is its latest `rate_*` sample (`/mind`), or the dot just tapped.
    val mind by produceState<JsonObject?>(null) { value = (Api.mind(ctx, journalDays(LocalDate.parse(date)))?.get("days") as? JsonArray)?.mapNotNull { it.obj() }?.firstOrNull { it["date"].str() == date } }
    val picked = remember { mutableStateMapOf<String, Int>() }
    fun shown(k: String) = (picked[k] ?: mind?.get(k).num()?.roundToInt())?.takeIf { it <= 5 }
    fun rate(k: String, tapped: Int) {
        val v = if (tapped == shown(k)) 9 else tapped // a tap on the chosen dot clears it: 9, as the mood scales; the latest sample wins
        // An earlier day: 21:00; [storeRating] moves it past what the day already holds.
        val at = if (date == LocalDate.now().toString()) System.currentTimeMillis() / 1000 * 1000 else LocalDate.parse(date).atTime(21, 0).atZone(ZoneId.systemDefault()).toEpochSecond() * 1000
        picked[k] = v
        writeScope.launch {
            var ts = at
            inOrder({ ts = storeRating(ctx, "rate_$k", v.toDouble(), at, DaySpan(LocalDate.parse(date))) }) { pushSample(ctx, "rate_$k", v.toDouble(), ts) }
        }
    }
    val bp = es.firstOrNull { it.kind == "bp" }?.value.orEmpty()
    var sys by remember { mutableStateOf(bp.substringBefore('/', "")) }
    var dia by remember { mutableStateOf(bp.substringAfter('/', "")) }
    var note by remember { mutableStateOf(es.firstOrNull { it.kind == "note" }?.note.orEmpty()) }
    val saved = remember { mutableMapOf("bp" to bp, "note" to note) }
    fun save(kind: String, text: String) {
        if (saved[kind] == text || (kind == "bp" && text.isNotEmpty() && !bpOk(text))) return
        saved[kind] = text
        run {
            when {
                text.isEmpty() -> remove(kind)
                kind == "bp" -> Api.addJournal(ctx, date, "bp", text) != null
                else -> Api.addJournal(ctx, date, "note", note = text) != null
            }.also { if (!it) saved.remove(kind) } // so closing the sheet tries once more
        }
    }
    val bpText = if (sys.isEmpty() && dia.isEmpty()) "" else "$sys/$dia"
    val noteText = note.trim()
    LaunchedEffect(bpText) { delay(1200); save("bp", bpText) }
    LaunchedEffect(noteText) { delay(1200); save("note", noteText) }
    val bpNow by rememberUpdatedState(bpText)
    val noteNow by rememberUpdatedState(noteText)
    DisposableEffect(Unit) { onDispose { save("bp", bpNow); save("note", noteNow) } }

    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        SectionTitle("The whole day", "no time needed")
        Group {
            val shownKinds = asked(es, ctx.hiddenTiles)
            switches(QUESTIONS.filter { it.first in shownKinds })
            WholeDayRow("Medication", "medication", Icons.Rounded.Medication, doses.isNotEmpty(), { on ->
                run("medication") { if (on) Api.addJournal(ctx, date, "medication", medTime) != null else remove("medication") }
            }, fails["medication"] ?: 0)
            doses.forEachIndexed { i, d ->
                GroupRow(if (i == 0) "Dose" else if (i == 1) "Second dose" else "Dose ${i + 1}", lead = { Spacer(Modifier.width(40.dp)) }, trailing = {
                    if (i > 0) IconButton({ haptic.tick(); run { Api.deleteJournal(ctx, d.id) } }) { Icon(Icons.Rounded.Close, "Remove dose at ${clock(d.value.orEmpty())}", tint = c.secondaryLabel, modifier = Modifier.size(18.dp)) }
                    TextButton({ editing = d }) { Text(clock(d.value.orEmpty()), style = AppType.headline) }
                })
            }
            if (doses.size == 1) GroupRow("Add a second dose", lead = { Spacer(Modifier.width(40.dp)) }, trailing = { Icon(Icons.Rounded.Add, null, tint = c.tint) }) { adding = true }
            WholeDayRow("Blood pressure", "bp", Icons.Rounded.MonitorHeart) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NumField(sys, "SYS") { sys = it }
                    Text(" / ", style = AppType.body, color = c.secondaryLabel)
                    NumField(dia, "DIA") { dia = it }
                }
                if (bpText.isNotEmpty() && !bpOk(bpText)) Text("Enter both numbers, for example 120 / 80.", style = AppType.footnote, color = c.error, modifier = Modifier.padding(top = AppSpace.xs))
            }
            WholeDayRow("A note", "note", Icons.Rounded.Edit) {
                Box {
                    if (note.isEmpty()) Text("Anything else about the day", style = AppType.body, color = c.secondaryLabel)
                    BasicTextField(
                        note, { note = it.take(200) }, textStyle = AppType.body.copy(color = c.label),
                        cursorBrush = SolidColor(c.tint), modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Note about the day" },
                    )
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        SectionTitle("The day took")
        Group { switches(LOAD) }
    }
    if (!medStarted.isNullOrEmpty() && doses.isNotEmpty()) Section(if (date == LocalDate.now().toString()) "Medication today" else "Medication yesterday") {
        Column(Modifier.padding(AppSpace.l)) {
            StopSlider("Focus", "low to sharp", shown("focus")) { rate("focus", it) }
            StopSlider("Appetite", "none to hungry", shown("appetite")) { rate("appetite", it) }
            StopSlider("Evening crash", "none to strong", shown("crash")) { rate("crash", it) }
        }
    }
    Text("Saved as you go.", style = AppType.footnote, color = c.secondaryLabel, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

@Composable
internal fun NumField(value: String, placeholder: String, onChange: (String) -> Unit) {
    val c = AppTheme.colors
    BasicTextField(
        value, { onChange(it.filter(Char::isDigit).take(3)) }, singleLine = true,
        textStyle = AppType.body.copy(color = c.label, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(c.tint), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.semantics { contentDescription = if (placeholder == "SYS") "Systolic, upper number" else "Diastolic, lower number" }.width(52.dp).clip(AppShape.small).background(c.secondaryLabel.copy(alpha = 0.12f)).padding(vertical = AppSpace.s),
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.Center) {
                if (value.isEmpty()) Text(placeholder, style = AppType.body, color = c.secondaryLabel)
                inner()
            }
        },
    )
}

/** One row of "The whole day": [icon], [label], a button that opens one line of why, then a switch when [checked] is set (the whole row flips it; it goes back when [fails] grows), or [below] for what needs the full width. */
@Composable
internal fun WholeDayRow(label: String, kind: String, icon: ImageVector, checked: Boolean? = null, onCheck: (Boolean) -> Unit = {}, fails: Int = 0, below: @Composable ColumnScope.() -> Unit = {}) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    var on by remember(checked, fails) { mutableStateOf(checked) } // flips at once; the journal re-keys it after the reload
    var why by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().then(on?.let { v -> Modifier.toggleable(v, role = Role.Switch) { haptic.tick(); on = it; onCheck(it) } } ?: Modifier)
            .heightIn(min = 64.dp).padding(horizontal = AppSpace.l, vertical = AppSpace.s),
        horizontalArrangement = Arrangement.spacedBy(AppSpace.m), verticalAlignment = Alignment.CenterVertically,
    ) {
        LeadIcon(icon)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = AppType.body, modifier = Modifier.weight(1f))
                IconButton({ why = !why }) { Icon(Icons.Outlined.Info, "Why: $label", tint = c.secondaryLabel, modifier = Modifier.size(20.dp)) }
                on?.let { AppSwitch(it) }
            }
            AnimatedVisibility(why) { Text(WHY[kind].orEmpty(), style = AppType.footnote, color = c.secondaryLabel, modifier = Modifier.padding(bottom = AppSpace.xs)) }
            below()
        }
    }
}

// Same words as backend notify.LOGGED, so the card and the notification read alike.
private val BECAUSE_WORDS = mapOf(
    "alcohol" to "alcohol", "workout" to "a workout", "sick" to "feeling unwell", "travel" to "travel",
    "stress" to "stress", "late_meal" to "a late meal", "caffeine_late" to "late coffee",
)

/** `because.<day>` entries of /today (backend `notify.because`). */
private fun becauseEntries(d: JsonObject, day: String): List<JsonObject> = (d["because"].obj()?.get(day) as? JsonArray).orEmpty().mapNotNull { it.obj() }

/** Backend `_because_line` tail for a strong effect `{metric, delta}`. */
private fun effectTail(e: JsonObject): String {
    val delta = e["delta"].num() ?: 0.0
    val n = abs(delta).roundToInt()
    return if (e["metric"].str() == "bed_start") "you fall asleep about $n min ${if (delta > 0) "later" else "earlier"}"
    else "your sleep score is about $n points ${if (delta > 0) "higher" else "lower"}"
}

/** One Tonight line for a `because.today` entry; null for a kind with no wording. */
private fun tonightLine(b: JsonObject): String? {
    val what = BECAUSE_WORDS[b["kind"].str()] ?: return null
    val e = b["effect"].obj()
    val n = b["n_with"].num()?.roundToInt() ?: 0
    // `need` is the nights still missing, so the total is n_with + need.
    return when {
        e != null -> "After $what ${effectTail(e)}. (${e["n_with"].num()?.roundToInt() ?: n} nights)"
        b["status"].str() == "learning" -> "${what.replaceFirstChar { it.uppercase() }} today. Still learning what it does to your nights ($n of ${n + (b["need"].num()?.roundToInt() ?: 0)})."
        else -> "${what.replaceFirstChar { it.uppercase() }} today. No clear effect on your nights so far."
    }
}

/** Tonight's bedtime plan (backend `tonight.plan`; times are minutes after noon), the one emphasised card. Tap opens the Sleep tab, the chevron the reasons. */
@Composable
private fun TonightCard(p: JsonObject, bedtime: JsonObject?, settle: Double?, whatIf: JsonObject?, because: List<String>) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    fun noon(m: Double?) = clock(LocalTime.NOON.plusMinutes((m ?: 0.0).roundToInt().toLong()))
    val extra = p["extra_min"].num()?.roundToInt() ?: 0
    val base = duration((p["sleep_min"].num()?.roundToInt() ?: 0) - extra)
    val alarm = noon(p["wake_min"].num())
    val foot = when (p["window"].str()) {
        "later" -> bedtime?.get("start_min").num()?.let { "Your best nights start around ${noon(it)} — a little earlier tonight clears debt." }
        "earlier" -> "Later than your best window; tonight's debt share keeps it short."
        else -> null
    }
    // What-if (backend `tonight.what_if`): next-day readiness after rest / hard days in the user's own history.
    val rest = whatIf?.get("rest").obj()
    val train = whatIf?.get("train").obj()
    val rf = rest?.get("full").obj()
    val tf = train?.get("full").obj()
    var more by rememberSaveable { mutableStateOf(false) }
    InsetCard(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open Sleep") { ctx.openLink("sleep") }.padding(AppSpace.l),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.m),
        ) {
            Icon(Icons.Rounded.Bedtime, null)
            Column(Modifier.weight(1f)) {
                Text("Tonight", style = AppType.footnote)
                Text(buildAnnotatedString { append("In bed by "); append(circa(noon(p["in_bed_by_min"].num()))) }, style = AppType.title)
                Text(if (extra > 0) "$base + ${duration(extra)} catch-up before your $alarm alarm" else "$base before your $alarm alarm", style = AppType.subhead)
            }
            if (settle != null || because.isNotEmpty() || (rf != null && tf != null) || foot != null) IconButton({ haptic.tick(); more = !more }) { ExpandChevron(more) }
        }
        AnimatedVisibility(more) {
            Column(Modifier.fillMaxWidth().padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                if (settle != null) Text("Your body usually starts to settle around ${noon(settle)}.", style = AppType.subhead)
                because.forEach { Text(it, style = AppType.subhead) }
                if (rf != null && tf != null) {
                    WhatIf(rf, tf)
                    Text("Tomorrow's readiness after ${rf["n"].num()?.roundToInt()} rest days and ${tf["n"].num()?.roundToInt()} hard days like this.", style = AppType.subhead)
                    val short = listOfNotNull(
                        rest?.get("short").obj()?.get("median").num()?.let { "${it.roundToInt()} on rest days" },
                        train?.get("short").obj()?.get("median").num()?.let { "${it.roundToInt()} on hard days" },
                    )
                    if (short.isNotEmpty()) Text("After a short night it is usually ${join(short)}.", style = AppType.footnote)
                }
                if (foot != null) Text(foot, style = AppType.footnote)
            }
        }
    }
}

/** Tomorrow's readiness after a [rest] day and after a hard one ([train]), each `{median, lo, hi}`: two lines on one scale, thick from lo to hi, the dot the median. */
@Composable
internal fun WhatIf(rest: JsonObject, train: JsonObject) {
    val rows = listOf("Rest" to rest, "Train" to train).map { (name, b) ->
        val median = b["median"].num() ?: 0.0
        Triple(name, median, (b["lo"].num() ?: median)..(b["hi"].num() ?: median))
    }
    val hi = ceil(rows.maxOf { it.third.endInclusive } / 10).toInt() * 10
    val lo = minOf(hi - 10, floor(rows.minOf { it.third.start } / 10).toInt() * 10)
    fun x(v: Double) = ((v - lo) / (hi - lo)).toFloat()
    val said = rows.joinToString(" ") { (name, _, r) -> "${if (name == "Rest") "After rest, readiness is usually" else "After training,"} ${rangeText(r)}." }
    Text(said, style = AppType.headline, modifier = Modifier.padding(top = AppSpace.s).clearAndSetSemantics {}) // the chart says it
    // The kit draws on the card's tone, and this card has another.
    Box(Modifier.clip(AppShape.small).background(AppTheme.colors.card).padding(AppSpace.m)) {
        Plot(
            said.replace("–", " to "),
            rows.map { (name, median, r) ->
                Panel(20.dp, Scale(left = listOf(YLabel(0.5, name)), under = false)) { rail(listOf(Mark(x(median), whole(median))), thick = x(r.start)..x(r.endInclusive)) }
            },
            (lo..hi step 10).map { Tick(x(it.toDouble()), "$it") },
        )
    }
}

/** Time picker dialog in the device's 12/24 h format; [onPick] gets "HH:MM". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimePickDialog(initial: String, onDismiss: () -> Unit, onTurnOff: (() -> Unit)? = null, onPick: (String) -> Unit) {
    val t = runCatching { LocalTime.parse(initial) }.getOrDefault(LocalTime.of(8, 0))
    val state = rememberTimePickerState(t.hour, t.minute, is24Hour = android.text.format.DateFormat.is24HourFormat(LocalContext.current))
    AlertDialog(properties = GlassDialog,
        onDismissRequest = onDismiss,
        confirmButton = { TextButton({ onPick("%02d:%02d".format(Locale.ROOT, state.hour, state.minute)) }) { Text("Done") } },
        dismissButton = {
            Row {
                if (onTurnOff != null) TextButton(onTurnOff) { Text("Turn off") }
                TextButton(onDismiss) { Text("Cancel") }
            }
        },
        text = { TimePicker(state) },
    )
}

// Wording mirrors backend/app/notify.py (_strain, LOGGED): says "may", never names an illness.
private val LOGGED = mapOf(
    "alcohol" to "alcohol", "workout" to "a workout", "sick" to "feeling unwell", "travel" to "travel",
    "stress" to "stress", "late_meal" to "a late meal",
)

private fun join(parts: List<String>) = if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(", ") + " and " + parts.last()

private fun flagLine(k: String, delta: Double?, usual: Double?): String? = when (k) {
    "rhr" -> "Resting heart rate +${(delta ?: 0.0).roundToInt()} bpm above your usual"
    "hrv" -> if (delta != null && usual != null && usual > 0) "HRV ${(-100 * delta / usual).roundToInt()} % below your usual" else "HRV lower than usual"
    "awake" -> "Woke ${(delta ?: 0.0).roundToInt()} min more than usual"
    "recovery" -> "Heart rate settled late in the night"
    "spo2" -> "Blood oxygen dipped lower than usual"
    "temp" -> if (delta != null) "Skin temperature +${"%.1f".format(delta)} °C above your usual" else "Skin temperature higher than usual"
    else -> null
}

/** "How this works" for [temp], `/today.temp`: compared once its usual is known, else why it is not. */
internal fun bodyHow(temp: JsonObject?): String {
    val hint = "This is a hint that your body may be under strain, not a prediction."
    if (temp?.get("status").str() == "ok")
        return "Last night's resting heart rate, HRV, skin temperature, time awake and overnight recovery are compared with your own last 14 nights. $hint"
    val list = "Last night's resting heart rate, HRV, time awake and overnight recovery are compared with your own last 14 nights."
    val why = if (temp == null) "There is no skin temperature for last night."
    else "Skin temperature joins once your usual is known (${temp["nights"].num()?.roundToInt() ?: 0} of ${temp["need"].num()?.roundToInt() ?: 7} nights)."
    return "$list $why $hint"
}

/** Drawn only when raised (elevated or high); [lastTime] goes inside the same card, under a hairline. */
@Composable
private fun BodySignals(s: JsonObject, temp: JsonObject?, lastTime: JsonObject?, onNote: suspend (String) -> Boolean) {
    val c = AppTheme.colors
    var how by remember { mutableStateOf(false) }
    val nights = s["nights"].num()?.roundToInt() ?: 0
    val level = listOf("calm", "elevated", "high").indexOf(s["level"].str())
    Section("Body signals") {
            Column(Modifier.fillMaxWidth().clickable { how = !how }.padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                val steps = listOf(c.signalCalm, c.signalElevated, c.signalHigh)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                    steps.forEachIndexed { i, col ->
                        Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(50)).background(if (i <= level) col else c.emptySegment))
                    }
                    Text(
                        listOf("Calm", "Elevated", "High")[level], style = AppType.footnote, fontWeight = FontWeight.SemiBold,
                        color = c.label, modifier = Modifier.padding(start = AppSpace.s),
                    )
                    ExpandChevron(how)
                }
                Text(listOf("Your body looks like itself.", "Some signs of strain.", "Clear signs of strain.")[level], style = AppType.headline)
                val deltas = s["deltas"].obj()
                val usual = s["usual"].obj()
                s["flags"].obj()?.keys?.mapNotNull { flagLine(it, deltas?.get(it).num(), usual?.get(it).num()) }?.forEach {
                    Text(it, style = AppType.subhead)
                }
                val logged = (s["explain"] as? JsonArray)?.mapNotNull { LOGGED[it.str()] }.orEmpty()
                if (level > 0 && logged.isNotEmpty()) Text("You logged ${join(logged)} yesterday, which can cause this.", style = AppType.subhead, color = c.secondaryLabel)
                Text("Based on $nights nights. Not medical advice.", style = AppType.footnote, color = c.secondaryLabel)
            }
            AnimatedVisibility(how) {
                Column {
                    Hairline(Modifier.padding(start = AppSpace.l))
                    Column(Modifier.padding(horizontal = AppSpace.l, vertical = AppSpace.m)) {
                        Text("How this works", style = AppType.headline)
                        Text(
                            bodyHow(temp),
                            style = AppType.subhead, modifier = Modifier.padding(top = AppSpace.xs),
                        )
                    }
                }
            }
            lastTime?.let {
                Hairline(Modifier.padding(start = AppSpace.l))
                LastTimeCard(it, onNote)
            }
    }
}

/** "1 night", "2 nights", "1.5 nights" (a median). */
internal fun nightsText(v: Double) = if (v == 1.0) "1 night" else "${if (v % 1 == 0.0) v.roundToInt().toString() else v.toString()} nights"

/** `/today.last_time`, drawn inside the Body signals card: how long the raised nights after an event (or a run with no event) lasted before, plus the user's note to themselves. */
@Composable
private fun LastTimeCard(lt: JsonObject, onNote: suspend (String) -> Boolean) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    var editing by remember { mutableStateOf(false) }
    val why = lt["why"].str()
    val n = lt["nights"].num()?.roundToInt() ?: 0
    val before = lt["before"].obj()
    val was = before?.get("nights").num()?.roundToInt()
    val first = runCatching { LocalDate.parse(before?.get("first").str()) }.getOrNull()
    val usual = lt["price"].obj()?.takeIf { it["status"].str() == "ok" }?.get("nights").num()
    val expect = if (why == "closed") 0 else kotlin.math.ceil(usual ?: was?.toDouble() ?: 0.0).toInt()
    val after = "After " + join((lt["kinds"] as? JsonArray)?.mapNotNull { LOGGED[it.str()] }.orEmpty().ifEmpty { listOf("what you logged") })
    val dm = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    val note = lt["note"].str()
    Column(Modifier.fillMaxWidth().padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
        @Composable fun nights() { if (n > 0 || expect > 0 || usual != null) RaisedNights(n, expect, usual, was) }
        when (why) {
            "event" -> {
                Text(after, style = AppType.headline)
                nights()
                // The first night's flagged inputs.
                val usualBy = lt["usual"].obj()
                lt["deltas"].obj()?.mapNotNull { (k, v) -> flagLine(k, v.num(), usualBy?.get(k).num()) }?.forEach { Text(it, style = AppType.subhead) }
                if (first != null && was != null) Text(
                    "Last time (${first.format(dm)}): " + if (was == 0) "no raised nights." else "back to usual after ${nightsText(was.toDouble())}.", style = AppType.subhead,
                )
            }
            "closed" -> {
                Text("Back in your usual range.", style = AppType.headline)
                nights()
                val on = runCatching { " on " + LocalDate.parse(lt["last"].str()).format(DateTimeFormatter.ofPattern("EEEE", Locale.getDefault())) }.getOrDefault("")
                Text("$after$on: ${nightsText(n.toDouble())}.", style = AppType.subhead)
            }
            else -> {
                Text(if (before == null) "Several nights in a row." else "This has happened before.", style = AppType.headline)
                nights()
                if (first != null && was != null) {
                    val end = first.plusDays(was - 1L)
                    val range = first.format(if (first.month == end.month) DateTimeFormatter.ofPattern("d") else dm) + " to " + end.format(dm)
                    Text("Last time your signals ran high ($range), it lasted ${nightsText(was.toDouble())}.", style = AppType.subhead)
                }
            }
        }
        if (note != null) {
            Text(note, style = AppType.subhead, modifier = Modifier.padding(top = AppSpace.xs))
            Text("You wrote this last time.", style = AppType.footnote, color = c.secondaryLabel)
        }
        TintButton(if (note == null) "Leave a note for next time" else "Edit note", Modifier.padding(top = AppSpace.xs)) { haptic.tick(); editing = true }
    }
    if (editing) NoteDialog(note, { editing = false }, onNote)
}

/** The 280-character note dialog; [onNote] gets the trimmed text (empty removes the note) and says whether it was saved: only then the dialog closes. */
@Composable
internal fun NoteDialog(note: String?, onDismiss: () -> Unit, onNote: suspend (String) -> Boolean) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    // Cursor after the existing text, so an edit continues it.
    var field by remember { mutableStateOf(TextFieldValue(note.orEmpty(), TextRange(note.orEmpty().length))) }
    val text = field.text
    var saving by remember { mutableStateOf(false) }
    AlertDialog(properties = GlassDialog,
        onDismissRequest = { if (!saving) onDismiss() }, containerColor = c.card, titleContentColor = c.label, textContentColor = c.label,
        title = { Text("Note for next time", style = AppType.title) },
        confirmButton = {
            TextButton({
                haptic.tick(); saving = true
                writeScope.launch { inOrder { if (onNote(text.trim())) onDismiss() else saving = false } }
            }, enabled = !saving) { Text(if (saving) "Saving" else "Save") }
        },
        dismissButton = { TextButton({ haptic.tick(); onDismiss() }) { Text("Cancel", color = c.tint) } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                Box(Modifier.fillMaxWidth().clip(AppShape.small).background(c.secondaryLabel.copy(alpha = 0.12f)).padding(AppSpace.m)) {
                    if (text.isEmpty()) Text("What helped, what you would do differently", style = AppType.body, color = c.secondaryLabel)
                    BasicTextField(
                        field, { field = if (it.text.length > 280) it.copy(text = it.text.take(280)) else it }, textStyle = AppType.body.copy(color = c.label),
                        cursorBrush = SolidColor(c.tint), modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp).semantics { contentDescription = "Note for next time" },
                    )
                }
                Text("${text.length}/280", style = AppType.footnote, color = c.secondaryLabel)
            }
        },
    )
}

internal val FEELINGS = listOf("overstimulated", "numb", "anxious", "irritable", "focused", "foggy")

/** Each feeling's icon: the six offered, then the old four, no longer offered but held by earlier days. */
internal val FEELING_ICONS = mapOf(
    "overstimulated" to Icons.Rounded.GraphicEq, "numb" to Icons.Rounded.AcUnit, "anxious" to Icons.Rounded.Air,
    "irritable" to Icons.Rounded.LocalFireDepartment, "focused" to Icons.Rounded.TrackChanges, "foggy" to Icons.Rounded.Cloud,
    "tired" to Icons.Rounded.Bedtime, "flat" to Icons.Rounded.HorizontalRule, "wired" to Icons.Rounded.Bolt, "good" to Icons.Rounded.WbSunny,
)

/** The reply card (`now_<key>` note) a scale tap opens: Energy 1-2 tired, Energy 5 wired, Mood 1-2 low; else none. */
internal fun replyFor(scale: String, v: Int) = when {
    scale == "energy" && v <= 2 -> "tired"
    scale == "energy" && v == 5 -> "wired"
    scale == "mood" && v <= 2 -> "low"
    else -> null
}

/**
 * A scale of five stops, 1..5, from one of [ends] to the other; the handle is the notch. [value] null = nothing chosen: an empty track without a handle.
 * [onPick] gets the stop on release; the clear button gives it [value] again, which takes the choice back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StopSlider(name: String, ends: String, value: Int?, onPick: (Int) -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    var picks by remember { mutableIntStateOf(0) } // a pick that was not taken puts the handle back
    val state = remember(value, picks) { SliderState((value ?: 3).toFloat(), 3, 1f..5f) }
    fun at() = state.value.roundToInt()
    val shown = if (value != null || state.isDragging || at() != 3) at() else null
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(name) }
                if (shown != null) withStyle(SpanStyle(color = c.secondaryLabel)) { append(" · $shown of 5") }
            },
            style = AppType.subhead, modifier = Modifier.weight(1f),
        )
        Text(ends, style = AppType.footnote, color = c.secondaryLabel)
        if (value != null) IconButton({ haptic.tick(); onPick(value) }) { Icon(Icons.Rounded.Close, "Clear $name", tint = c.secondaryLabel, modifier = Modifier.size(18.dp)) }
    }
    val idle = SliderDefaults.colors()
    val colors = if (shown != null) idle else SliderDefaults.colors(activeTrackColor = idle.inactiveTrackColor, activeTickColor = idle.inactiveTickColor)
    Slider(
        state, { state.value = it }, Modifier.semantics { contentDescription = "$name, $ends"; stateDescription = if (shown != null) "$shown of 5" else "Not set" },
        onValueChangeFinished = { picks++; if (at() != value) { haptic.tick(); onPick(at()) } },
        thumb = {
            Box(Modifier.size(4.dp, 36.dp), contentAlignment = Alignment.Center) {
                // Unset: the stop the track leaves out under its handle.
                if (shown != null) Notch(Modifier.size(2.dp, 36.dp)) else Box(Modifier.size(4.dp).background(idle.inactiveTickColor, CircleShape))
            }
        },
        track = { SliderDefaults.Track(it, colors = colors, drawStopIndicator = null, thumbTrackGapSize = if (shown != null) 6.dp else 0.dp) },
    )
}

/** The "I had" chips in order: kind (`moment_<kind>`, or "dose" = a medication journal row), label, icon. Settings › Today and logging hides any of them. */
internal val INTAKES = listOf(
    Triple("coffee", "Coffee", Icons.Rounded.Coffee), Triple("alcohol", "Alcohol", Icons.Rounded.WineBar),
    Triple("meal", "Meal", Icons.Rounded.Restaurant), Triple("dose", "Dose", Icons.Rounded.Medication),
    Triple("snack", "Snack", Icons.Rounded.Cookie), Triple("energy", "Energy drink", Icons.Rounded.ElectricBolt),
    Triple("nicotine", "Nicotine", Icons.Rounded.SmokingRooms), Triple("nap", "Nap", Icons.Rounded.Hotel),
)

internal fun intakeLabel(kind: String) = INTAKES.firstOrNull { it.first == kind }?.second ?: kind.replaceFirstChar { it.uppercase() }

/** After a feeling tap: what the ring and the log say right now (`/today.drive`, `/today.now`), your own note for this feeling, Breathe. */
@Composable
internal fun NowCard(feeling: String, d: JsonObject, onNote: suspend (String) -> Boolean, onBreathe: () -> Unit, onClose: () -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    var editing by remember { mutableStateOf(false) }
    val drive = d["drive"].obj()
    val now = d["now"].obj()
    val note = now?.get("notes").obj()?.get(feeling).str()
    val awakeH = drive?.let { ((it["as_of"].num() ?: return@let null) - (it["wake"].num() ?: return@let null)) / 3600 }?.toInt()?.takeIf { it >= 1 }
    val facts = listOfNotNull(
        drive?.get("sleep_min").num()?.roundToInt()?.takeIf { it > 0 }?.let { "${duration(it)} of sleep" },
        awakeH?.let { "awake $it h" },
        now?.get("dose").str()?.let { "dose at ${clock(it)}" + (now?.get("dose_end").str()?.let { e -> ", active until about ${clock(e)}" } ?: "") },
        now?.get("still_h").num()?.roundToInt()?.takeIf { it >= 1 }?.let { "no walk for $it h" },
    ).joinToString(" · ")
    InsetCard {
        Column(Modifier.fillMaxWidth().padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            if (facts.isNotEmpty()) Text(facts, style = AppType.subhead, color = c.secondaryLabel)
            Text(if (note != null) "Last time you wrote: $note" else "What would help right now? Leave yourself a note for next time.", style = AppType.subhead)
            Row(Modifier.padding(top = AppSpace.xs), horizontalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                TintButton(if (note == null) "Leave a note" else "Edit note", Modifier.weight(1f)) { haptic.tick(); editing = true }
                TintButton("Breathe", Modifier.weight(1f)) { haptic.tick(); onBreathe() }
            }
            // Dismissing the card is not an action on it: quiet text under the two buttons.
            Text(
                "Close", style = AppType.body, color = c.tint,
                modifier = Modifier.align(Alignment.CenterHorizontally).clip(AppShape.small).clickable(role = Role.Button) { haptic.tick(); onClose() }
                    .padding(horizontal = AppSpace.m, vertical = AppSpace.s),
            )
        }
    }
    if (editing) NoteDialog(note, { editing = false }, onNote)
}

/** Hold my place: where in last night's podcast or audiobook sleep began. "Jump there" only while the player still holds that item. */
@Composable
private fun HoldCard(h: Hold, onDismiss: () -> Unit) {
    val c = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val ctx = LocalContext.current
    val pm = ctx.packageManager
    val app = remember(h.pkg) { runCatching { pm.getApplicationLabel(pm.getApplicationInfo(h.pkg, 0)).toString() }.getOrNull() }
    val launch = remember(h.pkg) { pm.getLaunchIntentForPackage(h.pkg) }
    val live = PlaybackListener.controllers.firstOrNull { it.packageName == h.pkg && it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) == h.title }
    val where = if (h.at < 60_000) "right at the start" else "about ${duration((h.at / 60_000).toInt())} in"
    val ranOn = (h.ranOn / 60_000).toInt()
    InsetCard {
        Column(Modifier.fillMaxWidth().padding(start = AppSpace.l, bottom = AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Tape(h, "A ${duration((h.duration / 60_000).toInt())} item: you fell asleep $where." + if (ranOn > 0) " It played on for ${duration(ranOn)}." else "", Modifier.weight(1f))
                Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { haptic.tick(); onDismiss() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Close, "Dismiss", tint = c.secondaryLabel, modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.padding(end = AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) {
                if (h.title.isNotEmpty()) Text(h.title, style = AppType.headline, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("You fell asleep $where.", style = AppType.subhead)
                if (ranOn > 0) Text("It played on for ${duration(ranOn)}.", style = AppType.footnote, color = c.secondaryLabel)
                if (live != null) TintButton("Jump there", Modifier.padding(top = AppSpace.xs)) { haptic.tick(); live.transportControls.seekTo(h.at) }
                if (launch != null) TintButton("Open ${app ?: "player"}", Modifier.padding(top = AppSpace.xs)) { haptic.tick(); runCatching { ctx.startActivity(launch) } }
            }
        }
    }
}

/** The tape: the item as a bar, filled to the bookmark notch; the stretch that played after sleep began is hatched. The time into the item stands under the notch. */
@Composable
internal fun Tape(h: Hold, describe: String, modifier: Modifier) {
    val c = AppTheme.colors
    val time = rememberTextMeasurer().measure(duration((h.at / 60_000).toInt()), MaterialTheme.typography.labelMedium.copy(color = c.label))
    val line = 28.dp
    Canvas(modifier.height(line + with(LocalDensity.current) { time.size.height.toDp() }).semantics { contentDescription = describe }) {
        val bar = 10.dp.toPx()
        val top = (line.toPx() - bar) / 2
        val notch = size.width * h.at / h.duration
        val until = size.width * h.until / h.duration
        clipPath(Path().apply { addRoundRect(RoundRect(0f, top, size.width, top + bar, CornerRadius(bar / 2))) }) {
            drawRect(c.emptySegment)
            drawRect(c.tint, size = Size(notch, line.toPx()))
            clipRect(left = notch, right = maxOf(until, notch)) {
                val step = 5.dp.toPx()
                var x = notch - bar
                while (x < until) { drawLine(c.secondaryLabel, Offset(x, top + bar), Offset(x + bar, top), 1.5.dp.toPx()); x += step }
            }
        }
        drawLine(c.tint, Offset(notch, 2.dp.toPx()), Offset(notch, line.toPx() - 2.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
        drawText(time, topLeft = Offset((notch - time.size.width / 2).coerceIn(0f, maxOf(0f, size.width - time.size.width)), line.toPx()))
    }
}

/** "Raised for 2 nights, usually 3", else against the last time; [usual] is a median, so it may be 1.5. */
internal fun raisedText(nights: Int, usual: Double?, last: Int?): String = (if (nights > 0) "Raised for ${nightsText(nights.toDouble())}" else "No raised nights so far") +
    if (usual != null) ", usually ${if (usual == 0.0) "none" else nightsText(usual).substringBefore(' ')}" else if (last != null) ", last time ${if (last == 0) "none" else last}" else ""

/** [raisedText] over a numbered cell per night: filled = raised, outlined = the rest of what it took before ([expect]). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RaisedNights(nights: Int, expect: Int, usual: Double?, last: Int?) {
    val c = AppTheme.colors
    Text(raisedText(nights, usual, last), style = AppType.subhead)
    FlowRow(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(AppSpace.xs), verticalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
        for (i in 1..maxOf(nights, expect)) {
            val raised = i <= nights
            Box(
                Modifier.size(28.dp).then(if (raised) Modifier.background(c.tint, RoundedCornerShape(4.dp)) else Modifier.border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))),
                contentAlignment = Alignment.Center,
            ) { Text("$i", style = AppType.tab, color = if (raised) c.onTint else c.secondaryLabel) }
        }
    }
}
