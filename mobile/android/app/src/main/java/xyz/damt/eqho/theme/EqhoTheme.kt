package xyz.damt.eqho.theme

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.R
import xyz.damt.eqho.i18n.AppLanguage
import xyz.damt.eqho.i18n.tr
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection

val EqhoFontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold)
)

/**
 * Text styles for `style =` and `textStyle =`. A bare `TextStyle(...)` there replaces the theme's
 * style and silently falls back to the phone's own font, so always start from one of these.
 */
object EqhoTextStyles {
    val Base = TextStyle(fontFamily = EqhoFontFamily)
    val Paragraph = Base.copy(lineBreak = LineBreak.Paragraph)
    val Heading = Base.copy(lineBreak = LineBreak.Heading)

    /** What the user said or typed. It runs in the direction of its own language, not of the app's. */
    val Spoken = Base.copy(textDirection = TextDirection.Content)
    val Tabular = Base.copy(fontFeatureSettings = "tnum")
    val TabularParagraph = Paragraph.copy(fontFeatureSettings = "tnum")
}

private val BaseTypography = Typography()

// Design (04-settings.png): no extra tracking on body text — Material's default
// letterSpacing (0.5 sp on bodyLarge etc.) makes every line wider than the design.
// Deliberate tracking lives only in the explicit small uppercase section labels.
val EqhoTypography = Typography(
    displayLarge = BaseTypography.displayLarge.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    displayMedium = BaseTypography.displayMedium.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    displaySmall = BaseTypography.displaySmall.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    headlineLarge = BaseTypography.headlineLarge.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    headlineMedium = BaseTypography.headlineMedium.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    headlineSmall = BaseTypography.headlineSmall.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    titleLarge = BaseTypography.titleLarge.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    titleMedium = BaseTypography.titleMedium.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    titleSmall = BaseTypography.titleSmall.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    bodyLarge = BaseTypography.bodyLarge.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    bodyMedium = BaseTypography.bodyMedium.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    bodySmall = BaseTypography.bodySmall.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    labelLarge = BaseTypography.labelLarge.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    labelMedium = BaseTypography.labelMedium.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp),
    labelSmall = BaseTypography.labelSmall.copy(fontFamily = EqhoFontFamily, letterSpacing = 0.sp)
)

@Immutable
data class EqhoColors(
    val isDark: Boolean,
    val canvas: Color,
    val surface: Color,
    val surfaceTertiary: Color,
    val border: Color,
    val borderSubtle: Color,
    val accentFill: Color,
    val accentLine: Color,
    /** The bars of a chart: the day that counts, and a paler, still clearly blue one for the others. */
    val chartStrong: Color,
    val chartSoft: Color,
    /** Wordmark and icon mark only: one blue per logo, never two (owner decision 2026-12-24). */
    val logo: Color,
    /** Tab bar and the bar in Settings: a tone of their own, and the open tab without blue (owner decision 2026-12-24). */
    val navBar: Color,
    val navBorder: Color,
    val navSelected: Color,
    val text: Color,
    val textMuted: Color,
    val textSubtle: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val info: Color
)

// The desktop dark palette without its blue tint, which looked purple on phone screens (2026-12-24).
val DarkEqhoColors = EqhoColors(
    isDark = true,
    canvas = Color(0xFF121212),
    surface = Color(0xFF171717),
    surfaceTertiary = Color(0xFF212121),
    border = Color(0xFF313131),
    borderSubtle = Color(0xFF272727),
    accentFill = Color(0xFF0078D4),
    accentLine = Color(0xFF58A6FF),
    chartStrong = Color(0xFF1E8CFF),
    chartSoft = Color(0xFFB4D2F5),
    logo = Color(0xFF3DB2FF),
    navBar = Color(0xFF202020),
    navBorder = Color(0xFF3C3C3C),
    navSelected = Color(0xFF373737),
    text = Color(0xFFF5F6F8),
    textMuted = Color(0xFFA3A3A3),
    textSubtle = Color(0xFF888888),
    success = Color(0xFF3FB950),
    warning = Color(0xFFD29922),
    error = Color(0xFFF85149),
    info = Color(0xFF58A6FF)
)

