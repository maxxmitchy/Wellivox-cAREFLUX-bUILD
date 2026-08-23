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
        Index(value = ["status"])
    ]
)
data class InventoryBatch(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val inventoryItemId: Int,
    val batchNumber: String,
    val stockQuantity: Int,
    val expiryDate: Long,
    val dateReceived: Long = System.currentTimeMillis(),
    val supplier: String = "",
    val price: Double = 0.0,
    val costPrice: Double = 0.0,
    val receivedAt: Long = 0L,
    val status: String = BatchStatus.ACTIVE
)
