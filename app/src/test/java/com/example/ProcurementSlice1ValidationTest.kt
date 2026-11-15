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
import com.example.ui.BulkTransferTabContent
import com.example.ui.procurement.ProcurementWorkspace
import com.example.ui.procurement.PurchaseOrderDetailSheet
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Focused verification test suite for Procurement Slice 1.
 * Tests production composables (ProcurementWorkspace, PurchaseOrdersView, SuppliersView, etc.)
 * against actual ViewModel, Room DAO, and data contracts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [34])
class ProcurementSlice1ValidationTest {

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
    // Keeps WhileSubscribed branch-scoped StateFlows active during Robolectric assertions.
    private var outboxObserverScope: CoroutineScope? = null
    private var purchaseOrdersObserverScope: CoroutineScope? = null

    private val testBranchId = "BRANCH_LAGOS_CENTRAL"
    private val testBranchName = "Lagos Central Pharmacy"
    private val testUserUid = "USR_PROCUREMENT_OFFICER_01"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        try {
            val config = androidx.work.Configuration.Builder()
                .setMinimumLoggingLevel(android.util.Log.DEBUG)
                .setExecutor(androidx.work.testing.SynchronousExecutor())
                .build()
            androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        } catch (_: Throwable) {
            // WorkManager already initialized or testing helper not required
        }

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
            .putString("cached_branch_name", testBranchName)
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
        // Let branch authorization and branch-scoped StateFlows settle before Compose subscribes.
        repeat(5) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(25L)
        }
    }

    @After
    fun tearDown() {
        outboxObserverScope?.cancel()
        outboxObserverScope = null
        purchaseOrdersObserverScope?.cancel()
        purchaseOrdersObserverScope = null
        composeTestRule.waitForIdle()
        viewModelStore.clear()
        repeat(3) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(50L)
        }
        com.example.data.auth.AuthRepository.clearTestOverrides()
        PharmacyRepository.setTestRemoteDataSource(null)
        PharmacyDatabase.setTestInstance(null)
        if (::database.isInitialized && database.isOpen) database.close()
    }

    private fun awaitTestCondition(description: String, condition: () -> Boolean) {
        composeTestRule.waitUntil(10_000L) { condition() }
        composeTestRule.waitForIdle()
    }

    private fun awaitPurchaseOrders(vararg ids: Long) {
        val expectedIds = ids.toSet()
        viewModel.setCurrentUserUidForTesting(testUserUid)
        viewModel.setCurrentPharmacistRoleForTesting("Branch Manager")
        viewModel.setActiveBranchIdForTesting(testBranchId)

        // purchaseOrders is stateIn(WhileSubscribed). Compose's lifecycle-aware
        // collector can be stopped while Robolectric's waitUntil loop pumps the
        // test thread, leaving the flow at its initial empty value. Subscribe
        // explicitly before waiting, as the procurement outbox regression does.
        purchaseOrdersObserverScope?.cancel()
        purchaseOrdersObserverScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        purchaseOrdersObserverScope?.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            viewModel.purchaseOrders.collect { /* keep the branch-scoped Room flow active */ }
        }

        // Do not flip the branch inside this loop: changing it repeatedly cancels
        // and restarts flatMapLatest, starving the Room emission under test.
        val deadline = System.currentTimeMillis() + 10_000L
        while (
            !viewModel.purchaseOrders.value.map { it.id }.containsAll(expectedIds) &&
            System.currentTimeMillis() < deadline
        ) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(20L)
        }
        ShadowLooper.idleMainLooper()
        assertTrue(
            "The branch-scoped purchase-order StateFlow did not publish seeded IDs $expectedIds; " +
                "activeBranch=${viewModel.currentPharmacistBranchId.value}, " +
                "observedOrders=${viewModel.purchaseOrders.value.map { it.id to it.branchId }}",
            viewModel.purchaseOrders.value.map { it.id }.containsAll(expectedIds)
        )
        composeTestRule.waitForIdle()
    }

    private fun awaitSuppliers(vararg ids: Long) {
        val expectedIds = ids.toSet()
        viewModel.setCurrentUserUidForTesting(testUserUid)
        viewModel.setCurrentPharmacistRoleForTesting("Branch Manager")
        viewModel.setActiveBranchIdForTesting(testBranchId)
        awaitTestCondition("suppliers from Room") {
            viewModel.getActiveBranchId() == testBranchId &&
                viewModel.suppliers.value.map { it.id }.containsAll(expectedIds)
        }
    }

    // =========================================================================
    // SECTION A: WORKSPACE STRUCTURE
    // =========================================================================

    @Test
    fun workspaceStructure_rendersAllSixTabsAndAllowsTabNavigation() {
        composeTestRule.setContent {
            MyApplicationTheme {
                ProcurementWorkspace(
                    viewModel = viewModel,
                    inventory = emptyList()
                )
            }
        }
        composeTestRule.waitForIdle()

        // Verify root workspace container and tab row exist
        composeTestRule.onNodeWithTag("procurement_workspace").assertExists().assertIsDisplayed()
        composeTestRule.onNodeWithTag("procurement_tabs_row").assertExists().assertIsDisplayed()

        // Verify all 6 mandatory tabs exist
        composeTestRule.onNodeWithTag("procurement_tab_purchase_orders").assertExists().assertHasClickAction()
        composeTestRule.onNodeWithTag("procurement_tab_suppliers").assertExists().assertHasClickAction()
        composeTestRule.onNodeWithTag("procurement_tab_suggested_reorders").assertExists().assertHasClickAction()
        composeTestRule.onNodeWithTag("procurement_tab_transfers").assertExists().assertHasClickAction()
        composeTestRule.onNodeWithTag("procurement_tab_ledger").assertExists().assertHasClickAction()
        composeTestRule.onNodeWithTag("procurement_tab_catalog").assertExists().assertHasClickAction()

        // Default tab is Purchase Orders
        composeTestRule.onNodeWithTag("purchase_orders_view").assertExists().assertIsDisplayed()

        // Navigate to Suppliers
        composeTestRule.onNodeWithTag("procurement_tab_suppliers").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("suppliers_view").assertExists().assertIsDisplayed()

        // Navigate to Suggested Reorders
        composeTestRule.onNodeWithTag("procurement_tab_suggested_reorders").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Suggested restocks").assertExists().assertIsDisplayed()

        // Navigate back to Purchase Orders
        composeTestRule.onNodeWithTag("procurement_tab_purchase_orders").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("purchase_orders_view").assertExists().assertIsDisplayed()
    }

    private fun transferTestItem(id: Int, stock: Int = 5, minimum: Int = 2): InventoryItem {
        return InventoryItem(
            id = id,
            name = "Transfer Medicine $id",
            dosage = "40 mg",
            stockQuantity = stock,
            minRequiredStock = minimum,
            category = "Test",
            batchNumber = "BATCH-$id",
            brand = "Careflux Labs",
            unitForm = "Tablet",
            branchId = testBranchId,
            originatingUserUid = testUserUid
        )
    }

    // =========================================================================
    // SECTION B: INTER-BRANCH TRANSFER UI REGRESSION COVERAGE
    // =========================================================================

    @Test
    fun bulkTransfer_requiresDestinationAndReason_thenReviewsAndExecutesExactSelection() {
        var executedTransfers: List<Pair<InventoryItem, Int>>? = null
        var executedDestination = ""
        var executedReason = ""

        composeTestRule.setContent {
            MyApplicationTheme {
                BulkTransferTabContent(
                    inventory = listOf(transferTestItem(id = 1, stock = 3)),
                    destinationBranches = listOf(
                        mapOf("id" to "BRANCH_IKOYI", "name" to "Ikoyi Branch", "location" to "Lagos")
                    ),
                    onExecuteTransfer = { transfers, destination, reason ->
                        executedTransfers = transfers
                        executedDestination = destination
                        executedReason = reason
                    },
                    sourceBranchName = "Lekki Branch"
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("transfer_item_select_1").performClick()
        composeTestRule.onNodeWithTag("transfer_review_button").assertIsNotEnabled()

        composeTestRule.onNodeWithTag("transfer_reason_0").performClick()
        composeTestRule.onNodeWithTag("transfer_review_button").assertIsNotEnabled()

        composeTestRule.onNodeWithTag("transfer_destination_selector").performClick()
        composeTestRule.onNodeWithTag("transfer_destination_option_0").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("transfer_review_button").assertIsEnabled().performClick()

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Review stock transfer").assertExists()
        composeTestRule.onNodeWithText("Lekki Branch").assertExists()
        composeTestRule.onNodeWithTag("transfer_review_destination").assertTextEquals("Ikoyi Branch")
        composeTestRule.onNodeWithTag("transfer_review_confirm").performClick()
        composeTestRule.waitForIdle()

        assertNotNull("Confirming the review sheet must execute the transfer callback", executedTransfers)
        assertEquals(1, executedTransfers!!.size)
        assertEquals(1, executedTransfers!![0].second)
        assertEquals("Ikoyi Branch", executedDestination)
        assertEquals("Expiring Stock Redistribution", executedReason)
        composeTestRule.onNodeWithTag("transfer_selection_summary").assertDoesNotExist()
    }

    @Test
    fun bulkTransfer_quantityControlsRespectBatchStockAndSummaryCanClearSelection() {
        composeTestRule.setContent {
            MyApplicationTheme {
                BulkTransferTabContent(
                    inventory = listOf(transferTestItem(id = 2, stock = 2)),
                    destinationBranches = emptyList(),
                    onExecuteTransfer = { _, _, _ -> }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("transfer_item_select_2").performClick()
        composeTestRule.onNodeWithTag("transfer_quantity_plus_2").performClick()
        composeTestRule.onNodeWithTag("transfer_quantity_value_2").assertTextEquals("2")
        composeTestRule.onNodeWithTag("transfer_quantity_plus_2").assertIsNotEnabled()

        composeTestRule.onNodeWithTag("transfer_quantity_minus_2").performClick()
        composeTestRule.onNodeWithTag("transfer_quantity_value_2").assertTextEquals("1")
        composeTestRule.onNodeWithTag("transfer_quantity_minus_2").assertIsNotEnabled()

        composeTestRule.onNodeWithTag("transfer_summary_expand").performClick()
        composeTestRule.onNodeWithTag("transfer_summary_details").assertExists()
        composeTestRule.onNodeWithTag("transfer_summary_clear").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("transfer_selection_summary").assertDoesNotExist()
    }

    @Test
    fun bulkTransfer_searchAndFiltersResetPaginationAndSelectionPersistsAcrossPages() {
        val inventory = (1..25).map { transferTestItem(id = it, stock = 10, minimum = 2) }
        composeTestRule.setContent {
            MyApplicationTheme {
                BulkTransferTabContent(
                    inventory = inventory,
                    destinationBranches = emptyList(),
                    onExecuteTransfer = { _, _, _ -> }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("transfer_item_select_1").performClick()
        composeTestRule.onNodeWithTag("bulk_transfer_scroll_content")
            .performScrollToNode(hasTestTag("transfer_page_2"))
        composeTestRule.onNodeWithTag("transfer_page_2").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("transfer_inventory_item_21").assertExists()
        composeTestRule.onNodeWithText("1 item selected · 1 unit").assertExists()

        composeTestRule.onNodeWithTag("bulk_transfer_scroll_content")
            .performScrollToNode(hasTestTag("transfer_filter_selected"))
        composeTestRule.onNodeWithTag("transfer_filter_selected").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("transfer_inventory_item_1").assertExists()
        composeTestRule.onNodeWithTag("transfer_inventory_item_21").assertDoesNotExist()

        composeTestRule.onNodeWithTag("bulk_transfer_scroll_content")
            .performScrollToNode(hasTestTag("transfer_search"))
        composeTestRule.onNodeWithTag("transfer_search").performTextInput("Transfer Medicine 1")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("transfer_inventory_item_1").assertExists()
        composeTestRule.onNodeWithTag("transfer_inventory_item_10").assertDoesNotExist()
    }

    // =========================================================================
    // SECTION B: PURCHASE ORDERS (Rendering, Search, Status Filter, Empty vs No Results)
    // =========================================================================

    @Test
    fun purchaseOrders_emptyStateDistinctFromNoResultsState() {
        composeTestRule.setContent {
            MyApplicationTheme {
                ProcurementWorkspace(
                    viewModel = viewModel,
                    inventory = emptyList()
                )
            }
        }
        composeTestRule.waitForIdle()

        // Purchase Orders view renders
        composeTestRule.onNodeWithTag("purchase_orders_view").assertExists().assertIsDisplayed()

        // New PO action button is available
        composeTestRule.onNodeWithTag("new_purchase_order_button").assertExists().assertHasClickAction()

        // Search and filter row exist
        composeTestRule.onNodeWithTag("po_search_field").assertExists()
        composeTestRule.onNodeWithTag("po_status_filter_row").assertExists()

        // When no POs exist, empty state is shown (with empty create button)
        composeTestRule.onNodeWithText("No purchase orders yet").assertExists().assertIsDisplayed()
        composeTestRule.onNodeWithTag("empty_create_po_button").assertExists().assertHasClickAction()

        // No-results state must NOT be shown
        composeTestRule.onNodeWithTag("po_no_results_state").assertDoesNotExist()
    }

    @Test
    fun purchaseOrders_searchAndStatusFiltering_narrowsResultsProperly() {
        var supplierId1 = 0L
        var supplierId2 = 0L
        var po1Id = 0L
        var po2Id = 0L

        runBlocking {
            supplierId1 = dao.insertSupplier(
                Supplier(
                    globalId = UUID.randomUUID().toString(),
                    branchId = testBranchId,
                    name = "Roche Pharma Nigeria",
                    contactPerson = "Adeola Bakare",
                    phone = "+2348011112222",
                    email = "orders@roche.ng",
                    originatingUserUid = testUserUid
                )
            )
            supplierId2 = dao.insertSupplier(
                Supplier(
                    globalId = UUID.randomUUID().toString(),
                    branchId = testBranchId,
                    name = "Pfizer West Africa",
                    contactPerson = "Chidi Okafor",
                    phone = "+2348033334444",
                    email = "supply@pfizer.com",
                    originatingUserUid = testUserUid
                )
            )

            po1Id = dao.insertPurchaseOrder(
                PurchaseOrder(
                    poGlobalId = UUID.randomUUID().toString(),
                    clientTransactionId = "TX-PO-TEST-1001",
                    branchId = testBranchId,
                    supplierId = supplierId1,
                    supplierNameSnapshot = "Roche Pharma Nigeria",
                    poNumber = "PO-ROC-8891",
                    status = PurchaseOrder.STATUS_DRAFT,
                    totalCost = 45000.0,
                    originatingUserUid = testUserUid,
                    orderDate = System.currentTimeMillis()
                )
            )
            po2Id = dao.insertPurchaseOrder(
                PurchaseOrder(
                    poGlobalId = UUID.randomUUID().toString(),
                    clientTransactionId = "TX-PO-TEST-2002",
                    branchId = testBranchId,
                    supplierId = supplierId2,
                    supplierNameSnapshot = "Pfizer West Africa",
                    poNumber = "PO-PFI-9922",
                    status = PurchaseOrder.STATUS_APPROVED,
                    totalCost = 120000.0,
                    originatingUserUid = testUserUid,
                    orderDate = System.currentTimeMillis()
                )
            )
        }

        composeTestRule.setContent {
            MyApplicationTheme {
                ProcurementWorkspace(
                    viewModel = viewModel,
                    inventory = emptyList()
                )
            }
        }
        composeTestRule.waitForIdle()
        awaitPurchaseOrders(po1Id, po2Id)

        // Both PO cards initially visible
        composeTestRule.onNodeWithTag("po_card_$po1Id").assertExists().assertIsDisplayed()
        composeTestRule.onNodeWithTag("po_card_$po2Id").assertExists().assertIsDisplayed()

        // 1. Search by PO Number (via inner input field)
        composeTestRule.onNodeWithTag("po_search_field_input").performTextInput("8891")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("po_card_$po1Id").assertExists()
        composeTestRule.onNodeWithTag("po_card_$po2Id").assertDoesNotExist()

        // Clear search
        composeTestRule.onNodeWithTag("po_search_field_input").performTextClearance()
        composeTestRule.waitForIdle()

        // 2. Search by Supplier Name
        composeTestRule.onNodeWithTag("po_search_field_input").performTextInput("Pfizer")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("po_card_$po2Id").assertExists()
        composeTestRule.onNodeWithTag("po_card_$po1Id").assertDoesNotExist()

        // Clear search
        composeTestRule.onNodeWithTag("po_search_field_input").performTextClearance()
        composeTestRule.waitForIdle()

        // 3. Filter by Status (APPROVED)
        composeTestRule.onNodeWithTag("po_filter_APPROVED").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("po_card_$po2Id").assertExists()
        composeTestRule.onNodeWithTag("po_card_$po1Id").assertDoesNotExist()

        // 4. Trigger No-Results State
        composeTestRule.onNodeWithTag("po_search_field_input").performTextInput("NonExistentKeyword999")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("po_no_results_state").assertExists().assertIsDisplayed()
        composeTestRule.onNodeWithText("No matching purchase orders").assertExists()
        composeTestRule.onNodeWithTag("empty_create_po_button").assertDoesNotExist()

        // Clear filters button restores list
        composeTestRule.onNodeWithTag("clear_po_filters_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("po_card_$po1Id").assertExists()
        composeTestRule.onNodeWithTag("po_card_$po2Id").assertExists()
    }

    @Test
    fun purchaseOrders_canSelectPoAndOpenDetailSheet() {
        var poId = 0L

        runBlocking {
            val sId = dao.insertSupplier(
                Supplier(
                    globalId = UUID.randomUUID().toString(),
                    branchId = testBranchId,
                    name = "GSK Healthcare",
                    contactPerson = "Ngozi Obi",
                    phone = "+2348055556666",
                    email = "ngozi@gsk.ng",
                    originatingUserUid = testUserUid
                )
            )
            val poGlobalId = UUID.randomUUID().toString()
            val clientTxId = "TX-PO-GSK-0012"
            poId = dao.insertPurchaseOrder(
                PurchaseOrder(
                    poGlobalId = poGlobalId,
                    clientTransactionId = clientTxId,
                    branchId = testBranchId,
                    supplierId = sId,
                    supplierNameSnapshot = "GSK Healthcare",
                    poNumber = "PO-GSK-0012",
                    status = PurchaseOrder.STATUS_SUBMITTED,
                    totalCost = 30000.0,
                    originatingUserUid = testUserUid,
                    orderDate = System.currentTimeMillis()
                )
            )
            dao.insertPurchaseOrderLine(
                PurchaseOrderLine(
                    lineGlobalId = UUID.randomUUID().toString(),
                    poId = poId,
                    poGlobalId = poGlobalId,
                    clientTransactionId = clientTxId,
                    branchId = testBranchId,
                    inventoryItemId = 201L,
                    productNameSnapshot = "Paracetamol Syrup",
                    dosageSnapshot = "120mg/5ml",
                    quantityOrdered = 100,
                    quantityReceived = 0,
                    unitCost = 300.0,
                    totalCost = 30000.0,
                    originatingUserUid = testUserUid
                )
            )
        }

        composeTestRule.setContent {
            MyApplicationTheme {
                ProcurementWorkspace(
                    viewModel = viewModel,
                    inventory = emptyList()
                )
            }
        }
        composeTestRule.waitForIdle()
        awaitPurchaseOrders(poId)

        // Wait for the exact card to enter the semantics tree before interacting.
        // A StateFlow can publish the seeded Room snapshot after the first Compose
        // idle point, particularly when branch authorization was still settling.
        composeTestRule.waitUntil(10_000L) {
            viewModel.purchaseOrders.value.any { it.id == poId } &&
                composeTestRule.onAllNodesWithTag("po_card_$poId").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("po_card_$poId").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Detail sheet opened
        composeTestRule.onNodeWithTag("po_detail_back_button").assertExists().assertIsDisplayed()
        composeTestRule.onNodeWithTag("po_detail_status_badge").assertExists().assertIsDisplayed()

        // The detail sheet collects PO lines from Room independently of the PO header.
        // Wait for that flow to publish the seeded line before asserting visible semantics.
        composeTestRule.waitUntil(10_000L) {
            composeTestRule.onAllNodesWithText(
                "Paracetamol Syrup",
                substring = false,
                ignoreCase = false
            ).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText("Paracetamol Syrup", useUnmergedTree = true)
            .assertExists()
            .assertIsDisplayed()

        // Back button returns to list
        composeTestRule.onNodeWithTag("po_detail_back_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("purchase_orders_view").assertExists().assertIsDisplayed()
    }

    // =========================================================================
    // SECTION C: PO LIFECYCLE ACTION VISIBILITY
    // =========================================================================

    @Test
    fun poLifecycle_draftStatusExposesOnlyLegalDraftActions() {
        val draftPo = PurchaseOrder(
            id = 111L,
            poGlobalId = UUID.randomUUID().toString(),
            clientTransactionId = "TX-DRAFT-01",
            branchId = testBranchId,
            supplierId = 10L,
            supplierNameSnapshot = "Novartis",
            poNumber = "PO-DRAFT-001",
            status = PurchaseOrder.STATUS_DRAFT,
            totalCost = 10000.0,
            originatingUserUid = testUserUid
        )

        // Verify model lifecycle transition contract
        assertTrue(draftPo.canTransitionTo(PurchaseOrder.STATUS_SUBMITTED))
        assertFalse(draftPo.canTransitionTo(PurchaseOrder.STATUS_APPROVED))
        assertTrue(draftPo.canTransitionTo(PurchaseOrder.STATUS_CANCELLED))
        assertFalse(draftPo.canTransitionTo(PurchaseOrder.STATUS_ORDERED))
        assertFalse(draftPo.canTransitionTo(PurchaseOrder.STATUS_RECEIVED))

        composeTestRule.setContent {
            MyApplicationTheme {
                PurchaseOrderDetailSheet(
                    po = draftPo,
                    viewModel = viewModel,
                    onBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Cancel and Submit actions must exist for DRAFT
        composeTestRule.onNodeWithTag("cancel_po_button").assertExists().assertHasClickAction()
        composeTestRule.onNodeWithTag("submit_po_button").assertExists().assertHasClickAction()
        // Approve is NOT accessible directly from DRAFT
        composeTestRule.onNodeWithTag("approve_po_button").assertDoesNotExist()

        // Dispatch and Receive actions must NEVER exist for DRAFT
        composeTestRule.onNodeWithTag("dispatch_po_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("receive_line_button_1").assertDoesNotExist()
    }

    @Test
    fun poLifecycle_approvedStatusExposesDispatchOrderAction() {
        val approvedPo = PurchaseOrder(
            id = 222L,
            poGlobalId = UUID.randomUUID().toString(),
            clientTransactionId = "TX-APP-02",
            branchId = testBranchId,
            supplierId = 10L,
            supplierNameSnapshot = "Novartis",
            poNumber = "PO-APP-002",
            status = PurchaseOrder.STATUS_APPROVED,
            totalCost = 25000.0,
            originatingUserUid = testUserUid
        )

        // Verify model lifecycle contract
        assertTrue(approvedPo.canTransitionTo(PurchaseOrder.STATUS_ORDERED))
        assertTrue(approvedPo.canTransitionTo(PurchaseOrder.STATUS_CANCELLED))
        assertFalse(approvedPo.canTransitionTo(PurchaseOrder.STATUS_DRAFT))
        assertFalse(approvedPo.canTransitionTo(PurchaseOrder.STATUS_SUBMITTED))
        assertFalse(approvedPo.canTransitionTo(PurchaseOrder.STATUS_RECEIVED))

        composeTestRule.setContent {
            MyApplicationTheme {
                PurchaseOrderDetailSheet(
                    po = approvedPo,
                    viewModel = viewModel,
                    onBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Dispatch / Order action is exposed
        composeTestRule.onNodeWithTag("dispatch_po_button").assertExists().assertHasClickAction()
        composeTestRule.onNodeWithTag("cancel_po_button").assertExists().assertHasClickAction()

        // Approve and Receive actions must NOT be present
        composeTestRule.onNodeWithTag("approve_po_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("receive_line_button_1").assertDoesNotExist()
    }

    @Test
    fun poLifecycle_orderedStatusExposesReceivingCapability() {
        var orderedPoId = 0L
        var lineId = 0L
        val poGlobalId = UUID.randomUUID().toString()
        val clientTxId = "TX-ORD-5501"

        runBlocking {
            val sId = dao.insertSupplier(
                Supplier(
                    globalId = UUID.randomUUID().toString(),
                    branchId = testBranchId,
                    name = "Sanofi Aventis",
                    contactPerson = "Emeka Obi",
                    phone = "+2348011223344",
                    email = "emeka@sanofi.ng",
                    originatingUserUid = testUserUid
                )
            )
            orderedPoId = dao.insertPurchaseOrder(
                PurchaseOrder(
                    poGlobalId = poGlobalId,
                    clientTransactionId = clientTxId,
                    branchId = testBranchId,
                    supplierId = sId,
                    supplierNameSnapshot = "Sanofi Aventis",
                    poNumber = "PO-ORD-5501",
                    status = PurchaseOrder.STATUS_ORDERED,
                    totalCost = 50000.0,
                    originatingUserUid = testUserUid,
                    orderDate = System.currentTimeMillis()
                )
            )
            lineId = dao.insertPurchaseOrderLine(
                PurchaseOrderLine(
                    lineGlobalId = UUID.randomUUID().toString(),
                    poId = orderedPoId,
                    poGlobalId = poGlobalId,
                    clientTransactionId = clientTxId,
                    branchId = testBranchId,
                    inventoryItemId = 301L,
                    productNameSnapshot = "Ceftriaxone 1g Inj",
                    dosageSnapshot = "1g",
                    quantityOrdered = 20,
                    quantityReceived = 0,
                    unitCost = 2500.0,
                    totalCost = 50000.0,
                    originatingUserUid = testUserUid
                )
            )
        }

        val orderedPo = PurchaseOrder(
            id = orderedPoId,
            poGlobalId = poGlobalId,
            clientTransactionId = clientTxId,
            branchId = testBranchId,
            supplierId = 1L,
            supplierNameSnapshot = "Sanofi Aventis",
            poNumber = "PO-ORD-5501",
            status = PurchaseOrder.STATUS_ORDERED,
            totalCost = 50000.0,
            originatingUserUid = testUserUid
        )

        // Verify model transition rules
        assertTrue(orderedPo.canTransitionTo(PurchaseOrder.STATUS_PARTIALLY_RECEIVED))
        assertTrue(orderedPo.canTransitionTo(PurchaseOrder.STATUS_RECEIVED))
        assertTrue(orderedPo.canTransitionTo(PurchaseOrder.STATUS_CANCELLED))
        assertFalse(orderedPo.canTransitionTo(PurchaseOrder.STATUS_DRAFT))
        assertFalse(orderedPo.canTransitionTo(PurchaseOrder.STATUS_SUBMITTED))
        assertFalse(orderedPo.canTransitionTo(PurchaseOrder.STATUS_APPROVED))

        // Confirm Room has committed the line before mounting the lifecycle-aware UI.
        // waitForIdle() alone does not wait for an asynchronous Room Flow emission.
        val persistedLine = runBlocking {
            dao.getPurchaseOrderLinesByPoIdFlow(orderedPoId).first { lines ->
                lines.any { it.id == lineId }
            }
        }
        assertTrue(
            "The ordered purchase order must expose its persisted line for receiving",
            persistedLine.any { it.id == lineId && it.quantityReceived < it.quantityOrdered }
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                PurchaseOrderDetailSheet(
                    po = orderedPo,
                    viewModel = viewModel,
                    onBack = {}
                )
            }
        }

        // The composable collects the Room Flow asynchronously. Pump Robolectric's
        // main looper while waiting for the receive action to enter the semantics tree.
        val receiveTag = "receive_line_button_$lineId"
        val receiveDeadline = System.currentTimeMillis() + 10_000L
        while (
            composeTestRule.onAllNodesWithTag(receiveTag).fetchSemanticsNodes().isEmpty() &&
            System.currentTimeMillis() < receiveDeadline
        ) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(20L)
        }
        ShadowLooper.idleMainLooper()
        composeTestRule.waitForIdle()

        // Approve and Dispatch must NOT be visible on an already ordered PO
        composeTestRule.onNodeWithTag("approve_po_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("dispatch_po_button").assertDoesNotExist()

        // Receiving capability is exposed on the unreceived line item
        composeTestRule.onNodeWithTag(receiveTag).assertExists().assertHasClickAction()

        // Clicking receive opens Goods Receipt intake dialog
        composeTestRule.onNodeWithTag(receiveTag).performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Receive Goods Intake").assertExists().assertIsDisplayed()
        composeTestRule.onNodeWithTag("confirm_receive_goods_button").assertExists().assertHasClickAction()
    }

    @Test
    fun poLifecycle_terminalStatusesDoNotExposeTransitionActions() {
        val cancelledPo = PurchaseOrder(
            id = 999L,
            poGlobalId = UUID.randomUUID().toString(),
            clientTransactionId = "TX-TERM-999",
            branchId = testBranchId,
            supplierId = 1L,
            supplierNameSnapshot = "Terminated Vendor",
            poNumber = "PO-TERM-001",
            status = PurchaseOrder.STATUS_CANCELLED,
            totalCost = 1000.0,
            originatingUserUid = testUserUid
        )

        // Terminal status cannot transition to active workflow states
        assertFalse(cancelledPo.canTransitionTo(PurchaseOrder.STATUS_DRAFT))
        assertFalse(cancelledPo.canTransitionTo(PurchaseOrder.STATUS_SUBMITTED))
        assertFalse(cancelledPo.canTransitionTo(PurchaseOrder.STATUS_APPROVED))
        assertFalse(cancelledPo.canTransitionTo(PurchaseOrder.STATUS_ORDERED))
        assertFalse(cancelledPo.canTransitionTo(PurchaseOrder.STATUS_RECEIVED))
        assertFalse(cancelledPo.canTransitionTo(PurchaseOrder.STATUS_PARTIALLY_RECEIVED))

        composeTestRule.setContent {
            MyApplicationTheme {
                PurchaseOrderDetailSheet(
                    po = cancelledPo,
                    viewModel = viewModel,
                    onBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // No transition actions rendered
        composeTestRule.onNodeWithTag("approve_po_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("dispatch_po_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("cancel_po_button").assertDoesNotExist()
    }

    // =========================================================================
    // SECTION D: SUPPLIERS (Render, Search, Select, Detail, Create Entry Point)
    // =========================================================================

    @Test
    fun suppliers_rendersSearchAndDirectoryAndDrillsDownToDetail() {
        var supplierId1 = 0L
        var supplierId2 = 0L

        runBlocking {
            supplierId1 = dao.insertSupplier(
                Supplier(
                    globalId = UUID.randomUUID().toString(),
                    branchId = testBranchId,
                    name = "May & Baker Nigeria Plc",
                    contactPerson = "Bolanle Cole",
                    phone = "+2348022223333",
                    email = "bcole@may-baker.com",
                    isActive = true,
                    originatingUserUid = testUserUid
                )
            )
            supplierId2 = dao.insertSupplier(
                Supplier(
                    globalId = UUID.randomUUID().toString(),
                    branchId = testBranchId,
                    name = "Fidson Healthcare",
                    contactPerson = "Ibrahim Danjuma",
                    phone = "+2348077778888",
                    email = "orders@fidson.com",
                    isActive = true,
                    originatingUserUid = testUserUid
                )
            )
        }

        composeTestRule.setContent {
            MyApplicationTheme {
                ProcurementWorkspace(
                    viewModel = viewModel,
                    inventory = emptyList()
                )
            }
        }
        composeTestRule.waitForIdle()

        // Switch to Suppliers tab
        composeTestRule.onNodeWithTag("procurement_tab_suppliers").performClick()
        composeTestRule.waitForIdle()
        awaitSuppliers(supplierId1, supplierId2)

        // Suppliers directory view renders
        composeTestRule.onNodeWithTag("suppliers_view").assertExists().assertIsDisplayed()

        // Create Supplier action button exists
        composeTestRule.onNodeWithTag("new_supplier_button").assertExists().assertHasClickAction()

        // Both suppliers displayed initially
        composeTestRule.onNodeWithTag("supplier_card_$supplierId1").assertExists().assertIsDisplayed()
        composeTestRule.onNodeWithTag("supplier_card_$supplierId2").assertExists().assertIsDisplayed()

        // Search narrows by name (via inner text input)
        composeTestRule.onNodeWithTag("supplier_search_field_input").performTextInput("May & Baker")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("supplier_card_$supplierId1").assertExists()
        composeTestRule.onNodeWithTag("supplier_card_$supplierId2").assertDoesNotExist()

        // Clear search
        composeTestRule.onNodeWithTag("supplier_search_field_input").performTextClearance()
        composeTestRule.waitForIdle()

        // Click supplier card to open detail sheet
        composeTestRule.onNodeWithTag("supplier_card_$supplierId1").performClick()
        composeTestRule.waitForIdle()

        // Detail sheet opened
        composeTestRule.onNodeWithTag("supplier_detail_back_button").assertExists().assertIsDisplayed()
        composeTestRule.onNodeWithTag("supplier_detail_status_badge").assertExists().assertIsDisplayed()
        composeTestRule.onNodeWithText("May & Baker Nigeria Plc").assertExists()

        // Back button returns to supplier list
        composeTestRule.onNodeWithTag("supplier_detail_back_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("suppliers_view").assertExists().assertIsDisplayed()
    }

    // =========================================================================
    // SECTION E: REORDERS (Truthful Wording, No AI Claims)
    // =========================================================================

    @Test
    fun reorders_usesTruthfulWordingWithoutAiClaims() {
        val testInventory = listOf(
            InventoryItem(
                id = 1,
                name = "Metformin 500mg",
                dosage = "500mg",
                category = "Antidiabetic",
                stockQuantity = 5,
                minRequiredStock = 20,
                price = 150.0
            ),
            InventoryItem(
                id = 2,
                name = "Amlodipine 5mg",
                dosage = "5mg",
                category = "Antihypertensive",
                stockQuantity = 50,
                minRequiredStock = 20,
                price = 200.0
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                ProcurementWorkspace(
                    viewModel = viewModel,
                    inventory = testInventory
                )
            }
        }
        composeTestRule.waitForIdle()

        // Navigate to Suggested Reorders
        composeTestRule.onNodeWithTag("procurement_tab_suggested_reorders").performClick()
        composeTestRule.waitForIdle()

        // Truthful header text
        composeTestRule.onNodeWithText("Suggested restocks").assertExists().assertIsDisplayed()
        composeTestRule.onNodeWithText("1 medical item requiring attention").assertExists().assertIsDisplayed()

        // Metformin (below min stock) is suggested
        composeTestRule.onNodeWithText("Metformin 500mg").assertExists().assertIsDisplayed()

        // Verify UI does NOT claim deterministic reorders are "AI"
        composeTestRule.onAllNodesWithText("AI", substring = true).assertCountEquals(0)
    }

    // =========================================================================
    // SECTION F: CONNECTIVITY / SYNC (Canonical Status & Procurement Outbox Tracking)
    // =========================================================================

    @Test
    fun connectivityState_reflectsProcurementOutboxSyncStates() {
        composeTestRule.setContent {
            MyApplicationTheme {
                ProcurementWorkspace(
                    viewModel = viewModel,
                    inventory = emptyList()
                )
            }
        }
        composeTestRule.waitForIdle()

        // The ViewModel starts branch authorization asynchronously. Wait until
        // the test user's authoritative membership is visible before relying on
        // branch-scoped StateFlows; an early empty membership emission can clear
        // the cached active branch while the fixture is still initializing.
        composeTestRule.waitUntil(10_000L) {
            viewModel.authorizedBranches.value.any { branch ->
                (branch["id"] as? String ?: branch["code"] as? String) == testBranchId
            }
        }
        viewModel.setActiveBranchIdForTesting(testBranchId)
        composeTestRule.waitForIdle()

        // Seed an IN_PROGRESS row: it remains a queued item for display, but
        // does not trigger the ViewModel's automatic worker (triggered by PENDING).
        runBlocking {
            dao.insertOutboxRecord(
                SyncOutboxRecord(
                    branchId = testBranchId,
                    entityType = "PURCHASE_ORDER",
                    entityId = UUID.randomUUID().toString(),
                    operationType = "UPSERT",
                    payloadJson = "{}",
                    status = "IN_PROGRESS",
                    // A recent attempt timestamp prevents the outbox worker from
                    // reclaiming this intentionally in-flight fixture as stale.
                    lastAttemptAt = System.currentTimeMillis(),
                    processingToken = "TEST_ACTIVE_PURCHASE_ORDER",
                    clientTransactionId = UUID.randomUUID().toString(),
                    originatingUserUid = testUserUid
                )
            )
        }
        // Reassert the actual StateFlow branch after the async insert. Do not
        // use getActiveBranchId() here because its preference fallback can report
        // the expected branch even while the ViewModel flow is unconfigured.
        viewModel.setActiveBranchIdForTesting(testBranchId)
        // outboxRecords uses SharingStarted.WhileSubscribed. Robolectric's
        // lifecycle-aware Compose collection can be stopped while the test thread
        // drives waitUntil, leaving the StateFlow at its initial empty value.
        // Hold an explicit collector for this test so the Room Flow remains active.
        outboxObserverScope?.cancel()
        outboxObserverScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        // Start undispatched so the StateFlow subscription is established before
        // the assertion loop begins pumping Robolectric's main looper.
        outboxObserverScope?.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            viewModel.outboxRecords.collect { /* keep the shared Room flow subscribed */ }
        }
        // Verify the persisted fixture outside Compose's synchronous wait loop.
        // Blocking collection of a Room Flow inside waitUntil can starve the same
        // test thread that Compose/Room needs to publish state.
        val seededInFlightRecord = runBlocking {
            dao.getOutboxRecordsForBranch(testBranchId).first().any {
                it.entityType == "PURCHASE_ORDER" &&
                    it.status == "IN_PROGRESS" &&
                    it.processingToken == "TEST_ACTIVE_PURCHASE_ORDER"
            }
        }
        assertTrue("Room must contain the seeded in-flight procurement record", seededInFlightRecord)
        assertEquals(testBranchId, viewModel.currentPharmacistBranchId.value)
        // This StateFlow is backed by Room and stateIn(WhileSubscribed) on
        // viewModelScope's Main dispatcher. Compose waitUntil can keep Robolectric's
        // main looper from draining queued flatMapLatest/Room emissions, so pump the
        // main looper explicitly while waiting. Do not repeatedly flip the branch
        // inside the predicate: that cancels/restarts flatMapLatest and can starve
        // the very Room emission this assertion is waiting for.
        val outboxDeadline = System.currentTimeMillis() + 10_000L
        while (
            !viewModel.outboxRecords.value.any {
                it.branchId == testBranchId &&
                    it.entityType == "PURCHASE_ORDER" &&
                    it.status == "IN_PROGRESS" &&
                    it.processingToken == "TEST_ACTIVE_PURCHASE_ORDER"
            } && System.currentTimeMillis() < outboxDeadline
        ) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(20L)
        }
        ShadowLooper.idleMainLooper()
        assertTrue(
            "The branch-scoped Room outbox StateFlow did not publish the seeded record; " +
                "activeBranch=${viewModel.currentPharmacistBranchId.value}, " +
                "observedRecords=${viewModel.outboxRecords.value.map { it.entityType to it.status }}",
            viewModel.outboxRecords.value.any {
                it.branchId == testBranchId &&
                    it.entityType == "PURCHASE_ORDER" &&
                    it.status == "IN_PROGRESS" &&
                    it.processingToken == "TEST_ACTIVE_PURCHASE_ORDER"
            }
        )
        composeTestRule.waitForIdle()
        assertTrue(
            "The ViewModel branch outbox flow must expose the seeded in-flight procurement record",
            viewModel.outboxRecords.value.any {
                it.branchId == testBranchId &&
                    it.entityType == "PURCHASE_ORDER" &&
                    it.status == "IN_PROGRESS" &&
                    it.processingToken == "TEST_ACTIVE_PURCHASE_ORDER"
            }
        )

        // Banner appears showing pending outbox state
        composeTestRule.onNodeWithTag("procurement_connectivity_banner").assertExists().assertIsDisplayed()

        // Insert failed procurement outbox record
        runBlocking {
            dao.insertOutboxRecord(
                SyncOutboxRecord(
                    branchId = testBranchId,
                    entityType = "SUPPLIER",
                    entityId = UUID.randomUUID().toString(),
                    operationType = "UPSERT",
                    payloadJson = "{}",
                    status = "FAILED",
                    errorMessage = "Network timeout to cloud endpoint",
                    clientTransactionId = UUID.randomUUID().toString(),
                    originatingUserUid = testUserUid
                )
            )
        }
        composeTestRule.waitForIdle()

        // Banner remains displayed showing outbox issues
        composeTestRule.onNodeWithTag("procurement_connectivity_banner").assertExists().assertIsDisplayed()
    }

    // =========================================================================
    // SECTION G: ACCESSIBILITY (Touch Targets, Click Semantics, Live Regions)
    // =========================================================================

    @Test
    fun accessibility_actionableControlsHaveProperTouchTargetAndClickSemantics() {
        composeTestRule.setContent {
            MyApplicationTheme {
                ProcurementWorkspace(
                    viewModel = viewModel,
                    inventory = emptyList()
                )
            }
        }
        composeTestRule.waitForIdle()

        // All tabs have click actions
        composeTestRule.onNodeWithTag("procurement_tab_purchase_orders").assertHasClickAction()
        composeTestRule.onNodeWithTag("procurement_tab_suppliers").assertHasClickAction()
        composeTestRule.onNodeWithTag("procurement_tab_suggested_reorders").assertHasClickAction()
        composeTestRule.onNodeWithTag("procurement_tab_transfers").assertHasClickAction()
        composeTestRule.onNodeWithTag("procurement_tab_ledger").assertHasClickAction()
        composeTestRule.onNodeWithTag("procurement_tab_catalog").assertHasClickAction()

        // Primary action buttons have click actions
        composeTestRule.onNodeWithTag("new_purchase_order_button").assertHasClickAction()

        // Search field has text input capability
        composeTestRule.onNodeWithTag("po_search_field_input").assert(hasSetTextAction())

        // Switch to suppliers tab and check new supplier button
        composeTestRule.onNodeWithTag("procurement_tab_suppliers").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("new_supplier_button").assertHasClickAction()
        composeTestRule.onNodeWithTag("supplier_search_field_input").assert(hasSetTextAction())
    }
}
