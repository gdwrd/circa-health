package com.nsheremet.circa.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nsheremet.circa.Prefs.backdrop
import java.time.LocalTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine

/** The backgrounds behind every page; [Context.backdrop] keeps the name in small letters. */
internal enum class BackdropKind {
    None, Horizon, Drift, Tide, Contours, Aurora;

    val key = name.lowercase()

    /** What this phone can draw: Aurora needs a runtime shader (Android 13) and is Drift without it. */
    val drawn get() = if (this == Aurora && Build.VERSION.SDK_INT < 33) Drift else this

    companion object {
        fun of(key: String) = entries.find { it.key == key } ?: Drift
    }
}

private const val TICK_MS = 33L
private const val IDLE_MS = 30_000L

/**
 * The root of the app: the chosen background, and [content] over it. The background moves only while the app is in front,
 * until [IDLE_MS] after the last touch, and never in battery saver or with the system's animations off.
 * [clock] is the hour of the day for Horizon and the seconds of motion for the others; only layers and draw blocks read it.
 */
@Composable
internal fun Backdrop(clock: MutableFloatState = remember { mutableFloatStateOf(0f) }, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val kind = BackdropKind.of(ctx.backdrop).drawn
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val touches = remember { MutableStateFlow(0) }
    LaunchedEffect(kind, lifecycle) {
        combine(lifecycle.currentStateFlow, touches) { state, _ -> state }.collectLatest { state ->
            if (kind == BackdropKind.None || !state.isAtLeast(Lifecycle.State.RESUMED)) return@collectLatest
            // The sun moves a hair a minute, so it is enough to place it anew at every touch: Horizon needs no loop.
            if (kind == BackdropKind.Horizon) { clock.floatValue = LocalTime.now().run { hour + minute / 60f }; return@collectLatest }
            for (tick in 0 until IDLE_MS / TICK_MS) {
                // Once a second, so that a change of either setting needs no listener.
                if (tick % 30 == 0L && still(ctx)) return@collectLatest
                delay(TICK_MS)
                clock.floatValue += TICK_MS / 1000f
            }
        }
    }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            // Seen on the way down and never consumed, so the page gets the touch as before.
            awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); touches.value++ }
        },
    ) {
        BackdropLayers(kind, Modifier.matchParentSize().preferredFrameRate(30f)) { clock.floatValue }
        content()
    }
}

/** Nothing moves and nothing is blurred: the system's animations are off, or battery saver is on. */
internal fun still(ctx: Context) = animationsOff(ctx) || (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode

/** [kind] as it stands at [time], in any size: the page and the previews in Appearance are the same drawing. */
@Composable
internal fun BackdropLayers(kind: BackdropKind, modifier: Modifier = Modifier, time: () -> Float) {
    val s = MaterialTheme.colorScheme
    Box(modifier.background(s.surface)) {
        when (kind.drawn) {
            BackdropKind.None -> {}
            BackdropKind.Horizon -> Horizon(s, time)
            BackdropKind.Drift -> Drift(s, time)
            BackdropKind.Tide -> Tide(s, time)
            BackdropKind.Contours -> Contours(s, time)
            BackdropKind.Aurora -> if (Build.VERSION.SDK_INT >= 33) Aurora(s, time)
        }
    }
}

/** The most of a role's colour a background mixes into the page, so that text on it stays readable. */
private val ColorScheme.most get() = if (surface == Color.Black) 0.40f else if (light) 0.35f else 0.55f
private val ColorScheme.light get() = surface.luminance() > 0.5f

// A container role on the light page is nearly the page itself and would not be seen: its deeper twin of the same hue stands in.
private val ColorScheme.first get() = if (light) primaryFixedDim else primaryContainer
private val ColorScheme.second get() = if (light) secondaryFixedDim else secondaryContainer
private val ColorScheme.third get() = if (light) tertiaryFixedDim else tertiaryContainer

/**
 * One layer: [draw]n once into its own texture, at a [shrink]th of the [size] it has on the page, and from then on only
 * moved to [at]. Both get the size of the page.
 */
@Composable
private fun Layer(shrink: Int, size: (Size) -> Size, at: Density.(Size) -> Offset, draw: CacheDrawScope.() -> DrawResult) = Box(
    Modifier.layout { m, c ->
        val page = Size(c.maxWidth.toFloat(), c.maxHeight.toFloat())
        val own = size(page)
        val p = m.measure(Constraints.fixed((own.width / shrink).roundToInt(), (own.height / shrink).roundToInt()))
        layout(c.maxWidth, c.maxHeight) {
            p.placeWithLayer(0, 0) {
                if (shrink > 1) compositingStrategy = CompositingStrategy.Offscreen // a glow is one small picture already
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = shrink.toFloat(); scaleY = shrink.toFloat()
                at(page).let { translationX = it.x; translationY = it.y }
            }
        }
    }.drawWithCache(draw),
)

/** The one glow every glow is drawn from: white, full in the middle, flat at the rim. A little noise keeps bands out of it when it is large. */
private val glow by lazy {
    val n = 160
    val noise = Random(1)
    val px = IntArray(n * n) { i ->
        val r = hypot(i % n + 0.5f - n / 2, i / n + 0.5f - n / 2) / (n / 2)
        val a = if (r >= 1) 0f else 127.5f * (1 + cos(PI.toFloat() * r.pow(1.25f))) + noise.nextFloat() * 10 - 5
        a.roundToInt().coerceIn(0, 255) shl 24 or 0xFFFFFF
    }
    Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** A round glow of [color] with no edge, [across] page widths wide, its centre at [at] in shares of the page. */
@Composable
private fun Glow(color: Color, across: Float, at: () -> Offset) = Layer(
    1, { Size(it.width * across, it.width * across) },
    { page -> at().let { Offset(it.x * page.width - across * page.width / 2, it.y * page.height - across * page.width / 2) } },
) {
    val tint = ColorFilter.tint(color)
    onDrawBehind { drawImage(glow, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), colorFilter = tint) }
}

/** In pure black the top third stays black to the eye: the colour comes in below it. */
@Composable
private fun BlackTop(s: ColorScheme) {
    if (s.surface == Color.Black) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.7f), 0.33f to Color.Black.copy(alpha = 0.55f), 0.65f to Color.Transparent)))
}

