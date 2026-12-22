package xyz.damt.eqho.ime

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.damt.eqho.data.NativeInitCrashGuard
import xyz.damt.eqho.data.onnxModelDir
import xyz.damt.eqho.data.resolvedModelFile
import xyz.damt.eqho.diagnostics.DiagnosticLevel
import xyz.damt.eqho.diagnostics.EqhoDiagnostics
import xyz.damt.eqho.engine.EqhoEngineFactory
import xyz.damt.eqho.engine.EqhoNativeEngine
import xyz.damt.eqho.engine.ProcessMemorySnapshot
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.models.UsableModelPath
import xyz.damt.eqho.ui.recommendedModelKeyForLanguage
import xyz.damt.eqho.ui.resolveDictationModelKeyForLanguage
import java.io.File

data class DictationPerfMetrics(
    val modelKey: String,
    val activeBackend: String,
    val modelLoadMs: Long,
    val stopToFinalMs: Long,
    val totalInferMs: Long,
    val audioDurationMs: Long,
    val rtf: Float,
    val streamedClauseCount: Int,
    val peakRssMb: Long,
    val timestampMs: Long
)

data class EngineRuntimeTelemetry(
    val isWarm: Boolean = false,
    val isWarming: Boolean = false,
    val loadedModelKey: String = "",
    val activeBackend: String = "Standby",
    val cpuVariant: String = "",
    val gpuActive: Boolean = false,
    val lastLoadMs: Long = 0L,
    val rssMb: Long = 0L,
    val peakRssMb: Long = 0L,
    val lastPerf: DictationPerfMetrics? = null,
    val lastError: String? = null
)

data class EngineLoadOutcome(
    val wasWarm: Boolean,
    val loadMs: Long,
    val activeBackend: String,
    val gpuActive: Boolean
)

object EngineRuntimeManager {

    private const val MIN_PREWARM_AVAIL_MEM_BYTES = 300L * 1024L * 1024L

