package com.example

import com.example.data.InventoryExpiryRules
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryExpiryRulesTest {

    @Test
    fun zero_or_negative_expiry_is_treated_as_no_expiry() {
        val now = 1_000_000L

        assertTrue(InventoryExpiryRules.isSaleable(0L, now))
        assertTrue(InventoryExpiryRules.isSaleable(-1L, now))
    }

    @Test
    fun future_expiry_is_saleable() {
        val now = 1_000_000L

        assertTrue(InventoryExpiryRules.isSaleable(now + 1L, now))
    }

    @Test
    fun expired_positive_timestamp_is_not_saleable() {
        val now = 1_000_000L

        assertFalse(InventoryExpiryRules.isSaleable(now, now))
        assertFalse(InventoryExpiryRules.isSaleable(now - 1L, now))
    }
}
