package xyz.damt.eqho.overlay

import android.animation.ValueAnimator
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.MainActivity
import xyz.damt.eqho.R
import xyz.damt.eqho.accessibility.EqhoAccessibilityService
import xyz.damt.eqho.accessibility.shouldRepositionAnchoredBubble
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
import xyz.damt.eqho.ui.EqhoHaptics
import xyz.damt.eqho.ime.DictationSessionController
import xyz.damt.eqho.ime.DictationSessionGate
import xyz.damt.eqho.ime.DictationTextSink
import xyz.damt.eqho.ime.DictationUiState
import xyz.damt.eqho.ime.EngineRuntimeManager
import xyz.damt.eqho.share.VoiceNotesActivity
import xyz.damt.eqho.share.VoiceNotesFolder
import xyz.damt.eqho.theme.EqhoTheme
import xyz.damt.eqho.ui.InAppScratchpadBridge
import xyz.damt.eqho.ui.hardwareTierForRam
import xyz.damt.eqho.ui.readSoldRamMb

class EqhoOverlayService : Service(),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    companion object {
        const val ACTION_SHOW_BUBBLE = "xyz.damt.eqho.overlay.ACTION_SHOW_BUBBLE"
        const val ACTION_START_DICTATION = "xyz.damt.eqho.overlay.ACTION_START_DICTATION"
        const val ACTION_HIDE = "xyz.damt.eqho.overlay.ACTION_HIDE"

        private const val NOTIFICATION_CHANNEL_ID = "eqho_floating_pill"
        private const val NOTIFICATION_ID = 4102
        private const val RESULT_TOAST_CLIPBOARD_MS = 1_550L
        private const val RESULT_TOAST_DIRECT_INSERT_MS = 860L
        // Vertical clearance above the soft keyboard top so neither the idle floating Eqho button
        // nor the expanded pill ever covers WhatsApp / Messenger / Telegram chat input bars (~68dp).
        private const val COMPOSER_CLEARANCE_DP = 76f

        /** A keyboard that just opened may still grow, for example by its suggestion strip. */
        private const val KEYBOARD_SETTLE_MS = 1_500L
        private const val VOICE_NOTE_CHECK_MS = 4_000L

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private fun hasRequiredPermissions(context: Context): Boolean {
            val canDraw = Settings.canDrawOverlays(context)
            val hasMic = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            return canDraw && hasMic
        }

        fun startBubble(context: Context) {
            val appContext = context.applicationContext
            if (!hasRequiredPermissions(appContext)) return
            val intent = Intent(appContext, EqhoOverlayService::class.java).apply {
                action = ACTION_SHOW_BUBBLE
            }
            runCatching {
                ContextCompat.startForegroundService(appContext, intent)
            }
        }

        fun startQuickDictation(context: Context) {
            val appContext = context.applicationContext
            if (!hasRequiredPermissions(appContext)) return
            val intent = Intent(appContext, EqhoOverlayService::class.java).apply {
                action = ACTION_START_DICTATION
            }
            runCatching {
                ContextCompat.startForegroundService(appContext, intent)
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            val stopIntent = Intent(appContext, EqhoOverlayService::class.java)
            runCatching {
                appContext.stopService(stopIntent)
            }
        }
    }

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

    private lateinit var windowManager: WindowManager
    private val voiceNoteWaitingFlow = MutableStateFlow(false)
    private var voiceBubblePosition: Pair<Int, Int>? = null
    private var typingBubblePosition: Pair<Int, Int>? = null

    private lateinit var preferencesStore: EqhoPreferencesStore
    private lateinit var historyRepository: EqhoHistoryRepository
    private lateinit var audioRecorder: AndroidPcm16AudioRecorder
    private lateinit var dictationController: DictationSessionController
    private lateinit var analyticsClient: EqhoAnalyticsClient
    private lateinit var quotaStore: WeeklyQuotaStore
    private lateinit var entitlementProvider: EntitlementProvider

    private var overlayView: ComposeView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var foregroundStarted: Boolean = false
    private var launchedTransientFromTile: Boolean = false

    private var bubbleX: Int = 0
    private var bubbleY: Int = 0
    private var bubbleUserMoved: Boolean = false
    private var bubbleAnchoredForCurrentTypingSession: Boolean = false
    private var typingStartedAtMs: Long = 0L
    private var pillX: Int = 0
    private var pillY: Int = 0
    private var pillUserMovedInSession: Boolean = false
    private var pillPositionAnimator: ValueAnimator? = null

    private val displayModeFlow = MutableStateFlow(OverlayDisplayMode.BUBBLE)
    private val bubbleOnLeftEdgeFlow = MutableStateFlow(false)
    private val lastResultTextFlow = MutableStateFlow("")
    private val lastInsertWasDirectFlow = MutableStateFlow(false)
    private var resultToastJob: Job? = null

