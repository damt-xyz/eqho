package xyz.damt.eqho.ime

import androidx.compose.ui.graphics.Color
import xyz.damt.eqho.i18n.trKey
import xyz.damt.eqho.i18n.tr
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
    Column(Modifier.fillMaxWidth().height(244.dp).padding(horizontal = 8.dp)) {
        if (panel == "emoji") {
            EmojiPanel(typing, { show("") }, press)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { show("") }) { Text("ABC") }
            Text(when (panel) {
                "languages" -> tr("Typing languages")
                "correction" -> tr("Text correction")
                else -> tr("Keyboard tools")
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
                        Text(tr("Android languages") + " · " + names.ifEmpty { tr("None exposed") }, color = colors.textMuted)
                        if (supported.isNotEmpty()) TextButton(onClick = {
                            typing.select(supported, supported.first())
                        }) { Text(tr("Use supported Android layouts")) }
                        val selected = typing.languages
                        val codes = selected + (typingLayouts.keys - selected.toSet()).sortedByDescending { it in device }
                        codes.forEach { code ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(modifier = Modifier.semantics { contentDescription = typingLayouts.getValue(code).name },
                                    checked = code in selected, enabled = code !in selected || selected.size > 1,
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = colors.accentFill,
                                        checkmarkColor = Color.White,
                                        uncheckedColor = colors.textMuted,
                                        // The last one cannot be turned off.
                                        disabledCheckedColor = colors.textMuted
                                    ),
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
                                }) { Text(tr("Move first")) }
                            }
                        }
                    }
                    "correction" -> {
                        listOf("suggest" to tr("Suggestions"), "auto" to tr("Autocorrect"),
                            "shared" to tr("Android shared words"), "recent" to tr("Remember recent emoji")).forEach { (id, label) ->
                            var enabled by remember(id) { mutableStateOf(typing.prefs.getBoolean(id, id in listOf("suggest","auto"))) }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(label, Modifier.weight(1f), color = colors.text)
                                Switch(checked = enabled, modifier = Modifier.semantics { contentDescription = label }, onCheckedChange = {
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
                        }) { Text(tr("Personal words and import")) }
                    }
                    else -> {
                        Tool(PhosphorGlyph.KEYBOARD, tr("Switch keyboard"), picker)
                        Tool(PhosphorGlyph.GLOBE, tr("Languages")) { show("languages") }
                        Tool(PhosphorGlyph.SLIDERS_HORIZONTAL, tr("Text correction")) { show("correction") }
                        Tool(PhosphorGlyph.GEAR_SIX, tr("Settings"), settings)
                    }
                }
            }
        }
    }
}

@Composable
private fun Tool(icon: String, label: String, action: () -> Unit) {
    val colors = LocalEqhoColors.current
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = action).heightIn(min = 40.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        PhIcon(icon, tint = colors.text)
        Text(label, Modifier.padding(start = 16.dp), color = colors.text)
    }
}

private val RECENT = trKey("Recent")

/** The groups in `emoji.tsv`, named here so that they get translated. */
@Suppress("unused")
private val EMOJI_GROUPS = listOf(
    trKey("Faces"), trKey("People"), trKey("Nature"), trKey("Food"), trKey("Places"),
    trKey("Activities"), trKey("Objects"), trKey("Symbols"), trKey("Flags")
)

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
    val density = LocalDensity.current
    val emoji by produceState(emptyList<Emoji>(), context) { value = readEmoji(context) }
    val groups = remember(emoji) { emoji.map { it.category }.distinct() }
    val save = typing.allowed && typing.prefs.getBoolean("recent", false)
    var recent by remember { mutableStateOf(if (save) typing.prefs.getString("recents", "")!!.split(" ").filter(String::isNotEmpty) else emptyList()) }
    var category by remember { mutableStateOf(if (recent.isEmpty()) "Faces" else RECENT) }
    var tone by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var search by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = close) { Text("ABC", fontSize = with(density) { 15.dp.toSp() }) }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { search = !search; query = "" }) { Text(if (search) tr("Done") else tr("Search"), fontSize = with(density) { 15.dp.toSp() }) }
            if (search) Text(query, color = colors.text, fontSize = with(density) { 16.dp.toSp() })
            else (listOf(RECENT).filter { recent.isNotEmpty() } + groups).forEach { name ->
                Text(tr(name), Modifier.clickable(role = Role.Tab) { category = name }
                    .semantics { selected = name == category }.padding(10.dp),
                    fontSize = with(density) { 15.dp.toSp() },
                    color = if (name == category) colors.accentLine else colors.text)
            }
        }
        IconButton(modifier = Modifier.semantics {
            contentDescription = if (search) tr("Delete search letter") else tr("Backspace")
        }, onClick = {
            if (search) query = query.dropLast(1)
            else press(KeyDef("delete", "", "", 1f, KeyType.BACKSPACE))
        }) { PhIcon(PhosphorGlyph.BACKSPACE, tint = colors.text) }
    }
    val entries = remember(emoji, category, query, recent, search) {
        when {
            search -> emoji.filter { query in it.name || aliases[query]?.let { term -> term in it.name } == true }
            category == RECENT -> recent.map { Emoji(category, it, false, tr("Recent emoji")) }
            else -> emoji.filter { it.category == category }
        }
    }
    if (category == "People" && !search) Row {
        val tones = listOf(tr("Default"), tr("Light"), tr("Medium light"), tr("Medium"), tr("Medium dark"), tr("Dark"))
        listOf("", "🏻","🏼","🏽","🏾","🏿").forEachIndexed { index, suffix ->
            Box(Modifier.weight(1f).height(42.dp)
                .clickable(role = Role.RadioButton) { tone = suffix }
                .semantics {
                    contentDescription = tr("Skin tone: {0}", tones[index])
                    selected = tone == suffix
                }
                .background(if (tone == suffix) colors.surfaceTertiary else colors.canvas, RoundedCornerShape(8.dp)),
                Alignment.Center) {
                Text("👍$suffix", fontSize = with(density) { 21.dp.toSp() })
            }
        }
    }
    key(category, query, search) {
        LazyVerticalGrid(GridCells.Adaptive(42.dp), Modifier.weight(1f)) {
            items(entries) { entry ->
                val value = if (entry.tone && tone.isNotEmpty()) entry.symbol.trimEnd('\uFE0F') + tone else entry.symbol
                Box(Modifier.height(42.dp).semantics { contentDescription = entry.name }.clickable(role = Role.Button) {
                    press(textKey(value))
                    if (save) {
                        recent = (listOf(value) + recent).distinct().take(32)
                        typing.prefs.edit().putString("recents", recent.joinToString(" ")).apply()
                    }
                }, Alignment.Center) { Text(value, fontSize = with(density) { 23.dp.toSp() }) }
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
                        Text(if (ch == ' ') "␣" else ch.toString(), color = colors.text,
                            fontSize = with(density) { 16.dp.toSp() })
                    }
                }
            }
        }
    }
}
