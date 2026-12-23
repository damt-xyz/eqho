package xyz.damt.eqho.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import dalvik.system.BaseDexClassLoader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.modelsDir
import xyz.damt.eqho.data.onnxModelDir
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.ime.EngineRuntimeManager
import xyz.damt.eqho.models.SherpaModelFiles
import xyz.damt.eqho.overlay.EqhoOverlayService
import xyz.damt.eqho.ui.readSystemReadiness
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

enum class DiagnosticLevel {
    INFO,
    WARN,
    ERROR
}

data class DiagnosticEvent(
    val timestampMs: Long,
    val level: DiagnosticLevel,
    val tag: String,
    val message: String
)

data class AudioSignalAnalysis(
    val sampleCount: Int,
    val durationMs: Long,
    val peakAbs: Int,
    val peakPercent: Float,
    val avgRms: Float,
    val peakBlockRms: Float,
    val dcOffset: Float,
    val clippedPercent: Float,
    val speechFramePercent: Float,
    val verdict: String
)

data class VoiceSelfTestResult(
    val timestampMs: Long,
    val modelKey: String,
    val languageCode: String,
    val activeBackend: String,
    val loadMs: Long,
    val inferMs: Long,
    val rtf: Float,
    val audio: AudioSignalAnalysis,
    val transcribedText: String,
    val errorMessage: String? = null
)

data class NativeLibraryProbeEntry(
    val name: String,
    val resolvedPath: String?
)

/**
 * Pure-Kotlin PCM16 audio signal analyzer used by the in-app 3s Voice Self-Test and
 * dictation diagnostics to pinpoint quiet mics, clipping, silence, or dropped audio.
 */
fun analyzePcm16Signal(samples: ShortArray, sampleRateHz: Int = 16_000): AudioSignalAnalysis {
    if (samples.isEmpty()) {
        return AudioSignalAnalysis(
            sampleCount = 0,
            durationMs = 0L,
            peakAbs = 0,
            peakPercent = 0f,
            avgRms = 0f,
            peakBlockRms = 0f,
            dcOffset = 0f,
            clippedPercent = 0f,
            speechFramePercent = 0f,
            verdict = "Zero audio captured: check microphone permission or active call/recorder"
        )
    }

    val durationMs = (samples.size.toLong() * 1000L) / sampleRateHz.coerceAtLeast(1)
    var peakAbs = 0
    var sumSigned = 0.0
    var sumSq = 0.0
    var clippedCount = 0

    for (sample in samples) {
        val v = sample.toInt()
        val a = abs(v)
        if (a > peakAbs) peakAbs = a
        if (a >= 32_700) clippedCount++
        val f = v / 32768.0
        sumSigned += f
        sumSq += f * f
    }

    val n = samples.size.toDouble()
    val avgRms = sqrt(sumSq / n).toFloat()
    val dcOffset = (sumSigned / n).toFloat()
    val peakPercent = (peakAbs / 32767f * 100f).coerceIn(0f, 100f)
    val clippedPercent = (clippedCount.toFloat() / samples.size.toFloat() * 100f).coerceIn(0f, 100f)

    // 50 ms blocks matching AndroidPcm16AudioRecorder + eqho-core NEAR_SILENCE gate (0.0045 RMS)
    val blockSamples = (sampleRateHz / 20).coerceAtLeast(1)
    var totalBlocks = 0
    var speechBlocks = 0
    var peakBlockRms = 0f
    var offset = 0
    while (offset < samples.size) {
        val end = minOf(offset + blockSamples, samples.size)
        var blockSumSq = 0.0
        for (i in offset until end) {
            val f = samples[i].toDouble() / 32768.0
            blockSumSq += f * f
        }
        val blockRms = sqrt(blockSumSq / (end - offset).toDouble()).toFloat()
        if (blockRms > peakBlockRms) peakBlockRms = blockRms
        if (blockRms >= 0.0045f) speechBlocks++
        totalBlocks++
        offset = end
    }

    val speechFramePercent = if (totalBlocks > 0) {
        (speechBlocks.toFloat() / totalBlocks.toFloat() * 100f).coerceIn(0f, 100f)
    } else {
        0f
    }

    val verdict = when {
        peakAbs == 0 -> "Zero audio captured: microphone returned flat digital silence"
        peakBlockRms < 0.0045f -> "Below VAD speech floor (peak RMS ${"%.4f".format(Locale.US, peakBlockRms)}): mic very quiet or muted"
        clippedPercent >= 2.0f -> "Heavy clipping (${"%.1f".format(Locale.US, clippedPercent)}%): move slightly further from mic"
        speechFramePercent < 8.0f -> "Very brief speech detected (${"%.0f".format(Locale.US, speechFramePercent)}% active frames)"
        peakBlockRms < 0.015f -> "Quiet voice signal (peak ${"%.1f".format(Locale.US, peakPercent)}%): usable, speak closer for best accuracy"
        else -> "Good voice signal (peak ${"%.1f".format(Locale.US, peakPercent)}%)"
    }

    return AudioSignalAnalysis(
        sampleCount = samples.size,
        durationMs = durationMs,
        peakAbs = peakAbs,
        peakPercent = peakPercent,
        avgRms = avgRms,
        peakBlockRms = peakBlockRms,
        dcOffset = dcOffset,
        clippedPercent = clippedPercent,
        speechFramePercent = speechFramePercent,
        verdict = verdict
    )
}

