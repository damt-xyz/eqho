package xyz.damt.eqho.accessibility

import xyz.damt.eqho.i18n.tr
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import androidx.compose.ui.graphics.toArgb
import xyz.damt.eqho.R
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.ThemeMode
import xyz.damt.eqho.theme.DarkEqhoColors
import xyz.damt.eqho.theme.DarkLanguageTabColors
import xyz.damt.eqho.theme.EqhoColors
import xyz.damt.eqho.theme.LightEqhoColors
import xyz.damt.eqho.theme.LightLanguageTabColors
import xyz.damt.eqho.ui.EqhoHaptics

/** What a button shows. [progress] is null until Eqho knows how far it is. */
internal data class NoteButtonLook(
    val working: Boolean = false,
    val progress: Float? = null,
    val read: Boolean = false,
    val open: Boolean = false
)

/** One small round Eqho button next to each voice note in view. Plain views, because they come and go while scrolling. */
internal class VoiceNoteButtons(
    private val context: Context,
    private val settings: () -> EqhoSettings,
    private val onTap: (VoiceNoteOnScreen) -> Unit
) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private val shown = mutableListOf<NoteButtonView>()

    fun show(notes: List<Pair<VoiceNoteOnScreen, NoteButtonLook>>) {
        val colors = overlayColors(context, settings())
        // The theme was switched while the chat was open.
        if (shown.any { it.colors !== colors }) clear()
        while (shown.size > notes.size) remove(shown.removeAt(shown.lastIndex))
        notes.forEachIndexed { index, (note, look) ->
            val place = placeNextTo(note)
            val button = shown.getOrNull(index)
            if (button == null) {
                val added = NoteButtonView(context, colors)
                if (runCatching { windows.addView(added, place) }.isFailure) return
                shown += added
                added.alpha = 0f
                added.animate().alpha(1f).setDuration(APPEAR_MS)
                bind(added, note, look)
            } else {
                bind(button, note, look)
                val now = button.layoutParams as WindowManager.LayoutParams
                if (now.x != place.x || now.y != place.y) runCatching { windows.updateViewLayout(button, place) }
            }
        }
    }

    fun clear() {
        shown.forEach(::remove)
        shown.clear()
    }

    private fun bind(button: NoteButtonView, note: VoiceNoteOnScreen, look: NoteButtonLook) {
        button.look = look
        button.setOnClickListener {
            EqhoHaptics.perform(context, settings().hapticsEnabled, EqhoHaptics.Pattern.TICK)
            onTap(note)
        }
    }

    private fun remove(button: View) {
        runCatching { windows.removeViewImmediate(button) }
    }

    private fun placeNextTo(note: VoiceNoteOnScreen): WindowManager.LayoutParams {
        val size = (TOUCH_DP * density).toInt()
        val centerX = voiceNoteButtonCenterX(
            rowLeft = note.row.left,
            rowRight = note.row.right,
            playerLeft = note.player.left,
            playerRight = note.player.right,
            insetPx = (EDGE_TO_MIDDLE_DP * density).toInt()
        )
        return overlayLayout(size, size).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = centerX - size / 2
            y = note.player.centerY() - size / 2
            title = "Eqho voice note"
        }
    }

    private companion object {
        const val TOUCH_DP = 48
        const val EDGE_TO_MIDDLE_DP = 28
        const val APPEAR_MS = 140L
    }
}

/** A window over the chat that never takes the keyboard away from it. */
internal fun overlayLayout(width: Int, height: Int) = WindowManager.LayoutParams(
    width,
    height,
    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
    PixelFormat.TRANSLUCENT
).apply {
    // Positions from the chat count from the very top of the screen, camera cut-out included.
    layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    } else {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setFitInsetsTypes(0)
}

internal fun overlayColors(context: Context, settings: EqhoSettings): EqhoColors {
    val dark = when (settings.themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    }
    return if (dark) DarkEqhoColors else LightEqhoColors
}

/**
 * The button itself: a calm circle with a T and lines of text, dark on white or white on dark like the
 * app, with a thin grey outline so it stands out from the chat. Blue is only the ring that fills up
 * while Eqho listens and the small check on notes that were read. An arrow folds the open text away.
 */
