package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.CustomerEngagementTab
import com.example.ui.PharmacyViewModel
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [34])
class CustomerEngagementSearchRegressionTest {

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
        }
    }

    @Test
    fun compactDashboardPreservesMetricsViewsFiltersAndRoundedSelectorActions() {
        composeTestRule.setContent {
            MyApplicationTheme {
                CustomerEngagementTab(
                    viewModel = viewModel,
                    onNavigateToWorkspace = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("engagement_metrics_summary").assertExists()
        composeTestRule.onNodeWithTag("engagement_stat_action").assertExists()
        composeTestRule.onNodeWithTag("engagement_stat_staged").assertExists()
        composeTestRule.onNodeWithTag("engagement_stat_history").assertExists()
        composeTestRule.onNodeWithTag("engagement_metric_active").assertExists()
        composeTestRule.onNodeWithTag("engagement_metric_delivered").assertExists()
        composeTestRule.onNodeWithTag("engagement_metric_resolved").assertExists()
        composeTestRule.onNodeWithTag("engagement_metric_refills").assertExists()

        composeTestRule.onNodeWithText("Staged", substring = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("History", substring = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Needs Action", substring = true).performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("engagement_search_toggle").assertExists()
        composeTestRule.onNodeWithText("All (0)", substring = true).assertExists()
        composeTestRule.onNodeWithText("Patient (0)", substring = true).assertExists()
        composeTestRule.onNodeWithText("Inventory (0)", substring = true).assertExists()
    }

    @Test
    fun testCustomerEngagementSearchFieldHasReliableTouchTargetAndFilters() {
        composeTestRule.setContent {
            MyApplicationTheme {
                CustomerEngagementTab(
                    viewModel = viewModel,
                    onNavigateToWorkspace = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Search is compact by default; open it explicitly before using the input.
        composeTestRule.onNodeWithTag("engagement_search_toggle").assertExists().performClick()
        composeTestRule.waitForIdle()

        // 1. Verify the search container exists and meets >= 48dp touch target requirement
        val searchContainer = composeTestRule.onNodeWithTag("engagement_search")
        searchContainer.assertExists()
        searchContainer.assertHeightIsAtLeast(48.dp)

        // 2. Verify placeholder text is present when query is empty
        composeTestRule.onNodeWithText("Search by medication, reason, or condition...", substring = true).assertExists()

        // 3. Verify input field exists and accepts text
        val searchInput = composeTestRule.onNodeWithTag("engagement_search_input")
        searchInput.assertExists()
        searchInput.performTextInput("Metformin")
        composeTestRule.waitForIdle()

        // 4. Verify clear button appears and functions
        val clearButton = composeTestRule.onNodeWithTag("engagement_search_clear")
        clearButton.assertExists()
        clearButton.performClick()
        composeTestRule.waitForIdle()

        // Clear button should disappear when search query is empty
        composeTestRule.onNodeWithTag("engagement_search_clear").assertDoesNotExist()
    }

    @Test
    fun testCustomerEngagementSearchFiltersPopulatedOpportunities() {
        val timeNow = System.currentTimeMillis()
        val customer = Customer(
            id = 201,
            name = "Chinedu Eze",
            phoneNumber = "+2348033333333",
            consentSmsRefills = true,
            branchId = "BRANCH_DEFAULT"
        )
        val med = CustomerMedication(
            id = 201,
            customerId = 201,
            inventoryItemId = 10,
            medicationName = "Amoxicillin 500mg",
            customDosage = "500mg",
            cost = 2500.0,
            cycleDays = 30,
            nextRefillDate = timeNow + (24 * 60 * 60 * 1000L),
            branchId = "BRANCH_DEFAULT"
        )
        val item = InventoryItem(
            id = 10,
            name = "Amoxicillin 500mg",
            dosage = "500mg",
            stockQuantity = 50,
            minRequiredStock = 10,
            category = "Antibiotic",
            price = 2500.0,
            branchId = "BRANCH_DEFAULT"
        )

        runBlocking {
            dao.insertCustomer(customer)
            dao.insertCustomerBranch(CustomerBranch(customerId = 201, branchId = "BRANCH_DEFAULT"))
            dao.insertCustomerMedication(med)
            dao.insertInventoryItem(item)
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        viewModel = PharmacyViewModel(context as Application)
        viewModel.setActiveBranchIdForTesting("BRANCH_DEFAULT")
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        composeTestRule.setContent {
            MyApplicationTheme {
                CustomerEngagementTab(
                    viewModel = viewModel,
                    onNavigateToWorkspace = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Opportunity for Amoxicillin should be displayed
        composeTestRule.onNodeWithText("Refill Due: Amoxicillin 500mg", substring = true).assertExists()

        // Search is opened from the compact toolbar control.
        composeTestRule.onNodeWithTag("engagement_search_toggle").performClick()
        composeTestRule.waitForIdle()

        // Search for non-matching medication
        val searchInput = composeTestRule.onNodeWithTag("engagement_search_input")
        searchInput.performTextInput("Paracetamol")
        composeTestRule.waitForIdle()

        // Opportunity should be filtered out
        composeTestRule.onNodeWithText("Refill Due: Amoxicillin 500mg", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("No opportunities matched your active filter or search query.", substring = true).assertExists()

        // Clear search using the clear button
        composeTestRule.onNodeWithTag("engagement_search_clear").performClick()
        composeTestRule.waitForIdle()

        // Opportunity should be visible again
        composeTestRule.onNodeWithText("Refill Due: Amoxicillin 500mg", substring = true).assertExists()
    }
}
