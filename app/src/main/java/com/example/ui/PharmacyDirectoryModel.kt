package com.example.ui

data class PharmacyDirectoryEntry(
    val branchId: String,
    val name: String,
    val lga: String,
    val state: String,
    val createdAt: Long?,
    val rawBranchData: Map<String, Any>,
    val managerName: String? = null,
    val managerEmail: String? = null,
    val staffMembers: List<Map<String, Any>> = emptyList()
)

data class PharmacyDirectoryResult(
    val entries: List<PharmacyDirectoryEntry>,
    val orphanedBranchIds: Set<String> = emptySet()
)

sealed interface PharmacyDirectoryUiState {
    data object Loading : PharmacyDirectoryUiState
    data class Success(val result: PharmacyDirectoryResult) : PharmacyDirectoryUiState
    data class Error(val message: String) : PharmacyDirectoryUiState
}

object PharmacyDirectoryBuilder {
    fun build(
        branches: List<Map<String, Any>>,
        pharmacists: List<Map<String, Any>>
    ): PharmacyDirectoryResult = buildEntries(branches, pharmacists)

    fun buildEntries(
        branches: List<Map<String, Any>>,
        pharmacists: List<Map<String, Any>>
    ): PharmacyDirectoryResult {
        // STEP 1: Group pharmacist records by a valid branchId
        val pharmacistsByBranch = mutableMapOf<String, MutableList<Map<String, Any>>>()
        for (pharmacist in pharmacists) {
            val rawBranchId = (pharmacist["branchId"] as? String)?.trim()
            val rawActiveBranchId = (pharmacist["activeBranchId"] as? String)?.trim()
            val bId = rawBranchId?.takeIf { isValidBranchId(it) }
                ?: rawActiveBranchId?.takeIf { isValidBranchId(it) }

            if (bId != null) {
                pharmacistsByBranch.getOrPut(bId) { mutableListOf() }.add(pharmacist)
            }
        }

        // STEP 2 & 3: Iterate ONLY over the supplied authoritative branch documents and track branch IDs
        val authoritativeEntries = mutableListOf<PharmacyDirectoryEntry>()
        val authoritativeBranchIds = mutableSetOf<String>()

        for (branch in branches) {
            val id = (branch["id"] as? String)?.trim() ?: ""
            if (id.isBlank() || id in authoritativeBranchIds) continue
            authoritativeBranchIds.add(id)

            val name = (branch["name"] as? String)?.trim()?.takeIf { it.isNotBlank() } ?: "Not available"
            val lga = (branch["lga"] as? String)?.trim()?.takeIf { it.isNotBlank() } ?: "Not available"
            val state = (branch["state"] as? String)?.trim()?.takeIf { it.isNotBlank() } ?: "Not available"
            val createdAt = (branch["createdAt"] as? Number)?.toLong()?.takeIf { it > 0L }

            val branchStaff = pharmacistsByBranch[id] ?: emptyList()

            val managerName = (branch["managerName"] as? String)?.trim()?.takeIf { it.isNotBlank() }
                ?: branchStaff.firstOrNull { (it["role"] as? String)?.equals("Branch Manager", ignoreCase = true) == true }
                    ?.let { (it["displayName"] as? String)?.trim()?.takeIf { n -> n.isNotBlank() } }
                ?: (branch["createdBy"] as? String)?.trim()?.let { creatorUid ->
                    branchStaff.firstOrNull { (it["id"] as? String) == creatorUid || (it["uid"] as? String) == creatorUid }
                        ?.let { (it["displayName"] as? String)?.trim()?.takeIf { n -> n.isNotBlank() } }
                }

            val managerEmail = (branch["managerEmail"] as? String)?.trim()?.takeIf { it.isNotBlank() }
                ?: branchStaff.firstOrNull { (it["role"] as? String)?.equals("Branch Manager", ignoreCase = true) == true }
                    ?.let { (it["email"] as? String)?.trim()?.takeIf { e -> e.isNotBlank() } }
                ?: (branch["createdBy"] as? String)?.trim()?.let { creatorUid ->
                    branchStaff.firstOrNull { (it["id"] as? String) == creatorUid || (it["uid"] as? String) == creatorUid }
                        ?.let { (it["email"] as? String)?.trim()?.takeIf { e -> e.isNotBlank() } }
                }

            authoritativeEntries.add(
                PharmacyDirectoryEntry(
                    branchId = id,
                    name = name,
                    lga = lga,
                    state = state,
                    createdAt = createdAt,
                    rawBranchData = branch,
                    managerName = managerName,
                    managerEmail = managerEmail,
                    staffMembers = branchStaff
                )
            )
        }

        // STEP 4: Determine which pharmacist-referenced branch IDs do not exist in the authoritative branch set
        val orphanedBranchIds = pharmacistsByBranch.keys
            .filter { it !in authoritativeBranchIds }
            .toSet()

        // STEP 5: Return PharmacyDirectoryResult with authoritative entries and orphaned branch IDs
        return PharmacyDirectoryResult(
            entries = authoritativeEntries,
            orphanedBranchIds = orphanedBranchIds
        )
    }

    private fun isValidBranchId(id: String): Boolean {
        if (id.isBlank()) return false
        val lower = id.lowercase()
        return lower != "unassigned" && lower != "none" && lower != "null" && lower != "default"
    }
}
