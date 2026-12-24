package xyz.damt.eqho.ui

import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.R
import xyz.damt.eqho.theme.EqhoBlueGradient
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LanguageTabColors
import xyz.damt.eqho.theme.languageTabColors
import kotlin.math.hypot

private val BodyTextStyle = EqhoTextStyles.Paragraph

@Composable
internal fun QualityTitle(label: String, quality: DictationQuality?, color: Color, bold: Boolean = false) {
    val title = buildAnnotatedString {
        if (quality != null) {
            withStyle(SpanStyle(
                fontFamily = PhosphorFontFamily,
                fontWeight = FontWeight.Normal,
                baselineShift = BaselineShift(-0.08f)
            )) {
                append(if (quality == DictationQuality.HIGH) PhosphorGlyph.DIAMOND else PhosphorGlyph.FEATHER)
            }
            append('\u00a0')
        }
        append(label)
    }
    Text(
        text = title,
        modifier = Modifier.clearAndSetSemantics { text = AnnotatedString(label) },
        color = color,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = if (bold) FontWeight.SemiBold else null,
        style = BodyTextStyle
    )
}

/** What a quality is good at, for the cards here and on the Dictate tab. */
internal fun qualityDescription(high: Boolean, isEnglish: Boolean): Int = when {
    high -> R.string.lt_desc_high
    isEnglish -> R.string.lt_desc_standard_english
    else -> R.string.lt_desc_standard_other
}

/**
 * One quality card, the same as on the desktop: icon tile, name with one line below it, and the
 * state on the right. With [column] it is half a row wide: icon and state on top, the name below.
 * Neutral in every state; a chosen card has a brighter outline, and only the
 * check of the model in use is blue. The whole card chooses, Download is its own button.
 */
@Composable
internal fun QualityCard(
    card: CardUi,
    title: String,
    description: String,
    animationsOn: Boolean,
    onChoose: () -> Unit,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
    column: Boolean = false,
    /** The card beside it has a Download button: one that is on the phone then shows the same button in grey. */
    besideDownload: Boolean = false
) {
    val c = languageTabColors()
    val kind = card.kind
    val dimmed = kind == CardKind.ERROR || kind == CardKind.UNAVAILABLE
    val titleColor = if (dimmed) c.dim else c.text
    val descriptionColor = if (dimmed) c.dim else c.muted
    val borderColor = if (card.chosen) c.chosenLine else c.hairline
    val borderWidth = if (card.chosen) 1.5.dp else 1.dp
    val shape = RoundedCornerShape(12.dp)
    val sizeMb = card.option.sizeMb

    val cardCd = when (kind) {
        CardKind.ACTIVE_READY -> stringResource(R.string.lt_card_cd_in_use, title)
        CardKind.DOWNLOADING -> stringResource(R.string.lt_card_cd_downloading, title, card.progressPercent)
        CardKind.IDLE_DOWNLOADED -> stringResource(R.string.lt_card_cd_downloaded, title)
        CardKind.CHOSEN_NEEDS_DOWNLOAD -> stringResource(R.string.lt_card_cd_chosen_not_downloaded, title, sizeMb)
        CardKind.IDLE -> stringResource(R.string.lt_card_cd_not_downloaded, title, sizeMb)
        CardKind.UNAVAILABLE ->
            if (card.error == CardError.SLOW) {
                stringResource(R.string.lt_card_cd_slow, title)
            } else {
                stringResource(R.string.lt_card_cd_needs_ram, title, card.ramNeedGb)
            }
        CardKind.ERROR -> when (card.error) {
            CardError.RAM -> stringResource(R.string.lt_card_cd_needs_ram, title, card.ramNeedGb)
            CardError.SLOW -> stringResource(R.string.lt_card_cd_slow, title)
            CardError.STORAGE -> stringResource(R.string.lt_card_cd_no_storage, title)
            else -> stringResource(R.string.lt_card_cd_stopped, title)
        }
    }

    val frame = modifier
        .heightIn(min = 64.dp)
        .clip(shape)
        .background(c.surface)
        .border(borderWidth, borderColor, shape)
        .clickable(role = Role.RadioButton, onClick = onChoose)
        .semantics {
            contentDescription = cardCd
            selected = card.chosen
        }
    val icon = @Composable {
        EqhoIconTile(
            glyph = if (card.option.quality == DictationQuality.HIGH) PhosphorGlyph.DIAMOND else PhosphorGlyph.FEATHER,
            tint = if (dimmed) c.dim else if (card.chosen) c.text else c.muted
        )
    }
    val name = @Composable {
        Text(title, color = titleColor, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
    }
    val line = @Composable { value: String ->
        Text(value, color = descriptionColor, fontSize = 12.sp, lineHeight = 16.sp, style = BodyTextStyle)
    }
    val size = stringResource(R.string.lt_size_mb, sizeMb)
    val needsDownload = kind == CardKind.CHOSEN_NEEDS_DOWNLOAD
    val downloadedButton = besideDownload && kind == CardKind.IDLE_DOWNLOADED

    if (column) {
        Column(modifier = frame.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                icon()
                if (!needsDownload && !downloadedButton) {
                    Box(modifier = Modifier.padding(end = 6.dp)) {
                        CardState(card = card, animationsOn = animationsOn, c = c)
                    }
                }
            }
            name()
            line(description)
            line(size)
            if (needsDownload || downloadedButton) Spacer(modifier = Modifier.weight(1f))
            if (needsDownload) {
                CardDownloadButton(title, onDownload, Modifier.fillMaxWidth().padding(top = 8.dp))
            } else if (downloadedButton) {
                // More a label than a button: a tap on it chooses the card like everywhere else on it.
                EqhoNeutralButton(
                    text = stringResource(R.string.lt_card_downloaded),
                    onClick = onChoose,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clearAndSetSemantics {},
                    grey = true
                )
            }
        }
    } else {
        Row(
            modifier = frame.padding(start = 12.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            icon()
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                name()
                line("$description · $size")
            }
            if (needsDownload) {
                CardDownloadButton(title, onDownload)
            } else {
                CardState(card = card, animationsOn = animationsOn, c = c)
            }
        }
    }
}

