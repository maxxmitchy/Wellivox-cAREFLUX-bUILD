package com.careflux.backend

import com.careflux.backend.professional.FirebaseAdminFirestore
import com.careflux.backend.professional.FirestoreBackendUserDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

class FirestoreBackendUserDirectoryTest {

    @Before
    fun requireFirestoreEmulator() {
        assumeTrue(
            "FIRESTORE_EMULATOR_HOST must be set for Firestore integration tests.",
            !System.getenv("FIRESTORE_EMULATOR_HOST").isNullOrBlank()
        )
        FirebaseAdminFirestore.resetForTesting()
    }

    @Test
    fun approvedMembershipsAreScopedToTheSameActivePharmacyAndRole() {
        val firestore = FirebaseAdminFirestore.get()
        val uid = "directory-user-${UUID.randomUUID()}"
        val pharmacyId = "directory-pharmacy-${UUID.randomUUID()}"
        val otherPharmacyId = "directory-other-pharmacy-${UUID.randomUUID()}"
        val rootBranchId = "directory-root-${UUID.randomUUID()}"
        val approvedBranchId = "directory-approved-${UUID.randomUUID()}"
        val crossPharmacyBranchId = "directory-cross-${UUID.randomUUID()}"
        val wrongRoleBranchId = "directory-role-${UUID.randomUUID()}"
        val pendingBranchId = "directory-pending-${UUID.randomUUID()}"

        firestore.collection("pharmacies").document(pharmacyId).set(
            mapOf("id" to pharmacyId, "ownerUid" to uid, "status" to "active")
        ).get()
        firestore.collection("pharmacies").document(otherPharmacyId).set(
            mapOf("id" to otherPharmacyId, "ownerUid" to uid, "status" to "active")
        ).get()

        listOf(
            rootBranchId to pharmacyId,
            approvedBranchId to pharmacyId,
            crossPharmacyBranchId to otherPharmacyId,
            wrongRoleBranchId to pharmacyId,
            pendingBranchId to pharmacyId
        ).forEach { (branchId, branchPharmacyId) ->
            firestore.collection("branches").document(branchId).set(
                mapOf(
                    "id" to branchId,
                    "pharmacyId" to branchPharmacyId,
                    "createdBy" to "different-user"
                )
            ).get()
        }

        val profile = firestore.collection("registered_pharmacists").document(uid)
        profile.set(
            mapOf(
                "uid" to uid,
                "email" to "directory@example.test",
                "role" to "Pharmacist",
                "branchId" to rootBranchId,
                "isApproved" to true,
                "isSuspended" to false
            )
        ).get()

        fun membership(branchId: String, role: String, approved: Boolean) {
            profile.collection("branch_access").document(branchId).set(
                mapOf(
                    "branchId" to branchId,
                    "role" to role,
                    "isApproved" to approved
                )
            ).get()
        }
        membership(approvedBranchId, "Pharmacist", true)
        membership(crossPharmacyBranchId, "Pharmacist", true)
        membership(wrongRoleBranchId, "Branch Manager", true)
        membership(pendingBranchId, "Pharmacist", false)

        val record = FirestoreBackendUserDirectory(firestore).getUser(uid)
            ?: throw AssertionError("Expected an active Firestore user record")

        assertTrue(record.isActive)
        assertEquals(pharmacyId, record.organizationId)
        assertEquals(setOf(rootBranchId, approvedBranchId), record.authorizedBranches)
        assertEquals("Pharmacist", record.role)
    }

    @Test
    fun suspendedProfileIsInactiveAndCannotCarryBranchAuthority() {
        val firestore = FirebaseAdminFirestore.get()
        val uid = "directory-suspended-${UUID.randomUUID()}"
        firestore.collection("registered_pharmacists").document(uid).set(
            mapOf(
                "uid" to uid,
                "email" to "suspended@example.test",
                "role" to "Pharmacist",
                "branchId" to "some-branch",
                "isApproved" to true,
                "isSuspended" to true
            )
        ).get()

        val record = FirestoreBackendUserDirectory(firestore).getUser(uid)
            ?: throw AssertionError("Expected the suspended profile record")

        assertFalse(record.isActive)
        assertTrue(record.authorizedBranches.isEmpty())
    }

    @Test
    fun systemAdminFlagIsMappedToTheBackendSuperAdminRole() {
        val firestore = FirebaseAdminFirestore.get()
        val uid = "directory-admin-${UUID.randomUUID()}"
        val pharmacyId = "directory-admin-pharmacy-${UUID.randomUUID()}"
        val branchId = "directory-admin-branch-${UUID.randomUUID()}"

        firestore.collection("pharmacies").document(pharmacyId).set(
            mapOf("id" to pharmacyId, "ownerUid" to uid, "status" to "active")
        ).get()
        firestore.collection("branches").document(branchId).set(
            mapOf("id" to branchId, "pharmacyId" to pharmacyId, "createdBy" to "other-user")
        ).get()
        firestore.collection("registered_pharmacists").document(uid).set(
            mapOf(
                "uid" to uid,
                "email" to "admin@example.test",
                "role" to "Admin",
                "branchId" to branchId,
                "isApproved" to true,
                "isSystemAdmin" to true
            )
        ).get()

        val record = FirestoreBackendUserDirectory(firestore).getUser(uid)
            ?: throw AssertionError("Expected the system administrator record")

        assertEquals("SuperAdmin", record.role)
        assertEquals(setOf(branchId), record.authorizedBranches)
    }
}
