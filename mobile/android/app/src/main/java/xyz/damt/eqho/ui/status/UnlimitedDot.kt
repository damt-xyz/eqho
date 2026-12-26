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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import xyz.damt.eqho.ffi.renderUnlimitedSign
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
private const val PAUSE_S = 15f

/** Room for the dot and its glow. */
private val DOT_PICTURE = 18.dp

/** The light in the open sign needs 20 pictures a second. */
private const val SIGN_PAUSE_MS = 45L

/** The colours in the resting dot move less than half a pixel in this time. More pictures only use the battery. */
private const val REST_PAUSE_MS = 65L

/** One round of the dot, in seconds: it melts into the infinity sign, which stays for a moment and melts back. */
internal object UnlimitedDotMotion {
    const val MELT_S = 1f
    const val STAY_S = 1.8f
    const val TOTAL_S = MELT_S + STAY_S + MELT_S

    /** The `open` of `render_unlimited_sign`: 0 = the dot, 1 = the infinity sign. */
    fun open(t: Float): Float {
        val x = (minOf(t, TOTAL_S - t) / MELT_S).coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    /** Half the width of the shape in the picture, in the unit of `sign_ffi.rs`. Its side next to the logo stays in place. */
    fun reach(open: Float): Float = if (open == 0f) 0.38f else OPEN_REACH

    /** The same for the open sign. */
    const val OPEN_REACH = 1.01f
}

private class DotPicture(val image: ImageBitmap, val open: Float)

/**
 * The "ready" dot of someone who has Eqho Unlimited: a small ball of the same glass as the infinity sign
 * on the unlock screen. Random blues melt into each other in it, and from time to time it melts into
 * that sign.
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
    // Somewhere else each time the app starts, so that it does not begin with the same colours either.
    val clock = remember { SignClock().apply { seconds = Random.nextFloat() * 3600f } }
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
                // Only the melting needs every picture.
                val rests = staysOpen || isDot || UnlimitedDotMotion.open(time) == 1f
                if (rests && last != 0L) delay(if (isDot) REST_PAUSE_MS else SIGN_PAUSE_MS)
                val now = withFrameNanos { it }
                if (!rests && !OverlaySnapMath.shouldRenderPillFrame(last, now)) continue
                val passed = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceAtMost(0.1f)
                last = now
                clock.seconds += passed
                if (staysOpen || isDot) {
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
                    else -> painter.draw(clock.seconds, UnlimitedDotMotion.open(time), isDark)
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
        val reach = shown?.let { UnlimitedDotMotion.reach(it.open) * size.width / 2 / UnlimitedDotMotion.OPEN_REACH } ?: radius
        val center = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - reach else reach, size.height / 2)
        if (shown == null) {
            // Until the first picture is there it is the dot everyone has.
            drawCircle(colors.accentLine, radius, center)
        } else {
            // Next to a logo on the right, the dot opens to the left.
            scale(scaleX = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, scaleY = 1f, pivot = center) {
                drawImage(shown.image, center - Offset(shown.image.width / 2f, shown.image.height / 2f))
            }
        }
    }
}

private class DotPainter(density: Density) {
    private val unit = with(density) { SIGN_WIDTH.toPx() } / 2 / UnlimitedDotMotion.OPEN_REACH
    private val sign = with(density) { Pictures(PICTURE_WIDTH.toPx().roundToInt(), PICTURE_HEIGHT.toPx().roundToInt()) }

    /** The dot is on screen as long as the app is, so it gets a smaller picture. */
    private val dot = with(density) { Pictures(DOT_PICTURE.toPx().roundToInt(), DOT_PICTURE.toPx().roundToInt()) }

    suspend fun draw(clock: Float, open: Float, isDark: Boolean): DotPicture? = withContext(Dispatchers.Default) {
        val target = (if (open == 0f) dot else sign).next()
        val drawn = runCatching {
            renderUnlimitedSign(
                width = target.width.toUInt(),
                height = target.height.toUInt(),
                unit = unit,
                timeS = clock,
                open = open,
                level = UnlockMotion.energy(0f),
                light = if (isDark) 0f else 1f
            )
        }.getOrNull()?.takeIf { it.size == target.byteCount } ?: return@withContext null
        target.copyPixelsFromBuffer(ByteBuffer.wrap(drawn))
        DotPicture(target.asImageBitmap(), open)
    }

    /** Three in turn, because the screen may still read the last two. */
    private class Pictures(private val width: Int, private val height: Int) {
        private val bitmaps = arrayOfNulls<Bitmap>(3)
        private var index = 0

        fun next(): Bitmap {
            index = (index + 1) % bitmaps.size
            return bitmaps[index]
                ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmaps[index] = it }
        }
    }
}
