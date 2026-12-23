package xyz.damt.eqho.ime.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyRolloverTest {

    private val typed = StringBuilder()
    private val rollover = KeyRollover()

    private fun down(letter: String) = rollover.down { typed.append(letter) }

    @Test
    fun overlappingKeysTypeInTheOrderTheyWereTouched() {
        val t = down("t")
        rollover.finish(t)
        val h = down("h")
        val e = down("e")
        rollover.finish(e)
        rollover.finish(h)
        assertEquals("the", typed.toString())
    }

    @Test
    fun aKeyIsNeverTypedTwice() {
        val a = down("a")
        down("b")
        rollover.finish(a)
        rollover.finish(a)
        assertEquals("a", typed.toString())
    }

    @Test
    fun aLongPressStopsTheKeyFromTyping() {
        val a = down("a")
        assertTrue(rollover.drop(a))
        rollover.finish(a)
        assertEquals("", typed.toString())
    }

    @Test
    fun aLongPressCannotFireOnceTheNextKeyFinishedIt() {
        val a = down("a")
        down("b")
        assertFalse(rollover.drop(a))
        assertEquals("a", typed.toString())
    }

    @Test
    fun backspaceDeletesTheLetterStillHeldNotTheOneBefore() {
        rollover.finish(down("a"))
        val b = down("b")
        rollover.finishHeld()
        typed.deleteCharAt(typed.length - 1)
        rollover.finish(b)
        assertEquals("a", typed.toString())
    }

    @Test
    fun shiftStillHeldCapitalizesTheNextLetter() {
        val sink = RecordingSink()
        val controller = KeyboardController(sink)
        val letters = KeyboardLayouts.layerFor(KeyboardLayerId.LETTERS).rows.flatMap { it.keys }
        val shift = letters.first { it.type == KeyType.SHIFT }
        val a = letters.first { it.id == "letter_a" }

        val shiftPress = rollover.down { controller.onKeyPress(shift) }
        val aPress = rollover.down { controller.onKeyPress(a) }
        rollover.finish(aPress)
        rollover.finish(shiftPress)

        assertEquals("A", sink.text.toString())
        assertEquals(ShiftMode.OFF, controller.shift.mode)
    }

    private class RecordingSink : InputSink {
        val text = StringBuilder()
        override fun commitText(text: String): Boolean = true.also { this.text.append(text) }
        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) = true
        override fun sendKeyEvent(keyCode: Int) = true
        override fun performEditorAction(actionId: Int) = true
        override fun getCursorCapsMode(inputType: Int) = 0
    }
}
