package com.nsheremet.circa.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.nsheremet.circa.Prefs.lastSyncMs
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Heart, Stress and Mind under one tab titled "Body"; each screen keeps its own loading. [link] ("heart" or "stress", from Today) opens that segment on today. */
@Composable
fun BodyScreen(backend: Boolean?, date: LocalDate = LocalDate.now(), onDate: (LocalDate) -> Unit = {}, link: String? = null, onLinkHandled: () -> Unit = {}) {
    var seg by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(link) { if (link != null) { seg = if (link == "stress") 1 else 0; onDate(LocalDate.now()); onLinkHandled() } }
    val header = @Composable { Segmented(listOf("Heart", "Stress", "Mind"), seg) { seg = it } }
    when (seg) {
        0 -> HeartScreen(backend, date, onDate, header)
        1 -> StressScreen(backend, date, onDate, header)
        else -> MindScreen(backend, header)
    }
}

/** The answers of [calls], asked side by side; for one that did not come the page keeps what it has ([old]). */
internal suspend fun answers(old: List<JsonElement?>?, vararg calls: suspend () -> JsonElement?): List<JsonElement?> = coroutineScope {
    calls.map { async { it() } }.awaitAll().mapIndexed { i, answer -> answer ?: old?.get(i) }
}

/** The start of [date] here, in epoch seconds. The next one is 23 or 25 hours later when the clocks change. */
internal fun midnight(date: LocalDate): Double = date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond().toDouble()

/** "Tuesday 22 December · synced 19:32"; the sync, or the day of it ("synced 21 Dec"), only when that is more than an hour before [now]. */
internal fun bodySubtitle(ctx: Context, date: LocalDate, now: Long = System.currentTimeMillis()): String {
    fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
    val synced = ctx.lastSyncMs.takeIf { it > 0 && now - it > 3_600_000 }?.let {
        " · synced " + if (day(it) == day(now)) clock(it / 1000.0) else day(it).format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
    }.orEmpty()
    return date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())) + synced
}

/** The state of one [Opening] in a list where only one row is open at a time: [open] holds the [key] of that row. */
internal class OneOpen(private val open: MutableState<Double?>, private val key: Double) : MutableState<Boolean> {
    override var value: Boolean
        get() = open.value == key
        set(on) { open.value = if (on) key else null }
    override fun component1() = value
    override fun component2(): (Boolean) -> Unit = { value = it }
}

/** The title of a card that has nothing to open; it stands where the title of an [Opening] does. */
@Composable
internal fun CardTitle(title: String) =
    Text(title, Modifier.padding(start = AppSpace.l, top = AppSpace.l, end = AppSpace.l).semantics { heading() }, style = AppType.headline)

/** The value of [t] on [date], and where the 14 values up to then usually fall ([today] false: up to the day before). */
internal fun usualOn(t: Trend?, date: LocalDate, today: Boolean = true): Pair<Double?, ClosedFloatingPointRange<Double>?> {
    val x = (date.toEpochDay() - (t ?: return null to null).first.toEpochDay()).toDouble()
    // Rounded as shown, so that the word never disagrees with the figures beside it.
    val upTo = t.value.filter { it.first <= x }.map { it.first to it.second.roundToInt().toDouble() }
    return upTo.lastOrNull { it.first == x }?.second to usualRange(upTo.filter { today || it.first < x }.map { it.second })
}

/** The answer on the page itself: [label] over the figure. */
@Composable
internal fun BodyHero(label: String, figure: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(horizontal = AppSpace.l).semantics(mergeDescendants = true) {}) {
        Text(label, style = AppType.footnote, color = AppTheme.colors.secondaryLabel)
        figure()
    }
