package xyz.damt.eqho.ui

import xyz.damt.eqho.i18n.trIn
import xyz.damt.eqho.i18n.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.data.DictationAmount
import xyz.damt.eqho.data.DictationStats
import xyz.damt.eqho.data.StatsPeriod
import xyz.damt.eqho.data.UsageCardStyle
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors

private val StatsPeriod.label: String
    get() = when (this) {
        StatsPeriod.WEEK -> tr("Week")
        StatsPeriod.MONTH -> tr("Month")
        StatsPeriod.QUARTER -> tr("Quarter")
        StatsPeriod.YEAR -> tr("Year")
    }

private val UsageCardStyle.label: String
    get() = when (this) {
        UsageCardStyle.NUMBER -> tr("Big number")
        UsageCardStyle.WEEK -> tr("Week chart")
        UsageCardStyle.COMPARE -> tr("Speaking or typing")
        UsageCardStyle.BLUE -> tr("Blue card")
        UsageCardStyle.LINE -> tr("One line")
    }

/** Everything Eqho counted, and the place to choose how it looks on the Dictate tab. */
@Composable
internal fun YourNumbersScreen(
    stats: DictationStats,
    cardStyle: UsageCardStyle,
    onCardStyle: (UsageCardStyle) -> Unit,
    onClose: () -> Unit
) {
    val colors = LocalEqhoColors.current
    var period by rememberSaveable { mutableStateOf(StatsPeriod.WEEK) }
    BackHandler(onBack = onClose)
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.canvas)
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            RoundBackButton(onClick = onClose)
            Text(text = tr("Your numbers"), color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PeriodCard(stats, period, onPeriod = { period = it })
            val total = stats.total(period)
            if (total.savedMs > 0L) {
                NumbersCard(tr("Why you save time")) {
                    SpeakingAndTyping(total)
                    SmallNote(
                        tr("Based on typing {0} words a minute, the average on phones.", DictationAmount.TYPED_WORDS_PER_MINUTE),
                        Modifier.padding(top = 12.dp)
                    )
                }
            }
            NumbersCard(tr("All time")) {
                AllTimeRow(tr("Saved"), formatStatsTime(stats.allTime.savedMs))
                AllTimeRow(tr("Words"), formatStatsWords(stats.allTime.words))
                AllTimeRow(tr("Spoken"), formatStatsTime(stats.allTime.audioMs))
                if (stats.voiceNotes > 0L) AllTimeRow(tr("Voice notes read"), formatStatsWords(stats.voiceNotes))
            }
            CardChoice(stats, cardStyle, onCardStyle)
            Spacer(modifier = Modifier.navigationBarsPadding().height(16.dp))
        }
    }
}

@Composable
private fun PeriodCard(stats: DictationStats, period: StatsPeriod, onPeriod: (StatsPeriod) -> Unit) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    var metric by rememberSaveable { mutableStateOf(UsageMetric.SAVED) }
    var picked by rememberSaveable(period) { mutableIntStateOf(NONE) }
    val bars = remember(stats, period) { stats.bars(period) }
    val pickedBar = bars.getOrNull(picked)
    val value = metric.of(pickedBar?.amount ?: stats.total(period))
    val time = pickedBar?.let { barTime(period, it, stats.today) } ?: periodTime(period)

    val pick by rememberUpdatedState { index: Int ->
        if (index != picked) {
            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
            picked = index
        }
    }
    NumbersCard(title = null) {
        QuietSwitch(
            options = UsageMetric.entries.map { it.label },
            selectedIndex = metric.ordinal,
            onSelect = { metric = UsageMetric.entries[it] }
        )
        Row(
            modifier = Modifier.padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                BigFigure(metric.format(value), colors.text)
                Text(text = trIn("unit and time", "{0} {1}", metric.unit(value), time), color = colors.textMuted, fontSize = 13.sp, lineHeight = 18.sp)
            }
            PeriodChoice(period, onPeriod)
        }
        Box(modifier = Modifier.padding(top = 10.dp).height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
            key(period) {
                UsageBars(
                    values = bars.map { metric.of(it.amount) },
                    labels = barLabels(period, bars),
                    strong = if (pickedBar == null) bars.lastIndex else picked,
                    plotHeight = 96.dp,
                    valueText = metric::format,
                    growIn = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
            // Tap a bar, or slide a finger along them: thirty days are too thin to hit one by one.
            Row(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(bars.size, mirrored) {
                        detectTapGestures { at ->
                            val index = barAt(at.x, size.width, bars.size, mirrored)
                            pick(if (index == picked) NONE else index)
                        }
                    }
                    .pointerInput(bars.size, mirrored) {
                        detectHorizontalDragGestures { change, _ -> pick(barAt(change.position.x, size.width, bars.size, mirrored)) }
                    }
            ) {
                bars.forEachIndexed { index, bar ->
                    val amount = metric.of(bar.amount)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .semantics {
                                contentDescription =
                                    metric.format(amount) + " " + trIn("unit and time", "{0} {1}", metric.unit(amount), barTime(period, bar, stats.today))
                                role = Role.Button
                                selected = index == picked
                                onClick {
                                    pick(if (index == picked) NONE else index)
                                    true
                                }
                            }
                    )
                }
            }
        }
        stats.daysKnownSince?.takeIf { it > bars.first().lastDay }?.let { since ->
            SmallNote(tr("Before {0}, only the all time total was kept.", dayText(since, DayMonthShort)), Modifier.padding(top = 10.dp))
        }
    }
}

