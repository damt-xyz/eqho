package xyz.damt.eqho.data

import xyz.damt.eqho.i18n.AppLanguage
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Locale
import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.ui.DictationQuality

enum class ThemeMode {
    SYSTEM,
    DARK,
    LIGHT
}

/** How the last seven days look on the Dictate tab. Saved by name. */
enum class UsageCardStyle { NUMBER, WEEK, COMPARE, BLUE, LINE }

enum class DictationTriggerMode {
    TAP,
    HOLD
}

data class EqhoSettings(
    val selectedLanguageCode: String = "en",
    val recentLanguageCodes: List<String> = listOf("en"),
    val favoriteLanguageCodes: Set<String> = emptySet(),
    val activeModelKey: String = "",
    /** Last model chosen in the Audio tab's Model picker; blank = never chosen (use the default). */
    val transcribeModelKey: String = "",
    val scriptChoices: Map<String, String> = emptyMap(),
    /** Last quality chosen for the dictation language (`light`/`high`); blank = the default. */
    val dictationQuality: String = "",
    val downloadedCards: Set<String> = emptySet(),
    val downloadedCardsMigrated: Boolean = false,
    val pendingDownloadedCards: Set<String> = emptySet(),
    val startedDownloadedCards: Set<String> = emptySet(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Language of the app's own texts, see `AppLanguage`; blank = the language of the phone. */
    val appLanguage: String = "",
    val triggerMode: DictationTriggerMode = DictationTriggerMode.TAP,
    val hapticsEnabled: Boolean = true,
    val autoSwitchBack: Boolean = false,
    val idleUnloadMinutes: Int = 5,
    val removeFillers: Boolean = false,
    val voiceCommands: Boolean = false,
    val vadAutoStopEnabled: Boolean = false,
    val vadSensitivity: Float = 1.0f,
    val vadSilenceTimeoutMs: Int = 950,
    val useGpuAcceleration: Boolean = false,
    val streamingClausesEnabled: Boolean = true,
    val historyTrashDays: Int = 0,
    val onboardingDone: Boolean = false,
    val floatingPillEnabled: Boolean = true,
    val floatingBubbleOnlyWhenTyping: Boolean = true,
    val setupReminderClosed: Boolean = false,
    val usageCardStyle: UsageCardStyle = UsageCardStyle.NUMBER,
    val showLastDictation: Boolean = true,
    val analyticsEnabled: Boolean = false,
    val analyticsDistinctId: String = ""
) {
    val effectiveIdleUnloadMinutes: Int
        get() = idleUnloadMinutes.coerceIn(1, 30)

    val effectiveVadSilenceTimeoutMs: Int
        get() = vadSilenceTimeoutMs.coerceIn(500, 2500)
}

fun modelsDir(context: Context): File = EqhoPreferencesStore.modelsDir(context)
fun historyFile(context: Context): File = EqhoPreferencesStore.historyFile(context)
fun resolvedModelFile(context: Context, ggmlFilename: String): File =
    EqhoPreferencesStore.resolvedModelFile(context, ggmlFilename)

/** Root directory holding downloaded multi-file sherpa-onnx models (one subfolder per model key). */
fun onnxModelsRootDir(context: Context): File = EqhoPreferencesStore.onnxModelsRootDir(context)

/** Directory of a single downloaded sherpa-onnx model: `filesDir/models/onnx/<key>/`. */
fun onnxModelDir(context: Context, modelKey: String): File =
    EqhoPreferencesStore.onnxModelDir(context, modelKey)

internal fun normalizeFavoriteLanguageCodes(codes: Collection<String>): Set<String> =
    codes.asSequence()
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter { it.isNotEmpty() }
        .toCollection(linkedSetOf())

fun toggleFavoriteLanguageCode(current: Set<String>, code: String): Set<String> {
    val clean = code.trim().lowercase(Locale.ROOT)
    val normalized = normalizeFavoriteLanguageCodes(current)
    if (clean.isEmpty()) return normalized
    return if (clean in normalized) normalized - clean else normalized + clean
}

internal fun Set<String>.canonicalCardIds(): Set<String> = mapTo(linkedSetOf()) { id ->
    val language = id.substringBefore('|')
    val quality = DictationQuality.fromToken(id.substringAfter('|', ""))
    if (language.isBlank() || quality == null) id else "$language|${quality.token}"
}

internal fun EqhoSettings.canonicalQualities(): EqhoSettings = copy(
    dictationQuality = DictationQuality.fromToken(dictationQuality)?.token ?: dictationQuality,
    downloadedCards = downloadedCards.canonicalCardIds(),
    pendingDownloadedCards = pendingDownloadedCards.canonicalCardIds(),
    startedDownloadedCards = startedDownloadedCards.canonicalCardIds()
)

class EqhoPreferencesStore internal constructor(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    ) {
        val app = context.applicationContext
        showLanguage = { AppLanguage.show(app, it) }
        showLanguage(settings.value.appLanguage)
    }

    private var showLanguage: (String) -> Unit = {}

    private val _settings = MutableStateFlow(readFromPrefs())
    val settings: StateFlow<EqhoSettings> = _settings.asStateFlow()

    // Keep strong reference so SharedPreferences does not GC the listener
    private val preferenceChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _settings.value = readFromPrefs()
        showLanguage(settings.value.appLanguage)
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(preferenceChangeListener)
    }

    fun close() {
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceChangeListener)
    }

    companion object {
        private const val PREFS_NAME = "eqho_prefs"

        private const val KEY_SELECTED_LANGUAGE = "selected_language_code"
        private const val KEY_RECENT_LANGUAGES = "recent_language_codes"
        private const val KEY_FAVORITE_LANGUAGE_CODES = "favorite_language_codes"
        private const val KEY_ACTIVE_MODEL = "active_model_key"
        private const val KEY_TRANSCRIBE_MODEL = "transcribe_model_key"
        private const val KEY_DICTATION_QUALITY = "dictation_quality"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_APP_LANGUAGE = "app_language"
        private const val KEY_TRIGGER_MODE = "trigger_mode"
        private const val KEY_HAPTICS = "haptics_enabled"
        private const val KEY_AUTO_SWITCH_BACK = "auto_switch_back"
        private const val KEY_IDLE_UNLOAD_MINUTES = "idle_unload_minutes"
        private const val KEY_REMOVE_FILLERS = "remove_fillers"
        private const val KEY_VOICE_COMMANDS = "voice_commands"
        private const val KEY_VAD_AUTO_STOP = "vad_auto_stop_v2"
        private const val KEY_VAD_SENSITIVITY = "vad_sensitivity"
        private const val KEY_VAD_SILENCE_TIMEOUT_MS = "vad_silence_timeout_ms"
        private const val KEY_USE_GPU_ACCELERATION = "use_gpu_acceleration_experimental"
        private const val KEY_STREAMING_CLAUSES_ENABLED = "streaming_clauses_enabled"
        private const val KEY_HISTORY_TRASH_DAYS = "history_trash_days"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_FLOATING_PILL_ENABLED = "floating_pill_enabled"
        private const val KEY_FLOATING_BUBBLE_ONLY_WHEN_TYPING = "floating_bubble_only_when_typing"
        private const val KEY_USAGE_CARD_STYLE = "usage_card_style"
        private const val KEY_SHOW_LAST_DICTATION = "show_last_dictation"
        private const val KEY_SETUP_REMINDER_CLOSED = "setup_reminder_closed"
        private const val KEY_ANALYTICS_ENABLED = "analytics_enabled"
        private const val KEY_ANALYTICS_DISTINCT_ID = "analytics_distinct_id"

        fun modelsDir(context: Context): File =
            File(context.applicationContext.filesDir, "models/whispercpp").apply {
                if (!exists()) mkdirs()
            }

        fun onnxModelsRootDir(context: Context): File =
            File(context.applicationContext.filesDir, "models/onnx").apply {
                if (!exists()) mkdirs()
            }

        fun onnxModelDir(context: Context, modelKey: String): File =
            File(onnxModelsRootDir(context), modelKey)

        fun historyFile(context: Context): File =
            File(context.applicationContext.filesDir, "history.jsonl")

        fun resolvedModelFile(context: Context, ggmlFilename: String): File =
            File(modelsDir(context), ggmlFilename)
    }

    private fun readFromPrefs(): EqhoSettings {
        val selectedLang = prefs.getString(KEY_SELECTED_LANGUAGE, "en") ?: "en"
        val rawRecents = prefs.getString(KEY_RECENT_LANGUAGES, "en") ?: "en"
        val recents = rawRecents.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(8)
            .ifEmpty { listOf("en") }
        val favorites = normalizeFavoriteLanguageCodes(
            prefs.getStringSet(KEY_FAVORITE_LANGUAGE_CODES, emptySet()).orEmpty()
        )

        val activeModel = prefs.getString(KEY_ACTIVE_MODEL, "").orEmpty()
        val transcribeModel = prefs.getString(KEY_TRANSCRIBE_MODEL, "").orEmpty()
        val dictationQuality = prefs.getString(KEY_DICTATION_QUALITY, "").orEmpty()
        val themeModeStr = prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name)
        val themeMode = try {
            ThemeMode.valueOf(themeModeStr ?: ThemeMode.SYSTEM.name)
        } catch (_: IllegalArgumentException) {
            ThemeMode.SYSTEM
        }

        val triggerModeStr = prefs.getString(KEY_TRIGGER_MODE, DictationTriggerMode.TAP.name)
        val triggerMode = try {
            DictationTriggerMode.valueOf(triggerModeStr ?: DictationTriggerMode.TAP.name)
        } catch (_: IllegalArgumentException) {
            DictationTriggerMode.TAP
        }

        val haptics = prefs.getBoolean(KEY_HAPTICS, true)
        val autoSwitchBack = prefs.getBoolean(KEY_AUTO_SWITCH_BACK, false)
        val idleUnload = prefs.getInt(KEY_IDLE_UNLOAD_MINUTES, 5).coerceIn(1, 30)
        val removeFillers = prefs.getBoolean(KEY_REMOVE_FILLERS, false)
        val voiceCommands = prefs.getBoolean(KEY_VOICE_COMMANDS, false)
        val vadAutoStop = prefs.getBoolean(KEY_VAD_AUTO_STOP, false)
        val vadSensitivity = prefs.getFloat(KEY_VAD_SENSITIVITY, 1.0f)
        val vadSilenceTimeoutMs = prefs.getInt(KEY_VAD_SILENCE_TIMEOUT_MS, 950).coerceIn(500, 2500)
        val useGpuAcceleration = BuildConfig.HAS_GPU && prefs.getBoolean(KEY_USE_GPU_ACCELERATION, false)
        val streamingClausesEnabled = prefs.getBoolean(KEY_STREAMING_CLAUSES_ENABLED, true)
        val historyTrashDays = prefs.getInt(KEY_HISTORY_TRASH_DAYS, 0)
        val onboardingDone = prefs.getBoolean(KEY_ONBOARDING_DONE, false)
        val floatingPillEnabled = prefs.getBoolean(KEY_FLOATING_PILL_ENABLED, true)
        val floatingBubbleOnlyWhenTyping = prefs.getBoolean(KEY_FLOATING_BUBBLE_ONLY_WHEN_TYPING, true)
        val setupReminderClosed = prefs.getBoolean(KEY_SETUP_REMINDER_CLOSED, false)
        val usageCardStyle = prefs.getString(KEY_USAGE_CARD_STYLE, null)
            .let { saved -> UsageCardStyle.entries.firstOrNull { it.name == saved } ?: UsageCardStyle.NUMBER }
        val analyticsEnabled = prefs.getBoolean(KEY_ANALYTICS_ENABLED, false)
        val analyticsDistinctId = if (analyticsEnabled) {
            prefs.getString(KEY_ANALYTICS_DISTINCT_ID, "").orEmpty()
        } else {
            ""
        }

        val raw = EqhoSettings(
            selectedLanguageCode = selectedLang,
            recentLanguageCodes = recents,
            favoriteLanguageCodes = favorites,
            activeModelKey = activeModel,
            transcribeModelKey = transcribeModel,
            scriptChoices = xyz.damt.eqho.script.readScripts { prefs.getString("script_$it", null) },
            dictationQuality = dictationQuality,
            downloadedCards = prefs.getStringSet("downloaded_cards", emptySet()).orEmpty().toSet(),
            startedDownloadedCards = prefs.getStringSet("started_downloaded_cards", emptySet()).orEmpty().toSet(),
            pendingDownloadedCards = prefs.getStringSet("pending_downloaded_cards", emptySet()).orEmpty().toSet(),
            downloadedCardsMigrated = prefs.getBoolean("downloaded_cards_migrated", false),
            themeMode = themeMode,
            appLanguage = prefs.getString(KEY_APP_LANGUAGE, "").orEmpty(),
            triggerMode = triggerMode,
            hapticsEnabled = haptics,
            autoSwitchBack = autoSwitchBack,
            idleUnloadMinutes = idleUnload,
            removeFillers = removeFillers,
            voiceCommands = voiceCommands,
            vadAutoStopEnabled = vadAutoStop,
            vadSensitivity = vadSensitivity,
            vadSilenceTimeoutMs = vadSilenceTimeoutMs,
            useGpuAcceleration = useGpuAcceleration,
            streamingClausesEnabled = streamingClausesEnabled,
            historyTrashDays = historyTrashDays,
            onboardingDone = onboardingDone,
            floatingPillEnabled = floatingPillEnabled,
            floatingBubbleOnlyWhenTyping = floatingBubbleOnlyWhenTyping,
            setupReminderClosed = setupReminderClosed,
            usageCardStyle = usageCardStyle,
            showLastDictation = prefs.getBoolean(KEY_SHOW_LAST_DICTATION, true),
            analyticsEnabled = analyticsEnabled,
            analyticsDistinctId = analyticsDistinctId
        )
        val canonical = raw.canonicalQualities()
        // Upgrade on first read without rewriting unrelated settings or triggering a listener loop.
        if (canonical != raw) prefs.edit().apply {
            putQualities(canonical)
            apply()
        }
        return canonical
    }

    private fun SharedPreferences.Editor.putQualities(settings: EqhoSettings) {
        putString(KEY_DICTATION_QUALITY, settings.dictationQuality)
        putStringSet("downloaded_cards", settings.downloadedCards)
        putStringSet("pending_downloaded_cards", settings.pendingDownloadedCards)
        putStringSet("started_downloaded_cards", settings.startedDownloadedCards)
    }

    @Synchronized
    fun updateSettings(transform: (EqhoSettings) -> EqhoSettings) {
        val current = _settings.value
        val candidate = transform(current).canonicalQualities()

        // Strict invariant: when analyticsEnabled is false, analyticsDistinctId is always cleared!
        val sanitizedAnalyticsDistinctId = if (candidate.analyticsEnabled) {
            candidate.analyticsDistinctId
        } else {
            ""
        }

        val sanitized = candidate.copy(
            idleUnloadMinutes = candidate.idleUnloadMinutes.coerceIn(1, 30),
            vadSilenceTimeoutMs = candidate.vadSilenceTimeoutMs.coerceIn(500, 2500),
            analyticsDistinctId = sanitizedAnalyticsDistinctId,
            recentLanguageCodes = candidate.recentLanguageCodes.distinct().take(8),
            favoriteLanguageCodes = normalizeFavoriteLanguageCodes(candidate.favoriteLanguageCodes)
        )

        if (sanitized == current) return

        prefs.edit().apply {
            putString(KEY_SELECTED_LANGUAGE, sanitized.selectedLanguageCode)
            putString(KEY_RECENT_LANGUAGES, sanitized.recentLanguageCodes.joinToString(","))
            putStringSet(KEY_FAVORITE_LANGUAGE_CODES, sanitized.favoriteLanguageCodes.toSet())
            putString(KEY_ACTIVE_MODEL, sanitized.activeModelKey)
            putString(KEY_TRANSCRIBE_MODEL, sanitized.transcribeModelKey)
            xyz.damt.eqho.script.writeScripts(sanitized.scriptChoices) { code, id ->
                putString("script_$code", id)
            }
            putQualities(sanitized)
            putBoolean("downloaded_cards_migrated", sanitized.downloadedCardsMigrated)
            putString(KEY_THEME_MODE, sanitized.themeMode.name)
            putString(KEY_APP_LANGUAGE, sanitized.appLanguage)
            putString(KEY_TRIGGER_MODE, sanitized.triggerMode.name)
            putBoolean(KEY_HAPTICS, sanitized.hapticsEnabled)
            putBoolean(KEY_AUTO_SWITCH_BACK, sanitized.autoSwitchBack)
            putInt(KEY_IDLE_UNLOAD_MINUTES, sanitized.idleUnloadMinutes)
            putBoolean(KEY_REMOVE_FILLERS, sanitized.removeFillers)
            putBoolean(KEY_VOICE_COMMANDS, sanitized.voiceCommands)
            putBoolean(KEY_VAD_AUTO_STOP, sanitized.vadAutoStopEnabled)
            putFloat(KEY_VAD_SENSITIVITY, sanitized.vadSensitivity)
            putInt(KEY_VAD_SILENCE_TIMEOUT_MS, sanitized.vadSilenceTimeoutMs)
            putBoolean(KEY_USE_GPU_ACCELERATION, sanitized.useGpuAcceleration)
            putBoolean(KEY_STREAMING_CLAUSES_ENABLED, sanitized.streamingClausesEnabled)
            putInt(KEY_HISTORY_TRASH_DAYS, sanitized.historyTrashDays)
            putBoolean(KEY_ONBOARDING_DONE, sanitized.onboardingDone)
            putBoolean(KEY_FLOATING_PILL_ENABLED, sanitized.floatingPillEnabled)
            putBoolean(KEY_FLOATING_BUBBLE_ONLY_WHEN_TYPING, sanitized.floatingBubbleOnlyWhenTyping)
            putBoolean(KEY_SETUP_REMINDER_CLOSED, sanitized.setupReminderClosed)
            putString(KEY_USAGE_CARD_STYLE, sanitized.usageCardStyle.name)
            putBoolean(KEY_SHOW_LAST_DICTATION, sanitized.showLastDictation)
            putBoolean(KEY_ANALYTICS_ENABLED, sanitized.analyticsEnabled)
            putString(KEY_ANALYTICS_DISTINCT_ID, sanitized.analyticsDistinctId)
            apply()
        }

        _settings.value = sanitized
        showLanguage(sanitized.appLanguage)
    }

    fun updateSelectedLanguage(languageCode: String) {
        updateSettings { current ->
            val updatedRecents = (listOf(languageCode) + current.recentLanguageCodes)
                .distinct()
                .take(8)
            current.copy(
                selectedLanguageCode = languageCode,
                recentLanguageCodes = updatedRecents
            )
        }
    }

    fun toggleFavoriteLanguage(code: String) {
        updateSettings { current ->
            current.copy(
                favoriteLanguageCodes = toggleFavoriteLanguageCode(current.favoriteLanguageCodes, code)
            )
        }
    }
}

