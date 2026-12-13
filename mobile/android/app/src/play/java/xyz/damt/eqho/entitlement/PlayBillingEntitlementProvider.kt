package xyz.damt.eqho.entitlement

import android.app.Activity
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
    private var debugOverride: Boolean? = null

    private val _isPro = MutableStateFlow(computeEffectivePro())
    override val isPro: StateFlow<Boolean> = _isPro.asStateFlow()

    private val _offerState = MutableStateFlow(
        BillingOfferState(
            formattedPrice = prefs.getString(KEY_CACHED_PRICE, EqhoBillingConfig.FALLBACK_PRICE_LABEL)
                ?.takeIf { it.isNotBlank() } ?: EqhoBillingConfig.FALLBACK_PRICE_LABEL
        )
    )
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
            _offerState.value = _offerState.value.copy(
                statusMessage = "Checking Google Play purchases…"
            )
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
            _offerState.value = _offerState.value.copy(
                statusMessage = "Eqho Unlimited is already unlocked."
            )
            return
        }

        if (!billingClient.isReady) {
            _offerState.value = _offerState.value.copy(
                statusMessage = "Connecting to Google Play…"
            )
            connectAndSync(userInitiated = false)
            return
        }

        val details = cachedProductDetails
        if (details == null) {
            queryProductDetailsInternal { loaded ->
                if (loaded != null) {
                    launchBillingFlowInternal(activity, loaded)
                } else {
                    _offerState.value = _offerState.value.copy(
                        isPurchaseInProgress = false,
                        statusMessage = "Google Play purchase is unavailable on this build. Install from Google Play to unlock."
                    )
                }
            }
            return
        }

        launchBillingFlowInternal(activity, details)
    }

    override fun clearStatusMessage() {
        if (_offerState.value.statusMessage != null) {
            _offerState.value = _offerState.value.copy(statusMessage = null)
        }
    }

    override fun setDebugProOverride(overrideValue: Boolean?) {
        if (!BuildConfig.DEBUG) return
        debugOverride = overrideValue
        _isPro.value = computeEffectivePro()
    }

    override fun debugProOverrideValue(): Boolean? = if (BuildConfig.DEBUG) debugOverride else null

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
                            _offerState.value = _offerState.value.copy(
                                statusMessage = "Could not connect to Google Play. Check your connection and try again."
                            )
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
                val primaryOffer = matched?.oneTimePurchaseOfferDetailsList?.firstOrNull()
                    ?: matched?.oneTimePurchaseOfferDetails
                val livePrice = primaryOffer?.formattedPrice?.takeIf { it.isNotBlank() }
                if (livePrice != null) {
                    prefs.edit().putString(KEY_CACHED_PRICE, livePrice).apply()
                }
                _offerState.value = _offerState.value.copy(
                    formattedPrice = livePrice ?: _offerState.value.formattedPrice,
                    isStoreProductReady = matched != null
                )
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
                    _offerState.value = _offerState.value.copy(
                        statusMessage = "Unable to verify purchases right now. Try again when online."
                    )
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
                        _offerState.value = _offerState.value.copy(
                            isPendingPurchase = false,
                            statusMessage = "Purchase restored. Eqho Unlimited is active."
                        )
                    }
                }

                pending != null -> {
                    _offerState.value = _offerState.value.copy(
                        isPendingPurchase = true,
                        isPurchaseInProgress = false,
                        statusMessage = "Purchase is pending confirmation from Google Play."
                    )
                }

                else -> {
                    // Online authoritative OK response with zero owned products -> sync revoked/refunded state
                    prefs.edit().putBoolean(KEY_PRO_UNLOCKED, false).apply()
                    _isPro.value = computeEffectivePro()
                    _offerState.value = _offerState.value.copy(
                        isPendingPurchase = false,
                        statusMessage = if (userInitiated) "No previous Eqho Unlimited purchase found on this Google account." else _offerState.value.statusMessage
                    )
                }
            }
        }
    }

    private fun launchBillingFlowInternal(activity: Activity, details: ProductDetails) {
        val offerToken = (details.oneTimePurchaseOfferDetailsList?.firstOrNull()
            ?: details.oneTimePurchaseOfferDetails)?.offerToken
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

        _offerState.value = _offerState.value.copy(
            isPurchaseInProgress = true,
            statusMessage = null
        )

        val result = billingClient.launchBillingFlow(activity, flowParams)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            _offerState.value = _offerState.value.copy(
                isPurchaseInProgress = false,
                statusMessage = when (result.responseCode) {
                    BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                        queryOwnedPurchasesInternal(userInitiated = true)
                        "You already own Eqho Unlimited. Restoring now…"
                    }
                    BillingClient.BillingResponseCode.USER_CANCELED -> null
                    else -> "Could not start Google Play checkout (code ${result.responseCode})."
                }
            )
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
                        _offerState.value = _offerState.value.copy(
                            isPurchaseInProgress = false,
                            isPendingPurchase = false,
                            statusMessage = "Thank you! Eqho Unlimited is unlocked."
                        )
                    }
                    pending != null -> {
                        _offerState.value = _offerState.value.copy(
                            isPurchaseInProgress = false,
                            isPendingPurchase = true,
                            statusMessage = "Purchase pending confirmation from Google Play."
                        )
                    }
                    else -> {
                        _offerState.value = _offerState.value.copy(isPurchaseInProgress = false)
                    }
                }
            }

            BillingClient.BillingResponseCode.USER_CANCELED -> {
                _offerState.value = _offerState.value.copy(
                    isPurchaseInProgress = false,
                    statusMessage = null
                )
            }

            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                _offerState.value = _offerState.value.copy(isPurchaseInProgress = false)
                queryOwnedPurchasesInternal(userInitiated = true)
            }

            else -> {
                EqhoDiagnostics.record(
                    "Billing",
                    "Purchase flow error (code=${billingResult.responseCode})",
                    DiagnosticLevel.WARN
                )
                _offerState.value = _offerState.value.copy(
                    isPurchaseInProgress = false,
                    statusMessage = "Google Play could not complete the purchase. Please try again."
                )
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
    }
}
