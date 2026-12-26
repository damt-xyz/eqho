package xyz.damt.eqho.accessibility

import xyz.damt.eqho.i18n.tr
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import xyz.damt.eqho.R
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.i18n.AppLanguage
import xyz.damt.eqho.share.SharedNote
import xyz.damt.eqho.share.noteDetails
import xyz.damt.eqho.theme.EqhoColors
import xyz.damt.eqho.ui.EqhoHaptics

/** Below the voice note or above it, and how tall the text may get there before it scrolls. */
internal data class TextPlace(val below: Boolean, val maxHeight: Int)

/** Below, unless there is hardly any room left and more of it above. */
internal fun textPlace(noteTop: Int, noteBottom: Int, freeTop: Int, freeBottom: Int, enough: Int, most: Int): TextPlace {
    val below = freeBottom - noteBottom
    val above = noteTop - freeTop
    val useBelow = below >= enough || below >= above
    return TextPlace(useBelow, (if (useBelow) below else above).coerceIn(enough / 2, most))
}

/** The text of one voice note, right under it in the chat. A tap copies it. */
internal class VoiceNoteText(
    private val context: Context,
    private val settings: () -> EqhoSettings,
    private val keyboardTop: () -> Int,
    private val onResized: () -> Unit,
    private val onClose: () -> Unit
) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private var box: TextBox? = null

    val isOpen: Boolean get() = box != null

    fun show(note: VoiceNoteOnScreen, shared: SharedNote) {
        val screen = screenSize()
        val keyboard = keyboardTop().takeIf { it > 0 } ?: (screen.heightPixels - px(48))
        val place = textPlace(
            noteTop = note.row.top,
            noteBottom = note.row.bottom,
            freeTop = px(24 + 60),
            // WhatsApp's own row to write in stays free.
            freeBottom = keyboard - px(64),
            enough = px(150),
            most = (screen.heightPixels * 0.42f).toInt()
        )
        val sent = note.player.left - note.row.left > note.row.right - note.player.right
        val layout = overlayLayout((screen.widthPixels * WIDTH).toInt(), WRAP_CONTENT).apply {
            gravity = (if (sent) Gravity.RIGHT else Gravity.LEFT) or (if (place.below) Gravity.TOP else Gravity.BOTTOM)
            x = px(10)
            y = if (place.below) note.row.bottom + px(2) else screen.heightPixels - note.row.top + px(2)
            title = "Eqho text"
        }
        val open = box
        if (open == null) {
            val added = TextBox(context, overlayColors(context, settings()))
            added.setText(shared, place.maxHeight)
            added.setOnClickListener { copy(added) }
            added.close.setOnClickListener { onClose() }
            added.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (bottom - top != oldBottom - oldTop) added.post(onResized)
            }
            if (runCatching { windows.addView(added, layout) }.isFailure) return
            box = added
            unfold(added, from = if (place.below) -px(10) else px(10))
        } else {
            open.setText(shared, place.maxHeight)
            val now = open.layoutParams as WindowManager.LayoutParams
            if (now.y != layout.y || now.x != layout.x || now.gravity != layout.gravity) {
                runCatching { windows.updateViewLayout(open, layout) }
            }
        }
    }

    fun close() {
        val closing = box ?: return
        box = null
        closing.setOnClickListener(null)
        closing.close.setOnClickListener(null)
        closing.animate().alpha(0f).setDuration(FOLD_MS).withEndAction {
            runCatching { windows.removeViewImmediate(closing) }
        }
    }

    /** Whether the open text lies over the button of [note]. */
    fun covers(note: VoiceNoteOnScreen): Boolean {
        val open = box ?: return false
        val layout = open.layoutParams as? WindowManager.LayoutParams ?: return false
        val top = if (layout.gravity and Gravity.BOTTOM == Gravity.BOTTOM) {
            screenSize().heightPixels - layout.y - open.height
        } else {
            layout.y
        }
        return note.player.centerY() in (top - px(20))..(top + open.height + px(20))
    }

    private fun unfold(view: View, from: Int) {
        view.alpha = 0f
        view.translationY = from.toFloat()
        view.animate().alpha(1f).translationY(0f).setDuration(UNFOLD_MS).setInterpolator(DecelerateInterpolator(1.6f))
    }

    private fun copy(box: TextBox) {
        val text = box.copyable ?: return
        EqhoHaptics.perform(context, settings().hapticsEnabled, EqhoHaptics.Pattern.CONFIRM)
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Eqho transcript", text))
        box.copied = true
    }

    private fun screenSize() = DisplayMetrics().also { metrics ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windows.maximumWindowMetrics.bounds
            metrics.widthPixels = bounds.width()
            metrics.heightPixels = bounds.height()
        } else {
            @Suppress("DEPRECATION")
            windows.defaultDisplay.getRealMetrics(metrics)
        }
    }

    private fun px(dp: Int) = (dp * density).toInt()

    private companion object {
        const val WIDTH = 0.82f
        const val UNFOLD_MS = 200L
        const val FOLD_MS = 110L
    }
}

