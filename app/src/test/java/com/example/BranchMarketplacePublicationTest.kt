package com.example

import com.example.data.isBranchMarketplacePublished
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BranchMarketplacePublicationTest {
    @Test
    fun missingBranchMetadataFailsClosed() {
        assertFalse(isBranchMarketplacePublished(null))
        assertFalse(isBranchMarketplacePublished(emptyMap()))
    }

    @Test
    fun missingOrMalformedFlagFailsClosed() {
        assertFalse(isBranchMarketplacePublished(mapOf("name" to "Branch")))
        assertFalse(isBranchMarketplacePublished(mapOf("marketplaceEnabled" to "true")))
        assertFalse(isBranchMarketplacePublished(mapOf("marketplaceEnabled" to 1)))
    }

    @Test
    fun persistedBooleanIsRespected() {
        assertTrue(isBranchMarketplacePublished(mapOf("marketplaceEnabled" to true)))
        assertFalse(isBranchMarketplacePublished(mapOf("marketplaceEnabled" to false)))
    }
}
