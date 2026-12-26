package xyz.damt.eqho.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import xyz.damt.eqho.R
import xyz.damt.eqho.entitlement.BillingOfferState
import xyz.damt.eqho.entitlement.EntitlementProvider
import xyz.damt.eqho.entitlement.WeeklyQuotaSnapshot
import xyz.damt.eqho.i18n.tr
import xyz.damt.eqho.i18n.trCount
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
        0L -> tr("They reset soon.")
        else -> trCount(days, "They reset in {0} day.", "They reset in {0} days.")
    }
    return tr("You used your {0} free minutes this week.\n{1}", quota.limitMinutes, resetLine)
}

/** What the unlock screen shows. */
private enum class UnlockPhase { BUY, CHECKOUT, UNLOCKED }

private val SHEET_RADIUS = 24.dp

/** From the top of the sheet to the middle of the picture, where the pill comes from. */
private val PICTURE_CENTER = 62.dp

/** Where the sign stays, as a share of the screen height: above Google's payment window. */
private const val SIGN_CENTER = 0.325f

/**
 * Eqho Unlimited: a buy sheet that grows to the full screen when the purchase starts.
 *
 * Its picture makes room for the dictation pill, which stays in sight above Google's payment
 * window and opens into an infinity sign once Eqho is unlocked ([UnlockMotion]). A cancelled
 * purchase leads back to the buy sheet. Prices come only from Play Billing. The FOSS flavor
 * reports pro and never opens this sheet.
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
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val isPro by entitlementProvider.isPro.collectAsState()
    val offer by entitlementProvider.offerState.collectAsState()
    val animated = remember {
        animationsEnabledFor(
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        )
    }
    val phase = when {
        isPro -> UnlockPhase.UNLOCKED
        offer.isPurchaseInProgress -> UnlockPhase.CHECKOUT
        else -> UnlockPhase.BUY
    }
    // Two clocks in seconds. Everything on the screen follows from them.
    val opening = remember { Animatable(if (phase == UnlockPhase.BUY) 0f else UnlockMotion.OPENING_S) }
    val ending = remember { Animatable(if (phase == UnlockPhase.UNLOCKED) UnlockMotion.ENDING_S else 0f) }
    val showsSign by remember { derivedStateOf { opening.value > 0f } }
    val showsBuy by remember { derivedStateOf { UnlockMotion.buyAlpha(opening.value) > 0f } }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val close: () -> Unit = {
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }

    LaunchedEffect(Unit) {
        entitlementProvider.clearStatusMessage()
        entitlementProvider.refreshPurchases(userInitiated = false)
        warmUpUnlimitedSign()
    }

    LaunchedEffect(phase) {
        when (phase) {
            UnlockPhase.BUY -> {
                ending.snapTo(0f)
                opening.runTo(0f, animated)
            }
            UnlockPhase.CHECKOUT -> opening.runTo(UnlockMotion.OPENING_S, animated)
            UnlockPhase.UNLOCKED -> {
                if (ending.value >= UnlockMotion.ENDING_S) return@LaunchedEffect
                opening.runTo(UnlockMotion.OPENING_S, animated)
                // Google's window has to be gone, or the ending plays behind it.
                lifecycleOwner.lifecycle.withResumed { }
                if (animated) delay(UnlockMotion.ENDING_DELAY_MS)
                launch {
                    if (animated) delay((UnlockMotion.SIGN_OPEN_S * 1000).toLong())
                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.CONFIRM)
                }
                ending.runTo(UnlockMotion.ENDING_S, animated)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RectangleShape,
        containerColor = Color.Transparent,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        StatusBarFollowsSheet(isFull = { UnlockMotion.growth(opening.value) > 0.95f })
        GrowingSheet(
            opening = { opening.value },
            ending = { ending.value },
            buy = {
                if (showsBuy) {
                    BuyContent(
                        offer = offer,
                        weeklyQuota = weeklyQuota,
                        // While the content fades out its button keeps its look and does nothing.
                        onBuy = {
                            val activity = context.findActivity()
                            if (phase == UnlockPhase.BUY && activity != null) {
                                onPurchaseStarted()
                                entitlementProvider.launchPurchase(activity)
                            }
                        },
                        onNotNow = close,
                        onRestore = {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                            entitlementProvider.refreshPurchases(userInitiated = true)
                        }
                    )
                }
            },
            sign = {
                if (showsSign) {
                    val waiting = tr("Opening Google Play…")
                    UnlimitedSign(
                        phase = phase,
                        flowSeconds = if (phase == UnlockPhase.CHECKOUT) 60f else 9f,
                        morph = { UnlockMotion.morph(ending.value) },
                        energy = { UnlockMotion.energy(ending.value) },
                        lightSpeed = { UnlockMotion.lightSpeed(ending.value) },
                        isDark = colors.isDark,
                        animated = animated,
                        modifier = Modifier
                            .fillMaxSize()
                            .semantics {
                                if (phase == UnlockPhase.CHECKOUT) {
                                    contentDescription = waiting
                                    liveRegion = LiveRegionMode.Polite
                                }
                            }
                    )
                }
            },
            texts = {
                if (phase == UnlockPhase.UNLOCKED) {
                    UnlockedTexts(textIn = { UnlockMotion.textIn(ending.value, it) }, onDone = close)
                }
            }
        )
    }
}

/** Above the scrim the clock and icons are white. On the full screen they need the app's own color. */
@Composable
private fun StatusBarFollowsSheet(isFull: () -> Boolean) {
    val view = LocalView.current
    val isDark = LocalEqhoColors.current.isDark
    LaunchedEffect(view, isDark) {
        val window = generateSequence(view.parent) { it.parent }
            .filterIsInstance<DialogWindowProvider>()
            .firstOrNull()?.window ?: return@LaunchedEffect
        val bars = WindowCompat.getInsetsController(window, view)
        val aboveScrim = bars.isAppearanceLightStatusBars
        snapshotFlow { isFull() }.collect { bars.isAppearanceLightStatusBars = if (it) !isDark else aboveScrim }
    }
}