    private val mutex = Mutex()
    private val backgroundErrorHandler = CoroutineExceptionHandler { _, throwable ->
        _telemetry.update { prev ->
            prev.copy(
                isWarming = false,
                lastError = throwable.message?.takeIf { it.isNotBlank() }
                    ?: "Background engine warm-up failed (${throwable.javaClass.simpleName})"
            )
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + backgroundErrorHandler)

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var autoPrewarmSuppressed: Boolean = false
    private var initializedNativeLibDir: String? = null

    var engine: EqhoNativeEngine = EqhoEngineFactory.create()
    var loadedModelPath: String? = null
        private set
    var loadedUseGpu: Boolean? = null
        private set

    private val _telemetry = MutableStateFlow(EngineRuntimeTelemetry())
    val telemetry: StateFlow<EngineRuntimeTelemetry> = _telemetry.asStateFlow()

    private var idleUnloadJob: Job? = null
    private var prewarmJob: Job? = null

    fun bindAppContext(context: Context) {
        appContext = context.applicationContext
    }

    fun reportDiagnosticNotice(message: String, suppressAutoPrewarm: Boolean = false) {
        if (suppressAutoPrewarm) {
            autoPrewarmSuppressed = true
        }
        if (message.isBlank()) return
        _telemetry.update { it.copy(lastError = message) }
    }

    fun clearDiagnosticNotice() {
        _telemetry.update { it.copy(lastError = null) }
    }

    /**
     * Bind the singleton runtime to Android's nativeLibraryDir so whisper.cpp / ggml shared
     * libraries resolve reliably across IME and Companion Activity lifecycles.
     */
    @Synchronized
    fun initialize(nativeLibDir: String) {
        if (nativeLibDir.isBlank() || initializedNativeLibDir == nativeLibDir) return
        initializedNativeLibDir = nativeLibDir
        loadedModelPath = null
        loadedUseGpu = null
        engine = EqhoEngineFactory.create(nativeLibDir)
    }

    /**
     * Resolve active model key and absolute model path from user settings + device RAM.
     * Whisper models resolve to their ggml file; sherpa-onnx models resolve to their
     * model directory (`filesDir/models/onnx/<key>/`), which [xyz.damt.eqho.engine.RoutingEqhoEngine]
     * routes to the sherpa engine.
     */
    fun resolveActiveModelPath(
        context: Context,
        activeModelKey: String,
        deviceRamMb: Long
    ): Pair<String, String> {
        val effectiveKey = activeModelKey.ifBlank { engine.recommendedModelKey(deviceRamMb) }
        if (SherpaOnnxCatalog.isSherpaModelKey(effectiveKey)) {
            val modelDir = onnxModelDir(context, effectiveKey)
            return effectiveKey to modelDir.absolutePath
        }
        val ggmlFilename = engine.resolveModelFilename(
            modelKey = effectiveKey,
            deviceRamMb = deviceRamMb
        )
        val modelFile = resolvedModelFile(context, ggmlFilename)
        return effectiveKey to modelFile.absolutePath
    }

    /**
     * Language-aware model resolution for live dictation (keyboard & floating button).
     * Never returns an English-only model path when [languageCode] is non-English; returns
     * `(recommendedKey, null)` when no compatible model is installed on disk so
     * [DictationSessionController] cleanly prompts `SetupRequirement.MODEL_MISSING`.
     */
    fun resolveDictationModelForLanguage(
        context: Context,
        activeModelKey: String,
        languageCode: String,
        deviceRamMb: Long
    ): Pair<String, String?> {
        val models = engine.listMobileModels(deviceRamMb)
        val availableKeys = models.map { it.key }
        val candidateKeys = buildList {
            addAll(availableKeys)
            val trimmedActive = activeModelKey.trim()
            if (trimmedActive.isNotEmpty() &&
                availableKeys.none { it.equals(trimmedActive, ignoreCase = true) }
            ) {
                add(trimmedActive)
            }
        }
        val installedKeys = candidateKeys.filter { key ->
            val (_, path) = resolveActiveModelPath(
                context = context,
                activeModelKey = key,
                deviceRamMb = deviceRamMb
            )
            UsableModelPath.isUsable(path)
        }
        val chosenKey = resolveDictationModelKeyForLanguage(
            languageCode = languageCode,
            activeModelKey = activeModelKey,
            availableModelKeys = availableKeys,
            installedModelKeys = installedKeys,
            deviceRamMb = deviceRamMb
        )
        if (chosenKey != null) {
            return resolveActiveModelPath(
                context = context,
                activeModelKey = chosenKey,
                deviceRamMb = deviceRamMb
            )
        }
        val fallbackKey = recommendedModelKeyForLanguage(
            languageCode = languageCode,
            deviceRamMb = deviceRamMb,
            availableModelKeys = availableKeys
        )
        return fallbackKey to null
    }

    /**
     * Ensure the specified model is loaded in the native Whisper engine.
     * Reuses the current loaded model if path + GPU mode match and engine reports loaded.
     * Mutex serialized to prevent concurrent double-loads.
     */
    suspend fun ensureLoaded(
        modelPath: String,
        threads: Int = 0,
        useGpu: Boolean = true
    ): Result<Unit> = ensureLoadedMeasured(
        modelPath = modelPath,
        modelKey = "",
        threads = threads,
        useGpu = useGpu
    ).map { Unit }

    /**
     * Ensure the specified model is loaded with exact backend and cold/warm load timing telemetry.
     */
    suspend fun ensureLoadedMeasured(
        modelPath: String,
        modelKey: String = "",
        threads: Int = 0,
        useGpu: Boolean = true
    ): Result<EngineLoadOutcome> = mutex.withLock {
        cancelIdleUnload()

        if (loadedModelPath == modelPath && loadedUseGpu == useGpu && engine.isEngineLoaded()) {
            val info = runCatching { engine.getEngineInfo() }.getOrNull()
            val mem = runCatching { engine.getProcessMemoryMb() }
                .getOrDefault(ProcessMemorySnapshot(0L, 0L))
            val prevState = _telemetry.value
            val backend = info?.activeBackend?.takeIf { it.isNotBlank() }
                ?: prevState.activeBackend.takeIf { it.isNotBlank() && it != "Standby" }
                ?: if (useGpu) "Vulkan GPU" else "CPU"
            val gpuActive = info?.gpuActive ?: prevState.gpuActive
            _telemetry.update { prev ->
                prev.copy(
                    isWarm = true,
                    isWarming = false,
                    loadedModelKey = modelKey.ifBlank { prev.loadedModelKey },
                    activeBackend = backend,
                    cpuVariant = info?.cpuVariant?.takeIf { it.isNotBlank() } ?: prev.cpuVariant,
                    gpuActive = gpuActive,
                    rssMb = if (mem.rssMb > 0L) mem.rssMb else prev.rssMb,
                    peakRssMb = maxOf(prev.peakRssMb, mem.peakRssMb)
                )
            }
            return Result.success(
                EngineLoadOutcome(
                    wasWarm = true,
                    loadMs = 0L,
                    activeBackend = backend,
                    gpuActive = gpuActive
                )
            )
        }

        _telemetry.update { it.copy(isWarming = true) }

        if (engine.isEngineLoaded()) {
            engine.unloadEngine()
        }
        loadedModelPath = null
        loadedUseGpu = null

        val wallStartMs = System.currentTimeMillis()
        val modelSizeMb = File(modelPath).let { target ->
            when {
                target.isFile -> target.length() / (1024L * 1024L)
                target.isDirectory -> (target.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L) /
                    (1024L * 1024L)
                else -> -1L
            }
        }
        EqhoDiagnostics.record(
            tag = "Engine",
            message = "Loading model=${modelKey.ifBlank { File(modelPath).name }} (${modelSizeMb}MB) useGpu=$useGpu"
        )
        NativeInitCrashGuard.markStarted(appContext, useGpu, modelKey)
        val initResult = try {
            engine.initEngineEx(modelPath = modelPath, threads = threads, useGpu = useGpu)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            NativeInitCrashGuard.markFinished(appContext)
        }

        if (initResult.isFailure || !engine.isEngineLoaded()) {
            val error = initResult.exceptionOrNull()
                ?: IllegalStateException("Failed to initialize Whisper engine with model at $modelPath")
            val mem = runCatching { engine.getProcessMemoryMb() }
                .getOrDefault(ProcessMemorySnapshot(0L, 0L))
            EqhoDiagnostics.record(
                tag = "Engine",
                message = "Load FAILED model=${modelKey.ifBlank { File(modelPath).name }} useGpu=$useGpu err=${error.message}",
                level = DiagnosticLevel.ERROR
            )
            _telemetry.update { prev ->
                prev.copy(
                    isWarm = false,
                    isWarming = false,
                    loadedModelKey = "",
                    activeBackend = "Standby",
                    cpuVariant = "",
                    gpuActive = false,
                    rssMb = mem.rssMb,
                    peakRssMb = maxOf(prev.peakRssMb, mem.peakRssMb),
                    lastError = error.message?.takeIf { it.isNotBlank() }
                        ?: "Failed to load speech model"
                )
            }
            return Result.failure(error)
        }

        val info = initResult.getOrThrow()
        val wallElapsedMs = (System.currentTimeMillis() - wallStartMs).coerceAtLeast(0L)
        val effectiveLoadMs = if (info.loadMs > 0L) info.loadMs else wallElapsedMs
        val mem = runCatching { engine.getProcessMemoryMb() }
            .getOrDefault(ProcessMemorySnapshot(info.rssMb, info.rssMb))
        val effectiveRss = if (mem.rssMb > 0L) mem.rssMb else info.rssMb
        val effectivePeak = maxOf(_telemetry.value.peakRssMb, mem.peakRssMb, effectiveRss)
        val backend = info.activeBackend.ifBlank { if (info.gpuActive) "Vulkan GPU" else "CPU" }
        val effectiveKey = modelKey.ifBlank { File(modelPath).nameWithoutExtension }

        loadedModelPath = modelPath
        loadedUseGpu = useGpu
        autoPrewarmSuppressed = false
        EqhoDiagnostics.record(
            tag = "Engine",
            message = "Loaded model=$effectiveKey backend=$backend cpuVariant=${info.cpuVariant.ifBlank { "-" }} " +
                "gpuActive=${info.gpuActive} load=${effectiveLoadMs}ms rss=${effectiveRss}MB"
        )

        _telemetry.update { prev ->
            prev.copy(
                isWarm = true,
                isWarming = false,
                loadedModelKey = effectiveKey,
                activeBackend = backend,
                cpuVariant = info.cpuVariant,
                gpuActive = info.gpuActive,
                lastLoadMs = effectiveLoadMs,
                rssMb = effectiveRss,
                peakRssMb = effectivePeak,
                lastError = null
            )
        }

        return Result.success(
            EngineLoadOutcome(
                wasWarm = false,
                loadMs = effectiveLoadMs,
                activeBackend = backend,
                gpuActive = info.gpuActive
            )
        )
    }

    /**
     * Proactively warm up the installed model in the background when system memory is healthy.
     * Skips cleanly when the resolved model path is not usable (missing file, or an
     * unverified/partial sherpa model directory) or when Android reports low memory / < 300 MB free.
     */
    fun prewarmAsync(
        context: Context,
        modelPath: String,
        modelKey: String,
        useGpu: Boolean,
        userInitiated: Boolean = false
    ) {
        bindAppContext(context)
        if (!userInitiated && autoPrewarmSuppressed) return
        if (!UsableModelPath.isUsable(modelPath)) return

        val actManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (actManager != null) {
            val memInfo = ActivityManager.MemoryInfo()
            actManager.getMemoryInfo(memInfo)
            if (memInfo.lowMemory || memInfo.availMem < MIN_PREWARM_AVAIL_MEM_BYTES) {
                return
            }
        }

        cancelIdleUnload()
        if (loadedModelPath == modelPath && loadedUseGpu == useGpu && engine.isEngineLoaded()) {
            return
        }

        if (prewarmJob?.isActive == true && _telemetry.value.isWarming) {
            // Avoid stacking duplicate launches when an equivalent load is already coalesced by mutex
            return
        }

        prewarmJob = scope.launch(Dispatchers.Default) {
            ensureLoadedMeasured(
                modelPath = modelPath,
                modelKey = modelKey,
                threads = 0,
                useGpu = useGpu
            )
        }
    }

    /**
     * Convenience wrapper resolving the active model path from settings and device RAM before pre-warming.
     */
    fun prewarmActiveModelAsync(
        context: Context,
        activeModelKey: String,
        deviceRamMb: Long,
        useGpu: Boolean,
        userInitiated: Boolean = false
    ) {
        val (resolvedKey, modelPath) = resolveActiveModelPath(
            context = context,
            activeModelKey = activeModelKey,
            deviceRamMb = deviceRamMb
        )
        prewarmAsync(
            context = context,
            modelPath = modelPath,
            modelKey = resolvedKey,
            useGpu = useGpu,
            userInitiated = userInitiated
        )
    }

    /**
     * Record end-to-end dictation timing & RAM metrics and refresh live RSS telemetry.
     */
    fun recordDictationPerf(metrics: DictationPerfMetrics) {
        val mem = runCatching { engine.getProcessMemoryMb() }
            .getOrDefault(ProcessMemorySnapshot(0L, 0L))
        _telemetry.update { prev ->
            val effectiveRss = if (mem.rssMb > 0L) mem.rssMb else prev.rssMb
            val effectivePeak = maxOf(prev.peakRssMb, mem.peakRssMb, metrics.peakRssMb, effectiveRss)
            prev.copy(
                rssMb = effectiveRss,
                peakRssMb = effectivePeak,
                lastPerf = metrics.copy(peakRssMb = maxOf(metrics.peakRssMb, effectivePeak))
            )
        }
    }

    /**
     * Schedule an idle unload timer (e.g. when keyboard hides).
     * If the keyboard is shown or dictation begins before the timer expires,
     * [cancelIdleUnload] will cancel it.
     */
    fun scheduleIdleUnload(
        idleMinutes: Int,
        dispatcher: CoroutineDispatcher = Dispatchers.Default
    ) {
        cancelIdleUnload()
        val clampedMinutes = idleMinutes.coerceIn(1, 30)

        idleUnloadJob = scope.launch(dispatcher) {
            delay(clampedMinutes * 60_000L)
            unloadNow()
        }
    }

    /**
     * Cancel any scheduled idle unload timer.
     */
    fun cancelIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
    }

