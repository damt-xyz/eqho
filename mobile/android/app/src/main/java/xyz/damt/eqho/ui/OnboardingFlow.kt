package xyz.damt.eqho.ui

import xyz.damt.eqho.i18n.languageName
import xyz.damt.eqho.i18n.trCount
import xyz.damt.eqho.i18n.tr
import xyz.damt.eqho.i18n.trIn
import android.Manifest
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import kotlinx.coroutines.launch
import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.toggleFavoriteLanguageCode
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.overlay.EqhoOverlayService
import xyz.damt.eqho.theme.EqhoBlueGradient
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.onboarding.FloatingButtonDemo
import xyz.damt.eqho.ui.onboarding.KeyboardDemo
import xyz.damt.eqho.ui.onboarding.VoiceNoteDemo
import java.util.Locale
import xyz.damt.eqho.i18n.AppLanguage

/** The onboarding pages in order. STATS exists only in the play flavor. */
internal enum class OnboardingPage { HOW, KEYBOARD, AUDIO, PERMISSIONS, MODEL, TRY, STATS }

internal fun onboardingPages(isFoss: Boolean): List<OnboardingPage> =
    OnboardingPage.entries.filter { !(isFoss && it == OnboardingPage.STATS) }

@Composable
fun OnboardingFlow(
    initialPage: Int = 0,
    settings: EqhoSettings,
    deviceRamMb: Long,
    languages: List<LanguageInfo>,
    models: List<MobileModelInfo>,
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

    val pages = remember { onboardingPages(BuildConfig.IS_FOSS) }
    val totalPages = pages.size
    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(0, totalPages - 1),
        pageCount = { totalPages }
    )
    val (readiness, refreshReadiness) = rememberSystemReadiness()
    val isOverlayRunning by EqhoOverlayService.isRunning.collectAsState()

    // The system input-method picker is a dialog: it does not resume the activity,
    // so refresh readiness whenever our window regains focus.
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) {
        if (windowFocused) refreshReadiness()
    }

    var explicitModelSelection by rememberSaveable { mutableStateOf(false) }
    val installedKeys = remember(downloadStates) {
        downloadStates.filterValues { it.status == ModelDownloadStatus.INSTALLED }.keys
    }
    val choices = remember(
        settings.selectedLanguageCode,
        settings.activeModelKey,
        deviceRamMb,
        models,
        installedKeys,
        explicitModelSelection
    ) {
        onboardingDownloadChoices(
            language = settings.selectedLanguageCode,
            savedKey = settings.activeModelKey,
            deviceRamMb = deviceRamMb,
            models = models,
            installedKeys = installedKeys,
            preferSavedKey = explicitModelSelection
        )
    }
    val effectiveModelKey = choices.selected?.key.orEmpty()
    val currentPage = pages[pagerState.currentPage.coerceIn(0, totalPages - 1)]
    val activeDownload = remember(downloadStates, effectiveModelKey) {
        val preferred = downloadStates[effectiveModelKey]?.takeIf {
            it.status == ModelDownloadStatus.QUEUED || it.status == ModelDownloadStatus.DOWNLOADING
        }
        preferred ?: downloadStates.values.firstOrNull {
            it.status == ModelDownloadStatus.QUEUED || it.status == ModelDownloadStatus.DOWNLOADING
        }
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

    fun scrollTo(page: OnboardingPage) {
        val idx = pages.indexOf(page)
        if (idx >= 0) scope.launch { pagerState.animateScrollToPage(idx) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Top bar: progress dots (active one is a 22 dp pill) and Skip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.semantics {
                    contentDescription = tr("Step {0} of {1}", pagerState.currentPage + 1, totalPages)
                },
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(totalPages) { idx ->
                    val isCurrent = pagerState.currentPage == idx
                    val dotWidth by animateDpAsState(
                        targetValue = if (isCurrent) 22.dp else 6.dp,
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
                            .height(6.dp)
                            .width(dotWidth)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        onFinishOnboarding(effectiveModelKey)
                    }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = tr("Skip"),
                    color = colors.textMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        if (activeDownload != null) {
            val isQueued = activeDownload.status == ModelDownloadStatus.QUEUED
            val targetFraction = if (isQueued) {
                0.04f
            } else {
                (activeDownload.progressPercent / 100f).coerceIn(0.02f, 1f)
            }
            val animatedFraction by animateFloatAsState(
                targetValue = targetFraction,
                animationSpec = tween(250),
                label = "onboardingDownloadStrip"
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(colors.borderSubtle)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedFraction)
                            .fillMaxHeight()
                            .background(EqhoBlueGradient)
                    )
                }
                if (currentPage != OnboardingPage.MODEL) {
                    Text(
                        text = if (isQueued) {
                            tr("Downloading voice model…")
                        } else {
                            tr("Downloading voice model · {0}%", activeDownload.progressPercent)
                        },
                        color = colors.textMuted,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        style = EqhoTextStyles.Tabular,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Every page is vertically centered between the top and bottom bars; scrolls on small screens.
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { pageIndex ->
            val page = pages[pageIndex]
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val viewportMinHeight = maxHeight
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = viewportMinHeight)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)
                ) {
                    when (page) {
                        OnboardingPage.HOW -> PageHowItWorks(
                            isActive = pagerState.settledPage == pageIndex
                        )

                        OnboardingPage.KEYBOARD -> PageEqhoKeyboard(
                            readiness = readiness,
                            isActive = pagerState.settledPage == pageIndex
                        )

                        OnboardingPage.AUDIO -> PageAudioFiles(
                            isActive = pagerState.settledPage == pageIndex
                        )

                        OnboardingPage.PERMISSIONS -> PagePermissions(
                            readiness = readiness,
                            onRefreshReadiness = refreshReadiness,
                            onEnableFloating = {
                                onUpdateSettings { it.copy(floatingPillEnabled = true) }
                                EqhoOverlayService.startBubble(context)
                            }
                        )

                        OnboardingPage.MODEL -> PageLanguageAndModel(
                            selectedLanguageCode = settings.selectedLanguageCode,
                            favoriteLanguageCodes = settings.favoriteLanguageCodes,
                            choices = choices,
                            deviceRamMb = deviceRamMb,
                            languages = languages,
                            models = models,
                            downloadStates = downloadStates,
                            onSelectLanguage = { code ->
                                explicitModelSelection = false
                                onSelectLanguage(code)
                            },
                            onToggleFavoriteLanguage = { code ->
                                onUpdateSettings {
                                    it.copy(
                                        favoriteLanguageCodes = toggleFavoriteLanguageCode(
                                            it.favoriteLanguageCodes,
                                            code
                                        )
                                    )
                                }
                            },
                            onSelectModel = { key ->
                                explicitModelSelection = true
                                onSelectModel(key)
                            },
                            onDownloadModel = { model ->
                                explicitModelSelection = true
                                if (settings.activeModelKey != model.key) {
                                    onSelectModel(model.key)
                                }
                                onDownloadModel(model)
                            },
                            onCancelDownload = onCancelDownload
                        )

                        OnboardingPage.TRY -> PageTryLiveSandbox(
                            isPageActive = currentPage == OnboardingPage.TRY,
                            readiness = readiness,
                            isOverlayRunning = isOverlayRunning,
                            effectiveModelKey = effectiveModelKey,
                            downloadStates = downloadStates,
                            onJumpToPermissions = { scrollTo(OnboardingPage.PERMISSIONS) },
                            onJumpToModel = { scrollTo(OnboardingPage.MODEL) }
                        )

                        OnboardingPage.STATS -> PageAnalyticsOptIn()
                    }
                }
            }
        }

        // Bottom bar: always equal-width 44 dp buttons with a 10 dp gap. They use
        // OnboardingBottomButton (slimmer inner padding than the shared Eqho buttons)
        // so "Share anonymously" fits in full on a 360 dp screen.
        val isLastPage = pagerState.currentPage == totalPages - 1
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.canvas)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val goBack: () -> Unit = {
                scope.launch {
                    pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
                }
            }
            when {
                currentPage == OnboardingPage.HOW -> {
                    OnboardingBottomButton(
                        text = tr("Get started"),
                        primary = true,
                        onClick = {
                            scope.launch { pagerState.animateScrollToPage(1.coerceAtMost(totalPages - 1)) }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    )
                }

                currentPage == OnboardingPage.STATS -> {
                    OnboardingBottomButton(
                        text = tr("No thanks"),
                        primary = false,
                        onClick = {
                            onAnalyticsOptInChanged(false)
                            onFinishOnboarding(effectiveModelKey)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    )
                    OnboardingBottomButton(
                        text = tr("Share anonymously"),
                        primary = true,
                        onClick = {
                            onAnalyticsOptInChanged(true)
                            onFinishOnboarding(effectiveModelKey)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    )
                }

                else -> {
                    OnboardingBottomButton(
                        text = tr("Back"),
                        primary = false,
                        onClick = goBack,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    )
                    OnboardingBottomButton(
                        text = if (isLastPage) tr("Start using Eqho") else tr("Continue"),
                        enabled = currentPage != OnboardingPage.MODEL || choices.selected != null,
                        primary = true,
                        onClick = {
                            if (currentPage == OnboardingPage.MODEL &&
                                settings.activeModelKey != effectiveModelKey &&
                                effectiveModelKey.isNotBlank()
                            ) {
                                onSelectModel(effectiveModelKey)
                            }
                            if (isLastPage) {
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
                            .height(44.dp)
                    )
                }
            }
        }
    }
}

/**
 * Bottom-bar button: the same look as the shared EqhoPrimaryButton / EqhoSecondaryButton,
 * but with slimmer horizontal padding so the longest label ("Share anonymously") shows
 * in full on a 360 dp screen. Both bar buttons stay exactly equal width via the
 * caller's equal weights.
 */
@Composable
private fun OnboardingBottomButton(
    text: String,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val shape = RoundedCornerShape(8.dp)
    val click: () -> Unit = {
        EqhoHaptics.perform(
            context,
            hapticsEnabled,
            if (primary) EqhoHaptics.Pattern.CLICK else EqhoHaptics.Pattern.TICK
        )
        onClick()
    }
    val label: @Composable RowScope.() -> Unit = {
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
    if (primary) {
        Button(
            onClick = click,
            enabled = enabled,
            modifier = modifier,
            shape = shape,
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.accentFill,
                contentColor = Color.White
            ),
            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
            content = label
        )
    } else {
        OutlinedButton(
            onClick = click,
            modifier = modifier,
            shape = shape,
            border = BorderStroke(0.8.dp, colors.border),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = if (colors.isDark) Color.White.copy(alpha = 0.04f) else colors.surface,
                contentColor = colors.text
            ),
            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
            content = label
        )
    }
}

/**
 * Shared type scale of the onboarding page headings — all four numbers live here,
 * so a later retune (e.g. 32 / 18) is a one-line edit per value.
 */
private object OnboardingHeadingType {
    val titleFontSize = 36.sp
    val titleLineHeight = 42.sp
    val subtitleFontSize = 18.sp
    val subtitleLineHeight = 26.sp
}

internal class FittedTitle(val sentences: List<String>, val scale: Float)

/**
 * Keeps long words whole: "Sprachnachrichten" does not fit a small screen at full size, and Android then breaks it
 * anywhere. Words tied together by a non-breaking space may part first; what is still too wide makes the title smaller.
 */
internal fun fitTitle(sentences: List<String>, maxWidth: Int, canBreakAnywhere: Boolean, widthOf: (String) -> Int): FittedTitle {
    if (canBreakAnywhere || maxWidth <= 0) return FittedTitle(sentences, 1f)
    val loose = sentences.map { sentence ->
        if (sentence.split(' ').all { widthOf(it) <= maxWidth }) sentence else sentence.replace('\u00A0', ' ')
    }
    val widest = loose.flatMap { it.split(' ') }.maxOf(widthOf)
    return FittedTitle(loose, if (widest <= maxWidth) 1f else maxWidth * 0.99f / widest)
}

/**
 * Centered page title with a muted subtitle. Each sentence is its own Text, stacked with a 4 dp gap,
 * so no sentence is ever wrapped across another one. Wraps by itself, never cut.
 */
@Composable
private fun OnboardingPageHeader(
    title: List<String>,
    subtitle: List<String>,
    modifier: Modifier = Modifier
) {
    val colors = LocalEqhoColors.current
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val measurer = rememberTextMeasurer()
        val titleStyle = LocalTextStyle.current.merge(EqhoTextStyles.Heading).copy(
            fontSize = OnboardingHeadingType.titleFontSize,
            fontWeight = FontWeight.SemiBold
        )
        BoxWithConstraints(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val fitted = fitTitle(title, constraints.maxWidth, canBreakAnywhere = AppLanguage.code in setOf("zh", "ja")) {
                measurer.measure(it, titleStyle, softWrap = false).size.width
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                fitted.sentences.forEach { sentence ->
                    Text(
                        text = sentence,
                        color = colors.text,
                        fontSize = OnboardingHeadingType.titleFontSize * fitted.scale,
                        lineHeight = OnboardingHeadingType.titleLineHeight * fitted.scale,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        style = EqhoTextStyles.Heading
                    )
                }
            }
        }
        if (subtitle.isNotEmpty()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                subtitle.forEach { sentence ->
                    Text(
                        text = sentence,
                        color = colors.textMuted,
                        fontSize = OnboardingHeadingType.subtitleFontSize,
                        lineHeight = OnboardingHeadingType.subtitleLineHeight,
                        textAlign = TextAlign.Center,
                        style = EqhoTextStyles.Paragraph
                    )
                }
            }
        }
    }
}

