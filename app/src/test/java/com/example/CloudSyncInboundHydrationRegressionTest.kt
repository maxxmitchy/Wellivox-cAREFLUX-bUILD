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
}
