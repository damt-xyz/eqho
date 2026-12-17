package xyz.damt.eqho.ime.keyboard

/**
 * The only thing [KeyboardController] needs from the host input connection.
 * The IME service implements it over `InputConnection`; tests implement it
 * with a fake. No typed text ever flows back into the controller.
 */
interface InputSink {
    /** Commits [text] at the cursor; returns false when unavailable. */
    fun commitText(text: String): Boolean

    /** Deletes [beforeLength] chars before and [afterLength] chars after the cursor. */
    fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean

    /** Sends a raw key event (e.g. enter, DEL); the field applies its own semantics. */
    fun sendKeyEvent(keyCode: Int): Boolean

    /** Runs an editor action (GO/SEND/...) as decided by [EditorActionMapper]. */
    fun performEditorAction(actionId: Int): Boolean
}

/** Raw key codes sent through [InputSink.sendKeyEvent]; values match android.view.KeyEvent. */
object KeyboardKeyCodes {
    const val ENTER = 66
    const val DEL = 67
}

/**
 * Pure typing-keyboard controller (phase 1: letters, shift/caps, symbol
 * layers, backspace with repeat, space, comma, period, enter).
 *
 * The UI owns rendering and input events; it feeds key presses in and reads
 * [layer] / [shift] for state. The controller never logs or stores typed
 * text: every output string goes straight to the [InputSink] and is dropped.
 *
 * Backspace sends a DEL key event, so the field deletes any active selection
 * first (single press) and then single characters (repeat). The host drives
 * repeat with [BACKSPACE_REPEAT_DELAY_MS] / [BACKSPACE_REPEAT_INTERVAL_MS].
 */
class KeyboardController(private val sink: InputSink) {

    companion object {
        /** Delay before a held backspace starts repeating. */
        const val BACKSPACE_REPEAT_DELAY_MS = 400L

        /** Interval between repeated backspaces while held. */
        const val BACKSPACE_REPEAT_INTERVAL_MS = 50L
    }

    /** Active layer; starts on letters and resets on every new input field. */
    var layer: KeyboardLayerId = KeyboardLayerId.LETTERS
        private set

    val shift = ShiftState()

    private var imeOptions = 0
    private var multiLine = false
    private var autoCapitalizeField = false

    /** Approximation of "cursor is at a sentence start"; drives auto-capitalize. */
    private var atSentenceStart = true

    private var selectionStart = 0
    private var selectionEnd = 0

    val hasActiveSelection: Boolean
        get() = selectionEnd > selectionStart

    /**
     * Called when a field gains focus. Resets per-field state and arms the
     * auto-capitalize hook when the field expects sentence-style text.
     */
    fun onStartInput(imeOptions: Int, inputType: Int) {
        this.imeOptions = imeOptions
        this.multiLine = EditorActionMapper.isMultiLine(inputType)
        this.autoCapitalizeField = EditorActionMapper.shouldAutoCapitalize(inputType)
        layer = KeyboardLayerId.LETTERS
        shift.reset()
        atSentenceStart = true
        selectionStart = 0
        selectionEnd = 0
        armAutoCapitalize()
    }

    /** Called from `onUpdateSelection` so backspace knows about active selections. */
    fun onSelectionChanged(newSelectionStart: Int, newSelectionEnd: Int) {
        selectionStart = newSelectionStart
        selectionEnd = newSelectionEnd
    }

    /**
     * Handles a key press. Returns false when the sink rejected the
     * operation (e.g. no input connection).
     */
    fun onKeyPress(key: KeyDef): Boolean = when (key.type) {
        KeyType.TEXT -> commitOutput(key.output)
        KeyType.SPACE -> commitSpace()
        KeyType.SHIFT -> {
            shift.onShiftTap()
            true
        }
        KeyType.BACKSPACE -> handleBackspace()
        KeyType.ENTER -> handleEnter()
        KeyType.LAYER_SWITCH -> switchLayer(key)
        // Phase 1 has no emoji picker: the slot stays a disabled placeholder.
        KeyType.EMOJI -> false
        // Spacers are layout elements, not keys.
        KeyType.SPACER -> false
    }

    /** Long press on the shift key: caps lock. */
    fun onShiftLongPress() {
        shift.onShiftLongPress()
    }

    /** A repeated backspace while the key is held; same behavior as the press. */
    fun onBackspaceRepeat(): Boolean = handleBackspace()

    private fun commitOutput(output: String): Boolean {
        armAutoCapitalize()
        val effective = if (shift.isShifted) output.uppercase() else output
        if (!sink.commitText(effective)) return false
        shift.onCharacterCommitted()
        updateSentenceTracking(output)
        return true
    }

    private fun commitSpace(): Boolean {
        // A space never consumes an armed shift: "One. two" still capitalizes,
        // and an explicit shift tap survives spaces exactly like on Gboard.
        if (!sink.commitText(" ")) return false
        updateSentenceTracking(" ")
        return true
    }

    private fun updateSentenceTracking(output: String) {
        atSentenceStart = when (output) {
            ".", "!", "?" -> true
            " " -> atSentenceStart
            else -> false
        }
    }

    private fun armAutoCapitalize() {
        shift.autoCapitalize(autoCapitalizeField && atSentenceStart)
    }

    private fun handleBackspace(): Boolean {
        // A DEL key event makes the field delete any active selection first;
        // afterwards the cursor sits at the former selection start.
        val deleted = sink.sendKeyEvent(KeyboardKeyCodes.DEL)
        if (deleted && hasActiveSelection) {
            selectionEnd = selectionStart
        }
        return deleted
    }

    private fun handleEnter(): Boolean {
        val action = EditorActionMapper.mapEnterKey(imeOptions)
        val handled = when (action.behavior) {
            EnterBehavior.PERFORM_EDITOR_ACTION ->
                sink.performEditorAction(action.editorActionId)
            EnterBehavior.INSERT_NEWLINE ->
                sink.sendKeyEvent(KeyboardKeyCodes.ENTER)
        }
        if (handled) {
            // A newline starts a new sentence; a performed action usually ends
            // the input, so either way the next field starts capitalized.
            atSentenceStart = true
            armAutoCapitalize()
        }
        return handled
    }

    private fun switchLayer(key: KeyDef): Boolean {
        layer = when (key.id) {
            KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1 -> KeyboardLayerId.SYMBOLS_1
            KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_2 -> KeyboardLayerId.SYMBOLS_2
            KeyboardLayouts.KEY_ID_LAYER_LETTERS -> KeyboardLayerId.LETTERS
            else -> return false
        }
        return true
    }
}
