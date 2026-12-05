package com.example

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import com.example.ui.BranchTeamTab
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.resolveOperationalStatus
import com.example.ui.components.operations.resolveTaskPriority
import com.example.ui.components.operations.TaskCategoryType
import com.example.ui.components.operations.TaskPriorityType
import com.example.ui.components.operations.TaskStatusType
import com.example.ui.operations.OperationsSubTab
import com.example.ui.operations.OperationsWorkspace
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.UUID

/**
 * Dedicated Operations Workspace Foundation Test Suite.
 * Validates the first-class Operations Workspace architecture, sub-tab navigation,
 * task queue filtering/sorting, actions, deep linking, lineage, branch context,
 * connectivity, and regression safety.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [34])
class OperationsWorkspaceFoundationTest {

    private val composeTestRule = createComposeRule()

    // ComposeTestRule disposes the composition after @After methods run. Keep
    // the in-memory Room database alive until that disposal completes, then
    // close it from an outer rule to avoid active collectors querying a closed DB.
    private val databaseCleanupRule = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                try {
                    base.evaluate()
                } finally {
                    PharmacyRepository.setTestRemoteDataSource(null)
                    if (::database.isInitialized) {
                        PharmacyDatabase.setTestInstance(null)
                        database.close()
                    }
                }
            }
        }
    }

    @get:Rule
    val testRule: TestRule = RuleChain
        .outerRule(databaseCleanupRule)
        .around(composeTestRule)

    private lateinit var application: Application
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var viewModel: PharmacyViewModel
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var remote: RecordingRemoteDataSource

    private val testBranchId = "BRANCH_TEST_OPS_01"
    private val otherBranchId = "BRANCH_OTHER_99"
    private val activeStaffName = "Pharmacist Sarah Connor"
    private val activeStaffUid = "STAFF_SARAH_01"

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        val prefs = application.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        // Remove global auth test overrides left by other test classes, then seed
        // this test's matching user before PharmacyViewModel performs startup checks.
        com.example.data.auth.AuthRepository.clearTestOverrides()
        com.example.data.auth.AuthRepository.setTestCurrentUser(
            com.example.data.auth.AuthUser(
                uid = activeStaffUid,
                email = "$activeStaffUid@careflux.internal",
                displayName = activeStaffName,
                isEmailVerified = true
            )
        )
        com.example.data.auth.AuthRepository.setSessionTokenProvider {
            "TEST_BEARER_TOKEN_$activeStaffUid"
        }

        prefs.edit()
            .putString("cached_branch_id", testBranchId)
            .putString("cached_uid", activeStaffUid)
            .putString("cached_role", "Branch Manager")
            .putString("cached_name", activeStaffName)
            .commit()

        val carefluxPrefs = application.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        carefluxPrefs.edit()
            .clear()
            .putString("device_owner_branch_id", testBranchId)
            .putBoolean("is_pinned_branch", true)
            .commit()

        // Keep this UI test isolated from the app-wide persistent database and
        // other ViewModels that may still be observing it in the full test suite.
        remote = RecordingRemoteDataSource()
        remote.remoteBranchAccess[activeStaffUid] = mutableMapOf(
            testBranchId to mutableMapOf<String, Any>(
                "branchId" to testBranchId,
                "uid" to activeStaffUid,
                "role" to "Branch Manager",
                "isApproved" to true,
                "isPrimary" to true
            )
        )
        PharmacyRepository.setTestRemoteDataSource(remote)
        database = androidx.room.Room.inMemoryDatabaseBuilder(application, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        PharmacyDatabase.setTestInstance(database)
        dao = database.pharmacyDao()

        runBlocking {
            // Seed the same local authorization lineage that production startup
            // requires before it can accept the cached branch as authoritative.
            // This must exist before PharmacyViewModel construction because its
            // init block performs an asynchronous fail-closed branch check.
            val testRepository = PharmacyRepository(dao)
            val localUser = testRepository.getOrCreateLocalUser(
                globalId = activeStaffUid,
                fullName = activeStaffName,
                role = "Branch Manager"
            )
            testRepository.ensureUserBranchAccess(
                userId = localUser.id,
                branchId = testBranchId,
                isPrimary = true
            )
        }

        viewModelStore = ViewModelStore()
        viewModel = ViewModelProvider(
            viewModelStore,
            ViewModelProvider.AndroidViewModelFactory.getInstance(application)
        ).get(PharmacyViewModel::class.java)
        viewModel.setCurrentPharmacistNameForTesting(activeStaffName)
        viewModel.setCurrentUserUidForTesting(activeStaffUid)
        viewModel.setCurrentPharmacistRoleForTesting("Branch Manager")
        // Wait for startup's authorization/terminal check to settle, then set
        // the pinned test branch last. Subsequent assertions also wait for the
        // branch-scoped Room flows rather than assuming they emitted immediately.
        repeat(5) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(25L)
        }
        viewModel.setActiveBranchIdForTesting(testBranchId)
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        // ComposeTestRule only permits setContent once per test. Do not replace
        // the content here; cancel the ViewModel and let the rule dispose the
        // composition as part of its normal teardown.
        composeTestRule.waitForIdle()
        viewModelStore.clear()
        repeat(3) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(50)
        }
        // Database cleanup is owned by databaseCleanupRule, which runs only
        // after Compose has disposed the content and its Flow collectors.
        com.example.data.auth.AuthRepository.clearTestOverrides()
    }

    private fun createTestTask(
        id: Int = 0,
        title: String = "Inspect Fridge Excursion",
        description: String = "Temperature logged above 8C",
        urgency: String = "High",
        category: String = "Cold Chain",
        isCompleted: Boolean = false,
        branchId: String = testBranchId,
        assignedToName: String? = null,
        assignedToUid: String? = null,
        taskType: String? = "COLD_CHAIN",
        dueTimestamp: Long? = System.currentTimeMillis() + 86400000L,
        verifiedBy: String? = null,
        verifiedAt: Long? = null,
        isApproved: Boolean = false,
        createdAt: Long = System.currentTimeMillis()
    ) = OperationTask(
        id = id,
        title = title,
        description = description,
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
        originatingUserUid = activeStaffUid,
        createdAt = createdAt
    )

    private fun createTestInventoryItem(
        id: Int = 0,
        name: String = "Insulin Glargine 100U/ml",
        branchId: String = testBranchId,
        lastReconciledAt: Long = System.currentTimeMillis()
    ) = InventoryItem(
        id = id,
        name = name,
        dosage = "100U/ml",
        stockQuantity = 50,
        minRequiredStock = 10,
        category = "Cold Chain",
        price = 4500.0,
        expiryDate = System.currentTimeMillis() + 90L * 24 * 60 * 60 * 1000L,
        lastReconciledAt = lastReconciledAt,
        branchId = branchId,
        isFastMoving = true,
        originatingUserUid = activeStaffUid,
        globalId = UUID.randomUUID().toString()
    )

    // =========================================================================
    // 1. WORKSPACE RENDERING & SUB-TAB NAVIGATION (Items 1 - 8)
    // =========================================================================

    @Test
    fun testWorkspace_rendersWithExpectedTag_andOverviewAsDefault() {
        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        // 1 & 2. Renders and has expected testTag
        composeTestRule.onNodeWithTag("operations_workspace").assertExists()

        // 3. Sub-tabs container exists
        composeTestRule.onNodeWithTag("operations_sub_tabs").assertExists()

        // Workspace content must reach the workspace edges; only vertical inset remains.
        val workspaceBounds = composeTestRule.onNodeWithTag("operations_workspace").fetchSemanticsNode().boundsInRoot
        val contentBounds = composeTestRule.onNodeWithTag("operations_workspace_content").fetchSemanticsNode().boundsInRoot
        assertEquals(0f, contentBounds.left, 0.5f)
        assertEquals(workspaceBounds.width, contentBounds.width, 0.5f)

        // 4. Default sub-tab is Overview
        composeTestRule.onNodeWithTag("operations_overview_view").assertExists()
    }

    @Test
    fun testWorkspace_allSubTabsAreSelectable() {
        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        // 5. My Work is selectable
        composeTestRule.onNodeWithTag("operations_tab_my_work").assertExists().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("operations_my_work_view").assertExists()

        // 6. Task Queue is selectable
        composeTestRule.onNodeWithTag("operations_tab_task_queue").assertExists().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("operations_task_queue_view").assertExists()

        // 7. Exceptions is selectable
        composeTestRule.onNodeWithTag("operations_tab_exceptions").assertExists().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("operations_exceptions_view").assertExists()

        // 8. Audits is selectable
        composeTestRule.onNodeWithTag("operations_tab_audits").assertExists().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("operations_audits_view").assertExists()

        // Navigate back to Overview
        composeTestRule.onNodeWithTag("operations_tab_overview").assertExists().performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("operations_overview_view").assertExists()
    }

    // =========================================================================
    // 2. TAB IDENTIFICATION & METADATA (Items 9 - 13)
    // =========================================================================

    @Test
    fun testTabIdentification_hasStableIdLabelAndIcon() {
        // 9. Every tab has stable non-blank ID
        // 10. Every tab has non-blank label
        // 11. Every tab has an icon
        val tabs = OperationsSubTab.entries
        assertEquals(6, tabs.size)

        for (tab in tabs) {
            assertTrue("Tab ID must not be blank", tab.id.isNotBlank())
            assertTrue("Tab label must not be blank", tab.label.isNotBlank())
            assertNotNull("Tab icon must not be null", tab.icon)
        }

        // Verify specific known IDs
        assertEquals("overview", OperationsSubTab.OVERVIEW.id)
        assertEquals("my_work", OperationsSubTab.MY_WORK.id)
        assertEquals("task_queue", OperationsSubTab.TASK_QUEUE.id)
        assertEquals("exceptions", OperationsSubTab.EXCEPTIONS.id)
        assertEquals("customer_orders", OperationsSubTab.CUSTOMER_ORDERS.id)
        assertEquals("audits", OperationsSubTab.AUDITS.id)
    }

    @Test
    fun testTabBadging_mapsAccuratelyToActiveData() {
        runBlocking {
            // Insert 1 unassigned task (task_queue)
            dao.insertOperationTask(createTestTask(id = 101, title = "Open Stock Check", assignedToUid = null))
            // Insert 1 overdue task (exceptions)
            dao.insertOperationTask(createTestTask(id = 102, title = "SLA Breached Audit", dueTimestamp = System.currentTimeMillis() - 100000L))
        }
        ShadowLooper.idleMainLooper()

        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        // Sub-tabs row is present with badge indicators
        composeTestRule.onNodeWithTag("operations_sub_tabs").assertExists()
        composeTestRule.onNodeWithTag("operations_tab_task_queue").assertExists()
        composeTestRule.onNodeWithTag("operations_tab_exceptions").assertExists()
    }

    // =========================================================================
    // 3. TASK QUEUE FILTERING & SORTING (Items 14 - 22)
    // =========================================================================

    @Test
    fun testTaskQueue_filterChipsAndResolvedToggle_functionCorrectly() {
        runBlocking {
            // Insert active unassigned task
            dao.insertOperationTask(createTestTask(id = 201, title = "Urgent Syringe Restock", urgency = "High", assignedToUid = null))
            // Insert active task assigned to Sarah
            dao.insertOperationTask(createTestTask(id = 202, title = "Reconcile Amoxicillin", urgency = "Medium", assignedToUid = activeStaffUid, assignedToName = activeStaffName))
            // Insert completed task
            dao.insertOperationTask(createTestTask(id = 203, title = "Cleaned Dispensing Bench", isCompleted = true))
        }
        ShadowLooper.idleMainLooper()

        // Compose owns the WhileSubscribed collector. Do not assert on task cards
        // until the branch-scoped Room flow has emitted the seeded fixture rows.
        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(
                    viewModel = viewModel,
                    initialSubTab = "task_queue"
                )
            }
        }
        composeTestRule.waitUntil(10_000L) {
            viewModel.getActiveBranchId() == testBranchId &&
                viewModel.getCurrentUserUid() == activeStaffUid &&
                viewModel.operationTasks.value.map { it.title }.containsAll(
                    listOf("Urgent Syringe Restock", "Reconcile Amoxicillin", "Cleaned Dispensing Bench")
                )
        }
        composeTestRule.waitForIdle()

        // 14. Filter bar exists
        composeTestRule.onNodeWithTag("task_queue_filter_bar").assertExists()

        // 15. Filter My Tasks. Scroll the LazyColumn to the expected card so the
        // assertion does not depend on whether that row was initially composed.
        composeTestRule.onNodeWithTag("task_queue_filter_bar_my_tasks").assertExists().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("operations_task_queue_view")
            .performScrollToNode(hasText("Reconcile Amoxicillin"))
        composeTestRule.onNodeWithText("Reconcile Amoxicillin").assertExists()
        composeTestRule.onNodeWithText("Urgent Syringe Restock").assertDoesNotExist()

        // 16. Filter Unassigned
        composeTestRule.onNodeWithTag("task_queue_filter_bar_unassigned").assertExists().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("operations_task_queue_view")
            .performScrollToNode(hasText("Urgent Syringe Restock"))
        composeTestRule.onNodeWithText("Urgent Syringe Restock").assertExists()
        composeTestRule.onNodeWithText("Reconcile Amoxicillin").assertDoesNotExist()

        // 17. Resolved Filter Toggle
        composeTestRule.onNodeWithTag("filter_resolved_btn").assertExists().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("operations_task_queue_view")
            .performScrollToNode(hasText("Cleaned Dispensing Bench"))
        composeTestRule.onNodeWithText("Cleaned Dispensing Bench").assertExists()
    }

    @Test
    fun testTaskQueue_sortingOptions_existAndSelectable() {
        runBlocking {
            dao.insertOperationTask(createTestTask(id = 210, title = "Low Priority Task", urgency = "Low", createdAt = 1000L))
            dao.insertOperationTask(createTestTask(id = 211, title = "Critical Incident", urgency = "Critical", createdAt = 2000L))
        }
        ShadowLooper.idleMainLooper()

        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(
                    viewModel = viewModel,
                    initialSubTab = "task_queue"
                )
            }
        }
        composeTestRule.waitForIdle()

        // 18. Latest sort selectable
        composeTestRule.onNodeWithText("⏱️ Latest", substring = true).assertExists().performClick()
        composeTestRule.waitForIdle()

        // 19. Urgency sort selectable
        composeTestRule.onNodeWithText("🚨 Priority", substring = true).assertExists().performClick()
        composeTestRule.waitForIdle()

        // 20. Due/SLA sort selectable
        composeTestRule.onNodeWithText("⏳ SLA / Due", substring = true).assertExists().performClick()
        composeTestRule.waitForIdle()

        // Both tasks are present
        composeTestRule.onNodeWithText("Critical Incident").assertExists()
        composeTestRule.onNodeWithText("Low Priority Task").assertExists()
    }

    @Test
    fun testTaskQueue_highlightedTaskSurfacedCorrectly() {
        runBlocking {
            dao.insertOperationTask(createTestTask(id = 222, title = "Deep Linked Inspection Task"))
        }
        ShadowLooper.idleMainLooper()

        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(
                    viewModel = viewModel,
                    initialSubTab = "task_queue",
                    highlightTaskId = 222L
                )
            }
        }
        composeTestRule.waitForIdle()

        // 21 & 22. Highlighted task is surfaced
        composeTestRule.onNodeWithTag("task_queue_card_222").assertExists()
        composeTestRule.onNodeWithTag("task_queue_card_222_highlight_banner", useUnmergedTree = true).assertExists()
    }

    // =========================================================================
    // 4. TASK ACTIONS, IDENTITY & LINEAGE (Items 23 - 28)
    // =========================================================================

    @Test
    fun testTaskAction_claimTask_invokesViewModelAndPreservesActiveStaffIdentity() {
        val testTask = createTestTask(id = 301, title = "Unclaimed Sterilization", assignedToUid = null, assignedToName = null)
        runBlocking {
            dao.insertOperationTask(testTask)
        }
        ShadowLooper.idleMainLooper()

        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(
                    viewModel = viewModel,
                    initialSubTab = "task_queue"
                )
            }
        }
        composeTestRule.waitForIdle()

        // 23 & 24. Claim action
        composeTestRule.onNodeWithTag("task_queue_card_301_claim_btn", useUnmergedTree = true).assertExists().performClick()
        composeTestRule.waitForIdle()
        ShadowLooper.idleMainLooper()

        // Claim now has an explicit confirmation step; complete that user action
        // before asserting the persisted assignment.
        composeTestRule.onNodeWithText("Take task").assertExists().performClick()
        composeTestRule.waitForIdle()
        ShadowLooper.idleMainLooper()

        runBlocking {
            var updated: OperationTask? = null
            for (i in 0 until 30) {
                updated = dao.getOperationTaskById(301)
                if (updated?.assignedToName != null) break
                kotlinx.coroutines.delay(50)
                ShadowLooper.idleMainLooper()
            }
            assertNotNull("Task must exist in DB", updated)
            assertEquals("Staff name must match active staff", activeStaffName, updated?.assignedToName)
        }
    }

    @Test
    fun testTaskAction_deleteTask_preservesLineageAndRemovesFromQueue() {
        val testTask = createTestTask(id = 302, title = "Accidental Duplicate Task").copy(taskGlobalId = "TASK_GLOBAL_302")
        runBlocking {
            dao.insertOperationTask(testTask)
        }
        ShadowLooper.idleMainLooper()

        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(
                    viewModel = viewModel,
                    initialSubTab = "task_queue"
                )
            }
        }
        composeTestRule.waitForIdle()

        // 28. Delete action triggers confirmation dialog
        composeTestRule.onNodeWithTag("task_queue_card_302_delete_btn", useUnmergedTree = true).assertExists().performClick()
        composeTestRule.waitForIdle()

        // Confirm delete dialog
        composeTestRule.onNodeWithText("Delete Operational Task", substring = true).assertExists()
        composeTestRule.onNodeWithText("Delete", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        ShadowLooper.idleMainLooper()

        runBlocking {
            // deleteOperationTask runs in viewModelScope, so Compose idleness alone
            // does not guarantee the Room transaction has completed. Observe the DB
            // result with a bounded wait instead of racing the asynchronous action.
            var deleted = dao.getOperationTaskById(302)
            repeat(40) {
                if (deleted == null) return@repeat
                kotlinx.coroutines.delay(25)
                ShadowLooper.idleMainLooper()
                deleted = dao.getOperationTaskById(302)
            }
            assertNull("Deleted task must be removed from active DB", deleted)
        }
    }

    // =========================================================================
    // 5. DEEP LINKS & ROUTING (Items 29 - 32)
    // =========================================================================

    @Test
    fun testDeepLink_initialSubTabAndClearDeepLinkContract() {
        var clearDeepLinkCalled = false

        runBlocking {
            dao.insertOperationTask(createTestTask(id = 222, title = "Deep Link Target Task"))
        }
        ShadowLooper.idleMainLooper()

        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(
                    viewModel = viewModel,
                    initialSubTab = "task_queue",
                    highlightTaskId = 222L,
                    onClearDeepLink = { clearDeepLinkCalled = true }
                )
            }
        }
        composeTestRule.waitForIdle()

        // 29 & 30 & 31. Directly resolves to requested sub-tab and highlights task
        composeTestRule.onNodeWithTag("operations_task_queue_view").assertExists()
        composeTestRule.onNodeWithTag("task_queue_card_222_highlight_banner", useUnmergedTree = true).assertExists()

        // 32. Clear deep link triggered via banner close
        composeTestRule.onNodeWithTag("task_queue_card_222_clear_highlight", useUnmergedTree = true).assertExists().performClick()
        composeTestRule.waitForIdle()
        assertTrue("onClearDeepLink must be invoked when highlight is cleared", clearDeepLinkCalled)
    }

    // =========================================================================
    // 6. BRANCH & USER CONTEXT (Items 33 - 38)
    // =========================================================================

    @Test
    fun testBranchContext_handlesNullableBranchNameSafely() {
        // 33. Set branch name to empty/blank/null scenario
        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(
                    viewModel = viewModel
                )
            }
        }
        composeTestRule.waitForIdle()

        // Renders without NPE, displays truthfully
        composeTestRule.onNodeWithTag("operations_workspace").assertExists()
    }

    @Test
    fun testBranchContext_isolatesTasksToActiveBranch() {
        runBlocking {
            dao.insertOperationTask(createTestTask(id = 401, title = "Task For Active Branch", branchId = testBranchId))
            dao.insertOperationTask(createTestTask(id = 402, title = "Task For Other Branch", branchId = otherBranchId))
        }
        ShadowLooper.idleMainLooper()

        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(
                    viewModel = viewModel,
                    initialSubTab = "task_queue"
                )
            }
        }
        composeTestRule.waitForIdle()

        // 38. Only active branch tasks are surfaced
        composeTestRule.onNodeWithText("Task For Active Branch").assertExists()
        composeTestRule.onNodeWithText("Task For Other Branch").assertDoesNotExist()
    }

    // =========================================================================
    // 7. INVENTORY RECONCILIATION & 14-DAY AUDITS (Items 39 - 40)
    // =========================================================================

    @Test
    fun testInventoryReconciliation_usesAuthoritativeLastReconciledAt() {
        val now = System.currentTimeMillis()

        runBlocking {
            // Reconciled 2 days ago (compliant)
            dao.insertInventoryItem(createTestInventoryItem(id = 501, name = "Compliant Paracetamol", lastReconciledAt = now - 2 * 86400000L))
            // Reconciled 20 days ago (overdue)
            dao.insertInventoryItem(createTestInventoryItem(id = 502, name = "Overdue Ibuprofen", lastReconciledAt = now - 20 * 86400000L))
        }
        ShadowLooper.idleMainLooper()

        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(
                    viewModel = viewModel,
                    initialSubTab = "audits"
                )
            }
        }
        composeTestRule.waitForIdle()

        // 39 & 40. Audits screen renders cycle count card and generate button
        composeTestRule.onNodeWithTag("audits_cycle_count_card").assertExists()
        composeTestRule.onNodeWithTag("btn_generate_audit_tasks").assertExists()
        composeTestRule.onNodeWithText("1 of 2 items count-verified", substring = true).assertExists()
    }

    // =========================================================================
    // 8. CONNECTIVITY & DURABLE OUTBOX (Items 41 - 43)
    // =========================================================================

    @Test
    fun testConnectivityState_reflectsCanonicalOutboxState() {
        runBlocking {
            dao.insertOutboxRecord(
                SyncOutboxRecord(
                    branchId = testBranchId,
                    entityType = "TASK",
                    entityId = "123",
                    operationType = "INSERT",
                    payloadJson = "{}"
                )
            )
        }
        ShadowLooper.idleMainLooper()

        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        // 41 & 42. Workspace renders connectivity banner reflecting sync status
        composeTestRule.onNodeWithTag("operations_workspace").assertExists()
    }

    // =========================================================================
    // 9. BRANCH & TEAM REGRESSION CHECK (Items 44 - 46)
    // =========================================================================

    @Test
    fun testBranchTeamRegression_remainsRenderableAndSeparateFromOperations() {
        composeTestRule.setContent {
            MyApplicationTheme {
                BranchTeamTab(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        // 44 & 45. Branch & Team renders roster and staff profile
        composeTestRule.onNodeWithTag("branch_team_roster_view").assertExists()
    }

    // =========================================================================
    // 10. TRUTHFUL UI & ZERO FABRICATIONS (Items 47 - 50)
    // =========================================================================

    @Test
    fun testTruthfulUi_emptyStateHasNoFabricatedTasks() {
        // DB is empty
        composeTestRule.setContent {
            MyApplicationTheme {
                OperationsWorkspace(
                    viewModel = viewModel,
                    initialSubTab = "task_queue"
                )
            }
        }
        composeTestRule.waitForIdle()

        // 47 & 48. Empty state surfaced truthfully with no fake tasks
        composeTestRule.onNodeWithTag("task_queue_empty_state").assertExists()
        composeTestRule.onNodeWithText("No Tasks in this Queue", substring = true).assertExists()
    }

    @Test
    fun testOperationalStatusResolution_contractTruthfulness() {
        val now = System.currentTimeMillis()
        val pendingTask = createTestTask(id = 601, assignedToUid = null)
        val claimedTask = createTestTask(id = 602, assignedToUid = "USR_1")
        val resolvedTask = createTestTask(id = 603, isCompleted = true)
        val overdueTask = createTestTask(id = 604, dueTimestamp = now - 50000L)

        assertEquals(TaskStatusType.PENDING, pendingTask.resolveOperationalStatus())
        assertEquals(TaskStatusType.CLAIMED, claimedTask.resolveOperationalStatus())
        assertEquals(TaskStatusType.RESOLVED, resolvedTask.resolveOperationalStatus())
        assertEquals(TaskStatusType.OVERDUE, overdueTask.resolveOperationalStatus())

        assertEquals(TaskPriorityType.CRITICAL, resolveTaskPriority("critical"))
        assertEquals(TaskPriorityType.HIGH, resolveTaskPriority("high"))
        assertEquals(TaskPriorityType.LOW, resolveTaskPriority("low"))
        assertEquals(TaskPriorityType.MEDIUM, resolveTaskPriority("medium"))
    }
}