/** Page 1: wordmark, promise and (EQ-R4B) the animated demo. */
@Composable
private fun ColumnScope.PageHowItWorks(isActive: Boolean) {
    EqhoWordmark(
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .height(30.dp),
        contentDescription = "Eqho"
    )
    OnboardingPageHeader(
        title = listOf(
            tr("Speak anywhere."),
            tr("100%\u00A0offline.")
        ),
        subtitle = listOf(
            tr("Tap the Eqho button\u00A0above"),
            tr("your keyboard, then\u00A0talk.")
        )
    )
    Spacer(modifier = Modifier.height(4.dp))
    FloatingButtonDemo(active = isActive)
}

/** Page 2: the Eqho keyboard, with optional Add / Switch actions. Continue never requires it. */
@Composable
private fun ColumnScope.PageEqhoKeyboard(
    readiness: SystemReadiness,
    isActive: Boolean
) {
    OnboardingPageHeader(
        title = listOf(
            tr("Or use the Eqho\u00A0keyboard")
        ),
        subtitle = listOf(
            tr("A keyboard like the one you\u00A0know,"),
            tr("with a talk button built\u00A0in.")
        )
    )
    Spacer(modifier = Modifier.height(4.dp))
    KeyboardDemo(active = isActive)
    OnboardingKeyboardActions(readiness = readiness)
}

