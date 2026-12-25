package xyz.damt.eqho.accessibility

import xyz.damt.eqho.script.needsSpaceBetween
import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import xyz.damt.eqho.data.EqhoPreferencesStore
import xyz.damt.eqho.diagnostics.DiagnosticLevel
import xyz.damt.eqho.diagnostics.EqhoDiagnostics
import xyz.damt.eqho.overlay.EqhoOverlayService
import xyz.damt.eqho.share.VoiceNotesActivity
import xyz.damt.eqho.share.VoiceNotesFolder
import xyz.damt.eqho.share.WHATSAPP_PACKAGE
import java.util.concurrent.Executors

data class TextSpliceResult(
    val text: String,
    val cursorIndex: Int
)

/**
 * Determines whether the AccessibilityNodeInfo's current text represents placeholder hint text
 * rather than user-entered content.
 *
 * Standard Android EditTexts set `isShowingHintText = true`, but custom chat composers such as
 * WhatsApp (`MentionableEntry`), Telegram, and Messenger often expose the placeholder string
 * (e.g. `"Message"`) inside `node.text` while reporting `isShowingHintText = false` and keeping
 * the cursor at `0` or `-1`. Checking `hintText` and `contentDescription` alongside zero/unset
 * selection prevents prepending `"Message "` to dictated text without ever wiping real text
 * typed by the user (where cursor selection advances to `text.length`).
 */
internal fun isEffectivePlaceholderHint(
    existingText: String,
    isShowingHint: Boolean,
    hintText: String?,
    contentDescription: String?,
    selectionStart: Int,
    selectionEnd: Int
): Boolean {
    if (isShowingHint) return true
    if (existingText.isEmpty()) return true
    val cursorAtZeroOrUnset = selectionStart <= 0 && selectionEnd <= 0
    if (!cursorAtZeroOrUnset) return false
    val trimmed = existingText.trim()
    val cleanHint = hintText?.trim().orEmpty()
    if (cleanHint.isNotEmpty() && trimmed.equals(cleanHint, ignoreCase = true)) {
        return true
    }
    val cleanDesc = contentDescription?.trim().orEmpty()
    if (cleanDesc.isNotEmpty() && trimmed.equals(cleanDesc, ignoreCase = true)) {
        return true
    }
    return false
}

/**
 * Messaging / chat packages whose custom EditText composers (e.g. WhatsApp `MentionableEntry`)
 * frequently expose localized placeholder hints (such as "Message", "Mensaje", "Nachricht")
 * inside `node.text` while reporting `isShowingHintText = false` and `hintText = null`.
 *
 * When `node.text` is non-empty and unflagged as a hint inside these apps (or whenever
 * Accessibility reports an unset/zero selection on a non-empty node), routing insertion through
 * `ACTION_PASTE` delegates directly to the target EditText's real `Editable` buffer so the
 * placeholder disappears naturally and real typed text is preserved at the blinking cursor.
 */
private val CUSTOM_HINT_COMPOSER_PACKAGES = setOf(
    "com.whatsapp",
    "com.whatsapp.w4b",
    "org.telegram.messenger",
    "org.telegram.messenger.web",
    "com.facebook.orca",
    "com.instagram.android",
    "com.viber.voip",
    "com.discord"
)

