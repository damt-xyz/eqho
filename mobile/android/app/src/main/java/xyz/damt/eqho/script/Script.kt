package xyz.damt.eqho.script

import xyz.damt.eqho.i18n.tr
import xyz.damt.eqho.i18n.trKey

data class ScriptOption(val id: String, private val name: String, private val letters: String = "") {
    val label: String get() = if (letters.isEmpty()) tr(name) else tr(name) + " (${letters.replace(' ', '\u00A0')})"
}

private val latin = trKey("Latin")

private val cyrillic = ScriptOption("cyrillic", trKey("Cyrillic"))
private val casual = ScriptOption("latin-casual", latin, "sh, ch")
private val slavic = listOf(cyrillic, casual, ScriptOption("latin-iso", latin, "š, č"))
private val options = mapOf(
    "mk" to listOf(cyrillic, casual, ScriptOption("latin-official", latin, "š, č")),
    "sr" to listOf(ScriptOption("latin", latin, "č, š"), cyrillic, ScriptOption("latin-ascii", latin, "c, s")),
    "ru" to slavic, "uk" to slavic, "bg" to slavic,
    "el" to listOf(ScriptOption("greek", "Greek"), ScriptOption("latin-casual", "Greeklish"),
        ScriptOption("latin-iso", latin, "ELOT")),
    "zh" to listOf(ScriptOption("simplified", trKey("Simplified")), ScriptOption("traditional", trKey("Traditional")))
)

fun scriptKey(value: String) = value.trim { it.isWhitespace() && it.code !in 28..31 || it == '\u0085' }.let { key ->
    if (key.all { it.code < 128 }) key.lowercase() else key
}

fun scriptOptions(language: String) = options[scriptKey(language)].orEmpty()

fun resolveScript(language: String, choices: Map<String, String>): String {
    val available = scriptOptions(language)
    val stored = choices[scriptKey(language)]?.let(::scriptKey)
    return available.firstOrNull { it.id == stored }?.id ?: available.firstOrNull()?.id.orEmpty()
}

fun scriptOutput(text: String, language: String, choices: Map<String, String>) =
    convertScript(text, language, resolveScript(language, choices))

fun convertScript(text: String, language: String, scriptId: String): String {
    if (text.isEmpty() || scriptId.isEmpty()) return text
    val code = scriptKey(language)
    val id = scriptKey(scriptId)
    val available = options[code] ?: return text
    if (available.none { it.id == id }) return text
    if (code == "zh") return Chinese.convert(text, id)
    if (id == "cyrillic") return if (code == "sr") serbianCyrillic(text) else text
    if (id == "greek") return text
    val casualLatin = id == "latin-casual"
    val table = with(ScriptTables) {
        when (code) {
            "mk" -> if (casualLatin) mkCasual else mkOfficial
            "sr" -> srLatin
            "ru" -> if (casualLatin) ruCasual else ruIso
            "uk" -> if (casualLatin) ukCasual else ukIso
            "bg" -> if (casualLatin) bgCasual else bgIso
            "el" -> if (casualLatin) greeklish else elot
            else -> return text
        }
    }
    val latin = transliterate(text, table, greek = code == "el", ukCasual = code == "uk" && casualLatin)
    return if (id == "latin-ascii") serbianAscii(latin) else latin
}

private fun Int.upperLetter() = Character.isAlphabetic(this) && Character.isUpperCase(this)

private fun greekBase(c: Char) = when (c) {
    'ά', 'ἀ', 'ἁ' -> 'α'
    'έ' -> 'ε'
    'ή' -> 'η'
    'ί', 'ϊ', 'ΐ' -> 'ι'
    'ό' -> 'ο'
    'ύ', 'ϋ', 'ΰ' -> 'υ'
    'ώ' -> 'ω'
    'ς' -> 'σ'
    else -> c
}

private val greekPairs = mapOf("ου" to "ou", "αι" to "ai", "ει" to "ei", "οι" to "oi",
    "μπ" to "mp", "ντ" to "nt", "γκ" to "gk", "γγ" to "gk")

