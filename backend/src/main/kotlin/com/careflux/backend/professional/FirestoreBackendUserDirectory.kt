package com.careflux.backend.professional

import com.careflux.backend.model.BackendUserRecord
import com.google.cloud.firestore.Firestore

/**
 * Resolves backend tenant authority from the same Firestore records used by the
 * Android client's security rules. Admin SDK reads bypass client rules, so every
 * membership, branch and pharmacy relationship is checked explicitly here.
 */
class FirestoreBackendUserDirectory(
    private val firestore: Firestore = FirebaseAdminFirestore.get()
) {
    fun getUser(uid: String): BackendUserRecord? {
        if (uid.isBlank()) return null

        val profile = firestore.collection(COLLECTION_PROFILES).document(uid).get().get()
        if (!profile.exists()) return null

        val isApproved = profile.getBoolean(FIELD_IS_APPROVED) ?: true
        val isSuspended = profile.getBoolean(FIELD_IS_SUSPENDED) ?: false
        val profileRole = profile.getString(FIELD_ROLE)?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val role = if (profile.getBoolean(FIELD_IS_SYSTEM_ADMIN) == true) "SuperAdmin" else profileRole
        val email = profile.getString(FIELD_EMAIL).orEmpty()

        if (!isApproved || isSuspended) {
            return BackendUserRecord(
                uid = uid,
                email = email,
                organizationId = "",
                authorizedBranches = emptySet(),
                role = role,
                isActive = false
            )
        }

        val candidates = linkedSetOf<String>()
        profile.getString(FIELD_BRANCH_ID)?.trim()?.takeIf { it.isNotBlank() }?.let(candidates::add)

        // Multi-branch membership is valid only when the membership document is
        // explicitly approved and its branch ID and role agree with the profile.
        profile.reference.collection(COLLECTION_BRANCH_ACCESS).get().get().documents
            .filter { it.getBoolean(FIELD_IS_APPROVED) == true }
            .filter { it.getString(FIELD_BRANCH_ID) == it.id }
            .filter { it.getString(FIELD_ROLE) == profileRole }
            .map { it.id }
            .forEach(candidates::add)

        // Managers and creators are separately recognized by the Firestore rules.
        firestore.collection(COLLECTION_BRANCHES)
            .whereEqualTo(FIELD_MANAGER_ID, uid).get().get().documents
            .map { it.id }.forEach(candidates::add)
        firestore.collection(COLLECTION_BRANCHES)
            .whereEqualTo(FIELD_CREATED_BY, uid).get().get().documents
            .map { it.id }.forEach(candidates::add)

        val validBranches = candidates.mapNotNull { branchId ->
            val branch = firestore.collection(COLLECTION_BRANCHES).document(branchId).get().get()
            if (!branch.exists()) return@mapNotNull null
            val pharmacyId = branch.getString(FIELD_PHARMACY_ID)
                ?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val pharmacy = firestore.collection(COLLECTION_PHARMACIES).document(pharmacyId).get().get()
            if (!pharmacy.exists() ||
                pharmacy.getString(FIELD_ID) != pharmacyId ||
                pharmacy.getString(FIELD_STATUS) != ACTIVE_STATUS
            ) return@mapNotNull null
            branchId to pharmacyId
        }

        // The messaging backend's actor contract is single-tenant. Never merge
        // branches belonging to different pharmacies into one actor identity.
        val rootBranchId = profile.getString(FIELD_BRANCH_ID)?.trim()?.takeIf { it.isNotBlank() }
        val organizationId = validBranches.firstOrNull { it.first == rootBranchId }?.second
            ?: validBranches.firstOrNull()?.second
            ?: return BackendUserRecord(
                uid = uid,
                email = email,
                organizationId = "",
                authorizedBranches = emptySet(),
                role = role,
                isActive = false
            )

        val authorizedBranches = validBranches
            .filter { it.second == organizationId }
            .map { it.first }
            .toSet()

        return BackendUserRecord(
            uid = uid,
            email = email,
            organizationId = organizationId,
            authorizedBranches = authorizedBranches,
            role = role,
            isActive = authorizedBranches.isNotEmpty()
        )
    }

    fun isBranchInOrg(organizationId: String, branchId: String): Boolean {
        if (organizationId.isBlank() || branchId.isBlank()) return false
        val branch = firestore.collection(COLLECTION_BRANCHES).document(branchId).get().get()
        if (!branch.exists() || branch.getString(FIELD_PHARMACY_ID) != organizationId) return false
        val pharmacy = firestore.collection(COLLECTION_PHARMACIES).document(organizationId).get().get()
        return pharmacy.exists() &&
            pharmacy.getString(FIELD_ID) == organizationId &&
            pharmacy.getString(FIELD_STATUS) == ACTIVE_STATUS
    }

    private companion object {
        const val COLLECTION_PROFILES = "registered_pharmacists"
        const val COLLECTION_BRANCH_ACCESS = "branch_access"
        const val COLLECTION_BRANCHES = "branches"
        const val COLLECTION_PHARMACIES = "pharmacies"
        const val FIELD_IS_APPROVED = "isApproved"
        const val FIELD_IS_SUSPENDED = "isSuspended"
        const val FIELD_IS_SYSTEM_ADMIN = "isSystemAdmin"
        const val FIELD_ROLE = "role"
        const val FIELD_EMAIL = "email"
        const val FIELD_BRANCH_ID = "branchId"
        const val FIELD_MANAGER_ID = "managerId"
        const val FIELD_CREATED_BY = "createdBy"
        const val FIELD_PHARMACY_ID = "pharmacyId"
        const val FIELD_ID = "id"
        const val FIELD_STATUS = "status"
        const val ACTIVE_STATUS = "active"
    }
}
