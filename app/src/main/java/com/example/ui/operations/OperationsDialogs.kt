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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.semantics.Role
import com.example.data.OperationTask
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.isInventoryWorkflowTask
import com.example.ui.theme.AppThemeManager
import com.example.ui.theme.CarefluxTheme
import com.example.ui.theme.TealPrimary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    var cycleCountBatchInputs by remember(task.id) { mutableStateOf<Map<String, String>>(emptyMap()) }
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

    val isPriceVerification = task.taskType == "PRICE_VERIFICATION"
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
    var confirmedSellingPrice by remember(task.id, lowStockItem?.price) {
        mutableStateOf(lowStockItem?.price?.takeIf { it > 0.0 }?.toString().orEmpty())
    }
    var selectedReplenishmentIntent by remember(task.id) {
        mutableStateOf(com.example.util.InventoryReplenishmentPolicy.ACTIVE)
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
    val expiryStatus = when {
        expiryDaysRemaining == null -> "Date unavailable"
        expiryDaysRemaining < 0 -> "Expired"
        expiryDaysRemaining == 0 -> "Expires today"
        else -> "Expires in $expiryDaysRemaining days"
    }
    val expiryVariance = auditCountedQuantityString.toIntOrNull()?.let { counted ->
        expirySystemQuantity?.let { counted - it }
    }
    val expiryNeedsBatchSpecificTask = isExpiryTask &&
        expiryTargetBatch == null &&
        expiryActiveBatches.size > 1 &&
        expiryVariance != null &&
        expiryVariance != 0

    val cycleCountItem = remember(task.inventoryItemId, task.inventoryItemGlobalId, task.branchId, inventoryItems) {
        val branchItems = inventoryItems.filter { it.branchId == task.branchId }
        val stableGlobalId = task.inventoryItemGlobalId?.takeIf { it.isNotBlank() }
        if (stableGlobalId != null) {
            branchItems.filter { it.globalId == stableGlobalId }.singleOrNull()
        } else {
            task.inventoryItemId?.takeIf { it > 0 }?.let { localId ->
                branchItems.filter { it.id == localId }.singleOrNull()
            }
        }
    }
    val cycleCountActiveBatches = remember(cycleCountItem?.id, task.branchId, inventoryBatches) {
        inventoryBatches.filter {
            cycleCountItem != null &&
                it.inventoryItemId == cycleCountItem.id &&
                it.branchId == task.branchId &&
                it.status == com.example.data.BatchStatus.ACTIVE &&
                com.example.data.InventoryExpiryRules.isSaleable(it.expiryDate, System.currentTimeMillis())
        }
    }
    val cycleCountTargetBatch = remember(task.inventoryBatchId, task.inventoryBatchGlobalId, cycleCountActiveBatches) {
        when {
            !task.inventoryBatchGlobalId.isNullOrBlank() ->
                cycleCountActiveBatches.firstOrNull { it.globalId == task.inventoryBatchGlobalId }
            task.inventoryBatchId != null && task.inventoryBatchId > 0 ->
                cycleCountActiveBatches.firstOrNull { it.id == task.inventoryBatchId }
            else -> null
        }
    }
    val cycleCountUsesBatchQuantity = isCycleCount && cycleCountTargetBatch != null
    val cycleCountUsesMultiBatchCount = isCycleCount &&
        !cycleCountUsesBatchQuantity &&
        task.inventoryBatchId == null && task.inventoryBatchGlobalId.isNullOrBlank() &&
        cycleCountActiveBatches.size > 1
    val cycleCountParsedBatchCounts = cycleCountBatchInputs.mapNotNull { (globalId, value) ->
        value.toIntOrNull()?.takeIf { it >= 0 }?.let { globalId to it }
    }.toMap()
    val cycleCountBatchCountComplete = cycleCountUsesMultiBatchCount &&
        cycleCountActiveBatches.isNotEmpty() &&
        cycleCountActiveBatches.all { batch -> cycleCountParsedBatchCounts.containsKey(batch.globalId) } &&
        cycleCountParsedBatchCounts.size == cycleCountActiveBatches.size
    val cycleCountBatchCountTotal = cycleCountParsedBatchCounts.values.sum()
    val cycleCountEnteredQuantity = if (cycleCountUsesMultiBatchCount) {
        cycleCountBatchCountTotal.takeIf { cycleCountBatchCountComplete }
    } else auditCountedQuantityString.toIntOrNull()
    val cycleCountVariance = cycleCountEnteredQuantity?.let { counted ->
        counted - (cycleCountTargetBatch?.stockQuantity ?: cycleCountItem?.stockQuantity ?: 0)
    }
    val cycleCountNeedsBatchSpecificTask = isCycleCount &&
        !cycleCountUsesBatchQuantity &&
        !cycleCountUsesMultiBatchCount &&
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
                    isCycleCount -> "Physical shelf count completed and verified."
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

    LaunchedEffect(task.id, presetVerificationNotes) {
        if (!isPatientTask && complianceNotes.isBlank()) {
            complianceNotes = presetVerificationNotes.firstOrNull().orEmpty()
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
                        expiryTargetBatch != null -> "${expiryItem?.name ?: "Linked item"} · Batch ${expiryTargetBatch.batchNumber}"
                        expiryItem != null -> "${expiryItem.name}${if (expiryItem.dosage.isNotBlank()) " · ${expiryItem.dosage}" else ""}"
                        else -> "Linked inventory item unavailable"
                    }
                    val expiryDateLabel = if (expiryDate > 0L) {
                        java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault()).format(java.util.Date(expiryDate))
                    } else "Not recorded"
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.padding(top = 2.dp)) {
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(AppThemeManager.secondary.copy(alpha = 0.16f))
                                .border(1.dp, TealPrimary.copy(alpha = 0.22f), RoundedCornerShape(10.dp)).padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("CHECK THIS BATCH", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = TealPrimary)
                            Text(targetLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                            Text("Expiry: $expiryDateLabel · $expiryStatus", fontSize = 11.sp,
                                color = if ((expiryDaysRemaining ?: 1) <= 0) AppThemeManager.warningRed else AppThemeManager.slateTextMedium)
                            Text(expirySystemQuantity?.let { "Careflux record: $it units" } ?: "Careflux quantity unavailable",
                                fontSize = 11.sp, color = AppThemeManager.slateTextMedium)
                        }
                        Text("How many units are physically present in this batch?", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = auditCountedQuantityString,
                            onValueChange = { auditCountedQuantityString = it.filter { c -> c.isDigit() } },
                            placeholder = { Text("Enter counted quantity") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp).testTag("expiry_audit_qty_input")
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("✓", color = TealPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(complianceNotes.ifBlank { "Expiry condition and shelf quantity checked." },
                                fontSize = 10.sp, color = AppThemeManager.slateTextMedium, modifier = Modifier.weight(1f).testTag("expiry_audit_selected_note"))
                            TextButton(onClick = { showCustomNoteInput = !showCustomNoteInput }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                                Text(if (showCustomNoteInput) "Done" else "Edit note", fontSize = 10.sp, color = TealPrimary)
                            }
                        }
                        if (showCustomNoteInput) {
                            OutlinedTextField(value = complianceNotes, onValueChange = { complianceNotes = it },
                                placeholder = { Text("Add details only if needed") }, minLines = 2, maxLines = 3,
                                modifier = Modifier.fillMaxWidth().testTag("expiry_audit_notes_input"))
                        }
                        if (expiryItem == null) Text("Linked stock record unavailable. This audit cannot be completed until the item link is repaired.", fontSize = 10.sp, color = AppThemeManager.warningRed)
                        if (expiryTargetBatch == null && expiryActiveBatches.size > 1 && (expiryVariance ?: 0) != 0) {
                            Text("This discrepancy needs a batch-specific expiry audit. No batch will be guessed.", fontSize = 10.sp, color = AppThemeManager.warningRed)
                        }
                    }
                } else if (isLowStockVerification) {
                    val targetLabel = when {
                        lowStockTargetBatch != null -> "${lowStockItem?.name ?: "Linked item"} · Batch ${lowStockTargetBatch.batchNumber}"
                        lowStockItem != null -> "${lowStockItem.name}${if (lowStockItem.dosage.isNotBlank()) " · ${lowStockItem.dosage}" else ""}"
                        else -> "Linked inventory item unavailable"
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.padding(top = 2.dp)) {
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(AppThemeManager.secondary.copy(alpha = 0.16f))
                                .border(1.dp, TealPrimary.copy(alpha = 0.22f), RoundedCornerShape(10.dp)).padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("CHECK THIS ITEM", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = TealPrimary)
                            Text(targetLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                            Text(lowStockSystemQuantity?.let { "Careflux record: $it units" } ?: "Careflux quantity unavailable",
                                fontSize = 11.sp, color = AppThemeManager.slateTextMedium)
                            lowStockThreshold?.let { Text("Reorder level: $it units", fontSize = 10.sp, color = AppThemeManager.slateTextMedium) }
                        }
                        if (lowStockItem != null && lowStockTargetBatch == null && lowStockActiveBatches.isNotEmpty()) {
                            Text("Which batch did you count?", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Box {
                                OutlinedButton(onClick = { lowStockBatchMenuExpanded = true }, modifier = Modifier.fillMaxWidth().testTag("low_stock_batch_selector")) {
                                    Text(lowStockActiveBatches.firstOrNull { it.globalId == selectedLowStockBatchGlobalId }?.batchNumber ?: "Select batch / lot",
                                        modifier = Modifier.weight(1f))
                                    Icon(Icons.Filled.SwapHoriz, contentDescription = "Choose batch")
                                }
                                DropdownMenu(expanded = lowStockBatchMenuExpanded, onDismissRequest = { lowStockBatchMenuExpanded = false }) {
                                    lowStockActiveBatches.forEach { batch ->
                                        DropdownMenuItem(text = { Text("${batch.batchNumber} · ${batch.stockQuantity} units") }, onClick = {
                                            selectedLowStockBatchGlobalId = batch.globalId
                                            auditCountedQuantityString = ""
                                            lowStockBatchMenuExpanded = false
                                        })
                                    }
                                }
                            }
                        }
                        Text("How many units are on the shelf?", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(value = auditCountedQuantityString,
                            onValueChange = { auditCountedQuantityString = it.filter { c -> c.isDigit() } },
                            placeholder = { Text("Enter counted quantity") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp).testTag("low_stock_qty_input"))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("✓", color = TealPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(complianceNotes.ifBlank { "Low-stock quantity physically checked." }, fontSize = 10.sp,
                                color = AppThemeManager.slateTextMedium, modifier = Modifier.weight(1f).testTag("low_stock_selected_note"))
                            TextButton(onClick = { showCustomNoteInput = !showCustomNoteInput }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                                Text(if (showCustomNoteInput) "Done" else "Edit note", fontSize = 10.sp, color = TealPrimary)
                            }
                        }
                        if (showCustomNoteInput) OutlinedTextField(value = complianceNotes, onValueChange = { complianceNotes = it },
                            placeholder = { Text("Add details only if needed") }, minLines = 2, maxLines = 3,
                            modifier = Modifier.fillMaxWidth().testTag("low_stock_notes_input"))
                        if (lowStockItem == null || lowStockSystemQuantity == null) Text("Linked stock record unavailable. Verification is blocked.", fontSize = 10.sp, color = AppThemeManager.warningRed)
                        if (lowStockNeedsBatchSpecificTask) Text("This discrepancy needs a batch-specific verification task.", fontSize = 10.sp, color = AppThemeManager.warningRed)
                    }
                } else if (isStockTransfer) {
                    val rawDesc = task.description
                    val itemDetailsPart = rawDesc.substringAfter("Stock Transfer Incoming: ", "")
                    val itemName = itemDetailsPart.substringBefore(" (Qty:").ifBlank { "Transferred medication" }
                    val itemQty = itemDetailsPart.substringAfter("(Qty: ", "").substringBefore(" units)").ifBlank { transferRequestedQuantity.toString() }
                    val fromBranch = rawDesc.substringAfter("from branch '", "").substringBefore("'").ifBlank { "Originating branch" }
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.padding(top = 2.dp)) {
                        Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(AppThemeManager.secondary.copy(alpha = 0.16f))
                            .border(1.dp, TealPrimary.copy(alpha = 0.22f), RoundedCornerShape(10.dp)).padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("STOCK TRANSFER", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = TealPrimary)
                            Text(itemName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("From: $fromBranch · Expected: $itemQty units", fontSize = 11.sp, color = AppThemeManager.slateTextMedium)
                        }
                        Text("How many units did you receive?", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(value = transferReceivedQuantityString,
                            onValueChange = { transferReceivedQuantityString = it.filter { c -> c.isDigit() } },
                            placeholder = { Text("Expected: $transferRequestedQuantity") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            isError = transferReceivedQuantityString.isNotBlank() && !transferQuantityMatches,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp).testTag("stock_receipt_qty_input"))
                        if (transferReceivedQuantityString.isNotBlank()) {
                            Text(if (transferQuantityMatches) "Quantity matches." else "Expected exactly $transferRequestedQuantity units.",
                                fontSize = 10.sp, color = if (transferQuantityMatches) AppThemeManager.okGreen else AppThemeManager.warningRed)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("✓", color = TealPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(complianceNotes.ifBlank { "Received quantity checked against transfer record." }, fontSize = 10.sp,
                                color = AppThemeManager.slateTextMedium, modifier = Modifier.weight(1f))
                            TextButton(onClick = { showCustomNoteInput = !showCustomNoteInput }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                                Text(if (showCustomNoteInput) "Done" else "Edit note", fontSize = 10.sp, color = TealPrimary)
                            }
                        }
                        if (showCustomNoteInput) OutlinedTextField(value = complianceNotes, onValueChange = { complianceNotes = it },
                            placeholder = { Text("Add details only if needed") }, minLines = 2, maxLines = 3,
                            modifier = Modifier.fillMaxWidth().testTag("transfer_receipt_notes_input"))
                    }
                } else if (isExpiryTask || isInventoryTask) {
                    if (isQuarantineTask) {
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.padding(top = 2.dp)) {
                            Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(AppThemeManager.secondary.copy(alpha = 0.16f))
                                .border(1.dp, AppThemeManager.warningRed.copy(alpha = 0.35f), RoundedCornerShape(10.dp)).padding(11.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("QUARANTINE STOCK", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = AppThemeManager.warningRed)
                                Text(task.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("Keep the affected stock separate from dispensable inventory until it has been reviewed.", fontSize = 11.sp, color = AppThemeManager.slateTextMedium)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("✓", color = TealPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(complianceNotes.ifBlank { "Affected stock identified and segregated for review." }, fontSize = 10.sp,
                                    color = AppThemeManager.slateTextMedium, modifier = Modifier.weight(1f))
                                TextButton(onClick = { showCustomNoteInput = !showCustomNoteInput }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                                    Text(if (showCustomNoteInput) "Done" else "Edit note", fontSize = 10.sp, color = TealPrimary)
                                }
                            }
                            if (showCustomNoteInput) OutlinedTextField(value = complianceNotes, onValueChange = { complianceNotes = it },
                                placeholder = { Text("Add reason or handling details") }, minLines = 2, maxLines = 3,
                                modifier = Modifier.fillMaxWidth().testTag("quarantine_notes_input"))
                            if (task.inventoryItemId == null || task.inventoryItemId <= 0) {
                                Text("A valid inventory item is required before quarantine can proceed.", fontSize = 10.sp, color = AppThemeManager.warningRed)
                            }
                        }
                    } else if (isCycleCount) {
                        val systemQuantity = cycleCountTargetBatch?.stockQuantity ?: cycleCountItem?.stockQuantity
                        val cycleItemLabel = when {
                            cycleCountItem == null -> "Linked inventory item unavailable"
                            cycleCountTargetBatch != null -> "${cycleCountItem.name}${if (cycleCountItem.dosage.isNotBlank()) " • ${cycleCountItem.dosage}" else ""} · Batch ${cycleCountTargetBatch.batchNumber}"
                            else -> "${cycleCountItem.name}${if (cycleCountItem.dosage.isNotBlank()) " · ${cycleCountItem.dosage}" else ""}"
                        }
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(AppThemeManager.secondary.copy(alpha = 0.16f))
                                    .border(1.dp, TealPrimary.copy(alpha = 0.22f), RoundedCornerShape(10.dp))
                                    .padding(11.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("CHECK THIS ITEM", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = TealPrimary)
                                Text(
                                    cycleItemLabel,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.testTag("cycle_count_item_name")
                                )
                                Text(
                                    text = systemQuantity?.let { "Careflux record: $it units" } ?: "Careflux stock record unavailable",
                                    fontSize = 11.sp,
                                    color = AppThemeManager.slateTextMedium
                                )
                            }

                            if (cycleCountUsesMultiBatchCount) {
                                Text("Count each batch separately", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                cycleCountActiveBatches.forEach { batch ->
                                    val enteredBatchCount = cycleCountBatchInputs[batch.globalId]?.toIntOrNull()
                                    val batchVariance = enteredBatchCount?.minus(batch.stockQuantity)
                                    Column(
                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                            .border(1.dp, AppThemeManager.unfocusedTextFieldBorder, RoundedCornerShape(10.dp)).padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text("Batch ${batch.batchNumber}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        Text("Recorded: ${batch.stockQuantity} units", fontSize = 10.sp, color = AppThemeManager.slateTextMedium)
                                        OutlinedTextField(
                                            value = cycleCountBatchInputs[batch.globalId].orEmpty(),
                                            onValueChange = { value -> cycleCountBatchInputs = cycleCountBatchInputs + (batch.globalId to value.filter { it.isDigit() }) },
                                            placeholder = { Text("Physical quantity for this batch") },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier.fillMaxWidth().testTag("cycle_count_batch_${batch.id}_input")
                                        )
                                        if (batchVariance != null) {
                                            Text(
                                                text = "Variance: ${if (batchVariance > 0) "+" else ""}$batchVariance units",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (batchVariance == 0) TealPrimary else AppThemeManager.warningRed
                                            )
                                        }
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("Total physical count", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        if (cycleCountBatchCountComplete) "${cycleCountBatchCountTotal} units" else "Complete all batch counts",
                                        fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                        color = if (cycleCountBatchCountComplete) TealPrimary else AppThemeManager.slateTextMedium
                                    )
                                }
                            } else {
                                Text("How many units are on the shelf?", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                OutlinedTextField(
                                    value = auditCountedQuantityString,
                                    onValueChange = { auditCountedQuantityString = it.filter { c -> c.isDigit() } },
                                    placeholder = { Text("Enter counted quantity") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = TealPrimary, focusedLabelColor = TealPrimary, unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp).testTag("cycle_count_qty_input")
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("✓", color = TealPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    complianceNotes.ifBlank { "Physical shelf count completed and verified." },
                                    fontSize = 10.sp,
                                    color = AppThemeManager.slateTextMedium,
                                    modifier = Modifier.weight(1f).testTag("cycle_count_selected_note")
                                )
                                TextButton(
                                    onClick = { showCustomNoteInput = !showCustomNoteInput },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        if (showCustomNoteInput) "Done" else "Edit note",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TealPrimary
                                    )
                                }
                            }
                            if (showCustomNoteInput) {
                                OutlinedTextField(
                                    value = complianceNotes,
                                    onValueChange = { complianceNotes = it },
                                    placeholder = { Text("Add details only if needed") },
                                    minLines = 2,
                                    maxLines = 3,
                                    modifier = Modifier.fillMaxWidth().testTag("cycle_count_notes_input")
                                )
                            }
                            if (cycleCountItem == null || systemQuantity == null) {
                                Text(
                                    "The linked stock record is unavailable. Verification is blocked until the inventory link is repaired.",
                                    fontSize = 10.sp,
                                    color = AppThemeManager.warningRed
                                )
                            }
                            if (cycleCountNeedsBatchSpecificTask) {
                                Text(
                                    "This item has multiple active batches. This discrepancy needs a batch-specific count task.",
                                    fontSize = 10.sp,
                                    color = AppThemeManager.warningRed
                                )
                            }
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
                } else if (task.taskType == "RESTOCK_DECISION") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(AppThemeManager.secondary.copy(alpha = 0.16f))
                                .border(1.dp, TealPrimary.copy(alpha = 0.22f), RoundedCornerShape(10.dp))
                                .padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("REPLENISHMENT DECISION", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = TealPrimary)
                            Text(
                                lowStockItem?.let { "${it.name} ${it.dosage}".trim() } ?: "Linked medication unavailable",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "This item has no confirmed stocking history. Decide how this branch should handle it.",
                                fontSize = 11.sp,
                                color = AppThemeManager.slateTextMedium
                            )
                        }
                        listOf(
                            Triple(com.example.util.InventoryReplenishmentPolicy.ACTIVE, "Restock this item", "Allow automatic restock tasks when it reaches its minimum."),
                            Triple(com.example.util.InventoryReplenishmentPolicy.DO_NOT_RESTOCK, "Do not restock", "Exclude this item from automatic restock tasks."),
                            Triple(com.example.util.InventoryReplenishmentPolicy.SEASONAL, "Seasonal item", "Keep excluded until staff manually activates it.")
                        ).forEach { (value, label, detail) ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
                                    .clickable { selectedReplenishmentIntent = value }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedReplenishmentIntent == value,
                                    onClick = { selectedReplenishmentIntent = value }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    Text(detail, fontSize = 10.sp, color = AppThemeManager.slateTextMedium)
                                }
                            }
                        }
                        OutlinedTextField(
                            value = complianceNotes,
                            onValueChange = { complianceNotes = it },
                            label = { Text("Reason for decision", fontSize = 12.sp) },
                            placeholder = { Text("Add a short reason") },
                            minLines = 2,
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth().testTag("restock_decision_notes")
                        )
                    }
                } else if (isPriceVerification) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(AppThemeManager.secondary.copy(alpha = 0.16f))
                                .border(1.dp, TealPrimary.copy(alpha = 0.22f), RoundedCornerShape(10.dp))
                                .padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("SELLING PRICE REVIEW", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = TealPrimary)
                            Text(
                                lowStockItem?.let { "${it.name} ${it.dosage}".trim() } ?: "Linked medication unavailable",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "Recorded price: ₦${lowStockItem?.price?.let { String.format(Locale.US, "%,.2f", it) } ?: "Unavailable"}",
                                fontSize = 11.sp,
                                color = AppThemeManager.slateTextMedium
                            )
                        }
                        OutlinedTextField(
                            value = confirmedSellingPrice,
                            onValueChange = { confirmedSellingPrice = it },
                            label = { Text("Confirmed selling price (₦)", fontSize = 12.sp) },
                            placeholder = { Text("Enter current shelf / POS price") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth().testTag("price_verification_value")
                        )
                        OutlinedTextField(
                            value = complianceNotes,
                            onValueChange = { complianceNotes = it },
                            label = { Text("How was the price checked?", fontSize = 12.sp) },
                            placeholder = { Text("e.g. Checked against shelf label and POS") },
                            minLines = 2,
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth().testTag("price_verification_notes")
                        )
                        Text(
                            "Confirm the actual branch selling price. If unchanged, enter the same price. If different, the new price will be saved and synced.",
                            fontSize = 10.sp,
                            color = AppThemeManager.slateTextMedium
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.padding(top = 2.dp)) {
                        Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(AppThemeManager.secondary.copy(alpha = 0.16f))
                            .border(1.dp, TealPrimary.copy(alpha = 0.22f), RoundedCornerShape(10.dp)).padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("BRANCH TASK", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = TealPrimary)
                            Text(task.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            val instructionsText = if (task.description.startsWith("Assignee:")) task.description.substringAfter(" | instructions: ") else task.description
                            if (instructionsText.isNotBlank()) Text(instructionsText, fontSize = 11.sp, color = AppThemeManager.slateTextMedium)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("✓", color = TealPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(complianceNotes.ifBlank { "Task completed as instructed and checked." }, fontSize = 10.sp,
                                color = AppThemeManager.slateTextMedium, modifier = Modifier.weight(1f).testTag("general_selected_note"))
                            TextButton(onClick = { showCustomNoteInput = !showCustomNoteInput }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                                Text(if (showCustomNoteInput) "Done" else "Edit note", fontSize = 10.sp, color = TealPrimary)
                            }
                        }
                        if (showCustomNoteInput) OutlinedTextField(value = complianceNotes, onValueChange = { complianceNotes = it },
                            placeholder = { Text("Add completion details only if needed") }, minLines = 2, maxLines = 3,
                            modifier = Modifier.fillMaxWidth().testTag("general_notes_input"))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isSavingCompliance) return@Button
                    val cleanNotes = complianceNotes.trim()
                    if (task.taskType == "RESTOCK_DECISION") {
                        if (lowStockItem == null) {
                            Toast.makeText(context, "The linked medication is unavailable in this branch.", Toast.LENGTH_LONG).show()
                            return@Button
                        }
                        if (cleanNotes.length < 5) {
                            Toast.makeText(context, "Add a short reason for this decision.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        isSavingCompliance = true
                        viewModel.resolveReplenishmentDecision(task, selectedReplenishmentIntent, cleanNotes) { success, msg ->
                            isSavingCompliance = false
                            if (success) {
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                onDismiss()
                            } else {
                                reconciliationError = msg
                            }
                        }
                    } else if (isPriceVerification) {
                        val price = confirmedSellingPrice.trim().replace(",", "").toDoubleOrNull()
                        if (lowStockItem == null) {
                            Toast.makeText(context, "The linked medication is unavailable in this branch.", Toast.LENGTH_LONG).show()
                            return@Button
                        }
                        if (price == null || !price.isFinite() || price <= 0.0) {
                            Toast.makeText(context, "Enter a valid selling price greater than zero.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        if (cleanNotes.length < 5) {
                            Toast.makeText(context, "Explain how you checked the price.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        isSavingCompliance = true
                        viewModel.verifyInventoryPrice(task, price, cleanNotes) { success, msg ->
                            isSavingCompliance = false
                            if (success) {
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                onDismiss()
                            } else {
                                reconciliationError = msg
                            }
                        }
                    } else if (isStockTransfer) {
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
                            val countedQty = if (isCycleCount && cycleCountUsesMultiBatchCount) {
                                cycleCountBatchCountTotal.takeIf { cycleCountBatchCountComplete }
                            } else auditCountedQuantityString.trim().toIntOrNull()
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
                            val batchCountsJson = if (isCycleCount && cycleCountUsesMultiBatchCount) {
                                val snapshot = org.json.JSONArray()
                                cycleCountActiveBatches.forEach { batch ->
                                    val physicalCount = cycleCountParsedBatchCounts[batch.globalId]
                                    if (batch.globalId.isBlank() || physicalCount == null) {
                                        Toast.makeText(context, "A valid physical count is required for every active saleable batch.", Toast.LENGTH_LONG).show()
                                        return@Button
                                    }
                                    snapshot.put(org.json.JSONObject()
                                        .put("batchGlobalId", batch.globalId)
                                        .put("batchNumber", batch.batchNumber)
                                        .put("recordedQuantity", batch.stockQuantity)
                                        .put("countedQuantity", physicalCount)
                                        .put("variance", physicalCount - batch.stockQuantity))
                                }
                                if (snapshot.length() != cycleCountActiveBatches.size) {
                                    Toast.makeText(context, "The batch count list is incomplete. Recheck every batch.", Toast.LENGTH_LONG).show()
                                    return@Button
                                }
                                snapshot.toString()
                            } else null

                            viewModel.verifiablyCompleteOperationTask(
                                task = task,
                                notes = cleanNotes,
                                channel = auditActionChannel,
                                patientName = "Internal Stock Audit",
                                countedQuantity = countedQty,
                                verificationBatchId = lowStockTargetBatch?.id.takeIf { isLowStockVerification },
                                verificationBatchGlobalId = lowStockTargetBatch?.globalId.takeIf { isLowStockVerification },
                                verificationBatchCountsJson = batchCountsJson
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
                    (((isExpiryTask && expiryItem != null) || (isCycleCount && cycleCountItem != null && (cycleCountTargetBatch?.stockQuantity != null || cycleCountItem.stockQuantity != null) && (if (cycleCountUsesMultiBatchCount) cycleCountBatchCountComplete else auditCountedQuantityString.trim().toIntOrNull() != null)) || (isInventoryTask && !isLowStockVerification && !isCycleCount)) && (isCycleCount || auditCountedQuantityString.trim().toIntOrNull() != null) && complianceNotes.trim().length >= 5 && !cycleCountNeedsBatchSpecificTask && !lowStockNeedsBatchSpecificTask && !expiryNeedsBatchSpecificTask) ||
                    (isQuarantineTask && task.inventoryItemId != null && task.inventoryItemId > 0 && complianceNotes.trim().length >= 5) ||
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
                    isCycleCount -> "Confirm count"
                    isLowStockVerification -> "Verify stock"
                    isExpiryTask -> "Complete audit"
                    isInventoryTask -> "Complete task"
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
    val isInventoryVerification = task.isInventoryWorkflowTask && task.taskType != "QUARANTINE_ACTION"
    val counted = task.verifiedCountedQuantity
    val original = task.verifiedSystemQuantity
    val variance = task.verifiedStockVariance
    val verifiedBatchCounts = remember(task.id, task.verifiedBatchCountsJson) {
        runCatching {
            val rows = org.json.JSONArray(task.verifiedBatchCountsJson.orEmpty())
            (0 until rows.length()).map { index ->
                val row = rows.getJSONObject(index)
                listOf(
                    row.optString("batchNumber", "Unnamed batch"),
                    row.optInt("recordedQuantity").toString(),
                    row.optInt("countedQuantity").toString(),
                    row.optInt("variance").toString()
                )
            }
        }.getOrDefault(emptyList())
    }
    val defaultApprovalNote = remember(task.id, counted, original, variance) {
        if (isInventoryVerification && counted != null) {
            "Physical count of $counted units reviewed against the original record of ${original ?: "unavailable"} units. Reconciliation reviewed and approved."
        } else {
            "Verification records reviewed and approved."
        }
    }
    var approvalNotes by remember(task.id) { mutableStateOf(defaultApprovalNote) }
    var isEditingNote by remember { mutableStateOf(false) }
    var selectedRejectionReason by remember { mutableStateOf<String?>(null) }
    var rejectionExplanation by remember { mutableStateOf("") }
    var showReject by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp).padding(horizontal = 12.dp),
            shape = RoundedCornerShape(16.dp),
            color = CarefluxTheme.colors.surface,
            tonalElevation = 0.dp
        ) {
            Column {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 17.dp),
                    verticalArrangement = Arrangement.spacedBy(15.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            modifier = Modifier.size(44.dp).clip(CircleShape)
                                .background(CarefluxTheme.colors.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = CarefluxTheme.colors.primary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (showReject) "Return for correction" else "Manager sign-off",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = CarefluxTheme.colors.onSurface
                            )
                            Text(
                                text = if (showReject) "Provide a reason for returning this task" else "Review the verification before approving",
                                fontSize = 12.sp,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (showReject) "TASK TO RETURN" else "TASK TO APPROVE",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                        Text(
                            text = task.title,
                            fontSize = 15.sp,
                            lineHeight = 21.sp,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            text = task.description.substringAfter(" | instructions: ", task.description).take(140),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (isInventoryVerification && verifiedBatchCounts.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.45f))
                                .padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Text(
                                "VERIFIED BATCH BREAKDOWN",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                            verifiedBatchCounts.forEach { row ->
                                val rowVariance = row[3].toIntOrNull() ?: 0
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(row[0], fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CarefluxTheme.colors.onSurface)
                                        Text("Recorded ${row[1]} · Counted ${row[2]}", fontSize = 10.sp, color = CarefluxTheme.colors.onSurfaceVariant)
                                    }
                                    Text(
                                        if (rowVariance > 0) "+${row[3]}" else row[3],
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (rowVariance == 0) TealPrimary else CarefluxTheme.colors.error
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)

                    if (showReject) {
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text("REASON FOR REJECTION", fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                color = CarefluxTheme.colors.onSurfaceVariant)
                            val rejectionReasons = listOf("Count requires rechecking", "Batch discrepancy", "Insufficient evidence", "Other")
                            rejectionReasons.chunked(2).forEach { reasonRow ->
                                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
                                    reasonRow.forEach { reason ->
                                        FilterChip(
                                            selected = selectedRejectionReason == reason,
                                            onClick = { selectedRejectionReason = reason },
                                            label = { Text(reason, fontSize = 11.sp, maxLines = 1) },
                                            modifier = Modifier.weight(1f).heightIn(min = 36.dp)
                                        )
                                    }
                                    if (reasonRow.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                            OutlinedTextField(
                                value = rejectionExplanation,
                                onValueChange = { rejectionExplanation = it },
                                placeholder = { Text("Optional: explain what needs correction…", fontSize = 12.sp) },
                                minLines = 2,
                                maxLines = 3,
                                modifier = Modifier.fillMaxWidth().testTag("manager_rejection_reason_input")
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "REVIEW NOTE",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                            if (isEditingNote) {
                                OutlinedTextField(
                                    value = approvalNotes,
                                    onValueChange = { approvalNotes = it },
                                    minLines = 2,
                                    maxLines = 4,
                                    modifier = Modifier.fillMaxWidth().testTag("manager_approval_notes_input")
                                )
                            } else {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = CarefluxTheme.colors.surface,
                                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
                                ) {
                                    Text(
                                        text = approvalNotes,
                                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                        color = CarefluxTheme.colors.onSurface
                                    )
                                }
                            }
                            Text(
                                text = if (isEditingNote) "Done" else "Edit note",
                                modifier = Modifier.align(Alignment.End).clickable { isEditingNote = !isEditingNote }.padding(vertical = 2.dp),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CarefluxTheme.colors.primary
                            )
                        }
                        Text(
                            text = "Your decision will be recorded in the task audit trail.",
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                }

                HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showReject) {
                        ManagerDecisionButton(
                            text = "Back",
                            modifier = Modifier.weight(1f),
                            container = CarefluxTheme.colors.surfaceVariant,
                            content = CarefluxTheme.colors.onSurface,
                            enabled = !isSaving
                        ) {
                            showReject = false
                            selectedRejectionReason = null
                            rejectionExplanation = ""
                        }
                        ManagerDecisionButton(
                            text = if (isSaving) "Returning…" else "Confirm rejection",
                            modifier = Modifier.weight(1.4f),
                            container = CarefluxTheme.colors.error,
                            content = CarefluxTheme.colors.onError,
                            enabled = !isSaving && selectedRejectionReason != null
                        ) {
                            isSaving = true
                            val completeReason = buildString {
                                append(selectedRejectionReason.orEmpty())
                                if (rejectionExplanation.isNotBlank()) append(": ${rejectionExplanation.trim()}")
                            }
                            viewModel.rejectOperationTaskApproval(task, completeReason) { success, msg ->
                                isSaving = false
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                if (success) onDismiss()
                            }
                        }
                    } else {
                        ManagerDecisionButton(
                            text = "Reject",
                            modifier = Modifier.weight(1f),
                            container = CarefluxTheme.colors.errorContainer,
                            content = CarefluxTheme.colors.error,
                            enabled = !isSaving
                        ) { showReject = true }
                        ManagerDecisionButton(
                            text = "Cancel",
                            modifier = Modifier.weight(1f),
                            container = CarefluxTheme.colors.surfaceVariant,
                            content = CarefluxTheme.colors.onSurfaceVariant,
                            enabled = !isSaving
                        ) { onDismiss() }
                        ManagerDecisionButton(
                            text = if (isSaving) "Saving…" else "Approve",
                            modifier = Modifier.weight(1f),
                            container = CarefluxTheme.colors.primary,
                            content = CarefluxTheme.colors.onPrimary,
                            enabled = !isSaving && (!isInventoryVerification || counted != null)
                        ) {
                            isSaving = true
                            viewModel.approveOperationTask(task, approvalNotes.trim()) { success, msg ->
                                isSaving = false
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                if (success) onDismiss()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManagerDecisionButton(
    text: String,
    modifier: Modifier = Modifier,
    container: Color,
    content: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier.heightIn(min = 46.dp).clip(RoundedCornerShape(10.dp))
            .background(if (enabled) container else container.copy(alpha = 0.45f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            color = if (enabled) content else content.copy(alpha = 0.55f))
    }
}


/**
 * Shared compact shell for task actions. Domain-specific fields and validation
 * stay in each action; only the visual frame and footer layout are shared.
 */
@Composable
private fun OperationsTaskActionDialog(
    title: String,
    subtitle: String,
    taskTitle: String,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
    actions: @Composable RowScope.() -> Unit
) {
    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp).padding(horizontal = 16.dp),
            shape = RoundedCornerShape(16.dp),
            color = CarefluxTheme.colors.surface,
            tonalElevation = 0.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 19.dp, end = 12.dp, top = 15.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            "TASK ACTION",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                            color = CarefluxTheme.colors.primary
                        )
                        Text(
                            title,
                            fontSize = 19.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            subtitle,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        enabled = !isSaving,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(CarefluxTheme.colors.surfaceVariant)
                            .testTag("task_action_dialog_close")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close",
                            tint = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 19.dp, vertical = 2.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.42f)
                ) {
                    Text(
                        taskTitle,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CarefluxTheme.colors.onSurface,
                        softWrap = true
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 19.dp, vertical = 15.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content
                )
                HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions
                )
            }
        }
    }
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

    OperationsTaskActionDialog(
        title = "Return for correction",
        subtitle = "Explain what must be fixed before approval.",
        taskTitle = task.title,
        isSaving = isSaving,
        onDismiss = onDismiss,
        content = {
            Text(
                text = "REQUIRED CORRECTION",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = CarefluxTheme.colors.onSurfaceVariant
            )
            OutlinedTextField(
                value = rejectionReason,
                onValueChange = { rejectionReason = it },
                placeholder = { Text("Describe the discrepancy or missing evidence…") },
                minLines = 3,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth().testTag("input_rejection_reason")
            )
        },
        actions = {
            OutlinedButton(
                onClick = onDismiss,
                enabled = !isSaving,
                modifier = Modifier.weight(1f).heightIn(min = 46.dp)
            ) { Text("Cancel") }
            Button(
                onClick = {
                    val cleanReason = rejectionReason.trim()
                    if (cleanReason.length < 8) {
                        Toast.makeText(context, "Describe the correction required in at least 8 characters.", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    isSaving = true
                    viewModel.rejectOperationTaskApproval(task, cleanReason) { success, msg ->
                        isSaving = false
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        if (success) onDismiss()
                    }
                },
                enabled = !isSaving && rejectionReason.trim().length >= 8,
                colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.error),
                modifier = Modifier.weight(1.35f).heightIn(min = 46.dp).testTag("btn_confirm_reject")
            ) {
                if (isSaving) CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                else Text("Return task", color = Color.White, fontWeight = FontWeight.SemiBold)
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

    OperationsTaskActionDialog(
        title = "Reassign task",
        subtitle = "Choose the colleague responsible for the next step.",
        taskTitle = task.title,
        isSaving = isSaving,
        onDismiss = onDismiss,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("CURRENT ASSIGNEE", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = CarefluxTheme.colors.onSurfaceVariant)
                Text(
                    task.assignedToName ?: "Unassigned",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurface
                )
            }
            if (staffOptions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("SELECT COLLEAGUE", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = CarefluxTheme.colors.onSurfaceVariant)
                    staffOptions.forEach { (name, uid, role) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(9.dp))
                                .background(
                                    if (selectedName == name && customName.isBlank()) CarefluxTheme.colors.primaryContainer
                                    else CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.35f)
                                )
                                .clickable {
                                    selectedName = name
                                    selectedUid = uid
                                    customName = ""
                                }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            RadioButton(
                                selected = selectedName == name && customName.isBlank(),
                                onClick = {
                                    selectedName = name
                                    selectedUid = uid
                                    customName = ""
                                }
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = CarefluxTheme.colors.onSurface)
                                Text(role, fontSize = 10.sp, color = CarefluxTheme.colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("OR ENTER A COLLEAGUE", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = CarefluxTheme.colors.onSurfaceVariant)
                OutlinedTextField(
                    value = customName,
                    onValueChange = {
                        customName = it
                        if (it.isNotBlank()) {
                            selectedName = it.trim()
                            selectedUid = ""
                        }
                    },
                    placeholder = { Text("Colleague name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("input_reassign_name")
                )
            }
        },
        actions = {
            OutlinedButton(
                onClick = onDismiss,
                enabled = !isSaving,
                modifier = Modifier.weight(1f).heightIn(min = 46.dp)
            ) { Text("Cancel") }
            Button(
                onClick = {
                    val finalName = if (customName.isNotBlank()) customName.trim() else selectedName
                    if (finalName.isBlank()) {
                        Toast.makeText(context, "Please select or enter an assignee name.", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    isSaving = true
                    viewModel.reassignOperationTask(task, finalName, selectedUid) { success, message ->
                        isSaving = false
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        if (success) onDismiss()
                    }
                },
                enabled = !isSaving && (customName.isNotBlank() || selectedName.isNotBlank()),
                modifier = Modifier.weight(1.35f).heightIn(min = 46.dp).testTag("btn_confirm_reassign")
            ) {
                if (isSaving) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text("Reassign task", fontWeight = FontWeight.SemiBold)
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
    val safetyCheckFailed = !doorSealChecked || !powerChecked
    val coldChainNotesRequired = notesRequiredForExcursion || safetyCheckFailed
    val canCompleteTask = !coldChainNotesRequired || notesText.trim().length >= 5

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
                    label = { Text(if (coldChainNotesRequired) "Quality Control Notes (Required)" else "Quality Control Notes (Optional)", fontSize = 11.sp) },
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
                    if (coldChainNotesRequired && notesText.trim().length < 5) {
                        Toast.makeText(context, "Add at least 5 characters explaining the temperature excursion or safety issue.", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    isSubmitting = true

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
                                if (success) {
                                    onTempLogged(tempVal, selectedUnit)
                                    onDismiss()
                                }
                            }
                        )
                    } else {
                        onTempLogged(tempVal, selectedUnit)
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
