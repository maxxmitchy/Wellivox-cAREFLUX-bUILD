package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.DispenseActivity
import com.example.data.DispenseSession
import com.example.data.DispenseWorkspaceMapper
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
class DispenseSessionClaimLifecycleTest {

    private lateinit var database: PharmacyDatabase

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = PharmacyDatabase.getDatabase(context)
        withContext(Dispatchers.IO) { database.clearAllTables() }
    }

    @After
    fun tearDown() = runBlocking {
        withContext(Dispatchers.IO) { database.clearAllTables() }
    }

    private fun session() = DispenseSession(
        globalId = "session-claim-1",
        branchId = "branch-a",
        createdByUid = "creator-a",
        createdByName = "Creator A",
        createdAt = 1_000L,
        updatedAt = 1_000L,
        lastActivityAt = 1_000L,
        version = 1L,
        clientTransactionId = "session-create-tx",
        originatingUserUid = "creator-a"
    )

    private fun outbox(entityType: String, entityId: String, tx: String, uid: String) =
        SyncOutboxRecord(
            branchId = "branch-a",
            entityType = entityType,
            entityId = entityId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = tx,
            originatingUserUid = uid
        )

    private fun activity(eventType: String, uid: String, tx: String) = DispenseActivity(
        globalId = "activity-$tx",
        sessionId = "session-claim-1",
        branchId = "branch-a",
        actorUid = uid,
        actorName = uid,
        eventType = eventType,
        createdAt = 0L,
        clientTransactionId = tx,
        originatingUserUid = uid
    )

    @Test
    fun claim_is_atomic_and_records_activity_and_outboxes() = runBlocking {
        val dao = database.pharmacyDao()
        dao.createDispenseSessionWithOutbox(
            session(),
            outbox("DISPENSE_SESSION", "session-claim-1", "create-tx", "creator-a")
        )

        val claimed = dao.claimDispenseSessionWithOutboxes(
            sessionId = "session-claim-1",
            branchId = "branch-a",
            actorUid = "pharmacist-b",
            actorName = "Pharmacist B",
            sessionOutbox = outbox("DISPENSE_SESSION", "session-claim-1", "claim-tx", "pharmacist-b"),
            activity = activity("SESSION_CLAIMED", "pharmacist-b", "claim-activity-tx"),
            activityOutbox = outbox("DISPENSE_ACTIVITY", "activity-claim-activity-tx", "claim-activity-outbox-tx", "pharmacist-b")
        )

        assertEquals("pharmacist-b", claimed.claimedByUid)
        assertEquals("Pharmacist B", claimed.claimedByName)
        assertEquals(2L, claimed.version)

        val persisted = dao.getDispenseSession("session-claim-1")!!
        assertEquals("pharmacist-b", persisted.claimedByUid)

        val activities = dao.observeDispenseActivities("session-claim-1").first()
        assertEquals(1, activities.size)
        assertEquals("SESSION_CLAIMED", activities.single().eventType)

        val sessionOutbox = dao.getOutboxRecordByClientTxId("claim-tx")
        assertNotNull(sessionOutbox)
        assertEquals("pharmacist-b", DispenseWorkspaceMapper.sessionFromMap(
            org.json.JSONObject(sessionOutbox!!.payloadJson).toMap()
        )?.claimedByUid)
        assertNotNull(dao.getOutboxRecordByClientTxId("claim-activity-outbox-tx"))
    }

    @Test
    fun second_pharmacist_cannot_take_existing_claim() = runBlocking {
        val dao = database.pharmacyDao()
        dao.createDispenseSessionWithOutbox(
            session(),
            outbox("DISPENSE_SESSION", "session-claim-1", "create-tx", "creator-a")
        )
        dao.claimDispenseSessionWithOutboxes(
            "session-claim-1", "branch-a", "pharmacist-b", "Pharmacist B",
            outbox("DISPENSE_SESSION", "session-claim-1", "claim-tx", "pharmacist-b"),
            activity("SESSION_CLAIMED", "pharmacist-b", "claim-activity-tx"),
            outbox("DISPENSE_ACTIVITY", "activity-claim-activity-tx", "claim-activity-outbox-tx", "pharmacist-b")
        )

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                dao.claimDispenseSessionWithOutboxes(
                    "session-claim-1", "branch-a", "pharmacist-c", "Pharmacist C",
                    outbox("DISPENSE_SESSION", "session-claim-1", "claim-c-tx", "pharmacist-c"),
                    activity("SESSION_CLAIMED", "pharmacist-c", "claim-c-activity-tx"),
                    outbox("DISPENSE_ACTIVITY", "activity-claim-c-activity-tx", "claim-c-activity-outbox-tx", "pharmacist-c")
                )
            }
        }

        assertEquals("pharmacist-b", dao.getDispenseSession("session-claim-1")!!.claimedByUid)
        assertEquals(2L, dao.getDispenseSession("session-claim-1")!!.version)
    }

    @Test
    fun claimant_can_release_and_manager_can_release_other_claim() = runBlocking {
        val dao = database.pharmacyDao()
        dao.createDispenseSessionWithOutbox(
            session(),
            outbox("DISPENSE_SESSION", "session-claim-1", "create-tx", "creator-a")
        )
        dao.claimDispenseSessionWithOutboxes(
            "session-claim-1", "branch-a", "pharmacist-b", "Pharmacist B",
            outbox("DISPENSE_SESSION", "session-claim-1", "claim-tx", "pharmacist-b"),
            activity("SESSION_CLAIMED", "pharmacist-b", "claim-activity-tx"),
            outbox("DISPENSE_ACTIVITY", "activity-claim-activity-tx", "claim-activity-outbox-tx", "pharmacist-b")
        )

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                dao.releaseDispenseSessionWithOutboxes(
                    "session-claim-1", "branch-a", "pharmacist-c", false,
                    outbox("DISPENSE_SESSION", "session-claim-1", "release-c-tx", "pharmacist-c"),
                    activity("SESSION_RELEASED", "pharmacist-c", "release-c-activity-tx"),
                    outbox("DISPENSE_ACTIVITY", "activity-release-c-activity-tx", "release-c-outbox-tx", "pharmacist-c")
                )
            }
        }

        val released = dao.releaseDispenseSessionWithOutboxes(
            "session-claim-1", "branch-a", "pharmacist-b", false,
            outbox("DISPENSE_SESSION", "session-claim-1", "release-b-tx", "pharmacist-b"),
            activity("SESSION_RELEASED", "pharmacist-b", "release-b-activity-tx"),
            outbox("DISPENSE_ACTIVITY", "activity-release-b-activity-tx", "release-b-outbox-tx", "pharmacist-b")
        )
        assertNull(released.claimedByUid)
        assertEquals(3L, released.version)

        dao.claimDispenseSessionWithOutboxes(
            "session-claim-1", "branch-a", "pharmacist-b", "Pharmacist B",
            outbox("DISPENSE_SESSION", "session-claim-1", "claim-2-tx", "pharmacist-b"),
            activity("SESSION_CLAIMED", "pharmacist-b", "claim-2-activity-tx"),
            outbox("DISPENSE_ACTIVITY", "activity-claim-2-activity-tx", "claim-2-activity-outbox-tx", "pharmacist-b")
        )

        val managerReleased = dao.releaseDispenseSessionWithOutboxes(
            "session-claim-1", "branch-a", "manager-a", true,
            outbox("DISPENSE_SESSION", "session-claim-1", "release-manager-tx", "manager-a"),
            activity("SESSION_RELEASED", "manager-a", "release-manager-activity-tx"),
            outbox("DISPENSE_ACTIVITY", "activity-release-manager-activity-tx", "release-manager-outbox-tx", "manager-a")
        )
        assertNull(managerReleased.claimedByUid)
        assertEquals(5L, managerReleased.version)
    }
}
