package xyz.damt.eqho.accessibility

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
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
import xyz.damt.eqho.share.SharedNote
import xyz.damt.eqho.share.noteDetails
import xyz.damt.eqho.theme.EqhoColors
import xyz.damt.eqho.ui.EqhoHaptics
import kotlin.math.hypot

/** Below the voice note or above it, and how tall the text may get there before it scrolls. */
internal data class TextPlace(val below: Boolean, val maxHeight: Int)

/** Below, unless there is hardly any room left and more of it above. */
internal fun textPlace(noteTop: Int, noteBottom: Int, freeTop: Int, freeBottom: Int, enough: Int, most: Int): TextPlace {
    val below = freeBottom - noteBottom
    val above = noteTop - freeTop
    val useBelow = below >= enough || below >= above
    return TextPlace(useBelow, (if (useBelow) below else above).coerceIn(enough / 2, most))
}

/** Where a pinned text goes: where the user dragged it, but always whole on the screen and above the keyboard. */
internal fun pinnedPlace(wantedX: Int, wantedY: Int, width: Int, height: Int, screenWidth: Int, freeTop: Int, freeBottom: Int): Pair<Int, Int> =
    wantedX.coerceIn(0, (screenWidth - width).coerceAtLeast(0)) to
        wantedY.coerceIn(freeTop, (freeBottom - height).coerceAtLeast(freeTop))

/**
 * The text of one voice note, right under it in the chat. A tap copies it. Pinned, it stays on the
 * screen while the chat moves or another app is open, and its header drags it around.
 */
