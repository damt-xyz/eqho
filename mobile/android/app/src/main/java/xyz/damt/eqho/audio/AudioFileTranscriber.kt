package xyz.damt.eqho.audio

import xyz.damt.eqho.script.joinPhrases
import xyz.damt.eqho.i18n.tr
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xyz.damt.eqho.analytics.AnalyticsProp
import xyz.damt.eqho.data.DictationStatsStore
import xyz.damt.eqho.data.EqhoHistoryRepository
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.HistoryEntry
import xyz.damt.eqho.data.TranscribedFileEntry
import xyz.damt.eqho.data.TranscribedFileStore
import xyz.damt.eqho.diagnostics.DiagnosticLevel
import xyz.damt.eqho.diagnostics.EqhoDiagnostics
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.engine.TinyAsrCatalog
import xyz.damt.eqho.entitlement.EntitlementProvider
import xyz.damt.eqho.entitlement.WeeklyQuotaStore
import xyz.damt.eqho.ime.EngineRuntimeManager
import xyz.damt.eqho.models.UsableModelPath
import xyz.damt.eqho.ui.EqhoVerifiedCatalog
import kotlin.math.roundToLong

data class AudioFileTranscriptionState(
    val isTranscribing: Boolean = false,
    val fileName: String = "",
    val statusText: String = "",
    val progressFraction: Float? = null,
    val errorMessage: String? = null,
    /** What is already written down while a longer recording is still running. */
    val partialText: String = "",
    val lastCompletedId: String? = null
)

/**
 * Offline audio-file transcription coordinator matching Desktop Eqho 0.9.6.11:
 * decodes local/shared audio via Android MediaCodec -> 16 kHz mono PCM16, splits long files
 * at quiet pauses (~18-28s), runs local Whisper chunk-by-chunk with optional Auto-detect
 * language locking, updates weekly quota, and saves results to both History and TranscribedFileStore.
 */
