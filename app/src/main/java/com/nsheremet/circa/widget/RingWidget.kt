package com.nsheremet.circa.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.nsheremet.circa.MainActivity
import com.nsheremet.circa.Prefs.todayJson
import com.nsheremet.circa.Prefs.todayJsonMs
import com.nsheremet.circa.ui.RING_DOT
import com.nsheremet.circa.ui.RING_SPAN
import com.nsheremet.circa.ui.RingSizes
import com.nsheremet.circa.ui.RingState
import com.nsheremet.circa.ui.calmWord
import com.nsheremet.circa.ui.ringArc
import com.nsheremet.circa.ui.ringState
import com.nsheremet.circa.ui.spokenScore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Date
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Home-screen widget: the last /today snapshot SyncWorker stored; never touches the network or BLE. */
class RingWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { WidgetTheme {
            currentState(STAMP) // a live session runs only this again: the snapshot is read here, not above
            Content(runCatching { Json.parseToJsonElement(context.todayJson).jsonObject }.getOrNull(), context.todayJsonMs)
        } }
    }

    /** After a new snapshot. A member, so that every caller gets it in place of Glance's own `updateAll`, which leaves a live session as it is. */
    suspend fun updateAll(context: Context) = recolourWidgets(context)
}

private const val STALE_MS = 2 * 60 * 60 * 1000L

private fun JsonObject.score(k: String): Int? =
    (get(k) as? JsonObject)?.get("score")?.jsonPrimitive?.doubleOrNull?.roundToInt()

@Composable
private fun Content(d: JsonObject?, ms: Long) {
    val ctx = LocalContext.current
    val c = GlanceTheme.colors
    val small = TextStyle(color = c.onSurfaceVariant, fontSize = 12.sp)
    val size = LocalSize.current
    val footer = if (d != null && System.currentTimeMillis() - ms <= STALE_MS)
        "Updated " + DateFormat.getTimeFormat(ctx).format(Date(ms)) else "Open to sync"
    // Calm mode (/today.calm): the ring and a word per score, no numbers.
    val calm = d?.get("calm")?.jsonPrimitive?.content == "true"
    // Guess first (/today.guess.pending): the bare track, no number, no word and no Body signals until the guess is made.
    val pending = (d?.get("guess") as? JsonObject)?.get("pending")?.jsonPrimitive?.content == "true"
    val medium = TextStyle(color = c.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    val room = size.height - 24.dp - 40.dp // padding + two text lines
    Column(
        GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(28.dp)
            .background(c.widgetBackground)
            .padding(12.dp).clickable(actionStartActivity<MainActivity>()),
        horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (size.width >= 200.dp) {
            val ring = minOf((size.width - 24.dp) / 3 - 12.dp, room - if (calm && !pending) 16.dp else 0.dp).coerceIn(40.dp, 96.dp) // calm: one more text line
            Row(GlanceModifier.fillMaxWidth()) {
                listOf("Sleep" to "sleep", "Readiness" to "readiness", "Activity" to "activity")
                    .forEach { (label, key) ->
                        Column(GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Ring(d, label, key, ring, calm, pending)
                            if (calm && !pending) Text(calmWord(key, d?.score(key)), style = medium)
                            Text(label, style = small)
                        }
                    }
            }
            Spacer(GlanceModifier.height(4.dp))
            val level = listOf("calm", "elevated", "high").indexOf((d?.get("signals") as? JsonObject)?.get("level")?.jsonPrimitive?.content)
            Row {
                if (pending) Text("Guess first · ", style = medium)
                else if (level >= 0) Text(
                    "Body signals " + listOf("Calm", "Elevated", "High")[level] + " · ", style = medium,
                )
                Text(footer, style = small)
            }
        } else {
            val ring = minOf(size.width - 24.dp, room).coerceIn(40.dp, 110.dp)
            Ring(d, "Readiness", "readiness", ring, calm, pending)
            Spacer(GlanceModifier.height(4.dp))
            Text(
                if (pending) "Guess first" else if (calm) calmWord("readiness", d?.score("readiness")) else "Sleep ${d?.score("sleep") ?: "–"} · Activity ${d?.score("activity") ?: "–"}",
                style = medium,
            )
            Text(footer, style = small)
        }
    }
}

/** ScoreRing's look as two bitmaps (Glance has no Canvas), tinted by the theme so that they follow the wallpaper and the dark theme. */
@Composable
private fun Ring(d: JsonObject?, label: String, key: String, size: Dp, calm: Boolean, pending: Boolean) {
    val c = GlanceTheme.colors
    val score = if (pending) null else d?.score(key)
    val sure = ringState((d?.get("confidence") as? JsonObject)?.get(key)?.jsonPrimitive?.content)
    val n = d?.get("baseline_days")?.jsonPrimitive?.content?.substringBefore('/')?.toIntOrNull() ?: 0
    // The states of Today's rings: only Readiness shows the baseline filling.
    val state = if (score == null) RingState.EMPTY else if (key == "readiness" && n < 14) RingState.LEARNING else sure ?: RingState.SOLID
    val (track, stroke) = ringBitmaps(size.value, LocalContext.current.resources.displayMetrics.density, (score ?: 0) / 100f, state, n)
    val spoken = "$label, " + if (pending) "guess first" else if (calm && score != null) calmWord(key, score) else spokenScore(score, sure)
    Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
        Image(ImageProvider(track), spoken, GlanceModifier.fillMaxSize(), colorFilter = ColorFilter.tint(c.outline))
        Image(ImageProvider(stroke), null, GlanceModifier.fillMaxSize(), colorFilter = ColorFilter.tint(c.primary))
        if (!calm && !pending) Row(verticalAlignment = Alignment.Bottom) {
            // An estimate, written as circa() writes it; Glance text has no spans.
            if (score != null) Text("c. ", GlanceModifier.padding(bottom = (size.value * 0.03f).dp), TextStyle(color = c.onSurfaceVariant, fontSize = maxOf(11f, size.value * 0.15f).sp))
            Text(score?.toString() ?: "–", style = TextStyle(color = c.onSurface, fontSize = (size.value * 0.3f).sp, fontWeight = FontWeight.Bold))
        }
    }
}

