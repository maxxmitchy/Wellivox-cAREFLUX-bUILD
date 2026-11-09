package com.example

import com.example.data.isBranchMarketplacePublished
import com.example.data.canBranchOptIntoMarketplace
import com.example.data.isBranchRescueMarketplaceEnabled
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
    fun rescueAndCustomerPublicationFlagsAreIndependentAndFailClosed() {
        assertFalse(isBranchRescueMarketplaceEnabled(null))
        assertFalse(isBranchRescueMarketplaceEnabled(emptyMap()))
        assertFalse(isBranchRescueMarketplaceEnabled(mapOf("rescueMarketplaceEnabled" to "true")))

        assertTrue(isBranchRescueMarketplaceEnabled(mapOf("rescueMarketplaceEnabled" to true)))
        assertFalse(isBranchMarketplacePublished(mapOf("rescueMarketplaceEnabled" to true)))
        assertTrue(isBranchMarketplacePublished(mapOf("marketplaceEnabled" to true)))
        assertFalse(isBranchRescueMarketplaceEnabled(mapOf("marketplaceEnabled" to true)))
    }

    @Test
    fun publicationRequiresActiveBranchAndCompleteCustomerFacingIdentity() {
        assertFalse(canBranchOptIntoMarketplace(null))
        assertFalse(canBranchOptIntoMarketplace(emptyMap()))
        assertFalse(canBranchOptIntoMarketplace(mapOf(
            "isActive" to false, "pharmacyId" to "pharmacy-1",
            "name" to "Careflux", "city" to "Ikeja", "state" to "Lagos"
        )))
        assertFalse(canBranchOptIntoMarketplace(mapOf(
            "isActive" to true, "name" to "Careflux", "city" to "Ikeja", "state" to "Lagos"
        )))
        assertFalse(canBranchOptIntoMarketplace(mapOf(
            "isActive" to true, "pharmacyId" to "pharmacy-1",
            "name" to "Careflux", "state" to "Lagos"
        )))
        assertFalse(canBranchOptIntoMarketplace(mapOf(
            "isActive" to true, "pharmacyId" to "pharmacy-1",
            "name" to "Careflux", "city" to " ", "state" to "Lagos"
        )))
        assertFalse(canBranchOptIntoMarketplace(mapOf(
            "isActive" to true, "pharmacyId" to "pharmacy-1",
            "name" to "Careflux", "city" to "Ikeja", "state" to ""
        )))
        assertTrue(canBranchOptIntoMarketplace(mapOf(
            "isActive" to true, "pharmacyId" to "pharmacy-1",
            "name" to "Careflux", "city" to "Ikeja", "state" to "Lagos"
        )))
    }
}
