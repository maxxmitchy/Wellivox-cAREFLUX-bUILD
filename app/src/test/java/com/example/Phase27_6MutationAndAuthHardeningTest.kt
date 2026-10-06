package com.example

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.TestListenableWorkerBuilder
import com.example.data.ClinicalIntervention
import com.example.data.Customer
import com.example.data.CustomerMedication
import com.example.data.InventoryItem
import com.example.data.PharmacyDatabase
import com.example.data.PharmacyRepository
import com.example.data.Receipt
import com.example.data.remote.RemoteDataSource
import com.example.data.sync.SyncOutboxRecord
import com.example.ui.PharmacyViewModel
import com.example.work.CloudSyncWorker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class Phase27_6MutationAndAuthHardeningTest {

    private lateinit var context: Context
    private lateinit var db: PharmacyDatabase
    private lateinit var repository: PharmacyRepository
    private lateinit var testRemote: Phase27_6FakeRemoteDataSource

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        val inMemoryDb = androidx.room.Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        PharmacyDatabase.setTestInstance(inMemoryDb)
        db = inMemoryDb
        testRemote = Phase27_6FakeRemoteDataSource(context)
        testRemote.systemAdminUids += "USER_ADMIN"
        PharmacyRepository.setTestRemoteDataSource(testRemote)
        repository = PharmacyRepository(db.pharmacyDao(), testRemote)
    }

    @After
    fun tearDown() {
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        PharmacyDatabase.setTestInstance(null)
        PharmacyRepository.setTestRemoteDataSource(null)
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    @Test
    fun testAuthenticatedNonAdminNullBranchBlocksOutbox() = runBlocking {
        val dao = db.pharmacyDao()

        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_uid", "USER_NON_ADMIN")
            .putString("cached_role", "Pharmacist")
            .putString("cached_branch_id", "")
            .apply()

        val record = SyncOutboxRecord(
            id = 101,
            branchId = "BRANCH_A",
            entityType = "INVENTORY",
            entityId = "101",
            operationType = "UPSERT",
            payloadJson = "{\"id\":101,\"name\":\"Paracetamol\"}",
            originatingUserUid = "USER_NON_ADMIN",
            status = "PENDING"
        )
        dao.insertOutboxRecord(record)

        val worker = TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        worker.doWork()

        val allRecords = dao.getOutboxRecordsForBranch("BRANCH_A").first()
        val processed = allRecords.find { it.id == 101 }
        assertNotNull("Record must exist", processed)
        assertEquals("BLOCKED", processed?.status)
        assertTrue(
            "ErrorMessage must explain missing active branch for non-admin user",
            processed?.errorMessage?.contains("unknown or missing") == true
        )
    }

    @Test
    fun testAuthenticatedNonAdminMismatchedBranchBlocksOutbox() = runBlocking {
        val dao = db.pharmacyDao()

        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_uid", "USER_STAFF")
            .putString("cached_role", "Pharmacist")
            .putString("cached_branch_id", "BRANCH_B")
            .apply()

        val record = SyncOutboxRecord(
            id = 102,
            branchId = "BRANCH_A",
            entityType = "INVENTORY",
            entityId = "102",
            operationType = "UPSERT",
            payloadJson = "{\"id\":102,\"name\":\"Ibuprofen\"}",
            originatingUserUid = "USER_STAFF",
            status = "PENDING"
        )
        dao.insertOutboxRecord(record)

        val worker = TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        worker.doWork()

        val allRecords = dao.getOutboxRecordsForBranch("BRANCH_A").first()
        val processed = allRecords.find { it.id == 102 }
        assertNotNull(processed)
        assertEquals("BLOCKED", processed?.status)
        assertTrue(
            "ErrorMessage must indicate non-authorization for branch",
            processed?.errorMessage?.contains("not authorized for branch BRANCH_A") == true
        )
    }

    @Test
    fun testSystemAdminAuthorizedCrossBranchOutboxProcessing() = runBlocking {
        val dao = db.pharmacyDao()

        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_uid", "USER_ADMIN")
            .putString("cached_role", "System Administrator")
            .putString("cached_branch_id", "BRANCH_ADMIN")
            .apply()

        val record = SyncOutboxRecord(
            id = 103,
            branchId = "BRANCH_REMOTE",
            entityType = "INVENTORY",
            entityId = "103",
            operationType = "UPSERT",
            payloadJson = "{\"id\":103,\"name\":\"Amoxicillin\"}",
            originatingUserUid = "USER_ADMIN",
            status = "PENDING"
        )
        dao.insertOutboxRecord(record)

        val worker = TestListenableWorkerBuilder<CloudSyncWorker>(context).build()
        worker.doWork()

        val allRecords = dao.getOutboxRecordsForBranch("BRANCH_REMOTE").first()
        val processed = allRecords.find { it.id == 103 }
        assertNotNull(processed)
        assertNotEquals("System Admin must not be blocked for cross-branch record", "BLOCKED", processed?.status)
    }

    @Test
    fun testDeleteMutationsCreateDurableDeleteOutboxRecords() {
        val dao = db.pharmacyDao()

        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_branch_id", "BRANCH_TEST")
            .putString("cached_role", "Pharmacist")
            .putString("cached_uid", "USER_DEL")
            .apply()

        val vm = PharmacyViewModel(ApplicationProvider.getApplicationContext())

        val customer = Customer(
            id = 505,
            name = "Delete Me",
            phoneNumber = "08099998888",
            branchId = "BRANCH_TEST",
            originatingUserUid = "USER_DEL",
            clientTransactionId = "CUSTOMER_DELETE_505"
        )
        val outboxInsert = SyncOutboxRecord(
            branchId = "BRANCH_TEST",
            entityType = "CUSTOMER",
            entityId = "505",
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = "USER_DEL",
            clientTransactionId = "CUSTOMER_DELETE_505"
        )
        runBlocking {
            dao.insertCustomerAndOutbox(customer, outboxInsert)
        }

        // Room suspend work resumes on the Robolectric main looper. Do not block that
        // looper with runBlocking; explicitly pump it until the operation's callback
        // provides the synchronization boundary or the bounded timeout expires.
        val completion = CompletableDeferred<Pair<Boolean, String>>()
        vm.deleteCustomer(customer) { ok, message ->
            completion.complete(ok to message)
        }

        val deadlineNanos = System.nanoTime() + 5_000_000_000L
        val mainLooper = shadowOf(Looper.getMainLooper())
        while (!completion.isCompleted && System.nanoTime() < deadlineNanos) {
            mainLooper.idle()
            Thread.yield()
        }
        assertTrue("Patient deletion callback timed out", completion.isCompleted)
        val result = completion.getCompleted()
        assertTrue("Patient deletion must complete successfully: ${result.second}", result.first)

        val outboxRecords = runBlocking {
            dao.getOutboxRecordsForBranch("BRANCH_TEST").first()
        }
        val deleteOutbox = outboxRecords.find { it.entityId == "505" && it.operationType == "DELETE" }
        assertNotNull("Durable DELETE outbox record must be created", deleteOutbox)
        assertEquals("CUSTOMER", deleteOutbox?.entityType)
        assertEquals("BRANCH_TEST", deleteOutbox?.branchId)
        assertEquals("USER_DEL", deleteOutbox?.originatingUserUid)
    }

    @Test
    fun testAtomicMutationRollbackOnOutboxFailure() = runBlocking {
        val dao = db.pharmacyDao()

        val invalidOutbox = SyncOutboxRecord(
            branchId = "",
            entityType = "CUSTOMER",
            entityId = "606",
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = "USER_TEST"
        )
        val customer = Customer(
            id = 606,
            name = "Rollback Target",
            phoneNumber = "08011112222",
            branchId = "BRANCH_TEST",
            originatingUserUid = "USER_TEST"
        )

        try {
            dao.insertCustomerAndOutbox(customer, invalidOutbox)
            fail("DAO transaction must fail and throw exception when outbox lineage is missing")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("lineage missing") == true)
        }

        val customers = dao.getCustomersForBranch("BRANCH_TEST").first()
        assertTrue("Customer mutation must roll back when outbox fails", customers.isEmpty())
    }

    @Test
    fun testSaleSyncRejectsProtectedSale() = runBlocking {
        val dao = db.pharmacyDao()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_uid", "USER_TEST")
            .putString("cached_role", "Pharmacist")
            .putString("cached_branch_id", "BRANCH_TEST")
            .apply()

        val tx = "RESCUE_SALE_BRANCH_TEST_1234"
        dao.insertOutboxRecord(
            SyncOutboxRecord(
                id = 104,
                branchId = "BRANCH_TEST",
                entityType = "SALE",
                entityId = tx,
                operationType = "SALE_SYNC",
                payloadJson = """{"clientTransactionId":"$tx","branchId":"BRANCH_TEST","originatingUserUid":"USER_TEST","rescueSale":true,"rescueSaleEventId":"$tx","rescueListingId":"listing-test"}""",
                clientTransactionId = tx,
                originatingUserUid = "USER_TEST"
            )
        )

        TestListenableWorkerBuilder<CloudSyncWorker>(context).build().doWork()

        val processed = dao.getOutboxRecordsForBranch("BRANCH_TEST").first().first { it.id == 104 }
        assertEquals("FAILED", processed.status)
        assertTrue(processed.errorMessage?.contains("Generic SALE_SYNC is blocked for Rescue sale") == true)
    }

    @Test
    fun testRescueHandoffInventoryProjectionIsGated() = runBlocking {
        val dao = db.pharmacyDao()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_uid", "USER_TEST")
            .putString("cached_role", "Pharmacist")
            .putString("cached_branch_id", "BRANCH_TEST")
            .apply()

        val transferId = "TRANSFER_TEST_1234"
        val listingId = "LISTING_TEST_1234"
        val sourceBatchGlobalId = "BATCH_GLOBAL_TEST_1234"

        dao.insertOutboxRecord(
            SyncOutboxRecord(
                id = 105,
                branchId = "BRANCH_TEST",
                entityType = "INVENTORY",
                entityId = "42",
                operationType = "UPSERT",
                payloadJson = """{"id":42,"branchId":"BRANCH_TEST","stockQuantity":7,"lastUpdated":123456,"rescueHandoffTransferId":"$transferId","rescueHandoffListingId":"$listingId","rescueHandoffSourceBatchGlobalId":"$sourceBatchGlobalId"}""",
                clientTransactionId = transferId,
                originatingUserUid = "USER_TEST"
            )
        )

        TestListenableWorkerBuilder<CloudSyncWorker>(context).build().doWork()

        val processed = dao.getOutboxRecordsForBranch("BRANCH_TEST").first().first { it.id == 105 }
        assertEquals("BLOCKED", processed.status)
        assertTrue(processed.errorMessage?.contains("RESCUE_HANDOFF_CONFIRM") == true)
    }

    @Test
    fun testStaleOutboxLeaseCanBeReclaimedButOldTokenCannotComplete() = runBlocking {
        val dao = db.pharmacyDao()
        val now = System.currentTimeMillis()
        val staleToken = "STALE_TOKEN"
        val freshToken = "FRESH_TOKEN"

        dao.insertOutboxRecord(
            SyncOutboxRecord(
                id = 107,
                branchId = "BRANCH_TEST",
                entityType = "CUSTOMER",
                entityId = "107",
                operationType = "UPSERT",
                payloadJson = """{"id":107,"name":"Lease Test"}""",
                clientTransactionId = "LEASE_TEST_107",
                originatingUserUid = "USER_TEST",
                status = "IN_PROGRESS",
                lastAttemptAt = now - 10 * 60 * 1000L,
                processingToken = staleToken
            )
        )

        assertEquals(
            1,
            dao.tryClaimOutboxRecord(
                id = 107,
                attemptAt = now,
                stuckThresholdMs = now - 5 * 60 * 1000L,
                processingToken = freshToken
            )
        )

        assertEquals(
            0,
            dao.completeOutboxRecord(
                id = 107,
                processingToken = staleToken,
                syncedAt = now + 1
            )
        )

        assertEquals(
            1,
            dao.completeOutboxRecord(
                id = 107,
                processingToken = freshToken,
                syncedAt = now + 2
            )
        )

        val processed = dao.getOutboxRecordsForBranch("BRANCH_TEST").first().first { it.id == 107 }
        assertEquals("SYNCED", processed.status)
        assertEquals(freshToken, processed.processingToken)
    }

    @Test
    fun testSystemAdminCannotImpersonateAuthoritativeRescueActor() = runBlocking {
        val dao = db.pharmacyDao()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_uid", "USER_ADMIN")
            .putString("cached_role", "System Administrator")
            .putString("cached_branch_id", "BRANCH_ADMIN")
            .apply()

        dao.insertOutboxRecord(
            SyncOutboxRecord(
                id = 109,
                branchId = "BRANCH_RESCUE",
                entityType = "RESCUE_SETTLEMENT",
                entityId = "SETTLEMENT_TEST_109",
                operationType = "RESCUE_SETTLEMENT_CONFIRM",
                payloadJson = """{"settlementId":"SETTLEMENT_TEST_109","listingId":"LISTING_TEST","saleEventId":"SALE_TEST","actorUid":"USER_OWNER","sourceBranchId":"BRANCH_RESCUE"}""",
                clientTransactionId = "SETTLEMENT_TEST_109",
                originatingUserUid = "USER_OWNER"
            )
        )

        TestListenableWorkerBuilder<CloudSyncWorker>(context).build().doWork()

        val processed = dao.getOutboxRecordsForBranch("BRANCH_RESCUE").first().first { it.id == 109 }
        assertEquals("BLOCKED", processed.status)
        assertTrue(processed.errorMessage?.contains("actor mismatch") == true)
    }

    @Test
    fun testAuthoritativeRescuePayloadCannotOverrideOutboxIdentity() = runBlocking {
        val dao = db.pharmacyDao()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_uid", "USER_OWNER")
            .putString("cached_role", "Pharmacist")
            .putString("cached_branch_id", "BRANCH_TEST")
            .apply()

        dao.insertOutboxRecord(
            SyncOutboxRecord(
                id = 110,
                branchId = "BRANCH_TEST",
                entityType = "RESCUE_SETTLEMENT",
                entityId = "SETTLEMENT_TEST_110",
                operationType = "RESCUE_SETTLEMENT_CONFIRM",
                payloadJson = """{"settlementId":"SETTLEMENT_TEST_110","listingId":"LISTING_TEST","saleEventId":"SALE_TEST","actorUid":"USER_OTHER","sourceBranchId":"BRANCH_OTHER"}""",
                clientTransactionId = "SETTLEMENT_TEST_110",
                originatingUserUid = "USER_OWNER"
            )
        )

        TestListenableWorkerBuilder<CloudSyncWorker>(context).build().doWork()

        val processed = dao.getOutboxRecordsForBranch("BRANCH_TEST").first().first { it.id == 110 }
        assertEquals("BLOCKED", processed.status)
        assertTrue(processed.errorMessage?.contains("payload actor") == true)
    }

    @Test
    fun testRescueSaleAcknowledgementRequiresExactLineageMarkers() = runBlocking {
        val dao = db.pharmacyDao()
        dao.insertOutboxRecord(
            SyncOutboxRecord(
                id = 111,
                branchId = "BRANCH_TEST",
                entityType = "SALE",
                entityId = "SALE_TEST_111",
                operationType = "SALE_SYNC",
                payloadJson = """{"id":"SALE_TEST_111","notes":"LISTING_TEST SALE_TEST_111 USER_TEST BRANCH_TEST"}""",
                clientTransactionId = "SALE_TEST_111",
                originatingUserUid = "USER_TEST"
            )
        )

        assertEquals(
            0,
            dao.acknowledgeRescueSaleCanonicalOutbox(
                saleTransactionId = "SALE_TEST_111",
                listingId = "LISTING_TEST",
                claimantUid = "USER_TEST",
                claimantBranchId = "BRANCH_TEST",
                syncedAt = System.currentTimeMillis()
            )
        )

        val unchanged = dao.getOutboxRecordsForBranch("BRANCH_TEST").first().first { it.id == 111 }
        assertEquals("PENDING", unchanged.status)
    }

    @Test
    fun testConcurrentAuthoritativeRescueOutboxInsertionCreatesSingleRecord() = runBlocking {
        val dao = db.pharmacyDao()
        val records = coroutineScope {
            (1..8).map {
                async {
                    dao.insertRescueAuthoritativeOutboxIfAbsent(
                        SyncOutboxRecord(
                            branchId = "BRANCH_TEST",
                            entityType = "RESCUE_SETTLEMENT",
                            entityId = "SETTLEMENT_CONCURRENT",
                            operationType = "RESCUE_SETTLEMENT_CONFIRM",
                            payloadJson = """{"settlementId":"SETTLEMENT_CONCURRENT","listingId":"LISTING_CONCURRENT","saleEventId":"SALE_CONCURRENT","actorUid":"USER_TEST","sourceBranchId":"BRANCH_TEST"}""",
                            clientTransactionId = "SETTLEMENT_CONCURRENT",
                            originatingUserUid = "USER_TEST"
                        )
                    )
                }
            }.awaitAll()
        }

        assertEquals(1, records.count { it })
        assertEquals(
            1,
            dao.getOutboxRecordsForBranch("BRANCH_TEST").first()
                .count { it.clientTransactionId == "SETTLEMENT_CONCURRENT" }
        )
    }

    @Test
    fun testAuthoritativeRescueOutboxBlocksCrossUserReplay() = runBlocking {
        val dao = db.pharmacyDao()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_uid", "USER_OTHER")
            .putString("cached_role", "Pharmacist")
            .putString("cached_branch_id", "BRANCH_TEST")
            .apply()

        dao.insertOutboxRecord(
            SyncOutboxRecord(
                id = 108,
                branchId = "BRANCH_TEST",
                entityType = "RESCUE_SETTLEMENT",
                entityId = "SETTLEMENT_TEST_108",
                operationType = "RESCUE_SETTLEMENT_CONFIRM",
                payloadJson = """{"settlementId":"SETTLEMENT_TEST_108","listingId":"LISTING_TEST","saleEventId":"SALE_TEST","actorUid":"USER_OWNER","sourceBranchId":"BRANCH_TEST"}""",
                clientTransactionId = "SETTLEMENT_TEST_108",
                originatingUserUid = "USER_OWNER"
            )
        )

        TestListenableWorkerBuilder<CloudSyncWorker>(context).build().doWork()

        val processed = dao.getOutboxRecordsForBranch("BRANCH_TEST").first().first { it.id == 108 }
        assertEquals("BLOCKED", processed.status)
        assertTrue(processed.errorMessage?.contains("actor mismatch") == true)
    }

    @Test
    fun testMalformedRescueHandoffConfirmFailsClosed() = runBlocking {
        val dao = db.pharmacyDao()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("cached_uid", "USER_TEST")
            .putString("cached_role", "Pharmacist")
            .putString("cached_branch_id", "BRANCH_TEST")
            .apply()

        dao.insertOutboxRecord(
            SyncOutboxRecord(
                id = 106,
                branchId = "BRANCH_TEST",
                entityType = "RESCUE_HANDOFF",
                entityId = "TRANSFER_TEST_106",
                operationType = "RESCUE_HANDOFF_CONFIRM",
                payloadJson = """{"listingId":"LISTING_TEST","transferId":"TRANSFER_TEST_106","claimantUid":"USER_TEST","claimantBranchId":"BRANCH_TEST","sourceBatchGlobalId":"BATCH_TEST","sourceBranchId":"BRANCH_SOURCE","destinationBranchId":"BRANCH_TEST","sourceInventoryItemId":0,"destinationInventoryItemId":42,"quantity":2}""",
                clientTransactionId = "TRANSFER_TEST_106",
                originatingUserUid = "USER_TEST"
            )
        )

        TestListenableWorkerBuilder<CloudSyncWorker>(context).build().doWork()

        val processed = dao.getOutboxRecordsForBranch("BRANCH_TEST").first().first { it.id == 106 }
        assertEquals("FAILED", processed.status)
        assertTrue(processed.errorMessage?.contains("Malformed RESCUE_HANDOFF_CONFIRM payload") == true)
    }

    @Test
    fun testDirectFirestoreSyncNoOpVerification() = runBlocking {
        val vm = PharmacyViewModel(ApplicationProvider.getApplicationContext())
        vm.syncEntityToFirestore("branch_inventory", "999", mapOf("testKey" to "testVal"))
    }

    @Test
    fun testAuthoritativeRescueHandoffOutboxRejectsIdentityDrift() = runBlocking {
        val dao = db.pharmacyDao()
        val base = SyncOutboxRecord(
            branchId = "BRANCH_CLAIMANT",
            entityType = "RESCUE_HANDOFF",
            entityId = "LISTING_HANDOFF",
            operationType = "RESCUE_HANDOFF_CONFIRM",
            payloadJson = """{"listingId":"LISTING_HANDOFF","transferId":"TRANSFER_HANDOFF","claimantUid":"USER_CLAIMANT","claimantBranchId":"BRANCH_CLAIMANT","sourceBranchId":"BRANCH_SOURCE","sourceInventoryItemId":11,"sourceBatchGlobalId":"BATCH_HANDOFF","destinationBranchId":"BRANCH_CLAIMANT","destinationInventoryItemId":22,"quantity":3}""",
            clientTransactionId = "TRANSFER_HANDOFF",
            originatingUserUid = "USER_CLAIMANT"
        )

        assertTrue(dao.insertRescueAuthoritativeOutboxIfAbsent(base))
        assertFalse(dao.insertRescueAuthoritativeOutboxIfAbsent(base))

        val drifted = base.copy(
            payloadJson = """{"listingId":"OTHER_LISTING","transferId":"TRANSFER_HANDOFF","claimantUid":"USER_CLAIMANT","claimantBranchId":"BRANCH_CLAIMANT","sourceBranchId":"BRANCH_SOURCE","sourceInventoryItemId":11,"sourceBatchGlobalId":"BATCH_HANDOFF","destinationBranchId":"BRANCH_CLAIMANT","destinationInventoryItemId":22,"quantity":3}"""
        )
        try {
            dao.insertRescueAuthoritativeOutboxIfAbsent(drifted)
            fail("Authoritative handoff outbox identity drift must be rejected")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("listing identity") == true)
        }
    }

    @Test
    fun testAuthoritativeRescueSaleOutboxRejectsIdentityDrift() = runBlocking {
        val dao = db.pharmacyDao()
        val base = SyncOutboxRecord(
            branchId = "BRANCH_CLAIMANT",
            entityType = "RESCUE_SALE",
            entityId = "LISTING_SALE",
            operationType = "RESCUE_SALE_CONFIRM",
            payloadJson = """{"listingId":"LISTING_SALE","saleTransactionId":"SALE_SALE","claimantUid":"USER_CLAIMANT","claimantBranchId":"BRANCH_CLAIMANT","quantity":2}""",
            clientTransactionId = "SALE_SALE:RESCUE",
            originatingUserUid = "USER_CLAIMANT"
        )

        assertTrue(dao.insertRescueAuthoritativeOutboxIfAbsent(base))
        val drifted = base.copy(
            payloadJson = """{"listingId":"LISTING_SALE","saleTransactionId":"OTHER_SALE","claimantUid":"USER_CLAIMANT","claimantBranchId":"BRANCH_CLAIMANT","quantity":2}"""
        )
        try {
            dao.insertRescueAuthoritativeOutboxIfAbsent(drifted)
            fail("Authoritative sale outbox identity drift must be rejected")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("sale payload identity") == true)
        }
    }

}

