package xyz.damt.eqho.ime

import android.content.Context
import android.graphics.Paint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.Intent
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.ime.keyboard.*
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.PhIcon
import xyz.damt.eqho.ui.PhosphorGlyph

internal fun textKey(value: String) = KeyDef("letter_$value", value, value, 1f, KeyType.TEXT)

@Suppress("DEPRECATION")
private fun detected(context: Context): Set<String> = buildSet {
    val locales = context.resources.configuration.locales
    for (i in 0 until locales.size()) add(locales[i].language)
    runCatching {
        val manager = context.getSystemService(InputMethodManager::class.java)
        manager.enabledInputMethodList.forEach { ime ->
            manager.getEnabledInputMethodSubtypeList(ime, true).forEach {
                if (it.mode == "keyboard") add(it.languageTag.ifEmpty { it.locale }.take(2))
            }
        }
    }
    remove("")
}

@Composable
internal fun KeyboardPanel(
    panel: String, typing: TypingSession, show: (String) -> Unit, picker: () -> Unit,
    settings: () -> Unit, press: (KeyDef) -> Unit
) {
    val context = LocalContext.current
    val colors = LocalEqhoColors.current
    Column(Modifier.fillMaxWidth().height(216.dp).padding(horizontal = 8.dp)) {
        if (panel == "emoji") {
            EmojiPanel(typing, { show("") }, press)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { show("") }) { Text("ABC") }
            Text(when (panel) {
                "languages" -> "Typing languages"
                "correction" -> "Text correction"
                else -> "Keyboard tools"
            }, color = colors.text)
        }
        key(panel) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when (panel) {
                    "languages" -> {
                        val device = remember { detected(context) }
                        val supported = device.filter { it in typingLayouts }
                        val names = device.joinToString { code ->
                            typingLayouts[code]?.name ?: java.util.Locale.forLanguageTag(code).displayLanguage
                        }
                        Text("Android languages · " + names.ifEmpty { "None exposed" }, color = colors.textMuted)
                        if (supported.isNotEmpty()) TextButton(onClick = {
                            typing.select(supported, supported.first())
                        }) { Text("Use supported Android layouts") }
                        val selected = typing.languages
                        val codes = selected + (typingLayouts.keys - selected.toSet()).sortedByDescending { it in device }
                        codes.forEach { code ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = code in selected, enabled = code !in selected || selected.size > 1,
                                    onCheckedChange = {
                                        val next = if (it) selected + code else selected - code
                                        typing.select(next, typing.language.takeIf { it in next } ?: next.first())
                                    })
                                Text(typingLayouts.getValue(code).name,
                                    Modifier.weight(1f).clickable { typing.select((selected + code).distinct(), code) }
                                        .padding(vertical = 12.dp),
                                    color = if (typing.language == code) colors.accentLine else colors.text)
                                if (selected.indexOf(code) > 0) TextButton(onClick = {
                                    typing.select(listOf(code) + (selected - code), typing.language)
                                }) { Text("Move first") }
                            }
                        }
                    }
                    "correction" -> {
                        listOf("suggest" to "Suggestions", "auto" to "Autocorrect",
                            "shared" to "Android shared words", "recent" to "Remember recent emoji").forEach { (id, label) ->
                            var enabled by remember(id) { mutableStateOf(typing.prefs.getBoolean(id, id in listOf("suggest","auto"))) }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(label, Modifier.weight(1f), color = colors.text)
                                Switch(enabled, {
                                    enabled = it
                                    val edit = typing.prefs.edit().putBoolean(id, it)
                                    if (id == "recent" && !it) edit.remove("recents")
                                    edit.apply()
                                    typing.refresh()
                                })
                            }
                            if (id == "shared" && enabled) Text(typing.sharedStatus, color = colors.textMuted)
                        }
                        TextButton(onClick = {
                            context.startActivity(Intent(context, DictionaryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }) { Text("Personal words and import") }
                    }
                    else -> {
                        Tool(PhosphorGlyph.KEYBOARD, "Switch keyboard", picker)
                        Tool(PhosphorGlyph.GLOBE, "Languages") { show("languages") }
                        Tool(PhosphorGlyph.SLIDERS_HORIZONTAL, "Text correction") { show("correction") }
                        Tool(PhosphorGlyph.GEAR_SIX, "Settings", settings)
                    }
                }
            }
        }
    }
}

