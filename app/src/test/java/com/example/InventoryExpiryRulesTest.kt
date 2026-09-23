package com.example

import com.example.data.InventoryExpiryRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun requiredExpiryDate_parsesValidDateStrictly() {
        val parsed = InventoryExpiryRules.parseRequiredExpiryDate("2027-09-23")

        assertEquals(
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
                isLenient = false
            }.parse("2027-09-23")?.time,
            parsed
        )
    }

    @Test
    fun requiredExpiryDate_rejectsBlankMalformedAndImpossibleDates() {
        assertNull(InventoryExpiryRules.parseRequiredExpiryDate(""))
        assertNull(InventoryExpiryRules.parseRequiredExpiryDate("2027-9-23"))
        assertNull(InventoryExpiryRules.parseRequiredExpiryDate("2027-02-29"))
        assertNull(InventoryExpiryRules.parseRequiredExpiryDate("2027-13-01"))
        assertNull(InventoryExpiryRules.parseRequiredExpiryDate("2027-09-23-extra"))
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
