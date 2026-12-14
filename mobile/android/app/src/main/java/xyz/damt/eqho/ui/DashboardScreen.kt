package xyz.damt.eqho.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.R
import xyz.damt.eqho.analytics.AnalyticsProp
import xyz.damt.eqho.audio.AudioFileTranscriber
import xyz.damt.eqho.data.EqhoHistoryRepository
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.ThemeMode
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.entitlement.EntitlementProvider
import xyz.damt.eqho.entitlement.EqhoBillingConfig
import xyz.damt.eqho.entitlement.WeeklyQuotaSnapshot
import xyz.damt.eqho.entitlement.WeeklyQuotaStore
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.theme.LocalEqhoColors

enum class DashboardTab(val label: String) {
    DICTATE("General"),
    MODELS("Models"),
    TRANSCRIBE("Audio"),
    HISTORY("History"),
    SETTINGS("Settings")
}

private val PrimaryDesktopTabs = listOf(
    DashboardTab.DICTATE,
    DashboardTab.MODELS,
    DashboardTab.TRANSCRIBE,
    DashboardTab.HISTORY
)

@Composable
fun DashboardScreen(
    requestedTab: DashboardTab? = null,
    onRequestedTabConsumed: () -> Unit = {},
    requestedOpenUpgrade: Boolean = false,
    onRequestedOpenUpgradeConsumed: () -> Unit = {},
    pendingSharedAudioUri: Uri? = null,
    onSharedAudioUriConsumed: () -> Unit = {},
    audioFileTranscriber: AudioFileTranscriber? = null,
    settings: EqhoSettings,
    weeklyQuota: WeeklyQuotaSnapshot,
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

    fun selectTab(target: DashboardTab) {
        if (target != DashboardTab.SETTINGS) {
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

    Scaffold(
        containerColor = colors.canvas,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            // Exact Desktop Eqho TopBar: left wordmark, right calm Theme + Settings circle icons
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.canvas)
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        EqhoWordmark(
                            modifier = Modifier.height(23.dp),
                            contentDescription = stringResource(R.string.app_name)
                        )
                        if (isSettingsOpen) {
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .height(17.dp)
                                    .background(colors.border)
                            )
                            Text(
                                text = "Settings",
                                color = colors.textMuted,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        DesktopTopCircleButton(
                            active = false,
                            onClick = {
                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                val nextTheme = if (colors.isDark) ThemeMode.LIGHT else ThemeMode.DARK
                                onUpdateSettings { it.copy(themeMode = nextTheme) }
                            }
                        ) {
                            if (colors.isDark) {
                                EqhoSunIcon(tint = colors.textMuted, size = 20.dp)
                            } else {
                                EqhoMoonIcon(tint = colors.textMuted, size = 20.dp)
                            }
                        }

                        DesktopTopCircleButton(
                            active = isSettingsOpen,
                            onClick = {
                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                if (isSettingsOpen) {
                                    activeTab = lastPrimaryTab
                                } else {
                                    activeTab = DashboardTab.SETTINGS
                                }
                            }
                        ) {
                            EqhoSettingsGearIcon(
                                tint = if (isSettingsOpen) Color.White else colors.textMuted,
                                size = 20.dp
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = colors.borderSubtle)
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
                    offerState = offerState,
                    deviceRamMb = deviceRamMb,
                    languages = languages,
                    models = models,
                    recommendedModelKey = recommendedModelKey,
                    downloadStates = downloadStates,
                    onUpdateSettings = onUpdateSettings,
                    onSelectLanguage = onSelectLanguage,
                    onDownloadModel = onDownloadModel,
                    onNavigateToTab = { selectTab(it) },
                    onOpenUpgrade = { openUpgradeDialog("general_card") },
                    onOpenDiagnostics = { showDiagnosticsDialog = true }
                )

                DashboardTab.MODELS -> ModelsTab(
                    settings = settings,
                    deviceRamMb = deviceRamMb,
                    languages = languages,
                    models = models,
                    recommendedModelKey = recommendedModelKey,
                    downloadStates = downloadStates,
                    offlineStorageBytes = offlineStorageBytes,
                    onSelectActiveModel = { key ->
                        onUpdateSettings { it.copy(activeModelKey = key) }
                    },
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
                            pendingSharedAudioUri = pendingSharedAudioUri,
                            onSharedAudioUriConsumed = onSharedAudioUriConsumed,
                            onNavigateToModels = { selectTab(DashboardTab.MODELS) },
                            onOpenUpgrade = { openUpgradeDialog("transcribe_file") }
                        )
                    }
                }

                DashboardTab.HISTORY -> HistoryTab(
                    historyRepository = historyRepository,
                    historyTrashDays = settings.historyTrashDays
                )

                DashboardTab.SETTINGS -> SettingsTab(
                    settings = settings,
                    weeklyQuota = weeklyQuota,
                    coreVersion = coreVersion,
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
                    onOpenDiagnostics = { showDiagnosticsDialog = true }
                )
            }

            // Truly floating Desktop 4-tab capsule pill nav bar (General | Models | Audio | History)
            // Aligned pixel-for-pixel with the 16dp horizontal card grid + subtle Figma/CSS-grade drop shadow.
            val outerShape = RoundedCornerShape(28.dp)
            val innerShape = RoundedCornerShape(23.dp)
            val navSurfaceColor = if (colors.isDark) Color(0xFF1E2028) else colors.surface
            val navBorderColor = if (colors.isDark) Color(0xFF393C48) else colors.borderSubtle
            val dropShadowColor = if (colors.isDark) {
                Color.Black.copy(alpha = 0.68f)
            } else {
                Color(0xFF0F172A).copy(alpha = 0.16f)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 14.dp)
                    .height(54.dp)
                    .drawBehind {
                        val cornerPx = 28.dp.toPx()
                        val blurPx = (if (colors.isDark) 20.dp else 16.dp).toPx()
                        val dyPx = (if (colors.isDark) 6.dp else 5.dp).toPx()
                        drawIntoCanvas { canvas ->
                            val paint = Paint()
                            val fw = paint.asFrameworkPaint()
                            fw.isAntiAlias = true
                            fw.color = navSurfaceColor.toArgb()
                            fw.setShadowLayer(blurPx, 0f, dyPx, dropShadowColor.toArgb())
                            canvas.drawRoundRect(
                                left = 0f,
                                top = 0f,
                                right = size.width,
                                bottom = size.height,
                                radiusX = cornerPx,
                                radiusY = cornerPx,
                                paint = paint
                            )
                        }
                    }
                    .clip(outerShape)
                    .background(navSurfaceColor)
                    .border(1.dp, navBorderColor, outerShape)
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
                        val startPad = when {
                            isSelected && isFirst -> 16.dp
                            isSelected -> 14.dp
                            isFirst -> 18.dp
                            else -> 12.dp
                        }
                        val endPad = when {
                            isSelected && isLast -> 16.dp
                            isSelected -> 14.dp
                            isLast -> 18.dp
                            else -> 12.dp
                        }
                        Row(
                            modifier = Modifier
                                .height(46.dp)
                                .clip(innerShape)
                                .background(if (isSelected) colors.accentFill else Color.Transparent)
                                .clickable {
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    selectTab(tab)
                                }
                                .padding(start = startPad, end = endPad),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (isSelected) {
                                when (tab) {
                                    DashboardTab.DICTATE ->
                                        EqhoMicIcon(tint = Color.White, size = 15.dp)
                                    DashboardTab.MODELS ->
                                        EqhoModelCubeIcon(tint = Color.White, size = 15.dp)
                                    DashboardTab.TRANSCRIBE ->
                                        EqhoFileAudioIcon(tint = Color.White, size = 15.dp)
                                    DashboardTab.HISTORY ->
                                        EqhoHistoryClockIcon(tint = Color.White, size = 15.dp)
                                    DashboardTab.SETTINGS -> Unit
                                }
                            }
                            Text(
                                text = tab.label,
                                color = if (isSelected) Color.White else colors.textMuted,
                                fontSize = 12.5.sp,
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
            onDismiss = { showUpgradeDialog = false }
        )
    }
}

@Composable
private fun DesktopTopCircleButton(
    active: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    val colors = LocalEqhoColors.current
    // Full 48dp Android accessibility touch target around a crisp 42dp visual circle
    Box(
        modifier = Modifier
            .requiredSize(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .requiredSize(42.dp)
                .clip(CircleShape)
                .background(if (active) colors.accentFill else colors.surface)
                .border(
                    1.dp,
                    if (active) colors.accentLine else colors.borderSubtle,
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
    }
}
