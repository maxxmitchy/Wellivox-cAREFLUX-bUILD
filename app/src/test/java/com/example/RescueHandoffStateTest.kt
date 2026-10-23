package com.example

import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.data.RescueCustody
import com.example.data.RescueListing
import com.example.domain.rescue.matchesRescueHandoffReplay
import com.example.domain.rescue.RescueTransfer
import com.example.domain.rescue.RescueTransferRules
import com.example.domain.rescue.RescueHandoffReplayState
import com.example.domain.rescue.RescueHandoffReplayRules
import com.example.domain.rescue.RescueSaleReplayState
import com.example.domain.rescue.RescueSaleReplayRules
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescueHandoffStateTest {
    @Test
    fun transfer_requires_receive_before_terminal_success() {
        assertTrue(
            RescueTransferRules.canTransition(
                RescueTransfer.Status.INITIATED,
                RescueTransfer.Status.IN_TRANSIT
            )
        )
        assertTrue(
            RescueTransferRules.canTransition(
                RescueTransfer.Status.IN_TRANSIT,
                RescueTransfer.Status.RECEIVED
            )
        )
        assertFalse(
            RescueTransferRules.canTransition(
                RescueTransfer.Status.RECEIVED,
                RescueTransfer.Status.IN_TRANSIT
            )
        )
        assertFalse(
            RescueTransferRules.canTransition(
                RescueTransfer.Status.FAILED,
                RescueTransfer.Status.RECEIVED
            )
        )
    }

    @Test
    fun lostResponseReplay_converges_only_when_physical_mutation_is_complete() {
        val transferId = "transfer-replay-1"
        val batchGlobalId = "physical-batch-replay-1"

        val complete = RescueHandoffReplayState(
            listingStatus = "In custody",
            listingTransferId = transferId,
            sourceItemTransferId = transferId,
            sourceBatchTransferId = transferId,
            destinationItemExists = true,
            destinationBatchExists = true,
            destinationBatchTransferId = transferId,
            destinationBatchGlobalId = batchGlobalId
        )
        assertTrue(
            RescueHandoffReplayRules.isComplete(complete, transferId, batchGlobalId)
        )
    }

    @Test
    fun replay_does_not_converge_from_event_alone() {
        val transferId = "transfer-replay-2"
        val batchGlobalId = "physical-batch-replay-2"

        val incomplete = RescueHandoffReplayState(
            listingStatus = "Accepted",
            listingTransferId = null,
            sourceItemTransferId = null,
            sourceBatchTransferId = null,
            destinationItemExists = false,
            destinationBatchExists = false,
            destinationBatchTransferId = null,
            destinationBatchGlobalId = null
        )
        assertFalse(
            RescueHandoffReplayRules.isComplete(incomplete, transferId, batchGlobalId)
        )
    }

    @Test
    fun replay_rejects_wrong_physical_batch_lineage() {
        val transferId = "transfer-replay-3"

        val wrongLineage = RescueHandoffReplayState(
            listingStatus = "In custody",
            listingTransferId = transferId,
            sourceItemTransferId = transferId,
            sourceBatchTransferId = transferId,
            destinationItemExists = true,
            destinationBatchExists = true,
            destinationBatchTransferId = transferId,
            destinationBatchGlobalId = "different-physical-batch"
        )
        assertFalse(
            RescueHandoffReplayRules.isComplete(
                wrongLineage,
                transferId,
                "physical-batch-replay-3"
            )
        )
    }

    @Test
    fun lostResponseSaleReplay_converges_with_matching_event_and_listing() {
        val state = RescueSaleReplayState(
            listingExists = true,
            listingClaimantUid = "claimant",
            listingClaimantBranchId = "branch-destination",
            listingStatus = "In custody",
            listingQuantity = 2L,
            saleEventExists = true,
            saleEventListingId = "listing-sale",
            saleEventClaimantUid = "claimant",
            saleEventBranchId = "branch-destination",
            saleEventQuantity = 2L,
            saleEventRemainingQuantity = 2L
        )
        assertTrue(
            RescueSaleReplayRules.isComplete(
                state, "listing-sale", "claimant", "branch-destination", 2
            )
        )
    }

    @Test
    fun saleReplay_does_not_converge_from_mismatched_event() {
        val state = RescueSaleReplayState(
            listingExists = true,
            listingClaimantUid = "claimant",
            listingClaimantBranchId = "branch-destination",
            listingStatus = "In custody",
            listingQuantity = 4L,
            saleEventExists = true,
            saleEventListingId = "different-listing",
            saleEventClaimantUid = "claimant",
            saleEventBranchId = "branch-destination",
            saleEventQuantity = 2L,
            saleEventRemainingQuantity = 2L
        )
        assertFalse(
            RescueSaleReplayRules.isComplete(
                state, "listing-sale", "claimant", "branch-destination", 2
            )
        )
    }

    @Test
    fun existingCustodyReplay_requiresMatchingImmutableHandoffLineage() {
        val listing = RescueListing(
            firestoreId = "listing-replay",
            productName = "Medicine",
            batchNumber = "BATCH-1",
            inventoryItemId = 11,
            inventoryItemGlobalId = "product-global-1",
            inventoryBatchId = 21,
            inventoryBatchGlobalId = "batch-global-1",
            quantity = 10,
            expiryDate = 1_900_000_000_000L,
            sellingPrice = 800.0,
            commissionPercentage = 12.5,
            ownerUid = "owner-1",
            branchId = "source-branch",
            claimantUid = "claimant-1",
            claimantBranchId = "recipient-branch",
            status = "Accepted"
        )
        val custody = RescueCustody(
            firestoreListingId = listing.firestoreId,
            sourceBranchId = listing.branchId,
            recipientBranchId = listing.claimantBranchId,
            ownerUid = listing.ownerUid,
            claimantUid = listing.claimantUid,
            productName = listing.productName,
            batchNumber = listing.batchNumber,
            inventoryBatchGlobalId = listing.inventoryBatchGlobalId,
            inventoryItemId = 31,
            inventoryBatchId = 41,
            quantityReceived = listing.quantity,
            quantityRemaining = 4,
            expiryDate = listing.expiryDate,
            acquisitionUnitPrice = 500.0,
            rescueSaleUnitPrice = listing.sellingPrice,
            rescueCommissionPercentage = listing.commissionPercentage,
            status = "IN_CUSTODY",
            clientTransactionId = "transfer-replay"
        )

        val recipientItem = InventoryItem(
            id = 31, name = listing.productName, dosage = "500mg",
            stockQuantity = 4, minRequiredStock = 0, category = "Test",
            price = listing.sellingPrice, branchId = "recipient-branch",
            globalId = listing.inventoryItemGlobalId
        )
        val recipientBatch = InventoryBatch(
            id = 41, inventoryItemId = recipientItem.id,
            batchNumber = listing.batchNumber, stockQuantity = 4,
            expiryDate = listing.expiryDate, price = listing.sellingPrice,
            costPrice = 500.0, status = BatchStatus.ACTIVE,
            branchId = "recipient-branch",
            globalId = listing.inventoryBatchGlobalId
        )

        // A replay after selling some units remains valid only when the physical
        // batch still agrees with the remaining custody quantity.
        assertTrue(
            matchesRescueHandoffReplay(
                listing, custody, "claimant-1", "recipient-branch",
                recipientItem, recipientBatch
            )
        )
        assertFalse(
            matchesRescueHandoffReplay(
                listing, custody, "different-claimant", "recipient-branch",
                recipientItem, recipientBatch
            )
        )
        assertFalse(
            matchesRescueHandoffReplay(
                listing, custody, "claimant-1", "different-branch",
                recipientItem, recipientBatch
            )
        )
        assertFalse(
            matchesRescueHandoffReplay(
                listing.copy(inventoryBatchGlobalId = "different-batch"),
                custody, "claimant-1", "recipient-branch",
                recipientItem, recipientBatch
            )
        )
        assertFalse(
            matchesRescueHandoffReplay(
                listing.copy(sellingPrice = 999.0),
                custody, "claimant-1", "recipient-branch",
                recipientItem, recipientBatch
            )
        )
        assertFalse(
            matchesRescueHandoffReplay(
                listing, custody, "claimant-1", "recipient-branch",
                recipientItem, recipientBatch.copy(stockQuantity = 5)
            )
        )
        assertFalse(
            matchesRescueHandoffReplay(
                listing, custody, "claimant-1", "recipient-branch",
                recipientItem, null
            )
        )
    }

}
