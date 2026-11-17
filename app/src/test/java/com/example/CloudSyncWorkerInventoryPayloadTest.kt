package com.example

import com.example.data.InventoryItem
import com.example.work.enrichInventoryPayloadFromRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudSyncWorkerInventoryPayloadTest {

    @Test
    fun partialOutboxIsRebuiltFromAuthoritativeRoomInventorySnapshot() {
        val item = InventoryItem(
            id = 42,
            name = "Paracetamol 500mg",
            dosage = "500mg",
            stockQuantity = 18,
            minRequiredStock = 4,
            category = "Analgesic",
            price = 450.0,
            expiryDate = 1_900_000_000_000L,
            batchNumber = "PARA-42",
            supplier = "Verified Supplier",
            unitForm = "Tablet",
            lastSoldDate = 1_700_000_000_000L,
            totalSoldQuantity = 12,
            imageUri = "https://images.example.test/paracetamol.webp",
            brand = "Example",
            salesStrategy = "FIFO",
            isFastMoving = true,
            globalId = "inventory-global-42",
            lastUpdated = 1_800_000_000_000L,
            lastReconciledAt = 1_799_000_000_000L,
            branchId = "branch-7",
            originatingUserUid = "user-7",
            canonicalProductId = "",
            lastPriceVerifiedAt = 1_800_000_000_000L,
            priceReviewIntervalDays = 120,
            replenishmentIntent = "DO_NOT_RESTOCK",
            prescriptionStatus = "PRESCRIPTION_REQUIRED"
        )

        val payload = enrichInventoryPayloadFromRoom(
            item,
            mapOf(
                "stockQuantity" to 2,
                "lastUpdated" to 1L,
                "name" to "Stale name",
                "brand" to "Stale brand",
                "canonicalProductId" to "stale-catalogue-link",
                "customTraceId" to "keep-this"
            )
        )

        assertEquals(42, payload["id"])
        assertEquals(42, payload["inventoryItemId"])
        assertEquals("inventory-global-42", payload["globalId"])
        assertEquals("branch-7_inventory-global-42", payload["remoteDocumentId"])
        assertEquals("Paracetamol 500mg", payload["name"])
        assertEquals("500mg", payload["dosage"])
        assertEquals(18, payload["stockQuantity"])
        assertEquals(4, payload["minRequiredStock"])
        assertEquals("Analgesic", payload["category"])
        assertEquals(450.0, payload["price"])
        assertEquals("Tablet", payload["unitForm"])
        assertEquals("Verified Supplier", payload["supplier"])
        assertEquals("Example", payload["brand"])
        assertEquals(true, payload["isFastMoving"])
        assertEquals(1_800_000_000_000L, payload["lastUpdated"])
        assertEquals(1_799_000_000_000L, payload["lastReconciledAt"])
        assertEquals("", payload["canonicalProductId"])
        assertEquals(1_800_000_000_000L, payload["lastPriceVerifiedAt"])
        assertEquals(120, payload["priceReviewIntervalDays"])
        assertEquals("DO_NOT_RESTOCK", payload["replenishmentIntent"])
        assertEquals("PRESCRIPTION_REQUIRED", payload["prescriptionStatus"])
        assertEquals("keep-this", payload["customTraceId"])
        assertTrue(payload.containsKey("imageUri"))
        assertFalse(payload.containsKey("syncStatus"))
    }
}
