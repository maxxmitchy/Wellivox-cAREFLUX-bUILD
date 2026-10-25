package com.example.ui.operations

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.OperationTask
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.isInventoryWorkflowTask
import com.example.ui.theme.AppThemeManager
import com.example.ui.theme.CarefluxTheme
import com.example.ui.theme.TealPrimary

/**
 * Compliance Verification Dialog for Operations tasks:
 * Supports Stock Transfer Receipts, Expiry/Shelf Audits with stock reconciliation,
 * Patient Outreach Follow-up, and General Operational Verification.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OperationsComplianceDialog(
    task: OperationTask,
    viewModel: PharmacyViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var complianceNotes by remember { mutableStateOf("") }
    var selectedChannel by remember { mutableStateOf("Phone Call") }
    var linkedCustomerName by remember { mutableStateOf("") }
    var isSavingCompliance by remember { mutableStateOf(false) }
    var reconciliationError by remember { mutableStateOf<String?>(null) }
    var auditCountedQuantityString by remember { mutableStateOf("") }
    var selectedLowStockBatchGlobalId by remember(task.id) { mutableStateOf(task.inventoryBatchGlobalId.orEmpty()) }
    var lowStockBatchMenuExpanded by remember { mutableStateOf(false) }
    var selectedFollowUpOutcome by remember { mutableStateOf("Follow-up completed") }
    var transferReceivedQuantityString by remember { mutableStateOf("") }
    val transferRequestedQuantity = remember(task.description) {
        com.example.util.StockTransferPayload.decodeFromDescription(task.description)?.quantity ?: 0
    }
    val enteredTransferQuantity = transferReceivedQuantityString.toIntOrNull()
    val transferQuantityMatches = enteredTransferQuantity == transferRequestedQuantity && transferRequestedQuantity > 0
    var showCustomNoteInput by remember { mutableStateOf(false) }
    val inventoryItems by viewModel.inventoryItems.collectAsState()
    val inventoryBatches by viewModel.inventoryBatches.collectAsState()

    val isStockTransfer = task.taskType == "STOCK_TRANSFER_RECEIPT" || task.title.contains("Stock Transfer Receipt", ignoreCase = true)
    val isCycleCount = task.taskType == "CYCLE_COUNT"
    val isLowStockVerification = task.taskType == "LOW_STOCK_VERIFICATION"
    val isInventoryWorkflow = task.isInventoryWorkflowTask
    val isQuarantineTask = task.taskType == "QUARANTINE_ACTION"
    val isExpiryTask = task.taskType == "EXPIRY_AUDIT" || (isInventoryWorkflow && task.title.contains("Expiry", ignoreCase = true))
    val isInventoryTask = isInventoryWorkflow && !isStockTransfer
    val isPatientTask = task.taskType == "PATIENT_FOLLOW_UP" || task.title.contains("Refill", ignoreCase = true) || task.title.contains("Patient", ignoreCase = true) || task.title.contains("Recall", ignoreCase = true)

    val channels = listOf("Phone Call", "WhatsApp", "SMS", "In-Person Consultation")
    val auditActionChannel = if (isExpiryTask) "Expiry Physical Shelf Audit" else "Inventory Reconciliation Physical Count"
    val lowStockItem = remember(task.inventoryItemId, task.inventoryItemGlobalId, task.branchId, inventoryItems) {
        val stableId = task.inventoryItemGlobalId?.takeIf { it.isNotBlank() }
        if (stableId != null) {
            inventoryItems.firstOrNull { it.globalId == stableId && it.branchId == task.branchId }
        } else {
            task.inventoryItemId?.let { id ->
                inventoryItems.firstOrNull { it.id == id && it.branchId == task.branchId }
            }
        }
    }
    val lowStockActiveBatches = remember(lowStockItem?.id, task.branchId, inventoryBatches) {
        inventoryBatches.filter {
            lowStockItem != null &&
                it.inventoryItemId == lowStockItem.id &&
                it.branchId == task.branchId &&
                it.status == com.example.data.BatchStatus.ACTIVE
        }
    }
    val lowStockTargetBatch = remember(task.inventoryBatchId, task.inventoryBatchGlobalId, selectedLowStockBatchGlobalId, lowStockActiveBatches) {
        val taskBatch = when {
            !task.inventoryBatchGlobalId.isNullOrBlank() -> lowStockActiveBatches.firstOrNull { it.globalId == task.inventoryBatchGlobalId }
            task.inventoryBatchId != null && task.inventoryBatchId > 0 -> lowStockActiveBatches.firstOrNull { it.id == task.inventoryBatchId }
            else -> null
        }
        taskBatch ?: selectedLowStockBatchGlobalId.takeIf { it.isNotBlank() }
            ?.let { selectedId -> lowStockActiveBatches.firstOrNull { it.globalId == selectedId } }
    }
    val lowStockUsesBatchQuantity = isLowStockVerification && lowStockTargetBatch != null
    val lowStockSystemQuantity = lowStockTargetBatch?.stockQuantity ?: lowStockItem?.stockQuantity
    val lowStockThreshold = lowStockItem?.minRequiredStock
    val lowStockVariance = auditCountedQuantityString.toIntOrNull()?.let { counted ->
        lowStockSystemQuantity?.let { counted - it }
    }
    val lowStockNeedsBatchSpecificTask = isLowStockVerification &&
        !lowStockUsesBatchQuantity &&
        lowStockActiveBatches.size > 1 &&
        lowStockVariance != null &&
        lowStockVariance != 0

    val expiryItem = remember(task.inventoryItemId, inventoryItems) {
        task.inventoryItemId?.let { id -> inventoryItems.firstOrNull { it.id == id } }
    }
    val expiryActiveBatches = remember(task.inventoryItemId, task.branchId, inventoryBatches) {
        inventoryBatches.filter {
            it.inventoryItemId == task.inventoryItemId &&
                it.branchId == task.branchId &&
                it.status == com.example.data.BatchStatus.ACTIVE
        }
    }
    val expiryTargetBatch = remember(task.inventoryBatchId, task.inventoryBatchGlobalId, expiryActiveBatches) {
        when {
            task.inventoryBatchId != null && task.inventoryBatchId > 0 ->
                expiryActiveBatches.firstOrNull { it.id == task.inventoryBatchId }
            !task.inventoryBatchGlobalId.isNullOrBlank() ->
                expiryActiveBatches.firstOrNull { it.globalId == task.inventoryBatchGlobalId }
            expiryActiveBatches.size == 1 ->
                expiryActiveBatches.first()
            else -> null
        }
    }
    val expiryUsesBatchQuantity = isExpiryTask && expiryTargetBatch != null
    val expirySystemQuantity = expiryTargetBatch?.stockQuantity ?: expiryItem?.stockQuantity
    val expiryDate = expiryTargetBatch?.expiryDate ?: expiryItem?.expiryDate ?: 0L
    val expiryDaysRemaining = if (expiryDate > 0L) {
        ((expiryDate - System.currentTimeMillis()) / (1000L * 60 * 60 * 24)).toInt()
    } else null
    val expiryVariance = auditCountedQuantityString.toIntOrNull()?.let { counted ->
        expirySystemQuantity?.let { counted - it }
    }
    val expiryNeedsBatchSpecificTask = isExpiryTask &&
        expiryTargetBatch == null &&
        expiryActiveBatches.size > 1 &&
        expiryVariance != null &&
        expiryVariance != 0

    val cycleCountItem = remember(task.inventoryItemId, inventoryItems) {
        task.inventoryItemId?.let { id -> inventoryItems.firstOrNull { it.id == id } }
    }
    val cycleCountActiveBatches = remember(task.inventoryItemId, task.branchId, inventoryBatches) {
        inventoryBatches.filter {
            it.inventoryItemId == task.inventoryItemId &&
                it.branchId == task.branchId &&
                it.status == com.example.data.BatchStatus.ACTIVE
        }
    }
    val cycleCountTargetBatch = remember(task.inventoryBatchId, task.inventoryBatchGlobalId, cycleCountActiveBatches) {
        when {
            task.inventoryBatchId != null && task.inventoryBatchId > 0 -> cycleCountActiveBatches.firstOrNull { it.id == task.inventoryBatchId }
            !task.inventoryBatchGlobalId.isNullOrBlank() -> cycleCountActiveBatches.firstOrNull { it.globalId == task.inventoryBatchGlobalId }
            else -> null
        }
    }
    val cycleCountUsesBatchQuantity = isCycleCount && cycleCountTargetBatch != null
    val cycleCountVariance = auditCountedQuantityString.toIntOrNull()?.let { counted ->
        counted - (cycleCountTargetBatch?.stockQuantity ?: cycleCountItem?.stockQuantity ?: 0)
    }
    val cycleCountNeedsBatchSpecificTask = isCycleCount &&
        !cycleCountUsesBatchQuantity &&
        cycleCountActiveBatches.size > 1 &&
        cycleCountVariance != null &&
        cycleCountVariance != 0

    val presetVerificationNotes = remember(isStockTransfer, isExpiryTask, isInventoryTask, isPatientTask, isCycleCount, isLowStockVerification) {
        when {
            isStockTransfer -> listOf(
                "Physical stock inspected, sealed packaging verified, quantity matches transfer invoice.",
                "Stock counted, batch numbers verified against sender dispatch manifest.",
                "Delivered packages intact, secondary packaging undamaged, cold chain unbroken.",
                "Stock received and reconciled with local inventory. Transfer closed."
            )
            isExpiryTask -> listOf(
                "Inspected batch, isolated short-dated units, shelf rearranged with FEFO protocol.",
                "All items checked, zero expired products found on shelf. Safe for dispensing.",
                "Counted physical units, marked discount on near-expiry batch, placed on front shelf.",
                "Defective/expired stock segregated for vendor return or safe disposal."
            )
            isInventoryTask -> listOf(
                when {
                    isCycleCount -> "Physical cycle count completed; shelf quantity verified."
                    isLowStockVerification -> "Low-stock item physically counted; available shelf quantity verified."
                    else -> "Physical count completed, verified balance match against system record."
                },
                if (isLowStockVerification) "Low-stock shelf quantity verified and discrepancy reconciled through the inventory workflow." else "Cycle count executed across shelf bay, stock discrepancies reconciled.",
                "Count confirmed. Minor adjustment made based on counted physical stock.",
                "Shelf audit complete. Bin labels inspected and updated."
            )
            isPatientTask -> listOf(
                "Contacted patient via phone, confirmed treatment adherence and scheduled refill.",
                "Sent reminder via WhatsApp, patient acknowledged and confirmed store pickup.",
                "Spoke with caregiver, verified dose compliance, no adverse effects reported.",
                "Patient visited branch, completed refill dispensing and therapeutic counseling."
            )
            else -> listOf(
                "Task completed as instructed. Verified standard operating protocol followed.",
                "Executed operational check, equipment cleaned, workspace sanitized.",
                "Checklist completed, logged relevant values in branch physical register.",
                "Verified and signed off according to store procedures."
            )
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isSavingCompliance) onDismiss() },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.VerifiedUser,
                    contentDescription = null,
                    tint = TealPrimary,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = when {
                        isStockTransfer -> "Verify & Receive Transfer"
                        isCycleCount -> "Complete Cycle Count"
                        isLowStockVerification -> "Verify Low Stock"
                        isExpiryTask || isInventoryTask -> "Shelf Audit Verification"
                        isPatientTask -> "Clinical Outreach Verification"
                        else -> "Verify Operational Task"
                    },
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                if (isExpiryTask) {
                    val targetLabel = when {
                        expiryTargetBatch != null -> "${expiryItem?.name ?: "Linked inventory item"} • Batch ${expiryTargetBatch.batchNumber}"
                        expiryItem != null -> "${expiryItem.name}${if (expiryItem.dosage.isNotBlank()) " • ${expiryItem.dosage}" else ""}"
                        else -> "Linked inventory item"
                    }
                    val expiryStatus = when {
                        expiryDate <= 0L -> "Expiry date unavailable"
                        (expiryDaysRemaining ?: 0) < 0 -> "EXPIRED ${kotlin.math.abs(expiryDaysRemaining ?: 0)} day(s) ago"
                        expiryDaysRemaining == 0 -> "EXPIRES TODAY"
                        else -> "Expires in ${expiryDaysRemaining} day(s)"
                    }
                    val expiryDateLabel = if (expiryDate > 0L) {
                        java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault()).format(java.util.Date(expiryDate))
                    } else "Not recorded"
                    val quantityLabel = if (expiryUsesBatchQuantity) "Verified Batch Quantity (Units) *" else "Verified Physical Quantity (Units) *"
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 2.dp)) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = AppThemeManager.secondary.copy(alpha = 0.16f)),
                            border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.22f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("EXPIRY / SHELF AUDIT", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = TealPrimary)
                                Text(targetLabel, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                Text("Expiry: ${expiryDateLabel}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                                    color = if ((expiryDaysRemaining ?: 1) <= 0) AppThemeManager.warningRed else AppThemeManager.pendingOrange)
                                Text(expiryStatus, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                                    color = if ((expiryDaysRemaining ?: 1) < 0) AppThemeManager.warningRed else AppThemeManager.pendingOrange)
                                Text(
                                    text = when {
                                        expirySystemQuantity == null -> "System quantity unavailable"
                                        expiryUsesBatchQuantity -> "System batch quantity: ${expirySystemQuantity} units"
                                        else -> "System stock: ${expirySystemQuantity} units"
                                    },
                                    fontSize = 11.sp, color = AppThemeManager.slateTextMedium
                                )
                                if (expiryActiveBatches.size > 1 && expiryTargetBatch == null) {
                                    Text("${expiryActiveBatches.size} active batches linked to this item", fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold, color = AppThemeManager.pendingOrange)
                                }
                            }
                        }
                        Text(
                            text = if (expiryUsesBatchQuantity) {
                                "Inspect the assigned batch physically, verify the expiry date and shelf quantity, and record the actual units present. Any stock adjustment remains subject to the existing authoritative reconciliation."
                            } else {
                                "Inspect the shelf and verify the expiry condition and physical quantity. Careflux will not guess which batch changed when multiple active lots are present."
                            },
                            fontSize = 11.sp, color = AppThemeManager.slateTextMedium
                        )
                        OutlinedTextField(
                            value = auditCountedQuantityString,
                            onValueChange = { auditCountedQuantityString = it.filter { c -> c.isDigit() } },
                            label = { Text(quantityLabel, fontSize = 12.sp) },
                            placeholder = { Text("Enter verified physical quantity") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TealPrimary, focusedLabelColor = TealPrimary,
                                unfocusedBorderColor = if (auditCountedQuantityString.isBlank()) AppThemeManager.warningRed else AppThemeManager.unfocusedTextFieldBorder
                            ),
                            modifier = Modifier.fillMaxWidth().testTag("expiry_audit_qty_input")
                        )
                        expiryVariance?.let { variance ->
                            val varianceLabel = when {
                                variance > 0 -> "+${variance} units"
                                variance < 0 -> "${variance} units"
                                else -> "No variance"
                            }
                            Text("Variance: ${varianceLabel}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                                color = if (variance == 0) AppThemeManager.okGreen else AppThemeManager.pendingOrange)
                        }
                        if (expiryNeedsBatchSpecificTask) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = AppThemeManager.warningRed.copy(alpha = 0.08f)),
                                border = BorderStroke(1.dp, AppThemeManager.warningRed.copy(alpha = 0.3f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    "This item has multiple active batches. A quantity discrepancy cannot be assigned safely without a batch-specific expiry audit task. The audit is blocked rather than guessing which lot changed.",
                                    modifier = Modifier.padding(10.dp), fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                                    color = AppThemeManager.warningRed
                                )
                            }
                        }
                        Column {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Audit Note", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppThemeManager.slateTextMedium)
                                TextButton(onClick = { showCustomNoteInput = !showCustomNoteInput }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                                    Icon(Icons.Default.EditNote, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (showCustomNoteInput) "Hide" else "Edit", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = TealPrimary)
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                presetVerificationNotes.take(3).forEach { preset ->
                                    val isSelected = complianceNotes == preset
                                    FilterChip(
                                        selected = isSelected, onClick = { complianceNotes = preset },
                                        label = { Text(preset, fontSize = 10.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = TealPrimary.copy(alpha = 0.2f), selectedLabelColor = TealPrimary,
                                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), labelColor = MaterialTheme.colorScheme.onSurface
                                        )
                                    )
                                }
                            }
                            if (showCustomNoteInput || complianceNotes.isBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = complianceNotes, onValueChange = { complianceNotes = it },
                                    label = { Text("Expiry / Shelf Audit Notes", fontSize = 12.sp) },
                                    placeholder = { Text("Record expiry condition, FEFO action, shelf location, or disposition observation") },
                                    minLines = 2, maxLines = 3,
                                    modifier = Modifier.fillMaxWidth().testTag("expiry_audit_notes_input")
                                )
                            }
                        }
                    }
                } else if (isLowStockVerification) {
                    val targetLabel = when {
                        lowStockTargetBatch != null -> "${lowStockItem?.name ?: "Linked inventory item"} • Batch ${lowStockTargetBatch.batchNumber}"
                        lowStockItem != null -> "${lowStockItem.name}${if (lowStockItem.dosage.isNotBlank()) " • ${lowStockItem.dosage}" else ""}"
                        else -> "Inventory item unavailable (ID ${task.inventoryItemId ?: "missing"})"
                    }
                    val quantityLabel = if (lowStockUsesBatchQuantity) "Verified Batch Quantity (Units) *" else "Verified Physical Quantity (Units) *"
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = AppThemeManager.secondary.copy(alpha = 0.16f)),
                            border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.22f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("LOW STOCK VERIFICATION", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = TealPrimary)
                                Text(targetLabel, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                Text(
                                    text = when {
                                        lowStockItem == null -> "The linked inventory record could not be found in this branch. Verification is blocked until the item reference is repaired."
                                        lowStockSystemQuantity == null -> "System quantity unavailable"
                                        else -> "System stock: $lowStockSystemQuantity units"
                                    },
                                    fontSize = 11.sp,
                                    color = AppThemeManager.slateTextMedium
                                )
                                lowStockThreshold?.let { threshold ->
                                    Text(
                                        text = "Reorder threshold: $threshold units",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = AppThemeManager.pendingOrange
                                    )
                                }
                                if (lowStockActiveBatches.size > 1 && !lowStockUsesBatchQuantity) {
                                    Text(
                                        text = "${lowStockActiveBatches.size} active batches linked to this item",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = AppThemeManager.pendingOrange
                                    )
                                }
                            }
                        }

                        if (isLowStockVerification && lowStockItem != null && lowStockTargetBatch == null && lowStockActiveBatches.isNotEmpty()) {
                            Text("Select the exact batch physically counted", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppThemeManager.slateTextMedium)
                            Box {
                                OutlinedButton(
                                    onClick = { lowStockBatchMenuExpanded = true },
                                    modifier = Modifier.fillMaxWidth().testTag("low_stock_batch_selector")
                                ) {
                                    Text("Choose batch / lot", modifier = Modifier.weight(1f))
                                    Icon(Icons.Filled.SwapHoriz, contentDescription = "Choose batch")
                                }
                                DropdownMenu(expanded = lowStockBatchMenuExpanded, onDismissRequest = { lowStockBatchMenuExpanded = false }) {
                                    lowStockActiveBatches.forEach { batch ->
                                        DropdownMenuItem(
                                            text = { Text("${batch.batchNumber} • ${batch.stockQuantity} units") },
                                            onClick = {
                                                selectedLowStockBatchGlobalId = batch.globalId
                                                auditCountedQuantityString = ""
                                                lowStockBatchMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = "Physically verify the available stock for this low-stock item. Enter what is actually present; Careflux will reconcile a discrepancy only through the existing verified inventory workflow.",
                            fontSize = 11.sp,
                            color = AppThemeManager.slateTextMedium
                        )

                        OutlinedTextField(
                            value = auditCountedQuantityString,
                            onValueChange = { auditCountedQuantityString = it.filter { c -> c.isDigit() } },
                            label = { Text(quantityLabel, fontSize = 12.sp) },
                            placeholder = { Text("Enter verified stock quantity") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TealPrimary,
                                focusedLabelColor = TealPrimary,
                                unfocusedBorderColor = if (auditCountedQuantityString.isBlank()) AppThemeManager.warningRed else AppThemeManager.unfocusedTextFieldBorder
                            ),
                            modifier = Modifier.fillMaxWidth().testTag("low_stock_qty_input")
                        )

                        lowStockVariance?.let { variance ->
                            val varianceLabel = when {
                                variance > 0 -> "+$variance units"
                                variance < 0 -> "$variance units"
                                else -> "No variance"
                            }
                            Text(
                                text = "Variance: $varianceLabel",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (variance == 0) AppThemeManager.okGreen else AppThemeManager.pendingOrange
                            )
                        }

                        if (lowStockNeedsBatchSpecificTask) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = AppThemeManager.warningRed.copy(alpha = 0.08f)),
                                border = BorderStroke(1.dp, AppThemeManager.warningRed.copy(alpha = 0.3f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "This item has multiple active batches. A discrepancy cannot be assigned safely without a batch-specific low-stock verification task. The verification is blocked rather than guessing which lot changed.",
                                    modifier = Modifier.padding(10.dp),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppThemeManager.warningRed
                                )
                            }
                        }

                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Verification Note", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppThemeManager.slateTextMedium)
                                TextButton(
                                    onClick = { showCustomNoteInput = !showCustomNoteInput },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Icon(Icons.Default.EditNote, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (showCustomNoteInput) "Hide" else "Edit", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = TealPrimary)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                presetVerificationNotes.take(2).forEach { preset ->
                                    val isSelected = complianceNotes == preset
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = { complianceNotes = preset },
                                        label = { Text(preset, fontSize = 10.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = TealPrimary.copy(alpha = 0.2f),
                                            selectedLabelColor = TealPrimary,
                                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                            labelColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = isSelected,
                                            borderColor = AppThemeManager.unfocusedTextFieldBorder.copy(alpha = 0.4f),
                                            selectedBorderColor = TealPrimary
                                        )
                                    )
                                }
                            }
                            if (showCustomNoteInput || complianceNotes.isBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = complianceNotes,
                                    onValueChange = { complianceNotes = it },
                                    label = { Text("Low-Stock Verification Notes", fontSize = 12.sp) },
                                    placeholder = { Text("Record shelf quantity, location, or replenishment observation") },
                                    minLines = 2,
                                    maxLines = 3,
                                    modifier = Modifier.fillMaxWidth().testTag("low_stock_notes_input")
                                )
                            }
                        }
                    }
                } else if (isCycleCount) {
                    val systemQuantity = cycleCountTargetBatch?.stockQuantity ?: cycleCountItem?.stockQuantity
                    val targetLabel = when {
                        cycleCountTargetBatch != null -> "Batch ${cycleCountTargetBatch.batchNumber}"
                        cycleCountItem != null -> "${cycleCountItem.name}${if (cycleCountItem.dosage.isNotBlank()) " • ${cycleCountItem.dosage}" else ""}"
                        else -> "Linked inventory item"
                    }
                    val quantityLabel = if (cycleCountUsesBatchQuantity) "Counted Batch Quantity (Units) *" else "Counted Physical Quantity (Units) *"

                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = AppThemeManager.secondary.copy(alpha = 0.16f)),
                            border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.22f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("CYCLE COUNT", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = TealPrimary)
                                Text(targetLabel, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                Text(
                                    text = when {
                                        systemQuantity == null -> "System quantity unavailable"
                                        cycleCountUsesBatchQuantity -> "System batch quantity: $systemQuantity units"
                                        else -> "System stock: $systemQuantity units"
                                    },
                                    fontSize = 11.sp,
                                    color = AppThemeManager.slateTextMedium
                                )
                                if (cycleCountActiveBatches.size > 1 && !cycleCountUsesBatchQuantity) {
                                    Text(
                                        text = "${cycleCountActiveBatches.size} active batches linked to this item",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = AppThemeManager.pendingOrange
                                    )
                                }
                            }
                        }

                        Text(
                            text = if (cycleCountUsesBatchQuantity) {
                                "Count the physical units in the assigned batch. The verified quantity will reconcile that batch and update the item total."
                            } else {
                                "Count the physical units on the shelf and enter the observed quantity. Careflux will reconcile the inventory only after verification."
                            },
                            fontSize = 11.sp,
                            color = AppThemeManager.slateTextMedium
                        )

                        OutlinedTextField(
                            value = auditCountedQuantityString,
                            onValueChange = { auditCountedQuantityString = it.filter { c -> c.isDigit() } },
                            label = { Text(quantityLabel, fontSize = 12.sp) },
                            placeholder = { Text("Enter physical count") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TealPrimary,
                                focusedLabelColor = TealPrimary,
                                unfocusedBorderColor = if (auditCountedQuantityString.isBlank()) AppThemeManager.warningRed else AppThemeManager.unfocusedTextFieldBorder
                            ),
                            modifier = Modifier.fillMaxWidth().testTag("cycle_count_qty_input")
                        )

                        cycleCountVariance?.let { variance ->
                            val varianceLabel = when {
                                variance > 0 -> "+$variance units"
                                variance < 0 -> "$variance units"
                                else -> "No variance"
                            }
                            Text(
                                text = "Variance: $varianceLabel",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (variance == 0) AppThemeManager.okGreen else AppThemeManager.pendingOrange
                            )
                        }

                        if (cycleCountNeedsBatchSpecificTask) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = AppThemeManager.warningRed.copy(alpha = 0.08f)),
                                border = BorderStroke(1.dp, AppThemeManager.warningRed.copy(alpha = 0.3f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "This item has multiple active batches. A discrepancy cannot be assigned safely without a batch-specific task. The count is blocked rather than guessing which lot changed.",
                                    modifier = Modifier.padding(10.dp),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppThemeManager.warningRed
                                )
                            }
                        }

                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Verification Note", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppThemeManager.slateTextMedium)
                                TextButton(
                                    onClick = { showCustomNoteInput = !showCustomNoteInput },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Icon(Icons.Default.EditNote, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (showCustomNoteInput) "Hide" else "Edit", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = TealPrimary)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                presetVerificationNotes.take(2).forEach { preset ->
                                    val isSelected = complianceNotes == preset
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = { complianceNotes = preset },
                                        label = { Text(preset, fontSize = 10.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = TealPrimary.copy(alpha = 0.2f),
                                            selectedLabelColor = TealPrimary,
                                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                            labelColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = isSelected,
                                            borderColor = AppThemeManager.unfocusedTextFieldBorder.copy(alpha = 0.4f),
                                            selectedBorderColor = TealPrimary
                                        )
                                    )
                                }
                            }
                            if (showCustomNoteInput || complianceNotes.isBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = complianceNotes,
                                    onValueChange = { complianceNotes = it },
                                    label = { Text("Cycle Count Notes", fontSize = 12.sp) },
                                    placeholder = { Text("Record any discrepancy or shelf observation") },
                                    minLines = 2,
                                    maxLines = 3,
                                    modifier = Modifier.fillMaxWidth().testTag("cycle_count_notes_input")
                                )
                            }
                        }
                    }
                } else if (isStockTransfer) {
                    val rawDesc = task.description
                    val itemDetailsPart = rawDesc.substringAfter("Stock Transfer Incoming: ", "")
                    val itemName = itemDetailsPart.substringBefore(" (Qty:").ifBlank { "Transferred Medication" }
                    val itemQty = itemDetailsPart.substringAfter("(Qty: ", "").substringBefore(" units)").ifBlank { "1" }
                    val fromBranch = rawDesc.substringAfter("from branch '", "").substringBefore("'").ifBlank { "Central / Network Branch" }
                    val reasonText = rawDesc.substringAfter("Reason: ", "").substringBefore(" |").ifBlank { "Rebalancing stock" }
                    val itemDosage = rawDesc.substringAfter("Dosage: ", "").substringBefore(" |").takeIf { !it.contains("from branch") } ?: ""
                    val itemUnitForm = rawDesc.substringAfter("Form: ", "").substringBefore(" |").takeIf { !it.contains("from branch") } ?: ""
                    val itemBatch = rawDesc.substringAfter("Batch: ", "").substringBefore(" |").takeIf { !it.contains("from branch") } ?: ""

                    val requestedTransferQuantity = transferRequestedQuantity

                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = AppThemeManager.secondary.copy(alpha = 0.2f)),
                            border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.2f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(text = "INCOMING STOCK TRANSFER DETAILS", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = TealPrimary)
                                Spacer(modifier = Modifier.height(4.dp))
                                val variantDetails = listOfNotNull(
                                    itemDosage.takeIf { it.isNotBlank() },
                                    itemUnitForm.takeIf { it.isNotBlank() },
                                    itemBatch.takeIf { it.isNotBlank() }?.let { "Batch: $it" }
                                ).joinToString(" • ")
                                Text(
                                    text = if (variantDetails.isNotBlank()) "Item: $itemName ($variantDetails)" else "Item: $itemName",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(text = "Transfer Quantity: $itemQty units", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TealPrimary)
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(text = "Originating Branch: $fromBranch", fontSize = 11.sp, color = AppThemeManager.slateTextMedium)
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(text = "Reason: $reasonText", fontSize = 11.sp, color = AppThemeManager.slateTextMedium)
                            }
                        }

                        Text(
                            text = "Verify the physical quantity received against the transfer request. Receipt is blocked unless the physical quantity exactly matches the requested quantity.",
                            fontSize = 11.sp,
                            color = AppThemeManager.slateTextMedium
                        )

                        OutlinedTextField(
                            value = transferReceivedQuantityString,
                            onValueChange = { transferReceivedQuantityString = it.filter { c -> c.isDigit() } },
                            label = { Text("Physical Quantity Received (Units) *", fontSize = 12.sp) },
                            placeholder = { Text("Expected: $transferRequestedQuantity") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            isError = transferReceivedQuantityString.isNotBlank() && !transferQuantityMatches,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TealPrimary,
                                focusedLabelColor = TealPrimary,
                                unfocusedBorderColor = if (transferQuantityMatches) AppThemeManager.okGreen else AppThemeManager.unfocusedTextFieldBorder
                            ),
                            modifier = Modifier.fillMaxWidth().testTag("stock_receipt_qty_input")
                        )

                        if (transferReceivedQuantityString.isNotBlank()) {
                            Text(
                                text = if (transferQuantityMatches) {
                                    "Quantity matches transfer request."
                                } else {
                                    "Expected exactly $transferRequestedQuantity units before this receipt can be completed."
                                },
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (transferQuantityMatches) AppThemeManager.okGreen else AppThemeManager.warningRed
                            )
                        }

                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Select Verification Note Preset",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppThemeManager.slateTextMedium
                                )
                                TextButton(
                                    onClick = { showCustomNoteInput = !showCustomNoteInput },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Icon(imageVector = Icons.Default.EditNote, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (showCustomNoteInput) "Hide Text Area" else "Type / Edit Note",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TealPrimary
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                presetVerificationNotes.forEach { preset ->
                                    val isSelected = complianceNotes == preset
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = { complianceNotes = preset },
                                        label = { Text(preset, fontSize = 10.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = TealPrimary.copy(alpha = 0.2f),
                                            selectedLabelColor = TealPrimary,
                                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                            labelColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = isSelected,
                                            borderColor = AppThemeManager.unfocusedTextFieldBorder.copy(alpha = 0.4f),
                                            selectedBorderColor = TealPrimary
                                        )
                                    )
                                }
                            }

                            if (showCustomNoteInput || complianceNotes.isBlank() || presetVerificationNotes.none { it == complianceNotes }) {
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = complianceNotes,
                                    onValueChange = { complianceNotes = it },
                                    label = { Text("Verification / Condition Notes", fontSize = 12.sp) },
                                    placeholder = { Text("Type custom verification notes...") },
                                    minLines = 2,
                                    maxLines = 4,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = TealPrimary,
                                        focusedLabelColor = TealPrimary,
                                        unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder
                                    ),
                                    modifier = Modifier.fillMaxWidth().testTag("transfer_receipt_notes_input")
                                )
                            }
                        }

                        Text(
                            text = "Note: A minimum of 5 characters verification notes is required.",
                            fontSize = 10.sp,
                            color = if (complianceNotes.trim().length >= 5) AppThemeManager.okGreen else AppThemeManager.warningRed
                        )
                    }
                } else if (isExpiryTask || isInventoryTask) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = AppThemeManager.secondary.copy(alpha = 0.2f)),
                            border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.2f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = if (isExpiryTask) "EXPIRY AUDIT NODE" else "INVENTORY RECONCILIATION NODE",
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TealPrimary
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(text = task.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                Spacer(modifier = Modifier.height(4.dp))
                                val instructionsText = if (task.description.startsWith("Assignee:")) {
                                    task.description.substringAfter(" | instructions: ")
                                } else {
                                    task.description
                                }
                                Text(text = instructionsText, fontSize = 11.sp, color = AppThemeManager.slateTextMedium)
                            }
                        }

                        Text(
                            text = "Conduct a physical shelf audit. Enter counted physical quantity to update inventory directly, and select or type a verification note.",
                            fontSize = 11.sp,
                            color = AppThemeManager.slateTextMedium
                        )

                        OutlinedTextField(
                            value = auditCountedQuantityString,
                            onValueChange = { auditCountedQuantityString = it.filter { c -> c.isDigit() } },
                            label = { Text("Counted Physical Stock Quantity (Units) *", fontSize = 12.sp) },
                            placeholder = { Text("e.g. 45") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TealPrimary,
                                focusedLabelColor = TealPrimary,
                                unfocusedBorderColor = if (auditCountedQuantityString.isBlank()) AppThemeManager.warningRed else AppThemeManager.unfocusedTextFieldBorder
                            ),
                            modifier = Modifier.fillMaxWidth().testTag("audit_counted_qty_input")
                        )

                        if (auditCountedQuantityString.isNotBlank()) {
                            Text(
                                text = "⚡ Entered count '${auditCountedQuantityString.trim()}' will automatically update inventory stock upon verification.",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TealPrimary
                            )
                        } else {
                            Text(
                                text = "⚠️ Counted physical stock quantity is required to resolve this audit task.",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppThemeManager.warningRed
                            )
                        }

                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Preset Audit Resolution Notes", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppThemeManager.slateTextMedium)
                                TextButton(
                                    onClick = { showCustomNoteInput = !showCustomNoteInput },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Icon(imageVector = Icons.Default.EditNote, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (showCustomNoteInput) "Hide Text Area" else "Type / Edit Note",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TealPrimary
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                presetVerificationNotes.forEach { preset ->
                                    val isSelected = complianceNotes == preset
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = { complianceNotes = preset },
                                        label = { Text(preset, fontSize = 10.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = TealPrimary.copy(alpha = 0.2f),
                                            selectedLabelColor = TealPrimary,
                                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                            labelColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = isSelected,
                                            borderColor = AppThemeManager.unfocusedTextFieldBorder.copy(alpha = 0.4f),
                                            selectedBorderColor = TealPrimary
                                        )
                                    )
                                }
                            }

                            if (showCustomNoteInput || complianceNotes.isBlank() || presetVerificationNotes.none { it == complianceNotes }) {
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = complianceNotes,
                                    onValueChange = { complianceNotes = it },
                                    label = { Text("Audit Resolution & Verification Notes", fontSize = 12.sp) },
                                    placeholder = { Text("e.g. Physical count confirmed 45 units...") },
                                    minLines = 2,
                                    maxLines = 4,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = TealPrimary,
                                        focusedLabelColor = TealPrimary,
                                        unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder
                                    ),
                                    modifier = Modifier.fillMaxWidth().testTag("audit_notes_input")
                                )
                            }
                        }

                        Text(
                            text = "Note: A minimum of 5 characters resolution note is required.",
                            fontSize = 10.sp,
                            color = if (complianceNotes.trim().length >= 5) AppThemeManager.okGreen else AppThemeManager.warningRed
                        )
                    }
                } else if (isPatientTask) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = AppThemeManager.secondary.copy(alpha = 0.2f)),
                            border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.2f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(text = "PATIENT CARE FOLLOW-UP", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = TealPrimary)
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(text = task.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                Spacer(modifier = Modifier.height(2.dp))
                                val instructionsText = if (task.description.startsWith("Assignee:")) {
                                    task.description.substringAfter(" | instructions: ")
                                } else {
                                    task.description
                                }
                                Text(text = instructionsText, fontSize = 11.sp, color = AppThemeManager.slateTextMedium)
                            }
                        }

                        Text(
                            text = "Record who was contacted, how contact was made, and the outcome. A follow-up that could not reach the patient remains open for another attempt.",
                            fontSize = 11.sp,
                            color = AppThemeManager.slateTextMedium
                        )

                        Text(
                            text = "FOLLOW-UP OUTCOME",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppThemeManager.slateTextMedium
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "Follow-up completed",
                                "Refill / pickup arranged",
                                "Counselling completed",
                                "Unable to reach patient"
                            ).forEach { outcome ->
                                val selected = selectedFollowUpOutcome == outcome
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (selected) TealPrimary.copy(alpha = 0.10f) else Color.Transparent)
                                        .border(
                                            width = 1.dp,
                                            color = if (selected) TealPrimary else AppThemeManager.unfocusedTextFieldBorder.copy(alpha = 0.4f),
                                            shape = RoundedCornerShape(6.dp)
                                        )
                                        .clickable { selectedFollowUpOutcome = outcome }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = selected,
                                        onClick = { selectedFollowUpOutcome = outcome },
                                        colors = RadioButtonDefaults.colors(selectedColor = TealPrimary)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = outcome,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = linkedCustomerName,
                            onValueChange = { linkedCustomerName = it },
                            label = { Text("Patient / Customer Name", fontSize = 12.sp) },
                            placeholder = { Text("e.g. John Doe") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TealPrimary,
                                focusedLabelColor = TealPrimary,
                                unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Column {
                            Text(text = "Select Engagement Channel", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppThemeManager.slateTextMedium)
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                channels.forEach { channel ->
                                    val isSelected = selectedChannel == channel
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (isSelected) TealPrimary.copy(alpha = 0.15f) else Color.Transparent)
                                            .border(
                                                width = 1.dp,
                                                color = if (isSelected) TealPrimary else AppThemeManager.unfocusedTextFieldBorder.copy(alpha = 0.4f),
                                                shape = RoundedCornerShape(6.dp)
                                            )
                                            .clickable { selectedChannel = channel }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = channel,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isSelected) TealPrimary else AppThemeManager.slateTextMedium
                                        )
                                    }
                                }
                            }
                        }

                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Select Outreach Preset Note", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppThemeManager.slateTextMedium)
                                TextButton(
                                    onClick = { showCustomNoteInput = !showCustomNoteInput },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Icon(imageVector = Icons.Default.EditNote, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (showCustomNoteInput) "Hide Text Area" else "Type / Edit Note",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TealPrimary
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                presetVerificationNotes.forEach { preset ->
                                    val isSelected = complianceNotes == preset
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = { complianceNotes = preset },
                                        label = { Text(preset, fontSize = 10.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = TealPrimary.copy(alpha = 0.2f),
                                            selectedLabelColor = TealPrimary,
                                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                            labelColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = isSelected,
                                            borderColor = AppThemeManager.unfocusedTextFieldBorder.copy(alpha = 0.4f),
                                            selectedBorderColor = TealPrimary
                                        )
                                    )
                                }
                            }

                            if (showCustomNoteInput || complianceNotes.isBlank() || presetVerificationNotes.none { it == complianceNotes }) {
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = complianceNotes,
                                    onValueChange = { complianceNotes = it },
                                    label = { Text("Clinical Outreach Notes", fontSize = 12.sp) },
                                    placeholder = { Text("e.g. Contacted patient via WhatsApp, confirmed refill...") },
                                    minLines = 2,
                                    maxLines = 4,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = TealPrimary,
                                        focusedLabelColor = TealPrimary,
                                        unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder
                                    ),
                                    modifier = Modifier.fillMaxWidth().testTag("clinical_notes_input")
                                )
                            }
                        }

                        Text(
                            text = if (selectedFollowUpOutcome == "Unable to reach patient") {
                                "This outcome is not a completion. Keep the task open and attempt follow-up again."
                            } else {
                                "Patient Name & minimum 8 characters notes are required to complete this follow-up."
                            },
                            fontSize = 10.sp,
                            color = if (
                                selectedFollowUpOutcome != "Unable to reach patient" &&
                                linkedCustomerName.trim().isNotEmpty() &&
                                complianceNotes.trim().length >= 8
                            ) AppThemeManager.okGreen else AppThemeManager.warningRed
                        )
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = AppThemeManager.secondary.copy(alpha = 0.2f)),
                            border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.2f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(text = "BRANCH OPERATIONS TASK", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = TealPrimary)
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(text = task.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                Spacer(modifier = Modifier.height(2.dp))
                                val instructionsText = if (task.description.startsWith("Assignee:")) {
                                    task.description.substringAfter(" | instructions: ")
                                } else {
                                    task.description
                                }
                                Text(text = instructionsText, fontSize = 11.sp, color = AppThemeManager.slateTextMedium)
                            }
                        }

                        Text(
                            text = "Document completion notes to verify execution of this branch operational task.",
                            fontSize = 11.sp,
                            color = AppThemeManager.slateTextMedium
                        )

                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Select Completion Preset Note", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppThemeManager.slateTextMedium)
                                TextButton(
                                    onClick = { showCustomNoteInput = !showCustomNoteInput },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Icon(imageVector = Icons.Default.EditNote, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (showCustomNoteInput) "Hide Text Area" else "Type / Edit Note",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TealPrimary
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                presetVerificationNotes.forEach { preset ->
                                    val isSelected = complianceNotes == preset
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = { complianceNotes = preset },
                                        label = { Text(preset, fontSize = 10.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = TealPrimary.copy(alpha = 0.2f),
                                            selectedLabelColor = TealPrimary,
                                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                            labelColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = isSelected,
                                            borderColor = AppThemeManager.unfocusedTextFieldBorder.copy(alpha = 0.4f),
                                            selectedBorderColor = TealPrimary
                                        )
                                    )
                                }
                            }

                            if (showCustomNoteInput || complianceNotes.isBlank() || presetVerificationNotes.none { it == complianceNotes }) {
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = complianceNotes,
                                    onValueChange = { complianceNotes = it },
                                    label = { Text("Completion & Resolution Notes", fontSize = 12.sp) },
                                    placeholder = { Text("Provide details on how this task was completed...") },
                                    minLines = 2,
                                    maxLines = 4,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = TealPrimary,
                                        focusedLabelColor = TealPrimary,
                                        unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder
                                    ),
                                    modifier = Modifier.fillMaxWidth().testTag("general_notes_input")
                                )
                            }
                        }

                        if ((isExpiryTask || isQuarantineTask) && task.inventoryItemId != null && task.inventoryItemId!! > 0) {
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = {
                                    if (isSavingCompliance) return@OutlinedButton
                                    isSavingCompliance = true
                                    viewModel.executeQuarantineTask(
                                        task = task,
                                        targetBatchId = if (isExpiryTask) expiryTargetBatch?.id else null,
                                        targetBatchGlobalId = if (isExpiryTask) expiryTargetBatch?.globalId else null,
                                        verificationNotes = if (complianceNotes.isNotBlank()) complianceNotes.trim() else "Expired/short-dated batch quarantined via operational task."
                                    ) { success, msg ->
                                        isSavingCompliance = false
                                        if (success) {
                                            Toast.makeText(context, "Batch quarantined and task completed.", Toast.LENGTH_SHORT).show()
                                            onDismiss()
                                        } else {
                                            Toast.makeText(context, "Quarantine failed: $msg", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                },
                                enabled = !isSavingCompliance && (!isExpiryTask || expiryTargetBatch != null),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppThemeManager.warningRed),
                                border = androidx.compose.foundation.BorderStroke(1.dp, AppThemeManager.warningRed.copy(alpha = 0.6f)),
                                modifier = Modifier.fillMaxWidth().testTag("quarantine_batch_button")
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = AppThemeManager.warningRed, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Quarantine This Batch Immediately", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Text(
                            text = "Note: A minimum of 5 characters resolution note is required.",
                            fontSize = 10.sp,
                            color = if (complianceNotes.trim().length >= 5) AppThemeManager.okGreen else AppThemeManager.warningRed
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isSavingCompliance) return@Button
                    val cleanNotes = complianceNotes.trim()
                    if (isStockTransfer) {
                        if (cleanNotes.length < 5) {
                            Toast.makeText(context, "Verification notes must be at least 5 characters long", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        isSavingCompliance = true
                        viewModel.verifyAndReceiveStockTransfer(task, cleanNotes, transferReceivedQuantityString.trim().toIntOrNull()) { success, msg ->
                            isSavingCompliance = false
                            if (success) {
                                Toast.makeText(context, "Stock transfer verified and received.", Toast.LENGTH_SHORT).show()
                                onDismiss()
                            } else {
                                Toast.makeText(context, "Failed to verify transfer: $msg", Toast.LENGTH_LONG).show()
                            }
                        }
                    } else if (isInventoryWorkflow || isLowStockVerification || isExpiryTask) {
                        if (isQuarantineTask) {
                            if (cleanNotes.length < 5) {
                                Toast.makeText(context, "Resolution notes must be at least 5 characters long", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            isSavingCompliance = true
                            viewModel.executeQuarantineTask(
                                task = task,
                                verificationNotes = cleanNotes
                            ) { success, msg ->
                                isSavingCompliance = false
                                if (success) {
                                    Toast.makeText(context, "Batch quarantined and task completed.", Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                } else {
                                    Toast.makeText(context, "Quarantine failed: $msg", Toast.LENGTH_LONG).show()
                                }
                            }
                        } else {
                            val countedQty = auditCountedQuantityString.trim().toIntOrNull()
                            if (countedQty == null) {
                                Toast.makeText(context, "Please enter the counted physical stock quantity to resolve this audit task", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            if (cycleCountNeedsBatchSpecificTask) {
                                Toast.makeText(context, "This discrepancy requires a batch-specific cycle count task.", Toast.LENGTH_LONG).show()
                                return@Button
                            }
                            if (lowStockNeedsBatchSpecificTask) {
                                Toast.makeText(context, "This discrepancy requires a batch-specific low-stock verification task.", Toast.LENGTH_LONG).show()
                                return@Button
                            }
                            if (isExpiryTask && expiryItem == null) {
                                Toast.makeText(context, "This expiry audit is missing its authoritative inventory item. Failing closed.", Toast.LENGTH_LONG).show()
                                return@Button
                            }
                            if (expiryNeedsBatchSpecificTask) {
                                Toast.makeText(context, "This discrepancy requires a batch-specific expiry audit task.", Toast.LENGTH_LONG).show()
                                return@Button
                            }
                            if (cleanNotes.length < 5) {
                                Toast.makeText(context, "Resolution notes must be at least 5 characters long", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            isSavingCompliance = true
                            val taskForReconciliation = if (isLowStockVerification && lowStockTargetBatch != null) {
                                task.copy(inventoryBatchId = lowStockTargetBatch.id, inventoryBatchGlobalId = lowStockTargetBatch.globalId)
                            } else task
                            viewModel.verifiablyCompleteOperationTask(
                                task = taskForReconciliation,
                                notes = cleanNotes,
                                channel = auditActionChannel,
                                patientName = "Internal Stock Audit",
                                countedQuantity = countedQty
                            ) { success, msg ->
                                isSavingCompliance = false
                                if (success) {
                                    Toast.makeText(context, "Task completed and inventory reconciled.", Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                } else {
                                    reconciliationError = msg.ifBlank { "The inventory reconciliation failed without a diagnostic message." }
                                }
                            }
                        }
                    } else if (isPatientTask) {
                        val cleanPatient = linkedCustomerName.trim()
                        if (cleanPatient.isEmpty()) {
                            Toast.makeText(context, "Patient Name is required for follow-up audit", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        if (selectedFollowUpOutcome == "Unable to reach patient") {
                            Toast.makeText(context, "Patient could not be reached. Keep this task open for another follow-up attempt.", Toast.LENGTH_LONG).show()
                            return@Button
                        }
                        if (cleanNotes.length < 8) {
                            Toast.makeText(context, "Outreach notes must be at least 8 characters long to satisfy policy", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        isSavingCompliance = true
                        val auditNotes = "Outcome: $selectedFollowUpOutcome. " + cleanNotes.trim()
                        viewModel.verifiablyCompleteOperationTask(
                            task = task,
                            notes = auditNotes,
                            channel = selectedChannel,
                            patientName = cleanPatient
                        ) { success, msg ->
                            isSavingCompliance = false
                            if (success) {
                                Toast.makeText(context, "Clinical outreach logged and task completed.", Toast.LENGTH_SHORT).show()
                                onDismiss()
                            } else {
                                Toast.makeText(context, "Failed: $msg", Toast.LENGTH_LONG).show()
                            }
                        }
                    } else {
                        if (cleanNotes.length < 5) {
                            Toast.makeText(context, "Completion notes must be at least 5 characters long", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        isSavingCompliance = true
                        viewModel.verifiablyCompleteOperationTask(
                            task = task,
                            notes = cleanNotes,
                            channel = "System/Other",
                            patientName = "N/A - General Ops"
                        ) { success, msg ->
                            isSavingCompliance = false
                            if (success) {
                                Toast.makeText(context, "Task completed.", Toast.LENGTH_SHORT).show()
                                onDismiss()
                            } else {
                                Toast.makeText(context, "Failed: $msg", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                },
                enabled = !isSavingCompliance && (
                    (isStockTransfer && transferReceivedQuantityString.trim().toIntOrNull() == transferRequestedQuantity && transferRequestedQuantity > 0 && complianceNotes.trim().length >= 5) ||
                    (((isExpiryTask && expiryItem != null) || (isInventoryTask && !isLowStockVerification)) && auditCountedQuantityString.trim().toIntOrNull() != null && complianceNotes.trim().length >= 5 && !cycleCountNeedsBatchSpecificTask && !lowStockNeedsBatchSpecificTask && !expiryNeedsBatchSpecificTask) ||
                    (isLowStockVerification && lowStockItem != null && lowStockSystemQuantity != null && auditCountedQuantityString.trim().toIntOrNull() != null && complianceNotes.trim().length >= 5 && !lowStockNeedsBatchSpecificTask) ||
                    (isPatientTask && selectedFollowUpOutcome != "Unable to reach patient" && linkedCustomerName.trim().isNotEmpty() && complianceNotes.trim().length >= 8) ||
                    (!isStockTransfer && !isExpiryTask && !isInventoryTask && !isLowStockVerification && !isPatientTask && complianceNotes.trim().length >= 5)
                ),
                colors = ButtonDefaults.buttonColors(
                    containerColor = when {
                        isExpiryTask && (expiryDaysRemaining ?: 1) < 0 -> CarefluxTheme.colors.error
                        isExpiryTask -> CarefluxTheme.colors.warning
                        isLowStockVerification -> CarefluxTheme.colors.warning
                        else -> CarefluxTheme.colors.primary
                    },
                    contentColor = when {
                        isExpiryTask && (expiryDaysRemaining ?: 1) < 0 -> CarefluxTheme.colors.onError
                        isExpiryTask -> CarefluxTheme.colors.onWarning
                        isLowStockVerification -> CarefluxTheme.colors.onWarning
                        else -> CarefluxTheme.colors.onPrimary
                    }
                )
            ) {
                val confirmText = when {
                    isSavingCompliance -> "Reconciling..."
                    isStockTransfer -> "Verify & Receive"
                    isCycleCount -> if (cycleCountVariance == 0) "Confirm Count" else "Confirm & Reconcile"
                    isLowStockVerification -> if (lowStockVariance == 0) "Verify Stock" else "Verify & Reconcile"
                    isExpiryTask || isInventoryTask -> "Confirm & Resolve Audit"
                    isPatientTask -> "Archive Clinical Log"
                    else -> "Complete Operational Task"
                }
                Text(confirmText, color = when { isExpiryTask && (expiryDaysRemaining ?: 1) < 0 -> CarefluxTheme.colors.onError; isExpiryTask || isLowStockVerification -> CarefluxTheme.colors.onWarning; else -> CarefluxTheme.colors.onPrimary }, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = { onDismiss() },
                enabled = !isSavingCompliance
            ) {
                Text("Cancel")
            }
        }
    )

    reconciliationError?.let { fullError ->
        AlertDialog(
            onDismissRequest = { reconciliationError = null },
            title = { Text("Inventory reconciliation failed") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = fullError,
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { reconciliationError = null }) {
                    Text("Close")
                }
            }
        )
    }
}

/**
 * Manager Sign-off Dialog for operations tasks requiring supervisor approval.
 */
