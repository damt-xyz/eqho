package xyz.damt.eqho.ui.onboarding

import xyz.damt.eqho.i18n.tr
import android.provider.Settings
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.isActive
import xyz.damt.eqho.overlay.DesktopIridescentWavePill
import xyz.damt.eqho.theme.EqhoColors
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.EqhoBrandMark
import xyz.damt.eqho.ui.EqhoCancelIcon
import xyz.damt.eqho.ui.EqhoCheckIcon
import xyz.damt.eqho.ui.PhIcon
import xyz.damt.eqho.ui.PhosphorGlyph
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// ---------------------------------------------------------------------------------------------
// Timelines: pure functions of the loop time (ms). One master clock drives every element, so the
// motion stays in step and calm. Kept free of Compose so they can be unit tested.
// ---------------------------------------------------------------------------------------------

internal val DEMO_PHRASE: String get() = tr("Running ten minutes late, start without me.")
internal val PAGE2_DEMO_PHRASE: String get() = tr("Can we move our call to three today?")
internal val PAGE3_DEMO_PHRASE: String get() = tr("The keys are under the blue flower pot.")

/** Page 1 step captions. Each entry is one sentence, shown as its own line. */
internal val PAGE1_CAPTIONS: List<List<String>> get() = listOf(
    listOf(tr("Tap the Eqho button above your keyboard.")),
    listOf(tr("Speak, and your words appear as you talk.")),
    listOf(tr("Tap the check."), tr("The text is inserted."))
)

/** Page 2 step captions. Each entry is one sentence, shown as its own line. */
internal val PAGE2_CAPTIONS: List<List<String>> get() = listOf(
    listOf(tr("Tap the talk button in the top row.")),
    listOf(tr("Talk, and your words appear as you speak.")),
    listOf(tr("Tap the blue button, and you are done."))
)

/** Page 3 step captions. Each entry is one sentence, shown as its own line. */
internal val PAGE3_CAPTIONS: List<List<String>> get() = listOf(
    listOf(tr("Hold a voice note in your chat app.")),
    listOf(tr("Tap Share and choose Eqho.")),
    listOf(tr("Read it instead of listening."), tr("Recordings on your phone work too."))
)

/** Number of trailing characters still shown as "live" (blue) while speaking. */
private const val LIVE_TAIL_CHARS = 22

internal const val PAGE1_CYCLE_MS = 10_000L

/** Reduce-motion still: storyboard frame 5 (text inserted, button back to its small size). */
internal const val PAGE1_STILL_MS = 8_700L

internal const val PAGE2_CYCLE_MS = 9_000L

/** Reduce-motion still: text inserted, keys back, Eqho key visible. */
internal const val PAGE2_STILL_MS = 7_000L

internal const val PAGE3_CYCLE_MS = 10_500L

/** Reduce-motion still: the voice note is text in Eqho, above the chat it came from. */
internal const val PAGE3_STILL_MS = 9_000L

/** Smoothstep from 0 at [start] to 1 at [end]. */
internal fun ease(t: Long, start: Long, end: Long): Float {
    if (t <= start) return 0f
    if (t >= end) return 1f
    val x = (t - start).toFloat() / (end - start).toFloat()
    return x * x * (3f - 2f * x)
}

/** Fades in over [inStart]..[inEnd] and out over [outStart]..[outEnd]. */
internal fun window(t: Long, inStart: Long, inEnd: Long, outStart: Long, outEnd: Long): Float =
    ease(t, inStart, inEnd) * (1f - ease(t, outStart, outEnd))

/** Linear 0..1 progress inside [start]..[end], or -1 outside (used for tap ripples). */
internal fun pulse(t: Long, start: Long, end: Long): Float =
    if (t < start || t > end) -1f else (t - start).toFloat() / (end - start).toFloat()

