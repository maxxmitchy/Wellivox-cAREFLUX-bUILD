package com.example

import com.example.domain.inventory.InventoryCycleCountPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryCycleCountPolicyTest {

    @Test
    fun newlyReceivedStockGetsAFullCycleCountGracePeriod() {
        val now = 2_000_000_000_000L
        val cutoff = now - 14L * 24L * 60L * 60L * 1000L
        val firstReceipt = now - 2L * 24L * 60L * 60L * 1000L

        assertEquals(
            firstReceipt,
            InventoryCycleCountPolicy.baselineAt(
                lastReconciledAt = 0L,
                firstBatchReceivedAt = firstReceipt,
                lastUpdated = now
            )
        )
        assertFalse(
            InventoryCycleCountPolicy.isDue(
                lastReconciledAt = 0L,
                firstBatchReceivedAt = firstReceipt,
                lastUpdated = now,
                cutoff = cutoff
            )
        )
    }

    @Test
    fun oldNeverCountedStockBecomesDueAfterItsFirstReceiptWindow() {
        val now = 2_000_000_000_000L
        val cutoff = now - 14L * 24L * 60L * 60L * 1000L
        val firstReceipt = now - 30L * 24L * 60L * 60L * 1000L

        assertTrue(
            InventoryCycleCountPolicy.isDue(
                lastReconciledAt = 0L,
                firstBatchReceivedAt = firstReceipt,
                lastUpdated = now,
                cutoff = cutoff
            )
        )
    }

    @Test
    fun physicalReconciliationTakesPrecedenceOverLaterBatchReceipts() {
        val lastCount = 1_900_000_000_000L
        val laterReceipt = 1_990_000_000_000L

        assertEquals(
            lastCount,
            InventoryCycleCountPolicy.baselineAt(
                lastReconciledAt = lastCount,
                firstBatchReceivedAt = laterReceipt,
                lastUpdated = laterReceipt
            )
        )
    }
}
