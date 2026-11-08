package com.example.data.remote

import com.example.data.sync.SaleSyncRequest
import com.example.data.sync.SyncResult
import kotlinx.coroutines.flow.Flow

interface RemoteDataSource {
    fun getCurrentUserUid(): String?
    fun getCurrentUserEmail(): String?

    suspend fun getPharmacistBranchId(uid: String): String?
    /** Active operating branch; falls back to primary branch for legacy implementations. */
    suspend fun getPharmacistActiveBranchId(uid: String): String? = getPharmacistBranchId(uid)
    suspend fun getPharmacistRole(uid: String): String?
    suspend fun getPharmacistIsSystemAdmin(uid: String): Boolean

    /**
     * Grants/revokes System Administrator authority on another profile.
     * The Firestore implementation must verify the caller against the authoritative
     * isSystemAdmin profile; ordinary role strings do not confer this authority.
     */
    suspend fun setSystemAdminAuthority(targetUid: String, enabled: Boolean): Result<Unit> =
        Result.failure(UnsupportedOperationException("System Administrator provisioning is not supported by this data source."))

    // Real-time flow streams
    fun observePharmacist(uid: String): Flow<Map<String, Any>?>
    fun observeBranchSettings(branchId: String): Flow<Map<String, Any>?>
    fun observeStaffMembers(branchId: String = ""): Flow<List<Map<String, Any>>>
    fun observeBranchInventory(branchId: String = ""): Flow<List<Map<String, Any>>>
    fun observeBranchCustomers(branchId: String = ""): Flow<List<Map<String, Any>>>
    fun observeBranchCustomerMedications(branchId: String = ""): Flow<List<Map<String, Any>>>
    fun observeBranchInterventions(branchId: String = ""): Flow<List<Map<String, Any>>>
    fun observeBranchOperationTasks(branchId: String = ""): Flow<List<Map<String, Any>>>
    /** Server-created customer requests; branch staff receive a read-only intake projection. */
    fun observeBranchCustomerOrderInbox(branchId: String = ""): Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    fun observeBranchReceipts(branchId: String = ""): Flow<List<Map<String, Any>>>
    fun observeBranchAuditLogs(branchId: String = ""): Flow<List<Map<String, Any>>>
    fun observeAllPharmacists(): Flow<List<Map<String, Any>>>
    fun observeAllBranches(): Flow<List<Map<String, Any>>>
    fun observeDeviceConfigs(): Flow<List<Map<String, Any>>>
    fun observeDeviceConfig(deviceId: String): Flow<Map<String, Any>?>
    fun observeExpiryRescueListings(): Flow<List<Map<String, Any>>>
    fun observeKeyCreationRequests(): Flow<List<Map<String, Any>>>
    fun observeCanonicalProducts(): Flow<List<Map<String, Any>>>
    fun observeAdminAuditLogs(): Flow<List<Map<String, Any>>>
    fun observeMedicationSales(branchId: String = ""): Flow<List<Map<String, Any>>>
    fun observeBranchDispenseSessions(branchId: String = ""): Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    fun observeBranchDispenseItems(branchId: String = ""): Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    fun observeBranchDispenseActivities(branchId: String = ""): Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()

    // Explicit Document Operations
    suspend fun getDocument(collection: String, documentId: String): Result<Map<String, Any>?>
    suspend fun getDocumentsWhereEquals(collection: String, field: String, value: Any): Result<List<Map<String, Any>>>
    /**
     * Fetches documents while preserving a domain-level `id` field and exposing
     * the Firestore document id separately as `firestoreDocumentId`.
     */
    suspend fun getDocumentsWhereEqualsPreservingPayloadId(collection: String, field: String, value: Any): Result<List<Map<String, Any>>>
    suspend fun getAllDocuments(collection: String): Result<List<Map<String, Any>>>
    suspend fun upsertDocument(collection: String, documentId: String, data: Map<String, Any?>): Result<Unit>

