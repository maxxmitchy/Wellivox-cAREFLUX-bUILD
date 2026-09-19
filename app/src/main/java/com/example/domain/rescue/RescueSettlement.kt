package com.example.domain.rescue

/**
 * Immutable accounting identity for value recovered from one recorded Rescue sale.
 *
 * Settlement does not recalculate or mutate the physical sale. The remote
 * transaction derives the authoritative economics from the immutable sale event.
 */
data class RescueSettlement(
    val settlementId: String,
    val listingId: String,
    val ownerUid: String,
    val sourceBranchId: String,
    val saleEventId: String,
    val grossSaleRevenue: Double,
    val rescuerShare: Double,
    val settlementAmount: Double,
    val actorUid: String,
    val createdAt: Long,
    val status: Status = Status.COMMITTED
) {
    enum class Status {
        PENDING,
        COMMITTED,
        FAILED,
        CANCELLED
    }
}

object RescueSettlementRules {
    fun canCommit(settlement: RescueSettlement): Boolean =
        settlement.settlementId.isNotBlank() &&
            settlement.listingId.isNotBlank() &&
            settlement.ownerUid.isNotBlank() &&
            settlement.sourceBranchId.isNotBlank() &&
            settlement.saleEventId.isNotBlank() &&
            settlement.actorUid.isNotBlank() &&
            settlement.grossSaleRevenue > 0.0 &&
            settlement.rescuerShare >= 0.0 &&
            settlement.settlementAmount >= 0.0 &&
            settlement.settlementAmount == settlement.rescuerShare

    fun isReplay(existing: RescueSettlement, requested: RescueSettlement): Boolean =
        existing.settlementId == requested.settlementId &&
            existing.listingId == requested.listingId &&
            existing.ownerUid == requested.ownerUid &&
            existing.sourceBranchId == requested.sourceBranchId &&
            existing.saleEventId == requested.saleEventId &&
            existing.grossSaleRevenue == requested.grossSaleRevenue &&
            existing.rescuerShare == requested.rescuerShare &&
            existing.settlementAmount == requested.settlementAmount

    fun canTransition(from: RescueSettlement.Status, to: RescueSettlement.Status): Boolean =
        when (from) {
            RescueSettlement.Status.PENDING ->
                to in setOf(
                    RescueSettlement.Status.COMMITTED,
                    RescueSettlement.Status.FAILED,
                    RescueSettlement.Status.CANCELLED
                )
            RescueSettlement.Status.COMMITTED,
            RescueSettlement.Status.FAILED,
            RescueSettlement.Status.CANCELLED -> false
        }
}
