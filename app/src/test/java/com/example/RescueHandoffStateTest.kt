package com.example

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
}
