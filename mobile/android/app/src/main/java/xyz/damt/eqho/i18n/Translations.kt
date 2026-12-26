package xyz.damt.eqho.i18n

/** One language's texts, read from a gettext (`.po`) file. */
class Translations private constructor(
    val code: String,
    private val texts: Map<String, List<String>>
) {
    val keys: Set<String> get() = texts.keys

    fun find(text: String, context: String?): String =
        texts[key(text, context)]?.firstOrNull()?.takeIf { it.isNotEmpty() } ?: text

    fun findPlural(count: Long, one: String, other: String): String {
        val forms = texts[key(one, null)]
        if (forms == null || forms.any { it.isEmpty() }) return if (count == 1L) one else other
        return forms[pluralForm(code, count).coerceAtMost(forms.lastIndex)]
    }

    fun forms(key: String): List<String> = texts[key].orEmpty()

    companion object {
        val ENGLISH = Translations("en", emptyMap())

        fun key(text: String, context: String?): String = if (context == null) text else "$context\u0004$text"

        /** How many forms a counted text has in [code]. */
        fun pluralForms(code: String): Int = when (code) {
            "zh", "ja", "ko", "vi", "id", "tr", "hu", "az", "th", "lo", "fa" -> 1
            "pl", "ru", "uk", "cs", "sk", "hr", "ro", "sr", "lt", "lv", "bs" -> 3
            "sl" -> 4
            else -> 2
        }

        /** Which form [n] needs, by the usual gettext rules. */
        fun pluralForm(code: String, n: Long): Int {
            val ten = n % 10
            val hundred = n % 100
            val few = ten in 2..4 && hundred !in 12..14
            return when (code) {
                "zh", "ja", "ko", "vi", "id", "tr", "hu", "az", "th", "lo", "fa" -> 0
                "fr", "pt" -> if (n > 1) 1 else 0
                "ru", "uk", "hr", "sr", "bs" -> if (ten == 1L && hundred != 11L) 0 else if (few) 1 else 2
                "mk" -> if (ten == 1L && hundred != 11L) 0 else 1
                "lt", "lv" -> if (ten == 1L && hundred != 11L) 0 else if (ten >= 2 && hundred !in 11..19) 1 else 2
                "sl" -> when (hundred) { 1L -> 0; 2L -> 1; 3L, 4L -> 2; else -> 3 }
                "pl" -> if (n == 1L) 0 else if (few) 1 else 2
                "cs", "sk" -> if (n == 1L) 0 else if (n in 2..4) 1 else 2
                "ro" -> if (n == 1L) 0 else if (n == 0L || hundred in 1..19) 1 else 2
                else -> if (n == 1L) 0 else 1
            }
        }

        fun parse(code: String, po: String): Translations {
            val texts = HashMap<String, List<String>>()
            var context: String? = null
            var id: String? = null
            val forms = ArrayList<StringBuilder>()
            var target: StringBuilder? = null
            val idText = StringBuilder()
            val contextText = StringBuilder()

            fun store() {
                val text = id?.let { idText.toString() }
                if (!text.isNullOrEmpty() && forms.isNotEmpty()) {
                    texts[key(text, context?.let { contextText.toString() })] = forms.map { it.toString() }
                }
                context = null
                id = null
                forms.clear()
                idText.clear()
                contextText.clear()
            }

            for (raw in po.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val quote = line.indexOf('"')
                if (quote < 0) continue
                when (val word = line.substring(0, quote).trim()) {
                    "msgctxt" -> { store(); context = ""; target = contextText }
                    "msgid" -> { if (id != null) store(); id = ""; target = idText }
                    "msgid_plural" -> target = null
                    "" -> Unit
                    else -> if (word.startsWith("msgstr")) target = StringBuilder().also(forms::add)
                }
                target?.append(unescape(line.substring(quote + 1, line.lastIndexOf('"').coerceAtLeast(quote + 1))))
            }
            store()
            return Translations(code, texts)
        }

        private fun unescape(text: String): String {
            if ('\\' !in text) return text
            val out = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                if (text[i] == '\\' && i + 1 < text.length) {
                    out.append(when (val c = text[i + 1]) { 'n' -> '\n'; 't' -> '\t'; else -> c })
                    i += 2
                } else {
                    out.append(text[i++])
                }
            }
            return out.toString()
        }
    }
}
