package xyz.damt.eqho.ui.status

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.EqhoCloseIcon
import xyz.damt.eqho.ui.EqhoMoonIcon
import xyz.damt.eqho.ui.EqhoSettingsGearIcon
import xyz.damt.eqho.ui.EqhoSunIcon

/**
 * Geometry and window behavior for [StatusDot] and [StatusPopup].
 * Single source of truth shared between the composables and unit tests.
 */
internal object StatusPopupLayoutSpec {
    val statusDotTouchTarget: Dp = 48.dp
    val statusDotSize: Dp = 10.dp
    val closeButtonTouchTarget: Dp = 48.dp
    val closeIconSize: Dp = 16.dp
    val contentHorizontalPadding: Dp = 16.dp
    val closeButtonTextEndPadding: Dp = 32.dp
    val actionMinHeight: Dp = 48.dp

    val minWidth: Dp = 256.dp
    val maxWidth: Dp = 304.dp
    val cornerRadius: Dp = 12.dp

    val cardShiftLeft: Dp = 64.dp
    val shadowHorizontalInset: Dp = 12.dp
    val shadowBottomInset: Dp = 14.dp
    val darkShadowElevation: Dp = 6.dp
    const val darkShadowAmbientAlpha: Float = 1f
    const val darkShadowSpotAlpha: Float = 1f
    val lightShadowElevation: Dp = 4.dp
    const val lightShadowAmbientAlpha: Float = 0.50f
    const val lightShadowSpotAlpha: Float = 0.65f

    val arrowWidth: Dp = 12.dp
    val arrowHeight: Dp = 6.dp
    val arrowOverlap: Dp = 1.5.dp
    val arrowCanvasHeight: Dp = arrowHeight + arrowOverlap

    val popupOffsetX: Dp = -(cardShiftLeft + shadowHorizontalInset)
    val popupOffsetY: Dp = 50.dp

    val statusDotCenterX: Dp = statusDotSize / 2
    val arrowLeft: Dp = -popupOffsetX + statusDotCenterX - arrowWidth / 2

    val maxTotalWidthWithShadow: Dp = maxWidth + shadowHorizontalInset * 2

    fun popupProperties(): PopupProperties = PopupProperties(
        focusable = true,
        dismissOnBackPress = true,
        dismissOnClickOutside = true
    )
}

/**
 * Shared main header (android redesign spec, section 1):
 * wordmark + status dot on the left, theme + settings circle buttons on the right,
 * and ONE 2 dp full-width gradient line (accentFill -> accentLine) underneath.
 *
 * Motion is rare: the line is completely still while idle; its two blues slide
 * along the bar only when the status becomes READY (after launch/setup or when a
 * dictation ends) and while LISTENING/WORKING. Everything is static when the
 * system animator duration scale is 0 (reduce motion).
 */
@Composable
fun EqhoHeader(
    status: EqhoStatus,
    settingsOpen: Boolean,
    onToggleTheme: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onStatusAction: (() -> Unit)? = null
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val motionAllowed = remember(context) {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) != 0f
    }
    var popupVisible by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(
                    text = "eqho",
                    color = colors.accentLine,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Light,
                    letterSpacing = 0.5.sp
                )
                StatusDot(
                    status = status,
                    motionAllowed = motionAllowed,
                    popupVisible = popupVisible,
                    onTogglePopup = { popupVisible = !popupVisible },
                    onDismissPopup = { popupVisible = false },
                    onAction = onStatusAction
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HeaderCircleButton(
                    contentDescription = "Toggle theme",
                    onClick = onToggleTheme
                ) {
                    if (colors.isDark) {
                        EqhoSunIcon(tint = colors.textMuted, size = 19.dp)
                    } else {
                        EqhoMoonIcon(tint = colors.textMuted, size = 19.dp)
                    }
                }
                HeaderCircleButton(
                    contentDescription = "Settings",
                    onClick = onOpenSettings
                ) {
                    EqhoSettingsGearIcon(
                        tint = if (settingsOpen) colors.accentLine else colors.textMuted,
                        size = 19.dp
                    )
                }
            }
        }
        StatusLine(status = status, motionAllowed = motionAllowed)
    }
}

