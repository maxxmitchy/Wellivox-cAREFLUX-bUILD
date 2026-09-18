package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "rescue_listings")
data class RescueListing(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val firestoreId: String = "",       // Remote ID for node-to-node sync
    val productName: String,
    val batchNumber: String = "",
    val inventoryItemId: Int = 0,
    /** Stable cross-branch product identity; local inventoryItemId is branch-local. */
    val inventoryItemGlobalId: String = "",
    val inventoryBatchId: Int = 0,
    val inventoryBatchGlobalId: String = "",
    val quantity: Int = 0,
    val expiryDate: Long = 0L,
    val sellingPrice: Double = 0.0,
    val commissionPercentage: Double = 10.0,
    val rescueDurationDays: Int = 30,
    val ownerDeviceId: String = "",
    val ownerDeviceModel: String = "",
    val ownerUid: String = "",
    val branchId: String = "",
    val claimantUid: String = "",
    val claimantBranchId: String = "",
    val claimedAt: Long = 0L,
    val listedAt: Long = System.currentTimeMillis(),
    val status: String = "Available",   // Available, Accepted, In custody, Sold, Expired, Retracted
    val acceptedByDeviceId: String = "",
    val acceptedByDeviceModel: String = "",
    val acceptedAt: Long = 0L,
    val soldAt: Long = 0L,
    val profitShareAmount: Double = 0.0,
    val ownerLga: String = "",
    val ownerState: String = ""
) {
    /**
     * A rescue offer cannot outlive either its cooperative listing window
     * or the underlying medication expiry date.
     */
    val isExpired: Boolean
        get() {
            val now = System.currentTimeMillis()
            val listingWindowExpired =
                rescueDurationDays > 0 &&
                    now - listedAt >= rescueDurationDays * 24L * 60 * 60 * 1000
            val medicationExpired = expiryDate > 0L && now >= expiryDate
            return listingWindowExpired || medicationExpired
        }
}
