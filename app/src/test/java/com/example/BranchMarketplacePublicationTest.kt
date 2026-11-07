package com.example

import com.example.data.isBranchMarketplacePublished
import com.example.data.canBranchOptIntoMarketplace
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
    @Test
    fun publicationRequiresActiveBranchAndPublicLocationMetadata() {
        assertFalse(canBranchOptIntoMarketplace(null))
        assertFalse(canBranchOptIntoMarketplace(emptyMap()))
        assertFalse(canBranchOptIntoMarketplace(mapOf(
            "isActive" to false, "name" to "Careflux", "lga" to "Ikeja", "state" to "Lagos"
        )))
        assertFalse(canBranchOptIntoMarketplace(mapOf(
            "isActive" to true, "name" to "Careflux", "lga" to "", "state" to "Lagos"
        )))
        assertTrue(canBranchOptIntoMarketplace(mapOf(
            "isActive" to true, "name" to "Careflux", "lga" to "Ikeja", "state" to "Lagos"
        )))
    }

}
