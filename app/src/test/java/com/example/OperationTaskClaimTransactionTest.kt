package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.OperationTask
import com.example.data.PharmacyDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OperationTaskClaimTransactionTest {

    private lateinit var database: PharmacyDatabase
    private lateinit var dao: com.example.data.PharmacyDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = database.pharmacyDao()
        PharmacyDatabase.setTestInstance(database)
    }

    @After
    fun tearDown() {
        PharmacyDatabase.setTestInstance(null)
        database.close()
    }

    @Test
    fun claimIsAtomicAndWritesTaskOutbox() = runBlocking {
        val branchId = "BRANCH_LAGOS_MAIN"
        val task = OperationTask(
            title = "Cycle count: Paracetamol",
            description = "Verify physical shelf quantity.",
            urgency = "High",
            category = "Clinical Intelligence",
            branchId = branchId,
            originatingUserUid = "CREATOR_UID",
            assignedToName = "Legacy display-name-only assignee",
            taskGlobalId = "TASK-GLOBAL-CLAIM-001"
        )
        val taskId = dao.insertOperationTask(task).toInt()

        assertTrue(
            dao.claimOperationTaskIfUnassignedAndOutbox(
                taskId = taskId,
                branchId = branchId,
                assigneeName = "Pharmacist One",
                assigneeUid = "PHARMACIST_UID_1"
            )
        )
        assertFalse(
            "A second device must not claim an already assigned task",
            dao.claimOperationTaskIfUnassignedAndOutbox(
                taskId = taskId,
                branchId = branchId,
                assigneeName = "Pharmacist Two",
                assigneeUid = "PHARMACIST_UID_2"
            )
        )

        val saved = dao.getOperationTaskById(taskId)!!
        assertEquals("Pharmacist One", saved.assignedToName)
        assertEquals("PHARMACIST_UID_1", saved.assignedToUid)

        val outbox = dao.getPendingOutboxRecords().single {
            it.entityType == "TASK" && it.entityId == taskId.toString()
        }
        assertEquals(branchId, outbox.branchId)
        assertEquals("CREATOR_UID", outbox.originatingUserUid)
        val payload = JSONObject(outbox.payloadJson)
        assertEquals("PHARMACIST_UID_1", payload.getString("assignedToUid"))
        assertEquals("TASK-GLOBAL-CLAIM-001", payload.getString("taskGlobalId"))
    }

    @Test
    fun claimRejectsCrossBranchAndLegacyUnresolvedTasks() = runBlocking {
        val taskId = dao.insertOperationTask(
            OperationTask(
                title = "Legacy unresolved task",
                description = "Requires manual migration review.",
                urgency = "High",
                category = "Clinical Intelligence",
                branchId = "BRANCH_LAGOS_MAIN",
                originatingUserUid = "CREATOR_UID",
                taskType = "LEGACY_UNRESOLVED",
                taskGlobalId = "TASK-GLOBAL-LEGACY-001"
            )
        ).toInt()

        assertFalse(
            dao.claimOperationTaskIfUnassignedAndOutbox(
                taskId = taskId,
                branchId = "BRANCH_ABUJA_MAIN",
                assigneeName = "Pharmacist",
                assigneeUid = "PHARMACIST_UID"
            )
        )
        assertFalse(
            dao.claimOperationTaskIfUnassignedAndOutbox(
                taskId = taskId,
                branchId = "BRANCH_LAGOS_MAIN",
                assigneeName = "Pharmacist",
                assigneeUid = "PHARMACIST_UID"
            )
        )
        assertTrue(dao.getPendingOutboxRecords().none { it.entityType == "TASK" })
    }
}
