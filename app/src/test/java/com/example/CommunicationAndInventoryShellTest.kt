package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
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

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var viewModel: PharmacyViewModel

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        database = PharmacyDatabase.getDatabase(context as Application)
        dao = database.pharmacyDao()
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
        viewModel = PharmacyViewModel(context as Application)
    }

    @After
    fun tearDown() {
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
        }
    }

    // -------------------------------------------------------------
    // REQUIREMENT 1: Communication renders inside operational shell layout correctly
    // -------------------------------------------------------------
    @Test
    fun communicationWorkspaceRendersWithinOperationalShellWithBackContract() {
        var navigatedBack = false

        composeTestRule.setContent {
            MyApplicationTheme {
                CommunicationWorkspaceScreen(
                    viewModel = viewModel,
                    onNavigateBack = { navigatedBack = true }
                )
            }
        }
        composeTestRule.waitForIdle()

        // Shell-level navigation and primary action controls exist
        composeTestRule.onNodeWithTag("comm_workspace_back_button").assertExists().assertHasClickAction()
        composeTestRule.onNodeWithTag("comm_workspace_new_message_btn").assertExists().assertHasClickAction()

        // Workflow tabs are present
        composeTestRule.onNodeWithTag("tab_workflow_engine").assertExists()
        composeTestRule.onNodeWithTag("tab_approvals_queue").assertExists()
        composeTestRule.onNodeWithTag("tab_audit_trail").assertExists()

        // Back button contract properly triggers back navigation
        composeTestRule.onNodeWithTag("comm_workspace_back_button").performClick()
        assertTrue("Back button must invoke onNavigateBack resolving to home", navigatedBack)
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
        composeTestRule.onNodeWithText("COMMUNICATION").assertExists()
        composeTestRule.onNodeWithText("Communication Workspace").assertExists()
        composeTestRule.onNodeWithText("New Message").assertExists()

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

        // Primary action button exists with proper test tag and invokes callback
        val addButton = composeTestRule.onNodeWithTag("add_medicine_button")
        addButton.assertExists()
        addButton.performClick()
        assertTrue("Add Product button must invoke onAddNewProduct callback", addProductClicked)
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

        // Truthful offline banner is displayed
        composeTestRule.onNodeWithTag("inventory_connectivity_banner").assertExists()
        composeTestRule.onNodeWithText("Working offline", substring = true).assertExists()
    }

    @Test
    fun inventoryDisplaysQueuedChangesBannerWhenOnlineWithPendingRecords() {
        val testBranch = "TEST_BRANCH_INV"
        viewModel.setActiveBranchIdForTesting(testBranch)
        viewModel.setOnlineForTesting(true)

        // Add pending outbox item for inventory
        runBlocking {
            dao.insertOutboxRecord(
                SyncOutboxRecord(
                    branchId = testBranch,
                    entityType = "INVENTORY",
                    entityId = "item_123",
                    operationType = "UPSERT",
                    payloadJson = "{}"
                )
            )
        }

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

        // Banner shows queued changes, NOT "Working offline" and NOT collapsing to simple "Online"
        composeTestRule.onNodeWithTag("inventory_connectivity_banner").assertExists()
        composeTestRule.onNodeWithText("changes queued", substring = true).assertExists()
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

        // Starting a new communication returns to workflow tab
        composeTestRule.onNodeWithTag("comm_workspace_new_message_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tab_workflow_engine").assertIsSelected()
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