internal class VoiceNoteText(
    private val context: Context,
    private val settings: () -> EqhoSettings,
    private val keyboardTop: () -> Int,
    private val onMoved: () -> Unit,
    private val onClose: () -> Unit,
    private val onPin: () -> Unit,
    private val onUnpin: (backToNote: Boolean) -> Unit
) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private var box: TextBox? = null
    private var pinned: TextBox? = null
    private var pinnedX = 0
    private var pinnedY = 0

    /** The text that is on the clipboard as far as Eqho knows. */
    private var copied: String? = null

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
            added.setText(shared, place.maxHeight, copied)
            added.setOnClickListener { copy(added) }
            added.close.setOnClickListener { if (added === pinned) unpin(backToNote = false) else onClose() }
            added.pin.setOnClickListener { if (added === pinned) unpin(backToNote = true) else pin(added) }
            added.onDrag = { dx, dy -> if (added === pinned) dragTo(pinnedX + dx, pinnedY + dy) }
            added.onDropped = onMoved
            added.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (bottom - top != oldBottom - oldTop) added.post { if (added === pinned) keepPinnedInView() else onMoved() }
            }
            if (runCatching { windows.addView(added, layout) }.isFailure) return
            box = added
            unfold(added, from = if (place.below) -px(10) else px(10))
        } else {
            open.setText(shared, place.maxHeight, copied)
            val now = open.layoutParams as WindowManager.LayoutParams
            if (now.y != layout.y || now.x != layout.x || now.gravity != layout.gravity) {
                runCatching { windows.updateViewLayout(open, layout) }
            }
        }
    }

    private fun pin(open: TextBox) {
        closePinned()
        box = null
        pinned = open
        val at = IntArray(2).also(open::getLocationOnScreen)
        pinnedX = at[0]
        pinnedY = at[1]
        open.isPinned = true
        EqhoHaptics.perform(context, settings().hapticsEnabled, EqhoHaptics.Pattern.TICK)
        keepPinnedInView()
        onPin()
    }

    private fun unpin(backToNote: Boolean) {
        closePinned()
        onUnpin(backToNote)
    }

    private fun dragTo(x: Int, y: Int) {
        val open = pinned ?: return
        val (inX, inY) = placeFor(open, x, y)
        pinnedX = inX
        pinnedY = inY
        keepPinnedInView()
    }

    /** Moves out of the way of the keyboard, and back when it closes. */
    fun keepPinnedInView() {
        val open = pinned ?: return
        val (x, y) = placeFor(open, pinnedX, pinnedY)
        val layout = open.layoutParams as WindowManager.LayoutParams
        val inPlace = layout.gravity == (Gravity.TOP or Gravity.LEFT) && layout.x == x && layout.y == y
        if (inPlace) return
        layout.gravity = Gravity.TOP or Gravity.LEFT
        layout.x = x
        layout.y = y
        runCatching { windows.updateViewLayout(open, layout) }
    }

    private fun placeFor(open: TextBox, x: Int, y: Int): Pair<Int, Int> {
        val screen = screenSize()
        val keyboard = keyboardTop()
        return pinnedPlace(
            wantedX = x,
            wantedY = y,
            width = open.width,
            height = open.height,
            screenWidth = screen.widthPixels,
            freeTop = px(28),
            freeBottom = if (keyboard > 0) keyboard - px(64) else screen.heightPixels - px(24)
        )
    }

    fun closePinned() {
        pinned?.let(::foldAway)
        pinned = null
    }

    fun close() {
        box?.let(::foldAway)
        box = null
    }

    private fun foldAway(closing: TextBox) {
        listOf(closing, closing.close, closing.pin).forEach { it.setOnClickListener(null) }
        closing.animate().alpha(0f).setDuration(FOLD_MS).withEndAction {
            runCatching { windows.removeViewImmediate(closing) }
        }
    }

    /** Whether an open text lies over the button of [note]. */
    fun covers(note: VoiceNoteOnScreen): Boolean = pinnedCovers(note) || openCovers(note)

    private fun pinnedCovers(note: VoiceNoteOnScreen): Boolean {
        val open = pinned ?: return false
        val layout = open.layoutParams as? WindowManager.LayoutParams ?: return false
        return note.player.centerY() in (layout.y - px(20))..(layout.y + open.height + px(20)) &&
            buttonCenterX(note, density) in (layout.x - px(20))..(layout.x + open.width + px(20))
    }

    private fun openCovers(note: VoiceNoteOnScreen): Boolean {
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
        copied = text
        listOfNotNull(this.box, pinned).forEach { it.showCopied(text) }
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

@SuppressLint("ViewConstructor", "SetTextI18n", "ClickableViewAccessibility")
private class TextBox(context: Context, private val colors: EqhoColors) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val words = label(16f, R.font.inter_regular).apply {
        setLineSpacing(0f, 1.18f)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val details = label(12f, R.font.inter_regular).apply {
        setTextColor(colors.textMuted.toArgb())
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val copy = label(13f, R.font.inter_medium)
    val pin = iconButton(R.drawable.ic_pin, "Keep on screen")
    val close = iconButton(R.drawable.ic_close, "Close")
    private val scroll = object : ScrollView(context) {
        var most = Int.MAX_VALUE
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST))
    }
    private val grip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.textSubtle.toArgb() }

    var onDrag: (dx: Int, dy: Int) -> Unit = { _, _ -> }
    var onDropped: () -> Unit = {}

    /** The finished text, or null while there is nothing to copy. */
    var copyable: String? = null
        private set

    var isPinned = false
        set(value) {
            field = value
            pin.setImageResource(if (value) R.drawable.ic_pin_filled else R.drawable.ic_pin)
            pin.setColorFilter((if (value) colors.text else colors.textMuted).toArgb())
            pin.contentDescription = if (value) "Do not keep on screen" else "Keep on screen"
            invalidate()
        }

    init {
        orientation = VERTICAL
        // GradientDrawable has its own "colors".
        val palette = colors
        background = GradientDrawable().apply {
            cornerRadius = 14 * density
            setColor(palette.surface.toArgb())
            setStroke(density.toInt().coerceAtLeast(1), palette.border.toArgb())
        }
        val side = px(14)
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(side, 0, px(2), 0)
            addView(details, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(copy, WRAP_CONTENT, WRAP_CONTENT)
            addView(pin, LayoutParams(px(HEADER_DP), px(HEADER_DP)).apply { marginStart = px(6) })
            addView(close, LayoutParams(px(HEADER_DP), px(HEADER_DP)))
            setOnTouchListener(Dragging())
        }
        addView(header, MATCH_PARENT, px(HEADER_DP))
        words.setPadding(side, 0, side, px(14))
        // The text scrolls by itself, so it passes a plain tap on to the box.
        words.setOnClickListener { performClick() }
        scroll.addView(words, MATCH_PARENT, WRAP_CONTENT)
        addView(scroll, MATCH_PARENT, WRAP_CONTENT)
    }

    fun setText(note: SharedNote, maxHeight: Int, copied: String?) {
        scroll.most = maxHeight - px(HEADER_DP)
        val text = note.error ?: note.text
        if (words.text.toString() != text) words.text = text
        words.setTextColor((if (note.error != null) colors.error else colors.text).toArgb())
        details.text = if (note.done) noteDetails(note).orEmpty() else "Listening"
        copyable = note.text.takeIf { note.done && note.error == null }
        copy.visibility = if (copyable == null) View.GONE else View.VISIBLE
        pin.visibility = copy.visibility
        showCopied(copied)
    }

    /** "Copied" stays until another text is copied. */
    fun showCopied(copied: String?) {
        val here = copyable != null && copyable == copied
        copy.text = if (here) "Copied" else "Copy"
        copy.setTextColor((if (here) colors.accentLine else colors.text).toArgb())
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!isPinned) return
        val half = 14 * density
        canvas.drawRoundRect(width / 2f - half, 5 * density, width / 2f + half, 8 * density, 2 * density, 2 * density, grip)
    }

    /** Drags the pinned box by its header. A plain tap there copies, like anywhere else. */
    private inner class Dragging : OnTouchListener {
        private var lastX = 0f
        private var lastY = 0f
        private var moved = false

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            if (!isPinned) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.rawX
                    lastY = event.rawY
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - lastX
                    val dy = event.rawY - lastY
                    if (!moved && hypot(dx, dy) < ViewConfiguration.get(context).scaledTouchSlop) return true
                    moved = true
                    onDrag(dx.toInt(), dy.toInt())
                    lastX += dx.toInt()
                    lastY += dy.toInt()
                }
                MotionEvent.ACTION_UP -> if (moved) onDropped() else performClick()
            }
            return true
        }
    }

    private fun iconButton(icon: Int, says: String) = ImageButton(context).apply {
        setImageResource(icon)
        setColorFilter(colors.textMuted.toArgb())
        background = null
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(px(15), px(15), px(15), px(15))
        contentDescription = says
    }

    private fun label(size: Float, font: Int) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        typeface = resources.getFont(font)
        includeFontPadding = false
    }

    private fun px(dp: Int) = (dp * density).toInt()

    private companion object {
        const val HEADER_DP = 48
    }
}