// Exact Desktop Eqho light palette from rust/apps/eqho/theme/generated/theme.slint
val LightEqhoColors = EqhoColors(
    isDark = false,
    canvas = Color(0xFFF5F6F8),
    surface = Color(0xFFFFFFFF),
    surfaceTertiary = Color(0xFFECEDF0),
    border = Color(0xFFD4D6DC),
    borderSubtle = Color(0xFFE4E6EA),
    accentFill = Color(0xFF0078D4),
    accentLine = Color(0xFF0969DA),
    chartStrong = Color(0xFF0969DA),
    chartSoft = Color(0xFF8FC1F9),
    logo = Color(0xFF0078D4),
    navBar = Color(0xFFECEDF0),
    navBorder = Color(0xFFD4D6DC),
    navSelected = Color(0xFFFFFFFF),
    text = Color(0xFF1A1C1F),
    textMuted = Color(0xFF4B4F58),
    textSubtle = Color(0xFF74747E),
    success = Color(0xFF1A7F37),
    warning = Color(0xFF9A6700),
    error = Color(0xFFCF222E),
    info = Color(0xFF0969DA)
)

/** The one gradient of the app, for progress bars and sliders: from the light logo blue to the dark one, in both modes. */
val EqhoBlueGradient = Brush.horizontalGradient(listOf(LightEqhoColors.logo, DarkEqhoColors.logo))

val LocalEqhoColors = staticCompositionLocalOf { DarkEqhoColors }

enum class EqhoSeverity {
    SUCCESS,
    WARNING,
    ERROR,
    INFO
}

@Composable
fun EqhoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val eqhoColors = if (darkTheme) DarkEqhoColors else LightEqhoColors
    val materialScheme = if (darkTheme) {
        darkColorScheme(
            background = eqhoColors.canvas,
            surface = eqhoColors.surface,
            primary = eqhoColors.accentLine,
            onBackground = eqhoColors.text,
            onSurface = eqhoColors.text
        )
    } else {
        lightColorScheme(
            background = eqhoColors.canvas,
            surface = eqhoColors.surface,
            primary = eqhoColors.accentLine,
            onBackground = eqhoColors.text,
            onSurface = eqhoColors.text
        )
    }

    // The direction belongs to the language of the texts, not to the phone: Persian texts on an
    // English phone run from right to left, English texts on an Arabic phone do not.
    val direction = if (AppLanguage.rightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalEqhoColors provides eqhoColors, LocalLayoutDirection provides direction) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = EqhoTypography,
            content = content
        )
    }
}

/**
 * Neutral section card with 1.dp subtle border, uppercase muted 11.sp header,
 * and 1.dp hairline divider per BRAND_STYLE_GUIDE.md.
 */
@Composable
fun EqhoSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalEqhoColors.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(8.dp)),
        shape = RoundedCornerShape(8.dp),
        color = colors.surface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = title.uppercase(AppLanguage.locale),
                color = colors.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.65.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            )
            HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
            Column(modifier = Modifier.padding(14.dp)) {
                content()
            }
        }
    }
}

/**
 * Notice banner strictly enforcing the Semantic Color Law:
 * Neutral surface background, neutral border, 3.dp colored left accent rail,
 * 6.dp circular status dot. NEVER floods the background with semantic fills!
 */
@Composable
fun EqhoNoticeBanner(
    severity: EqhoSeverity,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null
) {
    val colors = LocalEqhoColors.current
    val accentColor = when (severity) {
        EqhoSeverity.SUCCESS -> colors.success
        EqhoSeverity.WARNING -> colors.warning
        EqhoSeverity.ERROR -> colors.error
        EqhoSeverity.INFO -> colors.info
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .border(0.8.dp, colors.border, RoundedCornerShape(8.dp)),
        shape = RoundedCornerShape(8.dp),
        color = colors.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            // 3.dp left accent rail clipped inside the neutral card (never fills card background)
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(accentColor)
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 13.dp, top = 14.dp, end = 14.dp, bottom = 14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = title,
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = body,
                    color = colors.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
                if (action != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    action()
                }
            }
        }
    }
}

/**
 * Status pill badge: neutral surfaceTertiary background + 1.dp borderSubtle + 6.dp colored status dot.
 */
