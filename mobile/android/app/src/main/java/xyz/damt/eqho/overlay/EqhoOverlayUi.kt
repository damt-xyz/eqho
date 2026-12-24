package xyz.damt.eqho.overlay

import android.graphics.Bitmap
import android.view.MotionEvent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.ffi.MobilePillRenderer
import xyz.damt.eqho.ime.DictationUiState
import xyz.damt.eqho.ime.SetupRequirement
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.EqhoBrandMark
import xyz.damt.eqho.ui.EqhoCancelIcon
import xyz.damt.eqho.ui.EqhoCheckIcon
import xyz.damt.eqho.ui.EqhoHaptics
import java.nio.ByteBuffer
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun EqhoOverlayUi(
    displayMode: OverlayDisplayMode,
    uiState: DictationUiState,
    settings: EqhoSettings,
    bubbleOnLeftEdge: Boolean = false,
    lastResultText: String,
    lastInsertWasDirect: Boolean = false,
    isAutoInsertConnected: Boolean = false,
    onBubbleTap: () -> Unit,
    onBubbleLongPress: () -> Unit,
    onBubbleDragBy: (dxPx: Int, dyPx: Int) -> Unit,
    onBubbleDragEnd: () -> Unit,
    onPillDragBy: (dxPx: Int, dyPx: Int) -> Unit = { _, _ -> },
    onStopAndCopy: () -> Unit,
    onCancelDictation: () -> Unit,
    onRetryDictation: () -> Unit,
    onOpenEqho: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenUpgrade: () -> Unit = onOpenEqho,
    onHideBubble: () -> Unit,
    onDismissMenu: () -> Unit,
    onDismissResultToast: () -> Unit
) {
    when (displayMode) {
        OverlayDisplayMode.BUBBLE -> FloatingEqhoTile(
            hapticsEnabled = settings.hapticsEnabled,
            onTap = onBubbleTap,
            onLongPress = onBubbleLongPress,
            onDragBy = onBubbleDragBy,
            onDragEnd = onBubbleDragEnd
        )

        OverlayDisplayMode.MENU -> FloatingBubbleMenu(
            onDictateNow = onBubbleTap,
            onOpenEqho = onOpenEqho,
            onHideBubble = onHideBubble,
            onCloseMenu = onDismissMenu
        )

        OverlayDisplayMode.EXPANDED_PILL -> CompactFloatingDictationPill(
            uiState = uiState,
            hapticsEnabled = settings.hapticsEnabled,
            bubbleOnLeftEdge = bubbleOnLeftEdge,
            onDragBy = onPillDragBy,
            onProceedTranscribe = onStopAndCopy,
            onCancelDictation = onCancelDictation,
            onRetry = onRetryDictation,
            onOpenEqho = onOpenEqho,
            onOpenModels = onOpenModels,
            onOpenUpgrade = onOpenUpgrade
        )

        OverlayDisplayMode.RESULT_TOAST -> CompactResultPill(
            insertedDirectly = lastInsertWasDirect,
            hapticsEnabled = settings.hapticsEnabled,
            onDragBy = onPillDragBy,
            onDismiss = onDismissResultToast
        )
    }
}

