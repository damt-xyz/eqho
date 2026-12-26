package xyz.damt.eqho.ui

import xyz.damt.eqho.i18n.AppLanguage
import xyz.damt.eqho.i18n.trCount
import xyz.damt.eqho.i18n.tr
import xyz.damt.eqho.i18n.trKey
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.analytics.DeletionRequest
import xyz.damt.eqho.data.DictationTriggerMode
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.ThemeMode
import xyz.damt.eqho.entitlement.EntitlementProvider
import xyz.damt.eqho.entitlement.WeeklyQuotaSnapshot
import xyz.damt.eqho.overlay.EqhoOverlayService
import xyz.damt.eqho.theme.EqhoSegmentedControl
import xyz.damt.eqho.theme.EqhoSliderRow
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.theme.formatSliderPercent
import xyz.damt.eqho.theme.formatSliderSeconds
import xyz.damt.eqho.theme.segmentedWidth
import xyz.damt.eqho.theme.micSensitivityPercent
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** The five Settings sections (redesign spec section 7), in list and menu-pill order. */
private enum class SettingsSection(
    private val titleText: String,
    private val pillText: String,
    val glyph: String
) {
    APPEARANCE(trKey("Appearance"), trKey("Appearance"), PhosphorGlyph.PALETTE),
    DICTATION(trKey("Dictation"), trKey("Dictation"), PhosphorGlyph.MICROPHONE),
    KEYBOARD(trKey("Keyboard"), trKey("Keyboard"), PhosphorGlyph.KEYBOARD),
    DATA(trKey("Data and privacy"), trKey("Privacy"), PhosphorGlyph.SHIELD_CHECK),
    HELP(trKey("About"), trKey("About"), PhosphorGlyph.INFO);

    val title: String get() = tr(titleText)
    val pillLabel: String get() = tr(pillText)
}

/**
 * Settings (redesign spec section 7): a list page of five sections; inside a section the top
 * row is a round back button plus a menu pill that switches sections in one tap.
 */
@Composable
fun SettingsTab(
    settings: EqhoSettings,
    weeklyQuota: WeeklyQuotaSnapshot = WeeklyQuotaSnapshot(
        cycleActive = false,
        cycleStartMs = 0L,
        resetsAtMs = 0L,
        usedMs = 0L
    ),
    offlineStorageBytes: Long,
    entitlementProvider: EntitlementProvider,
    onUpdateSettings: ((EqhoSettings) -> EqhoSettings) -> Unit,
    onAnalyticsOptInChanged: (Boolean) -> Unit,
    onRetentionChanged: (Int) -> Unit,
    onOpenModelsTab: () -> Unit,
    onOpenUpgrade: () -> Unit = {},
    onRestorePurchase: () -> Unit = {},
    onRerunOnboarding: () -> Unit,
    onOpenDiagnostics: () -> Unit = {},
    onClose: () -> Unit = {}
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current

    var openSectionName by rememberSaveable { mutableStateOf<String?>(null) }
    val openSection = openSectionName?.let { name ->
        SettingsSection.entries.firstOrNull { it.name == name }
    }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }
    var systemHapticsEnabled by remember { mutableStateOf(EqhoHaptics.isSystemHapticsEnabled(context)) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                systemHapticsEnabled = EqhoHaptics.isSystemHapticsEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // System back inside a section returns to the list; on the list it returns to the
    // last main tab instead of closing the app.
    BackHandler {
        if (openSection != null) openSectionName = null else onClose()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // EQ-G2 pinned header: a fixed area OUTSIDE the scroll with its own opaque
        // canvas background and status-bar clearance, so nothing is ever drawn under
        // the status bar; only the content below scrolls, clipped under the header.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.canvas)
                .statusBarsPadding()
                .padding(top = 6.dp, bottom = 10.dp)
        ) {
            if (openSection == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RoundBackButton(onClick = onClose)
                    Text(
                        text = tr("Settings"),
                        color = colors.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            } else {
                SettingsSectionHeader(
                    selected = openSection,
                    onSelect = { section -> openSectionName = section.name },
                    onBack = { openSectionName = null }
                )
            }
        }

        // Only the content below the pinned header scrolls. key(openSection) recreates
        // the scroll state, so switching sections always returns to the top.
        key(openSection) {
            val scrollState = rememberScrollState()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(start = 16.dp, end = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (openSection == null) {
                        SettingsListCard(
                            onOpen = { section ->
                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                openSectionName = section.name
                            }
                        )
                    } else {
                        when (openSection) {
                            SettingsSection.APPEARANCE -> AppearanceSection(
                                settings = settings,
                                systemHapticsEnabled = systemHapticsEnabled,
                                onSystemHapticsRefresh = {
                                    systemHapticsEnabled = EqhoHaptics.isSystemHapticsEnabled(context)
                                },
                                onUpdateSettings = onUpdateSettings,
                                onShowAccessibilityDisclosure = { showAccessibilityDisclosure = true }
                            )

                            SettingsSection.DICTATION -> DictationSection(
                                settings = settings,
                                onUpdateSettings = onUpdateSettings
                            )

                            SettingsSection.KEYBOARD -> KeyboardSection(
                                settings = settings,
                                onUpdateSettings = onUpdateSettings,
                                onShowAccessibilityDisclosure = { showAccessibilityDisclosure = true }
                            )

                            SettingsSection.DATA -> DataSection(
                                settings = settings,
                                onUpdateSettings = onUpdateSettings,
                                offlineStorageBytes = offlineStorageBytes,
                                onAnalyticsOptInChanged = onAnalyticsOptInChanged,
                                onRetentionChanged = onRetentionChanged,
                                onOpenModelsTab = onOpenModelsTab
                            )

                            SettingsSection.HELP -> HelpSection(
                                weeklyQuota = weeklyQuota,
                                entitlementProvider = entitlementProvider,
                                onOpenUpgrade = onOpenUpgrade,
                                onRestorePurchase = onRestorePurchase,
                                onRerunOnboarding = onRerunOnboarding,
                                onOpenDiagnostics = onOpenDiagnostics
                            )
                        }
                    }

                    // Bottom clearance for the system gesture bar (Settings is its own full
                    // screen with no floating nav pill above it).
                    Spacer(modifier = Modifier.navigationBarsPadding())
                }

                // Soft 12 dp fade from the canvas below the pinned header: scrolling
                // content disappears gently instead of being cut by the header edge. It
                // appears with the scroll, so at rest the first card keeps its top edge.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                        .graphicsLayer {
                            alpha = (scrollState.value / 12.dp.toPx()).coerceIn(0f, 1f)
                        }
                        .background(Brush.verticalGradient(listOf(colors.canvas, Color.Transparent)))
                )
            }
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

