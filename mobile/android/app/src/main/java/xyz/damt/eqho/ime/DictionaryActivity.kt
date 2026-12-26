package xyz.damt.eqho.ime

import xyz.damt.eqho.i18n.trCount
import xyz.damt.eqho.i18n.tr
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import xyz.damt.eqho.theme.EqhoTheme
import java.io.InputStream
import java.util.zip.ZipInputStream

private const val LIMIT = 512 * 1024
private fun InputStream.bounded(): ByteArray {
    val result = ByteArray(LIMIT + 1)
    var length = 0
    while (length < result.size) {
        val n = read(result, length, result.size - length)
        if (n <= 0) break
        length += n
    }
    require(length <= LIMIT)
    return result.copyOf(length)
}

private fun validEntry(word: String, shortcut: String) =
    word.length in 1..80 && shortcut.length <= 40 && word.isNotBlank() &&
        (word + shortcut).none { it.isISOControl() || it.category == CharCategory.FORMAT ||
            it == '\uFFFD' || it.isSurrogate() }

internal fun importWords(input: InputStream): Set<String> {
    val data = input.bounded()
    val content = if (data.size >= 2 && data[0] == 80.toByte() && data[1] == 75.toByte()) {
        ZipInputStream(data.inputStream()).use { zip ->
            val entry = requireNotNull(zip.nextEntry)
            require(entry.name.endsWith(".txt", true))
            zip.bounded()
        }
    } else data
    return content.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF").lineSequence()
        .filterNot { it.startsWith("#") || it.isBlank() }.map { line ->
            val parts = line.split('\t', limit = 4)
            val word = parts.getOrElse(1) { parts.first() }.trim()
            val shortcut = if (parts.size == 1) "" else parts.first().trim()
            require(validEntry(word, shortcut))
            "${shortcut.ifBlank { word }}\t$word"
        }.take(3001).toSet().also { require(it.size in 1..3000) }
}

class DictionaryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val prefs = getSharedPreferences("typing", MODE_PRIVATE)
        setContent {
            EqhoTheme {
                var entries by remember { mutableStateOf(prefs.getStringSet("words", emptySet()).orEmpty()) }
                var preview by remember { mutableStateOf(emptySet<String>()) }
                var word by remember { mutableStateOf("") }
                var shortcut by remember { mutableStateOf("") }
                var error by remember { mutableStateOf(false) }
                var loading by remember { mutableStateOf(false) }
                var clear by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null && uri.scheme == "content") scope.launch {
                        loading = true
                        preview = withContext(Dispatchers.IO) {
                            runCatching { contentResolver.openInputStream(uri)?.use(::importWords) }.getOrNull().orEmpty()
                        }
                        loading = false
                        error = preview.isEmpty()
                    }
                }
                fun save(next: Set<String>) {
                    entries = next
                    prefs.edit().putStringSet("words", next).apply()
                }
                Surface(Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.safeDrawingPadding().imePadding().padding(16.dp)) {
                        item {
                            Text(if (preview.isEmpty()) tr("Personal words") else trCount(preview.size, "Preview · {0} entry", "Preview · {0} entries"),
                                style = MaterialTheme.typography.titleLarge)
                            if (preview.isEmpty()) {
                                OutlinedTextField(word, { word = it }, singleLine = true, label = { Text(tr("Word or phrase")) })
                                OutlinedTextField(shortcut, { shortcut = it }, singleLine = true, label = { Text(tr("Shortcut (optional)")) })
                                Row {
                                    TextButton(enabled = entries.size < 3000 && validEntry(word.trim(), shortcut.trim()),
                                        onClick = {
                                            val value = word.trim()
                                            save(entries + "${shortcut.trim().ifEmpty { value }}\t$value")
                                            word = ""
                                            shortcut = ""
                                        }) { Text(tr("Add")) }
                                    TextButton(enabled = !loading, onClick = {
                                        launcher.launch(arrayOf("text/*", "application/zip", "application/octet-stream"))
                                    }) { Text(tr("Import")) }
                                    TextButton(onClick = { clear = true }) { Text(tr("Clear all")) }
                                }
                                Text(tr("Personal words apply to all typing languages."))
                                Text(tr("Choose a text file or Gboard ZIP up to 512 KiB."))
                                val notice = remember { assets.open("typing/NOTICE.txt").bufferedReader().use { it.readText() } }
                                var details by remember { mutableStateOf(false) }
                                TextButton(onClick = { details = !details }) { Text(tr("Dictionary credits")) }
                                if (details) {
                                    Text(notice)
                                    Text("Emoji names and sequences from Unicode 15.1.")
                                    Text(remember { assets.open("Unicode-LICENSE.txt").bufferedReader().use { it.readText() } })
                                }
                                if (clear) Row {
                                    TextButton(onClick = { save(emptySet()); clear = false }) { Text(tr("Confirm clear")) }
                                    TextButton(onClick = { clear = false }) { Text(tr("Cancel")) }
                                }
                                if (error) Text(tr("Couldn’t read this dictionary."))
                            } else {
                                val merged = entries + preview
                                Row {
                                    TextButton(onClick = { save(merged); preview = emptySet() },
                                        enabled = merged.size <= 3000) { Text(tr("Confirm import")) }
                                    TextButton(onClick = { preview = emptySet() }) { Text(tr("Cancel")) }
                                }
                                if (merged.size > 3000) Text(tr("Limit of 3,000 entries exceeded."))
                            }
                        }
                        items(preview.ifEmpty { entries }.toList()) { item ->
                            Row {
                                Text(item.replace("\t", " → "), Modifier.weight(1f).padding(vertical = 12.dp))
                                if (preview.isEmpty()) TextButton(onClick = { save(entries - item) }) { Text(tr("Remove")) }
                            }
                        }
                    }
                }
            }
        }
    }
}