private suspend fun Animatable<Float, AnimationVector1D>.runTo(target: Float, animated: Boolean) {
    if (!animated) {
        snapTo(target)
        return
    }
    val seconds = abs(target - value)
    animateTo(target, tween((seconds * 1000).roundToInt(), easing = LinearEasing))
}

/** Places the three parts of the unlock screen and grows from the height of [buy] to the full screen. */
@Composable
private fun GrowingSheet(
    opening: () -> Float,
    ending: () -> Float,
    buy: @Composable () -> Unit,
    sign: @Composable () -> Unit,
    texts: @Composable () -> Unit
) {
    val colors = LocalEqhoColors.current
    // The full screen is not a sheet any more: swipes that the texts don't need end here.
    val keepSwipes = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (opening() > 0f) available else Offset.Zero

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
                if (opening() > 0f) available else Velocity.Zero
        }
    }
    val isFull by remember { derivedStateOf { opening() > 0f } }
    // Kept while the buy content is gone, for the way back.
    val buyHeight = remember { intArrayOf(0) }

    Layout(
        contents = listOf(buy, sign, texts),
        modifier = Modifier
            .graphicsLayer {
                val radius = SHEET_RADIUS * (1f - UnlockMotion.growth(opening()))
                shape = RoundedCornerShape(topStart = radius, topEnd = radius)
                clip = true
            }
            .drawBehind { drawRect(lerp(colors.surface, colors.canvas, UnlockMotion.growth(opening()))) }
            .nestedScroll(keepSwipes)
            .draggable(rememberDraggableState { }, Orientation.Vertical, enabled = isFull)
    ) { (buyParts, signParts, textParts), constraints ->
        val width = constraints.maxWidth
        val full = constraints.maxHeight
        val open = opening()
        val growth = UnlockMotion.growth(open)

        val buyContent = buyParts.map { it.measure(constraints.copy(minHeight = 0)) }
        buyContent.firstOrNull()?.let { buyHeight[0] = it.height }
        val small = if (buyHeight[0] in 1..full) buyHeight[0] else full / 2
        val height = small + ((full - small) * growth).roundToInt()

        val signWidth = minOf(width * 0.833f, 340.dp.toPx(), full * 0.36f * UNLIMITED_SIGN_RATIO)
        val signHeight = signWidth / UNLIMITED_SIGN_RATIO
        val signBox = Constraints.fixed(signWidth.roundToInt(), signHeight.roundToInt())
        val signContent = signParts.map { it.measure(signBox) }
        val textsTop = (full * SIGN_CENTER + signHeight * 0.70f).roundToInt()
        val textContent = textParts.map { it.measure(Constraints.fixed(width, (full - textsTop).coerceAtLeast(0))) }

        layout(width, height) {
            buyContent.forEach { it.placeWithLayer(0, 0) { alpha = UnlockMotion.buyAlpha(open) } }

            // The sign moves on the screen, the sheet around it moves too.
            val sheetTop = full - height
            val from = (full - small) + PICTURE_CENTER.toPx()
            val center = from + (full * SIGN_CENTER - from) * UnlockMotion.rise(open) - sheetTop
            signContent.forEach { part ->
                part.placeWithLayer((width - part.width) / 2, (center - part.height / 2f).roundToInt()) {
                    alpha = UnlockMotion.signAlpha(opening())
                    val scale = UnlockMotion.signScale(opening(), ending())
                    scaleX = scale
                    scaleY = scale
                }
            }
            textContent.forEach { it.place(0, textsTop) }
        }
    }
}

