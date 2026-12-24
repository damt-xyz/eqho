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
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.analytics.AnalyticsConfig
import xyz.damt.eqho.analytics.EqhoAnalyticsClient
import xyz.damt.eqho.audio.AudioFileTranscriber
import xyz.damt.eqho.data.DictationStatsStore
import xyz.damt.eqho.data.EqhoHistoryRepositoryFactory
import xyz.damt.eqho.data.EqhoPreferencesStore
import xyz.damt.eqho.data.HistoryEntry
import xyz.damt.eqho.data.TranscribedFileEntry
import xyz.damt.eqho.data.historyFile
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.entitlement.EqhoEntitlementRuntime
import xyz.damt.eqho.ime.EngineRuntimeManager
import xyz.damt.eqho.models.UsableModelPath
import xyz.damt.eqho.ui.EqhoVerifiedCatalog
import xyz.damt.eqho.ui.hardwareTierForRam
import xyz.damt.eqho.ui.readSoldRamMb

/** One shared recording on the card. [text] fills up while Eqho is still listening to it. */
internal data class SharedNote(
    val text: String = "",
    val durationSeconds: Double = 0.0,
    val languageName: String? = null,
    val error: String? = null,
    val done: Boolean = false
)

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

/**
 * The model for shared audio: the one chosen on the Audio tab, then the one used for dictation,
 * then the recommended one, then anything that is on the phone. Null when nothing is.
 */
internal fun sharedAudioModelKey(preferred: List<String>, installedKeys: List<String>): String? =
    preferred.map { it.trim() }.firstOrNull { it.isNotEmpty() && it in installedKeys } ?: installedKeys.firstOrNull()

/** Transcribes the shared recordings one after another. Survives turning the phone. */
internal class TranscribeCardModel(app: Application) : AndroidViewModel(app) {
    private val preferences = EqhoPreferencesStore(app)
    val settings = preferences.settings

    private val _state = MutableStateFlow(TranscribeCardState())
    val state: StateFlow<TranscribeCardState> = _state.asStateFlow()

    private val transcriber: AudioFileTranscriber
    private var job: Job? = null

    private val _voiceNotes = MutableStateFlow<List<VoiceNoteRow>?>(null)

    /** WhatsApp's newest voice notes, or null while they are being looked up. */
    val voiceNotes: StateFlow<List<VoiceNoteRow>?> = _voiceNotes.asStateFlow()

    init {
        EngineRuntimeManager.bindAppContext(app)
        EngineRuntimeManager.initialize(app.applicationInfo.nativeLibraryDir)
        val initial = preferences.settings.value
        val analytics = EqhoAnalyticsClient(
            AnalyticsConfig(
                apiKey = BuildConfig.POSTHOG_KEY,
                appName = "eqho",
                appVersion = BuildConfig.VERSION_NAME,
                edition = BuildConfig.EDITION,
                hardwareTier = hardwareTierForRam(readSoldRamMb(app)),
                enabled = initial.analyticsEnabled,
                distinctId = initial.analyticsDistinctId
            )
        )
        transcriber = AudioFileTranscriber(
            appContext = app,
            historyRepository = EqhoHistoryRepositoryFactory.create(historyFile(app).absolutePath),
            archiveStore = transcribedFiles(app),
            entitlementProvider = EqhoEntitlementRuntime.entitlementProvider(app),
            quotaStore = EqhoEntitlementRuntime.quotaStore(app),
            onAnalyticsEvent = { event, props -> analytics.capture(event, props) }
        )
    }

    fun start(uris: List<Uri>) {
        if (job != null) return
        _state.value = TranscribeCardState(notes = uris.map { SharedNote() })
        job = viewModelScope.launch { transcribeAll(uris) }
    }