private fun revealed(t: Long, start: Long, end: Long, totalLength: Int): Int {
    if (t <= start) return 0
    if (t >= end) return totalLength
    val x = (t - start).toFloat() / (end - start).toFloat()
    return (x * totalLength).toInt().coerceIn(0, totalLength)
}

internal data class Page1Frame(
    val keyboard: Float,
    val tile: Float,
    val tapRipple: Float,
    val cluster: Float,
    val revealed: Int,
    val speaking: Float,
    val checkRipple: Float,
    val committed: Float,
    val textAlpha: Float,
    val step: Int
)

internal fun page1Frame(tMs: Long): Page1Frame {
    val t = tMs.coerceIn(0L, PAGE1_CYCLE_MS)
    return Page1Frame(
        keyboard = window(t, 300, 1_100, 9_250, 9_900),
        tile = window(t, 1_300, 1_800, 2_750, 3_100) + window(t, 7_900, 8_400, 9_250, 9_800),
        tapRipple = pulse(t, 2_150, 2_950),
        cluster = window(t, 2_750, 3_250, 7_550, 8_000),
        revealed = revealed(t, 3_400, 6_500, DEMO_PHRASE.length),
        speaking = window(t, 3_300, 3_700, 6_400, 6_800),
        checkRipple = pulse(t, 6_850, 7_650),
        committed = ease(t, 7_150, 7_700),
        textAlpha = 1f - ease(t, 9_250, 9_800),
        step = when {
            t < 2_900L -> 0
            t < 6_850L -> 1
            else -> 2
        }
    )
}

internal data class Page2Frame(
    val keyRipple: Float,
    val listening: Float,
    val revealed: Int,
    val speaking: Float,
    val capsuleRipple: Float,
    val committed: Float,
    val textAlpha: Float,
    val step: Int
)

internal fun page2Frame(tMs: Long): Page2Frame {
    val t = tMs.coerceIn(0L, PAGE2_CYCLE_MS)
    return Page2Frame(
        keyRipple = pulse(t, 900, 1_650),
        listening = window(t, 1_350, 1_800, 5_850, 6_300),
        revealed = revealed(t, 2_000, 5_000, PAGE2_DEMO_PHRASE.length),
        speaking = window(t, 1_900, 2_300, 4_900, 5_300),
        capsuleRipple = pulse(t, 5_250, 6_000),
        committed = ease(t, 5_650, 6_200),
        textAlpha = 1f - ease(t, 8_250, 8_850),
        step = when {
            t < 1_700L -> 0
            t < 5_500L -> 1
            else -> 2
        }
    )
}

internal data class Page3Frame(
    val chat: Float,
    val holdRipple: Float,
    val held: Float,
    val shareSheet: Float,
    val pickRipple: Float,
    val eqhoSheet: Float,
    val revealed: Int,
    val committed: Float,
    val step: Int
)

internal fun page3Frame(tMs: Long): Page3Frame {
    val t = tMs.coerceIn(0L, PAGE3_CYCLE_MS)
    return Page3Frame(
        chat = window(t, 150, 650, 9_750, 10_350),
        holdRipple = pulse(t, 1_200, 2_100),
        held = window(t, 1_350, 1_750, 4_300, 4_700),
        shareSheet = window(t, 2_300, 2_800, 4_250, 4_650),
        pickRipple = pulse(t, 3_500, 4_250),
        eqhoSheet = window(t, 4_550, 5_050, 9_650, 10_150),
        revealed = revealed(t, 5_250, 7_400, PAGE3_DEMO_PHRASE.length),
        committed = ease(t, 7_500, 8_000),
        step = when {
            t < 2_300L -> 0
            t < 4_550L -> 1
            else -> 2
        }
    )
}

// ---------------------------------------------------------------------------------------------
// Clock
// ---------------------------------------------------------------------------------------------

@Composable
private fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

/**
 * Loop time in ms. Runs only while [active] (the page is settled on screen) and restarts from the
 * first frame each time the page is reached. Reduce-motion returns [stillMs] and never ticks.
 */