@Composable
private fun UnlockedTexts(textIn: (Int) -> Float, onDone: () -> Unit) {
    val colors = LocalEqhoColors.current
    fun Modifier.comesIn(step: Int) = graphicsLayer {
        val shown = textIn(step)
        alpha = shown
        translationY = (1f - shown) * 11.dp.toPx()
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = tr("No more weekly limit"),
                color = colors.text,
                fontSize = 24.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                style = EqhoTextStyles.Heading,
                modifier = Modifier
                    .semantics { heading() }
                    .comesIn(0)
            )
            Text(
                text = tr("Dictate and transcribe voice notes as much as you like."),
                color = colors.textMuted,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                textAlign = TextAlign.Center,
                style = EqhoTextStyles.Heading,
                modifier = Modifier
                    .padding(top = 12.dp)
                    .comesIn(1)
            )
            Text(
                text = tr("This was a one-time payment.\nYou will not be charged again."),
                color = colors.textMuted,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                textAlign = TextAlign.Center,
                style = EqhoTextStyles.Heading,
                modifier = Modifier
                    .padding(top = 12.dp)
                    .comesIn(1)
            )
        }
        EqhoNeutralButton(
            text = tr("Done"),
            onClick = onDone,
            modifier = Modifier
                .padding(top = 12.dp, bottom = 20.dp)
                .fillMaxWidth()
                .height(48.dp)
                .comesIn(2)
        )
    }
}

@Composable
private fun BuyContent(
    offer: BillingOfferState,
    weeklyQuota: WeeklyQuotaSnapshot,
    onBuy: () -> Unit,
    onNotNow: () -> Unit,
    onRestore: () -> Unit
) {
    val colors = LocalEqhoColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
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
            shape = RoundedCornerShape(16.dp),
            color = colors.canvas,
            border = BorderStroke(0.8.dp, colors.border)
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
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        val message = if (weeklyQuota.isLimitReached) {
            limitReachedMessage(weeklyQuota, System.currentTimeMillis())
        } else {
            tr("Use Eqho as much as you like.")
        }
        Text(
            text = message,
            color = colors.textMuted,
            fontSize = 14.sp,
            lineHeight = 19.5.sp,
            textAlign = TextAlign.Center,
            style = EqhoTextStyles.Paragraph
        )

        // The price alone on its line, and what it was below it. Prices can be long
        // ("1.234,56 CZK"), so nothing may share a line with them or sit in a fixed width.
        // Hidden until Play answers with a real price; the hardcoded fallback is never shown.
        if (offer.isStoreProductReady && offer.formattedPrice.isNotBlank()) {
            Text(
                text = offer.formattedPrice,
                color = colors.text,
                fontSize = 32.sp,
                lineHeight = 38.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.4).sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 14.dp)
            )
            val fullPrice = offer.formattedFullPrice
            if (offer.hasActiveDiscount && !fullPrice.isNullOrBlank()) {
                LaunchPriceNote(fullPrice = fullPrice, modifier = Modifier.padding(top = 2.dp))
            }
        }

        // Two check lines
        Column(
            modifier = Modifier.padding(top = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            UnlockCheckLine(text = tr("No weekly limit for dictation and voice notes"))
            UnlockCheckLine(text = tr("Pay once, no\u00A0subscription, no\u00A0ads"))
        }

        // Two equal-width buttons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            EqhoSecondaryButton(
                text = tr("Not now"),
                onClick = onNotNow,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
            )
            EqhoPrimaryButton(
                // The price stands above in full; here it would be cut off.
                text = if (offer.isPendingPurchase) tr("Purchase pending…") else tr("Unlock"),
                enabled = !offer.isPendingPurchase,
                onClick = onBuy,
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
            Text(
                text = tr("One-time purchase through Google Play"),
                color = colors.textSubtle,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clickable(onClick = onRestore),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = tr("Restore purchase"),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        if (!offer.statusMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = tr(offer.statusMessage!!),
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                textAlign = TextAlign.Center,
                style = EqhoTextStyles.Paragraph
            )
        }
    }
}

/** "189,99 CZK  Launch price, for a limited time" with the old price struck through. */
@Composable
private fun LaunchPriceNote(fullPrice: String, modifier: Modifier = Modifier) {
    val colors = LocalEqhoColors.current
    val note = buildAnnotatedString {
        withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(fullPrice) }
        append("  " + tr("Launch price, for a limited time"))
    }
    Text(
        text = note,
        color = colors.textMuted,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        textAlign = TextAlign.Center,
        modifier = modifier.semantics {
            contentDescription = tr("Was {0}. Launch price, for a limited time.", fullPrice)
        }
    )
}

@Composable
private fun UnlockCheckLine(text: String) {
    val colors = LocalEqhoColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Beside the first line, also when the text needs two.
        Box(
            modifier = Modifier.height(with(LocalDensity.current) { 18.sp.toDp() }),
            contentAlignment = Alignment.Center
        ) {
            EqhoCheckIcon(tint = colors.textMuted, size = 16.dp)
        }
        Text(
            text = text,
            color = colors.text,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            style = EqhoTextStyles.Heading
        )
    }
}
