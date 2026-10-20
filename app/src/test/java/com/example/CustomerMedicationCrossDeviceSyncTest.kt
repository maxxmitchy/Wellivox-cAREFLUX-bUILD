package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.Customer
import com.example.data.CustomerBranch
import com.example.data.CustomerMedication
import com.example.data.PharmacyDatabase
import com.example.data.sync.SyncOutboxRecord
import org.json.JSONObject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CustomerMedicationCrossDeviceSyncTest {
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: com.example.data.PharmacyDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = database.pharmacyDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun remoteMedicationUsesStableCustomerAndMedicationIdentity_notSenderRoomIds() = runBlocking {
        val branchId = "BRANCH_TEST"
        val userUid = "USER_TEST"
        val localCustomerA = Customer(
            name = "Local patient A",
            phoneNumber = "08000000001",
            branchId = branchId,
            originatingUserUid = userUid
        )
        val localCustomerAId = dao.insertCustomer(localCustomerA).toInt()
        val localCustomerB = Customer(
            name = "Remote patient B",
            phoneNumber = "08000000002",
            branchId = branchId,
            originatingUserUid = userUid,
            globalId = "CUSTOMER_GLOBAL_B"
        )
        val localCustomerBId = dao.insertCustomer(localCustomerB).toInt()
        dao.insertCustomerBranch(
            CustomerBranch(customerId = localCustomerAId, branchId = branchId, originatingUserUid = userUid)
        )
        dao.insertCustomerBranch(
            CustomerBranch(customerId = localCustomerBId, branchId = branchId, originatingUserUid = userUid)
        )

        val existingLocalMedication = CustomerMedication(
            id = 1,
            globalId = "LOCAL_MEDICATION_A",
            clientTransactionId = "LOCAL_TX_A",
            customerId = localCustomerAId,
            customerGlobalId = localCustomerA.globalId,
            inventoryItemId = 0,
            medicationName = "Existing local medicine",
            customDosage = "1 tablet",
            cost = 10.0,
            cycleDays = 30,
            nextRefillDate = 10_000L,
            branchId = branchId,
            originatingUserUid = userUid
        )
        dao.insertCustomerMedication(existingLocalMedication)

        val incomingFromDeviceA = CustomerMedication(
            // This collides with the local row's Room ID on this device.
            id = 1,
            globalId = "REMOTE_MEDICATION_B",
            clientTransactionId = "REMOTE_TX_B",
            // Deliberately sender-local/wrong ID: ingestion must resolve customerGlobalId.
            customerId = 999,
            customerGlobalId = localCustomerB.globalId,
            inventoryItemId = 77,
            canonicalProductId = "PRODUCT_GLOBAL_77",
            medicationName = "Remote patient's medicine",
            customDosage = "1 capsule",
            cost = 25.0,
            cycleDays = 14,
            nextRefillDate = 20_000L,
            dateAdded = 5_000L,
            branchId = branchId,
            originatingUserUid = userUid,
            version = 2L
        )

        assertTrue(dao.executeRemoteCustomerMedicationIngestionTransaction(incomingFromDeviceA))
        assertTrue(dao.executeRemoteCustomerMedicationIngestionTransaction(incomingFromDeviceA))

        val medications = dao.getAllCustomerMedications().first()
        assertEquals("Repeated delivery must be idempotent", 2, medications.size)
        val localMedication = medications.single { it.globalId == "LOCAL_MEDICATION_A" }
        assertEquals("Existing colliding row must not be overwritten", "Existing local medicine", localMedication.medicationName)
        assertEquals(localCustomerAId, localMedication.customerId)

        val remoteMedication = medications.single { it.globalId == "REMOTE_MEDICATION_B" }
        assertNotEquals("Sender Room ID must not become the receiver's medication ID", 1, remoteMedication.id)
        assertEquals("Remote patient must map to receiver's local customer ID", localCustomerBId, remoteMedication.customerId)
        assertEquals(localCustomerB.globalId, remoteMedication.customerGlobalId)
        assertEquals("Remote inventory item ID is device-local and must not be trusted", 0, remoteMedication.inventoryItemId)
        assertEquals("PRODUCT_GLOBAL_77", remoteMedication.canonicalProductId)
    }

    @Test
    fun medicationUpdateAndDeleteOutboxUseStableGlobalId() = runBlocking {
        val branchId = "BRANCH_TEST"
        val userUid = "USER_TEST"
        val customer = Customer(
            name = "Outbox patient",
            phoneNumber = "08000000003",
            branchId = branchId,
            originatingUserUid = userUid,
            globalId = "OUTBOX_CUSTOMER_GLOBAL"
        )
        val customerId = dao.insertCustomer(customer).toInt()
        dao.insertCustomerBranch(
            CustomerBranch(customerId = customerId, branchId = branchId, originatingUserUid = userUid)
        )
        val medication = CustomerMedication(
            customerId = customerId,
            customerGlobalId = customer.globalId,
            inventoryItemId = 0,
            medicationName = "Original medicine",
            customDosage = "1 tablet",
            cost = 15.0,
            cycleDays = 30,
            nextRefillDate = 30_000L,
            branchId = branchId,
            originatingUserUid = userUid,
            globalId = "MEDICATION_GLOBAL_STABLE",
            clientTransactionId = "MEDICATION_CREATE_TX"
        )
        val medicationId = dao.insertCustomerMedication(medication).toInt()
        val updatedMedication = medication.copy(id = medicationId, medicationName = "Updated medicine")
        dao.updateCustomerMedicationAndOutbox(
            updatedMedication,
            SyncOutboxRecord(
                branchId = branchId,
                entityType = "CUSTOMER_MEDICATION",
                // Deliberately pass the local numeric ID: DAO must normalize it.
                entityId = medicationId.toString(),
                operationType = "UPSERT",
                payloadJson = "{}",
                clientTransactionId = "MEDICATION_UPDATE_TX",
                originatingUserUid = userUid
            )
        )

        val updateOutbox = dao.getPendingOutboxRecords().single { it.clientTransactionId == "MEDICATION_UPDATE_TX" }
        assertEquals(medication.globalId, updateOutbox.entityId)
        assertEquals(medication.globalId, JSONObject(updateOutbox.payloadJson).getString("globalId"))
        assertEquals(customer.globalId, JSONObject(updateOutbox.payloadJson).getString("customerGlobalId"))

        dao.deleteCustomerMedicationAndOutbox(
            updatedMedication,
            SyncOutboxRecord(
                branchId = branchId,
                entityType = "CUSTOMER_MEDICATION",
                entityId = medicationId.toString(),
                operationType = "DELETE",
                payloadJson = "{}",
                clientTransactionId = "MEDICATION_DELETE_TX",
                originatingUserUid = userUid
            )
        )
        val deleteOutbox = dao.getPendingOutboxRecords().single { it.clientTransactionId == "MEDICATION_DELETE_TX" }
        assertEquals(medication.globalId, deleteOutbox.entityId)
        assertEquals(medication.globalId, JSONObject(deleteOutbox.payloadJson).getString("globalId"))
    }

    @Test
    fun remoteMedicationWithoutStableCustomerIdentity_isNotIngested() = runBlocking {
        val incoming = CustomerMedication(
            id = 12,
            globalId = "LEGACY_MEDICATION",
            customerId = 12,
            customerGlobalId = "",
            inventoryItemId = 4,
            medicationName = "Legacy medicine",
            customDosage = "",
            cost = 0.0,
            cycleDays = 30,
            nextRefillDate = 0L,
            branchId = "BRANCH_TEST",
            originatingUserUid = "USER_TEST"
        )

        assertFalse(dao.executeRemoteCustomerMedicationIngestionTransaction(incoming))
        assertTrue(dao.getAllCustomerMedications().first().isEmpty())
    }
}