/** 48 dp touch target wrapping a crisp 40 dp, 1 dp-border circle button (Phosphor icon inside). */
@Composable
internal fun HeaderCircleButton(
    contentDescription: String,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    val colors = LocalEqhoColors.current
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics {
                this.contentDescription = contentDescription
                role = Role.Button
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .border(0.8.dp, colors.border, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
    }
}

/**
 * The 10 dp status dot. Never color alone: each state has its own shape
 * (solid, pulsing halo, ring, hollow, solid red) plus a spoken label.
 * Tapping opens the reason + one action in a small popup.
 */
@Composable
private fun StatusDot(
    status: EqhoStatus,
    motionAllowed: Boolean,
    popupVisible: Boolean,
    onTogglePopup: () -> Unit,
    onDismissPopup: () -> Unit,
    onAction: (() -> Unit)?
) {
    val colors = LocalEqhoColors.current
    val spokenLabel = eqhoStatusAccessibilityLabel(status)

    Box(
        modifier = Modifier
            .size(StatusPopupLayoutSpec.statusDotTouchTarget)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTogglePopup
            )
            .semantics {
                contentDescription = spokenLabel
                role = Role.Button
            },
        contentAlignment = Alignment.CenterStart
    ) {
        when (status) {
            is EqhoStatus.Ready -> SolidDot(accent = colors.accentLine)
            is EqhoStatus.Listening -> ListeningDot(motionAllowed = motionAllowed)
            is EqhoStatus.Working -> WorkingDot(motionAllowed = motionAllowed)
            is EqhoStatus.SetupNeeded -> {
                Box(
                    modifier = Modifier
                        .size(StatusPopupLayoutSpec.statusDotSize)
                        .clip(CircleShape)
                        .border(1.5.dp, colors.textSubtle, CircleShape)
                )
            }
            is EqhoStatus.Problem -> SolidDot(accent = colors.error)
        }

        if (popupVisible) {
            StatusPopup(
                status = status,
                onAction = onAction,
                onDismiss = onDismissPopup
            )
        }
    }
}

/** Solid 10 dp dot in [accent]. */
@Composable
private fun SolidDot(accent: Color) {
    Box(
        modifier = Modifier
            .size(StatusPopupLayoutSpec.statusDotSize)
            .clip(CircleShape)
            .background(accent)
    )
}

/** Solid accent dot with a soft pulsing halo; still rings when reduce-motion is on. */
@Composable
private fun ListeningDot(motionAllowed: Boolean) {
    val colors = LocalEqhoColors.current
    val pulse = if (motionAllowed) {
        rememberInfiniteTransition(label = "listeningHalo").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1300, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "haloPulse"
        ).value
    } else {
        0f
    }
    Box(
        modifier = Modifier
            .size(StatusPopupLayoutSpec.statusDotSize)
            .drawBehind {
                // Halo rings extend past the 10 dp dot bounds (no clipping above).
                val core = size.minDimension / 2f
                if (motionAllowed) {
                    drawCircle(
                        color = colors.accentLine.copy(alpha = 0.30f * (1f - pulse)),
                        radius = core + pulse * 3.dp.toPx()
                    )
                    drawCircle(
                        color = colors.accentLine.copy(alpha = 0.12f * (1f - pulse)),
                        radius = core + pulse * 7.dp.toPx()
                    )
                } else {
                    drawCircle(
                        color = colors.accentLine.copy(alpha = 0.28f),
                        radius = core + 3.dp.toPx()
                    )
                    drawCircle(
                        color = colors.accentLine.copy(alpha = 0.12f),
                        radius = core + 7.dp.toPx()
                    )
                }
                // Solid core drawn last, on top of the halo.
                drawCircle(color = colors.accentLine, radius = core)
            }
    )
}

/** Ring dot, open at the top; may rotate while the app is busy. */
@Composable
private fun WorkingDot(motionAllowed: Boolean) {
    val colors = LocalEqhoColors.current
    val rotation = if (motionAllowed) {
        rememberInfiniteTransition(label = "workingRing").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1100, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "ringRotation"
        ).value
    } else {
        0f
    }
    Canvas(modifier = Modifier.size(StatusPopupLayoutSpec.statusDotSize)) {
        val stroke = 2.dp.toPx()
        val inset = stroke / 2f
        drawArc(
            color = colors.accentLine,
            startAngle = -60f + rotation,
            sweepAngle = 300f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(size.width - stroke, size.height - stroke),
            style = Stroke(width = stroke, cap = StrokeCap.Butt)
        )
    }
}

