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

    /**
     * The field's own capitalisation flags evaluated at the cursor
     * (`InputConnection.getCursorCapsMode`). Returns 0 when unavailable, in
     * which case no auto-shift is armed. This is the single source of truth
     * for auto-capitalize: the controller keeps no sentence state of its own.
     */
    fun getCursorCapsMode(inputType: Int): Int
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
class KeyboardController(
    private val sink: InputSink,
    /** False while the typing language has no capitals: Shift then never turns itself on. */
    private val hasCapitals: () -> Boolean = { true }
) {

    companion object {
        /** Delay before a held backspace starts repeating. */
        const val BACKSPACE_REPEAT_DELAY_MS = 400L

        /** Interval between repeated backspaces while held. */
        const val BACKSPACE_REPEAT_INTERVAL_MS = 50L
    }

    /** Active layer; starts per-field (symbols for number/phone, e-mail letters for e-mail). */
    var layer: KeyboardLayerId = KeyboardLayerId.LETTERS
        private set

    val shift = ShiftState()

    private var imeOptions = 0
    private var inputType = 0

    /**
     * True while the ONE_SHOT shift currently armed came from auto-capitalize
     * (not from a user tap), so a user tap can dismiss it instead of locking caps.
     */
    private var autoShiftArmed = false

    /**
     * True after the user dismissed an auto-armed shift: auto-capitalize stays
     * off until the next character is committed.
     */
    private var suppressAutoShift = false

    /** Letters layer to return to from the symbol layers (e-mail variant keeps "@"). */
    private var lettersLayer = KeyboardLayerId.LETTERS

    private var selectionStart = 0
    private var selectionEnd = 0

    val hasActiveSelection: Boolean
        get() = selectionEnd > selectionStart

    /**
     * Called when a field gains focus ([restarting] = false) and on every
     * restart of the same field ([restarting] = true, e.g. after
     * `restartInput`). imeOptions/inputType are always refreshed so the Enter
     * key runs the field's current action; layer and shift reset only on a
     * real field change.
     */
    fun onStartInput(imeOptions: Int, inputType: Int, restarting: Boolean = false) {
        this.imeOptions = imeOptions
        this.inputType = inputType
        if (restarting) return
        lettersLayer = EditorActionMapper.initialLayerForField(inputType)
        layer = lettersLayer
        shift.reset()
        autoShiftArmed = false
        suppressAutoShift = false
        selectionStart = 0
        selectionEnd = 0
        armAutoShiftFromField()
    }

    /** The next typing language may have no capitals, or the first one that has them. */
    fun onTypingLanguageChanged() {
        if (autoShiftArmed) {
            shift.reset()
            autoShiftArmed = false
        }
        armAutoShiftFromField()
    }

    /** Called from `onUpdateSelection` so backspace knows about active selections. */
    fun onSelectionChanged(newSelectionStart: Int, newSelectionEnd: Int) {
        selectionStart = newSelectionStart
        selectionEnd = newSelectionEnd
        armAutoShiftFromField()
    }

    /**
     * Handles a key press. Returns false when the sink rejected the
     * operation (e.g. no input connection).
     */
    fun onKeyPress(key: KeyDef): Boolean = when (key.type) {
        KeyType.TEXT -> commitOutput(key.output, key.shifted)
        KeyType.SPACE -> commitSpace()
        KeyType.SHIFT -> handleShiftTap()
        KeyType.BACKSPACE -> handleBackspace()
        KeyType.ENTER -> handleEnter()
        KeyType.LAYER_SWITCH -> switchLayer(key)
        // The UI handles the emoji panel and globe language/keyboard switcher.
        KeyType.EMOJI, KeyType.GLOBE -> false
        // Spacers are layout elements, not keys.
        KeyType.SPACER -> false
    }

    /** Long press on the shift key: caps lock. */
    fun onShiftLongPress() {
        autoShiftArmed = false
        shift.onShiftLongPress()
    }

    /** A repeated backspace while the key is held; same behavior as the press. */
    fun onBackspaceRepeat(): Boolean = handleBackspace()

    private fun commitOutput(output: String, shifted: String? = null): Boolean {
        armAutoShiftFromField()
        val effective = if (shift.isShifted) shifted ?: KeyboardLayouts.applyShiftToLabel(output) else output
        if (!sink.commitText(effective)) return false
        shift.onCharacterCommitted()
        autoShiftArmed = false
        suppressAutoShift = false
        return true
    }

    private fun commitSpace(): Boolean {
        // A space never consumes an armed shift: "One. two" still capitalizes,
        // and an explicit shift tap survives spaces exactly like on Gboard.
        if (!sink.commitText(" ")) return false
        suppressAutoShift = false
        return true
    }

    /**
     * Arms one-shot shift from the field's own capitalisation flags. Never
     * overrides a user-armed shift or caps lock, and stays off while the user
     * has dismissed auto-shift (until the next character is committed).
     */
    private fun armAutoShiftFromField() {
        if (shift.mode != ShiftMode.OFF || suppressAutoShift || !hasCapitals()) return
        if (sink.getCursorCapsMode(inputType) != 0) {
            shift.autoCapitalize(true)
            autoShiftArmed = true
        }
    }

    private fun handleShiftTap(): Boolean {
        if (autoShiftArmed && shift.mode == ShiftMode.ONE_SHOT) {
            // The user dismissed an auto-armed capital: turn shift off and keep
            // auto-capitalize off until the next character is committed.
            shift.reset()
            autoShiftArmed = false
            suppressAutoShift = true
        } else {
            autoShiftArmed = false
            shift.onShiftTap()
        }
        return true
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
        return when (action.behavior) {
            EnterBehavior.PERFORM_EDITOR_ACTION ->
                sink.performEditorAction(action.editorActionId)
            EnterBehavior.INSERT_NEWLINE ->
                sink.sendKeyEvent(KeyboardKeyCodes.ENTER)
        }
    }

    private fun switchLayer(key: KeyDef): Boolean {
        layer = when (key.id) {
            KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1 -> KeyboardLayerId.SYMBOLS_1
            KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_2 -> KeyboardLayerId.SYMBOLS_2
            KeyboardLayouts.KEY_ID_LAYER_LETTERS -> lettersLayer
            else -> return false
        }
        return true
    }
}