internal fun shouldPreferPasteOverSetText(
    existingText: String,
    isEffectiveHint: Boolean,
    selectionStart: Int,
    selectionEnd: Int,
    hintText: String?,
    packageName: String?
): Boolean {
    if (isEffectiveHint || existingText.isEmpty()) return false
    // Unset or zero cursor selection alongside non-empty text strongly signals an unflagged
    // placeholder hint (or a custom view not reporting selection); ACTION_PASTE is always safer.
    if (selectionStart <= 0 && selectionEnd <= 0) return true
    // Exact match against hintText even if selection is positive: ACTION_PASTE clears real hints
    // while safely appending if the user genuinely typed that exact word.
    val cleanHint = hintText?.trim().orEmpty()
    if (cleanHint.isNotEmpty() && existingText.trim().equals(cleanHint, ignoreCase = true)) {
        return true
    }
    // Custom chat composers (WhatsApp, Telegram, Messenger, etc.) can populate localized hints in
    // node.text with hintText=null and isShowingHintText=false; ACTION_PASTE talks directly to
    // the real Editable buffer so placeholder strings like "Message" are never written as text.
    val pkg = packageName?.trim()?.lowercase().orEmpty()
    if (pkg in CUSTOM_HINT_COMPOSER_PACKAGES) return true
    return false
}

/**
 * Computes whether an `ACTION_PASTE` insertion should prepend a separating space.
 * Never prepends a leading space when the field is showing a hint or the cursor sits at `0`/`-1`
 * (empty box or start of line), unless [forceLeadingSpace] is explicitly requested for a
 * subsequent live-streamed clause.
 */
internal fun shouldPrependSpaceForPaste(
    existingText: String,
    isEffectiveHint: Boolean,
    selectionStart: Int,
    selectionEnd: Int,
    forceLeadingSpace: Boolean,
    insertText: String = "a"
): Boolean {
    if (isEffectiveHint || existingText.isEmpty()) return forceLeadingSpace
    if (selectionStart <= 0 && selectionEnd <= 0) return forceLeadingSpace
    val cursorPos = selectionStart.coerceIn(1, existingText.length)
    return needsSpaceBetween(existingText.substring(0, cursorPos), insertText)
}

/**
 * Pure-Kotlin helper that splices dictated text into an existing field value at the active
 * selection/cursor range, automatically ignoring placeholder hint text and inserting a single
 * space when continuing right after non-whitespace text.
 */
fun spliceTextAtSelection(
    existingText: String,
    isShowingHint: Boolean,
    selectionStart: Int,
    selectionEnd: Int,
    insertText: String,
    forceLeadingSpace: Boolean = false
): TextSpliceResult {
    val cleanInsert = insertText.trim()
    if (cleanInsert.isEmpty()) {
        val base = if (isShowingHint) "" else existingText
        return TextSpliceResult(base, base.length)
    }

    val base = if (isShowingHint) "" else existingText
    if (base.isEmpty()) {
        val out = if (forceLeadingSpace) " $cleanInsert" else cleanInsert
        return TextSpliceResult(out, out.length)
    }

    val start: Int
    val end: Int
    if (selectionStart in 0..base.length && selectionEnd in 0..base.length) {
        start = minOf(selectionStart, selectionEnd)
        end = maxOf(selectionStart, selectionEnd)
    } else {
        start = base.length
        end = base.length
    }

    val prefix = base.substring(0, start)
    val suffix = base.substring(end)
    val needsLeadingSpace = if (prefix.isNotEmpty()) needsSpaceBetween(prefix, cleanInsert) else forceLeadingSpace
    val needsTrailingSpace = needsSpaceBetween(cleanInsert, suffix)

    val injected = buildString {
        if (needsLeadingSpace) append(' ')
        append(cleanInsert)
        if (needsTrailingSpace) append(' ')
    }

    val combined = prefix + injected + suffix
    val cursorPos = prefix.length + (if (needsLeadingSpace) 1 else 0) + cleanInsert.length
    return TextSpliceResult(combined, cursorPos)
}

/**
 * Check whether an Android InputType bitmask represents a sensitive password/PIN field.
 */
fun isSensitiveInputType(inputType: Int): Boolean {
    if (inputType == InputType.TYPE_NULL) return false
    val cls = inputType and InputType.TYPE_MASK_CLASS
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    return when (cls) {
        InputType.TYPE_CLASS_TEXT ->
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD

        InputType.TYPE_CLASS_NUMBER ->
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD

        else -> false
    }
}

