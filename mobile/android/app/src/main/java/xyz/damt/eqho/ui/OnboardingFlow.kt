package xyz.damt.eqho.ui

import android.Manifest
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.R
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.overlay.DesktopIridescentWavePill
import xyz.damt.eqho.overlay.EqhoOverlayService
import xyz.damt.eqho.theme.LocalEqhoColors
import java.util.Locale

private const val ONBOARDING_PAGE_COUNT = 5

@Composable
fun OnboardingFlow(
    initialPage: Int = 0,
    settings: EqhoSettings,
    deviceRamMb: Long,
    languages: List<LanguageInfo>,
    models: List<MobileModelInfo>,
    recommendedModelKey: String,
    downloadStates: Map<String, ModelDownloadProgress>,
    onAnalyticsOptInChanged: (Boolean) -> Unit,
    onUpdateSettings: ((EqhoSettings) -> EqhoSettings) -> Unit,
    onSelectLanguage: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onDownloadModel: (MobileModelInfo) -> Unit,
    onCancelDownload: (MobileModelInfo) -> Unit,
    onFinishOnboarding: (selectedModelKey: String) -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val scope = rememberCoroutineScope()

    val totalPages = if (BuildConfig.IS_FOSS) 4 else ONBOARDING_PAGE_COUNT
    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(0, totalPages - 1),
        pageCount = { totalPages }
    )
    val (readiness, refreshReadiness) = rememberSystemReadiness()
    val isOverlayRunning by EqhoOverlayService.isRunning.collectAsState()

    val effectiveModelKey = settings.activeModelKey.ifBlank {
        recommendedModelKey.ifBlank { models.firstOrNull()?.key.orEmpty() }
    }

    // Auto-start the floating Eqho button the instant Mic + Overlay permissions are granted
    LaunchedEffect(readiness.hasMicPermission, readiness.canDrawOverlays, isOverlayRunning) {
        if (readiness.hasMicPermission && readiness.canDrawOverlays && !isOverlayRunning) {
            onUpdateSettings { it.copy(floatingPillEnabled = true) }
            EqhoOverlayService.startBubble(context)
        }
    }

    BackHandler(enabled = pagerState.currentPage > 0) {
        scope.launch {
            pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Calm top bar: Eqho wordmark, animated pill step dots, Skip (48dp touch height)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            EqhoWordmark(
                modifier = Modifier.height(22.dp),
                contentDescription = stringResource(R.string.app_name)
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(totalPages) { idx ->
                    val isCurrent = pagerState.currentPage == idx
                    val dotWidth by animateDpAsState(
                        targetValue = if (isCurrent) 24.dp else 8.dp,
                        animationSpec = tween(220),
                        label = "onboardingDotWidth"
                    )
                    val dotColor by animateColorAsState(
                        targetValue = if (isCurrent) colors.accentFill else colors.border,
                        animationSpec = tween(220),
                        label = "onboardingDotColor"
                    )
                    Box(
                        modifier = Modifier
                            .height(8.dp)
                            .width(dotWidth)
                            .clip(CircleShape)
                            .background(dotColor)
                            .clickable {
                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                scope.launch { pagerState.animateScrollToPage(idx) }
                            }
                    )
                }
            }

            Box(
                modifier = Modifier
                    .height(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        onFinishOnboarding(effectiveModelKey)
                    }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Skip",
                    color = colors.textMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
        HorizontalDivider(thickness = 1.dp, color = colors.borderSubtle)

        // Vertically centered when content fits the screen; scrolls smoothly on smaller viewports.
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { page ->
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val viewportMinHeight = maxHeight
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = viewportMinHeight)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)
                ) {
                when (page) {
                    0 -> PageWelcomeHero()

                    1 -> PageFloatingAndAutoInsert(
                        readiness = readiness,
                        onRefreshReadiness = refreshReadiness,
                        onEnableFloating = {
                            onUpdateSettings { it.copy(floatingPillEnabled = true) }
                            EqhoOverlayService.startBubble(context)
                        }
                    )

                    2 -> PageLanguageAndModel(
                        selectedLanguageCode = settings.selectedLanguageCode,
                        effectiveModelKey = effectiveModelKey,
                        deviceRamMb = deviceRamMb,
                        languages = languages,
                        models = models,
                        downloadStates = downloadStates,
                        onSelectLanguage = { code ->
                            onSelectLanguage(code)
                            // If switching to a non-English language while an English-only model is active,
                            // smoothly move selection to the best multilingual model so user never hits a dead end.
                            val currentModel = models.firstOrNull { it.key == effectiveModelKey }
                            if (!code.equals("en", ignoreCase = true) && currentModel?.englishOnly == true) {
                                onSelectModel(recommendedModelKeyForLanguage(code, deviceRamMb))
                            }
                        },
                        onSelectModel = onSelectModel,
                        onDownloadModel = onDownloadModel,
                        onCancelDownload = onCancelDownload
                    )

                    3 -> PageTryLiveSandbox(
                        readiness = readiness,
                        isOverlayRunning = isOverlayRunning,
                        effectiveModelKey = effectiveModelKey,
                        models = models,
                        downloadStates = downloadStates,
                        onJumpToPermissions = {
                            scope.launch { pagerState.animateScrollToPage(1) }
                        },
                        onJumpToModel = {
                            scope.launch { pagerState.animateScrollToPage(2) }
                        }
                    )

                    else -> PageAnalyticsOptIn()
                }
            }
            }
        }

        // Thumb-friendly 48dp footer navigation
        HorizontalDivider(thickness = 1.dp, color = colors.borderSubtle)
        val isAnalyticsPage = !BuildConfig.IS_FOSS && pagerState.currentPage == totalPages - 1
        val isFossFinishPage = BuildConfig.IS_FOSS && pagerState.currentPage == totalPages - 1
        if (isAnalyticsPage) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.canvas)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EqhoPrimaryButton(
                    text = "Share anonymous stats & start",
                    onClick = {
                        onAnalyticsOptInChanged(true)
                        onFinishOnboarding(effectiveModelKey)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EqhoSecondaryButton(
                        text = "Back",
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
                            }
                        },
                        modifier = Modifier.height(44.dp)
                    )
                    EqhoSecondaryButton(
                        text = "No thanks, keep off",
                        onClick = {
                            onAnalyticsOptInChanged(false)
                            onFinishOnboarding(effectiveModelKey)
                        },
                        textColor = colors.textMuted,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.canvas)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (pagerState.currentPage > 0) {
                    EqhoSecondaryButton(
                        text = "Back",
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
                            }
                        },
                        modifier = Modifier.height(48.dp)
                    )
                }

                EqhoPrimaryButton(
                    text = if (isFossFinishPage) "Start using Eqho" else "Continue",
                    onClick = {
                        if (pagerState.currentPage == 2 &&
                            settings.activeModelKey.isBlank() &&
                            effectiveModelKey.isNotBlank()
                        ) {
                            onSelectModel(effectiveModelKey)
                        }
                        if (isFossFinishPage) {
                            onFinishOnboarding(effectiveModelKey)
                        } else {
                            scope.launch {
                                pagerState.animateScrollToPage(
                                    (pagerState.currentPage + 1).coerceAtMost(totalPages - 1)
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                )
            }
        }
    }
}