@Composable
private fun demoTime(cycleMs: Long, stillMs: Long, active: Boolean): Long {
    val reduceMotion = rememberReduceMotion()
    var time by remember { mutableLongStateOf(if (reduceMotion) stillMs else 0L) }
    LaunchedEffect(active, reduceMotion) {
        if (reduceMotion) {
            time = stillMs
            return@LaunchedEffect
        }
        time = 0L
        if (!active) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (isActive) {
            withFrameNanos { now ->
                time = ((now - start) / 1_000_000L) % cycleMs
            }
        }
    }
    return time
}

// ---------------------------------------------------------------------------------------------
// Shared drawing pieces
// ---------------------------------------------------------------------------------------------

private fun keyColor(colors: EqhoColors): Color = if (colors.isDark) colors.border else colors.surface

/** Expanding ring for a tap at the element's center; [progress] < 0 draws nothing. */
private fun Modifier.tapRipple(progress: Float, color: Color): Modifier = drawWithContent {
    drawContent()
    if (progress in 0f..1f) {
        val base = size.minDimension / 2f
        val radius = base * (0.7f + 0.9f * progress)
        val alpha = (1f - progress)
        drawCircle(color = color.copy(alpha = 0.16f * alpha), radius = radius)
        drawCircle(
            color = color.copy(alpha = 0.75f * alpha),
            radius = radius,
            style = Stroke(width = 1.5.dp.toPx())
        )
    }
}

@Composable
private fun DemoStage(
    description: String,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 300.dp)
            .height(286.dp)
            .clip(shape)
            .background(colors.surface)
            .border(0.8.dp, colors.borderSubtle, shape)
            .clearAndSetSemantics { contentDescription = description },
        content = content
    )
}

/** Typed text with the newest words in blue (live) that settle to the normal text color. */
@Composable
private fun DemoText(phrase: String, revealed: Int, committed: Float, alpha: Float, timeMs: Long) {
    val colors = LocalEqhoColors.current
    val shown = phrase.take(revealed)
    val liveStart = if (committed >= 1f) {
        shown.length
    } else {
        val raw = (shown.length - LIVE_TAIL_CHARS).coerceAtLeast(0)
        val space = shown.lastIndexOf(' ', raw)
        if (raw == 0) 0 else (space + 1).coerceAtLeast(0)
    }
    val liveColor = lerp(colors.accentLine, colors.text, committed)
    // Calm caret: a soft fade rather than a hard blink.
    val caretAlpha = 0.55f + 0.45f * cos(timeMs / 1_000f * 2f * Math.PI.toFloat() * 0.8f)
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = colors.text)) { append(shown.substring(0, liveStart)) }
        withStyle(SpanStyle(color = liveColor)) { append(shown.substring(liveStart)) }
        withStyle(SpanStyle(color = colors.accentLine.copy(alpha = caretAlpha.coerceIn(0f, 1f)))) {
            append("|")
        }
    }
    Text(
        text = text,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.Medium,
        style = EqhoTextStyles.Paragraph,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 14.dp)
            .graphicsLayer { this.alpha = alpha }
    )
}

/** Three rows of rounded keys (10 / 9 / 7). */
@Composable
private fun DemoKeys(modifier: Modifier, keyAlpha: Float = 1f) {
    val colors = LocalEqhoColors.current
    val key = keyColor(colors)
    Canvas(modifier = modifier) {
        val gap = 4.dp.toPx()
        val rowH = (size.height - gap * 2f) / 3f
        val radius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
        fun row(y: Float, count: Int, inset: Float) {
            val w = (size.width - inset * 2f - gap * (count - 1)) / count
            for (i in 0 until count) {
                drawRoundRect(
                    color = key.copy(alpha = key.alpha * keyAlpha),
                    topLeft = Offset(inset + i * (w + gap), y),
                    size = Size(w, rowH),
                    cornerRadius = radius
                )
            }
        }
        val unit = (size.width - gap * 9f) / 10f
        row(0f, 10, 0f)
        row(rowH + gap, 9, (unit + gap) / 2f)
        row((rowH + gap) * 2f, 7, 0f)
    }
}

