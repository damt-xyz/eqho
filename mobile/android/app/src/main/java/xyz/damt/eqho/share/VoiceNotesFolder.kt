package xyz.damt.eqho.share

import xyz.damt.eqho.i18n.AppLanguage
import xyz.damt.eqho.i18n.datePattern
import xyz.damt.eqho.i18n.tr
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import xyz.damt.eqho.accessibility.MINUTES_APART
import xyz.damt.eqho.accessibility.ReadVoiceNotes
import xyz.damt.eqho.accessibility.minutesApart
import xyz.damt.eqho.data.TranscribedFileEntry
import xyz.damt.eqho.data.TranscribedFileStore
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val WHATSAPP_PACKAGE = "com.whatsapp"

/** One voice note in WhatsApp's folder. [name] is WhatsApp's own, such as `PTT-20261224-WA0003.opus`. */
internal data class VoiceNoteFile(val uri: Uri, val name: String, val receivedMs: Long)

/** WhatsApp sorts voice notes into one folder per week, `202652`. The newest come first. */
internal fun newestWeekFolders(names: List<String>): List<String> =
    names.filter { name -> name.length == 6 && name.all { it.isDigit() } }.sortedDescending()

internal fun isVoiceNoteName(name: String): Boolean =
    name.startsWith("PTT-", ignoreCase = true) && name.endsWith(".opus", ignoreCase = true)

/** WhatsApp's file names say nothing to a person. */
internal fun audioFileTitle(fileName: String): String = if (isVoiceNoteName(fileName)) tr("WhatsApp voice note") else fileName

/** "Today, 14:32", "Yesterday, 09:10" or "Dec 18, 20:14". */
internal fun voiceNoteTime(receivedMs: Long, nowMs: Long, use24Hours: Boolean, zone: ZoneId = ZoneId.systemDefault()): String {
    val received = Instant.ofEpochMilli(receivedMs).atZone(zone)
    val today: LocalDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val day = when (received.toLocalDate()) {
        today -> tr("Today")
        today.minusDays(1) -> tr("Yesterday")
        else -> received.format(DateTimeFormatter.ofPattern(datePattern("MMMd", "MMM d"), AppLanguage.locale))
    }
    return "$day, ${received.format(DateTimeFormatter.ofPattern(if (use24Hours) "HH:mm" else "h:mm a", AppLanguage.locale))}"
}

internal fun minuteOfDayOf(timeMs: Long, zone: ZoneId = ZoneId.systemDefault()): Int =
    Instant.ofEpochMilli(timeMs).atZone(zone).let { it.hour * 60 + it.minute }

/** The chat shows whole seconds, rounded up or down. */
internal fun isSameLength(durationSeconds: Double?, shownSeconds: Int): Boolean =
    durationSeconds != null && abs(durationSeconds - shownSeconds) <= 1.0

/** A file that came at about the right time. */
internal data class VoiceNoteMatch<T>(val file: T, val durationSeconds: Double?, val minuteOfDay: Int)

/**
 * Keeps the files that fit the length and time in the chat best: the right minute before a near one,
 * the exact length before one that is a second off. More than one is left when nothing tells them apart.
 */
internal fun <T> bestMatches(candidates: List<VoiceNoteMatch<T>>, lengthSeconds: Int, minuteOfDay: Int): List<T> {
    val fitting = candidates.filter {
        isSameLength(it.durationSeconds, lengthSeconds) && minutesApart(it.minuteOfDay, minuteOfDay) <= MINUTES_APART
    }
    val exactLength = { match: VoiceNoteMatch<T> ->
        match.durationSeconds != null &&
            (match.durationSeconds.toInt() == lengthSeconds || match.durationSeconds.roundToInt() == lengthSeconds)
    }
    val byLength = fitting.filter(exactLength).ifEmpty { fitting }
    val nearest = byLength.minOfOrNull { minutesApart(it.minuteOfDay, minuteOfDay) }
    return byLength.filter { minutesApart(it.minuteOfDay, minuteOfDay) == nearest }.map { it.file }
}

internal fun transcribedFiles(context: Context) =
    TranscribedFileStore(File(context.filesDir, TranscribedFileStore.FILE_NAME))

