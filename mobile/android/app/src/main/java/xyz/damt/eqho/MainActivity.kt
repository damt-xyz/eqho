package xyz.damt.eqho

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.damt.eqho.analytics.AnalyticsConfig
import xyz.damt.eqho.analytics.AnalyticsProp
import xyz.damt.eqho.analytics.EqhoAnalyticsClient
import xyz.damt.eqho.audio.AudioFileTranscriber
import xyz.damt.eqho.data.DictationStatsStore
import xyz.damt.eqho.data.EqhoHistoryRepository
import xyz.damt.eqho.data.EqhoHistoryRepositoryFactory
import xyz.damt.eqho.data.EqhoPreferencesStore
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.NativeInitCrashGuard
import xyz.damt.eqho.data.ThemeMode
import xyz.damt.eqho.data.TranscribedFileStore
import xyz.damt.eqho.data.historyFile
import java.io.File
import xyz.damt.eqho.diagnostics.DiagnosticLevel
import xyz.damt.eqho.diagnostics.EqhoDiagnostics
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.entitlement.EntitlementProvider
import xyz.damt.eqho.entitlement.EqhoBillingConfig
import xyz.damt.eqho.entitlement.EqhoEntitlementRuntime
import xyz.damt.eqho.entitlement.WeeklyQuotaStore
import xyz.damt.eqho.ime.EngineRuntimeManager
import xyz.damt.eqho.models.ModelDownloadManager
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.overlay.EqhoOverlayService
import xyz.damt.eqho.theme.EqhoTheme
import xyz.damt.eqho.ui.DashboardScreen
import xyz.damt.eqho.ui.DashboardTab
import xyz.damt.eqho.ui.LocalEqhoHapticsEnabled
import xyz.damt.eqho.ui.OnboardingFlow
import xyz.damt.eqho.ui.canDrawOverlays
import xyz.damt.eqho.ui.hardwareTierForRam
import xyz.damt.eqho.ui.migrateSavedModelKey
import xyz.damt.eqho.ui.normalizeToVerifiedLanguageCode
import xyz.damt.eqho.ui.readDeviceRamMb
import xyz.damt.eqho.ui.readPhoneProfile
import xyz.damt.eqho.ui.readSoldRamMb
import xyz.damt.eqho.ui.startupSwitchFromGlobalMini

/**
 * Decides whether the onboarding guide opens automatically. The guide auto-opens only
 * on the very first launch: `onboardingDone` is marked the moment the guide is first
 * shown, so relaunching after leaving halfway goes straight to the app. Explicit
 * reopen requests (Settings rerun, [EXTRA_SHOW_ONBOARDING]) set [forceOnboarding]
 * and always win.
 */