/** Page 3: a voice note shared from a chat app becomes text. Nothing to set up here. */
@Composable
private fun ColumnScope.PageAudioFiles(isActive: Boolean) {
    OnboardingPageHeader(
        title = listOf(
            tr("Read your voice\u00A0notes")
        ),
        subtitle = listOf(
            tr("Share one from your chat\u00A0app,"),
            tr("and Eqho writes it\u00A0down.")
        )
    )
    Spacer(modifier = Modifier.height(4.dp))
    VoiceNoteDemo(active = isActive)
}

/** Compact optional keyboard actions that reflect whether the Eqho keyboard is enabled / in use. */
@Composable
internal fun OnboardingKeyboardActions(
    readiness: SystemReadiness,
    modifier: Modifier = Modifier
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EqhoKeyboardIcon(tint = colors.accentLine, size = 18.dp)
        when {
            readiness.isImeSelected -> {
                DoneCheckCircle(size = 18.dp)
                Text(
                    text = tr("Eqho keyboard is in use"),
                    color = colors.textMuted,
                    fontSize = 12.sp
                )
            }

            readiness.isImeEnabled -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DoneCheckCircle(size = 18.dp)
                    Text(text = tr("Added"), color = colors.textMuted, fontSize = 12.sp)
                }
                EqhoSecondaryButton(
                    text = tr("Switch keyboard"),
                    compact = true,
                    onClick = { showInputMethodPicker(context) }
                )
            }

            else -> {
                EqhoSecondaryButton(
                    text = tr("Add keyboard"),
                    compact = true,
                    onClick = { openInputMethodSettings(context) }
                )
                Text(
                    text = tr("Optional"),
                    color = colors.textSubtle,
                    fontSize = 12.sp
                )
            }
        }
    }
}