    private val overlayTextSink = object : DictationTextSink {
        override fun commitText(text: String): Boolean {
            if (InAppScratchpadBridge.isActive() && InAppScratchpadBridge.insertText(text)) {
                lastInsertWasDirectFlow.value = true
                return true
            }
            val insertedDirectly = if (EqhoAccessibilityService.isServiceConnected.value) {
                EqhoAccessibilityService.insertTextIntoFocusedField(text)
            } else {
                false
            }
            if (insertedDirectly) {
                lastInsertWasDirectFlow.value = true
                return true
            }
            lastInsertWasDirectFlow.value = false
            return copyToClipboard(text)
        }

        override fun deleteLastCommitted(charCount: Int): Boolean {
            if (InAppScratchpadBridge.isActive()) {
                return InAppScratchpadBridge.deleteLastChars(charCount)
            }
            return false
        }

        override fun copyToClipboard(text: String): Boolean {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return false
            val clip = ClipData.newPlainText("Eqho Dictation", text)
            clipboard.setPrimaryClip(clip)
            return true
        }

        override fun textBeforeCursor(): String {
            if (InAppScratchpadBridge.isActive()) {
                return InAppScratchpadBridge.charBeforeCursor()
            }
            return if (EqhoAccessibilityService.isServiceConnected.value) {
                EqhoAccessibilityService.charBeforeCursor()
            } else {
                ""
            }
        }

        override fun supportsLiveStreamingInsert(): Boolean =
            InAppScratchpadBridge.isActive() || EqhoAccessibilityService.isServiceConnected.value

        override fun commitLiveClause(text: String, prependSpace: Boolean): Boolean {
            if (InAppScratchpadBridge.isActive()) {
                val ok = InAppScratchpadBridge.insertText(
                    text = text,
                    forceLeadingSpace = prependSpace
                )
                if (ok) {
                    lastInsertWasDirectFlow.value = true
                }
                return ok
            }
            if (!EqhoAccessibilityService.isServiceConnected.value) return false
            val ok = EqhoAccessibilityService.insertTextIntoFocusedField(
                text = text,
                forceLeadingSpace = prependSpace
            )
            if (ok) {
                lastInsertWasDirectFlow.value = true
            }
            return ok
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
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
            textSink = overlayTextSink,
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
                // DictationSessionController finishes inference on Dispatchers.Default; hop back
                // to Main Looper before touching ValueAnimator, WindowManager, or haptics.
                serviceScope.launch(Dispatchers.Main.immediate) {
                    EqhoHaptics.perform(
                        this@EqhoOverlayService,
                        preferencesStore.settings.value.hapticsEnabled,
                        EqhoHaptics.Pattern.CONFIRM
                    )
                    handleOverlayTranscriptCommitted(
                        text = text,
                        durationMs = durationMs,
                        modelKey = modelKey,
                        languageCode = languageCode,
                        pasteFailed = pasteFailed
                    )
                }
            }
        }

        // Observe silent/empty finishes and glide glass pill smoothly into center when switching Listening -> Transcribing
        serviceScope.launch {
            var prevState: DictationUiState = DictationUiState.Idle
            dictationController.uiState.collect { current ->
                if (displayModeFlow.value == OverlayDisplayMode.EXPANDED_PILL &&
                    !pillUserMovedInSession &&
                    (prevState is DictationUiState.Listening) != (current is DictationUiState.Listening)
                ) {
                    val animateToCenter = prevState is DictationUiState.Listening &&
                        (current is DictationUiState.Transcribing || current is DictationUiState.LoadingModel)
                    anchorActivePillAboveKeyboard(
                        mode = OverlayDisplayMode.EXPANDED_PILL,
                        animateSlide = animateToCenter
                    )
                }
                if (prevState is DictationUiState.Transcribing &&
                    current is DictationUiState.Idle &&
                    displayModeFlow.value == OverlayDisplayMode.EXPANDED_PILL &&
                    resultToastJob?.isActive != true
                ) {
                    EngineRuntimeManager.scheduleIdleUnload(
                        preferencesStore.settings.value.effectiveIdleUnloadMinutes
                    )
                    collapseOrStopAfterTransientSession()
                }
                prevState = current
            }
        }

