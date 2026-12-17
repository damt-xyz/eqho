package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * EQ-G2: the Settings menu pill's never-cut rules as pure functions. The open section
 * may lose its icon on narrow rows, never its name; the label grows at most 1.1x with
 * the system font scale.
 */
class SettingsHeaderTest {

    // -----------------------------------------------------------------------------------------
    // Icon-dropping decision
    // -----------------------------------------------------------------------------------------

    @Test
    fun wideRowKeepsTheOpenSectionIcon() {
        // 360 dp screen: after the open capsule (icon + "Appearance") takes its share,
        // the four closed icon buttons still get ~41 dp each.
        assertFalse(settingsPillDropsOpenIcon(pillInnerWidthDp = 274f, openSectionWidthDp = 110f))
    }

    @Test
    fun iconIsKeptExactlyAtThe36DpFloor() {
        // (276 - 132) / 4 = 36 dp per closed button: "under 36 dp" means the icon stays.
        assertFalse(settingsPillDropsOpenIcon(pillInnerWidthDp = 276f, openSectionWidthDp = 132f))
    }

    @Test
    fun iconIsDroppedWhenAClosedButtonWouldFallUnder36Dp() {
        // (276 - 140) / 4 = 34 dp per closed button: drop the open section's icon, never its name.
        assertTrue(settingsPillDropsOpenIcon(pillInnerWidthDp = 276f, openSectionWidthDp = 140f))
    }

    @Test
    fun zeroClosedButtonsNeverDropsTheIcon() {
        assertFalse(
            settingsPillDropsOpenIcon(
                pillInnerWidthDp = 100f,
                openSectionWidthDp = 90f,
                closedButtonCount = 0
            )
        )
    }

    @Test
    fun customFloorAndCountAreRespected() {
        // (200 - 100) / 5 = 20 dp per closed button.
        assertFalse(
            settingsPillDropsOpenIcon(
                pillInnerWidthDp = 200f,
                openSectionWidthDp = 100f,
                closedButtonCount = 5,
                minClosedButtonWidthDp = 20f
            )
        )
        assertTrue(
            settingsPillDropsOpenIcon(
                pillInnerWidthDp = 200f,
                openSectionWidthDp = 100f,
                closedButtonCount = 5,
                minClosedButtonWidthDp = 21f
            )
        )
    }

    // -----------------------------------------------------------------------------------------
    // Label font-scale cap
    // -----------------------------------------------------------------------------------------

    @Test
    fun labelGrowsAtMost1_1xWithTheSystemFontScale() {
        // The sp value is chosen so the rendered size is 13 dp x min(scale, 1.1):
        // at scale 1.0 and 1.1 the label stays 13 sp...
        assertEquals(13f, cappedSettingsPillLabelSp(1f).value, 0.0001f)
        assertEquals(13f, cappedSettingsPillLabelSp(1.1f).value, 0.0001f)
        // ...and at scale 2.0 the sp value is pre-divided so the rendered size stays
        // at 1.1x growth, not 2x.
        assertEquals(13f * 1.1f / 2f, cappedSettingsPillLabelSp(2f).value, 0.0001f)
    }

    @Test
    fun labelFollowsTheSystemScaleBelowTheCap() {
        // 13 sp at 0.85 renders 0.85x — small system fonts shrink with the system.
        assertEquals(13f, cappedSettingsPillLabelSp(0.85f).value, 0.0001f)
    }

    @Test
    fun degenerateFontScaleFallsBackToTheBaseSize() {
        assertEquals(13f, cappedSettingsPillLabelSp(0f).value, 0.0001f)
        assertEquals(13f, cappedSettingsPillLabelSp(-1f).value, 0.0001f)
    }
}
