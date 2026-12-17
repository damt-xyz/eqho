package xyz.damt.eqho.entitlement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * EQ-R5: the pure offers -> display-model decision behind the unlock sheet price row.
 * The sheet must never invent prices: a discount is shown only when Play Billing reports
 * an offer that is strictly cheaper than the full price.
 */
class StoreOfferDiscountDecisionTest {

    private fun offer(
        offerId: String? = null,
        price: String,
        micros: Long,
        fullMicros: Long? = null,
        currency: String = "USD"
    ) = StoreOneTimeOfferCandidate(
        purchaseOptionId = "lifetime-unlock",
        offerId = offerId,
        offerToken = if (offerId == null) "tok_base" else "tok_$offerId",
        formattedPrice = price,
        priceAmountMicros = micros,
        fullPriceMicros = fullMicros,
        priceCurrencyCode = currency
    )

    @Test
    fun noOffersProduceNoDisplayModel() {
        assertNull(StoreOfferSelector.selectBestBuyOffer(emptyList(), locale = Locale.US))
    }

    @Test
    fun offerAtFullPriceIsNotADiscount() {
        val resolved = StoreOfferSelector.selectBestBuyOffer(
            listOf(offer(price = "$7.99", micros = 7_990_000L, fullMicros = 7_990_000L)),
            locale = Locale.US
        )!!

        assertEquals("$7.99", resolved.formattedPrice)
        assertNull(resolved.formattedFullPrice)
        assertNull(resolved.discountPercent)
        assertFalse(resolved.hasActiveDiscount)
    }

    @Test
    fun siblingOfferAtEqualPriceIsNotADiscountEither() {
        val resolved = StoreOfferSelector.selectBestBuyOffer(
            listOf(
                offer(price = "$7.99", micros = 7_990_000L),
                offer(
                    offerId = "launch-discount",
                    price = "$7.99",
                    micros = 7_990_000L,
                    fullMicros = 7_990_000L
                )
            ),
            locale = Locale.US
        )!!

        assertEquals("$7.99", resolved.formattedPrice)
        assertNull(resolved.formattedFullPrice)
        assertFalse(resolved.hasActiveDiscount)
    }

    @Test
    fun lowerPriceOfferCarriesTheFullPriceForTheStruckThroughRow() {
        val resolved = StoreOfferSelector.selectBestBuyOffer(
            listOf(
                offer(price = "$7.99", micros = 7_990_000L),
                offer(
                    offerId = "launch-discount",
                    price = "$4.99",
                    micros = 4_990_000L,
                    fullMicros = 7_990_000L
                )
            ),
            locale = Locale.US
        )!!

        assertEquals("tok_launch-discount", resolved.offerToken)
        assertEquals("$4.99", resolved.formattedPrice)
        assertEquals("$7.99", resolved.formattedFullPrice)
        assertTrue(resolved.hasActiveDiscount)
    }
}
