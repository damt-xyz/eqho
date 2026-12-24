package xyz.damt.eqho.accessibility

import android.app.Service
import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.damt.eqho.data.EqhoPreferencesStore
import xyz.damt.eqho.data.TranscribedFileStore
import xyz.damt.eqho.share.NoteReader
import xyz.damt.eqho.share.SharedNote
import xyz.damt.eqho.share.transcribedFiles
import java.io.File

/**
 * Tells the voice notes in a chat apart by what the chat shows. [fromBottom] counts the ones in view
 * with the same length and time, the lowest is 0.
 */
internal data class NoteKey(val lengthSeconds: Int, val minuteOfDay: Int, val fromBottom: Int = 0)

/** Notes from top to bottom, each with its key. Null when the chat does not show a length or time. */
internal fun keysOf(notes: List<VoiceNoteOnScreen>): List<NoteKey?> {
    val seen = mutableMapOf<NoteKey, Int>()
    return notes.asReversed().map { note ->
        if (note.lengthSeconds == null || note.minuteOfDay == null) return@map null
        val same = NoteKey(note.lengthSeconds, note.minuteOfDay)
        val below = seen.getOrDefault(same, 0)
        seen[same] = below + 1
        same.copy(fromBottom = below)
    }.asReversed()
}

/**
 * The file behind a note, from all that fit, newest first. Notes that look the same follow the order in
 * the chat, but only when each of them has its file. Otherwise null: Eqho asks rather than show someone
 * else's words.
 */
internal fun <T> pickByOrder(found: List<T>, fromBottom: Int, sameInView: Int): T? =
    if (found.size == sameInView) found.getOrNull(fromBottom) else null

