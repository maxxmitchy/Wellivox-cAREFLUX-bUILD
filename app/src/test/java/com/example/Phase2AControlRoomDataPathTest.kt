package com.example

import com.example.ui.PharmacyDirectoryBuilder
import com.example.ui.PharmacyDirectoryEntry
import com.example.ui.PharmacyDirectoryResult
import com.example.ui.PharmacyDirectoryUiState
import org.junit.Assert.*
import org.junit.Test

class Phase2AControlRoomDataPathTest {

    @Test
    fun testAuthoritativeBranchBuildsAccurately() {
        val branches = listOf(
            mapOf<String, Any>(
                "id" to "BR-001",
                "name" to "Central Pharmacy",
                "lga" to "Surulere",
                "state" to "Lagos",
                "managerName" to "Dr. Chidi",
                "managerEmail" to "chidi@example.com",
                "createdAt" to 1700000000000L
            )
        )
        val pharmacists = listOf(
            mapOf<String, Any>(
                "id" to "P-101",
                "displayName" to "Dr. Chidi",
                "email" to "chidi@example.com",
                "role" to "Branch Manager",
                "branchId" to "BR-001"
            ),
            mapOf<String, Any>(
                "id" to "P-102",
                "displayName" to "Amaka",
                "email" to "amaka@example.com",
                "role" to "Staff Pharmacist",
                "branchId" to "BR-001"
            )
        )

        val result = PharmacyDirectoryBuilder.build(branches, pharmacists)

        assertEquals(1, result.entries.size)
        assertTrue(result.orphanedBranchIds.isEmpty())
        val entry = result.entries[0]
        assertEquals("BR-001", entry.branchId)
        assertEquals("Central Pharmacy", entry.name)
        assertEquals("Surulere", entry.lga)
        assertEquals("Lagos", entry.state)
        assertEquals("Dr. Chidi", entry.managerName)
        assertEquals("chidi@example.com", entry.managerEmail)
        assertEquals(1700000000000L, entry.createdAt)
        assertEquals(2, entry.staffMembers.size)
    }

    @Test
    fun testTruthfulRepresentationOfMissingFields() {
        // Branch without lga, state, manager, or createdAt
        val branches = listOf(
            mapOf<String, Any>(
                "id" to "BR-RAW"
            )
        )
        val pharmacists = emptyList<Map<String, Any>>()

        val result = PharmacyDirectoryBuilder.build(branches, pharmacists)

        assertEquals(1, result.entries.size)
        assertTrue(result.orphanedBranchIds.isEmpty())
        val entry = result.entries[0]
        assertEquals("BR-RAW", entry.branchId)
        assertEquals("Not available", entry.name)
        assertEquals("Not available", entry.lga)
        assertEquals("Not available", entry.state)
        assertNull(entry.managerName)
        assertNull(entry.managerEmail)
        assertNull(entry.createdAt)
        assertTrue(entry.staffMembers.isEmpty())
    }

    @Test
    fun testManagerResolutionFromStaffWhenMissingFromBranch() {
        val branches = listOf(
            mapOf<String, Any>(
                "id" to "BR-002",
                "name" to "North Pharmacy"
            )
        )
        val pharmacists = listOf(
            mapOf<String, Any>(
                "id" to "P-201",
                "displayName" to "Pharm. Tunde",
                "email" to "tunde@careflux.org",
                "role" to "Branch Manager",
                "branchId" to "BR-002"
            )
        )

        val result = PharmacyDirectoryBuilder.build(branches, pharmacists)

        assertEquals(1, result.entries.size)
        val entry = result.entries[0]
        assertEquals("Pharm. Tunde", entry.managerName)
        assertEquals("tunde@careflux.org", entry.managerEmail)
    }

    @Test
    fun orphanedPharmacistBranchIsReportedButNotPresentedAsRegisteredPharmacy() {
        val branches = emptyList<Map<String, Any>>()

        val pharmacists = listOf(
            mapOf<String, Any>(
                "id" to "P-301",
                "displayName" to "Dr. Fatima",
                "email" to "fatima@example.com",
                "role" to "Branch Manager",
                "branchId" to "BR-KANO"
            )
        )

        val result = PharmacyDirectoryBuilder.build(
            branches = branches,
            pharmacists = pharmacists
        )

        assertTrue(result.entries.isEmpty())
        assertEquals(
            setOf("BR-KANO"),
            result.orphanedBranchIds
        )
    }

    @Test
    fun testPharmacistsBelongingToAuthoritativeBranchAreAttached() {
        val branches = listOf(
            mapOf<String, Any>(
                "id" to "BR-EXISTING",
                "name" to "Existing Branch",
                "lga" to "Ikeja",
                "state" to "Lagos"
            )
        )
        val pharmacists = listOf(
            mapOf<String, Any>(
                "id" to "P-401",
                "displayName" to "Dr. Ade",
                "branchId" to "BR-EXISTING"
            )
        )

        val result = PharmacyDirectoryBuilder.build(branches, pharmacists)

        assertEquals(1, result.entries.size)
        assertEquals("Existing Branch", result.entries[0].name)
        assertEquals("Ikeja", result.entries[0].lga)
        assertEquals(1, result.entries[0].staffMembers.size)
        assertTrue(result.orphanedBranchIds.isEmpty())
    }

    @Test
    fun testMultiplePharmacistsReferencingSameNonexistentBranchProduceOneOrphanedId() {
        val branches = emptyList<Map<String, Any>>()
        val pharmacists = listOf(
            mapOf<String, Any>(
                "id" to "P-501",
                "displayName" to "Pharmacist 1",
                "branchId" to "BR-SHARED-ORPHAN"
            ),
            mapOf<String, Any>(
                "id" to "P-502",
                "displayName" to "Pharmacist 2",
                "branchId" to "BR-SHARED-ORPHAN"
            )
        )

        val result = PharmacyDirectoryBuilder.build(branches, pharmacists)

        assertTrue(result.entries.isEmpty())
        assertEquals(setOf("BR-SHARED-ORPHAN"), result.orphanedBranchIds)
    }

    @Test
    fun testPlaceholderOrInvalidBranchIdsNotReportedAsOrphaned() {
        val branches = emptyList<Map<String, Any>>()
        val pharmacists = listOf(
            mapOf<String, Any>("id" to "P-601", "branchId" to ""),
            mapOf<String, Any>("id" to "P-602", "branchId" to "   "),
            mapOf<String, Any>("id" to "P-603", "branchId" to "unassigned"),
            mapOf<String, Any>("id" to "P-604", "branchId" to "none"),
            mapOf<String, Any>("id" to "P-605", "branchId" to "null"),
            mapOf<String, Any>("id" to "P-606", "branchId" to "default")
        )

        val result = PharmacyDirectoryBuilder.build(branches, pharmacists)

        assertTrue(result.entries.isEmpty())
        assertTrue(result.orphanedBranchIds.isEmpty())
    }

    @Test
    fun testMixedAuthoritativeAndOrphanedBranches() {
        val branches = listOf(
            mapOf<String, Any>("id" to "BR-B", "name" to "Beta Branch")
        )
        val pharmacists = listOf(
            mapOf<String, Any>("id" to "P-1", "branchId" to "BR-B"),
            mapOf<String, Any>("id" to "P-2", "branchId" to "BR-ORPHAN")
        )

        val result = PharmacyDirectoryBuilder.build(branches, pharmacists)

        assertEquals(1, result.entries.size)
        assertEquals("BR-B", result.entries[0].branchId)
        assertEquals(setOf("BR-ORPHAN"), result.orphanedBranchIds)
    }
}