/**
 * 100% local, privacy-safe ring-buffer diagnostic logger, crash capture, and report builder.
 * Never persists user speech transcripts or personal identifiers to disk.
 */
object EqhoDiagnostics {
    private const val MAX_EVENTS = 200
    private const val MAX_LOG_FILE_BYTES = 64 * 1024L
    private const val LOG_FILENAME = "eqho_diagnostics.log"
    private const val CRASH_FILENAME = "eqho_last_crash.txt"

    private val lock = Any()
    private val ringBuffer = ArrayDeque<DiagnosticEvent>(MAX_EVENTS)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var crashHandlerInstalled = false

    private val _events = MutableStateFlow<List<DiagnosticEvent>>(emptyList())
    val events: StateFlow<List<DiagnosticEvent>> = _events.asStateFlow()

    private val _lastVoiceTest = MutableStateFlow<VoiceSelfTestResult?>(null)
    val lastVoiceTest: StateFlow<VoiceSelfTestResult?> = _lastVoiceTest.asStateFlow()

    private val _lastCrash = MutableStateFlow<String?>(null)
    val lastCrash: StateFlow<String?> = _lastCrash.asStateFlow()

    fun init(context: Context) {
        val appCtx = context.applicationContext
        appContext = appCtx
        installUncaughtCrashHandler(appCtx)
        loadPersistedState(appCtx)
    }

    fun record(
        tag: String,
        message: String,
        level: DiagnosticLevel = DiagnosticLevel.INFO,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        val event = DiagnosticEvent(
            timestampMs = timestampMs,
            level = level,
            tag = tag,
            message = message.replace('\n', ' ').trim()
        )
        val snapshot: List<DiagnosticEvent>
        synchronized(lock) {
            if (ringBuffer.size >= MAX_EVENTS) {
                ringBuffer.removeFirst()
            }
            ringBuffer.addLast(event)
            snapshot = ringBuffer.toList()
        }
        _events.value = snapshot
        appendEventToDisk(event)
    }

    fun recordVoiceTestResult(result: VoiceSelfTestResult) {
        _lastVoiceTest.value = result
        val status = when {
            !result.errorMessage.isNullOrBlank() -> "error=${result.errorMessage}"
            result.transcribedText.isBlank() -> "empty_output"
            else -> "ok(chars=${result.transcribedText.length})"
        }
        record(
            tag = "SelfTest",
            message = "model=${result.modelKey} lang=${result.languageCode} backend=${result.activeBackend} " +
                "audio=${result.audio.durationMs}ms peak=${"%.1f".format(Locale.US, result.audio.peakPercent)}% " +
                "peakRms=${"%.4f".format(Locale.US, result.audio.peakBlockRms)} load=${result.loadMs}ms " +
                "infer=${result.inferMs}ms rtf=${"%.2f".format(Locale.US, result.rtf)}x result=$status",
            level = if (result.errorMessage != null) DiagnosticLevel.ERROR else DiagnosticLevel.INFO
        )
    }