/** Filled accentLine circle with a check: the "done" mark of the redesign. */
@Composable
private fun DoneCheckCircle(size: androidx.compose.ui.unit.Dp = 22.dp) {
    val colors = LocalEqhoColors.current
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.accentLine),
        contentAlignment = Alignment.Center
    ) {
        EqhoCheckIcon(tint = colors.canvas, size = size * 0.6f)
    }
}

/** Uppercase 11 sp section label (Required / Optional). */
@Composable
private fun OnboardingGroupLabel(text: String) {
    val colors = LocalEqhoColors.current
    Text(
        text = text.uppercase(AppLanguage.locale),
        color = colors.textMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.77.sp,
        modifier = Modifier.padding(start = 2.dp, top = 6.dp)
    )
}

@Composable
private fun OnboardingCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, shape),
        shape = shape,
        color = colors.surface
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

/** One permission row: large blue icon + title + helper; trailing action or done mark once granted. */
@Composable
private fun PermissionRow(
    glyph: String,
    title: String,
    helper: String,
    granted: Boolean,
    actionLabel: String,
    primaryAction: Boolean,
    onAction: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    // The whole row stays tappable once granted so the user can inspect or adjust anytime.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onAction()
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PhIcon(glyph = glyph, tint = colors.accentLine, size = 34.dp)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = helper,
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                style = EqhoTextStyles.Paragraph
            )
        }
        if (granted) {
            Row(
                modifier = Modifier.semantics { contentDescription = tr("{0} is on", title) },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr("On"),
                    color = colors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                DoneCheckCircle(size = 20.dp)
            }
        } else if (primaryAction) {
            EqhoPrimaryButton(text = actionLabel, compact = true, onClick = onAction)
        } else {
            EqhoSecondaryButton(text = actionLabel, compact = true, onClick = onAction)
        }
    }
}

