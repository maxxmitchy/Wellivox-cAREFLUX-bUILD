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
            val matches = documents.entries
                .filter { it.key.startsWith(prefix) }
                .filter { it.value[field] == value }
                .map { (key, valueMap) ->
                    val data = valueMap.filterValues { v -> v != null }.toMutableMap()
                    data["id"] = key.removePrefix(prefix)
                    data as Map<String, Any>
                }
            return Result.success(matches)
        }

        override suspend fun getDocumentsWhereEqualsPreservingPayloadId(collection: String, field: String, value: Any): Result<List<Map<String, Any>>> {
            val prefix = "${collection}_"
            @Suppress("UNCHECKED_CAST")
            val matches = documents.entries
                .filter { it.key.startsWith(prefix) }
                .filter { it.value[field] == value }
                .map { (key, valueMap) ->
                    val data = valueMap.filterValues { v -> v != null }.toMutableMap()
                    data["firestoreDocumentId"] = key.removePrefix(prefix)
                    data as Map<String, Any>
                }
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

        override suspend fun upsertInventoryWithTimestampCheck(
            collection: String,
            documentId: String,
            data: Map<String, Any?>,
            localLastUpdated: Long
        ): Result<Unit> {
            val key = "${collection}_$documentId"
            val existing = documents[key]
            if (existing != null) {
                val remoteLastUpdated = (existing["lastUpdated"] as? Number)?.toLong() ?: 0L
                if (localLastUpdated < remoteLastUpdated) {
                    return Result.failure(Exception("Inventory timestamp conflict: local ($localLastUpdated) is older than remote ($remoteLastUpdated)"))
                }
            }
            documents[key] = data.toMutableMap()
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
        PharmacyDatabase.setTestInstance(database)
        dao = database.pharmacyDao()
        fakeRemoteDataSource = TestFakeRemoteDataSource()
        PharmacyRepository.setTestRemoteDataSource(fakeRemoteDataSource)
        repository = PharmacyRepository(dao, fakeRemoteDataSource)
    }

    @After
    fun tearDown() {
        PharmacyRepository.setTestRemoteDataSource(null)
        PharmacyDatabase.setTestInstance(null)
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
    fun testInventoryOutboxReusesExistingRemoteDocumentByGlobalIdAcrossDeviceReplacement() = runBlocking {
        val branchId = "BRANCH_TEST"
        val canonicalGlobalId = "GLOBAL_PRODUCT_REPLACEMENT_001"

        // Firestore already contains the product under Device A's legacy Room-derived
        // document id. Device B has a different local Room id for the same globalId.
        fakeRemoteDataSource.documents["branch_inventory_" + branchId + "_42"] = mutableMapOf(
            "id" to 42,
            "globalId" to canonicalGlobalId,
            "branchId" to branchId,
            "inventoryItemId" to 42,
            "name" to "Metformin",
            "dosage" to "500mg",
            "stockQuantity" to 20,
            "minRequiredStock" to 5,
            "category" to "Antidiabetic",
            "price" to 100.0,
            "lastUpdated" to 1_000L,
            "originatingUserUid" to "USER_01"
        )

        val deviceBLocalId = dao.insertInventoryItem(
            InventoryItem(
                id = 0,
                name = "Metformin",
                dosage = "500mg",
                stockQuantity = 25,
                minRequiredStock = 5,
                category = "Antidiabetic",
                price = 120.0,
                branchId = branchId,
                originatingUserUid = "USER_01",
                globalId = canonicalGlobalId,
                lastUpdated = 2_000L
            )
        )

        dao.insertOutboxRecord(
            SyncOutboxRecord(
                branchId = branchId,
                entityType = "INVENTORY",
                entityId = canonicalGlobalId,
                operationType = "UPSERT",
                payloadJson = JSONObject(
                    mapOf(
                        "id" to deviceBLocalId,
                        "globalId" to canonicalGlobalId,
                        "branchId" to branchId,
                        "name" to "Metformin",
                        "dosage" to "500mg",
                        "stockQuantity" to 25,
                        "minRequiredStock" to 5,
                        "category" to "Antidiabetic",
                        "price" to 120.0,
                        "lastUpdated" to 2_000L,
                        "originatingUserUid" to "USER_01",
                        "remoteDocumentId" to (branchId + "_" + deviceBLocalId)
                    )
                ).toString(),
                originatingUserUid = "USER_01",
                status = "PENDING"
            )
        )

        val worker = androidx.work.testing.TestListenableWorkerBuilder<com.example.work.CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        val legacyRemote = fakeRemoteDataSource.documents["branch_inventory_" + branchId + "_42"]
        assertEquals(
            "Existing remote document must be updated in place",
            25,
            (legacyRemote?.get("stockQuantity") as? Number)?.toInt()
        )
        assertEquals(120.0, (legacyRemote?.get("price") as? Number)?.toDouble())
        assertFalse(
            "Device B must not create a second product document using its local Room id",
            fakeRemoteDataSource.documents.containsKey("branch_inventory_" + branchId + "_" + deviceBLocalId)
        )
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
            originatingUserUid = "USER_01",
            globalId = "ITEM_GLOBAL_OMEP_001",
        )
        dao.insertInventoryItem(item)

        val batchGlobalId = "GLOBAL_OMEP_001"
        val localBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 50,
            inventoryItemGlobalId = "ITEM_GLOBAL_OMEP_001",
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
        val productGlobalId = "GLOBAL_CIPRO_PRODUCT_001"
        val sourceItem = InventoryItem(
            id = 60,
            name = "Ciprofloxacin",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 10,
            category = "Antibiotic",
            branchId = "BRANCH_SOURCE",
            globalId = productGlobalId,
            originatingUserUid = "USER_SRC"
        )
        dao.insertInventoryItem(sourceItem)

        val sourceGlobalId = "GLOBAL_CIPRO_SRC_001"
        val sourceBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 60,
            inventoryItemGlobalId = productGlobalId,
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
            globalId = productGlobalId,
            originatingUserUid = "USER_REC"
        )
        dao.insertInventoryItem(recipientItem)

        val recipientBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 61,
            inventoryItemGlobalId = productGlobalId,
            batchNumber = "CIPRO-001",
            stockQuantity = 30,
            expiryDate = now + 864000000L,
            price = 40.0,
            costPrice = 22.0,
            status = BatchStatus.ACTIVE,
            branchId = "BRANCH_RECIPIENT",
            globalId = sourceGlobalId,
            version = 1L,
            originatingUserUid = "USER_REC"
        )

        val listing = RescueListing(
            id = 0,
            firestoreId = "LISTING_001",
            productName = "Ciprofloxacin",
            batchNumber = "CIPRO-001",
            inventoryItemId = 60,
            inventoryItemGlobalId = productGlobalId,
            inventoryBatchGlobalId = sourceGlobalId,
            quantity = 30,
            ownerUid = "USER_SRC",
            branchId = "BRANCH_SOURCE",
            claimantUid = "USER_REC",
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
            inventoryBatchId = 0,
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
            sourceItem = sourceItem,
            sourceBatch = sourceBatch.copy(id = sourceBatchRoomId),
            recipientItem = recipientItem,
            recipientBatch = recipientBatch,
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

    @Test
    fun testG_DivergentEqualVersionLocalMutationCannotIncorrectlyBecomeSynced() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 70,
            name = "Paracetamol",
            dosage = "500mg",
            stockQuantity = 30,
            minRequiredStock = 5,
            category = "Analgesic",
            branchId = "BRANCH_TEST_G",
            originatingUserUid = "USER_G",
            globalId = "ITEM_GLOBAL_PARA_001",
        )
        dao.insertInventoryItem(item)

        val batchGlobalId = "GLOBAL_G_100"
        val localBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 70,
            inventoryItemGlobalId = "ITEM_GLOBAL_PARA_001",
            batchNumber = "PARA-G1",
            stockQuantity = 30,
            expiryDate = now + 864000000L,
            price = 10.0,
            costPrice = 5.0,
            status = BatchStatus.ACTIVE,
            branchId = "BRANCH_TEST_G",
            globalId = batchGlobalId,
            version = 2L,
            updatedAt = now + 10000L,
            originatingUserUid = "USER_G"
        )
        val roomId = dao.insertInventoryBatch(localBatch).toInt()

        // Create a local failed outbox with version 2 and divergent stock 30
        val failedOutbox = SyncOutboxRecord(
            branchId = "BRANCH_TEST_G",
            entityType = "INVENTORY_BATCH",
            entityId = batchGlobalId,
            operationType = "UPSERT",
            payloadJson = JSONObject(mapOf(
                "id" to roomId,
                "inventoryItemId" to 70,
                "batchNumber" to "PARA-G1",
                "stockQuantity" to 30,
                "version" to 2L,
                "globalId" to batchGlobalId
            )).toString(),
            status = "FAILED",
            errorMessage = "Network timeout",
            originatingUserUid = "USER_G"
        )
        dao.insertOutboxRecord(failedOutbox)

        // Remote batch doc arrives with equal version 2 but divergent stock 50 and OLDER timestamp (so local Room state is NOT overwritten)
        val remoteDivergentBatch = localBatch.copy(
            id = 0,
            stockQuantity = 50,
            version = 2L,
            updatedAt = now + 5000L // Older than localBatch.updatedAt
        )

        val ingested = dao.executeRemoteBatchIngestionTransaction(remoteDivergentBatch, now)
        assertFalse("Remote batch with older/equal version and older timestamp should not overwrite local batch", ingested)

        // Verify local batch in Room was NOT changed
        val roomBatch = dao.getBatchByBranchAndGlobalId("BRANCH_TEST_G", batchGlobalId)
        assertNotNull(roomBatch)
        assertEquals("Local batch stock must remain 30", 30, roomBatch!!.stockQuantity)

        // CRITICAL PROTECTION: The local failed outbox MUST NOT be falsely marked SYNCED!
        val outboxes = dao.getPendingOutboxForBranchDirect("BRANCH_TEST_G")
        val remainingFailed = outboxes.filter { it.entityType == "INVENTORY_BATCH" && it.entityId == batchGlobalId }
        assertFalse("Local outbox must REMAIN in outbox (not falsely reconciled to SYNCED)", remainingFailed.isEmpty())
        assertEquals("Outbox status must stay FAILED", "FAILED", remainingFailed.first().status)
    }

    @Test
    fun testH_OutboxEntityIdFallbackDoesNotCorruptBatchGlobalId() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 80,
            name = "Amoxicillin",
            dosage = "250mg",
            stockQuantity = 10,
            minRequiredStock = 5,
            category = "Antibiotic",
            branchId = "BRANCH_TEST_H",
            originatingUserUid = "USER_H"
        )
        dao.insertInventoryItem(item)

        val batchToInsert = InventoryBatch(
            id = 0,
            inventoryItemId = 80,
            batchNumber = "AMOX-H1",
            stockQuantity = 10,
            expiryDate = now + 864000000L,
            price = 15.0,
            costPrice = 8.0,
            status = BatchStatus.ACTIVE,
            branchId = "BRANCH_TEST_H",
            globalId = "", // Blank globalId
            version = 1L,
            originatingUserUid = "USER_H"
        )

        // Caller passes outbox with a misleading entityId like "99999"
        val dummyOutbox = SyncOutboxRecord(
            branchId = "BRANCH_TEST_H",
            entityType = "INVENTORY_BATCH",
            entityId = "99999",
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = "USER_H"
        )

        val insertedId = dao.insertInventoryBatchAndOutbox(batchToInsert, dummyOutbox)
        val createdBatch = dao.getBatchById(insertedId.toInt())
        assertNotNull(createdBatch)
        assertFalse("Generated globalId must NOT be misleading entityId '99999'", createdBatch!!.globalId == "99999")
        assertTrue("Generated globalId must be a non-blank UUID", createdBatch.globalId.isNotBlank())
    }

    @Test
    fun testI_BranchIsolationIsPreservedAcrossBatchLookups() = runBlocking {
        val now = System.currentTimeMillis()
        val sharedGlobalId = "SHARED_GLOBAL_BATCH_123"

        val itemBranch1 = InventoryItem(id = 91, name = "Med1", dosage = "10mg", stockQuantity = 100, minRequiredStock = 10, category = "Cat", branchId = "BRANCH_1", originatingUserUid = "U1")
        val itemBranch2 = InventoryItem(id = 92, name = "Med1", dosage = "10mg", stockQuantity = 50, minRequiredStock = 10, category = "Cat", branchId = "BRANCH_2", originatingUserUid = "U2")
        dao.insertInventoryItem(itemBranch1)
        dao.insertInventoryItem(itemBranch2)

        val batch1 = InventoryBatch(id = 0, inventoryItemId = 91, batchNumber = "B1", stockQuantity = 100, expiryDate = now + 100000L, price = 10.0, costPrice = 5.0, status = BatchStatus.ACTIVE, branchId = "BRANCH_1", globalId = sharedGlobalId, version = 1L, originatingUserUid = "U1")
        val batch2 = InventoryBatch(id = 0, inventoryItemId = 92, batchNumber = "B1", stockQuantity = 50, expiryDate = now + 100000L, price = 10.0, costPrice = 5.0, status = BatchStatus.ACTIVE, branchId = "BRANCH_2", globalId = sharedGlobalId, version = 1L, originatingUserUid = "U2")

        dao.insertInventoryBatch(batch1)
        dao.insertInventoryBatch(batch2)

        val retrieved1 = dao.getBatchByBranchAndGlobalId("BRANCH_1", sharedGlobalId)
        val retrieved2 = dao.getBatchByBranchAndGlobalId("BRANCH_2", sharedGlobalId)

        assertNotNull(retrieved1)
        assertNotNull(retrieved2)
        assertEquals("BRANCH_1", retrieved1!!.branchId)
        assertEquals(100, retrieved1.stockQuantity)
        assertEquals("BRANCH_2", retrieved2!!.branchId)
        assertEquals(50, retrieved2.stockQuantity)
    }

    @Test
    fun testJ_EqualVersionSameStockDifferentPriceMustNotBecomeSynced() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 100,
            name = "Metformin",
            dosage = "500mg",
            stockQuantity = 50,
            minRequiredStock = 5,
            category = "Antidiabetic",
            branchId = "BRANCH_TEST_J",
            originatingUserUid = "USER_J",
            globalId = "ITEM_GLOBAL_MET_001",
        )
        dao.insertInventoryItem(item)

        val batchGlobalId = "GLOBAL_J_200"
        val localBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 100,
            inventoryItemGlobalId = "ITEM_GLOBAL_MET_001",
            batchNumber = "MET-J1",
            stockQuantity = 50,
            expiryDate = now + 864000000L,
            price = 100.0, // Local price 100
            costPrice = 50.0,
            status = BatchStatus.ACTIVE,
            branchId = "BRANCH_TEST_J",
            globalId = batchGlobalId,
            version = 2L,
            updatedAt = now + 10000L,
            originatingUserUid = "USER_J"
        )
        val roomId = dao.insertInventoryBatch(localBatch).toInt()

        // Create a local failed outbox with version 2, stock 50, and price 100
        val failedOutbox = SyncOutboxRecord(
            branchId = "BRANCH_TEST_J",
            entityType = "INVENTORY_BATCH",
            entityId = batchGlobalId,
            operationType = "UPSERT",
            payloadJson = JSONObject(mapOf(
                "id" to roomId,
                "inventoryItemId" to 100,
                "batchNumber" to "MET-J1",
                "stockQuantity" to 50,
                "price" to 100.0, // Price 100 in outbox
                "version" to 2L,
                "globalId" to batchGlobalId
            )).toString(),
            status = "FAILED",
            errorMessage = "Network timeout",
            originatingUserUid = "USER_J"
        )
        dao.insertOutboxRecord(failedOutbox)

        // Remote batch doc arrives with equal version 2 AND SAME stock 50, BUT DIFFERENT price 120.0
        val remoteBatch = localBatch.copy(
            id = 0,
            stockQuantity = 50, // Same stock!
            price = 120.0, // Different price!
            version = 2L,
            updatedAt = now + 5000L
        )

        val ingested = dao.executeRemoteBatchIngestionTransaction(remoteBatch, now)
        assertFalse("Remote batch with older/equal version and older timestamp should not overwrite local batch", ingested)

        // CRITICAL PROTECTION: Outbox record with price 100 MUST NOT become SYNCED because remote price is 120!
        val outboxes = dao.getPendingOutboxForBranchDirect("BRANCH_TEST_J")
        val remainingFailed = outboxes.filter { it.entityType == "INVENTORY_BATCH" && it.entityId == batchGlobalId }
        assertFalse("Local outbox must REMAIN in outbox (not falsely reconciled to SYNCED when price differs)", remainingFailed.isEmpty())
        assertEquals("Outbox status must stay FAILED", "FAILED", remainingFailed.first().status)
    }

    @Test
    fun testK_EqualVersionIncompletePayloadMustNotBecomeSynced() = runBlocking {
        val now = System.currentTimeMillis()
        val item = InventoryItem(
            id = 101,
            name = "Amlodipine",
            dosage = "5mg",
            stockQuantity = 50,
            minRequiredStock = 5,
            category = "Cardiovascular",
            branchId = "BRANCH_TEST_K",
            originatingUserUid = "USER_K",
            globalId = "ITEM_GLOBAL_AML_001",
        )
        dao.insertInventoryItem(item)

        val batchGlobalId = "GLOBAL_K_300"
        val localBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 101,
            inventoryItemGlobalId = "ITEM_GLOBAL_AML_001",
            batchNumber = "AML-K1",
            stockQuantity = 50,
            expiryDate = now + 864000000L,
            price = 100.0, // Local price 100
            costPrice = 50.0,
            status = BatchStatus.ACTIVE,
            branchId = "BRANCH_TEST_K",
            globalId = batchGlobalId,
            version = 2L,
            updatedAt = now + 10000L,
            originatingUserUid = "USER_K"
        )
        val roomId = dao.insertInventoryBatch(localBatch).toInt()

        // Create an incomplete local failed outbox with version 2, stock 50, BUT price OMITTED from payload
        val incompleteOutbox = SyncOutboxRecord(
            branchId = "BRANCH_TEST_K",
            entityType = "INVENTORY_BATCH",
            entityId = batchGlobalId,
            operationType = "UPSERT",
            payloadJson = JSONObject(mapOf(
                "id" to roomId,
                "inventoryItemId" to 101,
                "batchNumber" to "AML-K1",
                "stockQuantity" to 50,
                // "price" is intentionally omitted from payload!
                "version" to 2L,
                "globalId" to batchGlobalId
            )).toString(),
            status = "FAILED",
            errorMessage = "Connection error",
            originatingUserUid = "USER_K"
        )
        dao.insertOutboxRecord(incompleteOutbox)

        // Remote batch doc arrives with equal version 2 AND SAME stock 50, BUT DIFFERENT price 120.0
        val remoteBatch = localBatch.copy(
            id = 0,
            stockQuantity = 50, // Same stock!
            price = 120.0, // Different price!
            version = 2L,
            updatedAt = now + 5000L
        )

        val ingested = dao.executeRemoteBatchIngestionTransaction(remoteBatch, now)
        assertFalse("Remote batch with older/equal version and older timestamp should not overwrite local batch", ingested)

        // CRITICAL PROTECTION: Incomplete payload missing price MUST NOT establish convergence.
        // And local Room batch price (100.0) != remote price (120.0), so Room convergence fails too.
        // Outbox record MUST remain FAILED!
        val outboxes = dao.getPendingOutboxForBranchDirect("BRANCH_TEST_K")
        val remainingFailed = outboxes.filter { it.entityType == "INVENTORY_BATCH" && it.entityId == batchGlobalId }
        assertFalse("Local incomplete outbox must REMAIN in outbox (not falsely reconciled to SYNCED when payload is incomplete)", remainingFailed.isEmpty())
        assertEquals("Outbox status must stay FAILED", "FAILED", remainingFailed.first().status)
    }
    @Test
    fun testRemoteBatchHydrationResolvesParentByGlobalIdNotLegacyRoomId() = runBlocking {
        val branchId = "BRANCH_DEVICE_B"
        val parentGlobalId = "ITEM_GLOBAL_DEVICE_INDEPENDENT_001"

        // Device B has its own Room primary key for the same distributed product.
        val localParent = InventoryItem(
            id = 99,
            globalId = parentGlobalId,
            name = "Metformin",
            dosage = "500mg",
            stockQuantity = 0,
            minRequiredStock = 10,
            category = "Antidiabetic",
            branchId = branchId,
            originatingUserUid = "USER_DEVICE_B"
        )
        dao.insertInventoryItem(localParent)

        // The remote batch deliberately carries Device A's legacy/local numeric
        // parent id. The distributed parent identity is authoritative.
        val remoteBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 42,
            inventoryItemGlobalId = parentGlobalId,
            batchNumber = "DEVICE-B-LOT-01",
            stockQuantity = 25,
            expiryDate = System.currentTimeMillis() + 86_400_000L,
            price = 100.0,
            costPrice = 60.0,
            status = BatchStatus.ACTIVE,
            branchId = branchId,
            version = 3L,
            updatedAt = System.currentTimeMillis(),
            originatingUserUid = "USER_DEVICE_A",
            globalId = "BATCH_GLOBAL_DEVICE_INDEPENDENT_001"
        )

        val ingested = dao.executeRemoteBatchIngestionTransaction(remoteBatch)

        assertTrue("Remote batch should hydrate successfully", ingested)

        val hydrated = dao.getBatchByBranchAndGlobalId(
            branchId,
            remoteBatch.globalId
        )
        assertNotNull(hydrated)
        assertEquals(
            "The batch must be joined to Device B's local Room product id",
            localParent.id,
            hydrated!!.inventoryItemId
        )
        assertEquals(parentGlobalId, hydrated.inventoryItemGlobalId)
        assertEquals(25, hydrated.stockQuantity)
        assertEquals(3L, hydrated.version)
    }

    @Test
    fun testRemoteBatchWithoutStableParentGlobalIdIsRejected() = runBlocking {
        val branchId = "BRANCH_TEST"
        val parentGlobalId = "ITEM_GLOBAL_NO_NUMERIC_FALLBACK"
        val parent = InventoryItem(
            id = 0,
            globalId = parentGlobalId,
            name = "Amoxicillin",
            dosage = "500mg",
            stockQuantity = 10,
            minRequiredStock = 2,
            category = "Antibiotic",
            branchId = branchId,
            originatingUserUid = "USER_01"
        )
        val localParentId = dao.insertInventoryItem(parent).toInt()
        val remoteBatch = InventoryBatch(
            id = 0,
            inventoryItemId = localParentId,
            inventoryItemGlobalId = "",
            batchNumber = "LEGACY-NO-PARENT-ID",
            stockQuantity = 5,
            expiryDate = System.currentTimeMillis() + 86_400_000L,
            branchId = branchId,
            originatingUserUid = "USER_01",
            globalId = "BATCH_GLOBAL_NO_PARENT_ID"
        )

        val failure = runCatching {
            dao.executeRemoteBatchIngestionTransaction(remoteBatch)
        }.exceptionOrNull()

        assertNotNull(
            "Remote batch without a stable parent identity must not fall back to a numeric Room ID",
            failure
        )
        assertNull(
            dao.getBatchByBranchAndGlobalId(branchId, remoteBatch.globalId)
        )
    }

}