    fun clearLogs() {
        synchronized(lock) {
            ringBuffer.clear()
        }
        _events.value = emptyList()
        _lastCrash.value = null
        val ctx = appContext ?: return
        runCatching { File(ctx.filesDir, LOG_FILENAME).delete() }
        runCatching { File(ctx.filesDir, CRASH_FILENAME).delete() }
    }

    fun inspectNativeLibraries(context: Context): List<NativeLibraryProbeEntry> {
        val loader = context.classLoader as? BaseDexClassLoader
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val libs = listOfNotNull(
            "eqho_mobile_ffi",
            "whisper",
            "ggml",
            "ggml-base",
            "ggml-cpu-android_armv8.6_1",
            "ggml-cpu-android_armv8.2_2",
            "ggml-cpu-android_armv8.2_1",
            "ggml-cpu-android_armv8.0_1",
            "ggml-cpu",
            "ggml-vulkan".takeIf { BuildConfig.HAS_GPU },
            "c++_shared"
        )
        return libs.map { lib ->
            val diskCandidate = if (!nativeDir.isNullOrBlank()) {
                File(nativeDir, "lib$lib.so").takeIf { it.isFile }?.absolutePath
            } else {
                null
            }
            val classLoaderPath = runCatching { loader?.findLibrary(lib) }.getOrNull()
            NativeLibraryProbeEntry(
                name = "lib$lib.so",
                resolvedPath = diskCandidate ?: classLoaderPath
            )
        }
    }

