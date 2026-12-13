package xyz.damt.eqho.entitlement

import android.app.Activity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Google Play non-consumable one-time purchase configuration for Eqho Android.
 * Single app, zero ads, zero subscriptions: 60 min/week free, one-time unlock forever.
 */
object EqhoBillingConfig {
    const val PRODUCT_ID_UNLIMITED = "eqho_unlimited_unlock"
    const val FALLBACK_PRICE_LABEL = "$4.99"
}

/**
 * Feature gates for Eqho Android.
 * All core dictation features work in the free 60 min/week tier; Unlimited removes the weekly cap.
 */
enum class EqhoFeature {
    OFFLINE_DICTATION,
    VOICE_KEYBOARD,
    MODEL_MANAGER,
    HISTORY,
    CUSTOM_VOCABULARY,
    PER_APP_PROFILES,
    UNLIMITED_WEEKLY_MINUTES
}

data class BillingOfferState(
    val productId: String = EqhoBillingConfig.PRODUCT_ID_UNLIMITED,
    val formattedPrice: String = EqhoBillingConfig.FALLBACK_PRICE_LABEL,
    val isStoreProductReady: Boolean = false,
    val isPurchaseInProgress: Boolean = false,
    val isPendingPurchase: Boolean = false,
    val statusMessage: String? = null
)

/**
 * Lightweight entitlement interface separating feature/quota checks from Google Play Billing.
 */
interface EntitlementProvider {
    val isPro: StateFlow<Boolean>
    val offerState: StateFlow<BillingOfferState>

    fun hasFeature(feature: EqhoFeature): Boolean

    fun canStartDictation(quotaSnapshot: WeeklyQuotaSnapshot): Boolean =
        isPro.value || !quotaSnapshot.isLimitReached

    fun refreshPurchases(userInitiated: Boolean = false) {}

    fun launchPurchase(activity: Activity) {}

    fun clearStatusMessage() {}

    fun setDebugProOverride(overrideValue: Boolean?) {}

    fun debugProOverrideValue(): Boolean? = null

    fun close() {}
}

/**
 * Deterministic in-memory EntitlementProvider for JVM unit tests and previews.
 */
class FreeEditionEntitlementProvider(
    initialPro: Boolean = true
) : EntitlementProvider {
    private val _isPro = MutableStateFlow(initialPro)
    override val isPro: StateFlow<Boolean> = _isPro.asStateFlow()

    private val _offerState = MutableStateFlow(BillingOfferState())
    override val offerState: StateFlow<BillingOfferState> = _offerState.asStateFlow()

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
}
