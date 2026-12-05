package com.example.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FirestoreRemoteDataSourceImplTest {

    @Test
    fun buildInitialBranchMap_disablesAiContentAndPharmacyTriageForNewPharmacy() {
        val branch = FirestoreRemoteDataSourceImpl.buildInitialBranchMap(
            finalBranchCode = "CF-123456",
            pharmacyId = "pharmacy-1",
            cleanName = "Test Pharmacy",
            cleanLga = "Ikeja",
            cleanState = "Lagos",
            uid = "uid-1",
            displayName = "Test Manager",
            email = "manager@example.com",
            createdAt = 1L
        )

        assertEquals("pharmacy-1", branch["pharmacyId"])
        assertFalse(branch["aiContentEnabled"] as Boolean)
        assertFalse(branch["triageEnabled"] as Boolean)
        assertFalse(branch["marketplaceEnabled"] as Boolean)
        assertFalse(branch["rescueMarketplaceEnabled"] as Boolean)
    }
    @Test
    fun buildInitialPharmacyMap_createsOwnedActiveNigeriaWorkspace() {
        val pharmacy = FirestoreRemoteDataSourceImpl.buildInitialPharmacyMap(
            pharmacyId = "pharmacy-1",
            cleanName = "Test Pharmacy",
            ownerUid = "uid-1",
            createdAt = 1L
        )

        assertEquals("pharmacy-1", pharmacy["id"])
        assertEquals("Test Pharmacy", pharmacy["name"])
        assertEquals("uid-1", pharmacy["ownerUid"])
        assertEquals("uid-1", pharmacy["createdBy"])
        assertEquals("active", pharmacy["status"])
        assertEquals("Africa/Lagos", pharmacy["timezone"])
        assertEquals(1, pharmacy["schemaVersion"])
        assertEquals(1L, pharmacy["createdAt"])
        assertEquals(1L, pharmacy["updatedAt"])
    }

    @Test
    fun buildInitialPharmacyMap_rejectsMissingIdentityFields() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            FirestoreRemoteDataSourceImpl.buildInitialPharmacyMap(
                pharmacyId = "", cleanName = "Test Pharmacy", ownerUid = "uid-1", createdAt = 1L
            )
        }
    }



    @Test
    fun operationTaskObservationRequiresAnExplicitBranchScope() {
        assertFalse(hasBranchScopedOperationTaskSubscription(""))
        assertFalse(hasBranchScopedOperationTaskSubscription("   "))
        assertFalse(hasBranchScopedOperationTaskSubscription("\n"))
        assertEquals(true, hasBranchScopedOperationTaskSubscription("branch-lagos-central"))
    }


}