// ---------------------------------------------------------------------------------------------
// List page and menu pill
// ---------------------------------------------------------------------------------------------

@Composable
private fun SettingsListCard(onOpen: (SettingsSection) -> Unit) {
    val colors = LocalEqhoColors.current
    SettingsCard {
        SettingsSection.entries.forEachIndexed { index, section ->
            if (index > 0) SettingsRowDivider()
            val summary = when (section) {
                SettingsSection.APPEARANCE -> tr("Language, theme, floating button")
                SettingsSection.DICTATION -> tr("Mic button, pauses, filler words, speed")
                SettingsSection.KEYBOARD -> tr("Auto-Insert, Eqho keyboard")
                SettingsSection.DATA -> if (BuildConfig.IS_FOSS) {
                    tr("Deleted items, models")
                } else {
                    tr("Deleted items, models, anonymous stats")
                }
                SettingsSection.HELP -> if (BuildConfig.IS_FOSS) {
                    tr("Setup guide, version")
                } else {
                    tr("Setup guide, license, version")
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable(role = Role.Button) { onOpen(section) }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Bare icon: no tile or box behind it (owner rule).
                PhIcon(
                    glyph = section.glyph,
                    tint = colors.textMuted,
                    size = 22.dp,
                    modifier = Modifier.clearAndSetSemantics {}
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = section.title,
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = summary,
                        color = colors.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        style = EqhoTextStyles.Paragraph
                    )
                }
                PhIcon(
                    glyph = PhosphorGlyph.CARET_RIGHT,
                    tint = colors.textSubtle,
                    size = 15.dp,
                    modifier = Modifier.clearAndSetSemantics {}
                )
            }
        }
    }
}

/** Round 38 dp back button (approved settings header `.bk`, 1 dp border) in a 48 dp touch target. */
@Composable
internal fun RoundBackButton(onClick: () -> Unit) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button) {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onClick()
            }
            .semantics { contentDescription = tr("Back") },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .border(0.8.dp, colors.border, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            PhIcon(
                glyph = PhosphorGlyph.CARET_LEFT,
                tint = colors.text,
                size = 19.dp,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
    }
}

/**
 * The pinned one-row section header: only the round back button and the
 * section pill, drawn plainly on the canvas — no bordered container.
 */
