package com.example

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.CanonicalProduct
import com.example.data.PharmacyDatabase
import com.example.ui.MasterCatalogueAdminView
import com.example.ui.PharmacyViewModel
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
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

        // Verify both products, scrolling the lazy list to off-screen items as needed.
        composeTestRule
            .onNodeWithTag("catalogue_product_list")
            .performScrollToNode(hasText("Paracetamol"))
        composeTestRule.onNodeWithText("Paracetamol").assertExists()

        composeTestRule
            .onNodeWithTag("catalogue_product_list")
            .performScrollToNode(hasText("Amoxicillin"))
        composeTestRule.onNodeWithText("Amoxicillin").assertExists()

        // Filter by typing into search
        composeTestRule.onNodeWithTag("search_catalogue_input").performTextInput("Paracetamol")
        composeTestRule.waitForIdle()

        // After filtering, Paracetamol is present (in search input and product item), while Amoxicillin is filtered out
        composeTestRule.onAllNodesWithText("Paracetamol").assertCountEquals(2)
        composeTestRule.onNodeWithText("Amoxicillin").assertDoesNotExist()
    }

    @Test
    fun narrowPhoneViewport_actionLabelsDoNotWrapAndCsvFormatAbsent() {
        // Exercise a standard compact phone viewport (360dp width)
        composeTestRule.setContent {
            MyApplicationTheme {
                Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                    MasterCatalogueAdminView(viewModel = viewModel, modifier = Modifier.fillMaxSize())
                }
            }
        }
        composeTestRule.waitForIdle()

        // Buttons must exist, have fixed pill height (38dp), and be displayed
        val addButton = composeTestRule.onNodeWithTag("add_product_button")
        addButton.assertIsDisplayed()
        addButton.assertHeightIsEqualTo(38.dp)

        val importButton = composeTestRule.onNodeWithTag("import_csv_button")
        importButton.assertIsDisplayed()
        importButton.assertHeightIsEqualTo(38.dp)

        // Labels must be visible on a single line (< 26dp height for 13sp text; wrapped text would exceed 32dp)
        val addText = composeTestRule.onNodeWithText("Add Product", useUnmergedTree = true)
        addText.assertIsDisplayed()
        val addHeight = with(addText.getUnclippedBoundsInRoot()) { bottom - top }
        assertTrue("Add Product label should fit on a single line (<= 26dp), was $addHeight", addHeight <= 26.dp)

        val importText = composeTestRule.onNodeWithText("Import CSV", useUnmergedTree = true)
        importText.assertIsDisplayed()
        val importHeight = with(importText.getUnclippedBoundsInRoot()) { bottom - top }
        assertTrue("Import CSV label should fit on a single line (<= 26dp), was $importHeight", importHeight <= 26.dp)

        // CSV format control must remain absent
        composeTestRule.onNodeWithText("CSV format").assertDoesNotExist()
    }

    @Test
    fun narrowPhoneViewport_productListScrollsNaturallyToFinalItem() {
        // Generate 15 distinct canonical products
        val productList = (1..15).map { index ->
            val padded = index.toString().padStart(2, '0')
            CanonicalProduct(
                id = "CP-$padded",
                name = "Catalogue Product $padded",
                dosage = "100mg",
                category = "General",
                unitForm = "Tablet",
                brand = "Brand $padded",
                defaultPrice = 500.0 + index,
                isActive = true
            )
        }
        viewModel.setRemoteCanonicalProductsForTesting(productList)

        // Render in phone viewport with bounded available height above bottom navigation (e.g. 560dp)
        composeTestRule.setContent {
            MyApplicationTheme {
                Box(modifier = Modifier.size(width = 360.dp, height = 560.dp)) {
                    MasterCatalogueAdminView(viewModel = viewModel, modifier = Modifier.fillMaxSize())
                }
            }
        }
        composeTestRule.waitForIdle()

        // Product 01 at the top is initially displayed
        composeTestRule.onNodeWithText("Catalogue Product 01").assertIsDisplayed()

        // Product 15 is off-screen initially, scroll the LazyColumn to bring it into view
        composeTestRule.onNodeWithTag("catalogue_product_list")
            .performScrollToNode(hasText("Catalogue Product 15"))
        composeTestRule.waitForIdle()

        // Product 15 is now naturally scrolled into view and fully displayed
        composeTestRule.onNodeWithText("Catalogue Product 15").assertIsDisplayed()
    }
}
