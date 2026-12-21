package xyz.damt.eqho.ui.status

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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.EqhoCheckIcon
import xyz.damt.eqho.ui.EqhoLinearProgressBar
import xyz.damt.eqho.ui.EqhoPrimaryButton

/**
 * "Finish setup" card (android redesign spec, section 3.1).
 * Replaces the two old yellow notice banners: neutral surface, no warning colors.
 * Shows only while setup is incomplete and disappears once both steps are done.
 */
@Composable
fun SetupChecklistCard(
    micAllowed: Boolean,
    modelInstalled: Boolean,
    downloadingPercent: Int?,
    modelSizeMb: Long?,
    minimumGb: Int?,
    onAllowMic: () -> Unit,
    onDownloadModel: () -> Unit,
    onChooseAnotherModel: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val stepsDone = (if (micAllowed) 1 else 0) + (if (modelInstalled) 1 else 0)
    val cardShape = RoundedCornerShape(12.dp)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, cardShape),
        shape = cardShape,
        color = colors.surface
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, top = 13.dp, bottom = 11.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Finish setup",
                    color = colors.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "$stepsDone of $EQHO_SETUP_STEP_COUNT",
                    color = colors.textMuted,
                    fontSize = 12.sp
                )
            }

            RowDivider()

            SetupStepRow(
                done = micAllowed,
                title = "Microphone",
                subtitle = if (micAllowed) "Allowed" else "To hear you dictate"
            ) {
                if (!micAllowed) {
                    EqhoPrimaryButton(
                        text = "Allow",
                        onClick = onAllowMic,
                        compact = true
                    )
                }
            }

            RowDivider()

            SetupStepRow(
                done = modelInstalled,
                title = "Offline model",
                subtitle = when {
                    modelSizeMb == null -> minimumGb?.let { "This language needs $it GB of RAM." }
                        ?: "Choose a supported language."
                    modelInstalled -> "Installed"
                    downloadingPercent != null -> "$downloadingPercent% of $modelSizeMb MB"
                    else -> "$modelSizeMb MB · stays on your phone"
                }
            ) {
                if (!modelInstalled && downloadingPercent == null) {
                    EqhoPrimaryButton(
                        text = if (modelSizeMb == null) "Choose language" else "Download",
                        onClick = if (modelSizeMb == null) onChooseAnotherModel else onDownloadModel,
                        compact = true
                    )
                }
            }

            when {
                !modelInstalled && downloadingPercent != null -> Column(
                    modifier = Modifier.padding(start = 46.dp, end = 14.dp, bottom = 12.dp)
                ) {
                    EqhoLinearProgressBar(
                        progressFraction = (downloadingPercent / 100f).coerceIn(0.02f, 1f)
                    )
                }

                !modelInstalled && modelSizeMb != null -> Text(
                    text = "Choose another model",
                    color = colors.accentLine,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .padding(start = 40.dp, end = 14.dp, bottom = 2.dp)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button, onClick = onChooseAnotherModel)
                        .wrapContentHeight(Alignment.CenterVertically)
                        .padding(horizontal = 6.dp)
                )

                else -> Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

/** Hairline divider aligned with the step text (indented past the mark circle). */
@Composable
private fun RowDivider() {
    val colors = LocalEqhoColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 46.dp, end = 14.dp)
            .height(0.8.dp)
            .background(colors.borderSubtle)
    )
}

/** One setup step: mark circle (done = filled accent circle with a check), title + helper, action. */
@Composable
private fun SetupStepRow(
    done: Boolean,
    title: String,
    subtitle: String,
    trailing: (@Composable () -> Unit)?
) {
    val colors = LocalEqhoColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (done) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(colors.accentLine),
                contentAlignment = Alignment.Center
            ) {
                EqhoCheckIcon(tint = colors.canvas, size = 12.dp)
            }
        } else {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, colors.textSubtle, CircleShape)
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                style = TextStyle(lineBreak = LineBreak.Paragraph)
            )
        }

        if (trailing != null) {
            trailing()
        }
    }
}
