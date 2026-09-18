package com.example

import com.example.data.InventoryItem
import com.example.data.MedicationSale
import com.example.data.RescueListing
import com.example.domain.rescue.RescueDemandRoutingEngine
import com.example.domain.rescue.RescueSecurityValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescueDemandRoutingSecurityTest {

    private val now = 1_800_000_000_000L
    private val day = 24L * 60L * 60L * 1000L

    private fun listing() = RescueListing(
        productName = "Amoxicillin 500mg",
        batchNumber = "B-1",
        quantity = 20,
        expiryDate = now + 10L * day,
        sellingPrice = 700.0,
        ownerDeviceId = "origin-node",
        ownerLga = "Ikeja",
        ownerState = "Lagos",
        listedAt = now - day
    )

    private fun sale(
        lga: String,
        state: String,
        quantity: Int,
        date: Long = now - 10L * day
    ) = MedicationSale(
        productName = "Amoxicillin 500mg",
        quantitySold = quantity,
        dateSold = date,
        patientLga = lga,
        patientState = state
    )

    @Test
    fun demandRouting_prioritizesSameLgaAndExplainsSignals() {
        val nodes = listOf(
            RescueDemandRoutingEngine.PharmacyNode("n1", "Ikeja Node", "Ikeja", "Lagos"),
            RescueDemandRoutingEngine.PharmacyNode("n2", "Yaba Node", "Yaba", "Lagos"),
            RescueDemandRoutingEngine.PharmacyNode("n3", "Enugu Node", "Enugu", "Enugu")
        )
        val sales = listOf(
            sale("Ikeja", "Lagos", 12),
            sale("Ikeja", "Lagos", 8),
            sale("Yaba", "Lagos", 4)
        )

        val ranked = RescueDemandRoutingEngine.rankCandidates(
            listing = listing(),
            currentLga = "Ikeja",
            currentState = "Lagos",
            nodes = nodes,
            medicationSales = sales,
            now = now
        )

        assertEquals("n1", ranked.first().node.id)
        assertTrue(
            RescueDemandRoutingEngine.explain(ranked.first()).any {
                it == "Same LGA"
            }
        )
        assertTrue(ranked.first().recentUnitsSold >= 20)
    }

    @Test
    fun demandRouting_doesNotInventDistanceOrCapacitySignals() {
        val candidate = RescueDemandRoutingEngine.evaluateCandidate(
            listing = listing(),
            currentLga = "Ikeja",
            currentState = "Lagos",
            node = RescueDemandRoutingEngine.PharmacyNode("n2", "Yaba Node", "Yaba", "Lagos"),
            medicationSales = emptyList(),
            now = now
        )

        assertFalse(candidate.signals.any {
            it.name.contains("DISTANCE") || it.name.contains("CAPACITY")
        })
    }

    @Test
    fun security_rejectsUnauthenticatedCreate() {
        val inventory = InventoryItem(
            name = "Amoxicillin 500mg",
            dosage = "500 mg",
            stockQuantity = 20,
            minRequiredStock = 2,
            category = "Antibiotic",
            price = 1000.0,
            expiryDate = now + 20L * day,
            batchNumber = "B-1"
        )

        val result = RescueSecurityValidator.validateCreate(
            inventory = inventory,
            actorUid = "",
            ownerDeviceId = "origin-node",
            quantity = 10,
            price = 700.0,
            commissionPercentage = 15.0,
            durationDays = 10,
            now = now
        )

        assertFalse(result.valid)
        assertEquals(
            RescueSecurityValidator.Failure.UNAUTHENTICATED_ACTOR,
            result.failure
        )
    }

    @Test
    fun security_rejectsListingThatOutlivesMedication() {
        val inventory = InventoryItem(
            name = "Amoxicillin 500mg",
            dosage = "500 mg",
            stockQuantity = 20,
            minRequiredStock = 2,
            category = "Antibiotic",
            price = 1000.0,
            expiryDate = now + 10L * day,
            batchNumber = "B-1"
        )

        val result = RescueSecurityValidator.validateCreate(
            inventory = inventory,
            actorUid = "uid-1",
            ownerDeviceId = "origin-node",
            quantity = 10,
            price = 700.0,
            commissionPercentage = 15.0,
            durationDays = 10,
            now = now
        )

        assertFalse(result.valid)
        assertEquals(
            RescueSecurityValidator.Failure.EXPIRY_BEFORE_LISTING_END,
            result.failure
        )
    }

    @Test
    fun security_rejectsSelfAcceptance() {
        val result = RescueSecurityValidator.validateAccept(
            listing = listing(),
            actorUid = "uid-1",
            actorDeviceId = "origin-node",
            now = now
        )

        assertFalse(result.valid)
        assertEquals(
            RescueSecurityValidator.Failure.CANNOT_ACCEPT_OWN_LISTING,
            result.failure
        )
    }
}
    @Test
    fun security_rejectsZeroAndNegativeRescueQuantities() {
        val inventory = InventoryItem(
            name = "Amoxicillin 500mg",
            dosage = "500 mg",
            stockQuantity = 20,
            minRequiredStock = 2,
            category = "Antibiotic",
            price = 1000.0,
            expiryDate = now + 30L * day,
            batchNumber = "B-1"
        )

        assertEquals(
            RescueSecurityValidator.Failure.INVALID_QUANTITY,
            RescueSecurityValidator.validateCreate(
                inventory = inventory,
                actorUid = "uid-1",
                ownerDeviceId = "origin-node",
                quantity = 0,
                price = 700.0,
                commissionPercentage = 15.0,
                durationDays = 10,
                now = now
            ).failure
        )
        assertEquals(
            RescueSecurityValidator.Failure.INVALID_QUANTITY,
            RescueSecurityValidator.validateCreate(
                inventory = inventory,
                actorUid = "uid-1",
                ownerDeviceId = "origin-node",
                quantity = -1,
                price = 700.0,
                commissionPercentage = 15.0,
                durationDays = 10,
                now = now
            ).failure
        )
    }

    @Test
    fun security_rejectsTamperedSettlementTerms() {
        val inventory = InventoryItem(
            name = "Amoxicillin 500mg",
            dosage = "500 mg",
            stockQuantity = 20,
            minRequiredStock = 2,
            category = "Antibiotic",
            price = 1000.0,
            expiryDate = now + 30L * day,
            batchNumber = "B-1"
        )

        assertEquals(
            RescueSecurityValidator.Failure.INVALID_COMMISSION,
            RescueSecurityValidator.validateCreate(
                inventory = inventory,
                actorUid = "uid-1",
                ownerDeviceId = "origin-node",
                quantity = 10,
                price = 700.0,
                commissionPercentage = 101.0,
                durationDays = 10,
                now = now
            ).failure
        )
        assertEquals(
            RescueSecurityValidator.Failure.INVALID_PRICE,
            RescueSecurityValidator.validateCreate(
                inventory = inventory,
                actorUid = "uid-1",
                ownerDeviceId = "origin-node",
                quantity = 10,
                price = Double.NaN,
                commissionPercentage = 15.0,
                durationDays = 10,
                now = now
            ).failure
        )
    }

    @Test
    fun security_rejectsClaimAfterListingLeavesAvailableState() {
        val accepted = listing().copy(status = "Accepted", claimantUid = "claimant-1", claimantBranchId = "branch-2")
        val result = RescueSecurityValidator.validateAccept(
            listing = accepted,
            actorUid = "claimant-2",
            actorDeviceId = "recipient-device",
            now = now
        )

        assertFalse(result.valid)
        assertEquals(
            RescueSecurityValidator.Failure.INVALID_STATUS,
            result.failure
        )
    }



}
