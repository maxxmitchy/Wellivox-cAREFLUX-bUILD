package com.example.data

import kotlinx.serialization.Serializable

enum class BatchStockDiscrepancyStatus {
    MATCH,
    ITEM_GT_BATCHES,
    BATCHES_GT_ITEM,
    NO_BATCHES,
    INVALID_BATCH
}

@Serializable
data class BatchReconciliationReport(
    val itemId: Int,
    val itemName: String,
    val branchId: String,
    val itemStock: Int,
    val totalBatchStock: Int,
    val activeBatchesCount: Int,
    val status: BatchStockDiscrepancyStatus,
    val discrepancy: Int
)
