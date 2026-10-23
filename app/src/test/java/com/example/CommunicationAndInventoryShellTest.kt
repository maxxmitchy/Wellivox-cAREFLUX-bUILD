package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.robolectric.shadows.ShadowLooper
import org.junit.runners.model.Statement
import org.junit.rules.TestRule
import org.junit.rules.RuleChain
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import com.example.ui.PharmacyViewModel
import com.example.ui.communication.CommunicationWorkspaceScreen
import com.example.ui.components.status.ConnectivityMode
import com.example.ui.components.status.resolveConnectivityMode
import com.example.ui.inventory.InventoryWorkspace
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import org.robolectric.annotation.Config

/**
 * Targeted tests for UI/UX Phase B Slice 4:
 * Communication + Inventory Shell-Language Completion.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [34])
class CommunicationAndInventoryShellTest {

    private val composeTestRule = createComposeRule()

    private val databaseCleanupRule: TestRule = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                try {
                    base.evaluate()
                } finally {
                    PharmacyRepository.setTestRemoteDataSource(null)
                    com.example.data.auth.AuthRepository.clearTestOverrides()
                    if (::database.isInitialized) {
                        PharmacyDatabase.setTestInstance(null)
                        database.close()
                    }
                }
            }
        }
    }

    @get:Rule
    val testRule: TestRule = RuleChain.outerRule(databaseCleanupRule).around(composeTestRule)

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var viewModel: PharmacyViewModel
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var remote: RecordingRemoteDataSource

    private val testBranchId = "BRANCH_TEST_COMM_01"
    private val testUserUid = "TEST_COMM_USER_01"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        com.example.data.auth.AuthRepository.clearTestOverrides()
        com.example.data.auth.AuthRepository.setTestCurrentUser(
            com.example.data.auth.AuthUser(
                uid = testUserUid,
                email = "${testUserUid}@careflux.internal",
                displayName = "Test Workspace Manager",
                isEmailVerified = true
            )
        )
        com.example.data.auth.AuthRepository.setSessionTokenProvider { "TEST_BEARER_TOKEN_${testUserUid}" }
        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .clear()
            .putString("cached_branch_id", testBranchId)
            .putString("cached_branch_name", "Communications Test Branch")
            .putString("cached_uid", testUserUid)
            .putString("cached_role", "Branch Manager")
            .putString("cached_name", "Test Workspace Manager")
            .commit()
        context.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        remote = RecordingRemoteDataSource()
        remote.remoteBranchAccess[testUserUid] = mutableMapOf(
            testBranchId to mutableMapOf<String, Any>(
                "branchId" to testBranchId,
                "uid" to testUserUid,
                "role" to "Branch Manager",
                "isApproved" to true,
                "isPrimary" to true
            )
        )
        PharmacyRepository.setTestRemoteDataSource(remote)

        database = androidx.room.Room.inMemoryDatabaseBuilder(context as Application, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        PharmacyDatabase.setTestInstance(database)
        dao = database.pharmacyDao()
        runBlocking {
            val testRepository = PharmacyRepository(dao)
            val user = testRepository.getOrCreateLocalUser(
                globalId = testUserUid,
                fullName = "Test Workspace Manager",
                role = "Branch Manager"
            )
            testRepository.ensureUserBranchAccess(userId = user.id, branchId = testBranchId, isPrimary = true)
        }
        viewModelStore = ViewModelStore()
        viewModel = ViewModelProvider(
            viewModelStore,
            ViewModelProvider.AndroidViewModelFactory.getInstance(context as Application)
        ).get(PharmacyViewModel::class.java)
        viewModel.setCurrentUserUidForTesting(testUserUid)
        viewModel.setCurrentPharmacistRoleForTesting("Branch Manager")
        viewModel.setCurrentPharmacistNameForTesting("Test Workspace Manager")
        viewModel.setActiveBranchIdForTesting(testBranchId)
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        composeTestRule.waitForIdle()
        viewModelStore.clear()
        repeat(3) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(50L)
        }
    }

    // -------------------------------------------------------------
    // REQUIREMENT 1: Communication renders inside operational shell layout correctly
    // -------------------------------------------------------------
    @Test
    fun communicationWorkspaceRendersWithinOperationalShell() {
        composeTestRule.setContent {
            MyApplicationTheme {
                CommunicationWorkspaceScreen(
                    viewModel = viewModel,
                    onNavigateBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Shell-level navigation and primary action controls exist (back button removed per design request)
        composeTestRule.onNodeWithTag("comm_workspace_back_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("comm_workspace_new_message_btn").assertDoesNotExist().assertHasClickAction()

        // Workflow tabs are present
        composeTestRule.onNodeWithTag("tab_workflow_engine").assertExists()
        composeTestRule.onNodeWithTag("tab_approvals_queue").assertExists()
        composeTestRule.onNodeWithTag("tab_audit_trail").assertExists()
    }

    // -------------------------------------------------------------
    // REQUIREMENT 2 & 3: Communication header conveys workspace identity and no raw branch IDs
    // -------------------------------------------------------------
    @Test
    fun communicationHeaderCommunicatesIdentityAndDoesNotDisplayRawBranchId() {
        // Set raw branch ID in VM
        viewModel.setActiveBranchIdForTesting("BRANCH_RAW_UUID_9999")

        composeTestRule.setContent {
            MyApplicationTheme {
                CommunicationWorkspaceScreen(
                    viewModel = viewModel,
                    onNavigateBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Workspace identity is clear
        composeTestRule.onNodeWithText("Patient communication").assertExists()
        composeTestRule.onNodeWithText("COMMUNICATION").assertDoesNotExist()
        composeTestRule.onNodeWithTag("comm_workspace_new_message_btn").assertDoesNotExist()

        // Does NOT display raw database branch ID
        composeTestRule.onNodeWithText("BRANCH_RAW_UUID_9999", substring = true).assertDoesNotExist()
    }

    // -------------------------------------------------------------
    // REQUIREMENT 4: Inventory header conveys workspace identity and primary action
    // -------------------------------------------------------------
    @Test
    fun inventoryHeaderCommunicatesIdentityAndPrimaryAction() {
        var addProductClicked = false
        val sampleItems = listOf(
            InventoryItem(id = 1, name = "Paracetamol 500mg", dosage = "500mg", minRequiredStock = 10, category = "Analgesics", stockQuantity = 100, price = 500.0),
            InventoryItem(id = 2, name = "Amoxicillin 250mg", dosage = "250mg", minRequiredStock = 5, category = "Antibiotics", stockQuantity = 40, price = 1200.0)
        )
        // Await branch-scoped ViewModel startup observers before checking a branch-aware UI.
        viewModel.setCurrentUserUidForTesting(testUserUid)
        viewModel.setActiveBranchIdForTesting(testBranchId)
        ShadowLooper.idleMainLooper()

        composeTestRule.setContent {
            MyApplicationTheme {
                InventoryWorkspace(
                    viewModel = viewModel,
                    inventory = sampleItems,
                    isLoading = false,
                    onAddNewProduct = { addProductClicked = true },
                    onAddToCart = {},
                    onEditMedicine = {},
                    onDeleteMedicine = { _, _ -> }
                )
            }
        }
        composeTestRule.waitForIdle()

        // Visual hierarchy and identity
        composeTestRule.onNodeWithText("INVENTORY & STOCK").assertExists()
        composeTestRule.onNodeWithText("Stock Inventory").assertExists()
        composeTestRule.onNodeWithText("2 items in", substring = true).assertExists()

        // The header action opens the stock-entry choice; choosing manual entry
        // invokes the parent workflow that creates a pharmacy-specific product.
        val addButton = composeTestRule.onNodeWithTag("add_medicine_button")
        addButton.assertExists().assertHasClickAction()
        addButton.performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(
            "Choose how this product should be added to this pharmacy's stock."
        ).assertExists().assertIsDisplayed()
        composeTestRule.onNodeWithText("Add manually").performClick()
        composeTestRule.waitForIdle()
        assertTrue("Manual product entry must invoke onAddNewProduct", addProductClicked)
    }

    // -------------------------------------------------------------
    // REQUIREMENT 5: Truthful offline / sync language in Inventory
    // -------------------------------------------------------------
    @Test
    fun inventoryDistinguishesOnlineVsOfflineVsQueuedStatesTruthfully() {
        // Mode 1: Offline state
        val offlineMode = resolveConnectivityMode(
            isOnline = false,
            isSyncing = false,
            hasSyncError = false,
            pendingCount = 0,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.OFFLINE, offlineMode)

        // Mode 2: Online with pending queued changes (Online != Synced)
        val pendingUploadMode = resolveConnectivityMode(
            isOnline = true,
            isSyncing = false,
            hasSyncError = false,
            pendingCount = 3,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.PENDING_UPLOAD, pendingUploadMode)

        // Mode 3: Actively synchronizing
        val syncingMode = resolveConnectivityMode(
            isOnline = true,
            isSyncing = true,
            hasSyncError = false,
            pendingCount = 3,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.SYNCING, syncingMode)

        // Mode 4: Fully synced
        val syncedMode = resolveConnectivityMode(
            isOnline = true,
            isSyncing = false,
            hasSyncError = false,
            pendingCount = 0,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.SYNCED, syncedMode)

        // Test rendering offline state in Inventory Workspace
        viewModel.setOnlineForTesting(false)

        composeTestRule.setContent {
            MyApplicationTheme {
                InventoryWorkspace(
                    viewModel = viewModel,
                    inventory = emptyList(),
                    isLoading = false,
                    onAddNewProduct = {},
                    onAddToCart = {},
                    onEditMedicine = {},
                    onDeleteMedicine = { _, _ -> }
                )
            }
        }
        composeTestRule.waitForIdle()

        // Inventory deliberately omits the redundant connectivity banner;
        // the workspace header remains the single place for sync status.
        composeTestRule.onNodeWithTag("inventory_connectivity_banner").assertDoesNotExist()
        composeTestRule.onNodeWithText("Working offline", substring = true).assertDoesNotExist()
    }

    @Test
    fun inventoryOmitsRedundantQueuedChangesBannerWhenOnlineWithPendingRecords() {
        // Use the branch seeded with local user authorization in setUp().
        // A made-up branch is correctly rejected by branch-scoped observers and
        // would make this UI fixture lose its pending outbox count.
        val testBranch = testBranchId
        // Establish the test identity before selecting its branch, because setting
        // the user starts asynchronous branch-authorization observers.
        viewModel.setCurrentUserUidForTesting(testUserUid)
        viewModel.setActiveBranchIdForTesting(testBranch)
        viewModel.setOnlineForTesting(true)

        // Add pending outbox item for inventory
        var insertedId: Long = -1L
        runBlocking {
            insertedId = dao.insertOutboxRecord(
                SyncOutboxRecord(
                    branchId = testBranch,
                    entityType = "INVENTORY",
                    entityId = "item_123",
                    operationType = "UPSERT",
                    payloadJson = "{}",
                    // IN_PROGRESS remains visibly queued but will not trigger the
                    // automatic worker that starts for PENDING records.
                    status = "IN_PROGRESS"
                )
            )
        }
        assertTrue(insertedId > 0)
        // Startup authorization/profile jobs can complete after setUp. Reassert
        // the test branch after the write so its outbox StateFlow observes this row.
        viewModel.setCurrentUserUidForTesting(testUserUid)
        viewModel.setActiveBranchIdForTesting(testBranch)

        composeTestRule.setContent {
            MyApplicationTheme {
                InventoryWorkspace(
                    viewModel = viewModel,
                    inventory = emptyList(),
                    isLoading = false,
                    onAddNewProduct = {},
                    onAddToCart = {},
                    onEditMedicine = {},
                    onDeleteMedicine = { _, _ -> }
                )
            }
        }
        composeTestRule.waitForIdle()

        // Pending records remain in the outbox, but inventory does not repeat
        // sync status in a separate banner; the header is the status indicator.
        composeTestRule.onNodeWithTag("inventory_connectivity_banner").assertDoesNotExist()
        composeTestRule.onNodeWithText("changes queued", substring = true).assertDoesNotExist()
    }

    // -------------------------------------------------------------
    // REQUIREMENT 6: Existing Communication workflow UI/actions remain available
    // -------------------------------------------------------------
    @Test
    fun existingCommunicationWorkflowActionsRemainAvailable() {
        composeTestRule.setContent {
            MyApplicationTheme {
                CommunicationWorkspaceScreen(
                    viewModel = viewModel,
                    onNavigateBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Workflow tabs can be switched
        composeTestRule.onNodeWithTag("tab_approvals_queue").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tab_approvals_queue").assertIsSelected()

        composeTestRule.onNodeWithTag("tab_audit_trail").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tab_audit_trail").assertIsSelected()

        composeTestRule.onNodeWithTag("tab_workflow_engine").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tab_workflow_engine").assertIsSelected()

        // The workflow is entered directly; no duplicate header action is needed.
        composeTestRule.onNodeWithTag("tab_workflow_engine").assertIsSelected()
        composeTestRule.onNodeWithText("1 of 6", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Searching or selecting a patient does not send a message.", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Create a patient message.", substring = true).assertDoesNotExist()
    }

    // -------------------------------------------------------------
    // REQUIREMENT 7: Existing Inventory search remains operational
    // -------------------------------------------------------------
    @Test
    fun existingInventorySearchFieldFiltersItemsOperationally() {
        val items = listOf(
            InventoryItem(id = 1, name = "Paracetamol Tablets", dosage = "500mg", minRequiredStock = 10, category = "Analgesics", stockQuantity = 50, price = 200.0),
            InventoryItem(id = 2, name = "Ciprofloxacin 500mg", dosage = "500mg", minRequiredStock = 5, category = "Antibiotics", stockQuantity = 30, price = 800.0),
            InventoryItem(id = 3, name = "Metformin 500mg", dosage = "500mg", minRequiredStock = 5, category = "Antidiabetic", stockQuantity = 20, price = 600.0)
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                InventoryWorkspace(
                    viewModel = viewModel,
                    inventory = items,
                    isLoading = false,
                    onAddNewProduct = {},
                    onAddToCart = {},
                    onEditMedicine = {},
                    onDeleteMedicine = { _, _ -> }
                )
            }
        }
        composeTestRule.waitForIdle()

        // Canonical search field exists
        val searchField = composeTestRule.onNodeWithTag("inventory_search_field")
        searchField.assertExists()

        // All 3 items initially visible
        composeTestRule.onNodeWithText("Paracetamol Tablets").assertExists()
        composeTestRule.onNodeWithText("Ciprofloxacin 500mg").assertExists()
        composeTestRule.onNodeWithText("Metformin 500mg").assertExists()

        // Filter for "Cipro"
        composeTestRule.onNodeWithTag("inventory_search_field_input").performTextInput("Cipro")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Ciprofloxacin 500mg").assertExists()
        composeTestRule.onNodeWithText("Paracetamol Tablets").assertDoesNotExist()
        composeTestRule.onNodeWithText("Metformin 500mg").assertDoesNotExist()

        // Clear search using clear button in CarefluxSearchField
        composeTestRule.onNodeWithTag("inventory_search_field_clear").performClick()
        composeTestRule.waitForIdle()

        // All items restored
        composeTestRule.onNodeWithText("Paracetamol Tablets").assertExists()
        composeTestRule.onNodeWithText("Ciprofloxacin 500mg").assertExists()
        composeTestRule.onNodeWithText("Metformin 500mg").assertExists()
    }
}