private class Phase27_6FakeRemoteDataSource(
    private val context: Context
) : RemoteDataSource {
    val systemAdminUids = mutableSetOf<String>()
    private val prefs get() = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    override fun getCurrentUserUid(): String? = prefs.getString("cached_uid", null)
    override fun getCurrentUserEmail(): String? = "phase27_6@test.careflux.com"
    override suspend fun getPharmacistBranchId(uid: String): String? = prefs.getString("cached_branch_id", null)
    override suspend fun getPharmacistRole(uid: String): String? = prefs.getString("cached_role", null)
    override suspend fun getPharmacistIsSystemAdmin(uid: String): Boolean = uid in systemAdminUids
    override fun observePharmacist(uid: String): Flow<Map<String, Any>?> = emptyFlow()
    override fun observeBranchSettings(branchId: String) = emptyFlow<Map<String, Any>?>()
    override fun observeStaffMembers(branchId: String) = emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchInventory(branchId: String) = emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchCustomers(branchId: String) = emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchCustomerMedications(branchId: String) = emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchInterventions(branchId: String) = emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchOperationTasks(branchId: String) = emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchReceipts(branchId: String) = emptyFlow<List<Map<String, Any>>>()
    override fun observeBranchAuditLogs(branchId: String) = emptyFlow<List<Map<String, Any>>>()
    override fun observeAllPharmacists() = emptyFlow<List<Map<String, Any>>>()
    override fun observeAllBranches() = emptyFlow<List<Map<String, Any>>>()
    override fun observeDeviceConfigs() = emptyFlow<List<Map<String, Any>>>()
    override fun observeDeviceConfig(deviceId: String) = emptyFlow<Map<String, Any>?>()
    override fun observeExpiryRescueListings() = emptyFlow<List<Map<String, Any>>>()
    override fun observeKeyCreationRequests() = emptyFlow<List<Map<String, Any>>>()
    override fun observeCanonicalProducts() = emptyFlow<List<Map<String, Any>>>()
    override fun observeAdminAuditLogs() = emptyFlow<List<Map<String, Any>>>()
    override fun observeMedicationSales(branchId: String) = emptyFlow<List<Map<String, Any>>>()
    override suspend fun getDocument(collection: String, documentId: String) = Result.success<Map<String, Any>?>(null)
    override suspend fun getDocumentsWhereEquals(collection: String, field: String, value: Any) = Result.success(emptyList<Map<String, Any>>())
    override suspend fun getDocumentsWhereEqualsPreservingPayloadId(collection: String, field: String, value: Any) = Result.success(emptyList<Map<String, Any>>())
    override suspend fun getAllDocuments(collection: String) = Result.success(emptyList<Map<String, Any>>())
    override suspend fun upsertDocument(collection: String, documentId: String, data: Map<String, Any?>) = Result.success(Unit)
    override suspend fun upsertBatchWithVersionCheck(collection: String, documentId: String, data: Map<String, Any?>, localVersion: Long) = Result.success(Unit)
    override suspend fun addDocument(collection: String, data: Map<String, Any?>) = Result.success("phase27_6_test_id")
    override suspend fun deleteDocument(collection: String, documentId: String) = Result.success(Unit)
    override suspend fun claimRescueListing(listingId: String, deviceId: String, deviceModel: String) = Result.success(true)
    override suspend fun updateStaffCredentials(staffUid: String, staffEmail: String?, newRole: String, isApproved: Boolean) = Result.success(Unit)
    override suspend fun joinBranch(uid: String, email: String, displayName: String, phoneNumber: String, branchCode: String, deviceId: String, deviceModel: String, requestedRole: String) = Result.success("Branch" to requestedRole)
    override suspend fun registerBranch(uid: String, email: String, displayName: String, phoneNumber: String, name: String, lga: String, state: String, deviceId: String, deviceModel: String) = Result.success("CF-000000")
    override suspend fun deleteBranch(branchId: String) = Result.success(Unit)
    override suspend fun deleteDeviceNode(nodeId: String) = Result.success(Unit)
    override suspend fun appointManager(branchId: String, branchName: String, pharmacistUid: String, pharmacistName: String, pharmacistEmail: String) = Result.success(Unit)
    override suspend fun switchActiveBranch(uid: String, branchId: String, branchName: String) = Result.success(Unit)
    override suspend fun saveUserBranchAccessRemote(uid: String, branchId: String, data: Map<String, Any?>) = Result.success(Unit)
    override suspend fun updateBranchDetails(branchId: String, newName: String, newLga: String, newState: String) = Result.success(Unit)
    override suspend fun updateBranchFeatures(branchId: String, features: Map<String, Boolean>) = Result.success(Unit)
    override suspend fun deletePharmacist(pharmacistUid: String, branchId: String?, role: String?) = Result.success(Unit)
    override fun observeUserBranchAccess(uid: String) = emptyFlow<List<Map<String, Any>>>()
    override suspend fun getUserBranchAccessRemote(uid: String) = Result.success(emptyList<Map<String, Any>>())
    override suspend fun syncSaleTransaction(request: com.example.data.sync.SaleSyncRequest) = com.example.data.sync.SyncResult(com.example.data.sync.SyncStatus.SYNCED, request.clientTransactionId, "phase27_6_test_sale")
    override suspend fun logOutboundSms(logData: Map<String, Any?>) = Result.success(Unit)
    override suspend fun registerDevice(deviceId: String, fcmToken: String?, currentUid: String?, currentRole: String?, currentBranchId: String?, isActive: Boolean) = Result.success(Unit)
    override suspend fun updateDeviceToken(deviceId: String, fcmToken: String) = Result.success(Unit)
    override suspend fun updateDeviceAssociation(deviceId: String, currentUid: String?, currentRole: String?, currentBranchId: String?, isActive: Boolean) = Result.success(Unit)
    override suspend fun unregisterDevice(deviceId: String) = Result.success(Unit)
}
