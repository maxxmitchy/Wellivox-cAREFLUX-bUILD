package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.DispenseActivity
import com.example.data.DispenseItem
import com.example.data.DispenseSession
import com.example.data.PharmacyDatabase
import com.example.data.sync.SyncOutboxRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class DispenseWorkspaceSharedStateTest {

    private lateinit var database: PharmacyDatabase

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = PharmacyDatabase.getDatabase(context)
        withContext(Dispatchers.IO) {
            database.clearAllTables()
        }
    }

    @After
    fun tearDown() = runBlocking {
        withContext(Dispatchers.IO) {
            database.clearAllTables()
        }
    }

    private fun session(
        branchId: String = "branch-a",
        version: Long = 1L,
        globalId: String = "session-1"
    ) = DispenseSession(
        globalId = globalId,
        branchId = branchId,
        createdByUid = "pharmacist-a",
        createdByName = "Pharmacist A",
        createdAt = 1_000L,
        updatedAt = 1_000L + version,
        lastActivityAt = 1_000L + version,
        version = version,
        clientTransactionId = "session-tx-$globalId",
        originatingUserUid = "pharmacist-a"
    )

    private fun item(
        sessionId: String = "session-1",
        branchId: String = "branch-a",
        version: Long = 1L,
        globalId: String = "item-1",
        quantity: Int = 2
    ) = DispenseItem(
        globalId = globalId,
        sessionId = sessionId,
        branchId = branchId,
        inventoryItemGlobalId = "inventory-1",
        inventoryItemId = 101,
        productNameSnapshot = "Metformin",
        dosageSnapshot = "500mg",
        unitFormSnapshot = "Tablet",
        quantity = quantity,
        addedByUid = "pharmacist-a",
        addedByName = "Pharmacist A",
        createdAt = 1_000L,
        updatedAt = 1_000L + version,
        version = version,
        clientTransactionId = "item-tx-$globalId",
        originatingUserUid = "pharmacist-a"
    )

    private fun activity(
        sessionId: String = "session-1",
        branchId: String = "branch-a",
        globalId: String = "activity-1"
    ) = DispenseActivity(
        globalId = globalId,
        sessionId = sessionId,
        branchId = branchId,
        actorUid = "pharmacist-a",
        actorName = "Pharmacist A",
        eventType = "ITEM_ADDED",
        inventoryItemGlobalId = "inventory-1",
        quantity = 2,
        createdAt = 2_000L,
        clientTransactionId = "activity-tx-$globalId",
        originatingUserUid = "pharmacist-a"
    )

    private fun outbox(entityType: String, entityId: String) =
        SyncOutboxRecord(
            branchId = "branch-a",
            entityType = entityType,
            entityId = entityId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = "outbox-$entityType-$entityId",
            originatingUserUid = "pharmacist-a"
        )

    @Test
    fun remote_session_is_inserted_then_stale_snapshot_is_ignored() = runBlocking {
        val dao = database.pharmacyDao()

        assertTrue(dao.executeRemoteDispenseSessionIngestionTransaction(session(version = 1)))
        assertFalse(
            dao.executeRemoteDispenseSessionIngestionTransaction(
                session(version = 1).copy(customerNameSnapshot = "Stale")
            )
        )

        val persisted = dao.getDispenseSession("session-1")
        assertNotNull(persisted)
        assertEquals(1L, persisted!!.version)
        assertEquals("", persisted.customerNameSnapshot)
    }

    @Test
    fun newer_remote_session_version_replaces_older_snapshot() = runBlocking {
        val dao = database.pharmacyDao()

        assertTrue(dao.executeRemoteDispenseSessionIngestionTransaction(session(version = 1)))
        assertTrue(
            dao.executeRemoteDispenseSessionIngestionTransaction(
                session(version = 2).copy(customerNameSnapshot = "Customer B")
            )
        )

        val persisted = dao.getDispenseSession("session-1")
        assertNotNull(persisted)
        assertEquals(2L, persisted!!.version)
        assertEquals("Customer B", persisted.customerNameSnapshot)
    }

    @Test
    fun actionable_local_session_outbox_blocks_remote_overwrite() = runBlocking {
        val dao = database.pharmacyDao()

        assertTrue(dao.executeRemoteDispenseSessionIngestionTransaction(session(version = 1)))
        dao.insertOutboxRecord(outbox("DISPENSE_SESSION", "session-1"))

        assertFalse(
            dao.executeRemoteDispenseSessionIngestionTransaction(
                session(version = 2).copy(customerNameSnapshot = "Must Not Win")
            )
        )

        val persisted = dao.getDispenseSession("session-1")
        assertNotNull(persisted)
        assertEquals(1L, persisted!!.version)
        assertEquals("", persisted.customerNameSnapshot)
    }

    @Test
    fun remote_item_requires_same_branch_session_and_ignores_stale_version() = runBlocking {
        val dao = database.pharmacyDao()

        assertTrue(dao.executeRemoteDispenseSessionIngestionTransaction(session(branchId = "branch-a")))

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                dao.executeRemoteDispenseItemIngestionTransaction(
                    item(branchId = "branch-b")
                )
            }
        }

        assertTrue(
            dao.executeRemoteDispenseItemIngestionTransaction(
                item(version = 1, quantity = 2)
            )
        )
        assertFalse(
            dao.executeRemoteDispenseItemIngestionTransaction(
                item(version = 1, quantity = 99)
            )
        )

        val persisted = dao.getDispenseItem("item-1")
        assertNotNull(persisted)
        assertEquals(2, persisted!!.quantity)
        assertEquals(1L, persisted.version)
    }

    @Test
    fun actionable_local_item_outbox_blocks_remote_overwrite() = runBlocking {
        val dao = database.pharmacyDao()

        assertTrue(dao.executeRemoteDispenseSessionIngestionTransaction(session()))
        assertTrue(dao.executeRemoteDispenseItemIngestionTransaction(item(version = 1, quantity = 2)))
        dao.insertOutboxRecord(outbox("DISPENSE_ITEM", "item-1"))

        assertFalse(
            dao.executeRemoteDispenseItemIngestionTransaction(
                item(version = 2, quantity = 10)
            )
        )

        val persisted = dao.getDispenseItem("item-1")
        assertNotNull(persisted)
        assertEquals(2, persisted!!.quantity)
        assertEquals(1L, persisted.version)
    }

    @Test
    fun remote_activity_is_idempotent_when_firestore_replays_same_snapshot() = runBlocking {
        val dao = database.pharmacyDao()

        assertTrue(dao.executeRemoteDispenseSessionIngestionTransaction(session()))
        val first = activity()

        assertTrue(dao.executeRemoteDispenseActivityIngestionTransaction(first))
        assertFalse(
            dao.executeRemoteDispenseActivityIngestionTransaction(
                first.copy(quantity = 99)
            )
        )

        val activities = dao.observeDispenseActivities("session-1")
        val persisted = activities.first()
        assertEquals(1, persisted.size)
        assertEquals(2, persisted.single().quantity)
    }

    @Test
    fun remote_activity_rejects_cross_branch_session_lineage(): Unit = runBlocking {
        val dao = database.pharmacyDao()

        assertTrue(dao.executeRemoteDispenseSessionIngestionTransaction(session(branchId = "branch-a")))

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                dao.executeRemoteDispenseActivityIngestionTransaction(
                    activity(branchId = "branch-b")
                )
            }
        }
    }

    @Test
    fun remote_item_is_rejected_until_parent_session_exists() = runBlocking {
        val dao = database.pharmacyDao()

        assertFalse(
            dao.executeRemoteDispenseItemIngestionTransaction(item())
        )

        assertNull(dao.getDispenseItem("item-1"))
    }

    @Test
    fun remote_activity_is_rejected_until_parent_session_exists() = runBlocking {
        val dao = database.pharmacyDao()

        assertFalse(
            dao.executeRemoteDispenseActivityIngestionTransaction(activity())
        )
    }
}
