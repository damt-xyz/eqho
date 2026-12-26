package xyz.damt.eqho.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.MainActivity
import xyz.damt.eqho.analytics.AnalyticsConfig
import xyz.damt.eqho.analytics.AnalyticsProp
import xyz.damt.eqho.analytics.EqhoAnalyticsClient
import xyz.damt.eqho.audio.AndroidPcm16AudioRecorder
import xyz.damt.eqho.data.DictationStatsStore
import xyz.damt.eqho.data.EqhoHistoryRepository
import xyz.damt.eqho.data.EqhoHistoryRepositoryFactory
import xyz.damt.eqho.data.EqhoPreferencesStore
import xyz.damt.eqho.data.ThemeMode
import xyz.damt.eqho.data.historyFile
import xyz.damt.eqho.entitlement.EntitlementProvider
import xyz.damt.eqho.entitlement.EqhoEntitlementRuntime
import xyz.damt.eqho.entitlement.WeeklyQuotaStore
import xyz.damt.eqho.ime.keyboard.InputSink
import xyz.damt.eqho.ime.keyboard.KeyboardController
import xyz.damt.eqho.ime.keyboard.KeyboardLayerId
import xyz.damt.eqho.ime.keyboard.ShiftMode
import xyz.damt.eqho.theme.EqhoTheme
import xyz.damt.eqho.ui.hardwareTierForRam
import xyz.damt.eqho.ui.readSoldRamMb

