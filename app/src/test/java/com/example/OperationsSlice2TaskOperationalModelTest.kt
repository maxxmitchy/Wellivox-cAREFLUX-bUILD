package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.OperationTask
import com.example.data.PharmacyDatabase
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.OperationTaskState
import com.example.ui.components.operations.TaskStatusType
import com.example.ui.components.operations.isOverdue
import com.example.ui.components.operations.isResolved
import com.example.ui.components.operations.requiresApproval
import com.example.ui.components.operations.requiresVerification
import com.example.ui.components.operations.resolveEffectiveState
import com.example.ui.components.operations.resolveOperationalStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OperationsSlice2TaskOperationalModelTest {

    private lateinit var database: PharmacyDatabase
    private lateinit var viewModel: PharmacyViewModel
    private lateinit var application: Application

    @Before
    fun setup() {
        application = ApplicationProvider.getApplicationContext()
        val prefs = application.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_branch_id", "MAIN_BRANCH")
            .putString("cached_uid", "TEST_USER_UID")
            .commit()

        database = PharmacyDatabase.getDatabase(application)
        runBlocking {
            val dao = database.pharmacyDao()
            dao.getAllOperationTasks().first().forEach { dao.deleteOperationTask(it) }
        }
        viewModel = PharmacyViewModel(application)
    }

    @After
    fun tearDown() {
        runBlocking {
            val dao = database.pharmacyDao()
            dao.getAllOperationTasks().first().forEach { dao.deleteOperationTask(it) }
        }
    }

    @Test
    fun testResolveEffectiveState_unassigned() {
        val task = OperationTask(
            id = 1,
            title = "Unassigned Task",
            description = "Test Description",
            urgency = "Normal",
            category = "General",
            branchId = "MAIN_BRANCH",
            assignedToName = null,
            assignedToUid = null
        )
        assertEquals(OperationTaskState.UNASSIGNED, task.resolveEffectiveState())
        assertFalse(task.isResolved())
        assertFalse(task.isOverdue())
    }

    @Test
    fun testResolveEffectiveState_assigned() {
        val task = OperationTask(
            id = 2,
            title = "Assigned Task",
            description = "Test Description",
            urgency = "Normal",
            category = "General",
            branchId = "MAIN_BRANCH",
            assignedToName = "John Pharmacist",
            assignedToUid = "john_uid_123"
        )
        assertEquals(OperationTaskState.ASSIGNED, task.resolveEffectiveState())
        assertFalse(task.isResolved())
    }

    @Test
    fun testResolveEffectiveState_overdue() {
        val pastDue = System.currentTimeMillis() - 60000L
        val task = OperationTask(
            id = 3,
            title = "Overdue Task",
            description = "Test Description",
            urgency = "Normal",
            category = "General",
            branchId = "MAIN_BRANCH",
            assignedToName = "John Pharmacist",
            assignedToUid = "john_uid_123",
            dueTimestamp = pastDue
        )
        assertTrue(task.isOverdue())
        assertEquals(OperationTaskState.OVERDUE, task.resolveEffectiveState())
        assertEquals(TaskStatusType.OVERDUE, task.resolveOperationalStatus())
    }

    @Test
    fun testResolveEffectiveState_completedPendingApproval() {
        val task = OperationTask(
            id = 4,
            title = "Controlled Drug Audit",
            description = "Audit task",
            urgency = "High",
            category = "Audits",
            taskType = "CONTROLLED_DRUG_AUDIT",
            branchId = "MAIN_BRANCH",
            isCompleted = true,
            verifiedBy = "Staff Member",
            verifiedAt = System.currentTimeMillis(),
            isApproved = false,
            approvedBy = null
        )
        assertTrue(task.requiresApproval)
        assertFalse(task.isResolved())
        assertEquals(OperationTaskState.COMPLETED_PENDING_APPROVAL, task.resolveEffectiveState())
        assertEquals(TaskStatusType.AWAITING_APPROVAL, task.resolveOperationalStatus())
    }

    @Test
    fun testResolveEffectiveState_resolvedAfterApproval() {
        val task = OperationTask(
            id = 5,
            title = "Controlled Drug Audit",
            description = "Audit task",
            urgency = "High",
            category = "Audits",
            taskType = "CONTROLLED_DRUG_AUDIT",
            branchId = "MAIN_BRANCH",
            isCompleted = true,
            verifiedBy = "Staff Member",
            verifiedAt = System.currentTimeMillis() - 5000L,
            isApproved = true,
            approvedBy = "Manager Jane",
            approvedAt = System.currentTimeMillis(),
            approvalNotes = "Verified counts match."
        )
        assertTrue(task.isResolved())
        assertEquals(OperationTaskState.RESOLVED, task.resolveEffectiveState())
        assertEquals(TaskStatusType.RESOLVED, task.resolveOperationalStatus())
    }

    @Test
    fun testResolveEffectiveState_generalTaskResolved() {
        val task = OperationTask(
            id = 6,
            title = "Clean Dispense Bench",
            description = "Standard cleanup",
            urgency = "Normal",
            category = "General",
            taskType = "GENERAL",
            branchId = "MAIN_BRANCH",
            isCompleted = true
        )
        assertFalse(task.requiresApproval)
        assertFalse(task.requiresVerification)
        assertTrue(task.isResolved())
        assertEquals(OperationTaskState.RESOLVED, task.resolveEffectiveState())
    }

    @Test
    fun testResolveEffectiveState_legacyUnresolved() {
        val task = OperationTask(
            id = 7,
            title = "Legacy Discrepancy",
            description = "Legacy task",
            urgency = "High",
            category = "Exceptions",
            taskType = "LEGACY_UNRESOLVED",
            branchId = "MAIN_BRANCH",
            isCompleted = true
        )
        assertFalse(task.isResolved())
        assertEquals(OperationTaskState.LEGACY_UNRESOLVED, task.resolveEffectiveState())
        assertEquals(TaskStatusType.BLOCKED, task.resolveOperationalStatus())
    }

    private suspend fun waitUntilTaskUpdated(taskId: Int, predicate: (OperationTask?) -> Boolean): OperationTask? {
        for (i in 0 until 50) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            val task = database.pharmacyDao().getOperationTaskById(taskId)
            if (predicate(task)) {
                return task
            }
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        return database.pharmacyDao().getOperationTaskById(taskId)
    }

    @Test
    fun testUnclaimOperationTask() = runBlocking {
        val task = OperationTask(
            id = 8,
            title = "Claimed Task",
            description = "Task to be released",
            urgency = "Normal",
            category = "General",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            assignedToName = "John Pharmacist",
            assignedToUid = "john_uid_123"
        )
        database.pharmacyDao().insertOperationTask(task)

        viewModel.unclaimOperationTask(task)

        val updated = waitUntilTaskUpdated(8) { it?.assignedToName == null }
        assertNotNull(updated)
        assertNull(updated?.assignedToName)
        assertNull(updated?.assignedToUid)
        assertEquals(OperationTaskState.UNASSIGNED, updated?.resolveEffectiveState())
    }

    @Test
    fun testReassignOperationTask() = runBlocking {
        val task = OperationTask(
            id = 9,
            title = "Reassignable Task",
            description = "Task to be reassigned",
            urgency = "Normal",
            category = "General",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            assignedToName = "John Pharmacist",
            assignedToUid = "john_uid_123"
        )
        database.pharmacyDao().insertOperationTask(task)

        viewModel.reassignOperationTask(task, "Alice Lead", "alice_lead_456")

        val updated = waitUntilTaskUpdated(9) { it?.assignedToName == "Alice Lead" }
        assertNotNull(updated)
        assertEquals("Alice Lead", updated?.assignedToName)
        assertEquals("alice_lead_456", updated?.assignedToUid)
        assertEquals(OperationTaskState.ASSIGNED, updated?.resolveEffectiveState())
    }

    @Test
    fun testRejectOperationTaskApproval() = runBlocking {
        val task = OperationTask(
            id = 10,
            title = "Pending Approval Task",
            description = "Task needing rework",
            urgency = "High",
            category = "Audits",
            taskType = "CONTROLLED_DRUG_AUDIT",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            isCompleted = true,
            verifiedBy = "Staff Member",
            verifiedAt = System.currentTimeMillis()
        )
        database.pharmacyDao().insertOperationTask(task)

        viewModel.rejectOperationTaskApproval(task, "Count discrepancies in physical safe.")

        val updated = waitUntilTaskUpdated(10) { it?.approvalNotes?.contains("Count discrepancies") == true }
        assertNotNull(updated)
        assertFalse(updated!!.isApproved)
        assertFalse(updated.isCompleted)
        assertTrue(updated.approvalNotes?.contains("Count discrepancies") == true)
        assertFalse(updated.isResolved())
    }
}