    fun loadVoiceNotes() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val archive = transcribedFiles(app).readAll()
            val languages = EngineRuntimeManager.engine.listLanguages()
            val now = System.currentTimeMillis()
            val rows = VoiceNotesFolder.newest(app, limit = 12).map { file ->
                VoiceNoteRow(
                    file = file,
                    time = voiceNoteTime(file.receivedMs, now, DateFormat.is24HourFormat(app)),
                    saved = savedVoiceNote(file.name, archive)?.let { finishedNote(it, languages) }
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
        val app = getApplication<Application>()
        _state.value = TranscribeCardState(notes = listOf(SharedNote()))
        job = viewModelScope.launch {
            val row = withContext(Dispatchers.IO) {
                VoiceNotesFolder.find(app, lengthSeconds, minuteOfDay)?.let { file ->
                    val saved = savedVoiceNote(file.name, transcribedFiles(app).readAll())
                    VoiceNoteRow(file, time = "", saved = saved?.let { finishedNote(it, EngineRuntimeManager.engine.listLanguages()) })
                }
            }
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
        if (_state.value.working) transcriber.cancel()
        _state.value = TranscribeCardState()
        loadVoiceNotes()
    }

    private fun finishedNote(saved: TranscribedFileEntry, languages: List<LanguageInfo>) = SharedNote(
        text = saved.text,
        durationSeconds = saved.durationSeconds,
        languageName = saved.languageCode.takeUnless { HistoryEntry.isUnknownLang(it) }
            ?.let { code -> languages.firstOrNull { it.code.equals(code, ignoreCase = true) }?.name },
        done = true
    )

    private suspend fun transcribeAll(uris: List<Uri>) {
        val app = getApplication<Application>()
        val deviceRamMb = readSoldRamMb(app)
        val engine = EngineRuntimeManager.engine
        val models = engine.listMobileModels(deviceRamMb)
        val languages = engine.listLanguages()
        val installed = withContext(Dispatchers.IO) {
            models.map { it.key }.filter { key ->
                UsableModelPath.isUsable(EngineRuntimeManager.resolveActiveModelPath(app, key, deviceRamMb).second)
            }
        }
        val current = settings.value
        val modelKey = sharedAudioModelKey(
            preferred = listOf(current.transcribeModelKey, current.activeModelKey, engine.recommendedModelKey(deviceRamMb)),
            installedKeys = installed
        )
        if (modelKey == null) {
            _state.update { it.copy(blocked = CardBlock.NO_MODEL) }
            return
        }
        for ((index, uri) in uris.withIndex()) {
            val allowed = transcriber.transcribeUri(
                uri = uri,
                settings = current,
                deviceRamMb = deviceRamMb,
                selectedModel = models.first { it.key == modelKey },
                selectedLanguageCode = if (EqhoVerifiedCatalog.isEnglishOnlyModelKey(modelKey)) "en" else "auto",
                languages = languages,
                onQuotaBlocked = {}
            )
            if (!allowed) {
                _state.update { it.copy(blocked = CardBlock.QUOTA, progress = null) }
                return
            }
            transcriber.state.transformWhile { emit(it); it.isTranscribing }.collect { now ->
                val saved = now.lastCompletedId?.let { id -> transcriber.archive.value.firstOrNull { it.id == id } }
                if (saved != null && !now.isTranscribing) DictationStatsStore.get(app).recordVoiceNote()
                val note = when {
                    now.isTranscribing -> SharedNote(text = now.partialText)
                    saved != null -> finishedNote(saved, languages)
                    else -> SharedNote(error = now.errorMessage ?: "Could not transcribe this audio file.", done = true)
                }
                _state.update { card ->
                    card.copy(
                        notes = card.notes.mapIndexed { i, old -> if (i == index) note else old },
                        progress = now.progressFraction.takeIf { now.isTranscribing }
                    )
                }
            }
        }
    }

    override fun onCleared() {
        if (_state.value.working) transcriber.cancel()
        EngineRuntimeManager.scheduleIdleUnload(settings.value.effectiveIdleUnloadMinutes)
        preferences.close()
    }
}
