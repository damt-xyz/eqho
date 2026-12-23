package xyz.damt.eqho.overlay

import kotlin.math.exp

enum class OverlayDisplayMode {
    BUBBLE,
    MENU,
    EXPANDED_PILL,
    RESULT_TOAST
}

object OverlaySnapMath {

    /** Frame rate of the pill shader: smooth, and half the work on a 120 Hz screen. */
    const val PILL_MAX_FPS = 60

    private const val FRAME_JITTER_NANOS = 2_000_000L

    /**
     * True when the pill shader should draw this display frame. Screens faster than [maxFps]
     * skip frames; the small tolerance keeps a 60 Hz screen from skipping on vsync jitter.
     */
    fun shouldRenderPillFrame(
        lastRenderNanos: Long,
        frameNanos: Long,
        maxFps: Int = PILL_MAX_FPS
    ): Boolean {
        if (lastRenderNanos == 0L) return true
        val minIntervalNanos = 1_000_000_000L / maxFps.coerceAtLeast(1)
        return frameNanos - lastRenderNanos >= minIntervalNanos - FRAME_JITTER_NANOS
    }

    /**
     * Snaps the floating bubble X coordinate cleanly to either the left edge ([edgeMarginPx])
     * or the right edge (`(screenWidthPx - viewWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)`),
     * based on which half of the screen the view center occupies.
     */
    fun snapHorizontalEdgeX(
        currentX: Int,
        viewWidthPx: Int,
        screenWidthPx: Int,
        edgeMarginPx: Int
    ): Int {
        val safeMargin = edgeMarginPx.coerceAtLeast(0)
        val safeViewWidth = viewWidthPx.coerceAtLeast(0)
        val leftEdgeX = safeMargin
        val rightEdgeX = (screenWidthPx - safeViewWidth - safeMargin).coerceAtLeast(leftEdgeX)

        if (screenWidthPx <= 0) return leftEdgeX

        val viewCenterX = currentX.toDouble() + (safeViewWidth / 2.0)
        val screenMidX = screenWidthPx / 2.0
        return if (viewCenterX < screenMidX) leftEdgeX else rightEdgeX
    }

    /**
     * Clamps the floating view Y coordinate within [topSafePx] and
     * `screenHeightPx - viewHeightPx - bottomSafePx`, guarding against inverted ranges
     * on compact or split-screen viewports.
     */
    fun clampVerticalY(
        y: Int,
        viewHeightPx: Int,
        screenHeightPx: Int,
        topSafePx: Int,
        bottomSafePx: Int
    ): Int {
        val minY = topSafePx.coerceAtLeast(0)
        val safeViewHeight = viewHeightPx.coerceAtLeast(0)
        val safeBottom = bottomSafePx.coerceAtLeast(0)
        val maxY = (screenHeightPx - safeViewHeight - safeBottom).coerceAtLeast(minY)
        return y.coerceIn(minY, maxY)
    }

    /**
     * Computes default coordinates for the compact active dictation pill:
     * horizontally dead-center on screen, vertically hovering right above the live
     * soft keyboard (`imeTopYPx - pillHeightPx - gapAboveKeyboardPx`) when available,
     * or at a keyboard-safe fallback band (~54% of viewport height) when IME bounds are unknown.
     */
    fun computeCenteredAboveKeyboardPosition(
        pillWidthPx: Int,
        pillHeightPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        imeTopYPx: Int,
        gapAboveKeyboardPx: Int,
        topSafePx: Int,
        bottomSafePx: Int
    ): Pair<Int, Int> {
        val safeW = pillWidthPx.coerceAtLeast(0)
        val safeH = pillHeightPx.coerceAtLeast(0)
        val centeredX = ((screenWidthPx - safeW) / 2).coerceAtLeast(0)
        val preferredY = if (imeTopYPx > topSafePx + safeH) {
            imeTopYPx - safeH - gapAboveKeyboardPx.coerceAtLeast(0)
        } else {
            (screenHeightPx * 0.56f).toInt() - safeH
        }
        val clampedY = clampVerticalY(
            y = preferredY,
            viewHeightPx = safeH,
            screenHeightPx = screenHeightPx,
            topSafePx = topSafePx,
            bottomSafePx = bottomSafePx
        )
        return centeredX to clampedY
    }

