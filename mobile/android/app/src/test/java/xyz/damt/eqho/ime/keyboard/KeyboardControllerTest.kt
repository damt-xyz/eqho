package xyz.damt.eqho.ime.keyboard

import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardControllerTest {

    private class FakeSink : InputSink {
        val committed = StringBuilder()
        val deleteCalls = mutableListOf<Pair<Int, Int>>()
        val keyEvents = mutableListOf<Int>()
        val performedActions = mutableListOf<Int>()
        var commitFails = false
        var keyEventsFail = false
        var actionsFail = false

        override fun commitText(text: String): Boolean {
            if (commitFails) return false
            committed.append(text)
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            deleteCalls += beforeLength to afterLength
            return true
        }

        override fun sendKeyEvent(keyCode: Int): Boolean {
            if (keyEventsFail) return false
            keyEvents += keyCode
            return true
        }

        override fun performEditorAction(actionId: Int): Boolean {
            if (actionsFail) return false
            performedActions += actionId
            return true
        }
    }

    private val textInputType = EditorInfo.TYPE_CLASS_TEXT
    private val multiLineInputType =
        EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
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
        controller.onStartInput(EditorInfo.IME_NULL, textInputType)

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
        controller.onStartInput(EditorInfo.IME_NULL, textInputType)

        assertTrue(pressLetter(controller, 'h'))
        pressLetter(controller, 'i')
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, "letter_period"))
        // The period arms the next capital; it survives the space after it.
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_SPACE))
        assertTrue(pressLetter(controller, 't'))
        pressLetter(controller, 'h')
        pressLetter(controller, 'e')

        assertEquals("Hi. The", sink.committed.toString())
    }

    @Test
    fun capitalizesImmediatelyAfterPeriod() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textInputType)

        pressLetter(controller, 'h')
        pressLetter(controller, 'i')
        controller.onKeyPress(key(KeyboardLayerId.LETTERS, "letter_period"))
        pressLetter(controller, 't')

        assertEquals("Hi.T", sink.committed.toString())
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
        controller.onStartInput(EditorInfo.IME_NULL, textInputType)

        pressLetter(controller, 'a')
        assertTrue(controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_BACKSPACE)))
        assertEquals(listOf(KeyboardKeyCodes.DEL), sink.keyEvents)
    }

    @Test
    fun backspaceRepeatSendsDelKeyEvents() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textInputType)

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
        controller.onStartInput(EditorInfo.IME_NULL, textInputType)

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
        controller.onStartInput(EditorInfo.IME_NULL, textInputType)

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
        controller.onStartInput(EditorInfo.IME_NULL, textInputType)

        val bogus = KeyDef("layer_unknown", "?", "", 1f, KeyType.LAYER_SWITCH)
        assertFalse(controller.onKeyPress(bogus))
        assertEquals(KeyboardLayerId.LETTERS, controller.layer)
    }

    @Test
    fun emojiPlaceholderAndSpacersAreInert() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textInputType)

        assertFalse(controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_EMOJI)))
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
    fun enterPerformsExplicitEditorAction() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_ACTION_SEND, textInputType)

        assertTrue(controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_ENTER)))
        assertEquals(listOf(EditorInfo.IME_ACTION_SEND), sink.performedActions)
        assertTrue(sink.keyEvents.isEmpty())
    }

    @Test
    fun enterInsertsNewlineWhenNoAction() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_ACTION_NONE, textInputType)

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
            multiLineInputType
        )

        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_ENTER))
        assertEquals(listOf(KeyboardKeyCodes.ENTER), sink.keyEvents)
        assertTrue(sink.performedActions.isEmpty())
    }

    @Test
    fun newlineInMultiLineFieldCapitalizesNextLine() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, multiLineInputType)

        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_ENTER))
        pressLetter(controller, 'n')
        assertEquals(listOf(KeyboardKeyCodes.ENTER), sink.keyEvents)
        assertEquals("N", sink.committed.toString())
    }

    @Test
    fun onStartInputResetsLayerAndShiftState() {
        val sink = FakeSink()
        val controller = KeyboardController(sink)
        controller.onStartInput(EditorInfo.IME_NULL, textInputType)

        controller.onKeyPress(key(KeyboardLayerId.LETTERS, KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1))
        controller.onShiftLongPress()
        controller.onStartInput(EditorInfo.IME_NULL, passwordInputType)

        assertEquals(KeyboardLayerId.LETTERS, controller.layer)
        assertEquals(ShiftMode.OFF, controller.shift.mode)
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
