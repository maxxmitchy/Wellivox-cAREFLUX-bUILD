package com.example.ui.pos

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeliveryDining
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.LocalPharmacy
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.DocumentGenerator
import com.example.data.Customer
import com.example.data.InventoryItem
import com.example.data.PaymentStatus
import com.example.data.SaleTransaction
import com.example.ui.CartItem
import com.example.ui.PharmacyViewModel
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxIconButton
import com.example.ui.components.controls.CarefluxSearchField
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.components.surfaces.CarefluxCard
import com.example.ui.theme.AppThemeManager
import com.example.ui.theme.CarefluxTheme
import com.example.ui.theme.OKGreen
import com.example.ui.theme.TealPrimary
import com.example.ui.theme.TealSurface
import com.example.ui.theme.WarningRed
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Visual presentation states for the Dispense / POS Counter workspace.
 */
sealed interface DispenseCheckoutState {
    object Idle : DispenseCheckoutState
    object InProgress : DispenseCheckoutState
    data class Success(
        val saleTransaction: SaleTransaction?,
        val totalAmount: Double,
        val receiptUri: Uri?,
        val receiptFileName: String?,
        val customerName: String,
        val isInvoice: Boolean,
        val postSaleWarning: String? = null
    ) : DispenseCheckoutState
    data class Failure(val message: String) : DispenseCheckoutState
}

/**
 * Dedicated Dispense / POS Counter Workspace for Careflux Pharmacy.
 * Provides a unified single-screen operational counter flow:
 * FIND -> SELECT -> REVIEW -> CUSTOMER -> PAYMENT -> CONFIRM -> RECEIPT.
 */
