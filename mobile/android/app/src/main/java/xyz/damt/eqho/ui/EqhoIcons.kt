package xyz.damt.eqho.ui

import xyz.damt.eqho.i18n.AppLanguage
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.R
import xyz.damt.eqho.theme.LocalEqhoColors

/**
 * Official Desktop Eqho Phosphor icon font (MIT, bundled from `assets/fonts/Phosphor.ttf`).
 * Every Unicode PUA codepoint below is verified directly against `Phosphor.ttf`'s GSUB/cmap tables.
 */
val PhosphorFontFamily = FontFamily(
    Font(R.font.phosphor, FontWeight.Normal)
)

object PhosphorGlyph {
    const val FEATHER = "\ue9c0"
    const val DIAMOND = "\ue42c"
    const val SQUARES_FOUR = "\ue464"
    const val MICROPHONE = "\ue326"
    const val CLOCK_COUNTER_CLOCKWISE = "\ue1a0"
    const val GEAR_SIX = "\ue272"
    const val SUN = "\ue472"
    const val MOON = "\ue330"
    const val TRASH = "\ue4a6"
    const val DOWNLOAD_SIMPLE = "\ue20c"
    const val MAGNIFYING_GLASS = "\ue30c"
    const val COPY = "\ue1ca"
    const val SHARE_NETWORK = "\ue408"
    const val CHECK = "\ue182"
    const val GLOBE = "\ue288"
    const val CARET_DOWN = "\ue136"
    const val CARET_LEFT = "\ue138"
    const val CARET_RIGHT = "\ue13a"
    const val CARET_UP = "\ue13c"
    const val ARROW_U_UP_LEFT = "\ue08a"
    const val ARROW_CLOCKWISE = "\ue036"
    const val KEYBOARD = "\ue2d8"
    const val INFO = "\ue2ce"
    const val WAVEFORM = "\ue802"
    const val SLIDERS_HORIZONTAL = "\ue434"
    const val WARNING = "\ue4e0"
    const val WARNING_CIRCLE = "\ue4e2"
    const val SEAL_CHECK = "\ue606"
    const val SHIELD_CHECK = "\ue40c"
    const val CHART_BAR = "\ue150"
    const val TAG = "\ue478"
    const val SPARKLE = "\ue6a2"
    const val LOCK_SIMPLE = "\ue308"
    const val FUNNEL = "\ue266"
    const val INFINITY = "\ue634"
    const val DEVICES = "\ueba4"
    const val X = "\ue4f6"
    const val UPLOAD_SIMPLE = "\ue4c0"
    const val FILE_AUDIO = "\uea20"
    const val EXPORT = "\ueaf0"
    const val ARROWS_DOWN_UP = "\ue098"
    const val ARROW_FAT_UP = "\ue52e"
    const val BACKSPACE = "\ue0ae"
    const val ARROW_RIGHT = "\ue06c"
    const val ARROW_LEFT = "\ue058"
    const val PAPER_PLANE_RIGHT = "\ue396"
    const val SMILEY = "\ue436"
    const val KEY_RETURN = "\ue782"
    const val ARROWS_IN_LINE_HORIZONTAL = "\ue530"

    // EQ-R3A (Settings list and menu pill); codepoint verified against res/font/phosphor.ttf
    const val PALETTE = "\ue6c8"

    // EQ-G1 (Models screen); codepoints verified against res/font/phosphor.ttf
    const val CHECK_CIRCLE = "\ue184"
    const val ARROW_UP_RIGHT = "\ue092"
    const val ARROW_UP_LEFT = "\ue090"

    // EQ-H2B (Language tab); codepoints read from res/font/phosphor.ttf (ligature name -> glyph -> cmap)
    const val TRANSLATE = "\ue4a2"
    const val CLOUD_ARROW_DOWN = "\ue1ac"
    const val HARD_DRIVES = "\ue2a0"
    const val MEMORY = "\ue9c4"
    const val GAUGE = "\ue628"
    const val WIFI_SLASH = "\ue4f2"
    const val CIRCLE = "\ue18a"

