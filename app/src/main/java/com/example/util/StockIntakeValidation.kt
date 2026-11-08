package com.example.util

/**
 * Keeps subsequent stock receipts aligned with the initial-intake batch policy.
 * Batch identity and expiry are never silently invented or rewritten during receipt.
 */
object StockIntakeValidation {
    fun validate(
        batchNumber: String,
        suppliedExpiryDate: Long,
        existingBatchExpiryDate: Long?,
        now: Long
    ): String? {
        val normalizedBatch = batchNumber.trim()
        if (
            normalizedBatch.isBlank() ||
            normalizedBatch.startsWith("MIGRATED-LEGACY-", ignoreCase = true) ||
            normalizedBatch.startsWith("LOT-", ignoreCase = true) ||
            normalizedBatch.startsWith("BAT-", ignoreCase = true) ||
            normalizedBatch.equals("N/A", ignoreCase = true) ||
            normalizedBatch.equals("None", ignoreCase = true)
        ) {
            return "Enter the actual manufacturer batch number before receiving stock."
        }

        val existingExpiry = existingBatchExpiryDate ?: 0L
        if (suppliedExpiryDate > 0L && existingExpiry > 0L && suppliedExpiryDate != existingExpiry) {
            return "This batch number already has a different expiry date. Verify the batch details before receiving stock."
        }

        val effectiveExpiry = suppliedExpiryDate.takeIf { it > 0L } ?: existingExpiry
        if (effectiveExpiry <= now) {
            return "Enter a valid future expiry date before receiving stock."
        }
        return null
    }
}
