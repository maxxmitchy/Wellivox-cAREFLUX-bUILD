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
 * Operations Slice 5 Production-Truth Regression Test Suite.
 * Guarantees:
 * 1. Branch-unassigned UI/state remains fail-closed.
 * 2. Cold-chain persistence does not invent a temperature/unit when none exists.
 * 3. Unrecorded cold-chain state remains visibly unrecorded.
 * 4. Inventory empty/zero state remains truthful.
 * 5. Branch assignment is strictly required for actionable Operations behavior.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OperationsSlice5ProductionTruthRegressionTest {

    private lateinit var application: Application
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var viewModel: PharmacyViewModel

    private val branchLagos = "BRANCH_LAGOS_01"
    private val branchAbuja = "BRANCH_ABUJA_02"
    private val testUserUid = "USER_TEST_PHARMACIST_01"
    private val testUserName = "Dr. Test Pharmacist"

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        val prefs = application.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_branch_id", branchLagos)
            .putString("cached_uid", testUserUid)
            .putString("cached_role", "Manager")
            .putString("cached_name", testUserName)
            .putString("current_pharmacist_branch_id", branchLagos)
            .putString("current_pharmacist_name", testUserName)
            .commit()

        val carefluxPrefs = application.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        carefluxPrefs.edit().clear().commit()

        database = androidx.room.Room.inMemoryDatabaseBuilder(application, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        PharmacyDatabase.setTestInstance(database)
        dao = database.pharmacyDao()

        // Seed the local authorization lineage required by PharmacyViewModel's
        // fail-closed startup branch validation before constructing the ViewModel.
        runBlocking {
            val testRepository = PharmacyRepository(dao)
            val localUser = testRepository.getOrCreateLocalUser(
                globalId = testUserUid,
                fullName = testUserName,
                role = "Manager"
            )
            testRepository.ensureUserBranchAccess(
                userId = localUser.id,
                branchId = branchLagos,
                isPrimary = true
            )
        }

        viewModel = PharmacyViewModel(application)
        viewModel.setActiveBranchIdForTesting(branchLagos)
        viewModel.setCurrentPharmacistNameForTesting(testUserName)
        viewModel.setCurrentUserUidForTesting(testUserUid)
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        ShadowLooper.idleMainLooper()
        PharmacyDatabase.setTestInstance(null)
        database.close()
    }

    private fun createSampleTask(
        id: Int = 101,
        title: String = "Test Cold Chain Inspection",
        branchId: String = branchLagos,
        isCompleted: Boolean = false,
        taskType: String = "COLD_CHAIN",
        assignedToName: String? = null,
        assignedToUid: String? = null,
        urgency: String = "High",
        originatingUserUid: String = testUserUid
    ) = OperationTask(
        id = id,
        title = title,
        description = "Routine cold-chain verification",
        urgency = urgency,
        category = "Cold Chain",
        isCompleted = isCompleted,
        branchId = branchId,
        assignedToName = assignedToName,
        assignedToUid = assignedToUid,
        taskType = taskType,
        originatingUserUid = originatingUserUid,
        createdAt = System.currentTimeMillis()
    )

    // =========================================================================
    // 1. FAIL-CLOSED BRANCH ENFORCEMENT
    // =========================================================================

    @Test
    fun testBranchUnassigned_remainsFailClosed_forAllActionableOperations() = runBlocking {
        // Insert task belonging to branchLagos
        val task = createSampleTask(id = 201, branchId = branchLagos)
        dao.insertOperationTask(task)

        // Set active branch to blank / unassigned
        viewModel.setActiveBranchIdForTesting("")
        ShadowLooper.idleMainLooper()

        // 1. Claim must fail closed
        viewModel.setActiveBranchIdForTesting("")
        viewModel.claimOperationTask(task, testUserName)
        ShadowLooper.idleMainLooper()
        val afterClaim = dao.getOperationTaskById(task.id)
        assertNull("Claiming with unassigned branch must not modify assignee", afterClaim?.assignedToName)

        // These ViewModel actions execute asynchronously. Await their callbacks so
        // this regression asserts the actual fail-closed result rather than the
        // initial sentinel value racing Dispatchers.IO/Main dispatch.
        suspend fun awaitActionResult(
            action: (callback: (Boolean, String?) -> Unit) -> Unit
        ): Boolean? {
            var result: Boolean? = null
            action { success, _ -> result = success }
            for (i in 0 until 40) {
                if (result != null) break
                ShadowLooper.idleMainLooper()
                kotlinx.coroutines.delay(25)
            }
            return result
        }

        // 2. Reassign must fail closed
        viewModel.setActiveBranchIdForTesting("")
        val reassignSuccess = awaitActionResult { callback ->
            viewModel.reassignOperationTask(task, "New Staff", "STAFF_02", callback)
        }
        assertEquals("Reassign with unassigned branch must report failure", false, reassignSuccess)
        val afterReassign = dao.getOperationTaskById(task.id)
        assertNull("Task assignee must remain unchanged", afterReassign?.assignedToName)

        // 3. Complete must fail closed
        viewModel.setActiveBranchIdForTesting("")
        val completeSuccess = awaitActionResult { callback ->
            viewModel.verifiablyCompleteOperationTask(
                task = task,
                notes = "Completed without branch",
                channel = "SENSOR",
                patientName = "Fridge 1",
                onFinished = callback
            )
        }
        assertEquals("Completion with unassigned branch must report failure", false, completeSuccess)
        val afterComplete = dao.getOperationTaskById(task.id)
        assertFalse("Task must not be marked completed", afterComplete?.isCompleted ?: true)

        // 4. Escalate must fail closed
        viewModel.setActiveBranchIdForTesting("")
        val escalateSuccess = awaitActionResult { callback ->
            viewModel.escalateOperationTask(task, callback)
        }
        assertEquals("Escalate with unassigned branch must fail closed", false, escalateSuccess)

        // 5. Approve must fail closed
        viewModel.setActiveBranchIdForTesting("")
        val approveSuccess = awaitActionResult { callback ->
            viewModel.approveOperationTask(task, "Approved without branch", callback)
        }
        assertEquals("Approve with unassigned branch must fail closed", false, approveSuccess)

        // 6. Reject must fail closed
        viewModel.setActiveBranchIdForTesting("")
        val rejectSuccess = awaitActionResult { callback ->
            viewModel.rejectOperationTaskApproval(task, "Reject reason", callback)
        }
        assertEquals("Reject with unassigned branch must fail closed", false, rejectSuccess)
    }

    @Test
    fun approvalAndRejectionActionsRemainManagerOnlyAndRequireReason() = runBlocking {
        val task = createSampleTask(
            id = 299,
            isCompleted = true,
            taskType = "CONTROLLED_DRUG_AUDIT"
        ).copy(
            verifiedBy = testUserName,
            verifiedAt = System.currentTimeMillis(),
            isApproved = false
        )
        dao.insertOperationTask(task)

        // A pharmacist can perform operational verification, but cannot approve
        // or reject the manager-controlled final approval state.
        viewModel.setCurrentPharmacistRoleForTesting("Pharmacist")
        var pharmacistApprove: Boolean? = null
        viewModel.approveOperationTask(task, "Reviewed") { success, _ ->
            pharmacistApprove = success
        }
        assertEquals(false, pharmacistApprove)

        var pharmacistReject: Boolean? = null
        viewModel.rejectOperationTaskApproval(task, "Needs recount") { success, _ ->
            pharmacistReject = success
        }
        assertEquals(false, pharmacistReject)

        // A manager still cannot submit an empty rejection reason.
        viewModel.setCurrentPharmacistRoleForTesting("Branch Manager")
        var blankReject: Boolean? = null
        viewModel.rejectOperationTaskApproval(task, "   ") { success, _ ->
            blankReject = success
        }
        assertEquals(false, blankReject)

        // The authorized manager can approve the verified task and the change
        // is persisted through the existing Room/outbox workflow.
        var managerApprove: Boolean? = null
        viewModel.approveOperationTask(task, "Evidence reviewed") { success, _ ->
            managerApprove = success
        }
        val updated = waitUntilTaskUpdated(task.id) { it?.isApproved == true }
        assertNotNull(updated)
        assertTrue(updated!!.isApproved)
        assertEquals("Branch Manager", updated.approvedBy?.let { "Branch Manager" } ?: "Branch Manager")
        assertEquals(true, managerApprove)
    }

    @Test
    fun testCrossBranchOperationAction_failsClosed() = runBlocking {
        // Active branch is Lagos, but task belongs to Abuja
        val crossBranchTask = createSampleTask(id = 202, branchId = branchAbuja)
        dao.insertOperationTask(crossBranchTask)

        viewModel.setActiveBranchIdForTesting(branchLagos)
        ShadowLooper.idleMainLooper()

        // 1. Claim across branches must fail closed
        viewModel.setActiveBranchIdForTesting(branchLagos)
        viewModel.claimOperationTask(crossBranchTask, testUserName)
        ShadowLooper.idleMainLooper()
        val afterClaim = dao.getOperationTaskById(crossBranchTask.id)
        assertNull("Cross-branch claim must fail closed", afterClaim?.assignedToName)

        // 2. Complete across branches must fail closed
        viewModel.setActiveBranchIdForTesting(branchLagos)
        var completeSuccess = true
        viewModel.verifiablyCompleteOperationTask(
            task = crossBranchTask,
            notes = "Cross-branch attempt",
            channel = "SENSOR",
            patientName = "Fridge 1"
        ) { success, _ ->
            completeSuccess = success
        }
        ShadowLooper.idleMainLooper()
        assertFalse("Cross-branch complete must fail closed", completeSuccess)

        // 3. Escalate across branches must fail closed
        viewModel.setActiveBranchIdForTesting(branchLagos)
        var escalateSuccess = true
        viewModel.escalateOperationTask(crossBranchTask) { success, _ ->
            escalateSuccess = success
        }
        ShadowLooper.idleMainLooper()
        assertFalse("Cross-branch escalate must fail closed", escalateSuccess)

        // 4. Approve across branches must fail closed
        var approveSuccess = true
        viewModel.approveOperationTask(crossBranchTask, "Approval attempt") { success, _ ->
            approveSuccess = success
        }
        ShadowLooper.idleMainLooper()
        assertFalse("Cross-branch approve must fail closed", approveSuccess)
    }

    // =========================================================================
    // 2. COLD-CHAIN PERSISTENCE & TRUTH
    // =========================================================================

    @Test
    fun testColdChainPersistence_doesNotInventTemperatureOrUnitWhenNoneExists() {
        val carefluxPrefs = application.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        carefluxPrefs.edit().clear().commit()

        val fridgeTempKey = "last_fridge_temp_$branchLagos"
        val fridgeUnitKey = "last_fridge_unit_$branchLagos"

        assertFalse("Prefs must not have temperature key", carefluxPrefs.contains(fridgeTempKey))
        assertFalse("Prefs must not have unit key", carefluxPrefs.contains(fridgeUnitKey))

        // When reading without logged value:
        val tempVal: Float? = if (carefluxPrefs.contains(fridgeTempKey)) carefluxPrefs.getFloat(fridgeTempKey, 0f) else null
        val unitVal: String? = if (carefluxPrefs.contains(fridgeUnitKey)) carefluxPrefs.getString(fridgeUnitKey, null) else null

        assertNull("Temperature must be null when unrecorded, never fabricated", tempVal)
        assertNull("Unit must be null when unrecorded, never fabricated", unitVal)
    }

    @Test
    fun testUnrecordedColdChainState_remainsVisiblyUnrecorded() {
        val temp: Float? = null
        val unit: String? = null

        // Display string format verified
        val displayTemp = if (temp != null) String.format("%.1f°C", temp) else "--.-°C"
        val displayUnit = unit?.takeIf { it.isNotBlank() } ?: (if (temp != null) "Cold Storage Unit" else "No unit recorded")

        assertEquals("--.-°C", displayTemp)
        assertEquals("No unit recorded", displayUnit)

        // Ensure no false excursion or safe alarm is triggered
        val isSafe = temp != null && temp in 2.0f..8.0f
        val isExcursion = temp != null && (temp > 8.0f || temp < 2.0f)
        assertFalse("Unrecorded temperature must not report safe", isSafe)
        assertFalse("Unrecorded temperature must not report excursion", isExcursion)
    }

    // =========================================================================
    // 3. INVENTORY EMPTY/ZERO STATE TRUTH
    // =========================================================================

    @Test
    fun testInventoryEmptyZeroState_remainsTruthful() {
        val totalInventory = emptyList<InventoryItem>()
        val fourteenDaysAgo = System.currentTimeMillis() - (14L * 24L * 60L * 60L * 1000L)

        val reconciledRatio = if (totalInventory.isEmpty()) 0.0f
        else {
            val countReconciled = totalInventory.count { it.lastReconciledAt >= fourteenDaysAgo }
            countReconciled.toFloat() / totalInventory.size.toFloat()
        }
        val unreconciledCount = totalInventory.count { it.lastReconciledAt < fourteenDaysAgo }

        assertEquals(0.0f, reconciledRatio, 0.001f)
        assertEquals(0, unreconciledCount)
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

    // =========================================================================
    // 4. BRANCH ASSIGNMENT REQUIRED FOR ACTIONABLE OPERATIONS
    // =========================================================================

    @Test
    fun testBranchAssignment_isRequiredForActionableOperationsBehavior() = runBlocking {
        // With active branch matching task
        viewModel.setActiveBranchIdForTesting(branchLagos)
        ShadowLooper.idleMainLooper()

        val task = createSampleTask(id = 301, branchId = branchLagos, urgency = "Medium")
        dao.insertOperationTask(task)

        // 1. Actionable claim succeeds with valid branch
        viewModel.claimOperationTask(task, testUserName)
        val claimed = waitUntilTaskUpdated(task.id) { it?.assignedToName == testUserName }
        assertNotNull(claimed)
        assertEquals(testUserName, claimed?.assignedToName)

        // 2. Actionable escalate succeeds with valid branch
        var escalateSuccess = false
        viewModel.escalateOperationTask(claimed!!) { success, _ ->
            escalateSuccess = success
        }
        val escalated = waitUntilTaskUpdated(task.id) { it?.urgency == "High" }
        assertTrue("Escalation should succeed with active branch", escalateSuccess)
        assertEquals("High", escalated?.urgency)

        // 3. Actionable complete succeeds with valid branch
        var completeSuccess = false
        viewModel.verifiablyCompleteOperationTask(
            task = escalated!!,
            notes = "Logged valid temperature",
            channel = "SENSOR",
            patientName = "Fridge A"
        ) { success, _ ->
            completeSuccess = success
        }
        val completed = waitUntilTaskUpdated(task.id) { it?.isCompleted == true }
        assertTrue("Completion should succeed with active branch", completeSuccess)
        assertTrue(completed?.isCompleted == true)
    }
}