data class InterruptedNativeInit(
    val usedGpu: Boolean,
    val modelKey: String
)

/**
 * Synchronous disk breadcrumb around native Whisper/Vulkan initialization.
 *
 * If a mobile GPU driver or native C++ assert terminates the process via `exit(1)`, `SIGABRT`,
 * or `SIGSEGV` (which Kotlin `try/catch` cannot intercept), the next launch detects the unfinished
 * marker, automatically turns Vulkan off (or skips auto-prewarm once), and prevents boot crash loops.
 */
object NativeInitCrashGuard {
    private const val PREFS_NAME = "eqho_native_crash_guard"
    private const val KEY_IN_PROGRESS = "native_init_in_progress"
    private const val KEY_USED_GPU = "native_init_used_gpu"
    private const val KEY_MODEL_KEY = "native_init_model_key"

    fun markStarted(context: Context?, useGpu: Boolean, modelKey: String) {
        val appCtx = context?.applicationContext ?: return
        runCatching {
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_IN_PROGRESS, true)
                .putBoolean(KEY_USED_GPU, useGpu)
                .putString(KEY_MODEL_KEY, modelKey)
                .commit()
        }
    }

    fun markFinished(context: Context?) {
        val appCtx = context?.applicationContext ?: return
        runCatching {
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_IN_PROGRESS, false)
                .commit()
        }
    }

    fun consumeInterruptedInit(context: Context?): InterruptedNativeInit? {
        val appCtx = context?.applicationContext ?: return null
        return runCatching {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_IN_PROGRESS, false)) {
                return null
            }
            val result = InterruptedNativeInit(
                usedGpu = prefs.getBoolean(KEY_USED_GPU, false),
                modelKey = prefs.getString(KEY_MODEL_KEY, "").orEmpty()
            )
            prefs.edit().putBoolean(KEY_IN_PROGRESS, false).commit()
            result
        }.getOrNull()
    }
}
