package com.example

import android.app.Application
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
import com.example.ui.PharmacyViewModel
import com.example.work.CloudSyncWorker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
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
class CloudSyncPermissionAndProcurementRegressionTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var fakeRemote: RecordingFakeRemoteDataSource

    class RecordingFakeRemoteDataSource : RemoteDataSource {
        val documents = mutableMapOf<String, MutableMap<String, Any?>>()
        val queriedCollections = mutableListOf<String>()
        val upsertedCollections = mutableListOf<String>()
        var observeAllPharmacistsSubscriptions = 0
        var observeKeyCreationRequestsSubscriptions = 0
        var observeAdminAuditLogsSubscriptions = 0

        var currentUid: String? = "USER_PHARM_A"
        var currentBranchId: String? = "BRANCH_A"
        var currentRole: String? = "Pharmacist"
        var isAdmin: Boolean = false

        override fun getCurrentUserUid(): String? = currentUid
        override fun getCurrentUserEmail(): String? = "pharm@careflux.test"
        override suspend fun getPharmacistBranchId(uid: String): String? = currentBranchId
        override suspend fun getPharmacistRole(uid: String): String? = currentRole
        override suspend fun getPharmacistIsSystemAdmin(uid: String): Boolean = isAdmin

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
        override fun observeAllPharmacists(): Flow<List<Map<String, Any>>> {
            observeAllPharmacistsSubscriptions++
            return emptyFlow()
        }
        override fun observeAllBranches(): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeDeviceConfigs(): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeDeviceConfig(deviceId: String): Flow<Map<String, Any>?> = emptyFlow()
        override fun observeExpiryRescueListings(): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeKeyCreationRequests(): Flow<List<Map<String, Any>>> {
            observeKeyCreationRequestsSubscriptions++
            return emptyFlow()
        }
        override fun observeCanonicalProducts(): Flow<List<Map<String, Any>>> = emptyFlow()
        override fun observeAdminAuditLogs(): Flow<List<Map<String, Any>>> {
            observeAdminAuditLogsSubscriptions++
            return emptyFlow()
        }
        override fun observeMedicationSales(branchId: String): Flow<List<Map<String, Any>>> = emptyFlow()

        override suspend fun getDocument(collection: String, documentId: String): Result<Map<String, Any>?> {
            queriedCollections.add("$collection/$documentId")
            val doc = documents["${collection}_$documentId"]
            @Suppress("UNCHECKED_CAST")
            return Result.success(doc?.filterValues { it != null } as? Map<String, Any>)
        }

        override suspend fun getDocumentsWhereEquals(collection: String, field: String, value: Any): Result<List<Map<String, Any>>> {
            queriedCollections.add(collection)
            val prefix = "${collection}_"
            @Suppress("UNCHECKED_CAST")
            val matches = documents.entries
                .filter { it.key.startsWith(prefix) }
                .filter { it.value[field] == value }
                .map { (key, valueMap) ->
                    val data = valueMap.filterValues { v -> v != null }.toMutableMap()
                    data["id"] = valueMap["id"] ?: key.removePrefix(prefix)
                    data as Map<String, Any>
                }
            return Result.success(matches)
        }

        override suspend fun getDocumentsWhereEqualsPreservingPayloadId(collection: String, field: String, value: Any): Result<List<Map<String, Any>>> {
            queriedCollections.add(collection)
            return getDocumentsWhereEquals(collection, field, value)
        }

        override suspend fun getAllDocuments(collection: String): Result<List<Map<String, Any>>> {
            queriedCollections.add(collection)
            return Result.success(emptyList())
        }

        override suspend fun upsertDocument(collection: String, documentId: String, data: Map<String, Any?>): Result<Unit> {
            upsertedCollections.add("$collection/$documentId")
            documents["${collection}_$documentId"] = data.toMutableMap()
            return Result.success(Unit)
        }

        override suspend fun upsertBatchWithVersionCheck(collection: String, documentId: String, data: Map<String, Any?>, localVersion: Long): Result<Unit> {
            upsertedCollections.add("$collection/$documentId")
            documents["${collection}_$documentId"] = data.toMutableMap()
            return Result.success(Unit)
        }

        override suspend fun upsertInventoryWithTimestampCheck(collection: String, documentId: String, data: Map<String, Any?>, localLastUpdated: Long): Result<Unit> {
            upsertedCollections.add("$collection/$documentId")
            documents["${collection}_$documentId"] = data.toMutableMap()
            return Result.success(Unit)
        }

        override suspend fun addDocument(collection: String, data: Map<String, Any?>): Result<String> = Result.success(UUID.randomUUID().toString())
        override suspend fun deleteDocument(collection: String, documentId: String): Result<Unit> = Result.success(Unit)
        override suspend fun joinBranch(uid: String, email: String, displayName: String, phoneNumber: String, branchCode: String, deviceId: String, deviceModel: String, requestedRole: String): Result<Pair<String, String>> = Result.success(Pair("BRANCH_A", requestedRole))
        override suspend fun registerBranch(uid: String, email: String, displayName: String, phoneNumber: String, name: String, lga: String, state: String, deviceId: String, deviceModel: String): Result<String> = Result.success("BRANCH_A")
        override suspend fun deleteBranch(branchId: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteDeviceNode(nodeId: String): Result<Unit> = Result.success(Unit)
        override suspend fun appointManager(branchId: String, branchName: String, pharmacistUid: String, pharmacistName: String, pharmacistEmail: String): Result<Unit> = Result.success(Unit)
        override suspend fun switchActiveBranch(uid: String, branchId: String, branchName: String): Result<Unit> = Result.success(Unit)
        override suspend fun updateBranchDetails(branchId: String, newName: String, newLga: String, newState: String): Result<Unit> = Result.success(Unit)
        override suspend fun updateBranchFeatures(branchId: String, features: Map<String, Boolean>): Result<Unit> = Result.success(Unit)
        override suspend fun deletePharmacist(pharmacistUid: String, branchId: String?, role: String?): Result<Unit> = Result.success(Unit)
        override suspend fun saveUserBranchAccessRemote(uid: String, branchId: String, data: Map<String, Any?>): Result<Unit> = Result.success(Unit)
        override suspend fun syncSaleTransaction(request: SaleSyncRequest): SyncResult = SyncResult(SyncStatus.SYNCED, "ok")
        override suspend fun logOutboundSms(logData: Map<String, Any?>): Result<Unit> = Result.success(Unit)
        override suspend fun registerDevice(deviceId: String, fcmToken: String?, currentUid: String?, currentRole: String?, currentBranchId: String?, isActive: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun updateDeviceToken(deviceId: String, fcmToken: String): Result<Unit> = Result.success(Unit)
        override suspend fun updateDeviceAssociation(deviceId: String, currentUid: String?, currentRole: String?, currentBranchId: String?, isActive: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun unregisterDevice(deviceId: String): Result<Unit> = Result.success(Unit)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        database = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        PharmacyDatabase.setTestInstance(database)
        dao = database.pharmacyDao()
        fakeRemote = RecordingFakeRemoteDataSource()
        PharmacyRepository.setTestRemoteDataSource(fakeRemote)
    }

    @After
    fun tearDown() {
        PharmacyRepository.setTestRemoteDataSource(null)
        PharmacyDatabase.setTestInstance(null)
        database.close()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun unauthenticatedWorkerIgnoresCachedUidAndDoesNotSpinRetries() = runBlocking {
        fakeRemote.currentUid = null
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).edit()
            .putString("cached_uid", "STALE_CACHED_UID")
            .putString("cached_branch_id", "BRANCH_A")
            .commit()

        dao.insertOutboxRecord(
            SyncOutboxRecord(
                branchId = "BRANCH_A",
                entityType = "CUSTOMER",
                entityId = "cust_001",
                operationType = "UPSERT",
                payloadJson = """{"id":1,"globalId":"cust_001","branchId":"BRANCH_A","name":"Patient"}""",
                originatingUserUid = "STALE_CACHED_UID",
                status = "PENDING"
            )
        )

        val worker = TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()

        assertEquals(
            "Unauthenticated run must finish cleanly instead of triggering 49s retry loops",
            ListenableWorker.Result.success(),
            result
        )
        assertTrue(
            "Unauthenticated run must not query Firestore collections using cached_uid",
            fakeRemote.queriedCollections.isEmpty()
        )
        assertTrue(
            "Unauthenticated run must not attempt Firestore writes",
            fakeRemote.upsertedCollections.isEmpty()
        )
        val outbox = dao.getOutboxRecordsForBranch("BRANCH_A").first()
        assertEquals(1, outbox.size)
        assertEquals("PENDING", outbox.single().status)
    }

    @Test
    fun syncBranchEngagementsUsesInjectedRepository() = runBlocking {
        val now = System.currentTimeMillis()
        fakeRemote.documents["branch_engagements_eng_001"] = mutableMapOf(
            "globalId" to "eng_001",
            "clientTransactionId" to "tx_eng_001",
            "opportunityId" to "opp_001",
            "occurrenceKey" to "opp_001",
            "opportunityType" to "REFILL",
            "title" to "Refill Reminder",
            "triggerReason" to "Due soon",
            "recommendedAction" to "Call patient",
            "customerId" to 7,
            "customerName" to "Ada Obi",
            "branchId" to "BRANCH_A",
            "originatingUserUid" to "USER_PHARM_A",
            "status" to "STAGED",
            "outcome" to "NONE",
            "createdAt" to now,
            "lastEventAt" to now,
            "updatedAt" to now,
            "version" to 1L
        )

        val worker = TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        assertTrue(fakeRemote.queriedCollections.contains("branch_engagements"))
        val synced = dao.getEngagementByGlobalId("eng_001")
        assertNotNull("Injected repository must ingest branch_engagements into Room", synced)
        assertEquals("Ada Obi", synced?.customerName)
    }

    @Test
    fun purchaseOrderCreationAndGoodsReceiptPopulateCompleteSyncPayloads() = runBlocking {
        val now = System.currentTimeMillis()
        val itemId = dao.insertInventoryItem(
            InventoryItem(
                name = "Amoxicillin 500mg",
                dosage = "500mg",
                stockQuantity = 10,
                minRequiredStock = 5,
                category = "Antibiotic",
                price = 500.0,
                branchId = "BRANCH_A",
                originatingUserUid = "USER_PHARM_A",
                globalId = "inv_amox_01"
            )
        )

        val poGlobalId = "po_global_001"
        val lineGlobalId = "line_global_001"
        val clientTxId = "tx_po_create_001"

        val po = PurchaseOrder(
            poGlobalId = poGlobalId,
            clientTransactionId = clientTxId,
            poNumber = "PO-9001",
            branchId = "BRANCH_A",
            supplierId = 1L,
            supplierNameSnapshot = "Fidson",
            status = PurchaseOrder.STATUS_ORDERED,
            orderDate = now,
            expectedDeliveryDate = now + 86_400_000L,
            totalCost = 5_000.0,
            notes = "Initial stock",
            createdAt = now,
            updatedAt = now,
            originatingUserUid = "USER_PHARM_A",
            version = 1L
        )
        val line = PurchaseOrderLine(
            lineGlobalId = lineGlobalId,
            poId = 0L,
            poGlobalId = poGlobalId,
            clientTransactionId = clientTxId,
            branchId = "BRANCH_A",
            inventoryItemId = itemId,
            productNameSnapshot = "Amoxicillin 500mg",
            dosageSnapshot = "500mg",
            quantityOrdered = 20,
            quantityReceived = 0,
            unitCost = 250.0,
            totalCost = 5_000.0,
            status = PurchaseOrderLine.STATUS_PENDING,
            createdAt = now,
            updatedAt = now,
            originatingUserUid = "USER_PHARM_A",
            version = 1L
        )

        // Mimic PharmacyViewModel.createPurchaseOrder passing placeholder "{}" and only PO outbox
        val poOutboxStub = SyncOutboxRecord(
            branchId = "BRANCH_A",
            entityType = "PURCHASE_ORDER",
            entityId = poGlobalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = clientTxId,
            originatingUserUid = "USER_PHARM_A"
        )

        val poId = dao.executePurchaseOrderCreationTransaction(po, listOf(line), listOf(poOutboxStub))
        val createdLines = dao.getPurchaseOrderLinesByPoId(poId)
        assertEquals(1, createdLines.size)

        val queuedOutboxes = dao.getPendingOutboxRecords()
        val queuedPoOutbox = queuedOutboxes.firstOrNull { it.entityType == "PURCHASE_ORDER" }
        val queuedLineOutbox = queuedOutboxes.firstOrNull { it.entityType == "PURCHASE_ORDER_LINE" }
        assertNotNull("PO outbox must exist", queuedPoOutbox)
        assertNotNull("PO line outbox must be generated when omitted by caller", queuedLineOutbox)

        val poJson = JSONObject(queuedPoOutbox!!.payloadJson)
        assertEquals(poGlobalId, poJson.getString("poGlobalId"))
        assertEquals("ORDERED", poJson.getString("status"))
        val lineJson = JSONObject(queuedLineOutbox!!.payloadJson)
        assertEquals(lineGlobalId, lineJson.getString("lineGlobalId"))
        assertEquals(poGlobalId, lineJson.getString("poGlobalId"))

        // Goods receipt must also include poGlobalId in PURCHASE_ORDER_LINE outbox
        dao.executeGoodsReceiptTransaction(
            poId = poId,
            poLineId = createdLines.first().id,
            branchId = "BRANCH_A",
            quantityReceived = 5,
            batchNumber = "AMX-2026-B1",
            expiryDate = now + 31_536_000_000L,
            unitCost = 250.0,
            supplierInvoiceNumber = "INV-101",
            clientTransactionId = "tx_rec_001",
            receiptGlobalId = "rec_global_001",
            userUid = "USER_PHARM_A"
        )

        val receiptLineOutbox = dao.getPendingOutboxRecords()
            .last { it.entityType == "PURCHASE_ORDER_LINE" }
        val receiptLineJson = JSONObject(receiptLineOutbox.payloadJson)
        assertEquals(poGlobalId, receiptLineJson.getString("poGlobalId"))

        val worker = TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)

        assertTrue(fakeRemote.upsertedCollections.contains("branch_purchase_orders/$poGlobalId"))
        assertTrue(fakeRemote.upsertedCollections.contains("branch_purchase_order_lines/BRANCH_A_line_$lineGlobalId"))
        assertTrue(fakeRemote.upsertedCollections.contains("branch_purchase_receipts/rec_global_001"))
    }

    @Test
    fun nonAdminViewModelStartupDoesNotSubscribeToAdminWatchStreams() = runBlocking<Unit> {
        fakeRemote.currentUid = null
        fakeRemote.isAdmin = false

        val vm = PharmacyViewModel(context as Application)
        Thread.sleep(250)

        assertEquals(0, fakeRemote.observeAllPharmacistsSubscriptions)
        assertEquals(0, fakeRemote.observeKeyCreationRequestsSubscriptions)
        assertEquals(0, fakeRemote.observeAdminAuditLogsSubscriptions)

        vm.handleUserLoggedOut()
    }
}