        // Strict keyboard-only floating button visibility:
        // Idle BUBBLE is shown ONLY when Accessibility confirms the soft keyboard is actively open.
        serviceScope.launch {
            var wasTyping = false
            combine(
                EqhoAccessibilityService.isServiceConnected,
                EqhoAccessibilityService.isTypingContextActive,
                preferencesStore.settings,
                displayModeFlow,
                voiceNoteWaitingFlow
            ) { serviceConnected, typingActive, settings, displayMode, voiceNoteWaiting ->
                val showWindow = OverlaySnapMath.shouldDisplayOverlayWindow(
                    displayMode = displayMode,
                    accessibilityConnected = serviceConnected,
                    typingContextActive = typingActive || voiceNoteWaiting
                )
                Triple(showWindow, typingActive, settings)
            }.collect { (showWindow, typingActive, settings) ->
                overlayView?.visibility = if (showWindow) View.VISIBLE else View.GONE
                if (typingActive && !wasTyping) {
                    bubbleAnchoredForCurrentTypingSession = false
                    typingStartedAtMs = SystemClock.elapsedRealtime()
                    if (!bubbleUserMoved && displayModeFlow.value == OverlayDisplayMode.BUBBLE) {
                        anchorBubbleAboveKeyboardEdge(force = true)
                    }
                    EngineRuntimeManager.prewarmActiveModelAsync(
                        context = this@EqhoOverlayService,
                        activeModelKey = settings.activeModelKey,
                        languageCode = settings.selectedLanguageCode,
                        deviceRamMb = readSoldRamMb(this@EqhoOverlayService),
                        useGpu = settings.useGpuAcceleration,
                        idleUnloadMinutes = settings.effectiveIdleUnloadMinutes
                    )
                } else if (!typingActive && wasTyping) {
                    bubbleAnchoredForCurrentTypingSession = false
                }
                wasTyping = typingActive
            }
        }

        // While a WhatsApp chat is open the same button offers voice notes, but only when a new one
        // is waiting. Nothing is looked up before the user connected WhatsApp's folder.
        serviceScope.launch {
            EqhoAccessibilityService.isWhatsAppChatOpen.collectLatest { chatOpen ->
                if (!chatOpen) {
                    setVoiceNoteWaiting(false)
                    return@collectLatest
                }
                while (true) {
                    setVoiceNoteWaiting(withContext(Dispatchers.IO) {
                        val hiddenUntilMs = preferencesStore.settings.value.voiceNotesHiddenUntilMs
                        VoiceNotesFolder.waiting(this@EqhoOverlayService, hiddenUntilMs).isNotEmpty()
                    })
                    delay(VOICE_NOTE_CHECK_MS)
                }
            }
        }

        // One dictation session at a time: release the gate once this overlay
        // session goes idle so the Eqho keyboard can dictate afterwards.
        serviceScope.launch {
            dictationController.uiState.collect { state ->
                val sessionActive = state is DictationUiState.Listening ||
                    state is DictationUiState.Transcribing ||
                    state is DictationUiState.LoadingModel
                if (!sessionActive) {
                    DictationSessionGate.release(DictationSessionGate.Owner.OVERLAY)
                }
            }
        }

        // Keep the compact active pill (and default idle tile) anchored cleanly above the live soft
        // keyboard while preventing top/bottom wiggling during keystrokes.
        serviceScope.launch {
            EqhoAccessibilityService.imeTopY.collect {
                val mode = displayModeFlow.value
                if (!pillUserMovedInSession &&
                    (mode == OverlayDisplayMode.EXPANDED_PILL || mode == OverlayDisplayMode.RESULT_TOAST)
                ) {
                    anchorActivePillAboveKeyboard(mode)
                } else if (!bubbleUserMoved && mode == OverlayDisplayMode.BUBBLE) {
                    anchorBubbleAboveKeyboardEdge(force = false)
                }
            }
        }

        initDefaultBubbleCoordinates()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_SHOW_BUBBLE

        if (action == ACTION_HIDE) {
            preferencesStore.updateSettings { it.copy(floatingPillEnabled = false) }
            stopSelf()
            return START_NOT_STICKY
        }

