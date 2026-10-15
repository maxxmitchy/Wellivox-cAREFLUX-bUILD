package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.data.CanonicalProduct
import com.example.data.PharmacyDatabase
import com.example.ui.MasterCatalogueAdminView
import com.example.ui.PharmacyViewModel
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MasterCatalogueAdminViewTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var viewModel: PharmacyViewModel

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        database = PharmacyDatabase.getDatabase(context as Application)
        runBlocking {
            database.pharmacyDao().clearAllData()
            database.pharmacyDao().clearSyncOutbox()
        }
        viewModel = PharmacyViewModel(context as Application)
    }

    @After
    fun tearDown() {
        runBlocking {
            database.pharmacyDao().clearAllData()
            database.pharmacyDao().clearSyncOutbox()
        }
    }

    @Test
    fun masterCatalogue_rendersHeaderCardAndButtonsWithoutCsvFormat() {
        composeTestRule.setContent {
            MyApplicationTheme {
                MasterCatalogueAdminView(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        // 1. Title and header elements exist
        composeTestRule.onNodeWithText("Careflux Master Catalogue").assertIsDisplayed()
        composeTestRule.onNodeWithText("Authoritative product identity", substring = true).assertIsDisplayed()

        // 2. Action buttons exist
        composeTestRule.onNodeWithTag("add_product_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("import_csv_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("Add Product").assertIsDisplayed()
        composeTestRule.onNodeWithText("Import CSV").assertIsDisplayed()

        // 3. CSV format button MUST NOT exist
        composeTestRule.onNodeWithText("CSV format").assertDoesNotExist()

        // 4. Search input exists
        composeTestRule.onNodeWithTag("search_catalogue_input").assertIsDisplayed()
        composeTestRule.onNodeWithText("Search catalogue").assertIsDisplayed()
    }

    @Test
    fun masterCatalogue_addProductButtonOpensEditorDialog() {
        composeTestRule.setContent {
            MyApplicationTheme {
                MasterCatalogueAdminView(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        // Click Add Product button
        composeTestRule.onNodeWithTag("add_product_button").performClick()
        composeTestRule.waitForIdle()

        // Dialog should be displayed
        composeTestRule.onNodeWithText("Add Catalogue Product").assertIsDisplayed()
        composeTestRule.onNodeWithText("Product name").assertIsDisplayed()
        composeTestRule.onNodeWithText("Dosage / strength").assertIsDisplayed()

        // Dismiss dialog
        composeTestRule.onNodeWithText("Cancel").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Add Catalogue Product").assertDoesNotExist()
    }

    @Test
    fun masterCatalogue_displaysProductsAndFiltersWithSearch() {
        // Populate remote canonical products in viewModel
        val testProduct1 = CanonicalProduct(
            id = "CP-001",
            name = "Paracetamol",
            dosage = "500mg",
            category = "Analgesics",
            unitForm = "Tablet",
            brand = "Emzor",
            defaultPrice = 250.0,
            isActive = true
        )
        val testProduct2 = CanonicalProduct(
            id = "CP-002",
            name = "Amoxicillin",
            dosage = "250mg",
            category = "Antibiotics",
            unitForm = "Capsule",
            brand = "Beecham",
            defaultPrice = 1200.0,
            isActive = true
        )

        viewModel.setRemoteCanonicalProductsForTesting(listOf(testProduct1, testProduct2))

        composeTestRule.setContent {
            MyApplicationTheme {
                MasterCatalogueAdminView(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        // Verify active count chip
        composeTestRule.onNodeWithText("2 active").assertIsDisplayed()

        // Both products are present in the catalogue list
        composeTestRule.onNodeWithText("Paracetamol").assertExists()
        composeTestRule.onNodeWithText("Amoxicillin").assertExists()

        // Filter by typing into search
        composeTestRule.onNodeWithTag("search_catalogue_input").performTextInput("Paracetamol")
        composeTestRule.waitForIdle()

        // After filtering, Paracetamol is present (in search input and product item), while Amoxicillin is filtered out
        composeTestRule.onAllNodesWithText("Paracetamol").assertCountEquals(2)
        composeTestRule.onNodeWithText("Amoxicillin").assertDoesNotExist()
    }
}
