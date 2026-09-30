package com.example

import com.example.data.remote.FirestoreRemoteDataSourceImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PharmacyIdentityTest {

    @Test
    fun buildInitialBranchMapPersistsExplicitPharmacyIdentity() {
        val map = FirestoreRemoteDataSourceImpl.buildInitialBranchMap(
            finalBranchCode = "CF-123456",
            cleanName = "Test Pharmacy",
            cleanLga = "Ikeja",
            cleanState = "Lagos",
            uid = "user-1",
            displayName = "Test Manager",
            pharmacyId = "pharmacy-1",
            email = "manager@example.com"
        )

        assertEquals("CF-123456", map["id"])
        assertEquals("pharmacy-1", map["pharmacyId"])
        assertEquals("Test Pharmacy", map["name"])
        assertEquals("user-1", map["createdBy"])
        assertTrue(map["isActive"] == true)
    }
}
