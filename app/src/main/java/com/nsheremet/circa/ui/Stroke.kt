package com.nsheremet.circa.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

/** What the open ring shows. [gap] is the free space between the stroke and the dot, in stroke widths: the less sure, the wider. */
enum class RingState(val gap: Float) {
    SOLID(0.5f), FAIR(1.3f), ROUGH(2.4f),
    /** The baseline is still filling: the gap narrows to that of [ROUGH] over 14 nights. */
    LEARNING(4.6f),
    /** The progress of something, not a value: a stroke without a gap or a dot. */
    PROGRESS(0f),
    /** The hairline alone. */
    EMPTY(0f),
    /** The hairline, its opening travelling round once. */
    LOADING(0f),
}

/** The backend's confidence word as a ring state; null when it sent none. */
fun ringState(confidence: String?): RingState? = when (confidence) {
    "low" -> RingState.ROUGH
    "medium" -> RingState.FAIR
    "high" -> RingState.SOLID
    else -> null
}

/** The ring track in degrees, anticlockwise from 1 o'clock; the other 60 never fill. */
internal const val RING_SPAN = 300f

/** Radius of the dot in stroke widths. */
internal const val RING_DOT = 0.58f

/** Where the stroke ends and where the dot sits, in degrees along the track (the stroke starts at 0). */
internal data class RingArc(val end: Float, val dot: Float)

/** What the ring is drawn with, in px, for one [size] px wide where one dp is [dp] px; the app's ring and the widget's both. */
internal class RingSizes(size: Float, private val dp: Float) {
    val stroke = maxOf(3 * dp, size * 0.09f)
    val hair = (if (size < 40 * dp) 1.5f else 2f) * dp
    /** Radius of the track. */
    val radius = size / 2 - stroke * RING_DOT - dp

    /** Degrees from the middle of what stands at the value, [head] stroke widths in radius, to where the track goes on. */
    fun clear(head: Float = RING_DOT) = Math.toDegrees(((stroke * head + 4 * dp) / radius).toDouble()).toFloat()
}

/** Geometry of the ring for [progress] 0..1; [radius] is that of the track in stroke widths. */
internal fun ringArc(progress: Float, state: RingState, nights: Int, radius: Float): RingArc {
    val dot = progress.coerceIn(0f, 1f) * RING_SPAN
    if (state == RingState.PROGRESS) return RingArc(dot, dot)
    val gap = state.gap - if (state == RingState.LEARNING) 2.2f * nights.coerceIn(0, 14) / 14 else 0f
    // Half a stroke width more for the round cap.
    val back = Math.toDegrees(((RING_DOT + gap + 0.5f) / radius).toDouble()).toFloat()
    return RingArc((dot - back).coerceAtLeast(0f), dot)
}

/**
 * The open stroke bent round (DESIGN.md, "1. The open stroke"): a hairline track, a stroke up to [progress] (0..1), a gap as wide as the app
 * is unsure, and a dot at the value. A new value settles once, the dot last; a revisit, reduce motion and ![animate] show the final state.
 * [nights] counts for [RingState.LEARNING] only. [mark] (0..1) puts a hollow dot on the track. [label] replaces the content for TalkBack.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ScoreRing(
    progress: Float,
    modifier: Modifier = Modifier.size(96.dp),
    state: RingState = RingState.SOLID,
    nights: Int = 0,
    animate: Boolean = true,
    mark: Float? = null,
    label: String? = null,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val loading = state == RingState.LOADING
    var shown by rememberSaveable { mutableStateOf<Float?>(null) } // the last value that settled
    val from = if (!animate || LocalReduceMotion.current || (!loading && shown == progress)) 1f else 0f
    val stroke = remember(progress, loading) { Animatable(from) }
    val dot = remember(progress, loading) { Animatable(from) }
    val slow = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    val fast = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(progress, loading) {
        if (loading) stroke.animateTo(1f, tween(2200))
        else {
            shown = progress
            stroke.animateTo(1f, slow)
            dot.animateTo(1f, fast)
        }
    }
    val scheme = MaterialTheme.colorScheme
    val hole = AppTheme.colors.card
    Box(if (label == null) modifier else modifier.clearAndSetSemantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val sizes = RingSizes(size.minDimension, density)
            val w = sizes.stroke
            val hair = sizes.hair
            val r = sizes.radius
            // Degrees along the track; 1 o'clock is Compose's -60, and anticlockwise is negative.
            fun arc(color: Color, a: Float, b: Float, width: Float) {
                if (b - a > 0.5f) drawArc(color, -60f - a, a - b, false, center - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(width, cap = StrokeCap.Round))
            }
            fun at(a: Float): Offset = Math.toRadians(-60.0 - a).let { center + Offset(cos(it).toFloat(), sin(it).toFloat()) * r }

            if (loading || state == RingState.EMPTY) {
                val turn = if (loading) 360f * stroke.value else 0f
                arc(scheme.outline, turn, turn + RING_SPAN, hair)
            } else {
                val g = ringArc(progress, state, nights, r / w)
                val clear = sizes.clear(if (state == RingState.PROGRESS) 0.5f else RING_DOT)
                arc(scheme.outlineVariant, if (state == RingState.PROGRESS && g.end == 0f) 0f else g.dot + clear, RING_SPAN, hair)
                // The spring may overshoot; the stroke may not run into the gap.
                arc(scheme.primary, 0f, g.end * stroke.value.coerceIn(0f, 1f), w)
                if (state != RingState.PROGRESS) drawCircle(scheme.primary, w * RING_DOT * dot.value.coerceAtLeast(0f), at(g.dot))
            }
            // Your guess (Guess first): a card-coloured hole, so it reads on the stroke, on the dot and on the bare track.
            if (mark != null) {
                val o = at(mark.coerceIn(0f, 1f) * RING_SPAN)
                drawCircle(hole, w * 0.44f, o)
                drawCircle(scheme.primary, w * 0.29f, o, style = Stroke(w * 0.14f))
            }
        }
        content()
    }
}

/**
 * An estimate as the app writes it: a small quiet "c." before the figure. A measured, counted or entered value is written bare.
 * The "c." is 11 sp; a figure over 22 sp, or one that shrinks to its room, passes its [style] and gets half its size, never under 11 sp of it.
 */
@Composable
fun circa(figure: String, style: TextStyle? = null): AnnotatedString {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val size = if (style == null) 11.sp else maxOf(0.5f, 11 / style.fontSize.value).em
    return buildAnnotatedString {
        withStyle(SpanStyle(color = quiet, fontSize = size)) { append("c. ") }
        append(figure)
    }
}

/** A score for TalkBack: "about 78 of 100, fair confidence"; the confidence only when the backend sent one. */
fun spokenScore(score: Int?, confidence: RingState? = null): String =
    if (score == null) "no score" else "about $score of 100" + when (confidence) {
        RingState.SOLID, RingState.FAIR, RingState.ROUGH -> ", ${confidence.name.lowercase()} confidence"
        else -> ""
    }