@Composable
fun OperationsManagerApprovalDialog(
    task: OperationTask,
    viewModel: PharmacyViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var approvalNotes by remember { mutableStateOf("") }
    var isSavingApproval by remember { mutableStateOf(false) }
    val approvalNoteSuggestions = remember {
        listOf(
            "Records match" to "Verified records match. Approved.",
            "Stock count verified" to "Physical stock count verified.",
            "Discrepancies resolved" to "Discrepancies reviewed and resolved.",
            "Documentation checked" to "Documentation checked and complete.",
            "Follow-up recorded" to "Approved; follow-up action recorded."
        )
    }

    AlertDialog(
        onDismissRequest = { if (!isSavingApproval) onDismiss() },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.VerifiedUser,
                    contentDescription = null,
                    tint = TealPrimary,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = "Manager Sign-Off",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AppThemeManager.secondary.copy(alpha = 0.2f)),
                    border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.2f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(text = "TASK TO APPROVE", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = TealPrimary)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(text = task.title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(modifier = Modifier.height(2.dp))
                        val instructionsText = if (task.description.startsWith("Assignee:")) {
                            task.description.substringAfter(" | instructions: ")
                        } else {
                            task.description
                        }
                        Text(text = instructionsText, fontSize = 11.sp, color = AppThemeManager.slateTextMedium)
                    }
                }

                Text(
                    text = "As the designated Branch Manager, your signature confirms compliance audit verification. Enter administrative sign-off notes below:",
                    fontSize = 11.sp,
                    color = AppThemeManager.slateTextMedium
                )

                Text(
                    text = "QUICK NOTES",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                    color = AppThemeManager.slateTextMedium
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    approvalNoteSuggestions.chunked(2).forEachIndexed { rowIndex, rowSuggestions ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowSuggestions.forEachIndexed { columnIndex, suggestion ->
                                val isSelected = approvalNotes.trim() == suggestion.second
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { approvalNotes = suggestion.second },
                                    label = {
                                        Text(
                                            text = suggestion.first,
                                            fontSize = 11.sp,
                                            maxLines = 2
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 44.dp)
                                        .testTag("manager_approval_note_pill_${rowIndex * 2 + columnIndex}"),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = TealPrimary.copy(alpha = 0.14f),
                                        selectedLabelColor = TealPrimary,
                                        selectedLeadingIconColor = TealPrimary
                                    )
                                )
                            }
                            if (rowSuggestions.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
                Text(
                    text = "Select a suggestion or enter your own notes below. Selecting a note does not submit approval.",
                    fontSize = 10.sp,
                    color = AppThemeManager.slateTextMedium
                )
                OutlinedTextField(
                    value = approvalNotes,
                    onValueChange = { approvalNotes = it },
                    label = { Text("Manager Review / Sign-off Notes", fontSize = 12.sp) },
                    placeholder = { Text("Choose a quick note or type a custom note...") },
                    minLines = 2,
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = TealPrimary,
                        focusedLabelColor = TealPrimary,
                        unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("manager_approval_notes_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanNotes = approvalNotes.trim()
                    isSavingApproval = true
                    viewModel.approveOperationTask(
                        task = task,
                        notes = cleanNotes
                    ) { success, msg ->
                        isSavingApproval = false
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        if (success) {
                            onDismiss()
                        }
                    }
                },
                enabled = !isSavingApproval,
                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary)
            ) {
                if (isSavingApproval) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = Color.Black,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Sign-off & Approve", color = Color.Black, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        val reason = if (approvalNotes.isNotBlank()) approvalNotes.trim() else "Documentation or count discrepancy requires correction."
                        isSavingApproval = true
                        viewModel.rejectOperationTaskApproval(task, reason) { success, msg ->
                            isSavingApproval = false
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            if (success) {
                                onDismiss()
                            }
                        }
                    },
                    enabled = !isSavingApproval
                ) {
                    Text("Reject", color = AppThemeManager.warningRed)
                }
                TextButton(
                    onClick = { onDismiss() },
                    enabled = !isSavingApproval
                ) {
                    Text("Cancel")
                }
            }
        }
    )
}

