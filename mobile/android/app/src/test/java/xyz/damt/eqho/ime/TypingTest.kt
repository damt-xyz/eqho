package xyz.damt.eqho.ime

import android.view.inputmethod.EditorInfo
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import xyz.damt.eqho.ime.keyboard.*

class TypingTest {
    private val english = typingLayouts.getValue("en")

    @Test fun layoutsAndCase() {
        assertEquals(22, typingLayouts.size)
        typingLayouts.values.forEach {
            assertEquals(3, it.letters.size)
            val letters = it.letters.joinToString("")
            assertEquals(it.code, letters.length, letters.toSet().size)
        }
        assertEquals("абвгдѓежзѕијклљмнњопрстќуфхцчџш".toSet(),
            typingLayouts.getValue("mk").letters.joinToString("").toSet())
        assertEquals("абвгдежзийклмнопрстуфхцчшщъьюя".toSet(),
            typingLayouts.getValue("bg").letters.joinToString("").toSet())
        assertEquals("ЃЗЌČŠŽπ", KeyboardLayouts.applyShiftToLabel("ѓзќčšžπ"))
        assertTrue("љ" in typingLayouts.getValue("mk").letters.first())
        assertTrue("ž" in typingLayouts.getValue("sl").letters.joinToString(""))
        // Serbian and Turkish have a key for every letter, Lithuanian and Latvian keep the usual
        // keys and show their own letters on a long press.
        fun keys(code: String) = typingLayouts.getValue(code).letters.joinToString("").toSet()
        assertTrue(keys("sr").containsAll("čćđšž".toList()))
        assertTrue(keys("tr").containsAll("çğıöşü".toList()))
        fun held(code: String) = typingLayouts.getValue(code).let { layout ->
            layout.letters.joinToString("").map { layout.key(it).ownLetters }.joinToString("").toSet()
        }
        assertEquals("ąčęėįšųūž".toSet(), held("lt"))
        assertEquals("āčēģīķļņšūž".toSet(), held("lv"))
        val a = typingLayouts.getValue("lv").key('a')
        assertEquals("@āáàâäãåąăæ", KeyboardLayouts.longPressOptions(a.output, "@", a.ownLetters))
    }

    @Test fun turkishHasTwoLettersI() {
        val turkish = typingLayouts.getValue("tr")
        assertEquals("İ", KeyboardLayouts.shiftedLabel(turkish.key('i')))
        assertEquals("I", KeyboardLayouts.shiftedLabel(turkish.key('ı')))
        assertEquals("I", KeyboardLayouts.shiftedLabel(english.key('i')))
        assertTrue("İyi" in turkish.suggestions("İy", emptyMap()))
    }

    @Test fun guardedCorrections() {
        assertEquals("The", english.correction("Teh"))
        assertEquals("THE", english.correction("TEH"))
        assertNull(english.correction("tEh"))
        assertNull(english.correction("teh", personal = setOf("teh")))
        assertEquals("morning", english.correction("mornign", setOf("morning")))
        assertNull(english.correction("mornign", setOf("morning", "mornign")))
        assertNull(english.correction("morning", setOf("morning")))
        assertEquals(listOf("brb", "be right back"), english.suggestions("brb", mapOf("brb" to "be right back")))
        assertTrue("hello" in english.suggestions("hell", emptyMap()))
        assertFalse("uncurated" in english.suggestions("uncu", emptyMap(), setOf("uncurated")))
        assertTrue("uncurated" in english.suggestions("uncuraetd", emptyMap(), setOf("uncurated")))
    }