@Composable
private fun CardDownloadButton(cardName: String, onDownload: () -> Unit, modifier: Modifier = Modifier) {
    val spoken = stringResource(R.string.lt_card_download_action, cardName)
    EqhoNeutralButton(
        text = stringResource(R.string.lt_notice_need_action),
        onClick = onDownload,
        modifier = modifier.semantics { contentDescription = spoken }
    )
}

/** What the card is doing: the only blue is the check of the model in use. */
@Composable
private fun CardState(card: CardUi, animationsOn: Boolean, c: LanguageTabColors) {
    val text = @Composable { value: String, color: Color, bold: Boolean ->
        Text(
            text = value,
            color = color,
            fontSize = 13.sp,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        when (card.kind) {
            CardKind.ACTIVE_READY -> {
                PhIcon(glyph = PhosphorGlyph.CHECK_CIRCLE, tint = c.blue, size = 16.dp)
                text(stringResource(R.string.lt_card_in_use), c.text, true)
            }
            CardKind.DOWNLOADING -> DownloadRing(
                percent = card.progressPercent,
                indeterminate = card.indeterminate,
                animationsOn = animationsOn,
                color = c.blue,
                track = c.ringTrack
            )
            CardKind.IDLE_DOWNLOADED -> text(stringResource(R.string.lt_card_downloaded), c.muted, false)
            CardKind.IDLE -> PhIcon(glyph = PhosphorGlyph.DOWNLOAD_SIMPLE, tint = c.muted, size = 18.dp)
            else -> {
                PhIcon(
                    glyph = when (card.error) {
                        CardError.RAM -> PhosphorGlyph.MEMORY
                        CardError.SLOW -> PhosphorGlyph.GAUGE
                        else -> PhosphorGlyph.DOWNLOAD_SIMPLE
                    },
                    tint = c.dim,
                    size = 16.dp
                )
                if (card.error == CardError.RAM) text("${card.ramNeedGb} GB RAM", c.dim, false)
            }
        }
    }
}

/**
 * Download ring: fills clockwise with the real percent (the same number as the bar in the
 * notification box). [indeterminate] (before the first byte) draws a rotating arc. With
 * system animations off ("remove animations") the ring is static and the percent updates
 * without motion.
 */
@Composable
internal fun DownloadRing(
    percent: Int,
    indeterminate: Boolean,
    animationsOn: Boolean,
    color: Color,
    track: Color,
    modifier: Modifier = Modifier.size(20.dp)
) {
    val fraction = percent.coerceIn(0, 100) / 100f
    val shown = if (animationsOn) {
        animateFloatAsState(targetValue = fraction, label = "downloadRingFill").value
    } else {
        fraction
    }
    val rotation = if (indeterminate && animationsOn) {
        rememberInfiniteTransition(label = "downloadRingSpin").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "downloadRingAngle"
        ).value
    } else {
        0f
    }
    Canvas(modifier = modifier) {
        val stroke = 2.dp.toPx()
        val inset = stroke / 2f
        val arcSize = Size(size.width - stroke, size.height - stroke)
        val topLeft = Offset(inset, inset)
        drawArc(
            color = track,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = stroke)
        )
        drawArc(
            color = color,
            startAngle = -90f + rotation,
            sweepAngle = if (indeterminate) 100f else 360f * shown,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
    }
}