@Composable
private fun DispenseSessionSharedBar(
    viewModel: PharmacyViewModel,
    modifier: Modifier = Modifier
) {
    val sessions by viewModel.activeBranchDispenseSessions.collectAsStateWithLifecycle()
    val activeSessionId by viewModel.activeDispenseSessionId.collectAsStateWithLifecycle()
    val actionState by viewModel.dispenseSessionActionState.collectAsStateWithLifecycle()
    val canOverride by viewModel.canOverrideDispenseSessionClaim.collectAsStateWithLifecycle()
    val currentUid = viewModel.getCurrentUserUid()
    var sessionToEnd by remember { mutableStateOf<String?>(null) }

    if (sessions.isEmpty() && actionState is PharmacyViewModel.DispenseSessionActionState.Idle) return

    CarefluxCard(
        modifier = modifier.fillMaxWidth().testTag("dispense_shared_sessions"),
        containerColor = TealSurface,
        borderColor = TealPrimary
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = Icons.Filled.PointOfSale, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("SHARED DISPENSING SESSIONS", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            }

            sessions.forEachIndexed { index, session ->
                val claimant = session.claimedByUid
                val isClaimedByMe = claimant == currentUid && !claimant.isNullOrBlank()
                val isCreator = session.createdByUid == currentUid
                val isAvailable = claimant.isNullOrBlank()
                val isActive = session.globalId == activeSessionId
                val isBusy = actionState is PharmacyViewModel.DispenseSessionActionState.Loading
                val updated = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(session.lastActivityAt))

                if (index > 0) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                }

                if (sessionToEnd == session.globalId) {
                    AlertDialog(
                        onDismissRequest = { sessionToEnd = null },
                        title = { Text("End dispensing session?") },
                        text = { Text("This closes the shared counter, releases its claim and removes it from active sessions on synced devices. Session history is retained.") },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    viewModel.endDispenseSession(session.globalId)
                                    sessionToEnd = null
                                },
                                enabled = !isBusy,
                                modifier = Modifier.testTag("confirm_end_dispense_session")
                            ) { Text("End session", color = MaterialTheme.colorScheme.error) }
                        },
                        dismissButton = {
                            TextButton(onClick = { sessionToEnd = null }) { Text("Keep open") }
                        }
                    )
                }

                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = session.customerNameSnapshot.ifBlank { "Walk-in customer" }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = when {
                                isClaimedByMe -> "Claimed by you • ${session.createdByName.ifBlank { "pharmacist" }}"
                                isAvailable && isCreator -> "Your counter • ${session.createdByName.ifBlank { "pharmacist" }}"
                                isAvailable -> "Available • ${session.createdByName.ifBlank { "pharmacist" }}"
                                else -> "In use by ${session.claimedByName?.ifBlank { "another pharmacist" } ?: "another pharmacist"}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isClaimedByMe || (isAvailable && isCreator)) TealPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(text = "Updated $updated", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    if (isActive) {
                        Surface(
                            shape = CircleShape,
                            color = TealSurface,
                            contentColor = TealPrimary,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        ) {
                            Text(
                                "ACTIVE",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (isCreator || isClaimedByMe || canOverride) {
                        TextButton(
                            onClick = { sessionToEnd = session.globalId },
                            enabled = !isBusy,
                            modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                .testTag("end_dispense_session_${session.globalId}")
                        ) { Text("End") }
                    }

                    when {
                        isAvailable && !isCreator -> {
                            TextButton(onClick = { viewModel.claimDispenseSession(session.globalId) }, enabled = !isBusy, modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)) { Text("Claim") }
                        }
                        isClaimedByMe || (isAvailable && isCreator) -> {
                            TextButton(onClick = { viewModel.openDispenseSession(session.globalId) }, enabled = !isBusy, modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)) { Text("Continue") }
                            if (isClaimedByMe) {
                                TextButton(onClick = { viewModel.releaseDispenseSession(session.globalId) }, enabled = !isBusy, modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)) { Text("Release") }
                            }
                        }
                        canOverride -> {
                            TextButton(onClick = { viewModel.releaseDispenseSession(session.globalId) }, enabled = !isBusy, modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)) { Text("Release") }
                        }
                    }
                }
            }

            when (val state = actionState) {
                is PharmacyViewModel.DispenseSessionActionState.Loading -> {
                    Row(modifier = Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Updating dispensing session…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                is PharmacyViewModel.DispenseSessionActionState.Error -> {
                    Text(text = state.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp).testTag("dispense_session_action_error"))
                }
                is PharmacyViewModel.DispenseSessionActionState.Success -> {
                    // Ending a session closes it and removes it from the active workspace;
                    // do not leave a persistent success banner in the shared-session panel.
                    if (state.action != "CANCEL") {
                        Text(
                            text = when (state.action) {
                                "CLAIM" -> "Session claimed. The dispensing cart is now yours."
                                "OPEN" -> "Dispensing session reopened."
                                else -> "Session released and available to the branch."
                            },
                            style = MaterialTheme.typography.bodySmall, color = OKGreen,
                            modifier = Modifier.padding(top = 4.dp).testTag("dispense_session_action_success")
                        )
                    }
                }
                PharmacyViewModel.DispenseSessionActionState.Idle -> Unit
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun DispenseScreen(
    cartItems: List<CartItem>,
    deliveryFeeString: String,
    customers: List<Customer>,
    onDeliveryFeeChange: (String) -> Unit,
    onRemoveItem: (Int) -> Unit,
    onNeedRefillChange: (Int, Boolean) -> Unit,
    onClearCart: () -> Unit,
    modifier: Modifier = Modifier,
    onQuantityChange: (Int, Int) -> Unit = { _: Int, _: Int -> },
    onCheckout: ((Customer?, Double, String, Boolean, String, String, String, String) -> Unit)? = null,
    onNavigateToStock: () -> Unit = {},
    inventory: List<InventoryItem> = emptyList(),
    context: Context,
    viewModel: PharmacyViewModel
) {
    val scope = rememberCoroutineScope()
    val allInventory by viewModel.inventoryItems.collectAsStateWithLifecycle()
    val effectiveInventory = if (inventory.isNotEmpty()) inventory else allInventory

    var selectedCustomer by remember { mutableStateOf<Customer?>(null) }
    var prescribingDoctor by remember { mutableStateOf("") }
    var prescriptionRef by remember { mutableStateOf("") }
    var overrideJustification by remember { mutableStateOf("") }
    var selectedPaymentMethod by remember { mutableStateOf("Cash") }
    var isInvoiceMode by remember { mutableStateOf(false) }

    var needsDelivery by remember { mutableStateOf(false) }
    var deliveryAddress by remember { mutableStateOf("") }

    var searchQuery by remember { mutableStateOf("") }
    var selectedItemForAdd by remember { mutableStateOf<InventoryItem?>(null) }
    val searchFocusRequester = remember { FocusRequester() }
    val searchBringIntoViewRequester = remember { BringIntoViewRequester() }

    var showCustomerPickerDialog by remember { mutableStateOf(false) }
    var showClearCartConfirmDialog by remember { mutableStateOf(false) }
    var showPrescriptionFields by remember { mutableStateOf(false) }

    var checkoutState by remember { mutableStateOf<DispenseCheckoutState>(DispenseCheckoutState.Idle) }

    val deliveryFee = if (needsDelivery) (deliveryFeeString.toDoubleOrNull() ?: 0.0) else 0.0
    val subtotal = remember(cartItems) { cartItems.sumOf { it.inventoryItem.price * it.quantity } }
    val total = subtotal + deliveryFee

    val hasExpiredItem = remember(cartItems) {
        val now = System.currentTimeMillis()
        cartItems.any { it.inventoryItem.expiryDate in 1..now }
    }

    val hasZeroPricedItem = remember(cartItems) {
        cartItems.any { it.inventoryItem.price <= 0.0 }
    }

    val hasRegulatedItem = remember(cartItems) {
        val regulatedKeywords = listOf("antibiotic", "augmentin", "cipro", "narcotic", "morphine", "prescription", "pom", "malacide", "artemether")
        cartItems.any { item ->
            regulatedKeywords.any { kw ->
                item.inventoryItem.name.contains(kw, ignoreCase = true) ||
                item.inventoryItem.category.contains(kw, ignoreCase = true)
            }
        }
    }

    val cartWarnings = remember(cartItems, selectedCustomer) {
        val names = cartItems.map { it.inventoryItem.name }
        com.example.data.ClinicalDdiEngine.checkInteractions(names, selectedCustomer)
    }

    val isCheckoutEnabled = cartItems.isNotEmpty() &&
            !hasExpiredItem &&
            !hasZeroPricedItem &&
            (!needsDelivery || deliveryAddress.isNotBlank()) &&
            (cartWarnings.isEmpty() || overrideJustification.trim().length >= 5) &&
            checkoutState !is DispenseCheckoutState.InProgress

    // Add to Cart Dialog
    selectedItemForAdd?.let { item ->
        AddToCartDialog(
            item = item,
            inventory = effectiveInventory,
            onDismiss = { selectedItemForAdd = null },
            onConfirm = { confirmedItem, quantity ->
                viewModel.addToCart(confirmedItem, quantity)
                Toast.makeText(context, "Added $quantity ${confirmedItem.name} to cart", Toast.LENGTH_SHORT).show()
                selectedItemForAdd = null
                searchQuery = ""
            }
        )
    }

    // Customer Selection Dialog
    if (showCustomerPickerDialog) {
        CustomerPickerDialog(
            customers = customers,
            selectedCustomer = selectedCustomer,
            onSelect = { customer ->
                selectedCustomer = customer
                showCustomerPickerDialog = false
            },
            onDismiss = { showCustomerPickerDialog = false }
        )
    }

    // Clear Cart Confirmation Dialog
    if (showClearCartConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearCartConfirmDialog = false },
            title = { Text("Clear Counter Cart?", fontWeight = FontWeight.Medium) },
            text = { Text("Are you sure you want to remove all items from this active dispense session?") },
            confirmButton = {
                Button(
                    onClick = {
                        onClearCart()
                        showClearCartConfirmDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.error),
                    modifier = Modifier
                        .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                        .testTag("confirm_clear_cart_dialog_button")
                ) {
                    Text("Clear Cart", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearCartConfirmDialog = false },
                    modifier = Modifier
                        .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                        .testTag("cancel_clear_cart_dialog_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    // If currently in a successful checkout state, show the dedicated Success View
    if (checkoutState is DispenseCheckoutState.Success) {
        val successState = checkoutState as DispenseCheckoutState.Success
        DispenseSuccessView(
            state = successState,
            onNewDispense = {
                onClearCart()
                checkoutState = DispenseCheckoutState.Idle
                selectedCustomer = null
                prescribingDoctor = ""
                prescriptionRef = ""
                overrideJustification = ""
                deliveryAddress = ""
                searchQuery = ""
                isInvoiceMode = false
            },
            onViewReceipt = {
                val uri = successState.receiptUri
                if (uri != null) {
                    val mimeType = if (successState.receiptFileName?.endsWith(".pdf", ignoreCase = true) == true) "application/pdf" else "image/png"
                    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, mimeType)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        context.startActivity(Intent.createChooser(viewIntent, "View Dispense Receipt"))
                    } catch (_: Exception) {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = mimeType
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "Share Receipt"))
                    }
                } else {
                    Toast.makeText(context, "Receipt document not available", Toast.LENGTH_SHORT).show()
                }
            },
            modifier = modifier
        )
        return
    }

    // Normal POS Counter Workspace
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .padding(horizontal = CarefluxTheme.spacing.screenPadding, vertical = 8.dp)
            .testTag("dispense_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // ZONE A: POS Header
        item {
            DispenseHeader(
                cartItemCount = cartItems.sumOf { it.quantity },
                onClearCartClick = {
                    if (cartItems.isNotEmpty()) {
                        showClearCartConfirmDialog = true
                    }
                }
            )
        }

        item {
            DispenseSessionSharedBar(viewModel = viewModel)
        }

        // ZONE B: Product Entry / Search Section
        item {
            DispenseSearchSection(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                focusRequester = searchFocusRequester,
                bringIntoViewRequester = searchBringIntoViewRequester,
                inventory = effectiveInventory,
                onSelectItem = { item ->
                    selectedItemForAdd = item
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        // ZONE B: Active Cart Items or Empty State
        if (cartItems.isEmpty()) {
            item {
                DispenseEmptyState(
                    onSearchMedicinesClick = {
                        searchQuery = ""
                        scope.launch {
                            searchBringIntoViewRequester.bringIntoView()
                            searchFocusRequester.requestFocus()
                        }
                    },
                    onBrowseStockClick = onNavigateToStock,
                    isInventoryEmpty = effectiveInventory.isEmpty()
                )
            }
        } else {
            item {
                Text(
                    text = "ACTIVE SALE CART (${cartItems.sumOf { it.quantity }} ${if (cartItems.sumOf { it.quantity } == 1) "item" else "items"})",
                    style = CarefluxTheme.typography.sectionTitle,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                )
            }

            items(cartItems, key = { it.inventoryItem.id }) { item ->
                DispenseCartItemRow(
                    item = item,
                    onIncreaseQuantity = {
                        val currentQty = item.quantity
                        val maxStock = item.inventoryItem.stockQuantity
                        if (currentQty < maxStock) {
                            onQuantityChange(item.inventoryItem.id, currentQty + 1)
                        } else {
                            Toast.makeText(context, "Cannot exceed available stock ($maxStock)", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDecreaseQuantity = {
                        val currentQty = item.quantity
                        if (currentQty > 1) {
                            onQuantityChange(item.inventoryItem.id, currentQty - 1)
                        } else {
                            onRemoveItem(item.inventoryItem.id)
                        }
                    },
                    onRemove = { onRemoveItem(item.inventoryItem.id) },
                    onNeedRefillChange = { need -> onNeedRefillChange(item.inventoryItem.id, need) }
                )
            }

            // Clinical Contraindications & Safety Warnings
            if (cartWarnings.isNotEmpty()) {
                item {
                    CarefluxCard(
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                        borderColor = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("ddi_warning_banner")
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "CLINICAL SAFETY ALERT",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            cartWarnings.forEach { warning ->
                                Text(
                                    text = "• $warning",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = overrideJustification,
                                onValueChange = { overrideJustification = it },
                                label = { Text("Clinical Override Reason (required, min 5 chars)") },
                                placeholder = { Text("e.g. Physician confirmed dosage adjustment") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("override_reason_input")
                            )
                        }
                    }
                }
            }

            // Critical Expired Items Alert
            if (hasExpiredItem) {
                item {
                    CarefluxCard(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        borderColor = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("expired_items_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "CRITICAL COMPLIANCE BLOCK: One or more medications in the cart have EXPIRED and cannot be sold. Remove expired items to proceed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // Zero Price Alert
            if (hasZeroPricedItem) {
                item {
                    CarefluxCard(
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                        borderColor = MaterialTheme.colorScheme.error
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "One or more medications have zero price (₦0.00) configured. Please update pricing in stock before dispensing.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            // ZONE C: Customer & Patient Selection
            item {
                DispenseCustomerSection(
                    selectedCustomer = selectedCustomer,
                    onSelectCustomerClick = { showCustomerPickerDialog = true },
                    onClearCustomerClick = { selectedCustomer = null }
                )
            }

            // ZONE C: Prescription & Physician Details
            item {
                DispensePrescriptionSection(
                    hasRegulatedItem = hasRegulatedItem,
                    isExpanded = showPrescriptionFields || hasRegulatedItem,
                    onToggleExpand = { showPrescriptionFields = !showPrescriptionFields },
                    prescribingDoctor = prescribingDoctor,
                    onPrescribingDoctorChange = { prescribingDoctor = it },
                    prescriptionRef = prescriptionRef,
                    onPrescriptionRefChange = { prescriptionRef = it }
                )
            }

            // ZONE C: Fulfillment / Delivery Details
            item {
                DispenseDeliverySection(
                    needsDelivery = needsDelivery,
                    onDeliveryToggled = { needsDelivery = it },
                    deliveryFeeString = deliveryFeeString,
                    onDeliveryFeeChange = onDeliveryFeeChange,
                    deliveryAddress = deliveryAddress,
                    onDeliveryAddressChange = { deliveryAddress = it }
                )
            }

            // ZONE C: Payment Method & Mode
            item {
                DispensePaymentSection(
                    selectedMethod = selectedPaymentMethod,
                    onMethodSelect = { selectedPaymentMethod = it },
                    isInvoice = isInvoiceMode,
                    onInvoiceToggled = { isInvoiceMode = it }
                )
            }

            // ZONE C: Transaction Summary Ledger
            item {
                DispenseSummarySection(
                    subtotal = subtotal,
                    deliveryFee = deliveryFee,
                    total = total
                )
            }

            // Failure Banner (if previous attempt failed)
            if (checkoutState is DispenseCheckoutState.Failure) {
                item {
                    val failureMessage = (checkoutState as DispenseCheckoutState.Failure).message
                    CarefluxCard(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        borderColor = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("checkout_failure_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Checkout could not be completed",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = "$failureMessage. Your cart is preserved.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            IconButton(
                                onClick = { checkoutState = DispenseCheckoutState.Idle },
                                modifier = Modifier.size(CarefluxTheme.spacing.minTouchTarget)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Dismiss error",
                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }
            }

            // ZONE D: Primary Checkout Action
            item {
                DispenseCheckoutAction(
                    isInvoice = isInvoiceMode,
                    isEnabled = isCheckoutEnabled,
                    isLoading = checkoutState is DispenseCheckoutState.InProgress,
                    onClick = {
                        if (checkoutState is DispenseCheckoutState.InProgress) return@DispenseCheckoutAction
                        checkoutState = DispenseCheckoutState.InProgress

                        scope.launch {
                            try {
                                val paymentStatus = if (isInvoiceMode) {
                                    PaymentStatus.PENDING_INVOICE
                                } else {
                                    PaymentStatus.PAID
                                }

                                val checkoutResult = viewModel.completeCheckout(
                                    cartItems = cartItems,
                                    customer = selectedCustomer,
                                    overrideReason = if (overrideJustification.isNotBlank()) overrideJustification else null,
                                    prescribingDoctor = prescribingDoctor.takeIf { it.isNotBlank() },
                                    prescriptionRef = prescriptionRef.takeIf { it.isNotBlank() },
                                    paymentMethod = selectedPaymentMethod,
                                    paymentStatus = paymentStatus,
                                    isInvoice = isInvoiceMode
                                )

                                if (checkoutResult.isSuccess) {
                                    val completedTx = checkoutResult.getOrNull()
                                    val secondaryWarnings = mutableListOf<String>()

                                    val resolvedBranchName = viewModel.currentPharmacistBranchName.value?.takeIf { it.isNotBlank() }
                                    val resolvedPharmacist = viewModel.currentPharmacistName.value?.takeIf { it.isNotBlank() }

                                    val (docUri, docFileName) = try {
                                        DocumentGenerator.generateDocument(
                                            context = context,
                                            isInvoice = isInvoiceMode,
                                            cartItems = cartItems,
                                            deliveryFee = deliveryFee,
                                            totalAmount = total,
                                            customerName = selectedCustomer?.name ?: "Guest",
                                            customerPhone = selectedCustomer?.phoneNumber?.ifBlank { "Not provided" } ?: "Not provided",
                                            deliveryAddress = if (needsDelivery) deliveryAddress else "In-Store Pickup",
                                            pharmacistName = resolvedPharmacist,
                                            pharmacyName = resolvedBranchName
                                        )
                                    } catch (e: Exception) {
                                        secondaryWarnings.add("Receipt PDF could not be generated.")
                                        Pair(null, null)
                                    }

                                    // Secondary Action 1: Add Receipt
                                    if (!docFileName.isNullOrEmpty()) {
                                        try {
                                            viewModel.addReceipt(
                                                customerName = selectedCustomer?.name ?: "Guest",
                                                totalAmount = total,
                                                imageFileName = docFileName,
                                                isInvoice = isInvoiceMode,
                                                paymentStatus = paymentStatus,
                                                clientTransactionId = completedTx?.clientTransactionId
                                            )
                                        } catch (e: Exception) {
                                            secondaryWarnings.add("Receipt record could not be saved to local list.")
                                        }
                                    }

                                    // Secondary Action 2: Customer Medication History
                                    if (selectedCustomer != null) {
                                        try {
                                            val nowMs = System.currentTimeMillis()
                                            cartItems.forEach { item ->
                                                val rawName = item.inventoryItem.name
                                                val dosage = item.inventoryItem.dosage
                                                val formattedName = if (dosage.isNotBlank() && !dosage.equals("N/A", ignoreCase = true) && !rawName.contains(dosage, ignoreCase = true)) {
                                                    "$rawName $dosage"
                                                } else {
                                                    rawName
                                                }
                                                val cycleDays = if (item.needsRefill) 30 else 0
                                                val nextRefill = if (item.needsRefill) nowMs + (30L * 24 * 60 * 60 * 1000) else nowMs
                                                viewModel.addCustomerMedication(
                                                    customerId = selectedCustomer!!.id,
                                                    invItemId = item.inventoryItem.id,
                                                    medName = formattedName,
                                                    customDosage = item.inventoryItem.dosage.ifBlank { "Standard Dosage" } + " (Qty: ${item.quantity})",
                                                    cost = item.inventoryItem.price * item.quantity,
                                                    cycleDays = cycleDays,
                                                    nextRefill = nextRefill,
                                                    dateAdded = nowMs
                                                )
                                            }
                                        } catch (e: Exception) {
                                            secondaryWarnings.add("Customer medication history could not be updated.")
                                        }

                                        // Optional messaging dispatch with truthful status verification
                                        try {
                                            if (selectedCustomer!!.phoneNumber.isNotEmpty()) {
                                                val itemsSummary = cartItems.joinToString(", ") { "${it.inventoryItem.name} (x${it.quantity})" }
                                                val dispatchResult = viewModel.sendDispenseConfirmation(
                                                    patientName = selectedCustomer!!.name,
                                                    phone = selectedCustomer!!.phoneNumber,
                                                    itemsSummary = itemsSummary,
                                                    amount = total
                                                )
                                                when (dispatchResult) {
                                                    is com.example.util.CarefluxMessagingManager.DispatchResult.Failed -> {
                                                        secondaryWarnings.add("SMS confirmation could not be sent (${dispatchResult.error}).")
                                                    }
                                                    is com.example.util.CarefluxMessagingManager.DispatchResult.Blocked -> {
                                                        secondaryWarnings.add("SMS confirmation blocked (${dispatchResult.reason}).")
                                                    }
                                                    else -> { /* Delivered or Skipped/No-op: truth preserved */ }
                                                }
                                            }
                                        } catch (e: Exception) {
                                            secondaryWarnings.add("SMS dispatch encountered an error.")
                                        }
                                    }

                                    // Notify legacy callback if wired
                                    onCheckout?.invoke(
                                        selectedCustomer,
                                        total,
                                        docFileName ?: "",
                                        isInvoiceMode,
                                        paymentStatus,
                                        overrideJustification,
                                        prescribingDoctor,
                                        prescriptionRef
                                    )

                                    val postSaleWarning = if (secondaryWarnings.isNotEmpty()) {
                                        "Dispense completed. " + secondaryWarnings.joinToString(" ")
                                    } else null

                                    checkoutState = DispenseCheckoutState.Success(
                                        saleTransaction = completedTx,
                                        totalAmount = total,
                                        receiptUri = docUri,
                                        receiptFileName = docFileName,
                                        customerName = selectedCustomer?.name ?: "Walk-in Patient",
                                        isInvoice = isInvoiceMode,
                                        postSaleWarning = postSaleWarning
                                    )
                                } else {
                                    val err = checkoutResult.exceptionOrNull()?.localizedMessage ?: "Unknown error"
                                    val sanitized = when {
                                        err.contains("Insufficient", ignoreCase = true) -> err
                                        err.contains("Price changed", ignoreCase = true) -> err
                                        err.contains("expired", ignoreCase = true) -> "One or more selected batches have expired."
                                        err.contains("branch", ignoreCase = true) -> "Active branch configuration error. Please verify branch selection."
                                        else -> "Transaction could not be completed ($err)"
                                    }
                                    checkoutState = DispenseCheckoutState.Failure(sanitized)
                                }
                            } catch (e: Exception) {
                                checkoutState = DispenseCheckoutState.Failure("Checkout error: ${e.localizedMessage ?: "Unexpected error"}")
                            }
                        }
                    }
                )
            }
        }

        item {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

/**
 * Zone A: POS Context Header.
 */
@Composable
private fun DispenseHeader(
    cartItemCount: Int,
    onClearCartClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .testTag("dispense_header"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(
                text = "Dispense",
                style = CarefluxTheme.typography.screenTitle,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurface
            )
            Text(
                text = "Pharmacy Counter POS Workspace",
                style = CarefluxTheme.typography.metadata,
                color = CarefluxTheme.colors.onSurfaceVariant
            )
        }

        if (cartItemCount > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = CarefluxTheme.colors.primary.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = "$cartItemCount ${if (cartItemCount == 1) "item" else "items"}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.primary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                CarefluxIconButton(
                    onClick = onClearCartClick,
                    icon = Icons.Filled.DeleteOutline,
                    contentDescription = "Clear counter cart",
                    tint = CarefluxTheme.colors.error,
                    testTag = "clear_cart_button"
                )
            }
        }
    }
}

/**
 * Zone B: Product Entry Search Section.
 * Operates over existing inventory state.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DispenseSearchSection(
    query: String,
    onQueryChange: (String) -> Unit,
    focusRequester: FocusRequester? = null,
    bringIntoViewRequester: BringIntoViewRequester? = null,
    inventory: List<InventoryItem>,
    onSelectItem: (InventoryItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val filteredResults = remember(query, inventory) {
        if (query.trim().isBlank()) {
            emptyList()
        } else {
            val q = query.trim()
            inventory.filter { item ->
                item.name.contains(q, ignoreCase = true) ||
                item.brand.contains(q, ignoreCase = true) ||
                item.dosage.contains(q, ignoreCase = true) ||
                item.unitForm.contains(q, ignoreCase = true) ||
                item.category.contains(q, ignoreCase = true)
            }.take(6)
        }
    }

    Column(modifier = modifier) {
        CarefluxSearchField(
            query = query,
            onQueryChange = onQueryChange,
            placeholder = "Search medicines (name, brand, dosage)...",
            focusRequester = focusRequester,
            modifier = Modifier.then(
                if (bringIntoViewRequester != null) {
                    Modifier.bringIntoViewRequester(bringIntoViewRequester)
                } else {
                    Modifier
                }
            ),
            testTag = "pos_product_search"
        )

        if (query.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            CarefluxCard(
                borderColor = CarefluxTheme.colors.outlineVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (filteredResults.isEmpty()) "No matching medicines" else "Matching Medicines (${filteredResults.size})",
                            style = CarefluxTheme.typography.metadata,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                        IconButton(
                            onClick = { onQueryChange("") },
                            modifier = Modifier.size(CarefluxTheme.spacing.minTouchTarget)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Clear search",
                                tint = CarefluxTheme.colors.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    if (filteredResults.isEmpty()) {
                        Text(
                            text = "No medications found matching \"$query\".",
                            style = MaterialTheme.typography.bodySmall,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        filteredResults.forEach { item ->
                            val isOutOfStock = item.stockQuantity <= 0
                            val isNotPriced = item.price <= 0.0
                            val isAddable = !isOutOfStock && !isNotPriced

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                    .clickable(enabled = isAddable) {
                                        onSelectItem(item)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp)
                                    .testTag("search_result_${item.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = if (isAddable) CarefluxTheme.colors.onSurface else CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.6f)
                                    )
                                    val details = listOfNotNull(
                                        item.dosage.takeIf { it.isNotBlank() },
                                        item.unitForm.takeIf { it.isNotBlank() },
                                        item.category.takeIf { it.isNotBlank() }
                                    ).joinToString(" • ")
                                    if (details.isNotBlank()) {
                                        Text(
                                            text = details,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = CarefluxTheme.colors.onSurfaceVariant
                                        )
                                    }
                                }

                                Column(horizontalAlignment = Alignment.End) {
                                    if (isNotPriced) {
                                        Text(
                                            text = "Not priced",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CarefluxTheme.colors.error,
                                            fontWeight = FontWeight.Medium
                                        )
                                    } else {
                                        Text(
                                            text = "₦${"%,.2f".format(item.price)}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = CarefluxTheme.colors.onSurface
                                        )
                                    }

                                    if (isOutOfStock) {
                                        Text(
                                            text = "Out of stock",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CarefluxTheme.colors.error,
                                            fontWeight = FontWeight.Medium
                                        )
                                    } else {
                                        Text(
                                            text = "${item.stockQuantity} in stock",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CarefluxTheme.colors.primary,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(color = CarefluxTheme.colors.outlineVariant.copy(alpha = 0.5f))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Zone B: Dedicated Focused Empty State.
 */
@Composable
private fun DispenseEmptyState(
    onSearchMedicinesClick: () -> Unit,
    onBrowseStockClick: () -> Unit,
    isInventoryEmpty: Boolean,
    modifier: Modifier = Modifier
) {
    CarefluxCard(
        borderColor = CarefluxTheme.colors.outlineVariant,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp)
            .testTag("pos_empty_state")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = CircleShape,
                color = CarefluxTheme.colors.primary.copy(alpha = 0.1f),
                modifier = Modifier.size(64.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.PointOfSale,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.primary,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "Start a dispense",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (isInventoryEmpty) {
                    "No medications currently registered in inventory. Add inventory items first."
                } else {
                    "Search medicines above or select from catalog to begin a counter sale."
                },
                style = MaterialTheme.typography.bodySmall,
                color = CarefluxTheme.colors.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CarefluxButton(
                    text = "Search medicines",
                    onClick = onSearchMedicinesClick,
                    icon = Icons.Filled.LocalPharmacy,
                    testTag = "start_dispense_search_button"
                )
                CarefluxSecondaryButton(
                    text = "Browse Stock",
                    onClick = onBrowseStockClick,
                    icon = Icons.Filled.Storefront,
                    testTag = "browse_stock_button"
                )
            }
        }
    }
}

/**
 * Zone B: Cart Item Row with 48dp Touch Targets.
 */
@Composable
internal fun DispenseCartItemRow(
    item: CartItem,
    onIncreaseQuantity: () -> Unit,
    onDecreaseQuantity: () -> Unit,
    onRemove: () -> Unit,
    onNeedRefillChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val maxStock = item.inventoryItem.stockQuantity
    val isAtMaxStock = item.quantity >= maxStock
    val lineTotal = item.inventoryItem.price * item.quantity

    CarefluxCard(
        borderColor = CarefluxTheme.colors.outlineVariant,
        modifier = modifier
            .fillMaxWidth()
            .testTag("cart_item_${item.inventoryItem.id}")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = item.inventoryItem.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )
                    val dosageAndForm = listOfNotNull(
                        item.inventoryItem.dosage.takeIf { it.isNotBlank() },
                        item.inventoryItem.unitForm.takeIf { it.isNotBlank() }
                    ).joinToString(" • ")
                    if (dosageAndForm.isNotBlank()) {
                        Text(
                            text = dosageAndForm,
                            style = MaterialTheme.typography.bodySmall,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "₦" + "%,.2f".format(item.inventoryItem.price) + " each",
                        style = MaterialTheme.typography.labelSmall,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier
                        .size(CarefluxTheme.spacing.minTouchTarget)
                        .testTag("remove_item_${item.inventoryItem.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = "Remove ${item.inventoryItem.name} from cart",
                        tint = CarefluxTheme.colors.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Quantity",
                    style = MaterialTheme.typography.labelSmall,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    modifier = Modifier.padding(end = 8.dp)
                )
                IconButton(
                    onClick = onDecreaseQuantity,
                    modifier = Modifier
                        .size(CarefluxTheme.spacing.minTouchTarget)
                        .testTag("qty_decrease_${item.inventoryItem.id}")
                ) {
                    Surface(
                        shape = CircleShape,
                        color = CarefluxTheme.colors.secondaryContainer,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Remove,
                                contentDescription = "Decrease quantity for ${item.inventoryItem.name}",
                                tint = CarefluxTheme.colors.onSecondaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "${item.quantity}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurface,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 32.dp)
                        .testTag("qty_value_${item.inventoryItem.id}"),
                    textAlign = TextAlign.Center
                )
                IconButton(
                    onClick = onIncreaseQuantity,
                    enabled = !isAtMaxStock,
                    modifier = Modifier
                        .size(CarefluxTheme.spacing.minTouchTarget)
                        .testTag("qty_increase_${item.inventoryItem.id}")
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (!isAtMaxStock) CarefluxTheme.colors.primary else CarefluxTheme.colors.secondaryContainer.copy(alpha = 0.5f),
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "Increase quantity for ${item.inventoryItem.name}",
                                tint = if (!isAtMaxStock) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.4f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = CarefluxTheme.colors.outlineVariant.copy(alpha = 0.5f)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onNeedRefillChange(!item.needsRefill) }
                    .testTag("refill_toggle_${item.inventoryItem.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = item.needsRefill,
                        onCheckedChange = null,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Schedule refill reminder",
                        style = MaterialTheme.typography.bodySmall,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
                Text(
                    text = "₦" + "%,.2f".format(lineTotal),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.primary
                )
            }

            if (isAtMaxStock) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Maximum available shelf stock reached (${maxStock})",
                    style = MaterialTheme.typography.labelSmall,
                    color = AppThemeManager.pendingOrange,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/**
 * Zone C: Customer / Patient Selection Section.
 * Progressive disclosure: Defaults to Walk-in customer.
 */
@Composable
private fun DispenseCustomerSection(
    selectedCustomer: Customer?,
    onSelectCustomerClick: () -> Unit,
    onClearCustomerClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    CarefluxCard(
        borderColor = CarefluxTheme.colors.outlineVariant,
        modifier = modifier
            .fillMaxWidth()
            .testTag("customer_section")
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.Person,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "CUSTOMER / PATIENT",
                        style = CarefluxTheme.typography.metadata,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }

                if (selectedCustomer != null) {
                    TextButton(
                        onClick = onClearCustomerClick,
                        modifier = Modifier.testTag("customer_clear_button")
                    ) {
                        Text(
                            "Switch to Walk-in",
                            style = CarefluxTheme.typography.metadata
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (selectedCustomer == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Walk-in Customer",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Standard OTC / Counter Patient",
                            style = MaterialTheme.typography.bodySmall,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    CarefluxSecondaryButton(
                        text = "Select Customer",
                        onClick = onSelectCustomerClick,
                        icon = Icons.Filled.PersonAdd,
                        modifier = Modifier.defaultMinSize(minWidth = 180.dp),
                        testTag = "customer_select_button"
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedCustomer.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = selectedCustomer.phoneNumber,
                            style = MaterialTheme.typography.bodySmall,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                        if (selectedCustomer.loyaltyPoints > 0) {
                            Text(
                                text = "Loyalty: ${selectedCustomer.loyaltyPoints} pts",
                                style = MaterialTheme.typography.labelSmall,
                                color = CarefluxTheme.colors.primary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    CarefluxSecondaryButton(
                        text = "Change",
                        onClick = onSelectCustomerClick,
                        testTag = "customer_select_button"
                    )
                }
            }
        }
    }
}

/**
 * Zone C: Prescription & Dispensing Details (Collapsible).
 */
@Composable
private fun DispensePrescriptionSection(
    hasRegulatedItem: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    prescribingDoctor: String,
    onPrescribingDoctorChange: (String) -> Unit,
    prescriptionRef: String,
    onPrescriptionRefChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    CarefluxCard(
        borderColor = if (hasRegulatedItem) AppThemeManager.pendingOrange else CarefluxTheme.colors.outlineVariant,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .clickable { onToggleExpand() }
                    .testTag("prescription_details_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.MedicalServices,
                        contentDescription = null,
                        tint = if (hasRegulatedItem) AppThemeManager.pendingOrange else CarefluxTheme.colors.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "PRESCRIPTION & DISPENSING DETAILS",
                        style = CarefluxTheme.typography.metadata,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = onToggleExpand,
                    modifier = Modifier.size(CarefluxTheme.spacing.minTouchTarget)
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = "Toggle prescription details",
                        tint = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }

            if (hasRegulatedItem) {
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    color = AppThemeManager.pendingOrange.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "⚠️ POM/Prescription check advised: Cart contains regulated medications.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AppThemeManager.pendingOrange,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = prescribingDoctor,
                        onValueChange = onPrescribingDoctorChange,
                        label = { Text("Prescribing Physician Name") },
                        placeholder = { Text("e.g. Dr. Jude Cole") },
                        leadingIcon = {
                            Icon(Icons.Filled.MedicalServices, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("prescribing_doctor_input")
                    )

                    OutlinedTextField(
                        value = prescriptionRef,
                        onValueChange = onPrescriptionRefChange,
                        label = { Text("Prescription Reference / Rx ID") },
                        placeholder = { Text("e.g. RX-99201-B") },
                        leadingIcon = {
                            Icon(Icons.Filled.FactCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("prescription_ref_input")
                    )
                }
            }
        }
    }
}

/**
 * Zone C: Delivery & Fulfillment Options (Progressive Disclosure).
 */
@Composable
private fun DispenseDeliverySection(
    needsDelivery: Boolean,
    onDeliveryToggled: (Boolean) -> Unit,
    deliveryFeeString: String,
    onDeliveryFeeChange: (String) -> Unit,
    deliveryAddress: String,
    onDeliveryAddressChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    CarefluxCard(
        borderColor = CarefluxTheme.colors.outlineVariant,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "FULFILLMENT MODE",
                style = CarefluxTheme.typography.metadata,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    selected = !needsDelivery,
                    onClick = { onDeliveryToggled(false) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (!needsDelivery) CarefluxTheme.colors.primary.copy(alpha = 0.15f) else CarefluxTheme.colors.surface,
                    border = BorderStroke(1.dp, if (!needsDelivery) CarefluxTheme.colors.primary else CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                        .testTag("delivery_mode_pickup")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Storefront,
                            contentDescription = null,
                            tint = if (!needsDelivery) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "In-Store Pickup",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (!needsDelivery) FontWeight.Medium else FontWeight.Normal,
                            color = if (!needsDelivery) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    selected = needsDelivery,
                    onClick = { onDeliveryToggled(true) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (needsDelivery) CarefluxTheme.colors.primary.copy(alpha = 0.15f) else CarefluxTheme.colors.surface,
                    border = BorderStroke(1.dp, if (needsDelivery) CarefluxTheme.colors.primary else CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                        .testTag("delivery_mode_delivery")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeliveryDining,
                            contentDescription = null,
                            tint = if (needsDelivery) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Home Delivery",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (needsDelivery) FontWeight.Medium else FontWeight.Normal,
                            color = if (needsDelivery) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = needsDelivery,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = deliveryFeeString,
                        onValueChange = onDeliveryFeeChange,
                        label = { Text("Delivery Surcharge (₦)") },
                        placeholder = { Text("e.g. 1500") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("delivery_fee_input")
                    )

                    OutlinedTextField(
                        value = deliveryAddress,
                        onValueChange = onDeliveryAddressChange,
                        label = { Text("Delivery Destination Address (required)") },
                        placeholder = { Text("e.g. 14 Admiralty Way, Lekki Phase 1") },
                        singleLine = true,
                        isError = deliveryAddress.isBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("delivery_address_input")
                    )
                }
            }
        }
    }
}

/**
 * Zone C: Payment Method Selector & Invoice Mode.
 * Minimum 48dp touch targets, obvious selection state.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DispensePaymentSection(
    selectedMethod: String,
    onMethodSelect: (String) -> Unit,
    isInvoice: Boolean,
    onInvoiceToggled: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val methods = listOf("Cash", "Card", "Bank Transfer", "Mobile Money", "Store Credit")

    CarefluxCard(
        borderColor = CarefluxTheme.colors.outlineVariant,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "SETTLEMENT & PAYMENT METHOD",
                style = CarefluxTheme.typography.metadata,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(10.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                methods.forEach { method ->
                    val isSelected = selectedMethod == method
                    Surface(
                        selected = isSelected,
                        onClick = { onMethodSelect(method) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) CarefluxTheme.colors.primary.copy(alpha = 0.15f) else CarefluxTheme.colors.surface,
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.outlineVariant
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                            .testTag("payment_method_$method")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = CarefluxTheme.colors.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(
                                text = method,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Medium,
                                color = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurface
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = CarefluxTheme.colors.outlineVariant.copy(alpha = 0.5f))
            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .clickable { onInvoiceToggled(!isInvoice) }
                    .padding(vertical = 4.dp)
                    .testTag("invoice_mode_toggle"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = isInvoice,
                    onCheckedChange = onInvoiceToggled,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "Invoice Mode (Pending Payment)",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )
                    Text(
                        text = "Generate invoice for later payment settlement",
                        style = MaterialTheme.typography.labelSmall,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * Zone C: Transaction Breakdown & Total Due Ledger.
 */
@Composable
private fun DispenseSummarySection(
    subtotal: Double,
    deliveryFee: Double,
    total: Double,
    modifier: Modifier = Modifier
) {
    CarefluxCard(
        borderColor = CarefluxTheme.colors.outlineVariant,
        containerColor = TealSurface,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.ReceiptLong,
                    contentDescription = null,
                    tint = CarefluxTheme.colors.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "TRANSACTION BREAKDOWN",
                    style = CarefluxTheme.typography.metadata,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Medications Subtotal",
                    style = MaterialTheme.typography.bodySmall,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                Text(
                    text = "₦${"%,.2f".format(subtotal)}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurface
                )
            }

            if (deliveryFee > 0.0) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Delivery Surcharge",
                        style = MaterialTheme.typography.bodySmall,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                    Text(
                        text = "₦${"%,.2f".format(deliveryFee)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 10.dp),
                color = CarefluxTheme.colors.outlineVariant.copy(alpha = 0.5f)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Total Due",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurface
                )
                Text(
                    text = "₦${"%,.2f".format(total)}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = if (total > 0.0) OKGreen else CarefluxTheme.colors.primary,
                    modifier = Modifier.testTag("pos_summary_total")
                )
            }
        }
    }
}

/**
 * Zone D: Primary Checkout Action Button.
 * Enforces single dominant button, loading indicator, and double-click prevention.
 */
@Composable
private fun DispenseCheckoutAction(
    isInvoice: Boolean,
    isEnabled: Boolean,
    isLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    CarefluxButton(
        text = if (isInvoice) "Generate & Send Invoice" else "Complete Dispense",
        onClick = onClick,
        enabled = isEnabled,
        isLoading = isLoading,
        icon = if (isInvoice) Icons.Filled.Send else Icons.Filled.CheckCircle,
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp),
        testTag = "complete_dispense_button"
    )
}

/**
 * Zone D: Post-Sale Transaction Success View.
 * Displays committed transaction details, receipt affordance, and "New Dispense" CTA.
 */
@Composable
private fun DispenseSuccessView(
    state: DispenseCheckoutState.Success,
    onNewDispense: () -> Unit,
    onViewReceipt: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .padding(CarefluxTheme.spacing.screenPadding)
            .testTag("dispense_success_view"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        item {
            Surface(
                shape = CircleShape,
                color = OKGreen.copy(alpha = 0.12f),
                modifier = Modifier.size(72.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = OKGreen,
                        modifier = Modifier.size(44.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Dispense completed",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurface
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "₦${"%,.2f".format(state.totalAmount)}",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Medium,
                color = OKGreen
            )

            Spacer(modifier = Modifier.height(16.dp))

            CarefluxCard(
                borderColor = CarefluxTheme.colors.outlineVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Customer", style = MaterialTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                        Text(state.customerName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    }

                    state.saleTransaction?.clientTransactionId?.let { txId ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Transaction ID", style = MaterialTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text(txId.take(18) + "...", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Settlement", style = MaterialTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                        Text(
                            if (state.isInvoice) "Pending Invoice" else "Paid",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = if (state.isInvoice) AppThemeManager.pendingOrange else OKGreen
                        )
                    }

                    if (state.postSaleWarning != null) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text(
                            text = state.postSaleWarning,
                            style = MaterialTheme.typography.labelSmall,
                            color = AppThemeManager.pendingOrange
                        )
                    } else {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text(
                            text = "Receipt generated and inventory committed locally. Queued for synchronization.",
                            style = MaterialTheme.typography.labelSmall,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CarefluxSecondaryButton(
                    text = "View / Share Receipt",
                    onClick = onViewReceipt,
                    icon = Icons.Filled.Receipt,
                    modifier = Modifier.weight(1f),
                    testTag = "view_receipt_button"
                )

                CarefluxButton(
                    text = "New Dispense",
                    onClick = onNewDispense,
                    icon = Icons.Filled.PointOfSale,
                    modifier = Modifier.weight(1f),
                    testTag = "new_dispense_button"
                )
            }
        }
    }
}

/**
 * Customer Selection Dialog with local search filter.
 */
@Composable
private fun CustomerPickerDialog(
    customers: List<Customer>,
    selectedCustomer: Customer?,
    onSelect: (Customer) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }

    val filteredCustomers = remember(searchQuery, customers) {
        if (searchQuery.isBlank()) {
            customers
        } else {
            val q = searchQuery.trim().lowercase()
            customers.filter {
                it.name.lowercase().contains(q) ||
                it.phoneNumber.contains(q) ||
                it.city.lowercase().contains(q)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("Select Customer", fontWeight = FontWeight.Medium)
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search by name, phone, city...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))

                if (filteredCustomers.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("No customers found.", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(filteredCustomers, key = { it.id }) { customer ->
                            val isSelected = customer.id == selectedCustomer?.id
                            Surface(
                                selected = isSelected,
                                onClick = { onSelect(customer) },
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSelected) CarefluxTheme.colors.primary.copy(alpha = 0.15f) else CarefluxTheme.colors.surface,
                                border = BorderStroke(1.dp, if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.outlineVariant),
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column {
                                        Text(
                                            text = customer.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = "${customer.phoneNumber} • ${customer.city}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = CarefluxTheme.colors.onSurfaceVariant
                                        )
                                    }
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = CarefluxTheme.colors.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

/**
 * Add To Cart Dialog with batch recommendations and stock checks.
 */
@Composable
fun AddToCartDialog(
    item: InventoryItem,
    inventory: List<InventoryItem>,
    onDismiss: () -> Unit,
    onConfirm: (InventoryItem, Int) -> Unit
) {
    var quantity by remember { mutableStateOf("1") }

    val recommendation = remember(item, inventory) {
        val sameItems = inventory.filter {
            it.name.equals(item.name, ignoreCase = true) &&
            it.stockQuantity > 0 &&
            it.expiryDate > 0L
        }
        val closestItem = sameItems.minByOrNull { it.expiryDate }
        if (closestItem != null && closestItem.id != item.id) {
            if (item.expiryDate == 0L || closestItem.expiryDate < item.expiryDate) {
                closestItem
            } else {
                null
            }
        } else {
            null
        }
    }

    var useRecommendation by remember { mutableStateOf(recommendation != null) }
    val confirmedItem = if (recommendation != null && useRecommendation) recommendation else item
    val qParsed = quantity.toIntOrNull()
    val isExpired = confirmedItem.expiryDate in 1..System.currentTimeMillis()

    val errorMessage = when {
        isExpired -> "CRITICAL COMPLIANCE BLOCK: This medication batch has EXPIRED and cannot be sold."
        quantity.isBlank() -> "Please enter a quantity"
        qParsed == null || qParsed <= 0 -> "Quantity must be greater than 0"
        qParsed > confirmedItem.stockQuantity -> "Exceeds available stock (${confirmedItem.stockQuantity} available)"
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("Add to Cart", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        },
        text = {
            Column {
                Text("Item: ${item.name}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text("Price: ₦${"%,.2f".format(item.price)}", style = MaterialTheme.typography.bodyMedium)
                Text("Available Stock: ${confirmedItem.stockQuantity}", style = MaterialTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)

                if (recommendation != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text(
                                "Recommendation: Closer to Expiry",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.Medium
                            )
                            val df = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
                            Text(
                                "A batch expiring on ${df.format(Date(recommendation.expiryDate))} is available. Prioritize this batch?",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = useRecommendation,
                                    onCheckedChange = { useRecommendation = it }
                                )
                                Text("Use Recommended Batch", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                OutlinedTextField(
                    value = quantity,
                    onValueChange = { quantity = it },
                    label = { Text("Quantity") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = errorMessage != null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorMessage != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (qParsed != null && errorMessage == null) {
                        onConfirm(confirmedItem, qParsed)
                    }
                },
                enabled = errorMessage == null,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("confirm_add_to_cart_dialog_button")
            ) {
                Text("Add to Cart")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("cancel_add_to_cart_dialog_button")
            ) {
                Text("Cancel")
            }
        }
    )
}
