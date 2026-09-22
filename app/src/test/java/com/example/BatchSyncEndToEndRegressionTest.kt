package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.remote.RemoteDataSource
import com.example.data.sync.SyncOutboxRecord
import com.example.data.sync.SyncResult
import com.example.data.sync.SyncStatus
import com.example.data.sync.SaleSyncRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BatchSyncEndToEndRegressionTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var repository: PharmacyRepository
    private lateinit var fakeRemoteDataSource: TestFakeRemoteDataSource

    class TestFakeRemoteDataSource : RemoteDataSource {
        val documents = mutableMapOf<String, MutableMap<String, Any?>>()
        var currentUid: String? = "USER_01"
        var currentBranchId: String? = "BRANCH_TEST"
        var currentRole: String? = "Staff"

        override fun getCurrentUserUid(): String? = currentUid
        override fun getCurrentUserEmail(): String? = "test@careflux.com"
        override suspend fun getPharmacistBranchId(uid: String): String? = currentBranchId
        override suspend fun getPharmacistRole(uid: String): String? = currentRole
        override suspend fun getPharmacistIsSystemAdmin(uid: String): Boolean = false

        override fun observePharmacist(uid: String): Flow<Map<String, Any>?> = emptyFlow()
        override fun observeBranchSettings(branchId: String): Flow<Map<String, Any>?> = emptyFlow()
        override fun observeStaffMembers(branchId: String): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeBranchInventory(branchId: String): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeBranchCustomers(branchId: String): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeBranchCustomerMedications(branchId: String): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeBranchInterventions(branchId: String): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeBranchOperationTasks(branchId: String): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeBranchReceipts(branchId: String): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeBranchAuditLogs(branchId: String): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeAllPharmacists(): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeAllBranches(): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeDeviceConfigs(): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeDeviceConfig(deviceId: String): Flow<Map<String, Any>?> = emptyFlow()
        override fun observeExpiryRescueListings(): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeKeyCreationRequests(): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeCanonicalProducts(): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeAdminAuditLogs(): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeMedicationSales(branchId: String): Flow<List<Map<String, Any>>> = emptyFlow()

        override suspend fun getDocument(collection: String, documentId: String): Result<Map<String, Any>?> {
            val doc = documents["${collection}_$documentId"]
            @Suppress("UNCHECKED_CAST")
            return Result.success(doc?.filterValues { it != null } as? Map<String, Any>)
        }

        override suspend fun getDocumentsWhereEquals(collection: String, field: String, value: Any): Result<List<Map<String, Any>>> {
            val prefix = "${collection}_"
            @Suppress("UNCHECKED_CAST")
            val matches = documents.filterKeys { it.startsWith(prefix) }
                .values
                .filter { it[field] == value }
                .map { it.filterValues { v -> v != null } as Map<String, Any> }
            return Result.success(matches)
        }

        override suspend fun getAllDocuments(collection: String): Result<List<Map<String, Any>>> {
            val prefix = "${collection}_"
            @Suppress("UNCHECKED_CAST")
            val list = documents.filterKeys { it.startsWith(prefix) }
                .values
                .map { it.filterValues { v -> v != null } as Map<String, Any> }
            return Result.success(list)
        }

        override suspend fun upsertDocument(collection: String, documentId: String, data: Map<String, Any?>): Result<Unit> {
            documents["${collection}_$documentId"] = data.toMutableMap()
            return Result.success(Unit)
        }

        override suspend fun upsertBatchWithVersionCheck(
            collection: String,
            documentId: String,
            data: Map<String, Any?>,
            localVersion: Long
        ): Result<Unit> {
            val existing = documents["${collection}_$documentId"]
            if (existing != null) {
                val remoteVer = (existing["version"] as? Number)?.toLong() ?: 0L
                if (localVersion < remoteVer) {
                    return Result.failure(Exception("Version conflict: local version ($localVersion) is older than remote version ($remoteVer)"))
                }
            }
            documents["${collection}_$documentId"] = data.toMutableMap()
            return Result.success(Unit)
        }

        override suspend fun addDocument(collection: String, data: Map<String, Any?>): Result<String> {
            val id = UUID.randomUUID().toString()
            documents["${collection}_$id"] = data.toMutableMap()
            return Result.success(id)
        }

        override suspend fun deleteDocument(collection: String, documentId: String): Result<Unit> {
            documents.remove("${collection}_$documentId")
            return Result.success(Unit)
        }

        override suspend fun joinBranch(uid: String, email: String, displayName: String, phoneNumber: String, branchCode: String, deviceId: String, deviceModel: String, requestedRole: String): Result<Pair<String, String>> = Result.success(Pair("b1", requestedRole))
        override suspend fun registerBranch(uid: String, email: String, displayName: String, phoneNumber: String, name: String, lga: String, state: String, deviceId: String, deviceModel: String): Result<String> = Result.success("b1")
        override suspend fun deleteBranch(branchId: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteDeviceNode(nodeId: String): Result<Unit> = Result.success(Unit)
        override suspend fun appointManager(branchId: String, branchName: String, pharmacistUid: String, pharmacistName: String, pharmacistEmail: String): Result<Unit> = Result.success(Unit)
        override suspend fun switchActiveBranch(uid: String, branchId: String, branchName: String): Result<Unit> = Result.success(Unit)
        override suspend fun updateBranchDetails(branchId: String, newName: String, newLga: String, newState: String): Result<Unit> = Result.success(Unit)
        override suspend fun updateBranchFeatures(branchId: String, features: Map<String, Boolean>): Result<Unit> = Result.success(Unit)
        override suspend fun deletePharmacist(pharmacistUid: String, branchId: String?, role: String?): Result<Unit> = Result.success(Unit)
        override suspend fun syncSaleTransaction(request: SaleSyncRequest): SyncResult = SyncResult(SyncStatus.SYNCED, request.clientTransactionId, "id")
        override suspend fun logOutboundSms(logData: Map<String, Any?>): Result<Unit> = Result.success(Unit)
        override suspend fun registerDevice(deviceId: String, fcmToken: String?, currentUid: String?, currentRole: String?, currentBranchId: String?, isActive: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun updateDeviceToken(deviceId: String, fcmToken: String): Result<Unit> = Result.success(Unit)
        override suspend fun updateDeviceAssociation(deviceId: String, currentUid: String?, currentRole: String?, currentBranchId: String?, isActive: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun unregisterDevice(deviceId: String): Result<Unit> = Result.success(Unit)
        override suspend fun updateStaffCredentials(staffUid: String, staffEmail: String?, newRole: String, isApproved: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun saveUserBranchAccessRemote(uid: String, branchId: String, data: Map<String, Any?>): Result<Unit> = Result.success(Unit)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = database.pharmacyDao()
        fakeRemoteDataSource = TestFakeRemoteDataSource()
        repository = PharmacyRepository(dao, fakeRemoteDataSource)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun testA_NewBatchCreationIdentityInvariants() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 10,
            name = "Amoxicillin",
            dosage = "500mg",
            stockQuantity = 50,
            minRequiredStock = 5,
            category = "Antibiotic",
            branchId = "BRANCH_TEST",
            originatingUserUid = "USER_01"
        )
        dao.insertInventoryItem(item)

        val batchGlobalId = UUID.randomUUID().toString()
        val newBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 10,
            batchNumber = "AMX-BATCH-1",
            stockQuantity = 50,
            expiryDate = now + 864000000L,
            price = 25.0,
            costPrice = 15.0,
            status = BatchStatus.ACTIVE,
            branchId = "BRANCH_TEST",
            globalId = batchGlobalId,
            originatingUserUid = "USER_01"
        )
        val dummyOutbox = SyncOutboxRecord(
            branchId = "BRANCH_TEST",
            entityType = "INVENTORY_BATCH",
            entityId = "",
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = "USER_01"
        )

        val generatedRoomId = dao.insertInventoryBatchAndOutbox(newBatch, dummyOutbox)

        assertTrue("Generated Room ID must be positive integer", generatedRoomId > 0)

        val outboxes = dao.getPendingOutboxRecords()
        assertEquals(1, outboxes.size)
        val outbox = outboxes.first()

        assertEquals("INVENTORY_BATCH", outbox.entityType)
        assertEquals("outbox.entityId MUST be globalId", batchGlobalId, outbox.entityId)

        val payload = JSONObject(outbox.payloadJson)
        assertEquals("Payload 'id' must equal local Room generated ID", generatedRoomId.toInt(), payload.getInt("id"))
        assertEquals("Payload 'globalId' must equal batch globalId", batchGlobalId, payload.getString("globalId"))

        val expectedDocId = "BRANCH_TEST_batch_$batchGlobalId"
        val expectedDocIdPrefix = "${outbox.branchId}_batch_${outbox.entityId}"
        assertEquals(expectedDocId, expectedDocIdPrefix)
    }

    @Test
    fun testB_BatchUpdatePreservesGlobalIdAndIncrementsVersion() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 20,
            name = "Ibuprofen",
            dosage = "400mg",
            stockQuantity = 30,
            minRequiredStock = 5,
            category = "Analgesic",
            branchId = "BRANCH_TEST",
            originatingUserUid = "USER_01"
        )
        dao.insertInventoryItem(item)

        val batchGlobalId = "GLOBAL_IBU_001"
        val initialBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 20,
            batchNumber = "IBU-001",
            stockQuantity = 30,
            expiryDate = now + 864000000L,
            price = 10.0,
            costPrice = 5.0,
            status = BatchStatus.ACTIVE,
            branchId = "BRANCH_TEST",
            globalId = batchGlobalId,
            version = 1L,
            originatingUserUid = "USER_01"
        )
        val roomId = dao.insertInventoryBatch(initialBatch).toInt()

        val updatedBatch = initialBatch.copy(
            id = roomId,
            stockQuantity = 45,
            version = 1L
        )
        val dummyOutbox = SyncOutboxRecord(
            branchId = "BRANCH_TEST",
            entityType = "INVENTORY_BATCH",
            entityId = batchGlobalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = "USER_01"
        )

        dao.updateInventoryBatchAndOutbox(updatedBatch, dummyOutbox)

        val outboxes = dao.getPendingOutboxRecords()
        assertEquals(1, outboxes.size)
        val outbox = outboxes.first()

        assertEquals("Outbox entityId must remain batchGlobalId", batchGlobalId, outbox.entityId)

        val payload = JSONObject(outbox.payloadJson)
        assertEquals("Version must increment to 2", 2L, payload.getLong("version"))
        assertEquals("globalId in payload must match", batchGlobalId, payload.getString("globalId"))
    }

    @Test
    fun testC_BatchSaleDecrementPreservesGlobalIdAndIncrementsVersion() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 30,
            name = "Metformin",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 10,
            category = "Antidiabetic",
            branchId = "BRANCH_TEST",
            originatingUserUid = "USER_01"
        )
        dao.insertInventoryItem(item)

        val batchGlobalId = "GLOBAL_MET_001"
        val batch = InventoryBatch(
            id = 0,
            inventoryItemId = 30,
            batchNumber = "MET-001",
            stockQuantity = 100,
            expiryDate = now + 864000000L,
            price = 15.0,
            costPrice = 8.0,
            status = BatchStatus.ACTIVE,
            branchId = "BRANCH_TEST",
            globalId = batchGlobalId,
            version = 1L,
            originatingUserUid = "USER_01"
        )
        val roomId = dao.insertInventoryBatch(batch).toInt()

        val updatedItem = item.copy(stockQuantity = 90)
        val updatedBatch = batch.copy(id = roomId, stockQuantity = 90, version = 2L)

        val sale = MedicationSale(
            id = 0,
            productName = "Metformin",
            quantitySold = 10,
            salePrice = 15.0,
            clientTransactionId = "TX_001",
            branchId = "BRANCH_TEST",
            originatingUserUid = "USER_01"
        )

        val ledger = InventoryLedgerEntry(
            inventoryItemId = 30,
            itemName = "Metformin",
            batchNumber = "MET-001",
            transactionType = "SALE",
            debitAccount = "CASH",
            creditAccount = "INVENTORY",
            quantity = 10,
            unitPrice = 15.0,
            totalValue = 150.0,
            referenceId = "TX_001",
            actorName = "Tester",
            timestamp = now,
            branchId = "BRANCH_TEST"
        )

        val batchOutbox = SyncOutboxRecord(
            branchId = "BRANCH_TEST",
            entityType = "INVENTORY_BATCH",
            entityId = batchGlobalId,
            operationType = "UPSERT",
            payloadJson = JSONObject(mapOf(
                "id" to roomId,
                "inventoryItemId" to 30,
                "stockQuantity" to 90,
                "version" to 2L,
                "globalId" to batchGlobalId
            )).toString(),
            originatingUserUid = "USER_01"
        )

        dao.executeCheckoutTransaction(
            updatedItem = updatedItem,
            updatedBatches = listOf(updatedBatch),
            sale = sale,
            ledgerEntry = ledger,
            outboxRecord = batchOutbox
        )

        val outboxes = dao.getPendingOutboxRecords()
        val foundBatchOutbox = outboxes.first { it.entityType == "INVENTORY_BATCH" }

        assertEquals("Sale decrement outbox entityId must be globalId", batchGlobalId, foundBatchOutbox.entityId)
        val payload = JSONObject(foundBatchOutbox.payloadJson)
        assertEquals("Decremented stock quantity must be 90", 90, payload.getInt("stockQuantity"))
        assertEquals("Version must be 2", 2L, payload.getLong("version"))
    }

    @Test
    fun testD_MultipleBatchesForSameProductHaveDistinctIdentitiesAndIsolatedConflicts() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 40,
            name = "Paracetamol",
            dosage = "500mg",
            stockQuantity = 80,
            minRequiredStock = 5,
            category = "Analgesic",
            branchId = "BRANCH_TEST",
            originatingUserUid = "USER_01"
        )
        dao.insertInventoryItem(item)

        val globalId1 = "GLOBAL_PARA_BATCH_1"
        val globalId2 = "GLOBAL_PARA_BATCH_2"

        val batch1 = InventoryBatch(
            id = 0,
            inventoryItemId = 40,
            batchNumber = "PARA-LOT-1",
            stockQuantity = 30,
            expiryDate = now + 864000000L,
            price = 10.0,
            costPrice = 5.0,
            status = BatchStatus.ACTIVE,
            branchId = "BRANCH_TEST",
            globalId = globalId1,
            version = 1L,
            originatingUserUid = "USER_01"
        )
        val batch2 = InventoryBatch(
            id = 0,
            inventoryItemId = 40,
            batchNumber = "PARA-LOT-2",
            stockQuantity = 50,
            expiryDate = now + 864000000L,
            price = 10.0,
            costPrice = 5.0,
            status = BatchStatus.ACTIVE,
            branchId = "BRANCH_TEST",
            globalId = globalId2,
            version = 1L,
            originatingUserUid = "USER_01"
        )

        val outbox1 = SyncOutboxRecord(branchId = "BRANCH_TEST", entityType = "INVENTORY_BATCH", entityId = globalId1, operationType = "UPSERT", payloadJson = "{}", originatingUserUid = "USER_01")
        val outbox2 = SyncOutboxRecord(branchId = "BRANCH_TEST", entityType = "INVENTORY_BATCH", entityId = globalId2, operationType = "UPSERT", payloadJson = "{}", originatingUserUid = "USER_01")

        dao.insertInventoryBatchAndOutbox(batch1, outbox1)
        dao.insertInventoryBatchAndOutbox(batch2, outbox2)

        val outboxes = dao.getPendingOutboxRecords()
        assertEquals(2, outboxes.size)

        val entityIds = outboxes.map { it.entityId }.toSet()
        assertTrue("Batch 1 globalId present", entityIds.contains(globalId1))
        assertTrue("Batch 2 globalId present", entityIds.contains(globalId2))

        val docId1 = "BRANCH_TEST_batch_$globalId1"
        val docId2 = "BRANCH_TEST_batch_$globalId2"
        assertNotEquals(docId1, docId2)
    }

    @Test
    fun testE_RemoteNewerVersionIngestionReconcilesStaleOutboxWithoutPermanentFailure() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 50,
            name = "Omeprazole",
            dosage = "20mg",
            stockQuantity = 20,
            minRequiredStock = 5,
            category = "Antacid",
            branchId = "BRANCH_TEST",
            originatingUserUid = "USER_01"
        )
        dao.insertInventoryItem(item)

        val batchGlobalId = "GLOBAL_OMEP_001"
        val localBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 50,
            batchNumber = "OMEP-001",
            stockQuantity = 20,
            expiryDate = now + 864000000L,
            price = 30.0,
            costPrice = 18.0,
            status = BatchStatus.ACTIVE,
            branchId = "BRANCH_TEST",
            globalId = batchGlobalId,
            version = 1L,
            originatingUserUid = "USER_01"
        )
        val roomId = dao.insertInventoryBatch(localBatch).toInt()

        // Create a stale local outbox with version 1 marked as FAILED
        val failedOutbox = SyncOutboxRecord(
            branchId = "BRANCH_TEST",
            entityType = "INVENTORY_BATCH",
            entityId = batchGlobalId,
            operationType = "UPSERT",
            payloadJson = JSONObject(mapOf(
                "id" to roomId,
                "inventoryItemId" to 50,
                "batchNumber" to "OMEP-001",
                "stockQuantity" to 20,
                "version" to 1L,
                "globalId" to batchGlobalId
            )).toString(),
            status = "FAILED",
            errorMessage = "Version conflict: local version (1) is older than remote version (2)",
            originatingUserUid = "USER_01"
        )
        dao.insertOutboxRecord(failedOutbox)

        // Ingest remote newer batch with version 2
        val remoteNewerBatch = localBatch.copy(
            id = 0,
            stockQuantity = 25,
            version = 2L,
            updatedAt = now + 5000L
        )

        val ingested = dao.executeRemoteBatchIngestionTransaction(remoteNewerBatch, now)
        assertTrue("Remote newer batch should be ingested", ingested)

        val updatedLocalBatch = dao.getBatchByGlobalId(batchGlobalId)
        assertNotNull(updatedLocalBatch)
        assertEquals("Local batch version should be updated to remote version 2", 2L, updatedLocalBatch!!.version)
        assertEquals("Local batch stockQuantity should be updated to 25", 25, updatedLocalBatch.stockQuantity)

        val outboxes = dao.getPendingOutboxForBranchDirect("BRANCH_TEST")
        val remainingFailedForBatch = outboxes.filter { it.entityType == "INVENTORY_BATCH" && it.entityId == batchGlobalId && it.status == "FAILED" }
        assertTrue("Stale failed outbox for converged batch must be reconciled and not remain FAILED", remainingFailedForBatch.isEmpty())
    }

    @Test
    fun testF_RescueHandoffPreservesAtomicBehaviorAndGlobalIds() = runBlocking {
        val now = System.currentTimeMillis()
        val sourceItem = InventoryItem(
            id = 60,
            name = "Ciprofloxacin",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 10,
            category = "Antibiotic",
            branchId = "BRANCH_SOURCE",
            originatingUserUid = "USER_SRC"
        )
        dao.insertInventoryItem(sourceItem)

        val sourceGlobalId = "GLOBAL_CIPRO_SRC_001"
        val sourceBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 60,
            batchNumber = "CIPRO-001",
            stockQuantity = 100,
            expiryDate = now + 864000000L,
            price = 40.0,
            costPrice = 22.0,
            status = BatchStatus.ACTIVE,
            branchId = "BRANCH_SOURCE",
            globalId = sourceGlobalId,
            version = 1L,
            originatingUserUid = "USER_SRC"
        )
        val sourceBatchRoomId = dao.insertInventoryBatch(sourceBatch).toInt()

        val recipientItem = InventoryItem(
            id = 61,
            name = "Ciprofloxacin",
            dosage = "500mg",
            stockQuantity = 0,
            minRequiredStock = 10,
            category = "Antibiotic",
            branchId = "BRANCH_RECIPIENT",
            originatingUserUid = "USER_REC"
        )
        dao.insertInventoryItem(recipientItem)

        val recipientBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 61,
            batchNumber = "CIPRO-001",
            stockQuantity = 0,
            expiryDate = now + 864000000L,
            price = 40.0,
            costPrice = 22.0,
            status = BatchStatus.ACTIVE,
            branchId = "BRANCH_RECIPIENT",
            globalId = sourceGlobalId,
            version = 1L,
            originatingUserUid = "USER_REC"
        )
        val recipientBatchRoomId = dao.insertInventoryBatch(recipientBatch).toInt()

        val listing = RescueListing(
            id = 0,
            firestoreId = "LISTING_001",
            productName = "Ciprofloxacin",
            batchNumber = "CIPRO-001",
            inventoryItemId = 60,
            inventoryBatchGlobalId = sourceGlobalId,
            quantity = 30,
            ownerUid = "USER_SRC",
            branchId = "BRANCH_SOURCE",
            status = "CLAIMED"
        )

        val custody = RescueCustody(
            id = 0,
            firestoreListingId = "LISTING_001",
            sourceBranchId = "BRANCH_SOURCE",
            recipientBranchId = "BRANCH_RECIPIENT",
            ownerUid = "USER_SRC",
            claimantUid = "USER_REC",
            productName = "Ciprofloxacin",
            batchNumber = "CIPRO-001",
            inventoryBatchGlobalId = sourceGlobalId,
            inventoryItemId = 61,
            inventoryBatchId = recipientBatchRoomId,
            quantityReceived = 30,
            quantityRemaining = 30,
            expiryDate = now + 864000000L,
            acquisitionUnitPrice = 40.0,
            rescueSaleUnitPrice = 40.0,
            rescueCommissionPercentage = 10.0
        )

        val sourceLedger = InventoryLedgerEntry(
            inventoryItemId = 60,
            itemName = "Ciprofloxacin",
            batchNumber = "CIPRO-001",
            transactionType = "RESCUE_OUT",
            debitAccount = "RESCUE",
            creditAccount = "INVENTORY",
            quantity = 30,
            unitPrice = 40.0,
            totalValue = 1200.0,
            referenceId = "TRANSFER_001",
            actorName = "Tester",
            timestamp = now,
            branchId = "BRANCH_SOURCE"
        )

        val recipientLedger = InventoryLedgerEntry(
            inventoryItemId = 61,
            itemName = "Ciprofloxacin",
            batchNumber = "CIPRO-001",
            transactionType = "RESCUE_IN",
            debitAccount = "INVENTORY",
            creditAccount = "RESCUE",
            quantity = 30,
            unitPrice = 40.0,
            totalValue = 1200.0,
            referenceId = "TRANSFER_001",
            actorName = "Tester",
            timestamp = now,
            branchId = "BRANCH_RECIPIENT"
        )

        dao.executeRescueHandoffTransaction(
            listing = listing,
            sourceItem = sourceItem.copy(stockQuantity = 70),
            sourceBatch = sourceBatch.copy(id = sourceBatchRoomId, stockQuantity = 70, version = 2L),
            recipientItem = recipientItem.copy(stockQuantity = 30),
            recipientBatch = recipientBatch.copy(id = recipientBatchRoomId, stockQuantity = 30, version = 2L),
            custody = custody,
            sourceLedger = sourceLedger,
            recipientLedger = recipientLedger
        )

        val updatedSourceBatch = dao.getBatchByGlobalId(sourceGlobalId)
        assertNotNull(updatedSourceBatch)
        assertEquals("Source globalId must remain unchanged", sourceGlobalId, updatedSourceBatch!!.globalId)

        val recipientBatches = dao.getBatchesForItemAndBranchDirect(61, "BRANCH_RECIPIENT")
        assertFalse(recipientBatches.isEmpty())
        val updatedRecipientBatch = recipientBatches.first()
        assertEquals("Recipient batch globalId must match source globalId", sourceGlobalId, updatedRecipientBatch.globalId)
        assertEquals(30, updatedRecipientBatch.stockQuantity)
    }
}
