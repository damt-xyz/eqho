package xyz.damt.eqho.audio

import xyz.damt.eqho.script.joinPhrases
import xyz.damt.eqho.i18n.tr
import android.content.Context
import android.net.Uri
import android.os.PowerManager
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
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.engine.SpeechPart
import xyz.damt.eqho.engine.SpeechPartEngine
import xyz.damt.eqho.engine.TinyAsrCatalog
import xyz.damt.eqho.engine.TranscriptResult
import xyz.damt.eqho.engine.shortArrayToPcm16Le
import xyz.damt.eqho.entitlement.EntitlementProvider
import xyz.damt.eqho.entitlement.WeeklyQuotaStore
import xyz.damt.eqho.ime.EngineRuntimeManager
import xyz.damt.eqho.models.UsableModelPath
import xyz.damt.eqho.ui.EqhoVerifiedCatalog
import xyz.damt.eqho.ui.formatAudioFileDurationLabel
import kotlin.math.roundToLong

data class AudioFileTranscriptionState(
    val isTranscribing: Boolean = false,
    val fileName: String = "",
    val statusText: String = "",
    val progressFraction: Float? = null,
    val errorMessage: String? = null,
    /** What is already written down while a longer recording is still running. */
    val partialText: String = "",
    val lastCompletedId: String? = null,
    /** More than a voice note: this takes a while. */
    val isLong: Boolean = false,
    /** The free edition stops here; Unlimited reads this file. */
    val needsUnlimited: Boolean = false
)

/** The free edition reads files up to [AudioFileTranscriber.FREE_FILE_SECONDS]. */
private class NeedsUnlimitedException : Exception()

/**
 * Offline audio-file transcription coordinator matching Desktop Eqho 0.9.6.11:
 * reads local/shared audio via Android MediaCodec -> 16 kHz mono PCM16, cuts long files
 * at quiet pauses (~18-28s) while reading, runs the local model piece by piece with optional Auto-detect
 * language locking, updates weekly quota, and saves results to both History and TranscribedFileStore.
 */
