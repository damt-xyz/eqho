package xyz.damt.eqho.engine

import java.util.Locale

/**
 * Removes filler sounds ("um", "ähm", "euh") and accidental repeats ("the the") from dictated text.
 *
 * Every language has its own lists, because a filler in one language is a word in another: "um" is
 * "one" in Portuguese, "er" is "there" in Dutch and "eh" belongs to the German "eh und je". The
 * repeat lists only hold words that are not doubled in correct sentences. German "die die", French
 * "nous nous" and Dutch "je je" are correct, so they are not on the lists. The same goes for "one a":
 * Italian "ne ha vista una una volta", Portuguese "tem um um pouco maior", German "ein ein Jahr altes".
 */
internal object SpokenCleanup {

    /** Works in every language. Two letters are too few: "mm" is a unit, and Finnish for "among others". */
    private const val HUMMING = "hmm+|mmm+"

    private class Rules(
        fillers: String,
        repeats: String,
        /** Words from [repeats] that may follow themselves after a comma: "hier stehe ich, ich kann". */
        val commaIsFine: Set<String> = emptySet()
    ) {
        val filler = Regex("([,،]?)([ \\t]*)$WORD_START($fillers)$WORD_END(?![ \\t]*[?!؟])([ \\t]*)(\\.{2,}|…|[,،.۔;:])?[ \\t]*", RegexOption.IGNORE_CASE)
        /** Null in languages that are written without spaces. */
        val repeat = repeats.takeIf { it.isNotEmpty() }?.let {
            Regex("$WORD_START(${it.trim().split(' ').joinToString("|")})(?:,?[ \\t]+\\1)+$WORD_END", RegexOption.IGNORE_CASE)
        }
    }

    // Spelled out, because \w and \b do not know letters like "ä" on every system.
    private const val WORD_START = "(?<![\\p{L}\\p{M}\\p{N}\\u200C'’:(\\-])"
    private const val WORD_END = "(?![\\p{L}\\p{M}\\p{N}\\u200C'’)\\-])"

    private val byLanguage: Map<String, Rules> = mapOf(
        "en" to Rules("um+|uh+|er|erm+|hm+|mmm+", "i the a an and of we they she your our their or if because i'm it's but", setOf("but")),
        "de" to Rules("ä+h+m*|ä+m+|ö+h+m*|ehm+|hm+|mmm+", "ich und wir dass für im oder wenn aber mein", setOf("ich", "wir", "aber")),
        "it" to Rules("ehm+|uhm+|hm+|mmm+", "il lo gli i e di un io che non per con ho del della mio nel ma", setOf("io", "che")),
        "es" to Rules("ehm+|em+|uhm+|hm+|mmm+", "el los las de un y yo en con se me mi por lo al su pero", setOf("yo", "se", "pero")),
        "pt" to Rules("hum+|ahn|ãh+|ehm+|hm+|mmm+", "o os as e de eu com para em por mas no na meu minha", setOf("eu")),
        "fr" to Rules("euh+|heu+|hum+|hm+|mmm+", "je le les de et à il ils on tu du des mon ma pour dans que mais c'est j'ai", setOf("que")),
        "nl" to Rules("eh+|ehm+|uh+|uhm+|euh+|hm+|mmm+", "ik de en te hij we wij of naar maar", setOf("ik", "wij", "maar")),
        "pl" to Rules("yy+|ee+(?![ \\t]+tam)|ehm+|em+|hm+|mmm+", "i w z na do się ja że o po za ale od"),
        "cs" to Rules("ehm+|ee+|éé+|hm+|mmm+", "a v na do že jsem já ale pro z s o k za po když"),
        "sk" to Rules("ehm+|ee+|éé+|hm+|mmm+", "a v na do že som ja ale pre z s o k za po keď aby"),
        "hr" to Rules("ehm+|ee+|hm+|mmm+", "i u na se ja za od ali smo što s o kako ako li"),
        "ro" to Rules("ăă+m*|ăm+|îî+|ehm+|hm+|mmm+", "și în de că cu eu am un o pe pentru dar din să"),
        "fi" to Rules("öö+|ö+h+m*|ää+|ehm+|hm+|mmm+", "ja että minä mä mutta kun jos hän me tai"),
        "ru" to Rules("э+(?:-э+)*м*|гм+|хм+|ммм+", "я и в на с мы он у к по но для из от", setOf("я", "он")),
        "uk" to Rules("ее+|е(?:-е+)+|ем+|гм+|хм+|ммм+", "я і в у на з ми він до по але для від та"),
        "bg" to Rules("ъ+м*|хм+|ммм+", "и в на с аз за от по но той тя че"),
        "mk" to Rules("ъ+м*|хм+|ммм+", "во на со јас за од по но тој таа дека"),
        "sr" to Rules("ehm+|ee+|hm+|mmm+|ъ+м+|ее+|хм+|ммм+", "i u na ja se ali od za ako smo и у на ја се али од за ако смо"),
        "sl" to Rules("ehm+|ee+m*|hm+|mmm+", "in v na jaz ali ker z s"),
        "lt" to Rules("ė+m+|ėė+|ee+|hm+|mmm+", "aš ir bet į iš su kad nes mes", setOf("aš")),
        "lv" to Rules("ē+m+|ēē+|hm+|mmm+", "es un bet uz no ar ka mēs"),
        // Not "benim": "O benim benim" is correct.
        "tr" to Rules("ıı+m*|eee+|ee+m+|hı?m+|mmm+", "ben ama çünkü eğer", setOf("ama")),
        "hu" to Rules("öö+m*|őő+m*|ehm+|hm+|mmm+", "a és én mi egy de ha mert", setOf("én", "mi", "ha")),
        "et" to Rules("ee+m*|õõ+|ää+m+|ehm+|hm+|mmm+", "ja ma et mina see aga kui me", setOf("ma", "mina", "see", "me")),
        "sq" to Rules("ëë+m*|ëm+|ehm+|hm+|mmm+", "dhe unë në një me për por ne ai ajo", setOf("unë", "ne", "ai", "ajo")),
        "bs" to Rules("ehm+|uhm+|ee+|hm+|mmm+", "i u na se ja za od ali smo s o ako"),
        "az" to Rules("ıı+m*|əə+m*|ehm+|hı?m+|mmm+", "və mən ki biz amma üçün", setOf("mən", "biz")),
        "fa" to Rules("امم+", "و من که ما"),
        "ur" to Rules("امم+", "کو سے نے کہ"),
        "th" to Rules("เอ่อ+", ""),
        "lo" to Rules("ເອີ່+", "")
    )

