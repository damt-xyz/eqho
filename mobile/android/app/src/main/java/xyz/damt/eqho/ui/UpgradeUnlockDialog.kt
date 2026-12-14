package xyz.damt.eqho.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import xyz.damt.eqho.entitlement.EntitlementProvider
import xyz.damt.eqho.entitlement.WeeklyQuotaSnapshot
import xyz.damt.eqho.theme.LocalEqhoColors

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Calm, transparent one-time unlock dialog for Eqho Unlimited ($4.99 launch price via Google Play).
 * No subscriptions, no ads, no dark patterns.
 */
@Composable
fun UpgradeUnlockDialog(
    entitlementProvider: EntitlementProvider,
    weeklyQuota: WeeklyQuotaSnapshot,
    onPurchaseStarted: () -> Unit = {},
    onRestoreTapped: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val isPro by entitlementProvider.isPro.collectAsState()
    val offer by entitlementProvider.offerState.collectAsState()

    LaunchedEffect(Unit) {
        entitlementProvider.clearStatusMessage()
        entitlementProvider.refreshPurchases(userInitiated = false)
    }

    Dialog(
        onDismissRequest = {
            if (!offer.isPurchaseInProgress) onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            shape = RoundedCornerShape(16.dp),
            color = colors.surface,
            border = androidx.compose.foundation.BorderStroke(0.8.dp, colors.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .size(48.dp)
                        .border(0.8.dp, colors.border, RoundedCornerShape(14.dp)),
                    shape = RoundedCornerShape(14.dp),
                    color = colors.canvas
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        EqhoBrandMark(
                            modifier = Modifier.size(26.dp),
                            contentDescription = "Eqho"
                        )
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = if (isPro) "Eqho Unlimited" else "Unlock Eqho Unlimited",
                        color = colors.text,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (isPro) {
                            "Thank you for supporting private offline voice typing."
                        } else {
                            "Pay once. Yours forever. No subscription, no ads."
                        },
                        color = colors.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        textAlign = TextAlign.Center
                    )
                    if (!isPro && offer.hasActiveDiscount) {
                        Spacer(modifier = Modifier.height(4.dp))
                        val discountLabel = offer.discountPercent?.let { pct ->
                            "Launch offer · $pct% off"
                        } ?: "Launch offer"
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.canvas,
                            border = androidx.compose.foundation.BorderStroke(1.dp, colors.accentLine)
                        ) {
                            Text(
                                text = discountLabel,
                                color = colors.text,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                if (!isPro) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.canvas)
                            .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        UpgradeBenefitRow("Unlimited weekly transcription (removes 60 min/week cap)")
                        UpgradeBenefitRow("All local Whisper models & 21 verified languages")
                        UpgradeBenefitRow("100% offline forever · tied to your Google Play account")
                    }

                    // Honest current allowance status
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surfaceTertiary)
                            .border(
                                0.8.dp,
                                if (weeklyQuota.isLimitReached) colors.warning.copy(alpha = 0.65f) else colors.borderSubtle,
                                RoundedCornerShape(10.dp)
                            )
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = weeklyQuota.formatUsageSummary(),
                            color = if (weeklyQuota.isLimitReached) colors.warning else colors.text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                        Text(
                            text = weeklyQuota.formatResetLabel(System.currentTimeMillis()),
                            color = colors.textMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            textAlign = TextAlign.End
                        )
                    }
                }

                if (!offer.statusMessage.isNullOrBlank()) {
                    Text(
                        text = offer.statusMessage!!,
                        color = if (isPro) colors.accentLine else colors.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        textAlign = TextAlign.Center
                    )
                }

                if (isPro) {
                    EqhoPrimaryButton(
                        text = "Done",
                        onClick = onDismiss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    )
                } else {
                    val ctaLabel = when {
                        offer.isPurchaseInProgress -> AnnotatedString("Opening Google Play…")
                        offer.isPendingPurchase -> AnnotatedString("Purchase pending…")
                        else -> buildUnlockPriceLabel(
                            prefix = "Unlock Unlimited · ",
                            offer = offer,
                            strikethroughColor = Color.White.copy(alpha = 0.72f)
                        )
                    }
                    EqhoPrimaryButton(
                        text = ctaLabel,
                        enabled = !offer.isPurchaseInProgress && !offer.isPendingPurchase,
                        onClick = {
                            val activity = context.findActivity()
                            if (activity != null) {
                                onPurchaseStarted()
                                entitlementProvider.launchPurchase(activity)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    )

                    HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Restore purchase",
                            color = colors.accentLine,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !offer.isPurchaseInProgress) {
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    onRestoreTapped()
                                    entitlementProvider.refreshPurchases(userInitiated = true)
                                }
                                .padding(horizontal = 6.dp, vertical = 8.dp)
                        )
                        Text(
                            text = "Not now",
                            color = colors.textMuted,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !offer.isPurchaseInProgress) {
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    onDismiss()
                                }
                                .padding(horizontal = 6.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UpgradeBenefitRow(text: String) {
    val colors = LocalEqhoColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        EqhoCheckIcon(tint = colors.accentLine, size = 14.dp)
        Text(
            text = text,
            color = colors.text,
            fontSize = 12.sp,
            lineHeight = 17.sp
        )
    }
}
