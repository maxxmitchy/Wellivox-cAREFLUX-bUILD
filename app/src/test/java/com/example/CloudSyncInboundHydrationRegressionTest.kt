package com.example

import com.example.work.isRemoteInventoryBatchDocument
import com.example.work.resolveRemoteOperationTaskId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudSyncInboundHydrationRegressionTest {
    @Test
    fun productDocumentWithBatchNumber_isNotMisclassifiedAsBatch() {
        val product = mapOf<String, Any?>(
            "branchId" to "BRANCH_LAGOS_01",
            "inventoryItemId" to 3,
            "batchNumber" to "LOT-001",
            "name" to "Hydrochlorothiazide",
            "stockQuantity" to 50,
            "firestoreDocumentId" to "BRANCH_LAGOS_01_3"
        )
        assertFalse(isRemoteInventoryBatchDocument(product, "BRANCH_LAGOS_01"))
    }

    @Test
    fun explicitBatchDocument_isClassifiedAsBatch() {
        val batch = mapOf<String, Any?>(
            "branchId" to "BRANCH_LAGOS_01",
            "entityType" to "INVENTORY_BATCH",
            "inventoryItemId" to 3,
            "batchNumber" to "LOT-001",
            "firestoreDocumentId" to "BRANCH_LAGOS_01_batch_BATCH_GLOBAL_1"
        )
        assertTrue(isRemoteInventoryBatchDocument(batch, "BRANCH_LAGOS_01"))
    }

    @Test
    fun legacyBatchDocument_isClassifiedFromStableBatchIdentity() {
        val batch = mapOf<String, Any?>(
            "branchId" to "BRANCH_LAGOS_01",
            "inventoryItemId" to 3,
            "batchNumber" to "LOT-001",
            "inventoryItemGlobalId" to "ITEM_GLOBAL_3",
            "firestoreDocumentId" to "BRANCH_LAGOS_01_batch_BATCH_GLOBAL_1"
        )
        assertTrue(isRemoteInventoryBatchDocument(batch, "BRANCH_LAGOS_01"))
    }

    @Test
    fun legacyBatchDocument_isClassifiedFromBatchDocumentId() {
        val batch = mapOf<String, Any?>(
            "branchId" to "BRANCH_LAGOS_01",
            "inventoryItemId" to 3,
            "batchNumber" to "LOT-001",
            "firestoreDocumentId" to "BRANCH_LAGOS_01_batch_BATCH_GLOBAL_1"
        )
        assertTrue(isRemoteInventoryBatchDocument(batch, "BRANCH_LAGOS_01"))
    }

    @Test
    fun taskPayloadId_isPreferredOverCompositeFirestoreDocumentId() {
        val task = mapOf<String, Any?>(
            "id" to 22831,
            "title" to "Audit stock",
            "firestoreDocumentId" to "BRANCH_LAGOS_01_22831"
        )
        assertEquals(22831, resolveRemoteOperationTaskId(task))
    }

    @Test
    fun taskStringId_isAcceptedWhenNumeric() {
        val task = mapOf<String, Any?>(
            "id" to "22831",
            "firestoreDocumentId" to "BRANCH_LAGOS_01_22831"
        )
        assertEquals(22831, resolveRemoteOperationTaskId(task))
    }

    @Test
    fun compositeOnlyTaskId_isRejected() {
        val task = mapOf<String, Any?>(
            "id" to "BRANCH_LAGOS_01_22831",
            "firestoreDocumentId" to "BRANCH_LAGOS_01_22831"
        )
        assertEquals(null, resolveRemoteOperationTaskId(task))
    }

    @Test
    fun multipleRemoteProductDocumentsForSameGlobalId_resolvesToDeterministicCanonicalCopy() {
        val doc1 = mapOf<String, Any>(
            "branchId" to "CF-171047",
            "globalId" to "ITEM_GLOBAL_PARACETAMOL",
            "inventoryItemId" to 101,
            "lastUpdated" to 1000L,
            "firestoreDocumentId" to "CF-171047_101",
            "name" to "Paracetamol 500mg"
        )
        val doc2 = mapOf<String, Any>(
            "branchId" to "CF-171047",
            "globalId" to "ITEM_GLOBAL_PARACETAMOL",
            "inventoryItemId" to 101,
            "lastUpdated" to 2000L,
            "firestoreDocumentId" to "CF-171047_alt_doc_id",
            "name" to "Paracetamol 500mg"
        )

        val resolved = com.example.work.resolveCanonicalProductDocuments(listOf(doc1, doc2), "CF-171047")
        assertEquals(1, resolved.size)
        // The newer copy wins even if the older copy has a legacy document key.
        assertEquals("CF-171047_alt_doc_id", resolved.first()["firestoreDocumentId"])
    }

    @Test
    fun multipleRemoteProductDocumentsWithoutMatchingLegacyKey_prefersMostRecentTimestamp() {
        val doc1 = mapOf<String, Any>(
            "branchId" to "CF-171047",
            "globalId" to "ITEM_GLOBAL_AMOX",
            "lastUpdated" to 1000L,
            "firestoreDocumentId" to "doc_older",
            "name" to "Amoxicillin"
        )
        val doc2 = mapOf<String, Any>(
            "branchId" to "CF-171047",
            "globalId" to "ITEM_GLOBAL_AMOX",
            "lastUpdated" to 2000L,
            "firestoreDocumentId" to "doc_newer",
            "name" to "Amoxicillin"
        )

        val resolved = com.example.work.resolveCanonicalProductDocuments(listOf(doc1, doc2), "CF-171047")
        assertEquals(1, resolved.size)
        assertEquals("doc_newer", resolved.first()["firestoreDocumentId"])
    }

    @Test
    fun equallyRecentDuplicateDocumentsWithDifferentStock_areSkippedAsAmbiguous() {
        val doc1 = mapOf<String, Any>(
            "branchId" to "CF-171047",
            "globalId" to "ITEM_GLOBAL_STOCK",
            "lastUpdated" to 2000L,
            "firestoreDocumentId" to "doc_a",
            "name" to "Paracetamol",
            "stockQuantity" to 12,
            "price" to 100.0
        )
        val doc2 = mapOf<String, Any>(
            "branchId" to "CF-171047",
            "globalId" to "ITEM_GLOBAL_STOCK",
            "lastUpdated" to 2000L,
            "firestoreDocumentId" to "doc_b",
            "name" to "Paracetamol",
            "stockQuantity" to 30,
            "price" to 100.0
        )

        val resolved = com.example.work.resolveCanonicalProductDocuments(listOf(doc1, doc2), "CF-171047")
        assertTrue(resolved.isEmpty())
    }

    @Test
    fun equallyRecentEquivalentDuplicates_resolveDeterministically() {
        val docA = mapOf<String, Any>(
            "branchId" to "CF-171047",
            "globalId" to "ITEM_GLOBAL_EQUIVALENT",
            "lastUpdated" to 2000L,
            "firestoreDocumentId" to "doc_a",
            "name" to "Amoxicillin",
            "stockQuantity" to 25,
            "price" to 500.0
        )
        val docB = mapOf<String, Any>(
            "branchId" to "CF-171047",
            "globalId" to "ITEM_GLOBAL_EQUIVALENT",
            "lastUpdated" to 2000L,
            "firestoreDocumentId" to "doc_b",
            "name" to "Amoxicillin",
            "stockQuantity" to 25,
            "price" to 500.0
        )

        val forward = com.example.work.resolveCanonicalProductDocuments(listOf(docA, docB), "CF-171047")
        val reversed = com.example.work.resolveCanonicalProductDocuments(listOf(docB, docA), "CF-171047")

        assertEquals(1, forward.size)
        assertEquals(1, reversed.size)
        assertEquals(forward.first()["firestoreDocumentId"], reversed.first()["firestoreDocumentId"])
    }
}
