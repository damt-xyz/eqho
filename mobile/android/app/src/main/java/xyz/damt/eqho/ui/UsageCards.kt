package xyz.damt.eqho.ui

import xyz.damt.eqho.i18n.trKey
import xyz.damt.eqho.i18n.trIn
import xyz.damt.eqho.i18n.trCount
import xyz.damt.eqho.i18n.tr
import xyz.damt.eqho.i18n.datePattern
import xyz.damt.eqho.i18n.AppLanguage
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.data.DictationAmount
import xyz.damt.eqho.data.DictationStats
import xyz.damt.eqho.data.StatsBar
import xyz.damt.eqho.data.StatsPeriod
import xyz.damt.eqho.data.UsageCardStyle
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** "24 min", "1 h 5 min", and whole hours from 100 h on. Anything above zero is at least a minute. */
internal fun formatStatsTime(ms: Long): String {
    if (ms <= 0L) return tr("{0} min", 0)
    val minutes = ((ms + 30_000L) / 60_000L).coerceAtLeast(1L)
    val hours = minutes / 60L
    val rest = minutes % 60L
    return when {
        hours == 0L -> tr("{0} min", rest)
        hours >= 100L -> tr("{0} h", (minutes + 30L) / 60L)
        rest == 0L -> tr("{0} h", hours)
        else -> tr("{0} h {1} min", hours, rest)
    }
}

internal fun formatStatsWords(words: Long): String = "%,d".format(AppLanguage.locale, words)

internal fun wordsUnit(words: Long): String = trCount(words, "word", "words")

/** What a chart counts. */
internal enum class UsageMetric(private val text: String) {
    SAVED(trKey("Saved")),
    WORDS(trKey("Words")),
    SPOKEN(trKey("Spoken"));

    val label: String get() = tr(text)

    fun of(amount: DictationAmount): Long = when (this) {
        SAVED -> amount.savedMs
        WORDS -> amount.words
        SPOKEN -> amount.audioMs
    }

    fun format(value: Long): String = if (this == WORDS) formatStatsWords(value) else formatStatsTime(value)

    /** The word after the number: "11,400 words", "3 h saved". */
    fun unit(value: Long): String = when (this) {
        SAVED -> tr("saved")
        WORDS -> wordsUnit(value)
        SPOKEN -> tr("spoken")
    }
}

private val WeekdayShort get() = format("EEE")

/** Not the first letter of the short name: in Chinese or Vietnamese that is the same for every day. */
private val WeekdayLetter get() = format("EEEEE")
private val WeekdayLong get() = format("EEEE")
private val MonthShort get() = format("LLL")
private val MonthLong get() = format("LLLL")
internal val DayMonthShort: DateTimeFormatter get() = format(datePattern("dMMM", "d MMM"))
private val DayMonthLong get() = format(datePattern("dMMMM", "d MMMM"))

private fun format(pattern: String): DateTimeFormatter = DateTimeFormatter.ofPattern(pattern, AppLanguage.locale)

internal fun dayText(day: Long, format: DateTimeFormatter): String = LocalDate.ofEpochDay(day).format(format)

/** The names under the bars. Only every seventh day or fourth week has one. */
internal fun barLabels(period: StatsPeriod, bars: List<StatsBar>): List<String> = bars.mapIndexed { index, bar ->
    val fromEnd = bars.lastIndex - index
    when (period) {
        StatsPeriod.WEEK -> if (fromEnd == 0) tr("Today") else dayText(bar.lastDay, WeekdayShort)
        StatsPeriod.MONTH -> if (fromEnd == 0) tr("Today") else if (fromEnd % 7 == 0) dayText(bar.lastDay, DayMonthShort) else ""
        StatsPeriod.QUARTER -> if (fromEnd == 0) tr("Today") else if (fromEnd % 4 == 0) dayText(bar.lastDay, DayMonthShort) else ""
        StatsPeriod.YEAR -> dayText(bar.firstDay, MonthShort)
    }
}

