package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "purchase_orders",
    indices = [
        Index(value = ["poGlobalId"], unique = true),
        Index(value = ["clientTransactionId"], unique = true),
        Index(value = ["branchId", "status"]),
        Index(value = ["branchId", "supplierId"]),
        Index(value = ["branchId", "createdAt"])
    ]
)
data class PurchaseOrder(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val poGlobalId: String,
    val clientTransactionId: String,
    val poNumber: String,
    val branchId: String,
    val supplierId: Long = 0L,
    val supplierNameSnapshot: String,
    val status: String = STATUS_DRAFT,
    val orderDate: Long = System.currentTimeMillis(),
    val expectedDeliveryDate: Long = 0L,
    val approvedAt: Long? = null,
    val approvedByUserUid: String? = null,
    val totalCost: Double = 0.0,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val originatingUserUid: String,
    val version: Long = 1L
) {
    fun canTransitionTo(targetStatus: String): Boolean = canTransition(status, targetStatus)

    companion object {
        const val STATUS_DRAFT = "DRAFT"
        const val STATUS_SUBMITTED = "SUBMITTED"
        const val STATUS_APPROVED = "APPROVED"
        const val STATUS_ORDERED = "ORDERED"
        const val STATUS_PARTIALLY_RECEIVED = "PARTIALLY_RECEIVED"
        const val STATUS_RECEIVED = "RECEIVED"
        const val STATUS_CANCELLED = "CANCELLED"
        const val STATUS_CLOSED = "CLOSED"

        val VALID_STATUSES = setOf(
            STATUS_DRAFT,
            STATUS_SUBMITTED,
            STATUS_APPROVED,
            STATUS_ORDERED,
            STATUS_PARTIALLY_RECEIVED,
            STATUS_RECEIVED,
            STATUS_CANCELLED,
            STATUS_CLOSED
        )

        fun canTransition(fromStatus: String, toStatus: String): Boolean {
            if (fromStatus == toStatus) return true
            return when (fromStatus) {
                STATUS_DRAFT -> toStatus in setOf(STATUS_SUBMITTED, STATUS_APPROVED, STATUS_CANCELLED)
                STATUS_SUBMITTED -> toStatus in setOf(STATUS_APPROVED, STATUS_DRAFT, STATUS_CANCELLED)
                STATUS_APPROVED -> toStatus in setOf(STATUS_ORDERED, STATUS_CANCELLED)
                STATUS_ORDERED -> toStatus in setOf(STATUS_PARTIALLY_RECEIVED, STATUS_RECEIVED, STATUS_CANCELLED)
                STATUS_PARTIALLY_RECEIVED -> toStatus in setOf(STATUS_RECEIVED, STATUS_CANCELLED, STATUS_CLOSED)
                STATUS_RECEIVED -> toStatus == STATUS_CLOSED
                STATUS_CANCELLED -> false // Terminal
                STATUS_CLOSED -> false    // Terminal
                else -> false
            }
        }
    }
}