@Composable
private fun PageWelcomeHero() {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current

    var pulseTarget by remember { mutableFloatStateOf(0.45f) }
    val animatedLevel by animateFloatAsState(
        targetValue = pulseTarget,
        animationSpec = tween(durationMillis = 360),
        label = "welcomePillPulse"
    )
    LaunchedEffect(pulseTarget) {
        if (pulseTarget > 0.5f) {
            delay(420L)
            pulseTarget = 0.45f
        }
    }

    // Cohesive Hero Showcase (fits cleanly with the 3-row feature card on one single screen)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .clickable {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.CLICK)
                pulseTarget = 0.95f
            },
        shape = RoundedCornerShape(14.dp),
        color = colors.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier
                    .size(50.dp)
                    .border(0.8.dp, colors.border, RoundedCornerShape(14.dp)),
                shape = RoundedCornerShape(14.dp),
                color = colors.canvas
            ) {
                Box(contentAlignment = Alignment.Center) {
                    EqhoBrandMark(
                        modifier = Modifier.size(26.dp),
                        contentDescription = "Eqho"
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = "Speak anywhere.\n100% offline.",
                    color = colors.text,
                    fontSize = 23.sp,
                    lineHeight = 29.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Private voice-to-text beside your keyboard.",
                    color = colors.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center
                )
            }

            DesktopIridescentWavePill(
                bars = listOf(0.32f, 0.58f, 0.84f, 0.46f, 0.72f, 0.38f),
                level = animatedLevel,
                isDark = colors.isDark,
                pillWidth = 142.dp,
                pillHeight = 41.dp
            )

            Text(
                text = "Tap the pill to feel it react · Swipe to continue",
                color = colors.textSubtle,
                fontSize = 11.sp
            )
        }
    }

    // Tight, cohesive 3-point overview card right below hero (zero scrolling needed)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        color = colors.surface
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            WelcomeFeatureRow(
                icon = { EqhoKeyboardIcon(tint = colors.accentLine, size = 19.dp) },
                title = "Keep your favorite keyboard",
                subtitle = "Appears only while you are typing."
            )
            HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
            WelcomeFeatureRow(
                icon = { EqhoMicIcon(tint = colors.accentLine, size = 19.dp) },
                title = "Private on your phone",
                subtitle = "No cloud, no account, works offline."
            )
            HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
            WelcomeFeatureRow(
                icon = { EqhoCheckIcon(tint = colors.accentLine, size = 19.dp) },
                title = "Live text streaming",
                subtitle = "Words flow straight into any text box."
            )
        }
    }
}

