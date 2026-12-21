package xyz.damt.eqho.ime.keyboard

import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Models the essential TextView.getCapsMode behavior for sentence caps: the
 * cursor sits at a sentence start when the field is empty or the text before
 * the cursor ends a sentence (terminator followed by whitespace). Right after
 * a "." without a space (e.g. typing a URL) there is no capital.
 */
private fun sentenceAwareCapsMode(inputType: Int, textBeforeCursor: String): Int {
    if (inputType and EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES == 0) return 0
    val atSentenceStart = textBeforeCursor.isBlank() ||
        textBeforeCursor.endsWith(". ") ||
        textBeforeCursor.endsWith("! ") ||
        textBeforeCursor.endsWith("? ") ||
        textBeforeCursor.endsWith("\n")
    return if (atSentenceStart) EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES else 0
}

class KeyboardControllerTest {

    private class FakeSink : InputSink {
        val committed = StringBuilder()
        val deleteCalls = mutableListOf<Pair<Int, Int>>()
        val keyEvents = mutableListOf<Int>()
        val performedActions = mutableListOf<Int>()
        var commitFails = false
        var keyEventsFail = false
        var actionsFail = false

        /** Field text model: committed text plus rendered enter/backspace key events. */
        val fieldText = StringBuilder()

        /** Overridable per-test decision for the field's cursor caps mode. */
        var cursorCapsMode: (inputType: Int, textBeforeCursor: String) -> Int =
            ::sentenceAwareCapsMode

        override fun commitText(text: String): Boolean {
            if (commitFails) return false
            committed.append(text)
            fieldText.append(text)
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            deleteCalls += beforeLength to afterLength
            return true
        }

        override fun sendKeyEvent(keyCode: Int): Boolean {
            if (keyEventsFail) return false
            keyEvents += keyCode
            when (keyCode) {
                KeyboardKeyCodes.ENTER -> fieldText.append("\n")
                KeyboardKeyCodes.DEL -> if (fieldText.isNotEmpty()) fieldText.deleteCharAt(fieldText.length - 1)
            }
            return true
        }

        override fun performEditorAction(actionId: Int): Boolean {
            if (actionsFail) return false
            performedActions += actionId
            return true
        }

        override fun getCursorCapsMode(inputType: Int): Int = cursorCapsMode(inputType, fieldText.toString())
    }

    private val textCapsInputType =
        EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
    private val multiLineCapsInputType = textCapsInputType or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
    private val passwordInputType =
        EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD

    private fun key(layerId: KeyboardLayerId, keyId: String): KeyDef =
        KeyboardLayouts.layerFor(layerId).rows.flatMap { it.keys }
            .first { it.id == keyId }

