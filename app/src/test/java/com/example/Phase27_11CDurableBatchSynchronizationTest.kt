package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.remote.RemoteDataSource
import com.example.data.sync.SaleSyncRequest
import com.example.data.sync.SyncOutboxRecord
import com.example.data.sync.SyncResult
import com.example.data.sync.SyncStatus
import com.example.work.CloudSyncWorker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class Phase27_11CDurableBatchSynchronizationTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var repository: PharmacyRepository
    private lateinit var fakeRemoteDataSource: FakeRemoteDataSource

    class FakeRemoteDataSource : RemoteDataSource {
        val documents = mutableMapOf<String, MutableMap<String, Any?>>()
        var currentUid: String? = "USER_PHARMACIST_01"
        var currentBranchId: String? = "BRANCH_LAGOS_MAIN"
        var currentRole: String? = "Staff"

        override fun getCurrentUserUid(): String? = currentUid
        override fun getCurrentUserEmail(): String? = "pharmacist@careflux.com"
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

        override suspend fun addDocument(collection: String, data: Map<String, Any?>): Result<String> {
            val id = UUID.randomUUID().toString()
            documents["${collection}_$id"] = data.toMutableMap()
            return Result.success(id)
        }

        override suspend fun deleteDocument(collection: String, documentId: String): Result<Unit> {
            documents.remove("${collection}_$documentId")
            return Result.success(Unit)
        }

        override suspend fun claimRescueListing(listingId: String, deviceId: String, deviceModel: String): Result<Boolean> = Result.success(true)
        override suspend fun updateStaffCredentials(staffUid: String, staffEmail: String?, newRole: String, isApproved: Boolean): Result<Unit> = Result.success(Unit)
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

        override suspend fun registerDevice(
            deviceId: String,
            fcmToken: String?,
            currentUid: String?,
            currentRole: String?,
            currentBranchId: String?,
            isActive: Boolean
        ): Result<Unit> = Result.success(Unit)

        override suspend fun updateDeviceToken(deviceId: String, fcmToken: String): Result<Unit> = Result.success(Unit)
        override suspend fun updateDeviceAssociation(deviceId: String, currentUid: String?, currentRole: String?, currentBranchId: String?, isActive: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun unregisterDevice(deviceId: String): Result<Unit> = Result.success(Unit)
        override suspend fun deductInventoryStockOnlineTransaction(branchId: String, itemId: Int, quantity: Int): Result<Unit> = Result.success(Unit)
        override suspend fun saveUserBranchAccessRemote(uid: String, branchId: String, data: Map<String, Any?>): Result<Unit> = Result.success(Unit)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = database.pharmacyDao()
        fakeRemoteDataSource = FakeRemoteDataSource()
        PharmacyRepository.setTestRemoteDataSource(fakeRemoteDataSource)
        repository = PharmacyRepository(dao, fakeRemoteDataSource)
        PharmacyDatabase.setTestInstance(database)

        // Setup cached preferences for worker
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_uid", "USER_PHARMACIST_01")
            .putString("cached_branch_id", "BRANCH_LAGOS_MAIN")
            .putString("cached_role", "Staff")
            .apply()
    }

    @After
    fun tearDown() {
        PharmacyDatabase.setTestInstance(null)
        PharmacyRepository.setTestRemoteDataSource(null)
        database.close()
    }

    @Test
    fun testDeviceReplacementRestoresSameInventoryIdentityAndResolvesBatchParentLocally() = runBlocking {
        val branchId = "BRANCH_LAGOS_MAIN"
        val userUid = "USER_PHARMACIST_01"
        val itemGlobalId = "ITEM-GLOBAL-DEVICE-01"
        val batchGlobalId = "BATCH-GLOBAL-DEVICE-01"

        // Device A has its own local Room primary keys.
        val deviceAItemId = dao.insertInventoryItem(
            InventoryItem(
                id = 42,
                globalId = itemGlobalId,
                name = "Paracetamol 500mg",
                dosage = "500mg",
                stockQuantity = 25,
                minRequiredStock = 5,
                category = "Analgesic",
                price = 500.0,
                branchId = branchId,
                originatingUserUid = userUid
            )
        ).toInt()
        dao.insertInventoryBatch(
            InventoryBatch(
                id = 0,
                inventoryItemId = deviceAItemId,
                inventoryItemGlobalId = itemGlobalId,
                batchNumber = "LOT-DEVICE-A",
                stockQuantity = 25,
                expiryDate = 1800000000000L,
                branchId = branchId,
                originatingUserUid = userUid,
                globalId = batchGlobalId
            )
        )

        // Simulate device replacement: Device A's local database is gone.
        // Device B starts with an empty local inventory projection. The remote
        // global identities survive; only local Room rows are replaced.
        dao.clearInventoryBatches()
        dao.clearInventoryItems()

        // Device B starts fresh and assigns a DIFFERENT local Room id.
        val deviceBItemId = dao.insertInventoryItem(
            InventoryItem(
                id = 99,
                globalId = itemGlobalId,
                name = "Paracetamol 500mg",
                dosage = "500mg",
                stockQuantity = 0,
                minRequiredStock = 5,
                category = "Analgesic",
                price = 500.0,
                branchId = branchId,
                originatingUserUid = userUid
            )
        ).toInt()

        // The remote batch still carries Device A's legacy numeric parent id,
        // but its stable parent globalId identifies the correct Device B row.
        val incomingBatch = InventoryBatch(
            inventoryItemId = deviceAItemId,
            inventoryItemGlobalId = itemGlobalId,
            batchNumber = "LOT-DEVICE-A",
            stockQuantity = 25,
            expiryDate = 1800000000000L,
            branchId = branchId,
            version = 1L,
            updatedAt = System.currentTimeMillis(),
            originatingUserUid = userUid,
            globalId = batchGlobalId
        )

        dao.executeRemoteBatchIngestionTransaction(incomingBatch)

        val restored = dao.getBatchByBranchAndGlobalId(branchId, batchGlobalId)
        assertNotNull("Batch must hydrate on replacement device", restored)
        assertEquals(
            "Batch must point to Device B's local parent id, not Device A's id",
            deviceBItemId,
            restored!!.inventoryItemId
        )
        assertEquals(itemGlobalId, restored.inventoryItemGlobalId)
        assertEquals(batchGlobalId, restored.globalId)

        val restoredItem = dao.getInventoryItemByGlobalIdAndBranch(itemGlobalId, branchId)
        assertNotNull(restoredItem)
        assertEquals(deviceBItemId, restoredItem!!.id)
        assertEquals(25, restoredItem.stockQuantity)
    }

    @Test
    fun testBatchMetadataAndVersionIncrementOnInitialStockIntake() = runBlocking {
        val branchId = "BRANCH_LAGOS_MAIN"
        val userUid = "USER_PHARMACIST_01"

        val item = InventoryItem(
            id = 0,
            name = "Paracetamol 500mg",
            dosage = "500mg",
            stockQuantity = 0,
            minRequiredStock = 10,
            category = "Analgesic",
            price = 500.0,
            expiryDate = 1800000000000L,
            batchNumber = "BATCH-INITIAL-01",
            supplier = "Emzor",
            unitForm = "Tablet",
            branchId = branchId,
            originatingUserUid = userUid
        )

        val batch = InventoryBatch(
            id = 0,
            inventoryItemId = 0,
            batchNumber = "BATCH-INITIAL-01",
            stockQuantity = 50,
            expiryDate = 1800000000000L,
            branchId = branchId,
            version = 1L
        )

        val ledger = InventoryLedgerEntry(
            id = 0,
            inventoryItemId = 0,
            itemName = item.name,
            batchNumber = batch.batchNumber,
            transactionType = "INTAKE",
            debitAccount = "INVENTORY",
            creditAccount = "SUPPLIER",
            quantity = 50,
            unitPrice = 500.0,
            totalValue = 50 * 500.0,
            notes = "Initial Stock Intake",
            branchId = branchId
        )

        val outbox = SyncOutboxRecord(
            id = 0,
            branchId = branchId,
            entityType = "INVENTORY",
            entityId = "0",
            operationType = "UPSERT",
            payloadJson = "{\"name\":\"Paracetamol 500mg\",\"branchId\":\"$branchId\"}",
            clientTransactionId = "TX_INIT_001",
            originatingUserUid = userUid
        )

        val itemId = dao.executeInitialStockIntakeTransaction(item, batch, ledger, outbox)
        assertTrue("Item ID must be positive", itemId > 0)

        val batches = dao.getBatchesForItemDirect(itemId.toInt())
        assertEquals("Must have exactly 1 batch", 1, batches.size)
        val createdBatch = batches.first()

        assertEquals(itemId.toInt(), createdBatch.inventoryItemId)
        assertEquals("BATCH-INITIAL-01", createdBatch.batchNumber)
        assertEquals(50, createdBatch.stockQuantity)
        assertEquals(branchId, createdBatch.branchId)
        assertEquals(userUid, createdBatch.originatingUserUid)
        assertEquals(1L, createdBatch.version)
        assertTrue("globalId must be populated", createdBatch.globalId.isNotBlank())
        assertTrue("updatedAt must be populated", createdBatch.updatedAt > 0L)

        val batchOutbox = dao.getPendingOutboxRecords()
            .firstOrNull { it.entityType == "INVENTORY_BATCH" }
        assertNotNull("Initial stock intake must create a durable batch outbox", batchOutbox)
        assertEquals(createdBatch.globalId, batchOutbox!!.entityId)
        val batchPayload = org.json.JSONObject(batchOutbox.payloadJson)
        assertEquals(createdBatch.id, batchPayload.getInt("id"))
        assertEquals(itemId.toInt(), batchPayload.getInt("inventoryItemId"))
        assertEquals(createdBatch.globalId, batchPayload.getString("globalId"))
        assertEquals(createdBatch.version, batchPayload.getLong("version"))
        assertEquals(createdBatch.stockQuantity, batchPayload.getInt("stockQuantity"))
        assertEquals(branchId, batchPayload.getString("branchId"))
        assertEquals(userUid, batchPayload.getString("originatingUserUid"))
    }

    @Test
    fun testBatchVersionIncrementOnMutationTransaction() = runBlocking {
        val branchId = "BRANCH_LAGOS_MAIN"
        val userUid = "USER_PHARMACIST_01"

        val item = InventoryItem(
            id = 0,
            name = "Amoxicillin 500mg",
            dosage = "500mg",
            stockQuantity = 0,
            minRequiredStock = 5,
            category = "Antibiotic",
            price = 1200.0,
            expiryDate = 1800000000000L,
            batchNumber = "BATCH-AMOX-01",
            supplier = "Glaxo",
            unitForm = "Capsule",
            branchId = branchId,
            originatingUserUid = userUid
        )

        val initialBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 0,
            batchNumber = "BATCH-AMOX-01",
            stockQuantity = 40,
            expiryDate = 1800000000000L,
            branchId = branchId,
            version = 1L
        )

        val ledger1 = InventoryLedgerEntry(
            id = 0,
            inventoryItemId = 0,
            itemName = item.name,
            batchNumber = initialBatch.batchNumber,
            transactionType = "INTAKE",
            debitAccount = "INVENTORY",
            creditAccount = "SUPPLIER",
            quantity = 40,
            unitPrice = 1200.0,
            totalValue = 40 * 1200.0,
            notes = "Initial Stock",
            branchId = branchId
        )

        val outbox1 = SyncOutboxRecord(
            id = 0,
            branchId = branchId,
            entityType = "INVENTORY",
            entityId = "0",
            operationType = "UPSERT",
            payloadJson = "{\"name\":\"Amoxicillin 500mg\"}",
            clientTransactionId = "TX_AMOX_001",
            originatingUserUid = userUid
        )

        val itemId = dao.executeInitialStockIntakeTransaction(item, initialBatch, ledger1, outbox1)
        val createdBatch = dao.getBatchesForItemDirect(itemId.toInt()).first()
        assertEquals(1L, createdBatch.version)

        // Mutate batch: add 20 units
        val persistedItem = dao.getInventoryItemById(itemId.toInt())!!
        val mutatedBatch = createdBatch.copy(stockQuantity = 60)
        val ledger2 = InventoryLedgerEntry(
            id = 0,
            inventoryItemId = itemId.toInt(),
            itemName = item.name,
            batchNumber = createdBatch.batchNumber,
            transactionType = "STOCK_ADJUSTMENT",
            debitAccount = "INVENTORY",
            creditAccount = "SUPPLIER",
            quantity = 20,
            unitPrice = 1200.0,
            totalValue = 20 * 1200.0,
            notes = "Stock Received",
            branchId = branchId
        )
        val outbox2 = SyncOutboxRecord(
            id = 0,
            branchId = branchId,
            entityType = "INVENTORY_BATCH",
            entityId = createdBatch.id.toString(),
            operationType = "UPSERT",
            payloadJson = "{\"id\":${createdBatch.id},\"stockQuantity\":60,\"version\":2}",
            clientTransactionId = "TX_AMOX_002",
            originatingUserUid = userUid
        )

        dao.executeInventoryBatchMutationTransaction(
            updatedItem = persistedItem,
            updatedBatches = listOf(mutatedBatch),
            ledgerEntry = ledger2,
            outboxRecord = outbox2
        )

        val updatedBatches = dao.getBatchesForItemDirect(itemId.toInt())
        val updatedBatch = updatedBatches.first()
        assertEquals(60, updatedBatch.stockQuantity)
        assertEquals("Version must increment from 1 to 2", 2L, updatedBatch.version)
        assertEquals(persistedItem.branchId, updatedBatch.branchId)
    }

    @Test
    fun testCloudSyncWorkerDrainsInventoryBatchOutbox() = runBlocking {
        val branchId = "BRANCH_LAGOS_MAIN"
        val userUid = "USER_PHARMACIST_01"
        val parent = InventoryItem(
            id = 1,
            globalId = "GLOBAL-PARENT-101",
            name = "Batch sync test medicine",
            dosage = "10mg",
            stockQuantity = 75,
            minRequiredStock = 0,
            category = "Test",
            branchId = branchId,
            originatingUserUid = userUid
        )
        dao.insertInventoryItem(parent)
        dao.insertInventoryBatch(
            InventoryBatch(
                id = 101,
                inventoryItemId = parent.id,
                inventoryItemGlobalId = parent.globalId,
                batchNumber = "BATCH-SYNC-01",
                stockQuantity = 75,
                expiryDate = 1800000000000L,
                branchId = branchId,
                originatingUserUid = userUid,
                globalId = "GLOBAL-BATCH-101"
            )
        )

        val outboxRecord = SyncOutboxRecord(
            id = 0,
            branchId = branchId,
            entityType = "INVENTORY_BATCH",
            entityId = "GLOBAL-BATCH-101",
            operationType = "UPSERT",
            payloadJson = "{\"id\":101,\"inventoryItemId\":1,\"inventoryItemGlobalId\":\"GLOBAL-PARENT-101\",\"globalId\":\"GLOBAL-BATCH-101\",\"batchNumber\":\"BATCH-SYNC-01\",\"stockQuantity\":75,\"version\":3,\"branchId\":\"$branchId\"}",
            clientTransactionId = "TX_SYNC_BATCH_001",
            originatingUserUid = userUid,
            status = "PENDING"
        )
        val outboxId = dao.insertOutboxRecord(outboxRecord)

        // Run worker
        val worker = androidx.work.testing.TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        val pending = dao.getPendingOutboxRecords(0L)
        assertTrue("Outbox record should no longer be pending", pending.none { it.id == outboxId.toInt() })

        // Verify fake remote data source received the batch document
        val remoteDoc = fakeRemoteDataSource.documents["branch_inventory_${branchId}_batch_GLOBAL-BATCH-101"]
        assertNotNull("Remote document must be uploaded", remoteDoc)
        assertEquals("INVENTORY_BATCH", remoteDoc?.get("entityType"))
        assertEquals("BATCH-SYNC-01", remoteDoc?.get("batchNumber"))
        assertEquals(75, (remoteDoc?.get("stockQuantity") as? Number)?.toInt())
        assertEquals(3L, (remoteDoc?.get("version") as? Number)?.toLong())
    }

    @Test
    fun testCloudSyncWorkerHandlesVersionConflictWithoutCrashing() = runBlocking {
        val branchId = "BRANCH_LAGOS_MAIN"
        val userUid = "USER_PHARMACIST_01"
        val parent = InventoryItem(
            id = 2,
            globalId = "GLOBAL-PARENT-202",
            name = "Batch conflict test medicine",
            dosage = "10mg",
            stockQuantity = 90,
            minRequiredStock = 0,
            category = "Test",
            branchId = branchId,
            originatingUserUid = userUid
        )
        dao.insertInventoryItem(parent)
        dao.insertInventoryBatch(
            InventoryBatch(
                id = 202,
                inventoryItemId = parent.id,
                inventoryItemGlobalId = parent.globalId,
                batchNumber = "BATCH-CONFLICT-01",
                stockQuantity = 90,
                expiryDate = 1800000000000L,
                branchId = branchId,
                originatingUserUid = userUid,
                globalId = "GLOBAL-BATCH-202"
            )
        )

        // Put a newer version in remote data source (remoteVersion = 5)
        fakeRemoteDataSource.documents["branch_inventory_${branchId}_batch_GLOBAL-BATCH-202"] = mutableMapOf(
            "id" to 202,
            "inventoryItemId" to 2,
            "inventoryItemGlobalId" to "GLOBAL-PARENT-202",
            "globalId" to "GLOBAL-BATCH-202",
            "batchNumber" to "BATCH-CONFLICT-01",
            "stockQuantity" to 100,
            "version" to 5L,
            "branchId" to branchId,
            "entityType" to "INVENTORY_BATCH"
        )

        // Local outbox has stale version 2
        val outboxRecord = SyncOutboxRecord(
            id = 0,
            branchId = branchId,
            entityType = "INVENTORY_BATCH",
            entityId = "GLOBAL-BATCH-202",
            operationType = "UPSERT",
            payloadJson = "{\"id\":202,\"inventoryItemId\":2,\"inventoryItemGlobalId\":\"GLOBAL-PARENT-202\",\"globalId\":\"GLOBAL-BATCH-202\",\"batchNumber\":\"BATCH-CONFLICT-01\",\"stockQuantity\":90,\"version\":2,\"branchId\":\"$branchId\"}",
            clientTransactionId = "TX_CONFLICT_001",
            originatingUserUid = userUid,
            status = "PENDING"
        )
        dao.insertOutboxRecord(outboxRecord)

        val worker = androidx.work.testing.TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        val records = dao.getOutboxRecordsForBranch(branchId).first()
        val conflictRecord = records.first { it.clientTransactionId == "TX_CONFLICT_001" }
        assertEquals("FAILED", conflictRecord.status)
        assertTrue("Error message must indicate version conflict", conflictRecord.errorMessage?.contains("Version conflict") == true)
    }

    @Test
    fun testRemoteBatchIngestionRecalculatesAggregateStockWithoutEcho() = runBlocking {
        val branchId = "BRANCH_LAGOS_MAIN"
        val userUid = "USER_PHARMACIST_01"

        // 1. Create local InventoryItem
        val localItem = InventoryItem(
            id = 10,
            name = "Ciprofloxacin 500mg",
            dosage = "500mg",
            stockQuantity = 0,
            minRequiredStock = 10,
            category = "Antibiotic",
            price = 1800.0,
            expiryDate = 1800000000000L,
            batchNumber = "",
            supplier = "Pfizer",
            unitForm = "Tablet",
            branchId = branchId,
            originatingUserUid = userUid,
            globalId = "ITEM_GLOBAL_CIPRO_10",
        )
        dao.insertInventoryItem(localItem)

        // 2. Put 2 remote batches in fakeRemoteDataSource for this item
        val batch1Doc = mapOf(
            "id" to 101,
            "inventoryItemId" to 10,
            "inventoryItemGlobalId" to "ITEM_GLOBAL_CIPRO_10",
            "batchNumber" to "BATCH-CIPRO-A",
            "stockQuantity" to 30,
            "expiryDate" to 1800000000000L,
            "branchId" to branchId,
            "version" to 1L,
            "updatedAt" to 1700000000000L,
            "status" to "ACTIVE",
            "entityType" to "INVENTORY_BATCH",
            "globalId" to "GLOBAL-CIPRO-A",
            "originatingUserUid" to userUid
        )
        val batch2Doc = mapOf(
            "id" to 102,
            "inventoryItemId" to 10,
            "inventoryItemGlobalId" to "ITEM_GLOBAL_CIPRO_10",
            "batchNumber" to "BATCH-CIPRO-B",
            "stockQuantity" to 25,
            "expiryDate" to 1850000000000L,
            "branchId" to branchId,
            "version" to 1L,
            "updatedAt" to 1700000000000L,
            "status" to "ACTIVE",
            "entityType" to "INVENTORY_BATCH",
            "globalId" to "GLOBAL-CIPRO-B",
            "originatingUserUid" to userUid
        )
        fakeRemoteDataSource.documents["branch_inventory_${branchId}_batch_101"] = batch1Doc.toMutableMap()
        fakeRemoteDataSource.documents["branch_inventory_${branchId}_batch_102"] = batch2Doc.toMutableMap()

        // 3. Clear local outbox to test No Echo Invariant
        dao.clearSyncOutbox()

        // 4. Run CloudSyncWorker
        val worker = androidx.work.testing.TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        // 5. Verify local batches were ingested
        val ingestedBatches = dao.getBatchesForItemDirect(10)
        assertEquals("Both batches must be ingested locally", 2, ingestedBatches.size)

        // 6. Verify parent item's aggregate stockQuantity was recalculated to 30 + 25 = 55
        val updatedItem = dao.getInventoryItemById(10)!!
        assertEquals("Parent item stockQuantity must be derived from active batches (30 + 25)", 55, updatedItem.stockQuantity)

        // 7. Verify NO OUTBOX ECHO
        val outboxRecords = dao.getOutboxRecordsForBranch(branchId).first()
        assertTrue("Remote ingestion must NOT produce outbox records (No Echo Invariant)", outboxRecords.isEmpty())
    }

    @Test
    fun testRemoteBatchIngestionRespectsBranchIsolation() = runBlocking {
        val branchId = "BRANCH_LAGOS_MAIN"
        val foreignBranchId = "BRANCH_ABUJA_MAIN"
        val userUid = "USER_PHARMACIST_01"

        // Local item in Lagos branch
        val localItem = InventoryItem(
            id = 20,
            name = "Metformin 500mg",
            dosage = "500mg",
            stockQuantity = 0,
            minRequiredStock = 10,
            category = "Antidiabetic",
            price = 900.0,
            expiryDate = 1800000000000L,
            batchNumber = "",
            supplier = "Sanofi",
            unitForm = "Tablet",
            branchId = branchId,
            originatingUserUid = userUid
        )
        dao.insertInventoryItem(localItem)

        // Remote batch document from Abuja branch
        val foreignBatchDoc = mapOf(
            "id" to 201,
            "inventoryItemId" to 20,
            "batchNumber" to "BATCH-FOREIGN-01",
            "stockQuantity" to 100,
            "expiryDate" to 1800000000000L,
            "branchId" to foreignBranchId,
            "version" to 1L,
            "status" to "ACTIVE",
            "entityType" to "INVENTORY_BATCH",
            "globalId" to "GLOBAL-FOREIGN-01"
        )
        fakeRemoteDataSource.documents["branch_inventory_${foreignBranchId}_batch_201"] = foreignBatchDoc.toMutableMap()

        val worker = androidx.work.testing.TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        // Foreign batch must NOT be ingested into Lagos database
        val batches = dao.getBatchesForItemDirect(20)
        assertTrue("Foreign batch must not be ingested", batches.isEmpty())

        val itemAfterSync = dao.getInventoryItemById(20)!!
        assertEquals("Stock must remain 0", 0, itemAfterSync.stockQuantity)
    }

    @Test
    fun testBatchLookupIsStrictlyBranchScoped() = runBlocking {
        val branchA = "BRANCH_LAGOS_MAIN"
        val branchB = "BRANCH_ABUJA_MAIN"
        val globalId = "GLOBAL-BATCH-UUID-12345"

        val batchA = InventoryBatch(
            id = 100,
            inventoryItemId = 1,
            batchNumber = "BATCH-A-01",
            stockQuantity = 50,
            expiryDate = 1800000000000L,
            branchId = branchA,
            globalId = globalId,
            status = BatchStatus.ACTIVE
        )
        dao.insertInventoryBatch(batchA)

        // Lookup in Branch A should succeed
        val foundA = dao.getBatchByBranchAndGlobalId(branchA, globalId)
        assertNotNull("Batch must be found in Branch A", foundA)
        assertEquals("Batch ID must match", 100, foundA?.id)

        // Lookup in Branch B with same globalId MUST return null
        val foundB = dao.getBatchByBranchAndGlobalId(branchB, globalId)
        assertNull("Batch must NOT be found when queried under Branch B", foundB)
    }

    @Test
    fun testCheckoutFailsClosedOnBatchBranchMismatch() = runBlocking {
        val branchA = "BRANCH_LAGOS_MAIN"
        val branchB = "BRANCH_ABUJA_MAIN"
        val userUid = "USER_01"

        val item = InventoryItem(
            id = 50,
            name = "Amoxicillin 500mg",
            dosage = "500mg",
            stockQuantity = 100,
            minRequiredStock = 10,
            category = "Antibiotic",
            price = 1200.0,
            expiryDate = 1800000000000L,
            batchNumber = "BATCH-50",
            supplier = "GSK",
            unitForm = "Capsule",
            branchId = branchA,
            originatingUserUid = userUid
        )
        dao.insertInventoryItem(item)

        val batchFromBranchB = InventoryBatch(
            id = 501,
            inventoryItemId = 50,
            batchNumber = "BATCH-FOREIGN",
            stockQuantity = 10,
            expiryDate = 1800000000000L,
            branchId = branchB,
            status = BatchStatus.ACTIVE
        )

        val sale = MedicationSale(
            productName = "Amoxicillin 500mg",
            quantitySold = 5,
            salePrice = 1200.0,
            clientTransactionId = "SALE_FAIL_MISMATCH",
            branchId = branchA,
            originatingUserUid = userUid
        )

        val ledgerEntry = InventoryLedgerEntry(
            inventoryItemId = 50,
            itemName = "Amoxicillin 500mg",
            batchNumber = "BATCH-FOREIGN",
            transactionType = "SALE",
            debitAccount = "CUSTOMER:POS",
            creditAccount = "BRANCH:Lagos",
            quantity = 5,
            unitPrice = 1200.0,
            totalValue = 6000.0,
            branchId = branchA
        )

        val outbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "SALE",
            entityId = "1",
            operationType = "INSERT",
            payloadJson = "{\"id\":1}",
            originatingUserUid = userUid,
            clientTransactionId = "SALE_FAIL_MISMATCH"
        )

        var thrown = false
        try {
            dao.executeCheckoutTransaction(
                updatedItem = item,
                updatedBatches = listOf(batchFromBranchB),
                sale = sale,
                ledgerEntry = ledgerEntry,
                outboxRecord = outbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
            assertTrue("Error message must indicate branch mismatch", e.message?.contains("branchId") == true)
        }
        assertTrue("Transaction must throw IllegalArgumentException on branch mismatch", thrown)
    }

    @Test
    fun testMutationFailsClosedOnBatchBranchMismatch() = runBlocking {
        val branchA = "BRANCH_LAGOS_MAIN"
        val branchB = "BRANCH_ABUJA_MAIN"
        val userUid = "USER_01"

        val item = InventoryItem(
            id = 60,
            name = "Paracetamol 500mg",
            dosage = "500mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "Analgesic",
            price = 200.0,
            expiryDate = 1800000000000L,
            batchNumber = "BATCH-60",
            supplier = "Emzor",
            unitForm = "Tablet",
            branchId = branchA,
            originatingUserUid = userUid
        )
        dao.insertInventoryItem(item)

        val foreignBatch = InventoryBatch(
            id = 601,
            inventoryItemId = 60,
            batchNumber = "BATCH-FOREIGN-60",
            stockQuantity = 20,
            expiryDate = 1800000000000L,
            branchId = branchB,
            status = BatchStatus.ACTIVE
        )

        val ledgerEntry = InventoryLedgerEntry(
            inventoryItemId = 60,
            itemName = "Paracetamol 500mg",
            batchNumber = "BATCH-FOREIGN-60",
            transactionType = "ADJUSTMENT",
            debitAccount = "EXPENSE:WriteOff",
            creditAccount = "BRANCH:Lagos",
            quantity = 20,
            unitPrice = 200.0,
            totalValue = 4000.0,
            branchId = branchA
        )

        val outbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "INVENTORY",
            entityId = "60",
            operationType = "UPSERT",
            payloadJson = "{\"id\":60}",
            originatingUserUid = userUid,
            clientTransactionId = "MUT_FAIL_MISMATCH"
        )

        var thrown = false
        try {
            dao.executeInventoryBatchMutationTransaction(
                updatedItem = item,
                updatedBatches = listOf(foreignBatch),
                ledgerEntry = ledgerEntry,
                outboxRecord = outbox
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
            assertTrue("Error message must indicate branch mismatch", e.message?.contains("branchId") == true)
        }
        assertTrue("Transaction must throw IllegalArgumentException on branch mismatch", thrown)
    }

    @Test
    fun testStockDerivedAuthoritativelyFromActiveBatchesOnly() = runBlocking {
        val branchId = "BRANCH_LAGOS_MAIN"
        val userUid = "USER_01"

        val item = InventoryItem(
            id = 70,
            name = "Cough Syrup",
            dosage = "100ml",
            stockQuantity = 0,
            minRequiredStock = 5,
            category = "Respiratory",
            price = 1500.0,
            expiryDate = 1800000000000L,
            batchNumber = "BATCH-70",
            supplier = "PZ Cussons",
            unitForm = "Bottle",
            branchId = branchId,
            originatingUserUid = userUid
        )
        dao.insertInventoryItem(item)

        val activeBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 70,
            batchNumber = "BATCH-ACTIVE",
            stockQuantity = 30,
            expiryDate = 1800000000000L,
            branchId = branchId,
            status = BatchStatus.ACTIVE
        )

        val expiredBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 70,
            batchNumber = "BATCH-EXPIRED",
            stockQuantity = 20,
            expiryDate = 1600000000000L,
            branchId = branchId,
            status = BatchStatus.EXPIRED
        )

        val quarantinedBatch = InventoryBatch(
            id = 0,
            inventoryItemId = 70,
            batchNumber = "BATCH-QUARANTINED",
            stockQuantity = 15,
            expiryDate = 1800000000000L,
            branchId = branchId,
            status = BatchStatus.QUARANTINED
        )

        val ledgerEntry = InventoryLedgerEntry(
            inventoryItemId = 70,
            itemName = "Cough Syrup",
            batchNumber = "BATCH-ACTIVE",
            transactionType = "ADJUSTMENT",
            debitAccount = "EXPENSE:Adjustment",
            creditAccount = "BRANCH:Lagos",
            quantity = 30,
            unitPrice = 1500.0,
            totalValue = 45000.0,
            branchId = branchId
        )

        val outbox = SyncOutboxRecord(
            branchId = branchId,
            entityType = "INVENTORY",
            entityId = "70",
            operationType = "UPSERT",
            payloadJson = "{\"id\":70}",
            originatingUserUid = userUid,
            clientTransactionId = "MUT_70"
        )

        // Mutate with all three batches
        dao.executeInventoryBatchMutationTransaction(
            updatedItem = item,
            updatedBatches = listOf(activeBatch, expiredBatch, quarantinedBatch),
            ledgerEntry = ledgerEntry,
            outboxRecord = outbox
        )

        val persistedItem = dao.getInventoryItemById(70)!!
        // Only active batch (stock = 30) should be included in item stockQuantity
        assertEquals("Stock quantity must equal sum of active batches only (30)", 30, persistedItem.stockQuantity)
    }

    @Test
    fun testGlobalIdItemConflictFailsClosed() = runBlocking {
        val branchA = "BRANCH_LAGOS_MAIN"
        val userUid = "USER_01"

        val itemA = InventoryItem(
            id = 80,
            name = "Item A",
            dosage = "500mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "General",
            price = 100.0,
            expiryDate = 1800000000000L,
            batchNumber = "BATCH-A",
            supplier = "GSK",
            unitForm = "Tablet",
            branchId = branchA,
            originatingUserUid = userUid
        )
        val itemB = InventoryItem(
            id = 81,
            name = "Item B",
            dosage = "250mg",
            stockQuantity = 0,
            minRequiredStock = 10,
            category = "General",
            price = 200.0,
            expiryDate = 1800000000000L,
            batchNumber = "BATCH-B",
            supplier = "GSK",
            unitForm = "Tablet",
            branchId = branchA,
            originatingUserUid = userUid
        )
        dao.insertInventoryItem(itemA)
        dao.insertInventoryItem(itemB)

        val batchA = InventoryBatch(
            id = 801,
            inventoryItemId = 80,
            batchNumber = "BATCH-A",
            stockQuantity = 50,
            expiryDate = 1800000000000L,
            branchId = branchA,
            globalId = "GLOBAL-CONFLICT-001",
            status = BatchStatus.ACTIVE,
            version = 1L
        )
        dao.insertInventoryBatch(batchA)

        // Incoming remote batch claims globalId GLOBAL-CONFLICT-001 but points to itemB (81)
        val conflictingDoc = mapOf(
            "inventoryItemId" to 81,
            "batchNumber" to "BATCH-CONFLICT",
            "stockQuantity" to 999,
            "expiryDate" to 1800000000000L,
            "branchId" to branchA,
            "version" to 2L,
            "status" to "ACTIVE",
            "entityType" to "INVENTORY_BATCH",
            "globalId" to "GLOBAL-CONFLICT-001"
        )
        fakeRemoteDataSource.documents["branch_inventory_${branchA}_batch_conflicting"] = conflictingDoc.toMutableMap()

        val worker = androidx.work.testing.TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        // Invariant: batch 801 must NOT be mutated, inventoryItemId must remain 80, stock must remain 50
        val localBatch = dao.getBatchByBranchAndGlobalId(branchA, "GLOBAL-CONFLICT-001")!!
        assertEquals("Inventory item ID must remain 80", 80, localBatch.inventoryItemId)
        assertEquals("Stock quantity must remain 50", 50, localBatch.stockQuantity)
        assertEquals("Version must remain 1", 1L, localBatch.version)

        val persistedItemA = dao.getInventoryItemById(80)!!
        assertEquals("Item A stock must remain 50", 50, persistedItemA.stockQuantity)
        val persistedItemB = dao.getInventoryItemById(81)!!
        assertEquals("Item B stock must remain 0", 0, persistedItemB.stockQuantity)
    }

    @Test
    fun testGlobalIdIsAuthoritativeOverBatchNumber() = runBlocking {
        val branchA = "BRANCH_LAGOS_MAIN"
        val userUid = "USER_01"

        val itemA = InventoryItem(
            id = 82,
            name = "Item 82",
            dosage = "500mg",
            stockQuantity = 40,
            minRequiredStock = 10,
            category = "General",
            price = 100.0,
            expiryDate = 1800000000000L,
            batchNumber = "BATCH-OLD",
            supplier = "GSK",
            unitForm = "Tablet",
            branchId = branchA,
            originatingUserUid = userUid,
            globalId = "ITEM_GLOBAL_82",
        )
        dao.insertInventoryItem(itemA)

        val batchA = InventoryBatch(
            id = 821,
            inventoryItemId = 82,
            batchNumber = "BATCH-OLD",
            stockQuantity = 40,
            expiryDate = 1800000000000L,
            branchId = branchA,
            globalId = "GLOBAL-AUTH-01",
            status = BatchStatus.ACTIVE,
            version = 1L
        )
        dao.insertInventoryBatch(batchA)

        // Remote batch has same globalId and item, but updated batchNumber and stock
        val remoteDoc = mapOf(
            "inventoryItemId" to 82,
            "inventoryItemGlobalId" to "ITEM_GLOBAL_82",
            "batchNumber" to "BATCH-NEW",
            "stockQuantity" to 60,
            "expiryDate" to 1800000000000L,
            "branchId" to branchA,
            "version" to 2L,
            "updatedAt" to System.currentTimeMillis(),
            "status" to "ACTIVE",
            "entityType" to "INVENTORY_BATCH",
            "globalId" to "GLOBAL-AUTH-01",
            "originatingUserUid" to userUid
        )
        fakeRemoteDataSource.documents["branch_inventory_${branchA}_batch_auth"] = remoteDoc.toMutableMap()

        val worker = androidx.work.testing.TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        val localBatch = dao.getBatchByBranchAndGlobalId(branchA, "GLOBAL-AUTH-01")!!
        assertEquals("Batch number must be updated to BATCH-NEW", "BATCH-NEW", localBatch.batchNumber)
        assertEquals("Stock quantity must be updated to 60", 60, localBatch.stockQuantity)
        assertEquals("Version must be 2", 2L, localBatch.version)

        val persistedItem = dao.getInventoryItemById(82)!!
        assertEquals("Item stock must be updated to 60", 60, persistedItem.stockQuantity)
    }

    @Test
    fun testMissingGlobalIdRejectedSafely() = runBlocking {
        val branchA = "BRANCH_LAGOS_MAIN"
        val userUid = "USER_01"

        val itemA = InventoryItem(
            id = 83,
            name = "Item 83",
            dosage = "500mg",
            stockQuantity = 0,
            minRequiredStock = 10,
            category = "General",
            price = 100.0,
            expiryDate = 1800000000000L,
            batchNumber = "BATCH-83",
            supplier = "GSK",
            unitForm = "Tablet",
            branchId = branchA,
            originatingUserUid = userUid
        )
        dao.insertInventoryItem(itemA)

        val invalidDoc = mapOf(
            "inventoryItemId" to 83,
            "batchNumber" to "BATCH-NO-GLOBAL",
            "stockQuantity" to 25,
            "expiryDate" to 1800000000000L,
            "branchId" to branchA,
            "version" to 1L,
            "status" to "ACTIVE",
            "entityType" to "INVENTORY_BATCH",
            "globalId" to "" // Missing global ID
        )
        fakeRemoteDataSource.documents["branch_inventory_${branchA}_batch_invalid"] = invalidDoc.toMutableMap()

        val worker = androidx.work.testing.TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        val batches = dao.getBatchesForItemDirect(83)
        assertTrue("No batch should be created for missing globalId", batches.isEmpty())

        val persistedItem = dao.getInventoryItemById(83)!!
        assertEquals("Item stock must remain 0", 0, persistedItem.stockQuantity)

        val outbox = dao.getOutboxRecordsForBranch(branchA).first()
        assertTrue("No outbox records should be generated", outbox.isEmpty())
    }

    @Test
    fun testNumericIdFallbackIsRemoved() = runBlocking {
        val branchA = "BRANCH_LAGOS_MAIN"
        val userUid = "USER_01"

        val itemA = InventoryItem(
            id = 84,
            name = "Item 84",
            dosage = "500mg",
            stockQuantity = 30,
            minRequiredStock = 10,
            category = "General",
            price = 100.0,
            expiryDate = 1800000000000L,
            batchNumber = "BATCH-84",
            supplier = "GSK",
            unitForm = "Tablet",
            branchId = branchA,
            originatingUserUid = userUid
        )
        dao.insertInventoryItem(itemA)

        val batchA = InventoryBatch(
            id = 841,
            inventoryItemId = 84,
            batchNumber = "BATCH-84",
            stockQuantity = 30,
            expiryDate = 1800000000000L,
            branchId = branchA,
            globalId = "GLOBAL-LOCAL-841",
            status = BatchStatus.ACTIVE,
            version = 1L
        )
        dao.insertInventoryBatch(batchA)

        // Remote batch has id=841 but DIFFERENT globalId
        val remoteDoc = mapOf(
            "id" to 841,
            "inventoryItemId" to 84,
            "batchNumber" to "BATCH-DIFFERENT",
            "stockQuantity" to 15,
            "expiryDate" to 1800000000000L,
            "branchId" to branchA,
            "version" to 5L,
            "status" to "ACTIVE",
            "entityType" to "INVENTORY_BATCH",
            "globalId" to "DIFFERENT-GLOBAL-ID"
        )
        fakeRemoteDataSource.documents["branch_inventory_${branchA}_batch_diff"] = remoteDoc.toMutableMap()

        val worker = androidx.work.testing.TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        val originalBatch = dao.getBatchByBranchAndGlobalId(branchA, "GLOBAL-LOCAL-841")!!
        assertEquals("Original batch stock must remain untouched", 30, originalBatch.stockQuantity)
        assertEquals("Original batch version must remain 1", 1L, originalBatch.version)
    }

    @Test
    fun testCrossBranchGlobalIdCollisionIsolation() = runBlocking {
        val branchA = "BRANCH_LAGOS_MAIN"
        val branchB = "BRANCH_ABUJA_MAIN"
        val userUid = "USER_01"

        val itemA = InventoryItem(
            id = 85,
            name = "Item A in Lagos",
            dosage = "500mg",
            stockQuantity = 10,
            minRequiredStock = 5,
            category = "General",
            price = 100.0,
            expiryDate = 1800000000000L,
            batchNumber = "BATCH-85",
            supplier = "GSK",
            unitForm = "Tablet",
            branchId = branchA,
            originatingUserUid = userUid,
            globalId = "ITEM_GLOBAL_85",
        )
        val itemB = InventoryItem(
            id = 86,
            name = "Item B in Abuja",
            dosage = "500mg",
            stockQuantity = 20,
            minRequiredStock = 5,
            category = "General",
            price = 100.0,
            expiryDate = 1800000000000L,
            batchNumber = "BATCH-86",
            supplier = "GSK",
            unitForm = "Tablet",
            branchId = branchB,
            originatingUserUid = userUid,
            globalId = "ITEM_GLOBAL_86",
        )
        dao.insertInventoryItem(itemA)
        dao.insertInventoryItem(itemB)

        val batchA = InventoryBatch(
            id = 851,
            inventoryItemId = 85,
            batchNumber = "BATCH-85",
            stockQuantity = 10,
            expiryDate = 1800000000000L,
            branchId = branchA,
            globalId = "GLOBAL-COLLISION-01",
            status = BatchStatus.ACTIVE,
            version = 1L
        )
        val batchB = InventoryBatch(
            id = 861,
            inventoryItemId = 86,
            batchNumber = "BATCH-86",
            stockQuantity = 20,
            expiryDate = 1800000000000L,
            branchId = branchB,
            globalId = "GLOBAL-COLLISION-01",
            status = BatchStatus.ACTIVE,
            version = 1L
        )
        dao.insertInventoryBatch(batchA)
        dao.insertInventoryBatch(batchB)

        // Remote batch for Branch B with same globalId
        val remoteDocB = mapOf(
            "inventoryItemId" to 86,
            "inventoryItemGlobalId" to "ITEM_GLOBAL_86",
            "batchNumber" to "BATCH-86",
            "stockQuantity" to 50,
            "expiryDate" to 1800000000000L,
            "branchId" to branchB,
            "version" to 2L,
            "updatedAt" to System.currentTimeMillis(),
            "status" to "ACTIVE",
            "entityType" to "INVENTORY_BATCH",
            "globalId" to "GLOBAL-COLLISION-01",
            "originatingUserUid" to userUid
        )
        fakeRemoteDataSource.documents["branch_inventory_${branchB}_batch_col"] = remoteDocB.toMutableMap()

        // Switch worker active branch to Branch B
        fakeRemoteDataSource.currentBranchId = branchB
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_branch_id", branchB)
            .apply()
        val worker = androidx.work.testing.TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        val updatedBatchB = dao.getBatchByBranchAndGlobalId(branchB, "GLOBAL-COLLISION-01")!!
        assertEquals("Branch B batch must be updated to 50", 50, updatedBatchB.stockQuantity)

        val untouchedBatchA = dao.getBatchByBranchAndGlobalId(branchA, "GLOBAL-COLLISION-01")!!
        assertEquals("Branch A batch must remain untouched at 10", 10, untouchedBatchA.stockQuantity)
    }
    @Test
    fun testBlockedBatchOutboxRecoversOnlyOnMatchingBranchAndPersistsRemoteAck() = runBlocking {
        val branchA = "BRANCH_LAGOS_MAIN"
        val branchB = "BRANCH_ABUJA_MAIN"
        val userUid = "USER_PHARMACIST_01"
        val now = System.currentTimeMillis()
        val payloadA = """{"id":701,"inventoryItemId":70,"inventoryItemGlobalId":"ITEM-70","batchNumber":"LOT-A","stockQuantity":12,"expiryDate":${now + 86400000L},"status":"ACTIVE","branchId":"$branchA","version":1,"globalId":"BATCH-A","entityType":"INVENTORY_BATCH"}"""
        val payloadB = """{"id":702,"inventoryItemId":70,"inventoryItemGlobalId":"ITEM-70","batchNumber":"LOT-B","stockQuantity":8,"expiryDate":${now + 86400000L},"status":"ACTIVE","branchId":"$branchB","version":1,"globalId":"BATCH-B","entityType":"INVENTORY_BATCH"}"""

        // A recoverable batch outbox must have a valid authoritative local projection.
        // The sibling Branch B record remains blocked and is deliberately not seeded here.
        dao.insertInventoryItem(
            InventoryItem(
                id = 70,
                globalId = "ITEM-70",
                name = "Recovery test medicine",
                dosage = "10mg",
                stockQuantity = 12,
                minRequiredStock = 0,
                category = "Test",
                branchId = branchA,
                originatingUserUid = userUid
            )
        )
        dao.insertInventoryBatch(
            InventoryBatch(
                id = 701,
                inventoryItemId = 70,
                inventoryItemGlobalId = "ITEM-70",
                batchNumber = "LOT-A",
                stockQuantity = 12,
                expiryDate = now + 86400000L,
                branchId = branchA,
                originatingUserUid = userUid,
                globalId = "BATCH-A"
            )
        )

        dao.insertOutboxRecord(SyncOutboxRecord(
            branchId=branchA,entityType="INVENTORY_BATCH",entityId="BATCH-A",operationType="UPSERT",payloadJson=payloadA,
            clientTransactionId="TX_BLOCKED_A",originatingUserUid=userUid,status="BLOCKED",
            errorMessage="User $userUid not authorized for branch $branchA"
        ))
        dao.insertOutboxRecord(SyncOutboxRecord(
            branchId=branchB,entityType="INVENTORY_BATCH",entityId="BATCH-B",operationType="UPSERT",payloadJson=payloadB,
            clientTransactionId="TX_BLOCKED_B",originatingUserUid=userUid,status="BLOCKED",
            errorMessage="User $userUid not authorized for branch $branchB"
        ))

        assertTrue("Blocked uploads are excluded from the ordinary pending queue",
            dao.getPendingOutboxRecords(now-300000L).isEmpty())
        assertEquals(listOf("TX_BLOCKED_A"),
            dao.getRecoverableBlockedOutboxRecords(branchA).map { it.clientTransactionId })

        val worker = androidx.work.testing.TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        val recoveredA = dao.getOutboxRecordsForBranch(branchA).first().single { it.clientTransactionId=="TX_BLOCKED_A" }
        assertEquals("SYNCED", recoveredA.status)
        assertNull(recoveredA.errorMessage)
        assertTrue(fakeRemoteDataSource.documents.containsKey("branch_inventory_${branchA}_batch_BATCH-A"))

        val untouchedB = dao.getOutboxRecordsForBranch(branchB).first().single { it.clientTransactionId=="TX_BLOCKED_B" }
        assertEquals("BLOCKED", untouchedB.status)
        assertFalse(fakeRemoteDataSource.documents.containsKey("branch_inventory_${branchB}_batch_BATCH-B"))
    }


    @Test
    fun testCloudSyncWorkerBlocksBatchWithMismatchedPersistedParentIdentity() = runBlocking {
        val branchId = "BRANCH_LAGOS_MAIN"
        val userUid = "USER_PHARMACIST_01"
        val parent = InventoryItem(
            id = 303,
            globalId = "GLOBAL-PARENT-303",
            name = "Batch identity guard test medicine",
            dosage = "10mg",
            stockQuantity = 10,
            minRequiredStock = 0,
            category = "Test",
            branchId = branchId,
            originatingUserUid = userUid
        )
        dao.insertInventoryItem(parent)
        // Deliberately seed an invalid historical local row to verify the final
        // upload boundary refuses to publish it, even if it predates DAO guards.
        dao.insertInventoryBatch(
            InventoryBatch(
                id = 3303,
                inventoryItemId = parent.id,
                inventoryItemGlobalId = "WRONG-PARENT-GLOBAL",
                batchNumber = "BATCH-IDENTITY-GUARD",
                stockQuantity = 10,
                expiryDate = 1800000000000L,
                branchId = branchId,
                originatingUserUid = userUid,
                globalId = "GLOBAL-BATCH-303"
            )
        )
        dao.insertOutboxRecord(
            SyncOutboxRecord(
                branchId = branchId,
                entityType = "INVENTORY_BATCH",
                entityId = "GLOBAL-BATCH-303",
                operationType = "UPSERT",
                payloadJson = "{\"id\":3303,\"inventoryItemId\":303,\"inventoryItemGlobalId\":\"WRONG-PARENT-GLOBAL\",\"globalId\":\"GLOBAL-BATCH-303\",\"batchNumber\":\"BATCH-IDENTITY-GUARD\",\"stockQuantity\":10,\"version\":1,\"branchId\":\"$branchId\"}",
                clientTransactionId = "TX_BATCH_IDENTITY_GUARD",
                originatingUserUid = userUid,
                status = "PENDING"
            )
        )

        val worker = androidx.work.testing.TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        val record = dao.getOutboxRecordsForBranch(branchId).first()
            .first { it.clientTransactionId == "TX_BATCH_IDENTITY_GUARD" }
        assertEquals("FAILED", record.status)
        assertTrue(record.errorMessage.orEmpty().contains("parent global identity"))
        assertFalse(
            "Mismatched batch must never be published",
            fakeRemoteDataSource.documents.containsKey("branch_inventory_${branchId}_batch_GLOBAL-BATCH-303")
        )
    }

}
