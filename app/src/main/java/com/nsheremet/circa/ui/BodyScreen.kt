package com.nsheremet.circa.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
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

/** "Tuesday 22 December · synced 19:32"; the sync only when it was today, as a clock time alone would mislead. */
internal fun bodySubtitle(ctx: Context, date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())) +
        if (Instant.ofEpochMilli(ctx.lastSyncMs).atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now()) " · synced ${clock(ctx.lastSyncMs / 1000.0)}" else ""

/** The value of [t] on [date], and where the 14 values up to then usually fall ([today] false: up to the day before). */
internal fun usualOn(t: Trend?, date: LocalDate, today: Boolean = true): Pair<Double?, ClosedFloatingPointRange<Double>?> {
    val x = (date.toEpochDay() - (t ?: return null to null).first.toEpochDay()).toDouble()
    // Rounded as shown, so that the word never disagrees with the figures beside it.
    val upTo = t.value.filter { it.first <= x }.map { it.first to it.second.roundToInt().toDouble() }
    return upTo.lastOrNull { it.first == x }?.second to usualRange(upTo.filter { today || it.first < x }.map { it.second })
}

/** The answer on the page itself: [label] over the figure on the left, the day in words on the right, then the row with the usual band. */
@Composable
internal fun BodyHero(label: String, line: String, title: String? = null, figure: @Composable () -> Unit = {}, band: @Composable () -> Unit = {}) {
    val c = AppTheme.colors
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = AppSpace.l).semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(AppSpace.l), verticalAlignment = Alignment.Bottom,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = AppType.footnote, color = c.secondaryLabel)
                figure()
                if (title != null) Text(title, style = AppType.largeTitle)
                if (title != null) Text(line, style = AppType.subhead, color = c.secondaryLabel)
            }
            if (title == null) Text(line, style = AppType.subhead, color = c.secondaryLabel, textAlign = TextAlign.End, modifier = Modifier.padding(bottom = AppSpace.s))
        }
        band()
    }
}
