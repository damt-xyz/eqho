package xyz.damt.eqho.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class InAppScratchpadBridgeTest {

    private class FakeTarget(initial: TextFieldValue = TextFieldValue("")) : InAppScratchpadTarget {
        var value: TextFieldValue = initial

        override fun charBeforeCursor(): String = charBeforeCursorForValue(value)

        override fun insertText(text: String, forceLeadingSpace: Boolean): Boolean {
            if (text.isBlank()) return false
            value = spliceScratchpadValue(value, text, forceLeadingSpace)
            return true
        }

        override fun deleteLastChars(count: Int): Boolean {
            val updated = deleteLastCharsFromValue(value, count)
            if (updated.text == value.text) return false
            value = updated
            return true
        }
    }

    @Before
    fun setUp() {
        InAppScratchpadBridge.clearAllForTest()
    }

    @After
    fun tearDown() {
        InAppScratchpadBridge.clearAllForTest()
    }

    @Test
    fun inactiveBridgeReturnsSafeDefaults() {
        assertFalse(InAppScratchpadBridge.isActive())
        assertEquals("", InAppScratchpadBridge.charBeforeCursor())
        assertFalse(InAppScratchpadBridge.insertText("Hello"))
        assertFalse(InAppScratchpadBridge.deleteLastChars(3))
    }

    @Test
    fun registerUnregisterAndTokenIsolation() {
        val tokenA = Any()
        val tokenB = Any()
        val targetA = FakeTarget()
        val targetB = FakeTarget()

        InAppScratchpadBridge.register(tokenA, targetA)
        assertTrue(InAppScratchpadBridge.isActive())
        assertTrue(InAppScratchpadBridge.isTokenActive(tokenA))
        assertFalse(InAppScratchpadBridge.isTokenActive(tokenB))

        // Unregistering with an unrelated token must NOT clear tokenA.
        InAppScratchpadBridge.unregister(tokenB)
        assertTrue(InAppScratchpadBridge.isActive())
        assertTrue(InAppScratchpadBridge.insertText("First"))
        assertEquals("First", targetA.value.text)

        // Registering tokenB replaces tokenA; stale tokenA.unregister() must NOT clear tokenB.
        InAppScratchpadBridge.register(tokenB, targetB)
        InAppScratchpadBridge.unregister(tokenA)
        assertTrue(InAppScratchpadBridge.isActive())
        assertTrue(InAppScratchpadBridge.isTokenActive(tokenB))
        assertTrue(InAppScratchpadBridge.insertText("Second"))
        assertEquals("Second", targetB.value.text)
        assertEquals("First", targetA.value.text)

        // Unregistering the active tokenB deactivates the bridge cleanly.
        InAppScratchpadBridge.unregister(tokenB)
        assertFalse(InAppScratchpadBridge.isActive())
        assertFalse(InAppScratchpadBridge.insertText("Ignored"))
    }

    @Test
    fun spliceScratchpadValueHandlesEmptyAppendMidTextAndLiveLeadingSpace() {
        // Empty field
        val first = spliceScratchpadValue(TextFieldValue(""), "Hello world")
        assertEquals("Hello world", first.text)
        assertEquals(TextRange(11), first.selection)

        // Appending after non-whitespace inserts a single space and advances cursor
        val second = spliceScratchpadValue(first, "how are you")
        assertEquals("Hello world how are you", second.text)
        assertEquals(TextRange(23), second.selection)

        // Trailing space already present does not double-space even with forceLeadingSpace
        val withTrailingSpace = TextFieldValue("Hello ", TextRange(6))
        val third = spliceScratchpadValue(withTrailingSpace, "there", forceLeadingSpace = true)
        assertEquals("Hello there", third.text)
        assertEquals(TextRange(11), third.selection)

        // Mid-text splice between two words adds spacing cleanly and places cursor after inserted text
        val mid = TextFieldValue("Hello world", TextRange(5))
        val midResult = spliceScratchpadValue(mid, "there")
        assertEquals("Hello there world", midResult.text)
        assertEquals(TextRange(11), midResult.selection)

        // Live clause with forceLeadingSpace on empty field preserves explicit leading space
        val liveClause = spliceScratchpadValue(TextFieldValue(""), "next clause", forceLeadingSpace = true)
        assertEquals(" next clause", liveClause.text)
        assertEquals(TextRange(12), liveClause.selection)

        // Replacing a selected range clears composition and positions cursor at end of replacement
        val selected = TextFieldValue("Hello world", TextRange(6, 11), composition = TextRange(6, 11))
        val replaced = spliceScratchpadValue(selected, "Eqho")
        assertEquals("Hello Eqho", replaced.text)
        assertEquals(TextRange(10), replaced.selection)
        assertEquals(null, replaced.composition)

        // Blank insert leaves value untouched
        val unchanged = spliceScratchpadValue(first, "   ")
        assertEquals(first, unchanged)
    }

    @Test
    fun charBeforeCursorAndDeleteLastCharsReflectSelection() {
        val token = Any()
        val target = FakeTarget(TextFieldValue(""))
        InAppScratchpadBridge.register(token, target)

        assertEquals("", InAppScratchpadBridge.charBeforeCursor())

        assertTrue(InAppScratchpadBridge.insertText("Hello"))
        assertEquals("o", InAppScratchpadBridge.charBeforeCursor())

        // Live streaming second clause with prependSpace
        assertTrue(InAppScratchpadBridge.insertText("world", forceLeadingSpace = true))
        assertEquals("Hello world", target.value.text)
        assertEquals(TextRange(11), target.value.selection)
        assertEquals("d", InAppScratchpadBridge.charBeforeCursor())

        // Cursor at index 0 reports empty charBeforeCursor
        target.value = target.value.copy(selection = TextRange(0))
        assertEquals("", InAppScratchpadBridge.charBeforeCursor())

        // Cursor mid-word reports char immediately before cursor
        target.value = target.value.copy(selection = TextRange(6))
        assertEquals(" ", InAppScratchpadBridge.charBeforeCursor())

        // Delete last committed characters from end of buffer
        target.value = target.value.copy(selection = TextRange(11))
        assertTrue(InAppScratchpadBridge.deleteLastChars(6))
        assertEquals("Hello", target.value.text)
        assertEquals(TextRange(5), target.value.selection)
    }
}