/** The voice notes in the open chat: a button next to each, and the text right at the one that was tapped. */
internal class VoiceNotesInChat(
    private val service: Service,
    private val preferences: EqhoPreferencesStore,
    keyboardTop: StateFlow<Int>,
    private val openCard: (VoiceNoteOnScreen) -> Unit
) {
    private val scope = MainScope()
    private val oneByOne = Mutex()
    private val reader by lazy { NoteReader(service.application, preferences) }
    private val buttons = VoiceNoteButtons(service, settings = { preferences.settings.value }, onTap = ::tapped)
    private val text = VoiceNoteText(
        context = service,
        settings = { preferences.settings.value },
        keyboardTop = { keyboardTop.value },
        onMoved = ::draw,
        onClose = ::closeOpen,
        onPin = ::pinOpen,
        onUnpin = ::unpin
    )
    private val readBefore = ReadVoiceNotes(service)

    private var inView: List<Pair<NoteKey?, VoiceNoteOnScreen>> = emptyList()

    /** Notes Eqho is working on, with how far it got once that is known. */
    private val working = mutableMapOf<NoteKey, Float?>()

    /** The note the user wants to read. Its text may still be on the way. */
    private var open: NoteKey? = null
    private var openText: SharedNote? = null

    /** The note whose text stays on the screen, in the chat and outside of it. */
    private var pinned: NoteKey? = null
    private var pinnedText: SharedNote? = null

    init {
        scope.launch { keyboardTop.collect { text.keepPinnedInView() } }
    }

    fun show(notes: List<VoiceNoteOnScreen>) {
        val topDown = notes.sortedBy { it.player.top }
        inView = keysOf(topDown).zip(topDown)
        draw()
        scope.launch { if (readBefore.refresh()) draw() }
    }

    /** The chat moved. An open text folds away; one that is still on the way opens when its note is back in view. */
    fun hide() {
        inView = emptyList()
        if (openText != null) fold()
        text.close()
        buttons.clear()
    }

    fun close() {
        if (working.isNotEmpty()) reader.cancel()
        scope.cancel()
        fold()
        hide()
        text.closePinned()
    }

    private fun closeOpen() {
        fold()
        draw()
    }

    private fun pinOpen() {
        pinned = open
        pinnedText = openText
        fold()
        draw()
    }

    /** Back to its note if that is in view, otherwise the text just closes. */
    private fun unpin(backToNote: Boolean) {
        if (backToNote && inView.any { it.first == pinned }) {
            open = pinned
            openText = pinnedText
        }
        pinned = null
        pinnedText = null
        draw()
    }

    private fun fold() {
        open = null
        openText = null
    }

    private fun draw() {
        val note = open?.let { key -> inView.firstOrNull { it.first == key }?.second }
        val shown = openText?.takeIf { it.text.isNotBlank() || it.error != null }
        if (note != null && shown != null) text.show(note, shown) else text.close()
        buttons.show(
            inView.filter { (key, other) -> (key != null && key == open) || !text.covers(other) }.map { (key, other) ->
                other to NoteButtonLook(
                    working = key in working,
                    progress = working[key],
                    read = key != null && key in readBefore,
                    open = key != null && (key == pinned || key == open && text.isOpen)
                )
            }
        )
    }

    private fun tapped(note: VoiceNoteOnScreen) {
        val key = inView.firstOrNull { it.second === note }?.first ?: return openCard(note)
        if (key == pinned) {
            text.closePinned()
            return unpin(backToNote = false)
        }
        val again = key == open
        fold()
        if (!again) {
            open = key
            if (key !in working) read(key, note)
        }
        draw()
    }

    private fun read(key: NoteKey, note: VoiceNoteOnScreen) {
        val sameInView = inView.count { it.first?.copy(fromBottom = 0) == key.copy(fromBottom = 0) }
        working[key] = null
        scope.launch {
            val reader = withContext(Dispatchers.IO) { reader }
            val row = pickByOrder(reader.find(key.lengthSeconds, key.minuteOfDay), key.fromBottom, sameInView)
            if (row?.saved != null) return@launch update(key, row.file.name, row.saved, null)
            val blocked = row == null || oneByOne.withLock {
                reader.read(listOf(row.file.uri)) { _, text, progress -> update(key, row.file.name, text, progress) }
            } != null
            if (row != null) reader.rest()
            if (blocked) {
                // The card lets the user pick the note, or says what is missing.
                working -= key
                if (key == open) {
                    fold()
                    // Without a length the card shows the list instead of guessing.
                    openCard(if (row == null) note.copy(lengthSeconds = null) else note)
                }
                draw()
            }
        }
    }

    private fun update(key: NoteKey, fileName: String, text: SharedNote, progress: Float?) {
        if (text.done) working -= key else working[key] = progress
        if (text.done && text.error == null) readBefore.add(key, fileName)
        if (key == open) openText = text
        draw()
    }
}

/**
 * The voice notes whose text Eqho still has, for the check on their button. Kept by length and time in
 * the chat, together with the file name. When the transcript is deleted, its entry goes too.
 */
internal class ReadVoiceNotes(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val archive = File(context.filesDir, TranscribedFileStore.FILE_NAME)
    private var checkedVersion = -1L

    operator fun contains(key: NoteKey): Boolean = prefs.contains(entry(key))

    fun add(key: NoteKey, fileName: String) = prefs.edit { putString(entry(key), fileName) }

    /** Drops notes without a transcript. Returns whether something changed. */
    suspend fun refresh(): Boolean {
        val version = archive.lastModified()
        if (version == checkedVersion) return false
        checkedVersion = version
        val gone = withContext(Dispatchers.IO) {
            val saved = transcribedFiles(context).readAll().mapTo(HashSet()) { it.fileName }
            prefs.all.filterValues { it !in saved }.keys
        }
        if (gone.isNotEmpty()) prefs.edit { gone.forEach(::remove) }
        return gone.isNotEmpty()
    }

    private fun entry(key: NoteKey) = "${key.lengthSeconds}:${key.minuteOfDay}"

    companion object {
        private const val PREFS = "eqho_voice_notes_read"

        fun forgetAll(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { clear() }
    }
}