    fun buildDiagnosticReport(
        context: Context,
        settings: EqhoSettings,
        models: List<MobileModelInfo>,
        coreVersion: String
    ): String {
        val sb = StringBuilder()
        val telemetry = EngineRuntimeManager.telemetry.value
        val actManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        val hasMemInfo = if (actManager != null) {
            actManager.getMemoryInfo(memInfo)
            true
        } else {
            false
        }
        val readiness = readSystemReadiness(context)
        val hasMic = readiness.hasMicPermission
        val hasOverlay = readiness.canDrawOverlays
        val imeEnabled = readiness.isImeEnabled
        val overlayRunning = EqhoOverlayService.isRunning.value

        sb.appendLine("# Eqho Android Diagnostic Report")
        sb.appendLine("Generated: ${formatTimestamp(System.currentTimeMillis())}")
        sb.appendLine("App: v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}, ${BuildConfig.EDITION}) · core $coreVersion")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
        sb.appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
        if (hasMemInfo) {
            val totalMb = memInfo.totalMem / (1024L * 1024L)
            val availMb = memInfo.availMem / (1024L * 1024L)
            sb.appendLine("RAM: ${availMb} MB available / ${totalMb} MB total (lowMemory=${memInfo.lowMemory})")
        }

        sb.appendLine()
        sb.appendLine("## Permissions & Services")
        sb.appendLine("- Microphone (RECORD_AUDIO): $hasMic")
        sb.appendLine("- Overlay (SYSTEM_ALERT_WINDOW): $hasOverlay (running=$overlayRunning, enabledPref=${settings.floatingPillEnabled}, onlyWhenTyping=${settings.floatingBubbleOnlyWhenTyping})")
        sb.appendLine("- Accessibility Auto-Insert: enabled=${readiness.isAccessibilityEnabled}, connected=${xyz.damt.eqho.accessibility.EqhoAccessibilityService.isServiceConnected.value}")
        sb.appendLine("- Voice Keyboard Enabled: $imeEnabled")

        sb.appendLine()
        sb.appendLine("## Active Settings & Models")
        sb.appendLine("- Active Model Key: ${settings.activeModelKey.ifBlank { "<auto>" }}")
        sb.appendLine("- Language: ${settings.selectedLanguageCode}")
        sb.appendLine("- Streaming Clauses: ${settings.streamingClausesEnabled} · Auto-stop VAD: ${settings.vadAutoStopEnabled} (${settings.effectiveVadSilenceTimeoutMs} ms, sens=${settings.vadSensitivity})")
        sb.appendLine("- Vulkan GPU (Experimental): ${settings.useGpuAcceleration} · Idle Unload: ${settings.effectiveIdleUnloadMinutes}m")
        val modelDir = modelsDir(context)
        val installed = models.mapNotNull { m ->
            // Never resolve onnx models through the (empty) ggmlFilename: their size
            // is the verified file set under filesDir/models/onnx/<key>/.
            if (m.isOnnxModel) {
                val dir = onnxModelDir(context, m.key)
                if (dir.isDirectory) {
                    "${m.key} (${SherpaModelFiles.installedBytes(dir) / (1024 * 1024)} MB)"
                } else {
                    null
                }
            } else {
                val f = File(modelDir, m.ggmlFilename)
                if (f.isFile) "${m.key} (${f.length() / (1024 * 1024)} MB)" else null
            }
        }
        sb.appendLine("- Installed Models: ${if (installed.isEmpty()) "none" else installed.joinToString(", ")}")

        sb.appendLine()
        sb.appendLine("## Engine Telemetry")
        sb.appendLine("- State: warm=${telemetry.isWarm}, warming=${telemetry.isWarming}, loadedModel=${telemetry.loadedModelKey.ifBlank { "<none>" }}")
        sb.appendLine("- Backend: ${telemetry.activeBackend} (cpuVariant=${telemetry.cpuVariant.ifBlank { "<none>" }}, gpuActive=${telemetry.gpuActive})")
        sb.appendLine("- Memory: RSS=${telemetry.rssMb} MB, PeakRSS=${telemetry.peakRssMb} MB, LastLoad=${telemetry.lastLoadMs} ms")
        if (!telemetry.lastError.isNullOrBlank()) {
            sb.appendLine("- Last Engine Error: ${telemetry.lastError}")
        }
        telemetry.lastPerf?.let { p ->
            sb.appendLine(
                "- Last Dictation: model=${p.modelKey}, backend=${p.activeBackend}, load=${p.modelLoadMs}ms, " +
                    "stopToText=${p.stopToFinalMs}ms, infer=${p.totalInferMs}ms, audio=${p.audioDurationMs}ms, " +
                    "rtf=${"%.2f".format(Locale.US, p.rtf)}x, clauses=${p.streamedClauseCount}, peakRss=${p.peakRssMb}MB"
            )
        }

        _lastVoiceTest.value?.let { vt ->
            sb.appendLine()
            sb.appendLine("## Last 3s Voice & Accuracy Self-Test")
            sb.appendLine("- Model/Lang/Backend: ${vt.modelKey} / ${vt.languageCode} / ${vt.activeBackend}")
            sb.appendLine("- Audio: ${vt.audio.durationMs}ms (${vt.audio.sampleCount} samples), peak=${"%.1f".format(Locale.US, vt.audio.peakPercent)}%, avgRms=${"%.4f".format(Locale.US, vt.audio.avgRms)}, peakRms=${"%.4f".format(Locale.US, vt.audio.peakBlockRms)}, clipped=${"%.2f".format(Locale.US, vt.audio.clippedPercent)}%, speechFrames=${"%.0f".format(Locale.US, vt.audio.speechFramePercent)}%")
            sb.appendLine("- Audio Verdict: ${vt.audio.verdict}")
            sb.appendLine("- Timing: load=${vt.loadMs}ms, infer=${vt.inferMs}ms, rtf=${"%.2f".format(Locale.US, vt.rtf)}x")
            if (!vt.errorMessage.isNullOrBlank()) {
                sb.appendLine("- Error: ${vt.errorMessage}")
            } else {
                sb.appendLine("- Output (${vt.transcribedText.length} chars): ${if (vt.transcribedText.isBlank()) "<empty>" else "\"${vt.transcribedText}\""}")
            }
        }

        sb.appendLine()
        sb.appendLine("## Native Library Resolution")
        sb.appendLine("- nativeLibraryDir: ${context.applicationInfo.nativeLibraryDir}")
        for (entry in inspectNativeLibraries(context)) {
            sb.appendLine("- ${entry.name}: ${entry.resolvedPath ?: "not found"}")
        }

        _lastCrash.value?.takeIf { it.isNotBlank() }?.let { crash ->
            sb.appendLine()
            sb.appendLine("## Last Uncaught Crash")
            sb.appendLine("```")
            sb.appendLine(crash.take(3000))
            sb.appendLine("```")
        }

        val recent = _events.value.takeLast(40)
        sb.appendLine()
        sb.appendLine("## Recent Events (${recent.size})")
        if (recent.isEmpty()) {
            sb.appendLine("- (none)")
        } else {
            for (ev in recent) {
                sb.appendLine("- [${formatTimeShort(ev.timestampMs)}] ${ev.level.name}/${ev.tag}: ${ev.message}")
            }
        }
        return sb.toString()
    }