/** The saved text of a voice note, if Eqho has written it down before. */
internal fun savedVoiceNote(name: String, archive: List<TranscribedFileEntry>): TranscribedFileEntry? =
    archive.firstOrNull { it.fileName == name }

/**
 * WhatsApp's voice note folder. Android opens it only after the user picked it once in Android's own
 * folder screen, and the permission can be taken back at any time.
 */
internal object VoiceNotesFolder {
    private const val PROVIDER = "com.android.externalstorage.documents"
    private const val WHATSAPP_FOLDER = "primary:Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes"

    /** Where Android's folder screen starts, so the user only has to confirm. */
    val pickerStart: Uri = DocumentsContract.buildDocumentUri(PROVIDER, WHATSAPP_FOLDER)

    fun isRightFolder(tree: Uri): Boolean =
        runCatching { DocumentsContract.getTreeDocumentId(tree) == WHATSAPP_FOLDER }.getOrDefault(false)

    fun connect(context: Context, tree: Uri) =
        context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)

    fun disconnect(context: Context) {
        ReadVoiceNotes.forgetAll(context)
        connectedFolder(context)?.let {
            context.contentResolver.releasePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** Android's own list of permissions is the only record, so it can never disagree with a setting. */
    fun connectedFolder(context: Context): Uri? =
        context.contentResolver.persistedUriPermissions.firstOrNull { it.isReadPermission && isRightFolder(it.uri) }?.uri

    /** The newest voice notes, newest first. Empty when the folder is gone or access was taken back. */
    fun newest(context: Context, limit: Int): List<VoiceNoteFile> =
        runCatching { byWeek(context).flatten().take(limit).toList() }.getOrDefault(emptyList())

    /**
     * The files that can be behind a voice note in the chat, newest first: they came at that time and
     * are that long. Usually one. Empty when none fits, for example because it was downloaded much later
     * than it was sent. Only the newest week with a match counts, so older weeks are not searched for nothing.
     */
    fun find(context: Context, lengthSeconds: Int?, minuteOfDay: Int?): List<VoiceNoteFile> {
        if (lengthSeconds == null || minuteOfDay == null) return emptyList()
        return runCatching {
            byWeek(context).map { week ->
                val candidates = week.filter { minutesApart(minuteOfDayOf(it.receivedMs), minuteOfDay) <= MINUTES_APART }
                    .map { VoiceNoteMatch(it, durationSeconds(context, it.uri), minuteOfDayOf(it.receivedMs)) }
                bestMatches(candidates, lengthSeconds, minuteOfDay)
            }.firstOrNull { it.isNotEmpty() }
        }.getOrNull().orEmpty()
    }

    /** One list per week, newest first. A week's folder is only opened when it is needed. */
    private fun byWeek(context: Context): Sequence<List<VoiceNoteFile>> {
        val tree = connectedFolder(context) ?: return emptySequence()
        val weeks = children(context, tree, DocumentsContract.getTreeDocumentId(tree)).associateBy { it.name }
        return newestWeekFolders(weeks.keys.toList()).asSequence().map { week ->
            children(context, tree, weeks.getValue(week).id)
                .filter { isVoiceNoteName(it.name) }
                .sortedByDescending { it.modifiedMs }
                .map { VoiceNoteFile(DocumentsContract.buildDocumentUriUsingTree(tree, it.id), it.name, it.modifiedMs) }
        }
    }

    fun durationSeconds(context: Context, uri: Uri): Double? = runCatching {
        MediaMetadataRetriever().use { reader ->
            reader.setDataSource(context, uri)
            reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.div(1000.0)
        }
    }.getOrNull()

    private class Child(val id: String, val name: String, val modifiedMs: Long)

    private fun children(context: Context, tree: Uri, parentId: String): List<Child> {
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED)
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        return context.contentResolver.query(uri, columns, null, null, null)?.use { rows ->
            buildList { while (rows.moveToNext()) add(Child(rows.getString(0), rows.getString(1).orEmpty(), rows.getLong(2))) }
        }.orEmpty()
    }
}
