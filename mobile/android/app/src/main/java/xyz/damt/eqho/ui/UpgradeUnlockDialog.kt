package xyz.damt.eqho.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import xyz.damt.eqho.R
import xyz.damt.eqho.entitlement.EntitlementProvider
import xyz.damt.eqho.entitlement.WeeklyQuotaSnapshot
import xyz.damt.eqho.theme.LocalEqhoColors

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Calm, transparent one-time unlock dialog for Eqho Unlimited via Google Play.
 * Uses the dedicated Eqho Unlimited infinity emblem, Phosphor benefit icons,
 * and a currency-safe centered price display (no subscriptions, no ads).
 */
@Composable
fun UpgradeUnlockDialog(
    entitlementProvider: EntitlementProvider,
    weeklyQuota: WeeklyQuotaSnapshot,
    onPurchaseStarted: () -> Unit = {},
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
                .padding(horizontal = 20.dp),
            shape = RoundedCornerShape(18.dp),
            color = colors.surface,
            border = BorderStroke(0.9.dp, colors.border)
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                // Subtle top-right close icon
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 12.dp, end = 12.dp)
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !offer.isPurchaseInProgress) {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                            onDismiss()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    EqhoCloseIcon(tint = colors.textMuted, size = 18.dp)
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 22.dp, end = 22.dp, top = 26.dp, bottom = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Eqho Unlimited obsidian infinity emblem
                    Surface(
                        modifier = Modifier
                            .size(68.dp)
                            .border(1.dp, colors.border, RoundedCornerShape(16.dp)),
                        shape = RoundedCornerShape(16.dp),
                        color = colors.canvas
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.eqho_unlimited_emblem),
                            contentDescription = "Eqho Unlimited",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = "Eqho Unlimited",
                        color = colors.text,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = if (isPro) {
                            "Thank you for supporting private offline voice typing."
                        } else {
                            "Pay once. Yours forever."
                        },
                        color = colors.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        textAlign = TextAlign.Center
                    )

                    if (!isPro) {
                        Spacer(modifier = Modifier.height(18.dp))

                        // Concise 1-line benefits with bundled Phosphor icons
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(13.dp))
                                .background(colors.canvas)
                                .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(13.dp))
                                .padding(horizontal = 15.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            UpgradeBenefitRow(
                                icon = { EqhoInfinityIcon(tint = colors.accentLine, size = 17.dp) },
                                text = "Unlimited weekly dictation"
                            )
                            UpgradeBenefitRow(
                                icon = { EqhoDevicesIcon(tint = colors.accentLine, size = 17.dp) },
                                text = "All your Android devices · Google Play"
                            )
                            UpgradeBenefitRow(
                                icon = { EqhoShieldCheckIcon(tint = colors.accentLine, size = 17.dp) },
                                text = "No subscriptions, no ads, ever"
                            )
                        }

                        // Option B: quiet flat notice ONLY when the 60-minute weekly limit is actually hit
                        if (weeklyQuota.isLimitReached) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = "60 / 60 min limit reached · ${weeklyQuota.formatResetLabel(System.currentTimeMillis())}",
                                color = colors.warning,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Dedicated centered price block (scales cleanly for every world currency)
                        if (offer.hasActiveDiscount) {
                            val discountLabel = offer.discountPercent?.let { pct ->
                                "Launch offer · $pct% off"
                            } ?: "Launch offer"
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = colors.canvas,
                                border = BorderStroke(1.dp, colors.accentLine)
                            ) {
                                Text(
                                    text = discountLabel,
                                    color = colors.text,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            val fullPrice = offer.formattedFullPrice
                            if (offer.hasActiveDiscount && !fullPrice.isNullOrBlank()) {
                                Text(
                                    text = fullPrice,
                                    color = colors.textSubtle,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Normal,
                                    textDecoration = TextDecoration.LineThrough,
                                    modifier = Modifier.padding(bottom = 2.dp)
                                )
                            }
                            Text(
                                text = offer.formattedPrice,
                                color = colors.text,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        Text(
                            text = "One-time purchase via Google Play",
                            color = colors.textSubtle,
                            fontSize = 11.5.sp,
                            textAlign = TextAlign.Center
                        )
                    }

                    if (!offer.statusMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = offer.statusMessage!!,
                            color = if (isPro) colors.accentLine else colors.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            textAlign = TextAlign.Center
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    if (isPro) {
                        EqhoPrimaryButton(
                            text = "Done",
                            onClick = onDismiss,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        )
                    } else {
                        EqhoPrimaryButton(
                            text = when {
                                offer.isPurchaseInProgress -> "Opening Google Play…"
                                offer.isPendingPurchase -> "Purchase pending…"
                                else -> "Unlock Unlimited"
                            },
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
                    }
                }
            }
        }
    }
}

@Composable
private fun UpgradeBenefitRow(
    icon: @Composable () -> Unit,
    text: String
) {
    val colors = LocalEqhoColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        icon()
        Text(
            text = text,
            color = colors.text,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
    }
}