@SuppressLint("ViewConstructor")
private class NoteButtonView(context: Context, val colors: EqhoColors) : View(context) {
    init {
        isForceDarkAllowed = false
    }

    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val icon = context.getDrawable(R.drawable.ic_voice_note_text)!!.mutate()
    private val path = Path()
    private var workingSince = 0L
    private var ring = 0f

    var look = NoteButtonLook()
        set(value) {
            if (value == field && contentDescription != null) return
            if (value.working && !field.working) {
                workingSince = SystemClock.uptimeMillis()
                ring = 0f
            }
            field = value
            contentDescription = when {
                value.working -> tr("Eqho is transcribing")
                value.open -> tr("Hide the text")
                value.read -> tr("Show the text")
                else -> tr("Transcribe with Eqho")
            }
            invalidate()
        }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val y = height / 2f
        fill.color = if (colors.isDark) colors.surfaceTertiary.toArgb() else colors.surface.toArgb()
        canvas.drawCircle(x, y, dp(TILE_RADIUS), fill)
        if (!look.working) {
            line.color = (if (colors.isDark) DarkLanguageTabColors else LightLanguageTabColors).chosenLine.toArgb()
            line.strokeWidth = dp(1f)
            canvas.drawCircle(x, y, dp(TILE_RADIUS), line)
        }
        if (look.open) {
            line.color = colors.text.toArgb()
            line.strokeWidth = dp(2.4f)
            path.rewind()
            path.moveTo(x - dp(6f), y + dp(3f))
            path.lineTo(x, y - dp(3f))
            path.lineTo(x + dp(6f), y + dp(3f))
            canvas.drawPath(path, line)
        } else {
            val half = dp(10f).toInt()
            icon.setBounds(x.toInt() - half, y.toInt() - half, x.toInt() + half, y.toInt() + half)
            icon.setTint((if (look.read && !look.working) colors.textSubtle else colors.text).toArgb())
            icon.draw(canvas)
        }
        if (look.working) drawRing(canvas, x, y) else if (look.read && !look.open) drawCheck(canvas, x + dp(12f), y + dp(12f))
    }

    private fun drawRing(canvas: Canvas, x: Float, y: Float) {
        val time = SystemClock.uptimeMillis() - workingSince
        // A text that is already there comes within a moment. No ring flashes up for that.
        val visible = ((time - RING_WAIT_MS) / 200f).coerceIn(0f, 1f)
        val radius = dp(TILE_RADIUS + 1.5f)
        line.strokeWidth = dp(2.5f)
        line.color = colors.accentLine.toArgb()
        line.alpha = (45 * visible).toInt()
        canvas.drawCircle(x, y, radius, line)
        line.alpha = (255 * visible).toInt()
        val moves = ValueAnimator.areAnimatorsEnabled()
        val progress = look.progress?.takeIf { it > 0.02f }
        if (progress == null) {
            val start = if (moves) time % SPIN_MS * 360f / SPIN_MS else 0f
            canvas.drawArc(x - radius, y - radius, x + radius, y + radius, start - 90f, 80f, false, line)
        } else {
            ring = if (moves) ring + (progress - ring) * 0.12f else progress
            canvas.drawArc(x - radius, y - radius, x + radius, y + radius, -90f, 360f * ring, false, line)
        }
        if (moves) postInvalidateOnAnimation()
    }

    private fun drawCheck(canvas: Canvas, x: Float, y: Float) {
        fill.color = (if (colors.isDark) colors.surfaceTertiary else colors.surface).toArgb()
        canvas.drawCircle(x, y, dp(7.5f), fill)
        fill.color = colors.accentFill.toArgb()
        canvas.drawCircle(x, y, dp(6f), fill)
        line.color = android.graphics.Color.WHITE
        line.strokeWidth = dp(1.6f)
        path.rewind()
        path.moveTo(x - dp(2.6f), y + dp(0.2f))
        path.lineTo(x - dp(0.7f), y + dp(2.1f))
        path.lineTo(x + dp(2.7f), y - dp(1.8f))
        canvas.drawPath(path, line)
    }

    private fun dp(value: Float) = value * density

    private companion object {
        const val TILE_RADIUS = 17f
        const val SPIN_MS = 1_100L
        const val RING_WAIT_MS = 150L
    }
}