/**
 * Dedicated Supervisor Reject Dialog for returning an operations task for correction.
 */
@Composable
fun OperationsRejectDialog(
    task: OperationTask,
    viewModel: PharmacyViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var rejectionReason by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ThumbDown,
                    contentDescription = null,
                    tint = CarefluxTheme.colors.error,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = "Reject Task Approval",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Text(
                    text = "Task: ${task.title}",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Specify the discrepancy, count issue, or documentation deficiency requiring correction before this task can be approved:",
                    fontSize = 12.sp,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                OutlinedTextField(
                    value = rejectionReason,
                    onValueChange = { rejectionReason = it },
                    label = { Text("Rejection Reason / Required Correction") },
                    placeholder = { Text("e.g., Physical count mismatch on batch. Re-verify shelf stock.") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().testTag("input_rejection_reason")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanReason = rejectionReason.trim().ifBlank { "Discrepancy identified during review. Physical count and verification re-audit required." }
                    isSaving = true
                    viewModel.rejectOperationTaskApproval(task, cleanReason) { success, msg ->
                        isSaving = false
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        if (success) onDismiss()
                    }
                },
                enabled = !isSaving,
                colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.error),
                modifier = Modifier.testTag("btn_confirm_reject")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                } else {
                    Text("Reject & Return Task", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSaving
            ) {
                Text("Cancel")
            }
        }
    )
}

