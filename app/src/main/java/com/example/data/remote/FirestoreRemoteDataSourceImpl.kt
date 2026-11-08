package com.example.data.remote
import com.example.domain.rescue.RescueSaleReplayRules
import com.example.domain.rescue.RescueSaleReplayState
import com.example.domain.rescue.RescueSettlement
import com.example.domain.rescue.RescueSettlementRules

import com.example.domain.rescue.RescueHandoffReplayRules
import com.example.domain.rescue.RescueHandoffReplayState
import com.example.data.sync.SaleSyncRequest
import com.example.data.sync.SyncStatus
import com.example.data.sync.SyncResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

private const val RESCUE_MILLIS_PER_DAY = 24L * 60L * 60L * 1000L

/**
 * Acquires Firestore and registers the canonical catalogue listener as one testable setup step.
 * Returning the original setup exception lets the callbackFlow close with the cause and retry.
 */
internal fun <S> acquireCanonicalCatalogueListener(
    source: () -> S,
    register: (S) -> ListenerRegistration
): Result<ListenerRegistration> = try {
    Result.success(register(source()))
} catch (e: Exception) {
    Result.failure(e)
}

class FirestoreRemoteDataSourceImpl(
    private val customFirestore: FirebaseFirestore? = null,
    private val customAuth: FirebaseAuth? = null
) : RemoteDataSource {

    private val firestore: FirebaseFirestore
        get() = customFirestore ?: FirebaseFirestore.getInstance()

    private val auth: FirebaseAuth
        get() = customAuth ?: FirebaseAuth.getInstance()

    override fun getCurrentUserUid(): String? = try { auth.currentUser?.uid } catch (e: Exception) { null }

    override fun getCurrentUserEmail(): String? = try { auth.currentUser?.email } catch (e: Exception) { null }

    override suspend fun getPharmacistBranchId(uid: String): String? {
        return try {
            val doc = firestore.collection("registered_pharmacists").document(uid).get().await()
            doc.getString("branchId")
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun getPharmacistActiveBranchId(uid: String): String? {
        return try {
            val pharmacistRef = firestore.collection("registered_pharmacists").document(uid)
            val doc = pharmacistRef.get().await()

            // Root profile is the preferred active-branch cache, but approved
            // branch_access is the authoritative membership source for multi-branch
            // users. This fallback is required for legacy/desynchronised profiles
            // where branchId/activeBranchId are missing from the root document.
            val rootActiveBranchId = doc.getString("activeBranchId")?.trim()?.takeIf { it.isNotBlank() }
            val rootBranchId = doc.getString("branchId")?.trim()?.takeIf { it.isNotBlank() }

            // Match the tenant selection used by firestore.rules#getBranchId().
            // A stale activeBranchId must not be treated as authoritative when the
            // user has no approved membership, manager role, or creator authority
            // for that branch; otherwise all branch-scoped writes can be denied.
            suspend fun isAuthorizedBranch(candidateBranchId: String): Boolean {
                if (candidateBranchId == rootBranchId) return true

                val access = pharmacistRef.collection("branch_access")
                    .document(candidateBranchId)
                    .get()
                    .await()
                if (access.exists() && access.getBoolean("isApproved") == true) {
                    return true
                }

                val branch = firestore.collection("branches")
                    .document(candidateBranchId)
                    .get()
                    .await()
                return branch.getString("managerId") == uid ||
                    branch.getString("createdBy") == uid
            }

            val activeBranchIsAuthorized = rootActiveBranchId?.let { candidate ->
                runCatching { isAuthorizedBranch(candidate) }.getOrDefault(false)
            } == true

            if (rootActiveBranchId != null && !activeBranchIsAuthorized) {
                android.util.Log.w(
                    "FirestoreRemote",
                    "Ignoring unauthorized activeBranchId $rootActiveBranchId for pharmacist $uid; falling back to the root/approved branch."
                )
            }

            suspend fun approvedBranchAccess() =
                pharmacistRef.collection("branch_access")
                    .whereEqualTo("isApproved", true)
                    .get()
                    .await()
                    .documents

            val resolvedBranchId =
                rootActiveBranchId
                    ?.takeIf { activeBranchIsAuthorized }
                    ?: rootBranchId
                    ?: approvedBranchAccess()
                        .firstOrNull {
                            it.getBoolean("isPrimary") == true &&
                                it.getString("branchId")?.isNotBlank() == true
                        }
                        ?.getString("branchId")
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                    ?: approvedBranchAccess()
                        .firstOrNull { it.getString("branchId")?.isNotBlank() == true }
                        ?.getString("branchId")
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }

            // Security rules use the root activeBranchId as the effective tenant
            // context. If the app had to recover the branch from an approved
            // branch_access membership, persist that recovery before returning so
            // the immediately-following branch-scoped sync/write is authorized too.
            // Only repair a missing activeBranchId. Do not silently overwrite an
            // explicitly selected active branch.
            if (rootActiveBranchId == null && resolvedBranchId != null) {
                try {
                    val resolvedBranchName =
                        firestore.collection("branches").document(resolvedBranchId)
                            .get()
                            .await()
                            .getString("name")
                            ?.trim()
                            ?.takeIf { it.isNotBlank() }

                    // Branch recovery is not a login event. Do not mutate lastLoginAt
                    // from this frequently-called resolver; keep this write limited
                    // to repairing the missing active-branch context.
                    val repairData = mutableMapOf<String, Any>(
                        "activeBranchId" to resolvedBranchId
                    )
                    if (resolvedBranchName != null) {
                        repairData["activeBranchName"] = resolvedBranchName
                    }

                    pharmacistRef.set(
                        repairData,
                        com.google.firebase.firestore.SetOptions.merge()
                    ).await()

                    android.util.Log.i(
                        "FirestoreRemote",
                        "Repaired missing activeBranchId for pharmacist $uid from approved branch_access: $resolvedBranchId"
                    )
                } catch (repairError: Exception) {
                    // Branch resolution remains usable for the caller even if the
                    // repair write is temporarily unavailable. The caller can retry.
                    android.util.Log.w(
                        "FirestoreRemote",
                        "Unable to persist recovered active branch for pharmacist $uid: " + repairError.localizedMessage
                    )
                }
            }

            resolvedBranchId
        } catch (e: Exception) {
            android.util.Log.w(
                "FirestoreRemote",
                "Unable to resolve active branch for pharmacist " + uid + ": " + e.localizedMessage
            )
            null
        }
    }
    override suspend fun getPharmacistRole(uid: String): String? {
        return try {
            val doc = firestore.collection("registered_pharmacists").document(uid).get().await()
            doc.getString("role")
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun getPharmacistIsSystemAdmin(uid: String): Boolean {
        if (uid.isBlank()) return false
        return try {
            val doc = firestore.collection("registered_pharmacists").document(uid).get().await()
            doc.getBoolean("isSystemAdmin") ?: false
        } catch (e: Exception) {
            false
        }
    }

    override suspend fun setSystemAdminAuthority(targetUid: String, enabled: Boolean): Result<Unit> {
        val actorUid = auth.currentUser?.uid
            ?: return Result.failure(SecurityException("Authenticated System Administrator is required."))
        if (targetUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Target pharmacist UID is required."))
        }
        if (targetUid == actorUid) {
            return Result.failure(IllegalArgumentException("System Administrator authority cannot be changed on your own account. Use another System Administrator account."))
        }
        return try {
            val actor = firestore.collection("registered_pharmacists").document(actorUid).get().await()
            if (!actor.exists() || actor.getBoolean("isSystemAdmin") != true) {
                return Result.failure(SecurityException("Only an existing System Administrator may change this authority."))
            }

            val target = firestore.collection("registered_pharmacists").document(targetUid)
            val targetSnapshot = target.get().await()
            if (!targetSnapshot.exists()) {
                return Result.failure(IllegalArgumentException("Target pharmacist profile does not exist."))
            }

            // Partial update preserves profile/branch data and does not use the ordinary
            // staff-role endpoint. Firestore rules must independently authorize isAdmin().
            target.update(
                mapOf(
                    "isSystemAdmin" to enabled,
                    "systemAdminUpdatedAt" to System.currentTimeMillis(),
                    "systemAdminUpdatedBy" to actorUid
                )
            ).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override fun observePharmacist(uid: String): Flow<Map<String, Any>?> = callbackFlow {
        val fs = firestore
        if (fs == null) {
            trySend(null)
            awaitClose { }
            return@callbackFlow
        }
        val listener = try {
            fs.collection("registered_pharmacists").document(uid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("FirestoreRemote", "observePharmacist listen error: ${error.localizedMessage}")
                        return@addSnapshotListener
                    }
                    if (snapshot != null && snapshot.exists()) {
                        val data = snapshot.data?.toMutableMap() ?: mutableMapOf()
                        data["id"] = snapshot.id
                        trySend(data)
                    } else {
                        trySend(null)
                    }
                }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observePharmacist registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeBranchSettings(branchId: String): Flow<Map<String, Any>?> = callbackFlow {
        val fs = firestore
        if (fs == null || branchId.isBlank()) {
            trySend(null)
            awaitClose { }
            return@callbackFlow
        }
        val listener = try {
            fs.collection("branches").document(branchId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("FirestoreRemote", "observeBranchSettings listen error: ${error.localizedMessage}")
                        return@addSnapshotListener
                    }
                    if (snapshot != null && snapshot.exists()) {
                        val data = snapshot.data?.toMutableMap() ?: mutableMapOf()
                        data["id"] = snapshot.id
                        trySend(data)
                    } else {
                        trySend(null)
                    }
                }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeBranchSettings registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeStaffMembers(branchId: String): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null || branchId.isBlank()) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }

        val legacyMap = mutableMapOf<String, Map<String, Any>>()
        val accessMap = mutableMapOf<String, Map<String, Any>>()

        fun isGenericStaffName(value: Any?): Boolean {
            val name = value?.toString()?.trim().orEmpty()
            return name.isBlank() ||
                name.equals("Staff Pharmacist", ignoreCase = true) ||
                name.equals("Staff Member", ignoreCase = true) ||
                name.equals("Operational Pharmacist", ignoreCase = true) ||
                name.equals("Branch Manager", ignoreCase = true)
        }

        fun emitCombined() {
            val combined = linkedMapOf<String, MutableMap<String, Any>>()
            legacyMap.forEach { (uid, map) -> combined[uid] = map.toMutableMap() }
            accessMap.forEach { (uid, map) ->
                val existing = combined[uid]
                if (existing != null) {
                    // Membership metadata is authoritative for branch role/approval,
                    // but the branch_access copy must not overwrite a real name on
                    // the root pharmacist profile with an old generic placeholder.
                    val rootName = existing["displayName"]
                    val accessName = map["displayName"]
                    existing.putAll(map)
                    if (!isGenericStaffName(rootName)) {
                        existing["displayName"] = rootName!!
                    } else if (isGenericStaffName(accessName)) {
                        existing.remove("displayName")
                    }
                } else {
                    combined[uid] = map.toMutableMap()
                    if (isGenericStaffName(map["displayName"])) {
                        combined[uid]?.remove("displayName")
                    }
                }
            }
            trySend(combined.values.toList())
        }

        val legacyQuery = fs.collection("registered_pharmacists").whereEqualTo("branchId", branchId)
        val legacyListener = try {
            legacyQuery.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("FirestoreRemote", "observeStaffMembers legacy listen error: ${error.localizedMessage}")
                    return@addSnapshotListener
                }
                legacyMap.clear()
                snapshot?.documents?.forEach { doc ->
                    val data = doc.data?.toMutableMap() ?: mutableMapOf()
                    val uid = (data["uid"] as? String)?.takeIf { it.isNotBlank() } ?: doc.id
                    data["id"] = doc.id
                    data["uid"] = uid
                    legacyMap[uid] = data
                }
                emitCombined()
            }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeStaffMembers legacy registration error: ${e.localizedMessage}")
            null
        }

        val accessQuery = fs.collectionGroup("branch_access").whereEqualTo("branchId", branchId)
        val accessListener = try {
            accessQuery.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("FirestoreRemote", "observeStaffMembers access listen error: ${error.localizedMessage}")
                    return@addSnapshotListener
                }
                accessMap.clear()
                snapshot?.documents?.forEach { doc ->
                    val data = doc.data?.toMutableMap() ?: mutableMapOf()
                    val uid = (data["uid"] as? String)?.takeIf { it.isNotBlank() }
                        ?: doc.reference.parent.parent?.id
                        ?: doc.id
                    data["id"] = doc.id
                    data["uid"] = uid
                    accessMap[uid] = data
                }
                emitCombined()
            }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeStaffMembers access registration error: ${e.localizedMessage}")
            null
        }

        awaitClose {
            legacyListener?.remove()
            accessListener?.remove()
        }
    }

    override fun observeBranchInventory(branchId: String): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null || branchId.isBlank()) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val query = fs.collection("branch_inventory").whereEqualTo("branchId", branchId)
        val listener = try {
            query.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("FirestoreRemote", "observeBranchInventory listen error: ${error.localizedMessage}")
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.map { doc ->
                    val data = doc.data?.toMutableMap() ?: mutableMapOf()
                    data["id"] = doc.id
                    data
                } ?: emptyList()
                trySend(list)
            }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeBranchInventory registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeBranchDispenseSessions(branchId: String): Flow<List<Map<String, Any>>> = observeBranchCollection("branch_dispense_sessions", branchId)

    override fun observeBranchDispenseItems(branchId: String): Flow<List<Map<String, Any>>> = observeBranchCollection("branch_dispense_items", branchId)

    override fun observeBranchDispenseActivities(branchId: String): Flow<List<Map<String, Any>>> = observeBranchCollection("branch_dispense_activities", branchId)

    private fun observeBranchCollection(
        collection: String,
        branchId: String
    ): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null || branchId.isBlank()) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val query = fs.collection(collection).whereEqualTo("branchId", branchId)
        val listener = try {
            query.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("FirestoreRemote", "observe " + collection + " listen error: " + error.localizedMessage)
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.map { doc ->
                    val data = doc.data?.toMutableMap() ?: mutableMapOf()
                    data["id"] = doc.id
                    data
                } ?: emptyList()
                trySend(list)
            }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observe " + collection + " registration error: " + e.localizedMessage)
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeBranchCustomers(branchId: String): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null || branchId.isBlank()) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val query = fs.collection("branch_customers").whereEqualTo("branchId", branchId)
        val listener = try {
            query.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("FirestoreRemote", "observeBranchCustomers listen error: ${error.localizedMessage}")
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.map { doc ->
                    val data = doc.data?.toMutableMap() ?: mutableMapOf()
                    data["id"] = doc.id
                    data
                } ?: emptyList()
                trySend(list)
            }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeBranchCustomers registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeBranchCustomerMedications(branchId: String): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null || branchId.isBlank()) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val query = fs.collection("branch_customer_medications").whereEqualTo("branchId", branchId)
        val listener = try {
            query.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("FirestoreRemote", "observeBranchCustomerMedications listen error: ${error.localizedMessage}")
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.map { doc ->
                    val data = doc.data?.toMutableMap() ?: mutableMapOf()
                    data["id"] = doc.id
                    data
                } ?: emptyList()
                trySend(list)
            }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeBranchCustomerMedications registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeBranchInterventions(branchId: String): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null || branchId.isBlank()) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val query = fs.collection("branch_interventions").whereEqualTo("branchId", branchId)
        val listener = try {
            query.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("FirestoreRemote", "observeBranchInterventions listen error: ${error.localizedMessage}")
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.map { doc ->
                    val data = doc.data?.toMutableMap() ?: mutableMapOf()
                    data["id"] = doc.id
                    data
                } ?: emptyList()
                trySend(list)
            }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeBranchInterventions registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeBranchOperationTasks(branchId: String): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val query = if (branchId.isBlank()) {
            fs.collection("branch_operation_tasks")
        } else {
            fs.collection("branch_operation_tasks").whereEqualTo("branchId", branchId)
        }
        val listener = try {
            query.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("FirestoreRemote", "observeBranchOperationTasks listen error: ${error.localizedMessage}")
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.map { doc ->
                    val data = doc.data?.toMutableMap() ?: mutableMapOf()
                    data["id"] = doc.id
                    data
                } ?: emptyList()
                trySend(list)
            }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeBranchOperationTasks registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    /**
     * Customer order intake is a separate server-owned collection. Pharmacist
     * clients can observe only the active branch projection; writes are denied
     * by Firestore rules and must go through the trusted customer-order service.
     */
    override fun observeBranchCustomerOrderInbox(branchId: String): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null || branchId.isBlank()) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val listener = try {
            fs.collection("branch_customer_order_inbox")
                .whereEqualTo("branchId", branchId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("FirestoreRemote", "observeBranchCustomerOrderInbox listen error: ${error.localizedMessage}")
                        close(error)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents?.map { doc ->
                        val data = doc.data?.toMutableMap() ?: mutableMapOf()
                        data["id"] = doc.id
                        data
                    } ?: emptyList()
                    trySend(list)
                }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeBranchCustomerOrderInbox registration error: ${e.localizedMessage}")
            close(e)
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeBranchReceipts(branchId: String): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val query = if (branchId.isBlank()) {
            fs.collection("branch_receipts")
        } else {
            fs.collection("branch_receipts").whereEqualTo("branchId", branchId)
        }
        val listener = try {
            query.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("FirestoreRemote", "observeBranchReceipts listen error: ${error.localizedMessage}")
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.map { doc ->
                    val data = doc.data?.toMutableMap() ?: mutableMapOf()
                    data["id"] = doc.id
                    data
                } ?: emptyList()
                trySend(list)
            }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeBranchReceipts registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeBranchAuditLogs(branchId: String): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val query = if (branchId.isBlank()) {
            fs.collection("branch_audit_logs").limit(200)
        } else {
            fs.collection("branch_audit_logs").whereEqualTo("branchId", branchId).limit(100)
        }
        val listener = try {
            query.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("FirestoreRemote", "observeBranchAuditLogs listen error: ${error.localizedMessage}")
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.map { doc ->
                    val data = doc.data?.toMutableMap() ?: mutableMapOf()
                    data["id"] = doc.id
                    data
                } ?: emptyList()
                trySend(list)
            }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeBranchAuditLogs registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeAllPharmacists(): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val listener = try {
            fs.collection("registered_pharmacists")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("FirestoreRemote", "observeAllPharmacists listen error: ${error.localizedMessage}")
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents?.map { doc ->
                        val data = doc.data?.toMutableMap() ?: mutableMapOf()
                        data["id"] = doc.id
                        data
                    } ?: emptyList()
                    trySend(list)
                }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeAllPharmacists registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeKeyCreationRequests(): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val listener = try {
            fs.collection("key_creation_requests")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("FirestoreRemote", "observeKeyCreationRequests listen error: ${error.localizedMessage}")
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents?.map { doc ->
                        val data = doc.data?.toMutableMap() ?: mutableMapOf()
                        data["id"] = doc.id
                        data
                    } ?: emptyList()
                    trySend(list)
                }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeKeyCreationRequests registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeCanonicalProducts(): Flow<List<Map<String, Any>>> = callbackFlow {
        // Acquisition and registration failures must close the flow with the original
        // cause so the ViewModel's retry policy can recover instead of hanging indefinitely.
        val setup = acquireCanonicalCatalogueListener(
            source = { firestore },
            register = { fs ->
                fs.collection("canonical_products")
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            android.util.Log.w("FirestoreRemote", "observeCanonicalProducts listen error: ${error.localizedMessage}")
                            close(error)
                            return@addSnapshotListener
                        }
                        val list = snapshot?.documents?.map { doc ->
                            val data = doc.data?.toMutableMap() ?: mutableMapOf()
                            data["id"] = doc.id
                            data
                        } ?: emptyList()
                        trySend(list)
                    }
            }
        )
        val listener = setup.getOrElse { error ->
            android.util.Log.w(
                "FirestoreRemote",
                "observeCanonicalProducts setup error: ${error.localizedMessage}",
                error
            )
            close(error)
            return@callbackFlow
        }

        awaitClose { listener.remove() }
    }

    override fun observeAdminAuditLogs(): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val listener = try {
            fs.collection("admin_audit_logs")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("FirestoreRemote", "observeAdminAuditLogs listen error: ${error.localizedMessage}")
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents?.map { doc ->
                        val data = doc.data?.toMutableMap() ?: mutableMapOf()
                        data["id"] = doc.id
                        data
                    } ?: emptyList()
                    trySend(list)
                }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeAdminAuditLogs registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeMedicationSales(branchId: String): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val query = if (branchId.isBlank()) {
            fs.collection("medication_sales")
        } else {
            fs.collection("medication_sales").whereEqualTo("branchId", branchId)
        }
        val listener = try {
            query.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("FirestoreRemote", "observeMedicationSales listen error: ${error.localizedMessage}")
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.map { doc ->
                    val data = doc.data?.toMutableMap() ?: mutableMapOf()
                    data["id"] = doc.id
                    data
                } ?: emptyList()
                trySend(list)
            }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeMedicationSales registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeAllBranches(): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val listener = try {
            fs.collection("branches")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("FirestoreRemote", "observeAllBranches listen error: ${error.localizedMessage}")
                        close(error)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents?.map { doc ->
                        val data = doc.data?.toMutableMap() ?: mutableMapOf()
                        data["id"] = doc.id
                        data
                    } ?: emptyList()
                    trySend(list)
                }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeAllBranches registration error: ${e.localizedMessage}")
            close(e)
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeDeviceConfigs(): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val listener = try {
            fs.collection("device_configs")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("FirestoreRemote", "observeDeviceConfigs listen error: ${error.localizedMessage}")
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents?.map { doc ->
                        val data = doc.data?.toMutableMap() ?: mutableMapOf()
                        data["id"] = doc.id
                        data
                    } ?: emptyList()
                    trySend(list)
                }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeDeviceConfigs registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeDeviceConfig(deviceId: String): Flow<Map<String, Any>?> = callbackFlow {
        val fs = firestore
        if (fs == null || deviceId.isBlank()) {
            trySend(null)
            awaitClose { }
            return@callbackFlow
        }
        val listener = try {
            fs.collection("device_configs").document(deviceId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("FirestoreRemote", "observeDeviceConfig listen error: ${error.localizedMessage}")
                        return@addSnapshotListener
                    }
                    if (snapshot != null && snapshot.exists()) {
                        val data = snapshot.data?.toMutableMap() ?: mutableMapOf()
                        data["id"] = snapshot.id
                        trySend(data)
                    } else {
                        trySend(null)
                    }
                }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeDeviceConfig registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override fun observeExpiryRescueListings(): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val listener = try {
            fs.collection("expiry_rescue_listings")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("FirestoreRemote", "observeExpiryRescueListings listen error: ${error.localizedMessage}")
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents?.map { doc ->
                        val data = doc.data?.toMutableMap() ?: mutableMapOf()
                        data["id"] = doc.id
                        data["firestoreId"] = doc.id
                        data
                    } ?: emptyList()
                    trySend(list)
                }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeExpiryRescueListings registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override suspend fun expireRescueListingIfDue(
        listingId: String,
        ownerUid: String,
        ownerBranchId: String
    ): Result<Boolean> {
        if (listingId.isBlank() || ownerUid.isBlank() || ownerBranchId.isBlank()) {
            return Result.failure(IllegalArgumentException("Complete Rescue expiry identity is required."))
        }
        if (auth.currentUser?.uid != ownerUid) {
            return Result.failure(IllegalArgumentException("Rescue expiry actor must be the listing owner."))
        }
        return try {
            val listingRef = firestore.collection("expiry_rescue_listings").document(listingId)
            val expired = firestore.runTransaction { transaction ->
                val snapshot = transaction.get(listingRef)
                if (!snapshot.exists()) return@runTransaction false
                val status = snapshot.getString("status") ?: "Unavailable"
                val storedOwnerUid = snapshot.getString("ownerUid") ?: ""
                val storedBranchId = snapshot.getString("branchId") ?: ""
                val expiryDate = snapshot.getLong("expiryDate") ?: 0L
                val listedAt = snapshot.getLong("listedAt") ?: 0L
                val durationDays = snapshot.getLong("rescueDurationDays") ?: 0L
                val quantity = snapshot.getLong("quantity") ?: 0L
                val now = System.currentTimeMillis()
                val durationExpired = listedAt > 0L && durationDays > 0L && now >= listedAt + durationDays * RESCUE_MILLIS_PER_DAY
                val stockExpired = expiryDate > 0L && expiryDate <= now
                if (status != "Available" || storedOwnerUid != ownerUid || storedBranchId != ownerBranchId ||
                    quantity <= 0L || (!durationExpired && !stockExpired)) {
                    false
                } else {
                    transaction.update(listingRef, mapOf("status" to "Expired", "expiredAt" to now))
                    true
                }
            }.await()
            Result.success(expired)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun claimRescueListing(
        listingId: String,
        claimantUid: String,
        claimantBranchId: String,
        deviceId: String,
        deviceModel: String
    ): Result<Boolean> {
        if (listingId.isBlank() || claimantUid.isBlank() || claimantBranchId.isBlank() || deviceId.isBlank()) {
            return Result.failure(IllegalArgumentException("Complete rescue claim identity is required."))
        }
        if (auth.currentUser?.uid != claimantUid) {
            return Result.failure(IllegalArgumentException("Rescue claim actor must be the authenticated claimant."))
        }
        return try {
            val docRef = firestore.collection("expiry_rescue_listings").document(listingId)
            val success = firestore.runTransaction { transaction ->
                val snapshot = transaction.get(docRef)
                if (!snapshot.exists()) return@runTransaction false

                val currentStatus = snapshot.getString("status") ?: "Unavailable"
                val ownerUid = snapshot.getString("ownerUid") ?: ""
                val ownerBranchId = snapshot.getString("branchId") ?: ""
                val expiryDate = snapshot.getLong("expiryDate") ?: 0L
                val quantity = snapshot.getLong("quantity") ?: 0L
                val listedAt = snapshot.getLong("listedAt") ?: 0L
                val durationDays = snapshot.getLong("rescueDurationDays") ?: 0L
                val now = System.currentTimeMillis()

                val listingExpired = expiryDate <= now ||
                    quantity <= 0L ||
                    durationDays <= 0L ||
                    (listedAt > 0L && now >= listedAt + durationDays * RESCUE_MILLIS_PER_DAY)

                if (
                    currentStatus != "Available" ||
                    ownerUid.isBlank() ||
                    ownerBranchId.isBlank() ||
                    ownerUid == claimantUid ||
                    listingExpired
                ) {
                    false
                } else {
                    transaction.update(docRef, mapOf(
                        "status" to "Accepted",
                        "claimantUid" to claimantUid,
                        "claimantBranchId" to claimantBranchId,
                        "ownerUid" to ownerUid,
                        "branchId" to ownerBranchId,
                        "acceptedByDeviceId" to deviceId,
                        "acceptedByDeviceModel" to deviceModel,
                        "acceptedAt" to now,
                        "claimedAt" to now
                    ))
                    true
                }
            }.await()
            Result.success(success)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun recordRescueSale(
        listingId: String,
        saleTransactionId: String,
        claimantUid: String,
        claimantBranchId: String,
        quantity: Int,
        expectedBatchVersion: Long,
        expectedBatchStock: Int
    ): Result<Boolean> {
        if (listingId.isBlank() || saleTransactionId.isBlank() ||
            claimantUid.isBlank() || claimantBranchId.isBlank() || quantity <= 0
        ) {
            return Result.failure(IllegalArgumentException("Complete rescue sale identity is required."))
        }
        if (auth.currentUser?.uid != claimantUid) {
            return Result.failure(IllegalArgumentException("Rescue sale actor must be the authenticated claimant."))
        }

        return try {
            val listingRef = firestore.collection("expiry_rescue_listings").document(listingId)
            val saleRef = firestore.collection("rescue_sale_events").document(saleTransactionId)
            // The normal medication-sales ledger is part of the same Firestore
            // transaction as the Rescue sale event. This closes the gap where
            // RESCUE_SALE_CONFIRM could succeed while SALE_SYNC remained pending.
            val medicationSaleRef = firestore.collection("medication_sales").document(saleTransactionId)

            val success = firestore.runTransaction { transaction ->
                val saleSnapshot = transaction.get(saleRef)
                val medicationSaleSnapshot = transaction.get(medicationSaleRef)
                if (saleSnapshot.exists()) {
                    val listing = transaction.get(listingRef)
                    val replayState = RescueSaleReplayState(
                        listingExists = listing.exists(),
                        listingClaimantUid = listing.getString("claimantUid"),
                        listingClaimantBranchId = listing.getString("claimantBranchId"),
                        listingStatus = listing.getString("status"),
                        listingQuantity = listing.getLong("quantity"),
                        saleEventExists = true,
                        saleEventListingId = saleSnapshot.getString("listingId"),
                        saleEventClaimantUid = saleSnapshot.getString("claimantUid"),
                        saleEventBranchId = saleSnapshot.getString("branchId"),
                        saleEventQuantity = saleSnapshot.getLong("quantity"),
                        saleEventRemainingQuantity = saleSnapshot.getLong("remainingQuantity")
                    )
                    val replayHandoffTransferId = listing.getString("handoffTransferId") ?: ""
                    val replayHandoffEvent = if (replayHandoffTransferId.isNotBlank()) {
                        transaction.get(firestore.collection("rescue_transfer_events").document(replayHandoffTransferId))
                    } else null
                    val replayDestinationInventoryItemId = saleSnapshot.getLong("destinationInventoryItemId") ?: -1L
                    val replayDestinationItemRef = if (replayDestinationInventoryItemId > 0L) {
                        firestore.collection("branch_inventory").document(claimantBranchId + "_" + replayDestinationInventoryItemId)
                    } else null
                    val replayDestinationBatchRef = firestore.collection("branch_inventory").document(
                        claimantBranchId + "_batch_" + (saleSnapshot.getString("inventoryBatchGlobalId") ?: "")
                    )
                    val replayDestinationItem = replayDestinationItemRef?.let { transaction.get(it) }
                    val replayDestinationBatch = if (replayDestinationItemRef != null) transaction.get(replayDestinationBatchRef) else null
                    val listingPrice = listing.getDouble("sellingPrice") ?: -1.0
                    val listingCommission = listing.getDouble("commissionPercentage") ?: -1.0
                    val eventRevenue = saleSnapshot.getDouble("saleRevenue") ?: -1.0
                    val eventShare = saleSnapshot.getDouble("rescuerShare") ?: -1.0
                    val expectedRevenue = listingPrice * quantity
                    val expectedShare = expectedRevenue * (listingCommission / 100.0)
                    val replayPhysicalLineageValid =
                        replayHandoffEvent != null &&
                            replayHandoffEvent.getString("listingId") == listingId &&
                            replayHandoffEvent.getString("transferId") == replayHandoffTransferId &&
                            replayHandoffEvent.getString("claimantUid") == claimantUid &&
                            replayHandoffEvent.getString("destinationBranchId") == claimantBranchId &&
                            replayHandoffEvent.getString("sourceBatchGlobalId") == saleSnapshot.getString("inventoryBatchGlobalId") &&
                            replayDestinationItem != null &&
                            replayDestinationItem.getString("branchId") == claimantBranchId &&
                            replayDestinationItem.getLong("id") == replayDestinationInventoryItemId &&
                            replayDestinationItem.getString("globalId") == listing.getString("inventoryItemGlobalId") &&
                            replayDestinationItem.getString("rescueHandoffTransferId") == replayHandoffTransferId &&
                            replayDestinationBatch != null &&
                            replayDestinationBatch.getString("branchId") == claimantBranchId &&
                            replayDestinationBatch.getString("globalId") == saleSnapshot.getString("inventoryBatchGlobalId") &&
                            replayDestinationBatch.getLong("inventoryItemId") == replayDestinationInventoryItemId &&
                            replayDestinationBatch.getString("rescueHandoffTransferId") == replayHandoffTransferId &&
                            replayDestinationBatch.getString("rescueHandoffListingId") == listingId &&
                            replayDestinationBatch.getString("batchNumber") == listing.getString("batchNumber") &&
                            replayDestinationBatch.getLong("expiryDate") == listing.getLong("expiryDate")

                    val eventIsComplete =
                        RescueSaleReplayRules.isComplete(
                            replayState, listingId, claimantUid, claimantBranchId, quantity
                        ) &&
                            listingPrice > 0.0 &&
                            listingCommission in 0.0..100.0 &&
                            eventRevenue == expectedRevenue &&
                            eventShare == expectedShare &&
                            replayPhysicalLineageValid
                    if (!eventIsComplete) return@runTransaction false

                    val eventRemainingQuantity = saleSnapshot.getLong("remainingQuantity") ?: -1L
                    val listingQuantityAfterReplay = listing.getLong("quantity") ?: -1L
                    val eventCreatedAt = saleSnapshot.getLong("createdAt") ?: 0L
                    val eventIdentityMatches =
                        saleSnapshot.getString("listingId") == listingId &&
                            saleSnapshot.getString("claimantUid") == claimantUid &&
                            saleSnapshot.getString("branchId") == claimantBranchId &&
                            saleSnapshot.getLong("quantity") == quantity.toLong() &&
                            eventRemainingQuantity >= 0L &&
                            listingQuantityAfterReplay >= 0L &&
                            listingQuantityAfterReplay <= eventRemainingQuantity &&
                            saleSnapshot.getString("inventoryBatchGlobalId") == listing.getString("inventoryBatchGlobalId") &&
                            saleSnapshot.getLong("destinationInventoryItemId") == replayDestinationInventoryItemId &&
                            eventCreatedAt > 0L
                    val ledgerMatches =
                        medicationSaleSnapshot.exists() &&
                            medicationSaleSnapshot.getString("clientTransactionId") == saleTransactionId &&
                            medicationSaleSnapshot.getString("branchId") == claimantBranchId &&
                            medicationSaleSnapshot.getString("originatingUserUid") == claimantUid &&
                            medicationSaleSnapshot.getLong("quantitySold") == quantity.toLong() &&
                            medicationSaleSnapshot.getDouble("salePrice") == eventRevenue &&
                            medicationSaleSnapshot.getString("batchNumber") == listing.getString("batchNumber") &&
                            medicationSaleSnapshot.getString("rescueListingId") == listingId &&
                            medicationSaleSnapshot.getString("rescueSaleEventId") == saleTransactionId &&
                            medicationSaleSnapshot.getBoolean("rescueSale") == true

                    if (!eventIdentityMatches || (medicationSaleSnapshot.exists() && !ledgerMatches)) {
                        return@runTransaction false
                    }

                    if (!medicationSaleSnapshot.exists()) {
                        transaction.set(
                            medicationSaleRef,
                            mapOf(
                                "clientTransactionId" to saleTransactionId,
                                "productName" to (listing.getString("productName") ?: ""),
                                "brand" to (listing.getString("brand") ?: ""),
                                "genericName" to (listing.getString("genericName") ?: ""),
                                "category" to (listing.getString("category") ?: ""),
                                "quantitySold" to quantity,
                                "dateSold" to (saleSnapshot.getLong("createdAt") ?: System.currentTimeMillis()),
                                "salePrice" to eventRevenue,
                                "batchNumber" to (listing.getString("batchNumber") ?: ""),
                                "branchId" to claimantBranchId,
                                "originatingUserUid" to claimantUid,
                                "rescueListingId" to listingId,
                                "rescueSaleEventId" to saleTransactionId,
                                "rescueSale" to true
                            )
                        )
                    }
                    return@runTransaction true
                }

                val listingSnapshot = transaction.get(listingRef)
                if (!listingSnapshot.exists()) return@runTransaction false

                val status = listingSnapshot.getString("status") ?: "Unavailable"
                val handoffTransferId = listingSnapshot.getString("handoffTransferId") ?: ""
                val handoffEventRef = firestore.collection("rescue_transfer_events").document(handoffTransferId)
                val handoffEventSnapshot = if (handoffTransferId.isNotBlank()) transaction.get(handoffEventRef) else null
                val destinationInventoryItemId = handoffEventSnapshot?.getLong("destinationInventoryItemId") ?: -1L
                val destinationItemRef = if (destinationInventoryItemId > 0L) {
                    firestore.collection("branch_inventory").document(claimantBranchId + "_" + destinationInventoryItemId)
                } else null
                val destinationBatchRef = firestore.collection("branch_inventory").document(
                    claimantBranchId + "_batch_" + (listingSnapshot.getString("inventoryBatchGlobalId") ?: "")
                )
                val destinationItemSnapshot = destinationItemRef?.let { transaction.get(it) }
                val destinationBatchSnapshot = if (destinationItemRef != null) transaction.get(destinationBatchRef) else null
                val storedClaimantUid = listingSnapshot.getString("claimantUid") ?: ""
                val storedClaimantBranchId = listingSnapshot.getString("claimantBranchId") ?: ""
                val currentQuantity = listingSnapshot.getLong("quantity") ?: 0L
                val expiryDate = listingSnapshot.getLong("expiryDate") ?: 0L
                val price = listingSnapshot.getDouble("sellingPrice") ?: 0.0
                val commission = listingSnapshot.getDouble("commissionPercentage") ?: 0.0
                val ownerUid = listingSnapshot.getString("ownerUid") ?: ""
                val now = System.currentTimeMillis()

                if (
                    status != "In custody" ||
                    storedClaimantUid != claimantUid ||
                    storedClaimantBranchId != claimantBranchId ||
                    ownerUid.isBlank() ||
                    ownerUid == claimantUid ||
                    currentQuantity < quantity.toLong() ||
                    expiryDate <= now ||
                    price <= 0.0 ||
                    commission !in 0.0..100.0 ||
                    handoffEventSnapshot == null ||
                    handoffEventSnapshot.getString("listingId") != listingId ||
                    handoffEventSnapshot.getString("transferId") != handoffTransferId ||
                    handoffEventSnapshot.getString("claimantUid") != claimantUid ||
                    handoffEventSnapshot.getString("destinationBranchId") != claimantBranchId ||
                    handoffEventSnapshot.getString("sourceBatchGlobalId") != (listingSnapshot.getString("inventoryBatchGlobalId") ?: "") ||
                    destinationItemSnapshot == null ||
                    destinationItemSnapshot.getString("branchId") != claimantBranchId ||
                    destinationItemSnapshot.getLong("id") != destinationInventoryItemId ||
                    destinationItemSnapshot.getString("globalId") != listingSnapshot.getString("inventoryItemGlobalId") ||
                    destinationItemSnapshot.getString("rescueHandoffTransferId") != handoffTransferId ||
                    destinationBatchSnapshot == null ||
                    destinationBatchSnapshot.getString("branchId") != claimantBranchId ||
                    destinationBatchSnapshot.getString("globalId") != (listingSnapshot.getString("inventoryBatchGlobalId") ?: "") ||
                    destinationBatchSnapshot.getLong("inventoryItemId") != destinationInventoryItemId ||
                    destinationBatchSnapshot.getString("rescueHandoffTransferId") != handoffTransferId ||
                    destinationBatchSnapshot.getString("rescueHandoffListingId") != listingId ||
                    destinationBatchSnapshot.getLong("expiryDate") != expiryDate ||
                    (destinationBatchSnapshot.getLong("stockQuantity") ?: 0L) < quantity.toLong() ||
                    (expectedBatchVersion > 0L && (destinationBatchSnapshot.getLong("version") ?: 0L) != expectedBatchVersion) ||
                    (expectedBatchStock >= 0 && (destinationBatchSnapshot.getLong("stockQuantity") ?: 0L) != expectedBatchStock.toLong())
                ) {
                    false
                } else {
                    val remaining = currentQuantity - quantity.toLong()
                    val saleRevenue = price * quantity
                    val rescuerShare = saleRevenue * (commission / 100.0)
                    val existingShare = listingSnapshot.getDouble("profitShareAmount") ?: 0.0
                    if (saleRevenue <= 0.0 || rescuerShare < 0.0) {
                        return@runTransaction false
                    }

                    // If SALE_SYNC won the race and created the ledger first, only
                    // accept it when its immutable identity/economics match this
                    // authoritative Rescue listing. Otherwise the two outboxes
                    // cannot silently converge on different sales.
                    if (medicationSaleSnapshot.exists()) {
                        val ledgerMatches =
                            medicationSaleSnapshot.getString("clientTransactionId") == saleTransactionId &&
                                medicationSaleSnapshot.getString("branchId") == claimantBranchId &&
                                medicationSaleSnapshot.getString("originatingUserUid") == claimantUid &&
                                medicationSaleSnapshot.getLong("quantitySold") == quantity.toLong() &&
                                medicationSaleSnapshot.getDouble("salePrice") == saleRevenue &&
                                medicationSaleSnapshot.getString("batchNumber") == listingSnapshot.getString("batchNumber") &&
                                medicationSaleSnapshot.getString("rescueListingId") == listingId &&
                                medicationSaleSnapshot.getString("rescueSaleEventId") == saleTransactionId &&
                                medicationSaleSnapshot.getBoolean("rescueSale") == true
                        if (!ledgerMatches) return@runTransaction false
                    }

                    val destinationStock = destinationItemSnapshot!!.getLong("stockQuantity") ?: 0L
                    val destinationBatchStock = destinationBatchSnapshot!!.getLong("stockQuantity") ?: 0L
                    transaction.update(
                        destinationItemRef!!,
                        mapOf(
                            "stockQuantity" to destinationStock - quantity.toLong(),
                            "lastUpdated" to now,
                            "totalSoldQuantity" to ((destinationItemSnapshot.getLong("totalSoldQuantity") ?: 0L) + quantity.toLong()),
                            "lastSoldDate" to now,
                            "rescueSaleEventId" to saleTransactionId,
                            "rescueListingId" to listingId
                        )
                    )
                    transaction.update(
                        destinationBatchRef,
                        mapOf(
                            "stockQuantity" to destinationBatchStock - quantity.toLong(),
                            "status" to if (destinationBatchStock - quantity.toLong() == 0L) "DEPLETED" else "ACTIVE",
                            "version" to ((destinationBatchSnapshot.getLong("version") ?: 0L) + 1L),
                            "entityType" to "INVENTORY_BATCH",
                            "updatedAt" to now,
                            "rescueSaleEventId" to saleTransactionId,
                            "rescueListingId" to listingId
                        )
                    )
                    transaction.update(
                        listingRef,
                        mapOf(
                            "quantity" to remaining,
                            "status" to if (remaining == 0L) "Sold" else "In custody",
                            "soldAt" to now,
                            "profitShareAmount" to (existingShare + rescuerShare)
                        )
                    )
                    transaction.set(
                        saleRef,
                        mapOf(
                            "listingId" to listingId,
                            "inventoryBatchGlobalId" to (listingSnapshot.getString("inventoryBatchGlobalId") ?: ""),
                            "destinationInventoryItemId" to destinationInventoryItemId,
                            "claimantUid" to claimantUid,
                            "branchId" to claimantBranchId,
                            "quantity" to quantity,
                            "remainingQuantity" to remaining,
                            "saleRevenue" to saleRevenue,
                            "rescuerShare" to rescuerShare,
                            "createdAt" to now
                        )
                    )
                    if (!medicationSaleSnapshot.exists()) {
                        transaction.set(
                            medicationSaleRef,
                            mapOf(
                                "clientTransactionId" to saleTransactionId,
                                "productName" to (listingSnapshot.getString("productName") ?: ""),
                                "brand" to (listingSnapshot.getString("brand") ?: ""),
                                "genericName" to (listingSnapshot.getString("genericName") ?: ""),
                                "category" to (listingSnapshot.getString("category") ?: ""),
                                "quantitySold" to quantity,
                                "dateSold" to now,
                                "salePrice" to saleRevenue,
                                "batchNumber" to (listingSnapshot.getString("batchNumber") ?: ""),
                                "branchId" to claimantBranchId,
                                "originatingUserUid" to claimantUid,
                                "rescueListingId" to listingId,
                                "rescueSaleEventId" to saleTransactionId,
                                "rescueSale" to true
                            )
                        )
                    }
                    true
                }
            }.await()

            Result.success(success)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun recordRescueSettlementAtomic(
        settlementId: String,
        listingId: String,
        saleEventId: String,
        actorUid: String,
        sourceBranchId: String
    ): Result<Boolean> {
        if (settlementId.isBlank() || listingId.isBlank() || saleEventId.isBlank() ||
            actorUid.isBlank() || sourceBranchId.isBlank()
        ) {
            return Result.failure(IllegalArgumentException("Complete Rescue settlement identity is required."))
        }
        if (auth.currentUser?.uid != actorUid) {
            return Result.failure(IllegalArgumentException("Settlement actor must be the authenticated user."))
        }

        return try {
            val settlementRef = firestore.collection("rescue_settlement_events").document(settlementId)
            val allocationRef = firestore.collection("rescue_settlement_allocations").document(saleEventId)
            val listingRef = firestore.collection("expiry_rescue_listings").document(listingId)
            val saleRef = firestore.collection("rescue_sale_events").document(saleEventId)
            val medicationSaleRef = firestore.collection("medication_sales").document(saleEventId)
            val now = System.currentTimeMillis()

            val success = firestore.runTransaction { transaction ->
                val existingSettlement = transaction.get(settlementRef)
                val existingAllocation = transaction.get(allocationRef)

                if (existingSettlement.exists() || existingAllocation.exists()) {
                    if (!existingSettlement.exists() || !existingAllocation.exists()) return@runTransaction false
                    val existingListing = transaction.get(listingRef)
                    val existingSale = transaction.get(saleRef)
                    val existingMedicationSale = transaction.get(medicationSaleRef)
                    val existingSaleRevenue = existingSale.getDouble("saleRevenue") ?: -1.0
                    val existingRescuerShare = existingSale.getDouble("rescuerShare") ?: -1.0
                    val existingSaleQuantity = existingSale.getLong("quantity") ?: -1L
                    val existingListingPrice = existingListing.getDouble("sellingPrice") ?: -1.0
                    val existingListingCommission = existingListing.getDouble("commissionPercentage") ?: -1.0
                    val expectedReplayRevenue =
                        if (existingSaleQuantity > 0L) existingListingPrice * existingSaleQuantity else -1.0
                    val expectedReplayShare =
                        if (expectedReplayRevenue > 0.0 && existingListingCommission in 0.0..100.0)
                            expectedReplayRevenue * (existingListingCommission / 100.0)
                        else -1.0
                    val replayOwnerUid = existingListing.getString("ownerUid") ?: ""
                    val replayListingBranchId = existingListing.getString("branchId") ?: ""
                    val replayListingClaimantUid = existingListing.getString("claimantUid") ?: ""
                    val replayListingClaimantBranchId = existingListing.getString("claimantBranchId") ?: ""
                    val replaySaleClaimantUid = existingSale.getString("claimantUid") ?: ""
                    val replaySaleBranchId = existingSale.getString("branchId") ?: ""
                    val replayLedgerOriginatingUid = existingMedicationSale.getString("originatingUserUid") ?: ""
                    return@runTransaction existingSettlement.getString("settlementId") == settlementId &&
                        existingSettlement.getString("listingId") == listingId &&
                        existingSettlement.getString("saleEventId") == saleEventId &&
                        existingSettlement.getString("ownerUid") == replayOwnerUid &&
                        existingSettlement.getString("sourceBranchId") == sourceBranchId &&
                        replayListingBranchId == sourceBranchId &&
                        replayListingClaimantUid.isNotBlank() &&
                        replayListingClaimantBranchId.isNotBlank() &&
                        replaySaleClaimantUid == replayListingClaimantUid &&
                        replaySaleBranchId == replayListingClaimantBranchId &&
                        replaySaleClaimantUid != replayOwnerUid &&
                        existingSettlement.getString("actorUid") == actorUid &&
                        existingSettlement.getString("status") == "COMMITTED" &&
                        existingSettlement.getDouble("grossSaleRevenue") == existingSaleRevenue &&
                        existingSettlement.getDouble("rescuerShare") == existingRescuerShare &&
                        existingSettlement.getDouble("settlementAmount") == existingRescuerShare &&
                        existingSaleRevenue == expectedReplayRevenue &&
                        existingRescuerShare == expectedReplayShare &&
                        existingSaleQuantity > 0L &&
                        existingSale.getLong("remainingQuantity")?.let { it >= 0L && it <= existingSaleQuantity } == true &&
                        existingAllocation.getString("settlementId") == settlementId &&
                        existingAllocation.getString("saleEventId") == saleEventId &&
                        existingAllocation.getString("listingId") == listingId &&
                        existingAllocation.getString("ownerUid") == existingSettlement.getString("ownerUid") &&
                        existingAllocation.getString("sourceBranchId") == sourceBranchId &&
                        existingAllocation.getDouble("amount") == existingRescuerShare &&
                        existingListing.exists() &&
                        existingSale.exists() &&
                        existingSale.getString("listingId") == listingId &&
                        existingMedicationSale.exists() &&
                        existingMedicationSale.getString("clientTransactionId") == saleEventId &&
                        existingMedicationSale.getString("branchId") == replaySaleBranchId &&
                        existingMedicationSale.getString("originatingUserUid") == replayLedgerOriginatingUid &&
                        replayLedgerOriginatingUid == replaySaleClaimantUid &&
                        existingMedicationSale.getLong("quantitySold") == existingSaleQuantity &&
                        existingMedicationSale.getDouble("salePrice") == existingSaleRevenue &&
                        existingMedicationSale.getString("rescueSaleEventId") == saleEventId
                }

                val listing = transaction.get(listingRef)
                val sale = transaction.get(saleRef)
                val medicationSale = transaction.get(medicationSaleRef)
                if (!listing.exists() || !sale.exists() || !medicationSale.exists()) return@runTransaction false

                val ownerUid = listing.getString("ownerUid") ?: ""
                val listingBranchId = listing.getString("branchId") ?: ""
                val saleListingId = sale.getString("listingId") ?: ""
                val saleRevenue = sale.getDouble("saleRevenue") ?: 0.0
                val rescuerShare = sale.getDouble("rescuerShare") ?: 0.0
                val claimantUid = sale.getString("claimantUid") ?: ""
                val claimantBranchId = sale.getString("branchId") ?: ""
                val saleQuantity = sale.getLong("quantity") ?: 0L
                val saleRemainingQuantity = sale.getLong("remainingQuantity") ?: -1L
                val saleEventClaimantUid = sale.getString("claimantUid") ?: ""
                val saleEventBranchId = sale.getString("branchId") ?: ""
                val ledgerClientTransactionId = medicationSale.getString("clientTransactionId") ?: ""
                val ledgerBranchId = medicationSale.getString("branchId") ?: ""
                val ledgerOriginatingUid = medicationSale.getString("originatingUserUid") ?: ""
                val ledgerQuantity = medicationSale.getLong("quantitySold") ?: -1L
                val ledgerSalePrice = medicationSale.getDouble("salePrice") ?: -1.0
                val expectedRevenue = (listing.getDouble("sellingPrice") ?: 0.0) * saleQuantity
                val expectedShare = expectedRevenue * ((listing.getDouble("commissionPercentage") ?: -1.0) / 100.0)

                val settlement = RescueSettlement(
                    settlementId = settlementId,
                    listingId = listingId,
                    ownerUid = ownerUid,
                    sourceBranchId = sourceBranchId,
                    saleEventId = saleEventId,
                    grossSaleRevenue = saleRevenue,
                    rescuerShare = rescuerShare,
                    settlementAmount = rescuerShare,
                    actorUid = actorUid,
                    createdAt = now
                )

                if (!RescueSettlementRules.canCommit(settlement) ||
                    saleListingId != listingId ||
                    listingBranchId != sourceBranchId ||
                    saleEventBranchId != (listing.getString("claimantBranchId") ?: "") ||
                    saleEventClaimantUid.isBlank() ||
                    saleEventClaimantUid != (listing.getString("claimantUid") ?: "") ||
                    saleRemainingQuantity < 0L ||
                    saleRemainingQuantity > saleQuantity ||
                    ledgerClientTransactionId != saleEventId ||
                    ledgerBranchId != saleEventBranchId ||
                    ledgerOriginatingUid != saleEventClaimantUid ||
                    ledgerQuantity != saleQuantity ||
                    ledgerSalePrice != saleRevenue ||
                    medicationSale.getString("rescueListingId") != listingId ||
                    medicationSale.getString("rescueSaleEventId") != saleEventId ||
                    medicationSale.getBoolean("rescueSale") != true ||
                    ownerUid.isBlank() ||
                    claimantUid.isBlank() ||
                    claimantBranchId.isBlank() ||
                    claimantUid == ownerUid ||
                    saleRevenue <= 0.0 ||
                    rescuerShare < 0.0 ||
                    saleQuantity <= 0L ||
                    saleRevenue != expectedRevenue ||
                    rescuerShare != expectedShare
                ) {
                    false
                } else {
                    transaction.set(
                        settlementRef,
                        mapOf(
                            "settlementId" to settlementId,
                            "listingId" to listingId,
                            "ownerUid" to ownerUid,
                            "sourceBranchId" to sourceBranchId,
                            "saleEventId" to saleEventId,
                            "grossSaleRevenue" to saleRevenue,
                            "rescuerShare" to rescuerShare,
                            "settlementAmount" to rescuerShare,
                            "actorUid" to actorUid,
                            "createdAt" to now,
                            "status" to "COMMITTED"
                        )
                    )
                    transaction.set(
                        allocationRef,
                        mapOf(
                            "settlementId" to settlementId,
                            "saleEventId" to saleEventId,
                            "listingId" to listingId,
                            "ownerUid" to ownerUid,
                            "sourceBranchId" to sourceBranchId,
                            "amount" to rescuerShare,
                            "createdAt" to now
                        )
                    )
                    true
                }
            }.await()

            Result.success(success)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun recordRescueHandoffAtomic(
        listingId: String, transferId: String, claimantUid: String, claimantBranchId: String,
        sourceBranchId: String, sourceInventoryItemId: Int, sourceBatchGlobalId: String,
        destinationBranchId: String, destinationInventoryItemId: Int, quantity: Int
    ): Result<Boolean> {
        if (listingId.isBlank() || transferId.isBlank() || claimantUid.isBlank() ||
            claimantBranchId.isBlank() || sourceBranchId.isBlank() || sourceBatchGlobalId.isBlank() ||
            destinationBranchId.isBlank() || sourceInventoryItemId <= 0 || destinationInventoryItemId <= 0 || quantity <= 0
        ) return Result.failure(IllegalArgumentException("Complete atomic Rescue handoff identity is required."))

        return try {
            val listingRef = firestore.collection("expiry_rescue_listings").document(listingId)
            val eventRef = firestore.collection("rescue_transfer_events").document(transferId)
            val sourceItemRef = firestore.collection("branch_inventory").document("${sourceBranchId}_${sourceInventoryItemId}")
            val destinationItemRef = firestore.collection("branch_inventory").document("${destinationBranchId}_${destinationInventoryItemId}")
            val sourceBatchRef = firestore.collection("branch_inventory").document("${sourceBranchId}_batch_${sourceBatchGlobalId}")
            val destinationBatchRef = firestore.collection("branch_inventory").document("${destinationBranchId}_batch_${sourceBatchGlobalId}")
            val now = System.currentTimeMillis()

            val success = firestore.runTransaction { transaction ->
                val existingEvent = transaction.get(eventRef)
                if (existingEvent.exists()) {
                    val exactReplay =
                        existingEvent.getString("listingId") == listingId &&
                        existingEvent.getString("transferId") == transferId &&
                        existingEvent.getString("claimantUid") == claimantUid &&
                        existingEvent.getString("sourceBranchId") == sourceBranchId &&
                        existingEvent.getString("destinationBranchId") == destinationBranchId &&
                        existingEvent.getString("sourceBatchGlobalId") == sourceBatchGlobalId &&
                        existingEvent.getLong("sourceInventoryItemId") == sourceInventoryItemId.toLong() &&
                        existingEvent.getLong("destinationInventoryItemId") == destinationInventoryItemId.toLong() &&
                        existingEvent.getLong("quantity") == quantity.toLong()
                    if (!exactReplay) return@runTransaction false

                    val currentListing = transaction.get(listingRef)
                    val currentSourceItem = transaction.get(sourceItemRef)
                    val currentDestinationItem = transaction.get(destinationItemRef)
                    val currentSourceBatch = transaction.get(sourceBatchRef)
                    val currentDestinationBatch = transaction.get(destinationBatchRef)

                    // The immutable transfer event is the idempotency anchor.
                    // Later legitimate inventory activity must not make a
                    // previously committed handoff look uncommitted.
                    val replayState = RescueHandoffReplayState(
                        listingStatus = currentListing.getString("status"),
                        listingTransferId = currentListing.getString("handoffTransferId"),
                        sourceItemTransferId = currentSourceItem.getString("rescueHandoffTransferId"),
                        sourceBatchTransferId = currentSourceBatch.getString("rescueHandoffTransferId"),
                        destinationItemExists = currentDestinationItem.exists(),
                        destinationBatchExists = currentDestinationBatch.exists(),
                        destinationBatchTransferId = currentDestinationBatch.getString("rescueHandoffTransferId"),
                        destinationBatchGlobalId = currentDestinationBatch.getString("globalId")
                    )
                    val replayIdentityIsConsistent =
                        currentListing.exists() &&
                        currentSourceItem.exists() &&
                        currentSourceBatch.exists() &&
                        currentDestinationItem.exists() &&
                        currentDestinationBatch.exists() &&
                        currentListing.getString("handoffTransferId") == transferId &&
                        currentListing.getString("inventoryBatchGlobalId") == sourceBatchGlobalId &&
                        currentListing.getString("handoffSourceBranchId") == sourceBranchId &&
                        currentListing.getString("handoffDestinationBranchId") == destinationBranchId &&
                        currentListing.getString("claimantUid") == claimantUid &&
                        currentListing.getString("claimantBranchId") == claimantBranchId &&
                        currentSourceItem.getString("branchId") == sourceBranchId &&
                        currentSourceItem.getLong("id") == sourceInventoryItemId.toLong() &&
                        currentSourceItem.getString("rescueHandoffTransferId") == transferId &&
                        currentSourceBatch.getString("branchId") == sourceBranchId &&
                        currentSourceBatch.getString("globalId") == sourceBatchGlobalId &&
                        currentSourceBatch.getString("rescueHandoffTransferId") == transferId &&
                        currentDestinationItem.getString("branchId") == destinationBranchId &&
                        currentDestinationItem.getLong("id") == destinationInventoryItemId.toLong() &&
                        currentDestinationItem.getString("rescueHandoffTransferId") == transferId &&
                        currentDestinationBatch.getString("branchId") == destinationBranchId &&
                        currentDestinationBatch.getString("globalId") == sourceBatchGlobalId &&
                        currentDestinationBatch.getLong("inventoryItemId") == destinationInventoryItemId.toLong() &&
                        currentDestinationBatch.getString("rescueHandoffTransferId") == transferId &&
                        currentDestinationBatch.getString("rescueHandoffListingId") == listingId &&
                        currentDestinationBatch.getString("batchNumber") == currentSourceBatch.getString("batchNumber") &&
                        currentDestinationBatch.getLong("expiryDate") == currentSourceBatch.getLong("expiryDate")
                    return@runTransaction replayIdentityIsConsistent &&
                        RescueHandoffReplayRules.isComplete(
                            replayState, transferId, sourceBatchGlobalId
                        )
                }
                val listing = transaction.get(listingRef)
                val sourceItem = transaction.get(sourceItemRef)
                val destinationItem = transaction.get(destinationItemRef)
                val sourceBatch = transaction.get(sourceBatchRef)
                val destinationBatch = transaction.get(destinationBatchRef)
                if (!listing.exists() || !sourceItem.exists() || !destinationItem.exists() || !sourceBatch.exists()) return@runTransaction false

                val storedQuantity = listing.getLong("quantity") ?: 0L
                val listedAt = listing.getLong("listedAt") ?: 0L
                val durationDays = listing.getLong("rescueDurationDays") ?: 0L
                val expired = (listing.getLong("expiryDate") ?: 0L) <= now || storedQuantity <= 0L ||
                    durationDays <= 0L || (listedAt > 0L && now >= listedAt + durationDays * RESCUE_MILLIS_PER_DAY)
                val sourceStock = sourceItem.getLong("stockQuantity") ?: 0L
                val sourceBatchStock = sourceBatch.getLong("stockQuantity") ?: 0L
                val destinationStock = destinationItem.getLong("stockQuantity") ?: 0L

                if ((listing.getString("status") ?: "") != "Accepted" ||
                    listing.getString("claimantUid") != claimantUid ||
                    listing.getString("claimantBranchId") != claimantBranchId ||
                    claimantBranchId != destinationBranchId ||
                    listing.getString("branchId") != sourceBranchId ||
                    listing.getString("inventoryBatchGlobalId") != sourceBatchGlobalId ||
                    storedQuantity != quantity.toLong() || expired ||
                    sourceItem.getString("branchId") != sourceBranchId ||
                    sourceItem.getLong("id") != sourceInventoryItemId.toLong() ||
                    sourceItem.getString("globalId") != listing.getString("inventoryItemGlobalId") ||
                    sourceStock < quantity.toLong() ||
                    sourceBatch.getString("branchId") != sourceBranchId ||
                    sourceBatch.getString("globalId") != sourceBatchGlobalId ||
                    sourceBatch.getString("batchNumber") != listing.getString("batchNumber") ||
                    sourceBatch.getLong("expiryDate") != listing.getLong("expiryDate") ||
                    sourceBatch.getString("status") != "ACTIVE" ||
                    sourceBatchStock < quantity.toLong() ||
                    destinationItem.getString("branchId") != destinationBranchId ||
                    destinationItem.getLong("id") != destinationInventoryItemId.toLong() ||
                    destinationItem.getString("globalId") != listing.getString("inventoryItemGlobalId") ||
                    (destinationBatch.exists() && (
                        destinationBatch.getString("globalId") != sourceBatchGlobalId ||
                        destinationBatch.getLong("inventoryItemId") != destinationInventoryItemId.toLong() ||
                        destinationBatch.getString("batchNumber") != listing.getString("batchNumber") ||
                        destinationBatch.getLong("expiryDate") != listing.getLong("expiryDate") ||
                        (destinationBatch.getLong("stockQuantity") ?: 0L) != 0L
                    ))
                ) return@runTransaction false

                transaction.update(sourceItemRef, mapOf(
                    "stockQuantity" to sourceStock - quantity, "lastUpdated" to now,
                    "rescueHandoffTransferId" to transferId, "rescueHandoffListingId" to listingId,
                    "rescueHandoffSourceBatchGlobalId" to sourceBatchGlobalId
                ))
                transaction.update(sourceBatchRef, mapOf(
                    "stockQuantity" to sourceBatchStock - quantity,
                    "status" to if (sourceBatchStock - quantity == 0L) "DEPLETED" else (sourceBatch.getString("status") ?: "ACTIVE"),
                    "version" to ((sourceBatch.getLong("version") ?: 0L) + 1L), "updatedAt" to now,
                    "rescueHandoffTransferId" to transferId, "rescueHandoffListingId" to listingId
                ))
                transaction.update(destinationItemRef, mapOf(
                    "stockQuantity" to destinationStock + quantity,
                    "lastUpdated" to now,
                    "rescueHandoffTransferId" to transferId,
                    "rescueHandoffListingId" to listingId,
                    "rescueHandoffSourceBatchGlobalId" to sourceBatchGlobalId
                ))

                val destinationBatchData = mapOf<String, Any>(
                    "entityType" to "INVENTORY_BATCH", "inventoryItemId" to destinationInventoryItemId,
                    "batchNumber" to (sourceBatch.getString("batchNumber") ?: ""), "stockQuantity" to quantity,
                    "expiryDate" to (listing.getLong("expiryDate") ?: 0L),
                    "price" to (listing.getDouble("sellingPrice") ?: 0.0),
                    "costPrice" to (sourceBatch.getDouble("costPrice") ?: 0.0), "receivedAt" to now,
                    "branchId" to destinationBranchId, "version" to 1L, "updatedAt" to now,
                    "originatingUserUid" to claimantUid, "globalId" to sourceBatchGlobalId, "status" to "ACTIVE",
                    "rescueHandoffTransferId" to transferId, "rescueHandoffListingId" to listingId
                )
                if (destinationBatch.exists()) {
                    transaction.update(destinationBatchRef, destinationBatchData)
                } else transaction.set(destinationBatchRef, destinationBatchData)

                transaction.update(listingRef, mapOf(
                    "status" to "In custody", "handoffTransferId" to transferId, "handoffAt" to now,
                    "handoffSourceBranchId" to sourceBranchId, "handoffDestinationBranchId" to destinationBranchId
                ))
                transaction.set(eventRef, mapOf(
                    "transferId" to transferId, "listingId" to listingId, "claimantUid" to claimantUid,
                    "sourceBranchId" to sourceBranchId, "destinationBranchId" to destinationBranchId,
                    "sourceInventoryItemId" to sourceInventoryItemId,
                    "destinationInventoryItemId" to destinationInventoryItemId,
                    "sourceBatchGlobalId" to sourceBatchGlobalId, "quantity" to quantity, "createdAt" to now
                ))
                true
            }.await()
            Result.success(success)
        } catch (e: Exception) { Result.failure(e) }
    }

    override suspend fun updateStaffCredentials(
        staffUid: String,
        staffEmail: String?,
        newRole: String,
        isApproved: Boolean
    ): Result<Unit> {
        return updateStaffCredentials(staffUid, staffEmail, newRole, isApproved, null)
    }

    override suspend fun updateStaffCredentials(
        staffUid: String,
        staffEmail: String?,
        newRole: String,
        isApproved: Boolean,
        branchId: String?
    ): Result<Unit> {
        val validRoles = setOf("Branch Manager", "Pharmacist", "Intern Pharmacist", "Technician", "Cashier")
        if (newRole !in validRoles) {
            return Result.failure(IllegalArgumentException("Invalid staff role: $newRole"))
        }
        if (staffUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Staff identity required."))
        }

        return try {
            val userRef = firestore.collection("registered_pharmacists").document(staffUid)
            val userDoc = userRef.get().await()
            val currentData = userDoc.data ?: emptyMap<String, Any>()
            val currentBranch = (currentData["activeBranchId"] as? String)
                ?: (currentData["branchId"] as? String)

            fun isPlaceholderName(value: String?): Boolean =
                value.isNullOrBlank() ||
                    value.equals("Staff Pharmacist", ignoreCase = true) ||
                    value.equals("Staff Member", ignoreCase = true) ||
                    value.equals("Operational Pharmacist", ignoreCase = true) ||
                    value.equals("Branch Manager", ignoreCase = true)

            if (!branchId.isNullOrBlank()) {
                val accessRef = userRef.collection("branch_access").document(branchId)
                val existingAccess = accessRef.get().await()
                val accessData = existingAccess.data ?: emptyMap<String, Any>()
                val accessName = accessData["displayName"] as? String
                val profileName = currentData["displayName"] as? String
                val resolvedDisplayName = when {
                    !isPlaceholderName(accessName) -> accessName!!
                    !isPlaceholderName(profileName) -> profileName!!
                    !staffEmail.isNullOrBlank() -> staffEmail.substringBefore("@")
                        .replace('.', ' ').replace('_', ' ').replace('-', ' ').trim()
                    else -> "Staff Member"
                }
                val batch = firestore.batch()

                batch.set(
                    accessRef,
                    mapOf(
                        "role" to newRole,
                        "isApproved" to isApproved,
                        "requestStatus" to if (isApproved) "APPROVED" else "PENDING",
                        "grantedBy" to if (isApproved) (auth.currentUser?.uid ?: "") else null,
                        "approvedAt" to if (isApproved) System.currentTimeMillis() else null
                    ),
                    com.google.firebase.firestore.SetOptions.merge()
                )

                // Pending request -> authoritative membership. Both writes are committed
                // together so approval cannot leave branch_access and the root profile split.
                if (isApproved && currentBranch.isNullOrBlank()) {
                    val branchDoc = firestore.collection("branches").document(branchId).get().await()
                    val branchName = branchDoc.getString("name").orEmpty()
                    if (branchName.isBlank()) {
                        return Result.failure(IllegalStateException("Target branch has no valid registered name."))
                    }
                    batch.set(
                        userRef,
                        mapOf(
                            "uid" to staffUid,
                            "email" to (currentData["email"] ?: staffEmail.orEmpty()),
                            "displayName" to resolvedDisplayName,
                            "phoneNumber" to (currentData["phoneNumber"] ?: ""),
                            "branchId" to branchId,
                            "branchName" to branchName,
                            "activeBranchId" to branchId,
                            "activeBranchName" to branchName,
                            "role" to newRole,
                            "isApproved" to true
                        ),
                        com.google.firebase.firestore.SetOptions.merge()
                    )
                } else if (currentBranch == branchId) {
                    batch.set(
                        userRef,
                        mapOf(
                            "role" to newRole,
                            "isApproved" to isApproved
                        ),
                        com.google.firebase.firestore.SetOptions.merge()
                    )
                }

                batch.commit().await()
            } else {
                userRef.set(
                    mapOf(
                        "role" to newRole,
                        "isApproved" to isApproved
                    ),
                    com.google.firebase.firestore.SetOptions.merge()
                ).await()
            }

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }


    override suspend fun joinBranch(
        uid: String,
        email: String,
        displayName: String,
        phoneNumber: String,
        branchCode: String,
        deviceId: String,
        deviceModel: String,
        requestedRole: String
    ): Result<Pair<String, String>> =
        joinBranchWithOutcome(
            uid = uid,
            email = email,
            displayName = displayName,
            phoneNumber = phoneNumber,
            branchCode = branchCode,
            deviceId = deviceId,
            deviceModel = deviceModel,
            requestedRole = requestedRole
        ).map { outcome -> outcome.branchName to outcome.role }

    override suspend fun joinBranchWithOutcome(
        uid: String,
        email: String,
        displayName: String,
        phoneNumber: String,
        branchCode: String,
        deviceId: String,
        deviceModel: String,
        requestedRole: String
    ): Result<BranchJoinOutcome> {
        val cleanCode = branchCode.trim().uppercase()
        if (cleanCode.isBlank() || !cleanCode.matches(Regex("^[A-Za-z0-9_-]{3,32}$"))) {
            return Result.failure(IllegalArgumentException("Invalid branch enrollment code format."))
        }
        if (uid.isBlank()) {
            return Result.failure(IllegalArgumentException("User identity required to join branch."))
        }
        var failedOperation = "reading the branch record"
        return try {
            val branchDoc = firestore.collection("branches").document(cleanCode).get().await()
            if (!branchDoc.exists()) {
                return Result.failure(IllegalArgumentException("Branch with Code '$cleanCode' does not exist."))
            }
            val isActive = branchDoc.getBoolean("isActive") ?: true
            val isDeactivated = branchDoc.getBoolean("isDeactivated") ?: false
            if (!isActive || isDeactivated) {
                return Result.failure(IllegalStateException("Branch '$cleanCode' is deactivated and cannot accept new enrollments."))
            }
            val branchName = branchDoc.getString("name")
            if (branchName.isNullOrBlank()) {
                return Result.failure(IllegalStateException("Branch with Code '$cleanCode' exists but has no valid registered branch name."))
            }

            failedOperation = "reading the new user's pharmacist profile"
            val pharmacistDoc = firestore.collection("registered_pharmacists").document(uid).get().await()
            val existingData = if (pharmacistDoc.exists()) pharmacistDoc.data ?: emptyMap() else emptyMap()
            val existingBranchId = existingData["branchId"] as? String

            val finalRole = when (requestedRole.trim()) {
                "Intern Pharmacist" -> "Intern Pharmacist"
                "Technician", "Pharmacy Technician" -> "Technician"
                "Cashier" -> "Cashier"
                else -> "Pharmacist"
            }

            val accessRef = firestore.collection("registered_pharmacists").document(uid)
                .collection("branch_access").document(cleanCode)
            failedOperation = "checking existing branch membership"
            val existingAccessDoc = accessRef.get().await()

            // Never overwrite an authoritative approved membership with a pending request.
            // This also covers the legacy/desynchronised case where the root pharmacist
            // profile no longer carries branchId but branch_access still grants access.
            if (existingAccessDoc.exists()) {
                val accessData = existingAccessDoc.data ?: emptyMap()
                val accessApproved = accessData["isApproved"] as? Boolean ?: false
                val accessStatus = accessData["requestStatus"] as? String
                val accessRole = accessData["role"] as? String ?: "Pharmacist"

                if (accessApproved) {
                    return Result.success(
                        BranchJoinOutcome(branchName, accessRole, BranchJoinStatus.ALREADY_MEMBER)
                    )
                }

                if (accessStatus == "PENDING" || accessData.containsKey("isApproved")) {
                    return Result.success(
                        BranchJoinOutcome(branchName, accessRole, BranchJoinStatus.REQUEST_ALREADY_PENDING)
                    )
                }
            }

            val requestData = hashMapOf<String, Any?>(
                "branchId" to cleanCode,
                "uid" to uid,
                "email" to email,
                "displayName" to displayName.ifBlank { email.substringBefore("@") },
                "phoneNumber" to phoneNumber,
                "role" to finalRole,
                "isApproved" to false,
                "isPrimary" to existingBranchId.isNullOrBlank(),
                "grantedAt" to System.currentTimeMillis(),
                "grantedBy" to null,
                "requestedAt" to System.currentTimeMillis(),
                "requestStatus" to "PENDING",
                "deviceId" to deviceId,
                "deviceModel" to deviceModel
            )

            failedOperation = "creating the pending branch-access request"
            accessRef.set(
                requestData,
                com.google.firebase.firestore.SetOptions.merge()
            ).await()

            Result.success(
                BranchJoinOutcome(branchName, finalRole, BranchJoinStatus.REQUEST_SUBMITTED)
            )
        } catch (e: Exception) {
            val detail = e.localizedMessage ?: e.javaClass.simpleName
            Result.failure(
                IllegalStateException(
                    "Branch join failed while $failedOperation: $detail",
                    e
                )
            )
        }
    }

    override suspend fun registerBranch(
        uid: String,
        email: String,
        displayName: String,
        phoneNumber: String,
        name: String,
        lga: String,
        state: String,
        deviceId: String,
        deviceModel: String
    ): Result<String> = registerBranch(uid, email, displayName, phoneNumber, name, lga, state, deviceId, deviceModel, null)

    override suspend fun registerBranch(
        uid: String,
        email: String,
        displayName: String,
        phoneNumber: String,
        name: String,
        lga: String,
        state: String,
        deviceId: String,
        deviceModel: String,
        branchCode: String?
    ): Result<String> {
        val cleanName = name.trim()
        val cleanLga = lga.trim()
        val cleanState = state.trim()
        if (uid.isBlank() || cleanName.isBlank() || cleanLga.isBlank() || cleanState.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch registration requires non-empty UID, name, LGA, and State."))
        }
        return try {
            val finalBranchCode = if (!branchCode.isNullOrBlank()) {
                branchCode.trim().uppercase()
            } else {
                "CF-" + (100000..999999).random().toString()
            }

            val branchRef = firestore.collection("branches").document(finalBranchCode)
            val existingBranchDoc = branchRef.get().await()
            if (existingBranchDoc.exists()) {
                val creator = existingBranchDoc.getString("createdBy")
                if (creator != null && creator != uid) {
                    return Result.failure(IllegalStateException("Branch code '$finalBranchCode' already registered by another user."))
                }
            }

            val existingPharmacyId = existingBranchDoc.getString("pharmacyId")?.trim().orEmpty()
            val pharmacyRef = if (existingPharmacyId.isNotBlank()) {
                firestore.collection("pharmacies").document(existingPharmacyId)
            } else {
                firestore.collection("pharmacies").document()
            }
            val existingPharmacy = pharmacyRef.get().await()
            if (existingPharmacyId.isNotBlank() &&
                (!existingPharmacy.exists() || existingPharmacy.getString("ownerUid") != uid ||
                    existingPharmacy.getString("status") != "active")
            ) {
                return Result.failure(IllegalStateException("The branch is linked to a pharmacy workspace that this account cannot administer."))
            }
            val pharmacyId = pharmacyRef.id
            val now = System.currentTimeMillis()
            val pharmacyMap = buildInitialPharmacyMap(
                pharmacyId = pharmacyId,
                cleanName = cleanName,
                ownerUid = uid,
                createdAt = now
            )

            val branchMap = buildInitialBranchMap(
                finalBranchCode = finalBranchCode,
                pharmacyId = pharmacyId,
                cleanName = cleanName,
                cleanLga = cleanLga,
                cleanState = cleanState,
                uid = uid,
                displayName = displayName,
                email = email
            )

            val pharmacistDoc = firestore.collection("registered_pharmacists").document(uid).get().await()
            val existingData = if (pharmacistDoc.exists()) pharmacistDoc.data ?: mapOf() else mapOf()

            val existingBranchId = existingData["branchId"] as? String
            val existingBranchName = existingData["branchName"] as? String
            val existingRole = existingData["role"] as? String

            val updateMap = hashMapOf<String, Any>()
            updateMap.putAll(existingData)
            updateMap["uid"] = uid
            updateMap["email"] = email
            if (updateMap["displayName"] == null || (updateMap["displayName"] as? String).isNullOrBlank()) {
                updateMap["displayName"] = displayName.ifBlank { email.substringBefore("@") }
            }
            updateMap["deviceId"] = deviceId
            updateMap["deviceModel"] = deviceModel

            // Preserve primary branch if user already belongs to one
            if (!existingBranchId.isNullOrBlank()) {
                updateMap["branchId"] = existingBranchId
                updateMap["branchName"] = existingBranchName ?: ""
                if (existingRole != null) {
                    updateMap["role"] = existingRole
                }
            } else {
                updateMap["branchId"] = finalBranchCode
                updateMap["branchName"] = cleanName
                updateMap["role"] = "Branch Manager"
            }

            // Explicit active branch switch to newly created branch
            updateMap["activeBranchId"] = finalBranchCode
            updateMap["activeBranchName"] = cleanName
            updateMap["isApproved"] = true
            if (updateMap["phoneNumber"] == null || (updateMap["phoneNumber"] as? String).isNullOrBlank()) {
                updateMap["phoneNumber"] = phoneNumber.ifBlank { "+2348000000000" }
            }
            if (updateMap["registeredAt"] == null) {
                updateMap["registeredAt"] = System.currentTimeMillis()
            }
            updateMap["lastLoginAt"] = System.currentTimeMillis()

            // System administrator authority is controlled only by the explicit
            // privileged authority operation. Branch registration must not replay
            // a stale copy of this flag from a previously-read profile.
            updateMap.remove("isSystemAdmin")

            val batch = firestore.batch()
            if (!existingPharmacy.exists()) {
                batch.set(pharmacyRef, pharmacyMap)
            }
            batch.set(branchRef, branchMap, com.google.firebase.firestore.SetOptions.merge())

            // 1. Preserve legacy single branch membership remotely if present
            if (!existingBranchId.isNullOrBlank() && existingBranchId != finalBranchCode) {
                val legacyAccessRef = firestore.collection("registered_pharmacists").document(uid)
                    .collection("branch_access").document(existingBranchId)
                val legacyAccessData = hashMapOf<String, Any?>(
                    "branchId" to existingBranchId,
                    "uid" to uid,
                    "email" to email,
                    "displayName" to (updateMap["displayName"] ?: displayName),
                    "phoneNumber" to (updateMap["phoneNumber"] ?: phoneNumber),
                    "role" to (existingRole ?: "Pharmacist"),
                    "isApproved" to (existingData["isApproved"] ?: true),
                    "isPrimary" to true,
                    "grantedAt" to (existingData["registeredAt"] as? Long ?: System.currentTimeMillis()),
                    "grantedBy" to uid,
                    "deviceModel" to deviceModel
                )
                batch.set(legacyAccessRef, legacyAccessData, com.google.firebase.firestore.SetOptions.merge())
            }

            // 2. Establish newly created branch membership remotely as Branch Manager
            val newAccessRef = firestore.collection("registered_pharmacists").document(uid)
                .collection("branch_access").document(finalBranchCode)
            val newAccessData = hashMapOf<String, Any?>(
                "branchId" to finalBranchCode,
                "uid" to uid,
                "email" to email,
                "displayName" to (updateMap["displayName"] ?: displayName),
                "phoneNumber" to (updateMap["phoneNumber"] ?: phoneNumber),
                "role" to "Branch Manager",
                "isApproved" to true,
                "isPrimary" to (existingBranchId.isNullOrBlank() || existingBranchId == finalBranchCode),
                "grantedAt" to System.currentTimeMillis(),
                "grantedBy" to uid,
                "deviceModel" to deviceModel
            )
            batch.set(newAccessRef, newAccessData, com.google.firebase.firestore.SetOptions.merge())

            // 3. Update root profile without replacing unrelated fields.
            // Merge prevents an older client snapshot from deleting isSystemAdmin;
            // the flag is deliberately omitted from this registration operation.
            val userRef = firestore.collection("registered_pharmacists").document(uid)
            batch.set(userRef, updateMap, com.google.firebase.firestore.SetOptions.merge())

            batch.commit().await()
            Result.success(finalBranchCode)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun deleteBranch(branchId: String): Result<Unit> {
        if (branchId.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch ID cannot be blank."))
        }
        return try {
            val batch = firestore.batch()
            val branchRef = firestore.collection("branches").document(branchId)
            batch.delete(branchRef)

            val staff = firestore.collection("registered_pharmacists").whereEqualTo("branchId", branchId).get().await()
            for (doc in staff.documents) {
                val accessRef = doc.reference.collection("branch_access").document(branchId)
                batch.delete(accessRef)

                val accessSnap = doc.reference.collection("branch_access").get().await()
                val remainingDocs = accessSnap.documents.filter { it.id != branchId }

                if (remainingDocs.isNotEmpty()) {
                    val nextBranch = remainingDocs.first()
                    val nextBranchId = nextBranch.id
                    val nextBranchName = (nextBranch.data?.get("branchName") as? String) ?: ""
                    val nextRole = (nextBranch.data?.get("role") as? String) ?: "Pharmacist"
                    batch.update(doc.reference, mapOf(
                        "branchId" to nextBranchId,
                        "branchName" to nextBranchName,
                        "activeBranchId" to nextBranchId,
                        "activeBranchName" to nextBranchName,
                        "role" to nextRole
                    ))
                } else {
                    batch.update(doc.reference, mapOf(
                        "branchId" to "",
                        "branchName" to "",
                        "activeBranchId" to "",
                        "activeBranchName" to ""
                    ))
                }
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun deleteDeviceNode(nodeId: String): Result<Unit> {
        val cleanId = nodeId.trim()
        if (cleanId.isBlank()) {
            return Result.failure(IllegalArgumentException("Device node ID cannot be blank."))
        }
        return try {
            firestore.collection("device_configs").document(cleanId).delete().await()
            firestore.collection("devices").document(cleanId).delete().await()
            val batch = firestore.batch()
            val directRef = firestore.collection("registered_pharmacists").document(cleanId)
            batch.update(directRef, mapOf("deviceId" to "", "deviceModel" to ""))
            val queried = firestore.collection("registered_pharmacists").whereEqualTo("deviceId", cleanId).get().await()
            for (doc in queried.documents) {
                batch.update(doc.reference, mapOf("deviceId" to "", "deviceModel" to ""))
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun appointManager(
        branchId: String,
        branchName: String,
        pharmacistUid: String,
        pharmacistName: String,
        pharmacistEmail: String
    ): Result<Unit> {
        if (branchId.isBlank() || pharmacistUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch ID and Pharmacist UID cannot be blank."))
        }
        return try {
            val batch = firestore.batch()

            // 1. Update target pharmacist root doc
            val pharmacistRef = firestore.collection("registered_pharmacists").document(pharmacistUid)
            batch.set(pharmacistRef, mapOf(
                "role" to "Branch Manager",
                "isApproved" to true
            ), com.google.firebase.firestore.SetOptions.merge())

            // 2. Update target pharmacist branch_access
            val accessRef = firestore.collection("registered_pharmacists").document(pharmacistUid)
                .collection("branch_access").document(branchId)
            batch.set(accessRef, mapOf(
                "branchId" to branchId,
                "uid" to pharmacistUid,
                "role" to "Branch Manager",
                "isApproved" to true,
                "grantedAt" to System.currentTimeMillis()
            ), com.google.firebase.firestore.SetOptions.merge())

            // 3. Update branch manager info
            val branchRef = firestore.collection("branches").document(branchId)
            batch.update(branchRef, mapOf(
                "managerId" to pharmacistUid,
                "managerName" to pharmacistName,
                "managerEmail" to pharmacistEmail,
                "updatedAt" to System.currentTimeMillis()
            ))

            batch.commit().await()

            // 4. Demote previous managers for this branch
            val otherManagers = firestore.collection("registered_pharmacists")
                .whereEqualTo("branchId", branchId)
                .whereEqualTo("role", "Branch Manager")
                .get().await()

            val demoteBatch = firestore.batch()
            var count = 0
            for (doc in otherManagers.documents) {
                if (doc.id != pharmacistUid) {
                    demoteBatch.update(doc.reference, mapOf("role" to "Pharmacist"))
                    val otherAccessRef = doc.reference.collection("branch_access").document(branchId)
                    demoteBatch.set(otherAccessRef, mapOf("role" to "Pharmacist"), com.google.firebase.firestore.SetOptions.merge())
                    count++
                }
            }
            if (count > 0) {
                demoteBatch.commit().await()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun switchActiveBranch(uid: String, branchId: String, branchName: String): Result<Unit> {
        return try {
            if (uid.isNotBlank() && branchId.isNotBlank()) {
                firestore.collection("registered_pharmacists").document(uid)
                    // Switching branches is not a login event. Keep lastLoginAt stable
                    // so branch selection does not generate misleading profile updates.
                    .update(mapOf(
                        "activeBranchId" to branchId,
                        "activeBranchName" to branchName
                    )).await()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun updateBranchDetails(branchId: String, newName: String, newLga: String, newState: String): Result<Unit> {
        if (branchId.isBlank() || newName.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch ID and name cannot be blank."))
        }
        return try {
            val branchRef = firestore.collection("branches").document(branchId)
            firestore.runTransaction { transaction ->
                val snapshot = transaction.get(branchRef)
                if (!snapshot.exists()) {
                    throw NoSuchElementException("Branch not found")
                }
                val docId = snapshot.getString("id") ?: snapshot.id
                if (docId != branchId) {
                    throw IllegalStateException("Branch ID mismatch")
                }
                transaction.update(branchRef, mapOf(
                    "name" to newName.trim(),
                    "city" to newLga.trim(),
                    "lga" to newLga.trim(),
                    "state" to newState.trim(),
                    "updatedAt" to System.currentTimeMillis()
                ))
            }.await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun updateBranchFeatures(branchId: String, features: Map<String, Boolean>): Result<Unit> {
        if (branchId.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch ID cannot be blank."))
        }
        return try {
            val branchRef = firestore.collection("branches").document(branchId)
            firestore.runTransaction { transaction ->
                val snapshot = transaction.get(branchRef)
                if (!snapshot.exists()) {
                    throw NoSuchElementException("Branch not found")
                }
                val updateMap = features.mapValues { it.value as Any }.toMutableMap()
                updateMap["updatedAt"] = System.currentTimeMillis()
                transaction.update(branchRef, updateMap)
            }.await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun deletePharmacist(pharmacistUid: String, branchId: String?, role: String?): Result<Unit> {
        return try {
            val batch = firestore.batch()
            if (!branchId.isNullOrBlank()) {
                val userDevices = firestore.collection("devices")
                    .whereEqualTo("currentUid", pharmacistUid)
                    .whereEqualTo("currentBranchId", branchId)
                    .get().await()
                for (devDoc in userDevices.documents) {
                    batch.update(devDoc.reference, mapOf(
                        "currentUid" to null,
                        "currentRole" to null,
                        "currentBranchId" to null,
                        "isActive" to false,
                        "updatedAt" to System.currentTimeMillis()
                    ))
                }

                val accessRef = firestore.collection("registered_pharmacists").document(pharmacistUid)
                    .collection("branch_access").document(branchId)
                batch.delete(accessRef)

                val accessSnap = firestore.collection("registered_pharmacists").document(pharmacistUid)
                    .collection("branch_access").get().await()
                val remainingDocs = accessSnap.documents.filter { it.id != branchId }

                if (remainingDocs.isEmpty()) {
                    val docRef = firestore.collection("registered_pharmacists").document(pharmacistUid)
                    batch.delete(docRef)
                } else {
                    val nextBranch = remainingDocs.first()
                    val nextBranchId = nextBranch.id
                    val nextBranchName = (nextBranch.data?.get("branchName") as? String) ?: ""
                    val nextRole = (nextBranch.data?.get("role") as? String) ?: "Pharmacist"
                    val docRef = firestore.collection("registered_pharmacists").document(pharmacistUid)
                    batch.update(docRef, mapOf(
                        "branchId" to nextBranchId,
                        "activeBranchId" to nextBranchId,
                        "branchName" to nextBranchName,
                        "role" to nextRole
                    ))
                }
            } else {
                val docRef = firestore.collection("registered_pharmacists").document(pharmacistUid)
                batch.delete(docRef)
            }
            if (!branchId.isNullOrBlank() && role == "Branch Manager") {
                val branchRef = firestore.collection("branches").document(branchId)
                batch.update(branchRef, mapOf(
                    "managerId" to "",
                    "managerName" to "",
                    "managerEmail" to ""
                ))
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun updateNodeStatus(
        nodeId: String,
        isSuspended: Boolean,
        reason: String
    ): Result<Unit> {
        if (nodeId.isBlank()) {
            return Result.failure(IllegalArgumentException("Node ID cannot be blank."))
        }
        return try {
            val batch = firestore.batch()
            val updateData = mapOf(
                "isSuspended" to isSuspended,
                "statusReason" to reason,
                "statusLastUpdated" to System.currentTimeMillis()
            )
            val deviceRef = firestore.collection("device_configs").document(nodeId)
            batch.set(deviceRef, updateData, com.google.firebase.firestore.SetOptions.merge())

            val pharmacistRef = firestore.collection("registered_pharmacists").document(nodeId)
            batch.set(pharmacistRef, mapOf("isSuspended" to isSuspended), com.google.firebase.firestore.SetOptions.merge())

            batch.commit().await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun toggleCarefluxAi(
        nodeId: String,
        isAiEnabled: Boolean
    ): Result<Unit> {
        if (nodeId.isBlank()) {
            return Result.failure(IllegalArgumentException("Node ID cannot be blank."))
        }
        return try {
            val batch = firestore.batch()
            val devRef = firestore.collection("device_configs").document(nodeId)
            batch.set(devRef, mapOf("carefluxAiEnabled" to isAiEnabled), com.google.firebase.firestore.SetOptions.merge())

            val pharmRef = firestore.collection("registered_pharmacists").document(nodeId)
            batch.set(pharmRef, mapOf("carefluxAiEnabled" to isAiEnabled), com.google.firebase.firestore.SetOptions.merge())

            val pharmacistDocsSnapshot = firestore.collection("registered_pharmacists").whereEqualTo("deviceId", nodeId).get().await()
            for (doc in pharmacistDocsSnapshot.documents) {
                val pId = doc.id
                if (pId.isNotBlank() && pId != nodeId) {
                    val linkedRef = firestore.collection("registered_pharmacists").document(pId)
                    batch.set(linkedRef, mapOf("carefluxAiEnabled" to isAiEnabled), com.google.firebase.firestore.SetOptions.merge())
                }
            }

            batch.commit().await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getDocument(collection: String, documentId: String): Result<Map<String, Any>?> {
        return try {
            val doc = firestore.collection(collection).document(documentId).get().await()
            if (doc.exists()) {
                val data = doc.data?.toMutableMap() ?: mutableMapOf()
                data["id"] = doc.id
                Result.success(data)
            } else {
                Result.success(null)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getDocumentsWhereEquals(collection: String, field: String, value: Any): Result<List<Map<String, Any>>> {
        return try {
            val qSnap = firestore.collection(collection).whereEqualTo(field, value).get().await()
            val list = qSnap.documents.map { doc ->
                val data = doc.data?.toMutableMap() ?: mutableMapOf()
                data["id"] = doc.id
                data
            }
            Result.success(list)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    override suspend fun getDocumentsWhereEqualsPreservingPayloadId(
        collection: String,
        field: String,
        value: Any
    ): Result<List<Map<String, Any>>> {
        return try {
            val qSnap = firestore.collection(collection).whereEqualTo(field, value).get().await()
            val list = qSnap.documents.map { doc ->
                val data = doc.data?.toMutableMap() ?: mutableMapOf()
                data["firestoreDocumentId"] = doc.id
                data
            }
            Result.success(list)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getAllDocuments(collection: String): Result<List<Map<String, Any>>> {
        return try {
            val qSnap = firestore.collection(collection).get().await()
            val list = qSnap.documents.map { doc ->
                val data = doc.data?.toMutableMap() ?: mutableMapOf()
                data["id"] = doc.id
                data
            }
            Result.success(list)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun publishRescueListingAtomically(
        reservationId: String, listingId: String, batchGlobalId: String, ownerUid: String, branchId: String,
        listingData: Map<String, Any?>, now: Long
    ): Result<Unit> {
        if (reservationId.isBlank() || listingId.isBlank() || batchGlobalId.isBlank() || ownerUid.isBlank() || branchId.isBlank() ||
            auth.currentUser?.uid != ownerUid || listingData["inventoryBatchGlobalId"] != batchGlobalId ||
            listingData["ownerUid"] != ownerUid || listingData["branchId"] != branchId
        ) return Result.failure(IllegalArgumentException("Complete, authenticated rescue publication identity is required."))
        return try {
            val reservationRef = firestore.collection("rescue_batch_reservations").document(reservationId)
            val listingRef = firestore.collection("expiry_rescue_listings").document(listingId)
            // Queries are not supported inside Android Firestore transactions. Check legacy
            // listings before the transaction; new clients are forced by Security Rules to
            // create the deterministic reservation in the same transaction as their listing.
            val existingOffers = firestore.collection("expiry_rescue_listings")
                .whereEqualTo("inventoryBatchGlobalId", batchGlobalId)
                .get().await()
            if (existingOffers.documents.any { it.id != listingId && it.getString("status").orEmpty() in listOf("Available", "Accepted", "In custody") }) {
                throw IllegalStateException("This physical batch already has an active rescue offer.")
            }
            firestore.runTransaction { transaction ->
                val reservation = transaction.get(reservationRef)
                if (reservation.exists()) {
                    val priorListingId = reservation.getString("listingId").orEmpty()
                    if (priorListingId.isBlank()) throw IllegalStateException("The physical batch has an invalid rescue reservation.")
                    val priorListing = transaction.get(firestore.collection("expiry_rescue_listings").document(priorListingId))
                    if (priorListing.getString("status").orEmpty() in listOf("Available", "Accepted", "In custody"))
                        throw IllegalStateException("This physical batch already has an active rescue offer.")
                }
                transaction.set(listingRef, listingData)
                transaction.set(reservationRef, mapOf("batchGlobalId" to batchGlobalId, "listingId" to listingId, "ownerUid" to ownerUid, "branchId" to branchId, "status" to "active", "updatedAt" to now))
                Unit
            }.await()
            Result.success(Unit)
        } catch (e: Exception) { Result.failure(e) }
    }
    override suspend fun upsertDocument(collection: String, documentId: String, data: Map<String, Any?>): Result<Unit> {
        return try {
            firestore.collection(collection).document(documentId).set(data).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun updateDocumentFields(
        collection: String,
        documentId: String,
        fields: Map<String, Any?>
    ): Result<Unit> {
        if (documentId.isBlank() || fields.isEmpty()) {
            return Result.failure(IllegalArgumentException("Document ID and at least one field are required."))
        }
        return try {
            firestore.collection(collection).document(documentId).update(fields).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun claimOperationTask(
        branchId: String,
        taskGlobalId: String,
        claimantUid: String,
        claimantName: String,
        updatedDescription: String?
    ): Result<Boolean> {
        if (branchId.isBlank() || taskGlobalId.isBlank() || claimantUid.isBlank() || claimantName.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch, task, claimant UID and claimant name are required."))
        }
        if (auth.currentUser?.uid != claimantUid) {
            return Result.failure(IllegalArgumentException("Task claim actor must be the authenticated user."))
        }
        return try {
            val activeBranchId = getPharmacistActiveBranchId(claimantUid)
            if (activeBranchId != branchId) {
                throw SecurityException("Task claim is not authorised for the active branch.")
            }
            val taskRef = firestore.collection("branch_operation_tasks")
                .document("${branchId}_${taskGlobalId}")
            val claimed = firestore.runTransaction { transaction ->
                val snapshot = transaction.get(taskRef)
                if (!snapshot.exists()) return@runTransaction false

                val storedBranchId = snapshot.getString("branchId").orEmpty()
                val storedTaskGlobalId = snapshot.getString("taskGlobalId").orEmpty()
                if (storedBranchId != branchId || storedTaskGlobalId != taskGlobalId) {
                    throw SecurityException("Task stable identity or branch lineage mismatch.")
                }
                if (snapshot.getBoolean("isCompleted") == true ||
                    snapshot.getString("taskType") == "LEGACY_UNRESOLVED"
                ) return@runTransaction false

                val existingUid = snapshot.getString("assignedToUid").orEmpty().trim()
                if (existingUid == claimantUid) return@runTransaction true
                if (existingUid.isNotBlank()) return@runTransaction false

                // A display name without an authenticated UID is not a secure
                // assignment. Treat it as unclaimed so a staff member can adopt it.

                val updates = mutableMapOf<String, Any>(
                    "assignedToName" to claimantName,
                    "assignedToUid" to claimantUid
                )
                if (updatedDescription != null) updates["description"] = updatedDescription
                transaction.update(taskRef, updates)
                true
            }.await()
            Result.success(claimed)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun reassignOperationTask(
        branchId: String,
        taskGlobalId: String,
        actorUid: String,
        assigneeUid: String,
        assigneeName: String
    ): Result<Boolean> {
        if (branchId.isBlank() || taskGlobalId.isBlank() || actorUid.isBlank() ||
            assigneeUid.isBlank() || assigneeName.isBlank()
        ) return Result.failure(IllegalArgumentException("Complete task reassignment identity is required."))
        if (auth.currentUser?.uid != actorUid) {
            return Result.failure(SecurityException("Task reassignment actor must be the authenticated user."))
        }
        return try {
            if (getPharmacistActiveBranchId(actorUid) != branchId) {
                throw SecurityException("Reassignment actor is not authorised for the active branch.")
            }
            val targetBranchAccess = getUserBranchAccessRemote(assigneeUid).getOrElse { throw it }
            val targetHasBranchAccess = targetBranchAccess.any {
                it["branchId"] == branchId && it["isApproved"] == true
            } || getPharmacistActiveBranchId(assigneeUid) == branchId
            if (!targetHasBranchAccess) {
                throw SecurityException("Selected assignee is not authorised for this branch.")
            }

            val role = getPharmacistRole(actorUid).orEmpty()
            val isSystemAdmin = getPharmacistIsSystemAdmin(actorUid)
            val branch = firestore.collection("branches").document(branchId).get().await()
            val isBranchAuthority = branch.getString("managerId") == actorUid ||
                branch.getString("createdBy") == actorUid
            if (!isSystemAdmin && !role.equals("Branch Manager", ignoreCase = true) && !isBranchAuthority) {
                throw SecurityException("Branch manager authority is required to reassign operational tasks.")
            }

            val taskRef = firestore.collection("branch_operation_tasks")
                .document("${branchId}_${taskGlobalId}")
            val reassigned = firestore.runTransaction { transaction ->
                val snapshot = transaction.get(taskRef)
                if (!snapshot.exists()) return@runTransaction false
                if (snapshot.getString("branchId") != branchId ||
                    snapshot.getString("taskGlobalId") != taskGlobalId
                ) throw SecurityException("Task stable identity or branch lineage mismatch.")
                if (snapshot.getBoolean("isCompleted") == true ||
                    snapshot.getString("taskType") == "LEGACY_UNRESOLVED"
                ) return@runTransaction false
                if (snapshot.getString("assignedToUid").orEmpty() == assigneeUid) return@runTransaction true
                transaction.update(taskRef, mapOf(
                    "assignedToUid" to assigneeUid,
                    "assignedToName" to assigneeName
                ))
                true
            }.await()
            Result.success(reassigned)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun releaseOperationTask(
        branchId: String,
        taskGlobalId: String,
        actorUid: String
    ): Result<Boolean> {
        if (branchId.isBlank() || taskGlobalId.isBlank() || actorUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch, task and actor identity are required."))
        }
        if (auth.currentUser?.uid != actorUid) {
            return Result.failure(SecurityException("Task release actor must be the authenticated user."))
        }
        return try {
            if (getPharmacistActiveBranchId(actorUid) != branchId) {
                throw SecurityException("Task release is not authorised for the active branch.")
            }
            val taskRef = firestore.collection("branch_operation_tasks")
                .document("${branchId}_${taskGlobalId}")
            val released = firestore.runTransaction { transaction ->
                val snapshot = transaction.get(taskRef)
                if (!snapshot.exists()) return@runTransaction false
                if (snapshot.getString("branchId") != branchId ||
                    snapshot.getString("taskGlobalId") != taskGlobalId
                ) throw SecurityException("Task stable identity or branch lineage mismatch.")
                if (snapshot.getBoolean("isCompleted") == true ||
                    snapshot.getString("taskType") == "LEGACY_UNRESOLVED" ||
                    snapshot.getString("assignedToUid") != actorUid
                ) return@runTransaction false
                transaction.update(taskRef, mapOf(
                    "assignedToUid" to "",
                    "assignedToName" to ""
                ))
                true
            }.await()
            Result.success(released)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun upsertOperationTaskWithConflictCheck(
        branchId: String,
        taskGlobalId: String,
        data: Map<String, Any?>
    ): Result<Unit> {
        if (branchId.isBlank() || taskGlobalId.isBlank() ||
            data["branchId"] != branchId || data["taskGlobalId"] != taskGlobalId
        ) {
            return Result.failure(IllegalArgumentException("Task upsert identity and branch must match its payload."))
        }
        if (auth.currentUser?.uid.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Authenticated task sync actor is unavailable."))
        }
        return try {
            val taskRef = firestore.collection("branch_operation_tasks")
                .document("${branchId}_${taskGlobalId}")
            firestore.runTransaction { transaction ->
                val snapshot = transaction.get(taskRef)
                if (!snapshot.exists()) {
                    transaction.set(taskRef, data + ("remoteDocumentId" to taskRef.id))
                } else {
                    if (snapshot.getString("branchId") != branchId ||
                        snapshot.getString("taskGlobalId") != taskGlobalId
                    ) {
                        throw SecurityException("Remote task identity or branch lineage mismatch.")
                    }
                    // Merge partial metadata payloads into the remote task instead of
                    // replacing fields that older callers do not include.
                    val merged = mutableMapOf<String, Any?>()
                    snapshot.data?.let { merged.putAll(it) }
                    merged.putAll(data)
                    val remoteAssigneeUid = snapshot.getString("assignedToUid").orEmpty()
                    val incomingAssigneeUid = data["assignedToUid"] as? String ?: remoteAssigneeUid
                    val remoteAssigneeName = snapshot.getString("assignedToName").orEmpty()
                    val incomingAssigneeName = data["assignedToName"] as? String ?: remoteAssigneeName
                    // Assignment transitions are performed only by the explicit
                    // Firestore claim/reassign/release transactions. A generic metadata
                    // upsert must never overwrite a newer remote owner from a stale device.
                    if (remoteAssigneeUid != incomingAssigneeUid) {
                        merged["assignedToUid"] = remoteAssigneeUid
                        merged["assignedToName"] = remoteAssigneeName
                    } else if (incomingAssigneeName.isBlank() && remoteAssigneeName.isNotBlank()) {
                        merged["assignedToName"] = remoteAssigneeName
                    }
                    if (snapshot.getBoolean("isCompleted") == true && data["isCompleted"] != true) {
                        merged["isCompleted"] = true
                    }
                    if (snapshot.getBoolean("isApproved") == true && data["isApproved"] != true) {
                        merged["isApproved"] = true
                    }
                    transaction.set(taskRef, merged + ("remoteDocumentId" to taskRef.id))
                }
            }.await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun upsertRemoteDocumentsBatch(
        collection: String,
        documents: List<Pair<String, Map<String, Any?>>>
    ): Result<Unit> {
        if (documents.size > 400) {
            return Result.failure(IllegalArgumentException("A remote document batch cannot exceed 400 writes."))
        }
        if (documents.any { it.first.isBlank() }) {
            return Result.failure(IllegalArgumentException("Every remote document requires a non-empty ID."))
        }
        if (documents.isEmpty()) return Result.success(Unit)

        return try {
            val batch = firestore.batch()
            documents.forEach { (documentId, data) ->
                batch.set(firestore.collection(collection).document(documentId), data)
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun upsertSupplierDocument(
        documentId: String,
        data: Map<String, Any?>
    ): Result<Unit> {
        if (documentId.isBlank()) {
            return Result.failure(IllegalArgumentException("Supplier document ID is required."))
        }
        return try {
            firestore.collection("suppliers")
                .document(documentId)
                .set(data, com.google.firebase.firestore.SetOptions.merge())
                .await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun upsertInventoryWithTimestampCheck(
        collection: String,
        documentId: String,
        data: Map<String, Any?>,
        localLastUpdated: Long
    ): Result<Unit> {
        if (localLastUpdated <= 0L) {
            return Result.failure(IllegalArgumentException("Inventory sync requires a positive lastUpdated timestamp"))
        }
        return try {
            val docRef = firestore.collection(collection).document(documentId)
            firestore.runTransaction { transaction ->
                val snapshot = transaction.get(docRef)
                if (!snapshot.exists()) {
                    transaction.set(docRef, data)
                } else {
                    val remoteLastUpdated = snapshot.getLong("lastUpdated") ?: 0L
                    if (localLastUpdated < remoteLastUpdated) {
                        throw com.google.firebase.firestore.FirebaseFirestoreException(
                            "Inventory timestamp conflict: local lastUpdated ($localLastUpdated) is older than remote ($remoteLastUpdated)",
                            com.google.firebase.firestore.FirebaseFirestoreException.Code.ABORTED
                        )
                    }
                    if (localLastUpdated == remoteLastUpdated) {
                        transaction.set(docRef, data, com.google.firebase.firestore.SetOptions.merge())
                    } else {
                        transaction.set(docRef, data)
                    }
                }
            }.await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun upsertBatchWithVersionCheck(
        collection: String,
        documentId: String,
        data: Map<String, Any?>,
        localVersion: Long
    ): Result<Unit> {
        return try {
            val docRef = firestore.collection(collection).document(documentId)
            firestore.runTransaction { transaction ->
                val snapshot = transaction.get(docRef)
                if (!snapshot.exists()) {
                    transaction.set(docRef, data)
                } else {
                    val remoteVersion = snapshot.getLong("version") ?: 0L
                    if (localVersion > remoteVersion) {
                        transaction.set(docRef, data)
                    } else if (localVersion == remoteVersion) {
                        transaction.set(docRef, data, com.google.firebase.firestore.SetOptions.merge())
                    } else {
                        // localVersion < remoteVersion: remote is newer!
                        throw com.google.firebase.firestore.FirebaseFirestoreException(
                            "Version conflict: local version ($localVersion) is older than remote version ($remoteVersion)",
                            com.google.firebase.firestore.FirebaseFirestoreException.Code.ABORTED
                        )
                    }
                }
            }.await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun addDocument(collection: String, data: Map<String, Any?>): Result<String> {
        return try {
            val ref = firestore.collection(collection).add(data).await()
            Result.success(ref.id)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun deleteDocument(collection: String, documentId: String): Result<Unit> {
        return try {
            firestore.collection(collection).document(documentId).delete().await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun syncSaleTransaction(request: SaleSyncRequest): SyncResult {
        return try {
            val payload = hashMapOf<String, Any?>(
                "clientTransactionId" to request.clientTransactionId,
                "receiptNumber" to request.receiptNumber,
                "customerName" to request.customerName,
                "totalAmount" to request.totalAmount,
                "itemsSummary" to request.itemsSummary,
                "timestamp" to request.timestamp,
                "branchId" to request.branchId,
                "cashierUid" to request.cashierUid,
                "lineItems" to request.lineItems.map { item ->
                    mapOf(
                        "productId" to item.productId,
                        "batchId" to item.batchId,
                        "quantity" to item.quantity,
                        "unitPrice" to item.unitPrice,
                        "unitCost" to item.unitCost
                    )
                }
            )
            val existingDoc = firestore.collection("medication_sales")
                .document(request.clientTransactionId)
                .get()
                .await()

            if (!existingDoc.exists()) {
                firestore.collection("medication_sales")
                    .document(request.clientTransactionId)
                    .set(payload, com.google.firebase.firestore.SetOptions.merge())
                    .await()
            }

            SyncResult(
                status = SyncStatus.SYNCED,
                clientTransactionId = request.clientTransactionId,
                remoteId = request.clientTransactionId
            )
        } catch (e: Exception) {
            SyncResult(
                status = SyncStatus.FAILED,
                clientTransactionId = request.clientTransactionId,
                errorMessage = e.localizedMessage ?: "Firestore sync failed"
            )
        }
    }

    override suspend fun deductInventoryStockOnlineTransaction(branchId: String, itemId: Int, quantity: Int): Result<Unit> {
        return try {
            val docId = "${branchId}_${itemId}"
            val docRef = firestore.collection("branch_inventory").document(docId)
            firestore.runTransaction { transaction ->
                val snapshot = transaction.get(docRef)
                if (snapshot.exists()) {
                    val currentStock = (snapshot.getLong("stockQuantity") ?: 0L).toInt()
                    if (currentStock < quantity) {
                        throw com.google.firebase.firestore.FirebaseFirestoreException(
                            "Insufficient remote stock: available $currentStock, requested $quantity",
                            com.google.firebase.firestore.FirebaseFirestoreException.Code.ABORTED
                        )
                    }
                    val newStock = currentStock - quantity
                    transaction.update(docRef, mapOf(
                        "stockQuantity" to newStock,
                        "lastUpdated" to System.currentTimeMillis()
                    ))
                }
            }.await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun logOutboundSms(logData: Map<String, Any?>): Result<Unit> {
        return try {
            firestore.collection("branch_outbound_logs").add(logData).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun registerDevice(
        deviceId: String,
        fcmToken: String?,
        currentUid: String?,
        currentRole: String?,
        currentBranchId: String?,
        isActive: Boolean
    ): Result<Unit> {
        val cleanDeviceId = deviceId.trim()
        if (cleanDeviceId.isBlank()) {
            return Result.failure(IllegalArgumentException("Device ID cannot be blank."))
        }
        val cleanBranchId = currentBranchId?.trim()
        if (cleanBranchId != null && cleanBranchId.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch ID cannot be blank if specified."))
        }
        return try {
            val now = System.currentTimeMillis()
            val docRef = firestore.collection("devices").document(cleanDeviceId)
            val existing = docRef.get().await()
            val registeredAt = if (existing.exists()) {
                (existing.get("registeredAt") as? Number)?.toLong() ?: now
            } else {
                now
            }
            val existingBranchId = if (existing.exists()) {
                existing.getString("branchId") ?: existing.getString("assignedBranchId")
            } else null

            // If device belongs to an authoritative branch, prevent unauthorized branch hijacking
            if (!existingBranchId.isNullOrBlank() && !cleanBranchId.isNullOrBlank() && existingBranchId != cleanBranchId) {
                val callerUid = currentUid ?: getCurrentUserUid()
                val isAdmin = if (!callerUid.isNullOrBlank()) {
                    val pDoc = firestore.collection("registered_pharmacists").document(callerUid).get().await()
                    pDoc.getString("role")?.contains("Admin", ignoreCase = true) == true
                } else false

                if (!isAdmin) {
                    return Result.failure(IllegalStateException("Device '$cleanDeviceId' belongs to branch '$existingBranchId' and cannot be reassigned to '$cleanBranchId'."))
                }
            }

            // Verify caller authorization for target branch
            if (!cleanBranchId.isNullOrBlank()) {
                val callerUid = currentUid ?: getCurrentUserUid()
                if (!callerUid.isNullOrBlank()) {
                    val pDoc = firestore.collection("registered_pharmacists").document(callerUid).get().await()
                    val pRole = pDoc.getString("role").orEmpty()
                    val isAdmin = pRole.contains("Admin", ignoreCase = true)
                    if (!isAdmin) {
                        val accessDoc = firestore.collection("registered_pharmacists").document(callerUid)
                            .collection("branch_access").document(cleanBranchId).get().await()
                        val isUserBranch = accessDoc.exists() ||
                            pDoc.getString("branchId") == cleanBranchId ||
                            pDoc.getString("activeBranchId") == cleanBranchId
                        if (!isUserBranch) {
                            return Result.failure(SecurityException("Caller '$callerUid' is not authorized for branch '$cleanBranchId'."))
                        }
                    }
                }
            }

            val authoritativeBranchId = existingBranchId ?: cleanBranchId

            val data = hashMapOf<String, Any?>(
                "deviceId" to cleanDeviceId,
                "fcmToken" to fcmToken,
                "currentUid" to currentUid,
                "currentRole" to currentRole,
                "currentBranchId" to cleanBranchId,
                "branchId" to authoritativeBranchId,
                "platform" to "android",
                "isActive" to isActive,
                "registeredAt" to registeredAt,
                "updatedAt" to now,
                "lastSeenAt" to now
            )
            docRef.set(data, com.google.firebase.firestore.SetOptions.merge()).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun updateDeviceToken(
        deviceId: String,
        fcmToken: String
    ): Result<Unit> {
        val cleanDeviceId = deviceId.trim()
        if (cleanDeviceId.isBlank()) {
            return Result.failure(IllegalArgumentException("Device ID cannot be blank."))
        }
        val cleanToken = fcmToken.trim()
        if (cleanToken.isBlank()) {
            return Result.failure(IllegalArgumentException("FCM token cannot be blank."))
        }
        return try {
            val now = System.currentTimeMillis()
            val docRef = firestore.collection("devices").document(cleanDeviceId)
            val data = mapOf(
                "deviceId" to cleanDeviceId,
                "fcmToken" to cleanToken,
                "platform" to "android",
                "updatedAt" to now,
                "lastSeenAt" to now
            )
            docRef.set(data, com.google.firebase.firestore.SetOptions.merge()).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun updateDeviceAssociation(
        deviceId: String,
        currentUid: String?,
        currentRole: String?,
        currentBranchId: String?,
        isActive: Boolean
    ): Result<Unit> {
        val cleanDeviceId = deviceId.trim()
        if (cleanDeviceId.isBlank()) {
            return Result.failure(IllegalArgumentException("Device ID cannot be blank."))
        }
        val cleanBranchId = currentBranchId?.trim()
        if (cleanBranchId != null && cleanBranchId.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch ID cannot be blank if specified."))
        }
        return try {
            val now = System.currentTimeMillis()
            val docRef = firestore.collection("devices").document(cleanDeviceId)
            val existing = docRef.get().await()
            val existingBranchId = if (existing.exists()) {
                existing.getString("branchId") ?: existing.getString("assignedBranchId")
            } else null

            // Verify caller authorization
            if (!cleanBranchId.isNullOrBlank()) {
                val callerUid = currentUid ?: getCurrentUserUid()
                if (!callerUid.isNullOrBlank()) {
                    val pDoc = firestore.collection("registered_pharmacists").document(callerUid).get().await()
                    val pRole = pDoc.getString("role").orEmpty()
                    val isAdmin = pRole.contains("Admin", ignoreCase = true)
                    if (!isAdmin) {
                        val accessDoc = firestore.collection("registered_pharmacists").document(callerUid)
                            .collection("branch_access").document(cleanBranchId).get().await()
                        val isUserBranch = accessDoc.exists() ||
                            pDoc.getString("branchId") == cleanBranchId ||
                            pDoc.getString("activeBranchId") == cleanBranchId
                        if (!isUserBranch) {
                            return Result.failure(SecurityException("Caller '$callerUid' is not authorized for branch '$cleanBranchId'."))
                        }
                    }
                }
            }

            val data = hashMapOf<String, Any?>(
                "deviceId" to cleanDeviceId,
                "currentUid" to currentUid,
                "currentRole" to currentRole,
                "currentBranchId" to cleanBranchId,
                "isActive" to isActive,
                "updatedAt" to now,
                "lastSeenAt" to now
            )
            if (existingBranchId != null) {
                data["branchId"] = existingBranchId
            }
            docRef.set(data, com.google.firebase.firestore.SetOptions.merge()).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun unregisterDevice(
        deviceId: String
    ): Result<Unit> {
        val cleanDeviceId = deviceId.trim()
        if (cleanDeviceId.isBlank()) {
            return Result.failure(IllegalArgumentException("Device ID cannot be blank."))
        }
        return try {
            val now = System.currentTimeMillis()
            val docRef = firestore.collection("devices").document(cleanDeviceId)
            val data = hashMapOf<String, Any?>(
                "deviceId" to cleanDeviceId,
                "isActive" to false,
                "currentUid" to null,
                "currentBranchId" to null,
                "currentRole" to null,
                "updatedAt" to now,
                "lastSeenAt" to now
            )
            docRef.set(data, com.google.firebase.firestore.SetOptions.merge()).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override fun observeUserBranchAccess(uid: String): Flow<List<Map<String, Any>>> = callbackFlow {
        val fs = firestore
        if (fs == null || uid.isBlank()) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }
        val ref = fs.collection("registered_pharmacists").document(uid).collection("branch_access")
        val listener = try {
            ref.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("FirestoreRemote", "observeUserBranchAccess error: ${error.localizedMessage}")
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.mapNotNull { doc ->
                    val data = doc.data?.toMutableMap() ?: mutableMapOf()
                    val bId = (data["branchId"] as? String)?.trim() ?: doc.id.trim()
                    if (bId.isBlank()) return@mapNotNull null
                    data["id"] = doc.id
                    data["branchId"] = bId
                    data
                } ?: emptyList()
                trySend(list)
            }
        } catch (e: Exception) {
            android.util.Log.w("FirestoreRemote", "observeUserBranchAccess registration error: ${e.localizedMessage}")
            null
        }
        awaitClose { listener?.remove() }
    }

    override suspend fun getUserBranchAccessRemote(uid: String): Result<List<Map<String, Any>>> {
        val fs = firestore ?: return Result.success(emptyList())
        if (uid.isBlank()) return Result.success(emptyList())
        return try {
            val snapshot = fs.collection("registered_pharmacists").document(uid).collection("branch_access").get().await()
            val list = snapshot.documents.mapNotNull { doc ->
                val data = doc.data?.toMutableMap() ?: mutableMapOf()
                val bId = (data["branchId"] as? String)?.trim() ?: doc.id.trim()
                if (bId.isBlank()) return@mapNotNull null
                data["id"] = doc.id
                data["branchId"] = bId
                data
            }
            Result.success(list)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun saveUserBranchAccessRemote(uid: String, branchId: String, data: Map<String, Any?>): Result<Unit> {
        val fs = firestore ?: return Result.failure(IllegalStateException("Firestore uninitialized"))
        val cleanUid = uid.trim()
        val cleanBranchId = branchId.trim()
        if (cleanUid.isBlank() || cleanBranchId.isBlank()) {
            return Result.failure(IllegalArgumentException("uid and branchId must not be blank"))
        }
        return try {
            val docRef = fs.collection("registered_pharmacists").document(cleanUid).collection("branch_access").document(cleanBranchId)
            docRef.set(data, com.google.firebase.firestore.SetOptions.merge()).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun wipeAllFirestoreData(): Result<Unit> {
        val fs = firestore ?: return Result.failure(IllegalStateException("Firestore uninitialized"))
        return try {
            val collections = listOf(
                "branches",
                "registered_pharmacists",
                "device_configs",
                "key_requests",
                "canonical_products",
                "customers",
                "customer_medications",
                "clinical_interventions",
                "medication_sales",
                "operation_tasks",
                "receipts",
                "inventory_items",
                "inventory_batches",
                "inventory_ledger_entries",
                "rescue_listings",
                "rescue_custody",
                "purchase_orders",
                "suppliers",
                "sync_outbox",
                "audit_logs",
                "admin_audit_logs"
            )
            for (colName in collections) {
                try {
                    val snapshot = fs.collection(colName).get().await()
                    for (doc in snapshot.documents) {
                        try {
                            doc.reference.delete().await()
                        } catch (e: Exception) {
                            android.util.Log.w("FirestoreRemote", "Failed to delete doc ${doc.id} in $colName: ${e.message}")
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.w("FirestoreRemote", "Error querying collection $colName for wipe: ${e.message}")
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        @androidx.annotation.VisibleForTesting(otherwise = androidx.annotation.VisibleForTesting.PACKAGE_PRIVATE)
        fun buildInitialPharmacyMap(
            pharmacyId: String,
            cleanName: String,
            ownerUid: String,
            createdAt: Long = System.currentTimeMillis()
        ): Map<String, Any> {
            require(pharmacyId.isNotBlank()) { "Pharmacy ID cannot be blank." }
            require(cleanName.isNotBlank()) { "Pharmacy name cannot be blank." }
            require(ownerUid.isNotBlank()) { "Pharmacy owner UID cannot be blank." }
            return mapOf(
                "id" to pharmacyId,
                "name" to cleanName,
                "ownerUid" to ownerUid,
                "createdBy" to ownerUid,
                "status" to "active",
                "timezone" to "Africa/Lagos",
                "schemaVersion" to 1,
                "createdAt" to createdAt,
                "updatedAt" to createdAt
            )
        }

        fun buildInitialBranchMap(
            finalBranchCode: String,
            pharmacyId: String,
            cleanName: String,
            cleanLga: String,
            cleanState: String,
            uid: String,
            displayName: String,
            email: String,
            createdAt: Long = System.currentTimeMillis()
        ): Map<String, Any> {
            return mapOf(
                "id" to finalBranchCode,
                "pharmacyId" to pharmacyId,
                "name" to cleanName,
                // Keep the user-entered City / LGA value available for display while
                // retaining the existing lga field used by branch administration.
                "city" to cleanLga,
                "lga" to cleanLga,
                "state" to cleanState,
                "createdBy" to uid,
                "managerId" to uid,
                "managerName" to displayName.ifBlank { email.substringBefore("@") },
                "managerEmail" to email,
                "createdAt" to createdAt,
                "isActive" to true,
                "aiContentEnabled" to false,
                "carefluxAiEnabled" to false,
                "clinicalEnabled" to false,
                "messagingEnabled" to false,
                "triageEnabled" to false,
                "marketplaceEnabled" to false,
                "procurementEnabled" to false
            )
        }
    }
}
