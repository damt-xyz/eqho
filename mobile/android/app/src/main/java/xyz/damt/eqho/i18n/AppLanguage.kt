package xyz.damt.eqho.i18n

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The language of the app's own texts. It has nothing to do with the language you dictate in.
 *
 * The English text in the code is the key: `tr("Copy")`. The translations are gettext files in
 * `assets/i18n`. A text without a translation shows in English.
 *
 * The open table is Compose state, so every text on the screen changes at once with the language.
 */
object AppLanguage {
    /** Every language Eqho can show, by its code, with its own name. Same list as for dictation. */
    val NAMES: Map<String, String> = linkedMapOf(
        "en" to "English", "es" to "Español", "de" to "Deutsch", "it" to "Italiano", "pt" to "Português",
        "fr" to "Français", "nl" to "Nederlands", "pl" to "Polski", "ru" to "Русский", "uk" to "Українська",
        "bg" to "Български", "sk" to "Slovenčina", "cs" to "Čeština", "hr" to "Hrvatski", "ro" to "Română",
        "fi" to "Suomi", "zh" to "简体中文", "ja" to "日本語", "ko" to "한국어", "vi" to "Tiếng Việt",
        "id" to "Bahasa Indonesia", "mk" to "Македонски", "sr" to "Srpski", "sl" to "Slovenščina", "lt" to "Lietuvių",
        "lv" to "Latviešu", "tr" to "Türkçe", "hu" to "Magyar", "et" to "Eesti", "sq" to "Shqip", "bs" to "Bosanski",
        "az" to "Azərbaycan", "th" to "ไทย", "lo" to "ລາວ", "fa" to "فارسی", "ur" to "اردو"
    )

    private val RIGHT_TO_LEFT = setOf("fa", "ur")

    private var table by mutableStateOf(Translations.ENGLISH)

    /** Code of the language on the screen now. */
    val code: String get() = table.code

    /** True for texts that are read from right to left. The whole screen turns around with them. */
    val rightToLeft: Boolean get() = table.code in RIGHT_TO_LEFT

    /** Between two parts of a list, with the space that belongs to it. */
    val comma: String get() = when (table.code) {
        "fa", "ur" -> "، "
        "zh" -> "，"
        "ja" -> "、"
        else -> ", "
    }

    /** For dates, numbers and language names. English keeps the formats the app always had. */
    val locale: Locale get() = when (table.code) {
        "en" -> Locale.US
        // Eqho's Serbian is in Latin letters, Android's "sr" alone means Cyrillic.
        "sr" -> Locale.forLanguageTag("sr-Latn")
        // The texts have the digits 0 to 9, so counted numbers have them too.
        "fa" -> Locale.forLanguageTag("fa-u-nu-latn")
        else -> Locale.forLanguageTag(table.code)
    }

    /** Shows the language [choice], or with an empty [choice] the first language of the phone that Eqho has. */
    fun show(context: Context, choice: String) {
        this.choice = choice
        followPhone(context.applicationContext)
        val code = resolve(choice, phoneLanguages(context))
        if (code == table.code) return
        table = load(context, code)
    }

    private var choice = ""
    private val following = AtomicBoolean(false)

    /** The floating button and the keyboard live on in the background, so a new phone language must reach them there. */
    private fun followPhone(app: Context) {
        if (!following.compareAndSet(false, true)) return
        app.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) = show(app, choice)

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        })
    }

    internal fun resolve(choice: String, phone: List<String>): String =
        choice.takeIf { it in NAMES } ?: phone.map(::normalize).firstOrNull { it in NAMES } ?: "en"

    /** Android still reports Indonesian by its old code. */
    private fun normalize(language: String): String = if (language == "in") "id" else language

    private fun phoneLanguages(context: Context): List<String> {
        val locales = context.applicationContext.resources.configuration.locales
        return List(locales.size()) { locales[it].language }
    }

    private fun load(context: Context, code: String): Translations {
        if (code == "en") return Translations.ENGLISH
        return runCatching {
            context.applicationContext.assets.open("i18n/$code.po").bufferedReader().use { Translations.parse(code, it.readText()) }
        }.getOrDefault(Translations.ENGLISH)
    }

    internal fun find(text: String, context: String?): String = table.find(text, context)

    internal fun findPlural(count: Long, one: String, other: String): String = table.findPlural(count, one, other)

    /** Only for tests. */
    internal fun useForTest(translations: Translations) {
        table = translations
    }
}

/** [text] in the app's language. `{0}`, `{1}` stand for [args]. */
fun tr(text: String, vararg args: Any?): String = fill(AppLanguage.find(text, null), args)

/** Like [tr], for a word that means different things in different places, such as "Light". */
fun trIn(context: String, text: String, vararg args: Any?): String = fill(AppLanguage.find(text, context), args)

/** The right form for [count]: many languages have more than two. `{0}` is the count. */
fun trCount(count: Number, one: String, other: String, vararg args: Any?): String =
    fill(AppLanguage.findPlural(count.toLong(), one, other), arrayOf(count, *args))

private fun fill(text: String, args: Array<out Any?>): String {
    if (args.isEmpty() || '{' !in text) return text
    val out = StringBuilder(text.length + 16)
    var i = 0
    while (i < text.length) {
        val arg = if (text[i] == '{' && i + 2 < text.length && text[i + 2] == '}') text[i + 1] - '0' else -1
        if (arg in args.indices) {
            out.append(args[arg])
            i += 3
        } else {
            out.append(text[i++])
        }
    }
    return out.toString()
}

/** Marks a text as translatable where it is only stored. [tr] translates it when it is shown. */
fun trKey(text: String): String = text

/** Name of the language [code] in the app's language. [english] is what English shows. */
fun languageName(code: String, english: String): String {
    if (AppLanguage.code == "en" || code.isBlank()) return english
    val name = Locale.forLanguageTag(code).getDisplayLanguage(AppLanguage.locale)
    if (name.isBlank() || name.equals(code, ignoreCase = true)) return english
    return name.replaceFirstChar { it.titlecase(AppLanguage.locale) }
}

/**
 * Pattern for a date in the app's language: [english] as it is for English, else the usual order
 * of that language for the same parts ([skeleton], such as `MMMd`).
 */
fun datePattern(skeleton: String, english: String): String =
    if (AppLanguage.code == "en") english
    else android.text.format.DateFormat.getBestDateTimePattern(AppLanguage.locale, skeleton) ?: english

/** English keeps the phone's own locale for dates, as before. Any other language uses its own. */
fun dateLocale(): Locale = if (AppLanguage.code == "en") Locale.getDefault() else AppLanguage.locale
