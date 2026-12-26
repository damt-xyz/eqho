package xyz.damt.eqho.ui.status

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.delay
import xyz.damt.eqho.theme.LocalEqhoColors

private val SIGN_WIDTH = 22.dp
private val SIGN_HEIGHT = 11.dp
private val LINE = 3.2.dp
private const val CURVE_POINTS = 72

private const val FIRST_PAUSE_S = 0.9f
private const val PAUSE_S = 25f

/** The dot rests most of the time, then 20 pictures a second are enough for its colours. */
private const val REST_MS = 45L

/** How far the colours reach before they turn back, and how fast they move at rest and in the sign, in dp. */
private const val COLOR_REACH = 13f
private const val COLOR_SPEED = 4f
private const val COLOR_SPEED_SIGN = 16f

/** Blue, violet and pink. Only for Eqho Unlimited, never for a state or a button. */
private val UNLIMITED_DARK = listOf(Color(0xFF36D6FF), Color(0xFF2F86FF), Color(0xFF8B62FF), Color(0xFFEA62F5))
private val UNLIMITED_LIGHT = listOf(Color(0xFF00A8F0), Color(0xFF0A62E8), Color(0xFF6C3CF2), Color(0xFFCB35DE))

/** One round of the dot, in seconds: it draws the infinity sign like a pen, and the line flows back into it. */
internal object UnlimitedDotMotion {
    const val DRAW_S = 1.1f
    const val HOLD_S = 1.2f
    private const val BACK_S = 0.9f
    const val TOTAL_S = DRAW_S + HOLD_S + BACK_S

    /** The line goes from [tail] to [head], as shares of the whole sign. */
    fun head(t: Float): Float = smooth(share(t, 0f, DRAW_S))
    fun tail(t: Float): Float = smooth(share(t, DRAW_S + HOLD_S, TOTAL_S))

    /** 1 = the resting dot, 0 = as thin as the line. */
    fun dot(t: Float): Float {
        val pen = 1f - 0.65f * smooth(share(t, 0f, 0.3f)) - 0.35f * smooth(share(t, DRAW_S - 0.25f, DRAW_S))
        return pen + smooth(share(t, TOTAL_S - 0.6f, TOTAL_S))
    }

    private fun share(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)
}

private fun smooth(x: Float): Float = x * x * (3f - 2f * x)

/**
 * The "ready" dot of someone who has Eqho Unlimited: colours swirl through it, and from time to time it
 * draws the infinity sign and becomes the dot again. Without [motionAllowed] the finished sign stays.
 */
@Composable
internal fun UnlimitedDot(motionAllowed: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var time by remember { mutableFloatStateOf(0f) }
    var flow by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(lifecycle, motionAllowed) {
        if (!motionAllowed) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            time = 0f
            var untilSign = FIRST_PAUSE_S
            var last = withFrameNanos { it }
            while (true) {
                if (untilSign > 0f) delay(REST_MS)
                val now = withFrameNanos { it }
                val passed = ((now - last) / 1_000_000_000f).coerceAtMost(0.1f)
                last = now
                untilSign -= passed
                if (untilSign > 0f) {
                    flow += passed * COLOR_SPEED
                    continue
                }
                flow += passed * COLOR_SPEED_SIGN
                time += passed
                if (time >= UnlimitedDotMotion.TOTAL_S) {
                    time = 0f
                    untilSign = PAUSE_S
                }
            }
        }
    }
    SmallUnlimitedSign(time = { if (motionAllowed) time else UnlimitedDotMotion.DRAW_S }, flow = { flow })
}

/**
 * The infinity sign as one line, at a moment of [UnlimitedDotMotion] and with its colours moved by
 * [flow] dp. It starts at the side of the wordmark.
 */
@Composable
internal fun SmallUnlimitedSign(
    time: () -> Float = { UnlimitedDotMotion.DRAW_S },
    flow: () -> Float = { 0f }
) {
    val spectrum = if (LocalEqhoColors.current.isDark) UNLIMITED_DARK else UNLIMITED_LIGHT
    val density = LocalDensity.current
    val measure = remember(density) {
        with(density) { PathMeasure().apply { setPath(signPath(SIGN_WIDTH.toPx(), SIGN_HEIGHT.toPx(), LINE.toPx()), false) } }
    }
    val part = remember { Path() }
    Canvas(
        Modifier
            .size(SIGN_WIDTH, SIGN_HEIGHT)
            .graphicsLayer()
    ) {
        val t = time()
        val head = UnlimitedDotMotion.head(t)
        val tail = UnlimitedDotMotion.tail(t)
        val line = LINE.toPx()
        val radius = line / 2 + (StatusPopupLayoutSpec.statusDotSize.toPx() - line) / 2 * UnlimitedDotMotion.dot(t)
        // Dot and line share one set of colours, so the line flows out of the dot without a seam.
        val across = COLOR_REACH.dp.toPx() * 0.86f
        val down = COLOR_REACH.dp.toPx() * 0.5f
        // After this way the colours are the same again, so the number never grows.
        val from = flow().dp.toPx() % (2 * (across * across + down * down) / across)
        val colors = Brush.linearGradient(
            colors = spectrum,
            start = Offset(from, 0f),
            end = Offset(from + across, down),
            tileMode = TileMode.Mirror
        )
        val side = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
        scale(side, 1f) {
            if (head > tail) {
                part.reset()
                measure.getSegment(measure.length * tail, measure.length * head, part, true)
                drawPath(part, colors, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            val at = measure.getPosition(measure.length * head)
            // At rest the dot keeps its left edge where it always was, on the way it sits on the line.
            val away = smooth((min(head, 1f - head) / 0.12f).coerceIn(0f, 1f))
            drawCircle(colors, radius, Offset(at.x + (radius - line / 2) * (1f - away), at.y))
        }
    }
}

/** The same curve as the large sign in `sign_ffi.rs`, from its left end once around. */
private fun signPath(width: Float, height: Float, line: Float): Path = Path().apply {
    val halfWidth = (width - line) / 2
    val halfHeight = (height - line) / 2
    for (i in 0..CURVE_POINTS) {
        val angle = PI.toFloat() * (1f + 2f * i / CURVE_POINTS)
        val k = 1f + 0.62f * sin(angle) * sin(angle)
        val x = width / 2 + halfWidth * cos(angle) / k
        val y = height / 2 - halfHeight * 2.545f * sin(angle) * cos(angle) / k
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
}
