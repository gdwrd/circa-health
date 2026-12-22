package com.nsheremet.circa.ui

import android.graphics.BlurMaskFilter
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.nativePaint
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Activity-style ring: faint track, sweep-gradient arc (light end at the head) that springs to [progress] (0..1), or starts there when ![animate]; blurred glow when >= 120 dp. [alpha] fades the whole ring (0.6 = low confidence). [mark] (0..1) puts a hollow dot on the track. */
@Composable
fun ScoreRing(
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier.size(96.dp),
    stroke: Dp = 12.dp,
    animate: Boolean = true,
    alpha: Float = 1f,
    mark: Float? = null,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val p = remember { Animatable(if (animate) 0f else progress.coerceIn(0f, 1f)) }
    LaunchedEffect(progress) {
        p.animateTo(progress.coerceIn(0f, 1f), spring(Spring.DampingRatioLowBouncy, Spring.StiffnessVeryLow))
    }
    val colors = AppTheme.colors
    val light = colors.light(color)
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = stroke.toPx()
            val topLeft = Offset(w / 2, w / 2)
            val arc = Size(size.width - w, size.height - w)
            drawArc(color.copy(alpha = 0.12f * alpha), 0f, 360f, false, topLeft, arc, style = Stroke(w))
            val v = p.value
            if (v > 0f) rotate(-90f) {
                val sweep = 360f * v
                if (size.minDimension >= 120.dp.toPx()) drawIntoCanvas { canvas ->
                    val glow = Paint().nativePaint.apply {
                        isAntiAlias = true
                        style = android.graphics.Paint.Style.STROKE
                        strokeWidth = w
                        strokeCap = android.graphics.Paint.Cap.ROUND
                        this.color = color.copy(alpha = colors.glow * alpha).toArgb()
                        maskFilter = BlurMaskFilter(w * 1.2f, BlurMaskFilter.Blur.NORMAL)
                    }
                    canvas.nativeCanvas.drawArc(topLeft.x, topLeft.y, topLeft.x + arc.width, topLeft.y + arc.height, 0f, sweep, false, glow)
                }
                // Gradient returns to the base colour after the head so the start cap does not pick up the light end;
                // a full ring peaks halfway and ends on the base colour so 12 o'clock has no seam.
                val stops = if (v < 0.999f) arrayOf(0f to color, v to light, 1f to color) else arrayOf(0f to color, 0.5f to light, 1f to color)
                drawArc(Brush.sweepGradient(*stops, center = center), 0f, sweep, false, topLeft, arc, alpha = alpha, style = Stroke(w, cap = StrokeCap.Round))
            }
            // Hollow dot on the track at [mark] (Guess first): a card-coloured hole, so it reads on the arc and on the bare track.
            if (mark != null) rotate(360f * mark.coerceIn(0f, 1f)) {
                val o = Offset(center.x, w / 2)
                drawCircle(colors.card, w * 0.36f, o)
                drawCircle(color, w * 0.29f, o, style = Stroke(w * 0.14f))
            }
        }
        content()
    }
}

/** Integer that counts up from 0 to [value] in 600 ms (ease-out); starts there under reduce-motion or when ![animate]. */
@Composable
fun CountUp(value: Int, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified, animate: Boolean = true) {
    val reduce = LocalReduceMotion.current
    val n = remember { Animatable(if (reduce || !animate) value.toFloat() else 0f) }
    LaunchedEffect(value) {
        if (reduce) n.snapTo(value.toFloat()) else n.animateTo(value.toFloat(), tween(600, easing = EaseOut))
    }
    Text(n.value.roundToInt().toString(), modifier, color = color, style = style)
}
