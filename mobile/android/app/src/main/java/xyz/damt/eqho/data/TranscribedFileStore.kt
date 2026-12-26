package xyz.damt.eqho.data

import xyz.damt.eqho.i18n.dateLocale
import xyz.damt.eqho.i18n.datePattern
import xyz.damt.eqho.i18n.tr
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class TranscribedFileEntry(
    val id: String,
    val createdAtMs: Long,
    val formattedTime: String,
    val fileName: String,
    val formatBadge: String,
    val durationSeconds: Double,
    val modelKey: String,
    val languageCode: String,
    val text: String
) {
    /** The date in the app's language now. [formattedTime] is in the language the app had back then. */
    val shownTime: String get() = if (createdAtMs > 0L) formatTimestamp(createdAtMs) else formattedTime
}

/**
 * Lightweight local archive store for transcribed audio files shown in the Transcribe tab.
 * Uses pure-Kotlin escaped JSONL serialization (zero `org.json` stub issues on JVM tests,
 * zero external database dependencies, atomic temp-file writes, full Unicode & multiline support).
 */
class TranscribedFileStore(
    private val storageFile: File
) {
    companion object {
        const val FILE_NAME = "transcribed_files.json"

        // Shared by every store: the app and the share card can write the same file.
        private val lock = Any()
    }

    fun readAll(): List<TranscribedFileEntry> = synchronized(lock) {
        if (!storageFile.isFile) return emptyList()
        val lines = runCatching { storageFile.readLines(Charsets.UTF_8) }.getOrNull().orEmpty()
        if (lines.isEmpty()) return emptyList()

        buildList(lines.size) {
            for (line in lines) {
                if (line.isBlank()) continue
                val fields = parseFlatJsonObject(line) ?: continue
                val text = fields["text"]?.trim().orEmpty()
                if (text.isEmpty()) continue
                val createdAtMs = fields["createdAtMs"]?.toLongOrNull() ?: 0L
                add(
                    TranscribedFileEntry(
                        id = fields["id"].orEmpty().ifBlank { UUID.randomUUID().toString() },
                        createdAtMs = createdAtMs,
                        formattedTime = fields["formattedTime"].orEmpty().ifBlank { formatTimestamp(createdAtMs) },
                        fileName = fields["fileName"].orEmpty().ifBlank { tr("Audio recording") },
                        formatBadge = fields["formatBadge"].orEmpty().ifBlank { "AUDIO" },
                        durationSeconds = (fields["durationSeconds"]?.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0),
                        modelKey = fields["modelKey"].orEmpty(),
                        languageCode = fields["languageCode"].orEmpty().ifBlank { "en" },
                        text = text
                    )
                )
            }
        }.sortedByDescending { it.createdAtMs }
    }

    fun append(
        fileName: String,
        formatBadge: String,
        durationSeconds: Double,
        modelKey: String,
        languageCode: String,
        text: String,
        nowMs: Long = System.currentTimeMillis()
    ): TranscribedFileEntry = synchronized(lock) {
        val entry = TranscribedFileEntry(
            id = UUID.randomUUID().toString(),
            createdAtMs = nowMs,
            formattedTime = formatTimestamp(nowMs),
            fileName = fileName.ifBlank { tr("Audio recording") },
            formatBadge = formatBadge.ifBlank { "AUDIO" },
            durationSeconds = durationSeconds.coerceAtLeast(0.0),
            modelKey = modelKey,
            languageCode = languageCode,
            text = text.trim()
        )
        val updated = listOf(entry) + readAll()
        persistLocked(updated)
        entry
    }

    fun delete(id: String): List<TranscribedFileEntry> = synchronized(lock) {
        val updated = readAll().filterNot { it.id == id }
        persistLocked(updated)
        updated
    }

    fun filter(
        entries: List<TranscribedFileEntry>,
        query: String,
        oldestFirst: Boolean
    ): List<TranscribedFileEntry> {
        val q = query.trim().lowercase(Locale.ROOT)
        val filtered = if (q.isEmpty()) {
            entries
        } else {
            entries.filter {
                it.fileName.lowercase(Locale.ROOT).contains(q) ||
                    it.text.lowercase(Locale.ROOT).contains(q) ||
                    it.formatBadge.lowercase(Locale.ROOT).contains(q) ||
                    it.languageCode.lowercase(Locale.ROOT).contains(q)
            }
        }
        return if (oldestFirst) {
            filtered.sortedBy { it.createdAtMs }
        } else {
            filtered.sortedByDescending { it.createdAtMs }
        }
    }

    private fun persistLocked(entries: List<TranscribedFileEntry>) {
        storageFile.parentFile?.mkdirs()
        val payload = buildString {
            for (entry in entries) {
                append('{')
                appendJsonField("id", entry.id, first = true)
                appendJsonField("createdAtMs", entry.createdAtMs.toString())
                appendJsonField("formattedTime", entry.formattedTime)
                appendJsonField("fileName", entry.fileName)
                appendJsonField("formatBadge", entry.formatBadge)
                appendJsonField("durationSeconds", String.format(Locale.US, "%.2f", entry.durationSeconds))
                appendJsonField("modelKey", entry.modelKey)
                appendJsonField("languageCode", entry.languageCode)
                appendJsonField("text", entry.text)
                append("}\n")
            }
        }
        val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmp.writeText(payload, Charsets.UTF_8)
        if (!tmp.renameTo(storageFile)) {
            storageFile.writeText(payload, Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun StringBuilder.appendJsonField(key: String, value: String, first: Boolean = false) {
        if (!first) append(',')
        append('"')
        append(escapeJsonString(key))
        append("\":\"")
        append(escapeJsonString(value))
        append('"')
    }

    private fun escapeJsonString(raw: String): String = buildString(raw.length + 8) {
        for (ch in raw) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append(String.format(Locale.US, "\\u%04x", ch.code))
                } else {
                    append(ch)
                }
            }
        }
    }

    private fun parseFlatJsonObject(line: String): Map<String, String>? {
        val trimmed = line.trim()
        if (!trimmed.startsWith('{') || !trimmed.endsWith('}')) return null
        val out = LinkedHashMap<String, String>()
        var i = 1
        val end = trimmed.length - 1

        fun skipWs() {
            while (i < end && trimmed[i].isWhitespace()) i++
        }

        fun readQuoted(): String? {
            skipWs()
            if (i >= end || trimmed[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < end) {
                val c = trimmed[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= end) return null
                        when (val esc = trimmed[i++]) {
                            '\\' -> sb.append('\\')
                            '"' -> sb.append('"')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > end) return null
                                val hex = trimmed.substring(i, i + 4)
                                sb.append(hex.toInt(16).toChar())
                                i += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            return null
        }

        while (i < end) {
            skipWs()
            if (i >= end) break
            val key = readQuoted() ?: return null
            skipWs()
            if (i >= end || trimmed[i] != ':') return null
            i++
            val value = readQuoted() ?: return null
            out[key] = value
            skipWs()
            if (i < end && trimmed[i] == ',') i++
        }
        return out
    }
}

private fun formatTimestamp(ms: Long): String {
    val formatter = SimpleDateFormat(datePattern("MMMdHHmm", "MMM d · HH:mm"), dateLocale())
    return formatter.format(Date(if (ms > 0L) ms else System.currentTimeMillis()))
}