@Composable
private fun SettingsSectionHeader(
    selected: SettingsSection,
    onSelect: (SettingsSection) -> Unit,
    onBack: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        RoundBackButton(onClick = onBack)
        SettingsMenuPill(
            selected = selected,
            onSelect = onSelect,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * The open-section label grows at most 1.1x with the system font scale (EQ-G2
 * never-cut rule): the sp value is pre-divided so the rendered size equals
 * 13 dp x min(fontScale, 1.1).
 */
internal fun cappedSettingsPillLabelSp(fontScale: Float): TextUnit {
    if (fontScale <= 0f) return 13.sp
    val capped = fontScale.coerceAtMost(1.1f)
    return (13f * capped / fontScale).sp
}

/**
 * EQ-G2 never-cut decision, pure so it is unit-testable: the four closed icon-only
 * buttons share the pill width left after the open section. When they would each get
 * under [minClosedButtonWidthDp], the open section drops its icon — never its name.
 */
internal fun settingsPillDropsOpenIcon(
    pillInnerWidthDp: Float,
    openSectionWidthDp: Float,
    closedButtonCount: Int = 4,
    minClosedButtonWidthDp: Float = 36f
): Boolean {
    if (closedButtonCount <= 0) return false
    val closedButtonWidthDp = (pillInnerWidthDp - openSectionWidthDp) / closedButtonCount
    return closedButtonWidthDp < minClosedButtonWidthDp
}

/**
 * Section switcher pill (approved settings header, CSS `.pill` + `head1`): the open
 * section is a navSelected capsule (16 dp icon + 13 sp semibold name, sized to its
 * content, never truncated); the four closed sections share the remaining width as
 * icon-only buttons in the 48 dp tall pill.
 */
@Composable
private fun SettingsMenuPill(
    selected: SettingsSection,
    onSelect: (SettingsSection) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val capsule = RoundedCornerShape(999.dp)

    Surface(
        modifier = modifier.height(48.dp),
        shape = capsule,
        color = colors.navBar,
        border = BorderStroke(1.dp, colors.navBorder)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                // Horizontal only: the closed buttons then fill the pill's full
                // 48 dp height (EQ-G3); the open capsule keeps its 36 dp.
                .padding(horizontal = 4.dp)
        ) {
            // Keyboard's glyph is wider, so its icon-to-name gap is slightly larger.
            val iconGap = if (selected == SettingsSection.KEYBOARD) 4.5.dp else 3.dp
            val labelSp = cappedSettingsPillLabelSp(density.fontScale)
            val labelStyle = LocalTextStyle.current.copy(
                fontSize = labelSp,
                fontWeight = FontWeight.SemiBold
            )
            val labelWidth = with(density) {
                remember(selected, labelStyle) {
                    textMeasurer.measure(selected.pillLabel, labelStyle).size.width.toDp()
                }
            }
            // Full open capsule: 12 dp side padding + 16 dp icon + icon-name gap + label.
            val openSectionWidth = 12.dp * 2 + 16.dp + iconGap + labelWidth
            val dropOpenIcon = settingsPillDropsOpenIcon(
                pillInnerWidthDp = maxWidth.value,
                openSectionWidthDp = openSectionWidth.value
            )

            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsSection.entries.forEach { section ->
                    val isSelected = section == selected
                    Row(
                        modifier = Modifier
                            .then(
                                if (isSelected) {
                                    Modifier.height(36.dp)
                                } else {
                                    Modifier.weight(1f).fillMaxHeight()
                                }
                            )
                            .clip(if (isSelected) RoundedCornerShape(20.dp) else capsule)
                            .background(if (isSelected) colors.navSelected else Color.Transparent)
                            .selectable(
                                selected = isSelected,
                                role = Role.Tab,
                                onClick = {
                                    if (!isSelected) {
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                        onSelect(section)
                                    }
                                }
                            )
                            .then(
                                if (isSelected) {
                                    Modifier
                                } else {
                                    Modifier.semantics { contentDescription = section.title }
                                }
                            )
                            .padding(horizontal = if (isSelected) 12.dp else 0.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(iconGap, Alignment.CenterHorizontally)
                    ) {
                        if (isSelected) {
                            // Too-narrow rows drop the open section's icon, never the name.
                            if (!dropOpenIcon) {
                                PhIcon(
                                    glyph = section.glyph,
                                    tint = colors.text,
                                    size = 16.dp,
                                    modifier = Modifier.clearAndSetSemantics {}
                                )
                            }
                            Text(
                                text = section.pillLabel,
                                color = colors.text,
                                fontSize = labelSp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        } else {
                            PhIcon(
                                glyph = section.glyph,
                                tint = colors.textMuted,
                                size = 18.dp,
                                modifier = Modifier.clearAndSetSemantics {}
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Sections
// ---------------------------------------------------------------------------------------------

@Composable
private fun AppearanceSection(
    settings: EqhoSettings,
    systemHapticsEnabled: Boolean,
    onSystemHapticsRefresh: () -> Unit,
    onUpdateSettings: ((EqhoSettings) -> EqhoSettings) -> Unit,
    onShowAccessibilityDisclosure: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val (readiness, refreshReadiness) = rememberSystemReadiness()
    val isOverlayRunning by EqhoOverlayService.isRunning.collectAsState()
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshReadiness()
        if (granted && settings.floatingPillEnabled && canDrawOverlays(context)) {
            EqhoOverlayService.startBubble(context)
        }
    }

    var showLanguageSelect by remember { mutableStateOf(false) }
    val languageCodes = listOf("") + AppLanguage.NAMES.keys
    fun languageLabel(code: String) = AppLanguage.NAMES[code] ?: tr("Same as phone")

    SettingsSectionLabel(tr("Look"))
    SettingsCard {
        SettingsRow(
            title = tr("App language"),
            helper = tr("For menus and buttons"),
            onClick = {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                showLanguageSelect = true
            },
            trailing = { SettingsSelectChip(languageLabel(settings.appLanguage)) }
        )
        SettingsRowDivider()
        SettingsRow(
            title = tr("Theme"),
            trailing = {
                EqhoSegmentedControl(
                    options = listOf(tr("System"), tr("Light"), tr("Dark")),
                    selectedIndex = when (settings.themeMode) {
                        ThemeMode.SYSTEM -> 0
                        ThemeMode.LIGHT -> 1
                        ThemeMode.DARK -> 2
                    },
                    onSelect = { idx ->
                        val mode = when (idx) {
                            0 -> ThemeMode.SYSTEM
                            1 -> ThemeMode.LIGHT
                            else -> ThemeMode.DARK
                        }
                        onUpdateSettings { it.copy(themeMode = mode) }
                    },
                    modifier = Modifier.segmentedWidth(196.dp)
                )
            }
        )
        SettingsRowDivider()
        SettingsRow(
            title = tr("Touch feedback"),
            helper = tr("Vibrate lightly when you tap"),
            trailing = {
                EqhoSwitchControl(
                    checked = settings.hapticsEnabled,
                    onCheckedChange = { enabled ->
                        onSystemHapticsRefresh()
                        onUpdateSettings { it.copy(hapticsEnabled = enabled) }
                    }
                )
            },
            below = if (settings.hapticsEnabled && !systemHapticsEnabled) {
                {
                    // Neutral inline note + link (never a yellow box). The link sits on
                    // its own line below the sentence so neither wraps raggedly.
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = tr("Vibration is off in Android."),
                            color = colors.textMuted,
                            fontSize = 12.sp
                        )
                        SettingsLink(
                            text = tr("Open Android settings"),
                            onClick = { EqhoHaptics.openSoundAndVibrationSettings(context) }
                        )
                    }
                }
            } else {
                null
            }
        )
    }

    val floatingChecked = isOverlayRunning ||
        (settings.floatingPillEnabled && readiness.canDrawOverlays && readiness.isAccessibilityEnabled)

    SettingsSectionLabel(tr("Floating button"))
    SettingsCard {
        SettingsRow(
            title = tr("Show floating button"),
            helper = tr("Appears over other apps"),
            trailing = {
                EqhoSwitchControl(
                    checked = floatingChecked,
                    onCheckedChange = { enabled ->
                        // Same permission chain as the Dictate tab's floating button switch.
                        if (enabled) {
                            when {
                                !readiness.canDrawOverlays -> openOverlayPermissionSettings(context)
                                !readiness.hasMicPermission ->
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                !readiness.isAccessibilityEnabled -> {
                                    onUpdateSettings { it.copy(floatingPillEnabled = true) }
                                    onShowAccessibilityDisclosure()
                                }
                                else -> {
                                    onUpdateSettings { it.copy(floatingPillEnabled = true) }
                                    EqhoOverlayService.startBubble(context)
                                }
                            }
                        } else {
                            onUpdateSettings { it.copy(floatingPillEnabled = false) }
                            EqhoOverlayService.stop(context)
                        }
                    }
                )
            }
        )
        SettingsRowDivider()
        SettingsRow(
            title = tr("Only while I am typing"),
            helper = tr("Hides when the keyboard is closed"),
            trailing = {
                EqhoSwitchControl(
                    checked = settings.floatingBubbleOnlyWhenTyping,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(floatingBubbleOnlyWhenTyping = enabled) }
                    }
                )
            }
        )
    }

    if (showLanguageSelect) {
        SettingsOptionDialog(
            title = tr("App language"),
            options = languageCodes.map(::languageLabel),
            selectedIndex = languageCodes.indexOf(settings.appLanguage).coerceAtLeast(0),
            onSelect = { index -> onUpdateSettings { it.copy(appLanguage = languageCodes[index]) } },
            onDismiss = { showLanguageSelect = false }
        )
    }
}

@Composable
private fun KeyboardSection(
    settings: EqhoSettings,
    onUpdateSettings: ((EqhoSettings) -> EqhoSettings) -> Unit,
    onShowAccessibilityDisclosure: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val (readiness, _) = rememberSystemReadiness()

    SettingsCard {
        SettingsRow(
            title = tr("Auto-Insert"),
            helper = tr("Types straight into the text box"),
            trailing = {
                if (readiness.isAccessibilityEnabled) {
                    // Plain bold "On"; still opens the Android page so it can be turned off.
                    Text(
                        text = tr("On"),
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button, onClickLabel = tr("Open Auto-Insert settings")) {
                                openAccessibilitySettings(context)
                            }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 8.dp, vertical = 14.dp)
                    )
                } else {
                    EqhoSecondaryButton(
                        text = tr("Enable"),
                        compact = true,
                        onClick = onShowAccessibilityDisclosure
                    )
                }
            }
        )
        SettingsRowDivider()
        SettingsRow(
            title = tr("Eqho keyboard"),
            helper = if (readiness.isImeEnabled) tr("Enabled in Android") else tr("Not enabled in Android yet"),
            trailing = {
                EqhoSecondaryButton(
                    text = tr("Switch keyboard"),
                    compact = true,
                    // Dead end fix: the picker can only switch between enabled IMEs,
                    // so when Eqho is not enabled yet, send the user to the Android
                    // input-method settings instead of the (empty) picker.
                    onClick = {
                        if (readiness.isImeEnabled) {
                            showInputMethodPicker(context)
                        } else {
                            openInputMethodSettings(context)
                        }
                    }
                )
            }
        )
        SettingsRowDivider()
        SettingsRow(
            title = tr("Switch back after dictating"),
            helper = tr("Return to your usual keyboard"),
            trailing = {
                EqhoSwitchControl(
                    checked = settings.autoSwitchBack,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(autoSwitchBack = enabled) }
                    }
                )
            }
        )
        SettingsRowDivider()
        SettingsRow(
            title = tr("Input settings"),
            helper = tr("Choose and manage your keyboards"),
            onClick = { openInputMethodSettings(context) },
            trailing = { SettingsLeavesEqho(tr("Opens Android settings")) }
        )
    }
}

@Composable
private fun DictationSection(
    settings: EqhoSettings,
    onUpdateSettings: ((EqhoSettings) -> EqhoSettings) -> Unit
) {
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val idleOptions = listOf(1, 3, 5, 15, 30)
    val pauseMs = settings.effectiveVadSilenceTimeoutMs
    val sensitivity = settings.vadSensitivity.coerceIn(0.5f, 2.0f)
    val defaults = remember { EqhoSettings() }
    val resetPause = {
        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
        onUpdateSettings { it.copy(vadSilenceTimeoutMs = defaults.vadSilenceTimeoutMs) }
    }
    val resetSensitivity = {
        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
        onUpdateSettings { it.copy(vadSensitivity = defaults.vadSensitivity) }
    }
    var showIdleSelect by remember { mutableStateOf(false) }

    SettingsSectionLabel(tr("How it listens"))
    SettingsCard {
        SettingsRow(
            title = tr("Mic button"),
            helper = tr("Tap to start and stop, or hold to talk"),
            trailing = {
                EqhoSegmentedControl(
                    options = listOf(tr("Tap"), tr("Hold")),
                    selectedIndex = if (settings.triggerMode == DictationTriggerMode.TAP) 0 else 1,
                    onSelect = { idx ->
                        onUpdateSettings {
                            it.copy(
                                triggerMode = if (idx == 0) DictationTriggerMode.TAP else DictationTriggerMode.HOLD
                            )
                        }
                    },
                    modifier = Modifier.segmentedWidth(128.dp)
                )
            }
        )
        SettingsRowDivider()
        SettingsRow(
            title = tr("Live streaming"),
            helper = tr("Words appear as you speak"),
            trailing = {
                EqhoSwitchControl(
                    checked = settings.streamingClausesEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(streamingClausesEnabled = enabled) }
                    }
                )
            }
        )
        SettingsRowDivider()
        SettingsRow(
            title = tr("Stop when I pause"),
            helper = tr("Ends dictation after a short silence"),
            trailing = {
                EqhoSwitchControl(
                    checked = settings.vadAutoStopEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(vadAutoStopEnabled = enabled) }
                    }
                )
            }
        )
        SettingsRowDivider()
        EqhoSliderRow(
            title = tr("Pause length"),
            helper = tr("How long a pause counts"),
            value = pauseMs.toFloat(),
            onValueChange = { ms ->
                onUpdateSettings { it.copy(vadSilenceTimeoutMs = ms.roundToInt()) }
            },
            valueRange = 500f..2500f,
            valueText = formatSliderSeconds(pauseMs / 1000f),
            endStart = tr("Quick"),
            endEnd = tr("Patient"),
            steps = 19,
            onReset = resetPause.takeIf { formatSliderSeconds(pauseMs / 1000f) != formatSliderSeconds(defaults.vadSilenceTimeoutMs / 1000f) }
        )
        SettingsRowDivider()
        EqhoSliderRow(
            title = tr("Mic sensitivity"),
            value = sensitivity,
            onValueChange = { raw ->
                val stepped = ((raw * 10f).roundToInt() / 10f).coerceIn(0.5f, 2.0f)
                onUpdateSettings { it.copy(vadSensitivity = stepped) }
            },
            valueRange = 0.5f..2.0f,
            valueText = formatSliderPercent(micSensitivityPercent(sensitivity)),
            endStart = tr("Low"),
            endEnd = tr("High"),
            steps = 14,
            onReset = resetSensitivity.takeIf { micSensitivityPercent(sensitivity) != micSensitivityPercent(defaults.vadSensitivity) }
        )
    }

    SettingsSectionLabel(tr("Clean-up"))
    SettingsCard {
        SettingsRow(
            title = tr("Remove filler words"),
            helper = tr("Drops \"um\", \"uh\" and doubled words"),
            trailing = {
                EqhoSwitchControl(
                    checked = settings.removeFillers,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(removeFillers = enabled) }
                    }
                )
            }
        )
        SettingsRowDivider()
        SettingsRow(
            title = tr("Voice commands"),
            helper = tr("Say \"new paragraph\" or \"period\""),
            trailing = {
                EqhoSwitchControl(
                    checked = settings.voiceCommands,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(voiceCommands = enabled) }
                    }
                )
            }
        )
    }

    SettingsSectionLabel(tr("Advanced"))
    SettingsCard {
        SettingsRow(
            title = tr("Free memory when idle"),
            helper = idleHelper(settings.effectiveIdleUnloadMinutes),
            onClick = {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                showIdleSelect = true
            },
            trailing = { SettingsSelectChip(text = idleLabel(settings.effectiveIdleUnloadMinutes)) }
        )
        if (BuildConfig.HAS_GPU) {
            SettingsRowDivider()
            SettingsRow(
                title = tr("GPU acceleration"),
                helper = tr("Vulkan, experimental"),
                trailing = {
                    EqhoSwitchControl(
                        checked = settings.useGpuAcceleration,
                        onCheckedChange = { enabled ->
                            onUpdateSettings { it.copy(useGpuAcceleration = enabled) }
                        }
                    )
                }
            )
        }
    }

    if (showIdleSelect) {
        SettingsOptionDialog(
            title = tr("Free memory when idle"),
            options = idleOptions.map { idleLabel(it) },
            selectedIndex = idleOptions.indexOf(settings.effectiveIdleUnloadMinutes).coerceAtLeast(0),
            onSelect = { idx ->
                onUpdateSettings { it.copy(idleUnloadMinutes = idleOptions[idx]) }
            },
            onDismiss = { showIdleSelect = false }
        )
    }
}

