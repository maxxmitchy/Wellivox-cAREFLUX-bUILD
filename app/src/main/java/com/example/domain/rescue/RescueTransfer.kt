package com.example.domain.rescue

/**
 * Durable identity for a physical Rescue movement.
 *
 * A transfer is deliberately separate from a listing claim: accepting an offer
 * is a commercial decision; receiving custody is a physical inventory event.
 */
data class RescueTransfer(
    val transferId: String,
    val listingId: String,
    val sourceBranchId: String,
    val destinationBranchId: String,
    val sourceInventoryItemId: Int,
    val sourceBatchId: Int,
    val sourceBatchGlobalId: String,
    val destinationInventoryItemId: Int,
    val destinationBatchGlobalId: String,
    val quantity: Int,
    val claimantUid: String,
    val ownerUid: String,
    val status: Status = Status.INITIATED,
    val initiatedAt: Long,
    val receivedAt: Long? = null,
    val failureReason: String? = null
) {
    enum class Status {
        INITIATED,
        IN_TRANSIT,
        RECEIVED,
        FAILED,
        CANCELLED
    }
}

object RescueTransferRules {
    fun canTransition(from: RescueTransfer.Status, to: RescueTransfer.Status): Boolean = when (from) {
        RescueTransfer.Status.INITIATED ->
            to in setOf(RescueTransfer.Status.IN_TRANSIT, RescueTransfer.Status.RECEIVED, RescueTransfer.Status.FAILED, RescueTransfer.Status.CANCELLED)
        RescueTransfer.Status.IN_TRANSIT ->
            to in setOf(RescueTransfer.Status.RECEIVED, RescueTransfer.Status.FAILED)
        RescueTransfer.Status.RECEIVED,
        RescueTransfer.Status.FAILED,
        RescueTransfer.Status.CANCELLED -> false
    }
}

/**
 * Server-side replay must only converge when the original transaction's
 * physical mutations are visibly present. An event alone is not sufficient.
 */
data class RescueHandoffReplayState(
    val listingStatus: String?,
    val listingTransferId: String?,
    val sourceItemTransferId: String?,
    val sourceBatchTransferId: String?,
    val destinationItemExists: Boolean,
    val destinationBatchExists: Boolean,
    val destinationBatchTransferId: String?,
    val destinationBatchGlobalId: String?
)

object RescueHandoffReplayRules {
    fun isComplete(state: RescueHandoffReplayState, transferId: String, sourceBatchGlobalId: String): Boolean =
        state.listingStatus == "In custody" &&
            state.listingTransferId == transferId &&
            state.sourceItemTransferId == transferId &&
            state.sourceBatchTransferId == transferId &&
            state.destinationItemExists &&
            state.destinationBatchExists &&
            state.destinationBatchTransferId == transferId &&
            state.destinationBatchGlobalId == sourceBatchGlobalId
}

data class RescueSaleReplayState(
    val listingExists: Boolean,
    val listingClaimantUid: String?,
    val listingClaimantBranchId: String?,
    val listingStatus: String?,
    val listingQuantity: Long?,
    val saleEventExists: Boolean,
    val saleEventListingId: String?,
    val saleEventClaimantUid: String?,
    val saleEventBranchId: String?,
    val saleEventQuantity: Long?,
    val saleEventRemainingQuantity: Long?
)

object RescueSaleReplayRules {
    fun isComplete(
        state: RescueSaleReplayState,
        listingId: String,
        claimantUid: String,
        claimantBranchId: String,
        quantity: Int
    ): Boolean =
        state.saleEventExists &&
            state.saleEventListingId == listingId &&
            state.saleEventClaimantUid == claimantUid &&
            state.saleEventBranchId == claimantBranchId &&
            state.saleEventQuantity == quantity.toLong() &&
            state.listingExists &&
            state.listingClaimantUid == claimantUid &&
            state.listingClaimantBranchId == claimantBranchId &&
            state.listingStatus in setOf("In custody", "Sold") &&
            (state.saleEventRemainingQuantity ?: -1L) >= 0L &&
            (state.listingQuantity ?: -1L) >= 0L &&
            state.listingQuantity!! <= state.saleEventRemainingQuantity!!
}