/**
 * Reassign Dialog to reallocate an assigned task to another staff member.
 */
@Composable
fun OperationsReassignDialog(
    task: OperationTask,
    staffList: List<Map<String, Any>>,
    viewModel: PharmacyViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val staffOptions = remember(staffList) {
        staffList.map { s ->
            val name = s["displayName"]?.toString() ?: s["name"]?.toString() ?: "Staff Pharmacist"
            val uid = s["uid"]?.toString() ?: s["id"]?.toString() ?: ""
            val role = s["role"]?.toString() ?: "Staff"
            Triple(name, uid, role)
        }
    }
    var selectedName by remember(staffOptions) { mutableStateOf(staffOptions.firstOrNull()?.first ?: "") }
    var selectedUid by remember(staffOptions) { mutableStateOf(staffOptions.firstOrNull()?.second ?: "") }
    var customName by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.SwapHoriz,
                    contentDescription = null,
                    tint = CarefluxTheme.colors.primary,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = "Reassign Operational Task",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Text(
                    text = "Task: ${task.title}",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Current Assignee: ${task.assignedToName ?: "Unassigned"}",
                    fontSize = 12.sp,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                Text(
                    text = "Select New Assignee:",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
                if (staffOptions.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        staffOptions.forEach { (name, uid, role) ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        selectedName = name
                                        selectedUid = uid
                                        customName = ""
                                    }
                                    .padding(vertical = 4.dp, horizontal = 6.dp)
                            ) {
                                RadioButton(
                                    selected = selectedName == name && customName.isBlank(),
                                    onClick = {
                                        selectedName = name
                                        selectedUid = uid
                                        customName = ""
                                    }
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "$name ($role)",
                                    fontSize = 12.sp,
                                    fontWeight = if (selectedName == name) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = customName,
                    onValueChange = {
                        customName = it
                        if (it.isNotBlank()) {
                            selectedName = it.trim()
                            selectedUid = ""
                        }
                    },
                    label = { Text("Or Enter Colleague Name") },
                    placeholder = { Text("e.g., Jane Pharmacist") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("input_reassign_name")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val finalName = if (customName.isNotBlank()) customName.trim() else selectedName
                    if (finalName.isBlank()) {
                        Toast.makeText(context, "Please select or enter an assignee name.", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    isSaving = true
                    viewModel.reassignOperationTask(task, finalName, selectedUid)
                    Toast.makeText(context, "Task reassigned to $finalName", Toast.LENGTH_SHORT).show()
                    isSaving = false
                    onDismiss()
                },
                enabled = !isSaving,
                colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.primary),
                modifier = Modifier.testTag("btn_confirm_reassign")
            ) {
                Text("Confirm Reassignment", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSaving
            ) {
                Text("Cancel")
            }
        }
    )
}

/**
 * 1-Tap Cold-Chain and Refrigerator Temperature Logging Dialog.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OperationsColdChainDialog(
    viewModel: PharmacyViewModel,
    operationTasks: List<OperationTask>,
    activeStaffName: String,
    initialTemp: Float? = null,
    initialUnit: String? = null,
    onTempLogged: (Float, String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var selectedUnit by remember { mutableStateOf(initialUnit?.takeIf { it.isNotBlank() } ?: "Main Refrigerator") }
    var tempVal by remember { mutableFloatStateOf(initialTemp ?: 4.2f) }
    var notesText by remember { mutableStateOf("") }
    var doorSealChecked by remember { mutableStateOf(true) }
    var powerChecked by remember { mutableStateOf(true) }
    var isSubmitting by remember { mutableStateOf(false) }

    val coldChainTask = remember(operationTasks) {
        operationTasks.firstOrNull {
            !it.isCompleted &&
                (
                    it.taskType?.equals("COLD_CHAIN", ignoreCase = true) == true ||
                    it.title.contains("Cold Chain", ignoreCase = true) ||
                    it.title.contains("Fridge", ignoreCase = true)
                )
        }
    }
    val isTaskExecution = coldChainTask != null
    val isTempSafe = tempVal in 2.0f..8.0f
    val isTempFreezing = tempVal < 2.0f
    val notesRequiredForExcursion = !isTempSafe
    val canCompleteTask = !isTaskExecution || (notesText.trim().length >= 5 || !notesRequiredForExcursion)

    val tempStatusColor = when {
        isTempSafe -> AppThemeManager.okGreen
        isTempFreezing -> AppThemeManager.pendingOrange
        else -> AppThemeManager.warningRed
    }

    val tempStatusLabel = when {
        isTempSafe -> "OPTIMAL COLD-CHAIN RANGE (2°C – 8°C)"
        isTempFreezing -> "FREEZING RISK (< 2.0°C) - RISK OF SPOILAGE"
        else -> "TEMPERATURE EXCURSION (> 8.0°C) - BREACH ALERT"
    }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AcUnit,
                    contentDescription = null,
                    tint = TealPrimary,
                    modifier = Modifier.size(24.dp)
                )
                Column {
                    Text(
                        text = "1-Tap Cold-Chain Temp Log",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Refrigerated Storage & Quality Control",
                        fontSize = 10.sp,
                        color = AppThemeManager.slateTextMedium
                    )
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 4.dp)
            ) {
                coldChainTask?.let { task ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = AppThemeManager.secondary.copy(alpha = 0.16f)),
                        border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.22f)),
                        modifier = Modifier.fillMaxWidth().testTag("cold_chain_task_context")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("COLD-CHAIN TASK", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = TealPrimary)
                            Text(task.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                "This reading will be recorded against the operational task and its existing verification/audit workflow.",
                                fontSize = 10.sp,
                                color = AppThemeManager.slateTextMedium
                            )
                        }
                    }
                }

                Text("SELECT STORAGE UNIT", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = AppThemeManager.slateTextMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val units = listOf("Main Refrigerator", "Vaccine Storage #2", "Insulin Vault")
                    units.forEach { unit ->
                        val sel = selectedUnit == unit
                        FilterChip(
                            selected = sel,
                            onClick = { selectedUnit = unit },
                            label = { Text(unit, fontSize = 10.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TealPrimary,
                                selectedLabelColor = Color.Black
                            ),
                            modifier = Modifier.height(28.dp)
                        )
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = tempStatusColor.copy(alpha = 0.08f)),
                    border = BorderStroke(1.dp, tempStatusColor.copy(alpha = 0.3f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = tempStatusLabel,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = tempStatusColor
                        )
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = String.format("%.1f", tempVal),
                                fontSize = 32.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = tempStatusColor
                            )
                            Text(
                                text = "°C",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = tempStatusColor,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }

                        Slider(
                            value = tempVal,
                            onValueChange = { tempVal = (kotlin.math.round(it * 10)) / 10.0f },
                            valueRange = 0.0f..15.0f,
                            steps = 149,
                            colors = SliderDefaults.colors(
                                thumbColor = tempStatusColor,
                                activeTrackColor = tempStatusColor,
                                inactiveTrackColor = AppThemeManager.slateBorderLight
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("0°C", fontSize = 9.sp, color = AppThemeManager.slateTextMedium)
                            Text("Ideal: 2°C–8°C", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = AppThemeManager.okGreen)
                            Text("15°C", fontSize = 9.sp, color = AppThemeManager.slateTextMedium)
                        }
                    }
                }

                Text("SAFETY & COMPLIANCE CHECKS", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = AppThemeManager.slateTextMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = doorSealChecked,
                        onCheckedChange = { doorSealChecked = it },
                        colors = CheckboxDefaults.colors(checkedColor = TealPrimary)
                    )
                    Text("Door Gasket & Magnetic Seal Tight", fontSize = 11.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = powerChecked,
                        onCheckedChange = { powerChecked = it },
                        colors = CheckboxDefaults.colors(checkedColor = TealPrimary)
                    )
                    Text("Mains Power & Backup Inverter Online", fontSize = 11.sp)
                }

                OutlinedTextField(
                    value = notesText,
                    onValueChange = { notesText = it },
                    label = { Text(if (notesRequiredForExcursion) "Quality Control Notes (Required for excursion)" else "Quality Control Notes (Optional)", fontSize = 11.sp) },
                    placeholder = { Text("e.g. Digital probe reading verified, zero power outages.", fontSize = 10.sp) },
                    minLines = 2,
                    maxLines = 3,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = TealPrimary,
                        focusedLabelColor = TealPrimary,
                        unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    isSubmitting = true
                    onTempLogged(tempVal, selectedUnit)

                    val userNotes = notesText.ifBlank { "Routine cold chain check verified with digital probe." }
                    val fullNotes = "Logged ${String.format("%.1f", tempVal)}°C for $selectedUnit. Door Seal: ${if (doorSealChecked) "OK" else "Issue"}, Power: ${if (powerChecked) "OK" else "Alert"}. $userNotes"

                    if (coldChainTask != null) {
                        // Keep the exception surface open until the authoritative task
                        // completion callback succeeds. A local temperature log is not
                        // equivalent to operational task completion.
                        viewModel.verifiablyCompleteOperationTask(
                            task = coldChainTask,
                            notes = fullNotes,
                            channel = "Digital Calibrated Sensor",
                            patientName = selectedUnit,
                            onFinished = { success, msg ->
                                isSubmitting = false
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                if (success) onDismiss()
                            }
                        )
                    } else {
                        Toast.makeText(
                            context,
                            "Cold-Chain Logged: ${String.format("%.1f", tempVal)}°C saved for $selectedUnit.",
                            Toast.LENGTH_SHORT
                        ).show()
                        isSubmitting = false
                        onDismiss()
                    }
                },
                enabled = !isSubmitting && canCompleteTask,
                colors = ButtonDefaults.buttonColors(
                    containerColor = when {
                        isTempFreezing || tempVal > 8.0f -> CarefluxTheme.colors.warning
                        else -> CarefluxTheme.colors.primary
                    },
                    contentColor = when {
                        isTempFreezing || tempVal > 8.0f -> CarefluxTheme.colors.onWarning
                        else -> CarefluxTheme.colors.onPrimary
                    }
                )
            ) {
                Text(
                    if (isTaskExecution) "Complete Cold-Chain Task" else "Save Cold-Chain Audit Log",
                    color = if (isTempFreezing || tempVal > 8.0f) CarefluxTheme.colors.onWarning else CarefluxTheme.colors.onPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = { onDismiss() },
                enabled = !isSubmitting
            ) {
                Text("Cancel")
            }
        }
    )
}
