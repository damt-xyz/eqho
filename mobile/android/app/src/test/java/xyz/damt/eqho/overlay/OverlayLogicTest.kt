package xyz.damt.eqho.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.data.EqhoSettings
import java.io.File
import java.util.Locale

class OverlayLogicTest {

    @Test
    fun snapHorizontalEdgeX_snapsLeftHalfToLeftAndRightHalfToRight() {
        val screenWidth = 1080
        val bubbleWidth = 120
        val margin = 24
        val expectedRight = 1080 - 120 - 24 // 936

        // Left half positions snap to left margin
        assertEquals(margin, OverlaySnapMath.snapHorizontalEdgeX(0, bubbleWidth, screenWidth, margin))
        assertEquals(margin, OverlaySnapMath.snapHorizontalEdgeX(180, bubbleWidth, screenWidth, margin))
        assertEquals(margin, OverlaySnapMath.snapHorizontalEdgeX(400, bubbleWidth, screenWidth, margin))

        // Negative drag X still snaps cleanly to left margin
        assertEquals(margin, OverlaySnapMath.snapHorizontalEdgeX(-80, bubbleWidth, screenWidth, margin))

        // Right half positions snap to right edge
        assertEquals(expectedRight, OverlaySnapMath.snapHorizontalEdgeX(520, bubbleWidth, screenWidth, margin))
        assertEquals(expectedRight, OverlaySnapMath.snapHorizontalEdgeX(880, bubbleWidth, screenWidth, margin))
        assertEquals(expectedRight, OverlaySnapMath.snapHorizontalEdgeX(1400, bubbleWidth, screenWidth, margin))

        // Degenerate/tiny screen widths clamp safely without negative bounds
        assertEquals(16, OverlaySnapMath.snapHorizontalEdgeX(50, 120, 80, 16))
        assertEquals(12, OverlaySnapMath.snapHorizontalEdgeX(10, 100, 0, 12))
    }

    @Test
    fun clampVerticalY_respectsTopAndBottomSafeMargins() {
        val screenHeight = 1600
        val viewHeight = 104
        val topSafe = 72
        val bottomSafe = 160
        val expectedMaxY = 1600 - 104 - 160 // 1336

        // Above top safe bound
        assertEquals(topSafe, OverlaySnapMath.clampVerticalY(-50, viewHeight, screenHeight, topSafe, bottomSafe))
        assertEquals(topSafe, OverlaySnapMath.clampVerticalY(20, viewHeight, screenHeight, topSafe, bottomSafe))

        // Inside safe vertical band
        assertEquals(640, OverlaySnapMath.clampVerticalY(640, viewHeight, screenHeight, topSafe, bottomSafe))

        // Below bottom safe bound
        assertEquals(expectedMaxY, OverlaySnapMath.clampVerticalY(1450, viewHeight, screenHeight, topSafe, bottomSafe))
        assertEquals(expectedMaxY, OverlaySnapMath.clampVerticalY(2200, viewHeight, screenHeight, topSafe, bottomSafe))

        // Tiny split-screen viewport does not throw on inverted bounds
        assertEquals(72, OverlaySnapMath.clampVerticalY(400, 150, 200, 72, 160))
    }

    @Test
    fun computeCenteredAboveKeyboardPosition_centersHorizontallyAboveLiveIme() {
        val (x, y) = OverlaySnapMath.computeCenteredAboveKeyboardPosition(
            pillWidthPx = 480,
            pillHeightPx = 110,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            imeTopYPx = 1520,
            gapAboveKeyboardPx = 12,
            topSafePx = 120,
            bottomSafePx = 100
        )
        assertEquals(300, x) // (1080 - 480) / 2
        assertEquals(1398, y) // 1520 - 110 - 12

        // When Accessibility IME height isn't reported (0), anchors centered in safe mid-viewport
        val (fx, fy) = OverlaySnapMath.computeCenteredAboveKeyboardPosition(
            pillWidthPx = 480,
            pillHeightPx = 110,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            imeTopYPx = 0,
            gapAboveKeyboardPx = 12,
            topSafePx = 120,
            bottomSafePx = 100
        )
        assertEquals(300, fx)
        assertTrue("Fallback Y ($fy) should stay above keyboard band", fy in 900..1400)
    }

