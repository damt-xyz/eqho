package xyz.damt.eqho.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Colour tokens of the Language tab (owner-approved design v19, 2026-12-18), under the
 * design's own names. Kept apart from [EqhoColors] so no other tab is restyled.
 */
@Immutable
data class LanguageTabColors(
    val page: Color,
    val surface: Color,
    val selected: Color,
    val hairline: Color,
    /** Outline of the chosen quality card and of the button next to voice notes. */
    val chosenLine: Color,
    val blue: Color,
    val text: Color,
    val muted: Color,
    val dim: Color,
    val ringTrack: Color
)

val DarkLanguageTabColors = LanguageTabColors(
    page = Color(0xFF121212),
    surface = Color(0xFF171717),
    selected = Color(0xFF2C2C2C),
    hairline = Color(0xFF313131),
    chosenLine = Color(0xFF888888),
    blue = Color(0xFF58A6FF),
    text = Color(0xFFF5F6F8),
    muted = Color(0xFFA3A3A3),
    dim = Color(0xFF888888),
    ringTrack = Color(0xFF4D4D4D)
)

/**
 * `dim` is #6A6E7E instead of the design's #6E7282: error cards have a transparent fill, so
 * their text sits on the page colour #F6F8FB, where #6E7282 measures 4.49:1 (below AA 4.5:1).
 */
val LightLanguageTabColors = LanguageTabColors(
    page = Color(0xFFF5F6F8),
    surface = Color(0xFFFFFFFF),
    selected = Color(0xFFFFFFFF),
    hairline = Color(0xFFDDE2EA),
    chosenLine = Color(0xFF9CA1AD),
    blue = Color(0xFF0969DA),
    text = Color(0xFF16181D),
    muted = Color(0xFF55596A),
    dim = Color(0xFF6A6E7E),
    ringTrack = Color(0xFFC9CED8)
)

@Composable
fun languageTabColors(): LanguageTabColors =
    if (LocalEqhoColors.current.isDark) DarkLanguageTabColors else LightLanguageTabColors