/** "on Wednesday", "from 11 to 17 December", "in November": the time one bar stands for. */
internal fun barTime(period: StatsPeriod, bar: StatsBar, today: Long): String = when {
    period == StatsPeriod.YEAR -> tr("in {0}", dayText(bar.firstDay, MonthLong))
    period == StatsPeriod.QUARTER -> {
        val sameMonth = AppLanguage.code == "en" && dayText(bar.firstDay, MonthLong) == dayText(bar.lastDay, MonthLong)
        val from = if (sameMonth) LocalDate.ofEpochDay(bar.firstDay).dayOfMonth.toString() else dayText(bar.firstDay, DayMonthLong)
        tr("from {0} to {1}", from, dayText(bar.lastDay, DayMonthLong))
    }
    bar.lastDay == today -> tr("today")
    period == StatsPeriod.WEEK -> trIn("weekday", "on {0}", dayText(bar.lastDay, WeekdayLong))
    else -> trIn("date", "on {0}", dayText(bar.lastDay, DayMonthLong))
}

internal fun periodTime(period: StatsPeriod): String = when (period) {
    StatsPeriod.WEEK -> tr("in 7 days")
    StatsPeriod.MONTH -> tr("in 30 days")
    StatsPeriod.QUARTER -> tr("in 13 weeks")
    StatsPeriod.YEAR -> tr("in 12 months")
}

/** Big digits with small units. The spaces do not break, so a unit never ends up alone on a line. */
internal fun bigFigure(text: String): AnnotatedString = buildAnnotatedString {
    val unit = SpanStyle(fontSize = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp)
    text.split(' ').forEachIndexed { index, part ->
        when {
            part.first().isLetter() -> withStyle(unit) { append("\u00A0$part") }
            else -> {
                if (index > 0) withStyle(unit) { append(" ") }
                // Korean writes the unit right after the number.
                val number = part.takeWhile { !it.isLetter() }
                append(number)
                if (number.length < part.length) withStyle(unit) { append(part.drop(number.length)) }
            }
        }
    }
}

@Composable
internal fun BigFigure(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text = bigFigure(text),
        color = color,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.8).sp,
        fontWeight = FontWeight.SemiBold,
        style = EqhoTextStyles.Base,
        modifier = modifier
    )
}

/** The last seven days at the top of the Dictate tab, in the look chosen under "Your numbers". */
@Composable
internal fun UsageCard(
    style: UsageCardStyle,
    stats: DictationStats,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(12.dp)
    val blue = style == UsageCardStyle.BLUE
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .then(if (blue) Modifier else Modifier.border(0.8.dp, colors.borderSubtle, shape))
            .then(
                if (onClick == null) {
                    Modifier
                } else {
                    Modifier.clickable(onClickLabel = tr("Show your numbers"), role = Role.Button, onClick = onClick)
                }
            ),
        shape = shape,
        color = if (blue) colors.accentFill else colors.surface
    ) {
        when (style) {
            UsageCardStyle.NUMBER -> NumberCard(stats)
            UsageCardStyle.WEEK -> WeekCard(stats)
            UsageCardStyle.COMPARE -> CompareCard(stats)
            UsageCardStyle.BLUE -> BlueCard(stats)
            UsageCardStyle.LINE -> LineCard(stats)
        }
    }
}

@Composable
private fun NumberCard(stats: DictationStats) {
    val colors = LocalEqhoColors.current
    val week = stats.lastSevenDays
    val chart: @Composable (Modifier) -> Unit = { modifier ->
        val bars = stats.bars(StatsPeriod.WEEK)
        UsageBars(
            values = bars.map { it.amount.savedMs },
            labels = barLetters(bars),
            strong = bars.lastIndex,
            plotHeight = 54.dp,
            maxBarWidth = 12.dp,
            modifier = modifier
        )
    }
    val largeText = LocalDensity.current.fontScale > LARGE_TEXT
    Column(modifier = Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CardTitle(tr("Saved in 7 days"), colors.textMuted)
                BigFigure(formatStatsTime(week.savedMs), colors.text)
            }
            if (!largeText) chart(Modifier.width(120.dp))
        }
        if (largeText) {
            Spacer(modifier = Modifier.height(12.dp))
            chart(Modifier.fillMaxWidth())
        }
        HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle, modifier = Modifier.padding(top = 14.dp, bottom = 12.dp))
        SpokenAndWords(week, strong = colors.text, soft = colors.textMuted)
    }
}