    /**
     * Claims a branch task on the authoritative remote document. Implementations
     * must use a server-side compare-and-set/transaction; a local Room update is
     * not sufficient to arbitrate claims across devices.
     */
    suspend fun claimOperationTask(
        branchId: String,
        taskGlobalId: String,
        claimantUid: String,
        claimantName: String,
        updatedDescription: String? = null
    ): Result<Boolean> {
        // Lightweight fallback for deterministic in-memory test doubles.
        // Production FirestoreRemoteDataSourceImpl overrides this with a transaction.
        if (getCurrentUserUid() != claimantUid || getPharmacistActiveBranchId(claimantUid) != branchId) {
            return Result.failure(SecurityException("Task claim actor or branch is not authorised."))
        }
        val documentId = "${branchId}_${taskGlobalId}"
        val existing = getDocument("branch_operation_tasks", documentId).getOrElse {
            return Result.failure(it)
        } ?: return Result.success(false)
        if (existing["branchId"] != branchId || existing["taskGlobalId"] != taskGlobalId ||
            existing["isCompleted"] == true || existing["taskType"] == "LEGACY_UNRESOLVED"
        ) return Result.success(false)

        val assignedUid = existing["assignedToUid"] as? String ?: ""
        if (assignedUid == claimantUid) return Result.success(true)
        if (assignedUid.isNotBlank()) return Result.success(false)
        val assignedName = existing["assignedToName"] as? String ?: ""
        if (assignedName.isNotBlank() &&
            !assignedName.equals("All Staff", ignoreCase = true) &&
            !assignedName.equals("Unassigned", ignoreCase = true)
        ) return Result.success(false)

        val updates = mutableMapOf<String, Any?>(
            "assignedToName" to claimantName,
            "assignedToUid" to claimantUid
        )
        if (updatedDescription != null) updates["description"] = updatedDescription
        return updateDocumentFields("branch_operation_tasks", documentId, updates).map { true }
    }

    suspend fun reassignOperationTask(
        branchId: String,
        taskGlobalId: String,
        actorUid: String,
        assigneeUid: String,
        assigneeName: String
    ): Result<Boolean> {
        if (getCurrentUserUid() != actorUid || getPharmacistActiveBranchId(actorUid) != branchId ||
            assigneeUid.isBlank() || assigneeName.isBlank()
        ) return Result.failure(SecurityException("Task reassignment actor, target or branch is invalid."))
        val role = getPharmacistRole(actorUid).orEmpty()
        if (!getPharmacistIsSystemAdmin(actorUid) && !role.equals("Branch Manager", ignoreCase = true)) {
            return Result.failure(SecurityException("Manager authority is required to reassign tasks."))
        }
        val documentId = "${branchId}_${taskGlobalId}"
        val existing = getDocument("branch_operation_tasks", documentId).getOrElse {
            return Result.failure(it)
        } ?: return Result.success(false)
        if (existing["branchId"] != branchId || existing["taskGlobalId"] != taskGlobalId ||
            existing["isCompleted"] == true || existing["taskType"] == "LEGACY_UNRESOLVED"
        ) return Result.success(false)
        return updateDocumentFields(
            "branch_operation_tasks",
            documentId,
            mapOf("assignedToUid" to assigneeUid, "assignedToName" to assigneeName)
        ).map { true }
    }

    suspend fun releaseOperationTask(
        branchId: String,
        taskGlobalId: String,
        actorUid: String
    ): Result<Boolean> {
        if (getCurrentUserUid() != actorUid || getPharmacistActiveBranchId(actorUid) != branchId) {
            return Result.failure(SecurityException("Task release actor or branch is invalid."))
        }
        val documentId = "${branchId}_${taskGlobalId}"
        val existing = getDocument("branch_operation_tasks", documentId).getOrElse {
            return Result.failure(it)
        } ?: return Result.success(false)
        if (existing["branchId"] != branchId || existing["taskGlobalId"] != taskGlobalId ||
            existing["isCompleted"] == true || existing["assignedToUid"] != actorUid
        ) return Result.success(false)
        return updateDocumentFields(
            "branch_operation_tasks",
            documentId,
            mapOf("assignedToUid" to "", "assignedToName" to "")
        ).map { true }
    }

