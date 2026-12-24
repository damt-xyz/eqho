package xyz.damt.eqho.share

import android.app.Application
import android.net.Uri
import android.text.format.DateFormat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.damt.eqho.data.EqhoPreferencesStore

/** One line in the list of voice notes. [saved] is set when Eqho has written it down before. */
internal data class VoiceNoteRow(
    val file: VoiceNoteFile,
    val time: String,
    val durationSeconds: Double? = null,
    val saved: SharedNote? = null
)

/** Why the card cannot go on without the app. */
internal enum class CardBlock { NO_MODEL, QUOTA }

internal data class TranscribeCardState(
    val notes: List<SharedNote> = emptyList(),
    val progress: Float? = null,
    val blocked: CardBlock? = null
) {
    val working: Boolean get() = blocked == null && notes.any { !it.done }

    /** What Copy and Share hand over: every finished text, in the order it was shared. */
    val finishedText: String
        get() = notes.filter { it.done && it.text.isNotBlank() }.joinToString("\n\n") { it.text }
}

/** Transcribes the shared recordings one after another. Survives turning the phone. */
internal class TranscribeCardModel(app: Application) : AndroidViewModel(app) {
    private val preferences = EqhoPreferencesStore(app)
    val settings = preferences.settings

    private val _state = MutableStateFlow(TranscribeCardState())
    val state: StateFlow<TranscribeCardState> = _state.asStateFlow()

    private val reader = NoteReader(app, preferences)
    private var job: Job? = null

    private val _voiceNotes = MutableStateFlow<List<VoiceNoteRow>?>(null)

    /** WhatsApp's newest voice notes, or null while they are being looked up. */
    val voiceNotes: StateFlow<List<VoiceNoteRow>?> = _voiceNotes.asStateFlow()

    fun start(uris: List<Uri>) {
        if (job != null) return
        _state.value = TranscribeCardState(notes = uris.map { SharedNote() })
        job = viewModelScope.launch {
            val blocked = reader.read(uris) { index, note, progress ->
                _state.update { card ->
                    card.copy(notes = card.notes.mapIndexed { i, old -> if (i == index) note else old }, progress = progress)
                }
            }
            if (blocked != null) _state.update { it.copy(blocked = blocked, progress = null) }
        }
    }

    fun loadVoiceNotes() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val archive = transcribedFiles(app).readAll()
            val now = System.currentTimeMillis()
            val rows = VoiceNotesFolder.newest(app, limit = 12).map { file ->
                VoiceNoteRow(
                    file = file,
                    time = voiceNoteTime(file.receivedMs, now, DateFormat.is24HourFormat(app)),
                    saved = savedVoiceNote(file.name, archive)?.let(reader::finishedNote)
                )
            }
            _voiceNotes.value = rows
            _voiceNotes.value = rows.map {
                it.copy(durationSeconds = it.saved?.durationSeconds ?: VoiceNotesFolder.durationSeconds(app, it.file.uri))
            }
        }
    }

    /** The voice note the user tapped in the chat. When Eqho cannot tell which file it is, they pick. */
    fun openFromChat(lengthSeconds: Int?, minuteOfDay: Int?) {
        if (job != null) return
        _state.value = TranscribeCardState(notes = listOf(SharedNote()))
        job = viewModelScope.launch {
            val row = reader.find(lengthSeconds, minuteOfDay).singleOrNull()
            job = null
            if (row != null) open(row) else backToVoiceNotes()
        }
    }

    /** Shows the text right away when Eqho already has it. Otherwise it starts listening. */
    fun open(row: VoiceNoteRow) {
        if (row.saved != null) _state.value = TranscribeCardState(notes = listOf(row.saved)) else start(listOf(row.file.uri))
    }

    fun backToVoiceNotes() {
        job?.cancel()
        job = null
        if (_state.value.working) reader.cancel()
        _state.value = TranscribeCardState()
        loadVoiceNotes()
    }

    override fun onCleared() {
        if (_state.value.working) reader.cancel()
        reader.rest()
        preferences.close()
    }
}