/** Page 3: "Allow three things". */
@Composable
private fun PagePermissions(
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

    OnboardingPageHeader(
        title = listOf(
            tr("Allow three\u00A0things")
        ),
        subtitle = listOf(
            tr("Allow them\u00A0once,"),
            tr("and change them\u00A0later.")
        ),
        modifier = Modifier.padding(bottom = 6.dp)
    )

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OnboardingGroupLabel(tr("Required"))
        OnboardingCard {
            PermissionRow(
                glyph = PhosphorGlyph.MICROPHONE,
                title = tr("Microphone"),
                helper = tr("Hears your voice when you speak."),
                granted = readiness.hasMicPermission,
                actionLabel = tr("Allow"),
                primaryAction = true,
                onAction = {
                    if (readiness.hasMicPermission) {
                        openAppPermissionSettings(context)
                    } else {
                        micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            )
        }

        OnboardingGroupLabel(tr("Optional"))
        OnboardingCard {
            PermissionRow(
                glyph = PhosphorGlyph.BROWSERS,
                title = tr("Floating button"),
                helper = tr("Shows the talk button over any app."),
                granted = readiness.canDrawOverlays,
                actionLabel = tr("Open settings"),
                primaryAction = false,
                onAction = { openOverlayPermissionSettings(context) }
            )
            HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
            PermissionRow(
                glyph = PhosphorGlyph.TEXTBOX,
                title = tr("Auto-Insert"),
                helper = tr("Types your words straight into the text box."),
                granted = readiness.isAccessibilityEnabled,
                actionLabel = tr("Enable"),
                primaryAction = false,
                onAction = {
                    if (readiness.isAccessibilityEnabled) {
                        openAccessibilitySettings(context)
                    } else {
                        showAccessibilityDisclosure = true
                    }
                }
            )
        }
    }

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

/** Page 4: "Choose a model". */
@Composable
private fun PageLanguageAndModel(
    selectedLanguageCode: String,
    favoriteLanguageCodes: Set<String> = emptySet(),
    choices: DownloadChoices,
    deviceRamMb: Long,
    languages: List<LanguageInfo>,
    models: List<MobileModelInfo>,
    downloadStates: Map<String, ModelDownloadProgress>,
    onSelectLanguage: (String) -> Unit,
    onToggleFavoriteLanguage: ((String) -> Unit)? = null,
    onSelectModel: (String) -> Unit,
    onDownloadModel: (MobileModelInfo) -> Unit,
    onCancelDownload: (MobileModelInfo) -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    var showLanguageDialog by remember { mutableStateOf(false) }
    var languagesPreviewModel by remember { mutableStateOf<MobileModelInfo?>(null) }
    var showOtherModels by rememberSaveable { mutableStateOf(false) }

    val selectedLanguage = remember(selectedLanguageCode, languages) {
        languages.firstOrNull { it.code.equals(selectedLanguageCode, ignoreCase = true) }
    }
    val selectedLanguageName = selectedLanguage?.let { languageName(it.code, it.name) } ?: selectedLanguageCode.uppercase(Locale.ROOT)
    val availableKeys = remember(models) { models.map { it.key } }
    val recommendedForLang = remember(selectedLanguageCode, deviceRamMb, availableKeys) {
        recommendedModelKeyForLanguage(selectedLanguageCode, deviceRamMb, availableKeys)
    }

    val selectedModel = choices.selected
    val otherModels = choices.alternatives

    OnboardingPageHeader(
        title = listOf(
            tr("Choose a\u00A0model")
        ),
        subtitle = listOf(
            tr("Downloaded once over Wi-Fi."),
            tr("After that, dictation works\u00A0offline.")
        ),
        modifier = Modifier.padding(bottom = 6.dp)
    )

    OnboardingCard {
        // Language select
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            EqhoGlobeIcon(tint = colors.accentLine, size = 24.dp)
            Text(
                text = tr("Language"),
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Row(
                modifier = Modifier
                    .height(48.dp)
                    .widthIn(max = 200.dp)
                    .padding(vertical = 7.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceTertiary)
                    .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                    .clickable {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        showLanguageDialog = true
                    }
                    .padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = selectedLanguageName,
                    color = colors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                EqhoChevronIcon(
                    tint = colors.textMuted,
                    size = 14.dp,
                    direction = ChevronDirection.DOWN
                )
            }
        }

        if (selectedModel == null) {
            val need = choices.minimumGb
            Text(
                text = if (need == null) tr("Choose another dictation language.")
                    else tr("{0} needs at least {1} GB of RAM.", selectedLanguageName, need),
                color = colors.text
            )
        } else {
            HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
            OnboardingModelRow(
                model = selectedModel,
                progress = downloadStates[selectedModel.key]
                    ?: ModelDownloadProgress(selectedModel.key, ModelDownloadStatus.NOT_INSTALLED),
                isSelected = true,
                isRecommended = selectedModel.key == recommendedForLang,
                suitabilityNote = onboardingSuitabilityNote(selectedLanguage, selectedModel, availableKeys),
                onSelect = { onSelectModel(selectedModel.key) },
                onDownload = { onDownloadModel(selectedModel) },
                onCancel = { onCancelDownload(selectedModel) },
                onShowLanguages = { languagesPreviewModel = selectedModel }
            )
        }

        // An older build may already have queued a now-ineligible download.
        models.filter { model ->
            !canEnqueueDownload(model, models, deviceRamMb) &&
                downloadStates[model.key]?.status in listOf(ModelDownloadStatus.QUEUED, ModelDownloadStatus.DOWNLOADING)
        }.forEach { model ->
            TextButton(onClick = { onCancelDownload(model) }) {
                Text(tr("Cancel download of {0}", installedModelLabel(model.key)))
            }
        }

        if (showOtherModels) {
            otherModels.forEach { model ->
                HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
                OnboardingModelRow(
                    model = model,
                    progress = downloadStates[model.key]
                        ?: ModelDownloadProgress(model.key, ModelDownloadStatus.NOT_INSTALLED),
                    isSelected = false,
                    isRecommended = model.key == recommendedForLang,
                    suitabilityNote = null,
                    onSelect = {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        onSelectModel(model.key)
                    },
                    onDownload = { onDownloadModel(model) },
                    onCancel = { onCancelDownload(model) },
                    onShowLanguages = { languagesPreviewModel = model }
                )
            }
        }
    }

    if (otherModels.isNotEmpty()) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (showOtherModels) tr("Hide other qualities") else tr("Choose another quality"),
                color = colors.accentLine,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        showOtherModels = !showOtherModels
                    }
                    .padding(horizontal = 12.dp, vertical = 14.dp)
            )
        }
    }

    if (showLanguageDialog) {
        OnboardingLanguagePickerDialog(
            currentCode = selectedLanguageCode,
            deviceRamMb = deviceRamMb,
            languages = languages,
            models = models,
            favoriteLanguageCodes = favoriteLanguageCodes,
            onSelectLanguage = { code ->
                onSelectLanguage(code)
                showLanguageDialog = false
            },
            onToggleFavorite = onToggleFavoriteLanguage,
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

/**
 * One model row: name + language tag (+ seal when recommended), short copy and size;
 * trailing Download / progress / Installed. Tapping an unselected row selects it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnboardingModelRow(
    model: MobileModelInfo,
    progress: ModelDownloadProgress,
    isSelected: Boolean,
    isRecommended: Boolean,
    suitabilityNote: String?,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onShowLanguages: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val isInstalled = progress.status == ModelDownloadStatus.INSTALLED
    val isDownloading = progress.status == ModelDownloadStatus.DOWNLOADING ||
        progress.status == ModelDownloadStatus.QUEUED

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !isSelected, onClick = onSelect)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                // The tag spells counts in full ("16 languages"). When name + seal +
                // tag do not fit on one line, the tag flows under the name, so the
                // model name itself is never cut.
                val qualityTitle = qualityForModel(model.key)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier.align(Alignment.CenterVertically),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (qualityTitle == trIn("quality", "High quality")) {
                            EqhoDiamondIcon(tint = colors.text, size = 16.dp)
                        } else {
                            EqhoFeatherIcon(tint = colors.text, size = 16.dp)
                        }
                        Text(
                            text = qualityTitle,
                            color = colors.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (isRecommended) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterVertically)
                                .semantics { contentDescription = tr("Recommended") }
                        ) {
                            EqhoSealCheckIcon(tint = colors.accentLine, size = 14.dp)
                        }
                    }
                    val canExpandLanguages = !model.englishOnly
                    Text(
                        text = modelLanguageTagLabel(model.key),
                        color = colors.textMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surfaceTertiary)
                            .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                            .then(
                                if (canExpandLanguages) {
                                    Modifier.clickable {
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                        onShowLanguages()
                                    }
                                } else {
                                    Modifier
                                }
                            )
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
                Text(
                    text = modelShortPerformanceCopy(model.key),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = tr("{0} MB", model.sizeMb),
                    color = colors.textSubtle,
                    fontSize = 11.sp
                )
            }

            when {
                isInstalled -> if (isSelected) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DoneCheckCircle(size = 18.dp)
                        Text(
                            text = tr("Installed"),
                            color = colors.textMuted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                } else {
                    Text(
                        text = tr("Use"),
                        color = colors.accentLine,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                isDownloading -> EqhoSecondaryButton(
                    text = tr("Cancel"),
                    compact = true,
                    onClick = onCancel
                )

                isSelected -> EqhoPrimaryButton(
                    text = if (progress.status == ModelDownloadStatus.FAILED) tr("Retry") else tr("Download"),
                    compact = true,
                    leadingIcon = if (progress.status == ModelDownloadStatus.FAILED) null else {
                        { EqhoDownloadIcon(tint = Color.White, size = 14.dp) }
                    },
                    onClick = onDownload
                )

                else -> Text(
                    text = tr("Select"),
                    color = colors.accentLine,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        if (suitabilityNote != null) {
            Text(
                text = suitabilityNote,
                color = colors.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                style = EqhoTextStyles.Paragraph
            )
        }

        if (isDownloading) {
            val nominalBytes = model.sizeMb * 1024L * 1024L
            val totalBytes = if (progress.totalBytes > 0L) progress.totalBytes else nominalBytes
            val totalMb = ((totalBytes + 524_288L) / 1_048_576L).coerceAtLeast(1L)
            val downloadedMb = (progress.downloadedBytes / 1_048_576L).coerceIn(0L, totalMb)
            val tabularStyle = EqhoTextStyles.Tabular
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
                        tr("Starting download…")
                    } else {
                        "${progress.progressPercent}%"
                    },
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    style = tabularStyle
                )
                if (progress.status != ModelDownloadStatus.QUEUED) {
                    Text(
                        text = tr("{0} / {1} MB", downloadedMb, totalMb),
                        color = colors.textMuted,
                        fontSize = 12.sp,
                        style = tabularStyle
                    )
                }
            }
        }
    }
}

/**
 * Language tag for onboarding model rows with the count spelled in full
 * ("16 languages"), derived from the compact catalog label ("16 lang").
 */
private fun modelLanguageTagLabel(modelKey: String): String {
    val compact = modelCompactLanguageLabel(modelKey)
    return if (compact.endsWith(" lang")) {
        trCount(compact.removeSuffix(" lang").toInt(), "{0} language", "{0} languages")
    } else {
        compact
    }
}

/** Page 5: "Try it" with three quick steps and the live scratchpad. */
@Composable
private fun PageTryLiveSandbox(
    isPageActive: Boolean,
    readiness: SystemReadiness,
    isOverlayRunning: Boolean,
    effectiveModelKey: String,
    downloadStates: Map<String, ModelDownloadProgress>,
    onJumpToPermissions: () -> Unit,
    onJumpToModel: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val testTextState = rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(""))
    }
    val bridgeToken = remember { Any() }
    var isFocused by remember { mutableStateOf(false) }

    BindInAppScratchpad(
        token = bridgeToken,
        valueState = testTextState,
        isFocused = isFocused,
        enabled = isPageActive
    )

    val selectedStatus = downloadStates[effectiveModelKey]?.status
    val selectedInstalled = effectiveModelKey.isNotEmpty() &&
        selectedStatus == ModelDownloadStatus.INSTALLED
    val selectedDownloading = effectiveModelKey.isNotEmpty() &&
        (selectedStatus == ModelDownloadStatus.QUEUED || selectedStatus == ModelDownloadStatus.DOWNLOADING)

    OnboardingPageHeader(
        title = listOf(
            tr("Try\u00A0it")
        ),
        subtitle = listOf(
            tr("Three quick\u00A0steps.")
        )
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SandboxStepRow(
            number = "1",
            text = tr("Tap the box below"),
            icon = { EqhoTextboxIcon(tint = colors.accentLine, size = 20.dp) }
        )
        SandboxStepRow(
            number = "2",
            text = tr("Tap the floating Eqho button"),
            icon = { EqhoBrandMark(modifier = Modifier.size(20.dp), contentDescription = null) }
        )
        SandboxStepRow(
            number = "3",
            text = tr("Say a sentence, then tap the check"),
            icon = { EqhoMicIcon(tint = colors.accentLine, size = 20.dp) }
        )
    }

    // Quiet pointer back to setup when the floating button cannot work yet (no warning colors).
    val setupHint: Pair<String, (() -> Unit)?>? = when {
        !readiness.hasMicPermission || !readiness.canDrawOverlays || !isOverlayRunning ->
            tr("The floating button needs the permissions first.") to onJumpToPermissions
        selectedDownloading ->
            tr("Voice model is downloading. Try it once it finishes.") to null
        !selectedInstalled ->
            tr("Download your chosen quality first.") to onJumpToModel
        else -> null
    }

    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, shape),
        shape = shape,
        color = colors.surface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EqhoNotePencilIcon(tint = colors.accentLine, size = 15.dp)
                Text(
                    text = tr("Scratchpad").uppercase(AppLanguage.locale),
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.77.sp,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = tr("Clear"),
                    color = colors.accentLine,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                            testTextState.value = TextFieldValue("")
                            InAppScratchpadBridge.unregister(bridgeToken)
                            focusManager.clearFocus()
                        }
                        .padding(horizontal = 8.dp, vertical = 12.dp)
                )
            }
            HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 104.dp)
                    .padding(14.dp)
            ) {
                if (testTextState.value.text.isEmpty()) {
                    Text(
                        text = tr("Tap to test dictation…"),
                        color = colors.textSubtle,
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    )
                }
                BasicTextField(
                    value = testTextState.value,
                    onValueChange = { testTextState.value = it },
                    textStyle = EqhoTextStyles.Spoken.copy(
                        color = colors.text,
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    ),
                    cursorBrush = SolidColor(colors.accentLine),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 76.dp)
                        .onFocusChanged { focusState ->
                            val focused = focusState.isFocused
                            isFocused = focused
                            if (!focused) {
                                InAppScratchpadBridge.unregister(bridgeToken)
                            }
                        }
                )
            }
        }
    }

    if (setupHint != null) {
        val action = setupHint.second
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (action != null) {
                Text(
                    // The link stays in one piece at the end of a line.
                    text = setupHint.first + "  " + tr("Set up").replace(' ', '\u00A0'),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    style = EqhoTextStyles.Paragraph,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { action() }
                        .padding(horizontal = 10.dp, vertical = 15.dp)
                )
            } else {
                Text(
                    text = setupHint.first,
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    style = EqhoTextStyles.Paragraph,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                )
            }
        }
    }
}