    // Onboarding & quality UX; codepoints verified against res/font/phosphor.ttf
    const val HAND_TAP = "\uec90"
    const val TEXTBOX = "\ueb0a"
    const val NOTE_PENCIL = "\ue34c"
    const val BROWSERS = "\ue0f6"
    const val LIST_CHECKS = "\ueadc"
    const val STAR = "\ue46a"

    /** Signs that point the other way in texts that run from right to left. */
    val MIRRORED = mapOf(
        CARET_LEFT to CARET_RIGHT, CARET_RIGHT to CARET_LEFT,
        ARROW_LEFT to ARROW_RIGHT, ARROW_RIGHT to ARROW_LEFT,
        ARROW_UP_RIGHT to ARROW_UP_LEFT
    )
}

@Composable
fun PhIcon(
    glyph: String,
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val shown = if (LocalLayoutDirection.current == LayoutDirection.Rtl) PhosphorGlyph.MIRRORED[glyph] ?: glyph else glyph
    BoxWithConstraints(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        val resolvedSize = minOf(maxWidth, maxHeight).coerceAtLeast(8.dp)
        val fontSize = with(density) { resolvedSize.toSp() }
        Text(
            text = shown,
            color = tint,
            fontFamily = PhosphorFontFamily,
            fontSize = fontSize,
            lineHeight = fontSize,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            style = TextStyle(
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            )
        )
    }
}

@Composable
fun EqhoBrandMark(
    modifier: Modifier = Modifier.size(24.dp),
    contentDescription: String? = "Eqho"
) {
    Image(
        painter = painterResource(id = R.drawable.ic_eqho_mark),
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        colorFilter = ColorFilter.tint(LocalEqhoColors.current.logo),
        modifier = modifier
    )
}

@Composable
fun EqhoWordmark(
    modifier: Modifier = Modifier.height(24.dp),
    contentDescription: String? = "Eqho"
) {
    Image(
        painter = painterResource(id = R.drawable.ic_eqho_wordmark),
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        colorFilter = ColorFilter.tint(LocalEqhoColors.current.logo),
        modifier = modifier
    )
}

@Composable
fun EqhoStopSquareIcon(tint: Color, modifier: Modifier = Modifier.size(12.dp)) {
    Canvas(modifier = modifier) {
        val pad = size.minDimension * 0.10f
        val side = size.minDimension - pad * 2f
        val radius = side * 0.24f
        drawRoundRect(
            color = tint,
            topLeft = Offset(pad, pad),
            size = Size(side, side),
            cornerRadius = CornerRadius(radius, radius)
        )
    }
}

@Composable
fun EqhoSunIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp), size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.SUN, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoMoonIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp), size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.MOON, tint = tint, size = size, modifier = modifier)
}

enum class ChevronDirection {
    RIGHT,
    LEFT,
    DOWN,
    UP
}