@Composable
private fun EqhoTile(size: Dp, modifier: Modifier = Modifier) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(size * 0.3f)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(colors.canvas)
            .border(0.8.dp, colors.border, shape),
        contentAlignment = Alignment.Center
    ) {
        EqhoBrandMark(modifier = Modifier.size(size * 0.55f), contentDescription = null)
    }
}

@Composable
private fun RoundAction(size: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = LocalEqhoColors.current
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.canvas)
            .border(0.8.dp, colors.border, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

private data class DemoStepItem(val glyph: String, val label: String)

/** Step pills ("1. " + tr("Tap") -> "2. " + tr("Speak") -> "3. " + tr("Check")) that follow the demo, plus a live caption. */
@Composable
private fun DemoSteps(items: List<DemoStepItem>, captions: List<List<String>>, step: Int) {
    val colors = LocalEqhoColors.current
    val measurer = rememberTextMeasurer()
    val labelStyle = LocalTextStyle.current.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            // Long words in other languages: first the icons go, then the text gets a little smaller.
            val density = LocalDensity.current
            val aroundWords = 16.dp * items.size + 22.dp * (items.size - 1) + 2.dp
            // Letters do not shrink exactly with the font size, so every size is measured.
            val (scale, showIcons) = remember(items, maxWidth, density, labelStyle) {
                fun fits(scale: Float, icons: Dp): Boolean {
                    val style = labelStyle.copy(fontSize = 12.sp * scale)
                    val words = items.sumOf { measurer.measure(it.label, style, softWrap = false).size.width }
                    return with(density) { words.toDp() } + aroundWords + icons <= maxWidth
                }
                if (fits(1f, 18.dp * items.size)) {
                    1f to true
                } else {
                    ((20 downTo 13).map { it / 20f }.firstOrNull { fits(it, 0.dp) } ?: 0.6f) to false
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEachIndexed { index, item ->
                    if (index > 0) {
                        PhIcon(
                            glyph = PhosphorGlyph.CARET_RIGHT,
                            tint = colors.textSubtle,
                            size = 12.dp
                        )
                    }
                    val active = index == step
                    val bg by animateColorAsState(
                        targetValue = if (active) colors.accentFill else colors.surface,
                        animationSpec = tween(320),
                        label = "demoStepBg"
                    )
                    val fg by animateColorAsState(
                        targetValue = if (active) Color.White else colors.textMuted,
                        animationSpec = tween(320),
                        label = "demoStepFg"
                    )
                    val border by animateColorAsState(
                        targetValue = if (active) colors.accentFill else colors.border,
                        animationSpec = tween(320),
                        label = "demoStepBorder"
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(bg)
                            .border(0.8.dp, border, RoundedCornerShape(999.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.label,
                            color = fg,
                            fontSize = 12.sp * scale,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                        if (showIcons) PhIcon(glyph = item.glyph, tint = fg, size = 14.dp)
                    }
                }
            }
        }
        Crossfade(
            targetState = step.coerceIn(0, captions.lastIndex),
            animationSpec = tween(320),
            label = "demoCaption"
        ) { index ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                captions[index].forEach { sentence ->
                    Text(
                        text = sentence,
                        color = colors.text,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        style = EqhoTextStyles.Paragraph,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 20.dp)
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Page 1: the floating Eqho button above your own keyboard
// ---------------------------------------------------------------------------------------------

private val PILL_BARS = listOf(0.30f, 0.56f, 0.82f, 0.60f, 0.86f, 0.62f, 0.44f, 0.72f)

@Composable
fun FloatingButtonDemo(active: Boolean) {
    val colors = LocalEqhoColors.current
    val t = demoTime(PAGE1_CYCLE_MS, PAGE1_STILL_MS, active)
    val f = page1Frame(t)
    val keyboardHeight = 96.dp

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DemoStage(
            description = tr("Animation: a keyboard opens, you tap the Eqho button, speak, and tap the check to insert the text.")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = keyboardHeight + 44.dp)
                    .clipToBounds()
            ) {
                DemoText(
                    phrase = DEMO_PHRASE,
                    revealed = f.revealed,
                    committed = f.committed,
                    alpha = f.textAlpha,
                    timeMs = t
                )
            }

            // Keyboard area slides up from the bottom of the stage.
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(keyboardHeight)
                    .graphicsLayer {
                        translationY = (1f - f.keyboard) * size.height
                    }
                    .background(colors.surfaceTertiary)
                    .padding(horizontal = 6.dp, vertical = 8.dp)
            ) {
                DemoKeys(modifier = Modifier.fillMaxSize())
            }

            // Eqho button / pill cluster: right side, just above the keys.
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 10.dp, bottom = keyboardHeight + 8.dp)
                    .graphicsLayer { translationY = (1f - f.keyboard) * keyboardHeight.toPx() }
            ) {
                if (f.cluster > 0.001f) {
                    Row(
                        modifier = Modifier.graphicsLayer {
                            alpha = f.cluster
                            val s = 0.6f + 0.4f * f.cluster
                            scaleX = s
                            scaleY = s
                            transformOrigin = TransformOrigin(1f, 0.5f)
                        },
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DesktopIridescentWavePill(
                            bars = PILL_BARS,
                            isDark = colors.isDark,
                            level = 0.30f + 0.45f * f.speaking * (0.6f + 0.4f * abs(sin(t / 260f))),
                            pillWidth = 78.dp,
                            pillHeight = 32.dp
                        )
                        RoundAction(size = 30.dp) {
                            EqhoCancelIcon(tint = colors.textMuted, modifier = Modifier.size(10.dp))
                        }
                        RoundAction(
                            size = 30.dp,
                            modifier = Modifier.tapRipple(f.checkRipple, colors.accentLine)
                        ) {
                            EqhoCheckIcon(tint = colors.accentLine, size = 14.dp)
                        }
                    }
                }
                if (f.tile > 0.001f) {
                    EqhoTile(
                        size = 32.dp,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .graphicsLayer {
                                alpha = f.tile.coerceIn(0f, 1f)
                                val s = 0.85f + 0.15f * f.tile.coerceIn(0f, 1f)
                                scaleX = s
                                scaleY = s
                            }
                            .tapRipple(f.tapRipple, colors.accentLine)
                    )
                }
            }
        }

        DemoSteps(
            items = listOf(
                DemoStepItem(PhosphorGlyph.HAND_TAP, "1. " + tr("Tap")),
                DemoStepItem(PhosphorGlyph.MICROPHONE, "2. " + tr("Speak")),
                DemoStepItem(PhosphorGlyph.CHECK_CIRCLE, "3. " + tr("Check"))
            ),
            captions = PAGE1_CAPTIONS,
            step = f.step
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Page 2: the Eqho keyboard with its talk button in the top row
// ---------------------------------------------------------------------------------------------

@Composable
fun KeyboardDemo(active: Boolean) {
    val colors = LocalEqhoColors.current
    val t = demoTime(PAGE2_CYCLE_MS, PAGE2_STILL_MS, active)
    val f = page2Frame(t)
    val keyboardHeight = 118.dp

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DemoStage(
            description = tr("Animation: on the Eqho keyboard you tap the talk button, speak, and tap again to insert the text.")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = keyboardHeight + 4.dp)
                    .clipToBounds()
            ) {
                DemoText(
                    phrase = PAGE2_DEMO_PHRASE,
                    revealed = f.revealed,
                    committed = f.committed,
                    alpha = f.textAlpha,
                    timeMs = t
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(keyboardHeight)
                    .background(colors.surfaceTertiary)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Top row: Eqho key at the right; while listening: "Listening", a round X and the capsule.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                ) {
                    if (f.listening < 0.999f) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .graphicsLayer { alpha = 1f - f.listening }
                                .tapRipple(f.keyRipple, colors.accentLine)
                        ) {
                            val shape = RoundedCornerShape(8.dp)
                            Box(
                                modifier = Modifier
                                    .width(34.dp)
                                    .height(26.dp)
                                    .clip(shape)
                                    .background(keyColor(colors)),
                                contentAlignment = Alignment.Center
                            ) {
                                EqhoBrandMark(modifier = Modifier.size(15.dp), contentDescription = null)
                            }
                        }
                    }
                    if (f.listening > 0.001f) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = f.listening },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = tr("Listening"),
                                color = colors.textMuted,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(colors.surface)
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            RoundAction(size = 24.dp) {
                                EqhoCancelIcon(tint = colors.textMuted, modifier = Modifier.size(9.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(modifier = Modifier.tapRipple(f.capsuleRipple, colors.accentLine)) {
                                TalkCapsule(level = f.speaking, timeMs = t)
                            }
                        }
                    }
                }
                DemoKeys(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    keyAlpha = 1f - 0.6f * f.listening
                )
            }
        }

        DemoSteps(
            items = listOf(
                DemoStepItem(PhosphorGlyph.HAND_TAP, "1. " + tr("Tap")),
                DemoStepItem(PhosphorGlyph.MICROPHONE, "2. " + tr("Speak")),
                DemoStepItem(PhosphorGlyph.CHECK_CIRCLE, "3. " + tr("Done"))
            ),
            captions = PAGE2_CAPTIONS,
            step = f.step
        )
    }
}