@SuppressLint("ViewConstructor", "SetTextI18n")
private class TextBox(context: Context, private val colors: EqhoColors) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val words = label(16f, colors.text.toArgb(), R.font.inter_regular).apply {
        setLineSpacing(0f, 1.18f)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val details = label(12f, colors.textMuted.toArgb(), R.font.inter_regular)
    private val action = label(13f, colors.text.toArgb(), R.font.inter_medium)

    /** Small to look at, with a full-size area to tap. */
    val close = ImageButton(context).apply {
        setImageResource(R.drawable.ic_close)
        setColorFilter(colors.textMuted.toArgb())
        background = null
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = tr("Close")
    }
    private val scroll = object : ScrollView(context) {
        var most = Int.MAX_VALUE
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST))
    }

    /** The finished text, or null while there is nothing to copy. */
    var copyable: String? = null
        private set

    /** "Copied" stays for as long as the text is open. */
    var copied = false
        set(value) {
            field = value
            showAction()
        }

    init {
        isForceDarkAllowed = false
        orientation = VERTICAL
        layoutDirection = if (AppLanguage.rightToLeft) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        // GradientDrawable has its own "colors".
        val palette = colors
        background = GradientDrawable().apply {
            cornerRadius = 14 * density
            setColor(palette.surface.toArgb())
            setStroke(density.toInt().coerceAtLeast(1), palette.border.toArgb())
        }
        val side = (14 * density).toInt()
        words.setPaddingRelative(side, (12 * density).toInt(), 0, (2 * density).toInt())
        // The text scrolls by itself, so it passes a plain tap on to the box.
        words.setOnClickListener { performClick() }
        scroll.addView(words, MATCH_PARENT, WRAP_CONTENT)
        val top = LinearLayout(context).apply {
            addView(scroll, LayoutParams(0, WRAP_CONTENT, 1f))
            val tap = (CLOSE_DP * density).toInt()
            val around = ((CLOSE_DP - CROSS_DP) / 2 * density).toInt()
            close.setPadding(around, (14 * density).toInt(), around, tap - ((14 + CROSS_DP) * density).toInt())
            addView(close, LayoutParams(tap, tap))
        }
        addView(top, MATCH_PARENT, WRAP_CONTENT)
        val foot = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(side, (8 * density).toInt(), side, (12 * density).toInt())
            addView(details, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(action, WRAP_CONTENT, WRAP_CONTENT)
        }
        addView(foot, MATCH_PARENT, WRAP_CONTENT)
    }

    fun setText(note: SharedNote, maxHeight: Int) {
        scroll.most = maxHeight - (42 * density).toInt()
        val text = note.error ?: note.text
        if (words.text.toString() != text) words.text = text
        words.setTextColor((if (note.error != null) colors.error else colors.text).toArgb())
        details.text = if (note.done) noteDetails(note).orEmpty() else tr("Listening")
        copyable = note.text.takeIf { note.done && note.error == null }
        showAction()
    }

    private fun showAction() {
        action.text = if (copyable == null) "" else if (copied) tr("Copied") else tr("Copy")
        action.setTextColor((if (copied) colors.accentLine else colors.text).toArgb())
    }

    private fun label(size: Float, color: Int, font: Int) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        typeface = resources.getFont(font)
        includeFontPadding = false
    }

    private companion object {
        const val CLOSE_DP = 48
        const val CROSS_DP = 14
    }
}