private fun idleLabel(minutes: Int): String =
    tr("{0} min", minutes)

private fun idleHelper(minutes: Int): String =
    trCount(minutes, "After {0} minute of no use", "After {0} minutes of no use")

@Composable
private fun DataSection(
    settings: EqhoSettings,
    onUpdateSettings: ((EqhoSettings) -> EqhoSettings) -> Unit,
    offlineStorageBytes: Long,
    onAnalyticsOptInChanged: (Boolean) -> Unit,
    onRetentionChanged: (Int) -> Unit,
    onOpenModelsTab: () -> Unit
) {
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val trashOptions = listOf(7, 14, 30, 90, 0)
    var showTrashSelect by remember { mutableStateOf(false) }

    SettingsSectionLabel(tr("History"))
    SettingsCard {
        SettingsRow(
            title = tr("Show last dictation"),
            helper = tr("On the Dictate screen, with a Copy button"),
            trailing = {
                EqhoSwitchControl(
                    checked = settings.showLastDictation,
                    onCheckedChange = { show -> onUpdateSettings { it.copy(showLastDictation = show) } }
                )
            }
        )
        SettingsRowDivider()
        SettingsRow(
            title = tr("Deleted dictations"),
            helper = trashHelper(settings.historyTrashDays),
            onClick = {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                showTrashSelect = true
            },
            trailing = { SettingsSelectChip(text = trashLabel(settings.historyTrashDays)) }
        )
    }

    SettingsSectionLabel(tr("Models"))
    SettingsCard {
        SettingsRow(
            title = tr("Offline models"),
            helper = tr("{0} used", formatBytesMb(offlineStorageBytes)),
            trailing = {
                EqhoSecondaryButton(text = tr("Manage"), compact = true, onClick = onOpenModelsTab)
            }
        )
    }

    if (!BuildConfig.IS_FOSS) {
        SettingsSectionLabel(tr("Anonymous stats"))
        SettingsCard {
            SettingsRow(
                title = tr("Share anonymous stats"),
                helper = tr("Never audio or text. See what is sent in the privacy policy."),
                trailing = {
                    EqhoSwitchControl(
                        checked = settings.analyticsEnabled,
                        onCheckedChange = onAnalyticsOptInChanged
                    )
                }
            )
            if (settings.analyticsEnabled && settings.analyticsDistinctId.isNotBlank()) {
                SettingsRowDivider()
                AnonymousIdBlock(anonymousId = settings.analyticsDistinctId)
            }
        }
    }

    if (showTrashSelect) {
        SettingsOptionDialog(
            title = tr("Deleted dictations"),
            options = trashOptions.map { trashLabel(it) },
            // Unknown stored values fall back to Never (0).
            selectedIndex = trashOptions.indexOfFirst { it == settings.historyTrashDays }
                .let { if (it >= 0) it else trashOptions.indexOf(0) },
            onSelect = { idx -> onRetentionChanged(trashOptions[idx]) },
            onDismiss = { showTrashSelect = false }
        )
    }
}

