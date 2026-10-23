package com.example

import com.example.data.InventoryItem
import com.example.data.RescueListing
import com.example.domain.rescue.RescueEconomics
import com.example.domain.rescue.RescueEligibilityEngine
import com.example.domain.rescue.RescueLifecycle
import com.example.domain.rescue.RescueLifecycleRules
import com.example.domain.rescue.RescueSecurityValidator
import com.example.domain.rescue.RevenueBasedRescueEconomics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescueDomainEngineTest {

    private val now = 1_800_000_000_000L

    private fun listing(
        status: String = "Available",
        quantity: Int = 10,
        expiryDate: Long = now + 14L * DAY,
        listedAt: Long = now - DAY,
        durationDays: Int = 30
    ) = RescueListing(
        productName = "Test Medicine",
        quantity = quantity,
        expiryDate = expiryDate,
        listedAt = listedAt,
        rescueDurationDays = durationDays,
        status = status
    )

    @Test
    fun eligibleListing_passesWithoutInventingNearExpiryThreshold() {
        val result = RescueEligibilityEngine.evaluate(
            listing = listing(expiryDate = now + 120L * DAY),
            now = now
        )

        assertTrue(result.eligible)
        assertEquals(120L, result.remainingDays)
    }


    @Test
    fun inventoryWithoutExpiry_cannotEnterRescue() {
        val item = InventoryItem(
            name = "Test Medicine",
            dosage = "10 mg",
            stockQuantity = 10,
            minRequiredStock = 2,
            category = "Tablet",
            expiryDate = 0L
        )

        val result = RescueEligibilityEngine.evaluateInventory(
            item = item,
            now = now
        )

        assertFalse(result.eligible)
        assertEquals(
            RescueEligibilityEngine.IneligibilityReason.MISSING_EXPIRY,
            result.reason
        )
    }

    @Test
    fun createValidation_rejectsNonFiniteRescuePrices() {
        val item = InventoryItem(
            name = "Test Medicine",
            dosage = "10 mg",
            stockQuantity = 10,
            minRequiredStock = 2,
            category = "Tablet",
            batchNumber = "LOT-1",
            expiryDate = now + 60L * DAY,
            branchId = "branch-1",
            globalId = "product-1"
        )

        listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach { price ->
            val result = RescueSecurityValidator.validateCreate(
                inventory = item,
                actorUid = "actor-1",
                ownerDeviceId = "device-1",
                quantity = 1,
                price = price,
                commissionPercentage = 15.0,
                durationDays = 30,
                now = now
            )
            assertFalse(result.valid)
            assertEquals(RescueSecurityValidator.Failure.INVALID_PRICE, result.failure)
        }
    }

    @Test
    fun inventoryWithValidExpiry_canEnterRescue() {
        val item = InventoryItem(
            name = "Test Medicine",
            dosage = "10 mg",
            stockQuantity = 10,
            minRequiredStock = 2,
            category = "Tablet",
            expiryDate = now + 30L * DAY
        )

        val result = RescueEligibilityEngine.evaluateInventory(
            item = item,
            now = now
        )

        assertTrue(result.eligible)
        assertEquals(30L, result.remainingDays)
    }

    @Test
    fun missingExpiry_isRejected() {
        val result = RescueEligibilityEngine.evaluate(
            listing = listing(expiryDate = 0L),
            now = now
        )

        assertFalse(result.eligible)
        assertEquals(
            RescueEligibilityEngine.IneligibilityReason.MISSING_EXPIRY,
            result.reason
        )
    }

    @Test
    fun expiredMedication_isRejectedEvenWhenListingWindowIsOpen() {
        val result = RescueEligibilityEngine.evaluate(
            listing = listing(expiryDate = now - 1L),
            now = now
        )

        assertFalse(result.eligible)
        assertEquals(
            RescueEligibilityEngine.IneligibilityReason.ALREADY_EXPIRED,
            result.reason
        )
    }

    @Test
    fun listingWindow_canExpireBeforeMedication() {
        val result = RescueEligibilityEngine.evaluate(
            listing = listing(
                expiryDate = now + 60L * DAY,
                listedAt = now - 31L * DAY,
                durationDays = 30
            ),
            now = now
        )

        assertFalse(result.eligible)
        assertEquals(
            RescueEligibilityEngine.IneligibilityReason.LISTING_WINDOW_EXPIRED,
            result.reason
        )
    }

    @Test
    fun unavailableListing_isRejected() {
        val result = RescueEligibilityEngine.evaluate(
            listing = listing(status = "Accepted"),
            now = now
        )

        assertFalse(result.eligible)
        assertEquals(
            RescueEligibilityEngine.IneligibilityReason.NOT_AVAILABLE,
            result.reason
        )
    }

    @Test
    fun lifecycle_allowsExpectedForwardProgression() {
        assertTrue(
            RescueLifecycleRules.canTransition(
                RescueLifecycle.LISTED,
                RescueLifecycle.MATCHED
            )
        )
        assertTrue(
            RescueLifecycleRules.canTransition(
                RescueLifecycle.ACCEPTED,
                RescueLifecycle.IN_CUSTODY
            )
        )
        assertTrue(
            RescueLifecycleRules.canTransition(
                RescueLifecycle.SALE_RECORDED,
                RescueLifecycle.VALUE_RECOVERED
            )
        )
        assertTrue(
            RescueLifecycleRules.canTransition(
                RescueLifecycle.VALUE_RECOVERED,
                RescueLifecycle.SETTLED
            )
        )
    }

    @Test
    fun lifecycle_rejectsInvalidBackwardJump() {
        assertFalse(
            RescueLifecycleRules.canTransition(
                RescueLifecycle.SETTLED,
                RescueLifecycle.LISTED
            )
        )
        assertFalse(
            RescueLifecycleRules.canTransition(
                RescueLifecycle.RESCUED_STOCK,
                RescueLifecycle.LISTED
            )
        )
    }

    @Test
    fun revenueEconomics_preservesCurrentCalculation() {
        val economics: RescueEconomics = RevenueBasedRescueEconomics

        assertEquals(
            1_500.0,
            economics.calculateRescuerShare(
                saleRevenue = 10_000.0,
                acquisitionCost = 8_000.0,
                configuredSharePercentage = 15.0
            ),
            0.001
        )
    }

    companion object {
        private const val DAY = 24L * 60L * 60L * 1000L
    }
    @Test
    fun persistedStatuses_roundTripThroughCanonicalLifecycle() {
        RescueLifecycle.values()
            .filter { it != RescueLifecycle.INVENTORY && it != RescueLifecycle.EXPIRY_RISK && it != RescueLifecycle.ELIGIBLE }
            .forEach { lifecycle ->
                val persisted = RescueLifecycleRules.toPersistedStatus(lifecycle)
                assertEquals(lifecycle, RescueLifecycleRules.fromPersistedStatus(persisted))
            }
    }

    @Test
    fun unknownPersistedStatus_isRejected() {
        assertEquals(null, RescueLifecycleRules.fromPersistedStatus("some future state"))
    }

    @Test
    fun persistedTransitionValidation_rejectsBackwardAndUnknownMoves() {
        assertTrue(
            RescueLifecycleRules.requireValidTransition("Accepted", "In custody")
        )
        assertFalse(
            RescueLifecycleRules.requireValidTransition("Settled", "Available")
        )
        assertFalse(
            RescueLifecycleRules.requireValidTransition("unknown", "Available")
        )
    }

}
