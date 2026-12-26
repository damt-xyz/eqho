package xyz.damt.eqho.entitlement

import xyz.damt.eqho.i18n.trKey
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.content.Context
import android.content.SharedPreferences
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.diagnostics.DiagnosticLevel
import xyz.damt.eqho.diagnostics.EqhoDiagnostics

/**
 * Process-wide runtime holder ensuring MainActivity, EqhoOverlayService, and
 * EqhoInputMethodService observe the exact same live weekly quota and Play Billing state.
 */
object EqhoEntitlementRuntime {
    @Volatile
    private var quotaStoreInstance: WeeklyQuotaStore? = null

    @Volatile
    private var entitlementInstance: PlayBillingEntitlementProvider? = null

    fun quotaStore(context: Context): WeeklyQuotaStore {
        return quotaStoreInstance ?: synchronized(this) {
            quotaStoreInstance ?: WeeklyQuotaStore(context.applicationContext).also {
                quotaStoreInstance = it
            }
        }
    }

    fun entitlementProvider(context: Context): EntitlementProvider {
        return entitlementInstance ?: synchronized(this) {
            entitlementInstance ?: PlayBillingEntitlementProvider(context.applicationContext).also {
                entitlementInstance = it
            }
        }
    }
}

/**
 * Offline-resilient Google Play Billing provider for Eqho's single non-consumable one-time unlock
 * (`eqho_unlimited_unlock`).
 *
 * Guarantees:
 * - Strictly ONE-TIME product (`BillingClient.ProductType.INAPP`); zero subscriptions, zero ads.
 * - Live localized pricing fetched from Play Console (`$4.99` launch -> `$6.99` later with no update).
 * - Automatic purchase acknowledgement (`acknowledgePurchase`) to prevent 3-day auto-refunds.
 * - Local cached unlock flag synced via SharedPreferences so paid users stay 100% unlocked offline
 *   and across MainActivity, Floating Overlay, and Voice Keyboard without needing an account.
 */