// ------------------------------------------------------------ notification box

private data class NoticeParts(
    val glyph: String,
    val titleTemplate: String,
    val bodies: List<String>,
    val action: String?
)

private val NoticePointerHeight = 8.dp
private val NoticePointerWidth = 18.dp
private val NoticePointerTipRadius = 2.8.dp
private val NoticeCardCornerRadius = 12.dp

/**
 * The temporary box right under the chosen card: plain surface, hairline, 14 dp radius, no
 * shadow, with a rounded-tip speech-bubble pointer aimed up at that card.
 * Left a signature icon (all the same neutral colour), the title with the card name in bold
 * on ONE line, body lines as separate strings, the action bottom right and a close x top right.
 * [standardName] only fills the "slow" box (`Light works well here.`).
 */
@Composable
internal fun NoticeBox(
    kind: NoticeKind,
    data: NoticeData,
    cardName: String,
    standardName: String,
    onClose: () -> Unit,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    /** Where the tip points, as a part of the width: at the chosen card above. */
    tipAt: Float = 0.5f
) {
    val c = languageTabColors()
    val parts = when (kind) {
        NoticeKind.NEED_DOWNLOAD -> NoticeParts(
            PhosphorGlyph.CLOUD_ARROW_DOWN,
            stringResource(R.string.lt_notice_need_title),
            listOf(
                stringResource(R.string.lt_notice_need_body1),
                stringResource(R.string.lt_notice_need_body2)
            ),
            stringResource(R.string.lt_notice_need_action)
        )
        NoticeKind.DOWNLOADING -> NoticeParts(
            PhosphorGlyph.DOWNLOAD_SIMPLE,
            stringResource(R.string.lt_notice_busy_title),
            listOf(
                stringResource(R.string.lt_notice_busy_body1, data.downloadedMb, data.totalMb),
                stringResource(R.string.lt_notice_busy_body2)
            ),
            stringResource(R.string.lt_notice_busy_action)
        )
        NoticeKind.STORAGE -> NoticeParts(
            PhosphorGlyph.HARD_DRIVES,
            stringResource(R.string.lt_notice_space_title),
            listOf(
                stringResource(R.string.lt_notice_space_body1, data.needMb),
                stringResource(R.string.lt_notice_space_body2, data.freeMb)
            ),
            stringResource(R.string.lt_notice_space_action)
        )
        NoticeKind.RAM -> NoticeParts(
            PhosphorGlyph.MEMORY,
            stringResource(R.string.lt_notice_ram_title),
            listOf(
                stringResource(R.string.lt_notice_ram_body1, data.needGb),
                stringResource(R.string.lt_notice_ram_body2, data.haveGb)
            ),
            null
        )
        NoticeKind.READY -> NoticeParts(
            PhosphorGlyph.CHECK_CIRCLE,
            stringResource(R.string.lt_notice_ready_title),
            listOf(stringResource(R.string.lt_notice_ready_body)),
            null
        )
        NoticeKind.SLOW -> NoticeParts(
            PhosphorGlyph.GAUGE,
            stringResource(R.string.lt_notice_slow_title),
            buildList {
                add(stringResource(R.string.lt_notice_slow_body1))
                if (data.standardAvailable) add(stringResource(R.string.lt_notice_slow_body2, standardName))
            },
            null
        )
        NoticeKind.STOPPED -> NoticeParts(
            PhosphorGlyph.WIFI_SLASH,
            stringResource(R.string.lt_notice_stopped_title),
            listOf(stringResource(R.string.lt_notice_stopped_body)),
            stringResource(R.string.lt_notice_stopped_action)
        )
    }
    val (prefix, suffix) = splitTitleTemplate(parts.titleTemplate)
    val title = buildAnnotatedString {
        append(prefix)
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(cardName) }
        append(suffix)
    }
    val bodyStyle = if (kind == NoticeKind.DOWNLOADING) {
        BodyTextStyle.copy(fontFeatureSettings = "tnum")
    } else {
        BodyTextStyle
    }
    val shape = RoundedCornerShape(NoticeCardCornerRadius)
    Box(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = NoticePointerHeight)
                .clip(shape)
                .background(c.surface)
                .border(0.8.dp, c.hairline, shape)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    PhIcon(glyph = parts.glyph, tint = c.text, size = 22.dp)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = c.text,
                        fontSize = 14.sp,
                        lineHeight = 22.sp,
                        style = BodyTextStyle,
                        modifier = Modifier.padding(end = 36.dp)
                    )
                    if (kind == NoticeKind.DOWNLOADING) {
                        NoticeProgressBar(
                            fraction = data.percent / 100f,
                            modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)
                        )
                    }
                    parts.bodies.forEach { body ->
                        Text(
                            text = body,
                            color = c.muted,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            style = bodyStyle
                        )
                    }
                    if (parts.action != null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button, onClick = onAction)
                                    .padding(horizontal = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = parts.action,
                                    color = c.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = BodyTextStyle
                                )
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            }
            val closeCd = stringResource(R.string.lt_notice_close)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(role = Role.Button, onClick = onClose)
                    .semantics { contentDescription = closeCd },
                contentAlignment = Alignment.Center
            ) {
                PhIcon(glyph = PhosphorGlyph.X, tint = c.muted, size = 16.dp)
            }
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(NoticePointerHeight + 2.dp)
                .align(Alignment.TopStart)
        ) {
            val pointerH = NoticePointerHeight.toPx()
            val halfW = (NoticePointerWidth / 2f).toPx()
            val strokeW = 1.dp.toPx()
            val halfStroke = strokeW / 2f
            val baseY = pointerH + halfStroke
            val fillBottomY = pointerH + 1.5.dp.toPx()
            val tipX = size.width * tipAt

            val legLen = hypot(halfW, pointerH).coerceAtLeast(1f)
            val tipBack = NoticePointerTipRadius.toPx().coerceAtMost(legLen * 0.45f)
            val dxTip = tipBack * (halfW / legLen)
            val dyTip = tipBack * (pointerH / legLen)
            val tipY = halfStroke + dyTip

            val fillPath = Path().apply {
                moveTo(tipX - halfW, fillBottomY)
                lineTo(tipX - halfW, baseY)
                lineTo(tipX - dxTip, tipY)
                quadraticTo(tipX, halfStroke, tipX + dxTip, tipY)
                lineTo(tipX + halfW, baseY)
                lineTo(tipX + halfW, fillBottomY)
                close()
            }
            drawPath(path = fillPath, color = c.surface)

            val strokePath = Path().apply {
                moveTo(tipX - halfW, baseY)
                lineTo(tipX - dxTip, tipY)
                quadraticTo(tipX, halfStroke, tipX + dxTip, tipY)
                lineTo(tipX + halfW, baseY)
            }
            drawPath(
                path = strokePath,
                color = c.hairline,
                style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

/** 5 dp progress bar with the blue gradient; the same percent as the ring on the card. */
@Composable
private fun NoticeProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    val c = languageTabColors()
    val clamped = fraction.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(5.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(c.ringTrack)
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped)
                    .height(5.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(EqhoBlueGradient)
            )
        }
    }
}

/** The label above a section of this tab, with its icon. */
@Composable
internal fun LanguageTabLabel(text: String, glyph: String? = null) {
    // The column of this tab already spaces its sections.
    EqhoSectionLabel(text = text, glyph = glyph, gapBelow = 0.dp)
}

/** Free storage in bytes of the app's data volume; negative when it cannot be read. */
internal fun readFreeStorageBytes(context: Context): Long =
    runCatching { android.os.StatFs(context.filesDir.absolutePath).availableBytes }.getOrDefault(-1L)
