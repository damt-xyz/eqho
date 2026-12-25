package xyz.damt.eqho.ime

import xyz.damt.eqho.i18n.tr
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xyz.damt.eqho.audio.EqhoAudioCapture
import xyz.damt.eqho.audio.shortArrayToPcm16Le
import xyz.damt.eqho.diagnostics.DiagnosticLevel
import xyz.damt.eqho.diagnostics.EqhoDiagnostics
import xyz.damt.eqho.engine.EqhoNativeEngine
import xyz.damt.eqho.engine.EqhoStreamingSegmenter
import xyz.damt.eqho.engine.ProcessMemorySnapshot
import xyz.damt.eqho.engine.FolderModels
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.engine.SpeechPart
import xyz.damt.eqho.engine.transcribe
import xyz.damt.eqho.models.UsableModelPath
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

interface DictationTextSink {
    fun commitText(text: String): Boolean
    fun deleteLastCommitted(charCount: Int): Boolean
    fun copyToClipboard(text: String): Boolean
    fun textBeforeCursor(): String

    /**
     * Returns `true` when this sink can stream completed clauses directly into the focused input
     * field during live dictation (e.g. IME InputConnection or connected Accessibility Auto-Insert).
     */
    fun supportsLiveStreamingInsert(): Boolean = false

    /**
     * Inserts a single live-streamed clause directly into the focused text field while dictation
     * is still running. Must NEVER trigger clipboard fallback; returns `false` if direct insert
     * is unavailable so the session commits cleanly at Stop.
     */
    fun commitLiveClause(text: String, prependSpace: Boolean): Boolean = false

    /** Whether this field can show words that may still change ([showPendingWords]). */
    fun supportsPendingWords(): Boolean = false

    /**
     * Shows [text] at the cursor in place of the previous pending words; "" removes them. The next
     * commit replaces them, and [textBeforeCursor] never includes them.
     */
    fun showPendingWords(text: String) = Unit
}

enum class SetupRequirement {
    MIC_PERMISSION,
    MODEL_MISSING,
    WEEKLY_QUOTA_REACHED
}

sealed class DictationUiState {
    data object Idle : DictationUiState()
    data class NeedsSetup(val reason: SetupRequirement) : DictationUiState()
    data class LoadingModel(val modelKey: String) : DictationUiState()
    data class Listening(
        val elapsedMs: Long,
        val level: Float,
        val waveformBars: List<Float>,
        val livePreviewText: String = "",
        val isModelWarming: Boolean = false,
        val voiceLoud: Float = 0f,
        val voiceTone: Float = 0.5f
    ) : DictationUiState()
    data object Transcribing : DictationUiState()
    data class RecoveryCopied(val text: String) : DictationUiState()
    data class Error(val message: String) : DictationUiState()
}

/** True for the multilingual Parakeet model, which guesses the language and so needs [SpeechParts]. */
internal fun guessesLanguage(modelKey: String): Boolean =
    modelKey.trim().equals(SherpaOnnxCatalog.PARAKEET_TDT_V3, ignoreCase = true)

