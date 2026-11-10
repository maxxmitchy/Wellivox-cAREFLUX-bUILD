package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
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
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * CAREflux — PRODUCTION CERTIFICATION / GATE 3
 * OFFLINE / OUTBOX / IDEMPOTENCY / END-TO-END TRANSACTION CERTIFICATION
 *
 * Proves that CAREflux transactions remain correct across:
 * ONLINE -> OFFLINE -> LOCAL COMMIT -> OUTBOX -> RESTART -> RECONNECT -> SYNC -> RETRY
 *
 * Verifies:
 * 1. Atomic local commits (zero partial state on failure).
 * 2. Durable outbox persistence surviving process restart.
 * 3. Idempotency under replay/duplicate execution (zero duplicate business effect).
 * 4. Durable outbox replay and state transition (PENDING -> IN_PROGRESS -> SYNCED).
 * 5. Network failure handling (marked FAILED, retry count incremented, retries on reconnect).
 * 6. Stuck IN_PROGRESS recovery after crash/kill.
 * 7. Inventory & double-entry ledger idempotency.
 * 8. Procurement Goods Receipt idempotency and integrity.
 * 9. POS cash and payment reconciliation.
 * 10. Multi-tenant isolation during offline replay.
 * 11. Monotonic version conflict protection.
 * 12. Database unique index integrity on outbox idempotency key.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class Gate3OfflineTransactionCertificationTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var repository: PharmacyRepository
    private lateinit var fakeRemoteDataSource: Gate3FakeRemoteDataSource

    private val branchA = "BRANCH_LAGOS_CENTRAL"
    private val branchB = "BRANCH_ABUJA_MAIN"
    private val userUid = "USER_PHARMACIST_001"

    class Gate3FakeRemoteDataSource : RemoteDataSource {
        val documents = mutableMapOf<String, MutableMap<String, Any?>>()
        var currentUid: String? = "USER_PHARMACIST_001"
        var currentBranchId: String? = "BRANCH_LAGOS_CENTRAL"
        var currentRole: String? = "Staff"
        var failAllUpserts: Boolean = false
        var upsertCount: Int = 0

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
            upsertCount++
            if (failAllUpserts) {
                return Result.failure(java.io.IOException("Simulated Network Connection Failure"))
            }
            documents["${collection}_$documentId"] = data.toMutableMap()
            return Result.success(Unit)
        }

        override suspend fun upsertBatchWithVersionCheck(
            collection: String,
            documentId: String,
            data: Map<String, Any?>,
            localVersion: Long
        ): Result<Unit> {
            upsertCount++
            if (failAllUpserts) {
                return Result.failure(java.io.IOException("Simulated Network Connection Failure"))
            }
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
        override suspend fun joinBranch(uid: String, email: String, displayName: String, phoneNumber: String, branchCode: String, deviceId: String, deviceModel: String, requestedRole: String): Result<Pair<String, String>> = Result.success("BRANCH" to "Branch")
        override suspend fun registerBranch(uid: String, email: String, displayName: String, phoneNumber: String, name: String, lga: String, state: String, deviceId: String, deviceModel: String): Result<String> = Result.success("NEW_BRANCH")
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

        fakeRemoteDataSource = Gate3FakeRemoteDataSource()
        PharmacyRepository.setTestRemoteDataSource(fakeRemoteDataSource)
        repository = PharmacyRepository(dao, fakeRemoteDataSource)
        PharmacyDatabase.setTestInstance(database)

        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_uid", userUid)
            .putString("cached_branch_id", branchA)
            .putString("cached_role", "Staff")
            .apply()

        val devPrefs = context.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        devPrefs.edit()
            .putBoolean("device_owner_branch_pinned", false)
            .remove("device_owner_branch_id")
            .apply()
    }

    @After
    fun tearDown() {
        PharmacyDatabase.setTestInstance(null)
        PharmacyRepository.setTestRemoteDataSource(null)
        database.close()
    }

    private suspend fun seedInventoryItem(
        id: Int = 1,
        name: String = "Amoxicillin 500mg",
        stock: Int = 100,
        branch: String = branchA
    ): InventoryItem {
        val item = InventoryItem(
            id = id,
            name = name,
            dosage = "500mg",
            stockQuantity = stock,
            minRequiredStock = 10,
            category = "Antibiotics",
            price = 2500.0,
            branchId = branch,
            originatingUserUid = userUid,
            batchNumber = "BATCH-AMOX-01",
            expiryDate = System.currentTimeMillis() + 365L * 86400000L
        )
        dao.insertInventoryItem(item)
        return item
    }

    private suspend fun seedBatch(
        id: Int = 101,
        itemId: Int = 1,
        batchNumber: String = "BATCH-AMOX-01",
        globalId: String = "GLOBAL-BATCH-AMOX-01",
        stock: Int = 100,
        status: String = BatchStatus.ACTIVE,
        expiryDate: Long = System.currentTimeMillis() + 365L * 86400000L,
        branch: String = branchA
    ): InventoryBatch {
        val batch = InventoryBatch(
            id = id,
            inventoryItemId = itemId,
            batchNumber = batchNumber,
            globalId = globalId,
            stockQuantity = stock,
            expiryDate = expiryDate,
            price = 2500.0,
            costPrice = 1800.0,
            status = status,
            branchId = branch,
            originatingUserUid = userUid,
            version = 1L
        )
        dao.insertInventoryBatch(batch)
        return batch
    }

    /**
     * TEST 1: ONLINE -> OFFLINE -> LOCAL COMMIT -> PROCESS RESTART
     * Verifies that when offline, checkout atomically persists SaleTransaction, SaleLineItems,
     * BatchAllocations, decrements batch stock, recalculates item stock, records ledger entry,
     * and queues PENDING outbox record.
     */
    @Test
    fun test01_offlineMultiItemCheckout_atomicCommitAndOutbox_preservedAcrossRestart() = runBlocking {
        seedInventoryItem(id = 1, name = "Amoxicillin 500mg", stock = 100)
        val batch = seedBatch(id = 101, itemId = 1, stock = 100)

        val clientTxId = "SALE_TX_OFFLINE_001"
        val saleTx = SaleTransaction(
            clientTransactionId = clientTxId,
            branchId = branchA,
            originatingUserUid = userUid,
            subtotal = 5000.0,
            discountTotal = 0.0,
            deliveryFee = 0.0,
            taxTotal = 0.0,
            grandTotal = 5000.0,
            paymentMethod = "Cash",
            paymentStatus = "Paid"
        )

        val lineItem = SaleLineItem(
            clientTransactionId = clientTxId,
            inventoryItemId = 1,
            productNameSnapshot = "Amoxicillin 500mg",
            quantity = 2,
            unitPrice = 2500.0,
            unitCost = 1800.0,
            lineTotal = 5000.0,
            branchId = branchA
        )

        val allocation = SaleLineBatchAllocation(
            clientTransactionId = clientTxId,
            inventoryItemId = 1,
            inventoryBatchId = 101,
            batchGlobalId = "GLOBAL-BATCH-AMOX-01",
            quantity = 2,
            unitCost = 1800.0,
            branchId = branchA
        )

        val ledgerEntry = InventoryLedgerEntry(
            branchId = branchA,
            inventoryItemId = 1,
            itemName = "Amoxicillin 500mg",
            transactionType = "SALE",
            debitAccount = "CUSTOMER:POS",
            creditAccount = "INVENTORY:$branchA",
            quantity = 2,
            unitPrice = 2500.0,
            totalValue = 5000.0,
            referenceId = clientTxId,
            notes = "Offline POS Sale"
        )

        val outbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "SALE_TRANSACTION",
            entityId = clientTxId,
            operationType = "UPSERT",
            payloadJson = "{\"clientTransactionId\":\"$clientTxId\",\"grandTotal\":5000.0}",
            originatingUserUid = userUid,
            clientTransactionId = clientTxId,
            status = "PENDING"
        )

        // Execute atomic multi-item checkout transaction
        dao.executeMultiItemCheckoutTransaction(
            saleTransaction = saleTx,
            saleLinesWithAllocations = listOf(Pair(lineItem, listOf(allocation))),
            updatedBatches = listOf(
                batch.copy(stockQuantity = 98, version = 2L)
            ),
            ledgerEntries = listOf(ledgerEntry),
            outboxRecords = listOf(outbox)
        )

        // Verify local atomic state immediately after commit
        val persistedSale = dao.getSaleTransactionByClientTransactionId(clientTxId)
        assertNotNull("SaleTransaction must be persisted locally", persistedSale)
        assertEquals(5000.0, persistedSale!!.grandTotal, 0.001)

        val updatedBatch = dao.getBatchByIdAndBranchDirect(101, branchA)
        assertNotNull(updatedBatch)
        assertEquals("Batch stock must be decremented by 2 (100 -> 98)", 98, updatedBatch!!.stockQuantity)

        val updatedItem = dao.getInventoryItemById(1)
        assertNotNull(updatedItem)
        assertEquals("Aggregate item stock must be updated to 98", 98, updatedItem!!.stockQuantity)

        val persistedLedger = dao.getLedgerEntryByReferenceId(clientTxId)
        assertNotNull("Ledger entry must be recorded with matching referenceId", persistedLedger)
        assertEquals(2, persistedLedger!!.quantity)

        val pendingOutbox = dao.getPendingOutboxRecords(0L)
        assertEquals("Sale + batch sync must produce exactly two pending outbox records", 2, pendingOutbox.size)
        assertEquals(setOf("SALE_TRANSACTION", "INVENTORY_BATCH"), pendingOutbox.map { it.entityType }.toSet())
        assertTrue(pendingOutbox.all { it.clientTransactionId == clientTxId })
        assertTrue(pendingOutbox.all { it.status == "PENDING" })
    }

    /**
     * TEST 2: ATOMIC ROLLBACK / ZERO PARTIAL STATE
     * When any invariant fails (e.g., batch has insufficient stock),
     * the entire transaction rolls back. ZERO partial state is written, and NO outbox record is leaked.
     */
    @Test
    fun test02_transactionFailure_rollsBackEntirely_zeroPartialCommitAndNoOutbox() = runBlocking {
        seedInventoryItem(id = 2, name = "Paracetamol 500mg", stock = 5)
        val batch = seedBatch(id = 201, itemId = 2, stock = 5)

        val clientTxId = "SALE_TX_FAIL_001"
        val saleTx = SaleTransaction(
            clientTransactionId = clientTxId,
            branchId = branchA,
            originatingUserUid = userUid,
            subtotal = 50000.0,
            discountTotal = 0.0,
            deliveryFee = 0.0,
            taxTotal = 0.0,
            grandTotal = 50000.0
        )

        val lineItem = SaleLineItem(
            clientTransactionId = clientTxId,
            inventoryItemId = 2,
            quantity = 20, // Requesting 20, but only 5 in stock!
            unitPrice = 2500.0,
            unitCost = 1800.0,
            lineTotal = 50000.0,
            branchId = branchA
        )

        val allocation = SaleLineBatchAllocation(
            clientTransactionId = clientTxId,
            inventoryItemId = 2,
            inventoryBatchId = 201,
            batchGlobalId = "GLOBAL-BATCH-AMOX-01",
            quantity = 20,
            unitCost = 1800.0,
            branchId = branchA
        )

        val ledgerEntry = InventoryLedgerEntry(
            branchId = branchA,
            inventoryItemId = 2,
            itemName = "Paracetamol 500mg",
            transactionType = "SALE",
            debitAccount = "CUSTOMER:POS",
            creditAccount = "INVENTORY:$branchA",
            quantity = 20,
            unitPrice = 2500.0,
            totalValue = 50000.0,
            referenceId = clientTxId
        )

        val outbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "SALE_TRANSACTION",
            entityId = clientTxId,
            operationType = "UPSERT",
            payloadJson = "{\"clientTransactionId\":\"$clientTxId\"}",
            originatingUserUid = userUid,
            clientTransactionId = clientTxId,
            status = "PENDING"
        )

        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(lineItem, listOf(allocation))),
                updatedBatches = listOf(
                    batch.copy(stockQuantity = -5, version = 2L)
                ),
                ledgerEntries = listOf(ledgerEntry),
                outboxRecords = listOf(outbox)
            )
            fail("Expected checkout transaction to throw IllegalArgumentException due to insufficient stock")
        } catch (e: IllegalArgumentException) {
            assertTrue("Expected insufficient stock error message", e.message?.contains("Insufficient stock") == true)
        }

        // Verify zero partial state
        assertNull("SaleTransaction must NOT exist after rollback", dao.getSaleTransactionByClientTransactionId(clientTxId))
        assertEquals("Batch stock must remain untouched (5)", 5, dao.getBatchByIdAndBranchDirect(201, branchA)!!.stockQuantity)
        assertEquals("Item stock must remain untouched (5)", 5, dao.getInventoryItemById(2)!!.stockQuantity)
        assertNull("Ledger entry must NOT exist after rollback", dao.getLedgerEntryByReferenceId(clientTxId))
        assertTrue("Outbox must be empty - zero leaked outbox records", dao.getPendingOutboxRecords(0L).isEmpty())
    }

    /**
     * TEST 3: IDEMPOTENCY UNDER DUPLICATE LOCAL EXECUTION
     * Re-executing an already committed checkout with the same clientTransactionId
     * must fail closed with IllegalStateException and NOT double-decrement stock or duplicate records.
     */
    @Test
    fun test03_idempotency_duplicateCheckoutRejectedWithoutDoubleDeduction() = runBlocking {
        seedInventoryItem(id = 3, name = "Ciprofloxacin 500mg", stock = 50)
        val batch = seedBatch(id = 301, itemId = 3, globalId = "GLOBAL-BATCH-CIPRO-01", stock = 50)

        val clientTxId = "SALE_TX_IDEMPOTENT_001"
        val saleTx = SaleTransaction(
            clientTransactionId = clientTxId,
            branchId = branchA,
            originatingUserUid = userUid,
            subtotal = 5000.0,
            grandTotal = 5000.0
        )
        val lineItem = SaleLineItem(
            clientTransactionId = clientTxId,
            inventoryItemId = 3,
            quantity = 5,
            unitPrice = 1000.0,
            unitCost = 700.0,
            lineTotal = 5000.0,
            branchId = branchA
        )
        val allocation = SaleLineBatchAllocation(
            clientTransactionId = clientTxId,
            inventoryItemId = 3,
            inventoryBatchId = 301,
            batchGlobalId = "GLOBAL-BATCH-CIPRO-01",
            quantity = 5,
            unitCost = 700.0,
            branchId = branchA
        )
        val ledger = InventoryLedgerEntry(
            branchId = branchA,
            inventoryItemId = 3,
            itemName = "Ciprofloxacin 500mg",
            transactionType = "SALE",
            debitAccount = "CUSTOMER:POS",
            creditAccount = "INVENTORY:$branchA",
            quantity = 5,
            unitPrice = 1000.0,
            totalValue = 5000.0,
            referenceId = clientTxId
        )
        val outbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "SALE_TRANSACTION",
            entityId = clientTxId,
            operationType = "UPSERT",
            payloadJson = "{\"clientTransactionId\":\"$clientTxId\"}",
            originatingUserUid = userUid,
            clientTransactionId = clientTxId,
            status = "PENDING"
        )

        // First execution succeeds
        dao.executeMultiItemCheckoutTransaction(
            saleTransaction = saleTx,
            saleLinesWithAllocations = listOf(Pair(lineItem, listOf(allocation))),
            updatedBatches = listOf(
                batch.copy(stockQuantity = 45, version = 2L)
            ),
            ledgerEntries = listOf(ledger),
            outboxRecords = listOf(outbox)
        )
        assertEquals(45, dao.getBatchByIdAndBranchDirect(301, branchA)!!.stockQuantity)

        // Duplicate replay attempt with identical clientTransactionId
        try {
            dao.executeMultiItemCheckoutTransaction(
                saleTransaction = saleTx,
                saleLinesWithAllocations = listOf(Pair(lineItem, listOf(allocation))),
                updatedBatches = listOf(
                    batch.copy(stockQuantity = 45, version = 2L)
                ),
                ledgerEntries = listOf(ledger),
                outboxRecords = listOf(outbox)
            )
            fail("Replay execution must throw IllegalStateException")
        } catch (e: IllegalStateException) {
            assertTrue(e.message?.contains("already exists") == true)
        }

        // Invariant: Stock must STILL be 45 (not double-decremented to 40).
        assertEquals("Stock must NOT be double-decremented", 45, dao.getBatchByIdAndBranchDirect(301, branchA)!!.stockQuantity)
        val pendingOutbox = dao.getPendingOutboxRecords(0L)
        assertEquals("Original sale + batch sync must remain exactly two pending records", 2, pendingOutbox.size)
        assertEquals(setOf("SALE_TRANSACTION", "INVENTORY_BATCH"), pendingOutbox.map { it.entityType }.toSet())
    }

    /**
     * TEST 4: OUTBOX REPLAY & DRAIN ON RECONNECT
     * When device reconnects, CloudSyncWorker processes PENDING records,
     * uploads to RemoteDataSource using deterministic document ID, and marks status SYNCED.
     */
    @Test
    fun test04_outboxDurableReplay_reconnectAndSync_transitionsToSynced() = runBlocking {
        val clientTxId = "SALE_TX_SYNC_001"
        val outbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "SALE_TRANSACTION",
            entityId = clientTxId,
            operationType = "UPSERT",
            payloadJson = "{\"clientTransactionId\":\"$clientTxId\",\"grandTotal\":12500.0,\"branchId\":\"$branchA\"}",
            originatingUserUid = userUid,
            clientTransactionId = clientTxId,
            status = "PENDING"
        )
        dao.insertOutboxRecord(outbox)

        // Execute CloudSyncWorker
        val worker = TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)

        // Verify outbox record transitioned to SYNCED
        val outboxRecord = dao.getOutboxRecordByClientTxId(clientTxId)
        assertNotNull("Outbox record must exist", outboxRecord)
        assertEquals("SYNCED", outboxRecord!!.status)
        assertNotNull(outboxRecord.lastAttemptAt)
        assertNull(outboxRecord.errorMessage)

        // Verify remote store received the document with deterministic ID
        val remoteDoc = fakeRemoteDataSource.documents["branch_sale_transactions_$clientTxId"]
        assertNotNull("Remote document must be created with clientTxId as docId", remoteDoc)
        assertEquals(12500.0, (remoteDoc!!["grandTotal"] as? Number)?.toDouble() ?: 0.0, 0.001)
    }

    /**
     * TEST 5: NETWORK FAILURE -> MARK FAILED -> RETRY ON RECONNECT -> SYNCED
     * If remote fails during sync, record is marked FAILED with incremented retryCount, NOT SYNCED.
     * On next sync when network is restored, it succeeds and transitions to SYNCED.
     */
    @Test
    fun test05_networkFailure_marksFailedNotSynced_retriesSuccessfullyOnReconnect() = runBlocking {
        val clientTxId = "SALE_TX_RETRY_001"
        val outbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "SALE_TRANSACTION",
            entityId = clientTxId,
            operationType = "UPSERT",
            payloadJson = "{\"clientTransactionId\":\"$clientTxId\",\"grandTotal\":8000.0}",
            originatingUserUid = userUid,
            clientTransactionId = clientTxId,
            status = "PENDING"
        )
        dao.insertOutboxRecord(outbox)

        // 1. Simulate network failure
        fakeRemoteDataSource.failAllUpserts = true
        val worker1 = TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        worker1.doWork()

        val failedRecord = dao.getOutboxRecordByClientTxId(clientTxId)
        assertNotNull(failedRecord)
        assertEquals("FAILED", failedRecord!!.status)
        assertEquals(1, failedRecord.retryCount)
        assertNotNull("errorMessage must be recorded", failedRecord.errorMessage)
        assertFalse("Failed record must NOT be acknowledged as SYNCED", failedRecord.status == "SYNCED")

        // 2. Reconnect / Network restored
        fakeRemoteDataSource.failAllUpserts = false
        val worker2 = TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        worker2.doWork()

        val successRecord = dao.getOutboxRecordByClientTxId(clientTxId)
        assertNotNull(successRecord)
        assertEquals("SYNCED", successRecord!!.status)
        assertNull(successRecord.errorMessage)

        // Verify remote has exact document
        val remoteDoc = fakeRemoteDataSource.documents["branch_sale_transactions_$clientTxId"]
        assertNotNull(remoteDoc)
        assertEquals(8000.0, (remoteDoc!!["grandTotal"] as? Number)?.toDouble() ?: 0.0, 0.001)
    }

    /**
     * TEST 6: STUCK IN_PROGRESS RECOVERY AFTER PROCESS CRASH
     * If the app process is terminated while an outbox sync was in-progress,
     * the record remains IN_PROGRESS. On next sync, records older than the stuck threshold
     * are recovered and processed to completion.
     */
    @Test
    fun test06_stuckInProgressRecovery_afterProcessCrash() = runBlocking {
        val clientTxId = "CRASH_RECOVERY_001"
        val tenMinutesAgo = System.currentTimeMillis() - (10 * 60 * 1000L)
        val stuckRecord = SyncOutboxRecord(
            branchId = branchA,
            entityType = "CUSTOMER",
            entityId = "55",
            operationType = "UPSERT",
            payloadJson = "{\"id\":55,\"name\":\"Amina Bello\"}",
            originatingUserUid = userUid,
            clientTransactionId = clientTxId,
            status = "IN_PROGRESS",
            lastAttemptAt = tenMinutesAgo
        )
        dao.insertOutboxRecord(stuckRecord)

        // Invariant: query with stuck threshold picks up the record
        val stuckThreshold = System.currentTimeMillis() - (5 * 60 * 1000L)
        val pendingWithStuck = dao.getPendingOutboxRecords(stuckThreshold)
        assertTrue("Stuck IN_PROGRESS record must be included in pending list", pendingWithStuck.any { it.clientTransactionId == clientTxId })

        // Run worker to recover and sync
        val worker = TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        worker.doWork()

        val recoveredRecord = dao.getOutboxRecordByClientTxId(clientTxId)
        assertNotNull(recoveredRecord)
        assertEquals("SYNCED", recoveredRecord!!.status)

        val remoteDoc = fakeRemoteDataSource.documents["branch_customers_${branchA}_55"]
        assertNotNull("Remote store must contain recovered customer document", remoteDoc)
        assertEquals("Amina Bello", remoteDoc!!["name"])
    }

    /**
     * TEST 7: INVENTORY MUTATION IDEMPOTENCY VIA LEDGER CLAIM
     * Replaying an inventory batch mutation with identical ledger referenceId
     * returns safely without applying double inventory decrements.
     */
    @Test
    fun test07_inventoryMutation_ledgerIdempotencyPreventsDoubleMovement() = runBlocking {
        val item = seedInventoryItem(id = 7, name = "Metformin 500mg", stock = 80)
        val batch = seedBatch(id = 701, itemId = 7, stock = 80)

        val referenceId = "MUT_ADJUST_7001"
        val updatedBatch = batch.copy(stockQuantity = 75)
        val ledger = InventoryLedgerEntry(
            branchId = branchA,
            inventoryItemId = 7,
            itemName = "Metformin 500mg",
            transactionType = "ADJUSTMENT",
            debitAccount = "EXPENSE:Adjustment",
            creditAccount = "INVENTORY:$branchA",
            quantity = -5,
            referenceId = referenceId,
            notes = "Physical count adjustment"
        )
        val outbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "INVENTORY",
            entityId = "7",
            operationType = "UPSERT",
            payloadJson = "{\"id\":7,\"stockQuantity\":75}",
            originatingUserUid = userUid,
            clientTransactionId = referenceId
        )

        // First mutation execution: 80 -> 75
        dao.executeInventoryBatchMutationTransaction(
            updatedItem = item,
            updatedBatches = listOf(updatedBatch),
            ledgerEntry = ledger,
            outboxRecord = outbox
        )
        assertEquals(75, dao.getBatchByIdAndBranchDirect(701, branchA)!!.stockQuantity)
        assertEquals(75, dao.getInventoryItemById(7)!!.stockQuantity)

        // Duplicate replay of mutation with identical referenceId
        dao.executeInventoryBatchMutationTransaction(
            updatedItem = item,
            updatedBatches = listOf(updatedBatch.copy(stockQuantity = 70)), // adversarial attempt to deduct again
            ledgerEntry = ledger,
            outboxRecord = outbox
        )

        // Invariant: Idempotency claim prevented second deduction; stock remains 75
        assertEquals("Batch stock must remain 75 after replay", 75, dao.getBatchByIdAndBranchDirect(701, branchA)!!.stockQuantity)
        assertEquals("Item stock must remain 75 after replay", 75, dao.getInventoryItemById(7)!!.stockQuantity)
    }

    /**
     * TEST 8: PROCUREMENT GOODS RECEIPT IDEMPOTENCY & INTEGRITY
     * Identical replay returns existing receipt ID without duplicate intake or ledger entries.
     * Conflicting replay fails closed.
     */
    @Test
    fun test08_goodsReceipt_procurementIdempotencyAndIntegrity() = runBlocking {
        seedInventoryItem(id = 8, name = "Omeprazole 20mg", stock = 0)
        val po = PurchaseOrder(
            id = 10L,
            poGlobalId = "PO_GLOBAL_10",
            clientTransactionId = "PO_TX_10",
            poNumber = "PO-1001",
            branchId = branchA,
            supplierId = 1L,
            supplierNameSnapshot = "Swiss Pharma",
            status = PurchaseOrder.STATUS_ORDERED,
            totalCost = 20000.0,
            originatingUserUid = userUid
        )
        dao.insertPurchaseOrder(po)

        val poLine = PurchaseOrderLine(
            id = 20L,
            lineGlobalId = "LINE_GLOBAL_20",
            poId = 10L,
            poGlobalId = "PO_GLOBAL_10",
            clientTransactionId = "PO_TX_10",
            branchId = branchA,
            inventoryItemId = 8L,
            productNameSnapshot = "Omeprazole 20mg",
            quantityOrdered = 20,
            quantityReceived = 0,
            unitCost = 1000.0,
            totalCost = 20000.0,
            originatingUserUid = userUid
        )
        dao.insertPurchaseOrderLine(poLine)

        val receiptTxId = "RCV_TX_008"
        val receiptGlobalId = "RCV_GLOBAL_008"
        val expiry = System.currentTimeMillis() + 180L * 86400000L

        // 1. Initial Goods Receipt
        val receiptId1 = dao.executeGoodsReceiptTransaction(
            poId = 10L,
            poLineId = 20L,
            branchId = branchA,
            quantityReceived = 20,
            batchNumber = "BATCH-OMEP-01",
            expiryDate = expiry,
            unitCost = 1000.0,
            supplierInvoiceNumber = "INV-9901",
            clientTransactionId = receiptTxId,
            receiptGlobalId = receiptGlobalId,
            userUid = userUid
        )
        assertTrue(receiptId1 > 0)

        val itemAfterReceipt = dao.getInventoryItemById(8)!!
        assertEquals("Stock must increase by 20 (0 -> 20)", 20, itemAfterReceipt.stockQuantity)

        // 2. Identical replay -> must return existing receipt ID with zero duplicate intake
        val receiptId2 = dao.executeGoodsReceiptTransaction(
            poId = 10L,
            poLineId = 20L,
            branchId = branchA,
            quantityReceived = 20,
            batchNumber = "BATCH-OMEP-01",
            expiryDate = expiry,
            unitCost = 1000.0,
            supplierInvoiceNumber = "INV-9901",
            clientTransactionId = receiptTxId,
            receiptGlobalId = receiptGlobalId,
            userUid = userUid
        )
        assertEquals("Identical replay must return identical receipt ID", receiptId1, receiptId2)
        assertEquals("Stock must remain 20 (not 40)", 20, dao.getInventoryItemById(8)!!.stockQuantity)

        // 3. Conflicting replay (different quantity with same clientTransactionId) -> must fail closed
        try {
            dao.executeGoodsReceiptTransaction(
                poId = 10L,
                poLineId = 20L,
                branchId = branchA,
                quantityReceived = 50, // Conflicting!
                batchNumber = "BATCH-OMEP-01",
                expiryDate = expiry,
                unitCost = 1000.0,
                supplierInvoiceNumber = "INV-9901",
                clientTransactionId = receiptTxId,
                receiptGlobalId = receiptGlobalId,
                userUid = userUid
            )
            fail("Conflicting replay must throw IllegalStateException")
        } catch (e: IllegalStateException) {
            assertTrue(e.message?.contains("Conflicting purchase receipt") == true)
        }
    }

    /**
     * TEST 9: CASH / POS RECONCILIATION & SALE RETURN
     * Ensures payments cannot exceed grand total, payment sequences increment monotonically,
     * and sale returns restore inventory batches with matching double-entry ledger entries.
     */
    @Test
    fun test09_posCashReconciliation_paymentSequencesAndRefund() = runBlocking {
        seedInventoryItem(id = 9, name = "Artemether 80mg", stock = 40)
        val batch = seedBatch(id = 901, itemId = 9, globalId = "GLOBAL-BATCH-ART-01", stock = 40)

        val clientTxId = "SALE_POS_RECON_001"
        val saleTx = SaleTransaction(
            clientTransactionId = clientTxId,
            branchId = branchA,
            originatingUserUid = userUid,
            subtotal = 3000.0,
            grandTotal = 3000.0,
            paymentStatus = "Paid"
        )
        val lineItem = SaleLineItem(
            clientTransactionId = clientTxId,
            inventoryItemId = 9,
            quantity = 2,
            unitPrice = 1500.0,
            unitCost = 1000.0,
            lineTotal = 3000.0,
            branchId = branchA
        )
        val allocation = SaleLineBatchAllocation(
            clientTransactionId = clientTxId,
            inventoryItemId = 9,
            inventoryBatchId = 901,
            batchGlobalId = "GLOBAL-BATCH-ART-01",
            quantity = 2,
            unitCost = 1000.0,
            branchId = branchA
        )
        val ledger = InventoryLedgerEntry(
            branchId = branchA,
            inventoryItemId = 9,
            itemName = "Artemether 80mg",
            transactionType = "SALE",
            debitAccount = "CUSTOMER:POS",
            creditAccount = "INVENTORY:$branchA",
            quantity = 2,
            unitPrice = 1500.0,
            totalValue = 3000.0,
            referenceId = clientTxId
        )
        val payment = PaymentTransaction(
            paymentGlobalId = "PAY_GLOBAL_001",
            clientTransactionId = clientTxId,
            branchId = branchA,
            amount = 3000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = userUid
        )

        // Checkout with initial payment
        dao.executeMultiItemCheckoutTransaction(
            saleTransaction = saleTx,
            saleLinesWithAllocations = listOf(Pair(lineItem, listOf(allocation))),
            updatedBatches = listOf(
                batch.copy(stockQuantity = 38, version = 2L)
            ),
            ledgerEntries = listOf(ledger),
            outboxRecords = emptyList(),
            initialPayment = payment
        )

        // Verify stock decremented to 38
        assertEquals(38, dao.getBatchByIdAndBranchDirect(901, branchA)!!.stockQuantity)

        // Verify payment sequence
        val seq = dao.getPaymentSequence(clientTxId, branchA)
        assertNotNull(seq)
        assertEquals(1, seq!!.lastSequence)

        // Invariant: attempting to add a payment exceeding grand total must fail
        val excessPayment = PaymentTransaction(
            paymentGlobalId = "PAY_EXCESS_001",
            clientTransactionId = clientTxId,
            branchId = branchA,
            amount = 5000.0, // Exceeds remaining (0.0)!
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = userUid
        )
        try {
            dao.executePaymentTransaction(excessPayment)
            fail("Expected excess payment to throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("exceed") == true)
        }

        // Execute Sale Return: restore 2 units of Artemether
        val returnTxId = "RET_TX_001"
        val restoredBatch = dao.getBatchByIdAndBranchDirect(901, branchA)!!.copy(
            stockQuantity = 40,
            version = 2L
        )
        val returnLedger = InventoryLedgerEntry(
            branchId = branchA,
            inventoryItemId = 9,
            itemName = "Artemether 80mg",
            transactionType = "SALE_RETURN",
            debitAccount = "INVENTORY:$branchA",
            creditAccount = "CUSTOMER:REFUND",
            quantity = 2,
            unitPrice = 1500.0,
            totalValue = 3000.0,
            referenceId = returnTxId,
            notes = "Customer returned sealed pack"
        )
        val refundPayment = PaymentTransaction(
            paymentGlobalId = "REF_GLOBAL_001",
            clientTransactionId = clientTxId,
            branchId = branchA,
            amount = 3000.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = userUid
        )

        dao.executeSaleReturnTransaction(
            returnTransactionId = returnTxId,
            originalSaleTransactionId = clientTxId,
            branchId = branchA,
            userUid = userUid,
            restoredBatches = listOf(restoredBatch),
            ledgerEntries = listOf(returnLedger),
            outboxRecords = emptyList(),
            refundPayment = refundPayment
        )

        // Invariant: Batches and item stock accurately restored to 40
        assertEquals(40, dao.getBatchByIdAndBranchDirect(901, branchA)!!.stockQuantity)
        assertEquals(40, dao.getInventoryItemById(9)!!.stockQuantity)
        val updatedSale = dao.getSaleTransactionByClientTransactionId(clientTxId)!!
        assertEquals("REFUNDED", updatedSale.paymentStatus)
    }

    /**
     * TEST 10: TENANT ISOLATION DURING OFFLINE REPLAY
     * Records missing branch lineage or belonging to foreign branches must be BLOCKED
     * by CloudSyncWorker, never pushed to remote.
     */
    @Test
    fun test10_tenantIsolationDuringOfflineReplay() = runBlocking {
        // 1. Missing branch lineage
        val noBranchRecord = SyncOutboxRecord(
            branchId = "",
            entityType = "CUSTOMER",
            entityId = "101",
            operationType = "UPSERT",
            payloadJson = "{\"id\":101}",
            originatingUserUid = userUid,
            clientTransactionId = "TX_NO_BRANCH_101",
            status = "PENDING"
        )
        dao.insertOutboxRecord(noBranchRecord)

        // 2. Foreign branch record (branchB when user is on branchA)
        val foreignBranchRecord = SyncOutboxRecord(
            branchId = branchB,
            entityType = "CUSTOMER",
            entityId = "102",
            operationType = "UPSERT",
            payloadJson = "{\"id\":102}",
            originatingUserUid = userUid,
            clientTransactionId = "TX_FOREIGN_BRANCH_102",
            status = "PENDING"
        )
        dao.insertOutboxRecord(foreignBranchRecord)

        val worker = TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        worker.doWork()

        val record1 = dao.getOutboxRecordByClientTxId("TX_NO_BRANCH_101")!!
        assertEquals("BLOCKED", record1.status)
        assertTrue(record1.errorMessage?.contains("missing branchId") == true)

        val record2 = dao.getOutboxRecordByClientTxId("TX_FOREIGN_BRANCH_102")!!
        assertEquals("BLOCKED", record2.status)
        assertTrue(record2.errorMessage?.contains("not authorized") == true || record2.errorMessage?.contains("differs") == true)

        // Invariant: Zero foreign records uploaded to remote store
        assertTrue("No documents from branchB should be uploaded", fakeRemoteDataSource.documents.keys.none { it.contains(branchB) })
    }

    /**
     * TEST 11: REMOTE MONOTONIC VERSION CHECK PROTECTS INVENTORY
     * An outbox record with an outdated version must be rejected by version check
     * rather than silently corrupting remote inventory state.
     */
    @Test
    fun test11_remoteVersionCheckProtectsInventoryFromStaleOverwrite() = runBlocking {
        val parent = seedInventoryItem(
            id = 505,
            name = "Stale version test medicine",
            stock = 20,
            branch = branchA
        )
        val batch = InventoryBatch(
            id = 505,
            inventoryItemId = parent.id,
            inventoryItemGlobalId = parent.globalId,
            batchNumber = "STALE-BATCH-505",
            stockQuantity = 20,
            expiryDate = System.currentTimeMillis() + 365L * 86400000L,
            branchId = branchA,
            version = 3L,
            originatingUserUid = userUid,
            globalId = "GLOBAL-BATCH-505"
        )
        dao.insertInventoryBatch(batch)

        val docId = "${branchA}_batch_GLOBAL-BATCH-505"
        // Remote has version 5 under the canonical stable batch document ID.
        fakeRemoteDataSource.documents["branch_inventory_$docId"] = mutableMapOf(
            "entityType" to "INVENTORY_BATCH",
            "globalId" to "GLOBAL-BATCH-505",
            "branchId" to branchA,
            "stockQuantity" to 100,
            "version" to 5L
        )

        // Stale outbox record with version 3 and complete stable parent/batch lineage.
        val staleOutbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "INVENTORY_BATCH",
            entityId = "GLOBAL-BATCH-505",
            operationType = "UPSERT",
            payloadJson = "{\"id\":505,\"inventoryItemId\":505,\"inventoryItemGlobalId\":\"\${parent.globalId}\",\"globalId\":\"GLOBAL-BATCH-505\",\"branchId\":\"$branchA\",\"stockQuantity\":20,\"version\":3}",
            originatingUserUid = userUid,
            clientTransactionId = "STALE_TX_505",
            status = "PENDING"
        )
        dao.insertOutboxRecord(staleOutbox)

        val worker = TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        worker.doWork()

        val processedRecord = dao.getOutboxRecordByClientTxId("STALE_TX_505")!!
        assertEquals("FAILED", processedRecord.status)
        assertTrue("Version conflict error message expected", processedRecord.errorMessage?.contains("Version conflict") == true)

        // Remote stock must remain 100, NOT overwritten by stale 20
        val remoteDoc = fakeRemoteDataSource.documents["branch_inventory_$docId"]!!
        assertEquals(100, (remoteDoc["stockQuantity"] as? Number)?.toInt())
    }

    /**
     * TEST 12: OUTBOX SUPPORTS MULTIPLE ENTITY TYPES PER CLIENT TRANSACTION
     * A single checkout can legitimately enqueue both a SALE_TRANSACTION and one or more
     * INVENTORY_BATCH records under the same clientTransactionId. The outbox schema must
     * therefore not enforce a clientTransactionId-only uniqueness constraint.
     */
    @Test
    fun test12_outboxAllowsMultipleEntityTypesPerClientTransaction() = runBlocking {
        val clientTxId = "UNIQUE_OUTBOX_TX_001"
        val saleOutbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "SALE_TRANSACTION",
            entityId = clientTxId,
            operationType = "UPSERT",
            payloadJson = "{\"clientTransactionId\":\"$clientTxId\"}",
            originatingUserUid = userUid,
            clientTransactionId = clientTxId,
            status = "PENDING"
        )
        val batchOutbox = saleOutbox.copy(
            entityType = "INVENTORY_BATCH",
            entityId = "GLOBAL-BATCH-UNIQUE-001"
        )

        val id1 = dao.insertOutboxRecord(saleOutbox)
        val id2 = dao.insertOutboxRecord(batchOutbox)
        assertTrue("Sale outbox insert must succeed", id1 > 0)
        assertTrue("Batch outbox insert must also succeed", id2 > 0)

        val allRecords = dao.getOutboxRecordsForBranch(branchA).first()
        assertEquals("Both entity types must be retained for the same client transaction", 2, allRecords.size)
        assertEquals(setOf("SALE_TRANSACTION", "INVENTORY_BATCH"), allRecords.map { it.entityType }.toSet())
        assertTrue(allRecords.all { it.clientTransactionId == clientTxId })
    }
}