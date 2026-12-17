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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.R
import xyz.damt.eqho.entitlement.EntitlementProvider
import xyz.damt.eqho.entitlement.WeeklyQuotaSnapshot
import xyz.damt.eqho.theme.LocalEqhoColors
import kotlin.math.ceil

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private val DAY_MS = 24L * 60L * 60L * 1000L

/**
 * "You used your 60 free minutes this week. They reset in 3 days." built from the live quota:
 * the minutes come from the limit and the day count from the actual reset time, never hardcoded.
 */
internal fun limitReachedMessage(quota: WeeklyQuotaSnapshot, nowMs: Long): String {
    val days = if (quota.cycleActive && quota.resetsAtMs > nowMs) {
        ceil((quota.resetsAtMs - nowMs).toDouble() / DAY_MS).toLong()
    } else {
        0L
    }
    val resetLine = when (days) {
        0L -> "They reset soon."
        1L -> "They reset in 1 day."
        else -> "They reset in $days days."
    }
    return "You used your ${quota.limitMinutes} free minutes this week.\n$resetLine"
}

/**
 * Eqho Unlimited unlock sheet: one centered axis from the emblem to the two equal buttons.
 * Prices come only from Play Billing (the offer already carries the original full price when a
 * launch discount is active). The FOSS flavor reports pro and shows no price UI at all.
 */
@OptIn(ExperimentalMaterial3Api::class)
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

    ModalBottomSheet(
        onDismissRequest = { if (!offer.isPurchaseInProgress) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.surface,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, start = 20.dp, end = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Handle
            Box(
                modifier = Modifier
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.border)
            )
            Spacer(modifier = Modifier.height(12.dp))

            // Eqho Unlimited emblem in a rounded tile
            Surface(
                modifier = Modifier.size(72.dp),
                shape = RoundedCornerShape(18.dp),
                color = colors.canvas,
                border = BorderStroke(1.dp, colors.border)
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
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            val message = if (isPro) {
                "Thank you for supporting private offline voice typing."
            } else if (weeklyQuota.isLimitReached) {
                limitReachedMessage(weeklyQuota, System.currentTimeMillis())
            } else {
                "Dictate as much as you like.\nPay once and keep it."
            }
            Text(
                text = message,
                color = colors.textMuted,
                fontSize = 13.5.sp,
                lineHeight = 19.5.sp,
                textAlign = TextAlign.Center,
                style = TextStyle(lineBreak = LineBreak.Paragraph)
            )

            if (!isPro) {
                // Price row: struck-through full price, the current price large, launch tag.
                // Hidden until Play answers with a real price; the hardcoded fallback is never shown.
                if (offer.isStoreProductReady && offer.formattedPrice.isNotBlank()) {
                    Row(
                        modifier = Modifier.padding(top = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val fullPrice = offer.formattedFullPrice
                        if (offer.hasActiveDiscount && !fullPrice.isNullOrBlank()) {
                            Text(
                                text = fullPrice,
                                color = colors.textSubtle,
                                fontSize = 16.sp,
                                textDecoration = TextDecoration.LineThrough,
                                modifier = Modifier.alignByBaseline()
                            )
                        }
                        Text(
                            text = offer.formattedPrice,
                            color = colors.text,
                            fontSize = 32.sp,
                            lineHeight = 32.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.4).sp,
                            modifier = Modifier.alignByBaseline()
                        )
                        if (offer.hasActiveDiscount) {
                            Text(
                                text = "Launch price",
                                color = colors.accentLine,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .alignByBaseline()
                                    .border(1.dp, colors.accentLine, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 9.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                // Two check lines
                Column(
                    modifier = Modifier.padding(top = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    UnlockCheckLine(text = "Unlimited dictation, paid once")
                    UnlockCheckLine(text = "No subscription, no ads")
                }

                // Two equal-width buttons
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    EqhoSecondaryButton(
                        text = "Not now",
                        onClick = onDismiss,
                        enabled = !offer.isPurchaseInProgress,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    )
                    EqhoPrimaryButton(
                        text = when {
                            offer.isPurchaseInProgress -> "Opening Google Play…"
                            offer.isPendingPurchase -> "Purchase pending…"
                            // "Unlock" alone until Play answers with a real price.
                            else -> unlockButtonLabel(offer)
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
                            .weight(1f)
                            .height(44.dp)
                    )
                }

                // Footer + restore link
                Column(
                    modifier = Modifier.padding(top = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (offer.hasActiveDiscount) {
                        Text(
                            text = "Launch price, for a limited time",
                            color = colors.textSubtle,
                            fontSize = 11.5.sp,
                            lineHeight = 18.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                    Text(
                        text = "One-time purchase through Google Play",
                        color = colors.textSubtle,
                        fontSize = 11.5.sp,
                        lineHeight = 18.sp,
                        textAlign = TextAlign.Center
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clickable {
                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                entitlementProvider.refreshPurchases(userInitiated = true)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Restore purchase",
                            color = colors.accentLine,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            } else {
                EqhoPrimaryButton(
                    text = "Done",
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 18.dp)
                        .height(44.dp)
                )
            }

            if (!offer.statusMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = offer.statusMessage!!,
                    color = if (isPro) colors.accentLine else colors.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    textAlign = TextAlign.Center,
                    style = TextStyle(lineBreak = LineBreak.Paragraph)
                )
            }
        }
    }
}

@Composable
private fun UnlockCheckLine(text: String) {
    val colors = LocalEqhoColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        EqhoCheckIcon(tint = colors.accentLine, size = 16.dp)
        Text(
            text = text,
            color = colors.text,
            fontSize = 13.5.sp,
            lineHeight = 18.sp
        )
    }
}