private fun trashLabel(days: Int): String =
    if (days == 0) tr("Never") else trCount(days, "{0} day", "{0} days")

private fun trashHelper(days: Int): String =
    if (days == 0) {
        tr("Kept until you erase them")
    } else {
        trCount(days, "Kept for {0} day, then erased", "Kept for {0} days, then erased")
    }

/**
 * "Your anonymous ID" block shown while anonymous stats are ON (redesign spec section 7):
 * monospace ID with one small copy icon at its right, ONE "Request deletion" button and
 * one explanation line. The DeletionRequest flow and the copied feedback are unchanged.
 */
@Composable
private fun AnonymousIdBlock(anonymousId: String) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    var idCopied by remember { mutableStateOf(false) }
    LaunchedEffect(idCopied) {
        if (idCopied) {
            delay(2000)
            idCopied = false
        }
    }
    val copyIdToClipboard = {
        runCatching {
            val clipboard =
                context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText(tr("Eqho anonymous ID"), anonymousId)
            )
        }.isSuccess.also { if (it) idCopied = true }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 11.dp)
    ) {
        Text(
            text = tr("Your anonymous ID"),
            color = colors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(modifier = Modifier.height(7.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = anonymousId,
                color = colors.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClickLabel = tr("Copy anonymous ID")) {
                        copyIdToClipboard()
                    }
                    .semantics {
                        contentDescription =
                            if (idCopied) tr("Copied") else tr("Copy anonymous ID")
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceTertiary)
                        .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (idCopied) {
                        EqhoCheckIcon(
                            tint = colors.accentLine,
                            size = 16.dp,
                            modifier = Modifier.clearAndSetSemantics {}
                        )
                    } else {
                        EqhoCopyIcon(
                            tint = colors.textMuted,
                            size = 16.dp,
                            modifier = Modifier.clearAndSetSemantics {}
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(11.dp))
        EqhoSecondaryButton(
            text = tr("Request deletion"),
            compact = true,
            onClick = {
                val mailto = DeletionRequest.mailtoUri(anonymousId)
                val launched = mailto != null && runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_SENDTO, mailto.toUri()).apply {
                            putExtra(Intent.EXTRA_EMAIL, arrayOf(DeletionRequest.SUPPORT_EMAIL))
                            putExtra(Intent.EXTRA_SUBJECT, DeletionRequest.subject())
                            putExtra(Intent.EXTRA_TEXT, DeletionRequest.body(anonymousId))
                        }
                    )
                }.isSuccess
                if (!launched) {
                    val copied = copyIdToClipboard()
                    Toast.makeText(
                        context,
                        if (copied) tr("No email app found. ID copied.") else tr("No email app found."),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        )
        Spacer(modifier = Modifier.height(9.dp))
        Text(
            text = tr("A random number, not linked to you. It lets us delete your data if you ask. Turning sharing off clears it."),
            color = colors.textMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            style = EqhoTextStyles.Paragraph
        )
    }
}

/** Compact select chip (value + down chevron) at the right of a tappable row. */
@Composable
private fun SettingsSelectChip(text: String) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .widthIn(max = 180.dp)
            .height(32.dp)
            .clip(shape)
            .background(colors.surfaceTertiary)
            .border(0.8.dp, colors.borderSubtle, shape)
            .padding(start = 10.dp, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            color = colors.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        EqhoChevronIcon(
            tint = colors.textMuted,
            size = 13.dp,
            direction = ChevronDirection.DOWN
        )
    }
}

/** Small neutral single-choice dialog used by the Settings "select" rows. */
@Composable
private fun SettingsOptionDialog(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.text,
        textContentColor = colors.textMuted,
        title = {
            Text(
                text = title,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            val scroll = rememberScrollState()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // The last rows fade out while there is more below, as in the long list of languages.
                    .drawWithContent {
                        drawContent()
                        if (scroll.canScrollForward) {
                            val top = size.height - 56.dp.toPx()
                            drawRect(
                                brush = Brush.verticalGradient(listOf(colors.surface.copy(alpha = 0f), colors.surface), startY = top),
                                topLeft = Offset(0f, top)
                            )
                        }
                    }
                    .verticalScroll(scroll)
            ) {
                options.forEachIndexed { index, option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button) {
                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                onSelect(index)
                                onDismiss()
                            }
                            .padding(horizontal = 10.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = option,
                            color = colors.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        if (index == selectedIndex) {
                            EqhoCheckIcon(
                                tint = colors.accentLine,
                                size = 16.dp,
                                modifier = Modifier.clearAndSetSemantics {}
                            )
                        }
                    }
                    if (index < options.lastIndex) {
                        HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
                    }
                }
            }
        },
        confirmButton = {}
    )
}