    /**
     * Computes expanded pill coordinates aligned vertically to the floating button's current
     * center ([bubbleCenterYPx]) so the pill pops out at the exact height the user tapped instead
     * of jumping down onto chat composer bars (WhatsApp, Telegram, Messages).
     *
     * When [bubbleUserMoved] is false and [imeTopYPx] is known, guarantees at least
     * [composerClearancePx] clearance above the keyboard top so live dictated text remains visible.
     */
    fun computeButtonAnchoredPillPosition(
        pillWidthPx: Int,
        pillHeightPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        bubbleCenterYPx: Int,
        bubbleUserMoved: Boolean,
        imeTopYPx: Int,
        composerClearancePx: Int,
        topSafePx: Int,
        bottomSafePx: Int
    ): Pair<Int, Int> {
        val safeW = pillWidthPx.coerceAtLeast(0)
        val safeH = pillHeightPx.coerceAtLeast(0)
        val centeredX = ((screenWidthPx - safeW) / 2).coerceAtLeast(0)
        val buttonAlignedY = bubbleCenterYPx - (safeH / 2)
        val preferredY = when {
            bubbleUserMoved -> buttonAlignedY
            imeTopYPx > topSafePx + safeH -> {
                val clearedAboveComposerY = imeTopYPx - safeH - composerClearancePx.coerceAtLeast(0)
                if (bubbleCenterYPx > 0) minOf(buttonAlignedY, clearedAboveComposerY) else clearedAboveComposerY
            }
            bubbleCenterYPx > 0 -> buttonAlignedY
            else -> (screenHeightPx * 0.46f).toInt() - safeH
        }
        val clampedY = clampVerticalY(
            y = preferredY,
            viewHeightPx = safeH,
            screenHeightPx = screenHeightPx,
            topSafePx = topSafePx,
            bottomSafePx = bottomSafePx
        )
        return centeredX to clampedY
    }

    /**
     * Anchors the expanded dictation pill / shrinking analyzer / completion orb directly to the
     * edge and vertical center where the user tapped the floating Eqho button:
     * - On the right edge (default), aligns the pill row's right edge with the button's right edge
     *   so the Checkmark button pops directly underneath the user's thumb without invading the
     *   center of the screen.
     * - On the left edge, aligns the pill row's left edge with the button's left edge so the
     *   mirrored Checkmark button still pops directly underneath the user's thumb.
     */
    fun computeEdgeAnchoredPillPosition(
        pillWidthPx: Int,
        pillHeightPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        bubbleX: Int,
        bubbleY: Int,
        bubbleWidthPx: Int,
        bubbleHeightPx: Int,
        edgeMarginPx: Int,
        topSafePx: Int,
        bottomSafePx: Int
    ): Pair<Int, Int> {
        val safeW = pillWidthPx.coerceAtLeast(0)
        val safeH = pillHeightPx.coerceAtLeast(0)
        val safeMargin = edgeMarginPx.coerceAtLeast(0)
        val bubbleCenterX = bubbleX + (bubbleWidthPx / 2)
        val bubbleOnLeft = bubbleCenterX < (screenWidthPx / 2)

        val maxX = (screenWidthPx - safeW - safeMargin).coerceAtLeast(safeMargin)
        val rawX = if (bubbleOnLeft) {
            bubbleX
        } else {
            (bubbleX + bubbleWidthPx) - safeW
        }
        val clampedX = if (screenWidthPx > 0) {
            rawX.coerceIn(safeMargin.coerceAtMost(maxX), maxX)
        } else {
            safeMargin
        }

        val bubbleCenterY = bubbleY + (bubbleHeightPx / 2)
        val preferredY = if (bubbleCenterY > 0) {
            bubbleCenterY - (safeH / 2)
        } else {
            (screenHeightPx * 0.44f).toInt() - (safeH / 2)
        }
        val clampedY = clampVerticalY(
            y = preferredY,
            viewHeightPx = safeH,
            screenHeightPx = screenHeightPx,
            topSafePx = topSafePx,
            bottomSafePx = bottomSafePx
        )
        return clampedX to clampedY
    }