class AudioFileTranscriber(
    private val appContext: Context,
    private val historyRepository: EqhoHistoryRepository,
    private val archiveStore: TranscribedFileStore,
    private val entitlementProvider: EntitlementProvider,
    private val quotaStore: WeeklyQuotaStore,
    private val onAnalyticsEvent: (String, List<Pair<String, AnalyticsProp>>) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var activeJob: Job? = null

    companion object {
        /**
         * Model gate of [transcribeUri]: a resolved path is usable when it is an
         * existing Whisper ggml file OR a complete, verified sherpa-onnx model
         * directory. Returns the user-facing "download a model" error, or null
         * when the model can be used.
         */
        internal fun modelGateError(modelPath: String): String? =
            if (UsableModelPath.isUsable(modelPath)) null
            else tr("Download a speech model in the Language tab first.")

        /**
         * Language persisted on the History and Transcribe-file entries: the
         * engine-detected (Auto-detect lock) or explicitly requested language, or
         * [HistoryEntry.UNKNOWN_LANG] when Auto-detect ran and the engine result carried
         * no detected language. The Kotlin engines only echo the requested code back
         * today, so an undetected Auto-detect entry must never fall back to the
         * dictation-language setting — that is how wrong "English" labels got stored.
         */
        internal fun storedTranscriptionLanguage(
            lockedLang: String?,
            autoMode: Boolean,
            requestedLang: String
        ): String = lockedLang ?: if (autoMode) HistoryEntry.UNKNOWN_LANG else requestedLang
    }

    private val _state = MutableStateFlow(AudioFileTranscriptionState())
    val state: StateFlow<AudioFileTranscriptionState> = _state.asStateFlow()

    private val _archive = MutableStateFlow<List<TranscribedFileEntry>>(emptyList())
    val archive: StateFlow<List<TranscribedFileEntry>> = _archive.asStateFlow()

    init {
        refreshArchive()
    }

    fun refreshArchive() {
        scope.launch(Dispatchers.IO) {
            _archive.value = archiveStore.readAll()
        }
    }

    fun deleteEntry(id: String) {
        scope.launch(Dispatchers.IO) {
            _archive.value = archiveStore.delete(id)
        }
    }

    fun clearBanner() {
        if (!_state.value.isTranscribing) {
            _state.value = _state.value.copy(statusText = "", errorMessage = null)
        }
    }

    fun cancel() {
        activeJob?.cancel()
        activeJob = null
        _state.value = AudioFileTranscriptionState(
            isTranscribing = false,
            statusText = tr("Transcription canceled.")
        )
    }

    /**
     * Starts offline transcription for [uri]. Returns false if blocked by weekly quota
     * so the caller can immediately show the UpgradeUnlockDialog.
     */
    fun transcribeUri(
        uri: Uri,
        settings: EqhoSettings,
        deviceRamMb: Long,
        selectedModel: MobileModelInfo?,
        selectedLanguageCode: String,
        languages: List<LanguageInfo>,
        onQuotaBlocked: () -> Unit
    ): Boolean {
        if (_state.value.isTranscribing) return true

        val quotaSnapshot = quotaStore.currentSnapshot()
        if (!entitlementProvider.canStartDictation(quotaSnapshot)) {
            onAnalyticsEvent(
                "weekly_quota_reached",
                listOf("source" to AnalyticsProp.from("transcribe_file"))
            )
            onQuotaBlocked()
            return false
        }

        val modelKey = selectedModel?.key?.takeIf { it.isNotBlank() }
            ?: settings.activeModelKey.ifBlank { EngineRuntimeManager.engine.recommendedModelKey(deviceRamMb) }
        val wantedLanguage = selectedLanguageCode.trim().lowercase().takeIf { it.isNotEmpty() && it != "auto" }
            ?: settings.selectedLanguageCode.takeIf { settings.transcribeModelKey.isBlank() }
            ?: ""
        val (resolvedKey, modelPath) = listOf(TinyAsrCatalog.keyForLanguage(modelKey, wantedLanguage), modelKey)
            .distinct()
            .map { EngineRuntimeManager.resolveActiveModelPath(appContext, it, deviceRamMb) }
            .let { paths -> paths.firstOrNull { UsableModelPath.isUsable(it.second) } ?: paths.last() }
        val gateError = modelGateError(modelPath)
        if (gateError != null) {
            _state.value = AudioFileTranscriptionState(
                isTranscribing = false,
                errorMessage = gateError
            )
            return true
        }

        val displayName = AudioFileDecoder.queryDisplayName(appContext, uri)
        activeJob?.cancel()
        // Set right away, so nobody mistakes the last file's result for this one.
        _state.value = AudioFileTranscriptionState(
            isTranscribing = true,
            fileName = displayName,
            statusText = tr("Decoding audio file…"),
            progressFraction = null
        )
        activeJob = scope.launch {
            // Keeps idle and low-memory unloads away until the whole file is done.
            EngineRuntimeManager.beginUse()
            try {
                val decoded = AudioFileDecoder.decodeTo16kMono(appContext, uri)
                coroutineContext.ensureActive()

                val chunks = AudioChunkSplitter.splitIntoChunks(decoded.samples16kMono)
                if (chunks.isEmpty()) {
                    _state.value = AudioFileTranscriptionState(
                        isTranscribing = false,
                        fileName = decoded.fileName,
                        errorMessage = tr("Audio file appears to be empty.")
                    )
                    return@launch
                }

                _state.value = _state.value.copy(
                    fileName = decoded.fileName,
                    statusText = tr("Loading speech model…"),
                    progressFraction = null
                )

                EngineRuntimeManager.engine.chooseLanguage(selectedLanguageCode)
                val loadOutcome = EngineRuntimeManager.ensureLoadedMeasured(
                    modelPath = modelPath,
                    modelKey = resolvedKey,
                    threads = 0,
                    useGpu = settings.useGpuAcceleration
                )
                if (loadOutcome.isFailure) {
                    val errMsg = loadOutcome.exceptionOrNull()?.message
                        ?: tr("Could not load local speech model.")
                    _state.value = AudioFileTranscriptionState(
                        isTranscribing = false,
                        fileName = decoded.fileName,
                        errorMessage = errMsg
                    )
                    return@launch
                }

                val isEnglishOnly = EqhoVerifiedCatalog.isEnglishOnlyModelKey(resolvedKey)
                val requestedLang = TinyAsrCatalog.languageFor(
                    modelKey = resolvedKey,
                    requested = selectedLanguageCode.trim().lowercase().ifBlank { "auto" },
                    dictationLanguage = settings.selectedLanguageCode
                )
                val autoMode = !isEnglishOnly && requestedLang == "auto"
                var lockedLang: String? = when {
                    isEnglishOnly -> "en"
                    autoMode -> null
                    else -> requestedLang
                }

                val parts = ArrayList<String>(chunks.size)
                val total = chunks.size
                for ((idx, chunk) in chunks.withIndex()) {
                    coroutineContext.ensureActive()
                    val chunkLang = lockedLang ?: "auto"
                    val progress = idx.toFloat() / total.toFloat()
                    val statusLabel = when {
                        total > 1 && autoMode && lockedLang != null -> {
                            val langName = languages.firstOrNull {
                                it.code.equals(lockedLang, ignoreCase = true)
                            }?.name ?: lockedLang!!.uppercase()
                            tr("Detected {0} · transcribing ({1} / {2})…", langName, idx + 1, total)
                        }
                        total > 1 -> tr("Transcribing audio ({0} / {1})…", idx + 1, total)
                        autoMode -> tr("Detecting language & transcribing…")
                        else -> tr("Transcribing audio…")
                    }
                    _state.value = _state.value.copy(
                        statusText = statusLabel,
                        progressFraction = progress.coerceIn(0.02f, 0.98f)
                    )

                    val result = EngineRuntimeManager.engine.transcribePcm16(
                        samples = chunk,
                        language = chunkLang,
                        initialPrompt = "",
                        removeFillers = settings.removeFillers,
                        voiceCommands = false
                    )
                    val transcript = result.getOrElse { err ->
                        throw IllegalStateException(err.message ?: tr("Offline transcription failed."), err)
                    }
                    if (autoMode && lockedLang == null) {
                        val detected = transcript.language.trim().lowercase()
                        if (detected.isNotBlank() && detected != "auto") {
                            lockedLang = detected
                        }
                    }
                    val piece = transcript.text.trim()
                    if (piece.isNotEmpty()) {
                        parts += piece
                        _state.value = _state.value.copy(partialText = joinPhrases(parts))
                    }
                }

                coroutineContext.ensureActive()

                // Formatting keeps the previous fallback (dictation setting) so punctuation
                // behavior is unchanged; only the stored/persisted language switches to
                // "unknown" when Auto-detect found nothing.
                val effectiveLang = lockedLang
                    ?: if (autoMode) settings.selectedLanguageCode.ifBlank { "en" } else requestedLang
                val storedLang = storedTranscriptionLanguage(
                    lockedLang = lockedLang,
                    autoMode = autoMode,
                    requestedLang = requestedLang
                )
                val mergedRaw = joinPhrases(parts)
                val normalized = if (mergedRaw.isNotEmpty()) {
                    EngineRuntimeManager.engine.formatTranscript(
                        rawText = mergedRaw,
                        language = effectiveLang,
                        removeFillers = settings.removeFillers,
                        voiceCommands = false,
                        replacements = emptyMap()
                    ).trim().ifEmpty { mergedRaw }
                } else {
                    ""
                }

                val formatted = xyz.damt.eqho.script.scriptOutput(normalized, storedLang, settings.scriptChoices)
                if (formatted.isEmpty()) {
                    _state.value = AudioFileTranscriptionState(
                        isTranscribing = false,
                        fileName = decoded.fileName,
                        errorMessage = tr("No speech detected in {0}.", decoded.fileName)
                    )
                    return@launch
                }

                // Record weekly allowance usage on Play free tier (Pro/FOSS are unaffected)
                val durationMs = (decoded.durationSeconds * 1000.0).roundToLong().coerceAtLeast(1000L)
                quotaStore.recordDictationDuration(durationMs)
                DictationStatsStore.get(appContext).record(formatted, durationMs)

                // Save to BOTH main History and the Transcribe tab file archive
                historyRepository.append(
                    text = formatted,
                    durationSeconds = decoded.durationSeconds,
                    model = resolvedKey,
                    lang = storedLang,
                    pasteFailed = false
                )
                val savedEntry = archiveStore.append(
                    fileName = decoded.fileName,
                    formatBadge = decoded.formatBadge,
                    durationSeconds = decoded.durationSeconds,
                    modelKey = resolvedKey,
                    languageCode = storedLang,
                    text = formatted
                )
                _archive.value = archiveStore.readAll()

                EqhoDiagnostics.record(
                    tag = "TranscribeFile",
                    message = "Transcribed ${decoded.formatBadge} (${AudioFormatHelper.formatDurationLabel(decoded.durationSeconds)}, " +
                        "$total chunks, model=$resolvedKey, lang=$storedLang, chars=${formatted.length})"
                )
                onAnalyticsEvent(
                    "audio_file_transcribed",
                    listOf(
                        "format" to AnalyticsProp.from(decoded.formatBadge.lowercase()),
                        "model" to AnalyticsProp.from(resolvedKey),
                        "language" to AnalyticsProp.from(storedLang),
                        "duration_sec" to AnalyticsProp.from(decoded.durationSeconds.roundToLong().toInt()),
                        "chunks" to AnalyticsProp.from(total)
                    )
                )

                _state.value = AudioFileTranscriptionState(
                    isTranscribing = false,
                    fileName = decoded.fileName,
                    statusText = tr("Done · saved to History"),
                    progressFraction = 1f,
                    lastCompletedId = savedEntry.id
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                EqhoDiagnostics.record(
                    tag = "TranscribeFile",
                    message = "File transcription failed: ${t.message}",
                    level = DiagnosticLevel.ERROR
                )
                _state.value = AudioFileTranscriptionState(
                    isTranscribing = false,
                    fileName = displayName,
                    errorMessage = t.message?.takeIf { it.isNotBlank() }
                        ?: tr("Could not transcribe this audio file.")
                )
            } finally {
                EngineRuntimeManager.endUse()
            }
        }
        return true
    }
}