/**
 * Shared raw-coordinate touch helper for floating overlay windows (bubble & active pill).
 * Supports crisp tap, smooth unconstrained drag, and optional long-press without fighting
 * WindowManager coordinate updates.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.floatingDragTapGesture(
    hapticsEnabled: Boolean,
    onTap: (() -> Unit)? = null,
    onDragBy: (dxPx: Int, dyPx: Int) -> Unit,
    onDragEnd: () -> Unit = {},
    onLongPress: (() -> Unit)? = null
): Modifier {
    val context = LocalContext.current
    val viewConfig = LocalViewConfiguration.current
    val scope = rememberCoroutineScope()

    val latestOnTap by rememberUpdatedState(onTap)
    val latestOnLongPress by rememberUpdatedState(onLongPress)
    val latestOnDragBy by rememberUpdatedState(onDragBy)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)
    val latestHaptics by rememberUpdatedState(hapticsEnabled)

    var downRawX by remember { mutableFloatStateOf(0f) }
    var downRawY by remember { mutableFloatStateOf(0f) }
    var lastRawX by remember { mutableFloatStateOf(0f) }
    var lastRawY by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    var longPressed by remember { mutableStateOf(false) }
    var longPressJob by remember { mutableStateOf<Job?>(null) }

    return this.pointerInteropFilter { event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                isDragging = false
                longPressed = false
                longPressJob?.cancel()
                if (latestOnLongPress != null) {
                    longPressJob = scope.launch {
                        delay(viewConfig.longPressTimeoutMillis)
                        if (!isDragging) {
                            longPressed = true
                            EqhoHaptics.perform(context, latestHaptics, EqhoHaptics.Pattern.HEAVY)
                            latestOnLongPress?.invoke()
                        }
                    }
                }
                true
            }

            MotionEvent.ACTION_MOVE -> {
                val totalDist = hypot(event.rawX - downRawX, event.rawY - downRawY)
                if (!isDragging && !longPressed && totalDist > viewConfig.touchSlop) {
                    isDragging = true
                    longPressJob?.cancel()
                }
                if (isDragging) {
                    val dx = (event.rawX - lastRawX).roundToInt()
                    val dy = (event.rawY - lastRawY).roundToInt()
                    if (dx != 0 || dy != 0) {
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                        latestOnDragBy(dx, dy)
                    }
                }
                true
            }

            MotionEvent.ACTION_UP -> {
                longPressJob?.cancel()
                longPressJob = null
                if (isDragging) {
                    isDragging = false
                    latestOnDragEnd()
                } else if (!longPressed && latestOnTap != null) {
                    EqhoHaptics.perform(context, latestHaptics, EqhoHaptics.Pattern.CLICK)
                    latestOnTap?.invoke()
                }
                true
            }

            MotionEvent.ACTION_CANCEL -> {
                longPressJob?.cancel()
                longPressJob = null
                if (isDragging) {
                    isDragging = false
                    latestOnDragEnd()
                }
                true
            }

            else -> false
        }
    }
}

/**
 * Keyboard-only floating Eqho tile carrying the centered official Eqho brand mark.
 * Generous 52dp touch square with 29dp (+20%) logo mark and high-contrast pure black (Dark UI)
 * or pure white (Light UI) surface so it pops cleanly over any chat app.
 */
@Composable
private fun FloatingEqhoTile(
    hapticsEnabled: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDragBy: (dxPx: Int, dyPx: Int) -> Unit,
    onDragEnd: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val tileShape = RoundedCornerShape(15.dp)
    val tileBg = if (colors.isDark) Color(0xFF06070A) else Color(0xFFFFFFFF)
    val tileBorder = if (colors.isDark) Color(0xFF343742) else Color(0xFFCED4E0)

    Surface(
        modifier = Modifier
            .padding(4.dp)
            .size(52.dp)
            .border(1.dp, tileBorder, tileShape)
            .floatingDragTapGesture(
                hapticsEnabled = hapticsEnabled,
                onTap = onTap,
                onLongPress = onLongPress,
                onDragBy = onDragBy,
                onDragEnd = onDragEnd
            ),
        shape = tileShape,
        color = tileBg,
        shadowElevation = 8.dp
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            EqhoBrandMark(
                modifier = Modifier.size(29.dp),
                contentDescription = "Dictate with Eqho"
            )
        }
    }
}

@Composable
private fun FloatingBubbleMenu(
    onDictateNow: () -> Unit,
    onOpenEqho: () -> Unit,
    onHideBubble: () -> Unit,
    onCloseMenu: () -> Unit
) {
    val colors = LocalEqhoColors.current

    Surface(
        modifier = Modifier
            .padding(4.dp)
            .width(178.dp)
            .border(1.dp, colors.border, RoundedCornerShape(10.dp)),
        shape = RoundedCornerShape(10.dp),
        color = colors.surface,
        shadowElevation = 8.dp
    ) {
        Column(modifier = Modifier.padding(6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    EqhoBrandMark(modifier = Modifier.size(13.dp), contentDescription = null)
                    Text(
                        text = "EQHO",
                        color = colors.textMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.7.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onCloseMenu),
                    contentAlignment = Alignment.Center
                ) {
                    EqhoCancelIcon(tint = colors.textMuted, modifier = Modifier.size(10.dp))
                }
            }

            HorizontalDivider(thickness = 1.dp, color = colors.borderSubtle)
            Spacer(modifier = Modifier.height(3.dp))

            MenuActionItem(label = "Dictate", textColor = colors.accentLine, onClick = onDictateNow)
            MenuActionItem(label = "Open Eqho", textColor = colors.text, onClick = onOpenEqho)
            MenuActionItem(label = "Hide", textColor = colors.textMuted, onClick = onHideBubble)
        }
    }
}

