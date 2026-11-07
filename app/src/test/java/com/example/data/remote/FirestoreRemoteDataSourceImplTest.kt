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
    }
}