private fun wave(turns: Float) = sin(2 * PI.toFloat() * turns)

/** Where the sun stands at [hour], in shares of the page: on the left edge at 6, high at noon, on the right at 18, under the page at night. */
internal fun sun(hour: Float): Offset = ((hour - 6) / 24).let { Offset(0.5f - 0.5f * wave(it + 0.25f), 0.86f - 0.68f * wave(it)) }

@Composable
private fun Horizon(s: ColorScheme, time: () -> Float) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.25f to s.first.copy(alpha = 0f), 1f to s.first.copy(alpha = s.most))))
    Glow(s.third.copy(alpha = s.most), 1.7f) { sun(time()) }
    // The moon: high at midnight, under the page by day.
    Glow(s.first.copy(alpha = s.most * 0.8f), 1.3f) { sun(time() + 12) }
    BlackTop(s)
}

@Composable
private fun BoxScope.Drift(s: ColorScheme, time: () -> Float) {
    @Composable
    fun Blob(color: Color, across: Float, x: Float, y: Float, seconds: Float) = Glow(color.copy(alpha = s.most), across) {
        val t = time() / seconds
        Offset(x + 0.08f * wave(t), y + 0.03f * wave(t * 0.8f + 0.25f))
    }
    Blob(s.first, 2.3f, 0.12f, 0.12f, 47f)
    Blob(s.third, 2f, 1f, 0.5f, 61f)
    Blob(s.second, 2.4f, 0.1f, 0.92f, 70f)
    BlackTop(s)
}

/** Slides a pattern that repeats every page width by [speed] dp a second. */
private fun Density.slide(page: Size, speed: Float, time: Float) = -(time * speed * density) % page.width

@Composable
private fun Tide(s: ColorScheme, time: () -> Float) {
    @Composable
    fun Wave(color: Color, top: Float, high: Float, shift: Float, speed: Float) = Layer(
        2, { Size(it.width * 2, it.height * (1 - top)) }, { Offset(slide(it, speed, time()), it.height * top) },
    ) {
        val period = size.width / 2
        val water = Path().apply {
            moveTo(0f, size.height)
            for (i in 0..96) {
                val x = i / 48f
                lineTo(x * period, period * high * (1 + 0.72f * wave(x + shift) + 0.28f * wave(2 * x + shift * 3)))
            }
            lineTo(size.width, size.height)
            close()
        }
        val brush = Brush.verticalGradient(listOf(color, color.copy(alpha = color.alpha * 0.45f)))
        onDrawBehind { drawPath(water, brush) }
    }
    Glow(s.third.copy(alpha = s.most * 0.8f), 1.6f) { Offset(0.72f, 0.4f) }
    BlackTop(s)
    Wave(s.first.copy(alpha = s.most), 0.60f, 0.07f, 0f, 4f)
    Wave(s.second.copy(alpha = s.most), 0.70f, 0.06f, 0.4f, 7f)
    // The cards' own neutral tone: text is safe on it, and it needs more to be seen at all.
    Wave(s.surfaceContainerHigh.copy(alpha = 0.7f), 0.81f, 0.05f, 0.75f, 11f)
}

/** The height of an imagined land that repeats every 1 of [x]. */
private fun land(x: Float, y: Float, seed: Float) =
    wave(x + 0.55f * y + seed) + 0.8f * wave(x - 0.8f * y + seed * 2.3f) + 0.45f * wave(2 * x + 0.9f * y + seed * 3.1f)