@Composable
private fun WelcomeFeatureRow(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String
) {
    val colors = LocalEqhoColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(colors.surfaceTertiary),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        }
    }
}

@Composable
private fun PageFloatingAndAutoInsert(
    readiness: SystemReadiness,
    onRefreshReadiness: () -> Unit,
    onEnableFloating: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onRefreshReadiness()
        if (granted) {
            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.CONFIRM)
            if (canDrawOverlays(context)) {
                onEnableFloating()
            }
        }
    }

    // Auto-normalize happens inside PageLanguageAndModel; keep PageFloatingAndAutoInsert clean
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "Activate floating dictation",
            color = colors.text,
            fontSize = 21.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Grant these once so Eqho appears with your keyboard and types directly.",
            color = colors.textMuted,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
    }

    Spacer(modifier = Modifier.height(2.dp))

    // Pure brand palette: Eqho Blue checkmark when active, calm neutral borders, ALWAYS interactive!
    InteractivePermissionCard(
        stepNumber = "1",
        title = "Microphone access",
        subtitle = "Captures audio locally while listening.",
        granted = readiness.hasMicPermission,
        actionLabel = "Allow",
        onAction = {
            if (readiness.hasMicPermission) {
                openAppPermissionSettings(context)
            } else {
                micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    )

    InteractivePermissionCard(
        stepNumber = "2",
        title = "Floating mic button",
        subtitle = "Floats neatly beside your keyboard in any app.",
        granted = readiness.canDrawOverlays,
        actionLabel = "Open Settings",
        onAction = { openOverlayPermissionSettings(context) }
    )

    InteractivePermissionCard(
        stepNumber = "3",
        title = "Auto-Insert",
        subtitle = "Shows only while typing and inserts text directly.",
        granted = readiness.isAccessibilityEnabled,
        actionLabel = "Enable Eqho",
        onAction = {
            if (readiness.isAccessibilityEnabled) {
                openAccessibilitySettings(context)
            } else {
                showAccessibilityDisclosure = true
            }
        }
    )

    if (showAccessibilityDisclosure) {
        AccessibilityDisclosureDialog(
            onConfirmOpenSettings = {
                showAccessibilityDisclosure = false
                openAccessibilitySettings(context)
            },
            onDismiss = { showAccessibilityDisclosure = false }
        )
    }
}

private fun openAppPermissionSettings(context: android.content.Context) {
    runCatching {
        val intent = android.content.Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            "package:${context.packageName}".toUri()
        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

@Composable
private fun InteractivePermissionCard(
    stepNumber: String,
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val shape = RoundedCornerShape(12.dp)

    // Always calm neutral surface + thin subtle outline (ZERO loud green borders or green circles)
    // Entire card remains clickable even after enabled so the user can inspect or adjust anytime.
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, shape)
            .clip(shape)
            .clickable {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onAction()
            },
        shape = shape,
        color = colors.surface
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Brand-pure Eqho Blue checkmark when active; subtle neutral circle when pending
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(if (granted) colors.accentFill else colors.surfaceTertiary)
                        .border(
                            0.8.dp,
                            if (granted) colors.accentFill else colors.border,
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (granted) {
                        EqhoCheckIcon(tint = Color.White, size = 15.dp)
                    } else {
                        Text(
                            text = stepNumber,
                            color = colors.text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = title,
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = subtitle,
                        color = colors.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }

                if (granted) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Active",
                            color = colors.accentLine,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        EqhoChevronIcon(
                            tint = colors.textSubtle,
                            size = 13.dp,
                            direction = ChevronDirection.RIGHT
                        )
                    }
                }
            }

            if (!granted) {
                EqhoPrimaryButton(
                    text = actionLabel,
                    onClick = onAction,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun PageLanguageAndModel(
    selectedLanguageCode: String,
    effectiveModelKey: String,
    deviceRamMb: Long,
    languages: List<LanguageInfo>,
    models: List<MobileModelInfo>,
    downloadStates: Map<String, ModelDownloadProgress>,
    onSelectLanguage: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onDownloadModel: (MobileModelInfo) -> Unit,
    onCancelDownload: (MobileModelInfo) -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    var showLanguageDialog by remember { mutableStateOf(false) }
    var languagesPreviewModel by remember { mutableStateOf<MobileModelInfo?>(null) }

    val isEnglishSelected = selectedLanguageCode.equals("en", ignoreCase = true)
    val selectedLanguage = remember(selectedLanguageCode, languages) {
        languages.firstOrNull { it.code.equals(selectedLanguageCode, ignoreCase = true) }
    }
    val selectedLanguageName = selectedLanguage?.name ?: selectedLanguageCode.uppercase(Locale.ROOT)
    val recommendedForLang = remember(selectedLanguageCode, deviceRamMb) {
        recommendedModelKeyForLanguage(selectedLanguageCode, deviceRamMb)
    }

    // Hide irrelevant English-only models when the user picks a non-English language!
    val visibleModels = remember(models, isEnglishSelected) {
        if (isEnglishSelected) models else models.filter { !it.englishOnly }
    }

    // Auto-normalize if user already had an English-only model saved while a non-English language is active
    LaunchedEffect(selectedLanguageCode, effectiveModelKey, models) {
        if (!isEnglishSelected) {
            val active = models.firstOrNull { it.key == effectiveModelKey }
            if (active?.englishOnly == true) {
                onSelectModel(recommendedForLang)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Choose language & model",
            color = colors.text,
            fontSize = 21.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Download once over Wi-Fi, then dictate offline anytime.",
            color = colors.textMuted,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            EqhoTagIcon(tint = colors.accentLine, size = 14.dp)
            Text(
                text = if (BuildConfig.IS_FOSS) {
                    "Free & unlimited · 100% offline & private"
                } else {
                    "60 min/week free · 100% offline & private"
                },
                color = colors.textSubtle,
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal
            )
        }
    }

    // Language selector with crisp country flag (centered 2-line label, no bottom sag)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        color = colors.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable {
                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                    showLanguageDialog = true
                }
                .padding(horizontal = 14.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EqhoGlobeIcon(
                    tint = colors.accentLine,
                    size = 18.dp
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Language",
                        color = colors.textSubtle,
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                    Text(
                        text = selectedLanguageName,
                        color = colors.text,
                        fontSize = 14.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
            EqhoChevronIcon(
                tint = colors.textMuted,
                size = 16.dp,
                direction = ChevronDirection.DOWN
            )
        }
    }

    // Clean model cards: compact title-row language pill, flush-left subtitle, light calm typography
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        visibleModels.forEach { model ->
            val progress = downloadStates[model.key]
                ?: ModelDownloadProgress(model.key, ModelDownloadStatus.NOT_INSTALLED)
            val isSelected = model.key == effectiveModelKey
            val isInstalled = progress.status == ModelDownloadStatus.INSTALLED
            val isDownloading = progress.status == ModelDownloadStatus.DOWNLOADING ||
                progress.status == ModelDownloadStatus.QUEUED
            val isRecommended = model.key == recommendedForLang

            // Inline suitability warning ONLY inside the selected card when suboptimal (NO loud top banner)
            val inlineWarn = remember(selectedLanguage, model, isSelected) {
                if (isSelected) evaluateModelLanguageSuitability(selectedLanguage, model) else null
            }

            val cardShape = RoundedCornerShape(12.dp)
            val borderColor = when {
                inlineWarn != null -> colors.warning.copy(alpha = 0.65f)
                isSelected -> colors.accentLine.copy(alpha = 0.55f)
                else -> colors.borderSubtle
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(width = 0.8.dp, color = borderColor, shape = cardShape)
                    .clip(cardShape)
                    .clickable {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        onSelectModel(model.key)
                    },
                shape = cardShape,
                color = colors.surface
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(17.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) colors.accentFill else Color.Transparent)
                                    .border(
                                        1.dp,
                                        if (isSelected) colors.accentFill else colors.border,
                                        CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isSelected) {
                                    EqhoCheckIcon(tint = Color.White, size = 10.dp)
                                }
                            }

                            Text(
                                text = model.name,
                                color = colors.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )

                            if (inlineWarn != null) {
                                EqhoWarningTriangleIcon(
                                    tint = colors.warning,
                                    size = 13.dp
                                )
                            }

                            val canExpandLanguages = !model.englishOnly
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.surfaceTertiary)
                                    .border(0.6.dp, colors.borderSubtle, RoundedCornerShape(6.dp))
                                    .then(
                                        if (canExpandLanguages) {
                                            Modifier.clickable {
                                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                                languagesPreviewModel = model
                                            }
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                if (!model.englishOnly) {
                                    EqhoGlobeIcon(
                                        tint = colors.textMuted,
                                        size = 10.dp
                                    )
                                }
                                Text(
                                    text = modelCompactLanguageLabel(model.key),
                                    color = colors.textMuted,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Normal,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                if (canExpandLanguages) {
                                    EqhoChevronIcon(
                                        tint = colors.textSubtle,
                                        size = 9.dp,
                                        direction = ChevronDirection.RIGHT
                                    )
                                }
                            }
                        }

                        // Brand-cohesive badge: Desktop seal-check icon for Recommended, blue check for Installed (ZERO green)
                        when {
                            isRecommended -> {
                                NeutralModelBadge(
                                    label = "Recommended",
                                    useSealIcon = true,
                                    accentCheck = false,
                                    highlight = true
                                )
                            }

                            isInstalled -> {
                                NeutralModelBadge(
                                    label = "Installed",
                                    useSealIcon = false,
                                    accentCheck = true,
                                    highlight = false
                                )
                            }
                        }
                    }

                    // Flush-left subtitle aligned with elements below + clean right-aligned size
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = modelShortPerformanceCopy(model.key),
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        )
                        Text(
                            text = "${model.sizeMb} MB",
                            color = colors.textSubtle,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Normal,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    // Inline quiet warning note inside the card when selected model is suboptimal for chosen language
                    if (inlineWarn != null) {
                        Text(
                            text = "Global Turbo gives cleaner results for $selectedLanguageName.",
                            color = colors.warning,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }

                    if (isDownloading) {
                        val nominalBytes = model.sizeMb * 1024L * 1024L
                        val totalBytes = if (progress.totalBytes > 0L) progress.totalBytes else nominalBytes
                        EqhoLinearProgressBar(
                            progressFraction = if (progress.status == ModelDownloadStatus.QUEUED) {
                                0.06f
                            } else {
                                progress.progressPercent / 100f
                            }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (progress.status == ModelDownloadStatus.QUEUED) {
                                    "Starting download…"
                                } else {
                                    "${progress.progressPercent}% · ${formatBytesMb(progress.downloadedBytes)} / ${formatBytesMb(totalBytes)}"
                                },
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                            EqhoSecondaryButton(
                                text = "Cancel",
                                onClick = { onCancelDownload(model) }
                            )
                        }
                    } else if (isSelected && !isInstalled) {
                        EqhoPrimaryButton(
                            text = if (progress.status == ModelDownloadStatus.FAILED) {
                                "Retry download"
                            } else {
                                "Download (${model.sizeMb} MB)"
                            },
                            onClick = { onDownloadModel(model) },
                            leadingIcon = { EqhoDownloadIcon(tint = Color.White, size = 16.dp) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }

    if (showLanguageDialog) {
        OnboardingLanguagePickerDialog(
            currentCode = selectedLanguageCode,
            deviceRamMb = deviceRamMb,
            languages = languages,
            onSelectLanguage = { code ->
                onSelectLanguage(code)
                showLanguageDialog = false
            },
            onDismiss = { showLanguageDialog = false }
        )
    }

    val previewModel = languagesPreviewModel
    if (previewModel != null) {
        ModelSupportedLanguagesDialog(
            model = previewModel,
            languages = supportedLanguagesForModel(previewModel.key, languages),
            onDismiss = { languagesPreviewModel = null }
        )
    }
}

@Composable
private fun NeutralModelBadge(
    label: String,
    useSealIcon: Boolean,
    accentCheck: Boolean,
    highlight: Boolean
) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(999.dp)
    val bg = if (highlight) colors.accentFill.copy(alpha = 0.16f) else colors.surfaceTertiary
    val border = if (highlight) colors.accentLine.copy(alpha = 0.35f) else colors.borderSubtle
    val textColor = if (highlight) colors.accentLine else colors.textMuted

    Row(
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(0.7.dp, border, shape)
            .padding(horizontal = 6.dp, vertical = 2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        if (useSealIcon) {
            EqhoSealCheckIcon(tint = colors.accentLine, size = 11.dp)
        } else if (accentCheck) {
            EqhoCheckIcon(tint = colors.accentLine, size = 10.dp)
        }
        Text(
            text = label,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * Draws a subtle vertical scrollbar thumb on the right edge of a scrollable [LazyColumn]
 * so users immediately see there are more items below.
 */
internal fun Modifier.eqhoVerticalScrollbar(
    listState: LazyListState,
    thumbColor: Color
): Modifier = drawWithContent {
    drawContent()
    val layoutInfo = listState.layoutInfo
    val totalItems = layoutInfo.totalItemsCount
    val visibleItems = layoutInfo.visibleItemsInfo.size
    if (totalItems > visibleItems && visibleItems > 0) {
        val trackHeight = size.height
        val thumbHeight = (trackHeight * (visibleItems.toFloat() / totalItems.toFloat()))
            .coerceIn(28.dp.toPx(), trackHeight * 0.65f)
        val maxScrollIndex = (totalItems - visibleItems).coerceAtLeast(1)
        val fraction = (listState.firstVisibleItemIndex.toFloat() / maxScrollIndex.toFloat())
            .coerceIn(0f, 1f)
        val thumbTop = (trackHeight - thumbHeight) * fraction
        val thumbWidth = 3.dp.toPx()
        drawRoundRect(
            color = thumbColor,
            topLeft = Offset(size.width - thumbWidth, thumbTop),
            size = Size(thumbWidth, thumbHeight),
            cornerRadius = CornerRadius(thumbWidth / 2f, thumbWidth / 2f)
        )
    }
}

@Composable
internal fun ModelSupportedLanguagesDialog(
    model: MobileModelInfo,
    languages: List<LanguageInfo>,
    onDismiss: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val listState = rememberLazyListState()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(14.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = model.name,
                    color = colors.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${languages.size} verified languages · ${model.sizeMb} MB",
                    color = colors.textMuted,
                    fontSize = 12.sp
                )
            }
        },
        text = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .eqhoVerticalScrollbar(listState, colors.border.copy(alpha = 0.85f))
                        .padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(languages, key = { it.code }) { lang ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = languageCodeTag(lang.code),
                                color = colors.textSubtle,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(30.dp)
                            )
                            Text(
                                text = lang.name,
                                color = colors.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
                if (listState.canScrollForward) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(26.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, colors.surface)
                                )
                            )
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = colors.accentLine, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PageTryLiveSandbox(
    readiness: SystemReadiness,
    isOverlayRunning: Boolean,
    effectiveModelKey: String,
    models: List<MobileModelInfo>,
    downloadStates: Map<String, ModelDownloadProgress>,
    onJumpToPermissions: () -> Unit,
    onJumpToModel: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    var testText by rememberSaveable { mutableStateOf("") }
    var sandboxFocused by remember { mutableStateOf(false) }

    val anyModelInstalled = models.any {
        downloadStates[it.key]?.status == ModelDownloadStatus.INSTALLED
    }
    val activeModel = models.firstOrNull { it.key == effectiveModelKey } ?: models.firstOrNull()

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "Try it live",
            color = colors.text,
            fontSize = 21.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Follow these quick steps to test offline dictation.",
            color = colors.textMuted,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
    }

    // Brand-cohesive neutral readiness chips: Eqho Blue checkmark when ready, amber (!) when attention needed
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ReadinessChip(
            label = "Mic",
            ready = readiness.hasMicPermission,
            onClick = onJumpToPermissions
        )
        ReadinessChip(
            label = "Floating",
            ready = readiness.canDrawOverlays && isOverlayRunning,
            onClick = onJumpToPermissions
        )
        ReadinessChip(
            label = "Auto-Insert",
            ready = readiness.isAccessibilityEnabled,
            onClick = onJumpToPermissions
        )
        ReadinessChip(
            label = activeModel?.name ?: "Model",
            ready = anyModelInstalled,
            onClick = onJumpToModel
        )
    }

    // Crystal-clear 4-step micro-guide
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        color = colors.surface
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SandboxStepRow(number = "1", text = "Tap the text box below to open your keyboard")
            SandboxStepRow(number = "2", text = "Tap the floating Eqho button (or Launch pill below)")
            SandboxStepRow(number = "3", text = "Speak a short sentence")
            SandboxStepRow(number = "4", text = "Tap ✓ on the pill to finish")
        }
    }

    // Live interactive test scratchpad (Launch floating pill stays muted/disabled until box is tapped)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                0.8.dp,
                if (sandboxFocused) colors.accentLine.copy(alpha = 0.55f) else colors.borderSubtle,
                RoundedCornerShape(12.dp)
            ),
        shape = RoundedCornerShape(12.dp),
        color = colors.surface
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 104.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceTertiary)
                    .border(
                        0.8.dp,
                        if (sandboxFocused) colors.accentLine.copy(alpha = 0.45f) else colors.borderSubtle,
                        RoundedCornerShape(10.dp)
                    )
                    .padding(14.dp)
            ) {
                if (testText.isEmpty()) {
                    Text(
                        text = "1. Tap here first to open your keyboard…",
                        color = colors.textSubtle,
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    )
                }
                BasicTextField(
                    value = testText,
                    onValueChange = { testText = it },
                    textStyle = TextStyle(
                        color = colors.text,
                        fontSize = 15.sp,
                        lineHeight = 22.sp
                    ),
                    cursorBrush = SolidColor(colors.accentLine),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 80.dp)
                        .onFocusChanged { focusState ->
                            sandboxFocused = focusState.isFocused
                        }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EqhoSecondaryButton(
                    text = if (sandboxFocused) "Launch floating pill" else "Tap box above first",
                    enabled = sandboxFocused,
                    onClick = {
                        when {
                            !readiness.canDrawOverlays -> openOverlayPermissionSettings(context)
                            !readiness.hasMicPermission -> onJumpToPermissions()
                            else -> EqhoOverlayService.startQuickDictation(context)
                        }
                    },
                    leadingIcon = {
                        EqhoMicIcon(
                            tint = if (sandboxFocused) colors.accentLine else colors.textSubtle,
                            size = 16.dp
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
                if (testText.isNotEmpty()) {
                    EqhoSecondaryButton(
                        text = "Clear",
                        onClick = { testText = "" }
                    )
                }
            }
        }
    }
}

@Composable
private fun SandboxStepRow(
    number: String,
    text: String
) {
    val colors = LocalEqhoColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(colors.surfaceTertiary)
                .border(0.7.dp, colors.border, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = number,
                color = colors.accentLine,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
        Text(
            text = text,
            color = colors.textMuted,
            fontSize = 12.sp,
            lineHeight = 16.sp
        )
    }
}

/**
 * Page 5: Transparent, scannable, GDPR- and Play-Store-compliant explicit Analytics opt-in step.
 * Zero events are ever sent unless the user explicitly chooses "Share anonymous stats & start".
 */
@Composable
private fun PageAnalyticsOptIn() {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        color = colors.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier
                    .size(50.dp)
                    .border(0.8.dp, colors.border, RoundedCornerShape(14.dp)),
                shape = RoundedCornerShape(14.dp),
                color = colors.canvas
            ) {
                Box(contentAlignment = Alignment.Center) {
                    EqhoChartBarIcon(tint = colors.accentLine, size = 24.dp)
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Help make Eqho better",
                    color = colors.text,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "One quick optional step. Anonymous stats help us tune offline speed and model choices on your phone.",
                    color = colors.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        color = colors.surface
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            WelcomeFeatureRow(
                icon = { EqhoChartBarIcon(tint = colors.accentLine, size = 18.dp) },
                title = "Shared anonymously",
                subtitle = "App version, phone memory tier and CPU type, models and languages used, dictation and file lengths and formats, whether inserting text failed, and free-limit and unlock events. Full list in the privacy policy."
            )
            HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
            WelcomeFeatureRow(
                icon = { EqhoShieldCheckIcon(tint = colors.accentLine, size = 18.dp) },
                title = "Never collected",
                subtitle = "Voice audio, transcripts, passwords, apps, or personal info."
            )
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Change anytime in Settings · Data",
            color = colors.textSubtle,
            fontSize = 11.sp
        )
        Text(
            text = stringResource(R.string.privacy_policy),
            color = colors.accentLine,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            textDecoration = TextDecoration.Underline,
            modifier = Modifier
                .clickable {
                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, BuildConfig.PRIVACY_URL.toUri())
                        )
                    }
                }
                .padding(vertical = 4.dp)
        )
    }
}

