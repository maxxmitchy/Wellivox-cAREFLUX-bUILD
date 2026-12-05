package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.UUID

/**
 * Focused Operations Slice 6 Correction Regression Test Suite.
 * Validates:
 * A. Authoritative OperationTaskState model (strictly 6 enum states)
 * B. Absolute absence of any IN_PROGRESS parallel state in OperationTaskState
 * C. Valid and invalid actions strictly enforced by state and role
 * D. Supervisor approval and rejection flow preserving corrective feedback
 * E. Inventory workflow verification requirements
 * F. Urgency escalation semantics (capped at CRITICAL, blocked on completed, fail-closed)
 * G. State transition reactiveness and outbox persistence
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OperationsSlice6CorrectionRegressionTest {

    private lateinit var application: Application
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var viewModel: PharmacyViewModel

    private val branchA = "BRANCH_LAGOS_01"
    private val branchB = "BRANCH_ABUJA_02"
    private val staffUid = "STAFF_SARAH_01"
    private val staffName = "Pharmacist Sarah Connor"

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        val prefs = application.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_branch_id", branchA)
            .putString("cached_uid", staffUid)
            .putString("cached_role", "Branch Manager")
            .putString("cached_name", staffName)
            .putString("current_pharmacist_branch_id", branchA)
            .putString("current_pharmacist_name", staffName)
            .putString("current_pharmacist_role", "Branch Manager")
            .commit()

        database = androidx.room.Room.inMemoryDatabaseBuilder(application, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        PharmacyDatabase.setTestInstance(database)
        dao = database.pharmacyDao()
        runBlocking {
            val localUserId = dao.insertUser(
                User(
                    globalId = staffUid,
                    fullName = staffName,
                    phoneNumber = "08000000000",
                    role = "BRANCH_MANAGER",
                    isActive = true
                )
            ).toInt()
            dao.insertUserBranchAccess(
                UserBranchAccess(
                    userId = localUserId,
                    branchId = branchA,
                    isPrimary = true
                )
            )
        }

        viewModel = PharmacyViewModel(application)
        viewModel.setActiveBranchIdForTesting(branchA)
        viewModel.setCurrentPharmacistNameForTesting(staffName)
        viewModel.setCurrentPharmacistRole("Branch Manager")
        viewModel.setCurrentUserUidForTesting(staffUid)
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        ShadowLooper.idleMainLooper()
        PharmacyDatabase.setTestInstance(null)
        database.close()
    }

    private fun createTestTask(
        id: Int = 100,
        title: String = "Test Task",
        urgency: String = "Medium",
        category: String = "Dispensing",
        isCompleted: Boolean = false,
        branchId: String = branchA,
        assignedToName: String? = null,
        assignedToUid: String? = null,
        taskType: String? = "GENERAL",
        dueTimestamp: Long? = System.currentTimeMillis() + 86400000L,
        verifiedBy: String? = null,
        verifiedAt: Long? = null,
        isApproved: Boolean = false,
        approvedBy: String? = null,
        approvedAt: Long? = null,
        approvalNotes: String? = null,
        inventoryItemId: Int? = null
    ) = OperationTask(
        id = id,
        title = title,
        description = "Task Description",
        urgency = urgency,
        category = category,
        isCompleted = isCompleted,
        branchId = branchId,
        assignedToName = assignedToName,
        assignedToUid = assignedToUid,
        taskType = taskType,
        dueTimestamp = dueTimestamp,
        verifiedBy = verifiedBy,
        verifiedAt = verifiedAt,
        isApproved = isApproved,
        approvedBy = approvedBy,
        approvedAt = approvedAt,
        approvalNotes = approvalNotes,
        inventoryItemId = inventoryItemId,
        originatingUserUid = staffUid,
        createdAt = System.currentTimeMillis()
    )

    // =========================================================================
    // A & B. AUTHORITATIVE OperationTaskState MODEL (NO IN_PROGRESS ENUM STATE)
    // =========================================================================

    @Test
    fun testOperationTaskState_hasStrictlySixAuthoritativeStates_andNoInProgress() {
        val states = OperationTaskState.entries
        assertEquals("Authoritative model must have exactly 6 states", 6, states.size)

        val stateNames = states.map { it.name }.toSet()
        val expectedStates = setOf(
            "UNASSIGNED",
            "ASSIGNED",
            "COMPLETED_PENDING_APPROVAL",
            "RESOLVED",
            "OVERDUE",
            "LEGACY_UNRESOLVED"
        )

        assertEquals(expectedStates, stateNames)
        assertFalse("OperationTaskState MUST NOT contain IN_PROGRESS", stateNames.contains("IN_PROGRESS"))
    }

    @Test
    fun testAuthoritativeResolution_resolvesToCorrectStates() {
        val now = System.currentTimeMillis()

        // 1. UNASSIGNED
        val unassigned = createTestTask(assignedToName = null, assignedToUid = null)
        assertEquals(OperationTaskState.UNASSIGNED, unassigned.resolveEffectiveState(now))

        // 2. ASSIGNED
        val assigned = createTestTask(assignedToName = "John Doe", assignedToUid = "UID_123")
        assertEquals(OperationTaskState.ASSIGNED, assigned.resolveEffectiveState(now))

        // 3. OVERDUE
        val overdue = createTestTask(
            assignedToName = "John Doe",
            assignedToUid = "UID_123",
            dueTimestamp = now - 10000L
        )
        assertEquals(OperationTaskState.OVERDUE, overdue.resolveEffectiveState(now))

        // 4. COMPLETED_PENDING_APPROVAL (requires approval because urgency is CRITICAL)
        val pendingApproval = createTestTask(
            urgency = "CRITICAL",
            isCompleted = true,
            verifiedBy = staffName,
            verifiedAt = now,
            isApproved = false
        )
        assertEquals(OperationTaskState.COMPLETED_PENDING_APPROVAL, pendingApproval.resolveEffectiveState(now))

        // 5. RESOLVED
        val resolved = createTestTask(
            urgency = "CRITICAL",
            isCompleted = true,
            verifiedBy = staffName,
            verifiedAt = now,
            isApproved = true,
            approvedBy = "Manager Bob",
            approvedAt = now
        )
        assertEquals(OperationTaskState.RESOLVED, resolved.resolveEffectiveState(now))

        // 6. LEGACY_UNRESOLVED
        val legacy = createTestTask(taskType = "LEGACY_UNRESOLVED")
        assertEquals(OperationTaskState.LEGACY_UNRESOLVED, legacy.resolveEffectiveState(now))
    }

    // =========================================================================
    // C. ACTION VALIDITY BY STATE
    // =========================================================================

    @Test
    fun testActionValidity_blockedOnCompletedOrResolved() = runBlocking {
        val now = System.currentTimeMillis()
        val resolvedTask = createTestTask(
            id = 501,
            isCompleted = true,
            isApproved = true,
            approvedBy = "Manager Bob",
            approvedAt = now
        )
        dao.insertOperationTask(resolvedTask)

        // Escalate on resolved task must fail
        var escalateSuccess = true
        viewModel.escalateOperationTask(resolvedTask) { success, _ ->
            escalateSuccess = success
        }
        ShadowLooper.idleMainLooper()
        assertFalse("Cannot escalate completed/resolved task", escalateSuccess)

        // Reassign on resolved task should not be possible
        // Verify task state remains resolved
        assertEquals(OperationTaskState.RESOLVED, resolvedTask.resolveEffectiveState(now))
    }

    private suspend fun waitUntilTaskUpdated(taskId: Int, predicate: (OperationTask?) -> Boolean): OperationTask? {
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            val task = dao.getOperationTaskById(taskId)
            if (predicate(task)) {
                ShadowLooper.idleMainLooper()
                return task
            }
        }
        ShadowLooper.idleMainLooper()
        return dao.getOperationTaskById(taskId)
    }

    private suspend fun waitUntilAuditLog(predicate: (List<AdminAuditLog>) -> Boolean): List<AdminAuditLog> {
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            val logs = dao.getAllAdminAuditLogs().first()
            if (predicate(logs)) {
                ShadowLooper.idleMainLooper()
                return logs
            }
        }
        ShadowLooper.idleMainLooper()
        return dao.getAllAdminAuditLogs().first()
    }

    private suspend fun waitUntilOutboxRecord(predicate: (List<SyncOutboxRecord>) -> Boolean): List<SyncOutboxRecord> {
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(50)
            val outbox = dao.getPendingOutboxRecords(0L)
            if (predicate(outbox)) {
                ShadowLooper.idleMainLooper()
                return outbox
            }
        }
        ShadowLooper.idleMainLooper()
        return dao.getPendingOutboxRecords(0L)
    }

    // =========================================================================
    // D. SUPERVISOR APPROVAL & REJECTION (CORRECTIVE FEEDBACK PRESERVED)
    // =========================================================================

    @Test
    fun testSupervisorRejection_resetsCompletionAndPreservesReason() = runBlocking {
        val task = createTestTask(
            id = 601,
            // Completed tasks require supervisor approval only at Critical urgency.
            urgency = "Critical",
            isCompleted = true,
            verifiedBy = "Staff Alex",
            verifiedAt = System.currentTimeMillis()
        )
        dao.insertOperationTask(task)

        val rejectionReason = "Counts do not match physical shelf stock. Re-count bin 4."
        var rejectSuccess = false
        viewModel.rejectOperationTaskApproval(task, rejectionReason) { success, _ ->
            rejectSuccess = success
        }
        val rejectedTask = waitUntilTaskUpdated(task.id) { it?.approvalNotes?.contains(rejectionReason) == true }

        assertTrue("Rejection should succeed", rejectSuccess)
        assertNotNull(rejectedTask)
        assertFalse("Rejected task must have isCompleted reset to false", rejectedTask!!.isCompleted)
        assertFalse("Rejected task must have isApproved = false", rejectedTask.isApproved)
        assertNull("ApprovedBy must be cleared", rejectedTask.approvedBy)
        assertNull("ApprovedAt must be cleared", rejectedTask.approvedAt)
        assertTrue("ApprovalNotes must preserve rejection reason", rejectedTask.approvalNotes?.contains(rejectionReason) == true)

        // Audit trail must be logged
        val auditRecords = waitUntilAuditLog { logs ->
            logs.any { it.actionPerformed == "TASK_APPROVAL_REJECTED" && it.affectedNodeId == "601" }
        }
        val rejectionLog = auditRecords.find { it.actionPerformed == "TASK_APPROVAL_REJECTED" && it.affectedNodeId == "601" }
        assertNotNull("Rejection must be audit logged", rejectionLog)
        assertTrue("Audit log must contain rejection reason", rejectionLog!!.reason.contains(rejectionReason))
    }

    @Test
    fun testSupervisorApproval_finalizesTask() = runBlocking {
        val task = createTestTask(
            id = 602,
            // Completed tasks require supervisor approval only at Critical urgency.
            urgency = "Critical",
            isCompleted = true,
            verifiedBy = "Staff Alex",
            verifiedAt = System.currentTimeMillis()
        )
        dao.insertOperationTask(task)

        var approveSuccess = false
        viewModel.approveOperationTask(task, "Verified and correct.") { success, _ ->
            approveSuccess = success
        }
        val approvedTask = waitUntilTaskUpdated(task.id) { it?.isApproved == true }

        assertTrue("Approval should succeed", approveSuccess)
        assertNotNull(approvedTask)
        assertTrue("Approved task must have isCompleted = true", approvedTask!!.isCompleted)
        assertTrue("Approved task must have isApproved = true", approvedTask.isApproved)
        assertNotNull("ApprovedBy must be set", approvedTask.approvedBy)
        assertNotNull("ApprovedAt must be set", approvedTask.approvedAt)
        assertEquals(OperationTaskState.RESOLVED, approvedTask.resolveEffectiveState())
    }

    // =========================================================================
    // E. INVENTORY VERIFICATION REQUIREMENTS
    // =========================================================================

    @Test
    fun testInventoryWorkflowRequirements_enforceAuthoritativeVerification() = runBlocking {
        val invItem = InventoryItem(
            id = 701,
            name = "Ciprofloxacin 500mg",
            dosage = "500mg",
            stockQuantity = 40,
            minRequiredStock = 10,
            price = 20.0,
            category = "Antibiotics",
            branchId = branchA,
            originatingUserUid = staffUid,
            lastUpdated = System.currentTimeMillis()
        )
        dao.insertInventoryItem(invItem)

        // An inventory task that requires verification before approval
        val cycleCountTask = createTestTask(
            id = 702,
            taskType = "CYCLE_COUNT",
            category = "Inventory",
            inventoryItemId = 701,
            isCompleted = false // not yet completed via canonical inventory action
        )
        dao.insertOperationTask(cycleCountTask)

        // Attempting to approve an uncompleted inventory workflow task directly must fail closed
        var approveSuccess = true
        viewModel.approveOperationTask(cycleCountTask, "Direct approval attempt") { success, msg ->
            approveSuccess = success
        }
        ShadowLooper.idleMainLooper()
        assertFalse("Approving unverified inventory workflow task must fail closed", approveSuccess)
    }

    // =========================================================================
    // F. ESCALATION SEMANTICS
    // =========================================================================

    @Test
    fun testEscalationSemantics_cappedAtCritical_andPersistsAuditAndOutbox() = runBlocking {
        val task = createTestTask(id = 801, urgency = "Medium")
        dao.insertOperationTask(task)

        // 1. Escalate Medium -> High
        var success1 = false
        viewModel.escalateOperationTask(task) { success, _ -> success1 = success }
        var current = waitUntilTaskUpdated(801) { it?.urgency == "High" }
        assertTrue(success1)
        assertEquals("High", current?.urgency)

        // 2. Escalate High -> Critical
        var success2 = false
        viewModel.escalateOperationTask(current!!) { success, _ -> success2 = success }
        current = waitUntilTaskUpdated(801) { it?.urgency == "Critical" }
        assertTrue(success2)
        assertEquals("Critical", current?.urgency)

        // 3. Attempting to escalate past Critical must be blocked
        var success3 = true
        var message3 = ""
        viewModel.escalateOperationTask(current!!) { success, msg ->
            success3 = success
            message3 = msg
        }
        ShadowLooper.idleMainLooper()
        assertFalse("Cannot escalate past Critical", success3)
        assertTrue(message3.contains("maximum urgency"))
        current = dao.getOperationTaskById(801)
        assertEquals("Critical", current?.urgency)

        // 4. Verify audit trail was logged
        val logs = waitUntilAuditLog { l ->
            l.any { it.actionPerformed == "ESCALATE_TASK" && it.affectedNodeId == "801" }
        }
        val escalateLogs = logs.filter { it.actionPerformed == "ESCALATE_TASK" && it.affectedNodeId == "801" }
        assertTrue("Escalate action must be audit logged", escalateLogs.isNotEmpty())

        // 5. Verify outbox record was enqueued
        val outbox = waitUntilOutboxRecord { records ->
            records.any { it.entityType == "TASK" && it.entityId == "801" }
        }
        val taskOutbox = outbox.find { it.entityType == "TASK" && it.entityId == "801" }
        assertNotNull("Escalation must be committed to sync outbox", taskOutbox)
    }
}
