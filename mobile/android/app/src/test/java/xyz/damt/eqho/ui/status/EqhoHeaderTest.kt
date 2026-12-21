package xyz.damt.eqho.ui.status

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [StatusPopupLayoutSpec]: touch targets, 360 dp phone fit,
 * pointer-arrow alignment with the 10 dp status dot, dismissal properties,
 * and subtle shadow bounds.
 */
class EqhoHeaderTest {

    @Test
    fun statusDotAndPopupCloseButtonHave48DpTouchTargets() {
        assertEquals(48.dp, StatusPopupLayoutSpec.statusDotTouchTarget)
        assertEquals(48.dp, StatusPopupLayoutSpec.closeButtonTouchTarget)
        assertEquals(48.dp, StatusPopupLayoutSpec.actionMinHeight)
        assertEquals(
            StatusPopupLayoutSpec.closeButtonTouchTarget,
            StatusPopupLayoutSpec.contentHorizontalPadding +
                StatusPopupLayoutSpec.closeButtonTextEndPadding
        )
    }

    @Test
    fun popupWidthRangePlusShadowMarginsFitsInside360DpPhone() {
        assertEquals(256.dp, StatusPopupLayoutSpec.minWidth)
        assertEquals(304.dp, StatusPopupLayoutSpec.maxWidth)
        assertTrue(StatusPopupLayoutSpec.minWidth < StatusPopupLayoutSpec.maxWidth)
        assertEquals(12.dp, StatusPopupLayoutSpec.shadowHorizontalInset)
        assertEquals(14.dp, StatusPopupLayoutSpec.shadowBottomInset)

        val maxPopupWidth =
            StatusPopupLayoutSpec.maxWidth + StatusPopupLayoutSpec.shadowHorizontalInset * 2
        assertEquals(StatusPopupLayoutSpec.maxTotalWidthWithShadow, maxPopupWidth)
        assertTrue(maxPopupWidth <= 360.dp)
    }

    @Test
    fun pointerArrowCenterAlignsExactlyWithStatusDotCenter() {
        assertEquals(10.dp, StatusPopupLayoutSpec.statusDotSize)
        val dotCenter = StatusPopupLayoutSpec.statusDotSize / 2
        assertEquals(5.dp, dotCenter)
        assertEquals(dotCenter, StatusPopupLayoutSpec.statusDotCenterX)
        assertEquals((-76).dp, StatusPopupLayoutSpec.popupOffsetX)
        assertEquals(50.dp, StatusPopupLayoutSpec.popupOffsetY)
        assertEquals(75.dp, StatusPopupLayoutSpec.arrowLeft)
        assertEquals(12.dp, StatusPopupLayoutSpec.arrowWidth)
        assertEquals(6.dp, StatusPopupLayoutSpec.arrowHeight)
        assertEquals(7.5.dp, StatusPopupLayoutSpec.arrowCanvasHeight)

        val arrowCenterInDotCoords =
            StatusPopupLayoutSpec.popupOffsetX +
                StatusPopupLayoutSpec.arrowLeft +
                StatusPopupLayoutSpec.arrowWidth / 2
        assertEquals(dotCenter.value, arrowCenterInDotCoords.value, 0.0001f)

        // Arrow stays inside the flat top edge of the card (past the top-left rounded corner).
        val flatTopStart =
            StatusPopupLayoutSpec.shadowHorizontalInset + StatusPopupLayoutSpec.cornerRadius
        val flatTopEnd =
            StatusPopupLayoutSpec.shadowHorizontalInset +
                StatusPopupLayoutSpec.minWidth -
                StatusPopupLayoutSpec.cornerRadius
        assertTrue(StatusPopupLayoutSpec.arrowLeft >= flatTopStart)
        assertTrue(StatusPopupLayoutSpec.arrowLeft + StatusPopupLayoutSpec.arrowWidth <= flatTopEnd)

        // Arrow fill extends past the 1 dp card top border so no border line shows beneath it.
        assertTrue(StatusPopupLayoutSpec.arrowOverlap > 1.dp)
    }

    @Test
    fun popupPropertiesEnableFocusBackAndOutsideDismissal() {
        val properties = StatusPopupLayoutSpec.popupProperties()
        assertTrue(properties.focusable)
        assertTrue(properties.dismissOnBackPress)
        assertTrue(properties.dismissOnClickOutside)
    }

    @Test
    fun subtleShadowElevationIsPositiveAndBounded() {
        assertEquals(6.dp, StatusPopupLayoutSpec.darkShadowElevation)
        assertTrue(StatusPopupLayoutSpec.darkShadowElevation > 0.dp)
        assertTrue(StatusPopupLayoutSpec.darkShadowElevation <= 8.dp)

        assertEquals(4.dp, StatusPopupLayoutSpec.lightShadowElevation)
        assertTrue(StatusPopupLayoutSpec.lightShadowElevation > 0.dp)
        assertTrue(StatusPopupLayoutSpec.lightShadowElevation <= 8.dp)

        assertEquals(1f, StatusPopupLayoutSpec.darkShadowAmbientAlpha, 0.0001f)
        assertEquals(1f, StatusPopupLayoutSpec.darkShadowSpotAlpha, 0.0001f)
        assertEquals(0.50f, StatusPopupLayoutSpec.lightShadowAmbientAlpha, 0.0001f)
        assertEquals(0.65f, StatusPopupLayoutSpec.lightShadowSpotAlpha, 0.0001f)
    }
}