    /**
     * Centers the glass pill horizontally in the middle of the screen during Transcribing
     * ("thinking") and completion orb feedback while keeping the exact same vertical height
     * as the tapped floating button so it glides horizontally without jumping up or down.
     */
    fun computeCenteredThinkingPillPosition(
        pillWidthPx: Int,
        pillHeightPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        bubbleY: Int,
        bubbleHeightPx: Int,
        topSafePx: Int,
        bottomSafePx: Int
    ): Pair<Int, Int> {
        val safeW = pillWidthPx.coerceAtLeast(0)
        val safeH = pillHeightPx.coerceAtLeast(0)
        val centeredX = ((screenWidthPx - safeW) / 2).coerceAtLeast(0)
        val bubbleCenterY = bubbleY + (bubbleHeightPx / 2)
        val preferredY = if (bubbleCenterY > 0) {
            bubbleCenterY - (safeH / 2)
        } else {
            (screenHeightPx * 0.44f).toInt() - (safeH / 2)
        }
        val clampedY = clampVerticalY(
            y = preferredY,
            viewHeightPx = safeH,
            screenHeightPx = screenHeightPx,
            topSafePx = topSafePx,
            bottomSafePx = bottomSafePx
        )
        return centeredX to clampedY
    }

    /**
     * Strict visibility predicate for the floating overlay window:
     * - Idle floating button (`BUBBLE`) is visible ONLY when Accessibility is connected AND
     *   a real non-sensitive soft keyboard is actively open onscreen.
     * - Active dictation pill / menu / result feedback remains visible while active.
     */
    fun shouldDisplayOverlayWindow(
        displayMode: OverlayDisplayMode,
        accessibilityConnected: Boolean,
        typingContextActive: Boolean
    ): Boolean = when (displayMode) {
        OverlayDisplayMode.BUBBLE -> accessibilityConnected && typingContextActive
        else -> true
    }

    /**
     * Advances the continuous 0..1 SDF capsule-to-circle processing morph at 60 FPS:
     * - `0.0` = full sleek glass pill (0% processed)
     * - While transcribing (`isDone == false`), smoothly approaches ~0.84 along a natural
     *   ease-out loading curve so the pill visibly contracts from both ends as work runs.
     * - Once transcription completes (`isDone == true`), smoothly finishes the remaining
     *   collapse right into `1.0` (100% mathematically circular 3D glass orb) without snapping.
     */
    fun stepProcessingMorph(
        currentMorph: Float,
        isDone: Boolean,
        elapsedProcessingSec: Float,
        dtSec: Float
    ): Float {
        val cur = currentMorph.coerceIn(0f, 1f)
        val dt = dtSec.coerceIn(0.001f, 0.05f)
        if (!isDone) {
            val t = elapsedProcessingSec.coerceAtLeast(0f)
            val target = 0.84f * (1f - exp(-t / 0.78f))
            val alpha = 1f - exp(-dt / 0.14f)
            val next = cur + (target - cur) * alpha
            return next.coerceIn(cur, 0.86f)
        }
        if (cur >= 0.996f) return 1f
        val remaining = 1f - cur
        val easedStep = remaining * (1f - exp(-dt / 0.085f))
        val minStep = dt * 2.1f
        val next = (cur + maxOf(easedStep, minStep)).coerceAtMost(1f)
        return if (next >= 0.996f) 1f else next
    }
}