    @Test fun everydayCompletionsAndTypoRepairs() {
        assertEquals(typingLayouts.keys, everydayWords.keys)
        everydayWords.forEach { (code, words) ->
            assertTrue(code, words.distinct().size >= 85)
        }
        val examples = listOf(
            Triple("en", "Apointment", "Appointment"),
            Triple("en", "MESSAAGE", "MESSAGE"),
            Triple("mk", "Благодаарам", "Благодарам"),
            Triple("sl", "sporočlo", "sporočilo"),
            Triple("de", "zusamen", "zusammen"),
            Triple("es", "graciias", "gracias"),
            Triple("fr", "bonjoour", "bonjour"),
            Triple("uk", "сьогдні", "сьогодні"),
            Triple("sr", "prijattelji", "prijatelji"),
            Triple("lt", "susitikmas", "susitikimas"),
            Triple("lv", "informācjia", "informācija"),
            Triple("tr", "teşekürler", "teşekkürler")
        )
        examples.forEach { (code, typed, expected) ->
            val layout = typingLayouts.getValue(code)
            val known = setOf(expected.lowercase())
            assertEquals(code, expected, layout.correction(typed, known))
            assertNull(layout.correction(typed, known + typed.lowercase()))
            assertNull(layout.correction(typed, known, setOf(typed.lowercase())))
        }
        assertTrue("пријатели" in typingLayouts.getValue("mk").suggestions("прија", emptyMap()))
        assertTrue("sporočilo" in typingLayouts.getValue("sl").suggestions("sporo", emptyMap()))
        assertNull(english.correction("morningg", setOf("morningg", "morning")))
        assertNull(english.correction("mornin", setOf("morning")))
        assertNull(english.correction("apointMent", setOf("appointment")))
        assertNull(english.correction("apointxment", setOf("appointment")))
        assertNull(english.correction("teh", setOf("teh")))
    }

    @Test fun backspaceTracksOnlyMatchingTypedWord() {
        val remaining = trackedRemainder("hellp", "say hellp", 9, 1)
        assertEquals("hell", remaining)
        assertTrue("hello" in english.suggestions(requireNotNull(remaining), emptyMap()))
        assertEquals("ž", trackedRemainder("žj", "žj", 2, 1))
        assertNull(trackedRemainder("hellp", "say hello", 9, 1))
        assertNull(trackedRemainder("hellp", "say hellp", 5, 1))
        assertNull(trackedRemainder("hellp", "sayhellp", 8, 1))
        assertNull(trackedRemainder("", "text", 4, 1))
        assertNull(trackedRemainder("ab", "ab", 2, 2))
    }

    @Test fun undoOnlyImmediatelyAndOnce() {
        val undo = CorrectionUndo()
        undo.record("teh", "the ")
        assertTrue(undo.consume { old, new -> old == "the " && new == "teh" })
        assertFalse(undo.consume { _, _ -> true })
        undo.record("teh", "the.")
        undo.clear()
        assertFalse(undo.consume { _, _ -> true })
    }

    @Test fun excludesPrivateAndStructuredFields() {
        val text = EditorInfo.TYPE_CLASS_TEXT
        assertTrue(allowsTypingHelp(text, 0))
        assertFalse(allowsTypingHelp(text, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
        listOf(EditorInfo.TYPE_CLASS_NUMBER, EditorInfo.TYPE_CLASS_PHONE, 0).forEach {
            assertFalse(allowsTypingHelp(it, 0))
        }
        listOf(EditorInfo.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD, EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, EditorInfo.TYPE_TEXT_VARIATION_URI,
            EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS).forEach {
            assertFalse(allowsTypingHelp(text or it, 0))
        }
    }

    private fun zip(content: String): ByteArray = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use {
            it.putNextEntry(ZipEntry("dictionary.txt"))
            it.write(content.toByteArray())
        }
    }.toByteArray()

    @Test fun boundedGboardPreview() {
        val data = "# Gboard Dictionary version:1\nabc\ta blue car\ten-US\n\tživjo\tsl"
        val expected = setOf("abc\ta blue car", "živjo\tživjo")
        assertEquals(expected, importWords(data.byteInputStream()))
        assertEquals(expected, importWords(zip(data).inputStream()))
        assertTrue(runCatching { importWords(zip("x".repeat(530000)).inputStream()) }.isFailure)
        assertTrue(runCatching { importWords("PKmalformed".byteInputStream()) }.isFailure)
        assertTrue(runCatching { importWords("bad\u0000".byteInputStream()) }.isFailure)
    }
}