@Composable
private fun SandboxStepRow(
    number: String,
    text: String,
    icon: @Composable () -> Unit
) {
    val colors = LocalEqhoColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(colors.surfaceTertiary)
                .border(0.8.dp, colors.border, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = number,
                color = colors.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
        Box(
            modifier = Modifier.size(22.dp),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
        Text(
            text = text,
            color = colors.text,
            fontSize = 14.sp,
            lineHeight = 19.sp
        )
    }
}

/**
 * Page 6 (play only): explicit, optional anonymous-stats opt-in.
 * Zero events are ever sent unless the user explicitly chooses "Share anonymously".
 */
@Composable
private fun PageAnalyticsOptIn() {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current

    OnboardingPageHeader(
        title = listOf(
            tr("Help make Eqho\u00A0better")
        ),
        subtitle = listOf(
            tr("Optional, anonymous,\u00A0and"),
            tr("off until you say\u00A0yes.")
        ),
        modifier = Modifier.padding(bottom = 6.dp)
    )

    OnboardingCard {
        StatsRow(
            glyph = PhosphorGlyph.LIST_CHECKS,
            title = tr("Shared"),
            body = tr("App version, phone tier, models and languages used, lengths, and unlock events.")
        )
        HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
        StatsRow(
            glyph = PhosphorGlyph.SHIELD_CHECK,
            title = tr("Never collected"),
            body = tr("Audio, text, passwords, or apps.")
        )
    }

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable {
                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, BuildConfig.PRIVACY_URL.toUri())
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
                .padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = tr("See exactly what is sent"),
                color = colors.accentLine,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            EqhoArrowUpRightIcon(tint = colors.accentLine, size = 14.dp)
        }
    }
}