    private val otherLanguages = Regex("(,?)([ \\t]*)$WORD_START($HUMMING)$WORD_END(?![ \\t]*[?!])([ \\t]*)(\\.{2,}|…|[,.;:])?[ \\t]*", RegexOption.IGNORE_CASE)

    /** Small words that are also part of a name: "van Van Gogh", "de de Saussure". */
    private val nameWords = setOf("de", "di")

    fun clean(text: String, language: String): String {
        if (text.isBlank()) return text
        val rules = byLanguage[language.lowercase().substringBefore('-').substringBefore('_')]
        val withoutFillers = removeFillers(text, rules?.filler ?: otherLanguages, language)
        val repeat = rules?.repeat ?: return withoutFillers
        return removeRepeats(withoutFillers, repeat, rules.commaIsFine)
    }

    private fun removeFillers(text: String, filler: Regex, language: String): String {
        // Turkish has two letters i: "istersen" starts a sentence as "İstersen".
        val locale = if (language.lowercase().startsWith("tr")) Locale.forLanguageTag("tr") else Locale.ROOT
        var out = text
        var from = 0
        while (true) {
            val match = filler.find(out, from) ?: return out
            val sound = match.groupValues[3]
            // "ER" and "EM" are abbreviations, not sounds.
            if (sound.length > 1 && sound.all { it.isUpperCase() }) {
                from = match.range.last + 1
                continue
            }
            // "до н.э." is an abbreviation, "у, э, я" and "буква э" are letters.
            if (sound.length == 1 && isLetterOrAbbreviation(out, match)) {
                from = match.range.last + 1
                continue
            }
            val before = out.substring(0, match.range.first)
            var after = out.substring(match.range.last + 1)
            val commaBefore = match.groupValues[1].isNotEmpty()
            val mark = match.groupValues[5]
            val startsSentence = !commaBefore && isSentenceStart(before)
            val between = when {
                startsSentence -> {
                    if (sound.first().isUpperCase()) after = after.replaceFirstChar { it.uppercase(locale) }
                    if (before.isEmpty()) "" else match.groupValues[2]
                }
                mark == "." || mark == "۔" || mark == ";" || mark == ":" -> if (after.isEmpty()) mark else "$mark "
                after.isEmpty() || after.first() == '\n' -> ""
                // "Well, um... An orangutan": the pause ends the sentence.
                (mark.startsWith("..") || mark == "…") && after.first().isUpperCase() -> "$mark "
                commaBefore -> match.groupValues[1] + " "
                else -> " "
            }
            out = before + between + after
            // The same place again: "um, uh, I think".
            from = before.length
            if (out.isEmpty()) return out
        }
    }

    private fun isLetterOrAbbreviation(text: String, match: MatchResult): Boolean {
        val before = text.substring(0, match.range.first)
        val after = text.substring(match.range.last + 1)
        val touchesPause = match.groupValues[1].isNotEmpty() || match.groupValues[5].isNotEmpty() || isSentenceStart(before)
        if (!touchesPause) return true
        if (before.endsWith('.') && match.groupValues[2].isEmpty()) return true
        // "а, э, думаю" has a word after it, "у, э, я" another letter.
        return singleLetterAtEnd.containsMatchIn(before) && singleLetterAtStart.containsMatchIn(after)
    }

    private val singleLetterAtEnd = Regex("(?<!\\p{L})\\p{L}$")
    private val singleLetterAtStart = Regex("^\\p{L}(?!\\p{L})")

    private fun removeRepeats(text: String, repeat: Regex, commaIsFine: Set<String>): String = repeat.replace(text) { match ->
        val said = match.value
        val word = match.groupValues[1]
        val small = word.lowercase()
        val again = said.substring(word.length)
        val startsSentence = isSentenceStart(text.substring(0, match.range.first))
        val keep = when {
            // A capital inside the sentence is a name or a letter: "van Van Gogh", "C e E".
            small != "i" && small != "i'm" && again.any { it.isUpperCase() } -> true
            // "from A a B" is not a slip, "A a cat" is.
            word.length == 1 && small != "i" && word.first().isUpperCase() && !startsSentence -> true
            ',' in again && small in commaIsFine -> true
            small in nameWords && text.substring(match.range.last + 1).trimStart().firstOrNull()?.isUpperCase() == true -> true
            else -> false
        }
        if (keep) said else word
    }

    private fun isSentenceStart(before: String): Boolean {
        val last = before.trimEnd(' ', '\t').lastOrNull() ?: return true
        return last in ".!?…؟۔\n\"“”„«»¿¡"
    }
}
