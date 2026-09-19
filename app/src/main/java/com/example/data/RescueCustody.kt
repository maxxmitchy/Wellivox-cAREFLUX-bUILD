package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * Local projection of physical stock that has been accepted into a
 * recipient pharmacy's custody through Rescue.
 *
 * This is deliberately linked to the real InventoryBatch by globalId rather
 * than creating a second stock system. Inventory remains authoritative for
 * sellable quantity; custody records the Rescue provenance and handoff.
 */
@Entity(
    tableName = "rescue_custody",
    indices = [
        Index(value = ["firestoreListingId"]),
        Index(value = ["recipientBranchId"]),
        Index(value = ["sourceBranchId"]),
        Index(value = ["inventoryBatchGlobalId"]),
        Index(value = ["status"])
    ]
)
data class RescueCustody(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val globalId: String = UUID.randomUUID().toString(),
    val firestoreListingId: String,
    val sourceBranchId: String,
    val recipientBranchId: String,
    val ownerUid: String,
    val claimantUid: String,
    val productName: String,
    val batchNumber: String,
    val inventoryBatchGlobalId: String,
    val inventoryItemId: Int,
    val inventoryBatchId: Int,
    val quantityReceived: Int,
    val quantityRemaining: Int,
    val expiryDate: Long,
    val acquisitionUnitPrice: Double,
    /** Price agreed by the Rescue listing and preserved for settlement. */
    val rescueSaleUnitPrice: Double,
    val rescueCommissionPercentage: Double,
    val receivedAt: Long = System.currentTimeMillis(),
    val status: String = "IN_CUSTODY",
    val clientTransactionId: String = "",
    val originatingUserUid: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)
