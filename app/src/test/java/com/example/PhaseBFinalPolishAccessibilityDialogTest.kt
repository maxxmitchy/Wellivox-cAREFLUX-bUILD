package com.example

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.InventoryItem
import com.example.ui.CartItem
import com.example.ui.components.controls.CarefluxSearchField
import com.example.ui.components.navigation.CarefluxBottomBar
import com.example.ui.components.navigation.CarefluxTopBar
import com.example.ui.components.status.ConnectivityMode
import com.example.ui.components.status.ConnectivityState
import com.example.ui.inventory.DeleteInventoryItemDialog
import com.example.ui.pos.DispenseCartItemRow
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Targeted tests for UI/UX Phase B Slice 5:
 * Accessibility + Dialogs + Action Hierarchy + Final Core-Shell Polish.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PhaseBFinalPolishAccessibilityDialogTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun carefluxSearchField_accessibilityAndClearTarget() {
        var query = "Amoxicillin"

        composeTestRule.setContent {
            MyApplicationTheme {
                CarefluxSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = "Search items...",
                    testTag = "test_search"
                )
            }
        }

        composeTestRule.onNodeWithTag("test_search").assertIsDisplayed()
        val clearButton = composeTestRule.onNodeWithTag("test_search_clear")
        clearButton.assertIsDisplayed()
        clearButton.assertContentDescriptionEquals("Clear search")
        clearButton.assertHeightIsAtLeast(48.dp)
        clearButton.assertWidthIsAtLeast(48.dp)

        clearButton.performClick()
        assertEquals("", query)
    }

    @Test
    fun carefluxBottomBar_tabsAndTouchTargets() {
        var selectedTab = "inventory"

        composeTestRule.setContent {
            MyApplicationTheme {
                CarefluxBottomBar(
                    activeTab = selectedTab,
                    onTabSelected = { selectedTab = it }
                )
            }
        }

        composeTestRule.onNodeWithTag("careflux_bottom_bar").assertIsDisplayed()
        val posTab = composeTestRule.onNodeWithTag("careflux_bottom_bar_cart")
        posTab.assertIsDisplayed()
        posTab.assertHeightIsAtLeast(48.dp)
        posTab.assertWidthIsAtLeast(48.dp)

        posTab.performClick()
        assertEquals("cart", selectedTab)
    }

    @Test
    fun carefluxTopBar_accessibilityAndTouchTargets() {
        var menuClicked = false
        var cartClicked = false

        composeTestRule.setContent {
            MyApplicationTheme {
                CarefluxTopBar(
                    pharmacyName = "Apex Central Pharmacy",
                    branchLocation = "Main Campus",
                    connectivityState = ConnectivityState(mode = ConnectivityMode.SYNCED),
                    cartItemCount = 3,
                    isDarkTheme = false,
                    onMenuClick = { menuClicked = true },
                    onConnectivityClick = {},
                    onCartClick = { cartClicked = true },
                    onThemeToggleClick = {}
                )
            }
        }

        val menuBtn = composeTestRule.onNodeWithTag("careflux_top_bar_menu")
        menuBtn.assertIsDisplayed()
        menuBtn.assertContentDescriptionEquals("Open navigation drawer")
        menuBtn.assertHeightIsAtLeast(48.dp)
        menuBtn.assertWidthIsAtLeast(48.dp)

        val cartBtn = composeTestRule.onNodeWithTag("careflux_top_bar_cart")
        cartBtn.assertIsDisplayed()
        cartBtn.assertHeightIsAtLeast(48.dp)
        cartBtn.assertWidthIsAtLeast(48.dp)

        cartBtn.performClick()
        assertTrue(cartClicked)
    }

    @Test
    fun deleteInventoryItemDialog_destructiveActionHierarchy() {
        val item = InventoryItem(
            id = 103,
            name = "Expired Syrup",
            dosage = "100ml",
            category = "Pediatric",
            stockQuantity = 0,
            price = 500.0,
            expiryDate = System.currentTimeMillis() - 86400000L,
            branchId = "main",
            supplier = "PharmaCorp",
            minRequiredStock = 5
        )

        var confirmedItem: InventoryItem? = null
        var confirmedReason: String? = null

        composeTestRule.setContent {
            MyApplicationTheme {
                DeleteInventoryItemDialog(
                    item = item,
                    onDismiss = {},
                    onConfirm = { itm, reason ->
                        confirmedItem = itm
                        confirmedReason = reason
                    }
                )
            }
        }

        composeTestRule.onNodeWithText("Delete Inventory Product?").assertIsDisplayed()
        composeTestRule.onNodeWithText("This permanently removes this product from the branch inventory. The deletion and your reason will be recorded in the audit trail.").assertIsDisplayed()
        composeTestRule.onNodeWithText("This action will archive this product and record a catalog decommission ledger entry.").assertDoesNotExist()
        composeTestRule.onNodeWithTag("cancel_delete_inventory_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("cancel_delete_inventory_button").assertTextEquals("Cancel")
        composeTestRule.onNodeWithTag("confirm_delete_inventory_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delete Product").assertIsDisplayed()

        composeTestRule.onNodeWithTag("confirm_delete_inventory_button").performClick()
        assertEquals(item.id, confirmedItem?.id)
        assertTrue(confirmedReason?.isNotBlank() == true)
    }

    @Test
    fun dispenseCartItemRow_accessibilityTouchTargetsAndDescriptions() {
        val item = InventoryItem(
            id = 201,
            name = "Ibuprofen",
            dosage = "400mg",
            category = "NSAID",
            stockQuantity = 10,
            price = 600.0,
            expiryDate = System.currentTimeMillis() + 86400000L * 100,
            branchId = "main",
            supplier = "Emzor",
            minRequiredStock = 5
        )
        val cartItem = CartItem(
            inventoryItem = item,
            quantity = 2
        )

        var decreased = false
        var increased = false
        var removed = false

        composeTestRule.setContent {
            MyApplicationTheme {
                DispenseCartItemRow(
                    item = cartItem,
                    onIncreaseQuantity = { increased = true },
                    onDecreaseQuantity = { decreased = true },
                    onRemove = { removed = true },
                    onNeedRefillChange = {}
                )
            }
        }

        val decNode = composeTestRule.onNodeWithTag("qty_decrease_201")
        decNode.assertIsDisplayed()
        decNode.assertContentDescriptionEquals("Decrease quantity for Ibuprofen")
        decNode.assertHeightIsAtLeast(32.dp)

        val incNode = composeTestRule.onNodeWithTag("qty_increase_201")
        incNode.assertIsDisplayed()
        incNode.assertContentDescriptionEquals("Increase quantity for Ibuprofen")
        incNode.assertHeightIsAtLeast(32.dp)

        val removeNode = composeTestRule.onNodeWithTag("remove_item_201")
        removeNode.assertIsDisplayed()
        removeNode.assertContentDescriptionEquals("Remove Ibuprofen from cart")
        removeNode.assertHeightIsAtLeast(32.dp)

        decNode.performClick()
        assertTrue(decreased)
        incNode.performClick()
        assertTrue(increased)
        removeNode.performClick()
        assertTrue(removed)
    }
}