@Composable
private fun ReadinessChip(
    label: String,
    ready: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val shape = RoundedCornerShape(999.dp)

    // Strict brand monochrome surface: blue checkmark for done, amber exclamation circle for pending
    Row(
        modifier = Modifier
            .height(36.dp)
            .clip(shape)
            .background(colors.surface)
            .border(0.8.dp, colors.borderSubtle, shape)
            .clickable {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onClick()
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (ready) {
            EqhoCheckIcon(tint = colors.accentLine, size = 14.dp)
        } else {
            EqhoWarningCircleIcon(tint = colors.warning, size = 15.dp)
        }
        Text(
            text = label,
            color = if (ready) colors.text else colors.textMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun OnboardingLanguagePickerDialog(
    currentCode: String,
    deviceRamMb: Long,
    languages: List<LanguageInfo>,
    onSelectLanguage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    var query by remember { mutableStateOf("") }
    val multilingualEligible = remember(deviceRamMb) { isMultilingualRamEligible(deviceRamMb) }
    val filtered = remember(query, languages, deviceRamMb) {
        filterLanguagesForPicker(
            languages = languages,
            query = query,
            deviceRamMb = deviceRamMb
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(14.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Dictation Language",
                    color = colors.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (multilingualEligible) "21 verified languages" else "English only (< 6 GB RAM)",
                    color = colors.textMuted,
                    fontSize = 12.sp
                )
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (multilingualEligible) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(10.dp)),
                        color = colors.surfaceTertiary,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            EqhoSearchIcon(tint = colors.textMuted, size = 16.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) {
                                    Text("Search…", color = colors.textSubtle, fontSize = 14.sp)
                                }
                                BasicTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    singleLine = true,
                                    textStyle = TextStyle(color = colors.text, fontSize = 14.sp),
                                    cursorBrush = SolidColor(colors.accentLine),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                val listState = rememberLazyListState()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (multilingualEligible) 280.dp else 64.dp)
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .eqhoVerticalScrollbar(listState, colors.border.copy(alpha = 0.85f))
                            .padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(filtered, key = { it.code }) { lang ->
                            val isSelected = lang.code.equals(currentCode, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) colors.surfaceTertiary else Color.Transparent)
                                    .clickable {
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                        onSelectLanguage(lang.code)
                                    }
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = languageCodeTag(lang.code),
                                    color = if (isSelected) colors.accentLine else colors.textSubtle,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.width(30.dp)
                                )
                                Text(
                                    text = lang.name,
                                    color = colors.text,
                                    fontSize = 14.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isSelected) {
                                    EqhoCheckIcon(tint = colors.accentLine, size = 16.dp)
                                }
                            }
                        }
                    }
                    if (listState.canScrollForward) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(28.dp)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Transparent, colors.surface)
                                    )
                                )
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = colors.textMuted, fontSize = 14.sp)
            }
        }
    )
}
