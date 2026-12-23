package xyz.damt.eqho.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.data.DictationAmount
import xyz.damt.eqho.data.DictationStats
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors
import java.util.Locale

/** "24 min", "1 h 5 min", and whole hours from 10 h on. Anything above zero is at least a minute. */
internal fun formatStatsTime(ms: Long): String {
    if (ms <= 0L) return "0 min"
    val minutes = ((ms + 30_000L) / 60_000L).coerceAtLeast(1L)
    val hours = minutes / 60L
    val rest = minutes % 60L
    return when {
        hours == 0L -> "$rest min"
        hours >= 10L -> "${(minutes + 30L) / 60L} h"
        rest == 0L -> "$hours h"
        else -> "$hours h $rest min"
    }
}

internal fun formatStatsWords(words: Long): String = "%,d".format(Locale.US, words)

internal fun allTimeText(allTime: DictationAmount): String {
    val words = if (allTime.words == 1L) "1 word" else "${formatStatsWords(allTime.words)} words"
    return "All time: ${formatStatsTime(allTime.audioMs)}, $words"
}

/** What was transcribed in the last seven days and the typing time it saved. */
@Composable
internal fun DictationStatsCard(stats: DictationStats, modifier: Modifier = Modifier) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, shape),
        shape = shape,
        color = colors.surface
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                text = "Last 7 days",
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            if (stats.allTime == DictationAmount()) {
                Spacer(modifier = Modifier.height(4.dp))
                SmallPrint("Your minutes, words and time saved will show here.")
                return@Column
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val week = stats.lastSevenDays
                Figure(formatStatsTime(week.audioMs), "Transcribed", Modifier.weight(1f))
                Figure(formatStatsWords(week.words), "Words", Modifier.weight(1f))
                Figure(formatStatsTime(week.savedMs), "Time saved", Modifier.weight(1f))
            }
            Spacer(modifier = Modifier.height(10.dp))
            SmallPrint(allTimeText(stats.allTime))
            SmallPrint("Time saved compares with typing ${DictationAmount.TYPED_WORDS_PER_MINUTE} words a minute.")
        }
    }
}

@Composable
private fun Figure(value: String, label: String, modifier: Modifier) {
    val colors = LocalEqhoColors.current
    Column(modifier = modifier.semantics(mergeDescendants = true) {}) {
        Text(
            text = value,
            color = colors.text,
            fontSize = 18.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            style = EqhoTextStyles.Tabular
        )
        Text(text = label, color = colors.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
    }
}

@Composable
private fun SmallPrint(text: String) {
    Text(
        text = text,
        color = LocalEqhoColors.current.textMuted,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        style = EqhoTextStyles.TabularParagraph
    )
}