    @Test
    fun computeButtonAnchoredPillPosition_clearsComposerBarAndFollowsUserDraggedButtonY() {
        // Default (not user dragged): clears chat composer bar (228px above keyboard top)
        val (dx, dy) = OverlaySnapMath.computeButtonAnchoredPillPosition(
            pillWidthPx = 714,
            pillHeightPx = 156,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            bubbleCenterYPx = 1214,
            bubbleUserMoved = false,
            imeTopYPx = 1520,
            composerClearancePx = 228,
            topSafePx = 144,
            bottomSafePx = 156
        )
        assertEquals(183, dx) // (1080 - 714) / 2
        assertEquals(1136, dy) // min(1214 - 78, 1520 - 156 - 228) = 1136

        // User dragged button higher on screen (centerY=620): expanded pill pops out at exact dragged Y
        val (ux, uy) = OverlaySnapMath.computeButtonAnchoredPillPosition(
            pillWidthPx = 714,
            pillHeightPx = 156,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            bubbleCenterYPx = 620,
            bubbleUserMoved = true,
            imeTopYPx = 1520,
            composerClearancePx = 228,
            topSafePx = 144,
            bottomSafePx = 156
        )
        assertEquals(183, ux)
        assertEquals(542, uy) // 620 - 78
    }

    @Test
    fun computeEdgeAnchoredPillPosition_popsCheckmarkDirectlyOverTappedFloatingButton() {
        // Right-edge floating button (x=870, w=180 -> right edge = 1050)
        // Expanded listening bar (w=642, h=204) aligns its right edge to 1050 -> x = 408!
        val (rx, ry) = OverlaySnapMath.computeEdgeAnchoredPillPosition(
            pillWidthPx = 642,
            pillHeightPx = 204,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            bubbleX = 870,
            bubbleY = 1100,
            bubbleWidthPx = 180,
            bubbleHeightPx = 180,
            edgeMarginPx = 30,
            topSafePx = 144,
            bottomSafePx = 156
        )
        assertEquals(408, rx) // right edge 408 + 642 = 1050 == bubble right edge!
        assertEquals(1088, ry) // center 1100 + 90 - 102 = 1088!

        // Left-edge floating button (x=30, w=180) aligns left edge to 30!
        val (lx, ly) = OverlaySnapMath.computeEdgeAnchoredPillPosition(
            pillWidthPx = 642,
            pillHeightPx = 204,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            bubbleX = 30,
            bubbleY = 1100,
            bubbleWidthPx = 180,
            bubbleHeightPx = 180,
            edgeMarginPx = 30,
            topSafePx = 144,
            bottomSafePx = 156
        )
        assertEquals(30, lx)
        assertEquals(1088, ly)
    }

    @Test
    fun computeCenteredThinkingPillPosition_centersHorizontallyAtSameBubbleHeight() {
        val (cx, cy) = OverlaySnapMath.computeCenteredThinkingPillPosition(
            pillWidthPx = 384,
            pillHeightPx = 204,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            bubbleY = 1100,
            bubbleHeightPx = 180,
            topSafePx = 144,
            bottomSafePx = 156
        )
        assertEquals(348, cx) // (1080 - 384) / 2
        assertEquals(1088, cy) // preserves exact vertical center (1100 + 90 - 102)

        // Completion / Copied icon orb (w=204) also stays dead-center at the exact same Y
        val (ox, oy) = OverlaySnapMath.computeCenteredThinkingPillPosition(
            pillWidthPx = 204,
            pillHeightPx = 204,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            bubbleY = 1100,
            bubbleHeightPx = 180,
            topSafePx = 144,
            bottomSafePx = 156
        )
        assertEquals(438, ox) // (1080 - 204) / 2
        assertEquals(1088, oy)
    }

    @Test
    fun stepProcessingMorph_advancesSmoothlyFromPillToCircleAndCompletesOnDone() {
        var morph = 0f
        var elapsed = 0f
        // Simulate 1.0s of active processing at 60 FPS: must progress steadily without prematurely reaching 1.0
        repeat(60) {
            elapsed += 0.016f
            val next = OverlaySnapMath.stepProcessingMorph(
                currentMorph = morph,
                isDone = false,
                elapsedProcessingSec = elapsed,
                dtSec = 0.016f
            )
            assertTrue("Morph must never go backwards ($next < $morph)", next >= morph)
            assertTrue("Morph must stay below 0.90 while still processing ($next)", next < 0.90f)
            morph = next
        }
        assertTrue("After 1s of processing pill should visibly contract (morph=$morph)", morph in 0.35f..0.75f)

        // Once transcription finishes, morph smoothly completes to 1.0 (full circle) over ~200-400ms
        var stepsToCircle = 0
        while (morph < 1f && stepsToCircle < 60) {
            elapsed += 0.016f
            morph = OverlaySnapMath.stepProcessingMorph(
                currentMorph = morph,
                isDone = true,
                elapsedProcessingSec = elapsed,
                dtSec = 0.016f
            )
            stepsToCircle++
        }
        assertEquals(1f, morph, 0.0001f)
        assertTrue("Final collapse should be smooth (>3 frames) and brisk (<35 frames): $stepsToCircle", stepsToCircle in 4..35)
    }

