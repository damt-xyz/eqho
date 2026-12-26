package xyz.damt.eqho.ui.status

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import xyz.damt.eqho.ffi.renderUnlimitedDot
import xyz.damt.eqho.overlay.OverlaySnapMath
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.SignClock
import xyz.damt.eqho.ui.UnlockMotion

/** The open sign without its glow, and the picture around it with room for the glow. */
private val SIGN_WIDTH = 22.dp
private val SIGN_HEIGHT = 11.dp
private val PICTURE_WIDTH = 32.dp
private val PICTURE_HEIGHT = 20.dp

private const val FIRST_PAUSE_S = 0.9f
private const val PAUSE_S = 25f

/** Room for the dot and its glow. */
private val DOT_PICTURE = 18.dp

/** The light in the open sign needs 20 pictures a second. */
private const val SIGN_PAUSE_MS = 45L

/** With the wait for the next frame of the screen this is one [UnlimitedDotMotion.REST_STEP_S]. */
private const val REST_PAUSE_MS = 85L

/** One round of the dot, in seconds: it opens into the infinity sign, stays for a moment and closes again. */
internal object UnlimitedDotMotion {
    const val OPEN_S = 0.6f
    const val STAY_S = 1.7f
    private const val CLOSE_S = 0.45f
    const val TOTAL_S = OPEN_S + STAY_S + CLOSE_S

    /** After this time the colours in the dot start again, see `DOT_RHYTHM` in `sign_ffi.rs`. */
    const val LOOP_S = 2f * PI.toFloat() / 0.9f

    /** Pictures of one round. The colours change so slowly that more would not be seen. */
    const val REST_STEPS = 72
    const val REST_STEP_S = LOOP_S / REST_STEPS

    /** The picture of the resting dot that is closest to the time [clock]. */
    fun restStep(clock: Float): Int = (clock / REST_STEP_S).roundToInt().mod(REST_STEPS)

    /** The time of the next picture of the resting dot, always exactly one picture further. */
    fun afterRest(clock: Float): Float = ((clock / REST_STEP_S).roundToInt() + 1) * REST_STEP_S

    /** 0 = dot, 1 = infinity sign. Swings a little over 1 after opening. */
    fun morph(t: Float): Float {
        val open = smooth(share(t, 0f, OPEN_S)) - smooth(share(t, OPEN_S + STAY_S, TOTAL_S))
        return open + 0.05f * sin(PI.toFloat() * share(t, OPEN_S, OPEN_S + 0.4f))
    }

    /** Half the width of the shape, in the unit of `sign_ffi.rs`. Keeps its side next to the logo in place. */
    fun reach(morph: Float): Float = 0.38f + (OPEN_REACH - 0.38f) * morph

    /** The same for the open sign. */
    const val OPEN_REACH = 1.01f

