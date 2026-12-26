package xyz.damt.eqho.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.damt.eqho.ffi.renderUnlimitedSign
import xyz.damt.eqho.overlay.OverlaySnapMath
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Width to height of the picture. The glow needs the room around the sign. */
internal const val UNLIMITED_SIGN_RATIO = 300f / 165f

/** Height of the pill's own canvas in the picture, as a share of the picture's width. */
private const val UNIT_SHARE = 114f / 300f

/** Bitmap widths. The pill, which comes first and costs half of the sign, decides which one is used. */
private val WIDTHS = intArrayOf(480, 360, 260)
private const val PILL_BUDGET_NANOS = 7_000_000L

/** How long the light takes to come to rest. */
private const val SLOW_DOWN_S = 1.6f

/**
 * The dictation pill ([morph] 0) that opens into an infinity sign ([morph] 1).
 *
 * The phone's processor draws every frame, beside the main thread, so the light comes to rest
 * [flowSeconds] after [phase] last changed. Without [animated] it is one still picture.
 */
@Composable
internal fun UnlimitedSign(
    phase: Any,
    flowSeconds: Float,
    morph: () -> Float,
    energy: () -> Float,
    lightSpeed: () -> Float,
    isDark: Boolean,
    animated: Boolean,
    modifier: Modifier = Modifier
) {
    val painter = remember { SignPainter() }
    val currentMorph by rememberUpdatedState(morph)
    val currentEnergy by rememberUpdatedState(energy)
    val currentSpeed by rememberUpdatedState(lightSpeed)
    var image by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(phase, isDark, animated) {
        if (!animated) {
            snapshotFlow { currentMorph() }.collect { image = painter.draw(it, currentEnergy(), isDark) }
            return@LaunchedEffect
        }
        var flowed = 0f
        var last = 0L
        while (flowed < flowSeconds + SLOW_DOWN_S) {
            val now = withFrameNanos { it }
            if (!OverlaySnapMath.shouldRenderPillFrame(last, now)) continue
            val passed = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
            last = now
            flowed += passed
            val calmDown = ((flowSeconds + SLOW_DOWN_S - flowed) / SLOW_DOWN_S).coerceIn(0f, 1f)
            painter.clock += passed * currentSpeed() * calmDown
            image = painter.draw(currentMorph(), currentEnergy(), isDark)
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

/** Loads the drawing code ahead of time, so that the first tap on "Unlock" does not wait for it. */
internal suspend fun warmUpUnlimitedSign() {
    withContext(Dispatchers.Default) {
        runCatching { renderUnlimitedSign(8u, 8u, 8f, 0f, 0f, 0f, 0f) }
    }
}

private class SignPainter {
    /** Where the light is. Kept over all phases, so it never jumps. */
    var clock = 1.2f

    private var step = 0
    private var measured = 0
    private var slow = 0
    private var next = 0
    private var bitmaps = newBitmaps()

    suspend fun draw(morph: Float, energy: Float, isDark: Boolean): ImageBitmap? = withContext(Dispatchers.Default) {
        val target = bitmaps[next]
        next = (next + 1) % bitmaps.size
        val started = System.nanoTime()
        val drawn = runCatching {
            renderUnlimitedSign(
                width = target.width.toUInt(),
                height = target.height.toUInt(),
                unit = target.width * UNIT_SHARE,
                timeS = clock,
                morph = morph,
                level = energy,
                light = if (isDark) 0f else 1f
            )
        }.getOrNull()?.takeIf { it.size == target.byteCount } ?: return@withContext null
        target.copyPixelsFromBuffer(ByteBuffer.wrap(drawn))
        if (morph <= 0f) fitToPhone(System.nanoTime() - started)
        target.asImageBitmap()
    }

    /** Slower phones get a smaller picture. Decided on the calm pill, so it never changes in the sign. */
    private fun fitToPhone(took: Long) {
        measured++
        // The processor needs a few frames to wake up, and one slow frame alone says nothing.
        if (measured in 4..30 && took > PILL_BUDGET_NANOS) slow++
        if (slow >= 5 && step < WIDTHS.lastIndex) {
            step++
            measured = 0
            slow = 0
            bitmaps = newBitmaps()
        }
    }

    /** Three in turn, because the screen may still read the last two. */
    private fun newBitmaps() = Array(3) {
        val width = WIDTHS[step]
        Bitmap.createBitmap(width, (width / UNLIMITED_SIGN_RATIO).roundToInt(), Bitmap.Config.ARGB_8888)
    }
}
