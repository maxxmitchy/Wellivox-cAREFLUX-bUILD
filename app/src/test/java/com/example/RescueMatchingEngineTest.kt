package com.example

import com.example.data.MedicationSale
import com.example.data.RescueListing
import com.example.ui.RescueMatchingEngine
import com.example.domain.rescue.RescueMatchingEngine as DomainRescueMatchingEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescueMatchingEngineTest {

    private fun listing(
        productName: String = "Artemether/Lumefantrine",
        lga: String = "Ikeja",
        state: String = "Lagos"
    ) = RescueListing(
        productName = productName,
        quantity = 10,
        ownerLga = lga,
        ownerState = state,
        listedAt = System.currentTimeMillis(),
        expiryDate = System.currentTimeMillis() + 30L * 24 * 60 * 60 * 1000
    )

    @Test
    fun sameLgaWithLocalSales_isImmediateMatch() {
        val result = RescueMatchingEngine.evaluate(
            listing = listing(),
            currentLga = "Ikeja",
            currentState = "Lagos",
            medicationSales = listOf(MedicationSale(productName = "Artemether/Lumefantrine", quantitySold = 3))
        )

        assertEquals(RescueMatchingEngine.RoutingTier.IMMEDIATE, result.tier)
        assertEquals(70, result.score)
        assertTrue(DomainRescueMatchingEngine.MatchReason.SAME_LGA in result.reasons)
        assertTrue(DomainRescueMatchingEngine.MatchReason.LOCAL_PRODUCT_DEMAND in result.reasons)
    }

    @Test
    fun sameStateWithoutLocalSales_isOpenPoolMatch() {
        val result = RescueMatchingEngine.evaluate(
            listing = listing(lga = "Surulere"),
            currentLga = "Ikeja",
            currentState = "Lagos",
            medicationSales = emptyList()
        )

        assertEquals(RescueMatchingEngine.RoutingTier.OPEN_POOL, result.tier)
        assertEquals(15, result.score)

        assertFalse(
            RescueMatchingEngine.isVisible(
                listing = listing(lga = "Surulere"),
                currentLga = "Ikeja",
                currentState = "Lagos",
                medicationSales = emptyList(),
                simulatedTimelineHour = 24
            )
        )

        assertTrue(
            RescueMatchingEngine.isVisible(
                listing = listing(lga = "Surulere"),
                currentLga = "Ikeja",
                currentState = "Lagos",
                medicationSales = emptyList(),
                simulatedTimelineHour = 48
            )
        )
    }

    @Test
    fun unrelatedListing_entersOpenPoolAt48Hours() {
        val listing = listing(lga = "Port Harcourt", state = "Rivers")

        val result = RescueMatchingEngine.evaluate(
            listing = listing,
            currentLga = "Ikeja",
            currentState = "Lagos",
            medicationSales = emptyList()
        )

        assertEquals(RescueMatchingEngine.RoutingTier.OPEN_POOL, result.tier)
        assertFalse(
            RescueMatchingEngine.isVisible(
                listing = listing,
                currentLga = "Ikeja",
                currentState = "Lagos",
                medicationSales = emptyList(),
                simulatedTimelineHour = 24
            )
        )
        assertTrue(
            RescueMatchingEngine.isVisible(
                listing = listing,
                currentLga = "Ikeja",
                currentState = "Lagos",
                medicationSales = emptyList(),
                simulatedTimelineHour = 48
            )
        )
    }

    @Test
    fun medicationExpiryOverridesLongListingWindow() {
        val now = System.currentTimeMillis()
        val expired = RescueListing(
            productName = "Test Medicine",
            quantity = 1,
            listedAt = now,
            rescueDurationDays = 45,
            expiryDate = now - 1_000L
        )

        assertTrue(expired.isExpired)
    }
}
