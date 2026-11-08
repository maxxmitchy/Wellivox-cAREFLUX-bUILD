package com.example.ui.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.ui.theme.CarefluxTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// =========================================================================
// 1. RECEIVE STOCK DIALOG (Stock Intake / Lot Registration)
// =========================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiveStockDialog(
    item: InventoryItem,
    batches: List<InventoryBatch>,
    onDismiss: () -> Unit,
    onConfirm: (
        quantity: Int,
        batchNumber: String,
        expiryDate: Long,
        supplier: String,
        costPrice: Double?,
        price: Double,
        notes: String,
        onResult: (Boolean, String) -> Unit
    ) -> Unit
) {
    val hasExistingBatches = batches.isNotEmpty()
    var quantityStr by remember { mutableStateOf("") }
    var batchNumber by remember {
        mutableStateOf(
            item.batchNumber.takeIf {
                it.isNotBlank() &&
                    !it.startsWith("LOT-", ignoreCase = true) &&
                    !it.startsWith("BAT-", ignoreCase = true) &&
                    !it.startsWith("MIGRATED-LEGACY-", ignoreCase = true) &&
                    !it.equals("N/A", ignoreCase = true) &&
                    !it.equals("None", ignoreCase = true)
            } ?: ""
        )
    }
    var supplier by remember { mutableStateOf(if (hasExistingBatches) "" else item.supplier) }
    var costPriceStr by remember { mutableStateOf("") }
    var sellingPriceStr by remember { mutableStateOf(if (item.price > 0) item.price.toString() else "") }
    var notes by remember { mutableStateOf("Standard Goods Receipt") }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val sdf = remember {
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).apply {
            isLenient = false
        }
    }
    val defaultExpiryStr = if (!hasExistingBatches && item.expiryDate > 0) sdf.format(Date(item.expiryDate)) else ""
    var expiryDateStr by remember { mutableStateOf(defaultExpiryStr) }

    val qty = quantityStr.toIntOrNull() ?: 0
    val costPrice = costPriceStr.toDoubleOrNull()
    val sellingPrice = sellingPriceStr.toDoubleOrNull() ?: item.price

    val parsedExpiry = remember(expiryDateStr) {
        if (expiryDateStr.isBlank()) {
            Pair(true, 0L)
        } else {
            try {
                val date = sdf.parse(expiryDateStr.trim())
                if (date != null) Pair(true, date.time) else Pair(false, 0L)
            } catch (_: Exception) {
                Pair(false, 0L)
            }
        }
    }
    val parsedExpiryMs = parsedExpiry.second

    val isQtyValid = qty > 0
    val normalizedBatchNumber = batchNumber.trim()
    val matchingBatches = batches.filter {
        it.batchNumber.trim().equals(normalizedBatchNumber, ignoreCase = true)
    }
    val matchingBatch = matchingBatches.singleOrNull()
    val hasAmbiguousBatchIdentity = matchingBatches.size > 1
    val isInactiveExistingBatch = matchingBatch != null &&
        matchingBatch.status !in listOf(BatchStatus.ACTIVE, BatchStatus.DEPLETED)
    val effectiveExpiry = if (parsedExpiryMs > 0L) parsedExpiryMs else matchingBatch?.expiryDate ?: 0L
    val isExpiryValid = parsedExpiry.first && effectiveExpiry > System.currentTimeMillis()
    val isExpiryCompatibleWithExistingBatch = matchingBatch == null ||
        parsedExpiryMs == 0L || parsedExpiryMs == matchingBatch.expiryDate
    val isBatchValid = normalizedBatchNumber.isNotBlank() &&
        !normalizedBatchNumber.startsWith("LOT-", ignoreCase = true) &&
        !normalizedBatchNumber.startsWith("BAT-", ignoreCase = true) &&
        !normalizedBatchNumber.startsWith("MIGRATED-LEGACY-", ignoreCase = true) &&
        !normalizedBatchNumber.equals("N/A", ignoreCase = true) &&
        !normalizedBatchNumber.equals("None", ignoreCase = true) &&
        !hasAmbiguousBatchIdentity &&
        !isInactiveExistingBatch &&
        isExpiryCompatibleWithExistingBatch
    val isCostValid = costPriceStr.isBlank() || (costPrice != null && costPrice.isFinite() && costPrice >= 0.0)
    val isSellingValid = sellingPriceStr.isBlank() || (sellingPriceStr.toDoubleOrNull() != null && sellingPrice >= 0.0)

    val isValid = isQtyValid && isBatchValid && isExpiryValid && isCostValid && isSellingValid

    AlertDialog(
        onDismissRequest = {
            if (!isSubmitting) onDismiss()
        },
        title = {
            Column {
                Text(
                    text = when {
                        matchingBatch != null -> "Add to Existing Batch"
                        hasExistingBatches -> "Add New Batch"
                        else -> "Receive Initial Stock"
                    },
                    style = CarefluxTheme.typography.sectionTitle,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${item.name} (${item.dosage})",
                    style = CarefluxTheme.typography.body,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (errorMessage != null) {
                    Surface(
                        color = Color(0xFFFDE8E8),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color(0xFFF8B4B4)),
                        modifier = Modifier.fillMaxWidth().testTag("receive_error_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.ErrorOutline,
                                contentDescription = "Intake error",
                                tint = Color(0xFFC81E1E),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = errorMessage!!,
                                style = CarefluxTheme.typography.metadata,
                                color = Color(0xFF9B1C1C)
                            )
                        }
                    }
                }

                // Current stock position summary
                Surface(
                    color = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Current Stock: ${item.stockQuantity} units",
                            style = CarefluxTheme.typography.body,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (qty > 0) {
                            Text(
                                text = "New Total: ${item.stockQuantity + qty} units",
                                style = CarefluxTheme.typography.body,
                                fontWeight = FontWeight.SemiBold,
                                color = CarefluxTheme.colors.primary
                            )
                        }
                    }
                }

                // Quantity Input
                OutlinedTextField(
                    value = quantityStr,
                    onValueChange = {
                        quantityStr = it.filter { ch -> ch.isDigit() }
                        errorMessage = null
                    },
                    label = { Text("Quantity Received *") },
                    placeholder = { Text("e.g. 50") },
                    singleLine = true,
                    isError = quantityStr.isNotBlank() && !isQtyValid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("receive_qty_input")
                )

                // Batch Number
                OutlinedTextField(
                    value = batchNumber,
                    onValueChange = {
                        batchNumber = it
                        errorMessage = null
                    },
                    label = { Text("Batch / Lot Number *") },
                    singleLine = true,
                    isError = !isBatchValid,
                    supportingText = when {
                        batchNumber.isBlank() || normalizedBatchNumber.startsWith("LOT-", true) ||
                            normalizedBatchNumber.startsWith("BAT-", true) ||
                            normalizedBatchNumber.startsWith("MIGRATED-LEGACY-", true) ||
                            normalizedBatchNumber.equals("N/A", true) ||
                            normalizedBatchNumber.equals("None", true) ->
                            ({ Text("Enter the actual manufacturer's batch number, not an app-generated placeholder.") })
                        hasAmbiguousBatchIdentity -> ({ Text("Multiple records use this batch number. Resolve the duplicate batch records before receiving.") })
                        isInactiveExistingBatch -> ({ Text("This lot is not active. Resolve its quarantine, damage or expiry status before receiving.") })
                        matchingBatch != null && !isExpiryCompatibleWithExistingBatch -> ({ Text("The expiry date must match the date already recorded for this batch.") })
                        matchingBatch != null && matchingBatch.status == BatchStatus.DEPLETED -> ({
                            Text("Depleted lot found. It will be reopened with this receipt; expiry: ${sdf.format(Date(matchingBatch.expiryDate))}.")
                        })
                        matchingBatch != null && matchingBatch.expiryDate > 0L -> ({
                            Text("Existing batch found. New quantity will be added to this lot; expiry: ${sdf.format(Date(matchingBatch.expiryDate))}.")
                        })
                        matchingBatch != null -> ({ Text("Existing batch found. Enter its valid expiry date to continue.") })
                        else -> ({ Text("Use the actual batch number printed by the manufacturer.") })
                    },
                    modifier = Modifier.fillMaxWidth().testTag("receive_batch_input")
                )

                // Expiry Date (YYYY-MM-DD)
                OutlinedTextField(
                    value = expiryDateStr,
                    onValueChange = {
                        expiryDateStr = it
                        errorMessage = null
                    },
                    label = { Text("Expiry Date (YYYY-MM-DD)") },
                    placeholder = { Text("2026-12-31") },
                    singleLine = true,
                    isError = !isExpiryValid,
                    supportingText = if (!isExpiryValid) {
                        { Text("Format must be YYYY-MM-DD", color = Color(0xFFC81E1E)) }
                    } else null,
                    modifier = Modifier.fillMaxWidth().testTag("receive_expiry_input")
                )

                // Supplier
                OutlinedTextField(
                    value = supplier,
                    onValueChange = { supplier = it },
                    label = { Text("Supplier / Distributor") },
                    placeholder = { Text("e.g. Chi Pharma, Emzor") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Prices
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = costPriceStr,
                        onValueChange = { costPriceStr = it },
                        label = { Text("Cost (₦)") },
                        singleLine = true,
                        isError = !isCostValid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = sellingPriceStr,
                        onValueChange = { sellingPriceStr = it },
                        label = { Text("Selling (₦)") },
                        singleLine = true,
                        isError = !isSellingValid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                }

                // Intake Notes
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Intake Reference / Invoice Notes") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isValid && !isSubmitting) {
                        isSubmitting = true
                        errorMessage = null
                        onConfirm(
                            qty,
                            batchNumber.trim(),
                            parsedExpiryMs,
                            supplier.trim(),
                            costPrice,
                            sellingPrice,
                            notes.trim()
                        ) { success, msg ->
                            isSubmitting = false
                            if (!success) {
                                errorMessage = msg
                            }
                        }
                    }
                },
                enabled = isValid && !isSubmitting,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("confirm_receive_button")
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = CarefluxTheme.colors.onPrimary,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Receiving...")
                } else {
                    Text(when {
                        matchingBatch != null -> "Add to Batch"
                        hasExistingBatches -> "Add New Batch"
                        else -> "Confirm Intake"
                    })
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSubmitting,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("cancel_receive_button")
            ) {
                Text("Cancel")
            }
        }
    )
}