    /**
     * Immediately unload the Whisper engine context.
     */
    fun unloadNow() {
        cancelIdleUnload()
        prewarmJob?.cancel()
        prewarmJob = null
        if (engine.isEngineLoaded()) {
            engine.unloadEngine()
        }
        loadedModelPath = null
        loadedUseGpu = null
        val mem = runCatching { engine.getProcessMemoryMb() }
            .getOrDefault(ProcessMemorySnapshot(0L, 0L))
        _telemetry.update { prev ->
            prev.copy(
                isWarm = false,
                isWarming = false,
                loadedModelKey = "",
                activeBackend = "Standby",
                cpuVariant = "",
                gpuActive = false,
                rssMb = mem.rssMb,
                peakRssMb = maxOf(prev.peakRssMb, mem.peakRssMb)
            )
        }
    }

    /**
     * Responds to system trim memory callbacks.
     * Unloads Whisper context ONLY on genuine memory pressure so backgrounding MainActivity
     * (TRIM_MEMORY_UI_HIDDEN = 20) keeps the model warm for Gboard + Floating Pill / IME.
     */
    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        val shouldUnload = when (level) {
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,       // 10
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,  // 15
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,        // 40
            ComponentCallbacks2.TRIM_MEMORY_MODERATE,          // 60
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> true   // 80
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,         // 20
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> false // 5
            else -> level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        }

        if (shouldUnload) {
            unloadNow()
        }
    }
}