class PlayBillingEntitlementProvider(
    context: Context
) : EntitlementProvider, PurchasesUpdatedListener {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var cachedProductDetails: ProductDetails? = null

    @Volatile
    private var cachedResolvedOffer: ResolvedStoreOffer? = null

    @Volatile
    private var debugOverride: Boolean? = null

    @Volatile
    private var simulatedPurchases = 0
    private var debugOfferOverride: BillingOfferState? = null

    @Volatile
    private var liveOfferState: BillingOfferState = loadInitialCachedOfferState()

    private val _isPro = MutableStateFlow(computeEffectivePro())
    override val isPro: StateFlow<Boolean> = _isPro.asStateFlow()

    private val _offerState = MutableStateFlow(liveOfferState)
    override val offerState: StateFlow<BillingOfferState> = _offerState.asStateFlow()

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _isPro.value = computeEffectivePro()
    }

    private val billingClient: BillingClient = BillingClient.newBuilder(appContext)
        .setListener(this)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .build()
        )
        .enableAutoServiceReconnection()
        .build()

    @Volatile
    private var isConnecting = false

    @Volatile
    private var pendingUserRestore = false

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        connectAndSync(userInitiated = false)
    }

    private fun loadInitialCachedOfferState(): BillingOfferState {
        val cachedPrice = prefs.getString(KEY_CACHED_PRICE, EqhoBillingConfig.FALLBACK_PRICE_LABEL)
            ?.takeIf { it.isNotBlank() } ?: EqhoBillingConfig.FALLBACK_PRICE_LABEL
        val cachedEndMs = prefs.getLong(KEY_CACHED_DISCOUNT_END_MS, 0L)
        val discountStillValid = cachedEndMs <= 0L || System.currentTimeMillis() < cachedEndMs
        val cachedFullPrice = if (discountStillValid) {
            prefs.getString(KEY_CACHED_FULL_PRICE, null)
                ?.takeIf { it.isNotBlank() && it != cachedPrice }
        } else {
            null
        }
        val cachedDiscountPct = if (cachedFullPrice != null) {
            prefs.getInt(KEY_CACHED_DISCOUNT_PERCENT, 0).takeIf { it in 1..99 }
        } else {
            null
        }
        val cachedOfferId = if (cachedFullPrice != null) {
            prefs.getString(KEY_CACHED_OFFER_ID, null)?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        return BillingOfferState(
            formattedPrice = cachedPrice,
            formattedFullPrice = cachedFullPrice,
            discountPercent = cachedDiscountPct,
            offerId = cachedOfferId
        )
    }

    private fun updateLiveOfferState(transform: (BillingOfferState) -> BillingOfferState) {
        val updated = transform(liveOfferState)
        liveOfferState = updated
        if (!BuildConfig.DEBUG || debugOfferOverride == null) {
            _offerState.value = updated
        }
    }

    private fun computeEffectivePro(): Boolean {
        if (BuildConfig.DEBUG) {
            debugOverride?.let { return it }
        }
        return prefs.getBoolean(KEY_PRO_UNLOCKED, false)
    }

    override fun hasFeature(feature: EqhoFeature): Boolean {
        return when (feature) {
            EqhoFeature.UNLIMITED_WEEKLY_MINUTES -> _isPro.value
            EqhoFeature.OFFLINE_DICTATION,
            EqhoFeature.VOICE_KEYBOARD,
            EqhoFeature.MODEL_MANAGER,
            EqhoFeature.HISTORY,
            EqhoFeature.CUSTOM_VOCABULARY,
            EqhoFeature.PER_APP_PROFILES -> true
        }
    }

    override fun refreshPurchases(userInitiated: Boolean) {
        if (userInitiated) {
            pendingUserRestore = true
            updateLiveOfferState {
                it.copy(statusMessage = trKey("Checking your purchases…"))
            }
        }
        if (billingClient.isReady) {
            queryProductDetailsInternal()
            queryOwnedPurchasesInternal(userInitiated = userInitiated)
        } else {
            connectAndSync(userInitiated = userInitiated)
        }
    }

    override fun launchPurchase(activity: Activity) {
        if (_isPro.value) {
            updateLiveOfferState {
                it.copy(statusMessage = null)
            }
            return
        }

        if (BuildConfig.DEBUG && debugOfferOverride != null) {
            simulatePurchase()
            return
        }

        if (!billingClient.isReady) {
            updateLiveOfferState {
                it.copy(statusMessage = trKey("Connecting to Google Play…"))
            }
            connectAndSync(userInitiated = false)
            return
        }

        val details = cachedProductDetails
        if (details == null) {
            queryProductDetailsInternal { loaded ->
                if (loaded != null) {
                    launchBillingFlowInternal(activity, loaded)
                } else {
                    updateLiveOfferState {
                        it.copy(
                            isPurchaseInProgress = false,
                            statusMessage = trKey("You can only buy it if Eqho was installed from Google Play.")
                        )
                    }
                }
            }
            return
        }

        launchBillingFlowInternal(activity, details)
    }

    /**
     * Debug builds with "Sim Launch Offer" on: takes as long as Google's window would.
     * The first try is cancelled, the second one is paid, the third one cancelled again.
     */
    private fun simulatePurchase() {
        val pays = simulatedPurchases++ % 2 == 1
        setDebugOfferOverride(debugOfferOverride?.copy(isPurchaseInProgress = true))
        Handler(Looper.getMainLooper()).postDelayed({
            if (pays) setDebugProOverride(true)
            setDebugOfferOverride(debugOfferOverride?.copy(isPurchaseInProgress = false))
        }, 2_500L)
    }

    override fun clearStatusMessage() {
        if (liveOfferState.statusMessage != null) {
            updateLiveOfferState { it.copy(statusMessage = null) }
        }
        if (BuildConfig.DEBUG && debugOfferOverride?.statusMessage != null) {
            val cleared = debugOfferOverride?.copy(statusMessage = null)
            debugOfferOverride = cleared
            if (cleared != null) _offerState.value = cleared
        }
    }

    override fun setDebugProOverride(overrideValue: Boolean?) {
        if (!BuildConfig.DEBUG) return
        debugOverride = overrideValue
        _isPro.value = computeEffectivePro()
    }

    override fun debugProOverrideValue(): Boolean? = if (BuildConfig.DEBUG) debugOverride else null

    override fun setDebugOfferOverride(overrideValue: BillingOfferState?) {
        if (!BuildConfig.DEBUG) return
        debugOfferOverride = overrideValue
        _offerState.value = overrideValue ?: liveOfferState
    }

    override fun debugOfferOverrideValue(): BillingOfferState? =
        if (BuildConfig.DEBUG) debugOfferOverride else null

    override fun close() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        runCatching { billingClient.endConnection() }
    }

    private fun connectAndSync(userInitiated: Boolean) {
        if (billingClient.isReady) {
            queryProductDetailsInternal()
            queryOwnedPurchasesInternal(userInitiated = userInitiated)
            return
        }
        if (isConnecting) return
        isConnecting = true

        runCatching {
            billingClient.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(billingResult: BillingResult) {
                    isConnecting = false
                    if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                        EqhoDiagnostics.record("Billing", "Play Billing connected")
                        queryProductDetailsInternal()
                        queryOwnedPurchasesInternal(userInitiated = pendingUserRestore || userInitiated)
                        pendingUserRestore = false
                    } else {
                        EqhoDiagnostics.record(
                            "Billing",
                            "Play Billing unavailable (code=${billingResult.responseCode})",
                            DiagnosticLevel.WARN
                        )
                        if (pendingUserRestore || userInitiated) {
                            pendingUserRestore = false
                            updateLiveOfferState {
                                it.copy(
                                    statusMessage = trKey("Google Play can't be reached. Check your internet connection and try again.")
                                )
                            }
                        }
                    }
                }

                override fun onBillingServiceDisconnected() {
                    isConnecting = false
                    EqhoDiagnostics.record("Billing", "Play Billing disconnected", DiagnosticLevel.WARN)
                }
            })
        }.onFailure { err ->
            isConnecting = false
            EqhoDiagnostics.record("Billing", "Play Billing init failed: ${err.message}", DiagnosticLevel.WARN)
        }
    }

    private fun queryProductDetailsInternal(onLoaded: ((ProductDetails?) -> Unit)? = null) {
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(EqhoBillingConfig.PRODUCT_ID_UNLIMITED)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(listOf(product))
            .build()

        billingClient.queryProductDetailsAsync(params) { billingResult, queryResult ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                val productDetailsList = queryResult.productDetailsList
                val matched = productDetailsList.firstOrNull {
                    it.productId == EqhoBillingConfig.PRODUCT_ID_UNLIMITED
                }
                if (matched == null && queryResult.unfetchedProductList.isNotEmpty()) {
                    val reason = queryResult.unfetchedProductList.joinToString {
                        "${it.productId}:${it.statusCode}"
                    }
                    EqhoDiagnostics.record(
                        "Billing",
                        "Unfetched Play products: $reason",
                        DiagnosticLevel.WARN
                    )
                }
                cachedProductDetails = matched
                val resolved = matched?.let { resolveBestOffer(it) }
                cachedResolvedOffer = resolved
                if (resolved != null) {
                    prefs.edit()
                        .putString(KEY_CACHED_PRICE, resolved.formattedPrice)
                        .apply {
                            if (resolved.hasActiveDiscount) {
                                putString(KEY_CACHED_FULL_PRICE, resolved.formattedFullPrice)
                                putInt(KEY_CACHED_DISCOUNT_PERCENT, resolved.discountPercent ?: 0)
                                putString(KEY_CACHED_OFFER_ID, resolved.offerId.orEmpty())
                                putLong(KEY_CACHED_DISCOUNT_END_MS, resolved.validEndTimeMillis ?: 0L)
                            } else {
                                remove(KEY_CACHED_FULL_PRICE)
                                remove(KEY_CACHED_DISCOUNT_PERCENT)
                                remove(KEY_CACHED_OFFER_ID)
                                remove(KEY_CACHED_DISCOUNT_END_MS)
                            }
                        }
                        .apply()

                    val offerSummary = if (resolved.hasActiveDiscount) {
                        "${resolved.formattedPrice}, was ${resolved.formattedFullPrice}, offer=${resolved.offerId ?: "discount"}"
                    } else {
                        "${resolved.formattedPrice}, base option"
                    }
                    EqhoDiagnostics.record("Billing", "Product ready: ${EqhoBillingConfig.PRODUCT_ID_UNLIMITED} ($offerSummary)")
                }
                updateLiveOfferState { current ->
                    current.copy(
                        formattedPrice = resolved?.formattedPrice ?: current.formattedPrice,
                        formattedFullPrice = resolved?.formattedFullPrice,
                        discountPercent = resolved?.discountPercent,
                        offerId = resolved?.offerId,
                        isStoreProductReady = matched != null
                    )
                }
                onLoaded?.invoke(matched)
            } else {
                EqhoDiagnostics.record(
                    "Billing",
                    "Product query failed (code=${billingResult.responseCode})",
                    DiagnosticLevel.WARN
                )
                onLoaded?.invoke(null)
            }
        }
    }

    private fun queryOwnedPurchasesInternal(userInitiated: Boolean) {
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()

        billingClient.queryPurchasesAsync(params) { billingResult, purchases ->
            if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
                // Keep cached offline Pro entitlement untouched when offline / service error
                if (userInitiated) {
                    updateLiveOfferState {
                        it.copy(
                            statusMessage = trKey("Google Play can't be reached. Check your internet connection and try again.")
                        )
                    }
                }
                return@queryPurchasesAsync
            }

            val matching = purchases.filter { EqhoBillingConfig.PRODUCT_ID_UNLIMITED in it.products }
            val activePurchased = matching.firstOrNull {
                it.purchaseState == Purchase.PurchaseState.PURCHASED
            }
            val pending = matching.firstOrNull {
                it.purchaseState == Purchase.PurchaseState.PENDING
            }

            when {
                activePurchased != null -> {
                    grantEntitlement(activePurchased)
                    if (userInitiated) {
                        updateLiveOfferState {
                            it.copy(
                                isPendingPurchase = false,
                                statusMessage = null
                            )
                        }
                    }
                }

                pending != null -> {
                    updateLiveOfferState {
                        it.copy(
                            isPendingPurchase = true,
                            isPurchaseInProgress = false,
                            statusMessage = trKey("Google Play still has to confirm the purchase.")
                        )
                    }
                }

                else -> {
                    // Online authoritative OK response with zero owned products -> sync revoked/refunded state
                    prefs.edit().putBoolean(KEY_PRO_UNLOCKED, false).apply()
                    _isPro.value = computeEffectivePro()
                    updateLiveOfferState { current ->
                        current.copy(
                            isPendingPurchase = false,
                            statusMessage = if (userInitiated) trKey("No earlier purchase found on this Google account.") else current.statusMessage
                        )
                    }
                }
            }
        }
    }

    private fun resolveBestOffer(details: ProductDetails): ResolvedStoreOffer? {
        val rawOffers = details.oneTimePurchaseOfferDetailsList
            ?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(details.oneTimePurchaseOfferDetails)
        if (rawOffers.isEmpty()) return null
        val candidates = rawOffers.map { offer ->
            StoreOneTimeOfferCandidate(
                purchaseOptionId = offer.purchaseOptionId,
                offerId = offer.offerId,
                offerToken = offer.offerToken,
                formattedPrice = offer.formattedPrice,
                priceAmountMicros = offer.priceAmountMicros,
                fullPriceMicros = offer.fullPriceMicros,
                priceCurrencyCode = offer.priceCurrencyCode,
                percentageDiscount = offer.discountDisplayInfo?.percentageDiscount,
                validEndTimeMillis = offer.validTimeWindow?.endTimeMillis,
                isRental = offer.rentalDetails != null
            )
        }
        return StoreOfferSelector.selectBestBuyOffer(candidates)
    }

    private fun launchBillingFlowInternal(activity: Activity, details: ProductDetails) {
        val resolved = resolveBestOffer(details) ?: cachedResolvedOffer
        val offerToken = resolved?.offerToken
            ?: details.oneTimePurchaseOfferDetailsList?.minByOrNull { it.priceAmountMicros }?.offerToken
            ?: details.oneTimePurchaseOfferDetails?.offerToken
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .apply {
                if (!offerToken.isNullOrBlank()) {
                    setOfferToken(offerToken)
                }
            }
            .build()
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParams))
            .build()

        updateLiveOfferState {
            it.copy(
                isPurchaseInProgress = true,
                statusMessage = null
            )
        }

        val result = billingClient.launchBillingFlow(activity, flowParams)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            updateLiveOfferState {
                it.copy(
                    isPurchaseInProgress = false,
                    statusMessage = when (result.responseCode) {
                        BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                            queryOwnedPurchasesInternal(userInitiated = true)
                            trKey("You already have Eqho Unlimited. One moment…")
                        }
                        BillingClient.BillingResponseCode.USER_CANCELED -> null
                        else -> {
                            EqhoDiagnostics.record(
                                "Billing",
                                "Checkout did not start (code=${result.responseCode})",
                                DiagnosticLevel.WARN
                            )
                            trKey("The purchase didn't go through. Please try again.")
                        }
                    }
                )
            }
        }
    }

    override fun onPurchasesUpdated(
        billingResult: BillingResult,
        purchases: MutableList<Purchase>?
    ) {
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val matching = purchases.orEmpty().filter {
                    EqhoBillingConfig.PRODUCT_ID_UNLIMITED in it.products
                }
                val purchased = matching.firstOrNull {
                    it.purchaseState == Purchase.PurchaseState.PURCHASED
                }
                val pending = matching.firstOrNull {
                    it.purchaseState == Purchase.PurchaseState.PENDING
                }
                when {
                    purchased != null -> {
                        grantEntitlement(purchased)
                        updateLiveOfferState {
                            it.copy(
                                isPurchaseInProgress = false,
                                isPendingPurchase = false,
                                statusMessage = null
                            )
                        }
                    }
                    pending != null -> {
                        updateLiveOfferState {
                            it.copy(
                                isPurchaseInProgress = false,
                                isPendingPurchase = true,
                                statusMessage = trKey("Google Play still has to confirm the purchase.")
                            )
                        }
                    }
                    else -> {
                        updateLiveOfferState { it.copy(isPurchaseInProgress = false) }
                    }
                }
            }

            BillingClient.BillingResponseCode.USER_CANCELED -> {
                updateLiveOfferState {
                    it.copy(
                        isPurchaseInProgress = false,
                        statusMessage = null
                    )
                }
            }

            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                updateLiveOfferState { it.copy(isPurchaseInProgress = false) }
                queryOwnedPurchasesInternal(userInitiated = true)
            }

            else -> {
                EqhoDiagnostics.record(
                    "Billing",
                    "Purchase flow error (code=${billingResult.responseCode})",
                    DiagnosticLevel.WARN
                )
                updateLiveOfferState {
                    it.copy(
                        isPurchaseInProgress = false,
                        statusMessage = trKey("The purchase didn't go through. Please try again.")
                    )
                }
            }
        }
    }

    private fun grantEntitlement(purchase: Purchase) {
        prefs.edit()
            .putBoolean(KEY_PRO_UNLOCKED, true)
            .putString(KEY_ORDER_ID, purchase.orderId.orEmpty())
            .apply()
        _isPro.value = computeEffectivePro()

        if (!purchase.isAcknowledged) {
            val ackParams = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchase.purchaseToken)
                .build()
            billingClient.acknowledgePurchase(ackParams) { ackResult ->
                if (ackResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    EqhoDiagnostics.record("Billing", "Purchase acknowledged")
                } else {
                    EqhoDiagnostics.record(
                        "Billing",
                        "Purchase acknowledge failed (code=${ackResult.responseCode})",
                        DiagnosticLevel.WARN
                    )
                }
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "eqho_entitlement_cache"
        private const val KEY_PRO_UNLOCKED = "pro_unlocked"
        private const val KEY_ORDER_ID = "verified_order_id"
        private const val KEY_CACHED_PRICE = "cached_formatted_price"
        private const val KEY_CACHED_FULL_PRICE = "cached_formatted_full_price"
        private const val KEY_CACHED_DISCOUNT_PERCENT = "cached_discount_percent"
        private const val KEY_CACHED_OFFER_ID = "cached_offer_id"
        private const val KEY_CACHED_DISCOUNT_END_MS = "cached_discount_end_ms"
    }
}