@Composable
private fun StatsRow(glyph: String, title: String, body: String) {
    val colors = LocalEqhoColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PhIcon(glyph = glyph, tint = colors.accentLine, size = 28.dp)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = body,
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                style = EqhoTextStyles.Paragraph
            )
        }
    }
}

/**
 * Draws a subtle vertical scrollbar thumb on the far edge of a scrollable [LazyColumn]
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
            topLeft = Offset(if (layoutDirection == LayoutDirection.Rtl) 0f else size.width - thumbWidth, thumbTop),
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
        shape = RoundedCornerShape(16.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = qualityForModel(model.key),
                    color = colors.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = trCount(languages.size, "{0} verified language · {1} MB", "{0} verified languages · {1} MB", model.sizeMb),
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
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(30.dp)
                            )
                            Text(
                                text = languageName(lang.code, lang.name),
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
                Text(tr("Close"), color = colors.accentLine, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    )
}

@Composable
private fun OnboardingLanguagePickerDialog(
    currentCode: String,
    deviceRamMb: Long,
    languages: List<LanguageInfo>,
    models: List<MobileModelInfo>,
    onSelectLanguage: (String) -> Unit,
    onDismiss: () -> Unit,
    favoriteLanguageCodes: Set<String> = emptySet(),
    onToggleFavorite: ((String) -> Unit)? = null
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    var query by remember { mutableStateOf("") }
    val eligibleLanguages = remember(languages, deviceRamMb, models) {
        filterLanguagesForPicker(languages, "", deviceRamMb, models.map { it.key }).filter {
            downloadChoices(it.code, "", deviceRamMb, models).selected != null
        }
    }
    val offeredLanguageCount = eligibleLanguages.size
    val multilingualEligible = offeredLanguageCount > 1
    val normalizedFavorites = remember(favoriteLanguageCodes) {
        favoriteLanguageCodes.mapTo(HashSet()) { it.trim().lowercase(Locale.ROOT) }
    }
    val filtered = remember(eligibleLanguages, query, favoriteLanguageCodes) {
        val matching = eligibleLanguages.filter {
            it.code.contains(query.trim(), true) || it.name.contains(query.trim(), true) ||
                it.tier.contains(query.trim(), true)
        }
        sortWithFavoritesFirst(matching, favoriteLanguageCodes) { it.code }
    }
    val pinnedCount = remember(filtered, normalizedFavorites) {
        filtered.count { it.code.trim().lowercase(Locale.ROOT) in normalizedFavorites }
    }
    val hasDividerAfterPinned = pinnedCount in 1 until filtered.size

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(16.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = tr("Dictation language"),
                    color = colors.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = trCount(offeredLanguageCount, "{0} verified language", "{0} verified languages"),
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
                            .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(8.dp)),
                        color = colors.surfaceTertiary,
                        shape = RoundedCornerShape(8.dp)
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
                                    Text(tr("Search…"), color = colors.textSubtle, fontSize = 14.sp)
                                }
                                BasicTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    singleLine = true,
                                    textStyle = EqhoTextStyles.Spoken.copy(color = colors.text, fontSize = 14.sp),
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
                        itemsIndexed(filtered, key = { _, lang -> lang.code }) { index, lang ->
                            val isSelected = lang.code.equals(currentCode, ignoreCase = true)
                            val isFavorite = lang.code.trim().lowercase(Locale.ROOT) in normalizedFavorites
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
                                    .padding(start = 10.dp, end = if (onToggleFavorite != null) 2.dp else 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = languageCodeTag(lang.code),
                                    color = if (isSelected) colors.accentLine else colors.textSubtle,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.width(30.dp)
                                )
                                Text(
                                    text = languageName(lang.code, lang.name),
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
                                if (onToggleFavorite != null) {
                                    val starCd = if (isFavorite) tr("Unpin {0}", languageName(lang.code, lang.name)) else tr("Pin {0} to top", languageName(lang.code, lang.name))
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .clickable(role = Role.Button) {
                                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                                onToggleFavorite(lang.code)
                                            }
                                            .semantics { contentDescription = starCd },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        EqhoStarIcon(
                                            tint = if (isFavorite) colors.accentLine else colors.textSubtle,
                                            size = 16.dp
                                        )
                                    }
                                }
                            }
                            if (hasDividerAfterPinned && index == pinnedCount - 1) {
                                HorizontalDivider(
                                    thickness = 0.8.dp,
                                    color = colors.borderSubtle,
                                    modifier = Modifier.padding(vertical = 4.dp)
                                )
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
                Text(tr("Close"), color = colors.textMuted, fontSize = 14.sp)
            }
        }
    )
}
