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
        assertEquals(31, typingLayouts.size)
        typingLayouts.values.forEach {
            assertEquals(it.code, if (it.code == "th" || it.code == "lo") 4 else 3, it.letters.size)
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

    @Test fun azerbaijaniHasTheTurkishCapitals() {
        val azerbaijani = typingLayouts.getValue("az")
        assertEquals("İ", KeyboardLayouts.shiftedLabel(azerbaijani.key('i')))
        assertEquals("I", KeyboardLayouts.shiftedLabel(azerbaijani.key('ı')))
        assertEquals("Ə", KeyboardLayouts.shiftedLabel(azerbaijani.key('ə')))
        assertTrue("w" in azerbaijani.key('ü').ownLetters)
    }

    @Test fun everyLetterOfTheNewLanguagesCanBeTyped() {
        val alphabets = mapOf(
            "hu" to "aábcdeéfghiíjklmnoóöőpqrstuúüűvwxyz", "et" to "abcdefghijklmnopqrsšzžtuvwõäöüxy",
            "sq" to "abcçdeëfghijklmnopqrstuvxyz", "bs" to "abcčćdđefghijklmnoprsštuvzž",
            "az" to "abcçdeəfgğhxıijkqlmnoöprsştuüvyz", "fa" to "آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیئءأؤ",
            "ur" to "آابپتٹثجچحخدڈذرڑزژسشصضطظعغفقکگلمنںوہھءیےئؤ",
            // Every consonant, vowel and tone mark in use.
            "th" to "กขคฆงจฉชซฌญฎฏฐฑฒณดตถทธนบปผฝพฟภมยรฤลฦวศษสหฬอฮฯะ\u0E31าำ\u0E34\u0E35\u0E36\u0E37\u0E38\u0E39เแโใไๆ\u0E47\u0E48\u0E49\u0E4A\u0E4B\u0E4C",
            "lo" to "ກຂຄງຈສຊຍດຕຖທນບປຜຝພຟມຢຣລວຫອຮຯະ\u0EB1າຳ\u0EB4\u0EB5\u0EB6\u0EB7\u0EB8\u0EB9\u0EBB\u0EBCຽເແໂໃໄໆ\u0EC8\u0EC9\u0ECA\u0ECB\u0ECC\u0ECDໜໝ"
        )
        alphabets.forEach { (code, alphabet) ->
            val layout = typingLayouts.getValue(code)
            val keys = layout.letters.joinToString("").map(layout::key)
            val typed = keys.joinToString("") { it.output + it.shifted.orEmpty() + it.ownLetters }.toSet()
            assertEquals(code, "", alphabet.filterNot { it in typed })
        }
        // The second layer has one sign for every key.
        for (code in listOf("ur", "th", "lo")) {
            val layout = typingLayouts.getValue(code)
            assertTrue(code, layout.letters.joinToString("").all { layout.key(it).shifted != null })
            assertFalse(code, layout.hasCapitals)
        }
        assertTrue(typingLayouts.values.filterNot { it.code in listOf("fa", "ur", "th", "lo") }.all { it.hasCapitals })
    }

    @Test fun rowsOfTheKeyboard() {
        fun ids(code: String, layer: KeyboardLayer = KeyboardLayouts.letters) =
            typingLayouts.getValue(code).rowsFor(layer).map { row -> row.keys.map { it.id } }
        assertEquals(KeyboardLayouts.letters.rows.map { row -> row.keys.map { it.id } }, ids("en"))
        // The symbols are the same for everyone who writes from left to right.
        assertEquals(KeyboardLayouts.symbols1.rows, english.rowsFor(KeyboardLayouts.symbols1))
        for (code in listOf("th", "lo")) {
            val rows = ids(code)
            assertEquals(code, 5, rows.size)
            assertEquals(code, KeyboardLayouts.KEY_ID_SHIFT, rows[3].first())
            assertEquals(code, KeyboardLayouts.KEY_ID_BACKSPACE, rows[3].last())
            assertEquals(code, KeyboardLayouts.letters.rows[3].keys.map { it.id }, rows[4])
        }
        // Persian has no capitals and no second layer, so no Shift, and a key for the half-space.
        val persian = ids("fa")
        assertFalse(persian.flatten().contains(KeyboardLayouts.KEY_ID_SHIFT))
        assertEquals(1, persian.last().count { it == KeyboardLayouts.KEY_ID_HALF_SPACE })
        assertEquals(KeyboardLayouts.KEY_ID_SHIFT, ids("ur")[2].first())
        typingLayouts.values.forEach { layout ->
            listOf(KeyboardLayouts.letters, KeyboardLayouts.lettersEmail, KeyboardLayouts.symbols1, KeyboardLayouts.symbols2).forEach { layer ->
                val keys = layout.rowsFor(layer).flatMap { it.keys }.map { it.id }
                assertEquals("${layout.code} ${layer.id}", keys.size, keys.toSet().size)
            }
        }
        // Letters and symbols have the same comma, and none of the two pages has a Latin one left.
        for (code in listOf("fa", "ur")) {
            val layout = typingLayouts.getValue(code)
            for (layer in listOf(KeyboardLayouts.letters, KeyboardLayouts.symbols1)) {
                val typed = layout.rowsFor(layer).flatMap { it.keys }.map { it.output }
                assertTrue("$code ${layer.id}", "،" in typed)
                assertFalse("$code ${layer.id}", "," in typed)
            }
        }
        val hungarian = typingLayouts.getValue("hu").rowsFor(KeyboardLayouts.letters).flatMap { it.keys }.map { it.output }
        assertTrue(hungarian.containsAll("öüóőúéáű".map { it.toString() }))
        // An address keeps its Latin full stop.
        val urdu = typingLayouts.getValue("ur")
        assertEquals("۔", urdu.rowsFor(KeyboardLayouts.letters).last().keys.single { it.id == "letter_period" }.output)
        assertEquals(".", urdu.rowsFor(KeyboardLayouts.lettersEmail).last().keys.single { it.id == "letter_period" }.output)
    }

    @Test fun bracketsLookLikeTheirKeyInRightToLeftText() {
        val persian = typingLayouts.getValue("fa")
        assertEquals(")", persian.typed(textKey("(")).output)
        assertEquals("(", persian.typed(textKey("(")).label)
        assertEquals("«", persian.typed(textKey("»")).output)
        assertEquals("س", persian.typed(textKey("س")).output)
        assertEquals("(", english.typed(textKey("(")).output)
        assertEquals("۱", persian.hint("1"))
        assertEquals("۰", persian.hint("0"))
        assertEquals("1", typingLayouts.getValue("ur").hint("1"))
        assertEquals("◌\u0E48", KeyboardLayouts.visible("\u0E48"))
        assertEquals("ก", KeyboardLayouts.visible("ก"))
    }

    @Test fun wordsAreFollowedInEveryScript() {
        val persian = typingLayouts.getValue("fa")
        assertTrue(persian.continuesWord("س", inWord = false))
        assertTrue(persian.continuesWord("\u200C", inWord = true))
        assertFalse(persian.continuesWord("\u200C", inWord = false))
        assertFalse(persian.continuesWord("،", inWord = true))
        assertTrue(typingLayouts.getValue("ur").continuesWord("\u0654", inWord = true))
        assertTrue(english.continuesWord("’", inWord = true))
        // No spaces between words, so there is no word to follow.
        assertFalse(typingLayouts.getValue("th").continuesWord("ก", inWord = false))
        assertEquals(emptyList<String>(), typingLayouts.getValue("lo").suggestions("ກ", emptyMap()))
        assertNull(typingLayouts.getValue("th").correction("ก"))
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
        assertEquals(typingLayouts.values.filter { it.hasWords }.map { it.code }.toSet(), everydayWords.keys)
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
            Triple("tr", "teşekürler", "teşekkürler"),
            Triple("hu", "köszönömm", "köszönöm"),
            Triple("et", "suurepäarne", "suurepärane"),
            Triple("sq", "faleminderitt", "faleminderit"),
            Triple("bs", "prijattelji", "prijatelji"),
            Triple("az", "təşəkür", "təşəkkür"),
            Triple("fa", "خانوداه", "خانواده"),
            Triple("ur", "معلوامت", "معلومات")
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