    /**
     * Task upserts must preserve a remote claim when a stale local device submits
     * unrelated task metadata. Firestore implementations provide transactional
     * conflict handling; the default keeps simple test fakes source-compatible.
     */
    suspend fun upsertOperationTaskWithConflictCheck(
        branchId: String,
        taskGlobalId: String,
        data: Map<String, Any?>
    ): Result<Unit> = upsertDocument(
        "branch_operation_tasks",
        "${branchId}_${taskGlobalId}",
        data
    )

    suspend fun publishRescueListingAtomically(reservationId: String, listingId: String, batchGlobalId: String, ownerUid: String, branchId: String, listingData: Map<String, Any?>, now: Long): Result<Unit> = Result.failure(UnsupportedOperationException("Atomic rescue publication is not supported by this data source."))

    /**
     * Updates only the supplied fields on an existing document. Firebase must use
     * DocumentReference.update so omitted authority and membership fields are preserved.
     * The read/merge default keeps lightweight test fakes source-compatible.
     */
    suspend fun updateDocumentFields(collection: String, documentId: String, fields: Map<String, Any?>): Result<Unit> {
        val existing = getDocument(collection, documentId).getOrElse { return Result.failure(it) }
            ?: return Result.failure(IllegalStateException("Document $collection/$documentId does not exist."))
        return upsertDocument(collection, documentId, existing + fields)
    }

    /**
     * Upserts a bounded set of documents. The default implementation preserves
     * compatibility with test/fake data sources; Firebase overrides it with one
     * atomic Firestore batch commit.
     */
    suspend fun upsertRemoteDocumentsBatch(
        collection: String,
        documents: List<Pair<String, Map<String, Any?>>>
    ): Result<Unit> = runCatching {
        require(documents.size <= 400) { "A remote document batch cannot exceed 400 writes." }
        documents.forEach { (documentId, data) ->
            require(documentId.isNotBlank()) { "Remote document ID is required." }
            upsertDocument(collection, documentId, data).getOrThrow()
        }
    }

    /** Supplier updates are merge writes to preserve compatible legacy fields. */
    suspend fun upsertSupplierDocument(documentId: String, data: Map<String, Any?>): Result<Unit> =
        upsertDocument("suppliers", documentId, data)
    suspend fun upsertBatchWithVersionCheck(collection: String, documentId: String, data: Map<String, Any?>, localVersion: Long): Result<Unit>
    suspend fun upsertInventoryWithTimestampCheck(collection: String, documentId: String, data: Map<String, Any?>, localLastUpdated: Long): Result<Unit> = Result.success(Unit)
    suspend fun addDocument(collection: String, data: Map<String, Any?>): Result<String>
    suspend fun deleteDocument(collection: String, documentId: String): Result<Unit>

    // Compound / Domain Remote Operations
    suspend fun claimRescueListing(listingId: String, claimantUid: String, claimantBranchId: String, deviceId: String, deviceModel: String): Result<Boolean> = Result.success(true)
    suspend fun claimRescueListing(listingId: String, deviceId: String, deviceModel: String): Result<Boolean> = Result.success(true)
    suspend fun expireRescueListingIfDue(listingId: String, ownerUid: String, ownerBranchId: String): Result<Boolean> = Result.success(true)
    suspend fun recordRescueSale(
        listingId: String,
        saleTransactionId: String,
        claimantUid: String,
        claimantBranchId: String,
        quantity: Int,
        expectedBatchVersion: Long = 0L,
        expectedBatchStock: Int = -1
    ): Result<Boolean> = Result.success(true)
    suspend fun recordRescueSettlementAtomic(
        settlementId: String,
        listingId: String,
        saleEventId: String,
        actorUid: String,
        sourceBranchId: String
    ): Result<Boolean> = Result.success(true)

    suspend fun recordRescueHandoffAtomic(
        listingId: String,
        transferId: String,
        claimantUid: String,
        claimantBranchId: String,
        sourceBranchId: String,
        sourceInventoryItemId: Int,
        sourceBatchGlobalId: String,
        destinationBranchId: String,
        destinationInventoryItemId: Int,
        quantity: Int
    ): Result<Boolean> = Result.success(true)

