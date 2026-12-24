package xyz.damt.eqho.overlay

enum class OverlayDisplayMode {
    BUBBLE,
    MENU,
    EXPANDED_PILL,
    RESULT_TOAST
}

object OverlaySnapMath {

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
}