@Composable
private fun WeekCard(stats: DictationStats) {
    val colors = LocalEqhoColors.current
    val bars = stats.bars(StatsPeriod.WEEK)
    val words = stats.lastSevenDays.words
    Column(modifier = Modifier.padding(16.dp)) {
        BigFigure(formatStatsWords(words), colors.text)
        CardTitle(trCount(words, "word in 7 days", "words in 7 days"), colors.textMuted)
        Spacer(modifier = Modifier.height(6.dp))
        UsageBars(
            values = bars.map { it.amount.words },
            labels = barLabels(StatsPeriod.WEEK, bars),
            strong = bars.lastIndex,
            plotHeight = 92.dp,
            valueText = ::formatStatsWords,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun CompareCard(stats: DictationStats) {
    val colors = LocalEqhoColors.current
    val week = stats.lastSevenDays
    Column(modifier = Modifier.padding(16.dp)) {
        CardTitle(tr("Last 7 days"), colors.textMuted)
        Text(
            text = tr("You saved {0}", formatStatsTime(week.savedMs)),
            color = colors.text,
            fontSize = 24.sp,
            lineHeight = 30.sp,
            letterSpacing = (-0.4).sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 4.dp)
        )
        SpeakingAndTyping(week)
    }
}

@Composable
private fun BlueCard(stats: DictationStats) {
    val week = stats.lastSevenDays
    val bars = stats.bars(StatsPeriod.WEEK)
    Column(modifier = Modifier.padding(16.dp)) {
        CardTitle(tr("Saved in 7 days"), Color.White)
        BigFigure(formatStatsTime(week.savedMs), Color.White, Modifier.padding(top = 4.dp, bottom = 14.dp))
        UsageWave(values = bars.map { it.amount.savedMs }, labels = barLetters(bars), modifier = Modifier.fillMaxWidth())
        Spacer(modifier = Modifier.height(16.dp))
        SpokenAndWords(week, strong = Color.White, soft = Color.White)
    }
}

@Composable
private fun LineCard(stats: DictationStats) {
    val colors = LocalEqhoColors.current
    val week = stats.lastSevenDays
    Row(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = tr("{0} saved", formatStatsTime(week.savedMs)),
                color = colors.text,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = trCount(week.words, "{1} word in 7 days", "{1} words in 7 days", formatStatsWords(week.words)),
                color = colors.textMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }
        UsageLine(values = stats.bars(StatsPeriod.WEEK).map { it.amount.savedMs }, modifier = Modifier.size(width = 100.dp, height = 34.dp))
        EqhoChevronIcon(tint = colors.textSubtle, direction = ChevronDirection.RIGHT, size = 14.dp)
    }
}

/** The small title. Its arrow says that the card opens. */
@Composable
private fun CardTitle(text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        // A long title goes over two lines rather than squeeze the arrow.
        Text(
            text = text,
            color = color,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f, fill = false)
        )
        EqhoChevronIcon(tint = color, direction = ChevronDirection.RIGHT, size = 12.dp, modifier = Modifier.size(12.dp))
    }
}

@Composable
private fun SpokenAndWords(amount: DictationAmount, strong: Color, soft: Color) {
    val figure = SpanStyle(color = strong, fontWeight = FontWeight.SemiBold)
    // Large text puts the words on a line of their own instead of squeezing them.
    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for ((value, unit) in listOf(
            formatStatsTime(amount.audioMs) to tr("spoken"),
            formatStatsWords(amount.words) to wordsUnit(amount.words)
        )) {
            Text(
                text = buildAnnotatedString {
                    withStyle(figure) { append(value) }
                    append(" $unit")
                },
                color = soft,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 1,
                modifier = Modifier.padding(end = if (unit == tr("spoken")) 12.dp else 0.dp)
            )
        }
    }
}

/** How long it took to speak the words, next to how long typing them takes. */
@Composable
internal fun SpeakingAndTyping(amount: DictationAmount) {
    val colors = LocalEqhoColors.current
    val longest = maxOf(amount.audioMs, amount.typedMs, 1L).toFloat()
    CompareLine(tr("Speaking"), amount.audioMs, amount.audioMs / longest, colors.accentLine)
    CompareLine(tr("Typing the same"), amount.typedMs, amount.typedMs / longest, colors.textSubtle.copy(alpha = 0.35f))
}

@Composable
private fun CompareLine(label: String, ms: Long, share: Float, color: Color) {
    val colors = LocalEqhoColors.current
    val width by animateFloatAsState(share.coerceIn(0.01f, 1f), tween(CHART_MS), label = "share")
    Column(modifier = Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = label, color = colors.textMuted, fontSize = 13.sp, lineHeight = 18.sp)
            Text(
                text = formatStatsTime(ms),
                color = colors.text,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth(width)
                .height(12.dp)
                .background(color, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp))
        )
    }
}