@Composable
private fun Tool(icon: String, label: String, action: () -> Unit) {
    val colors = LocalEqhoColors.current
    Row(Modifier.fillMaxWidth().clickable(onClick = action).heightIn(min = 40.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        PhIcon(icon, tint = colors.text)
        Text(label, Modifier.padding(start = 16.dp), color = colors.text)
    }
}

private data class Emoji(val category: String, val symbol: String, val tone: Boolean, val name: String)

private suspend fun readEmoji(context: Context) = withContext(Dispatchers.IO) {
    val paint = Paint()
    context.assets.open("emoji.tsv").bufferedReader().useLines { rows ->
        rows.mapNotNull { row ->
            val (category, symbol, tone, name) = row.split('\t')
            if (paint.hasGlyph(symbol)) Emoji(category, symbol, tone == "1", name.lowercase()) else null
        }.toList()
    }
}

private val aliases = mapOf(
    "love" to "heart", "happy" to "smil", "sad" to "cry", "like" to "thumbs up",
    "thanks" to "folded hands", "laugh" to "joy", "party" to "part", "poop" to "poo"
)

@Composable
private fun ColumnScope.EmojiPanel(typing: TypingSession, close: () -> Unit, press: (KeyDef) -> Unit) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val emoji by produceState(emptyList<Emoji>(), context) { value = readEmoji(context) }
    val groups = remember(emoji) { emoji.map { it.category }.distinct() }
    val save = typing.allowed && typing.prefs.getBoolean("recent", false)
    var recent by remember { mutableStateOf(if (save) typing.prefs.getString("recents", "")!!.split(" ").filter(String::isNotEmpty) else emptyList()) }
    var category by remember { mutableStateOf(if (recent.isEmpty()) "Faces" else "Recent") }
    var tone by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var search by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = close) { Text("ABC") }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { search = !search; query = "" }) { Text(if (search) "Done" else "Search") }
            if (search) Text(query, color = colors.text)
            else (listOf("Recent").filter { recent.isNotEmpty() } + groups).forEach { name ->
                Text(name, Modifier.clickable { category = name }.padding(10.dp),
                    color = if (name == category) colors.accentLine else colors.text)
            }
        }
        IconButton(onClick = {
            if (search) query = query.dropLast(1)
            else press(KeyDef("delete", "", "", 1f, KeyType.BACKSPACE))
        }) { PhIcon(PhosphorGlyph.BACKSPACE, tint = colors.text) }
    }
    val entries = remember(emoji, category, query, recent, search) {
        when {
            search -> emoji.filter { query in it.name || aliases[query]?.let { term -> term in it.name } == true }
            category == "Recent" -> recent.map { Emoji(category, it, false, "Recent emoji") }
            else -> emoji.filter { it.category == category }
        }
    }
    if (category == "People" && !search) Row {
        listOf("", "🏻","🏼","🏽","🏾","🏿").forEach { suffix ->
            Text("👍$suffix", Modifier.clickable { tone = suffix }.padding(6.dp), fontSize = 19.sp)
        }
    }
    key(category, query, search) {
        LazyVerticalGrid(GridCells.Adaptive(42.dp), Modifier.weight(1f)) {
            items(entries) { entry ->
                val value = if (entry.tone && tone.isNotEmpty()) entry.symbol.trimEnd('\uFE0F') + tone else entry.symbol
                Box(Modifier.height(42.dp).clickable {
                    press(textKey(value))
                    if (save) {
                        recent = (listOf(value) + recent).distinct().take(32)
                        typing.prefs.edit().putString("recents", recent.joinToString(" ")).apply()
                    }
                }, Alignment.Center) { Text(value, fontSize = 23.sp) }
            }
        }
    }
    if (search) {
        listOf("qwertyuiop","asdfghjkl","zxcvbnm ").forEach { letters ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                letters.forEach { ch ->
                    Box(Modifier.weight(1f).height(34.dp).padding(1.dp)
                        .background(colors.surfaceTertiary, RoundedCornerShape(6.dp))
                        .clickable { if (query.length < 16) query += ch }, Alignment.Center) {
                        Text(if (ch == ' ') "␣" else ch.toString(), color = colors.text)
                    }
                }
            }
        }
    }
}
