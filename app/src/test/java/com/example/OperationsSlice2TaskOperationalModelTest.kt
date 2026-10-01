package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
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
            .putString("cached_role", "Branch Manager")
            .putString("cached_name", "Test Branch Manager")
            .putString("current_pharmacist_branch_id", "MAIN_BRANCH")
            .putString("current_pharmacist_role", "Branch Manager")
            .putString("current_pharmacist_name", "Test Branch Manager")
            .commit()

        database = PharmacyDatabase.getDatabase(application)
        runBlocking {
            val dao = database.pharmacyDao()
            val existingUser = dao.getUserByGlobalId("TEST_USER_UID")
            val localUserId = existingUser?.id ?: dao.insertUser(
                User(
                    globalId = "TEST_USER_UID",
                    fullName = "Test Branch Manager",
                    phoneNumber = "08000000000",
                    role = "BRANCH_MANAGER",
                    isActive = true
                )
            ).toInt()
            dao.insertUserBranchAccess(
                UserBranchAccess(
                    userId = localUserId,
                    branchId = "MAIN_BRANCH",
                    isPrimary = true
                )
            )
        }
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
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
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

    private suspend fun waitUntilOutboxRecord(predicate: (List<com.example.data.sync.SyncOutboxRecord>) -> Boolean): List<com.example.data.sync.SyncOutboxRecord> {
        for (i in 0 until 50) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            val records = database.pharmacyDao().getPendingOutboxRecords(0L)
            if (predicate(records)) {
                return records
            }
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        return database.pharmacyDao().getPendingOutboxRecords(0L)
    }

    @Test
    fun testEscalateOverdueTasks_missingBranchFailsClosed() = runBlocking {
        // Set up overdue task for MAIN_BRANCH
        val task = OperationTask(
            id = 11,
            title = "Overdue Low Urgency Task",
            description = "Should not escalate when branch context is missing",
            urgency = "Low",
            category = "General",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            dueTimestamp = 1000L,
            isCompleted = false
        )
        database.pharmacyDao().insertOperationTask(task)

        // Clear cached branch id to simulate missing/unknown branch context
        val prefs = application.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
        prefs.edit().putString("cached_branch_id", "").commit()
        val unisolatedViewModel = PharmacyViewModel(application)
        assertTrue(unisolatedViewModel.getActiveBranchId().isBlank())

        // Attempt escalation with currentTime > dueTimestamp
        unisolatedViewModel.escalateOverdueTasks(currentTimeMillis = 5000L)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        kotlinx.coroutines.delay(100)

        // Verify task was NOT escalated because missing branch fails closed
        val taskAfterMissingBranch = database.pharmacyDao().getOperationTaskById(11)
        assertNotNull(taskAfterMissingBranch)
        assertEquals("Low", taskAfterMissingBranch?.urgency)

        // Now restore branch context and verify branch-isolated escalation succeeds
        prefs.edit().putString("cached_branch_id", "MAIN_BRANCH").commit()
        val isolatedViewModel = PharmacyViewModel(application)
        assertEquals("MAIN_BRANCH", isolatedViewModel.getActiveBranchId())

        isolatedViewModel.escalateOverdueTasks(currentTimeMillis = 5000L)
        val escalated = waitUntilTaskUpdated(11) { it?.urgency == "High" }
        assertNotNull(escalated)
        assertEquals("High", escalated?.urgency)
    }

    @Test
    fun testOutboxAuthority_rejectUnclaimReassignPersistOutbox() = runBlocking {
        val task = OperationTask(
            id = 12,
            title = "Audited Task",
            description = "For outbox authority verification",
            urgency = "High",
            category = "Audits",
            taskType = "CONTROLLED_DRUG_AUDIT",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            assignedToName = "John Staff",
            assignedToUid = "john_123",
            isCompleted = true,
            verifiedBy = "Staff",
            verifiedAt = 1000L
        )
        database.pharmacyDao().insertOperationTask(task)

        // 1. Reject approval -> persists locally and queues outbox mutation
        viewModel.rejectOperationTaskApproval(task, "Rework required")
        val rejected = waitUntilTaskUpdated(12) { it?.approvalNotes?.contains("Rework required") == true }
        assertNotNull(rejected)
        assertFalse(rejected!!.isApproved)
        assertFalse(rejected.isCompleted)

        val outboxAfterReject = waitUntilOutboxRecord { records ->
            records.any { it.entityType == "TASK" && it.entityId == "12" && it.payloadJson.contains("Rework required") }
        }
        assertTrue(outboxAfterReject.any { it.entityType == "TASK" && it.entityId == "12" && it.branchId == "MAIN_BRANCH" && it.originatingUserUid == "TEST_USER_UID" })

        // Clear outbox records before next action
        database.pharmacyDao().getPendingOutboxRecords(0L).forEach { database.pharmacyDao().deleteOutboxRecordById(it.id) }

        // 2. Unclaim -> persists locally and queues outbox mutation
        viewModel.unclaimOperationTask(rejected)
        val unclaimed = waitUntilTaskUpdated(12) { it?.assignedToName == null }
        assertNotNull(unclaimed)
        assertNull(unclaimed?.assignedToName)

        val outboxAfterUnclaim = waitUntilOutboxRecord { records ->
            records.any { it.entityType == "TASK" && it.entityId == "12" && it.payloadJson.contains("\"assignedToName\":\"\"") }
        }
        assertTrue(outboxAfterUnclaim.any { it.entityType == "TASK" && it.entityId == "12" && it.branchId == "MAIN_BRANCH" })

        // Clear outbox records before next action
        database.pharmacyDao().getPendingOutboxRecords(0L).forEach { database.pharmacyDao().deleteOutboxRecordById(it.id) }

        // 3. Reassign -> persists locally and queues outbox mutation
        viewModel.reassignOperationTask(unclaimed!!, "Dr. Smith", "smith_789")
        val reassigned = waitUntilTaskUpdated(12) { it?.assignedToName == "Dr. Smith" }
        assertNotNull(reassigned)
        assertEquals("Dr. Smith", reassigned?.assignedToName)
        assertEquals("smith_789", reassigned?.assignedToUid)

        val outboxAfterReassign = waitUntilOutboxRecord { records ->
            records.any { it.entityType == "TASK" && it.entityId == "12" && it.payloadJson.contains("Dr. Smith") }
        }
        assertTrue(outboxAfterReassign.any { it.entityType == "TASK" && it.entityId == "12" && it.branchId == "MAIN_BRANCH" })
    }

    @Test
    fun testApproveOperationTask_cannotBypassRequiredVerification() = runBlocking {
        // Task requiring verification (EXPIRY_AUDIT), but NOT verified yet
        val unverifiedTask = OperationTask(
            id = 13,
            title = "Expiry Audit Task",
            description = "Audit task requiring verification",
            urgency = "High",
            category = "Audits",
            taskType = "EXPIRY_AUDIT",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            isCompleted = false,
            verifiedBy = null,
            verifiedAt = null
        )
        database.pharmacyDao().insertOperationTask(unverifiedTask)
        assertTrue(unverifiedTask.requiresVerification)

        var approvalSuccess: Boolean? = null
        var approvalMsg: String? = null
        viewModel.approveOperationTask(unverifiedTask, "Attempt unverified approval") { success, msg ->
            approvalSuccess = success
            approvalMsg = msg
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        kotlinx.coroutines.delay(100)

        // Approval must fail closed and return safely
        assertEquals(false, approvalSuccess)
        assertTrue(approvalMsg?.contains("verification") == true)

        val taskInDb = database.pharmacyDao().getOperationTaskById(13)
        assertNotNull(taskInDb)
        assertFalse(taskInDb!!.isApproved)
        assertFalse(taskInDb.isCompleted)
        assertFalse(taskInDb.isResolved())

        // Now satisfy verification
        val verifiedTask = taskInDb.copy(
            isCompleted = true,
            verifiedBy = "Staff Pharmacist",
            verifiedAt = 2000L
        )
        database.pharmacyDao().updateOperationTask(verifiedTask)

        var verifiedApprovalSuccess: Boolean? = null
        viewModel.approveOperationTask(verifiedTask, "Proper manager sign-off") { success, _ ->
            verifiedApprovalSuccess = success
        }
        val approvedTask = waitUntilTaskUpdated(13) { it?.isApproved == true }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertNotNull(approvedTask)
        assertTrue(approvedTask!!.isApproved)
        assertTrue(approvedTask.isCompleted)
        assertTrue(!approvedTask.approvedBy.isNullOrBlank())
        assertTrue(approvedTask.isResolved())
        assertEquals(OperationTaskState.RESOLVED, approvedTask.resolveEffectiveState())
        assertEquals(true, verifiedApprovalSuccess)
    }

    @Test
    fun testToggleOperationTask_cannotBypassVerificationOrLegacy() = runBlocking {
        // 1. Task requiring verification: cannot toggle complete without verification
        val verificationTask = OperationTask(
            id = 14,
            title = "Expiry Audit",
            description = "Requires verification",
            urgency = "High",
            category = "Audits",
            taskType = "EXPIRY_AUDIT",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            isCompleted = false,
            verifiedBy = null,
            verifiedAt = null
        )
        database.pharmacyDao().insertOperationTask(verificationTask)
        viewModel.toggleOperationTask(verificationTask)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        kotlinx.coroutines.delay(100)

        val task1AfterToggle = database.pharmacyDao().getOperationTaskById(14)
        assertFalse("Unverified task must not be marked complete via toggle", task1AfterToggle!!.isCompleted)

        // 2. Legacy unresolved task: cannot toggle complete
        val legacyTask = OperationTask(
            id = 15,
            title = "Legacy Unresolved Item",
            description = "Missing metadata",
            urgency = "High",
            category = "Exceptions",
            taskType = "LEGACY_UNRESOLVED",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            isCompleted = false
        )
        database.pharmacyDao().insertOperationTask(legacyTask)
        viewModel.toggleOperationTask(legacyTask)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        kotlinx.coroutines.delay(100)

        val task2AfterToggle = database.pharmacyDao().getOperationTaskById(15)
        assertFalse("Legacy unresolved task must not be marked complete via toggle", task2AfterToggle!!.isCompleted)

        // 3. General task: toggling completes and un-toggling clears approval
        val generalTask = OperationTask(
            id = 16,
            title = "General Task",
            description = "Normal task",
            urgency = "Normal",
            category = "General",
            taskType = "GENERAL",
            branchId = "MAIN_BRANCH",
            originatingUserUid = "TEST_USER_UID",
            isCompleted = false
        )
        database.pharmacyDao().insertOperationTask(generalTask)
        viewModel.toggleOperationTask(generalTask)
        val task3Completed = waitUntilTaskUpdated(16) { it?.isCompleted == true }
        assertNotNull(task3Completed)
        assertTrue(task3Completed!!.isCompleted)
        assertTrue(task3Completed.isResolved())

        // Toggle back to incomplete
        viewModel.toggleOperationTask(task3Completed)
        val task3Reopened = waitUntilTaskUpdated(16) { !it!!.isCompleted }
        assertNotNull(task3Reopened)
        assertFalse(task3Reopened!!.isCompleted)
        assertFalse(task3Reopened.isApproved)
    }

    @Test
    fun testStateConsistency_overdueCannotBecomeResolvedMerelyByIsCompleted() {
        val deterministicTime = 100000L
        val overdueDueTime = 50000L

        // Task requiring verification (EXPIRY_AUDIT): isCompleted is manually true, but verification/approval missing
        val task = OperationTask(
            id = 17,
            title = "Overdue Expiry Audit Task",
            description = "Test description",
            urgency = "High",
            category = "Audits",
            taskType = "EXPIRY_AUDIT",
            branchId = "MAIN_BRANCH",
            dueTimestamp = overdueDueTime,
            isCompleted = true, // manipulated
            isApproved = false,
            approvedBy = null,
            approvedAt = null,
            verifiedBy = null,
            verifiedAt = null
        )

        assertFalse("Task must not be resolved without satisfying requirements", task.isResolved())
        assertTrue("Task is past deadline and not resolved, so it must be overdue", task.isOverdue(deterministicTime))
        assertEquals(OperationTaskState.OVERDUE, task.resolveEffectiveState(deterministicTime))
        assertEquals(TaskStatusType.OVERDUE, task.resolveOperationalStatus(deterministicTime))
    }

    @Test
    fun testStateConsistency_legacyUnresolvedNeverResolves() {
        val deterministicTime = 100000L
        val legacy = OperationTask(
            id = 18,
            title = "Legacy Item",
            description = "Test",
            urgency = "High",
            category = "Exceptions",
            taskType = "LEGACY_UNRESOLVED",
            branchId = "MAIN_BRANCH",
            isCompleted = true,
            isApproved = true,
            approvedBy = "Manager",
            approvedAt = deterministicTime,
            verifiedBy = "Staff",
            verifiedAt = deterministicTime
        )

        assertFalse("LEGACY_UNRESOLVED must NEVER be resolved", legacy.isResolved())
        assertEquals(OperationTaskState.LEGACY_UNRESOLVED, legacy.resolveEffectiveState(deterministicTime))
        assertEquals(TaskStatusType.BLOCKED, legacy.resolveOperationalStatus(deterministicTime))
    }
}