private fun transliterate(text: String, table: Map<Char, String>, greek: Boolean, ukCasual: Boolean) = buildString {
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        val lower = ch.lowercaseChar()
        val key = if (greek) greekBase(lower) else lower
        val pair = if (greek && i + 1 < text.length) {
            greekPairs["$key${greekBase(text[i + 1].lowercaseChar())}"]
        } else null
        val mapped = if (ukCasual && lower == 'ї' && i > 0 && Character.isAlphabetic(text.codePointBefore(i))) {
            "i"
        } else pair ?: table[key]
        if (mapped == null) append(ch)
        else if (!ch.isUpperCase()) append(mapped)
        else {
            val next = if (i + 1 < text.length) text.codePointAt(i + 1) else 0
            val prevUpper = i > 0 && text.codePointBefore(i).upperLetter()
            val nextLower = Character.isAlphabetic(next) && Character.isLowerCase(next)
            val caps = next.upperLetter() || (prevUpper && (greek || !nextLower))
            append(if (caps) mapped.uppercase() else mapped.replaceFirstChar { it.uppercase() })
        }
        i += if (pair == null) 1 else 2
    }
}

private fun serbianAscii(text: String) = buildString {
    text.forEachIndexed { i, c ->
        when (c) {
            'č', 'ć' -> append('c')
            'Č', 'Ć' -> append('C')
            'š' -> append('s')
            'Š' -> append('S')
            'ž' -> append('z')
            'Ž' -> append('Z')
            'đ' -> append("dj")
            'Đ' -> append(if (i + 1 < text.length && text.codePointAt(i + 1).upperLetter()) "DJ" else "Dj")
            else -> append(c)
        }
    }
}

private val compounds = listOf("injek", "konjug", "nadživ", "podžan", "tanjug")
private val serbianPairs = mapOf("lj" to 'љ', "nj" to 'њ', "dž" to 'џ')
private const val latinLetters = "abvgdđežzijklmnoprstćufhcčš"
private const val cyrillicLetters = "абвгдђежзијклмнопрстћуфхцчш"

private val serbianSingles = (latinLetters + latinLetters.uppercase()).toList()
    .zip((cyrillicLetters + cyrillicLetters.uppercase()).toList())
    .associate { (latin, cyrillic) -> latin.code to cyrillic.code }

private fun serbianCyrillic(text: String) = buildString {
    val chars = text.codePoints().toArray()
    var i = 0
    while (i < chars.size) {
        val c = chars[i]
        val pair = if (i + 1 < chars.size && c < 65536 && chars[i + 1] < 65536) {
            serbianPairs["${c.toChar().lowercaseChar()}${chars[i + 1].toChar().lowercaseChar()}"]
        } else null
        if (pair != null) {
            val start = maxOf(0, i - 3)
            val context = String(chars, start, minOf(i + 5, chars.size) - start).lowercase()
            if (compounds.none { context.contains(it) }) {
                append(if (Character.isUpperCase(c)) pair.uppercaseChar() else pair)
                i += 2
                continue
            }
        }
        appendCodePoint(serbianSingles[c] ?: c)
        i++
    }
}

private object Chinese {
    private val simplified by lazy { load("simplified", 3221) }
    private val traditional by lazy { load("traditional", 3881) }

    private fun load(id: String, count: Int): Map<Int, Int>? = try {
        val stream = requireNotNull(javaClass.getResourceAsStream("/script/$id.txt"))
        val table = HashMap<Int, Int>(count * 2)
        stream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                require(line.codePointCount(0, line.length) == 2 && '\uFFFD' !in line)
                table[line.codePointAt(0)] = line.codePointBefore(line.length)
            }
        }
        require(table.size == count)
        table
    } catch (_: Exception) {
        // Preserve the transcript if a damaged distribution lacks a complete table.
        null
    }

    fun convert(text: String, id: String): String {
        val table = (if (id == "traditional") traditional else simplified) ?: return text
        return buildString {
            var i = 0
            while (i < text.length) {
                val point = text.codePointAt(i)
                appendCodePoint(table[point] ?: point)
                i += Character.charCount(point)
            }
        }
    }
}

internal fun readScripts(get: (String) -> String?): Map<String, String> = buildMap {
    for (code in options.keys) get(code)?.let { put(code, it) }
}

internal fun writeScripts(choices: Map<String, String>, put: (String, String?) -> Unit) {
    for (code in options.keys) put(code, choices[code])
}