/** The lines of equal height of [land] on two page widths, [step] apart (marching squares). */
private fun contours(size: Size, seed: Float, step: Float): Path {
    val period = size.width / 2
    val cell = period / 48
    val cols = 96
    val rows = (size.height / cell).toInt() + 1
    val h = Array(rows + 1) { r -> FloatArray(cols + 1) { land(it / 48f, r / 48f, seed) / step } }
    val path = Path()
    for (r in 0 until rows) for (q in 0 until cols) {
        val a = h[r][q]; val b = h[r][q + 1]; val c = h[r + 1][q + 1]; val d = h[r + 1][q]
        for (level in kotlin.math.ceil(minOf(a, b, c, d)).toInt()..kotlin.math.floor(maxOf(a, b, c, d)).toInt()) {
            var open = false
            fun cut(from: Float, to: Float, x0: Int, y0: Int, x1: Int, y1: Int) {
                if ((from < level) == (to < level)) return
                val f = (level - from) / (to - from)
                val x = (x0 + (x1 - x0) * f) * cell
                val y = (y0 + (y1 - y0) * f) * cell
                if (open) path.lineTo(x, y) else path.moveTo(x, y)
                open = !open
            }
            cut(a, b, q, r, q + 1, r)
            cut(b, c, q + 1, r, q + 1, r + 1)
            cut(c, d, q + 1, r + 1, q, r + 1)
            cut(d, a, q, r + 1, q, r)
        }
    }
    return path
}

@Composable
private fun Contours(s: ColorScheme, time: () -> Float) {
    Glow(s.first.copy(alpha = s.most * 4 / 7), 2.2f) { Offset(0.8f, 0.2f) }
    @Composable
    fun Lines(seed: Float, step: Float, thick: Float, alpha: Float, speed: Float) = Layer(
        2, { Size(it.width * 2, it.height) }, { Offset(slide(it, speed, time()), 0f) },
    ) {
        val lines = contours(size, seed, step)
        val stroke = Stroke(size.width / 2 * thick, cap = StrokeCap.Round)
        onDrawBehind { drawPath(lines, s.outlineVariant.copy(alpha = alpha), style = stroke) }
    }
    Lines(0.1f, 0.5f, 0.0035f, 0.25f, 2f)
    Lines(0.6f, 0.7f, 0.006f, 0.4f, 5f)
}

/** Three wide curtains of light: each has a soft lower hem and fades upwards, folds slowly and carries faint rays. */
private const val AURORA = """
uniform float2 size;
uniform float time;
uniform float4 page;
uniform float4 one;
uniform float4 two;

float curtain(float2 p, float base, float seed, float turn) {
    float x = p.x + 0.10 * sin(p.y * 5.0 + turn + seed);
    float hem = base + 0.09 * sin(x * 3.1 + turn + seed) + 0.045 * sin(x * 6.7 - turn + seed * 2.0);
    float d = hem - p.y;
    float glow = d > 0.0 ? exp(-d * 2.2) : exp(d * 9.0);
    float rays = 0.88 + 0.12 * sin(x * 21.0 + 2.0 * sin(x * 4.0 + turn) + seed);
    return glow * rays * (0.65 + 0.35 * sin(x * 2.0 - turn + seed * 1.7));
}

half4 main(float2 at) {
    float2 p = at / size.x;
    float tall = size.y / size.x;
    float turn = time * 6.2831853 / 25.0;
    float a = curtain(p, 0.30 * tall, 0.0, turn) + 0.8 * curtain(p, 0.84 * tall, 4.0, -turn);
    float b = curtain(p, 0.56 * tall, 2.1, turn);
    float3 c = mix(page.rgb, one.rgb, min(a, 1.0) * one.a);
    c = mix(c, two.rgb, min(b, 1.0) * two.a);
    // A little noise under one step of 8 bits, or the dark fades show bands.
    float grain = fract(sin(dot(at, float2(12.9898, 78.233))) * 43758.5453) - 0.5;
    return half4(half3(c + grain / 255.0), 1.0);
}
"""

/** Aurora's two lights with the share of each as their alpha. The dark ones are deep tones: a pale one would lift the page to grey before it shows its colour. */
internal val ColorScheme.auroraLights get() =
    (if (light) most else if (surface == Color.Black) 0.65f else 0.8f).let { first.copy(alpha = it) to third.copy(alpha = it) }

@RequiresApi(33)
@Composable
private fun Aurora(s: ColorScheme, time: () -> Float) = Layer(4, { it }, { Offset.Zero }) {
    val (one, two) = s.auroraLights
    val shader = RuntimeShader(AURORA).apply {
        setFloatUniform("size", size.width, size.height)
        listOf("page" to s.surface, "one" to one, "two" to two).forEach { (name, c) -> setFloatUniform(name, c.red, c.green, c.blue, c.alpha) }
    }
    val brush = ShaderBrush(shader)
    onDrawBehind {
        shader.setFloatUniform("time", time())
        drawRect(brush)
    }
}