@Composable
private fun MenuActionItem(
    label: String,
    textColor: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

/**
 * Compact edge-anchored Desktop `pillfx.rs` floating pill (94dp x 60dp SDF frame -> ~47dp visible
 * glass height, matching the 48dp circle buttons and 1/3 shorter than v0.1.12):
 * - Listening: expands inward from the tapped floating button so the Checkmark (`✓`) sits directly
 *   underneath the user's thumb (mirrors cleanly when docked to the left edge).
 * - Transcribing / Loading: X & ✓ collapse away and the iridescent pill gently shrinks toward a
 *   circle while analyzing speech.
 */
@Composable
private fun CompactFloatingDictationPill(
    uiState: DictationUiState,
    hapticsEnabled: Boolean,
    bubbleOnLeftEdge: Boolean,
    onDragBy: (dxPx: Int, dyPx: Int) -> Unit,
    onProceedTranscribe: () -> Unit,
    onCancelDictation: () -> Unit,
    onRetry: () -> Unit,
    onOpenEqho: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenUpgrade: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val actionBg = if (colors.isDark) Color(0xF506070A) else Color(0xFAFFFFFF)
    val actionBorder = if (colors.isDark) Color(0xFF343742) else Color(0xFFCED4E0)

    when (uiState) {
        is DictationUiState.Listening -> {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val pillBlock: @Composable () -> Unit = {
                    Box(
                        modifier = Modifier.floatingDragTapGesture(
                            hapticsEnabled = hapticsEnabled,
                            onTap = null,
                            onDragBy = onDragBy
                        )
                    ) {
                        DesktopIridescentWavePill(
                            bars = uiState.waveformBars,
                            level = uiState.level,
                            isDark = colors.isDark,
                            isTranscribing = false,
                            pillWidth = 94.dp,
                            pillHeight = 60.dp
                        )
                    }
                }

                val cancelCircle: @Composable () -> Unit = {
                    PillSideActionCircle(
                        background = actionBg,
                        borderColor = actionBorder,
                        visualSize = 48.dp,
                        touchSize = 50.dp,
                        onClick = {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.CLICK)
                            onCancelDictation()
                        }
                    ) {
                        EqhoCancelIcon(
                            tint = if (colors.isDark) Color(0xFFD0D5E0) else Color(0xFF4B4F58),
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                val checkCircle: @Composable () -> Unit = {
                    PillSideActionCircle(
                        background = actionBg,
                        borderColor = actionBorder,
                        visualSize = 48.dp,
                        touchSize = 50.dp,
                        onClick = {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.CONFIRM)
                            onProceedTranscribe()
                        }
                    ) {
                        EqhoCheckIcon(
                            tint = colors.accentLine,
                            size = 21.dp
                        )
                    }
                }

                // Anchor Checkmark directly over the tapped floating button edge
                if (bubbleOnLeftEdge) {
                    checkCircle()
                    cancelCircle()
                    pillBlock()
                } else {
                    pillBlock()
                    cancelCircle()
                    checkCircle()
                }
            }
        }

        is DictationUiState.LoadingModel,
        is DictationUiState.Transcribing -> {
            // Pure iridescent pill gently shrinking inward while analyzing speech
            var startedShrink by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                startedShrink = true
            }
            val shrinkScaleX by animateFloatAsState(
                targetValue = if (startedShrink) 0.68f else 1.0f,
                animationSpec = tween(durationMillis = 1050, easing = FastOutSlowInEasing),
                label = "transcribingPillShrinkX"
            )
            Box(
                modifier = Modifier
                    .floatingDragTapGesture(
                        hapticsEnabled = hapticsEnabled,
                        onTap = null,
                        onLongPress = onCancelDictation,
                        onDragBy = onDragBy
                    )
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                DesktopIridescentWavePill(
                    bars = emptyList(),
                    level = 0.36f,
                    isDark = colors.isDark,
                    isTranscribing = true,
                    pillWidth = 94.dp,
                    pillHeight = 60.dp,
                    modifier = Modifier.graphicsLayer {
                        scaleX = shrinkScaleX
                        transformOrigin = TransformOrigin(if (bubbleOnLeftEdge) 0f else 1f, 0.5f)
                    }
                )
            }
        }

        is DictationUiState.NeedsSetup -> {
            val (label, tapAction) = when (uiState.reason) {
                SetupRequirement.MODEL_MISSING -> "Download model" to onOpenModels
                SetupRequirement.MIC_PERMISSION -> "Allow mic" to onOpenEqho
                SetupRequirement.WEEKLY_QUOTA_REACHED -> "60m limit · Unlock" to onOpenUpgrade
            }
            CompactStatusActionPill(
                dotColor = colors.warning,
                label = label,
                hapticsEnabled = hapticsEnabled,
                onDragBy = onDragBy,
                onTap = tapAction,
                onClose = onCancelDictation
            )
        }

        is DictationUiState.Error -> {
            CompactStatusActionPill(
                dotColor = colors.error,
                label = "Retry",
                hapticsEnabled = hapticsEnabled,
                onDragBy = onDragBy,
                onTap = onRetry,
                onClose = onCancelDictation
            )
        }

        else -> {
            Box(
                modifier = Modifier
                    .floatingDragTapGesture(
                        hapticsEnabled = hapticsEnabled,
                        onTap = onRetry,
                        onLongPress = onCancelDictation,
                        onDragBy = onDragBy
                    )
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                DesktopIridescentWavePill(
                    bars = emptyList(),
                    level = 0.22f,
                    isDark = colors.isDark,
                    isTranscribing = true,
                    pillWidth = 94.dp,
                    pillHeight = 60.dp
                )
            }
        }
    }
}