/**
 * Pure-Kotlin check ensuring a `TYPE_INPUT_METHOD` window represents an actually open soft
 * keyboard onscreen, filtering out 0-height, offscreen, or system navigation host frames on
 * Android 11-15 OEM ROMs.
 */
internal fun isVisibleSoftKeyboardBounds(
    left: Int,
    top: Int,
    right: Int,
    bottom: Int,
    screenHeightPx: Int,
    density: Float
): Boolean {
    val safeDensity = density.coerceAtLeast(0.75f)
    val width = right - left
    val height = bottom - top
    val minKeyboardHeightPx = (110f * safeDensity).toInt()
    val bottomEdgeMarginPx = (80f * safeDensity).toInt()
    if (width <= 0 || height < minKeyboardHeightPx) return false
    if (bottom <= 0) return false
    if (screenHeightPx > 0 && top >= screenHeightPx - bottomEdgeMarginPx) return false
    return true
}

/**
 * Pure-Kotlin filter distinguishing a real soft-keyboard top edge (e.g. `top = 1503` on a `2400px`
 * display) from fullscreen transparent IME host frames (e.g. OxygenOS / Gboard `frame=[0, 103, 1080, 2400]`
 * right under the status bar). Prevents the floating overlay button from jumping to the top of the screen
 * whenever Android transiently reports the outer IME host frame during keystrokes.
 */
internal fun isPlausibleKeyboardAnchorTopY(
    top: Int,
    bottom: Int,
    screenHeightPx: Int,
    density: Float
): Boolean {
    if (!isVisibleSoftKeyboardBounds(0, top, 1080, bottom, screenHeightPx, density)) return false
    if (screenHeightPx <= 0) return top > 0
    val minPlausibleTopPx = (screenHeightPx * 0.30f).toInt()
    val maxKeyboardHeightPx = (screenHeightPx * 0.72f).toInt()
    val height = bottom - top
    return top >= minPlausibleTopPx && height <= maxKeyboardHeightPx
}

/**
 * Pure-Kotlin helper that decides whether an idle floating bubble anchored for the current typing
 * session should reposition when a new keyboard top Y arrives.
 *
 * Once anchored for an open keyboard session, ignores small/transient Gboard height jitter
 * (key-press popups, suggestion strip toggles, fullscreen host glitches) and only moves if the
 * keyboard would actually collide with the bubble. While the keyboard is still opening
 * ([keyboardSettling]) it follows every change: the suggestion strip often arrives last, and the
 * bubble would otherwise stay on top of the message box and its send button.
 */
internal fun shouldRepositionAnchoredBubble(
    alreadyAnchoredInSession: Boolean,
    currentBubbleY: Int,
    bubbleHeightPx: Int,
    imeTopY: Int,
    density: Float,
    keyboardSettling: Boolean = false
): Boolean {
    if (imeTopY <= 0) return false
    if (!alreadyAnchoredInSession || keyboardSettling) return true
    val minClearancePx = (16f * density.coerceAtLeast(0.75f)).toInt()
    return (currentBubbleY + bubbleHeightPx) > (imeTopY - minClearancePx)
}

/**
 * Pure-Kotlin keyboard-only visibility predicate for the Floating Eqho Trigger.
 *
 * Shows the floating trigger strictly when the soft keyboard (IME) is actively open
 * AND the currently focused field is NOT a sensitive password/PIN input. Passively focused
 * text boxes while the keyboard is closed must NOT show the floating button. The trigger
 * also never shows on top of Eqho's own typing keyboard ([ownImeVisible]).
 */
internal fun shouldShowFloatingBubbleForTypingContext(
    imeWindowVisible: Boolean,
    isSensitiveField: Boolean,
    ownImeVisible: Boolean = false
): Boolean = imeWindowVisible && !isSensitiveField && !ownImeVisible

/**
 * True when an IME window belongs to Eqho's own input method ([windowRootPackageName]
 * is Eqho's app package). The floating trigger must not float on top of our own
 * keyboard, and it must never start a second dictation session there.
 */
