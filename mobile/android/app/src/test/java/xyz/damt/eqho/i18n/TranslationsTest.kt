package xyz.damt.eqho.i18n

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TranslationsTest {
    @After
    fun backToEnglish() = AppLanguage.useForTest(Translations.ENGLISH)

    private val sample = """
        msgid ""
        msgstr ""
        "Language: hr\n"

        #: Some.kt
        msgid "Copy"
        msgstr "Kopiraj"

        msgctxt "quality"
        msgid "Light"
        msgstr "Lagana"

        msgid "Light"
        msgstr "Svijetla"

        msgid "Say \"hi\"\nnow"
        msgstr "Reci \"bok\"\nsada"

        msgid "{0} of {1}"
        msgstr "od {1}: {0}"

        msgid "{0} day"
        msgid_plural "{0} days"
        msgstr[0] "{0} dan"
        msgstr[1] "{0} dana"
        msgstr[2] "{0} dana!"

        msgid "Empty"
        msgstr ""
    """.trimIndent()

    @Test
    fun readsTextsContextsAndPlurals() {
        AppLanguage.useForTest(Translations.parse("hr", sample))
        assertEquals("Kopiraj", tr("Copy"))
        assertEquals("Lagana", trIn("quality", "Light"))
        assertEquals("Svijetla", tr("Light"))
        assertEquals("Reci \"bok\"\nsada", tr("Say \"hi\"\nnow"))
        assertEquals("od 7: 3", tr("{0} of {1}", 3, 7))
        assertEquals("1 dan", trCount(1, "{0} day", "{0} days"))
        assertEquals("3 dana", trCount(3, "{0} day", "{0} days"))
        assertEquals("11 dana!", trCount(11, "{0} day", "{0} days"))
    }

    @Test
    fun missingTextStaysEnglish() {
        AppLanguage.useForTest(Translations.parse("hr", sample))
        assertEquals("Empty", tr("Empty"))
        assertEquals("Not there", tr("Not there"))
        assertEquals("2 taps", trCount(2, "{0} tap", "{0} taps"))
    }

    @Test
    fun aValueWithBracesIsNotFilledAgain() {
        assertEquals("{1} and b", tr("{0} and {1}", "{1}", "b"))
    }

    @Test
    fun phoneLanguageDecidesUntilOneIsChosen() {
        assertEquals("hr", AppLanguage.resolve("", listOf("sw", "hr", "de")))
        assertEquals("id", AppLanguage.resolve("", listOf("in")))
        assertEquals("en", AppLanguage.resolve("", listOf("sw")))
        assertEquals("ja", AppLanguage.resolve("ja", listOf("hr")))
        for (code in listOf("mk", "sr", "sl", "lt", "lv", "tr", "hu", "et", "sq", "bs", "az", "th", "lo", "fa", "ur")) assertEquals(code, AppLanguage.resolve("", listOf("sw", code)))
        assertEquals("hr", AppLanguage.resolve("xx", listOf("hr")))
    }

    @Test
    fun pluralFormsFollowEachLanguage() {
        fun forms(code: String, vararg n: Long) = n.map { Translations.pluralForm(code, it) }
        assertEquals(listOf(0, 1, 2, 2, 0, 1), forms("ru", 1, 3, 5, 11, 21, 22))
        assertEquals(listOf(0, 1, 2, 2, 2, 1), forms("pl", 1, 3, 5, 12, 21, 22))
        assertEquals(listOf(0, 1, 2, 2), forms("cs", 1, 4, 5, 22))
        assertEquals(listOf(0, 1, 1, 2, 1), forms("ro", 1, 0, 19, 20, 101))
        assertEquals(listOf(0, 0, 1), forms("fr", 0, 1, 2))
        assertEquals(listOf(1, 0, 1), forms("de", 0, 1, 2))
        assertEquals(listOf(0, 0), forms("ja", 1, 5))
        assertEquals(listOf(0, 1, 1, 1, 0, 1), forms("mk", 1, 2, 5, 11, 21, 111))
        assertEquals(listOf(0, 1, 2, 2, 0, 1), forms("sr", 1, 3, 5, 11, 21, 22))
        assertEquals(listOf(0, 1, 2, 2, 3, 3, 0, 1), forms("sl", 1, 2, 3, 4, 5, 11, 101, 102))
        for (code in listOf("lt", "lv")) {
            assertEquals(code, listOf(0, 1, 1, 2, 2, 2, 0, 1), forms(code, 1, 2, 9, 10, 11, 19, 21, 22))
        }
        for (code in listOf("tr", "hu", "az", "th", "lo", "fa")) assertEquals(code, listOf(0, 0), forms(code, 1, 5))
        for (code in listOf("et", "sq", "ur")) assertEquals(code, listOf(1, 0, 1, 1), forms(code, 0, 1, 2, 21))
        assertEquals(listOf(2, 0, 1, 2, 2, 0, 1), forms("bs", 0, 1, 2, 5, 11, 21, 22))
    }

    /** Every language has every text, with the same {0} and as many counted forms as it needs. */
    @Test
    fun everyLanguageIsComplete() {
        val tables = AppLanguage.NAMES.keys.minus("en").associateWith { code ->
            Translations.parse(code, File("src/main/assets/i18n/$code.po").readText())
        }
        val all = tables.values.flatMapTo(HashSet()) { it.keys }
        assertTrue(all.size > 600)
        val marks = Regex("\\{[1-9]\\}")
        val wrong = tables.flatMap { (code, table) ->
            all.mapNotNull { key ->
                val forms = table.forms(key)
                val text = key.substringAfter('\u0004')
                val counted = tables.values.any { it.forms(key).size > 1 }
                when {
                    forms.isEmpty() || forms.any { it.isBlank() } -> "$code: missing '$text'"
                    forms.size != (if (counted) Translations.pluralForms(code) else 1) -> "$code: forms of '$text'"
                    forms.any { form -> marks.findAll(form).map { it.value }.toSet() != marks.findAll(text).map { it.value }.toSet() } ->
                        "$code: marks in '$text'"
                    else -> null
                }
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }
}
