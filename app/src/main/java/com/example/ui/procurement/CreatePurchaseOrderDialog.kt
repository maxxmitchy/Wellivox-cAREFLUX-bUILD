package com.example.ui.procurement

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.InventoryItem
import com.example.data.Supplier
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.components.surfaces.CarefluxCard
import com.example.ui.theme.CarefluxTheme
import java.util.Locale

/**
 * Dialog for drafting a new Purchase Order against a selected Supplier with line items from branch inventory.
 */
@Composable
fun CreatePurchaseOrderDialog(
    suppliers: List<Supplier>,
    inventory: List<InventoryItem>,
    preselectedSupplierId: Long? = null,
    onDismiss: () -> Unit,
    onCreatePo: (supplierId: Long, supplierName: String, expectedDeliveryDate: Long, notes: String, lineItems: List<Triple<Long, Int, Double>>) -> Unit
) {
    val activeSuppliers = remember(suppliers) { suppliers.filter { it.isActive } }

    var selectedSupplier by remember {
        mutableStateOf(
            if (preselectedSupplierId != null) {
                activeSuppliers.firstOrNull { it.id == preselectedSupplierId } ?: activeSuppliers.firstOrNull()
            } else {
                activeSuppliers.firstOrNull()
            }
        )
    }

    var isSupplierDropdownOpen by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf("") }
    var expectedLeadDaysText by remember {
        mutableStateOf(selectedSupplier?.leadTimeDays?.toString() ?: "3")
    }

    // Line items staging: Triple(InventoryItem, Quantity, UnitCost)
    var stagedLines by remember { mutableStateOf(listOf<Triple<InventoryItem, Int, Double>>()) }
    var showAddLineDialog by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val totalCost = remember(stagedLines) {
        stagedLines.sumOf { it.second * it.third }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Draft Purchase Order",
                style = CarefluxTheme.typography.headline,
                fontWeight = FontWeight.Medium
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Supplier Selector
                Text(
                    text = "Select Vendor *",
                    style = CarefluxTheme.typography.caption,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )

                Box(modifier = Modifier.fillMaxWidth()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clickable { isSupplierDropdownOpen = true }
                            .border(1.dp, CarefluxTheme.colors.outlineVariant, RoundedCornerShape(8.dp))
                            .testTag("po_supplier_picker"),
                        shape = RoundedCornerShape(8.dp),
                        color = CarefluxTheme.colors.surface
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = selectedSupplier?.name ?: "Select a supplier",
                                style = CarefluxTheme.typography.body,
                                color = if (selectedSupplier != null) CarefluxTheme.colors.onSurface else CarefluxTheme.colors.onSurfaceVariant
                            )
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = CarefluxTheme.colors.onSurfaceVariant)
                        }
                    }

                    DropdownMenu(
                        expanded = isSupplierDropdownOpen,
                        onDismissRequest = { isSupplierDropdownOpen = false }
                    ) {
                        activeSuppliers.forEach { supplier ->
                            DropdownMenuItem(
                                text = { Text(supplier.name) },
                                onClick = {
                                    selectedSupplier = supplier
                                    expectedLeadDaysText = supplier.leadTimeDays.toString()
                                    isSupplierDropdownOpen = false
                                }
                            )
                        }
                    }
                }

                // Lead days & Expected date
                OutlinedTextField(
                    value = expectedLeadDaysText,
                    onValueChange = { expectedLeadDaysText = it },
                    label = { Text("Expected Lead Time (Days)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("po_lead_days_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedBorderColor = CarefluxTheme.colors.outline,
                        focusedBorderColor = CarefluxTheme.colors.primary,
                        disabledBorderColor = CarefluxTheme.colors.outlineVariant
                    )
                )

                // Notes
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Order Notes / Instructions") },
                    placeholder = { Text("e.g. Urgent morning delivery") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("po_notes_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedBorderColor = CarefluxTheme.colors.outline,
                        focusedBorderColor = CarefluxTheme.colors.primary,
                        disabledBorderColor = CarefluxTheme.colors.outlineVariant
                    )
                )

                // Line Items Section
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Line Items (${stagedLines.size})",
                        style = CarefluxTheme.typography.subheading,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )

                    CarefluxSecondaryButton(
                        text = "Add Item",
                        onClick = { showAddLineDialog = true },
                        icon = Icons.Default.Add,
                        testTag = "add_po_line_button"
                    )
                }

                if (stagedLines.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CarefluxTheme.colors.secondaryContainer, RoundedCornerShape(8.dp))
                            .padding(14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Add at least one medicine line item to draft this purchase order.",
                            style = CarefluxTheme.typography.caption,
                            color = CarefluxTheme.colors.onSecondaryContainer
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(stagedLines) { triple ->
                            val (item, qty, cost) = triple
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(CarefluxTheme.colors.surface, RoundedCornerShape(6.dp))
                                    .border(1.dp, CarefluxTheme.colors.outlineVariant, RoundedCornerShape(6.dp))
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = CarefluxTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = CarefluxTheme.colors.onSurface
                                    )
                                    Text(
                                        text = "$qty units @ ₦%,.2f = ₦%,.2f".format(Locale.getDefault(), cost, qty * cost),
                                        style = CarefluxTheme.typography.caption,
                                        color = CarefluxTheme.colors.onSurfaceVariant
                                    )
                                }

                                IconButton(
                                    onClick = { stagedLines = stagedLines.filter { it != triple } },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Remove line", tint = CarefluxTheme.colors.error, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }

                    // Total Calculation
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Estimated Total Value:", style = CarefluxTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Text(
                            "₦%,.2f".format(Locale.getDefault(), totalCost),
                            style = CarefluxTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.primary
                        )
                    }
                }

                if (validationError != null) {
                    Text(
                        text = validationError ?: "",
                        style = CarefluxTheme.typography.bodySmall,
                        color = CarefluxTheme.colors.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val supplier = selectedSupplier
                    if (supplier == null) {
                        validationError = "Please select a supplier."
                        return@TextButton
                    }
                    if (stagedLines.isEmpty()) {
                        validationError = "Please add at least one line item."
                        return@TextButton
                    }
                    val days = expectedLeadDaysText.toLongOrNull() ?: 3L
                    val expectedDeliveryDate = System.currentTimeMillis() + (days * 24L * 60L * 60L * 1000L)
                    val rawLines = stagedLines.map { Triple(it.first.id.toLong(), it.second, it.third) }
                    onCreatePo(supplier.id, supplier.name, expectedDeliveryDate, notes.trim(), rawLines)
                },
                modifier = Modifier.testTag("confirm_create_po_button")
            ) {
                Text("Draft Purchase Order", fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )

    // Sub-dialog to pick an inventory item and assign quantity & cost
    if (showAddLineDialog) {
        AddPoLineItemDialog(
            inventory = inventory,
            onDismiss = { showAddLineDialog = false },
            onAddLine = { item, qty, cost ->
                stagedLines = stagedLines + Triple(item, qty, cost)
                showAddLineDialog = false
            }
        )
    }
}