/** Status popup (arrow up, surfaceTertiary): title + close button, detail text, and optional action. */
@Composable
private fun StatusPopup(
    status: EqhoStatus,
    onAction: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val density = LocalDensity.current
    val popupShape = RoundedCornerShape(StatusPopupLayoutSpec.cornerRadius)
    val actionLabel = when (status) {
        is EqhoStatus.SetupNeeded -> "Finish setup >"
        is EqhoStatus.Problem -> status.actionLabel + " >"
        else -> null
    }

    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset(
            x = with(density) { StatusPopupLayoutSpec.popupOffsetX.roundToPx() },
            y = with(density) { StatusPopupLayoutSpec.popupOffsetY.roundToPx() }
        ),
        onDismissRequest = onDismiss,
        properties = StatusPopupLayoutSpec.popupProperties()
    ) {
        Box {
            Surface(
                color = colors.surfaceTertiary,
                shape = popupShape,
                border = BorderStroke(0.8.dp, colors.border),
                shadowElevation = 0.dp,
                modifier = Modifier
                    .padding(
                        start = StatusPopupLayoutSpec.shadowHorizontalInset,
                        end = StatusPopupLayoutSpec.shadowHorizontalInset,
                        top = StatusPopupLayoutSpec.arrowHeight,
                        bottom = StatusPopupLayoutSpec.shadowBottomInset
                    )
                    .widthIn(
                        min = StatusPopupLayoutSpec.minWidth,
                        max = StatusPopupLayoutSpec.maxWidth
                    )
                    .shadow(
                        elevation = if (colors.isDark) {
                            StatusPopupLayoutSpec.darkShadowElevation
                        } else {
                            StatusPopupLayoutSpec.lightShadowElevation
                        },
                        shape = popupShape,
                        clip = false,
                        ambientColor = Color.Black.copy(
                            alpha = if (colors.isDark) {
                                StatusPopupLayoutSpec.darkShadowAmbientAlpha
                            } else {
                                StatusPopupLayoutSpec.lightShadowAmbientAlpha
                            }
                        ),
                        spotColor = Color.Black.copy(
                            alpha = if (colors.isDark) {
                                StatusPopupLayoutSpec.darkShadowSpotAlpha
                            } else {
                                StatusPopupLayoutSpec.lightShadowSpotAlpha
                            }
                        )
                    )
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = StatusPopupLayoutSpec.contentHorizontalPadding,
                                top = 14.dp,
                                end = StatusPopupLayoutSpec.contentHorizontalPadding,
                                bottom = if (actionLabel != null && onAction != null) 6.dp else 14.dp
                            )
                    ) {
                        Text(
                            text = eqhoStatusPopupTitle(status),
                            color = colors.text,
                            fontSize = 16.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = StatusPopupLayoutSpec.closeButtonTextEndPadding)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = eqhoStatusPopupDetail(status),
                            color = colors.textMuted,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = StatusPopupLayoutSpec.closeButtonTextEndPadding)
                        )
                        if (actionLabel != null && onAction != null) {
                            Text(
                                text = actionLabel,
                                color = colors.accentLine,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .heightIn(min = StatusPopupLayoutSpec.actionMinHeight)
                                    .clickable(role = Role.Button) {
                                        onDismiss()
                                        onAction()
                                    }
                                    .wrapContentHeight(Alignment.CenterVertically)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(StatusPopupLayoutSpec.closeButtonTouchTarget)
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss)
                            .semantics {
                                contentDescription = "Close"
                                role = Role.Button
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        EqhoCloseIcon(
                            tint = colors.textMuted,
                            size = StatusPopupLayoutSpec.closeIconSize
                        )
                    }
                }
            }

            // Upward pointer arrow aligned with the 10 dp status dot center; its fill extends
            // 1.5 dp into the card top to cover the 1 dp card top border beneath the arrow,
            // while only the two angled upper sides are stroked.
            Canvas(
                modifier = Modifier
                    .offset(x = StatusPopupLayoutSpec.arrowLeft, y = 0.dp)
                    .size(
                        width = StatusPopupLayoutSpec.arrowWidth,
                        height = StatusPopupLayoutSpec.arrowCanvasHeight
                    )
            ) {
                val w = size.width
                val h = size.height
                val arrowH = StatusPopupLayoutSpec.arrowHeight.toPx()
                val strokePx = 1.dp.toPx()
                val halfStroke = strokePx / 2f

                val fillPath = Path().apply {
                    moveTo(w / 2f, halfStroke)
                    lineTo(w, arrowH + halfStroke)
                    lineTo(w, h)
                    lineTo(0f, h)
                    lineTo(0f, arrowH + halfStroke)
                    close()
                }
                drawPath(path = fillPath, color = colors.surfaceTertiary)

                val strokePath = Path().apply {
                    moveTo(0f, arrowH + halfStroke)
                    lineTo(w / 2f, halfStroke)
                    lineTo(w, arrowH + halfStroke)
                }
                drawPath(
                    path = strokePath,
                    color = colors.border,
                    style = Stroke(
                        width = strokePx,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }
    }
}