// =========================================================================
// 2. ADJUST STOCK DIALOG (Stock Level Correction & Write-Off)
// =========================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdjustStockDialog(
    item: InventoryItem,
    batches: List<InventoryBatch>,
    onDismiss: () -> Unit,
    onConfirm: (newTotalQuantity: Int, reason: String, targetBatchId: Int?, targetBatchGlobalId: String?) -> Unit
) {
    val activeBatches = remember(batches) { batches.filter { it.status == BatchStatus.ACTIVE } }

    var selectedBatch by remember(activeBatches) {
        mutableStateOf(activeBatches.firstOrNull())
    }
    var isBatchDropdownExpanded by remember { mutableStateOf(false) }

    // Adjustment mode: Add (+), Deduct (-), or Absolute New Value
    var adjustmentDeltaStr by remember { mutableStateOf("") }
    var isDeduction by remember { mutableStateOf(false) }

    var reason by remember { mutableStateOf("") }
    var isReasonDropdownExpanded by remember { mutableStateOf(false) }

    val standardReasons = listOf(
        "Physical Count Correction",
        "Damaged / Broken Packaging",
        "Spillage / Waste",
        "Customer Return",
        "Dispensing Error Rectification",
        "Expired Stock Quarantine Removal"
    )

    val deltaMagnitude = adjustmentDeltaStr.toIntOrNull() ?: 0
    val signedDelta = if (isDeduction) -deltaMagnitude else deltaMagnitude

    // Batch level calculations
    val currentBatchStock = selectedBatch?.stockQuantity ?: item.stockQuantity
    val newBatchStock = (currentBatchStock + signedDelta).coerceAtLeast(0)

    val currentTotalStock = item.stockQuantity
    val newTotalStock = (currentTotalStock + signedDelta).coerceAtLeast(0)

    val isValid = deltaMagnitude > 0 &&
            reason.isNotBlank() &&
            (!isDeduction || currentBatchStock >= deltaMagnitude) &&
            (selectedBatch != null || activeBatches.isEmpty())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = "Adjust Stock Level",
                    style = CarefluxTheme.typography.sectionTitle,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${item.name} (${item.dosage})",
                    style = CarefluxTheme.typography.body,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Batch Selector if multiple active batches exist
                if (activeBatches.size > 1) {
                    Text(
                        text = "Target Batch Lot *",
                        style = CarefluxTheme.typography.metadata,
                        fontWeight = FontWeight.SemiBold
                    )
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { isBatchDropdownExpanded = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = selectedBatch?.let { "Batch: ${it.batchNumber} (${it.stockQuantity} units)" } ?: "Select target lot",
                                modifier = Modifier.weight(1f)
                            )
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(
                            expanded = isBatchDropdownExpanded,
                            onDismissRequest = { isBatchDropdownExpanded = false }
                        ) {
                            activeBatches.forEach { batch ->
                                DropdownMenuItem(
                                    text = { Text("Batch ${batch.batchNumber} — ${batch.stockQuantity} in stock") },
                                    onClick = {
                                        selectedBatch = batch
                                        isBatchDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }
                } else if (activeBatches.size == 1) {
                    Text(
                        text = "Active Lot: ${activeBatches.first().batchNumber} (${activeBatches.first().stockQuantity} units)",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }

                // Direction Toggle (+ Add / - Deduct)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { isDeduction = false },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = if (!isDeduction) CarefluxTheme.colors.primary else CarefluxTheme.colors.surfaceVariant,
                            contentColor = if (!isDeduction) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant
                        ),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add (+)")
                    }

                    FilledTonalButton(
                        onClick = { isDeduction = true },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = if (isDeduction) Color(0xFFC81E1E) else CarefluxTheme.colors.surfaceVariant,
                            contentColor = if (isDeduction) Color.White else CarefluxTheme.colors.onSurfaceVariant
                        ),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Deduct (-)")
                    }
                }

                // Adjustment Delta Field
                OutlinedTextField(
                    value = adjustmentDeltaStr,
                    onValueChange = { adjustmentDeltaStr = it.filter { ch -> ch.isDigit() } },
                    label = { Text(if (isDeduction) "Quantity to Deduct *" else "Quantity to Add *") },
                    placeholder = { Text("e.g. 5") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("adjust_qty_input")
                )

                // Calculation Preview Box
                Surface(
                    color = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Calculation Preview:",
                            style = CarefluxTheme.typography.metadata,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Current Stock: $currentTotalStock units",
                            style = CarefluxTheme.typography.body
                        )
                        Text(
                            text = "Adjustment: ${if (signedDelta >= 0) "+$signedDelta" else "$signedDelta"} units",
                            style = CarefluxTheme.typography.body,
                            color = if (signedDelta < 0) Color(0xFFC81E1E) else CarefluxTheme.colors.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Resulting Stock: $newTotalStock units",
                            style = CarefluxTheme.typography.body,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Reason for Adjustment (Mandatory)
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it },
                        label = { Text("Reason for Adjustment *") },
                        placeholder = { Text("Select or type reason...") },
                        trailingIcon = {
                            IconButton(onClick = { isReasonDropdownExpanded = true }) {
                                Icon(Icons.Default.ArrowDropDown, contentDescription = "Select reason")
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("adjust_reason_input")
                    )

                    DropdownMenu(
                        expanded = isReasonDropdownExpanded,
                        onDismissRequest = { isReasonDropdownExpanded = false }
                    ) {
                        standardReasons.forEach { itemReason ->
                            DropdownMenuItem(
                                text = { Text(itemReason) },
                                onClick = {
                                    reason = itemReason
                                    isReasonDropdownExpanded = false
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isValid) {
                        onConfirm(newTotalStock, reason.trim(), selectedBatch?.id, selectedBatch?.globalId)
                    }
                },
                enabled = isValid,
                colors = if (isDeduction) {
                    ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.error)
                } else {
                    ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.primary)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("confirm_adjust_button")
            ) {
                Text(if (isDeduction) "Confirm Deduction" else "Confirm Addition")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("cancel_adjust_button")
            ) {
                Text("Cancel")
            }
        }
    )
}