/** Blue capsule with softly moving bars (the keyboard's talk button while listening). */
@Composable
private fun TalkCapsule(level: Float, timeMs: Long) {
    val colors = LocalEqhoColors.current
    Canvas(
        modifier = Modifier
            .width(54.dp)
            .height(26.dp)
    ) {
        drawRoundRect(
            color = colors.accentFill,
            size = size,
            cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
        )
        val bars = 6
        val barW = 2.2.dp.toPx()
        val gap = 3.6.dp.toPx()
        val total = bars * barW + (bars - 1) * gap
        val x0 = (size.width - total) / 2f
        val maxH = size.height * 0.62f
        val minH = size.height * 0.16f
        val secs = timeMs / 1_000f
        for (i in 0 until bars) {
            val wave = abs(sin(secs * 3.1f + i * 1.15f)) * 0.7f + abs(sin(secs * 1.7f + i * 0.6f)) * 0.3f
            val h = minH + (maxH - minH) * (0.25f + 0.75f * wave * level)
            val x = x0 + i * (barW + gap)
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(x, (size.height - h) / 2f),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Page 3: a voice note from a chat is shared to Eqho and becomes text
// ---------------------------------------------------------------------------------------------

private val PAGE3_QUESTION: String get() = tr("Where are the keys?")

private val VOICE_NOTE_BARS = listOf(
    0.28f, 0.46f, 0.72f, 0.54f, 0.88f, 0.64f, 0.36f, 0.58f, 0.94f,
    0.70f, 0.42f, 0.62f, 0.84f, 0.52f, 0.76f, 0.40f, 0.56f, 0.30f
)

@Composable
fun VoiceNoteDemo(active: Boolean) {
    val t = demoTime(PAGE3_CYCLE_MS, PAGE3_STILL_MS, active)
    val f = page3Frame(t)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DemoStage(
            description = tr("Animation: in a chat you hold a voice note, share it to Eqho, and read it as text.")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
                    .graphicsLayer { alpha = f.chat },
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QuestionBubble(modifier = Modifier.align(Alignment.End))
                VoiceNoteBubble(held = f.held, holdRipple = f.holdRipple)
            }
            DemoSheet(shown = f.shareSheet, height = 132.dp) { ShareTargets(pickRipple = f.pickRipple) }
            DemoSheet(shown = f.eqhoSheet, height = 160.dp) {
                Row(
                    modifier = Modifier.padding(start = 14.dp, top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EqhoTile(size = 26.dp)
                    DemoLabel(text = "Eqho")
                }
                DemoText(
                    phrase = PAGE3_DEMO_PHRASE,
                    revealed = f.revealed,
                    committed = f.committed,
                    alpha = 1f,
                    timeMs = t
                )
            }
        }

        DemoSteps(
            items = listOf(
                DemoStepItem(PhosphorGlyph.HAND_TAP, "1. " + tr("Hold")),
                DemoStepItem(PhosphorGlyph.SHARE_NETWORK, "2. " + tr("Share")),
                DemoStepItem(PhosphorGlyph.CHECK_CIRCLE, "3. " + tr("Read"))
            ),
            captions = PAGE3_CAPTIONS,
            step = f.step
        )
    }
}

/** A panel that slides up from the bottom of the stage, like the phone's own share menu. */
@Composable
private fun BoxScope.DemoSheet(shown: Float, height: Dp, content: @Composable ColumnScope.() -> Unit) {
    if (shown <= 0.001f) return
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)
    Column(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { translationY = (1f - shown) * size.height }
            .clip(shape)
            .background(colors.surfaceTertiary)
            .border(0.8.dp, colors.border, shape),
        content = content
    )
}

/** The share menu: Eqho first, next to other apps without a name. */
@Composable
private fun ShareTargets(pickRipple: Float) {
    val colors = LocalEqhoColors.current
    DemoLabel(text = tr("Share with"), modifier = Modifier.padding(start = 14.dp, top = 12.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            EqhoTile(size = 46.dp, modifier = Modifier.tapRipple(pickRipple, colors.accentLine))
            Text(text = "Eqho", color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        repeat(3) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.border)
                )
                Box(
                    modifier = Modifier
                        .width(30.dp)
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(colors.border)
                )
            }
        }
    }
}