/**
 * The 2 dp full-width line. ONE gradient from accentFill to accentLine,
 * left to right; the same two blues slide along the bar while listening or
 * in the one-shot "became ready" moment. No other color is ever added
 * (except borderSubtle for the unfilled part and error for problems).
 */
@Composable
private fun StatusLine(status: EqhoStatus, motionAllowed: Boolean) {
    val colors = LocalEqhoColors.current

    // One slow slide of the line colors when the status becomes READY after
    // launch/setup and when a dictation ends. Never loops while idle.
    val slide = remember { Animatable(1f) }
    var previousStatus by remember { mutableStateOf<EqhoStatus?>(null) }
    LaunchedEffect(status, motionAllowed) {
        val previous = previousStatus
        previousStatus = status
        val becameReady = status is EqhoStatus.Ready &&
            (previous == null || previous !is EqhoStatus.Ready)
        if (becameReady && motionAllowed) {
            slide.snapTo(1f)
            slide.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 900, easing = FastOutSlowInEasing)
            )
        }
    }

    val listenPhase = if (motionAllowed && status is EqhoStatus.Listening) {
        rememberInfiniteTransition(label = "listeningLine").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "listenLinePhase"
        ).value
    } else {
        0f
    }

    val workingPhase = if (motionAllowed && status is EqhoStatus.Working) {
        rememberInfiniteTransition(label = "workingLine").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1300, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "workingLinePhase"
        ).value
    } else {
        0f
    }

    Canvas(modifier = Modifier.fillMaxWidth().height(2.dp)) {
        val w = size.width
        val h = size.height
        when (status) {
            is EqhoStatus.Ready -> {
                val offsetPx = slide.value * w
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(colors.accentFill, colors.accentLine),
                        start = Offset(offsetPx - w, 0f),
                        end = Offset(offsetPx, 0f),
                        tileMode = TileMode.Repeated
                    )
                )
            }

            is EqhoStatus.Listening -> {
                val offsetPx = listenPhase * w
                drawRect(
                    brush = Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to colors.accentLine,
                            0.5f to colors.accentFill,
                            1f to colors.accentLine
                        ),
                        start = Offset(offsetPx - w, 0f),
                        end = Offset(offsetPx, 0f),
                        tileMode = TileMode.Repeated
                    )
                )
            }

            is EqhoStatus.Working -> {
                drawRect(color = colors.borderSubtle)
                if (status.progress != null) {
                    val frac = status.progress
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(colors.accentFill, colors.accentLine),
                            start = Offset.Zero,
                            end = Offset(w * frac, 0f)
                        ),
                        size = Size(w * frac, h)
                    )
                } else {
                    val bandWidth = w * 0.3f
                    val x = workingPhase * (w + bandWidth) - bandWidth
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(colors.accentFill, colors.accentLine),
                            start = Offset(x, 0f),
                            end = Offset(x + bandWidth, 0f)
                        ),
                        topLeft = Offset(x, 0f),
                        size = Size(bandWidth, h)
                    )
                }
            }

            is EqhoStatus.SetupNeeded -> {
                drawRect(color = colors.borderSubtle)
                val frac = (status.stepsDone.toFloat() / status.stepsTotal.toFloat())
                    .coerceIn(0f, 1f)
                if (frac > 0f) {
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(colors.accentFill, colors.accentLine),
                            start = Offset.Zero,
                            end = Offset(w * frac, 0f)
                        ),
                        size = Size(w * frac, h)
                    )
                }
            }

            is EqhoStatus.Problem -> {
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            colors.error.copy(alpha = 0.6f),
                            colors.error.copy(alpha = 0.15f)
                        ),
                        start = Offset.Zero,
                        end = Offset(w, 0f)
                    )
                )
            }
        }
    }
}
