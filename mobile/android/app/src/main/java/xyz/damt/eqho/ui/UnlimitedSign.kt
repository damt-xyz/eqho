package xyz.damt.eqho.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import xyz.damt.eqho.ffi.renderUnlimitedSign
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Width to height of the picture. The glow needs the room around the sign. */
internal const val UNLIMITED_SIGN_RATIO = 300f / 165f

/** Height of the pill's own canvas in the picture, as a share of the picture's width. */
private const val UNIT_SHARE = 114f / 300f

/**
 * Bitmap widths and how often the light moves on. The sign lives for as long as its screen is open, so
 * it asks little of the processor. It moves and grows as a layer, at the full speed of the screen.
 */
internal val SMALL_SIGN_WIDTHS = intArrayOf(240, 180)
internal val LARGE_SIGN_WIDTHS = intArrayOf(400, 320, 240)
private const val FRAME_BUDGET_NANOS = 24_000_000L
private const val PAUSE_MS = 24L

/**
 * The living infinity sign, drawn by the phone's processor beside the main thread. Its light never
 * comes to rest. Without [animated] it is one still picture.
 */
@Composable
internal fun UnlimitedSign(
    clock: SignClock,
    widths: IntArray,
    isDark: Boolean,
    animated: Boolean,
    modifier: Modifier = Modifier,
    energy: () -> Float,
    lightSpeed: () -> Float
) {
    val painter = remember(widths) { SignPainter(widths) }
    val currentEnergy by rememberUpdatedState(energy)
    val currentSpeed by rememberUpdatedState(lightSpeed)
    var image by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(painter, isDark, animated) {
        if (!animated) {
            image = painter.draw(clock.seconds, UnlockMotion.energy(0f), isDark)
            return@LaunchedEffect
        }
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            val passed = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
            last = now
            clock.seconds += passed * currentSpeed()
            image = painter.draw(clock.seconds, currentEnergy(), isDark)
            // Sleeps instead of asking at every frame of a 120 Hz screen.
            delay(PAUSE_MS)
        }
    }

    Canvas(modifier) {
        image?.let {
            drawImage(
                image = it,
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                filterQuality = FilterQuality.Medium
            )
        }
    }
}

/** Where the light is. It goes on when the size of the picture or the theme changes, so it never jumps. */
internal class SignClock {
    var seconds by mutableFloatStateOf(1.2f)
}

/** Loads the drawing code ahead of time, so that the first tap on "Unlock" does not wait for it. */
internal suspend fun warmUpUnlimitedSign() {
    withContext(Dispatchers.Default) {
        runCatching { renderUnlimitedSign(8u, 8u, 8f, 0f, 0f, 0f, 0f) }
    }
}

private class SignPainter(private val widths: IntArray) {
    private var step = 0
    private var measured = 0
    private var slow = 0
    private var next = 0
    private var bitmaps = newBitmaps()

    suspend fun draw(clock: Float, energy: Float, isDark: Boolean): ImageBitmap? = withContext(Dispatchers.Default) {
        val target = bitmaps[next]
        next = (next + 1) % bitmaps.size
        val started = System.nanoTime()
        val drawn = runCatching {
            renderUnlimitedSign(
                width = target.width.toUInt(),
                height = target.height.toUInt(),
                unit = target.width * UNIT_SHARE,
                timeS = clock,
                morph = 1f,
                level = energy,
                light = if (isDark) 0f else 1f
            )
        }.getOrNull()?.takeIf { it.size == target.byteCount } ?: return@withContext null
        target.copyPixelsFromBuffer(ByteBuffer.wrap(drawn))
        fitToPhone(System.nanoTime() - started)
        target.asImageBitmap()
    }

    /** Slower phones get a smaller picture. */
    private fun fitToPhone(took: Long) {
        measured++
        // The processor needs a few frames to wake up, and one slow frame alone says nothing.
        if (measured in 4..30 && took > FRAME_BUDGET_NANOS) slow++
        if (slow >= 5 && step < widths.lastIndex) {
            step++
            measured = 0
            slow = 0
            bitmaps = newBitmaps()
        }
    }

    /** Three in turn, because the screen may still read the last two. */
    private fun newBitmaps() = Array(3) {
        val width = widths[step]
        Bitmap.createBitmap(width, (width / UNLIMITED_SIGN_RATIO).roundToInt(), Bitmap.Config.ARGB_8888)
    }
}
