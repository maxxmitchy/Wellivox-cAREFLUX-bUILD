package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

object BatchStatus {
    const val ACTIVE = "ACTIVE"
    const val EXPIRED = "EXPIRED"
    const val QUARANTINED = "QUARANTINED"
    const val DAMAGED = "DAMAGED"
    const val DEPLETED = "DEPLETED"
}

@Serializable
@Entity(
    tableName = "inventory_batches",
    indices = [
        Index(value = ["inventoryItemId"]),
        Index(value = ["batchNumber"]),
        Index(value = ["status"]),
        Index(value = ["branchId"]),
        Index(value = ["globalId"]),
        Index(value = ["branchId", "globalId"]),
        Index(value = ["branchId", "inventoryItemId"]),
        Index(value = ["branchId", "inventoryItemId", "batchNumber"]),
        Index(value = ["inventoryItemGlobalId"]),
        Index(value = ["branchId", "inventoryItemGlobalId"])
    ]
)
data class InventoryBatch(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val inventoryItemId: Int,
    /**
     * Stable distributed identity of the parent inventory item. Room uses
     * inventoryItemId for local joins; this field keeps the parent relationship
     * stable when the database is rebuilt on another device.
     */
    val inventoryItemGlobalId: String = "",
    val batchNumber: String,
    val stockQuantity: Int,
    val expiryDate: Long,
    val dateReceived: Long = System.currentTimeMillis(),
    val supplier: String = "",
    val price: Double = 0.0,
    val costPrice: Double = 0.0,
    val receivedAt: Long = 0L,
    val status: String = BatchStatus.ACTIVE,
    val branchId: String = "",
    val version: Long = 1L,
    val updatedAt: Long = 0L,
    val originatingUserUid: String = "",
    val globalId: String = ""
)
