package xyz.damt.eqho.entitlement

import android.app.Activity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale
import kotlin.math.roundToInt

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
    val formattedFullPrice: String? = null,
    val discountPercent: Int? = null,
    val offerId: String? = null,
    val isStoreProductReady: Boolean = false,
    val isPurchaseInProgress: Boolean = false,
    val isPendingPurchase: Boolean = false,
    val statusMessage: String? = null
) {
    val hasActiveDiscount: Boolean
        get() = !formattedFullPrice.isNullOrBlank() && formattedFullPrice != formattedPrice
}

/**
 * Billing-library-agnostic projection of a Google Play OneTimePurchaseOfferDetails entry.
 * Kept pure Kotlin in src/main so both Play and FOSS unit test suites can verify offer selection
 * without pulling Play Billing dependencies into FOSS builds.
 */
data class StoreOneTimeOfferCandidate(
    val purchaseOptionId: String?,
    val offerId: String?,
    val offerToken: String?,
    val formattedPrice: String,
    val priceAmountMicros: Long,
    val fullPriceMicros: Long? = null,
    val priceCurrencyCode: String? = null,
    val percentageDiscount: Int? = null,
    val validEndTimeMillis: Long? = null,
    val isRental: Boolean = false
)

data class ResolvedStoreOffer(
    val offerToken: String?,
    val offerId: String?,
    val formattedPrice: String,
    val formattedFullPrice: String?,
    val discountPercent: Int?,
    val validEndTimeMillis: Long?
) {
    val hasActiveDiscount: Boolean
        get() = !formattedFullPrice.isNullOrBlank() && formattedFullPrice != formattedPrice
}

object StoreOfferSelector {
    /**
     * Selects the lowest-priced permanent (non-rental) Buy offer returned by Play Billing 8.x.
     * When a discount offer (such as `launch-discount`) is active alongside the base purchase
     * option (`lifetime-unlock`), this guarantees checkout uses the discounted offerToken and
     * derives the localized regular price directly from Play's matching base option string.
     */
    fun selectBestBuyOffer(
        candidates: List<StoreOneTimeOfferCandidate>,
        locale: Locale = Locale.getDefault()
    ): ResolvedStoreOffer? {
        val buyOffers = candidates.filter { !it.isRental && it.formattedPrice.isNotBlank() }
        if (buyOffers.isEmpty()) return null

        val selected = buyOffers.minWithOrNull(
            compareBy<StoreOneTimeOfferCandidate>(
                { it.priceAmountMicros },
                { if (it.offerId.isNullOrBlank()) 1 else 0 }
            )
        ) ?: return null

        val explicitFullMicros = selected.fullPriceMicros?.takeIf { it > selected.priceAmountMicros }

        val matchingBaseOption = buyOffers
            .filter { candidate ->
                candidate !== selected &&
                    candidate.priceAmountMicros > selected.priceAmountMicros &&
                    (selected.purchaseOptionId.isNullOrBlank() ||
                        candidate.purchaseOptionId.isNullOrBlank() ||
                        candidate.purchaseOptionId == selected.purchaseOptionId)
            }
            .sortedWith(
                compareBy<StoreOneTimeOfferCandidate>(
                    { if (explicitFullMicros != null && it.priceAmountMicros == explicitFullMicros) 0 else 1 },
                    { if (it.offerId.isNullOrBlank()) 0 else 1 },
                    { -it.priceAmountMicros }
                )
            )
            .firstOrNull()

        val resolvedFullMicros = explicitFullMicros ?: matchingBaseOption?.priceAmountMicros
        val formattedFullPrice = when {
            resolvedFullMicros == null || resolvedFullMicros <= selected.priceAmountMicros -> null
            matchingBaseOption != null && matchingBaseOption.priceAmountMicros == resolvedFullMicros ->
                matchingBaseOption.formattedPrice
            else -> formatMicrosPrice(resolvedFullMicros, selected.priceCurrencyCode, locale)
        }?.takeIf { it != selected.formattedPrice }

        val discountPercent = if (formattedFullPrice != null) {
            selected.percentageDiscount?.takeIf { it in 1..99 }
                ?: resolvedFullMicros?.takeIf { it > selected.priceAmountMicros }?.let { full ->
                    val pct = ((full - selected.priceAmountMicros).toDouble() / full.toDouble()) * 100.0
                    pct.roundToInt().takeIf { it in 1..99 }
                }
        } else {
            null
        }

        return ResolvedStoreOffer(
            offerToken = selected.offerToken?.takeIf { it.isNotBlank() },
            offerId = selected.offerId?.takeIf { it.isNotBlank() },
            formattedPrice = selected.formattedPrice,
            formattedFullPrice = formattedFullPrice,
            discountPercent = discountPercent,
            validEndTimeMillis = if (formattedFullPrice != null) selected.validEndTimeMillis else null
        )
    }

    internal fun formatMicrosPrice(
        micros: Long,
        currencyCode: String?,
        locale: Locale = Locale.getDefault()
    ): String? {
        if (micros <= 0L || currencyCode.isNullOrBlank()) return null
        return runCatching {
            val currency = Currency.getInstance(currencyCode)
            val formatter = NumberFormat.getCurrencyInstance(locale)
            formatter.currency = currency
            formatter.format(micros.toDouble() / 1_000_000.0)
        }.getOrNull()
    }
}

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

    fun setDebugOfferOverride(overrideValue: BillingOfferState?) {}

    fun debugOfferOverrideValue(): BillingOfferState? = null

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