@Composable
fun EqhoMicIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp), size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.MICROPHONE, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoHistoryClockIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp), size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.CLOCK_COUNTER_CLOCKWISE, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoSettingsGearIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp), size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.GEAR_SIX, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoCheckIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.CHECK, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoCopyIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.COPY, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoShareIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.SHARE_NETWORK, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoTrashIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.TRASH, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoRestoreIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.ARROW_U_UP_LEFT, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoSearchIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.MAGNIFYING_GLASS, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoInfoDotIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.INFO, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoKeyboardIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp), size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.KEYBOARD, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoGlobeIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp), size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.GLOBE, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoWarningTriangleIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.WARNING, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoWarningCircleIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.WARNING_CIRCLE, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoSealCheckIcon(tint: Color, modifier: Modifier = Modifier.size(14.dp), size: Dp = 14.dp) {
    PhIcon(glyph = PhosphorGlyph.SEAL_CHECK, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoCheckCircleIcon(tint: Color, modifier: Modifier = Modifier.size(14.dp), size: Dp = 14.dp) {
    PhIcon(glyph = PhosphorGlyph.CHECK_CIRCLE, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoArrowUpRightIcon(tint: Color, modifier: Modifier = Modifier.size(14.dp), size: Dp = 14.dp) {
    PhIcon(glyph = PhosphorGlyph.ARROW_UP_RIGHT, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoShieldCheckIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp), size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.SHIELD_CHECK, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoChartBarIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp), size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.CHART_BAR, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoTagIcon(tint: Color, modifier: Modifier = Modifier.size(15.dp), size: Dp = 15.dp) {
    PhIcon(glyph = PhosphorGlyph.TAG, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoSparkleIcon(tint: Color, modifier: Modifier = Modifier.size(15.dp), size: Dp = 15.dp) {
    PhIcon(glyph = PhosphorGlyph.SPARKLE, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoLockIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.LOCK_SIMPLE, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoFilterIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.FUNNEL, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoInfinityIcon(tint: Color, modifier: Modifier = Modifier.size(17.dp), size: Dp = 17.dp) {
    PhIcon(glyph = PhosphorGlyph.INFINITY, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoDevicesIcon(tint: Color, modifier: Modifier = Modifier.size(17.dp), size: Dp = 17.dp) {
    PhIcon(glyph = PhosphorGlyph.DEVICES, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoCloseIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp), size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.X, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoWaveformIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp), size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.WAVEFORM, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoUploadIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.UPLOAD_SIMPLE, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoFileAudioIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.FILE_AUDIO, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoExportIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.EXPORT, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoSortArrowsIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.ARROWS_DOWN_UP, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoChevronIcon(
    tint: Color,
    modifier: Modifier = Modifier.size(15.dp),
    direction: ChevronDirection = ChevronDirection.RIGHT,
    size: Dp = 15.dp
) {
    val glyph = when (direction) {
        ChevronDirection.RIGHT -> PhosphorGlyph.CARET_RIGHT
        ChevronDirection.LEFT -> PhosphorGlyph.CARET_LEFT
        ChevronDirection.DOWN -> PhosphorGlyph.CARET_DOWN
        ChevronDirection.UP -> PhosphorGlyph.CARET_UP
    }
    PhIcon(glyph = glyph, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoDownloadIcon(tint: Color, modifier: Modifier = Modifier.size(16.dp), size: Dp = 16.dp) {
    PhIcon(glyph = PhosphorGlyph.DOWNLOAD_SIMPLE, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoTranslateIcon(tint: Color, modifier: Modifier = Modifier.size(15.dp), size: Dp = 15.dp) {
    PhIcon(glyph = PhosphorGlyph.TRANSLATE, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoHandTapIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.HAND_TAP, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoTextboxIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.TEXTBOX, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoNotePencilIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.NOTE_PENCIL, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoBrowsersIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.BROWSERS, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoFeatherIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.FEATHER, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoDiamondIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.DIAMOND, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoStarIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    PhIcon(glyph = PhosphorGlyph.STAR, tint = tint, size = size, modifier = modifier)
}

@Composable
fun EqhoCancelIcon(tint: Color, modifier: Modifier = Modifier.size(14.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 1.6.dp.toPx()
        drawLine(tint, Offset(w * 0.20f, h * 0.20f), Offset(w * 0.80f, h * 0.80f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.20f, h * 0.80f), Offset(w * 0.80f, h * 0.20f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

// Shared calm instrument UI controls (strictly obeying Desktop Eqho brand & Semantic Color Law)

/** Small capitals above a section, with the section's icon in the same quiet grey when it has one. */
@Composable
internal fun EqhoSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    glyph: String? = null,
    gapBelow: Dp = 6.dp
) {
    val colors = LocalEqhoColors.current
    Row(
        modifier = modifier.padding(start = 2.dp, bottom = gapBelow),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (glyph != null) {
            PhIcon(glyph = glyph, tint = colors.textMuted, size = 14.dp, modifier = Modifier.clearAndSetSemantics {})
        }
        Text(
            text = text.uppercase(AppLanguage.locale),
            color = colors.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.65.sp
        )
    }
}

/**
 * Capsule pill tab bar matching the Main floating bottom navigation bar
 * (`RoundedCornerShape(999.dp)` outer capsule + pill-shaped Eqho Blue active indicator).
 */
@Composable
internal fun EqhoCapsuleTabBar(
    options: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val outerShape = RoundedCornerShape(999.dp)
    val innerShape = RoundedCornerShape(999.dp)

    Surface(
        modifier = modifier
            .height(50.dp)
            .border(
                width = 0.8.dp,
                color = if (colors.isDark) colors.border else colors.borderSubtle,
                shape = outerShape
            ),
        shape = outerShape,
        color = colors.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEachIndexed { idx, label ->
                val selected = idx == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(innerShape)
                        .background(if (selected) colors.navSelected else Color.Transparent)
                        .clickable {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                            onSelected(idx)
                        }
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (selected) colors.text else colors.textMuted,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Desktop-matched segmented TabList control (e.g. `Live | Batch`, `Light | Dark | System`,
 * and Settings subheader tabs) sized to Android's 48dp touch-target guideline.
 */
@Composable
internal fun EqhoSegmentedTrack(
    options: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val trackShape = RoundedCornerShape(8.dp)
    val itemShape = RoundedCornerShape(8.dp)
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(trackShape)
            .background(if (colors.isDark) colors.canvas else colors.surfaceTertiary)
            .border(0.8.dp, colors.borderSubtle, trackShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(itemShape)
                    .background(if (selected) colors.navSelected else Color.Transparent)
                    .clickable {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        onSelected(idx)
                    }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (selected) colors.text else colors.textMuted,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
internal fun EqhoPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    EqhoPrimaryButton(
        text = AnnotatedString(text),
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        compact = compact,
        leadingIcon = leadingIcon
    )
}

@Composable
internal fun EqhoPrimaryButton(
    text: AnnotatedString,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Button(
        onClick = {
            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.CLICK)
            onClick()
        },
        enabled = enabled,
        modifier = modifier.defaultMinSize(
            minWidth = 48.dp,
            minHeight = if (compact) 34.dp else 44.dp
        ),
        shape = RoundedCornerShape(8.dp),
        contentPadding = if (compact) {
            PaddingValues(horizontal = 13.dp, vertical = 4.dp)
        } else {
            PaddingValues(horizontal = 16.dp, vertical = 10.dp)
        },
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.accentFill,
            contentColor = Color.White,
            disabledContainerColor = colors.surfaceTertiary,
            disabledContentColor = colors.textSubtle
        )
    ) {
        if (leadingIcon != null) {
            leadingIcon()
            Spacer(modifier = Modifier.width(7.dp))
        }
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Neutral 40 dp tile with one icon, at the start of a card. */
@Composable
internal fun EqhoIconTile(glyph: String, tint: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(LocalEqhoColors.current.surfaceTertiary),
        contentAlignment = Alignment.Center
    ) {
        PhIcon(glyph = glyph, tint = tint, size = 20.dp)
    }
}

/** Filled, but without blue: white on dark, light grey on light. For the one action of a card. [grey] looks done. */
@Composable
internal fun EqhoNeutralButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, grey: Boolean = false) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Button(
        onClick = {
            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.CLICK)
            onClick()
        },
        modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 36.dp),
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (grey) colors.surfaceTertiary else if (colors.isDark) Color(0xFFE9EAEE) else Color(0xFFD8DCE3),
            contentColor = if (grey) colors.textSubtle else Color(0xFF17171B)
        )
    ) {
        Text(text = text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun EqhoSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
    textColor: Color? = null,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    EqhoSecondaryButton(
        text = AnnotatedString(text),
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        compact = compact,
        textColor = textColor,
        leadingIcon = leadingIcon
    )
}

@Composable
internal fun EqhoSecondaryButton(
    text: AnnotatedString,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
    textColor: Color? = null,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val resolvedTextColor = textColor ?: colors.text
    OutlinedButton(
        onClick = {
            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
            onClick()
        },
        enabled = enabled,
        modifier = modifier.defaultMinSize(
            minWidth = 48.dp,
            minHeight = if (compact) 34.dp else 44.dp
        ),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(0.8.dp, colors.border),
        contentPadding = if (compact) {
            PaddingValues(horizontal = 12.dp, vertical = 4.dp)
        } else {
            PaddingValues(horizontal = 14.dp, vertical = 10.dp)
        },
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (colors.isDark) Color.White.copy(alpha = 0.04f) else colors.surface,
            contentColor = resolvedTextColor,
            disabledContainerColor = colors.surface,
            disabledContentColor = colors.textSubtle
        )
    ) {
        if (leadingIcon != null) {
            leadingIcon()
            Spacer(modifier = Modifier.width(7.dp))
        }
        Text(
            text = text,
            color = if (enabled) resolvedTextColor else colors.textSubtle,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * A 48 dp high tap area around a smaller shape, such as a chip. The press shows only inside
 * [shape], never as a larger one around it.
 */
@Composable
internal fun EqhoTapArea(
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    role: Role? = Role.Button,
    onClickLabel: String? = null,
    selected: Boolean? = null,
    content: @Composable () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = role,
                onClickLabel = onClickLabel,
                onClick = onClick
            )
            .then(if (selected != null) Modifier.semantics { this.selected = selected } else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Box(modifier = Modifier.clip(shape).indication(interactionSource, LocalIndication.current)) {
            content()
        }
    }
}

@Composable
internal fun EqhoSegmentChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 42.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(
                width = 1.dp,
                color = if (selected) colors.accentLine else colors.borderSubtle,
                shape = RoundedCornerShape(8.dp)
            )
            .clickable {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onClick()
            },
        shape = RoundedCornerShape(8.dp),
        color = if (selected) colors.accentFill else colors.surfaceTertiary
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = if (selected) Color.White else colors.textMuted,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            )
        }
    }
}

@Composable
internal fun EqhoSwitchControl(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    warningOutline: Boolean = false
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Switch(
        checked = checked,
        onCheckedChange = { next ->
            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
            onCheckedChange(next)
        },
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = colors.accentFill,
            checkedBorderColor = if (warningOutline) colors.warning else colors.accentFill,
            uncheckedThumbColor = colors.textMuted,
            uncheckedTrackColor = colors.surfaceTertiary,
            uncheckedBorderColor = colors.border
        )
    )
}

@Composable
internal fun EqhoLinearProgressBar(
    progressFraction: Float,
    modifier: Modifier = Modifier,
    fillColor: Color? = null
) {
    val colors = LocalEqhoColors.current
    val resolvedFill = fillColor ?: colors.accentLine
    val clamped = progressFraction.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(colors.surfaceTertiary)
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(resolvedFill)
            )
        }
    }
}

@Composable
internal fun eqhoOutlinedTextFieldColors(): TextFieldColors {
    val colors = LocalEqhoColors.current
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.text,
        unfocusedTextColor = colors.text,
        focusedContainerColor = colors.surfaceTertiary,
        unfocusedContainerColor = colors.surfaceTertiary,
        focusedBorderColor = colors.accentLine,
        unfocusedBorderColor = colors.borderSubtle,
        cursorColor = colors.accentLine,
        focusedPlaceholderColor = colors.textSubtle,
        unfocusedPlaceholderColor = colors.textSubtle,
        focusedLabelColor = colors.accentLine,
        unfocusedLabelColor = colors.textMuted
    )
}
