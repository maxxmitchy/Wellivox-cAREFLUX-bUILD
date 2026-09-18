package com.example.ui

data class PharmacyDirectoryEntry(
    val branchId: String,
    val name: String,
    val lga: String,
    val state: String,
    val createdAt: Long?,
    val isDerivedFallback: Boolean = false,
    val rawBranchData: Map<String, Any>,
    val managerName: String? = null,
    val managerEmail: String? = null,
    val staffMembers: List<Map<String, Any>> = emptyList()
)

sealed interface PharmacyDirectoryUiState {
    object Loading : PharmacyDirectoryUiState
    data class Success(val entries: List<PharmacyDirectoryEntry>) : PharmacyDirectoryUiState
    data class Error(val message: String) : PharmacyDirectoryUiState
}

object PharmacyDirectoryBuilder {
    fun build(
        branches: List<Map<String, Any>>,
        pharmacists: List<Map<String, Any>>
    ): List<PharmacyDirectoryEntry> = buildEntries(branches, pharmacists)

    fun buildEntries(
        branches: List<Map<String, Any>>,
        pharmacists: List<Map<String, Any>>
    ): List<PharmacyDirectoryEntry> {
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

        val result = mutableListOf<PharmacyDirectoryEntry>()
        val seenBranchIds = mutableSetOf<String>()

        // 1. Authoritative branch records
        for (branch in branches) {
            val id = (branch["id"] as? String)?.trim() ?: ""
            if (id.isBlank() || id in seenBranchIds) continue
            seenBranchIds.add(id)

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

            result.add(
                PharmacyDirectoryEntry(
                    branchId = id,
                    name = name,
                    lga = lga,
                    state = state,
                    createdAt = createdAt,
                    isDerivedFallback = false,
                    rawBranchData = branch,
                    managerName = managerName,
                    managerEmail = managerEmail,
                    staffMembers = branchStaff
                )
            )
        }

        // 2. Fallback entries for registered pharmacists with valid branchId whose branch doc is unavailable
        for ((orphanBranchId, staffList) in pharmacistsByBranch) {
            if (orphanBranchId !in seenBranchIds) {
                seenBranchIds.add(orphanBranchId)

                val derivedName = staffList.firstNotNullOfOrNull {
                    (it["branchName"] as? String)?.trim()?.takeIf { bn -> bn.isNotBlank() }
                } ?: staffList.firstNotNullOfOrNull {
                    (it["activeBranchName"] as? String)?.trim()?.takeIf { bn -> bn.isNotBlank() }
                } ?: "Not available"

                val mgrName = staffList.firstOrNull {
                    (it["role"] as? String)?.equals("Branch Manager", ignoreCase = true) == true
                }?.let { (it["displayName"] as? String)?.trim()?.takeIf { n -> n.isNotBlank() } }

                val mgrEmail = staffList.firstOrNull {
                    (it["role"] as? String)?.equals("Branch Manager", ignoreCase = true) == true
                }?.let { (it["email"] as? String)?.trim()?.takeIf { e -> e.isNotBlank() } }

                val fallbackMap = mapOf<String, Any>(
                    "id" to orphanBranchId,
                    "name" to derivedName,
                    "lga" to "Not available",
                    "state" to "Not available",
                    "isDerivedFallback" to true,
                    "managerName" to (mgrName ?: ""),
                    "managerEmail" to (mgrEmail ?: "")
                )

                result.add(
                    PharmacyDirectoryEntry(
                        branchId = orphanBranchId,
                        name = derivedName,
                        lga = "Not available",
                        state = "Not available",
                        createdAt = null,
                        isDerivedFallback = true,
                        rawBranchData = fallbackMap,
                        managerName = mgrName,
                        managerEmail = mgrEmail,
                        staffMembers = staffList
                    )
                )
            }
        }

        return result
    }

    private fun isValidBranchId(id: String): Boolean {
        if (id.isBlank()) return false
        val lower = id.lowercase()
        return lower != "unassigned" && lower != "none" && lower != "null" && lower != "default"
    }
}