@Composable
private fun DemoLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = LocalEqhoColors.current.textMuted,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = modifier
    )
}

@Composable
private fun QuestionBubble(modifier: Modifier = Modifier) {
    val colors = LocalEqhoColors.current
    Text(
        text = PAGE3_QUESTION,
        color = Color.White,
        fontSize = 14.sp,
        modifier = modifier
            .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 4.dp))
            .background(colors.accentFill)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    )
}

/** The voice note in the chat; it gets a blue outline while it is held. */
@Composable
private fun VoiceNoteBubble(held: Float, holdRipple: Float) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 4.dp, bottomEnd = 14.dp)
    Row(
        modifier = Modifier
            .width(214.dp)
            .tapRipple(holdRipple, colors.accentLine)
            .clip(shape)
            .background(colors.surfaceTertiary)
            .border(0.8.dp + 0.8.dp * held, lerp(colors.borderSubtle, colors.accentLine, held), shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(modifier = Modifier.size(14.dp)) {
            val play = Path().apply {
                moveTo(size.width * 0.18f, size.height * 0.08f)
                lineTo(size.width * 0.92f, size.height * 0.5f)
                lineTo(size.width * 0.18f, size.height * 0.92f)
                close()
            }
            drawPath(play, color = colors.textMuted)
        }
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(26.dp)
        ) {
            val step = size.width / VOICE_NOTE_BARS.size
            val barWidth = step * 0.45f
            VOICE_NOTE_BARS.forEachIndexed { i, level ->
                val h = size.height * level
                drawRoundRect(
                    color = colors.textSubtle,
                    topLeft = Offset(i * step + (step - barWidth) / 2f, (size.height - h) / 2f),
                    size = Size(barWidth, h),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }
        }
        Text(text = "0:08", color = colors.textMuted, fontSize = 12.sp, style = EqhoTextStyles.Tabular)
    }
}
