package com.example

import com.example.util.InventoryPriceReviewPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryPriceReviewPolicyTest {
    private val day = 24L * 60L * 60L * 1000L

    @Test
    fun neverVerifiedPriceIsDueImmediately() {
        assertTrue(InventoryPriceReviewPolicy.isReviewDue(null, 1_000_000L))
        assertTrue(InventoryPriceReviewPolicy.isReviewDue(0L, 1_000_000L))
    }

    @Test
    fun defaultReviewCadenceIsNinetyDays() {
        val now = 200L * day
        assertFalse(InventoryPriceReviewPolicy.isReviewDue(now - 89L * day, now))
        assertTrue(InventoryPriceReviewPolicy.isReviewDue(now - 90L * day, now))
        assertTrue(InventoryPriceReviewPolicy.isReviewDue(now - 120L * day, now))
    }

    @Test
    fun configuredCadenceIsClampedToSafeBounds() {
        assertEquals(30L * day, InventoryPriceReviewPolicy.intervalMillis(1L))
        assertEquals(180L * day, InventoryPriceReviewPolicy.intervalMillis(180L))
        assertEquals(365L * day, InventoryPriceReviewPolicy.intervalMillis(900L))
    }

    @Test
    fun futureVerificationTimestampDoesNotGenerateRepeatedTasks() {
        val now = 100L * day
        assertFalse(InventoryPriceReviewPolicy.isReviewDue(now + day, now))
    }
}
