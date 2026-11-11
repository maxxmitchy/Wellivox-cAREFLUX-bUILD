package com.example.data

/**
 * Firestore document identity for branch inventory must be independent of
 * installation-local Room primary keys. Existing legacy document keys are
 * discovered by globalId before an upload; this key is used only when creating
 * a new remote parent document.
 */
internal fun inventoryRemoteDocumentId(
    branchId: String,
    inventoryGlobalId: String
): String {
    val stableBranchId = branchId.trim()
    val stableGlobalId = inventoryGlobalId.trim()

    require(stableBranchId.isNotEmpty()) { "Inventory remote identity requires a branchId" }
    require(stableGlobalId.isNotEmpty()) { "Inventory remote identity requires a stable globalId" }
    require('/' !in stableBranchId && '/' !in stableGlobalId) {
        "Inventory remote identity cannot contain Firestore path separators"
    }

    return "${stableBranchId}_${stableGlobalId}"
}