internal fun isOwnImeWindow(
    windowRootPackageName: String?,
    ownImePackageName: String?
): Boolean = windowRootPackageName != null && windowRootPackageName == ownImePackageName

/**
 * Optional, user-enabled Accessibility Service for hands-free offline voice dictation:
 *  1. Detects when the soft keyboard is actively open on a non-sensitive input so the Floating Eqho
 *     Trigger appears ONLY while typing and hides automatically when browsing or watching video.
 *  2. Directly inserts offline transcribed text into the active text input field (with automatic
 *     clipboard fallback if an editor blocks programmatic insertion).
 *  3. Puts a button next to each voice note in an open WhatsApp chat, only after the user turned
 *     that on. See [VoiceNoteSpotter] for the little it looks at.
 *
 * Strict privacy & safety guarantees:
 *  - Never logs, stores, or transmits screen text, window hierarchies, or foreground app names.
 *  - Explicitly ignores password and PIN fields (`isPassword` / password InputType variations).
 *  - Performs zero autonomous UI navigation, button tapping, or background screen scraping.
 */
class EqhoAccessibilityService : AccessibilityService() {

    companion object {
        private const val SCROLL_SETTLE_MS = 220L
        private const val CONTENT_SETTLE_MS = 250L
        private const val CHAT_EVENTS =
            AccessibilityEvent.TYPE_VIEW_SCROLLED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED

        private const val HIDE_DEBOUNCE_MS = 160L
        private const val CACHED_NODE_TTL_MS = 30_000L

        @Volatile
        private var activeInstance: EqhoAccessibilityService? = null

        private val _isServiceConnected = MutableStateFlow(false)
        val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

        private val _isTypingContextActive = MutableStateFlow(false)
        val isTypingContextActive: StateFlow<Boolean> = _isTypingContextActive.asStateFlow()

        /**
         * Top Y coordinate (screen pixels) of the active soft keyboard (IME) window when visible,
         * or `0` when no IME window is currently open. Used to anchor the compact floating pill
         * dead-center right above the keyboard.
         */
        private val _imeTopY = MutableStateFlow(0)
        val imeTopY: StateFlow<Int> = _imeTopY.asStateFlow()

        fun insertTextIntoFocusedField(
            text: String,
            forceLeadingSpace: Boolean = false
        ): Boolean {
            return activeInstance?.insertTextInternal(text, forceLeadingSpace) == true
        }

        fun charBeforeCursor(): String {
            return activeInstance?.charBeforeCursorInternal().orEmpty()
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingHideRunnable: Runnable? = null

    private var preferences: EqhoPreferencesStore? = null
    private var voiceNotes: VoiceNotesInChat? = null
    private var watchingVoiceNotes = false
    private val spotter = Executors.newSingleThreadExecutor()
    private val spotVoiceNotes = Runnable { spotVoiceNotes() }

    /** Counts up whenever the chat moves, so an answer from before the move is dropped. */
    private var chatMoves = 0

    @Volatile
    private var lastFocusedEditableNode: AccessibilityNodeInfo? = null

    @Volatile
    private var lastFocusedEditableTimestampMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        _isServiceConnected.value = true
        val store = EqhoPreferencesStore(this)
        preferences = store
        voiceNotes = VoiceNotesInChat(this, store, keyboardTop = { _imeTopY.value }, openCard = ::openVoiceNoteCard)
        EqhoDiagnostics.record("Accessibility", "EqhoAccessibilityService connected")
        refreshTypingContext()

        // Ensure the floating pill service is running when the user enables Accessibility
        // and has overlay + mic permissions granted.
        runCatching {
            val prefs = EqhoPreferencesStore(this)
            val settings = prefs.settings.value
            prefs.close()
            if (settings.floatingPillEnabled && !EqhoOverlayService.isRunning.value) {
                EqhoOverlayService.startBubble(this)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                if (watchingVoiceNotes && event.packageName == WHATSAPP_PACKAGE) {
                    hideVoiceNotes()
                    lookForVoiceNotesIn(SCROLL_SETTLE_MS)
                }
            }

            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                // A playing voice note changes all the time, so a look that is due is not put off.
                if (watchingVoiceNotes && event.packageName == WHATSAPP_PACKAGE &&
                    !mainHandler.hasCallbacks(spotVoiceNotes)
                ) {
                    mainHandler.postDelayed(spotVoiceNotes, CONTENT_SETTLE_MS)
                }
            }

            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> {
                refreshTypingContext()
            }
        }
    }

