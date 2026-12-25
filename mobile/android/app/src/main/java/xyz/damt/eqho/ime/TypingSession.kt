package xyz.damt.eqho.ime

import xyz.damt.eqho.i18n.tr
import android.content.Context
import android.provider.UserDictionary
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import xyz.damt.eqho.ime.keyboard.*
import android.icu.text.BreakIterator

internal fun allowsTypingHelp(type: Int, options: Int): Boolean =
    type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
        type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0 &&
        !ImePrivacyPolicy.shouldSuppressHistoryPersistence(type, options) &&
        type and InputType.TYPE_MASK_VARIATION in setOf(
            InputType.TYPE_TEXT_VARIATION_NORMAL, InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE,
            InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE, InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT,
            InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
        )

internal fun lastCluster(text: String): Int {
    val iterator = BreakIterator.getCharacterInstance()
    iterator.setText(text)
    iterator.last()
    return text.length - iterator.previous().coerceAtLeast(0)
}

class TypingSession(private val context: Context, private val scope: CoroutineScope,
                    private val connection: () -> InputConnection?) {
    val prefs = context.getSharedPreferences("typing", Context.MODE_PRIVATE)
    var languages by mutableStateOf(prefs.getString("languages", "en")!!.split(",").filter { it in typingLayouts }.ifEmpty { listOf("en") })
        private set
    var language by mutableStateOf(prefs.getString("active", null)?.takeIf { it in languages } ?: languages.first())
        private set
    val layout get() = typingLayouts.getValue(language)
    var candidates by mutableStateOf(emptyList<String>())
        private set
    var sharedStatus by mutableStateOf("")
    var generation by mutableIntStateOf(0)
    var allowed by mutableStateOf(false)
        private set
    private var cursor = -1
    private var word = ""
    private val undo = CorrectionUndo()
    private var personal = emptyMap<String, String>()
    private var query: Job? = null

    private var known = emptySet<String>()
    private var dictionaryCode = ""
    private var load: Job? = null
    private var suggest: Job? = null

    fun start(info: EditorInfo?) {
        generation++
        reset()
        cursor = info?.initialSelStart?.takeIf { it == info.initialSelEnd } ?: -1
        allowed = info != null && allowsTypingHelp(info.inputType, info.imeOptions)
        refresh()
    }

    fun select(enabled: List<String>, code: String) {
        languages = enabled
        language = code
        prefs.edit().putString("languages", enabled.joinToString(",")).putString("active", code).apply()
        refresh()
    }

    fun refresh() {
        reset()
        query?.cancel()
        personal = emptyMap()
        sharedStatus = ""
        if (!allowed) return
        if (dictionaryCode != language) {
            load?.cancel()
            dictionaryCode = language
            known = emptySet()
            val active = language
            load = scope.launch {
                known = withContext(Dispatchers.IO) {
                    runCatching {
                        context.assets.open("typing/$active.txt").bufferedReader().useLines { it.toSet() }
                    }.getOrDefault(emptySet())
                }
                update()
            }
        }
        val local = buildMap {
            prefs.getStringSet("words", emptySet()).orEmpty().forEach {
                val value = it.substringAfter('\t')
                put(it.substringBefore('\t').lowercase(), value)
                put(value.lowercase(), value)
            }
        }
        personal = local
        if (!prefs.getBoolean("shared", false)) return
        val code = language
        query = scope.launch {
            val shared = withContext(Dispatchers.IO) {
                runCatching {
                    val result = mutableMapOf<String, String>()
                    context.contentResolver.query(UserDictionary.Words.CONTENT_URI,
                        arrayOf("word", "shortcut", "locale"), null, null, null)?.use { rows ->
                        while (result.size < 3000 && rows.moveToNext()) {
                            val locale = rows.getString(2).orEmpty().take(2)
                            if (locale.isNotEmpty() && locale != code) continue
                            val value = rows.getString(0)?.takeIf { it.length in 1..80 } ?: continue
                            result[value.lowercase()] = value
                            rows.getString(1)?.takeIf { it.length in 1..40 }?.let { result[it.lowercase()] = value }
                        }
                        result
                    }
                }.getOrNull()
            }
            sharedStatus = when {
                shared == null -> tr("Unavailable on this device")
                shared.isEmpty() -> tr("No shared words found")
                else -> tr("Shared words available")
            }
            personal = shared.orEmpty() + local
            update()
        }
    }

    fun selection(start: Int, end: Int) {
        if (start != end || start != cursor) reset()
        cursor = if (start == end) start else -1
    }

    fun reset() {
        word = ""
        suggest?.cancel()
        candidates = emptyList()
        undo.clear()
    }

    private fun update() {
        suggest?.cancel()
        candidates = emptyList()
        if (word.isEmpty() || !allowed || !prefs.getBoolean("suggest", true)) return
        val typed = word
        val active = layout
        val words = known
        val custom = personal
        suggest = scope.launch {
            candidates = withContext(Dispatchers.Default) { active.suggestions(typed, custom, words) }
        }
    }

    // Only track text entered by these keys, starting at an empty or whitespace boundary.
    fun type(text: String): Boolean {
        val ic = connection() ?: return false
        undo.clear()
        if (!allowed || cursor < 0 || (!prefs.getBoolean("suggest", true) && !prefs.getBoolean("auto", true))) {
            return ic.commitText(text, 1)
        }
        if (word.isNotEmpty() && text in listOf(" ", ".", "!", "?", ",", ";", ":") &&
            prefs.getBoolean("auto", true) && word.lowercase() !in personal) {
            val fix = layout.correction(word, known, personal.keys)
            if (fix != null && replace(ic, word, fix + text)) {
                undo.record(word, fix + text)
                word = ""
                update()
                return true
            }
        }
        val append = text.singleOrNull()?.isLetter() == true || (word.isNotEmpty() && text in listOf("'", "’"))
        val track = append && word.length < 48 && (word.isNotEmpty() || cursor == 0 ||
            ic.getTextBeforeCursor(1, 0)?.lastOrNull()?.isWhitespace() == true)
        if (!ic.commitText(text, 1)) return false
        cursor += text.length
        word = if (track) word + text else ""
        update()
        return true
    }

    fun pick(value: String) {
        if (value !in candidates) return
        if (value != word) connection()?.let { replace(it, word, value) }
        reset()
    }

    private fun replace(ic: InputConnection, old: String, new: String): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val around = ic.getSurroundingText(old.length, 1, 0) ?: return false
            if (around.offset >= 0 && around.offset + around.selectionStart != cursor) return false
            if (around.selectionStart != around.selectionEnd) return false
        }
        val after = ic.getTextAfterCursor(1, 0) ?: return false
        if (cursor < old.length || ic.getTextBeforeCursor(old.length, 0)?.toString() != old ||
            !ic.getSelectedText(0).isNullOrEmpty() ||
            after.firstOrNull()?.isLetterOrDigit() == true) return false
        ic.beginBatchEdit()
        try {
            if (!ic.setComposingRegion(cursor - old.length, cursor)) return false
            if (!ic.commitText(new, 1)) {
                ic.finishComposingText()
                return false
            }
            cursor += new.length - old.length
            return true
        } finally {
            ic.endBatchEdit()
        }
    }

    fun delete(): Boolean {
        val ic = connection() ?: return false
        if (allowed && cursor > 0 && undo.consume { from, to -> replace(ic, from, to) }) return true
        val previousWord = word
        reset()
        if (!allowed || cursor <= 0) return false
        if (!ic.getSelectedText(0).isNullOrEmpty()) return false
        val before = ic.getTextBeforeCursor(128, 0)?.toString() ?: return false
        val count = lastCluster(before)
        val remaining = trackedRemainder(previousWord, before, cursor, count)
        if (remaining == null && count < 2) return false
        if (count == 128 || !ic.deleteSurroundingText(count, 0)) return false
        cursor -= count
        if (remaining != null) {
            word = remaining
            update()
        }
        return true
    }
}
