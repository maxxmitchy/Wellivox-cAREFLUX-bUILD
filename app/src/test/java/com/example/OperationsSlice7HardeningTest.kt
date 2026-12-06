package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Operations Slice 7: Final Operational Hardening & Integration Readiness Regression Tests.
 *
 * Covers:
 * 1. Authoritative State Consistency (all 6 states, strictly no IN_PROGRESS).
 * 2. Action Integrity & Fail-Closed Guardrails (branch lineage, roles, state validation).
 * 3. Supervisor Workflow Hardening (approval and rejection require manager role & branch lineage).
 * 4. Deterministic Escalation & SLA Semantics (capped at CRITICAL, non-escalatable states).
 * 5. Inventory Workflow Fail-Closed Isolation (branch-scoped item checking).
 * 6. Legacy Task Isolation (cannot bypass modern verification/workflow).
 * 7. Sync Outbox Persistence & Pending Truth.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OperationsSlice7HardeningTest {

    private lateinit var application: Application
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var viewModel: PharmacyViewModel

    private val branchA = "BRANCH_LAGOS_01"
    private val branchB = "BRANCH_ABUJA_02"
    private val managerUid = "MGR_SARAH_01"
    private val managerName = "Manager Sarah Connor"
    private val staffUid = "STAFF_JOHN_02"
    private val staffName = "Pharmacist John Doe"

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        val prefs = application.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_branch_id", branchA)
            .putString("cached_uid", managerUid)
            .putString("cached_role", "Branch Manager")
            .putString("cached_name", managerName)
            .putString("current_pharmacist_branch_id", branchA)
            .putString("current_pharmacist_name", managerName)
            .putString("current_pharmacist_role", "Branch Manager")
            .commit()

        database = androidx.room.Room.inMemoryDatabaseBuilder(application, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        PharmacyDatabase.setTestInstance(database)
        dao = database.pharmacyDao()

        // Seed the local user and branch authorization before the ViewModel
        // starts observing authorized branches. This keeps the fixture faithful
        // to the production tenant/branch authorization model.
        runBlocking {
            val localManagerId = dao.insertUser(
                User(
                    globalId = managerUid,
                    fullName = managerName,
                    phoneNumber = "08000000000",
                    role = "BRANCH_MANAGER",
                    isActive = true
                )
            ).toInt()

            dao.insertUserBranchAccess(
                UserBranchAccess(
                    userId = localManagerId,
                    branchId = branchA,
                    isPrimary = true
                )
            )
        }

        viewModel = PharmacyViewModel(application)
        viewModel.setActiveBranchIdForTesting(branchA)
        viewModel.setCurrentPharmacistNameForTesting(managerName)
        viewModel.setCurrentPharmacistRole("Branch Manager")
        viewModel.setCurrentUserUidForTesting(managerUid)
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
        inventoryItemId: Int? = null,
        originatingUserUid: String = managerUid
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
        originatingUserUid = originatingUserUid,
        createdAt = System.currentTimeMillis()
    )

    private suspend fun waitUntilTaskUpdated(taskId: Int, predicate: (OperationTask?) -> Boolean): OperationTask? {
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            delay(50)
            val task = dao.getOperationTaskById(taskId)
            if (predicate(task)) {
                ShadowLooper.idleMainLooper()
                return task
            }
        }
        ShadowLooper.idleMainLooper()
        return dao.getOperationTaskById(taskId)
    }

    private suspend fun waitUntilOutboxRecord(predicate: (List<SyncOutboxRecord>) -> Boolean): List<SyncOutboxRecord> {
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            delay(50)
            val outbox = dao.getPendingOutboxRecords(0L)
            if (predicate(outbox)) {
                ShadowLooper.idleMainLooper()
                return outbox
            }
        }
        ShadowLooper.idleMainLooper()
        return dao.getPendingOutboxRecords(0L)
    }

    private suspend fun executeAndWaitForCallback(block: ((Boolean, String) -> Unit) -> Unit): Pair<Boolean, String> {
        var finished = false
        var resultSuccess = false
        var resultMsg = ""
        block { success, msg ->
            resultSuccess = success
            resultMsg = msg
            finished = true
        }
        for (i in 0 until 50) {
            ShadowLooper.idleMainLooper()
            delay(50)
            if (finished) break
        }
        ShadowLooper.idleMainLooper()
        assertTrue("Callback must have completed within timeout", finished)
        return Pair(resultSuccess, resultMsg)
    }

    // =========================================================================
    // 1. AUTHORITATIVE STATE CONSISTENCY
    // =========================================================================

    @Test
    fun testAuthoritativeStateModel_containsStrictlySixStates_noInProgress() {
        val states = OperationTaskState.entries
        assertEquals("Strictly 6 authoritative states", 6, states.size)
        val names = states.map { it.name }.toSet()
        val expected = setOf(
            "UNASSIGNED",
            "ASSIGNED",
            "COMPLETED_PENDING_APPROVAL",
            "RESOLVED",
            "OVERDUE",
            "LEGACY_UNRESOLVED"
        )
        assertEquals(expected, names)
        assertFalse("Must never introduce IN_PROGRESS state", names.contains("IN_PROGRESS"))
    }

    @Test
    fun testIncompleteApprovalRequiredTask_neverDerivesPendingApproval() {
        val now = System.currentTimeMillis()
        val incompleteCritical = createTestTask(
            id = 250,
            urgency = "CRITICAL",
            isCompleted = false,
            isApproved = false
        )

        assertTrue("Critical task policy should require approval eventually", incompleteCritical.requiresApproval)
        assertNotEquals(
            "Approval must not be actionable before task completion",
            OperationTaskState.COMPLETED_PENDING_APPROVAL,
            incompleteCritical.resolveEffectiveState(now)
        )
    }

    @Test
    fun testAuthoritativeStateDerivation_allBranchesOfResolution() {
        val now = System.currentTimeMillis()

        // Unassigned
        val t1 = createTestTask(assignedToName = null, assignedToUid = null)
        assertEquals(OperationTaskState.UNASSIGNED, t1.resolveEffectiveState(now))

        // Assigned
        val t2 = createTestTask(assignedToName = "John", assignedToUid = "U1")
        assertEquals(OperationTaskState.ASSIGNED, t2.resolveEffectiveState(now))

        // Overdue
        val t3 = createTestTask(assignedToName = "John", assignedToUid = "U1", dueTimestamp = now - 5000L)
        assertEquals(OperationTaskState.OVERDUE, t3.resolveEffectiveState(now))

        // Completed pending approval
        val t4 = createTestTask(urgency = "CRITICAL", isCompleted = true, isApproved = false, verifiedBy = "John", verifiedAt = now)
        assertEquals(OperationTaskState.COMPLETED_PENDING_APPROVAL, t4.resolveEffectiveState(now))

        // Resolved
        val t5 = createTestTask(urgency = "CRITICAL", isCompleted = true, isApproved = true, approvedBy = "Sarah", approvedAt = now)
        assertEquals(OperationTaskState.RESOLVED, t5.resolveEffectiveState(now))

        // Legacy Unresolved
        val t6 = createTestTask(taskType = "LEGACY_UNRESOLVED")
        assertEquals(OperationTaskState.LEGACY_UNRESOLVED, t6.resolveEffectiveState(now))
    }

    // =========================================================================
    // 2. ACTION INTEGRITY & FAIL-CLOSED BRANCH VALIDATION
    // =========================================================================

    @Test
    fun testClaimOperationTask_failsClosedOnCrossBranch() = runBlocking {
        val crossBranchTask = createTestTask(id = 201, branchId = branchB)
        dao.insertOperationTask(crossBranchTask)

        viewModel.claimOperationTask(crossBranchTask, staffName)
        ShadowLooper.idleMainLooper()

        val after = dao.getOperationTaskById(201)
        assertNotNull(after)
        assertNull("Cross-branch task claim must fail closed", after?.assignedToName)
    }

    @Test
    fun testClaimOperationTask_failsClosedWhenTaskNotUnassigned() = runBlocking {
        val alreadyAssigned = createTestTask(id = 202, assignedToName = "Alice", assignedToUid = "ALICE_1")
        dao.insertOperationTask(alreadyAssigned)

        viewModel.claimOperationTask(alreadyAssigned, staffName)
        ShadowLooper.idleMainLooper()

        val after = dao.getOperationTaskById(202)
        assertEquals("Assigned task cannot be claimed by another staff", "Alice", after?.assignedToName)
    }

    @Test
    fun testClaimOperationTask_succeedsAndPersistsOutboxWhenValid() = runBlocking {
        val unassigned = createTestTask(id = 203, assignedToName = null, assignedToUid = null)
        dao.insertOperationTask(unassigned)

        viewModel.claimOperationTask(unassigned, staffName)
        val after = waitUntilTaskUpdated(203) { it?.assignedToName == staffName }

        assertNotNull(after)
        assertEquals(staffName, after?.assignedToName)

        val outbox = waitUntilOutboxRecord { records ->
            records.any { it.entityId == "203" && it.operationType == "UPSERT" }
        }
        assertTrue("Sync outbox must contain task UPSERT", outbox.any { it.entityId == "203" && it.operationType == "UPSERT" })
    }

    @Test
    fun testUnclaimOperationTask_failsClosedIfNotAssigned() = runBlocking {
        val unassigned = createTestTask(id = 204, assignedToName = null)
        dao.insertOperationTask(unassigned)

        viewModel.unclaimOperationTask(unassigned)
        ShadowLooper.idleMainLooper()

        val after = dao.getOperationTaskById(204)
        assertNull(after?.assignedToName)
    }

    @Test
    fun testUnclaimOperationTask_succeedsWhenAssigned() = runBlocking {
        val assigned = createTestTask(id = 205, assignedToName = staffName, assignedToUid = staffUid)
        dao.insertOperationTask(assigned)

        viewModel.unclaimOperationTask(assigned)
        val after = waitUntilTaskUpdated(205) { it?.assignedToName == null }

        assertNotNull(after)
        assertNull("Task must return to unassigned queue", after?.assignedToName)
        assertNull(after?.assignedToUid)
    }

    @Test
    fun testReassignOperationTask_failsClosedOnCrossBranchOrCompleted() = runBlocking {
        val crossBranch = createTestTask(id = 206, branchId = branchB, assignedToName = "Alice")
        dao.insertOperationTask(crossBranch)

        val (crossSuccess, _) = executeAndWaitForCallback { callback ->
            viewModel.reassignOperationTask(crossBranch, "Bob", onFinished = callback)
        }
        assertFalse("Cross-branch reassignment must fail closed", crossSuccess)

        val completed = createTestTask(id = 207, isCompleted = true, assignedToName = "Alice")
        dao.insertOperationTask(completed)

        val (completedSuccess, _) = executeAndWaitForCallback { callback ->
            viewModel.reassignOperationTask(completed, "Bob", onFinished = callback)
        }
        assertFalse("Completed task reassignment must fail closed", completedSuccess)
    }

    @Test
    fun testEscalateOperationTask_deterministicTransitionsAndCeiling() = runBlocking {
        // Low -> Medium
        val lowTask = createTestTask(id = 208, urgency = "Low")
        dao.insertOperationTask(lowTask)
        viewModel.escalateOperationTask(lowTask)
        val step1 = waitUntilTaskUpdated(208) { it?.urgency == "Medium" }
        assertEquals("Medium", step1?.urgency)

        // Medium -> High
        viewModel.escalateOperationTask(step1!!)
        val step2 = waitUntilTaskUpdated(208) { it?.urgency == "High" }
        assertEquals("High", step2?.urgency)

        // High -> Critical
        viewModel.escalateOperationTask(step2!!)
        val step3 = waitUntilTaskUpdated(208) { it?.urgency == "Critical" }
        assertEquals("Critical", step3?.urgency)

        // Critical -> Blocked (capped at Critical)
        val (escalated, msg) = executeAndWaitForCallback { callback ->
            viewModel.escalateOperationTask(step3!!, onFinished = callback)
        }
        assertFalse("Cannot escalate beyond Critical", escalated)
        assertTrue("Message mentions maximum urgency", msg.contains("maximum urgency"))
        assertEquals("Critical", dao.getOperationTaskById(208)?.urgency)
    }

    // =========================================================================
    // 3. SUPERVISOR WORKFLOW (APPROVE / REJECT)
    // =========================================================================

    @Test
    fun testApproveOperationTask_failsClosedWithoutSupervisorRole() = runBlocking {
        // Switch to Staff role
        viewModel.setCurrentPharmacistRole("Staff Pharmacist")

        val task = createTestTask(id = 301, urgency = "CRITICAL", isCompleted = true)
        dao.insertOperationTask(task)

        val (approved, _) = executeAndWaitForCallback { callback ->
            viewModel.approveOperationTask(task, "Approved by staff", onFinished = callback)
        }

        assertFalse("Staff role cannot approve task", approved)
        assertFalse(dao.getOperationTaskById(301)?.isApproved == true)
    }

    @Test
    fun testApproveOperationTask_failsClosedOnCrossBranch() = runBlocking {
        val crossBranch = createTestTask(id = 302, branchId = branchB, urgency = "CRITICAL", isCompleted = true)
        dao.insertOperationTask(crossBranch)

        val (approved, _) = executeAndWaitForCallback { callback ->
            viewModel.approveOperationTask(crossBranch, "Notes", onFinished = callback)
        }

        assertFalse("Cross branch approval must fail closed", approved)
    }

    @Test
    fun testApproveOperationTask_succeedsAndFinalizesBySupervisor() = runBlocking {
        val pending = createTestTask(id = 303, urgency = "CRITICAL", isCompleted = true, isApproved = false)
        dao.insertOperationTask(pending)

        val (approved, _) = executeAndWaitForCallback { callback ->
            viewModel.approveOperationTask(pending, "All cold-chain logs verified", onFinished = callback)
        }

        assertTrue("Supervisor approval must succeed", approved)
        val after = waitUntilTaskUpdated(303) { it?.isApproved == true }
        assertNotNull(after)
        assertTrue(after?.isApproved == true)
        assertEquals(managerName, after?.approvedBy)
        assertNotNull(after?.approvedAt)
    }

    @Test
    fun testRejectOperationTask_failsClosedWithoutSubstantiveReason() = runBlocking {
        val pending = createTestTask(id = 304, urgency = "CRITICAL", isCompleted = true, isApproved = false)
        dao.insertOperationTask(pending)

        val (rejected, _) = executeAndWaitForCallback { callback ->
            viewModel.rejectOperationTaskApproval(pending, "   ", onFinished = callback)
        }

        assertFalse("Rejection without reason must fail closed", rejected)

        val (shortReasonRejected, _) = executeAndWaitForCallback { callback ->
            viewModel.rejectOperationTaskApproval(pending, "Fix it", onFinished = callback)
        }
        assertFalse("A vague short reason must fail closed", shortReasonRejected)
        assertTrue("Task must remain pending approval after invalid rejection", dao.getOperationTaskById(304)?.isCompleted == true)
    }

    @Test
    fun testRejectOperationTask_revertsCompletionAndRecordsCorrectiveFeedback() = runBlocking {
        val pending = createTestTask(id = 305, urgency = "CRITICAL", isCompleted = true, isApproved = false)
        dao.insertOperationTask(pending)

        val (rejected, _) = executeAndWaitForCallback { callback ->
            viewModel.rejectOperationTaskApproval(pending, "Missing secondary signature on physical manifest", onFinished = callback)
        }

        assertTrue(rejected)
        val after = waitUntilTaskUpdated(305) { it?.approvalNotes?.contains("Missing secondary signature") == true }
        assertNotNull(after)
        assertFalse("Rejected task must revert completion", after!!.isCompleted)
        assertFalse(after.isApproved)
        assertTrue("Rejection feedback must be recorded in approval notes", after.approvalNotes?.contains("Missing secondary signature") == true)
    }

    // =========================================================================
    // 4. INVENTORY WORKFLOW INTEGRATION
    // =========================================================================

    @Test
    fun testInventoryWorkflowTask_failsClosedWithoutPhysicalCount() = runBlocking {
        val item = InventoryItem(
            id = 702,
            name = "Nucard 160mg",
            brand = "Nucard",
            category = "Antihypertensive",
            dosage = "160mg",
            unitForm = "Tablet",
            stockQuantity = 28,
            price = 10.0,
            minRequiredStock = 10,
            expiryDate = System.currentTimeMillis() + 1000000L,
            branchId = branchA
        )
        dao.insertInventoryItem(item)

        val task = createTestTask(
            id = 402,
            title = "14-Day Cycle Count: Nucard (valsartan) (160mg • Pack of 28 tabs.) [#5]",
            category = "Clinical Intelligence",
            branchId = branchA,
            inventoryItemId = 702,
            taskType = "CYCLE_COUNT",
            isCompleted = false
        )
        dao.insertOperationTask(task)

        val (completed, msg) = executeAndWaitForCallback { callback ->
            viewModel.verifiablyCompleteOperationTask(
                task = task,
                notes = "Shelf count performed",
                channel = "PHYSICAL_COUNT",
                patientName = "N/A",
                countedQuantity = null,
                onFinished = callback
            )
        }

        assertFalse("Inventory task cannot be completed without a physical count", completed)
        assertTrue("Failure must explain the missing physical evidence", msg.contains("physical counted quantity"))
        val after = dao.getOperationTaskById(402)
        assertNotNull(after)
        assertFalse("Cycle-count task must remain incomplete", after!!.isCompleted)
        assertNull("No verification timestamp may be recorded", after.verifiedAt)
    }

    // -------------------------------------------------------------------------
    // Completion with a physical count is exercised by the inventory reconciliation
    // integration suite; this regression specifically protects the fail-closed gate.

    @Test
    fun testInventoryWorkflowTask_failsClosedOnCrossBranchInventoryItem() = runBlocking {
        // Insert item in Branch B
        val crossBranchItem = InventoryItem(
            id = 701,
            name = "Amoxicillin 500mg",
            brand = "Amoxil",
            category = "Antibiotics",
            dosage = "500mg",
            unitForm = "Capsule",
            stockQuantity = 20,
            price = 1.5,
            minRequiredStock = 50,
            expiryDate = System.currentTimeMillis() + 1000000L,
            branchId = branchB
        )
        dao.insertInventoryItem(crossBranchItem)

        val task = createTestTask(
            id = 401,
            branchId = branchA,
            inventoryItemId = 701,
            taskType = "CYCLE_COUNT",
            isCompleted = false
        )
        dao.insertOperationTask(task)

        val (completed, msg) = executeAndWaitForCallback { callback ->
            viewModel.verifiablyCompleteOperationTask(
                task = task,
                notes = "Shelf count performed",
                channel = "PHYSICAL_COUNT",
                patientName = "N/A",
                countedQuantity = 20,
                onFinished = callback
            )
        }

        assertFalse("Cannot complete inventory task for cross-branch item", completed)
        assertTrue("Error mentions branch lineage breach", msg.contains("Branch lineage breach") || msg.contains("cross-branch"))
    }

    // =========================================================================
    // 5. LEGACY TASK SAFETY ISOLATION
    // =========================================================================

    @Test
    fun testLegacyUnresolvedTask_cannotBeToggledOrCompletedDirectly() = runBlocking {
        val legacy = createTestTask(id = 501, taskType = "LEGACY_UNRESOLVED", isCompleted = false)
        dao.insertOperationTask(legacy)

        // Attempt toggle
        viewModel.toggleOperationTask(legacy)
        ShadowLooper.idleMainLooper()
        delay(100)
        assertFalse("Legacy task cannot be completed via toggle", dao.getOperationTaskById(501)?.isCompleted == true)

        // Attempt verifiablyCompleteOperationTask
        val (completed, _) = executeAndWaitForCallback { callback ->
            viewModel.verifiablyCompleteOperationTask(legacy, "notes", "IN_PERSON", "Test", onFinished = callback)
        }
        assertFalse("Legacy task cannot be completed via verification flow", completed)
        assertFalse("Legacy task must remain uncompleted", dao.getOperationTaskById(501)?.isCompleted == true)
    }

    @Test
    fun testVerificationConflictDetection_ignoresHarmlessMetadataButRejectsMeaningfulChanges() {
        val original = createTestTask(
            id = 550,
            branchId = branchA,
            inventoryItemId = 77,
            taskType = "LOW_STOCK_VERIFICATION",
            isCompleted = false
        ).copy(
            taskGlobalId = "TASK_GLOBAL_550",
            assignedToUid = staffUid,
            assignedToName = staffName,
            inventoryItemGlobalId = "ITEM_GLOBAL_77",
            inventoryBatchId = 8,
            inventoryBatchGlobalId = "BATCH_GLOBAL_8"
        )

        val metadataRefresh = original.copy(
            title = "Updated low-stock task title",
            description = "Updated instructions from sync",
            urgency = "MEDIUM",
            dueTimestamp = System.currentTimeMillis() + 60_000L
        )
        assertFalse(
            "Harmless metadata refresh must not invalidate an open physical count",
            original.hasVerificationConflictWith(metadataRefresh)
        )

        assertTrue(
            "A completed task must invalidate the open verification",
            original.hasVerificationConflictWith(original.copy(isCompleted = true))
        )
        assertTrue(
            "A reassignment must invalidate the open verification",
            original.hasVerificationConflictWith(original.copy(assignedToUid = managerUid))
        )
        assertTrue(
            "Changing the linked inventory item must invalidate the open verification",
            original.hasVerificationConflictWith(original.copy(inventoryItemGlobalId = "ITEM_GLOBAL_99"))
        )
        assertTrue(
            "Changing the branch must invalidate the open verification",
            original.hasVerificationConflictWith(original.copy(branchId = branchB))
        )

        val deviceRehydrated = original.copy(
            inventoryItemId = 177,
            inventoryBatchId = 88,
            assignedToName = "Updated Staff Display Name"
        )
        assertFalse(
            "Stable item and batch identities must tolerate different local Room IDs",
            original.hasVerificationConflictWith(deviceRehydrated)
        )
        assertFalse(
            "A staff display-name refresh must not count as reassignment when UID is unchanged",
            original.hasVerificationConflictWith(deviceRehydrated)
        )

        val evidence = original.withVerificationEvidence(
            verificationBatchId = 88,
            verificationBatchGlobalId = "BATCH_GLOBAL_88",
            verificationBatchCountsJson = """[{"batchGlobalId":"BATCH_GLOBAL_88","recordedQuantity":3,"countedQuantity":4}]"""
        )
        assertEquals(88, evidence.inventoryBatchId)
        assertEquals("BATCH_GLOBAL_88", evidence.inventoryBatchGlobalId)
        assertTrue(evidence.verifiedBatchCountsJson.orEmpty().contains("BATCH_GLOBAL_88"))
        assertEquals(
            "Verification evidence must not mutate the original task identity snapshot",
            8,
            original.inventoryBatchId
        )
    }

    // =========================================================================
    // 6. DELETE / REVOKE WORKFLOW
    // =========================================================================

    @Test
    fun testDeleteOperationTask_failsClosedWithoutSupervisorRole() = runBlocking {
        viewModel.setCurrentPharmacistRole("Staff Pharmacist")
        val task = createTestTask(id = 601)
        dao.insertOperationTask(task)

        viewModel.deleteOperationTask(task)
        ShadowLooper.idleMainLooper()
        delay(100)

        assertNotNull("Staff role cannot delete task", dao.getOperationTaskById(601))
    }

    @Test
    fun testDeleteOperationTask_succeedsForSupervisorAndGeneratesOutboxRecord() = runBlocking {
        val task = createTestTask(id = 602).copy(taskGlobalId = "TASK_GLOBAL_602")
        dao.insertOperationTask(task)

        viewModel.deleteOperationTask(task)
        val after = waitUntilTaskUpdated(602) { it == null }

        assertNull("Task must be deleted from local database", after)

        val outbox = waitUntilOutboxRecord { records ->
            records.any { it.entityId == "602" && it.operationType == "DELETE" }
        }
        assertTrue("Sync outbox must contain DELETE record", outbox.any { it.entityId == "602" && it.operationType == "DELETE" })
    }
}