class AudioFileTranscriber(
    private val appContext: Context,
    private val historyRepository: EqhoHistoryRepository,
    private val archiveStore: TranscribedFileStore,
    private val entitlementProvider: EntitlementProvider,
    private val quotaStore: WeeklyQuotaStore,
    /** Set for recordings that go on when the user leaves Eqho. */
    private val background: RecordingInBackground? = null,
    var onAnalyticsEvent: (String, List<Pair<String, AnalyticsProp>>) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var activeJob: Job? = null

    companion object {
        @Volatile
        private var shared: AudioFileTranscriber? = null

        /** One for the whole app: a recording outlives the screen that started it, and the next screen shows it. */
        fun shared(create: () -> AudioFileTranscriber): AudioFileTranscriber =
            shared ?: synchronized(this) { shared ?: create().also { shared = it } }

        /** An hour, and a little more so that a recording of "60 minutes" always fits. */
        internal const val FREE_FILE_SECONDS = 60 * 60 + 30

        private const val LONG_SECONDS = 5 * 60

        /** Enough for one piece on a slow phone; every piece asks again. */
        private const val PIECE_AWAKE_MS = 2 * 60 * 1000L

        /** What is said while a recording of [totalSeconds] is written down up to [doneSeconds]. */
        internal fun progressText(doneSeconds: Double, totalSeconds: Double, detectedLanguage: String?): String {
            val done = formatAudioFileDurationLabel(minOf(doneSeconds, totalSeconds))
            val total = formatAudioFileDurationLabel(totalSeconds)
            return if (detectedLanguage != null) {
                tr("Detected {0} · transcribing ({1} / {2})…", detectedLanguage, done, total)
            } else {
                tr("Transcribing audio ({0} / {1})…", done, total)
            }
        }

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
            val backgroundId = background?.begin(displayName)
            // Goes on when the screen is turned off. Lets go by itself if anything gets stuck.
            val awake = appContext.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "eqho:audio-file")
                .apply { setReferenceCounted(false) }
            try {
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

                var file = OpenedAudioFile(displayName, formatBadge = "", durationSeconds = null)
                val maxSeconds = if (entitlementProvider.isPro.value) Double.POSITIVE_INFINITY else FREE_FILE_SECONDS.toDouble()
                val parts = ArrayList<String>()
                var pieces = 0
                var seconds = 0.0
                // This model skips a quiet voice when a louder one is in the same piece.
                val short = resolvedKey == SherpaOnnxCatalog.PARAKEET_110M_EN
                AudioFileDecoder.pieces(appContext, uri, short) { opened ->
                    if ((opened.durationSeconds ?: 0.0) > maxSeconds) throw NeedsUnlimitedException()
                    file = opened
                    _state.value = _state.value.copy(
                        fileName = opened.fileName,
                        isLong = (opened.durationSeconds ?: 0.0) >= LONG_SECONDS
                    )
                }.collect { chunk ->
                    if (pieces == 0) {
                        _state.value = _state.value.copy(statusText = tr("Loading speech model…"), progressFraction = null)
                    }
                    pieces++
                    coroutineContext.ensureActive()
                    awake.acquire(PIECE_AWAKE_MS)
                    val chunkLang = lockedLang ?: "auto"
                    val total = file.durationSeconds
                    val isLong = total != null && total * AudioChunkSplitter.TARGET_SAMPLE_RATE > AudioChunkSplitter.MAX_CHUNK_SAMPLES
                    val result = EngineRuntimeManager.withFileModel(
                        modelPath = modelPath,
                        modelKey = resolvedKey,
                        languageCode = selectedLanguageCode,
                        useGpu = settings.useGpuAcceleration
                    ) {
                        _state.value = _state.value.copy(
                            statusText = when {
                                isLong -> progressText(
                                    doneSeconds = seconds,
                                    totalSeconds = total!!,
                                    detectedLanguage = lockedLang?.takeIf { autoMode }?.let { code ->
                                        languages.firstOrNull { it.code.equals(code, ignoreCase = true) }?.name ?: code.uppercase()
                                    }
                                )
                                autoMode && lockedLang == null -> tr("Detecting language & transcribing…")
                                else -> tr("Transcribing audio…")
                            },
                            progressFraction = when {
                                total != null -> (seconds / total).toFloat().coerceIn(0.02f, 0.98f)
                                else -> null
                            }
                        )
                        val engine = EngineRuntimeManager.engine
                        // The cut may be in the middle of a sentence, which then goes on without a capital.
                        val goingOn = if (pieces == 1) null else (engine as? SpeechPartEngine)?.transcribePart(
                            part = SpeechPart(shortArrayToPcm16Le(chunk), goesOn = true),
                            language = chunkLang,
                            initialPrompt = "",
                            removeFillers = settings.removeFillers,
                            voiceCommands = false
                        )
                        goingOn?.map { TranscriptResult(it.text, it.durationMs, chunkLang) } ?: engine.transcribePcm16(
                            samples = chunk,
                            language = chunkLang,
                            initialPrompt = "",
                            removeFillers = settings.removeFillers,
                            voiceCommands = false
                        )
                    }
                    coroutineContext.ensureActive()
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
                    seconds += chunk.size.toDouble() / AudioChunkSplitter.TARGET_SAMPLE_RATE
                    // For files that do not say how long they are, or say it wrong.
                    if (seconds > maxSeconds) throw NeedsUnlimitedException()
                }

                coroutineContext.ensureActive()
                if (pieces == 0) throw IllegalArgumentException(tr("Audio file appears to be empty."))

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
                        fileName = file.fileName,
                        errorMessage = tr("No speech detected in {0}.", file.fileName)
                    )
                    return@launch
                }

                // Record weekly allowance usage on Play free tier (Pro/FOSS are unaffected)
                val durationMs = (seconds * 1000.0).roundToLong().coerceAtLeast(1000L)
                quotaStore.recordDictationDuration(durationMs)
                DictationStatsStore.get(appContext).record(formatted, durationMs)

                // Save to BOTH main History and the Transcribe tab file archive
                historyRepository.append(
                    text = formatted,
                    durationSeconds = seconds,
                    model = resolvedKey,
                    lang = storedLang,
                    pasteFailed = false
                )
                val savedEntry = archiveStore.append(
                    fileName = file.fileName,
                    formatBadge = file.formatBadge,
                    durationSeconds = seconds,
                    modelKey = resolvedKey,
                    languageCode = storedLang,
                    text = formatted
                )
                _archive.value = archiveStore.readAll()

                EqhoDiagnostics.record(
                    tag = "TranscribeFile",
                    message = "Transcribed ${file.formatBadge} (${AudioFormatHelper.formatDurationLabel(seconds)}, " +
                        "$pieces chunks, model=$resolvedKey, lang=$storedLang, chars=${formatted.length})"
                )
                onAnalyticsEvent(
                    "audio_file_transcribed",
                    listOf(
                        "format" to AnalyticsProp.from(file.formatBadge.lowercase()),
                        "model" to AnalyticsProp.from(resolvedKey),
                        "language" to AnalyticsProp.from(storedLang),
                        "duration_sec" to AnalyticsProp.from(seconds.roundToLong().toInt()),
                        "chunks" to AnalyticsProp.from(pieces)
                    )
                )

                _state.value = AudioFileTranscriptionState(
                    isTranscribing = false,
                    fileName = file.fileName,
                    statusText = tr("Done · saved to History"),
                    progressFraction = 1f,
                    lastCompletedId = savedEntry.id
                )
                background?.tell(tr("Transcript ready"), file.fileName)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: NeedsUnlimitedException) {
                _state.value = AudioFileTranscriptionState(
                    fileName = displayName,
                    errorMessage = tr("Recordings over 60 minutes need Eqho Unlimited."),
                    needsUnlimited = true
                )
            } catch (t: Throwable) {
                EqhoDiagnostics.record(
                    tag = "TranscribeFile",
                    message = "File transcription failed: ${t.message}",
                    level = DiagnosticLevel.ERROR
                )
                _state.value = AudioFileTranscriptionState(
                    isTranscribing = false,
                    fileName = displayName,
                    errorMessage = t.message?.takeIf { it.isNotBlank() && t !is OutOfMemoryError }
                        ?: tr("Could not transcribe this audio file.")
                )
            } finally {
                _state.value.errorMessage?.let { background?.tell(it, displayName) }
                backgroundId?.let { background?.end(it) }
                awake.release()
                EngineRuntimeManager.endUse()
            }
        }
        return true
    }
}