// =========================================================================
// 3. RECONCILE STOCK DIALOG (Physical Cycle Count vs System Stock)
// =========================================================================
@Composable
fun ReconcileStockDialog(
    item: InventoryItem,
    batches: List<InventoryBatch>,
    onDismiss: () -> Unit,
    onConfirm: (verifiedQuantity: Int, reason: String, targetBatchId: Int?, targetBatchGlobalId: String?) -> Unit
) {
    val activeBatches = remember(batches) { batches.filter { it.status == BatchStatus.ACTIVE } }
    var selectedBatch by remember(activeBatches) {
        mutableStateOf(activeBatches.firstOrNull())
    }
    var isBatchDropdownExpanded by remember { mutableStateOf(false) }

    var countedQuantityStr by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("14-Day Cycle Count Verification") }

    val countedQty = countedQuantityStr.toIntOrNull()
    val systemQty = item.stockQuantity
    val discrepancy = if (countedQty != null) countedQty - systemQty else null

    val isValid = countedQty != null && countedQty >= 0 && (selectedBatch != null || activeBatches.isEmpty())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = "Stock Cycle Count Reconciliation",
                    style = CarefluxTheme.typography.sectionTitle,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${item.name} (${item.dosage})",
                    style = CarefluxTheme.typography.body,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // System recorded figure
                Surface(
                    color = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "System Recorded Stock",
                            style = CarefluxTheme.typography.body
                        )
                        Text(
                            text = "$systemQty units",
                            style = CarefluxTheme.typography.body,
                            fontWeight = FontWeight.SemiBold,
                            color = CarefluxTheme.colors.onSurface
                        )
                    }
                }

                // Batch Selector if multiple active batches
                if (activeBatches.size > 1) {
                    Text(
                        text = "Target Batch Lot *",
                        style = CarefluxTheme.typography.metadata,
                        fontWeight = FontWeight.SemiBold
                    )
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { isBatchDropdownExpanded = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = selectedBatch?.let { "Batch: ${it.batchNumber} (${it.stockQuantity} units)" } ?: "Select batch lot",
                                modifier = Modifier.weight(1f)
                            )
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(
                            expanded = isBatchDropdownExpanded,
                            onDismissRequest = { isBatchDropdownExpanded = false }
                        ) {
                            activeBatches.forEach { batch ->
                                DropdownMenuItem(
                                    text = { Text("Batch ${batch.batchNumber} — ${batch.stockQuantity} in stock") },
                                    onClick = {
                                        selectedBatch = batch
                                        isBatchDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }

                // Counted Quantity Input
                OutlinedTextField(
                    value = countedQuantityStr,
                    onValueChange = { countedQuantityStr = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Physically Counted Units *") },
                    placeholder = { Text("Enter counted amount") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("counted_qty_input")
                )

                // Discrepancy indicator
                if (discrepancy != null) {
                    val (badgeBg, badgeFg, msg) = when {
                        discrepancy == 0 -> Triple(
                            Color(0xFFDEF7EC),
                            Color(0xFF03543F),
                            "Count matches system stock exactly (Zero discrepancy)."
                        )
                        discrepancy > 0 -> Triple(
                            Color(0xFFFEF3C7),
                            Color(0xFFB45309),
                            "Surplus: +$discrepancy units over recorded stock."
                        )
                        else -> Triple(
                            Color(0xFFFDE8E8),
                            Color(0xFF9B1C1C),
                            "Deficit: $discrepancy units under recorded stock."
                        )
                    }

                    Surface(
                        color = badgeBg,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, badgeFg.copy(alpha = 0.3f))
                    ) {
                        Text(
                            text = msg,
                            color = badgeFg,
                            style = CarefluxTheme.typography.metadata,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Verification Notes
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Reconciliation Audit Notes") },
                    placeholder = { Text("e.g. Verified by Shelf Lead") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isValid && countedQty != null) {
                        onConfirm(countedQty, reason.trim(), selectedBatch?.id, selectedBatch?.globalId)
                    }
                },
                enabled = isValid,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("confirm_reconcile_button")
            ) {
                Text("Confirm Count")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("cancel_reconcile_button")
            ) {
                Text("Cancel")
            }
        }
    )
}

// =========================================================================
// 4. BRANCH TRANSFER DIALOG (Stock Transfer between Branches)
// =========================================================================
@Composable
fun TransferStockDialog(
    item: InventoryItem,
    currentBranchName: String,
    destinationBranches: List<Map<String, Any>>,
    onDismiss: () -> Unit,
    onConfirm: (quantity: Int, destinationBranch: String, reason: String) -> Unit
) {
    var transferQuantityStr by remember { mutableStateOf("") }
    var selectedBranchName by remember { mutableStateOf("") }
    var selectedBranchId by remember { mutableStateOf("") }
    var isBranchDropdownExpanded by remember { mutableStateOf(false) }

    var reason by remember { mutableStateOf("Expiring Stock Redistribution") }
    var isReasonDropdownExpanded by remember { mutableStateOf(false) }

    val transferReasons = listOf(
        "Expiring Stock Redistribution",
        "Overstock Rebalancing",
        "Branch Emergency Request",
        "Inventory Restocking"
    )

    val availableBranches = remember(destinationBranches, currentBranchName) {
        destinationBranches.filter { branchMap ->
            val bName = (branchMap["branchName"] as? String) ?: (branchMap["name"] as? String) ?: ""
            bName.isNotBlank() && !bName.equals(currentBranchName, ignoreCase = true)
        }
    }

    val transferQty = transferQuantityStr.toIntOrNull() ?: 0
    val isValid = transferQty > 0 &&
            transferQty <= item.stockQuantity &&
            (selectedBranchName.isNotBlank() || selectedBranchId.isNotBlank()) &&
            reason.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = "Transfer Stock to Branch",
                    style = CarefluxTheme.typography.sectionTitle,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${item.name} (${item.dosage})",
                    style = CarefluxTheme.typography.body,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Stock availability
                Surface(
                    color = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Available to Transfer", style = CarefluxTheme.typography.body)
                        Text(
                            text = "${item.stockQuantity} units",
                            style = CarefluxTheme.typography.body,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Destination Branch
                Text(
                    text = "Destination Branch *",
                    style = CarefluxTheme.typography.metadata,
                    fontWeight = FontWeight.SemiBold
                )
                if (availableBranches.isNotEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { isBranchDropdownExpanded = true },
                            modifier = Modifier.fillMaxWidth().testTag("dest_branch_selector")
                        ) {
                            Text(
                                text = selectedBranchName.ifBlank { "Select Destination Branch" },
                                modifier = Modifier.weight(1f)
                            )
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(
                            expanded = isBranchDropdownExpanded,
                            onDismissRequest = { isBranchDropdownExpanded = false }
                        ) {
                            availableBranches.forEach { branchMap ->
                                val bName = (branchMap["branchName"] as? String) ?: (branchMap["name"] as? String) ?: "Branch"
                                val bId = (branchMap["branchId"] as? String) ?: (branchMap["id"] as? String) ?: bName
                                DropdownMenuItem(
                                    text = { Text(bName) },
                                    onClick = {
                                        selectedBranchName = bName
                                        selectedBranchId = bId
                                        isBranchDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = selectedBranchName,
                        onValueChange = { 
                            selectedBranchName = it
                            selectedBranchId = it
                        },
                        label = { Text("Destination Branch Name *") },
                        placeholder = { Text("e.g. Ikeja Branch") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Transfer Quantity
                OutlinedTextField(
                    value = transferQuantityStr,
                    onValueChange = { transferQuantityStr = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Quantity to Transfer *") },
                    placeholder = { Text("Max ${item.stockQuantity}") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("transfer_qty_input")
                )

                // Transfer Reason
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it },
                        label = { Text("Transfer Reason *") },
                        trailingIcon = {
                            IconButton(onClick = { isReasonDropdownExpanded = true }) {
                                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    DropdownMenu(
                        expanded = isReasonDropdownExpanded,
                        onDismissRequest = { isReasonDropdownExpanded = false }
                    ) {
                        transferReasons.forEach { tr ->
                            DropdownMenuItem(
                                text = { Text(tr) },
                                onClick = {
                                    reason = tr
                                    isReasonDropdownExpanded = false
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isValid) {
                        val targetBranch = selectedBranchId.ifBlank { selectedBranchName }
                        onConfirm(transferQty, targetBranch, reason.trim())
                    }
                },
                enabled = isValid,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("confirm_transfer_button")
            ) {
                Text("Execute Transfer")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("cancel_transfer_button")
            ) {
                Text("Cancel")
            }
        }
    )
}

// =========================================================================
// 5. DECOMMISSION / DELETION DIALOG (Standardized Destructive Dialog)
// =========================================================================
@Composable
fun DeleteInventoryItemDialog(
    item: com.example.data.InventoryItem,
    onDismiss: () -> Unit,
    onConfirm: (item: com.example.data.InventoryItem, reason: String) -> Unit
) {
    var reason by remember { mutableStateOf("Discontinued / Decommissioned from catalog") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Delete Inventory Product?",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Are you sure you want to delete ${item.name} (${item.dosage}) from the catalog?",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "This permanently removes this product from the branch inventory. The deletion and your reason will be recorded in the audit trail.",
                    style = MaterialTheme.typography.bodySmall,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Reason for Deletion *") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("delete_item_reason_field"),
                    singleLine = false,
                    maxLines = 3
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (reason.isNotBlank()) {
                        onConfirm(item, reason.trim())
                    }
                },
                enabled = reason.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.error),
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("confirm_delete_inventory_button")
            ) {
                Text("Delete Product", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("cancel_delete_inventory_button")
            ) {
                Text("Cancel")
            }
        }
    )
}