    override fun onInterrupt() {
        // No continuous audio or speech feedback to interrupt
    }

    override fun onDestroy() {
        pendingHideRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingHideRunnable = null
        clearCachedNode()
        watchingVoiceNotes = false
        hideVoiceNotes()
        voiceNotes?.close()
        voiceNotes = null
        spotter.shutdownNow()
        preferences?.close()
        activeInstance = null
        _isServiceConnected.value = false
        _isTypingContextActive.value = false
        _imeTopY.value = 0
        EqhoDiagnostics.record("Accessibility", "EqhoAccessibilityService disconnected")
        super.onDestroy()
    }

    private data class SoftKeyboardWindowMetrics(
        val visible: Boolean,
        val anchorTopY: Int?,
        val ownImeVisible: Boolean
    )

    private fun inspectSoftKeyboardWindows(
        interactiveWindows: List<AccessibilityWindowInfo>
    ): SoftKeyboardWindowMetrics {
        val bounds = Rect()
        val region = Region()
        val metrics = resources.displayMetrics
        val screenHeight = metrics.heightPixels
        val density = metrics.density
        val ownPackage = packageName
        var anyVisible = false
        var ownImeVisible = false
        var bestAnchorTopY: Int? = null

        for (win in interactiveWindows) {
            if (win.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue

            // Eqho's own typing keyboard: no floating button on top of it (and
            // never two dictation sessions at once). It is skipped entirely.
            val windowRootPackage = runCatching {
                win.root?.packageName?.toString()
            }.getOrNull()
            val isOwnIme = isOwnImeWindow(windowRootPackage, ownPackage)
            if (isOwnIme) {
                ownImeVisible = true
                continue
            }

            // On API 33+, getRegionInScreen() returns the actual touchable keyboard region
            // (e.g. [0, 1503, 1080, 2400]) rather than the fullscreen transparent IME container
            // frame (e.g. [0, 103, 1080, 2400] on OxygenOS / Gboard).
            val hasBounds = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    region.setEmpty()
                    win.getRegionInScreen(region)
                    if (!region.isEmpty) {
                        bounds.set(region.bounds)
                        true
                    } else {
                        win.getBoundsInScreen(bounds)
                        true
                    }
                } else {
                    win.getBoundsInScreen(bounds)
                    true
                }
            }.getOrDefault(false)
            if (!hasBounds) continue

            val visible = isVisibleSoftKeyboardBounds(
                left = bounds.left,
                top = bounds.top,
                right = bounds.right,
                bottom = bounds.bottom,
                screenHeightPx = screenHeight,
                density = density
            )
            if (!visible) continue
            anyVisible = true

            if (isPlausibleKeyboardAnchorTopY(
                    top = bounds.top,
                    bottom = bounds.bottom,
                    screenHeightPx = screenHeight,
                    density = density
                )
            ) {
                val candidate = bounds.top.coerceAtLeast(0)
                // Prefer the lower/main keyboard edge rather than a floating key popup higher up
                if (bestAnchorTopY == null || candidate > bestAnchorTopY) {
                    bestAnchorTopY = candidate
                }
            }
        }
        return SoftKeyboardWindowMetrics(
            visible = anyVisible,
            anchorTopY = bestAnchorTopY,
            ownImeVisible = ownImeVisible
        )
    }

    /** Watches the chat only while WhatsApp is in front and the user turned the button on. */
    private fun followWhatsApp(interactiveWindows: List<AccessibilityWindowInfo>) {
        val front = interactiveWindows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
        // While a keyboard or Eqho's own button is being touched, no app counts as active. Nothing changed then.
        if (front == null && interactiveWindows.isNotEmpty()) return
        val frontPackage = runCatching { (front?.root ?: rootInActiveWindow)?.packageName }.getOrNull()
        val watch = frontPackage == WHATSAPP_PACKAGE && VoiceNotesFolder.connectedFolder(this) != null &&
            Settings.canDrawOverlays(this)
        if (watch != watchingVoiceNotes) {
            watchingVoiceNotes = watch
            runCatching {
                serviceInfo = serviceInfo.apply {
                    eventTypes = if (watch) eventTypes or CHAT_EVENTS else eventTypes and CHAT_EVENTS.inv()
                }
            }
        }
        if (watch) lookForVoiceNotesIn(CONTENT_SETTLE_MS) else hideVoiceNotes()
    }

    private fun lookForVoiceNotesIn(delayMs: Long) {
        mainHandler.removeCallbacks(spotVoiceNotes)
        mainHandler.postDelayed(spotVoiceNotes, delayMs)
    }

    private fun hideVoiceNotes() {
        chatMoves++
        mainHandler.removeCallbacks(spotVoiceNotes)
        voiceNotes?.hide()
    }

    private fun spotVoiceNotes() {
        if (!watchingVoiceNotes) return
        val move = chatMoves
        spotter.execute {
            val notes = runCatching {
                rootInActiveWindow?.takeIf { it.packageName == WHATSAPP_PACKAGE }?.let(VoiceNoteSpotter::find)
            }.getOrNull().orEmpty()
            mainHandler.post { if (watchingVoiceNotes && move == chatMoves) voiceNotes?.show(notes) }
        }
    }

    /** For everything that needs a choice or a word of explanation. */
    private fun openVoiceNoteCard(note: VoiceNoteOnScreen) {
        runCatching { startActivity(VoiceNotesActivity.intent(this, note.lengthSeconds, note.minuteOfDay)) }
    }

    private fun refreshTypingContext() {
        val interactiveWindows = runCatching { windows }.getOrNull().orEmpty()
        val kb = inspectSoftKeyboardWindows(interactiveWindows)
        val imeWindowVisible = kb.visible
        followWhatsApp(interactiveWindows)
        if (!imeWindowVisible) {
            _imeTopY.value = 0
        } else if (kb.anchorTopY != null) {
            _imeTopY.value = kb.anchorTopY
        }
        // When imeWindowVisible is true but kb.anchorTopY is null (transient fullscreen IME host
        // frame right below the status bar), keep the previous valid _imeTopY so the floating
        // button never jumps to the top of the screen mid-typing.

        val focusedNode = findLiveFocusedInputNode(interactiveWindows)
        val sensitiveFocused = focusedNode != null && isSensitiveNode(focusedNode)
        if (sensitiveFocused) {
            // Strictly hide floating trigger & clear cached target inside password / PIN fields
            clearCachedNode()
            setTypingContextDebounced(active = false, immediate = true)
            return
        }

        val editableFocused = focusedNode != null && focusedNode.isEditable
        if (editableFocused) {
            cacheEditableNode(focusedNode)
        } else if (!imeWindowVisible) {
            clearCachedNode()
        }

        // Wait strictly for the soft keyboard to be activated before showing the floating button
        val typingActive = shouldShowFloatingBubbleForTypingContext(
            imeWindowVisible = imeWindowVisible,
            isSensitiveField = false,
            ownImeVisible = kb.ownImeVisible
        )
        setTypingContextDebounced(active = typingActive, immediate = typingActive)
    }

    private fun setTypingContextDebounced(active: Boolean, immediate: Boolean) {
        pendingHideRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingHideRunnable = null

        if (active || immediate) {
            if (_isTypingContextActive.value != active) {
                _isTypingContextActive.value = active
            }
            return
        }

        val runnable = Runnable {
            pendingHideRunnable = null
            if (_isTypingContextActive.value) {
                _isTypingContextActive.value = false
            }
        }
        pendingHideRunnable = runnable
        mainHandler.postDelayed(runnable, HIDE_DEBOUNCE_MS)
    }

    private fun findLiveFocusedInputNode(
        interactiveWindows: List<AccessibilityWindowInfo> = runCatching { windows }.getOrNull().orEmpty()
    ): AccessibilityNodeInfo? {
        runCatching {
            findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        }.getOrNull()?.let { node ->
            if (node.packageName?.toString() != packageName || node.isEditable) {
                return node
            }
        }

        for (win in interactiveWindows) {
            if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { win.root }.getOrNull() ?: continue
            val focused = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            if (focused != null) {
                return focused
            }
        }

        return runCatching {
            rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        }.getOrNull()
    }

    private fun resolveTargetEditableNode(): AccessibilityNodeInfo? {
        val live = findLiveFocusedInputNode()
        if (live != null) {
            if (isSensitiveNode(live)) return null
            if (live.isEditable) {
                cacheEditableNode(live)
                return live
            }
        }

        val cached = lastFocusedEditableNode
        val ageMs = System.currentTimeMillis() - lastFocusedEditableTimestampMs
        if (cached != null && ageMs in 0L..CACHED_NODE_TTL_MS) {
            val refreshed = runCatching { cached.refresh() }.getOrDefault(false)
            if (refreshed && cached.isEditable && !isSensitiveNode(cached)) {
                return cached
            }
        }
        return null
    }

    private fun isSensitiveNode(node: AccessibilityNodeInfo): Boolean {
        if (node.isPassword) return true
        return isSensitiveInputType(node.inputType)
    }

    @Suppress("DEPRECATION")
    private fun cacheEditableNode(node: AccessibilityNodeInfo) {
        val copy = runCatching { AccessibilityNodeInfo.obtain(node) }.getOrNull() ?: return
        clearCachedNode()
        lastFocusedEditableNode = copy
        lastFocusedEditableTimestampMs = System.currentTimeMillis()
    }

    @Suppress("DEPRECATION")
    private fun clearCachedNode() {
        val old = lastFocusedEditableNode
        lastFocusedEditableNode = null
        lastFocusedEditableTimestampMs = 0L
        if (old != null) {
            runCatching { old.recycle() }
        }
    }

    private fun isNodeShowingPlaceholderHint(node: AccessibilityNodeInfo, existing: String): Boolean {
        val rawHintFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText
        val hintText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString()
        } else {
            null
        }
        val contentDesc = node.contentDescription?.toString()
        return isEffectivePlaceholderHint(
            existingText = existing,
            isShowingHint = rawHintFlag,
            hintText = hintText,
            contentDescription = contentDesc,
            selectionStart = node.textSelectionStart,
            selectionEnd = node.textSelectionEnd
        )
    }

    private fun charBeforeCursorInternal(): String {
        val node = resolveTargetEditableNode() ?: return ""
        val text = node.text?.toString().orEmpty()
        if (isNodeShowingPlaceholderHint(node, text)) return ""
        val start = node.textSelectionStart
        val end = node.textSelectionEnd
        // Never treat unflagged placeholder text with unset/zero cursor as a preceding character
        if (start <= 0 && end <= 0) return ""
        val pos = if (start in 1..text.length) start else text.length
        return text[pos - 1].toString()
    }

    private fun performDirectPaste(
        node: AccessibilityNodeInfo,
        existing: String,
        isHint: Boolean,
        selStart: Int,
        selEnd: Int,
        clean: String,
        forceLeadingSpace: Boolean
    ): Boolean {
        val needsPasteLeadingSpace = shouldPrependSpaceForPaste(
            existingText = existing,
            isEffectiveHint = isHint,
            selectionStart = selStart,
            selectionEnd = selEnd,
            forceLeadingSpace = forceLeadingSpace,
            insertText = clean
        )
        val pasteText = if (needsPasteLeadingSpace) " $clean" else clean
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        runCatching {
            clipboard.setPrimaryClip(ClipData.newPlainText("Eqho Dictation", pasteText))
        }
        return runCatching {
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }.getOrDefault(false)
    }

    private fun insertTextInternal(
        text: String,
        forceLeadingSpace: Boolean = false
    ): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false

        val node = resolveTargetEditableNode()
        if (node == null) {
            EqhoDiagnostics.record(
                tag = "Accessibility",
                message = "Direct insert skipped: no focused non-sensitive editable field",
                level = DiagnosticLevel.WARN
            )
            return false
        }

        val existing = node.text?.toString().orEmpty()
        val hintText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString()
        } else {
            null
        }
        val isHint = isNodeShowingPlaceholderHint(node, existing)
        val selStart = node.textSelectionStart
        val selEnd = node.textSelectionEnd
        val targetPkg = node.packageName?.toString()
        val preferPaste = shouldPreferPasteOverSetText(
            existingText = existing,
            isEffectiveHint = isHint,
            selectionStart = selStart,
            selectionEnd = selEnd,
            hintText = hintText,
            packageName = targetPkg
        )

        // Stage 0 (Ambiguous hint / custom messenger composer bypass, e.g. WhatsApp):
        // Delegate directly to the EditText's real Editable buffer via ACTION_PASTE so localized
        // unflagged hints ("Message", "Mensaje", etc.) are never copied into real text.
        if (preferPaste) {
            if (performDirectPaste(node, existing, isHint, selStart, selEnd, clean, forceLeadingSpace)) {
                EqhoDiagnostics.record(
                    "Accessibility",
                    "Direct insert succeeded via ACTION_PASTE_GUARD (chars=${clean.length}, existLen=${existing.length}, sel=$selStart/$selEnd, hintFlag=$isHint)"
                )
                return true
            }
        }

        val spliced = spliceTextAtSelection(
            existingText = existing,
            isShowingHint = isHint,
            selectionStart = selStart,
            selectionEnd = selEnd,
            insertText = clean,
            forceLeadingSpace = forceLeadingSpace
        )

        // Stage 1: Clean direct splice via ACTION_SET_TEXT + cursor placement
        val supportsSetText = node.actionList.any {
            it.id == AccessibilityNodeInfo.ACTION_SET_TEXT
        }
        if (supportsSetText) {
            val args = Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    spliced.text
                )
            }
            val setOk = runCatching {
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }.getOrDefault(false)

            if (setOk) {
                runCatching {
                    val selArgs = Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, spliced.cursorIndex)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, spliced.cursorIndex)
                    }
                    node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
                }
                EqhoDiagnostics.record(
                    "Accessibility",
                    "Direct insert succeeded via ACTION_SET_TEXT (chars=${clean.length}, existLen=${existing.length}, sel=$selStart/$selEnd, hintFlag=$isHint)"
                )
                return true
            }
        }

        // Stage 2: ACTION_PASTE fallback for WebViews / Google Docs / Chrome / custom editors.
        if (!preferPaste && performDirectPaste(node, existing, isHint, selStart, selEnd, clean, forceLeadingSpace)) {
            EqhoDiagnostics.record("Accessibility", "Direct insert succeeded via ACTION_PASTE (chars=${clean.length})")
            return true
        }

        EqhoDiagnostics.record(
            tag = "Accessibility",
            message = "Direct insert unsupported by target editor, falling back to clipboard",
            level = DiagnosticLevel.WARN
        )
        return false
    }
}