/**
 * Sub-dialog for adding a product line item to the draft PO.
 */
@Composable
fun AddPoLineItemDialog(
    inventory: List<InventoryItem>,
    onDismiss: () -> Unit,
    onAddLine: (InventoryItem, Int, Double) -> Unit
) {
    var selectedItem by remember { mutableStateOf(inventory.firstOrNull()) }
    var isItemDropdownOpen by remember { mutableStateOf(false) }
    var quantityText by remember { mutableStateOf("10") }
    var unitCostText by remember { mutableStateOf(selectedItem?.price?.takeIf { it > 0.0 }?.toString() ?: "100.0") }
    var itemSearch by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    val filteredItems = remember(inventory, itemSearch) {
        if (itemSearch.isBlank()) inventory else inventory.filter {
            it.name.contains(itemSearch, ignoreCase = true) || it.brand.contains(itemSearch, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Order Line Item", fontWeight = FontWeight.Medium) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Select Product *", style = CarefluxTheme.typography.caption, color = CarefluxTheme.colors.onSurfaceVariant)

                Box(modifier = Modifier.fillMaxWidth()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clickable { isItemDropdownOpen = true }
                            .border(1.dp, CarefluxTheme.colors.outlineVariant, RoundedCornerShape(8.dp)),
                        shape = RoundedCornerShape(8.dp),
                        color = CarefluxTheme.colors.surface
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = selectedItem?.name ?: "Select a medication",
                                style = CarefluxTheme.typography.body,
                                color = if (selectedItem != null) CarefluxTheme.colors.onSurface else CarefluxTheme.colors.onSurfaceVariant
                            )
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                        }
                    }

                    DropdownMenu(
                        expanded = isItemDropdownOpen,
                        onDismissRequest = { isItemDropdownOpen = false }
                    ) {
                        OutlinedTextField(
                            value = itemSearch,
                            onValueChange = { itemSearch = it },
                            placeholder = { Text("Search...") },
                            modifier = Modifier
                                .padding(8.dp)
                                .fillMaxWidth()
                        )
                        filteredItems.take(25).forEach { item ->
                            DropdownMenuItem(
                                text = { Text("${item.name} (${item.dosage})") },
                                onClick = {
                                    selectedItem = item
                                    unitCostText = (item.price.takeIf { it > 0.0 } ?: 100.0).toString()
                                    isItemDropdownOpen = false
                                }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = quantityText,
                    onValueChange = { quantityText = it },
                    label = { Text("Quantity to Order *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedBorderColor = CarefluxTheme.colors.outline,
                        focusedBorderColor = CarefluxTheme.colors.primary,
                        disabledBorderColor = CarefluxTheme.colors.outlineVariant
                    )
                )

                OutlinedTextField(
                    value = unitCostText,
                    onValueChange = { unitCostText = it },
                    label = { Text("Unit Cost (₦) *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedBorderColor = CarefluxTheme.colors.outline,
                        focusedBorderColor = CarefluxTheme.colors.primary,
                        disabledBorderColor = CarefluxTheme.colors.outlineVariant
                    )
                )

                if (errorText != null) {
                    Text(errorText ?: "", style = CarefluxTheme.typography.caption, color = CarefluxTheme.colors.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val item = selectedItem
                    val qty = quantityText.toIntOrNull()
                    val cost = unitCostText.toDoubleOrNull()
                    if (item == null) {
                        errorText = "Please select a product."
                    } else if (qty == null || qty <= 0) {
                        errorText = "Enter a positive quantity."
                    } else if (cost == null || cost <= 0.0) {
                        errorText = "Enter a valid cost."
                    } else {
                        onAddLine(item, qty, cost)
                    }
                }
            ) {
                Text("Add Item", fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
