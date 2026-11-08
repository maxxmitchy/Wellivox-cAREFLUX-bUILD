package com.example

import com.example.util.StockIntakeValidation
import com.example.ui.shouldCreatePhysicalLowStockVerification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StockIntakeValidationTest {
    private val now = 1_800_000_000_000L
    private val futureExpiry = now + 365L * 24 * 60 * 60 * 1000

    @Test
    fun rejectsBlankOrGeneratedBatchIdentifiers() {
        listOf("", "   ", "MIGRATED-LEGACY-1", "N/A", "None").forEach { batch ->
            assertEquals(
                "Enter the actual manufacturer batch number before receiving stock.",
                StockIntakeValidation.validate(batch, futureExpiry, null, now)
            )
        }
    }

    @Test
    fun acceptsManufacturerBatchNumbersBeginningWithCommonPrefixes() {
        assertNull(StockIntakeValidation.validate("LOT-12345", futureExpiry, null, now))
        assertNull(StockIntakeValidation.validate("BAT-12345", futureExpiry, null, now))
    }

    @Test
    fun rejectsMissingOrExpiredExpiryForNewBatch() {
        assertEquals(
            "Enter a valid future expiry date before receiving stock.",
            StockIntakeValidation.validate("ABC123", 0L, null, now)
        )
        assertEquals(
            "Enter a valid future expiry date before receiving stock.",
            StockIntakeValidation.validate("ABC123", now, null, now)
        )
    }

    @Test
    fun acceptsActualBatchWithFutureExpiry() {
        assertNull(StockIntakeValidation.validate("ABC123", futureExpiry, null, now))
    }

    @Test
    fun existingBatchCanReuseItsRecordedExpiryWhenNoNewExpiryIsSupplied() {
        assertNull(StockIntakeValidation.validate("ABC123", 0L, futureExpiry, now))
    }

    @Test
    fun rejectsChangingExpiryForAnExistingBatchIdentity() {
        assertEquals(
            "This batch number already has a different expiry date. Verify the batch details before receiving stock.",
            StockIntakeValidation.validate("ABC123", futureExpiry + 86_400_000L, futureExpiry, now)
        )
    }

    @Test
    fun rejectsAnExistingBatchWhoseRecordedExpiryIsNoLongerValid() {
        assertEquals(
            "Enter a valid future expiry date before receiving stock.",
            StockIntakeValidation.validate("ABC123", 0L, now, now)
        )
    }
}