@Composable
fun EqhoStatusPill(
    severity: EqhoSeverity,
    label: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalEqhoColors.current
    val dotColor = when (severity) {
        EqhoSeverity.SUCCESS -> colors.success
        EqhoSeverity.WARNING -> colors.warning
        EqhoSeverity.ERROR -> colors.error
        EqhoSeverity.INFO -> colors.info
    }

    Surface(
        modifier = modifier
            .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(999.dp)),
        shape = RoundedCornerShape(999.dp),
        color = colors.surfaceTertiary
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                color = colors.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/** As wide as the longest word needs in every segment, and at least [min]. */
fun Modifier.segmentedWidth(min: Dp): Modifier = widthIn(min = min).width(IntrinsicSize.Max)

/**
 * Compact segmented control (android redesign spec): a 40 dp frame around 34 dp pills, so the
 * gap is 3 dp on every side. The touch area stays 48 dp tall.
 * The selected segment is neutral, like the open tab in the tab bar.
 * In a row of settings, give it [segmentedWidth], so long words in other languages fit.
 */
@Composable
fun EqhoSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalEqhoColors.current
    val frameShape = RoundedCornerShape(8.dp)
    Box(modifier = modifier.height(48.dp), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .background(colors.surfaceTertiary, frameShape)
                .border(0.8.dp, colors.borderSubtle, frameShape)
        )
        Row(modifier = Modifier.fillMaxSize().padding(horizontal = 3.dp)) {
            options.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                val interactionSource = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(interactionSource = interactionSource, indication = null) {
                            onSelect(index)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            // Frame corner minus the gap, so the gap also stays even in the corners.
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (selected) colors.navSelected else Color.Transparent)
                            .indication(interactionSource, LocalIndication.current),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (selected) colors.text else colors.textMuted,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------------------
// EQ-R3B: settings sliders (redesign spec section 7)
// -----------------------------------------------------------------------------------------

/** One-decimal seconds label for a slider value: "0.9 s", with a comma where the app's language writes one. */
fun formatSliderSeconds(seconds: Float): String = tr("{0} s", "%.1f".format(AppLanguage.locale, seconds))

/** Whole-percent label for a slider value ("60%"). */
fun formatSliderPercent(percent: Int): String = "$percent%"

/** Mic sensitivity multiplier (0.5..2.0, 1.0 neutral) shown as a whole percent ("60%"). */
fun micSensitivityPercent(sensitivity: Float): Int = (sensitivity * 100f).roundToInt()

/**
 * Gradient slider (redesign spec section 7): 6 dp track filled with
 * [EqhoBlueGradient] and a 20 dp white thumb. The row's own label shows the
 * value while dragging. Built on the Material3 slider slots so semantics, keyboard
 * support and the 48 dp touch target come unchanged.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqhoGradientSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0
) {
    val colors = LocalEqhoColors.current

    Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        valueRange = valueRange,
        steps = steps,
        thumb = {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .background(colors.border, CircleShape)
                    .padding(0.8.dp)
                    .background(Color.White, CircleShape)
            )
        },
        track = { state ->
            val span = valueRange.endInclusive - valueRange.start
            val fraction = if (span > 0f) {
                ((state.value - valueRange.start) / span).coerceIn(0f, 1f)
            } else {
                1f
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(colors.surfaceTertiary)
                ) {
                    if (fraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .fillMaxHeight()
                                .background(EqhoBlueGradient)
                        )
                    }
                }
            }
        }
    )
}

/**
 * Settings slider row (redesign spec section 7): title with the formatted value at its
 * right, the gradient slider, and the end words under the track (Quick/Patient, Low/High).
 */
@Composable
fun EqhoSliderRow(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String,
    endStart: String,
    endEnd: String,
    modifier: Modifier = Modifier,
    helper: String? = null,
    steps: Int = 0,
    /** Shown as "Reset" before the value; pass null while the value is the default. */
    onReset: (() -> Unit)? = null
) {
    val colors = LocalEqhoColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            // Bottom padding is slimmer than the top (11 dp) because the end words are
            // pulled up over the slider's empty lower half — see the offset on the
            // end-words Row below. Matches the tight track-to-words spacing of 04-settings.png.
            .padding(start = 14.dp, end = 14.dp, top = 11.dp, bottom = 4.dp)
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
            if (onReset != null) {
                val reset = tr("Reset")
                // 48 dp to tap, but only as high as its text in the row, so nothing moves when it appears.
                Box(modifier = Modifier.height(18.dp).wrapContentHeight(unbounded = true)) {
                    Text(
                        text = reset,
                        color = colors.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button, onClick = onReset)
                            .semantics { contentDescription = "$reset, $title" }
                            .height(48.dp)
                            .wrapContentHeight(Alignment.CenterVertically)
                            .padding(horizontal = 8.dp)
                    )
                }
            }
            Text(
                text = valueText,
                color = colors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        EqhoGradientSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps
        )
        // The slider keeps its full 48 dp touch row; the words sit in its empty lower
        // half (offset up), so the visual gap to the 6 dp track stays small.
        Row(
            modifier = Modifier
                .offset(y = (-10).dp)
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = endStart,
                color = colors.textSubtle,
                fontSize = 11.sp
            )
            Text(
                text = endEnd,
                color = colors.textSubtle,
                fontSize = 11.sp
            )
        }
    }
}