@Composable
private fun HelpSection(
    weeklyQuota: WeeklyQuotaSnapshot,
    entitlementProvider: EntitlementProvider,
    onOpenUpgrade: () -> Unit,
    onRestorePurchase: () -> Unit,
    onRerunOnboarding: () -> Unit,
    onOpenDiagnostics: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val isPro by entitlementProvider.isPro.collectAsState()
    val offerState by entitlementProvider.offerState.collectAsState()
    var aboutVersionTapCount by rememberSaveable { mutableIntStateOf(0) }
    var diagnosticsUnlocked by rememberSaveable { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }

    SettingsSectionLabel(tr("Help"))
    SettingsCard {
        SettingsRow(
            title = tr("Setup guide"),
            helper = tr("Run the first-time setup again"),
            onClick = {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onRerunOnboarding()
            },
            trailing = { SettingsOpensHere() }
        )
        SettingsRowDivider()
        SettingsRow(
            title = tr("Voice test"),
            helper = tr("Check your microphone and model"),
            onClick = {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onOpenDiagnostics()
            },
            trailing = { SettingsOpensHere() }
        )
    }

    if (!BuildConfig.IS_FOSS) {
        SettingsSectionLabel("Eqho Unlimited")
        SettingsCard {
            if (isPro) {
                SettingsRow(
                    title = "Eqho Unlimited",
                    helper = tr("One-time purchase · unlimited dictation"),
                    trailing = { EqhoCheckIcon(tint = colors.accentLine, size = 16.dp) }
                )
            } else {
                FreeVersionAllowance(
                    quota = weeklyQuota,
                    onUnlock = onOpenUpgrade
                )
                SettingsRowDivider()
                SettingsRow(
                    title = tr("Restore purchase"),
                    helper = tr("Already bought it? Get it back here"),
                    trailing = {
                        SettingsLink(
                            text = tr("Restore"),
                            onClick = {
                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                onRestorePurchase()
                                entitlementProvider.refreshPurchases(userInitiated = true)
                            }
                        )
                    },
                    below = offerState.statusMessage?.takeIf { it.isNotBlank() }?.let { message ->
                        {
                            Text(
                                text = tr(message),
                                color = colors.textMuted,
                                fontSize = 12.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                )
            }
        }
    }

    SettingsSectionLabel(tr("About"))
    SettingsCard {
        val remaining = (5 - aboutVersionTapCount).coerceAtLeast(0)
        SettingsRow(
            title = tr("Version"),
            helper = when {
                diagnosticsUnlocked -> tr("Diagnostics unlocked · tap to open")
                aboutVersionTapCount >= 3 ->
                    trCount(remaining, "{0} more tap for Diagnostics", "{0} more taps for Diagnostics")
                else -> BuildConfig.VERSION_NAME.substringBefore("-")
            },
            onClick = {
                if (diagnosticsUnlocked) {
                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                    onOpenDiagnostics()
                } else {
                    aboutVersionTapCount += 1
                    if (aboutVersionTapCount >= 5) {
                        diagnosticsUnlocked = true
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.CONFIRM)
                        onOpenDiagnostics()
                    } else {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                    }
                }
            }
        )
        if (BuildConfig.IS_FOSS) {
            SettingsRowDivider()
            SettingsRow(
                title = tr("Open Source (FOSS)"),
                helper = tr("Free and unlimited · GNU AGPL-3.0"),
                trailing = { EqhoCheckIcon(tint = colors.accentLine, size = 16.dp) }
            )
        }
        SettingsRowDivider()
        // Whole row is the tap target, so these link rows stay the same compact
        // 48 dp height as the other About rows.
        SettingsRow(
            title = tr("Privacy policy"),
            onClick = {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, BuildConfig.PRIVACY_URL.toUri())
                    )
                }
            },
            trailing = { SettingsLeavesEqho(tr("Opens in your browser")) }
        )
        SettingsRowDivider()
        SettingsRow(
            title = tr("Open-source licenses"),
            onClick = {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                showLicenses = true
            },
            trailing = { SettingsOpensHere() }
        )
        SettingsRowDivider()
        SettingsRow(
            title = tr("Made by damt.xyz"),
            onClick = {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, "https://damt.xyz".toUri())
                    )
                }
            },
            trailing = { SettingsLeavesEqho(tr("Opens in your browser")) }
        )
    }

    if (showLicenses) {
        OpenSourceLicensesDialog(onDismiss = { showLicenses = false })
    }
}

