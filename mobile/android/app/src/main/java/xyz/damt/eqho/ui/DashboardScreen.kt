package xyz.damt.eqho.ui

import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.i18n.tr
import xyz.damt.eqho.i18n.trKey
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.analytics.AnalyticsProp
import xyz.damt.eqho.audio.AudioFileTranscriber
import xyz.damt.eqho.data.DictationStats
import xyz.damt.eqho.data.EqhoHistoryRepository
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.ThemeMode
import xyz.damt.eqho.data.toggleFavoriteLanguageCode
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.entitlement.EntitlementProvider
import xyz.damt.eqho.entitlement.EqhoBillingConfig
import xyz.damt.eqho.entitlement.WeeklyQuotaSnapshot
import xyz.damt.eqho.entitlement.WeeklyQuotaStore
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.ui.status.EqhoHeader
import xyz.damt.eqho.ui.status.EqhoStatus
import xyz.damt.eqho.ui.status.deriveEqhoStatus
import xyz.damt.eqho.theme.LocalEqhoColors

enum class DashboardTab(private val english: String) {
    DICTATE(trKey("Dictate")),

    /**
     * The Language tab (it replaced the Models tab). The constant keeps its old name because
     * `MainActivity` (`initial_tab` extra "models") and other tabs still navigate to it.
     */
    MODELS(trKey("Language")),
    TRANSCRIBE(trKey("Audio")),
    HISTORY(trKey("History")),
    SETTINGS(trKey("Settings")),

    /** The details behind the usage card on the Dictate tab. */
    NUMBERS(trKey("Your numbers"));

    /** In the app's language now, so the tabs change with it. */
    val label: String get() = tr(english)
}

private val PrimaryDesktopTabs = listOf(
    DashboardTab.DICTATE,
    DashboardTab.MODELS,
    DashboardTab.TRANSCRIBE,
    DashboardTab.HISTORY
)

private const val MAX_TAB_FONT_SCALE = 1.1f

