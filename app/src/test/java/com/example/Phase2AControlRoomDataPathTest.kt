package com.example

import com.example.ui.PharmacyDirectoryBuilder
import com.example.ui.PharmacyDirectoryEntry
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

        val entries = PharmacyDirectoryBuilder.build(branches, pharmacists)

        assertEquals(1, entries.size)
        val entry = entries[0]
        assertEquals("BR-001", entry.branchId)
        assertEquals("Central Pharmacy", entry.name)
        assertEquals("Surulere", entry.lga)
        assertEquals("Lagos", entry.state)
        assertEquals("Dr. Chidi", entry.managerName)
        assertEquals("chidi@example.com", entry.managerEmail)
        assertEquals(1700000000000L, entry.createdAt)
        assertFalse(entry.isDerivedFallback)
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

        val entries = PharmacyDirectoryBuilder.build(branches, pharmacists)

        assertEquals(1, entries.size)
        val entry = entries[0]
        assertEquals("BR-RAW", entry.branchId)
        assertEquals("Not available", entry.name)
        assertEquals("Not available", entry.lga)
        assertEquals("Not available", entry.state)
        assertNull(entry.managerName)
        assertNull(entry.managerEmail)
        assertNull(entry.createdAt)
        assertFalse(entry.isDerivedFallback)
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

        val entries = PharmacyDirectoryBuilder.build(branches, pharmacists)

        assertEquals(1, entries.size)
        val entry = entries[0]
        assertEquals("Pharm. Tunde", entry.managerName)
        assertEquals("tunde@careflux.org", entry.managerEmail)
    }

    @Test
    fun testDerivedFallbackEntryForOrphanedPharmacistBranch() {
        // Only pharmacists exist with branchId or branchName, but no corresponding branch in branches list
        val branches = emptyList<Map<String, Any>>()
        val pharmacists = listOf(
            mapOf<String, Any>(
                "id" to "P-301",
                "displayName" to "Dr. Fatima",
                "email" to "fatima@example.com",
                "role" to "Branch Manager",
                "branchId" to "BR-KANO",
                "branchName" to "Kano Branch"
            ),
            mapOf<String, Any>(
                "id" to "P-302",
                "displayName" to "Aliyu",
                "email" to "aliyu@example.com",
                "role" to "Pharmacist",
                "branchId" to "BR-KANO"
            )
        )

        val entries = PharmacyDirectoryBuilder.build(branches, pharmacists)

        assertEquals(1, entries.size)
        val entry = entries[0]
        assertEquals("BR-KANO", entry.branchId)
        assertEquals("Kano Branch", entry.name)
        assertEquals("Not available", entry.lga)
        assertEquals("Not available", entry.state)
        assertEquals("Dr. Fatima", entry.managerName)
        assertEquals("fatima@example.com", entry.managerEmail)
        assertTrue(entry.isDerivedFallback)
        assertEquals(2, entry.staffMembers.size)
    }

    @Test
    fun testDerivedFallbackDoesNotDuplicateExistingAuthoritativeBranch() {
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

        val entries = PharmacyDirectoryBuilder.build(branches, pharmacists)

        // Must NOT create a second derived entry for BR-EXISTING
        assertEquals(1, entries.size)
        assertFalse(entries[0].isDerivedFallback)
        assertEquals("Existing Branch", entries[0].name)
        assertEquals("Ikeja", entries[0].lga)
        assertEquals(1, entries[0].staffMembers.size)
    }

    @Test
    fun testSortingAuthoritativeFirstThenDerived() {
        val branches = listOf(
            mapOf<String, Any>("id" to "BR-B", "name" to "Beta Branch")
        )
        val pharmacists = listOf(
            mapOf<String, Any>("id" to "P-1", "branchId" to "BR-A", "branchName" to "Alpha Orphan Branch")
        )

        val entries = PharmacyDirectoryBuilder.build(branches, pharmacists)

        assertEquals(2, entries.size)
        // Authoritative branches are ordered first
        assertEquals("BR-B", entries[0].branchId)
        assertFalse(entries[0].isDerivedFallback)

        assertEquals("BR-A", entries[1].branchId)
        assertTrue(entries[1].isDerivedFallback)
    }
}