private fun barAt(x: Float, width: Int, count: Int, mirrored: Boolean): Int {
    val index = (x / width * count).toInt().coerceIn(0, count - 1)
    return if (mirrored) count - 1 - index else index
}

@Composable
private fun PeriodChoice(period: StatsPeriod, onPeriod: (StatsPeriod) -> Unit) {
    val colors = LocalEqhoColors.current
    var open by remember { mutableStateOf(false) }
    Box {
        EqhoTapArea(
            shape = RoundedCornerShape(8.dp),
            onClick = { open = true },
            role = Role.DropdownList,
            onClickLabel = tr("Change the time span")
        ) {
            ValueChip(text = period.label)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.surface,
            border = BorderStroke(0.8.dp, colors.border),
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            StatsPeriod.entries.forEach { option ->
                val chosen = option == period
                Row(
                    modifier = Modifier
                        .widthIn(min = 150.dp)
                        .heightIn(min = 48.dp)
                        .selectable(selected = chosen, role = Role.RadioButton) {
                            open = false
                            onPeriod(option)
                        }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = option.label,
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    if (chosen) EqhoCheckIcon(tint = colors.accentLine, size = 16.dp)
                }
            }
        }
    }
}

/** A switch without blue, so the bars below stay the only thing that stands out. */
@Composable
private fun QuietSwitch(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (colors.isDark) colors.canvas else colors.surfaceTertiary)
            .padding(3.dp)
    ) {
        options.forEachIndexed { index, label ->
            val chosen = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 42.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (!chosen) Color.Transparent else if (colors.isDark) colors.border else colors.surface)
                    .selectable(selected = chosen, role = Role.Tab) {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        onSelect(index)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (chosen) colors.text else colors.textMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun CardChoice(stats: DictationStats, chosen: UsageCardStyle, onChoose: (UsageCardStyle) -> Unit) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    NumbersCard(tr("Card on Dictate"), sidePadding = false) {
        SmallNote(tr("Pick how your numbers look there."), Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 12.dp))
        LazyRow(
            state = rememberLazyListState(initialFirstVisibleItemIndex = chosen.ordinal),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(UsageCardStyle.entries) { style ->
                val selected = style == chosen
                val shape = RoundedCornerShape(12.dp)
                Column(
                    modifier = Modifier
                        .width(PREVIEW_WIDTH)
                        .clip(shape)
                        .selectable(selected = selected, role = Role.RadioButton) {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                            onChoose(style)
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = PREVIEW_WIDTH, height = PREVIEW_HEIGHT)
                            .clip(shape)
                            .background(if (colors.isDark) colors.canvas else colors.surfaceTertiary)
                            .border(if (selected) 1.5.dp else 0.8.dp, if (selected) colors.textSubtle else colors.border, shape)
                            .clearAndSetSemantics {},
                        contentAlignment = Alignment.Center
                    ) {
                        // The real card with the real numbers, only smaller. Large text would not fit in here.
                        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density)) {
                            UsageCard(
                                style = style,
                                stats = stats,
                                modifier = Modifier
                                    .wrapContentSize(unbounded = true)
                                    .scale(PREVIEW_SCALE)
                                    .requiredWidth(332.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.padding(top = 8.dp).heightIn(min = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (selected) {
                            Box(
                                modifier = Modifier.size(16.dp).background(colors.accentFill, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                EqhoCheckIcon(tint = Color.White, size = 11.dp)
                            }
                        }
                        Text(
                            text = style.label,
                            color = if (selected) colors.text else colors.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NumbersCard(title: String?, sidePadding: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(12.dp)
    val side = if (sidePadding) 16.dp else 0.dp
    Surface(modifier = Modifier.fillMaxWidth().border(0.8.dp, colors.borderSubtle, shape), shape = shape, color = colors.surface) {
        Column(modifier = Modifier.padding(horizontal = side, vertical = 14.dp)) {
            if (title != null) {
                Text(
                    text = title,
                    color = colors.text,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 16.dp - side)
                )
            }
            content()
        }
    }
}

@Composable
private fun AllTimeRow(label: String, value: String) {
    val colors = LocalEqhoColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = colors.textMuted, fontSize = 14.sp, lineHeight = 18.sp)
        Text(
            text = value,
            color = colors.text,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            style = EqhoTextStyles.Tabular
        )
    }
}

@Composable
private fun SmallNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = LocalEqhoColors.current.textMuted,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        style = EqhoTextStyles.Paragraph,
        modifier = modifier
    )
}

private const val NONE = -1
private val PREVIEW_WIDTH = 152.dp
private val PREVIEW_HEIGHT = 120.dp
private const val PREVIEW_SCALE = 0.42f