    @Test
    fun shouldDisplayOverlayWindow_strictlyHidesIdleBubbleUnlessKeyboardIsActive() {
        // Idle BUBBLE must NEVER appear when Accessibility is disconnected or keyboard is closed
        assertFalse(
            OverlaySnapMath.shouldDisplayOverlayWindow(
                displayMode = OverlayDisplayMode.BUBBLE,
                accessibilityConnected = false,
                typingContextActive = false
            )
        )
        assertFalse(
            OverlaySnapMath.shouldDisplayOverlayWindow(
                displayMode = OverlayDisplayMode.BUBBLE,
                accessibilityConnected = false,
                typingContextActive = true
            )
        )
        assertFalse(
            OverlaySnapMath.shouldDisplayOverlayWindow(
                displayMode = OverlayDisplayMode.BUBBLE,
                accessibilityConnected = true,
                typingContextActive = false
            )
        )
        // Visible ONLY when Accessibility is connected AND soft keyboard is actively open
        assertTrue(
            OverlaySnapMath.shouldDisplayOverlayWindow(
                displayMode = OverlayDisplayMode.BUBBLE,
                accessibilityConnected = true,
                typingContextActive = true
            )
        )
        // Active pill stays visible during dictation regardless
        assertTrue(
            OverlaySnapMath.shouldDisplayOverlayWindow(
                displayMode = OverlayDisplayMode.EXPANDED_PILL,
                accessibilityConnected = false,
                typingContextActive = false
            )
        )
    }

    @Test
    fun overlayDisplayModesAndSettingsDefaultCleanly() {
        val modes = OverlayDisplayMode.entries
        assertEquals(
            listOf(
                OverlayDisplayMode.BUBBLE,
                OverlayDisplayMode.MENU,
                OverlayDisplayMode.EXPANDED_PILL,
                OverlayDisplayMode.RESULT_TOAST
            ),
            modes
        )
        assertTrue("Floating pill should default to true so it activates once permissions are granted", EqhoSettings().floatingPillEnabled)
    }

    @Test
    fun manifestDeclaresOverlayAndTileServicesWithPlaySafePermissions() {
        val manifestFile = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
            File("mobile/android/app/src/main/AndroidManifest.xml")
        ).firstOrNull { it.exists() }

        assertNotNull("AndroidManifest.xml must exist", manifestFile)
        val content = manifestFile!!.readText()
        val lower = content.lowercase(Locale.ROOT)

        assertTrue(
            "Manifest must declare SYSTEM_ALERT_WINDOW",
            content.contains("android.permission.SYSTEM_ALERT_WINDOW")
        )
        assertTrue(
            "Manifest must declare FOREGROUND_SERVICE",
            content.contains("android.permission.FOREGROUND_SERVICE")
        )
        assertTrue(
            "Manifest must declare FOREGROUND_SERVICE_MICROPHONE",
            content.contains("android.permission.FOREGROUND_SERVICE_MICROPHONE")
        )
        assertTrue(
            "Manifest must declare POST_NOTIFICATIONS",
            content.contains("android.permission.POST_NOTIFICATIONS")
        )
        assertTrue(
            "Manifest must register EqhoOverlayService",
            content.contains(".overlay.EqhoOverlayService")
        )
        assertTrue(
            "EqhoOverlayService must declare microphone foregroundServiceType",
            content.contains("android:foregroundServiceType=\"microphone\"")
        )
        assertTrue(
            "Manifest must register EqhoTileService",
            content.contains(".overlay.EqhoTileService")
        )
        assertTrue(
            "EqhoTileService must require BIND_QUICK_SETTINGS_TILE",
            content.contains("android.permission.BIND_QUICK_SETTINGS_TILE")
        )
        assertTrue(
            "EqhoTileService must declare the Android Quick Settings QS_TILE action",
            content.contains("android.service.quicksettings.action.QS_TILE")
        )

        assertTrue(
            "Manifest must register EqhoAccessibilityService with BIND_ACCESSIBILITY_SERVICE",
            content.contains(".accessibility.EqhoAccessibilityService") &&
                content.contains("android.permission.BIND_ACCESSIBILITY_SERVICE") &&
                content.contains("@xml/eqho_accessibility_service")
        )

        assertFalse(
            "Manifest must NOT include ad SDKs",
            lower.contains("gms.ads") || lower.contains("ad_id")
        )
    }

    @Test
    fun shouldRenderPillFrame_capsFastScreensAndNeverSkipsOn60Hz() {
        fun framesPerSecond(screenHz: Int): Int {
            var last = 0L
            var rendered = 0
            for (i in 1..screenHz) {
                val now = i * 1_000_000_000L / screenHz
                if (OverlaySnapMath.shouldRenderPillFrame(last, now)) {
                    rendered++
                    last = now
                }
            }
            return rendered
        }
        assertEquals(60, framesPerSecond(screenHz = 60))
        assertEquals(60, framesPerSecond(screenHz = 120))
        assertTrue(framesPerSecond(screenHz = 90) in 45..60)
        assertTrue(framesPerSecond(screenHz = 144) in 45..60)
    }
}