private fun barLetters(bars: List<StatsBar>): List<String> = bars.map { weekdayLetter(it.lastDay) }

/** Android's shortest name of the day, where that is one letter in the right script. */
internal fun weekdayLetter(day: Long): String {
    val weekday = LocalDate.ofEpochDay(day).dayOfWeek.ordinal
    return when (AppLanguage.code) {
        // Android has the numbers 1 to 7 and the English letters here.
        "az" -> "BÇÇCCŞB"[weekday].toString()
        "ur" -> "پمبججہا"[weekday].toString()
        // Two or three letters for some days, too wide for these bars.
        "hu", "sq", "th", "lo" -> dayText(day, WeekdayLetter).take(1)
        else -> dayText(day, WeekdayLetter)
    }.uppercase(AppLanguage.locale)
}

/**
 * Bars on one baseline. [strong] is the bar in full blue. With [valueText], that bar and the
 * longest one show their number. Names and numbers that would touch each other are left out.
 */
@Composable
internal fun UsageBars(
    values: List<Long>,
    labels: List<String>,
    strong: Int,
    plotHeight: Dp,
    modifier: Modifier = Modifier,
    maxBarWidth: Dp = 24.dp,
    valueText: ((Long) -> String)? = null,
    growIn: Boolean = false
) {
    if (LocalLayoutDirection.current == LayoutDirection.Rtl) {
        // The oldest bar is at the right, where the eye starts.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            UsageBars(
                values.reversed(), labels.reversed(), values.lastIndex - strong, plotHeight, modifier, maxBarWidth, valueText, growIn
            )
        }
        return
    }
    val colors = LocalEqhoColors.current
    val measurer = rememberTextMeasurer()
    val small = EqhoTextStyles.Base.copy(fontSize = 11.sp, color = colors.textSubtle)
    val bold = small.copy(color = colors.text, fontWeight = FontWeight.SemiBold)
    val lineHeight = with(LocalDensity.current) { 14.sp.toDp() }
    val valueSpace = if (valueText == null) 0.dp else lineHeight + 4.dp
    var grown by remember { mutableStateOf(!growIn) }
    LaunchedEffect(Unit) { grown = true }
    val longest = values.max().coerceAtLeast(1L)
    val shares = values.mapIndexed { index, value ->
        key(index) { animateFloatAsState(if (grown) value.toFloat() / longest else 0f, tween(CHART_MS), label = "bar") }
    }
    Canvas(modifier = modifier.height(valueSpace + plotHeight + 6.dp + lineHeight)) {
        val slot = size.width / values.size
        val width = minOf(maxBarWidth.toPx(), slot * 0.62f)
        val base = (valueSpace + plotHeight).toPx()
        val radius = minOf(4.dp.toPx(), width / 2f)
        if (valueText != null) {
            drawLine(colors.border, Offset(0f, base), Offset(size.width, base), strokeWidth = 0.8.dp.toPx())
        }
        values.forEachIndexed { index, value ->
            val height = maxOf(shares[index].value * plotHeight.toPx(), if (value > 0L) 4.dp.toPx() else 2.dp.toPx())
            val left = slot * index + (slot - width) / 2f
            val color = when {
                index == strong -> colors.chartStrong
                value == 0L -> colors.border
                else -> colors.chartSoft
            }
            val round = CornerRadius(minOf(radius, height))
            drawPath(
                Path().apply { addRoundRect(RoundRect(Rect(left, base - height, left + width, base), topLeft = round, topRight = round)) },
                color
            )
        }
        val order = listOf(strong) + values.indices.reversed().filter { it != strong }
        drawSpacedTexts(measurer, order.map { Triple(it, labels[it], if (it == strong) bold else small) }, slot) { base + 6.dp.toPx() }
        if (valueText != null) {
            val top = { index: Int -> base - shares[index].value * plotHeight.toPx() - lineHeight.toPx() - 3.dp.toPx() }
            val marked = listOf(strong, values.indexOf(values.max())).distinct().filter { values[it] > 0L }
            // A number must not lie on a higher bar next to its own.
            val clear = { index: Int, left: Float, right: Float ->
                val bottom = top(index) + lineHeight.toPx()
                values.indices.none { other ->
                    val otherLeft = slot * other + (slot - width) / 2f
                    other != index && otherLeft < right && otherLeft + width > left &&
                        base - shares[other].value * plotHeight.toPx() < bottom
                }
            }
            drawSpacedTexts(measurer, marked.map { Triple(it, valueText(values[it]), bold) }, slot, clear, top)
        }
    }
}

