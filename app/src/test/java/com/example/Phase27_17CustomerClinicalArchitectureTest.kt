package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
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

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class Phase27_17CustomerClinicalArchitectureTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var repository: PharmacyRepository

    private val branchA = "BRANCH_LAGOS_MAIN"
    private val branchB = "BRANCH_ABUJA_MAIN"
    private val testUserUid = "USR_TEST_PHARMACIST_01"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        database = PharmacyDatabase.getDatabase(context as Application)
        dao = database.pharmacyDao()
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
        repository = PharmacyRepository(dao)
    }

    @After
    fun tearDown() {
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
    }

    private fun createDummyOutbox(
        branchId: String,
        userUid: String,
        clientTxId: String,
        entityType: String,
        payload: Map<String, Any>
    ): SyncOutboxRecord {
        val json = org.json.JSONObject(payload).toString()
        return SyncOutboxRecord(
            id = 0,
            entityType = entityType,
            entityId = "0",
            operationType = "UPSERT",
            payloadJson = json,
            createdAt = System.currentTimeMillis(),
            status = "PENDING",
            branchId = branchId,
            originatingUserUid = userUid,
            clientTransactionId = clientTxId
        )
    }

    // =========================================================================
    // INVARIANT 1 & 2: Customer Creation, Branch Association & Query Isolation
    // =========================================================================
    @Test
    fun testCustomerCreationAndTenantIsolation() = runBlocking {
        val txId = "TX_CUST_001"
        val cust = Customer(
            name = "Chukwudi Eze",
            phoneNumber = "+2348011112222",
            email = "chukwudi@example.com",
            allergies = "Penicillin",
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = txId
        )
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "CUSTOMER", mapOf("name" to cust.name))

        val customerId = dao.executeCustomerUpsertTransaction(
            customer = cust,
            branchId = branchA,
            userUid = testUserUid,
            clientTransactionId = txId,
            outboxRecord = outbox
        )
        assertTrue("Customer ID must be > 0", customerId > 0)

        // Verify CustomerBranch link was established
        val branchLink = dao.getCustomerBranchDirect(customerId.toInt(), branchA)
        assertNotNull("CustomerBranch link must exist for branch A", branchLink)
        assertEquals(branchA, branchLink?.branchId)

        // Verify Branch A query returns customer
        val branchACustomers = dao.getCustomersForBranchDirect(branchA)
        assertEquals(1, branchACustomers.size)
        assertEquals("Chukwudi Eze", branchACustomers[0].name)

        // Verify Branch B query returns empty (Cross-Branch Isolation)
        val branchBCustomers = dao.getCustomersForBranchDirect(branchB)
        assertTrue("Branch B should not see Branch A customer", branchBCustomers.isEmpty())
    }

    // =========================================================================
    // INVARIANT 3 & 4: Multi-Branch Customer Access
    // =========================================================================
    @Test
    fun testMultiBranchCustomerAccess() = runBlocking {
        val txIdA = "TX_CUST_MULTI_A"
        val custGlobalId = UUID.randomUUID().toString()
        val custA = Customer(
            globalId = custGlobalId,
            name = "Amaka Okafor",
            phoneNumber = "+2348033334444",
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = txIdA
        )
        val outboxA = createDummyOutbox(branchA, testUserUid, txIdA, "CUSTOMER", mapOf("name" to custA.name))

        val custId = dao.executeCustomerUpsertTransaction(
            customer = custA,
            branchId = branchA,
            userUid = testUserUid,
            clientTransactionId = txIdA,
            outboxRecord = outboxA
        )

        // Associate with Branch B
        val txIdB = "TX_CUST_MULTI_B"
        val custB = custA.copy(
            clientTransactionId = txIdB,
            branchId = branchB
        )
        val outboxB = createDummyOutbox(branchB, testUserUid, txIdB, "CUSTOMER", mapOf("name" to custB.name))

        val custIdB = dao.executeCustomerUpsertTransaction(
            customer = custB,
            branchId = branchB,
            userUid = testUserUid,
            clientTransactionId = txIdB,
            outboxRecord = outboxB
        )
        assertEquals("Multi-branch upsert of same globalId must resolve to same local ID", custId, custIdB)

        // Verify both branches now see the customer
        val listA = dao.getCustomersForBranchDirect(branchA)
        val listB = dao.getCustomersForBranchDirect(branchB)
        assertEquals(1, listA.size)
        assertEquals(1, listB.size)
        assertEquals(custId.toInt(), listA[0].id)
        assertEquals(custId.toInt(), listB[0].id)
    }

    // =========================================================================
    // INVARIANT 5: Customer Upsert Idempotency (Safe Replay)
    // =========================================================================
    @Test
    fun testCustomerIdempotentReplay() = runBlocking {
        val txId = "TX_IDEMP_001"
        val cust = Customer(
            name = "Babatunde Lawal",
            phoneNumber = "+2348055556666",
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = txId
        )
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "CUSTOMER", mapOf("name" to cust.name))

        val id1 = dao.executeCustomerUpsertTransaction(cust, branchA, testUserUid, txId, outbox)
        val id2 = dao.executeCustomerUpsertTransaction(cust, branchA, testUserUid, txId, outbox)

        assertEquals("Idempotent replay must return identical customer ID", id1, id2)

        val totalCustomers = dao.getAllCustomers().first()
        assertEquals("Exactly 1 customer record must exist", 1, totalCustomers.size)

        val branchLinks = dao.getCustomerBranchesDirect(id1.toInt())
        assertEquals("Exactly one branch care relationship must exist", 1, branchLinks.size)
        assertEquals(branchA, branchLinks.single().branchId)

        val outboxRecords = dao.getOutboxRecordsForBranch(branchA).first()
        assertEquals("Exactly one durable customer outbox must exist for an idempotent replay", 1, outboxRecords.size)
        val payload = org.json.JSONObject(outboxRecords.single().payloadJson)
        assertEquals(id1.toInt(), payload.getInt("id"))
        assertEquals(cust.globalId, payload.getString("globalId"))
        assertEquals(txId, payload.getString("clientTransactionId"))
    }

    // =========================================================================
    // INVARIANT 6: Conflicting Customer Replay Rejection
    // =========================================================================
    @Test
    fun testCustomerConflictingReplayFailsClosed() = runBlocking {
        val txId = "TX_CONFLICT_001"
        val cust1 = Customer(
            name = "Folake Adebayo",
            phoneNumber = "+2348077778888",
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = txId
        )
        val outbox1 = createDummyOutbox(branchA, testUserUid, txId, "CUSTOMER", mapOf("name" to cust1.name))
        dao.executeCustomerUpsertTransaction(cust1, branchA, testUserUid, txId, outbox1)

        val cust2 = Customer(
            name = "Completely Different Person",
            phoneNumber = "+2348099990000",
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = txId
        )
        val outbox2 = createDummyOutbox(branchA, testUserUid, txId, "CUSTOMER", mapOf("name" to cust2.name))

        var failed = false
        try {
            dao.executeCustomerUpsertTransaction(cust2, branchA, testUserUid, txId, outbox2)
        } catch (e: IllegalStateException) {
            failed = true
        }
        assertTrue("Conflicting replay with same clientTransactionId must throw IllegalStateException", failed)
    }

    // =========================================================================
    // INVARIANT 7: Customer Update and Version Monotonicity
    // =========================================================================
    @Test
    fun testCustomerVersionMonotonicity() = runBlocking {
        val globalId = UUID.randomUUID().toString()
        val txId1 = "TX_VER_001"
        val cust1 = Customer(
            globalId = globalId,
            name = "Ibrahim Danjuma",
            phoneNumber = "+2348012345678",
            allergies = "None",
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = txId1,
            version = 1L
        )
        val outbox1 = createDummyOutbox(branchA, testUserUid, txId1, "CUSTOMER", mapOf("name" to cust1.name))
        val custId = dao.executeCustomerUpsertTransaction(cust1, branchA, testUserUid, txId1, outbox1)

        val retrieved1 = dao.getCustomerById(custId.toInt())
        assertNotNull(retrieved1)
        assertEquals(1L, retrieved1?.version)

        val txId2 = "TX_VER_002"
        val cust2 = cust1.copy(
            allergies = "Sulfa drugs",
            clientTransactionId = txId2
        )
        val outbox2 = createDummyOutbox(branchA, testUserUid, txId2, "CUSTOMER", mapOf("allergies" to "Sulfa drugs"))
        dao.executeCustomerUpsertTransaction(cust2, branchA, testUserUid, txId2, outbox2)

        val retrieved2 = dao.getCustomerById(custId.toInt())
        assertNotNull(retrieved2)
        assertEquals("Sulfa drugs", retrieved2?.allergies)
        assertEquals("Version must increment monotonically", 2L, retrieved2?.version)
    }

    // =========================================================================
    // INVARIANT 8: Fail-Closed Validation on Invalid Input
    // =========================================================================
    @Test
    fun testCustomerUpsertFailClosedValidation() = runBlocking {
        val validCust = Customer(
            name = "Valid Customer",
            phoneNumber = "+2348000000000",
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = "TX_VAL"
        )
        val validOutbox = createDummyOutbox(branchA, testUserUid, "TX_VAL", "CUSTOMER", mapOf("a" to "b"))

        // Blank branchId
        try {
            dao.executeCustomerUpsertTransaction(validCust, "", testUserUid, "TX_VAL", validOutbox)
            fail("Should fail on blank branchId")
        } catch (e: IllegalArgumentException) {}

        // Blank userUid
        try {
            dao.executeCustomerUpsertTransaction(validCust, branchA, "", "TX_VAL", validOutbox)
            fail("Should fail on blank userUid")
        } catch (e: IllegalArgumentException) {}

        // Blank clientTransactionId
        try {
            dao.executeCustomerUpsertTransaction(validCust, branchA, testUserUid, "", validOutbox)
            fail("Should fail on blank clientTransactionId")
        } catch (e: IllegalArgumentException) {}

        // Blank name
        try {
            dao.executeCustomerUpsertTransaction(validCust.copy(name = ""), branchA, testUserUid, "TX_VAL", validOutbox)
            fail("Should fail on blank customer name")
        } catch (e: IllegalArgumentException) {}
    }

    // =========================================================================
    // INVARIANT 9: Customer Outbox Record Lineage
    // =========================================================================
    @Test
    fun testCustomerOutboxRecordLineage() = runBlocking {
        val txId = "TX_OUTBOX_CUST"
        val cust = Customer(
            name = "Ngozi Obi",
            phoneNumber = "+2348022223333",
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = txId
        )
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "CUSTOMER", mapOf("name" to cust.name))

        val customerId = dao.executeCustomerUpsertTransaction(cust, branchA, testUserUid, txId, outbox)

        val outboxRecords = dao.getOutboxRecordsForBranch(branchA).first()
        assertEquals(1, outboxRecords.size)
        val record = outboxRecords[0]
        assertEquals(branchA, record.branchId)
        assertEquals(testUserUid, record.originatingUserUid)
        assertEquals(txId, record.clientTransactionId)
        assertEquals(customerId.toString(), record.entityId)
    }

    // =========================================================================
    // INVARIANT 10, 11, 12: Customer Medication Creation, Care Relationship Requirement
    // =========================================================================
    @Test
    fun testCustomerMedicationCreationAndCareRelationshipRequirement() = runBlocking {
        // Create Customer in Branch A
        val custTxId = "TX_CUST_MED_PARENT"
        val cust = Customer(
            name = "Tunde Bakare",
            phoneNumber = "+2348044445555",
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = custTxId
        )
        val custOutbox = createDummyOutbox(branchA, testUserUid, custTxId, "CUSTOMER", mapOf("name" to cust.name))
        val custId = dao.executeCustomerUpsertTransaction(cust, branchA, testUserUid, custTxId, custOutbox)

        // Add medication in Branch A (authorized care relationship)
        val medTxId = "TX_MED_001"
        val med = CustomerMedication(
            customerId = custId.toInt(),
            inventoryItemId = 0,
            medicationName = "Amlodipine 5mg",
            customDosage = "1 daily",
            cost = 1500.0,
            cycleDays = 30,
            nextRefillDate = System.currentTimeMillis() + 30L * 86400000L,
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = medTxId
        )
        val medOutbox = createDummyOutbox(branchA, testUserUid, medTxId, "CUSTOMER_MEDICATION", mapOf("name" to med.medicationName))

        val medId = dao.executeCustomerMedicationUpsertTransaction(med, branchA, testUserUid, medTxId, medOutbox)
        assertTrue(medId > 0)

        val branchAMeds = dao.getCustomerMedicationsByBranchDirect(branchA)
        assertEquals(1, branchAMeds.size)
        assertEquals("Amlodipine 5mg", branchAMeds[0].medicationName)

        // Attempting to add medication for this customer in Branch B (no care relationship) must fail closed
        val medTxIdB = "TX_MED_002"
        val medB = med.copy(branchId = branchB, clientTransactionId = medTxIdB)
        val medOutboxB = createDummyOutbox(branchB, testUserUid, medTxIdB, "CUSTOMER_MEDICATION", mapOf("name" to medB.medicationName))

        var relationshipFailed = false
        try {
            dao.executeCustomerMedicationUpsertTransaction(medB, branchB, testUserUid, medTxIdB, medOutboxB)
        } catch (e: IllegalArgumentException) {
            relationshipFailed = true
        }
        assertTrue("Medication insertion without active CustomerBranch relationship must fail closed", relationshipFailed)
    }

    // =========================================================================
    // INVARIANT 13 & 14: Customer Medication Idempotency & Conflict Rejection
    // =========================================================================
    @Test
    fun testCustomerMedicationIdempotencyAndConflictRejection() = runBlocking {
        val custTxId = "TX_CUST_MED_IDEMP"
        val cust = Customer(name = "Kemi Adeleke", phoneNumber = "+2348088889999", branchId = branchA, originatingUserUid = testUserUid, clientTransactionId = custTxId)
        val custOutbox = createDummyOutbox(branchA, testUserUid, custTxId, "CUSTOMER", mapOf("name" to cust.name))
        val custId = dao.executeCustomerUpsertTransaction(cust, branchA, testUserUid, custTxId, custOutbox)

        val medTxId = "TX_MED_IDEMP"
        val med = CustomerMedication(
            customerId = custId.toInt(),
            inventoryItemId = 0,
            medicationName = "Metformin 500mg",
            customDosage = "1 twice daily",
            cost = 2000.0,
            cycleDays = 30,
            nextRefillDate = System.currentTimeMillis() + 30L * 86400000L,
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = medTxId
        )
        val medOutbox = createDummyOutbox(branchA, testUserUid, medTxId, "CUSTOMER_MEDICATION", mapOf("name" to med.medicationName))

        val id1 = dao.executeCustomerMedicationUpsertTransaction(med, branchA, testUserUid, medTxId, medOutbox)
        val id2 = dao.executeCustomerMedicationUpsertTransaction(med, branchA, testUserUid, medTxId, medOutbox)
        assertEquals("Idempotent medication replay must return same ID", id1, id2)

        // Conflicting replay
        val conflictingMed = med.copy(medicationName = "Insulin Glargine")
        var conflictCaught = false
        try {
            dao.executeCustomerMedicationUpsertTransaction(conflictingMed, branchA, testUserUid, medTxId, medOutbox)
        } catch (e: IllegalStateException) {
            conflictCaught = true
        }
        assertTrue("Conflicting medication replay must throw IllegalStateException", conflictCaught)
    }

    // =========================================================================
    // INVARIANT 15 & 16: Zero Mutation on Physical Inventory During Medication Recording
    // =========================================================================
    @Test
    fun testCustomerMedicationPreservesInventoryIntegrity() = runBlocking {
        // Setup an inventory item with stock
        val item = InventoryItem(
            name = "Paracetamol 500mg",
            dosage = "500mg",
            category = "Analgesic",
            price = 500.0,
            stockQuantity = 100,
            minRequiredStock = 10,
            branchId = branchA
        )
        val itemId = dao.insertInventoryItem(item).toInt()

        // Create Customer
        val cust = Customer(name = "Zainab Bello", phoneNumber = "+2348011223344", branchId = branchA, originatingUserUid = testUserUid, clientTransactionId = "TX_CUST_INV")
        val custOutbox = createDummyOutbox(branchA, testUserUid, "TX_CUST_INV", "CUSTOMER", mapOf("name" to cust.name))
        val custId = dao.executeCustomerUpsertTransaction(cust, branchA, testUserUid, "TX_CUST_INV", custOutbox)

        // Record medication history referencing this item
        val med = CustomerMedication(
            customerId = custId.toInt(),
            inventoryItemId = itemId,
            medicationName = "Paracetamol 500mg",
            customDosage = "2 tablets tid",
            cost = 500.0,
            cycleDays = 5,
            nextRefillDate = System.currentTimeMillis() + 5L * 86400000L,
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = "TX_MED_INV"
        )
        val medOutbox = createDummyOutbox(branchA, testUserUid, "TX_MED_INV", "CUSTOMER_MEDICATION", mapOf("name" to med.medicationName))
        dao.executeCustomerMedicationUpsertTransaction(med, branchA, testUserUid, "TX_MED_INV", medOutbox)

        // Verify InventoryItem stock is strictly untouched (Zero Mutation Rule)
        val refreshedItem = dao.getInventoryItemById(itemId)
        assertNotNull(refreshedItem)
        assertEquals("Inventory stock MUST remain unchanged when recording clinical medication history", 100, refreshedItem?.stockQuantity)

        // Verify zero inventory ledger entries created
        val ledgerEntries = dao.getAllInventoryLedgerEntries().first()
        assertTrue("Customer medication history recording MUST NOT write to inventory ledger", ledgerEntries.isEmpty())
    }

    // =========================================================================
    // INVARIANT 18, 19, 20, 21: Clinical Intervention Lifecycle
    // =========================================================================
    @Test
    fun testClinicalInterventionLifecycleAndIsolation() = runBlocking {
        val cust = Customer(name = "Obinna Nwosu", phoneNumber = "+2348055667788", branchId = branchA, originatingUserUid = testUserUid, clientTransactionId = "TX_CUST_CLIN")
        val custOutbox = createDummyOutbox(branchA, testUserUid, "TX_CUST_CLIN", "CUSTOMER", mapOf("name" to cust.name))
        val custId = dao.executeCustomerUpsertTransaction(cust, branchA, testUserUid, "TX_CUST_CLIN", custOutbox)

        val txId = "TX_CLIN_001"
        val intervention = ClinicalIntervention(
            customerId = custId.toInt(),
            presentation = "Patient complained of severe dry cough after taking Lisinopril",
            testResults = "BP: 140/90 mmHg",
            recommendation = "Recommended physician consult to switch to ARB (Losartan)",
            interventionType = "ADVERSE_DRUG_REACTION",
            actionTaken = "Contacted prescribing doctor Dr. Okon",
            outcome = "Physician approved switch to Losartan 50mg",
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = txId
        )
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "CLINICAL_INTERVENTION", mapOf("p" to intervention.presentation))

        val intId = dao.executeClinicalInterventionTransaction(intervention, branchA, testUserUid, txId, outbox)
        assertTrue(intId > 0)

        val branchAInterventions = dao.getClinicalInterventionsByBranchDirect(branchA)
        assertEquals(1, branchAInterventions.size)
        assertEquals("ADVERSE_DRUG_REACTION", branchAInterventions[0].interventionType)

        // Verify Branch B isolation
        val branchBInterventions = dao.getClinicalInterventionsByBranchDirect(branchB)
        assertTrue(branchBInterventions.isEmpty())

        // Idempotency check
        val idReplay = dao.executeClinicalInterventionTransaction(intervention, branchA, testUserUid, txId, outbox)
        assertEquals(intId, idReplay)
    }

    // =========================================================================
    // INVARIANT 22 & 23: Customer Alert Lifecycle & Replay Protection
    // =========================================================================
    @Test
    fun testCustomerAlertLifecycle() = runBlocking {
        val txId = "TX_ALERT_001"
        val alert = CustomerAlert(
            customerName = "Halima Musa",
            phoneNumber = "+2348099887766",
            medicationName = "Metformin 500mg",
            alertType = "Refill Due",
            status = "Pending",
            scheduledTime = "08:00 AM",
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = txId
        )
        val outbox = createDummyOutbox(branchA, testUserUid, txId, "CUSTOMER_ALERT", mapOf("t" to alert.alertType))

        val alertId = dao.executeCustomerAlertTransaction(alert, branchA, testUserUid, txId, outbox)
        assertTrue(alertId > 0)

        val branchAAlerts = dao.getCustomerAlertsByBranchDirect(branchA)
        assertEquals(1, branchAAlerts.size)
        assertEquals("Refill Due", branchAAlerts[0].alertType)

        // Idempotency
        val idReplay = dao.executeCustomerAlertTransaction(alert, branchA, testUserUid, txId, outbox)
        assertEquals(alertId, idReplay)

        // Conflict check
        val conflicting = alert.copy(customerName = "Someone Else")
        var conflictCaught = false
        try {
            dao.executeCustomerAlertTransaction(conflicting, branchA, testUserUid, txId, outbox)
        } catch (e: IllegalStateException) {
            conflictCaught = true
        }
        assertTrue("Conflicting alert replay must fail closed", conflictCaught)
    }

    // =========================================================================
    // INVARIANT 24: Customer Branch Deletion vs Global Customer Deletion
    // =========================================================================
    @Test
    fun testCustomerBranchDeletionAndCascade() = runBlocking {
        // Create Customer in Branch A and Branch B
        val custGlobalId = UUID.randomUUID().toString()
        val custA = Customer(globalId = custGlobalId, name = "Femi Kuti", phoneNumber = "+2348011223344", branchId = branchA, originatingUserUid = testUserUid, clientTransactionId = "TX_DEL_A")
        val outboxA = createDummyOutbox(branchA, testUserUid, "TX_DEL_A", "CUSTOMER", mapOf("name" to custA.name))
        val custId = dao.executeCustomerUpsertTransaction(custA, branchA, testUserUid, "TX_DEL_A", outboxA)

        val custB = custA.copy(branchId = branchB, clientTransactionId = "TX_DEL_B")
        val outboxB = createDummyOutbox(branchB, testUserUid, "TX_DEL_B", "CUSTOMER", mapOf("name" to custB.name))
        dao.executeCustomerUpsertTransaction(custB, branchB, testUserUid, "TX_DEL_B", outboxB)

        // Verify linked to both
        assertEquals(2, dao.getCustomerBranchesDirect(custId.toInt()).size)

        // Delete from Branch A
        val delOutboxA = createDummyOutbox(branchA, testUserUid, "TX_DEL_BRANCH_A", "CUSTOMER_DELETE", mapOf("id" to custId))
        dao.executeCustomerDeleteTransaction(custId.toInt(), branchA, testUserUid, "TX_DEL_BRANCH_A", delOutboxA)

        // Verify Branch A link removed, but customer still exists because Branch B link remains
        val custStillExists = dao.getCustomerById(custId.toInt())
        assertNotNull("Customer must still exist when linked to remaining branch B", custStillExists)
        assertEquals(1, dao.getCustomerBranchesDirect(custId.toInt()).size)

        // Delete from Branch B (last branch link)
        val delOutboxB = createDummyOutbox(branchB, testUserUid, "TX_DEL_BRANCH_B", "CUSTOMER_DELETE", mapOf("id" to custId))
        dao.executeCustomerDeleteTransaction(custId.toInt(), branchB, testUserUid, "TX_DEL_BRANCH_B", delOutboxB)

        // Verify customer fully deleted
        val custGone = dao.getCustomerById(custId.toInt())
        assertNull("Customer should be completely deleted when last branch link is removed", custGone)
    }

    // =========================================================================
    // INVARIANT 25: Remote Ingestion Idempotency & Monotonicity
    // =========================================================================
    @Test
    fun testRemoteIngestionForCustomerAndClinicalContinuity() = runBlocking {
        val custGlobalId = UUID.randomUUID().toString()
        val remoteCustomer = Customer(
            globalId = custGlobalId,
            name = "Remote Customer 1",
            phoneNumber = "+2348099112233",
            branchId = branchA,
            originatingUserUid = "REMOTE_USER_01",
            version = 1L
        )

        val ingested1 = dao.executeRemoteCustomerIngestionTransaction(remoteCustomer)
        assertTrue(ingested1)

        val localCust = dao.getCustomerByGlobalId(custGlobalId)
        assertNotNull(localCust)
        assertEquals("Remote Customer 1", localCust?.name)
        assertEquals(1L, localCust?.version)

        val remoteBranchLinks = dao.getCustomerBranchesDirect(localCust!!.id)
        assertEquals("Remote ingestion must establish the branch care relationship", 1, remoteBranchLinks.size)
        assertEquals(branchA, remoteBranchLinks.single().branchId)

        // Ingest updated version
        val updatedRemote = remoteCustomer.copy(
            name = "Remote Customer 1 Updated",
            version = 2L
        )
        val ingested2 = dao.executeRemoteCustomerIngestionTransaction(updatedRemote)
        assertTrue(ingested2)

        val updatedLocal = dao.getCustomerByGlobalId(custGlobalId)
        assertEquals("Remote Customer 1 Updated", updatedLocal?.name)
        assertEquals(2L, updatedLocal?.version)

        // Ingest stale version (should be ignored / no-op)
        val staleRemote = remoteCustomer.copy(
            name = "Stale Customer Name",
            version = 1L
        )
        dao.executeRemoteCustomerIngestionTransaction(staleRemote)
        val checkStale = dao.getCustomerByGlobalId(custGlobalId)
        assertEquals("Remote Customer 1 Updated", checkStale?.name)
        assertEquals(2L, checkStale?.version)
        assertEquals(1, dao.getCustomerBranchesDirect(checkStale!!.id).size)
    }
}