@Composable
internal fun PillSideActionCircle(
    background: Color,
    borderColor: Color,
    visualSize: Dp = 36.dp,
    touchSize: Dp = 44.dp,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(touchSize)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .size(visualSize)
                .border(1.dp, borderColor, CircleShape),
            shape = CircleShape,
            color = background,
            shadowElevation = 4.dp
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                icon()
            }
        }
    }
}

/**
 * Seamless completion orb/pill rendered directly by the exact Desktop `pillfx` glass shader
 * (zero flat grey result box, zero green checkmark, zero green dot).
 *
 * - Direct insert: completes the analyzing shrink into a true 1:1 iridescent 3D glass circle
 *   (60dp x 60dp SDF frame -> ~48dp glowing orb) with a crisp checkmark centered on top.
 * - Clipboard fallback: compact iridescent glass pill with crisp checkmark + "Copied".
 */
@Composable
private fun CompactResultPill(
    insertedDirectly: Boolean,
    hapticsEnabled: Boolean,
    onDragBy: (dxPx: Int, dyPx: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalEqhoColors.current
    var morphed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        morphed = true
    }

    val targetWidth = if (insertedDirectly) 60.dp else 126.dp
    val targetHeight = if (insertedDirectly) 60.dp else 52.dp
    val morphScaleX by animateFloatAsState(
        targetValue = if (morphed) 1f else if (insertedDirectly) 1.18f else 1.08f,
        animationSpec = tween(durationMillis = 190, easing = FastOutSlowInEasing),
        label = "resultPillMorphScaleX"
    )
    val contentAlpha by animateFloatAsState(
        targetValue = if (morphed) 1f else 0f,
        animationSpec = tween(durationMillis = 170),
        label = "resultPillIconAlpha"
    )
    val fgTint = if (colors.isDark) Color.White else Color(0xFF0A2454)

    Box(
        modifier = Modifier
            .floatingDragTapGesture(
                hapticsEnabled = hapticsEnabled,
                onTap = onDismiss,
                onDragBy = onDragBy
            )
            .padding(horizontal = 4.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        DesktopIridescentWavePill(
            bars = emptyList(),
            level = 0.28f,
            isDark = colors.isDark,
            isTranscribing = true,
            pillWidth = targetWidth,
            pillHeight = targetHeight,
            modifier = Modifier.graphicsLayer { scaleX = morphScaleX }
        )
        if (insertedDirectly) {
            EqhoCheckIcon(
                tint = fgTint,
                size = 21.dp,
                modifier = Modifier.alpha(contentAlpha)
            )
        } else {
            Row(
                modifier = Modifier
                    .alpha(contentAlpha)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                EqhoCheckIcon(
                    tint = fgTint,
                    size = 15.dp
                )
                Text(
                    text = "Copied",
                    color = fgTint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun CompactStatusActionPill(
    dotColor: Color,
    label: String,
    hapticsEnabled: Boolean,
    onDragBy: (dxPx: Int, dyPx: Int) -> Unit,
    onTap: () -> Unit,
    onClose: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val capsuleShape = RoundedCornerShape(999.dp)

    Box(
        modifier = Modifier
            .floatingDragTapGesture(
                hapticsEnabled = hapticsEnabled,
                onTap = onTap,
                onLongPress = onClose,
                onDragBy = onDragBy
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .height(28.dp)
                .widthIn(min = 120.dp, max = 210.dp)
                .border(1.dp, colors.border, capsuleShape),
            shape = capsuleShape,
            color = colors.surface,
            shadowElevation = 6.dp
        ) {
            Row(
                modifier = Modifier.padding(start = 10.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = label,
                    color = colors.text,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    EqhoCancelIcon(tint = colors.textMuted, modifier = Modifier.size(9.dp))
                }
            }
        }
    }
}

/**
 * Exact, zero-drift Desktop Eqho iridescent pill rendered directly by Rust `eqho_core::pillfx`
 * (`MobilePillRenderer` -> `render_premul_rgba` + `VoiceFollower`) into a double-buffered
 * premultiplied `Bitmap.Config.ARGB_8888` at 60 FPS.
 *
 * Uses Desktop's exact pixel geometry (`280 x 51` native SDF buffer -> `5.49:1` aspect ratio),
 * real 3-channel RGB chromatic dispersion Gaussians, 3D normal specular sheen, lower internal
 * Fresnel rim, and filmic tone mapping.
 */
@Composable
internal fun DesktopIridescentWavePill(
    bars: List<Float>,
    isDark: Boolean,
    level: Float = 0.35f,
    isTranscribing: Boolean = false,
    pillWidth: Dp = 130.dp,
    pillHeight: Dp = 38.dp,
    modifier: Modifier = Modifier
) {
    // Aspect-matched native SDF pixel buffer down to 1:1 (true iridescent 3D glass circle orb!).
    // 94dp x 60dp -> 107 x 68 = 7.3k px (~0.4 ms on ARM64); 60dp x 60dp -> 68 x 68 = 4.6k px.
    val bufH = 68
    val bufW = remember(pillWidth, pillHeight) {
        val ratio = (pillWidth.value / pillHeight.value.coerceAtLeast(1f)).coerceIn(1.0f, 8.0f)
        (bufH * ratio).roundToInt().coerceIn(68, 360)
    }

    val liveLoud = remember(bars, level, isTranscribing) {
        if (isTranscribing) {
            0.35f
        } else if (bars.isEmpty()) {
            level.coerceIn(0.18f, 1.0f)
        } else {
            val tail = bars.takeLast(6)
            val avg = tail.sum() / tail.size.toFloat()
            val peak = tail.maxOrNull() ?: level
            (avg * 0.45f + peak * 0.55f).coerceIn(0.18f, 1.0f)
        }
    }

    val latestLoud by rememberUpdatedState(liveLoud)
    val latestIsDark by rememberUpdatedState(isDark)
    val latestIsTranscribing by rememberUpdatedState(isTranscribing)

    val renderer = remember {
        runCatching { MobilePillRenderer() }.getOrNull()
    }
    val bitmaps = remember(bufW, bufH) {
        Array(2) { Bitmap.createBitmap(bufW, bufH, Bitmap.Config.ARGB_8888) }
    }
    var activeImage by remember(bufW, bufH) { mutableStateOf<ImageBitmap?>(null) }

    DisposableEffect(renderer) {
        onDispose {
            runCatching { renderer?.close() }
        }
    }

    LaunchedEffect(renderer, bufW, bufH) {
        val nativeRenderer = renderer ?: return@LaunchedEffect
        var bufferIdx = 0
        var startNanos = 0L
        var lastNanos = 0L

        while (isActive) {
            withFrameNanos { frameNanos ->
                if (startNanos == 0L) {
                    startNanos = frameNanos
                    lastNanos = frameNanos
                }
                val elapsedS = ((frameNanos - startNanos) / 1_000_000_000.0).toFloat()
                val dtS = (((frameNanos - lastNanos) / 1_000_000_000.0).toFloat()).coerceIn(0.001f, 0.05f)
                lastNanos = frameNanos

                val light = if (latestIsDark) 0.0f else 1.0f
                val transcribing = latestIsTranscribing
                val loud = latestLoud
                if (!transcribing) {
                    nativeRenderer.feedVoice(loud = loud, tone = 0.52f)
                }
                val rgbaBytes = nativeRenderer.renderRgba(
                    width = bufW.toUInt(),
                    height = bufH.toUInt(),
                    timeS = elapsedS + 1.2f,
                    dtS = dtS,
                    level = if (transcribing) 0.34f else loud,
                    light = light,
                    opacity = 0.96f,
                    useVoiceCurves = !transcribing
                )
                if (rgbaBytes.size == bufW * bufH * 4) {
                    val target = bitmaps[bufferIdx]
                    target.copyPixelsFromBuffer(ByteBuffer.wrap(rgbaBytes))
                    activeImage = target.asImageBitmap()
                    bufferIdx = (bufferIdx + 1) and 1
                }
            }
        }
    }

    val bmp = activeImage
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            filterQuality = FilterQuality.Medium,
            modifier = modifier
                .width(pillWidth)
                .height(pillHeight)
        )
    } else {
        // First-frame / headless fallback placeholder with exact pill footprint
        Box(
            modifier = modifier
                .width(pillWidth)
                .height(pillHeight)
        )
    }
}