class DictationSessionController(
    private val audioCapture: EqhoAudioCapture,
    private val engine: EqhoNativeEngine,
    private val textSink: DictationTextSink,
    private val coroutineScope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ensureModelLoaded: (suspend (modelPath: String) -> Result<Unit>)? = null,
    private val modelFileExists: (String) -> Boolean = { path ->
        UsableModelPath.isUsable(path)
    },
    private val timeProvider: () -> Long = { System.currentTimeMillis() },
    private val onPerfRecorded: ((DictationPerfMetrics) -> Unit)? = { metrics ->
        EngineRuntimeManager.recordDictationPerf(metrics)
    },
    private val ensureModelLoadedMeasured: (suspend (modelPath: String, modelKey: String, useGpu: Boolean) -> Result<EngineLoadOutcome>)? = null
) {
    companion object {
        private const val LONG_RECORDING_SAMPLES = 90 * 16_000
        private const val MAX_KEPT_SAMPLES = 115 * 16_000
        const val NUM_WAVEFORM_BARS = 24
        private const val DEFAULT_VAD_SILENCE_MS = 950L
        private const val ROLLING_PROMPT_MAX_CHARS = 160

        private val CONTINUATION_LOWERCASE_WORDS = setOf(
            "a", "an", "the", "and", "or", "but", "so", "nor", "yet",
            "because", "before", "after", "if", "unless", "until", "when", "while", "where",
            "that", "this", "these", "those", "which", "who", "whom", "whose", "what", "why", "how",
            "it", "its", "it's", "is", "are", "was", "were", "be", "been", "being",
            "have", "has", "had", "do", "does", "did", "will", "would", "can", "could",
            "should", "shall", "may", "might", "must",
            "to", "for", "of", "in", "on", "at", "by", "with", "from", "into", "onto",
            "about", "over", "under", "through", "during", "without", "within", "between",
            "as", "not", "no", "just", "also", "then", "than", "there", "here", "still", "very",
            "my", "your", "our", "their", "his", "her", "we", "they", "you", "he", "she",
            "we're", "they're", "you're", "he's", "she's", "that's", "there's", "here's",
            "don't", "doesn't", "didn't", "can't", "won't", "wouldn't", "shouldn't", "isn't", "aren't"
        )

        internal fun joinClauses(clauses: List<String>): String {
            val cleaned = clauses.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toList()
            if (cleaned.isEmpty()) return ""
            val sb = StringBuilder(cleaned[0])
            for (i in 1 until cleaned.size) {
                val prevEnd = sb.lastOrNull()
                val sentenceEnded = prevEnd == '.' || prevEnd == '!' || prevEnd == '?' || prevEnd == '\n'
                val nextClause = if (sentenceEnded) {
                    cleaned[i]
                } else {
                    lowercaseMidSentenceContinuation(cleaned[i])
                }
                sb.append(' ').append(nextClause)
            }
            return sb.toString()
        }

        private fun lowercaseMidSentenceContinuation(clause: String): String {
            if (clause.isEmpty() || !clause[0].isUpperCase()) return clause
            // Preserve acronyms (e.g. "API", "USA") and mixed-case brand words ("OnePlus")
            val firstToken = clause.takeWhile { it.isLetter() || it == '\'' }
            if (firstToken.length <= 1) {
                return if (firstToken == "A") "a" + clause.substring(1) else clause
            }
            if (firstToken.drop(1).any { it.isUpperCase() }) return clause
            val lower = firstToken.lowercase(java.util.Locale.ROOT)
            return if (lower in CONTINUATION_LOWERCASE_WORDS) {
                clause[0].lowercaseChar() + clause.substring(1)
            } else {
                clause
            }
        }

        internal fun formatTrailingLivePreview(text: String, maxChars: Int = 110): String {
            val clean = text.trim()
            if (clean.length <= maxChars) return clean
            val tail = clean.takeLast(maxChars)
            val firstSpace = tail.indexOf(' ')
            val clipped = if (firstSpace in 1 until tail.length - 1) {
                tail.substring(firstSpace + 1)
            } else {
                tail
            }
            return "… $clipped"
        }

        private fun buildRollingPrompt(joined: String): String {
            if (joined.length <= ROLLING_PROMPT_MAX_CHARS) return joined
            val tail = joined.takeLast(ROLLING_PROMPT_MAX_CHARS)
            val firstSpace = tail.indexOf(' ')
            return if (firstSpace in 1 until tail.length - 1) {
                tail.substring(firstSpace + 1)
            } else {
                tail
            }
        }
    }

    private val _uiState = MutableStateFlow<DictationUiState>(DictationUiState.Idle)
    val uiState: StateFlow<DictationUiState> = _uiState.asStateFlow()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    var lastCommittedLength: Int = 0
        private set

    /** `durationMs` is the length of the recording. It counts against the free minutes. */
    var onTranscriptCommitted: ((text: String, durationMs: Long, modelKey: String, languageCode: String, pasteFailed: Boolean) -> Unit)? = null

    private val sessionControlLock = Any()
    private val segmenterLock = Any()
    private val clausesLock = Any()
    private val uiStateLock = Any()

    // Separate epochs: activeListeningEpoch invalidates capture callbacks & Listening UI updates on stop/cancel,
    // while sessionRunEpoch (cancelEpoch) only invalidates in-flight transcription on cancel or a new start.
    @Volatile
    private var activeListeningEpoch: Long = 0L

    @Volatile
    private var sessionRunEpoch: Long = 0L

    @Volatile
    private var canStopActiveSession: Boolean = false

    private var activeModelKey: String = ""
    private var activeLanguageCode: String = "en"
    private var activeRemoveFillers: Boolean = false
    private var activeVoiceCommands: Boolean = false

    // Rolling waveform buffer of 24 bars
    private val waveformBuffer = MutableList(NUM_WAVEFORM_BARS) { 0.05f }
    private var listeningStartTimeMs: Long = 0L

    // Real-time streaming segmenter (Rust MobileStreamingSegmenter or JVM FallbackStreamingSegmenter)
    private var segmenter: EqhoStreamingSegmenter? = null
    private var phraseJoiner = PhraseJoiner()
    private var speechParts: SpeechParts? = null
    private var keepsWholeRecording = false
    private var keptSamples = 0

    private var activeClauseChannel: Channel<SpeechPart>? = null
    private var activeClauseWorkerJob: Job? = null
    @Volatile
    private var activeLiveWords: LiveWords? = null
    private var activeModelLoadDeferred: Deferred<Result<EngineLoadOutcome>>? = null
    private var autoStopJob: Job? = null

    private val totalCapturedSamples = AtomicLong(0L)
    private val totalInferMs = AtomicLong(0L)
    private val streamedClauseCount = AtomicInteger(0)
    private val clausesQueuedCount = AtomicInteger(0)
    private val committedClauses = mutableListOf<String>()

    // Live clause-to-textbox streaming state (protected by clausesLock)
    private var liveInsertedJoinedText: String = ""
    private var liveInsertedClauseCount: Int = 0
    private var liveInsertedCharCount: Int = 0
    private var liveInsertAbortedForSession: Boolean = false

    @Volatile
    private var sessionPeakRms: Float = 0f

    @Volatile
    private var currentLivePreview: String = ""

    @Volatile
    private var firstTranscriptionError: String? = null

    @Volatile
    private var modelReadyFlag: Boolean = false

    @Volatile
    private var modelLoadMs: Long = 0L

    @Volatile
    private var modelBackendForPerf: String = ""

    private fun closeSegmenter() {
        synchronized(segmenterLock) {
            runCatching { segmenter?.close() }
            segmenter = null
        }
    }

    fun startListening(
        modelPath: String?,
        modelKey: String,
        languageCode: String,
        hasMicPermission: Boolean,
        vadAutoStopEnabled: Boolean = false,
        vadSensitivity: Float = 1.0f,
        removeFillers: Boolean = false,
        voiceCommands: Boolean = false,
        useGpu: Boolean = true,
        streamingClausesEnabled: Boolean = true,
        vadSilenceTimeoutMs: Long = DEFAULT_VAD_SILENCE_MS,
        quotaReached: Boolean = false,
        scriptChoices: Map<String, String> = emptyMap()
    ) {
        val myListeningEpoch: Long
        val myRunEpoch: Long
        synchronized(sessionControlLock) {
            myListeningEpoch = ++activeListeningEpoch
            myRunEpoch = ++sessionRunEpoch
            canStopActiveSession = false
            autoStopJob?.cancel()
            autoStopJob = null
            activeClauseChannel?.close()
            activeClauseChannel = null
            activeClauseWorkerJob?.cancel()
            activeClauseWorkerJob = null
            activeModelLoadDeferred?.cancel()
            activeModelLoadDeferred = null
            activeLiveWords?.discard()
            activeLiveWords = null
        }
        closeSegmenter()

        if (quotaReached) {
            _uiState.value = DictationUiState.NeedsSetup(SetupRequirement.WEEKLY_QUOTA_REACHED)
            return
        }

        if (!hasMicPermission) {
            _uiState.value = DictationUiState.NeedsSetup(SetupRequirement.MIC_PERMISSION)
            return
        }

        if (modelPath.isNullOrBlank() || !modelFileExists(modelPath)) {
            _uiState.value = DictationUiState.NeedsSetup(SetupRequirement.MODEL_MISSING)
            return
        }

        activeModelKey = modelKey
        activeLanguageCode = languageCode
        activeRemoveFillers = removeFillers
        activeVoiceCommands = voiceCommands

        synchronized(waveformBuffer) {
            for (i in waveformBuffer.indices) {
                waveformBuffer[i] = 0.05f
            }
        }
        synchronized(clausesLock) {
            committedClauses.clear()
            currentLivePreview = ""
            liveInsertedJoinedText = ""
            liveInsertedClauseCount = 0
            liveInsertedCharCount = 0
            liveInsertAbortedForSession = false
        }
        totalCapturedSamples.set(0L)
        totalInferMs.set(0L)
        streamedClauseCount.set(0)
        clausesQueuedCount.set(0)
        sessionPeakRms = 0f
        firstTranscriptionError = null
        modelLoadMs = 0L
        modelBackendForPerf = ""
        listeningStartTimeMs = timeProvider()

        val initiallyWarm = engine.isEngineLoaded()
        modelReadyFlag = initiallyWarm


        // Whisper models are too slow to read a phrase again and again.
        val myLiveWords = if (streamingClausesEnabled &&
            FolderModels.isFolderModelKey(modelKey) &&
            textSink.supportsPendingWords()
        ) {
            LiveWords(
                read = { part -> readPendingWords(part, scriptChoices) },
                show = textSink::showPendingWords,
                nowMs = timeProvider,
                pace = if (guessesLanguage(modelKey)) LiveWords.Pace.MULTILINGUAL else LiveWords.Pace.ENGLISH,
                onTooSlow = { ms ->
                    EqhoDiagnostics.record(
                        tag = "Dictation",
                        message = "Live words off for this dictation: model=$modelKey reading took ${ms}ms",
                        level = DiagnosticLevel.INFO
                    )
                }
            )
        } else {
            null
        }

        val newSegmenter = engine.createStreamingSegmenter(
            sensitivity = vadSensitivity,
            autoStopSilenceMs = vadSilenceTimeoutMs,
            liveClauses = streamingClausesEnabled && !guessesLanguage(modelKey)
        )
        synchronized(segmenterLock) {
            segmenter = newSegmenter
            phraseJoiner = PhraseJoiner()
            speechParts = if (guessesLanguage(modelKey)) SpeechParts() else null
            keepsWholeRecording = !streamingClausesEnabled
            keptSamples = 0
        }

        val myClauseChannel = Channel<SpeechPart>(Channel.UNLIMITED)

        val myLoadDeferred = coroutineScope.async(dispatcher) {
            val loadStart = timeProvider()
            engine.chooseLanguage(languageCode)
            val wasAlreadyLoaded = engine.isEngineLoaded()
            val loadResult: Result<EngineLoadOutcome> = when {
                ensureModelLoadedMeasured != null ->
                    ensureModelLoadedMeasured.invoke(modelPath, modelKey, useGpu)

                ensureModelLoaded != null -> {
                    val unitResult = ensureModelLoaded.invoke(modelPath)
                    if (unitResult.isSuccess) {
                        val elapsed = (timeProvider() - loadStart).coerceAtLeast(0L)
                        val info = runCatching { engine.getEngineInfo() }.getOrNull()
                        Result.success(
                            EngineLoadOutcome(
                                wasWarm = wasAlreadyLoaded,
                                loadMs = if (wasAlreadyLoaded) 0L else (info?.loadMs?.takeIf { it > 0L } ?: elapsed),
                                activeBackend = info?.activeBackend?.takeIf { it.isNotBlank() }
                                    ?: if (useGpu) "Vulkan GPU" else "CPU",
                                gpuActive = info?.gpuActive ?: useGpu
                            )
                        )
                    } else {
                        Result.failure(
                            unitResult.exceptionOrNull()
                                ?: IllegalStateException("Failed to load offline speech engine")
                        )
                    }
                }

                else -> EngineRuntimeManager.ensureLoadedMeasured(
                    modelPath = modelPath,
                    modelKey = modelKey,
                    useGpu = useGpu
                )
            }

            if (sessionRunEpoch != myRunEpoch) {
                return@async loadResult
            }

            if (loadResult.isFailure) {
                synchronized(sessionControlLock) {
                    if (activeListeningEpoch == myListeningEpoch) {
                        activeListeningEpoch++
                    }
                    canStopActiveSession = false
                    autoStopJob?.cancel()
                    autoStopJob = null
                }
                audioCapture.cancel()
                closeSegmenter()
                myClauseChannel.close()
                val rawErr = loadResult.exceptionOrNull()?.message.orEmpty()
                    .removePrefix("detail=")
                    .trim()
                synchronized(uiStateLock) {
                    if (sessionRunEpoch == myRunEpoch) {
                        _uiState.value = DictationUiState.Error(
                            rawErr.ifEmpty { tr("Failed to load offline speech engine") }
                        )
                    }
                }
            } else {
                val outcome = loadResult.getOrThrow()
                modelLoadMs = outcome.loadMs
                modelBackendForPerf = outcome.activeBackend
                modelReadyFlag = true
                synchronized(uiStateLock) {
                    if (activeListeningEpoch == myListeningEpoch) {
                        val current = _uiState.value as? DictationUiState.Listening
                        if (current != null && current.isModelWarming) {
                            _uiState.value = current.copy(isModelWarming = false)
                        }
                    }
                }
            }

            loadResult
        }

        val myWorkerJob = coroutineScope.launch(dispatcher) {
            val loadResult = runCatching { myLoadDeferred.await() }.getOrNull()
            if (sessionRunEpoch != myRunEpoch || loadResult == null || loadResult.isFailure) {
                return@launch
            }

            val liveWordsJob = myLiveWords?.let { words -> launch { words.run() } }

            // Recognition context must stay in the model's original script.
            val rawClauses = mutableListOf<String>()
            for (part in myClauseChannel) {
                if (sessionRunEpoch != myRunEpoch) break
                if (part.pcm16Le.isEmpty()) continue

                val rollingPrompt = buildRollingPrompt(joinClauses(rawClauses))

                val result = engine.transcribe(
                    part = part,
                    language = activeLanguageCode,
                    initialPrompt = rollingPrompt,
                    removeFillers = activeRemoveFillers,
                    voiceCommands = activeVoiceCommands
                )

                if (sessionRunEpoch != myRunEpoch) break

                if (result.isSuccess) {
                    val transcript = result.getOrThrow()
                    totalInferMs.addAndGet(transcript.durationMs.coerceAtLeast(0L))
                    val original = transcript.text.trim()
                    if (original.isEmpty()) {
                        myLiveWords?.onFinalText(asPendingWords(transcript.after, scriptChoices))
                        continue
                    }
                    rawClauses.add(original)
                    val clauseText = xyz.damt.eqho.script.scriptOutput(original, languageCode, scriptChoices)
                    if (clauseText.isNotEmpty()) {
                        val preview: String
                        var liveDeltaToInsert: String? = null
                        var livePrependSpace = false
                        var shouldAttemptLiveInsert = false
                        synchronized(clausesLock) {
                            val previousInserted = liveInsertedJoinedText
                            committedClauses.add(clauseText)
                            streamedClauseCount.incrementAndGet()
                            preview = joinClauses(committedClauses)
                            currentLivePreview = preview

                            if (streamingClausesEnabled &&
                                !liveInsertAbortedForSession &&
                                textSink.supportsLiveStreamingInsert()
                            ) {
                                shouldAttemptLiveInsert = true
                                if (liveInsertedClauseCount == 0) {
                                    liveDeltaToInsert = preview
                                } else if (preview.startsWith(previousInserted)) {
                                    liveDeltaToInsert = preview.removePrefix(previousInserted).trimStart()
                                    livePrependSpace = previousInserted.isNotEmpty() && !previousInserted.last().isWhitespace()
                                }
                            }
                        }

                        // Stream completed speech clauses straight into the focused text box so the
                        // user watches words fill in live instead of waiting until tapping Stop.
                        if (shouldAttemptLiveInsert && !liveDeltaToInsert.isNullOrEmpty() && sessionRunEpoch == myRunEpoch) {
                            val delta = liveDeltaToInsert!!
                            val effectivePrependSpace = if (liveInsertedClauseCount == 0) {
                                val before = runCatching { textSink.textBeforeCursor() }.getOrDefault("")
                                before.isNotEmpty() && !before.last().isWhitespace() && !delta.startsWith(" ")
                            } else {
                                livePrependSpace
                            }
                            val inserted = runCatching {
                                textSink.commitLiveClause(delta, effectivePrependSpace)
                            }.getOrDefault(false)
                            synchronized(clausesLock) {
                                if (inserted) {
                                    liveInsertedJoinedText = preview
                                    liveInsertedClauseCount += 1
                                    liveInsertedCharCount += (if (effectivePrependSpace) 1 else 0) + delta.length
                                } else if (liveInsertedClauseCount == 0) {
                                    // Direct insert isn't supported for this field; defer full commit to Stop.
                                    liveInsertAbortedForSession = true
                                }
                            }
                        }

                        synchronized(uiStateLock) {
                            if (activeListeningEpoch == myListeningEpoch) {
                                val current = _uiState.value as? DictationUiState.Listening
                                if (current != null) {
                                    _uiState.value = current.copy(
                                        livePreviewText = preview,
                                        isModelWarming = !modelReadyFlag
                                    )
                                }
                            }
                        }
                    }
                } else if (firstTranscriptionError == null) {
                    val rawErr = result.exceptionOrNull()?.message.orEmpty()
                        .removePrefix("detail=")
                        .trim()
                    firstTranscriptionError = rawErr.ifEmpty { tr("Transcription failed") }
                }
                myLiveWords?.onFinalText(asPendingWords(result.getOrNull()?.after.orEmpty(), scriptChoices))
            }
            liveWordsJob?.cancel()
            // Words too short to become a phrase never get a final text.
            if (sessionRunEpoch == myRunEpoch) myLiveWords?.discard()
        }

        synchronized(sessionControlLock) {
            if (sessionRunEpoch != myRunEpoch) {
                myClauseChannel.close()
                myWorkerJob.cancel()
                myLoadDeferred.cancel()
                closeSegmenter()
                return
            }
            activeClauseChannel = myClauseChannel
            activeClauseWorkerJob = myWorkerJob
            activeModelLoadDeferred = myLoadDeferred
            activeLiveWords = myLiveWords
            canStopActiveSession = true
        }

        // Zero-wait start: begin audio capture IMMEDIATELY in parallel with model warm/load!
        val started = audioCapture.start(
            onChunk = { chunk ->
                handleAudioChunk(
                    chunk = chunk,
                    listeningEpoch = myListeningEpoch,
                    vadAutoStopEnabled = vadAutoStopEnabled,
                    clauseChannel = myClauseChannel,
                    liveWords = myLiveWords
                )
            },
            onError = { errorMsg ->
                synchronized(sessionControlLock) {
                    if (activeListeningEpoch == myListeningEpoch) {
                        activeListeningEpoch++
                        sessionRunEpoch++
                        canStopActiveSession = false
                        autoStopJob?.cancel()
                        autoStopJob = null
                        myClauseChannel.close()
                        myWorkerJob.cancel()
                        myLoadDeferred.cancel()
                    } else {
                        return@start
                    }
                }
                audioCapture.cancel()
                closeSegmenter()
                myLiveWords?.discard()
                EqhoDiagnostics.record("AudioRecorder", errorMsg, DiagnosticLevel.ERROR)
                synchronized(uiStateLock) {
                    _uiState.value = DictationUiState.Error(tr("Check your microphone and model"))
                }
            }
        )

        if (!started) {
            synchronized(sessionControlLock) {
                if (activeListeningEpoch == myListeningEpoch) {
                    activeListeningEpoch++
                    sessionRunEpoch++
                    canStopActiveSession = false
                    autoStopJob?.cancel()
                    autoStopJob = null
                }
            }
            myClauseChannel.close()
            myWorkerJob.cancel()
            myLoadDeferred.cancel()
            closeSegmenter()
            synchronized(uiStateLock) {
                if (_uiState.value !is DictationUiState.Error) {
                    _uiState.value = DictationUiState.Error(tr("Failed to initialize audio capture"))
                }
            }
            return
        }

        synchronized(uiStateLock) {
            if (activeListeningEpoch == myListeningEpoch) {
                val initialBars = synchronized(waveformBuffer) { waveformBuffer.toList() }
                _uiState.value = DictationUiState.Listening(
                    elapsedMs = 0L,
                    level = 0f,
                    waveformBars = initialBars,
                    livePreviewText = currentLivePreview,
                    isModelWarming = !modelReadyFlag
                )
            }
        }
    }

    /**
     * Without live words the recording is kept until Stop, but the segmenter drops everything after
     * 120 s. So a long one leaves in parts, cut at a pause.
     * Caller must hold [segmenterLock].
     */
    private fun partOfLongRecording(newSamples: Int, silenceMs: Long): ByteArray {
        keptSamples += newSamples
        val atPause = keptSamples >= LONG_RECORDING_SAMPLES && silenceMs >= PhraseJoiner.PAUSE_MS
        if (!atPause && keptSamples < MAX_KEPT_SAMPLES) return ByteArray(0)
        keptSamples = 0
        return segmenter?.flushFinalPcm16Le() ?: ByteArray(0)
    }

    private fun handleAudioChunk(
        chunk: ShortArray,
        listeningEpoch: Long,
        vadAutoStopEnabled: Boolean,
        clauseChannel: Channel<SpeechPart>,
        liveWords: LiveWords?
    ) {
        if (activeListeningEpoch != listeningEpoch) return

        totalCapturedSamples.addAndGet(chunk.size.toLong())
        val pcm16Le = shortArrayToPcm16Le(chunk)
        // Queued under the lock, so a phrase that is ready right at Stop still comes before the rest.
        val chunkResult = synchronized(segmenterLock) {
            if (activeListeningEpoch != listeningEpoch) return
            val result = segmenter?.pushPcm16Le(pcm16Le) ?: return
            val parts = speechParts
            val finished: SpeechPart?
            if (parts != null) {
                val added = parts.add(pcm16Le, result.rms, result.isSpeech, result.silenceMs)
                finished = added.finished
                liveWords?.onAudio(added.sound, result.isSpeech, finished != null, added.unfinished)
            } else {
                val phrase = if (keepsWholeRecording) {
                    partOfLongRecording(chunk.size, result.silenceMs)
                } else {
                    phraseJoiner.add(result.readyClausePcm16Le, result.silenceMs)
                }
                finished = if (phrase.isEmpty()) null else SpeechPart(phrase)
                liveWords?.onAudio(pcm16Le, result.isSpeech, phraseEnded = finished != null)
            }
            if (finished != null) {
                clausesQueuedCount.incrementAndGet()
                clauseChannel.trySend(finished)
            }
            result
        }

        if (chunkResult.rms > sessionPeakRms) {
            sessionPeakRms = chunkResult.rms
        }

        val clampedLevel = chunkResult.level.coerceIn(0.05f, 1.0f)
        val barsCopy: List<Float>
        synchronized(waveformBuffer) {
            waveformBuffer.removeAt(0)
            waveformBuffer.add(clampedLevel)
            barsCopy = waveformBuffer.toList()
        }

        val elapsedMs = (timeProvider() - listeningStartTimeMs).coerceAtLeast(0L)
        synchronized(uiStateLock) {
            if (activeListeningEpoch == listeningEpoch) {
                _uiState.value = DictationUiState.Listening(
                    elapsedMs = elapsedMs,
                    level = chunkResult.level,
                    waveformBars = barsCopy,
                    livePreviewText = currentLivePreview,
                    isModelWarming = !modelReadyFlag,
                    voiceLoud = chunkResult.loud,
                    voiceTone = chunkResult.tone
                )
            }
        }

        if (vadAutoStopEnabled && chunkResult.shouldAutoStop && activeListeningEpoch == listeningEpoch) {
            synchronized(sessionControlLock) {
                if (activeListeningEpoch == listeningEpoch &&
                    canStopActiveSession &&
                    (autoStopJob == null || autoStopJob?.isCompleted == true)
                ) {
                    autoStopJob = coroutineScope.launch(dispatcher) {
                        stopAndTranscribe()
                    }
                }
            }
        }
    }

    private fun readPendingWords(part: SpeechPart, scriptChoices: Map<String, String>): String {
        val spoken = engine.transcribe(
            part = part,
            language = activeLanguageCode,
            initialPrompt = "",
            removeFillers = activeRemoveFillers,
            voiceCommands = activeVoiceCommands
        ).getOrNull()?.text.orEmpty()
        return asPendingWords(spoken, scriptChoices)
    }

    /** Words without a final text as they would land in the field, or "" when they add nothing yet. */
    private fun asPendingWords(words: String, scriptChoices: Map<String, String>): String {
        val spoken = words.trim()
        if (spoken.isEmpty()) return ""
        val text = xyz.damt.eqho.script.scriptOutput(spoken, activeLanguageCode, scriptChoices)

        val inserted: String
        val joined: String
        synchronized(clausesLock) {
            inserted = liveInsertedJoinedText
            joined = joinClauses(committedClauses + text)
        }
        if (!joined.startsWith(inserted)) return ""
        // The model closes every reading with a full stop; mid-phrase it would only flicker.
        val pending = joined.removePrefix(inserted).trim().trimEnd('.', ',')
        if (pending.isEmpty()) return ""
        val before = inserted.ifEmpty { runCatching { textSink.textBeforeCursor() }.getOrDefault("") }
        return if (before.isNotEmpty() && !before.last().isWhitespace()) " $pending" else pending
    }

    fun stopAndTranscribe() {
        val myRunEpoch: Long
        val stopTs: Long
        val myChannel: Channel<SpeechPart>?
        val myWorkerJob: Job?
        val myLoadDeferred: Deferred<Result<EngineLoadOutcome>>?

        synchronized(sessionControlLock) {
            if (!canStopActiveSession) return
            canStopActiveSession = false
            activeListeningEpoch++
            myRunEpoch = sessionRunEpoch
            stopTs = timeProvider()
            autoStopJob?.cancel()
            autoStopJob = null
            myChannel = activeClauseChannel
            myWorkerJob = activeClauseWorkerJob
            myLoadDeferred = activeModelLoadDeferred
            activeLiveWords?.close()
        }

        // Stop audio capture immediately so the green mic indicator shuts off right away!
        val stoppedSamples = audioCapture.stop()

        var tail = synchronized(segmenterLock) {
            val flushed = runCatching { segmenter?.flushFinalPcm16Le() }.getOrNull() ?: ByteArray(0)
            runCatching { segmenter?.close() }
            segmenter = null
            val parts = speechParts
            if (parts != null) parts.unfinished() else SpeechPart(phraseJoiner.flush() + flushed)
        }

        // Compatibility & short-utterance guard:
        // 1. Unit tests may supply samples only via stop() without onChunk.
        // 2. Very short 1-word utterances (< 400 ms) can fall below PhraseSegmenter's
        //    MIN_PHRASE_DURATION_S when live clauses are enabled; fall back to transcribing
        //    the captured PCM buffer (>= 150 ms / 2400 samples) so short words aren't lost.
        if (totalCapturedSamples.get() == 0L && stoppedSamples.isNotEmpty()) {
            totalCapturedSamples.set(stoppedSamples.size.toLong())
            tail = SpeechPart(shortArrayToPcm16Le(stoppedSamples))
        } else if ((tail == null || tail.pcm16Le.isEmpty()) &&
            clausesQueuedCount.get() == 0 &&
            stoppedSamples.size >= 2_400
        ) {
            tail = SpeechPart(shortArrayToPcm16Le(stoppedSamples))
        }

        if (tail != null && tail.pcm16Le.isNotEmpty()) {
            clausesQueuedCount.incrementAndGet()
            myChannel?.trySend(tail)
        }
        myChannel?.close()

        synchronized(uiStateLock) {
            if (sessionRunEpoch == myRunEpoch) {
                _uiState.value = DictationUiState.Transcribing
            }
        }

        coroutineScope.launch(dispatcher) {
            myWorkerJob?.join()
            val loadRes = runCatching { myLoadDeferred?.await() }.getOrNull()

            // Stale-result protection if user cancelled mid-transcription or started a new session
            if (sessionRunEpoch != myRunEpoch) {
                return@launch
            }

            if (loadRes?.isFailure == true) {
                synchronized(uiStateLock) {
                    if (sessionRunEpoch == myRunEpoch && _uiState.value !is DictationUiState.Error) {
                        val rawErr = loadRes.exceptionOrNull()?.message.orEmpty()
                            .removePrefix("detail=")
                            .trim()
                        _uiState.value = DictationUiState.Error(
                            rawErr.ifEmpty { tr("Failed to load offline speech engine") }
                        )
                    }
                }
                return@launch
            }

            val rawText = synchronized(clausesLock) { joinClauses(committedClauses) }.trim()
            if (rawText.isEmpty() && firstTranscriptionError != null) {
                EqhoDiagnostics.record(
                    tag = "Dictation",
                    message = "model=$activeModelKey lang=$activeLanguageCode samples=${totalCapturedSamples.get()} " +
                        "peakRms=${"%.4f".format(java.util.Locale.US, sessionPeakRms)} error=$firstTranscriptionError",
                    level = DiagnosticLevel.ERROR
                )
                synchronized(uiStateLock) {
                    if (sessionRunEpoch == myRunEpoch) {
                        _uiState.value = DictationUiState.Error(firstTranscriptionError!!)
                    }
                }
                return@launch
            }

            if (rawText.isEmpty()) {
                val durMs = (totalCapturedSamples.get() * 1000L) / 16000L
                EqhoDiagnostics.record(
                    tag = "Dictation",
                    message = "Empty transcript: model=$activeModelKey lang=$activeLanguageCode audio=${durMs}ms " +
                        "peakRms=${"%.4f".format(java.util.Locale.US, sessionPeakRms)} queuedClauses=${clausesQueuedCount.get()}",
                    level = DiagnosticLevel.WARN
                )
                synchronized(uiStateLock) {
                    if (sessionRunEpoch == myRunEpoch) {
                        _uiState.value = DictationUiState.Idle
                    }
                }
                return@launch
            }

            val finalTs = timeProvider()
            val stopToFinalMs = (finalTs - stopTs).coerceAtLeast(0L)
            val audioDurationMs = (totalCapturedSamples.get() * 1000L) / 16000L
            val inferMs = totalInferMs.get().coerceAtLeast(0L)
            val rtf = if (audioDurationMs > 0L) inferMs.toFloat() / audioDurationMs.toFloat() else 0f
            val memSnapshot = runCatching { engine.getProcessMemoryMb() }
                .getOrDefault(ProcessMemorySnapshot(0L, 0L))
            val effectiveBackend = modelBackendForPerf.ifBlank {
                runCatching { engine.getEngineInfo()?.activeBackend }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: EngineRuntimeManager.telemetry.value.activeBackend
            }

            val perfMetrics = DictationPerfMetrics(
                modelKey = activeModelKey,
                activeBackend = effectiveBackend,
                modelLoadMs = modelLoadMs,
                stopToFinalMs = stopToFinalMs,
                totalInferMs = inferMs,
                audioDurationMs = audioDurationMs,
                rtf = rtf,
                streamedClauseCount = streamedClauseCount.get(),
                peakRssMb = maxOf(memSnapshot.peakRssMb, memSnapshot.rssMb),
                timestampMs = finalTs
            )

            val alreadyInsertedJoined: String
            val alreadyInsertedChars: Int
            synchronized(clausesLock) {
                alreadyInsertedJoined = liveInsertedJoinedText
                alreadyInsertedChars = liveInsertedCharCount
            }

            val commitSuccess: Boolean
            val sinkLabel: String
            val historyTextToRecord: String
            val undoCharCount: Int

            if (alreadyInsertedJoined.isNotEmpty() && rawText == alreadyInsertedJoined) {
                // Every clause (including final tail) was already streamed live into the text field.
                commitSuccess = true
                sinkLabel = "live_streamed"
                historyTextToRecord = rawText
                undoCharCount = alreadyInsertedChars
            } else if (alreadyInsertedJoined.isNotEmpty() && rawText.startsWith(alreadyInsertedJoined)) {
                // Earlier clauses streamed live; commit only the remaining unsent tail cleanly.
                val remainingTail = rawText.removePrefix(alreadyInsertedJoined).trimStart()
                if (remainingTail.isEmpty()) {
                    commitSuccess = true
                    sinkLabel = "live_streamed"
                    historyTextToRecord = rawText
                    undoCharCount = alreadyInsertedChars
                } else {
                    val tailNeedsSpace = !alreadyInsertedJoined.last().isWhitespace()
                    val tailDirectOk = if (textSink.supportsLiveStreamingInsert()) {
                        runCatching { textSink.commitLiveClause(remainingTail, tailNeedsSpace) }.getOrDefault(false)
                    } else {
                        false
                    }
                    if (tailDirectOk) {
                        commitSuccess = true
                        sinkLabel = "live_streamed"
                        historyTextToRecord = rawText
                        undoCharCount = alreadyInsertedChars + (if (tailNeedsSpace) 1 else 0) + remainingTail.length
                    } else {
                        val tailWithSpace = if (tailNeedsSpace) " $remainingTail" else remainingTail
                        commitSuccess = textSink.commitText(tailWithSpace)
                        sinkLabel = if (commitSuccess) "live_plus_tail" else "clipboard_recovery"
                        historyTextToRecord = rawText
                        undoCharCount = alreadyInsertedChars + tailWithSpace.length
                    }
                }
            } else {
                // Standard single-shot commit (context-aware leading space)
                val beforeCursor = textSink.textBeforeCursor()
                val textToCommit = if (beforeCursor.isNotEmpty() &&
                    !beforeCursor.last().isWhitespace() &&
                    !rawText.startsWith(" ")
                ) {
                    " $rawText"
                } else {
                    rawText
                }
                commitSuccess = textSink.commitText(textToCommit)
                sinkLabel = if (commitSuccess) "committed" else "clipboard_recovery"
                historyTextToRecord = textToCommit
                undoCharCount = textToCommit.length
            }

            onPerfRecorded?.invoke(perfMetrics)
            EqhoDiagnostics.record(
                tag = "Dictation",
                message = "model=$activeModelKey lang=$activeLanguageCode backend=$effectiveBackend audio=${audioDurationMs}ms " +
                    "peakRms=${"%.4f".format(java.util.Locale.US, sessionPeakRms)} load=${modelLoadMs}ms " +
                    "stopToText=${stopToFinalMs}ms infer=${inferMs}ms rtf=${"%.2f".format(java.util.Locale.US, rtf)}x " +
                    "clauses=${perfMetrics.streamedClauseCount} chars=${historyTextToRecord.length} " +
                    "sink=$sinkLabel"
            )

            if (!commitSuccess) {
                textSink.copyToClipboard(historyTextToRecord)
                synchronized(uiStateLock) {
                    if (sessionRunEpoch == myRunEpoch) {
                        _uiState.value = DictationUiState.RecoveryCopied(historyTextToRecord)
                    }
                }
                onTranscriptCommitted?.invoke(
                    historyTextToRecord,
                    audioDurationMs,
                    activeModelKey,
                    activeLanguageCode,
                    true
                )
            } else {
                lastCommittedLength = undoCharCount
                _canUndo.value = true
                synchronized(uiStateLock) {
                    if (sessionRunEpoch == myRunEpoch) {
                        _uiState.value = DictationUiState.Idle
                    }
                }
                onTranscriptCommitted?.invoke(
                    historyTextToRecord,
                    audioDurationMs,
                    activeModelKey,
                    activeLanguageCode,
                    false
                )
            }
        }
    }

    fun cancelListening() {
        synchronized(sessionControlLock) {
            canStopActiveSession = false
            activeListeningEpoch++
            sessionRunEpoch++
            autoStopJob?.cancel()
            autoStopJob = null
            activeClauseChannel?.close()
            activeClauseChannel = null
            activeClauseWorkerJob?.cancel()
            activeClauseWorkerJob = null
            activeModelLoadDeferred?.cancel()
            activeModelLoadDeferred = null
            activeLiveWords?.discard()
            activeLiveWords = null
        }
        closeSegmenter()
        audioCapture.cancel()
        synchronized(uiStateLock) {
            _uiState.value = DictationUiState.Idle
        }
    }

    fun resetUndoState() {
        lastCommittedLength = 0
        _canUndo.value = false
    }

    fun undoLastInsert(): Boolean {
        if (lastCommittedLength > 0) {
            val lengthToDelete = lastCommittedLength
            lastCommittedLength = 0
            _canUndo.value = false
            return textSink.deleteLastCommitted(lengthToDelete)
        }
        return false
    }

    fun dismissNotice() {
        synchronized(uiStateLock) {
            if (_uiState.value is DictationUiState.RecoveryCopied ||
                _uiState.value is DictationUiState.Error ||
                _uiState.value is DictationUiState.NeedsSetup
            ) {
                _uiState.value = DictationUiState.Idle
            }
        }
    }
}
