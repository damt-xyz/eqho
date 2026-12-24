package xyz.damt.eqho.accessibility

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import xyz.damt.eqho.R
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.ThemeMode
import xyz.damt.eqho.ui.EqhoHaptics
import xyz.damt.eqho.ui.PhosphorGlyph

/** One small round Eqho button next to each voice note in view. Plain views, because they come and go while scrolling. */
internal class VoiceNoteButtons(
    private val context: Context,
    private val settings: () -> EqhoSettings,
    private val onTap: (VoiceNoteOnScreen) -> Unit
) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private val shown = mutableListOf<FrameLayout>()

    fun show(notes: List<VoiceNoteOnScreen>) {
        while (shown.size > notes.size) remove(shown.removeAt(shown.lastIndex))
        notes.forEachIndexed { index, note ->
            val place = placeNextTo(note)
            val button = shown.getOrNull(index)
            if (button == null) {
                val added = newButton()
                if (runCatching { windows.addView(added, place) }.isFailure) return
                shown += added
                added.setOnClickListener { tapped(note) }
            } else {
                button.setOnClickListener { tapped(note) }
                runCatching { windows.updateViewLayout(button, place) }
            }
        }
    }

    fun clear() {
        shown.forEach(::remove)
        shown.clear()
    }

    private fun tapped(note: VoiceNoteOnScreen) {
        EqhoHaptics.perform(context, settings().hapticsEnabled, EqhoHaptics.Pattern.TICK)
        clear()
        onTap(note)
    }

    private fun remove(button: FrameLayout) {
        runCatching { windows.removeViewImmediate(button) }
    }

    private fun placeNextTo(note: VoiceNoteOnScreen): WindowManager.LayoutParams {
        val size = px(TOUCH_DP)
        val centerX = voiceNoteButtonCenterX(
            rowLeft = note.row.left,
            rowRight = note.row.right,
            playerLeft = note.player.left,
            playerRight = note.player.right,
            insetPx = px(EDGE_TO_MIDDLE_DP)
        )
        return WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = centerX - size / 2
            y = note.player.centerY() - size / 2
            title = "Eqho voice note"
            // Positions from the chat count from the very top of the screen, camera cut-out included.
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setFitInsetsTypes(0)
        }
    }

    @SuppressLint("SetTextI18n")
    private fun newButton(): FrameLayout {
        val dark = when (settings().themeMode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
        }
        val tile = TextView(context).apply {
            typeface = context.resources.getFont(R.font.phosphor)
            text = PhosphorGlyph.WAVEFORM
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
            setTextColor(if (dark) 0xFF58A6FF.toInt() else 0xFF0969DA.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (dark) 0xFF06070A.toInt() else 0xFFFFFFFF.toInt())
                setStroke(px(1), if (dark) 0xFF343742.toInt() else 0xFFCED4E0.toInt())
            }
            importantForAccessibility = TextView.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        return FrameLayout(context).apply {
            contentDescription = "Transcribe with Eqho"
            addView(tile, FrameLayout.LayoutParams(px(TILE_DP), px(TILE_DP), Gravity.CENTER))
        }
    }

    private fun px(dp: Int) = (dp * density).toInt()

    private companion object {
        const val TOUCH_DP = 48
        const val TILE_DP = 38
        const val EDGE_TO_MIDDLE_DP = 28
    }
}