    private fun share(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

    private fun smooth(x: Float): Float = x * x * (3f - 2f * x)
}

private class DotPicture(val image: ImageBitmap, val morph: Float)

/**
 * The "ready" dot of someone who has Eqho Unlimited: a small ball of the same glass as the infinity sign
 * on the unlock screen. Colours melt into each other in it, and from time to time it opens into that sign.
 *
 * With [staysOpen] it is the sign all the time. Without [motionAllowed] it is one still picture of it.
 */
@Composable
internal fun UnlimitedDot(motionAllowed: Boolean, staysOpen: Boolean = false) {
    val colors = LocalEqhoColors.current
    val density = LocalDensity.current
    val isDark by rememberUpdatedState(colors.isDark)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val painter = remember(density) { DotPainter(density) }
    val clock = remember { SignClock() }
    var picture by remember { mutableStateOf<DotPicture?>(null) }

    LaunchedEffect(painter, lifecycle, motionAllowed, staysOpen) {
        if (!motionAllowed) {
            snapshotFlow { isDark }.collect { picture = painter.draw(clock.seconds, 1f, it) }
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var untilSign = FIRST_PAUSE_S
            var time = 0f
            var last = 0L
            while (true) {
                val isDot = !staysOpen && untilSign > 0f
                val rests = staysOpen || isDot
                if (rests && last != 0L) delay(if (isDot) REST_PAUSE_MS else SIGN_PAUSE_MS)
                val now = withFrameNanos { it }
                if (!rests && !OverlaySnapMath.shouldRenderPillFrame(last, now)) continue
                val passed = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceAtMost(0.1f)
                last = now
                clock.seconds = if (isDot) UnlimitedDotMotion.afterRest(clock.seconds) else clock.seconds + passed
                if (rests) {
                    untilSign -= passed
                } else {
                    time += passed
                    if (time >= UnlimitedDotMotion.TOTAL_S) {
                        time = 0f
                        untilSign = PAUSE_S
                    }
                }
                picture = when {
                    staysOpen -> painter.draw(clock.seconds, 1f, isDark)
                    time > 0f -> painter.draw(clock.seconds, UnlimitedDotMotion.morph(time), isDark)
                    else -> painter.dot(clock.seconds, isDark)
                }
            }
        }
    }

    Canvas(
        Modifier
            .size(SIGN_WIDTH, SIGN_HEIGHT)
            .graphicsLayer()
    ) {
        val shown = picture
        val radius = StatusPopupLayoutSpec.statusDotSize.toPx() / 2
        val reach = shown?.let { UnlimitedDotMotion.reach(it.morph) * size.width / 2 / UnlimitedDotMotion.OPEN_REACH } ?: radius
        val center = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - reach else reach, size.height / 2)
        if (shown == null) {
            // Until the first picture is there it is the dot everyone has.
            drawCircle(colors.accentLine, radius, center)
        } else {
            drawImage(shown.image, center - Offset(shown.image.width / 2f, shown.image.height / 2f))
        }
    }
}

private class DotPainter(density: Density) {
    private val unit = with(density) { SIGN_WIDTH.toPx() } / 2 / UnlimitedDotMotion.OPEN_REACH
    private val width = with(density) { PICTURE_WIDTH.toPx().roundToInt() }
    private val height = with(density) { PICTURE_HEIGHT.toPx().roundToInt() }
    private val dotSize = with(density) { DOT_PICTURE.toPx().roundToInt() }
    private var next = 0

    /** Three in turn, because the screen may still read the last two. */
    private val bitmaps = arrayOfNulls<Bitmap>(3)

    /**
     * One round of the resting dot. It is on screen as long as the app is, so every picture of it is drawn
     * once and kept. Together they take about a megabyte.
     */
    private val round = arrayOfNulls<DotPicture>(UnlimitedDotMotion.REST_STEPS)
    private var roundIsDark = false

    suspend fun dot(clock: Float, isDark: Boolean): DotPicture? {
        if (isDark != roundIsDark) round.fill(null)
        roundIsDark = isDark
        val step = UnlimitedDotMotion.restStep(clock)
        return round[step] ?: withContext(Dispatchers.Default) {
            picture(newBitmap(dotSize, dotSize), step * UnlimitedDotMotion.REST_STEP_S, 0f, isDark)
        }.also { round[step] = it }
    }

    suspend fun draw(clock: Float, morph: Float, isDark: Boolean): DotPicture? = withContext(Dispatchers.Default) {
        val target = bitmaps[next] ?: newBitmap(width, height).also { bitmaps[next] = it }
        next = (next + 1) % bitmaps.size
        picture(target, clock, morph, isDark)
    }

    private fun newBitmap(width: Int, height: Int) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

    private fun picture(target: Bitmap, clock: Float, morph: Float, isDark: Boolean): DotPicture? {
        val drawn = runCatching {
            renderUnlimitedDot(
                width = target.width.toUInt(),
                height = target.height.toUInt(),
                unit = unit,
                timeS = clock,
                morph = morph,
                level = UnlockMotion.energy(0f),
                light = if (isDark) 0f else 1f
            )
        }.getOrNull()?.takeIf { it.size == target.byteCount } ?: return null
        target.copyPixelsFromBuffer(ByteBuffer.wrap(drawn))
        return DotPicture(target.asImageBitmap(), morph)
    }
}