/** The hairline track, and the stroke with its dot, as white masks. Sizes come from [RingSizes] and angles from [ringArc], as ScoreRing's do; [size] in dp. */
internal fun ringBitmaps(size: Float, density: Float, progress: Float, state: RingState, nights: Int): Pair<Bitmap, Bitmap> {
    val px = (size * density).roundToInt()
    val track = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val stroke = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val mid = px / 2f
    val sizes = RingSizes(px.toFloat(), density)
    val w = sizes.stroke
    val r = sizes.radius
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1; strokeCap = Paint.Cap.ROUND }
    fun arc(on: Bitmap, a: Float, b: Float, width: Float) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = width
        if (b - a > 0.5f) Canvas(on).drawArc(mid - r, mid - r, mid + r, mid + r, -60f - a, a - b, false, p)
    }
    val hair = sizes.hair
    if (state == RingState.EMPTY) arc(track, 0f, RING_SPAN, hair)
    else {
        val g = ringArc(progress, state, nights, r / w)
        arc(stroke, 0f, g.end, w)
        p.style = Paint.Style.FILL
        val at = Math.toRadians(-60.0 - g.dot)
        Canvas(stroke).drawCircle(mid + r * cos(at).toFloat(), mid + r * sin(at).toFloat(), w * RING_DOT, p)
        p.alpha = 90 // GlanceTheme has no outlineVariant: outline at 35 % over the background gives its tone, light and dark
        arc(track, g.dot + sizes.clear(), RING_SPAN, hair)
    }
    return track to stroke
}