    suspend fun updateStaffCredentials(staffUid: String, staffEmail: String?, newRole: String, isApproved: Boolean): Result<Unit> = Result.success(Unit)
    suspend fun updateStaffCredentials(staffUid: String, staffEmail: String?, newRole: String, isApproved: Boolean, branchId: String?): Result<Unit> = updateStaffCredentials(staffUid, staffEmail, newRole, isApproved)
    suspend fun joinBranch(uid: String, email: String, displayName: String, phoneNumber: String, branchCode: String, deviceId: String, deviceModel: String, requestedRole: String = "Pharmacist"): Result<Pair<String, String>>
    suspend fun joinBranchWithOutcome(
        uid: String,
        email: String,
        displayName: String,
        phoneNumber: String,
        branchCode: String,
        deviceId: String,
        deviceModel: String,
        requestedRole: String = "Pharmacist"
    ): Result<BranchJoinOutcome> =
        joinBranch(uid, email, displayName, phoneNumber, branchCode, deviceId, deviceModel, requestedRole)
            .map { (branchName, role) -> BranchJoinOutcome(branchName, role, BranchJoinStatus.REQUEST_SUBMITTED) }
    suspend fun registerBranch(uid: String, email: String, displayName: String, phoneNumber: String, name: String, lga: String, state: String, deviceId: String, deviceModel: String): Result<String>
    suspend fun registerBranch(uid: String, email: String, displayName: String, phoneNumber: String, name: String, lga: String, state: String, deviceId: String, deviceModel: String, branchCode: String?): Result<String> =
        registerBranch(uid, email, displayName, phoneNumber, name, lga, state, deviceId, deviceModel)
    suspend fun deleteBranch(branchId: String): Result<Unit>
    suspend fun deleteDeviceNode(nodeId: String): Result<Unit>
    suspend fun appointManager(branchId: String, branchName: String, pharmacistUid: String, pharmacistName: String, pharmacistEmail: String): Result<Unit>
    suspend fun switchActiveBranch(uid: String, branchId: String, branchName: String): Result<Unit>
    suspend fun updateBranchDetails(branchId: String, newName: String, newLga: String, newState: String): Result<Unit>
    suspend fun updateBranchFeatures(branchId: String, features: Map<String, Boolean>): Result<Unit>
    suspend fun deletePharmacist(pharmacistUid: String, branchId: String?, role: String?): Result<Unit>

    // Multi-branch Access Operations
    fun observeUserBranchAccess(uid: String): Flow<List<Map<String, Any>>> = kotlinx.coroutines.flow.emptyFlow()
    suspend fun getUserBranchAccessRemote(uid: String): Result<List<Map<String, Any>>> = Result.success(emptyList())
    suspend fun saveUserBranchAccessRemote(uid: String, branchId: String, data: Map<String, Any?>): Result<Unit>
    suspend fun wipeAllFirestoreData(): Result<Unit> = Result.success(Unit)

    // Sale Sync & Outbound Operations
    suspend fun syncSaleTransaction(request: SaleSyncRequest): SyncResult
    suspend fun deductInventoryStockOnlineTransaction(branchId: String, itemId: Int, quantity: Int): Result<Unit> = Result.success(Unit)
    suspend fun logOutboundSms(logData: Map<String, Any?>): Result<Unit>

    // Device Registration & FCM Token Operations
    suspend fun registerDevice(
        deviceId: String,
        fcmToken: String?,
        currentUid: String?,
        currentRole: String?,
        currentBranchId: String?,
        isActive: Boolean
    ): Result<Unit>

    suspend fun updateDeviceToken(
        deviceId: String,
        fcmToken: String
    ): Result<Unit>

    suspend fun updateDeviceAssociation(
        deviceId: String,
        currentUid: String?,
        currentRole: String?,
        currentBranchId: String?,
        isActive: Boolean
    ): Result<Unit>

    suspend fun unregisterDevice(
        deviceId: String
    ): Result<Unit>

    suspend fun updateNodeStatus(nodeId: String, isSuspended: Boolean, reason: String): Result<Unit> = Result.success(Unit)
    suspend fun toggleCarefluxAi(nodeId: String, isAiEnabled: Boolean): Result<Unit> = Result.success(Unit)
}