    private fun installUncaughtCrashHandler(context: Context) {
        if (crashHandlerInstalled) return
        synchronized(lock) {
            if (crashHandlerInstalled) return
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    val sw = StringWriter()
                    sw.append("Time: ${formatTimestamp(System.currentTimeMillis())}\n")
                    sw.append("App: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n")
                    sw.append("Thread: ${thread.name}\n")
                    throwable.printStackTrace(PrintWriter(sw))
                    val trace = sw.toString().take(12_000)
                    File(context.filesDir, CRASH_FILENAME).writeText(trace)
                }
                previous?.uncaughtException(thread, throwable)
            }
            crashHandlerInstalled = true
        }
    }

    private fun loadPersistedState(context: Context) {
        runCatching {
            val crashFile = File(context.filesDir, CRASH_FILENAME)
            if (crashFile.isFile) {
                _lastCrash.value = crashFile.readText().take(12_000)
            }
        }
        runCatching {
            val logFile = File(context.filesDir, LOG_FILENAME)
            if (logFile.isFile) {
                val lines = logFile.readLines().takeLast(MAX_EVENTS)
                val parsed = lines.mapNotNull { parseDiskLine(it) }
                synchronized(lock) {
                    if (ringBuffer.isEmpty() && parsed.isNotEmpty()) {
                        ringBuffer.addAll(parsed.takeLast(MAX_EVENTS))
                    }
                    _events.value = ringBuffer.toList()
                }
            }
        }
    }

    private fun appendEventToDisk(event: DiagnosticEvent) {
        val ctx = appContext ?: return
        runCatching {
            val logFile = File(ctx.filesDir, LOG_FILENAME)
            if (logFile.exists() && logFile.length() > MAX_LOG_FILE_BYTES) {
                val tail = logFile.readLines().takeLast(MAX_EVENTS / 2)
                logFile.writeText(tail.joinToString("\n") + "\n")
            }
            logFile.appendText("${event.timestampMs}|${event.level.name}|${event.tag}|${event.message}\n")
        }
    }

    private fun parseDiskLine(line: String): DiagnosticEvent? {
        val parts = line.split('|', limit = 4)
        if (parts.size < 4) return null
        val ts = parts[0].toLongOrNull() ?: return null
        val level = runCatching { DiagnosticLevel.valueOf(parts[1]) }.getOrDefault(DiagnosticLevel.INFO)
        return DiagnosticEvent(ts, level, parts[2], parts[3])
    }

    private fun formatTimestamp(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))

    private fun formatTimeShort(ms: Long): String =
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(ms))
}