    private fun pressLetter(controller: KeyboardController, ch: Char): Boolean =
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, "letter_$ch"))

    @Test
    fun firstLetterIsAutoCapitalizedInTextField() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textCapsInputType)

        assertTrue(pressLetter(controller, 'q'))
        pressLetter(controller, 'r')
        assertEquals("Qr", sink.committed.toString())
        assertEquals(ShiftMode.OFF, controller.shift.mode)
    }

    @Test
    fun shiftTapCapitalizesOneLetterThenReturnsToOff() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, passwordInputType)

        assertTrue(controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_SHIFT)))
        assertTrue(pressLetter(controller, 'h'))
        assertTrue(pressLetter(controller, 'i'))
        assertEquals("Hi", sink.committed.toString())
        assertEquals(ShiftMode.OFF, controller.shift.mode)
    }

    @Test
    fun capsLockCapitalizesEveryLetter() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, passwordInputType)

        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_SHIFT))
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_SHIFT))
        pressLetter(controller, 'h')
        pressLetter(controller, 'i')
        assertEquals(ShiftMode.CAPS_LOCK, controller.shift.mode)
        assertEquals("HI", sink.committed.toString())
    }

    @Test
    fun shiftLongPressLocksCaps() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, passwordInputType)

        controller.onShiftLongPress()
        assertTrue(pressLetter(controller, 'a'))
        assertEquals("A", sink.committed.toString())
        assertEquals(ShiftMode.CAPS_LOCK, controller.shift.mode)
    }

    @Test
    fun spaceCommitsAndKeepsShiftArmed() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, passwordInputType)

        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_SHIFT))
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_SPACE))
        assertTrue(pressLetter(controller, 'a'))
        assertEquals(" A", sink.committed.toString())
    }

    @Test
    fun autoCapitalizesFirstLetterOfSentences() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textCapsInputType)

        assertTrue(pressLetter(controller, 'h'))
        pressLetter(controller, 'i')
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, "letter_period"))
        // The field reports a capital only once whitespace follows the period.
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_SPACE))
        assertTrue(pressLetter(controller, 't'))
        pressLetter(controller, 'h')
        pressLetter(controller, 'e')

        assertEquals("Hi. The", sink.committed.toString())
    }

    @Test
    fun googleDotComIsNotCapitalizedAfterThePeriod() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textCapsInputType)

        "google".forEach { ch -> pressLetter(controller, ch) }
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, "letter_period"))
        "com".forEach { ch -> pressLetter(controller, ch) }

        // Only the genuine sentence start (the empty field) is capitalized.
        assertEquals("Google.com", sink.committed.toString())
    }

    @Test
    fun fieldWithoutCapsFlagsNeverAutoCapitalizes() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        // Plain text class, no TYPE_TEXT_FLAG_CAP_*: the field's own flags rule.
        controller.onStartInput(EditorInfo.IME_NULL, EditorInfo.TYPE_CLASS_TEXT)

        pressLetter(controller, 'h')
        pressLetter(controller, 'i')

        assertEquals("hi", sink.committed.toString())
        assertEquals(ShiftMode.OFF, controller.shift.mode)
    }

    @Test
    fun lowercaseFirstLetterIsPossibleAfterDismissingAutoShift() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textCapsInputType)
        assertEquals(ShiftMode.ONE_SHOT, controller.shift.mode)

        // The user taps shift to dismiss the auto-armed capital.
        assertTrue(controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_SHIFT)))
        assertEquals(ShiftMode.OFF, controller.shift.mode)

        pressLetter(controller, 'h')
        pressLetter(controller, 'i')
        assertEquals("hi", sink.committed.toString())
    }

    @Test
    fun autoShiftStaysDismissedAcrossSelectionUpdatesUntilNextCharacter() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textCapsInputType)

        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_SHIFT))
        // Cursor moves must not sneak the armed capital back.
        controller.onSelectionChanged(0, 0)
        assertEquals(ShiftMode.OFF, controller.shift.mode)

        pressLetter(controller, 'h')
        // After a character committed, auto-capitalize is allowed again at the
        // next genuine sentence start reported by the field.
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, "letter_period"))
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_SPACE))
        assertTrue(pressLetter(controller, 'a'))
        assertEquals("h. A", sink.committed.toString())
    }

    @Test
    fun backspaceThenCapitalizesAgainAtSentenceStart() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textCapsInputType)

        pressLetter(controller, 'h')
        pressLetter(controller, 'i')
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, "letter_period"))
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_SPACE))
        assertTrue(pressLetter(controller, 't'))
        assertEquals("Hi. T", sink.committed.toString())

        // Delete the capital; the field re-evaluates caps at the cursor.
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_BACKSPACE))
        assertTrue(pressLetter(controller, 'w'))
        // The DEL key event removed the 'T' in the field model, not in the
        // commit log: 'w' was capitalized again at the sentence start.
        assertEquals("Hi. W", sink.fieldText.toString())
        assertEquals("Hi. TW", sink.committed.toString())
    }

    @Test
    fun autoCapitalizeStaysOffInPasswordFields() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, passwordInputType)

        pressLetter(controller, 'a')
        assertEquals("a", sink.committed.toString())
        assertEquals(ShiftMode.OFF, controller.shift.mode)
    }

    @Test
    fun userShiftTapStillWorksInNonCapitalizingFields() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, passwordInputType)

        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_SHIFT))
        pressLetter(controller, 'a')
        assertEquals("A", sink.committed.toString())
    }

    @Test
    fun backspaceSendsDelKeyEvent() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textCapsInputType)

        pressLetter(controller, 'a')
        assertTrue(controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_BACKSPACE)))
        assertEquals(listOf(KeyboardKeyCodes.DEL), sink.keyEvents)
    }

    @Test
    fun backspaceRepeatSendsDelKeyEvents() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textCapsInputType)

        repeat(4) { assertTrue(controller.onBackspaceRepeat()) }
        assertEquals(4, sink.keyEvents.count { it == KeyboardKeyCodes.DEL })
    }

    @Test
    fun backspaceRepeatTimingConstantsAreSane() {
        assertTrue(KeyboardController.BACKSPACE_REPEAT_DELAY_MS >= 250L)
        assertTrue(KeyboardController.BACKSPACE_REPEAT_INTERVAL_MS in 20..100L)
    }

    @Test
    fun selectionIsTrackedAndCollapsedByBackspace() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, passwordInputType)

        assertFalse(controller.hasActiveSelection)
        controller.onSelectionChanged(5, 9)
        assertTrue(controller.hasActiveSelection)

        assertTrue(controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_BACKSPACE)))
        assertEquals(listOf(KeyboardKeyCodes.DEL), sink.keyEvents)
        assertFalse(controller.hasActiveSelection)
    }

    @Test
    fun layerSwitchingCyclesLettersSymbols1Symbols2Letters() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textCapsInputType)

        assertEquals(KeyboardLayerId.LETTERS, controller.layer)

        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1))
        assertEquals(KeyboardLayerId.SYMBOLS_1, controller.layer)

        controller.onKeyPress(key(KeyboardLayerId.SYMBOLS_1, KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_2))
        assertEquals(KeyboardLayerId.SYMBOLS_2, controller.layer)

        // Symbols2 returns to symbols1, whose bottom row returns to letters.
        controller.onKeyPress(key(KeyboardLayerId.SYMBOLS_2, KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1))
        assertEquals(KeyboardLayerId.SYMBOLS_1, controller.layer)
        controller.onKeyPress(key(KeyboardLayerId.SYMBOLS_1, KeyboardLayouts.KEY_ID_LAYER_LETTERS))
        assertEquals(KeyboardLayerId.LETTERS, controller.layer)
    }

    @Test
    fun unknownLayerSwitchKeyIsRejected() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textCapsInputType)

        val bogus = KeyDef("layer_unknown", "?", "", 1f, KeyType.LAYER_SWITCH)
        assertFalse(controller.onKeyPress(bogus))
        assertEquals(KeyboardLayerId.LETTERS, controller.layer)
    }

    @Test
    fun globeEmojiAndSpacersAreInert() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textCapsInputType)

        val globe = key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_GLOBE)
        assertEquals(KeyType.GLOBE, globe.type)
        assertFalse(controller.onKeyPress(globe))

        val emoji = KeyDef(KeyboardLayouts.KEY_ID_EMOJI, "smiley", "", 1f, KeyType.EMOJI)
        assertFalse(controller.onKeyPress(emoji))

        val spacer = KeyboardLayouts.letters.rows[1].keys.first()
        assertEquals(KeyType.SPACER, spacer.type)
        assertFalse(controller.onKeyPress(spacer))
        assertEquals("", sink.committed.toString())
        assertTrue(sink.keyEvents.isEmpty())
    }

    @Test
    fun symbolKeysCommitTheirOutput() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, passwordInputType)

        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1))
        controller.onKeyPress(key(KeyboardLayerId.SYMBOLS_1, "symbols_1_5"))
        controller.onKeyPress(key(KeyboardLayerId.SYMBOLS_1, KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_2))
        controller.onKeyPress(key(KeyboardLayerId.SYMBOLS_2, "symbols_2_="))

        assertEquals("5=", sink.committed.toString())
    }

    @Test
    fun shiftOnlyUppercasesLatinLetters() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, passwordInputType)

        controller.onShiftLongPress()
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1))
        controller.onKeyPress(key(KeyboardLayerId.SYMBOLS_1, KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_2))
        controller.onKeyPress(key(KeyboardLayerId.SYMBOLS_2, "symbols_2_π"))

        // Caps lock must not turn π into Π.
        assertEquals("π", sink.committed.toString())
    }

    @Test
    fun emailFieldsStartOnTheEmailLettersLayerWithAtSign() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(
            EditorInfo.IME_NULL,
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        )

        assertEquals(KeyboardLayerId.LETTERS_EMAIL, controller.layer)

        val atKey = key(KeyboardLayerId.LETTERS_EMAIL, "letter_at")
        assertEquals("@", atKey.output)
        assertTrue(controller.onKeyPress(atKey))
        pressLetter(controller, 'a')
        assertEquals("@a", sink.committed.toString())

        // Going to symbols and back returns to the e-mail letters layer.
        controller.onKeyPress(key(KeyboardLayerId.LETTERS_EMAIL, KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1))
        controller.onKeyPress(key(KeyboardLayerId.SYMBOLS_1, KeyboardLayouts.KEY_ID_LAYER_LETTERS))
        assertEquals(KeyboardLayerId.LETTERS_EMAIL, controller.layer)
    }

    @Test
    fun numberAndPhoneFieldsStartOnTheSymbolsLayer() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)

        controller.onStartInput(EditorInfo.IME_NULL, EditorInfo.TYPE_CLASS_NUMBER)
        assertEquals(KeyboardLayerId.SYMBOLS_1, controller.layer)

        controller.onStartInput(EditorInfo.IME_NULL, EditorInfo.TYPE_CLASS_PHONE)
        assertEquals(KeyboardLayerId.SYMBOLS_1, controller.layer)
    }

    @Test
    fun enterPerformsExplicitEditorAction() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_ACTION_SEND, textCapsInputType)

        assertTrue(controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_ENTER)))
        assertEquals(listOf(EditorInfo.IME_ACTION_SEND), sink.performedActions)
        assertTrue(sink.keyEvents.isEmpty())
    }

    @Test
    fun enterInsertsNewlineWhenNoAction() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_ACTION_NONE, textCapsInputType)

        assertTrue(controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_ENTER)))
        assertEquals(listOf(KeyboardKeyCodes.ENTER), sink.keyEvents)
        assertTrue(sink.performedActions.isEmpty())
    }

    @Test
    fun enterHonorsNoEnterActionFlag() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(
            EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION,
            multiLineCapsInputType
        )

        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_ENTER))
        assertEquals(listOf(KeyboardKeyCodes.ENTER), sink.keyEvents)
        assertTrue(sink.performedActions.isEmpty())
    }

    @Test
    fun newlineInMultiLineFieldCapitalizesNextLine() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, multiLineCapsInputType)

        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_ENTER))
        pressLetter(controller, 'n')
        assertEquals(listOf(KeyboardKeyCodes.ENTER), sink.keyEvents)
        assertEquals("N", sink.committed.toString())
    }

    @Test
    fun onStartInputResetsLayerAndShiftState() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textCapsInputType)

        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1))
        controller.onShiftLongPress()
        controller.onStartInput(EditorInfo.IME_NULL, passwordInputType)

        assertEquals(KeyboardLayerId.LETTERS, controller.layer)
        assertEquals(ShiftMode.OFF, controller.shift.mode)
    }

    @Test
    fun restartInputRefreshesImeOptionsButKeepsLayerAndShift() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_ACTION_NONE, textCapsInputType)

        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1))
        controller.onShiftLongPress()

        // Same field restarted (e.g. restartInput after a password reveal toggle).
        controller.onStartInput(EditorInfo.IME_ACTION_SEND, passwordInputType, restarting = true)

        assertEquals(KeyboardLayerId.SYMBOLS_1, controller.layer)
        assertEquals(ShiftMode.CAPS_LOCK, controller.shift.mode)

        // The Enter key must run the field's CURRENT action, not the stale one.
        controller.onKeyPress(key(KeyboardLayerId.SYMBOLS_1, KeyboardLayouts.KEY_ID_ENTER))
        assertEquals(listOf(EditorInfo.IME_ACTION_SEND), sink.performedActions)
        assertTrue(sink.keyEvents.isEmpty())
    }

    @Test
    fun failedSinkOperationsReportFailure() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_ACTION_SEND, passwordInputType)

        assertTrue(pressLetter(controller, 'a'))

        sink.commitFails = true
        assertFalse(pressLetter(controller, 'b'))

        sink.commitFails = false
        sink.keyEventsFail = true
        assertFalse(controller.onBackspaceRepeat())

        sink.keyEventsFail = false
        sink.actionsFail = true
        assertFalse(controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_ENTER)))
    }
}