/**
 * Offline list of the open-source components shipped inside the app (spec section 7, About).
 * Neutral dialog, no external links, so it is safe in every flavor and Store build.
 */
@Composable
private fun OpenSourceLicensesDialog(onDismiss: () -> Unit) {
    val colors = LocalEqhoColors.current
    val components = listOf(
        "Eqho" to "GNU AGPL-3.0",
        "whisper.cpp" to "MIT",
        "sherpa-onnx" to "Apache-2.0",
        "ONNX Runtime" to "MIT",
        "NVIDIA speech recognition" to "CC-BY-4.0",
        "Inter" to "SIL Open Font License 1.1",
        "Phosphor Icons" to "MIT",
        "AndroidX (Jetpack Compose)" to "Apache-2.0"
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.text,
        textContentColor = colors.textMuted,
        title = {
            Text(
                text = tr("Open-source licenses"),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                components.forEach { (name, license) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = name,
                            color = colors.text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Text(
                            text = license,
                            color = colors.textMuted,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = tr("Close"),
                    color = colors.text,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    )
}

internal fun WeeklyQuotaSnapshot.usedMinutesShown(): Int =
    if (usedMs <= 0L) 0 else usedMinutesRounded.coerceAtLeast(1)

/** What is used of the free minutes, or that they are used up and when they come back. */
internal fun freeAllowanceText(quota: WeeklyQuotaSnapshot, nowMs: Long): String =
    if (quota.isLimitReached) {
        tr("You used your {0} free minutes.\n{1}", quota.limitMinutes, quota.formatResetLabel(nowMs))
    } else {
        tr("{0} of {1} min used this week", quota.usedMinutesShown(), quota.limitMinutes)
    }

/**
 * Title and minutes beside the Unlock button, with the usage bar below. Used on Dictate and in Settings.
 * The button's 48 dp tap area already leaves space around it, so the padding above is smaller than below.
 */
@Composable
internal fun FreeVersionAllowance(
    quota: WeeklyQuotaSnapshot,
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalEqhoColors.current
    Column(modifier = modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = tr("Free version"),
                    color = colors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = freeAllowanceText(quota, System.currentTimeMillis()),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    style = EqhoTextStyles.TabularParagraph
                )
            }
            // Quiet while minutes are left; the one filled button once they are used up.
            if (quota.isLimitReached) {
                EqhoNeutralButton(text = tr("Unlock"), onClick = onUnlock)
            } else {
                EqhoSecondaryButton(text = tr("Unlock"), onClick = onUnlock, compact = true)
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape)
                .background(colors.surfaceTertiary)
        ) {
            val usedFraction = quota.usedFraction
            if (usedFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(usedFraction)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(colors.textMuted)
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Building blocks
// ---------------------------------------------------------------------------------------------

@Composable
private fun SettingsSectionLabel(text: String) {
    EqhoSectionLabel(text = text, modifier = Modifier.padding(top = 6.dp))
}

/** Card with 12 dp radius whose rows carry their own padding (spec: row padding 11 x 14 dp). */
@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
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

@Composable
private fun SettingsRowDivider() {
    val colors = LocalEqhoColors.current
    HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
}

/** One settings row: 14 sp medium title, 12 sp muted helper, trailing control, optional content below. */
@Composable
private fun SettingsRow(
    title: String,
    helper: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    below: (@Composable () -> Unit)? = null
) {
    val colors = LocalEqhoColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 11.dp)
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
                Text(
                    text = title,
                    color = colors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                if (helper != null) {
                    Text(
                        text = helper,
                        color = colors.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        style = EqhoTextStyles.Paragraph
                    )
                }
            }
            trailing?.invoke()
        }
        if (below != null) {
            Spacer(modifier = Modifier.height(6.dp))
            below()
        }
    }
}

/** Inline grey text link with a 48 dp tall touch target. */
@Composable
private fun SettingsLink(text: String, onClick: () -> Unit) {
    val colors = LocalEqhoColors.current
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = colors.textMuted,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/** Row that opens something inside Eqho. The whole row is the tap target. */
@Composable
private fun SettingsOpensHere() {
    EqhoChevronIcon(tint = LocalEqhoColors.current.textMuted, size = 14.dp, direction = ChevronDirection.RIGHT)
}

/** Row that leaves Eqho, for the browser or Android's settings. The whole row is the tap target. */
@Composable
private fun SettingsLeavesEqho(spoken: String) {
    EqhoArrowUpRightIcon(
        tint = LocalEqhoColors.current.textMuted,
        modifier = Modifier.size(16.dp).semantics { contentDescription = spoken },
        size = 16.dp
    )
}
