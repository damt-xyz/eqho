package xyz.damt.eqho.share

import xyz.damt.eqho.i18n.languageName
import xyz.damt.eqho.i18n.tr
import android.app.Application
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.transformWhile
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
import xyz.damt.eqho.engine.TinyAsrCatalog
import xyz.damt.eqho.entitlement.EqhoEntitlementRuntime
import xyz.damt.eqho.ime.EngineRuntimeManager
import xyz.damt.eqho.models.UsableModelPath
import xyz.damt.eqho.ui.EqhoVerifiedCatalog
import xyz.damt.eqho.ui.hardwareTierForRam
import xyz.damt.eqho.ui.readSoldRamMb

/** One recording and its text. [text] fills up while Eqho is still listening to it. */
internal data class SharedNote(
    val text: String = "",
    val durationSeconds: Double = 0.0,
    val languageName: String? = null,
    val error: String? = null,
    val done: Boolean = false
)

/**
 * The model for shared audio: the one chosen on the Audio tab, then the one used for dictation,
 * then the recommended one, then anything that is on the phone. Null when nothing is.
 */
internal fun sharedAudioModelKey(preferred: List<String>, installedKeys: List<String>): String? =
    preferred.map { it.trim() }.firstOrNull { it.isNotEmpty() && it in installedKeys } ?: installedKeys.firstOrNull()

/** Turns recordings into text, for the card and for the voice notes in a chat. */
internal class NoteReader(private val app: Application, private val preferences: EqhoPreferencesStore) {
    private val transcriber: AudioFileTranscriber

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

    /** Every voice note that can be the one shown with this length and time, with its text if Eqho has it. */
    suspend fun find(lengthSeconds: Int?, minuteOfDay: Int?): List<VoiceNoteRow> = withContext(Dispatchers.IO) {
        val files = VoiceNotesFolder.find(app, lengthSeconds, minuteOfDay)
        if (files.isEmpty()) return@withContext emptyList()
        val archive = transcribedFiles(app).readAll()
        files.map { file -> VoiceNoteRow(file, time = "", saved = savedVoiceNote(file.name, archive)?.let(::finishedNote)) }
    }

    fun finishedNote(saved: TranscribedFileEntry): SharedNote = finishedNote(saved, EngineRuntimeManager.engine.listLanguages())

    private fun finishedNote(saved: TranscribedFileEntry, languages: List<LanguageInfo>) = SharedNote(
        text = saved.text,
        durationSeconds = saved.durationSeconds,
        languageName = saved.languageCode.takeUnless { HistoryEntry.isUnknownLang(it) }
            ?.let { code -> languages.firstOrNull { it.code.equals(code, ignoreCase = true) }?.let { languageName(it.code, it.name) } },
        done = true
    )

    /** Reads one after another and reports every step. Returns what stopped it, if anything did. */
    suspend fun read(uris: List<Uri>, onUpdate: (index: Int, note: SharedNote, progress: Float?) -> Unit): CardBlock? {
        val deviceRamMb = readSoldRamMb(app)
        val engine = EngineRuntimeManager.engine
        val models = engine.listMobileModels(deviceRamMb)
        val languages = engine.listLanguages()
        val installed = withContext(Dispatchers.IO) {
            models.map { it.key }.filter { key ->
                UsableModelPath.isUsable(EngineRuntimeManager.resolveActiveModelPath(app, key, deviceRamMb).second)
            }
        }
        val current = preferences.settings.value
        val modelKey = sharedAudioModelKey(
            preferred = listOf(
                current.transcribeModelKey.takeIf { it in installed }.orEmpty(),
                TinyAsrCatalog.recordingModelKey("", current.activeModelKey, installed),
                engine.recommendedModelKey(deviceRamMb)
            ),
            installedKeys = installed
        )
        if (modelKey == null) return CardBlock.NO_MODEL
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
            if (!allowed) return CardBlock.QUOTA
            transcriber.state.transformWhile { emit(it); it.isTranscribing }.collect { now ->
                val saved = now.lastCompletedId?.let { id -> transcriber.archive.value.firstOrNull { it.id == id } }
                if (saved != null && !now.isTranscribing) DictationStatsStore.get(app).recordVoiceNote()
                val note = when {
                    now.isTranscribing -> SharedNote(text = now.partialText)
                    saved != null -> finishedNote(saved, languages)
                    else -> SharedNote(error = now.errorMessage ?: tr("Could not transcribe this audio file."), done = true)
                }
                onUpdate(index, note, now.progressFraction.takeIf { now.isTranscribing })
            }
        }
        return null
    }

    fun cancel() = transcriber.cancel()

    /** The model stays ready for a while, then it leaves the memory. */
    fun rest() = EngineRuntimeManager.scheduleIdleUnload(preferences.settings.value.effectiveIdleUnloadMinutes)
}
