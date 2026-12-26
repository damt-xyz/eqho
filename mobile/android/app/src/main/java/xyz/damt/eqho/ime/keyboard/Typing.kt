package xyz.damt.eqho.ime.keyboard

import java.util.Locale

// An automatic edit must resolve to a reviewed correction or one unambiguous common word.
class TypingLayout(
    val code: String,
    val name: String,
    rows: String,
    words: String,
    pairs: String,
    /** Letters under a long press, by key: `e=ėę`. Only for layouts without keys for them. */
    ownLetters: String = "",
    /**
     * What Shift types, key by key, in scripts without capitals that have more letters than keys.
     * Empty where Shift makes capitals.
     */
    second: String = "",
    /** False in languages that write no spaces between words. They get no word suggestions. */
    val hasWords: Boolean = true
) {
    // Turkish and Azerbaijani have two letters i, and "i" becomes "İ".
    private val dottedCapitalI = code == "tr" || code == "az"
    private val locale = if (dottedCapitalI) Locale.forLanguageTag(code) else Locale.ROOT
    private val rightToLeft = code == "fa" || code == "ur"
    private val own = ownLetters.split(" ").filter { '=' in it }.associate { it.first() to it.substringAfter("=") }

    fun key(letter: Char) = KeyDef(
        id = "letter_$letter",
        label = letter.toString(),
        output = letter.toString(),
        widthWeight = 1f,
        type = KeyType.TEXT,
        shifted = behindShift[letter] ?: if (letter == 'i' && dottedCapitalI) "İ" else null,
        ownLetters = own[letter].orEmpty()
    )

    val letters = rows.split(" ")
    private val behindShift = letters.joinToString("").toList()
        .zip(second.split(" ").filter(String::isNotEmpty)).toMap()

    /** Shift makes capitals, so it may turn itself on at the start of a sentence. */
    val hasCapitals = behindShift.isEmpty() && !rightToLeft

    /** The rows to draw for [layer]: the letters of this language between its fixed keys. */
    fun rowsFor(layer: KeyboardLayer): List<KeyRow> {
        if (layer.id == KeyboardLayerId.SYMBOLS_1 || layer.id == KeyboardLayerId.SYMBOLS_2) {
            return layer.rows.map { row -> KeyRow(row.keys.map(::symbolKey)) }
        }
        val sides = layer.rows[1].keys
        val ends = layer.rows[2].keys
        val letterRows = letters.mapIndexed { index, row ->
            val keys = row.map(::key)
            KeyRow(
                when {
                    index == letters.lastIndex && !hasCapitals && behindShift.isEmpty() -> keys + ends.last()
                    index == letters.lastIndex -> listOf(ends.first()) + keys + ends.last()
                    index > 0 && row.length < letters.first().length -> listOf(sides.first()) + keys + sides.last()
                    else -> keys
                }
            )
        }
        val bottom = layer.rows.last().keys
        return letterRows + KeyRow(if (layer.id == KeyboardLayerId.LETTERS) bottom.flatMap(::bottomKeys) else bottom)
    }

    private fun bottomKeys(key: KeyDef): List<KeyDef> = when {
        !rightToLeft -> listOf(key)
        key.id == "letter_comma" -> listOf(key.copy(label = "،", output = "،"))
        key.id == "letter_period" && code == "ur" -> listOf(key.copy(label = "۔", output = "۔", ownLetters = "؟!،؛:…"))
        key.id == "letter_period" -> listOf(key.copy(ownLetters = "؟!،؛:…"))
        // Persian joins the parts of a word without a space between them all the time.
        key.id == KeyboardLayouts.KEY_ID_SPACE && code == "fa" -> listOf(
            key.copy(widthWeight = key.widthWeight - 1f),
            KeyDef(KeyboardLayouts.KEY_ID_HALF_SPACE, "نیم‌فاصله", "\u200C", 1f, KeyType.TEXT)
        )
        else -> listOf(key)
    }

    private fun symbolKey(key: KeyDef) = when {
        key.id == KeyboardLayouts.KEY_ID_LAYER_LETTERS -> key.copy(
            label = when (code) {
                "fa", "ur" -> "ابپ"
                "th" -> "กขค"
                "lo" -> "ກຂຄ"
                else -> key.label
            }
        )
        !rightToLeft -> key
        key.output == "?" -> key.copy(label = "؟", output = "؟", ownLetters = "?")
        key.output == ";" -> key.copy(label = "؛", output = "؛", ownLetters = ";")
        // The comma next to the space bar opens the emoji with a long press, so only the other one has the Latin comma.
        key.output == "," && key.id == "symbols_comma" -> key.copy(label = "،", output = "،")
        key.output == "," -> key.copy(label = "،", output = "،", ownLetters = ",")
        else -> key
    }

    /** The small sign on a letter key that a long press types. Between tall Thai letters only the digits are readable. */
    fun hint(sign: String?): String? = when {
        sign == null || (letters.size > 3 && sign.single() !in '0'..'9') -> null
        !rightToLeft -> sign
        sign == "?" -> "؟"
        sign == ";" -> "؛"
        code == "fa" && sign.single() in '0'..'9' -> ('۰' + (sign.single() - '0')).toString()
        else -> sign
    }

    /**
     * Android turns brackets around in text that runs from right to left. The key must type the
     * bracket that then looks like the one on it.
     */
    fun typed(key: KeyDef): KeyDef {
        if (!rightToLeft || key.type != KeyType.TEXT) return key
        val at = BRACKETS.indexOf(key.output.singleOrNull() ?: return key)
        return if (at < 0) key else key.copy(output = BRACKETS[at xor 1].toString())
    }

    private val vocabulary = if (hasWords) (words.split(" ") + everydayWords.getValue(code)).toSet() else emptySet()
    private val repairs = pairs.split(" ").associate { it.substringBefore("=") to it.substringAfter("=") }

    /** True when [text] goes on with the word that is being typed. */
    fun continuesWord(text: String, inWord: Boolean): Boolean {
        val char = text.singleOrNull() ?: return false
        return hasWords && (char.isLetter() || (inWord && (char in "'’\u200C" || isMark(char))))
    }

    fun correction(input: String, known: Set<String> = emptySet(), personal: Set<String> = emptySet()): String? {
        val key = input.lowercase(locale)
        if (key in known || key in personal || key in vocabulary) return null
        if (input.drop(1).any(Char::isUpperCase) && !input.all(Char::isUpperCase)) return null
        repairs[key]?.let { return it.matchCase(input) }
        if (key.length !in 5..24 || known.isEmpty() || !key.all(Char::isLetter)) return null
        val candidates = mutableSetOf<String>()
        for (i in 1 until key.lastIndex) {
            val swapped = key.substring(0, i) + key[i + 1] + key[i] + key.substring(i + 2)
            if (swapped in known) candidates.add(swapped)
        }
        // Only repair internal omissions and repeated keys in longer words. Keep
        // substitutions and uncertain endings for explicit selection in the strip.
        if (key.length >= 6) {
            vocabulary.forEach { candidate ->
                if (candidate.first() != key.first() || candidate.last() != key.last() ||
                    candidate !in known || !candidate.all(Char::isLetter)) return@forEach
                if (candidate.length == key.length + 1 && oneEdit(key, candidate)) {
                    candidates.add(candidate)
                }
                if (candidate.length == key.length - 1 && oneEdit(key, candidate)) {
                    val i = key.commonPrefixWith(candidate).length
                    if (i > 0 && key[i] == key[i - 1]) candidates.add(candidate)
                }
            }
        }
        return candidates.singleOrNull()?.takeIf { it in vocabulary }?.matchCase(input)
    }

    private fun String.matchCase(input: String) = when {
        input.length > 1 && input.all(Char::isUpperCase) -> uppercase(locale)
        input.firstOrNull()?.isUpperCase() == true -> replaceFirstChar { it.uppercase(locale) }
        else -> this
    }

    fun suggestions(input: String, personal: Map<String, String>, known: Set<String> = emptySet()): List<String> {
        if (input.isEmpty() || !hasWords) return emptyList()
        val prefix = input.lowercase(locale)
        val options = sequence {
            personal[prefix]?.let { yield(it) }
            correction(input, known, personal.keys)?.let { yield(it) }
            personal.forEach { (key, value) -> if (key.startsWith(prefix)) yield(value) }
            vocabulary.forEach { if (it.startsWith(prefix)) yield(it.matchCase(input)) }
            // Never complete raw subtitle prefixes. Only offer a close spelling
            // when the user has already typed both ends of a substantial word.
            if (input.length >= 4) vocabulary.forEach {
                if (oneEdit(prefix, it)) yield(it.matchCase(input))
            }
            if (prefix.length >= 6 && prefix !in known) known.forEach {
                if (it.startsWith(prefix.take(3)) && it.last() == prefix.last() && kotlin.math.abs(it.length - prefix.length) <= 1 &&
                    oneEdit(prefix, it)) yield(it.matchCase(input))
            }
        }
        return (sequenceOf(input) + options).distinct().take(3).toList()
    }

    private fun oneEdit(a: String, b: String): Boolean {
        if (a.length > b.length) return oneEdit(b, a)
        if (b.length - a.length > 1) return false
        val i = a.commonPrefixWith(b).length
        if (i == a.length) return true
        if (a.length < b.length) return a.substring(i) == b.substring(i + 1)
        return a.substring(i + 1) == b.substring(i + 1) ||
            (i + 1 < a.length && a[i] == b[i + 1] && a[i + 1] == b[i] &&
                a.substring(i + 2) == b.substring(i + 2))
    }
}

