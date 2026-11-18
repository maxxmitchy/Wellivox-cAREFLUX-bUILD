package com.example.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "inventory_items",
    indices = [Index(value = ["branchId", "canonicalProductId"])]
)
data class InventoryItem(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    val dosage: String,
    val stockQuantity: Int,
    val minRequiredStock: Int,
    val category: String,
    val price: Double = 0.0,
    val expiryDate: Long = 0L,
    val batchNumber: String = "",
    val supplier: String = "",
    val unitForm: String = "",
    val lastSoldDate: Long = 0L,
    val totalSoldQuantity: Int = 0,
    val imageUri: String? = null,
    val brand: String = "",
    val salesStrategy: String = "",
    val isFastMoving: Boolean = false,
    val globalId: String = java.util.UUID.randomUUID().toString(),
    val syncStatus: String = "SYNCED",
    val lastUpdated: Long = System.currentTimeMillis(),
    val lastReconciledAt: Long = 0L,
    val branchId: String = "",
    val originatingUserUid: String = "",
    /** Optional master-catalogue link; not the branch inventory or marketplace listing identity. */
    val canonicalProductId: String = "",
    /** Last branch-level selling-price confirmation; independent of stock reconciliation. */
    @ColumnInfo(defaultValue = "0")
    val lastPriceVerifiedAt: Long = 0L,
    /** Branch-configurable selling-price review cadence. */
    @ColumnInfo(defaultValue = "90")
    val priceReviewIntervalDays: Int = 90,
    /** AUTO, ACTIVE, REVIEW, DO_NOT_RESTOCK or SEASONAL; scoped to this branch item. */
    @ColumnInfo(defaultValue = "'AUTO'")
    val replenishmentIntent: String = "AUTO",
    /** Explicit legal supply classification; unknown inventory must fail closed in customer checkout. */
    @ColumnInfo(defaultValue = "'UNCLASSIFIED'")
    val prescriptionStatus: String = "UNCLASSIFIED"
) {
    val isLowStock: Boolean
        get() = stockQuantity <= minRequiredStock
}
