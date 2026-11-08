package com.example

import com.example.data.CustomerMedication
import com.example.data.InventoryItem
import com.example.ui.resolveRefillInventoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PatientRefillInventoryResolutionTest {
    private fun inventory(
        id: Int,
        canonicalProductId: String,
        branchId: String = "BRANCH_A"
    ) = InventoryItem(
        id = id,
        name = "Nucard",
        dosage = "160 mg",
        stockQuantity = 12,
        minRequiredStock = 2,
        category = "Medicine",
        branchId = branchId,
        canonicalProductId = canonicalProductId
    )

    private fun medication(
        inventoryItemId: Int = 0,
        canonicalProductId: String = "PRODUCT_NUCARD_160",
        branchId: String = "BRANCH_A"
    ) = CustomerMedication(
        customerId = 1,
        inventoryItemId = inventoryItemId,
        canonicalProductId = canonicalProductId,
        medicationName = "Nucard (valsartan) 160 mg",
        customDosage = "1 daily",
        cost = 0.0,
        cycleDays = 30,
        nextRefillDate = 1L,
        branchId = branchId
    )

    @Test
    fun resolvesByCanonicalProductWhenLocalRoomIdsDiffer() {
        val expected = inventory(id = 42, canonicalProductId = "PRODUCT_NUCARD_160")

        val resolved = resolveRefillInventoryItem(
            medication(inventoryItemId = 7),
            listOf(expected)
        )

        assertSame(expected, resolved)
    }

    @Test
    fun doesNotResolveCanonicalProductFromAnotherBranch() {
        val otherBranch = inventory(
            id = 42,
            canonicalProductId = "PRODUCT_NUCARD_160",
            branchId = "BRANCH_B"
        )

        assertNull(
            resolveRefillInventoryItem(
                medication(),
                listOf(otherBranch)
            )
        )
    }

    @Test
    fun refusesAmbiguousCanonicalProductMatches() {
        val first = inventory(id = 42, canonicalProductId = "PRODUCT_NUCARD_160")
        val second = inventory(id = 43, canonicalProductId = "PRODUCT_NUCARD_160")

        assertNull(
            resolveRefillInventoryItem(
                medication(),
                listOf(first, second)
            )
        )
    }

    @Test
    fun usesLocalIdOnlyForLegacyMedicationWithoutCanonicalProductId() {
        val expected = inventory(id = 42, canonicalProductId = "")

        val resolved = resolveRefillInventoryItem(
            medication(inventoryItemId = 42, canonicalProductId = ""),
            listOf(expected)
        )

        assertSame(expected, resolved)
    }

    @Test
    fun doesNotFallBackToLocalIdWhenCanonicalProductIsPresentButUnmatched() {
        val unrelated = inventory(id = 42, canonicalProductId = "PRODUCT_DIFFERENT")

        assertNull(
            resolveRefillInventoryItem(
                medication(inventoryItemId = 42),
                listOf(unrelated)
            )
        )
    }

    @Test
    fun legacyLocalIdFallbackStillHonoursBranchWhenMedicationHasBranch() {
        val wrongBranch = inventory(
            id = 42,
            canonicalProductId = "",
            branchId = "BRANCH_B"
        )

        assertNull(
            resolveRefillInventoryItem(
                medication(inventoryItemId = 42, canonicalProductId = ""),
                listOf(wrongBranch)
            )
        )
    }
}