private const val BRACKETS = "(){}[]<>«»"

/** Vowel signs and tone marks that sit above or below a letter. */
internal fun isMark(char: Char) = char.category == CharCategory.NON_SPACING_MARK || char.category == CharCategory.COMBINING_SPACING_MARK

private const val Q = "qwertyuiop asdfghjkl zxcvbnm"
private const val Z = "qwertzuiop asdfghjkl yxcvbnm"
private const val SOUTH = "qwertzuiopš asdfghjklčž yxcvbnm"
// This can only shorten an existing IME-owned word. Never adopt text from an editor.
internal fun trackedRemainder(word: String, before: String, cursor: Int, cluster: Int): String? {
    if (cluster != 1 || word.length < 2 || cursor < word.length || !word.last().isLetter()) return null
    if (before.length > cursor || !before.endsWith(word)) return null
    val boundary = before.length - word.length
    if (cursor != word.length && (boundary == 0 || !before[boundary - 1].isWhitespace())) return null
    return word.dropLast(1)
}

internal class CorrectionUndo {
    private var edit: Pair<String, String>? = null

    fun record(original: String, replacement: String) {
        edit = replacement to original
    }

    fun clear() { edit = null }

    fun consume(replace: (String, String) -> Boolean): Boolean {
        val (replacement, original) = edit ?: return false
        clear()
        return replace(replacement, original)
    }
}