        val canDraw = Settings.canDrawOverlays(this)
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!canDraw || !hasMic) {
            launchMainActivity(initialTab = "dictate")
            stopSelf()
            return START_NOT_STICKY
        }

        if (!ensureForegroundStarted()) {
            launchMainActivity(initialTab = "dictate")
            stopSelf()
            return START_NOT_STICKY
        }

        if (!ensureOverlayWindowAttached()) {
            stopSelf()
            return START_NOT_STICKY
        }

        _isRunning.value = true
        notifyQuickSettingsTile()

        when (action) {
            ACTION_START_DICTATION -> {
                if (!preferencesStore.settings.value.floatingPillEnabled) {
                    launchedTransientFromTile = true
                }
                startOverlayDictation()
            }

            else -> {
                launchedTransientFromTile = false
                if (displayModeFlow.value != OverlayDisplayMode.EXPANDED_PILL) {
                    switchDisplayMode(OverlayDisplayMode.BUBBLE)
                }
                val latestSettings = preferencesStore.settings.value
                EngineRuntimeManager.prewarmActiveModelAsync(
                    context = this,
                    activeModelKey = latestSettings.activeModelKey,
                    languageCode = latestSettings.selectedLanguageCode,
                    deviceRamMb = readSoldRamMb(this),
                    useGpu = latestSettings.useGpuAcceleration,
                    idleUnloadMinutes = latestSettings.effectiveIdleUnloadMinutes
                )
            }
        }

        return START_NOT_STICKY
    }

    private fun ensureForegroundStarted(): Boolean {
        if (foregroundStarted) return true

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false

        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            "Eqho Floating Dictation",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Floating Eqho bubble for offline voice-to-text dictation"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)

        val notification = buildForegroundNotification()

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundStarted = true
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun buildForegroundNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            4100,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val hideIntent = Intent(this, EqhoOverlayService::class.java).apply {
            action = ACTION_HIDE
        }
        val hidePendingIntent = PendingIntent.getService(
            this,
            4101,
            hideIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_eqho_mic_tile)
            .setContentTitle("Eqho Floating Dictation")
            .setContentText("Tap floating bubble over any app to dictate offline")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openAppPendingIntent)
            .addAction(0, "Hide", hidePendingIntent)
            .build()
    }

    /** The voice note button keeps its own place, so it never moves the dictation button. */
    private fun setVoiceNoteWaiting(waiting: Boolean) {
        if (voiceNoteWaitingFlow.value == waiting) return
        if (waiting) {
            typingBubblePosition = bubbleX to bubbleY
            voiceBubblePosition?.let { (x, y) ->
                bubbleX = x
                bubbleY = y
            } ?: initDefaultBubbleCoordinates()
        } else {
            voiceBubblePosition = bubbleX to bubbleY
            typingBubblePosition?.let { (x, y) ->
                bubbleX = x
                bubbleY = y
            }
        }
        voiceNoteWaitingFlow.value = waiting
        // An open menu closes, so "Not now" can never turn into "Hide" under the finger.
        if (displayModeFlow.value == OverlayDisplayMode.BUBBLE || displayModeFlow.value == OverlayDisplayMode.MENU) {
            switchDisplayMode(OverlayDisplayMode.BUBBLE)
        }
    }

    private fun openVoiceNotes() {
        runCatching {
            startActivity(Intent(this, VoiceNotesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun initDefaultBubbleCoordinates() {
        val metrics = resources.displayMetrics
        val density = metrics.density
        val bubbleWindowPx = (60f * density).toInt()
        val edgeMarginPx = (10f * density).toInt()
        val topSafePx = (72f * density).toInt()
        val bottomSafePx = (140f * density).toInt()

        bubbleX = OverlaySnapMath.snapHorizontalEdgeX(
            currentX = metrics.widthPixels,
            viewWidthPx = bubbleWindowPx,
            screenWidthPx = metrics.widthPixels,
            edgeMarginPx = edgeMarginPx
        )
        bubbleOnLeftEdgeFlow.value = false
        bubbleY = OverlaySnapMath.clampVerticalY(
            y = (metrics.heightPixels * 0.38f).toInt(),
            viewHeightPx = bubbleWindowPx,
            screenHeightPx = metrics.heightPixels,
            topSafePx = topSafePx,
            bottomSafePx = bottomSafePx
        )
    }

    private fun ensureOverlayWindowAttached(): Boolean {
        if (overlayView != null) return true

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = bubbleX
            y = bubbleY
        }

        val composeView = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@EqhoOverlayService)
            setViewTreeViewModelStoreOwner(this@EqhoOverlayService)
            setViewTreeSavedStateRegistryOwner(this@EqhoOverlayService)
            setContent {
                val settings by preferencesStore.settings.collectAsState()
                val uiState by dictationController.uiState.collectAsState()
                val displayMode by displayModeFlow.collectAsState()
                val bubbleOnLeftEdge by bubbleOnLeftEdgeFlow.collectAsState()
                val lastResultText by lastResultTextFlow.collectAsState()
                val lastInsertWasDirect by lastInsertWasDirectFlow.collectAsState()
                val isAutoInsertConnected by EqhoAccessibilityService.isServiceConnected.collectAsState()
                val voiceNoteWaiting by voiceNoteWaitingFlow.collectAsState()

                val systemDark = isSystemInDarkTheme()
                val darkTheme = when (settings.themeMode) {
                    ThemeMode.DARK -> true
                    ThemeMode.LIGHT -> false
                    ThemeMode.SYSTEM -> systemDark
                }

                EqhoTheme(darkTheme = darkTheme) {
                    EqhoOverlayUi(
                        displayMode = displayMode,
                        uiState = uiState,
                        settings = settings,
                        bubbleOnLeftEdge = bubbleOnLeftEdge,
                        lastResultText = lastResultText,
                        lastInsertWasDirect = lastInsertWasDirect,
                        isAutoInsertConnected = isAutoInsertConnected,
                        voiceNoteWaiting = voiceNoteWaiting,
                        onBubbleTap = {
                            if (voiceNoteWaiting && displayMode != OverlayDisplayMode.EXPANDED_PILL) {
                                switchDisplayMode(OverlayDisplayMode.BUBBLE)
                                openVoiceNotes()
                            } else {
                                startOverlayDictation()
                            }
                        },
                        onBubbleLongPress = {
                            switchDisplayMode(OverlayDisplayMode.MENU)
                        },
                        onBubbleDragBy = { dxPx, dyPx ->
                            moveBubbleBy(dxPx, dyPx)
                        },
                        onBubbleDragEnd = {
                            snapBubbleToNearestEdge()
                        },
                        onPillDragBy = { dxPx, dyPx ->
                            moveActivePillBy(dxPx, dyPx)
                        },
                        onStopAndCopy = {
                            dictationController.stopAndTranscribe()
                        },
                        onCancelDictation = {
                            cancelOverlayDictation()
                        },
                        onRetryDictation = {
                            startOverlayDictation()
                        },
                        onOpenEqho = {
                            switchDisplayMode(OverlayDisplayMode.BUBBLE)
                            launchMainActivity(initialTab = "dictate")
                        },
                        onOpenModels = {
                            dictationController.cancelListening()
                            collapseOrStopAfterTransientSession()
                            launchMainActivity(initialTab = "models")
                        },
                        onOpenUpgrade = {
                            dictationController.cancelListening()
                            collapseOrStopAfterTransientSession()
                            launchMainActivity(initialTab = "dictate", openUpgrade = true)
                        },
                        onHideBubble = {
                            if (voiceNoteWaiting) {
                                preferencesStore.updateSettings {
                                    it.copy(voiceNotesHiddenUntilMs = System.currentTimeMillis())
                                }
                                switchDisplayMode(OverlayDisplayMode.BUBBLE)
                                setVoiceNoteWaiting(false)
                            } else {
                                preferencesStore.updateSettings { it.copy(floatingPillEnabled = false) }
                                stopSelf()
                            }
                        },
                        onDismissMenu = {
                            switchDisplayMode(OverlayDisplayMode.BUBBLE)
                        },
                        onDismissResultToast = {
                            resultToastJob?.cancel()
                            resultToastJob = null
                            collapseOrStopAfterTransientSession()
                        }
                    )
                }
            }
        }

        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED) &&
            !lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.RESUMED)
        ) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        return try {
            windowManager.addView(composeView, params)
            overlayView = composeView
            layoutParams = params
            val shouldShow = OverlaySnapMath.shouldDisplayOverlayWindow(
                displayMode = displayModeFlow.value,
                accessibilityConnected = EqhoAccessibilityService.isServiceConnected.value,
                typingContextActive = EqhoAccessibilityService.isTypingContextActive.value
            )
            composeView.visibility = if (shouldShow) View.VISIBLE else View.GONE
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun startOverlayDictation() {
        // One dictation session at a time: never record on top of a running
        // Eqho keyboard session.
        if (!DictationSessionGate.tryAcquire(DictationSessionGate.Owner.OVERLAY)) {
            return
        }
        resultToastJob?.cancel()
        resultToastJob = null
        lastInsertWasDirectFlow.value = false
        pillUserMovedInSession = false

        switchDisplayMode(OverlayDisplayMode.EXPANDED_PILL)

        val currentSettings = preferencesStore.settings.value
        val deviceRamMb = readSoldRamMb(this)
        val (activeKey, modelPath) = EngineRuntimeManager.resolveDictationModelForLanguage(
            context = this,
            activeModelKey = currentSettings.activeModelKey,
            languageCode = currentSettings.selectedLanguageCode,
            deviceRamMb = deviceRamMb
        )
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val quotaReached = !entitlementProvider.canStartDictation(quotaStore.currentSnapshot())
        if (quotaReached && currentSettings.analyticsEnabled && BuildConfig.POSTHOG_KEY.isNotBlank()) {
            analyticsClient.setOptIn(
                optIn = true,
                customDistinctId = currentSettings.analyticsDistinctId.takeIf { it.isNotBlank() }
            )
            analyticsClient.capture(
                event = "weekly_quota_reached",
                extraProps = listOf("source" to AnalyticsProp.from("overlay"))
            )
        }

        dictationController.startListening(
            modelPath = modelPath,
            modelKey = activeKey,
            languageCode = currentSettings.selectedLanguageCode,
            scriptChoices = currentSettings.scriptChoices,
            hasMicPermission = hasMic,
            vadAutoStopEnabled = currentSettings.vadAutoStopEnabled,
            vadSensitivity = currentSettings.vadSensitivity,
            removeFillers = currentSettings.removeFillers,
            voiceCommands = currentSettings.voiceCommands,
            useGpu = currentSettings.useGpuAcceleration,
            streamingClausesEnabled = currentSettings.streamingClausesEnabled,
            vadSilenceTimeoutMs = currentSettings.effectiveVadSilenceTimeoutMs.toLong(),
            quotaReached = quotaReached
        )
    }

    private fun cancelOverlayDictation() {
        resultToastJob?.cancel()
        resultToastJob = null
        dictationController.cancelListening()
        EngineRuntimeManager.scheduleIdleUnload(
            preferencesStore.settings.value.effectiveIdleUnloadMinutes
        )
        collapseOrStopAfterTransientSession()
    }

    private fun handleOverlayTranscriptCommitted(
        text: String,
        durationMs: Long,
        modelKey: String,
        languageCode: String,
        pasteFailed: Boolean
    ) {
        if (!entitlementProvider.isPro.value && durationMs > 0L) {
            quotaStore.recordDictationDuration(durationMs)
        }
        DictationStatsStore.get(this).record(text, durationMs)

        serviceScope.launch(Dispatchers.IO) {
            historyRepository.append(
                text = text,
                durationSeconds = durationMs / 1000.0,
                model = modelKey,
                lang = languageCode,
                pasteFailed = pasteFailed
            )
        }

        val currentSettings = preferencesStore.settings.value
        if (currentSettings.analyticsEnabled && BuildConfig.POSTHOG_KEY.isNotBlank()) {
            analyticsClient.setOptIn(
                optIn = true,
                customDistinctId = currentSettings.analyticsDistinctId.takeIf { it.isNotBlank() }
            )
            analyticsClient.capture(
                event = "dictation_completed",
                extraProps = listOf(
                    "source" to AnalyticsProp.from("overlay"),
                    "model" to AnalyticsProp.from(modelKey),
                    "language" to AnalyticsProp.from(languageCode),
                    "duration_ms" to AnalyticsProp.from(durationMs),
                    "paste_failed" to AnalyticsProp.from(pasteFailed)
                )
            )
        }

        EngineRuntimeManager.scheduleIdleUnload(currentSettings.effectiveIdleUnloadMinutes)

        lastResultTextFlow.value = text
        switchDisplayMode(OverlayDisplayMode.RESULT_TOAST)

        val toastDurationMs = if (lastInsertWasDirectFlow.value) {
            RESULT_TOAST_DIRECT_INSERT_MS
        } else {
            RESULT_TOAST_CLIPBOARD_MS
        }
        resultToastJob?.cancel()
        resultToastJob = serviceScope.launch {
            delay(toastDurationMs)
            collapseOrStopAfterTransientSession()
        }
    }

    private fun collapseOrStopAfterTransientSession() {
        if (launchedTransientFromTile && !preferencesStore.settings.value.floatingPillEnabled) {
            stopSelf()
        } else {
            launchedTransientFromTile = false
            switchDisplayMode(OverlayDisplayMode.BUBBLE)
        }
    }

    private fun cancelPillPositionAnimator() {
        val anim = pillPositionAnimator ?: return
        pillPositionAnimator = null
        if (Looper.myLooper() == Looper.getMainLooper()) {
            anim.cancel()
        } else {
            Handler(Looper.getMainLooper()).post { anim.cancel() }
        }
    }

    private fun switchDisplayMode(targetMode: OverlayDisplayMode) {
        cancelPillPositionAnimator()
        displayModeFlow.value = targetMode
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val metrics = resources.displayMetrics
        val density = metrics.density
        val edgeMarginPx = (10f * density).toInt()
        val topSafePx = (72f * density).toInt()

        when (targetMode) {
            OverlayDisplayMode.BUBBLE -> {
                params.x = bubbleX
                params.y = bubbleY
            }

            OverlayDisplayMode.MENU -> {
                val menuWidthPx = (192f * density).toInt()
                val menuHeightPx = (176f * density).toInt()
                val bottomSafePx = (140f * density).toInt()
                params.x = if (bubbleX + (30f * density).toInt() < metrics.widthPixels / 2) {
                    edgeMarginPx
                } else {
                    (metrics.widthPixels - menuWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
                }
                params.y = OverlaySnapMath.clampVerticalY(
                    y = bubbleY,
                    viewHeightPx = menuHeightPx,
                    screenHeightPx = metrics.heightPixels,
                    topSafePx = topSafePx,
                    bottomSafePx = bottomSafePx
                )
            }

            OverlayDisplayMode.EXPANDED_PILL,
            OverlayDisplayMode.RESULT_TOAST -> {
                if (pillUserMovedInSession) {
                    params.x = pillX
                    params.y = pillY
                } else {
                    val (centeredX, aboveKbY) = computeDefaultPillCoords(targetMode)
                    pillX = centeredX
                    pillY = aboveKbY
                    params.x = pillX
                    params.y = pillY
                }
            }
        }

        runCatching {
            windowManager.updateViewLayout(view, params)
        }
    }

    private fun computeDefaultPillCoords(mode: OverlayDisplayMode): Pair<Int, Int> {
        val metrics = resources.displayMetrics
        val density = metrics.density
        val currentUi = dictationController.uiState.value
        val isListening = currentUi is DictationUiState.Listening
        val isThinking = currentUi is DictationUiState.Transcribing || currentUi is DictationUiState.LoadingModel
        // Exact window footprints matching EqhoOverlayUi (116dp x 60dp pill + 50dp X + 50dp Check):
        // Listening: 116dp pill + 4dp + 50dp (X) + 4dp + 50dp (Check) + 12dp horiz pad = 236dp (edge-anchored)
        // Transcribing / Loading AND Result Orb share the exact same 128dp centered canvas so the
        // glass pill smoothly SDF-morphs 0% -> 100% into a centered circle with ZERO window jump!
        val estWidthDp = if (mode == OverlayDisplayMode.EXPANDED_PILL && isListening) {
            236f
        } else {
            128f
        }
        val pillWidthPx = (estWidthDp * density).toInt()
        val pillHeightPx = (68f * density).toInt()
        val bubbleWindowPx = (60f * density).toInt()
        val edgeMarginPx = (10f * density).toInt()
        val topSafePx = (48f * density).toInt()
        val bottomSafePx = (52f * density).toInt()

        if (mode == OverlayDisplayMode.RESULT_TOAST || isThinking) {
            return OverlaySnapMath.computeCenteredThinkingPillPosition(
                pillWidthPx = pillWidthPx,
                pillHeightPx = pillHeightPx,
                screenWidthPx = metrics.widthPixels,
                screenHeightPx = metrics.heightPixels,
                bubbleY = bubbleY,
                bubbleHeightPx = bubbleWindowPx,
                topSafePx = topSafePx,
                bottomSafePx = bottomSafePx
            )
        }

        return OverlaySnapMath.computeEdgeAnchoredPillPosition(
            pillWidthPx = pillWidthPx,
            pillHeightPx = pillHeightPx,
            screenWidthPx = metrics.widthPixels,
            screenHeightPx = metrics.heightPixels,
            bubbleX = bubbleX,
            bubbleY = bubbleY,
            bubbleWidthPx = bubbleWindowPx,
            bubbleHeightPx = bubbleWindowPx,
            edgeMarginPx = edgeMarginPx,
            topSafePx = topSafePx,
            bottomSafePx = bottomSafePx
        )
    }

    private fun anchorBubbleAboveKeyboardEdge(force: Boolean = false) {
        val imeTop = EqhoAccessibilityService.imeTopY.value
        if (imeTop <= 0) return
        val metrics = resources.displayMetrics
        val density = metrics.density
        val bubbleWindowPx = (60f * density).toInt()
        if (!force && !shouldRepositionAnchoredBubble(
                alreadyAnchoredInSession = bubbleAnchoredForCurrentTypingSession,
                currentBubbleY = bubbleY,
                bubbleHeightPx = bubbleWindowPx,
                imeTopY = imeTop,
                density = density,
                keyboardSettling = SystemClock.elapsedRealtime() - typingStartedAtMs < KEYBOARD_SETTLE_MS
            )
        ) {
            return
        }
        val edgeMarginPx = (10f * density).toInt()
        val topSafePx = (64f * density).toInt()
        val bottomSafePx = (52f * density).toInt()
        val composerClearancePx = (COMPOSER_CLEARANCE_DP * density).toInt()
        val targetX = OverlaySnapMath.snapHorizontalEdgeX(
            currentX = metrics.widthPixels,
            viewWidthPx = bubbleWindowPx,
            screenWidthPx = metrics.widthPixels,
            edgeMarginPx = edgeMarginPx
        )
        val targetY = OverlaySnapMath.clampVerticalY(
            y = imeTop - bubbleWindowPx - composerClearancePx,
            viewHeightPx = bubbleWindowPx,
            screenHeightPx = metrics.heightPixels,
            topSafePx = topSafePx,
            bottomSafePx = bottomSafePx
        )
        bubbleAnchoredForCurrentTypingSession = true
        if (targetX == bubbleX && targetY == bubbleY) return
        bubbleX = targetX
        bubbleY = targetY
        bubbleOnLeftEdgeFlow.value = (bubbleX + bubbleWindowPx / 2) < (metrics.widthPixels / 2)
        val view = overlayView ?: return
        val params = layoutParams ?: return
        if (displayModeFlow.value == OverlayDisplayMode.BUBBLE) {
            params.x = bubbleX
            params.y = bubbleY
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    private fun anchorActivePillAboveKeyboard(
        mode: OverlayDisplayMode,
        animateSlide: Boolean = false
    ) {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val (targetX, targetY) = computeDefaultPillCoords(mode)
        cancelPillPositionAnimator()

        val startX = params.x
        val startY = params.y
        if (animateSlide && (startX != targetX || startY != targetY)) {
            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 220L
                interpolator = DecelerateInterpolator(2.0f)
                addUpdateListener { anim ->
                    val frac = anim.animatedValue as Float
                    val curX = (startX + (targetX - startX) * frac).toInt()
                    val curY = (startY + (targetY - startY) * frac).toInt()
                    pillX = curX
                    pillY = curY
                    params.x = curX
                    params.y = curY
                    runCatching {
                        windowManager.updateViewLayout(view, params)
                    }
                }
            }
            pillPositionAnimator = animator
            animator.start()
            return
        }

        pillX = targetX
        pillY = targetY
        params.x = pillX
        params.y = pillY
        runCatching {
            windowManager.updateViewLayout(view, params)
        }
    }

    private fun moveActivePillBy(dxPx: Int, dyPx: Int) {
        val mode = displayModeFlow.value
        if (mode != OverlayDisplayMode.EXPANDED_PILL && mode != OverlayDisplayMode.RESULT_TOAST) return
        cancelPillPositionAnimator()
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val metrics = resources.displayMetrics
        val density = metrics.density
        val pillWidthPx = view.width.takeIf { it > 0 } ?: (184f * density).toInt()
        val pillHeightPx = view.height.takeIf { it > 0 } ?: (43f * density).toInt()
        val topSafePx = (36f * density).toInt()
        val bottomSafePx = (36f * density).toInt()

        pillUserMovedInSession = true
        val maxX = (metrics.widthPixels - pillWidthPx).coerceAtLeast(0)
        pillX = (pillX + dxPx).coerceIn(0, maxX)
        pillY = OverlaySnapMath.clampVerticalY(
            y = pillY + dyPx,
            viewHeightPx = pillHeightPx,
            screenHeightPx = metrics.heightPixels,
            topSafePx = topSafePx,
            bottomSafePx = bottomSafePx
        )

        params.x = pillX
        params.y = pillY
        runCatching {
            windowManager.updateViewLayout(view, params)
        }
    }

    private fun moveBubbleBy(dxPx: Int, dyPx: Int) {
        if (displayModeFlow.value != OverlayDisplayMode.BUBBLE) return
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val metrics = resources.displayMetrics
        val density = metrics.density
        val bubbleWindowPx = view.width.takeIf { it > 0 } ?: (60f * density).toInt()
        val topSafePx = (56f * density).toInt()
        val bottomSafePx = (96f * density).toInt()

        val maxX = (metrics.widthPixels - bubbleWindowPx).coerceAtLeast(0)
        if (!voiceNoteWaitingFlow.value) bubbleUserMoved = true
        bubbleX = (bubbleX + dxPx).coerceIn(0, maxX)
        bubbleY = OverlaySnapMath.clampVerticalY(
            y = bubbleY + dyPx,
            viewHeightPx = bubbleWindowPx,
            screenHeightPx = metrics.heightPixels,
            topSafePx = topSafePx,
            bottomSafePx = bottomSafePx
        )

        params.x = bubbleX
        params.y = bubbleY
        runCatching {
            windowManager.updateViewLayout(view, params)
        }
    }

    private fun snapBubbleToNearestEdge() {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val metrics = resources.displayMetrics
        val density = metrics.density
        val bubbleWindowPx = view.width.takeIf { it > 0 } ?: (60f * density).toInt()
        val edgeMarginPx = (10f * density).toInt()
        val topSafePx = (56f * density).toInt()
        val bottomSafePx = (96f * density).toInt()

        bubbleX = OverlaySnapMath.snapHorizontalEdgeX(
            currentX = bubbleX,
            viewWidthPx = bubbleWindowPx,
            screenWidthPx = metrics.widthPixels,
            edgeMarginPx = edgeMarginPx
        )
        bubbleOnLeftEdgeFlow.value = (bubbleX + bubbleWindowPx / 2) < (metrics.widthPixels / 2)
        bubbleY = OverlaySnapMath.clampVerticalY(
            y = bubbleY,
            viewHeightPx = bubbleWindowPx,
            screenHeightPx = metrics.heightPixels,
            topSafePx = topSafePx,
            bottomSafePx = bottomSafePx
        )

        if (displayModeFlow.value == OverlayDisplayMode.BUBBLE) {
            params.x = bubbleX
            params.y = bubbleY
            runCatching {
                windowManager.updateViewLayout(view, params)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        snapBubbleToNearestEdge()
        if (displayModeFlow.value != OverlayDisplayMode.BUBBLE) {
            switchDisplayMode(displayModeFlow.value)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        EngineRuntimeManager.onTrimMemory(level)
    }

    private fun launchMainActivity(
        initialTab: String,
        openUpgrade: Boolean = false
    ) {
        runCatching {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(MainActivity.EXTRA_INITIAL_TAB, initialTab)
                if (openUpgrade) {
                    putExtra(MainActivity.EXTRA_OPEN_UPGRADE, true)
                }
            }
            startActivity(intent)
        }
    }

    private fun notifyQuickSettingsTile() {
        runCatching {
            TileService.requestListeningState(
                this,
                ComponentName(this, EqhoTileService::class.java)
            )
        }
    }

    override fun onDestroy() {
        cancelPillPositionAnimator()
        resultToastJob?.cancel()
        resultToastJob = null

        if (::dictationController.isInitialized) {
            dictationController.cancelListening()
        }

        overlayView?.let { view ->
            runCatching {
                windowManager.removeViewImmediate(view)
            }
        }
        overlayView = null
        layoutParams = null

        _isRunning.value = false
        notifyQuickSettingsTile()

        if (::preferencesStore.isInitialized) {
            val idleMinutes = preferencesStore.settings.value.effectiveIdleUnloadMinutes
            EngineRuntimeManager.scheduleIdleUnload(idleMinutes)
            preferencesStore.close()
        }

        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        store.clear()
        serviceScope.cancel()
        super.onDestroy()
    }
}
