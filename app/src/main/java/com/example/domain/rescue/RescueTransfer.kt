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