val typingLayouts = listOf(
    TypingLayout("en", "English", Q,
        "the this that there their these those then they them than thanks thank thinking think through time today tomorrow tonight together " +
            "hello help here how have happy home hope hear hey good great going get give getting goodbye morning meeting message much more my " +
            "what when where why who will with would want work well welcome world weekend way which were we write wait " +
            "and any about again after always also already are around another answer anyone anything " +
            "you your yes yesterday please people place phone perfect perhaps possible problem probably really right remember read received receive " +
            "some something someone sure see soon sorry still should send sounds school start same so she " +
            "for from first fine friend family find free feel few just know kind keep let later love like last looking little lunch " +
            "can could come call coming check change because before back better being beautiful busy birthday best both bring " +
            "now next need never nice new night nothing not no only other over our out okay one " +
            "day done doing dinner different does down don't didn't every even everyone evening everything enough " +
            "into important idea interesting I'll I'm it's take talk tell too very much until under understand use usually " +
            "definitely separate address believe available tomorrow unfortunately necessary finally actually",
        "teh=the hte=the thsi=this taht=that adn=and wiht=with woudl=would jsut=just yuo=you " +
            "thansk=thanks thnaks=thanks helo=hello helllo=hello tomorow=tomorrow tommorrow=tomorrow " +
            "recieve=receive becuase=because becasue=because definately=definitely seperate=separate " +
            "wherre=where plese=please pleae=please frist=first abotu=about shoudl=should"),
    TypingLayout("mk","Македонски","љњертѕуиопшѓ асдфгхјклчќ зџцвбнмж",
        "здраво добро добар ден вечер утро како си сте благодарам фала многу може молам денес утре сега убаво време дома работа кога што каде имам само нема ќе тебе сакам поздрав", "здрво=здраво благодрам=благодарам добор=добро"),
    TypingLayout("sl","Slovenščina",SOUTH,
        "zdravo hvala prosim dobro dober dan jutro večer kako kaj danes jutri lahko lepo zelo sem bom tudi zdaj čas skupaj pozdrav doma delo kdaj še se imaš super res", "hvla=hvala zdarvo=zdravo prosmi=prosim"),
    TypingLayout("de","Deutsch","qwertzuiopü asdfghjklöä yxcvbnmß",
        "hallo danke guten morgen heute bitte abend schön nicht einen liebe viele grüße wie geht ich wir haben auch noch schon sehr zusammen vielleicht wieder das die der und ist mit für", "dnake=danke nciht=nicht udn=und"),
    TypingLayout("it","Italiano",Q,"ciao grazie buongiorno buonasera oggi domani bene come stai molto sono per questo quando anche ancora salve presto sempre perché", "garzie=grazie grzie=grazie"),
    TypingLayout("es","Español","qwertyuiop asdfghjklñ zxcvbnm","hola gracias buenos días tardes noches mañana hoy cómo estás muy bien para cuando puedo también mucho siempre hasta luego porque", "gracais=gracias graicas=gracias"),
    TypingLayout("pt","Português","qwertyuiop asdfghjklç zxcvbnm","olá obrigado obrigada bom dia boa tarde noite amanhã hoje muito bem como você está para quando também sempre porque tudo", "obrigdo=obrigado obrgiado=obrigado"),
    TypingLayout("ru","Русский","йцукенгшщзхъ фывапролджэ ячсмитьбю","привет спасибо пожалуйста доброе утро добрый день вечер сегодня завтра хорошо как дела что когда очень сейчас можно тоже уже ещё меня тебя", "првиет=привет спсаибо=спасибо"),
    TypingLayout("nl","Nederlands",Q,"hallo bedankt dank goed goede goedemorgen morgen vandaag hoe gaat met voor graag ook nog een het wat deze straks tot ziens", "bednakt=bedankt halllo=hallo"),
    TypingLayout("pl","Polski",Q,"cześć dzień dobry dzięki dziękuję bardzo proszę jutro dzisiaj dobrze wieczór jak się masz kiedy teraz jeszcze jest nie tak wszystko", "dziekuje=dziękuję dzikei=dzięki"),
    TypingLayout("fr","Français","azertyuiop qsdfghjklm wxcvbn","bonjour bonsoir merci beaucoup salut demain aujourd'hui comment allez vous bien avec pour dans une les que très bientôt bonne journée", "bonjoru=bonjour mreci=merci"),
    TypingLayout("uk","Українська","йцукенгшщзхї фівапролджє ґячсмитьбю","привіт дякую ласка добрий день ранок вечір сьогодні завтра добре дуже справи зараз коли як що ще можна також", "привті=привіт дякюу=дякую"),
    TypingLayout("bg","Български","явертъуиопшщ асдфгхйклч зьцжбнмю","здравей здравейте благодаря много добър ден добро утро вечер днес утре как добре може сега кога това още съм", "здрвей=здравей благодря=благодаря"),
    TypingLayout("sk","Slovenčina",Z,"ahoj dobrý deň ráno večer ďakujem veľmi pekne dnes zajtra prosím dobre ako mám teraz ešte bude všetko", "dakujem=ďakujem prosmi=prosím"),
    TypingLayout("fi","Suomi","qwertyuiopå asdfghjklöä zxcvbnm","hei moi kiitos paljon hyvää päivää huomenta iltaa tänään huomenna kyllä miten mitä kuuluu hyvin myös nyt sitten", "kiits=kiitos kiitso=kiitos"),
    TypingLayout("cs","Čeština",Z,"ahoj dobrý den ráno večer děkuji díky moc dnes zítra prosím dobře jak mám teď ještě bude všechno", "dekuji=děkuji prosmi=prosím"),
    TypingLayout("hr","Hrvatski","qwertzuiopšđ asdfghjklčćž yxcvbnm","bok zdravo hvala puno molim dobar dan dobro jutro večer danas sutra kako što može lijepo sada vrijeme još sam", "hvla=hvala molmi=molim"),
    TypingLayout("ro","Română",Q,"bună salut mulțumesc foarte mult bine dimineața seara astăzi mâine pentru când este acum mai sunt frumos ziua bun", "multumesc=mulțumesc mulțmesc=mulțumesc"),
    TypingLayout("sr","Srpski","qwertzuiopšđ asdfghjklčćž yxcvbnm","zdravo hvala puno molim dobar dan dobro jutro veče danas sutra kako šta može lepo sada vreme još sam gde", "hvla=hvala molmi=molim"),
    TypingLayout("lt","Lietuvių",Q,"labas ačiū prašau laba diena rytas vakaras šiandien rytoj gerai kaip kas labai dabar dar taip ne galiu kada iki", "aciu=ačiū prasau=prašau",
        "a=ą c=č e=ėę i=į s=š u=ųū z=ž"),
    TypingLayout("lv","Latviešu",Q,"sveiki paldies lūdzu labdien labrīt labvakar šodien rīt labi kā kas ļoti tagad vēl jā nē varu kad atā", "ludzu=lūdzu paldeis=paldies",
        "a=ā c=č e=ē g=ģ i=ī k=ķ l=ļ n=ņ s=š u=ū z=ž"),
    TypingLayout("tr","Türkçe","qwertyuıopğü asdfghjklşi zxcvbnmöç","merhaba teşekkürler lütfen günaydın iyi günler akşamlar bugün yarın nasıl nasılsın çok tamam evet hayır şimdi daha var için", "tesekkurler=teşekkürler lutfen=lütfen gunaydin=günaydın"),
    TypingLayout("hu","Magyar","qwertzuiopőú asdfghjkléáű yxcvbnmöüó","szia köszönöm kérlek jó reggelt napot estét éjszakát ma holnap hogy vagy nagyon igen nem most később mikor hol miért rendben", "koszonom=köszönöm kerlek=kérlek köszönm=köszönöm",
        "a=á e=é i=í o=óöő u=üúű"),
    TypingLayout("et","Eesti","qwertyuiopüõ asdfghjklöä zxcvbnm","tere aitäh palun hommikust päevast õhtust täna homme kuidas läheb väga jah ei nüüd hiljem millal kus miks hästi", "aitah=aitäh aitähh=aitäh palnu=palun",
        "s=š z=ž"),
    TypingLayout("sq","Shqip","qwertyuiopç asdfghjklë zxcvbnm","përshëndetje faleminderit ju lutem mirëmëngjes mirëdita mirëmbrëma sot nesër si jeni shumë mirë po jo tani më vonë kur ku pse", "faleminderi=faleminderit mirmengjes=mirëmëngjes neser=nesër"),
    TypingLayout("bs","Bosanski","qwertzuiopšđ asdfghjklčćž yxcvbnm","zdravo hvala puno molim dobar dan dobro jutro veče danas sutra kako šta može lijepo sada vrijeme još sam gdje", "hvla=hvala molmi=molim"),
    TypingLayout("az","Azərbaycan","qüertyuiopöğ asdfghjklıə zxcvbnmçş","salam təşəkkür edirəm zəhmət olmasa sabahınız xeyir axşamınız bu gün sabah necə necəsiniz çox bəli xeyr indi sonra nə vaxt harada niyə yaxşı", "tesekkur=təşəkkür zehmet=zəhmət yaxsi=yaxşı",
        "ü=w"),
    TypingLayout("fa","فارسی","ضصثقفغعهخحج شسیبلاتنمکگ ظطژزرذدپوچ","سلام ممنون مرسی لطفا صبح شب بخیر امروز فردا چطوری خیلی خوب بله نه الان بعدا کی کجا چرا باشه", "سلم=سلام ممنن=ممنون مرسسی=مرسی",
        "ا=آأإء ی=ئي و=ؤ ه=ةۀ ک=ك"),
    TypingLayout("ur","اردو","قوعرتےءیہپ اسدفگحجکل زشچطبنم","سلام شکریہ براہ کرم صبح بخیر شب آج کل کیسے ہیں بہت اچھا جی ہاں نہیں ابھی بعد میں کب کہاں کیوں ٹھیک", "شکرہ=شکریہ سلم=سلام بہتت=بہت",
        second = "\u0652 ؤ \u0670 ڑ ٹ \u064E ئ \u0650 ۃ \u064F آ ص ڈ \u0651 غ ھ ض خ أ ذ ژ ث ظ \u064B ں \u0654"),
    TypingLayout("th","ไทย","ๅ/_ภถ\u0E38\u0E36คตจขช ๆไำพะ\u0E31\u0E35รนยบล ฟหกดเ\u0E49\u0E48าสวง ผปแอ\u0E34\u0E37ทมใฝ","", "",
        second = "+ ๑ ๒ ๓ ๔ \u0E39 ฿ ๕ ๖ ๗ ๘ ๙ " +
            "๐ \" ฎ ฑ ธ \u0E4D \u0E4A ณ ฯ ญ ฐ , " +
            "ฤ ฆ ฏ โ ฌ \u0E47 \u0E4B ษ ศ ซ . " +
            "( ) ฉ ฮ \u0E3A \u0E4C ? ฒ ฬ ฦ", hasWords = false),
    TypingLayout("lo","ລາວ","ຢຟໂຖ\u0EB8\u0EB9ຄຕຈຂຊ\u0ECD \u0EBBໄຳພະ\u0EB4\u0EB5ຮນຍບລ \u0EB1ຫກດເ\u0EC9\u0EC8າສວງ ຜປແອ\u0EB6\u0EB7ທມໃຝ","", "",
        second = "໑ ໒ ໓ ໔ \u0ECC \u0EBC ໕ ໖ ໗ ໘ ໙ \u0ECD\u0EC8 " +
            "\u0EBB\u0EC9 ໐ \u0EC9ຳ _ + \u0EB4\u0EC9 \u0EB5\u0EC9 ຣ ໜ ຽ ຫ\u0EBC ” " +
            "\u0EB1\u0EC9 ; . , : \u0ECA \u0ECB ! ? % = " +
            "₭ ( ຯ @ \u0EB6\u0EC9 \u0EB7\u0EC9 ໆ ໝ $ )", hasWords = false)
).associateBy { it.code }

fun variants(letter: String) = when (letter) {
    "a" -> "áàâäãåąăæ"
    "c" -> "čćç"
    "d" -> "ďđ"
    "e" -> "éèêëěę"
    "i" -> "íìîï"
    "l" -> "ľĺł"
    "n" -> "ñńň"
    "o" -> "óòôöõøœ"
    "r" -> "řŕ"
    "s" -> "šśșß"
    "t" -> "ťț"
    "u" -> "úùûüů"
    "y" -> "ýÿ"
    "z" -> "žźż"
    "е" -> "ёѐ"
    "г" -> "ґ"
    "и" -> "ѝ"
    "." -> "?!…:;"
    "۔" -> ".-"
    "," -> "'’\"-"
    else -> ""
}