/** Centers each text on its bar, first come first served: one that would touch an earlier one is skipped. */
private fun DrawScope.drawSpacedTexts(
    measurer: TextMeasurer,
    texts: List<Triple<Int, String, TextStyle>>,
    slot: Float,
    clear: (index: Int, left: Float, right: Float) -> Boolean = { _, _, _ -> true },
    top: (Int) -> Float
) {
    val taken = mutableListOf<ClosedFloatingPointRange<Float>>()
    val gap = 4.dp.toPx()
    for ((index, text, style) in texts) {
        if (text.isEmpty()) continue
        // The bars are laid out left to right in every language, the texts keep their own direction.
        val measured = measurer.measure(text, style.copy(textDirection = TextDirection.Content), softWrap = false, maxLines = 1)
        val width = measured.size.width.toFloat()
        val left = (slot * (index + 0.5f) - width / 2f).coerceIn(0f, maxOf(0f, size.width - width))
        if (taken.any { left - gap < it.endInclusive && left + width + gap > it.start }) continue
        if (!clear(index, left, left + width)) continue
        taken += left..(left + width)
        drawText(measured, topLeft = Offset(left, top(index).coerceAtLeast(0f)))
    }
}

/** The week as a voice wave: one rounded bar per day, centered, today in white. */
@Composable
private fun UsageWave(values: List<Long>, labels: List<String>, modifier: Modifier, today: Int = values.lastIndex) {
    if (LocalLayoutDirection.current == LayoutDirection.Rtl) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            UsageWave(values.reversed(), labels.reversed(), modifier, today = 0)
        }
        return
    }
    val measurer = rememberTextMeasurer()
    val small = EqhoTextStyles.Base.copy(fontSize = 11.sp, color = Color.White)
    val bold = small.copy(fontWeight = FontWeight.SemiBold)
    val lineHeight = with(LocalDensity.current) { 14.sp.toDp() }
    Canvas(modifier = modifier.height(76.dp + 6.dp + lineHeight)) {
        val slot = size.width / values.size
        val width = minOf(28.dp.toPx(), slot * 0.7f)
        val longest = values.max().coerceAtLeast(1L).toFloat()
        values.forEachIndexed { index, value ->
            val height = maxOf(value / longest * 76.dp.toPx(), 8.dp.toPx())
            drawRoundRect(
                color = Color.White.copy(alpha = if (index == today) 1f else 0.42f),
                topLeft = Offset(slot * index + (slot - width) / 2f, (76.dp.toPx() - height) / 2f),
                size = Size(width, height),
                cornerRadius = CornerRadius(minOf(width, height) / 2f)
            )
        }
        val texts = values.indices.sortedBy { kotlin.math.abs(it - today) }
            .map { Triple(it, labels[it], if (it == today) bold else small) }
        drawSpacedTexts(measurer, texts, slot) { 82.dp.toPx() }
    }
}

@Composable
private fun UsageLine(values: List<Long>, modifier: Modifier) {
    val colors = LocalEqhoColors.current
    Canvas(modifier = modifier) {
        val inset = 5.dp.toPx()
        val longest = values.max().coerceAtLeast(1L).toFloat()
        val points = values.mapIndexed { index, value ->
            val place = if (layoutDirection == LayoutDirection.Rtl) values.lastIndex - index else index
            Offset(
                inset + (size.width - 2 * inset) * place / values.lastIndex,
                size.height - inset - (size.height - 2 * inset) * (value / longest)
            )
        }
        val path = Path().apply {
            moveTo(points.first().x, points.first().y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
        }
        drawPath(path, colors.accentLine, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(colors.surface, 6.dp.toPx(), points.last())
        drawCircle(colors.accentLine, 4.dp.toPx(), points.last())
    }
}

private const val CHART_MS = 320

/** From this text size on, things that sit side by side go below each other. */
private const val LARGE_TEXT = 1.3f
