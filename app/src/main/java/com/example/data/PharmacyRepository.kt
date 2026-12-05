package com.example.data
import com.example.data.remote.BranchJoinOutcome

import com.example.data.remote.FirestoreRemoteDataSourceImpl
import com.example.data.remote.RemoteDataSource
import com.example.data.sync.SaleSyncRequest
import com.example.data.sync.SyncResult
import kotlinx.coroutines.flow.Flow

class PharmacyRepository(
    val pharmacyDao: PharmacyDao,
    val remoteDataSource: RemoteDataSource = testRemoteDataSource ?: FirestoreRemoteDataSourceImpl()
) {

    var testMessagingTransportGateway: com.example.transport.MessagingTransportGateway? = null

    companion object {
        @Volatile
        private var testRemoteDataSource: RemoteDataSource? = null

        @Volatile
        private var testMessagingTransportGateway: com.example.transport.MessagingTransportGateway? = null

        fun setTestRemoteDataSource(source: RemoteDataSource?) {
            testRemoteDataSource = source
        }

        fun setTestMessagingTransportGateway(gateway: com.example.transport.MessagingTransportGateway?) {
            testMessagingTransportGateway = gateway
        }
    }

    // --- Remote Observations & Sync Operations ---
    fun getCurrentUserUid(): String? = remoteDataSource.getCurrentUserUid()
    fun getCurrentUserEmail(): String? = remoteDataSource.getCurrentUserEmail()

    fun observePendingOutboxCount(): Flow<Int> =
        pharmacyDao.observePendingOutboxCount()

    suspend fun getPharmacistBranchId(uid: String): String? = remoteDataSource.getPharmacistBranchId(uid)
    suspend fun getPharmacistActiveBranchId(uid: String): String? = remoteDataSource.getPharmacistActiveBranchId(uid)
    suspend fun getPharmacistRole(uid: String): String? {
        if (uid.isBlank()) return null
        // Prefer the live authority record when online. The active local staff
        // record is the offline-first cache and is only a fallback when the
        // remote lookup cannot provide a role; branch access is still checked
        // separately before any destructive notification action is executed.
        val remoteRole = runCatching { remoteDataSource.getPharmacistRole(uid) }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        if (remoteRole != null) return remoteRole
        return pharmacyDao.getUserByGlobalId(uid)
            ?.takeIf { it.isActive }
            ?.role
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }
    /**
     * Reads the last locally synchronized staff role for an offline-capable,
     * branch-scoped action. Callers must independently verify active status
     * and explicit branch membership; this cache never grants System Admin.
     */
    suspend fun getCachedPharmacistRole(uid: String): String? {
        if (uid.isBlank()) return null
        return pharmacyDao.getUserByGlobalId(uid)
            ?.takeIf { it.isActive }
            ?.role
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    /**
     * Local branch membership check for operations that must remain usable
     * offline. System Admin override is deliberately excluded.
     */
    suspend fun isUserLocallyAuthorizedForBranch(userGlobalId: String, branchId: String): Boolean {
        if (userGlobalId.isBlank() || branchId.isBlank()) return false
        val user = pharmacyDao.getUserByGlobalId(userGlobalId) ?: return false
        if (!user.isActive) return false
        return pharmacyDao.getUserBranchAccessForBranch(user.id, branchId) != null
    }

    suspend fun getPharmacistIsSystemAdmin(uid: String): Boolean = remoteDataSource.getPharmacistIsSystemAdmin(uid)
    suspend fun setSystemAdminAuthority(targetUid: String, enabled: Boolean): Result<Unit> =
        remoteDataSource.setSystemAdminAuthority(targetUid, enabled)
    suspend fun wipeAllFirestoreData(): Result<Unit> = remoteDataSource.wipeAllFirestoreData()

    fun observePharmacist(uid: String): Flow<Map<String, Any>?> = remoteDataSource.observePharmacist(uid)
    fun observeBranchSettings(branchId: String): Flow<Map<String, Any>?> = remoteDataSource.observeBranchSettings(branchId)
    fun observeStaffMembers(branchId: String = ""): Flow<List<Map<String, Any>>> = remoteDataSource.observeStaffMembers(branchId)
    fun observeBranchInventory(branchId: String = ""): Flow<List<Map<String, Any>>> = remoteDataSource.observeBranchInventory(branchId)
    fun observeBranchCustomers(branchId: String = ""): Flow<List<Map<String, Any>>> = remoteDataSource.observeBranchCustomers(branchId)
    fun observeBranchCustomerMedications(branchId: String = ""): Flow<List<Map<String, Any>>> = remoteDataSource.observeBranchCustomerMedications(branchId)
    fun observeBranchInterventions(branchId: String = ""): Flow<List<Map<String, Any>>> = remoteDataSource.observeBranchInterventions(branchId)
    fun observeBranchOperationTasks(branchId: String = ""): Flow<List<Map<String, Any>>> = remoteDataSource.observeBranchOperationTasks(branchId)
    fun observeBranchCustomerOrderInbox(branchId: String = ""): Flow<List<Map<String, Any>>> = remoteDataSource.observeBranchCustomerOrderInbox(branchId)
    fun observeBranchReceipts(branchId: String = ""): Flow<List<Map<String, Any>>> = remoteDataSource.observeBranchReceipts(branchId)
    fun observeBranchAuditLogs(branchId: String = ""): Flow<List<Map<String, Any>>> = remoteDataSource.observeBranchAuditLogs(branchId)
    fun observeAllPharmacists(): Flow<List<Map<String, Any>>> = remoteDataSource.observeAllPharmacists()
    fun observeAllBranches(): Flow<List<Map<String, Any>>> = remoteDataSource.observeAllBranches()
    fun observeDeviceConfigs(): Flow<List<Map<String, Any>>> = remoteDataSource.observeDeviceConfigs()
    fun observeDeviceConfig(deviceId: String): Flow<Map<String, Any>?> = remoteDataSource.observeDeviceConfig(deviceId)
    fun observeExpiryRescueListings(): Flow<List<Map<String, Any>>> = remoteDataSource.observeExpiryRescueListings()
    fun observeKeyCreationRequests(): Flow<List<Map<String, Any>>> = remoteDataSource.observeKeyCreationRequests()
    fun observeCanonicalProducts(): Flow<List<Map<String, Any>>> = remoteDataSource.observeCanonicalProducts()
    fun observeAdminAuditLogs(): Flow<List<Map<String, Any>>> = remoteDataSource.observeAdminAuditLogs()
    fun observeMedicationSales(branchId: String = ""): Flow<List<Map<String, Any>>> = remoteDataSource.observeMedicationSales(branchId)
    fun observeBranchDispenseSessions(branchId: String = ""): Flow<List<Map<String, Any>>> =
        remoteDataSource.observeBranchDispenseSessions(branchId)

    fun observeBranchDispenseItems(branchId: String = ""): Flow<List<Map<String, Any>>> =
        remoteDataSource.observeBranchDispenseItems(branchId)

    fun observeBranchDispenseActivities(branchId: String = ""): Flow<List<Map<String, Any>>> =
        remoteDataSource.observeBranchDispenseActivities(branchId)


    suspend fun getRemoteDocument(collection: String, documentId: String): Result<Map<String, Any>?> =
        remoteDataSource.getDocument(collection, documentId)

    suspend fun getRemoteDocumentsWhereEquals(collection: String, field: String, value: Any): Result<List<Map<String, Any>>> =
        remoteDataSource.getDocumentsWhereEquals(collection, field, value)

    suspend fun getRemoteDocumentsWhereEqualsPreservingPayloadId(
        collection: String,
        field: String,
        value: Any
    ): Result<List<Map<String, Any>>> =
        remoteDataSource.getDocumentsWhereEqualsPreservingPayloadId(collection, field, value)

    suspend fun getAllRemoteDocuments(collection: String): Result<List<Map<String, Any>>> =
        remoteDataSource.getAllDocuments(collection)

    /**
     * Searches the existing Careflux branch inventory network without creating
     * a second inventory store. Results are filtered locally after the
     * branch-scoped documents are read and are returned with freshness data.
     *
     * Access remains governed by the existing Firestore security rules.
     */
    suspend fun searchAccessiblePharmacyInventory(query: String): Result<List<Map<String, Any>>> = runCatching {
        val normalized = query.trim().lowercase()
        require(normalized.isNotBlank()) { "Search query cannot be blank." }

        val branches = remoteDataSource.getAllDocuments("branches").getOrThrow()
        val branchNames = branches.associate {
            (it["id"]?.toString() ?: "") to (
                it["name"]?.toString()?.takeIf { name -> name.isNotBlank() } ?: "Pharmacy branch"
            )
        }

        val inventory = remoteDataSource.getAllDocuments("branch_inventory").getOrThrow()
        inventory.mapNotNull { item ->
            val branchId = item["branchId"]?.toString().orEmpty()
            val stock = (item["stockQuantity"] as? Number)?.toInt()
                ?: item["stockQuantity"]?.toString()?.toIntOrNull()
                ?: 0
            val name = item["name"]?.toString().orEmpty()
            val brand = item["brand"]?.toString().orEmpty()
            val dosage = item["dosage"]?.toString().orEmpty()
            val unitForm = item["unitForm"]?.toString().orEmpty()
            val haystack = listOf(name, brand, dosage, unitForm).joinToString(" ").lowercase()
            if (branchId.isBlank() || stock <= 0 || !haystack.contains(normalized)) return@mapNotNull null

            item.toMutableMap().apply {
                this["resolvedBranchName"] = branchNames[branchId] ?: "Pharmacy branch"
                this["resolvedStockQuantity"] = stock
            }
        }.take(50)
    }

    suspend fun upsertRemoteDocument(collection: String, documentId: String, data: Map<String, Any?>): Result<Unit> =
        remoteDataSource.upsertDocument(collection, documentId, data)

    suspend fun publishRescueListingAtomically(reservationId: String, listingId: String, batchGlobalId: String, ownerUid: String, branchId: String, listingData: Map<String, Any?>, now: Long): Result<Unit> =
        remoteDataSource.publishRescueListingAtomically(reservationId, listingId, batchGlobalId, ownerUid, branchId, listingData, now)

    suspend fun updateRemoteDocumentFields(collection: String, documentId: String, fields: Map<String, Any?>): Result<Unit> =
        remoteDataSource.updateDocumentFields(collection, documentId, fields)

    suspend fun upsertRemoteDocumentsBatch(
        collection: String,
        documents: List<Pair<String, Map<String, Any?>>>
    ): Result<Unit> = remoteDataSource.upsertRemoteDocumentsBatch(collection, documents)

    suspend fun upsertSupplierDocument(documentId: String, data: Map<String, Any?>): Result<Unit> =
        remoteDataSource.upsertSupplierDocument(documentId, data)

    suspend fun updateNodeStatus(nodeId: String, isSuspended: Boolean, reason: String): Result<Unit> =
        remoteDataSource.updateNodeStatus(nodeId, isSuspended, reason)

    suspend fun toggleCarefluxAi(nodeId: String, isAiEnabled: Boolean): Result<Unit> =
        remoteDataSource.toggleCarefluxAi(nodeId, isAiEnabled)

    suspend fun upsertInventoryWithTimestampCheck(
        collection: String,
        documentId: String,
        data: Map<String, Any?>,
        localLastUpdated: Long
    ): Result<Unit> = remoteDataSource.upsertInventoryWithTimestampCheck(collection, documentId, data, localLastUpdated)

    suspend fun upsertBatchWithVersionCheck(
        collection: String,
        documentId: String,
        data: Map<String, Any?>,
        localVersion: Long
    ): Result<Unit> = remoteDataSource.upsertBatchWithVersionCheck(collection, documentId, data, localVersion)

    suspend fun deductInventoryStockOnlineTransaction(branchId: String, itemId: Int, quantity: Int): Result<Unit> =
        remoteDataSource.deductInventoryStockOnlineTransaction(branchId, itemId, quantity)

    suspend fun executeCheckoutTransaction(
        updatedItem: InventoryItem,
        updatedBatches: List<InventoryBatch>,
        sale: MedicationSale,
        ledgerEntry: InventoryLedgerEntry,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) {
        pharmacyDao.executeCheckoutTransaction(updatedItem, updatedBatches, sale, ledgerEntry, outboxRecord)
    }

    suspend fun executeInventoryBatchMutationTransaction(
        updatedItem: InventoryItem,
        updatedBatches: List<InventoryBatch>,
        ledgerEntry: InventoryLedgerEntry,
        outboxRecord: com.example.data.sync.SyncOutboxRecord,
        taskToUpdate: OperationTask? = null,
        taskOutboxRecord: com.example.data.sync.SyncOutboxRecord? = null,
        expectedBatchStocks: Map<String, Int> = emptyMap()
    ) {
        pharmacyDao.executeInventoryBatchMutationTransaction(
            updatedItem, updatedBatches, ledgerEntry, outboxRecord,
            taskToUpdate, taskOutboxRecord, expectedBatchStocks
        )
    }

    suspend fun executeQuarantineTaskAuthoritativeTransaction(
        taskId: Int,
        targetItemId: Int,
        branchId: String,
        actorName: String,
        actorUid: String,
        targetBatchId: Int? = null,
        targetBatchGlobalId: String? = null,
        verificationNotes: String? = null,
        verificationChannel: String = "SYSTEM_NOTIFICATION_SHADE"
    ): Boolean {
        return pharmacyDao.executeQuarantineTaskAuthoritativeTransaction(
            taskId = taskId,
            targetItemId = targetItemId,
            branchId = branchId,
            actorName = actorName,
            actorUid = actorUid,
            targetBatchId = targetBatchId,
            targetBatchGlobalId = targetBatchGlobalId,
            verificationNotes = verificationNotes,
            verificationChannel = verificationChannel
        )
    }

    suspend fun executeInitialStockIntakeTransaction(
        item: InventoryItem,
        initialBatch: InventoryBatch,
        ledgerEntry: InventoryLedgerEntry,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        return pharmacyDao.executeInitialStockIntakeTransaction(item, initialBatch, ledgerEntry, outboxRecord)
    }

    suspend fun getBatchCountForItem(itemId: Int): Int {
        return pharmacyDao.getBatchCountForItem(itemId)
    }

    suspend fun getInventoryItemByGlobalIdAndBranch(globalId: String, branchId: String): InventoryItem? =
        pharmacyDao.getInventoryItemByGlobalIdAndBranch(globalId, branchId)
    suspend fun getInventoryItemByIdAndBranch(id: Int, branchId: String): InventoryItem? =
        pharmacyDao.getInventoryItemByIdAndBranch(id, branchId)

    suspend fun getInventoryItemByCanonicalProductIdAndBranch(canonicalProductId: String, branchId: String): InventoryItem? =
        pharmacyDao.getInventoryItemByCanonicalProductIdAndBranch(canonicalProductId, branchId)

    suspend fun executeRescueHandoffTransaction(
        listing: RescueListing,
        sourceItem: InventoryItem,
        sourceBatch: InventoryBatch,
        recipientItem: InventoryItem,
        recipientBatch: InventoryBatch,
        custody: RescueCustody,
        sourceLedger: InventoryLedgerEntry,
        recipientLedger: InventoryLedgerEntry,
        sourceOutbox: com.example.data.sync.SyncOutboxRecord? = null,
        recipientOutbox: com.example.data.sync.SyncOutboxRecord? = null,
        handoffConfirmationOutbox: com.example.data.sync.SyncOutboxRecord? = null,
        sourceBatchOutbox: com.example.data.sync.SyncOutboxRecord? = null,
        recipientBatchOutbox: com.example.data.sync.SyncOutboxRecord? = null
    ): RescueCustody = pharmacyDao.executeRescueHandoffTransaction(
        listing = listing,
        sourceItem = sourceItem,
        sourceBatch = sourceBatch,
        recipientItem = recipientItem,
        recipientBatch = recipientBatch,
        custody = custody,
        sourceLedger = sourceLedger,
        recipientLedger = recipientLedger,
        sourceOutbox = sourceOutbox,
        recipientOutbox = recipientOutbox,
        handoffConfirmationOutbox = handoffConfirmationOutbox,
        sourceBatchOutbox = sourceBatchOutbox,
        recipientBatchOutbox = recipientBatchOutbox
    )

    suspend fun insertInventoryBatchAndOutbox(batch: InventoryBatch, outbox: com.example.data.sync.SyncOutboxRecord): Long =
        pharmacyDao.insertInventoryBatchAndOutbox(batch, outbox)

    suspend fun updateInventoryBatchAndOutbox(batch: InventoryBatch, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.updateInventoryBatchAndOutbox(batch, outbox)

    suspend fun deleteInventoryBatchAndOutbox(batch: InventoryBatch, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.deleteInventoryBatchAndOutbox(batch, outbox)

    suspend fun insertMedicationSaleAndOutbox(sale: MedicationSale, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.insertMedicationSaleAndOutbox(sale, outbox)

    suspend fun insertCustomerAndOutbox(customer: Customer, outbox: com.example.data.sync.SyncOutboxRecord): Long =
        pharmacyDao.insertCustomerAndOutbox(customer, outbox)

    suspend fun updateCustomerAndOutbox(customer: Customer, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.updateCustomerAndOutbox(customer, outbox)

    suspend fun deleteCustomerAndOutbox(customer: Customer, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.deleteCustomerAndOutbox(customer, outbox)

    suspend fun insertCustomerMedicationAndOutbox(medication: CustomerMedication, outbox: com.example.data.sync.SyncOutboxRecord): Long =
        pharmacyDao.insertCustomerMedicationAndOutbox(medication, outbox)

    suspend fun updateCustomerMedicationAndOutbox(medication: CustomerMedication, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.updateCustomerMedicationAndOutbox(medication, outbox)

    suspend fun deleteCustomerMedicationAndOutbox(medication: CustomerMedication, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.deleteCustomerMedicationAndOutbox(medication, outbox)

    suspend fun insertClinicalInterventionAndOutbox(intervention: ClinicalIntervention, outbox: com.example.data.sync.SyncOutboxRecord): Long =
        pharmacyDao.insertClinicalInterventionAndOutbox(intervention, outbox)

    suspend fun updateClinicalInterventionAndOutbox(intervention: ClinicalIntervention, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.updateClinicalInterventionAndOutbox(intervention, outbox)

    suspend fun deleteClinicalInterventionAndOutbox(intervention: ClinicalIntervention, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.deleteClinicalInterventionAndOutbox(intervention, outbox)

    suspend fun insertInventoryItemAndOutbox(item: InventoryItem, outbox: com.example.data.sync.SyncOutboxRecord): Long =
        pharmacyDao.insertInventoryItemAndOutbox(item, outbox)

    suspend fun importCanonicalProductsTransaction(
        items: List<InventoryItem>,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>
    ): List<Long> = pharmacyDao.importCanonicalProductsTransaction(items, outboxRecords)

    suspend fun updateInventoryItemAndOutbox(item: InventoryItem, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.updateInventoryItemAndOutbox(item, outbox)

    suspend fun resolveReplenishmentDecisionWithOutboxes(
        item: InventoryItem,
        inventoryOutbox: com.example.data.sync.SyncOutboxRecord,
        task: OperationTask,
        taskOutbox: com.example.data.sync.SyncOutboxRecord
    ) = pharmacyDao.resolveReplenishmentDecisionWithOutboxes(
        item, inventoryOutbox, task, taskOutbox
    )

    suspend fun updateInventoryPriceAndTaskWithOutboxes(
        item: InventoryItem,
        inventoryOutbox: com.example.data.sync.SyncOutboxRecord,
        task: OperationTask,
        taskOutbox: com.example.data.sync.SyncOutboxRecord
    ) = pharmacyDao.updateInventoryPriceAndTaskWithOutboxes(
        item, inventoryOutbox, task, taskOutbox
    )

    suspend fun deleteInventoryItemAndOutbox(item: InventoryItem, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.deleteInventoryItemAndOutbox(item, outbox)

    suspend fun deleteInventoryItemsBulkTransaction(
        items: List<InventoryItem>,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>
    ) = pharmacyDao.deleteInventoryItemsBulkTransaction(items, outboxRecords)

    suspend fun executeInventoryItemDeletionTransaction(item: InventoryItem, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.executeInventoryItemDeletionTransaction(item, outbox)

    suspend fun executeRemoteBatchIngestionTransaction(incomingBatch: InventoryBatch, syncTime: Long = System.currentTimeMillis()): Boolean =
        pharmacyDao.executeRemoteBatchIngestionTransaction(incomingBatch, syncTime)

    suspend fun getLedgerEntryCountForItem(itemId: Int): Int =
        pharmacyDao.getLedgerEntryCountForItem(itemId)

    suspend fun getSaleAllocationCountForItem(itemId: Int): Int =
        pharmacyDao.getSaleAllocationCountForItem(itemId)

    suspend fun insertOperationTaskIfUniqueAndOutbox(task: OperationTask, outbox: com.example.data.sync.SyncOutboxRecord): Boolean =
        pharmacyDao.insertOperationTaskIfUniqueAndOutbox(task, outbox)

    suspend fun insertOperationTaskAndOutbox(task: OperationTask, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.insertOperationTaskAndOutbox(task, outbox)

    suspend fun updateOperationTaskAndOutbox(task: OperationTask, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.updateOperationTaskAndOutbox(task, outbox)

    suspend fun deleteOperationTaskAndOutbox(task: OperationTask, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.deleteOperationTaskAndOutbox(task, outbox)

    suspend fun insertReceiptAndOutbox(receipt: Receipt, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.insertReceiptAndOutbox(receipt, outbox)

    suspend fun updateReceiptAndOutbox(receipt: Receipt, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.updateReceiptAndOutbox(receipt, outbox)

    suspend fun deleteReceiptAndOutbox(receipt: Receipt, outbox: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.deleteReceiptAndOutbox(receipt, outbox)

    suspend fun addRemoteDocument(collection: String, data: Map<String, Any?>): Result<String> =
        remoteDataSource.addDocument(collection, data)

    suspend fun deleteRemoteDocument(collection: String, documentId: String): Result<Unit> =
        remoteDataSource.deleteDocument(collection, documentId)

    suspend fun claimRescueListing(listingId: String, claimantUid: String, claimantBranchId: String, deviceId: String, deviceModel: String): Result<Boolean> =
        remoteDataSource.claimRescueListing(listingId, claimantUid, claimantBranchId, deviceId, deviceModel)

    suspend fun recordRescueSale(
        listingId: String,
        saleTransactionId: String,
        claimantUid: String,
        claimantBranchId: String,
        quantity: Int,
        expectedBatchVersion: Long = 0L,
        expectedBatchStock: Int = -1
    ): Result<Boolean> =
        remoteDataSource.recordRescueSale(
            listingId, saleTransactionId, claimantUid, claimantBranchId, quantity,
            expectedBatchVersion, expectedBatchStock
        )
    suspend fun getRescueSettlementOutbox(settlementId: String): com.example.data.sync.SyncOutboxRecord? =
        pharmacyDao.getRescueSettlementOutbox(settlementId)

    suspend fun insertRescueAuthoritativeOutboxIfAbsent(
        record: com.example.data.sync.SyncOutboxRecord
    ): Boolean = pharmacyDao.insertRescueAuthoritativeOutboxIfAbsent(record)

    suspend fun recordRescueSettlementAtomic(
        settlementId: String,
        listingId: String,
        saleEventId: String,
        actorUid: String,
        sourceBranchId: String
    ): Result<Boolean> = remoteDataSource.recordRescueSettlementAtomic(
        settlementId, listingId, saleEventId, actorUid, sourceBranchId
    )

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
    ): Result<Boolean> = remoteDataSource.recordRescueHandoffAtomic(
        listingId, transferId, claimantUid, claimantBranchId, sourceBranchId,
        sourceInventoryItemId, sourceBatchGlobalId, destinationBranchId,
        destinationInventoryItemId, quantity
    )

    suspend fun updateStaffCredentials(
        staffUid: String,
        staffEmail: String?,
        newRole: String,
        isApproved: Boolean,
        branchId: String? = null
    ): Result<Unit> {
        val validRoles = setOf("Branch Manager", "Pharmacist", "Intern Pharmacist", "Technician", "Cashier")
        if (newRole !in validRoles) {
            return Result.failure(IllegalArgumentException("Invalid staff role: $newRole"))
        }
        val remoteResult = remoteDataSource.updateStaffCredentials(staffUid, staffEmail, newRole, isApproved, branchId)
        if (remoteResult.isSuccess) {
            val localUser = pharmacyDao.getUserByGlobalId(staffUid)
            if (localUser != null) {
                val updatedUser = localUser.copy(
                    role = newRole,
                    isActive = isApproved,
                    updatedAt = System.currentTimeMillis()
                )
                pharmacyDao.updateUser(updatedUser)
            }
        }
        return remoteResult
    }

    suspend fun joinBranch(
        uid: String,
        email: String,
        displayName: String,
        phoneNumber: String,
        branchCode: String,
        deviceId: String,
        deviceModel: String,
        requestedRole: String = "Pharmacist"
    ): Result<BranchJoinOutcome> {
        val cleanCode = branchCode.trim().uppercase()
        if (cleanCode.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch code cannot be blank."))
        }

        // The remote operation is authoritative about whether this is a new request,
        // an already-pending request, or an existing approved membership.
        return remoteDataSource.joinBranchWithOutcome(
            uid, email, displayName, phoneNumber, cleanCode, deviceId, deviceModel, requestedRole
        )
    }


    suspend fun registerBranch(
        uid: String,
        email: String,
        displayName: String,
        phoneNumber: String,
        name: String,
        lga: String,
        state: String,
        deviceId: String,
        deviceModel: String,
        branchCode: String? = null
    ): Result<String> {
        val cleanName = name.trim()
        val cleanLga = lga.trim()
        val cleanState = state.trim()
        if (uid.isBlank() || cleanName.isBlank() || cleanLga.isBlank() || cleanState.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch registration requires non-empty UID, name, LGA, and State."))
        }
        val remoteResult = remoteDataSource.registerBranch(uid, email, displayName, phoneNumber, cleanName, cleanLga, cleanState, deviceId, deviceModel, branchCode)
        if (remoteResult.isSuccess) {
            val finalBranchCode = remoteResult.getOrThrow()
            val localUser = getOrCreateLocalUser(
                globalId = uid,
                fullName = displayName.ifBlank { email.substringBefore("@") },
                phoneNumber = phoneNumber,
                role = "Branch Manager"
            )
            val existingAccess = pharmacyDao.getUserBranchAccessDirect(localUser.id)
            val isPrimary = existingAccess.isEmpty()
            ensureUserBranchAccess(localUser.id, finalBranchCode, isPrimary = isPrimary)
        }
        return remoteResult
    }

    suspend fun deleteBranch(callerUid: String, branchId: String): Result<Unit> {
        val cleanBranchId = branchId.trim()
        if (cleanBranchId.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch ID cannot be blank."))
        }
        if (callerUid.isNotBlank()) {
            val isAuth = isUserAuthorizedForBranchAdmin(callerUid, cleanBranchId)
            if (!isAuth) {
                return Result.failure(SecurityException("Unauthorized: Caller is not authorized to delete branch $cleanBranchId."))
            }
        }
        val pendingOutbox = pharmacyDao.getPendingOutboxForBranchDirect(cleanBranchId)
        if (pendingOutbox.isNotEmpty()) {
            return Result.failure(IllegalStateException("Cannot delete branch with ${pendingOutbox.size} pending outbox operations."))
        }
        val activeInventory = pharmacyDao.getActiveInventoryByBranchDirect(cleanBranchId)
        if (activeInventory.isNotEmpty()) {
            return Result.failure(IllegalStateException("Cannot delete branch with active inventory (${activeInventory.size} items)."))
        }

        val remoteResult = remoteDataSource.deleteBranch(cleanBranchId)
        if (remoteResult.isSuccess) {
            pharmacyDao.deleteBranchAccessForBranch(cleanBranchId)
        }
        return remoteResult
    }

    suspend fun deleteBranch(branchId: String): Result<Unit> = deleteBranch("", branchId)

    suspend fun deleteDeviceNode(nodeId: String): Result<Unit> =
        remoteDataSource.deleteDeviceNode(nodeId)

    suspend fun appointManager(
        callerUid: String,
        branchId: String,
        branchName: String,
        pharmacistUid: String,
        pharmacistName: String,
        pharmacistEmail: String
    ): Result<Unit> {
        val cleanBranchId = branchId.trim()
        if (cleanBranchId.isBlank() || pharmacistUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch ID and pharmacist UID cannot be blank."))
        }
        if (callerUid.isNotBlank()) {
            val isAuth = isUserAuthorizedForBranchAdmin(callerUid, cleanBranchId)
            if (!isAuth) {
                return Result.failure(SecurityException("Unauthorized: Caller is not authorized to appoint a manager for branch $cleanBranchId."))
            }
        }
        val remoteResult = remoteDataSource.appointManager(cleanBranchId, branchName, pharmacistUid, pharmacistName, pharmacistEmail)
        if (remoteResult.isSuccess) {
            val localUser = pharmacyDao.getUserByGlobalId(pharmacistUid)
            if (localUser != null) {
                pharmacyDao.updateUser(localUser.copy(role = "Branch Manager", isActive = true, updatedAt = System.currentTimeMillis()))
                ensureUserBranchAccess(localUser.id, cleanBranchId, isPrimary = false)
            }
        }
        return remoteResult
    }

    suspend fun appointManager(
        branchId: String,
        branchName: String,
        pharmacistUid: String,
        pharmacistName: String,
        pharmacistEmail: String
    ): Result<Unit> = appointManager("", branchId, branchName, pharmacistUid, pharmacistName, pharmacistEmail)

    suspend fun switchActiveBranch(uid: String, branchId: String, branchName: String): Result<Unit> {
        val cleanUid = uid.trim()
        val cleanBranchId = branchId.trim()
        if (cleanUid.isBlank() || cleanBranchId.isBlank()) {
            return Result.failure(IllegalArgumentException("User UID and branch ID cannot be blank."))
        }

        // Branch membership is the authoritative local authorization boundary.
        // Fail closed before attempting to mutate the remote active-branch context.
        if (!isUserAuthorizedForBranch(cleanUid, cleanBranchId)) {
            return Result.failure(
                SecurityException("Unauthorized: User is not authorized for branch " + cleanBranchId + ".")
            )
        }

        return remoteDataSource.switchActiveBranch(cleanUid, cleanBranchId, branchName)
    }

    suspend fun updateBranchDetails(
        callerUid: String,
        branchId: String,
        newName: String,
        newLga: String,
        newState: String
    ): Result<Unit> {
        val cleanBranchId = branchId.trim()
        if (cleanBranchId.isBlank() || newName.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch ID and name cannot be blank."))
        }
        if (callerUid.isNotBlank()) {
            val isAuth = isUserAuthorizedForBranchAdmin(callerUid, cleanBranchId)
            if (!isAuth) {
                return Result.failure(SecurityException("Unauthorized: Caller is not authorized to modify details of branch $cleanBranchId."))
            }
        }
        return remoteDataSource.updateBranchDetails(cleanBranchId, newName, newLga, newState)
    }

    suspend fun updateBranchDetails(branchId: String, newName: String, newLga: String, newState: String): Result<Unit> =
        updateBranchDetails("", branchId, newName, newLga, newState)

    suspend fun updateBranchFeatures(
        callerUid: String,
        branchId: String,
        features: Map<String, Boolean>
    ): Result<Unit> {
        val cleanBranchId = branchId.trim()
        if (cleanBranchId.isBlank()) {
            return Result.failure(IllegalArgumentException("Branch ID cannot be blank."))
        }
        if (callerUid.isNotBlank()) {
            val isAuth = isUserAuthorizedForBranchAdmin(callerUid, cleanBranchId)
            if (!isAuth) {
                return Result.failure(SecurityException("Unauthorized: Caller is not authorized to modify features of branch $cleanBranchId."))
            }
        }
        return remoteDataSource.updateBranchFeatures(cleanBranchId, features)
    }

    suspend fun updateBranchFeatures(branchId: String, features: Map<String, Boolean>): Result<Unit> =
        updateBranchFeatures("", branchId, features)

    suspend fun linkLegacyBranchToOwnedPharmacy(callerUid: String, branchId: String, branchName: String): Result<String> {
        val cleanBranchId = branchId.trim()
        if (cleanBranchId.isBlank() || callerUid.isBlank()) {
            return Result.failure(IllegalArgumentException("An authenticated user and branch are required."))
        }
        val branch = remoteDataSource.getDocument("branches", cleanBranchId).getOrElse { return Result.failure(it) }
            ?: return Result.failure(NoSuchElementException("Branch not found."))
        if ((branch["createdBy"] as? String)?.trim() != callerUid) {
            return Result.failure(SecurityException("Only the original branch creator can establish its pharmacy identity."))
        }
        return remoteDataSource.linkLegacyBranchToOwnedPharmacy(cleanBranchId, branchName.trim())
    }

    suspend fun deletePharmacist(pharmacistUid: String, branchId: String?, role: String?): Result<Unit> {
        val remoteResult = remoteDataSource.deletePharmacist(pharmacistUid, branchId, role)
        if (remoteResult.isSuccess) {
            val localUser = pharmacyDao.getUserByGlobalId(pharmacistUid)
            if (localUser != null) {
                if (!branchId.isNullOrBlank()) {
                    pharmacyDao.deleteUserBranchAccess(localUser.id, branchId)
                    val remaining = pharmacyDao.getUserBranchAccessDirect(localUser.id)
                    if (remaining.isEmpty()) {
                        pharmacyDao.updateUser(localUser.copy(isActive = false, updatedAt = System.currentTimeMillis()))
                    }
                } else {
                    pharmacyDao.deleteAllUserBranchAccess(localUser.id)
                    pharmacyDao.updateUser(localUser.copy(isActive = false, updatedAt = System.currentTimeMillis()))
                }
            }
        }
        return remoteResult
    }

    suspend fun syncSaleTransaction(request: SaleSyncRequest): SyncResult =
        remoteDataSource.syncSaleTransaction(request)

    // --- Outbox Operations ---
    suspend fun insertOutboxRecord(record: com.example.data.sync.SyncOutboxRecord): Long =
        pharmacyDao.insertOutboxRecord(record)

    suspend fun updateOutboxRecord(record: com.example.data.sync.SyncOutboxRecord) =
        pharmacyDao.updateOutboxRecord(record)

    suspend fun deleteOutboxRecordById(id: Int) =
        pharmacyDao.deleteOutboxRecordById(id)

    suspend fun getPendingOutboxRecords(): List<com.example.data.sync.SyncOutboxRecord> =
        pharmacyDao.getPendingOutboxRecords()

    fun getOutboxRecordsForBranch(branchId: String): Flow<List<com.example.data.sync.SyncOutboxRecord>> =
        pharmacyDao.getOutboxRecordsForBranch(branchId)

    fun getActionableOutboxRecordsForBranch(branchId: String): Flow<List<com.example.data.sync.SyncOutboxRecord>> =
        pharmacyDao.getActionableOutboxRecordsForBranch(branchId)

    suspend fun getOutboxRecordByClientTxId(clientTxId: String): com.example.data.sync.SyncOutboxRecord? =
        pharmacyDao.getOutboxRecordByClientTxId(clientTxId)

    // --- Branch-Scoped Data Operations ---
    fun getCustomersForBranch(branchId: String): Flow<List<Customer>> =
        pharmacyDao.getCustomersForBranch(branchId)

    fun getInventoryForBranch(branchId: String): Flow<List<InventoryItem>> =
        pharmacyDao.getInventoryForBranch(branchId)

    fun getInventoryBatchesForBranch(branchId: String): Flow<List<InventoryBatch>> =
        pharmacyDao.getInventoryBatchesForBranch(branchId)

    fun getLowStockItemsForBranch(branchId: String): Flow<List<InventoryItem>> =
        pharmacyDao.getLowStockItemsForBranch(branchId)

    fun getOperationTasksForBranch(branchId: String): Flow<List<OperationTask>> =
        pharmacyDao.getOperationTasksForBranch(branchId)

    fun getReceiptsForBranch(branchId: String): Flow<List<Receipt>> =
        pharmacyDao.getReceiptsForBranch(branchId)

    fun getMedicationSalesForBranch(branchId: String): Flow<List<MedicationSale>> =
        pharmacyDao.getMedicationSalesForBranch(branchId)

    suspend fun getMedicationSaleByClientTransactionId(clientTxId: String): MedicationSale? =
        pharmacyDao.getMedicationSaleByClientTransactionId(clientTxId)

    fun getClinicalInterventionsForBranch(branchId: String): Flow<List<ClinicalIntervention>> =
        pharmacyDao.getClinicalInterventionsForBranch(branchId)

    fun getCustomerMedicationsForBranch(branchId: String): Flow<List<CustomerMedication>> =
        pharmacyDao.getCustomerMedicationsForBranch(branchId)

    fun getInventoryLedgerEntriesForBranch(branchId: String): Flow<List<InventoryLedgerEntry>> =
        pharmacyDao.getInventoryLedgerEntriesForBranch(branchId)

    suspend fun logOutboundSms(logData: Map<String, Any?>): Result<Unit> =
        remoteDataSource.logOutboundSms(logData)

    // --- Operation Tasks ---
    val allOperationTasks: Flow<List<OperationTask>> = pharmacyDao.getAllOperationTasks()

    suspend fun insertOperationTask(task: OperationTask) {
        pharmacyDao.insertOperationTask(task)
    }

    suspend fun getOperationTaskById(id: Int): OperationTask? {
        return pharmacyDao.getOperationTaskById(id)
    }

    suspend fun updateOperationTask(task: OperationTask) {
        pharmacyDao.updateOperationTask(task)
    }

    suspend fun deleteOperationTask(task: OperationTask) {
        pharmacyDao.deleteOperationTask(task)
    }

    // --- Receipts ---
    val allReceipts: Flow<List<Receipt>> = pharmacyDao.getAllReceipts()

    suspend fun insertReceipt(receipt: Receipt) {
        pharmacyDao.insertReceipt(receipt)
    }

    suspend fun updateReceipt(receipt: Receipt) {
        pharmacyDao.updateReceipt(receipt)
    }

    suspend fun deleteReceipt(receipt: Receipt) {
        pharmacyDao.deleteReceipt(receipt)
    }

    // --- Inventory Operations ---
    val allInventoryItems: Flow<List<InventoryItem>> = pharmacyDao.getAllInventoryItems()
    val lowStockItems: Flow<List<InventoryItem>> = pharmacyDao.getLowStockItems()

    suspend fun getInventoryItemByName(name: String): InventoryItem? {
        return pharmacyDao.getInventoryItemByName(name)
    }

    suspend fun getInventoryItemsByName(name: String): List<InventoryItem> {
        return pharmacyDao.getInventoryItemsByName(name)
    }

    suspend fun getInventoryItemById(id: Int): InventoryItem? {
        return pharmacyDao.getInventoryItemById(id)
    }

    suspend fun insertInventoryItem(item: InventoryItem): Long {
        return pharmacyDao.insertInventoryItem(item)
    }

    suspend fun updateInventoryItem(item: InventoryItem) {
        pharmacyDao.updateInventoryItem(item)
    }

    suspend fun deleteInventoryItem(item: InventoryItem) {
        pharmacyDao.deleteInventoryItem(item)
    }

    suspend fun deleteInventoryItemById(id: Int) {
        pharmacyDao.deleteInventoryItemById(id)
    }


    // --- Daily Prescription Vol Operations ---
    val allPrescriptionVolumes: Flow<List<DailyPrescriptionVolume>> = pharmacyDao.getAllPrescriptionVolumes()

    suspend fun insertPrescriptionVolume(volume: DailyPrescriptionVolume) {
        pharmacyDao.insertPrescriptionVolume(volume)
    }

    suspend fun deletePrescriptionVolume(volume: DailyPrescriptionVolume) {
        pharmacyDao.deletePrescriptionVolume(volume)
    }


    // --- Customer Alerts Operations ---
    val allCustomerAlerts: Flow<List<CustomerAlert>> = pharmacyDao.getAllCustomerAlerts()

    suspend fun insertCustomerAlert(alert: CustomerAlert) {
        pharmacyDao.insertCustomerAlert(alert)
    }

    suspend fun insertCustomerAlertAndOutbox(
        alert: CustomerAlert,
        outbox: com.example.data.sync.SyncOutboxRecord
    ): Long = pharmacyDao.insertCustomerAlertAndOutbox(alert, outbox)

    suspend fun updateCustomerAlert(alert: CustomerAlert) {
        pharmacyDao.updateCustomerAlert(alert)
    }

    suspend fun deleteCustomerAlert(alert: CustomerAlert) {
        pharmacyDao.deleteCustomerAlert(alert)
    }

    suspend fun deleteCustomerAlertById(id: Int) {
        pharmacyDao.deleteCustomerAlertById(id)
    }

    // --- Customers ---
    val allCustomers: Flow<List<Customer>> = pharmacyDao.getAllCustomers()

    suspend fun getCustomerById(id: Int): Customer? {
        return pharmacyDao.getCustomerById(id)
    }

    suspend fun insertCustomer(customer: Customer): Int {
        return pharmacyDao.insertCustomer(customer).toInt()
    }

    suspend fun updateCustomer(customer: Customer) {
        pharmacyDao.updateCustomer(customer)
    }

    suspend fun deleteCustomer(customer: Customer) {
        pharmacyDao.deleteCustomer(customer)
    }

    // --- Customer Meds ---
    val allCustomerMedications: Flow<List<CustomerMedication>> = pharmacyDao.getAllCustomerMedications()

    fun getMedicationsForCustomer(customerId: Int): Flow<List<CustomerMedication>> {
        return pharmacyDao.getMedicationsForCustomer(customerId)
    }

    suspend fun insertCustomerMedication(medication: CustomerMedication): Int {
        return pharmacyDao.insertCustomerMedication(medication).toInt()
    }

    suspend fun updateCustomerMedication(medication: CustomerMedication) {
        pharmacyDao.updateCustomerMedication(medication)
    }

    suspend fun deleteCustomerMedication(medication: CustomerMedication) {
        pharmacyDao.deleteCustomerMedication(medication)
    }

    // --- Clinical Interventions ---
    val allClinicalInterventions: Flow<List<ClinicalIntervention>> = pharmacyDao.getAllClinicalInterventions()

    fun getClinicalInterventionsForCustomer(customerId: Int): Flow<List<ClinicalIntervention>> {
        return pharmacyDao.getClinicalInterventionsForCustomer(customerId)
    }

    suspend fun getClinicalInterventionById(id: Int): ClinicalIntervention? {
        return pharmacyDao.getClinicalInterventionById(id)
    }

    suspend fun getClinicalInterventionByClientTxId(clientTransactionId: String): ClinicalIntervention? {
        return pharmacyDao.getClinicalInterventionByClientTxId(clientTransactionId)
    }

    suspend fun getCustomerAlertByClientTxId(clientTransactionId: String): CustomerAlert? {
        return pharmacyDao.getCustomerAlertByClientTxId(clientTransactionId)
    }

    suspend fun insertClinicalIntervention(intervention: ClinicalIntervention): Int {
        return pharmacyDao.insertClinicalIntervention(intervention).toInt()
    }

    suspend fun updateClinicalIntervention(intervention: ClinicalIntervention) {
        pharmacyDao.updateClinicalIntervention(intervention)
    }

    suspend fun deleteClinicalIntervention(intervention: ClinicalIntervention) {
        pharmacyDao.deleteClinicalIntervention(intervention)
    }
    
    // --- Medication Sales ---
    val allMedicationSales: Flow<List<MedicationSale>> = pharmacyDao.getAllMedicationSales()

    suspend fun insertMedicationSale(sale: MedicationSale) {
        pharmacyDao.insertMedicationSale(sale)
    }

    // --- Rescue Listings ---
    val allRescueListings: Flow<List<RescueListing>> = pharmacyDao.getAllRescueListings()

    suspend fun getRescueListingByFirestoreId(firestoreId: String): RescueListing? {
        return pharmacyDao.getRescueListingByFirestoreId(firestoreId)
    }

    suspend fun deleteRescueListingByFirestoreId(firestoreId: String) {
        pharmacyDao.deleteRescueListingByFirestoreId(firestoreId)
    }

    suspend fun insertRescueListing(listing: RescueListing) {
        pharmacyDao.insertRescueListing(listing)
    }

    suspend fun updateRescueListing(listing: RescueListing) {
        pharmacyDao.updateRescueListing(listing)
    }

    // --- Admin Audit Logs ---
    val allAdminAuditLogs: Flow<List<AdminAuditLog>> = pharmacyDao.getAllAdminAuditLogs()

    suspend fun insertAdminAuditLog(log: AdminAuditLog) {
        pharmacyDao.insertAdminAuditLog(log)
    }

    // --- Inventory Batches ---
    val allInventoryBatches: Flow<List<InventoryBatch>> = pharmacyDao.getAllInventoryBatches()

    suspend fun getBatchById(id: Int): InventoryBatch? {
        return pharmacyDao.getBatchById(id)
    }

    suspend fun getBatchByIdAndBranchDirect(id: Int, branchId: String): InventoryBatch? {
        return pharmacyDao.getBatchByIdAndBranchDirect(id, branchId)
    }

    fun getBatchesForBranch(branchId: String): Flow<List<InventoryBatch>> {
        return pharmacyDao.getBatchesForBranch(branchId)
    }

    suspend fun getBatchesForBranchDirect(branchId: String): List<InventoryBatch> {
        return pharmacyDao.getBatchesForBranchDirect(branchId)
    }

    fun getBatchesForItemAndBranch(itemId: Int, branchId: String): Flow<List<InventoryBatch>> {
        return pharmacyDao.getBatchesForItemAndBranch(itemId, branchId)
    }

    suspend fun getBatchesForItemAndBranchDirect(itemId: Int, branchId: String): List<InventoryBatch> {
        return pharmacyDao.getBatchesForItemAndBranchDirect(itemId, branchId)
    }

    fun getActiveBatchesForItemAndBranch(itemId: Int, branchId: String): Flow<List<InventoryBatch>> {
        return pharmacyDao.getActiveBatchesForItemAndBranch(itemId, branchId)
    }

    suspend fun getActiveBatchesForItemAndBranchDirect(itemId: Int, branchId: String): List<InventoryBatch> {
        return pharmacyDao.getActiveBatchesForItemAndBranchDirect(itemId, branchId)
    }

    suspend fun getBatchByGlobalId(globalId: String): InventoryBatch? {
        return pharmacyDao.getBatchByGlobalId(globalId)
    }

    suspend fun getBatchByBranchAndGlobalId(branchId: String, globalId: String): InventoryBatch? {
        return pharmacyDao.getBatchByBranchAndGlobalId(branchId, globalId)
    }

    suspend fun getBatchByBranchItemAndBatchNumber(branchId: String, itemId: Int, batchNumber: String): InventoryBatch? {
        return pharmacyDao.getBatchByBranchItemAndBatchNumber(branchId, itemId, batchNumber)
    }

    fun getBatchesForItem(itemId: Int): Flow<List<InventoryBatch>> {
        return pharmacyDao.getBatchesForItem(itemId)
    }

    fun getActiveBatchesForItem(itemId: Int): Flow<List<InventoryBatch>> {
        return pharmacyDao.getActiveBatchesForItem(itemId)
    }

    suspend fun getBatchByItemAndBatchNumber(itemId: Int, batchNumber: String): InventoryBatch? {
        return pharmacyDao.getBatchByItemAndBatchNumber(itemId, batchNumber)
    }

    suspend fun insertInventoryBatch(batch: InventoryBatch): Long {
        if (batch.stockQuantity < 0) {
            throw IllegalArgumentException("Batch stockQuantity cannot be negative: ${batch.stockQuantity}")
        }
        return pharmacyDao.insertInventoryBatch(batch)
    }

    suspend fun insertInventoryBatches(batches: List<InventoryBatch>): List<Long> {
        for (b in batches) {
            if (b.stockQuantity < 0) {
                throw IllegalArgumentException("Batch stockQuantity cannot be negative: ${b.stockQuantity}")
            }
        }
        return pharmacyDao.insertInventoryBatches(batches)
    }

    suspend fun updateInventoryBatch(batch: InventoryBatch) {
        if (batch.stockQuantity < 0) {
            throw IllegalArgumentException("Batch stockQuantity cannot be negative: ${batch.stockQuantity}")
        }
        pharmacyDao.updateInventoryBatch(batch)
    }

    suspend fun deleteInventoryBatch(batch: InventoryBatch) {
        pharmacyDao.deleteInventoryBatch(batch)
    }

    suspend fun deleteInventoryBatchById(id: Int) {
        pharmacyDao.deleteInventoryBatchById(id)
    }

    // --- Outbound SMS Logs ---
    val allSmsLogs: Flow<List<OutboundSmsLog>> = pharmacyDao.getAllSmsLogs()

    fun getSmsLogsForBranch(branchId: String): Flow<List<OutboundSmsLog>> = pharmacyDao.getSmsLogsForBranch(branchId)

    suspend fun getSmsLogById(id: Int): OutboundSmsLog? = pharmacyDao.getSmsLogById(id)

    suspend fun getSmsLogByClientTxId(clientTxId: String): OutboundSmsLog? = pharmacyDao.getSmsLogByClientTransactionId(clientTxId)

    suspend fun getSmsLogByGlobalId(globalId: String): OutboundSmsLog? = pharmacyDao.getSmsLogByGlobalId(globalId)

    val messagingTransportManager: com.example.transport.CarefluxMessagingTransportManager
        get() = com.example.transport.CarefluxMessagingTransportManager(
            dao = pharmacyDao,
            transportGateway = testMessagingTransportGateway ?: Companion.testMessagingTransportGateway ?: com.example.transport.CarefluxBackendMessagingTransport()
        )

    suspend fun requestOutboundMessageApproval(
        messageGlobalId: String,
        branchId: String,
        originatingUserUid: String,
        recipientPhone: String,
        messageContent: String,
        channel: String = "SMS",
        messageType: String = "General",
        templateReference: String? = null,
        templateVariablesJson: String? = null,
        forceOverrideQuietHours: Boolean = false,
        notes: String? = null
    ): com.example.transport.TransportApprovalResult {
        return messagingTransportManager.executeMessageApproval(
            messageGlobalId = messageGlobalId,
            branchId = branchId,
            originatingUserUid = originatingUserUid,
            recipientPhone = recipientPhone,
            messageContent = messageContent,
            channel = channel,
            messageType = messageType,
            templateReference = templateReference,
            templateVariablesJson = templateVariablesJson,
            forceOverrideQuietHours = forceOverrideQuietHours,
            notes = notes
        )
    }

    suspend fun executeOutboundMessageDispatch(request: com.example.transport.OutboundMessageRequest): com.example.transport.TransportDispatchResult {
        return messagingTransportManager.executeOutboundMessageDispatch(request)
    }

    suspend fun reconcileDeliveryStatus(logId: Int, userUid: String, branchId: String): com.example.transport.DeliveryStatusResult {
        return messagingTransportManager.reconcileDeliveryStatus(logId, userUid, branchId)
    }

    suspend fun retryFailedMessageDispatch(logId: Int, userUid: String, branchId: String): com.example.transport.TransportDispatchResult {
        return messagingTransportManager.retryTransientFailure(logId = logId, userUid = userUid, branchId = branchId)
    }

    suspend fun queueOutboundMessageOffline(
        messageLog: OutboundSmsLog,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long {
        return pharmacyDao.executeOutboundMessageInitiateTransaction(
            messageLog = messageLog,
            branchId = branchId,
            userUid = userUid,
            clientTransactionId = clientTransactionId,
            outboxRecord = outboxRecord
        )
    }

    suspend fun insertSmsLog(log: OutboundSmsLog): Long {
        return pharmacyDao.insertSmsLog(log)
    }

    suspend fun updateSmsLog(log: OutboundSmsLog) {
        pharmacyDao.updateSmsLog(log)
    }

    suspend fun clearSmsLogsForBranch(branchId: String) {
        require(branchId.isNotBlank()) { "Branch ID is required to clear communication history" }
        pharmacyDao.clearSmsLogsForBranch(branchId)
    }

    suspend fun clearSmsLogs() {
        pharmacyDao.clearSmsLogs()
    }

    // --- Expiry Alert Claims ---
    val allExpiryAlertClaims: Flow<List<ExpiryAlertClaim>> = pharmacyDao.getAllExpiryAlertClaims()

    suspend fun insertExpiryAlertClaim(claim: ExpiryAlertClaim) {
        pharmacyDao.insertExpiryAlertClaim(claim)
    }

    // --- Organizations ---
    val organization: Flow<Organization?> = pharmacyDao.getOrganization()

    suspend fun insertOrganization(org: Organization): Long {
        return pharmacyDao.insertOrganization(org)
    }

    // --- Users & Access ---
    val allUsers: Flow<List<User>> = pharmacyDao.getAllUsers()

    suspend fun getUserById(id: Int): User? = pharmacyDao.getUserById(id)

    suspend fun getUserByPhone(phone: String): User? = pharmacyDao.getUserByPhone(phone)

    suspend fun getUserByGlobalId(globalId: String): User? = pharmacyDao.getUserByGlobalId(globalId)

    suspend fun insertUser(user: User): Long = pharmacyDao.insertUser(user)

    suspend fun updateUser(user: User) = pharmacyDao.updateUser(user)

    fun getUserBranchAccess(userId: Int): Flow<List<UserBranchAccess>> = pharmacyDao.getUserBranchAccess(userId)

    suspend fun getUserBranchAccessDirect(userId: Int): List<UserBranchAccess> = pharmacyDao.getUserBranchAccessDirect(userId)

    suspend fun getUserBranchAccessForBranch(userId: Int, branchId: String): UserBranchAccess? =
        pharmacyDao.getUserBranchAccessForBranch(userId, branchId)

    fun getUserBranchAccessByGlobalId(userGlobalId: String): Flow<List<UserBranchAccess>> =
        pharmacyDao.getUserBranchAccessByGlobalId(userGlobalId)

    suspend fun getUserBranchAccessByGlobalIdDirect(userGlobalId: String): List<UserBranchAccess> =
        pharmacyDao.getUserBranchAccessByGlobalIdDirect(userGlobalId)

    suspend fun insertUserBranchAccess(access: UserBranchAccess): Long = pharmacyDao.insertUserBranchAccess(access)

    suspend fun isUserAuthorizedForBranch(userGlobalId: String, branchId: String): Boolean {
        if (userGlobalId.isBlank() || branchId.isBlank()) return false

        // A failed remote admin lookup must not prevent an independently
        // verifiable local branch assignment from authorizing offline work.
        // Remote uncertainty never grants admin privileges.
        val isSystemAdmin = runCatching {
            getPharmacistIsSystemAdmin(userGlobalId)
        }.getOrDefault(false)
        if (isSystemAdmin) return true

        val user = pharmacyDao.getUserByGlobalId(userGlobalId) ?: return false
        if (!user.isActive) return false
        return pharmacyDao.getUserBranchAccessForBranch(user.id, branchId) != null
    }

    suspend fun isUserAuthorizedForBranchAdmin(userGlobalId: String, branchId: String): Boolean {
        if (userGlobalId.isBlank() || branchId.isBlank()) return false
        if (getPharmacistIsSystemAdmin(userGlobalId)) return true

        // The branch creator remains an administrator even if another pharmacist
        // is later appointed as Branch Manager. The server-side Firestore rules
        // enforce the same creator/manager distinction.
        val branch = remoteDataSource.getDocument("branches", branchId).getOrNull()
        val createdBy = (branch?.get("createdBy") as? String)?.trim()
        val managerId = (branch?.get("managerId") as? String)?.trim()
        if (createdBy == userGlobalId || managerId == userGlobalId) return true

        val user = pharmacyDao.getUserByGlobalId(userGlobalId) ?: return false
        if (!user.isActive) return false
        val role = user.role
        val access = pharmacyDao.getUserBranchAccessForBranch(user.id, branchId) ?: return false
        return access != null && (
            role.equals("Branch Manager", ignoreCase = true) ||
            role.equals("BRANCH_MANAGER", ignoreCase = true)
        )
    }

    suspend fun deleteBranchAccessForBranch(branchId: String): Int =
        pharmacyDao.deleteBranchAccessForBranch(branchId)

    suspend fun deleteUserBranchAccess(userId: Int, branchId: String): Int =
        pharmacyDao.deleteUserBranchAccess(userId, branchId)

    suspend fun deleteAllUserBranchAccess(userId: Int): Int =
        pharmacyDao.deleteAllUserBranchAccess(userId)

    suspend fun updateLocalUser(user: User) {
        pharmacyDao.updateUser(user)
    }

    suspend fun getOrCreateLocalUser(
        globalId: String,
        fullName: String = "Staff Pharmacist",
        phoneNumber: String = "+2348000000000",
        role: String = "Pharmacist"
    ): User {
        val existing = pharmacyDao.getUserByGlobalId(globalId)
        if (existing != null) return existing
        val newUser = User(
            globalId = globalId,
            fullName = fullName.ifBlank { "Staff Pharmacist" },
            phoneNumber = phoneNumber.ifBlank { "+2348000000000" },
            role = role.ifBlank { "Pharmacist" }
        )
        val id = pharmacyDao.insertUser(newUser)
        return newUser.copy(id = id.toInt())
    }

    suspend fun ensureUserBranchAccess(userId: Int, branchId: String, isPrimary: Boolean = false): UserBranchAccess {
        val existing = pharmacyDao.getUserBranchAccessForBranch(userId, branchId)
        if (existing != null) return existing
        val newAccess = UserBranchAccess(
            userId = userId,
            branchId = branchId,
            isPrimary = isPrimary,
            grantedAt = System.currentTimeMillis()
        )
        val id = pharmacyDao.insertUserBranchAccess(newAccess)
        return newAccess.copy(id = id.toInt())
    }

    fun observeUserBranchAccessRemote(uid: String): Flow<List<Map<String, Any>>> =
        remoteDataSource.observeUserBranchAccess(uid)

    suspend fun getUserBranchAccessRemote(uid: String): Result<List<Map<String, Any>>> =
        remoteDataSource.getUserBranchAccessRemote(uid)

    suspend fun saveUserBranchAccessRemote(uid: String, branchId: String, data: Map<String, Any?>): Result<Unit> =
        remoteDataSource.saveUserBranchAccessRemote(uid, branchId, data)

    // --- Customer Branch ---
    fun getCustomerBranches(customerId: Int): Flow<List<CustomerBranch>> = pharmacyDao.getCustomerBranches(customerId)

    suspend fun getCustomerBranchDirect(customerId: Int, branchId: String): CustomerBranch? =
        pharmacyDao.getCustomerBranchDirect(customerId, branchId)

    suspend fun insertCustomerBranch(cb: CustomerBranch): Long = pharmacyDao.insertCustomerBranch(cb)

    // --- Double-Entry Inventory Ledger ---
    val allInventoryLedgerEntries: Flow<List<InventoryLedgerEntry>> = pharmacyDao.getAllInventoryLedgerEntries()

    fun getLedgerEntriesByItem(itemId: Int): Flow<List<InventoryLedgerEntry>> = pharmacyDao.getLedgerEntriesByItem(itemId)

    suspend fun getLedgerEntryByReferenceId(referenceId: String): InventoryLedgerEntry? =
        pharmacyDao.getLedgerEntryByReferenceId(referenceId)

    suspend fun insertInventoryLedgerEntry(entry: InventoryLedgerEntry): Long = pharmacyDao.insertInventoryLedgerEntry(entry)

    // --- Phase 27.12 & 27.14: Commerce & Finance Operations ---
    suspend fun executeMultiItemCheckoutTransaction(
        saleTransaction: SaleTransaction,
        saleLinesWithAllocations: List<Pair<SaleLineItem, List<SaleLineBatchAllocation>>>,
        updatedBatches: List<InventoryBatch>,
        ledgerEntries: List<InventoryLedgerEntry>,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>,
        initialPayment: PaymentTransaction? = null
    ) {
        pharmacyDao.executeMultiItemCheckoutTransaction(
            saleTransaction,
            saleLinesWithAllocations,
            updatedBatches,
            ledgerEntries,
            outboxRecords,
            initialPayment
        )
    }

    suspend fun executeSaleReturnTransaction(
        returnTransactionId: String,
        originalSaleTransactionId: String,
        branchId: String,
        userUid: String,
        restoredBatches: List<InventoryBatch>,
        ledgerEntries: List<InventoryLedgerEntry>,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>,
        refundPayment: PaymentTransaction? = null,
        returnSaleTransaction: SaleTransaction? = null
    ) {
        pharmacyDao.executeSaleReturnTransaction(
            returnTransactionId,
            originalSaleTransactionId,
            branchId,
            userUid,
            restoredBatches,
            ledgerEntries,
            outboxRecords,
            refundPayment,
            returnSaleTransaction
        )
    }

    suspend fun executePaymentTransaction(
        payment: PaymentTransaction,
        updatedSaleTransaction: SaleTransaction? = null,
        ledgerEntries: List<InventoryLedgerEntry> = emptyList(),
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord> = emptyList()
    ) {
        pharmacyDao.executePaymentTransaction(
            payment,
            updatedSaleTransaction,
            ledgerEntries,
            outboxRecords
        )
    }

    suspend fun executeInvoiceSettlementTransaction(
        receipt: Receipt,
        saleTransaction: SaleTransaction?,
        payment: PaymentTransaction?,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>
    ) {
        pharmacyDao.executeInvoiceSettlementTransaction(
            receipt,
            saleTransaction,
            payment,
            outboxRecords
        )
    }

    suspend fun insertPaymentTransaction(paymentTransaction: PaymentTransaction): Long =
        pharmacyDao.insertPaymentTransaction(paymentTransaction)

    suspend fun getPaymentSequence(clientTxId: String, branchId: String): PaymentSequence? =
        pharmacyDao.getPaymentSequence(clientTxId, branchId)

    suspend fun insertPaymentSequence(sequence: PaymentSequence): Long =
        pharmacyDao.insertPaymentSequence(sequence)

    suspend fun updatePaymentSequence(sequence: PaymentSequence) =
        pharmacyDao.updatePaymentSequence(sequence)

    suspend fun allocateNextPaymentSequence(clientTxId: String, branchId: String, paymentGlobalId: String = ""): Int =
        pharmacyDao.allocateNextPaymentSequence(clientTxId, branchId, paymentGlobalId)

    suspend fun reconcilePaymentSequence(clientTxId: String, branchId: String, paymentGlobalId: String) =
        pharmacyDao.reconcilePaymentSequence(clientTxId, branchId, paymentGlobalId)

    suspend fun getPaymentTransactionByGlobalId(paymentGlobalId: String): PaymentTransaction? =
        pharmacyDao.getPaymentTransactionByGlobalId(paymentGlobalId)

    suspend fun getPaymentsForTransaction(clientTxId: String): List<PaymentTransaction> =
        pharmacyDao.getPaymentsForTransaction(clientTxId)

    fun observePaymentsForTransaction(clientTxId: String): Flow<List<PaymentTransaction>> =
        pharmacyDao.observePaymentsForTransaction(clientTxId)

    fun getPaymentsForBranch(branchId: String): Flow<List<PaymentTransaction>> =
        pharmacyDao.getPaymentsForBranch(branchId)

    fun getPaymentsForCustomerAndBranch(customerId: Int, branchId: String): Flow<List<PaymentTransaction>> =
        pharmacyDao.getPaymentsForCustomerAndBranch(customerId, branchId)

    suspend fun updateSaleTransaction(saleTransaction: SaleTransaction) =
        pharmacyDao.updateSaleTransaction(saleTransaction)

    suspend fun getSaleTransactionByClientTransactionId(clientTxId: String): SaleTransaction? =
        pharmacyDao.getSaleTransactionByClientTransactionId(clientTxId)

    suspend fun getSaleTransactionById(id: Long): SaleTransaction? =
        pharmacyDao.getSaleTransactionById(id)

    fun getSaleTransactionsForBranch(branchId: String): Flow<List<SaleTransaction>> =
        pharmacyDao.getSaleTransactionsForBranch(branchId)

    val allSaleTransactions: Flow<List<SaleTransaction>> =
        pharmacyDao.getAllSaleTransactions()

    suspend fun getSaleLineItemsByTransactionId(saleTransactionId: Long): List<SaleLineItem> =
        pharmacyDao.getSaleLineItemsByTransactionId(saleTransactionId)

    suspend fun getSaleLineItemsByClientTransactionId(clientTxId: String): List<SaleLineItem> =
        pharmacyDao.getSaleLineItemsByClientTransactionId(clientTxId)

    fun getSaleLineItemsForBranch(branchId: String): Flow<List<SaleLineItem>> =
        pharmacyDao.getSaleLineItemsForBranch(branchId)

    suspend fun getBatchAllocationsByLineItemId(lineItemId: Long): List<SaleLineBatchAllocation> =
        pharmacyDao.getBatchAllocationsByLineItemId(lineItemId)

    suspend fun getBatchAllocationsByClientTransactionId(clientTxId: String): List<SaleLineBatchAllocation> =
        pharmacyDao.getBatchAllocationsByClientTransactionId(clientTxId)

    suspend fun claimDispenseSessionWithOutboxes(
        sessionId: String,
        branchId: String,
        actorUid: String,
        actorName: String,
        sessionOutbox: com.example.data.sync.SyncOutboxRecord,
        activity: DispenseActivity,
        activityOutbox: com.example.data.sync.SyncOutboxRecord
    ): DispenseSession =
        pharmacyDao.claimDispenseSessionWithOutboxes(
            sessionId, branchId, actorUid, actorName, sessionOutbox, activity, activityOutbox
        )

    suspend fun releaseDispenseSessionWithOutboxes(
        sessionId: String,
        branchId: String,
        actorUid: String,
        allowManagerOverride: Boolean,
        sessionOutbox: com.example.data.sync.SyncOutboxRecord,
        activity: DispenseActivity,
        activityOutbox: com.example.data.sync.SyncOutboxRecord
    ): DispenseSession =
        pharmacyDao.releaseDispenseSessionWithOutboxes(
            sessionId, branchId, actorUid, allowManagerOverride, sessionOutbox, activity, activityOutbox
        )

    suspend fun cancelDispenseSessionWithOutboxes(
        sessionId: String, branchId: String, actorUid: String, allowManagerOverride: Boolean,
        sessionOutbox: com.example.data.sync.SyncOutboxRecord, activity: DispenseActivity,
        activityOutbox: com.example.data.sync.SyncOutboxRecord
    ): DispenseSession = pharmacyDao.cancelDispenseSessionWithOutboxes(
        sessionId, branchId, actorUid, allowManagerOverride, sessionOutbox, activity, activityOutbox
    )

    suspend fun ingestRemoteDispenseSession(session: DispenseSession): Boolean =
        pharmacyDao.executeRemoteDispenseSessionIngestionTransaction(session)

    suspend fun ingestRemoteDispenseItem(item: DispenseItem): Boolean =
        pharmacyDao.executeRemoteDispenseItemIngestionTransaction(item)

    suspend fun ingestRemoteDispenseActivity(activity: DispenseActivity): Boolean =
        pharmacyDao.executeRemoteDispenseActivityIngestionTransaction(activity)

    // ==========================================
    // PHASE 27.16: PROCUREMENT REPOSITORY OPERATIONS
    // ==========================================

    // --- Suppliers ---
    suspend fun insertSupplier(supplier: Supplier): Long = pharmacyDao.insertSupplier(supplier)
    suspend fun updateSupplier(supplier: Supplier) = pharmacyDao.updateSupplier(supplier)
    suspend fun deleteSupplier(supplier: Supplier) = pharmacyDao.deleteSupplier(supplier)
    suspend fun getSupplierById(id: Long): Supplier? = pharmacyDao.getSupplierById(id)
    suspend fun getSupplierByGlobalId(globalId: String): Supplier? = pharmacyDao.getSupplierByGlobalId(globalId)
    fun getSuppliersByBranch(branchId: String): Flow<List<Supplier>> = pharmacyDao.getSuppliersByBranch(branchId)
    suspend fun getSuppliersByBranchDirect(branchId: String): List<Supplier> = pharmacyDao.getSuppliersByBranchDirect(branchId)
    suspend fun getPurchaseOrderCountBySupplier(branchId: String, supplierId: Long): Int = pharmacyDao.getPurchaseOrderCountBySupplier(branchId, supplierId)

    suspend fun executeSupplierCreationTransaction(
        supplier: Supplier,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long = pharmacyDao.executeSupplierCreationTransaction(supplier, outboxRecord)

    suspend fun executeSupplierProfileUpdateTransaction(
        supplierId: Long,
        branchId: String,
        expectedVersion: Long,
        name: String,
        contactPerson: String,
        email: String,
        phone: String,
        address: String,
        paymentTerms: String,
        leadTimeDays: Int,
        now: Long,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) = pharmacyDao.executeSupplierProfileUpdateTransaction(
        supplierId, branchId, expectedVersion, name, contactPerson, email, phone, address, paymentTerms, leadTimeDays, now, outboxRecord
    )

    suspend fun executeSupplierStatusTransaction(
        supplierId: Long,
        branchId: String,
        expectedVersion: Long,
        isActive: Boolean,
        now: Long,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) = pharmacyDao.executeSupplierStatusTransaction(
        supplierId, branchId, expectedVersion, isActive, now, outboxRecord
    )

    suspend fun executeSupplierSafeDeletionTransaction(
        supplierId: Long,
        branchId: String,
        userUid: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) = pharmacyDao.executeSupplierSafeDeletionTransaction(
        supplierId, branchId, userUid, outboxRecord
    )

    // --- Purchase Orders ---
    suspend fun insertPurchaseOrder(po: PurchaseOrder): Long = pharmacyDao.insertPurchaseOrder(po)
    suspend fun updatePurchaseOrder(po: PurchaseOrder) = pharmacyDao.updatePurchaseOrder(po)
    suspend fun deletePurchaseOrder(po: PurchaseOrder) = pharmacyDao.deletePurchaseOrder(po)
    suspend fun getPurchaseOrderById(id: Long): PurchaseOrder? = pharmacyDao.getPurchaseOrderById(id)
    fun getPurchaseOrderByIdFlow(id: Long): Flow<PurchaseOrder?> = pharmacyDao.getPurchaseOrderByIdFlow(id)
    suspend fun getPurchaseOrderByGlobalId(poGlobalId: String): PurchaseOrder? = pharmacyDao.getPurchaseOrderByGlobalId(poGlobalId)
    suspend fun getPurchaseOrderByClientTransactionId(clientTransactionId: String): PurchaseOrder? = pharmacyDao.getPurchaseOrderByClientTransactionId(clientTransactionId)
    fun getPurchaseOrdersByBranch(branchId: String): Flow<List<PurchaseOrder>> = pharmacyDao.getPurchaseOrdersByBranch(branchId)
    suspend fun getPurchaseOrdersByBranchDirect(branchId: String): List<PurchaseOrder> = pharmacyDao.getPurchaseOrdersByBranchDirect(branchId)
    fun getPurchaseOrdersByStatus(branchId: String, status: String): Flow<List<PurchaseOrder>> = pharmacyDao.getPurchaseOrdersByStatus(branchId, status)

    // --- Purchase Order Lines ---
    suspend fun insertPurchaseOrderLine(line: PurchaseOrderLine): Long = pharmacyDao.insertPurchaseOrderLine(line)
    suspend fun insertPurchaseOrderLines(lines: List<PurchaseOrderLine>): List<Long> = pharmacyDao.insertPurchaseOrderLines(lines)
    suspend fun updatePurchaseOrderLine(line: PurchaseOrderLine) = pharmacyDao.updatePurchaseOrderLine(line)
    suspend fun getPurchaseOrderLineById(id: Long): PurchaseOrderLine? = pharmacyDao.getPurchaseOrderLineById(id)
    suspend fun getPurchaseOrderLineByGlobalId(lineGlobalId: String): PurchaseOrderLine? = pharmacyDao.getPurchaseOrderLineByGlobalId(lineGlobalId)
    suspend fun getPurchaseOrderLinesByPoId(poId: Long): List<PurchaseOrderLine> = pharmacyDao.getPurchaseOrderLinesByPoId(poId)
    fun getPurchaseOrderLinesByPoIdFlow(poId: Long): Flow<List<PurchaseOrderLine>> = pharmacyDao.getPurchaseOrderLinesByPoIdFlow(poId)
    suspend fun getPurchaseOrderLinesByPoGlobalId(poGlobalId: String): List<PurchaseOrderLine> = pharmacyDao.getPurchaseOrderLinesByPoGlobalId(poGlobalId)

    // --- Purchase Receipts ---
    suspend fun insertPurchaseReceiptRecord(receipt: PurchaseReceiptRecord): Long = pharmacyDao.insertPurchaseReceiptRecord(receipt)
    suspend fun getPurchaseReceiptById(id: Long): PurchaseReceiptRecord? = pharmacyDao.getPurchaseReceiptById(id)
    suspend fun getPurchaseReceiptByGlobalId(receiptGlobalId: String): PurchaseReceiptRecord? = pharmacyDao.getPurchaseReceiptByGlobalId(receiptGlobalId)
    suspend fun getPurchaseReceiptByClientTransactionId(clientTransactionId: String): PurchaseReceiptRecord? = pharmacyDao.getPurchaseReceiptByClientTransactionId(clientTransactionId)
    suspend fun getPurchaseReceiptsByPoId(poId: Long): List<PurchaseReceiptRecord> = pharmacyDao.getPurchaseReceiptsByPoId(poId)
    fun getPurchaseReceiptsByPoIdFlow(poId: Long): Flow<List<PurchaseReceiptRecord>> = pharmacyDao.getPurchaseReceiptsByPoIdFlow(poId)
    fun getPurchaseReceiptsByBranch(branchId: String): Flow<List<PurchaseReceiptRecord>> = pharmacyDao.getPurchaseReceiptsByBranch(branchId)

    // --- Atomic Procurement Transactions ---
    suspend fun executeAddLineToDraftPurchaseOrder(
        poId: Long,
        expectedVersion: Long,
        branchId: String,
        line: PurchaseOrderLine,
        updatedPo: PurchaseOrder,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>
    ) = pharmacyDao.executeAddLineToDraftPurchaseOrder(
        poId, expectedVersion, branchId, line, updatedPo, outboxRecords
    )

    suspend fun executePurchaseOrderCreationTransaction(
        po: PurchaseOrder,
        lines: List<PurchaseOrderLine>,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord>
    ): Long = pharmacyDao.executePurchaseOrderCreationTransaction(po, lines, outboxRecords)

    suspend fun executePurchaseOrderStatusTransitionTransaction(
        poId: Long,
        newStatus: String,
        branchId: String,
        userUid: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord,
        expectedVersion: Long? = null,
        notes: String? = null
    ) = pharmacyDao.executePurchaseOrderStatusTransitionTransaction(poId, newStatus, branchId, userUid, outboxRecord, expectedVersion, notes)

    suspend fun executeGoodsReceiptTransaction(
        poId: Long,
        poLineId: Long,
        branchId: String,
        quantityReceived: Int,
        batchNumber: String,
        expiryDate: Long,
        unitCost: Double,
        supplierInvoiceNumber: String = "",
        clientTransactionId: String,
        receiptGlobalId: String,
        userUid: String,
        outboxRecords: List<com.example.data.sync.SyncOutboxRecord> = emptyList(),
        expectedPoVersion: Long? = null,
        expectedLineVersion: Long? = null
    ): Long = pharmacyDao.executeGoodsReceiptTransaction(
        poId = poId,
        poLineId = poLineId,
        branchId = branchId,
        quantityReceived = quantityReceived,
        batchNumber = batchNumber,
        expiryDate = expiryDate,
        unitCost = unitCost,
        supplierInvoiceNumber = supplierInvoiceNumber,
        clientTransactionId = clientTransactionId,
        receiptGlobalId = receiptGlobalId,
        userUid = userUid,
        outboxRecords = outboxRecords,
        expectedPoVersion = expectedPoVersion,
        expectedLineVersion = expectedLineVersion
    )

    suspend fun executeSupplierReturnTransaction(
        batchId: Long,
        branchId: String,
        returnQuantity: Int,
        supplierName: String,
        reason: String,
        clientTransactionId: String,
        userUid: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) = pharmacyDao.executeSupplierReturnTransaction(batchId, branchId, returnQuantity, supplierName, reason, clientTransactionId, userUid, outboxRecord)

    // ==========================================
    // PHASE 27.17: CUSTOMER & CLINICAL CONTINUITY
    // ==========================================

    suspend fun getCustomersForBranchDirect(branchId: String): List<Customer> =
        pharmacyDao.getCustomersForBranchDirect(branchId)

    suspend fun getCustomerByGlobalId(globalId: String): Customer? =
        pharmacyDao.getCustomerByGlobalId(globalId)

    suspend fun getCustomerByClientTransactionId(clientTxId: String): Customer? =
        pharmacyDao.getCustomerByClientTransactionId(clientTxId)

    suspend fun getCustomerBranchesDirect(customerId: Int): List<CustomerBranch> =
        pharmacyDao.getCustomerBranchesDirect(customerId)

    fun getCustomerBranchesForBranch(branchId: String): Flow<List<CustomerBranch>> =
        pharmacyDao.getCustomerBranchesForBranch(branchId)

    suspend fun getCustomerBranchesForBranchDirect(branchId: String): List<CustomerBranch> =
        pharmacyDao.getCustomerBranchesForBranchDirect(branchId)

    fun getCustomerMedicationsByBranch(branchId: String): Flow<List<CustomerMedication>> =
        pharmacyDao.getCustomerMedicationsByBranch(branchId)

    suspend fun getCustomerMedicationsByBranchDirect(branchId: String): List<CustomerMedication> =
        pharmacyDao.getCustomerMedicationsByBranchDirect(branchId)

    fun getCustomerMedicationsForCustomerAndBranch(customerId: Int, branchId: String): Flow<List<CustomerMedication>> =
        pharmacyDao.getCustomerMedicationsForCustomerAndBranch(customerId, branchId)

    suspend fun getCustomerMedicationByGlobalId(globalId: String): CustomerMedication? =
        pharmacyDao.getCustomerMedicationByGlobalId(globalId)

    fun getClinicalInterventionsByBranch(branchId: String): Flow<List<ClinicalIntervention>> =
        pharmacyDao.getClinicalInterventionsByBranch(branchId)

    suspend fun getClinicalInterventionsByBranchDirect(branchId: String): List<ClinicalIntervention> =
        pharmacyDao.getClinicalInterventionsByBranchDirect(branchId)

    fun getClinicalInterventionsForCustomerAndBranch(customerId: Int, branchId: String): Flow<List<ClinicalIntervention>> =
        pharmacyDao.getClinicalInterventionsForCustomerAndBranch(customerId, branchId)

    suspend fun getClinicalInterventionByGlobalId(globalId: String): ClinicalIntervention? =
        pharmacyDao.getClinicalInterventionByGlobalId(globalId)

    fun getCustomerAlertsByBranch(branchId: String): Flow<List<CustomerAlert>> =
        pharmacyDao.getCustomerAlertsByBranch(branchId)

    suspend fun getCustomerAlertsByBranchDirect(branchId: String): List<CustomerAlert> =
        pharmacyDao.getCustomerAlertsByBranchDirect(branchId)

    suspend fun getCustomerAlertByGlobalId(globalId: String): CustomerAlert? =
        pharmacyDao.getCustomerAlertByGlobalId(globalId)

    suspend fun executeCustomerUpsertTransaction(
        customer: Customer,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long = pharmacyDao.executeCustomerUpsertTransaction(customer, branchId, userUid, clientTransactionId, outboxRecord)

    suspend fun executeCustomerMedicationUpsertTransaction(
        medication: CustomerMedication,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long = pharmacyDao.executeCustomerMedicationUpsertTransaction(medication, branchId, userUid, clientTransactionId, outboxRecord)

    suspend fun executeClinicalInterventionTransaction(
        intervention: ClinicalIntervention,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long = pharmacyDao.executeClinicalInterventionTransaction(intervention, branchId, userUid, clientTransactionId, outboxRecord)

    suspend fun executeCustomerAlertTransaction(
        alert: CustomerAlert,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long = pharmacyDao.executeCustomerAlertTransaction(alert, branchId, userUid, clientTransactionId, outboxRecord)

    suspend fun executeCustomerDeleteTransaction(
        customerId: Int,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ) = pharmacyDao.executeCustomerDeleteTransaction(customerId, branchId, userUid, clientTransactionId, outboxRecord)

    suspend fun executeRemoteCustomerIngestionTransaction(
        incomingCustomer: Customer,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean = pharmacyDao.executeRemoteCustomerIngestionTransaction(incomingCustomer, syncTime)

    suspend fun executeRemoteCustomerMedicationIngestionTransaction(
        incomingMedication: CustomerMedication,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean = pharmacyDao.executeRemoteCustomerMedicationIngestionTransaction(incomingMedication, syncTime)

    suspend fun executeRemoteClinicalInterventionIngestionTransaction(
        incomingIntervention: ClinicalIntervention,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean = pharmacyDao.executeRemoteClinicalInterventionIngestionTransaction(incomingIntervention, syncTime)

    suspend fun executeRemoteCustomerAlertIngestionTransaction(
        incomingAlert: CustomerAlert,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean = pharmacyDao.executeRemoteCustomerAlertIngestionTransaction(incomingAlert, syncTime)

    // --- App Notification Opers ---
    fun getAppNotificationsForBranch(branchId: String): Flow<List<AppNotification>> =
        pharmacyDao.getAppNotificationsForBranch(branchId)

    suspend fun getAppNotificationsForBranchDirect(branchId: String): List<AppNotification> =
        pharmacyDao.getAppNotificationsForBranchDirect(branchId)

    fun getAppNotificationsForUser(branchId: String, userUid: String, role: String): Flow<List<AppNotification>> =
        pharmacyDao.getAppNotificationsForUser(branchId, userUid, role)

    suspend fun getAppNotificationsForUserDirect(branchId: String, userUid: String, role: String): List<AppNotification> =
        pharmacyDao.getAppNotificationsForUserDirect(branchId, userUid, role)

    suspend fun getAppNotificationById(id: Int): AppNotification? =
        pharmacyDao.getAppNotificationById(id)

    suspend fun getAppNotificationByGlobalId(globalId: String): AppNotification? =
        pharmacyDao.getAppNotificationByGlobalId(globalId)

    suspend fun executeAppNotificationUpsertTransaction(
        notification: AppNotification,
        branchId: String,
        userUid: String,
        clientTransactionId: String,
        outboxRecord: com.example.data.sync.SyncOutboxRecord
    ): Long = pharmacyDao.executeAppNotificationUpsertTransaction(notification, branchId, userUid, clientTransactionId, outboxRecord)

    suspend fun executeAppNotificationMarkReadTransaction(
        id: Int,
        branchId: String,
        userUid: String,
        userRole: String = "",
        clientTransactionId: String
    ): Boolean = pharmacyDao.executeAppNotificationMarkReadTransaction(id, branchId, userUid, userRole, clientTransactionId)

    suspend fun executeAppNotificationMarkAcknowledgedTransaction(
        id: Int,
        branchId: String,
        userUid: String,
        userRole: String = "",
        clientTransactionId: String
    ): Boolean = pharmacyDao.executeAppNotificationMarkAcknowledgedTransaction(id, branchId, userUid, userRole, clientTransactionId)

    suspend fun executeRemoteAppNotificationIngestionTransaction(
        incomingNotification: AppNotification,
        syncTime: Long = System.currentTimeMillis()
    ): Boolean = pharmacyDao.executeRemoteAppNotificationIngestionTransaction(incomingNotification, syncTime)

    suspend fun clearAllData() {
        pharmacyDao.clearAllData()
    }
    // --- Rescue Custody ---
    fun observeRescueCustody(branchId: String): Flow<List<RescueCustody>> =
        pharmacyDao.observeRescueCustody(branchId)

    fun observeActiveRescueCustody(branchId: String): Flow<List<RescueCustody>> =
        pharmacyDao.observeActiveRescueCustody(branchId)

    suspend fun getRescueCustodyById(id: Int): RescueCustody? =
        pharmacyDao.getRescueCustodyById(id)

    suspend fun getRescueCustodyByGlobalId(globalId: String): RescueCustody? =
        pharmacyDao.getRescueCustodyByGlobalId(globalId)

    suspend fun getRescueCustodyByListingId(listingId: String): RescueCustody? =
        pharmacyDao.getRescueCustodyByListingId(listingId)

    suspend fun getRescueCustodyByBatchGlobalId(batchGlobalId: String): RescueCustody? =
        pharmacyDao.getRescueCustodyByBatchGlobalId(batchGlobalId)

    suspend fun insertRescueCustody(custody: RescueCustody): Long =
        pharmacyDao.insertRescueCustody(custody)

    suspend fun updateRescueCustody(custody: RescueCustody) =
        pharmacyDao.updateRescueCustody(custody)

    suspend fun deleteRescueCustody(custody: RescueCustody) =
        pharmacyDao.deleteRescueCustody(custody)

    suspend fun recordRescueCustodySaleTransaction(
        custody: RescueCustody,
        updatedCustody: RescueCustody,
        batch: InventoryBatch,
        updatedBatch: InventoryBatch,
        item: InventoryItem,
        updatedItem: InventoryItem,
        sale: MedicationSale,
        outbox: com.example.data.sync.SyncOutboxRecord,
        rescueConfirmationOutbox: com.example.data.sync.SyncOutboxRecord? = null
    ) = pharmacyDao.recordRescueCustodySaleTransaction(
        custody, updatedCustody, batch, updatedBatch, item, updatedItem, sale, outbox, rescueConfirmationOutbox
    )



    // --- Laboratory results ---
    fun observeLaboratoryReports(branchId: String, customerId: Int): Flow<List<LaboratoryReport>> =
        pharmacyDao.observeLaboratoryReports(branchId, customerId)

    suspend fun getLaboratoryReport(branchId: String, globalId: String): LaboratoryReport? =
        pharmacyDao.getLaboratoryReport(branchId, globalId)

    fun observeLaboratoryResults(branchId: String, reportGlobalId: String): Flow<List<LaboratoryResult>> =
        pharmacyDao.observeLaboratoryResults(branchId, reportGlobalId)

    fun observeLaboratoryAuditEvents(branchId: String, reportGlobalId: String): Flow<List<LaboratoryAuditEvent>> =
        pharmacyDao.observeLaboratoryAuditEvents(branchId, reportGlobalId)

    suspend fun createLaboratoryDraft(
        report: LaboratoryReport,
        results: List<LaboratoryResult>,
        auditEvent: LaboratoryAuditEvent,
        reportOutbox: com.example.data.sync.SyncOutboxRecord,
        resultOutboxes: List<com.example.data.sync.SyncOutboxRecord>,
        auditOutbox: com.example.data.sync.SyncOutboxRecord
    ): Long = pharmacyDao.createLaboratoryDraft(report, results, auditEvent, reportOutbox, resultOutboxes, auditOutbox)

    suspend fun submitLaboratoryReportForVerification(
        branchId: String,
        reportGlobalId: String,
        actorUid: String,
        reason: String,
        updatedReportOutbox: com.example.data.sync.SyncOutboxRecord,
        auditOutbox: com.example.data.sync.SyncOutboxRecord
    ): Boolean = pharmacyDao.submitLaboratoryReportForVerification(
        branchId, reportGlobalId, actorUid, reason, updatedReportOutbox, auditOutbox
    )

    suspend fun verifyLaboratoryReport(
        branchId: String,
        reportGlobalId: String,
        verifierUid: String,
        reason: String,
        updatedReportOutbox: com.example.data.sync.SyncOutboxRecord,
        auditOutbox: com.example.data.sync.SyncOutboxRecord
    ): Boolean = pharmacyDao.verifyLaboratoryReport(
        branchId, reportGlobalId, verifierUid, reason, updatedReportOutbox, auditOutbox
    )


}
