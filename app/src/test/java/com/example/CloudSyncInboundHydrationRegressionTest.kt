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
        // doc1 matches expectedId "CF-171047_101", so it is preferred as canonical
        assertEquals("CF-171047_101", resolved.first()["firestoreDocumentId"])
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
}
