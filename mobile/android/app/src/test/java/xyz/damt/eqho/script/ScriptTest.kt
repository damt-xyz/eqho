package xyz.damt.eqho.script

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.damt.eqho.audio.AudioFileTranscriber

class ScriptTest {
    @Test fun optionsAndPersistence() {
        val defaults = mapOf("mk" to "cyrillic", "sr" to "latin", "ru" to "cyrillic",
            "uk" to "cyrillic", "bg" to "cyrillic", "el" to "greek", "zh" to "simplified")
        for ((language, default) in defaults) {
            assertEquals(default, resolveScript(language, mapOf(language to "invalid")))
            assertEquals(if (language == "zh") 2 else 3, scriptOptions(language).size)
        }
        val disk = mutableMapOf<String, String?>()
        writeScripts(mapOf("sr" to " CYRILLIC ", "ru" to "latin-iso")) { key, id -> disk[key] = id }
        val restored = readScripts { disk[it] }
        assertEquals("cyrillic", resolveScript(" SR ", restored))
        assertEquals("latin-iso", resolveScript("ru", restored))
        assertEquals("cyrillic", resolveScript("uk", restored))
        assertEquals("", resolveScript("en", restored))
        assertEquals("Ш", convertScript("Ш", "mk", "latin-iso"))
        assertEquals("Ш", convertScript("Ш", "en", "latin-casual"))
    }

    @Test fun namesShowTheirLetters() {
        assertEquals(listOf("Latin (č,\u00A0š)", "Cyrillic", "Latin (c,\u00A0s)"), scriptOptions("sr").map { it.label })
        assertEquals(listOf("Cyrillic", "Latin (sh,\u00A0ch)", "Latin (š,\u00A0č)"), scriptOptions("mk").map { it.label })
        assertEquals(listOf("Simplified", "Traditional"), scriptOptions("zh").map { it.label })
    }

    @Test fun casePunctuationAndDigraphs() {
        assertEquals("Shto, KJJ!", convertScript("Што, ЌЈ!", " MK ", " LATIN-CASUAL "))
        assertEquals("Što ḱ", convertScript("Што ќ", "mk", "latin-official"))
        assertEquals("Dž Đak", scriptOutput("Џ Ђак", "sr", emptyMap()))
        assertEquals("DJAK Dj", convertScript("ЂАК Ђ", "sr", "latin-ascii"))
        assertEquals("Љ њ џ инјекција конјугација надживети поджанр танјуг",
            convertScript("Lj nj dž injekcija konjugacija nadživeti podžanr tanjug", "sr", "cyrillic"))
        assertEquals("SHCHUKA", convertScript("ЩУКА", "ru", "latin-casual"))
        assertEquals("Ŝʺʹ", convertScript("Щъь", "ru", "latin-iso"))
        assertEquals("Kyiv", convertScript("Київ", "uk", "latin-casual"))
        assertEquals("Kyjiv", convertScript("Київ", "uk", "latin-iso"))
        assertEquals("Shtastie", convertScript("Щастие", "bg", "latin-casual"))
        assertEquals("Štă", convertScript("Щъ", "bg", "latin-iso"))
        assertEquals("Gk ou Ks us", convertScript("Γγ ού Ξ υς", "el", "latin-casual"))
        assertEquals("OU X ys", convertScript("ΟΥ Ξ υς", "el", "latin-iso"))
    }

    @Test fun ukrainianCasualUsesPreviousUnicodeLetter() {
        assertEquals("Yizha, yi! Yi YIZHA KYIV", convertScript("Їжа, ї! Ї ЇЖА КИЇВ", "uk", "latin-casual"))
        assertEquals("ai ii yii bI", convertScript("аї ії її бЇ", "uk", "latin-casual"))
        assertEquals("𐐀i 😀yi 2yi-yi", convertScript("𐐀ї 😀ї 2ї-ї", "uk", "latin-casual"))
        assertEquals("Ji aji", convertScript("Ї аї", "uk", "latin-iso"))
    }

    @Test fun audioLanguageAndSupplementaryScalars() {
        val choices = mapOf("zh" to "traditional", "sr" to "cyrillic")
        val audio = AudioFileTranscriber.storedTranscriptionLanguage(null, false, "zh")
        val unknown = AudioFileTranscriber.storedTranscriptionLanguage(null, true, "auto")
        assertEquals("中國𠗣😀", scriptOutput("中国㓆😀", audio, choices))
        assertEquals("中国𠵾", scriptOutput("中國㗲", "zh", emptyMap()))
        assertEquals("𠁞", convertScript("𠀾", "zh", "traditional"))
        assertEquals("𠀾", convertScript("𠁞", "zh", "simplified"))
        assertEquals("中国", scriptOutput("中国", unknown, choices))
    }
}