internal fun shouldShowOnboarding(onboardingShownOnce: Boolean, forceOnboarding: Boolean): Boolean =
    !onboardingShownOnce || forceOnboarding

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_INITIAL_TAB = "xyz.damt.eqho.EXTRA_INITIAL_TAB"
        const val EXTRA_SHOW_ONBOARDING = "xyz.damt.eqho.EXTRA_SHOW_ONBOARDING"
        const val EXTRA_ONBOARDING_PAGE = "xyz.damt.eqho.EXTRA_ONBOARDING_PAGE"
        const val EXTRA_OPEN_UPGRADE = "xyz.damt.eqho.EXTRA_OPEN_UPGRADE"
    }

    private lateinit var preferencesStore: EqhoPreferencesStore
    private lateinit var historyRepository: EqhoHistoryRepository
    private lateinit var modelDownloadManager: ModelDownloadManager
    private lateinit var entitlementProvider: EntitlementProvider
    private lateinit var quotaStore: WeeklyQuotaStore
    private lateinit var analyticsClient: EqhoAnalyticsClient
    private lateinit var audioFileTranscriber: AudioFileTranscriber

    private val requestedTabFlow = MutableStateFlow<DashboardTab?>(null)
    private val forceOnboardingFlow = MutableStateFlow(false)
    private val requestedOnboardingPageFlow = MutableStateFlow<Int?>(null)
    private val requestedOpenUpgradeFlow = MutableStateFlow(false)
    private val pendingSharedAudioUriFlow = MutableStateFlow<Uri?>(null)
    private val downloadStatesFlow = MutableStateFlow<Map<String, ModelDownloadProgress>>(emptyMap())
    private val offlineStorageBytesFlow = MutableStateFlow(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                AndroidColor.TRANSPARENT,
                AndroidColor.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                AndroidColor.TRANSPARENT,
                AndroidColor.TRANSPARENT
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        super.onCreate(savedInstanceState)

        parseInitialTab(intent)?.let { requestedTabFlow.value = it }
        parseOnboardingExtras(intent)
        parseUpgradeExtra(intent)
        parseSharedAudioIntent(intent)

        EqhoDiagnostics.init(applicationContext)
        EngineRuntimeManager.bindAppContext(applicationContext)
        EngineRuntimeManager.initialize(applicationInfo.nativeLibraryDir)

        val deviceRamMb = readSoldRamMb(this)
        preferencesStore = EqhoPreferencesStore(this)
        historyRepository = EqhoHistoryRepositoryFactory.create(historyFile(this).absolutePath)
        modelDownloadManager = ModelDownloadManager(this)
        entitlementProvider = EqhoEntitlementRuntime.entitlementProvider(this)
        quotaStore = EqhoEntitlementRuntime.quotaStore(this)

        // Boot crash-loop fuse: if a prior native Vulkan/model init terminated the process via
        // exit(1)/SIGABRT/SIGSEGV, automatically disable experimental GPU and suppress auto-prewarm
        // for this launch so the app always opens cleanly.
        val interruptedInit = NativeInitCrashGuard.consumeInterruptedInit(applicationContext)
        if (interruptedInit != null) {
            if (interruptedInit.usedGpu) {
                preferencesStore.updateSettings { it.copy(useGpuAcceleration = false) }
                val notice = "Vulkan GPU driver exited unexpectedly during model load. Automatically switched back to fast CPU mode."
                EqhoDiagnostics.record("CrashGuard", notice, DiagnosticLevel.WARN)
                EngineRuntimeManager.reportDiagnosticNotice(
                    message = notice,
                    suppressAutoPrewarm = true
                )
            } else {
                val notice = "Previous background model warm-up exited unexpectedly. Tap Pre-warm Engine to retry."
                EqhoDiagnostics.record("CrashGuard", notice, DiagnosticLevel.WARN)
                EngineRuntimeManager.reportDiagnosticNotice(
                    message = notice,
                    suppressAutoPrewarm = true
                )
            }
        }

        val initialSettings = preferencesStore.settings.value

        // The guide auto-opens only on the very first launch: mark it shown the moment
        // this launch opens it, so relaunching after leaving halfway goes straight to
        // the app. Unfinished setup stays covered by the Dictate "Finish setup" card;
        // Settings rerun and EXTRA_SHOW_ONBOARDING reopen the guide explicitly.
        val openOnboardingOnLaunch = shouldShowOnboarding(
            onboardingShownOnce = initialSettings.onboardingDone,
            forceOnboarding = forceOnboardingFlow.value
        )
        if (!initialSettings.onboardingDone) {
            preferencesStore.updateSettings { it.copy(onboardingDone = true) }
        }

        EqhoDiagnostics.record(
            tag = "App",
            message = "Started v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}) ram=${deviceRamMb / 1024}GB(sold) rawRam=${readDeviceRamMb(this)}MB " +
                "model=${initialSettings.activeModelKey.ifBlank { "<auto>" }} lang=${initialSettings.selectedLanguageCode} " +
                "gpu=${initialSettings.useGpuAcceleration} streaming=${initialSettings.streamingClausesEnabled}"
        )
        analyticsClient = EqhoAnalyticsClient(
            AnalyticsConfig(
                apiKey = BuildConfig.POSTHOG_KEY,
                appName = "eqho",
                appVersion = BuildConfig.VERSION_NAME,
                edition = BuildConfig.EDITION,
                hardwareTier = hardwareTierForRam(deviceRamMb),
                enabled = initialSettings.analyticsEnabled,
                distinctId = initialSettings.analyticsDistinctId
            )
        )

        // Ensure persisted distinctId stays synchronized if analytics was opted in
        if (initialSettings.analyticsEnabled && initialSettings.analyticsDistinctId.isBlank()) {
            val generatedId = analyticsClient.getDistinctId()
            if (generatedId.isNotBlank()) {
                preferencesStore.updateSettings {
                    it.copy(analyticsEnabled = true, analyticsDistinctId = generatedId)
                }
            }
        }

        // Purge expired Recently Deleted entries once on startup
        lifecycleScope.launch(Dispatchers.IO) {
            historyRepository.purgeExpiredTrash(initialSettings.historyTrashDays)
            offlineStorageBytesFlow.value = modelDownloadManager.totalOfflineStorageBytes()
        }

        // Strictly no-op when analyticsEnabled == false or POSTHOG_KEY is blank
        analyticsClient.capture("app_started")

        audioFileTranscriber = AudioFileTranscriber(
            appContext = applicationContext,
            historyRepository = historyRepository,
            archiveStore = TranscribedFileStore(File(filesDir, "transcribed_files.json")),
            entitlementProvider = entitlementProvider,
            quotaStore = quotaStore,
            onAnalyticsEvent = { event, props -> analyticsClient.capture(event, props) }
        )

        // Observe false -> true unlock transition during this session to track conversion (opt-in only)
        lifecycleScope.launch {
            var wasPro = entitlementProvider.isPro.value
            entitlementProvider.isPro.collect { nowPro ->
                if (!wasPro && nowPro) {
                    analyticsClient.capture(
                        event = "purchase_completed",
                        extraProps = listOf(
                            "product_id" to AnalyticsProp.from(EqhoBillingConfig.PRODUCT_ID_UNLIMITED)
                        )
                    )
                }
                wasPro = nowPro
            }
        }

        // Proactively warm installed model in the background after the first frame renders,
        // unless the boot crash-loop fuse just recovered from an interrupted native init.
        if (interruptedInit == null) {
            lifecycleScope.launch {
                delay(600L)
                val latest = preferencesStore.settings.value
                EngineRuntimeManager.prewarmActiveModelAsync(
                    context = this@MainActivity,
                    activeModelKey = latest.activeModelKey,
                    languageCode = latest.selectedLanguageCode,
                    deviceRamMb = deviceRamMb,
                    useGpu = latest.useGpuAcceleration,
                    idleUnloadMinutes = latest.effectiveIdleUnloadMinutes
                )
            }
        }

        // Restore / auto-start Floating Eqho button whenever enabled (default ON) and permissions are granted
        ensureFloatingBubbleRunningIfReady()

        val engine = EngineRuntimeManager.engine
        val models = engine.listMobileModels(deviceRamMb)
        val languages = engine.listLanguages()
        val recommendedModelKey = engine.recommendedModelKey(deviceRamMb)
        val coreVersion = engine.coreVersion()

        // Migrate any retired/experimental saved language cleanly back to a verified language
        val normalizedLang = normalizeToVerifiedLanguageCode(initialSettings.selectedLanguageCode)
        if (!normalizedLang.equals(initialSettings.selectedLanguageCode, ignoreCase = true)) {
            preferencesStore.updateSettings { it.copy(selectedLanguageCode = normalizedLang) }
        }

        // Migrate a model key retired from the catalog (saved by an older dev build) to the
        // recommended model for the saved language. Model files on disk are never touched.
        if (initialSettings.activeModelKey.isNotBlank()) {
            val migratedModelKey = migrateSavedModelKey(
                savedModelKey = initialSettings.activeModelKey,
                availableModelKeys = models.map { it.key },
                languageCode = normalizedLang,
                deviceRamMb = deviceRamMb
            )
            if (!migratedModelKey.equals(initialSettings.activeModelKey, ignoreCase = true)) {
                preferencesStore.updateSettings { it.copy(activeModelKey = migratedModelKey) }
            }
        }

        // Global Mini is no longer offered in a build with sherpa models (EQ-H7): a phone still
        // set to it moves to the best installed Parakeet model for its language. With none
        // installed the setting stays and Global Mini keeps dictating until one is downloaded.
        startupSwitchFromGlobalMini(
            activeModelKey = preferencesStore.settings.value.activeModelKey,
            languageCode = normalizedLang,
            installedKeys = modelDownloadManager.installedModels(models).map { it.key },
            availableModelKeys = models.map { it.key },
            deviceRamMb = deviceRamMb,
            phone = readPhoneProfile(deviceRamMb)
        )?.let { switch ->
            preferencesStore.updateSettings {
                it.copy(activeModelKey = switch.modelKey, dictationQuality = switch.quality.token)
            }
        }

        // WorkManager answers a moment later; without this the first frames ask to download a
        // model that is already there.
        downloadStatesFlow.value = modelDownloadManager.installedStates(models)

        // Observe WorkManager model download transitions & storage usage
        lifecycleScope.launch {
            val previousStatuses = mutableMapOf<String, ModelDownloadStatus>()
            modelDownloadManager.observeDownloads(models).collect { currentMap ->
                downloadStatesFlow.value = currentMap

                for ((modelKey, progress) in currentMap) {
                    val prev = previousStatuses[modelKey]
                    if (prev != null &&
                        prev != ModelDownloadStatus.INSTALLED &&
                        progress.status == ModelDownloadStatus.INSTALLED
                    ) {
                        if (preferencesStore.settings.value.activeModelKey.isBlank()) {
                            preferencesStore.updateSettings { it.copy(activeModelKey = modelKey) }
                        }
                        val latestSettings = preferencesStore.settings.value
                        val effectiveKey = latestSettings.activeModelKey.ifBlank { modelKey }
                        if (effectiveKey == modelKey) {
                            EngineRuntimeManager.prewarmActiveModelAsync(
                                context = this@MainActivity,
                                activeModelKey = effectiveKey,
                                languageCode = latestSettings.selectedLanguageCode,
                                deviceRamMb = deviceRamMb,
                                useGpu = latestSettings.useGpuAcceleration,
                                idleUnloadMinutes = latestSettings.effectiveIdleUnloadMinutes
                            )
                        }
                        analyticsClient.capture(
                            event = "model_downloaded",
                            extraProps = listOf("model" to AnalyticsProp.from(modelKey))
                        )
                    } else if (prev == null &&
                        progress.status == ModelDownloadStatus.INSTALLED &&
                        preferencesStore.settings.value.activeModelKey.isBlank()
                    ) {
                        preferencesStore.updateSettings { it.copy(activeModelKey = modelKey) }
                        val latestSettings = preferencesStore.settings.value
                        EngineRuntimeManager.prewarmActiveModelAsync(
                            context = this@MainActivity,
                            activeModelKey = modelKey,
                            languageCode = latestSettings.selectedLanguageCode,
                            deviceRamMb = deviceRamMb,
                            useGpu = latestSettings.useGpuAcceleration,
                            idleUnloadMinutes = latestSettings.effectiveIdleUnloadMinutes
                        )
                    }
                    previousStatuses[modelKey] = progress.status
                }

                offlineStorageBytesFlow.value = withContext(Dispatchers.IO) {
                    modelDownloadManager.totalOfflineStorageBytes()
                }
            }
        }

        setContent {
            val requestedTab by requestedTabFlow.collectAsState()
            val forceOnboarding by forceOnboardingFlow.collectAsState()
            val requestedOnboardingPage by requestedOnboardingPageFlow.collectAsState()
            val requestedOpenUpgrade by requestedOpenUpgradeFlow.collectAsState()
            val pendingSharedAudioUri by pendingSharedAudioUriFlow.collectAsState()
            val settings by preferencesStore.settings.collectAsState()
            val weeklyQuota by quotaStore.snapshot.collectAsState()
            val dictationStats by DictationStatsStore.get(this).stats.collectAsState()
            val downloadStates by downloadStatesFlow.collectAsState()
            val offlineStorageBytes by offlineStorageBytesFlow.collectAsState()

            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (settings.themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> systemDark
            }

            val insetsController = remember(window) {
                WindowCompat.getInsetsController(window, window.decorView)
            }
            SideEffect {
                insetsController.isAppearanceLightStatusBars = !darkTheme
                insetsController.isAppearanceLightNavigationBars = !darkTheme
            }

            val stableModels = remember(deviceRamMb) { models }
            val stableLanguages = remember { languages }

            fun selectLanguage(code: String) {
                preferencesStore.updateSelectedLanguage(code)
                val choices = xyz.damt.eqho.ui.downloadChoices(code, "", deviceRamMb, stableModels)
                val model = listOfNotNull(choices.selected)
                    .plus(choices.alternatives)
                    .firstOrNull { modelDownloadManager.isModelInstalled(it) } ?: return
                val option = xyz.damt.eqho.ui.qualityOptionsForLanguage(code, deviceRamMb, stableModels.map { it.key })
                    .firstOrNull { it.modelKey == model.key } ?: return
                val id = xyz.damt.eqho.ui.DownloadedCard(code, option.quality, model.key).id
                applySettingsAndPrewarm(deviceRamMb) { current ->
                    current.copy(
                        activeModelKey = model.key,
                        dictationQuality = option.quality.token,
                        downloadedCards = current.downloadedCards + id
                    )
                }
            }

            // The guide opens automatically only on the very first launch; the two
            // explicit reopen paths flip it back on. Saved state keeps an in-progress
            // guide open across rotation / activity recreation.
            var onboardingVisible by rememberSaveable { mutableStateOf(openOnboardingOnLaunch) }
            LaunchedEffect(forceOnboarding) {
                if (forceOnboarding) onboardingVisible = true
            }
            LaunchedEffect(settings.onboardingDone) {
                if (!settings.onboardingDone) {
                    // Settings rerun flips onboardingDone false; reopen and re-mark shown.
                    onboardingVisible = true
                    preferencesStore.updateSettings { it.copy(onboardingDone = true) }
                }
            }

            EqhoTheme(darkTheme = darkTheme) {
                CompositionLocalProvider(LocalEqhoHapticsEnabled provides settings.hapticsEnabled) {
                if (onboardingVisible) {
                    OnboardingFlow(
                        initialPage = requestedOnboardingPage ?: 0,
                        settings = settings,
                        deviceRamMb = deviceRamMb,
                        languages = stableLanguages,
                        models = stableModels,
                        downloadStates = downloadStates,
                        onAnalyticsOptInChanged = { enabled ->
                            handleAnalyticsOptInChanged(enabled)
                        },
                        onUpdateSettings = { transform ->
                            applySettingsAndPrewarm(deviceRamMb, transform)
                        },
                        onSelectLanguage = ::selectLanguage,
                        onSelectModel = select@{ key ->
                            val model = stableModels.firstOrNull { it.key == key } ?: return@select
                            if (!xyz.damt.eqho.ui.canEnqueueDownload(model, stableModels, deviceRamMb)) return@select
                            applySettingsAndPrewarm(deviceRamMb) { current ->
                                val option = xyz.damt.eqho.ui.qualityOptionsForLanguage(current.selectedLanguageCode, 0L, stableModels.map { it.key }).firstOrNull { it.modelKey == key }
                                val id = option?.let { xyz.damt.eqho.ui.DownloadedCard(current.selectedLanguageCode, it.quality, key).id }
                                current.copy(activeModelKey = key, dictationQuality = option?.quality?.token.orEmpty(),
                                    downloadedCards = if (id != null && stableModels.firstOrNull { it.key == key }?.let { modelDownloadManager.isModelInstalled(it) } == true) current.downloadedCards + id else current.downloadedCards)
                            }
                        },
                        onDownloadModel = { model ->
                            enqueueOwnedDownload(model, stableModels)
                        },
                        onCancelDownload = { model ->
                            modelDownloadManager.cancelDownload(model, deletePartial = true)
                        },
                        onFinishOnboarding = { selectedModelKey ->
                            onboardingVisible = false
                            forceOnboardingFlow.value = false
                            requestedOnboardingPageFlow.value = null
                            applySettingsAndPrewarm(deviceRamMb) { current ->
                                val qualityToken = if (selectedModelKey.isNotBlank()) {
                                    xyz.damt.eqho.ui.qualityOptionsForLanguage(
                                        current.selectedLanguageCode,
                                        0L,
                                        stableModels.map { it.key }
                                    ).firstOrNull { it.modelKey == selectedModelKey }?.quality?.token
                                } else {
                                    null
                                }
                                current.copy(
                                    onboardingDone = true,
                                    floatingPillEnabled = true,
                                    activeModelKey = selectedModelKey,
                                    dictationQuality = qualityToken ?: current.dictationQuality
                                )
                            }
                            val finished = preferencesStore.settings.value
                            analyticsClient.capture(
                                event = "onboarding_completed",
                                extraProps = listOf(
                                    "model" to AnalyticsProp.from(finished.activeModelKey),
                                    "language" to AnalyticsProp.from(finished.selectedLanguageCode)
                                )
                            )
                            ensureFloatingBubbleRunningIfReady()
                        }
                    )
                } else {
                    DashboardScreen(
                        requestedTab = requestedTab,
                        onRequestedTabConsumed = { requestedTabFlow.value = null },
                        requestedOpenUpgrade = requestedOpenUpgrade,
                        onRequestedOpenUpgradeConsumed = { requestedOpenUpgradeFlow.value = false },
                        pendingSharedAudioUri = pendingSharedAudioUri,
                        onSharedAudioUriConsumed = { pendingSharedAudioUriFlow.value = null },
                        audioFileTranscriber = audioFileTranscriber,
                        settings = settings,
                        weeklyQuota = weeklyQuota,
                        dictationStats = dictationStats,
                        quotaStore = quotaStore,
                        deviceRamMb = deviceRamMb,
                        coreVersion = coreVersion,
                        languages = stableLanguages,
                        models = stableModels,
                        recommendedModelKey = recommendedModelKey,
                        downloadStates = downloadStates,
                        offlineStorageBytes = offlineStorageBytes,
                        historyRepository = historyRepository,
                        entitlementProvider = entitlementProvider,
                        onUpdateSettings = { transform ->
                            applySettingsAndPrewarm(deviceRamMb, transform)
                        },
                        onSelectLanguage = ::selectLanguage,
                        onAnalyticsOptInChanged = { enabled ->
                            handleAnalyticsOptInChanged(enabled)
                        },
                        onAnalyticsEvent = { event, props ->
                            analyticsClient.capture(event, props)
                        },
                        onRetentionChanged = { days ->
                            preferencesStore.updateSettings { it.copy(historyTrashDays = days) }
                            lifecycleScope.launch(Dispatchers.IO) {
                                historyRepository.purgeExpiredTrash(days)
                            }
                        },
                        onDownloadModel = { model ->
                            enqueueOwnedDownload(model, stableModels)
                        },
                        onCancelDownload = { model ->
                            modelDownloadManager.cancelDownload(model, deletePartial = true)
                        },
                        onDeleteModel = { model ->
                            handleDeleteModel(model, stableModels)
                        }
                    )
                }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::preferencesStore.isInitialized) {
            ensureFloatingBubbleRunningIfReady()
        }
        if (::entitlementProvider.isInitialized) {
            entitlementProvider.refreshPurchases(userInitiated = false)
        }
        if (::quotaStore.isInitialized) {
            quotaStore.currentSnapshot()
        }
        DictationStatsStore.get(this).refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseInitialTab(intent)?.let { requestedTabFlow.value = it }
        parseOnboardingExtras(intent)
        parseUpgradeExtra(intent)
        parseSharedAudioIntent(intent)
    }

    private fun parseSharedAudioIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val sharedUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        } ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (sharedUri != null) {
            requestedTabFlow.value = DashboardTab.TRANSCRIBE
            pendingSharedAudioUriFlow.value = sharedUri
        }
    }

    private fun parseUpgradeExtra(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_UPGRADE, false) == true) {
            requestedOpenUpgradeFlow.value = true
        }
    }

    private fun parseOnboardingExtras(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_SHOW_ONBOARDING, false) == true) {
            forceOnboardingFlow.value = true
            val page = intent.getIntExtra(EXTRA_ONBOARDING_PAGE, 0).coerceIn(0, 4)
            requestedOnboardingPageFlow.value = page
        }
    }

    private fun ensureFloatingBubbleRunningIfReady() {
        val current = preferencesStore.settings.value
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (current.floatingPillEnabled &&
            canDrawOverlays(this) &&
            hasMic &&
            !EqhoOverlayService.isRunning.value
        ) {
            EqhoOverlayService.startBubble(this)
        }
    }

    private fun parseInitialTab(intent: Intent?): DashboardTab? {
        val extra = intent?.getStringExtra(EXTRA_INITIAL_TAB)?.trim()?.lowercase() ?: return null
        return when (extra) {
            "dictate" -> DashboardTab.DICTATE
            "models" -> DashboardTab.MODELS
            "audio", "transcribe" -> DashboardTab.TRANSCRIBE
            "history" -> DashboardTab.HISTORY
            "settings" -> DashboardTab.SETTINGS
            else -> null
        }
    }

    private fun handleAnalyticsOptInChanged(enabled: Boolean) {
        if (enabled) {
            val existingId = preferencesStore.settings.value.analyticsDistinctId
            analyticsClient.setOptIn(true, existingId.takeIf { it.isNotBlank() })
            val assignedId = analyticsClient.getDistinctId()
            preferencesStore.updateSettings {
                it.copy(analyticsEnabled = true, analyticsDistinctId = assignedId)
            }
        } else {
            analyticsClient.setOptIn(false)
            preferencesStore.updateSettings {
                it.copy(analyticsEnabled = false, analyticsDistinctId = "")
            }
        }
    }

    private fun applySettingsAndPrewarm(
        deviceRamMb: Long,
        transform: (EqhoSettings) -> EqhoSettings
    ) {
        val prev = preferencesStore.settings.value
        preferencesStore.updateSettings(transform)
        val next = preferencesStore.settings.value
        if (next.activeModelKey != prev.activeModelKey ||
            next.selectedLanguageCode != prev.selectedLanguageCode ||
            next.useGpuAcceleration != prev.useGpuAcceleration
        ) {
            EngineRuntimeManager.prewarmActiveModelAsync(
                context = this,
                activeModelKey = next.activeModelKey,
                languageCode = next.selectedLanguageCode,
                deviceRamMb = deviceRamMb,
                useGpu = next.useGpuAcceleration,
                idleUnloadMinutes = next.effectiveIdleUnloadMinutes,
                userInitiated = true
            )
        } else if (next.effectiveIdleUnloadMinutes != prev.effectiveIdleUnloadMinutes) {
            EngineRuntimeManager.scheduleIdleUnload(next.effectiveIdleUnloadMinutes)
        }
    }

    private fun enqueueOwnedDownload(model: MobileModelInfo, models: List<MobileModelInfo>) {
        if (!xyz.damt.eqho.ui.canEnqueueDownload(model, models, readSoldRamMb(this))) return
        preferencesStore.updateSettings { current ->
            val option = xyz.damt.eqho.ui.qualityOptionsForLanguage(current.selectedLanguageCode, 0L, models.map { it.key })
                .firstOrNull { it.modelKey == model.key }
            val id = option?.let { xyz.damt.eqho.ui.DownloadedCard(current.selectedLanguageCode, it.quality, model.key).id }
            current.copy(pendingDownloadedCards = current.pendingDownloadedCards + listOfNotNull(id),
                startedDownloadedCards = current.startedDownloadedCards - listOfNotNull(id).toSet())
        }
        modelDownloadManager.enqueueDownload(model)
    }

    private fun handleDeleteModel(model: MobileModelInfo, allModels: List<MobileModelInfo>) {
        lifecycleScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                modelDownloadManager.deleteModel(model)
            }
            if (!deleted) return@launch
            preferencesStore.updateSettings { s ->
                val available = allModels.map { it.key }
                val remaining = s.downloadedCards.filterNot { id ->
                    xyz.damt.eqho.ui.resolveDownloadedCards(setOf(id), available)
                        .any { it.modelKey == model.key }
                }.toSet()
                s.copy(downloadedCards = remaining)
            }
            if (preferencesStore.settings.value.activeModelKey == model.key) {
                val fallbackInstalled = withContext(Dispatchers.IO) {
                    modelDownloadManager.installedModels(allModels).firstOrNull { candidate -> xyz.damt.eqho.ui.resolveDownloadedCards(preferencesStore.settings.value.downloadedCards, allModels.map { it.key }).any { it.modelKey == candidate.key } }?.key.orEmpty()
                }
                preferencesStore.updateSettings { it.copy(activeModelKey = fallbackInstalled) }
                if (fallbackInstalled.isNotEmpty()) {
                    val latest = preferencesStore.settings.value
                    EngineRuntimeManager.prewarmActiveModelAsync(
                        context = this@MainActivity,
                        activeModelKey = fallbackInstalled,
                        languageCode = latest.selectedLanguageCode,
                        deviceRamMb = readSoldRamMb(this@MainActivity),
                        useGpu = latest.useGpuAcceleration,
                        idleUnloadMinutes = latest.effectiveIdleUnloadMinutes
                    )
                } else {
                    EngineRuntimeManager.requestUnload()
                }
            }
            offlineStorageBytesFlow.value = withContext(Dispatchers.IO) {
                modelDownloadManager.totalOfflineStorageBytes()
            }
        }
    }

    override fun onDestroy() {
        if (::preferencesStore.isInitialized) {
            preferencesStore.close()
        }
        super.onDestroy()
    }
}