class EqhoInputMethodService : InputMethodService(),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore
        get() = store
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val currentImeOptions = MutableStateFlow(EditorInfo.IME_NULL)

    /** Pure typing-keyboard state, mirrored into Compose after every key press. */
    private val keyboardLayer = MutableStateFlow(KeyboardLayerId.LETTERS)
    private val keyboardShiftMode = MutableStateFlow(ShiftMode.OFF)

    private val typing by lazy { TypingSession(this, serviceScope) { currentInputConnection } }

    private val keyboardSink = object : InputSink {
        override fun commitText(text: String): Boolean =
            typing.type(text)

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean =
            currentInputConnection?.deleteSurroundingText(beforeLength, afterLength) ?: false

        override fun sendKeyEvent(keyCode: Int): Boolean {
            if (keyCode == android.view.KeyEvent.KEYCODE_DEL && typing.delete()) return true
            typing.reset()
            if (currentInputConnection == null) return false
            sendDownUpKeyEvents(keyCode)
            return true
        }

        override fun performEditorAction(actionId: Int): Boolean {
            typing.reset()
            return currentInputConnection?.performEditorAction(actionId) ?: false
        }

        override fun getCursorCapsMode(inputType: Int): Int =
            currentInputConnection?.getCursorCapsMode(inputType) ?: 0
    }

    private val keyboardController = KeyboardController(keyboardSink) { typing.layout.hasCapitals }

    /**
     * Keys typed since the input view was last shown; "switch back after
     * dictating" only fires when this is 0 (EqhoInputMethodService resets it
     * in onStartInputView, the UI reports every key press).
     */
    @Volatile
    private var keysTypedInInputSession = 0

    /**
     * Privacy decision captured when dictation starts, so a late commit can
     * never re-evaluate it against a different (e.g. password) field.
     */
    @Volatile
    private var suppressPrivacyForActiveSession = false

    private lateinit var preferencesStore: EqhoPreferencesStore
    private lateinit var historyRepository: EqhoHistoryRepository
    private lateinit var audioRecorder: AndroidPcm16AudioRecorder
    private lateinit var dictationController: DictationSessionController
    private lateinit var analyticsClient: EqhoAnalyticsClient
    private lateinit var quotaStore: WeeklyQuotaStore
    private lateinit var entitlementProvider: EntitlementProvider

    private val textSink = object : DictationTextSink {
        /** The composing text of the field while words are pending; every commit replaces it. */
        @Volatile
        private var pendingWords = ""

        override fun commitText(text: String): Boolean {
            val ic = currentInputConnection ?: return false
            pendingWords = ""
            return ic.commitText(text, 1)
        }

        override fun supportsPendingWords(): Boolean = currentInputConnection != null

        override fun showPendingWords(text: String) {
            if (text == pendingWords) return
            val ic = currentInputConnection ?: return
            pendingWords = text
            ic.setComposingText(text, 1)
            if (text.isEmpty()) ic.finishComposingText()
        }

        override fun deleteLastCommitted(charCount: Int): Boolean {
            val ic = currentInputConnection ?: return false
            return ic.deleteSurroundingText(charCount, 0)
        }

        override fun copyToClipboard(text: String): Boolean {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            val clip = ClipData.newPlainText("Eqho Dictation", text)
            clipboard.setPrimaryClip(clip)
            return true
        }

        override fun textBeforeCursor(): String {
            val ic = currentInputConnection ?: return ""
            val pending = pendingWords
            return ic.getTextBeforeCursor(100 + pending.length, 0)?.toString().orEmpty().removeSuffix(pending)
        }

        override fun supportsLiveStreamingInsert(): Boolean = currentInputConnection != null

        override fun commitLiveClause(text: String, prependSpace: Boolean): Boolean {
            val ic = currentInputConnection ?: return false
            val clean = text.trim()
            if (clean.isEmpty()) return false
            val payload = if (prependSpace) " $clean" else clean
            pendingWords = ""
            return ic.commitText(payload, 1)
        }
    }

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        EngineRuntimeManager.bindAppContext(applicationContext)
        EngineRuntimeManager.initialize(applicationInfo.nativeLibraryDir)
        preferencesStore = EqhoPreferencesStore(this)
        historyRepository = EqhoHistoryRepositoryFactory.create(historyFile(this).absolutePath)
        audioRecorder = AndroidPcm16AudioRecorder(this)
        quotaStore = EqhoEntitlementRuntime.quotaStore(this)
        entitlementProvider = EqhoEntitlementRuntime.entitlementProvider(this)

        val ramMb = readSoldRamMb(this)
        val initialSettings = preferencesStore.settings.value
        EngineRuntimeManager.prewarmActiveModelAsync(
            context = this,
            activeModelKey = initialSettings.activeModelKey,
            languageCode = initialSettings.selectedLanguageCode,
            deviceRamMb = ramMb,
            useGpu = initialSettings.useGpuAcceleration,
            idleUnloadMinutes = initialSettings.effectiveIdleUnloadMinutes
        )

        analyticsClient = EqhoAnalyticsClient(
            AnalyticsConfig(
                apiKey = BuildConfig.POSTHOG_KEY,
                appName = "eqho",
                appVersion = BuildConfig.VERSION_NAME,
                edition = BuildConfig.EDITION,
                hardwareTier = hardwareTierForRam(ramMb),
                enabled = initialSettings.analyticsEnabled,
                distinctId = initialSettings.analyticsDistinctId
            )
        )

        serviceScope.launch {
            preferencesStore.settings.collect { latest ->
                if (latest.analyticsEnabled) {
                    analyticsClient.setOptIn(
                        optIn = true,
                        customDistinctId = latest.analyticsDistinctId.takeIf { it.isNotBlank() }
                    )
                } else {
                    analyticsClient.setOptIn(optIn = false)
                }
            }
        }

        dictationController = DictationSessionController(
            audioCapture = audioRecorder,
            engine = EngineRuntimeManager.engine,
            textSink = textSink,
            coroutineScope = serviceScope,
            dispatcher = Dispatchers.Default,
            ensureModelLoadedMeasured = { path, key, useGpu ->
                EngineRuntimeManager.ensureLoadedMeasured(
                    modelPath = path,
                    modelKey = key,
                    useGpu = useGpu
                )
            }
        ).apply {
            onTranscriptCommitted = { text, durationMs, modelKey, languageCode, pasteFailed ->
                if (!entitlementProvider.isPro.value && durationMs > 0L) {
                    quotaStore.recordDictationDuration(durationMs)
                }
                // Privacy decision captured when listening started (see onStartListening);
                // never re-evaluated at commit time against a different field.
                if (!suppressPrivacyForActiveSession) {
                    DictationStatsStore.get(this@EqhoInputMethodService).record(text, durationMs)
                    serviceScope.launch(Dispatchers.IO) {
                        historyRepository.append(
                            text = text,
                            durationSeconds = durationMs / 1000.0,
                            model = modelKey,
                            lang = languageCode,
                            pasteFailed = pasteFailed
                        )
                    }

                    // Strictly opt-in anonymous telemetry: ZERO text, audio, or app names
                    val currentSettings = preferencesStore.settings.value
                    if (currentSettings.analyticsEnabled && BuildConfig.POSTHOG_KEY.isNotBlank()) {
                        analyticsClient.setOptIn(
                            optIn = true,
                            customDistinctId = currentSettings.analyticsDistinctId.takeIf { it.isNotBlank() }
                        )
                        analyticsClient.capture(
                            event = "dictation_completed",
                            extraProps = listOf(
                                "source" to AnalyticsProp.from("keyboard"),
                                "model" to AnalyticsProp.from(modelKey),
                                "language" to AnalyticsProp.from(languageCode),
                                "duration_ms" to AnalyticsProp.from(durationMs),
                                "paste_failed" to AnalyticsProp.from(pasteFailed)
                            )
                        )
                    }
                }

                val currentSettings = preferencesStore.settings.value
                if (!pasteFailed && AutoSwitchBackPolicy.shouldSwitchBack(
                        autoSwitchBackEnabled = currentSettings.autoSwitchBack,
                        keysTypedInSession = keysTypedInInputSession
                    )
                ) {
                    serviceScope.launch {
                        switchInputMethod()
                    }
                }
            }
        }

        // Release the dictation gate as soon as the IME session goes idle so
        // the floating overlay can start its own session afterwards.
        serviceScope.launch {
            dictationController.uiState.collect { state ->
                val sessionActive = state is DictationUiState.Listening ||
                    state is DictationUiState.Transcribing ||
                    state is DictationUiState.LoadingModel
                if (!sessionActive) {
                    DictationSessionGate.release(DictationSessionGate.Owner.IME)
                }
            }
        }
    }

    override fun onCreateInputView(): View {
        window?.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeViewModelStoreOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }

        return ComposeView(this).apply {
            isForceDarkAllowed = false
            setContent {
                val settings by preferencesStore.settings.collectAsState()
                val uiState by dictationController.uiState.collectAsState()
                val imeOptions by currentImeOptions.collectAsState()

                val systemDark = isSystemInDarkTheme()
                val darkTheme = when (settings.themeMode) {
                    ThemeMode.DARK -> true
                    ThemeMode.LIGHT -> false
                    ThemeMode.SYSTEM -> systemDark
                }

                EqhoTheme(darkTheme = darkTheme) {
                    val keyboardLayerState by keyboardLayer.collectAsState()
                    val keyboardShiftModeState by keyboardShiftMode.collectAsState()
                    LaunchedEffect(typing.language) {
                        keyboardController.onTypingLanguageChanged()
                        syncKeyboardState()
                    }

                    EqhoKeyboardUi(
                        typing = typing,
                        uiState = uiState,
                        settings = settings,
                        layer = keyboardLayerState,
                        shiftMode = keyboardShiftModeState,
                        imeOptions = imeOptions,
                        onKeyPress = { key ->
                            keysTypedInInputSession++
                            keyboardController.onKeyPress(key)
                            syncKeyboardState()
                        },
                        onShiftLongPress = {
                            keyboardController.onShiftLongPress()
                            syncKeyboardState()
                        },
                        onBackspaceRepeat = {
                            keyboardController.onBackspaceRepeat()
                        },
                        onShowKeyboardPicker = {
                            (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                                ?.showInputMethodPicker()
                        },
                        onStartListening = {
                            typing.reset()
                            // One dictation session at a time: never record on top of
                            // a running floating-overlay session.
                            if (!DictationSessionGate.tryAcquire(DictationSessionGate.Owner.IME)) {
                                return@EqhoKeyboardUi
                            }
                            // Capture the privacy decision for the field being dictated
                            // into; a late commit must not re-evaluate it elsewhere.
                            suppressPrivacyForActiveSession = ImePrivacyPolicy
                                .shouldSuppressHistoryPersistence(currentInputEditorInfo)
                            val deviceRamMb = readSoldRamMb(this@EqhoInputMethodService)
                            val (activeKey, modelPath) = EngineRuntimeManager.resolveDictationModelForLanguage(
                                context = this@EqhoInputMethodService,
                                activeModelKey = settings.activeModelKey,
                                languageCode = settings.selectedLanguageCode,
                                deviceRamMb = deviceRamMb
                            )

                            val quotaReached = !entitlementProvider.canStartDictation(quotaStore.currentSnapshot())
                            if (quotaReached && settings.analyticsEnabled && BuildConfig.POSTHOG_KEY.isNotBlank()) {
                                analyticsClient.setOptIn(
                                    optIn = true,
                                    customDistinctId = settings.analyticsDistinctId.takeIf { it.isNotBlank() }
                                )
                                analyticsClient.capture(
                                    event = "weekly_quota_reached",
                                    extraProps = listOf("source" to AnalyticsProp.from("keyboard"))
                                )
                            }

                            dictationController.startListening(
                                modelPath = modelPath,
                                modelKey = activeKey,
                                languageCode = settings.selectedLanguageCode,
                                scriptChoices = settings.scriptChoices,
                                hasMicPermission = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                                        android.content.pm.PackageManager.PERMISSION_GRANTED,
                                vadAutoStopEnabled = settings.vadAutoStopEnabled,
                                vadSensitivity = settings.vadSensitivity,
                                removeFillers = settings.removeFillers,
                                voiceCommands = settings.voiceCommands,
                                useGpu = settings.useGpuAcceleration,
                                streamingClausesEnabled = settings.streamingClausesEnabled,
                                vadSilenceTimeoutMs = settings.effectiveVadSilenceTimeoutMs.toLong(),
                                quotaReached = quotaReached
                            )
                        },
                        onStopListening = {
                            dictationController.stopAndTranscribe()
                        },
                        onCancelListening = {
                            dictationController.cancelListening()
                        },
                        onOpenSettings = {
                            val intent = Intent(this@EqhoInputMethodService, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                putExtra(MainActivity.EXTRA_INITIAL_TAB, "settings")
                            }
                            startActivity(intent)
                        },
                        onOpenModels = {
                            val intent = Intent(this@EqhoInputMethodService, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                putExtra(MainActivity.EXTRA_INITIAL_TAB, "models")
                            }
                            startActivity(intent)
                        },
                        onOpenUpgrade = {
                            val intent = Intent(this@EqhoInputMethodService, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                putExtra(MainActivity.EXTRA_INITIAL_TAB, "dictate")
                                putExtra(MainActivity.EXTRA_OPEN_UPGRADE, true)
                            }
                            startActivity(intent)
                        },
                        onDismissNotice = {
                            dictationController.dismissNotice()
                        }
                    )
                }
            }
        }
    }

    private fun syncKeyboardState() {
        keyboardLayer.value = keyboardController.layer
        keyboardShiftMode.value = keyboardController.shift.mode
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        typing.start(attribute)
        currentImeOptions.value = attribute?.imeOptions ?: EditorInfo.IME_NULL
        // Always refresh imeOptions/inputType so the Enter key never runs a
        // stale editor action after restartInput; layer/shift reset only on a
        // real field change.
        keyboardController.onStartInput(
            imeOptions = attribute?.imeOptions ?: EditorInfo.IME_NULL,
            inputType = attribute?.inputType ?: 0,
            restarting = restarting
        )
        if (!restarting) {
            syncKeyboardState()
        }
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(
            oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd
        )
        typing.selection(newSelStart, newSelEnd)
        keyboardController.onSelectionChanged(newSelStart, newSelEnd)
        // The move may have armed a capital (new sentence): the keys must show it.
        syncKeyboardState()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        typing.refresh()
        super.onStartInputView(info, restarting)
        currentImeOptions.value = info?.imeOptions ?: EditorInfo.IME_NULL
        if (!restarting) {
            dictationController.resetUndoState()
            keysTypedInInputSession = 0
        }
    }

    override fun onFinishInput() {
        typing.start(null)
        // A field change must never carry a dictation session (and its text)
        // into the next field, e.g. away from a password/incognito editor. Before super, which
        // would turn words still pending into real text.
        dictationController.cancelListening()
        super.onFinishInput()
        dictationController.resetUndoState()
        DictationSessionGate.release(DictationSessionGate.Owner.IME)
        suppressPrivacyForActiveSession = false
    }

    private fun switchInputMethod() {
        switchToPreviousInputMethod()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        val currentSettings = preferencesStore.settings.value
        EngineRuntimeManager.prewarmActiveModelAsync(
            context = this,
            activeModelKey = currentSettings.activeModelKey,
            languageCode = currentSettings.selectedLanguageCode,
            deviceRamMb = readSoldRamMb(this),
            useGpu = currentSettings.useGpuAcceleration,
            idleUnloadMinutes = currentSettings.effectiveIdleUnloadMinutes
        )
    }

    override fun onWindowHidden() {
        typing.reset()
        typing.generation++
        super.onWindowHidden()
        dictationController.cancelListening()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)

        val idleMinutes = preferencesStore.settings.value.effectiveIdleUnloadMinutes
        EngineRuntimeManager.scheduleIdleUnload(idleMinutes)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        dictationController.cancelListening()
        super.onFinishInputView(finishingInput)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        EngineRuntimeManager.onTrimMemory(level)
    }

    override fun onDestroy() {
        dictationController.cancelListening()
        preferencesStore.close()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        serviceScope.cancel()
        super.onDestroy()
    }
}