@Composable
fun DashboardScreen(
    requestedTab: DashboardTab? = null,
    onRequestedTabConsumed: () -> Unit = {},
    requestedOpenUpgrade: Boolean = false,
    onRequestedOpenUpgradeConsumed: () -> Unit = {},
    audioFileTranscriber: AudioFileTranscriber? = null,
    settings: EqhoSettings,
    weeklyQuota: WeeklyQuotaSnapshot,
    dictationStats: DictationStats = DictationStats(),
    quotaStore: WeeklyQuotaStore? = null,
    deviceRamMb: Long,
    coreVersion: String,
    languages: List<LanguageInfo>,
    models: List<MobileModelInfo>,
    recommendedModelKey: String,
    downloadStates: Map<String, ModelDownloadProgress>,
    offlineStorageBytes: Long,
    historyRepository: EqhoHistoryRepository,
    entitlementProvider: EntitlementProvider,
    onUpdateSettings: ((EqhoSettings) -> EqhoSettings) -> Unit,
    onSelectLanguage: (String) -> Unit,
    onAnalyticsOptInChanged: (Boolean) -> Unit,
    onAnalyticsEvent: (String, List<Pair<String, AnalyticsProp>>) -> Unit = { _, _ -> },
    onRetentionChanged: (Int) -> Unit,
    onDownloadModel: (MobileModelInfo) -> Unit,
    onCancelDownload: (MobileModelInfo) -> Unit,
    onDeleteModel: (MobileModelInfo) -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val isPro by entitlementProvider.isPro.collectAsState()
    val offerState by entitlementProvider.offerState.collectAsState()
    var activeTab by rememberSaveable { mutableStateOf(DashboardTab.DICTATE) }
    var lastPrimaryTab by rememberSaveable { mutableStateOf(DashboardTab.DICTATE) }
    var showDiagnosticsDialog by rememberSaveable { mutableStateOf(false) }
    var showUpgradeDialog by rememberSaveable { mutableStateOf(false) }

    val isSettingsOpen = activeTab == DashboardTab.SETTINGS
    val isFullScreen = isSettingsOpen || activeTab == DashboardTab.NUMBERS

    // Header status: derived from the real app state (mic permission, installed
    // models, download states, audio-file transcription). No in-app dictation
    // session is observed today; dictation runs via the overlay/IME, so
    // dictationActive stays false here.
    val (headerReadiness, _) = rememberSystemReadiness()
    val anyModelInstalled = models.any {
        downloadStates[it.key]?.status == ModelDownloadStatus.INSTALLED
    }
    val activeDownloadProgress = downloadStates.values
        .firstOrNull {
            it.status == ModelDownloadStatus.DOWNLOADING ||
                it.status == ModelDownloadStatus.QUEUED
        }
        ?.let {
            if (it.status == ModelDownloadStatus.QUEUED) 0.03f else it.progressPercent / 100f
        }
    val anyDownloadFailed = downloadStates.values.any { it.status == ModelDownloadStatus.FAILED }
    // ModelDownloadManager keeps FAILED per model until it is installed, so only the
    // active (or recommended) model's failure, or any failure while nothing is
    // installed, turns the header red.
    val headerActiveModelKey = settings.activeModelKey.ifBlank { recommendedModelKey }
    val activeModelDownloadFailed =
        downloadStates[headerActiveModelKey]?.status == ModelDownloadStatus.FAILED
    val transcriptionState = audioFileTranscriber?.state?.collectAsState()
    val headerStatus = deriveEqhoStatus(
        hasMicPermission = headerReadiness.hasMicPermission,
        anyModelInstalled = anyModelInstalled,
        activeDownloadProgress = activeDownloadProgress,
        activeModelDownloadFailed = activeModelDownloadFailed,
        anyDownloadFailed = anyDownloadFailed,
        dictationActive = false,
        transcribingFile = transcriptionState?.value?.isTranscribing == true
    )
    val failedDownloadModel = models.firstOrNull {
        it.key == headerActiveModelKey &&
            downloadStates[it.key]?.status == ModelDownloadStatus.FAILED
    } ?: models.firstOrNull {
        downloadStates[it.key]?.status == ModelDownloadStatus.FAILED
    }

    // Download handover (EQ-H2B): when a download finishes and that model is still what the
    // chosen language and quality resolve to, the active model switches by itself and the
    // "ready" box is shown once. Only fires while the app UI is alive.
    val phoneProfile = remember(deviceRamMb) { readPhoneProfile(deviceRamMb) }
    var readyModelKey by remember { mutableStateOf<String?>(null) }
    val previousDownloadStatuses = remember { mutableMapOf<String, ModelDownloadStatus>() }
    val latestSettings by rememberUpdatedState(settings)
    LaunchedEffect(downloadStates) {
        val newlyInstalled = mutableListOf<String>()
        for ((key, progress) in downloadStates) {
            val previous = previousDownloadStatuses[key]
            if (previous != null &&
                previous != ModelDownloadStatus.INSTALLED &&
                progress.status == ModelDownloadStatus.INSTALLED
            ) {
                newlyInstalled += key
            }
            previousDownloadStatuses[key] = progress.status
        }
        if (newlyInstalled.isEmpty()) return@LaunchedEffect
        val current = latestSettings
        val resolved = chosenOptionFor(
            current.selectedLanguageCode,
            current.dictationQuality,
            soldMemoryGb(deviceRamMb) * 1024L,
            models.map { it.key },
            models.associate { it.key to it.ramRequirementMb },
            phoneProfile
        )?.modelKey
        val handover = handoverAfterInstall(
            newlyInstalledKeys = newlyInstalled,
            resolvedKey = resolved,
            activeKey = current.activeModelKey.ifBlank { recommendedModelKey }
        )
        handover.switchTo?.let { key -> onUpdateSettings { it.copy(activeModelKey = key) } }
        if (handover.showReady) readyModelKey = resolved
    }

    LaunchedEffect(downloadStates, settings.pendingDownloadedCards, settings.downloadedCardsMigrated) {
        if (downloadStates.isEmpty()) return@LaunchedEffect
        val available = models.map { it.key }
        onUpdateSettings { current -> reconcileDownloadedCards(current, available, downloadStates.mapValues { it.value.status }) }
    }

    // The chosen card is the card in use (EQ-H2D): at app start and whenever the language,
    // quality, active model or download states change, an installed resolved model that is not
    // active becomes the active one (the same handover that runs after a download).
    LaunchedEffect(
        settings.selectedLanguageCode,
        settings.dictationQuality,
        settings.activeModelKey,
        settings.downloadedCards,
        downloadStates
    ) {
        val current = latestSettings
        val availableKeys = models.map { it.key }
        val ramNeedByKey = models.associate { it.key to it.ramRequirementMb }
        val resolved = chosenOptionFor(
            current.selectedLanguageCode,
            current.dictationQuality,
            soldMemoryGb(deviceRamMb) * 1024L,
            availableKeys,
            ramNeedByKey,
            phoneProfile
        )?.modelKey ?: return@LaunchedEffect
        if (current.downloadedCardsMigrated && ownedSelectionMissing(current, availableKeys, resolved)) return@LaunchedEffect
        val key = autoActivateKey(
            resolvedKey = resolved,
            activeKey = current.activeModelKey.ifBlank { recommendedModelKey },
            installedKeys = downloadStates.filterValues { it.status == ModelDownloadStatus.INSTALLED }.keys,
            downloadingKeys = downloadStates.filterValues {
                it.status == ModelDownloadStatus.DOWNLOADING || it.status == ModelDownloadStatus.QUEUED
            }.keys,
            languageModelKeys = qualityOptionsForLanguage(current.selectedLanguageCode, 0L, availableKeys)
                .map { it.modelKey },
            blocked = modelBlockedReason(resolved, ramNeedByKey[resolved] ?: 0L, phoneProfile) != null
        )
        if (key != null) onUpdateSettings { it.copy(activeModelKey = key) }
    }

    fun selectTab(target: DashboardTab) {
        if (target in PrimaryDesktopTabs) {
            lastPrimaryTab = target
        }
        activeTab = target
    }

    LaunchedEffect(requestedTab) {
        if (requestedTab != null) {
            selectTab(requestedTab)
            onRequestedTabConsumed()
        }
    }

    fun openUpgradeDialog(trigger: String) {
        showUpgradeDialog = true
        onAnalyticsEvent(
            "upgrade_dialog_opened",
            listOf("trigger" to AnalyticsProp.from(trigger))
        )
    }

    LaunchedEffect(requestedOpenUpgrade) {
        if (requestedOpenUpgrade) {
            openUpgradeDialog("quota_limit")
            onRequestedOpenUpgradeConsumed()
        }
    }

    val toggleFavoriteLanguage: (String) -> Unit = { code ->
        onUpdateSettings { current ->
            current.copy(
                favoriteLanguageCodes = toggleFavoriteLanguageCode(current.favoriteLanguageCodes, code)
            )
        }
    }

    val focusManager = LocalFocusManager.current
    Scaffold(
        // A tap beside a text field leaves it and closes the keyboard. Buttons and cards keep their own taps.
        modifier = Modifier.pointerInput(focusManager) { detectTapGestures { focusManager.clearFocus() } },
        containerColor = colors.canvas,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            // Settings and Your numbers are full screens of their own (EQ-G2): the pinned header inside
            // SettingsTab draws the opaque canvas background and status-bar clearance
            // itself, so it gets no top bar at all and nothing may ever be drawn
            // under the status bar.
            if (!isFullScreen) {
                // Wordmark + status dot, theme & settings circle buttons, shared by every tab.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.canvas)
                        .statusBarsPadding()
                ) {
                    EqhoHeader(
                        status = headerStatus,
                        settingsOpen = isSettingsOpen,
                        // Not behind the unlocked screen: the dot draws its first sign when that closes.
                        unlimited = isPro && !BuildConfig.IS_FOSS && !showUpgradeDialog,
                        onToggleTheme = {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                            val nextTheme = if (colors.isDark) ThemeMode.LIGHT else ThemeMode.DARK
                            onUpdateSettings { it.copy(themeMode = nextTheme) }
                        },
                        onOpenSettings = {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                            if (isSettingsOpen) {
                                activeTab = lastPrimaryTab
                            } else {
                                activeTab = DashboardTab.SETTINGS
                            }
                        },
                        onStatusAction = when (headerStatus) {
                            is EqhoStatus.Problem -> failedDownloadModel?.let { model ->
                                {
                                    if (canEnqueueDownload(model, models, deviceRamMb)) onDownloadModel(model)
                                    else selectTab(DashboardTab.MODELS)
                                }
                            }
                            is EqhoStatus.SetupNeeded -> {
                                { selectTab(DashboardTab.DICTATE) }
                            }
                            else -> null
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        // Full-bleed tab content scrolls cleanly behind the truly floating capsule pill
        // (zero solid background bar below or behind the nav pill).
        Box(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .background(colors.canvas)
        ) {
            when (activeTab) {
                DashboardTab.DICTATE -> DictateTab(
                    settings = settings,
                    isPro = isPro,
                    weeklyQuota = weeklyQuota,
                    dictationStats = dictationStats,
                    historyRepository = historyRepository,
                    deviceRamMb = deviceRamMb,
                    languages = languages,
                    models = models,
                    recommendedModelKey = recommendedModelKey,
                    downloadStates = downloadStates,
                    onUpdateSettings = onUpdateSettings,
                    onDownloadModel = onDownloadModel,
                    onNavigateToTab = { selectTab(it) },
                    onOpenUpgrade = { openUpgradeDialog("general_card") },
                    onOpenDiagnostics = { showDiagnosticsDialog = true }
                )

                DashboardTab.MODELS -> LanguageTab(
                    settings = settings,
                    deviceRamMb = deviceRamMb,
                    phone = phoneProfile,
                    languages = languages,
                    models = models,
                    recommendedModelKey = recommendedModelKey,
                    downloadStates = downloadStates,
                    readyModelKey = readyModelKey,
                    onReadyShown = { readyModelKey = null },
                    onUpdateSettings = onUpdateSettings,
                    onSelectLanguage = onSelectLanguage,
                    onToggleFavoriteLanguage = toggleFavoriteLanguage,
                    onDownloadModel = onDownloadModel,
                    onCancelDownload = onCancelDownload,
                    onDeleteModel = onDeleteModel
                )

                DashboardTab.TRANSCRIBE -> {
                    if (audioFileTranscriber != null) {
                        TranscribeTab(
                            settings = settings,
                            deviceRamMb = deviceRamMb,
                            languages = languages,
                            models = models,
                            recommendedModelKey = recommendedModelKey,
                            downloadStates = downloadStates,
                            transcriber = audioFileTranscriber,
                            onPersistSelectedModel = { key ->
                                onUpdateSettings { it.copy(transcribeModelKey = key) }
                            },
                            onToggleFavoriteLanguage = toggleFavoriteLanguage,
                            onDownloadModel = onDownloadModel,
                            onNavigateToModels = { selectTab(DashboardTab.MODELS) },
                            onOpenUpgrade = { openUpgradeDialog("transcribe_file") }
                        )
                    }
                }

                DashboardTab.HISTORY -> HistoryTab(
                    historyRepository = historyRepository,
                    historyTrashDays = settings.historyTrashDays
                )

                DashboardTab.NUMBERS -> YourNumbersScreen(
                    stats = dictationStats,
                    cardStyle = settings.usageCardStyle,
                    onCardStyle = { style -> onUpdateSettings { it.copy(usageCardStyle = style) } },
                    onClose = { selectTab(DashboardTab.DICTATE) }
                )

                DashboardTab.SETTINGS -> SettingsTab(
                    settings = settings,
                    weeklyQuota = weeklyQuota,
                    offlineStorageBytes = offlineStorageBytes,
                    entitlementProvider = entitlementProvider,
                    onUpdateSettings = onUpdateSettings,
                    onAnalyticsOptInChanged = onAnalyticsOptInChanged,
                    onRetentionChanged = onRetentionChanged,
                    onOpenModelsTab = { selectTab(DashboardTab.MODELS) },
                    onOpenUpgrade = { openUpgradeDialog("settings_about") },
                    onRestorePurchase = {
                        onAnalyticsEvent("purchase_restore_tapped", emptyList())
                    },
                    onRerunOnboarding = {
                        onUpdateSettings { it.copy(onboardingDone = false) }
                    },
                    onOpenDiagnostics = { showDiagnosticsDialog = true },
                    onClose = { selectTab(lastPrimaryTab) }
                )
            }

            // No line under the header: what scrolls up fades out below it.
            if (!isFullScreen) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .background(Brush.verticalGradient(listOf(colors.canvas, colors.canvas.copy(alpha = 0f))))
                )
            }

            // Truly floating Desktop 4-tab capsule pill nav bar (General | Models | Audio | History);
            // hidden while the Settings full screen is open.
            if (!isFullScreen) {
                val outerShape = RoundedCornerShape(28.dp)
                val innerShape = RoundedCornerShape(23.dp)
                // No shadow: a tone of its own and a clear outline set the bar apart from cards.
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 14.dp)
                        .height(54.dp)
                        .clip(outerShape)
                        .background(colors.navBar)
                        .border(1.dp, colors.navBorder, outerShape)
                ) {
                    // All four tabs must stay in reach, so very large text grows only a little here.
                    val density = LocalDensity.current
                    val narrowScreen = LocalConfiguration.current.screenWidthDp < 350
                    CompositionLocalProvider(
                        LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(MAX_TAB_FONT_SCALE))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PrimaryDesktopTabs.forEachIndexed { index, tab ->
                                val isSelected = activeTab == tab
                                val isFirst = index == 0
                                val isLast = index == PrimaryDesktopTabs.lastIndex
                                // Very small screens (320 dp) need the room for the four names.
                                val spare = if (narrowScreen) 5.dp else 0.dp
                                val startPad = when {
                                    isSelected && isFirst -> 16.dp
                                    isSelected -> 14.dp
                                    isFirst -> 18.dp
                                    else -> 12.dp
                                } - spare
                                val endPad = when {
                                    isSelected && isLast -> 16.dp
                                    isSelected -> 14.dp
                                    isLast -> 18.dp
                                    else -> 12.dp
                                } - spare
                                // Microphone and waveform leave air at their sides, so they stand closer.
                                val iconGap = when (tab) {
                                    DashboardTab.DICTATE, DashboardTab.TRANSCRIBE -> 3.dp
                                    else -> 4.dp
                                }
                                Row(
                                    modifier = Modifier
                                        .height(46.dp)
                                        .clip(innerShape)
                                        .background(if (isSelected) colors.navSelected else Color.Transparent)
                                        .clickable {
                                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                            selectTab(tab)
                                        }
                                        .padding(start = startPad, end = endPad),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(iconGap)
                                ) {
                                    if (isSelected) {
                                        when (tab) {
                                            DashboardTab.DICTATE ->
                                                EqhoMicIcon(tint = colors.text, size = 15.dp)
                                            DashboardTab.MODELS ->
                                                EqhoTranslateIcon(tint = colors.text, size = 15.dp)
                                            DashboardTab.TRANSCRIBE ->
                                                EqhoWaveformIcon(tint = colors.text, size = 15.dp)
                                            DashboardTab.HISTORY ->
                                                EqhoHistoryClockIcon(tint = colors.text, size = 15.dp)
                                            DashboardTab.SETTINGS, DashboardTab.NUMBERS -> Unit
                                        }
                                    }
                                    Text(
                                        text = if (tab == DashboardTab.MODELS) {
                                            tr("Language")
                                        } else {
                                            tab.label
                                        },
                                        color = if (isSelected) colors.text else colors.textMuted,
                                        fontSize = 12.sp,
                                        letterSpacing = (-0.1).sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDiagnosticsDialog) {
        DiagnosticsDialog(
            settings = settings,
            deviceRamMb = deviceRamMb,
            coreVersion = coreVersion,
            models = models,
            entitlementProvider = entitlementProvider,
            quotaStore = quotaStore,
            onDismiss = { showDiagnosticsDialog = false }
        )
    }

    if (showUpgradeDialog) {
        UpgradeUnlockDialog(
            entitlementProvider = entitlementProvider,
            weeklyQuota = weeklyQuota,
            onPurchaseStarted = {
                onAnalyticsEvent(
                    "purchase_started",
                    listOf("product_id" to AnalyticsProp.from(EqhoBillingConfig.PRODUCT_ID_UNLIMITED))
                )
            },
            onStartTalking = { selectTab(DashboardTab.DICTATE) },
            onDismiss = { showUpgradeDialog = false }
        )
    }
}
