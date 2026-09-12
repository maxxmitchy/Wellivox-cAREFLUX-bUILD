package com.example.ui.procurement

import android.widget.Toast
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Inventory
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.PurchaseOrder
import com.example.data.PurchaseOrderLine
import com.example.data.PurchaseReceiptRecord
import com.example.ui.PharmacyViewModel
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.components.surfaces.CarefluxCard
import com.example.ui.theme.CarefluxTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Detailed view for an individual Purchase Order with line items, status progression, and goods receiving.
 */
@Composable
fun PurchaseOrderDetailSheet(
    po: PurchaseOrder,
    viewModel: PharmacyViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val livePo by viewModel.getPurchaseOrderFlow(po.id).collectAsStateWithLifecycle(initialValue = po)
    val currentPo = livePo ?: po
    val poLines by viewModel.getPurchaseOrderLinesFlow(currentPo.id).collectAsStateWithLifecycle(initialValue = emptyList())
    val receiptHistory by viewModel.getPurchaseReceiptsForPo(currentPo.id).collectAsStateWithLifecycle(initialValue = emptyList())

    // Dialog states
    var showSubmitConfirm by remember { mutableStateOf(false) }
    var showApproveConfirm by remember { mutableStateOf(false) }
    var showDispatchConfirm by remember { mutableStateOf(false) }
    var showCloseConfirm by remember { mutableStateOf(false) }
    var showCancelDialog by remember { mutableStateOf(false) }
    var cancelReason by remember { mutableStateOf("") }
    var cancelError by remember { mutableStateOf<String?>(null) }
    var lineForGoodsReceipt by remember { mutableStateOf<PurchaseOrderLine?>(null) }
    var isOperating by remember { mutableStateOf(false) }

    val displayStatus = PurchaseOrderStatusPresentation.toDisplayLabel(currentPo.status)
    val statusContainer = PurchaseOrderStatusPresentation.getContainerColor(currentPo.status)
    val statusContent = PurchaseOrderStatusPresentation.getContentColor(currentPo.status)

    val dateFormatted = remember(currentPo.orderDate) {
        if (currentPo.orderDate > 0) {
            SimpleDateFormat("MMM dd, yyyy • hh:mm a", Locale.getDefault()).format(Date(currentPo.orderDate))
        } else "Not specified"
    }

    val expectedDeliveryFormatted = remember(currentPo.expectedDeliveryDate) {
        if (currentPo.expectedDeliveryDate > 0) {
            SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(currentPo.expectedDeliveryDate))
        } else "Not specified"
    }

    val outboxRecords by viewModel.outboxRecords.collectAsStateWithLifecycle()
    val syncState = ProcurementSyncPresentation.resolvePoSyncState(currentPo.poGlobalId, currentPo.clientTransactionId, outboxRecords)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .testTag("po_detail_sheet_${currentPo.id}")
    ) {
        // Top Navigation Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget, minWidth = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("po_detail_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to Purchase Orders",
                    tint = CarefluxTheme.colors.onSurface
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = currentPo.poNumber.ifBlank { "PO #${currentPo.id}" },
                    style = CarefluxTheme.typography.screenTitle,
                    fontWeight = FontWeight.Bold,
                    color = CarefluxTheme.colors.onSurface
                )
                Text(
                    text = currentPo.supplierNameSnapshot,
                    style = CarefluxTheme.typography.bodySmall,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }

            // Status Badge
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (syncState != ProcurementEntitySyncState.SYNCED) {
                    val syncBg = ProcurementSyncPresentation.getContainerColor(syncState)
                    val syncFg = ProcurementSyncPresentation.getContentColor(syncState)
                    Box(
                        modifier = Modifier
                            .clip(CarefluxTheme.shapes.badge)
                            .background(syncBg)
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                            .semantics {
                                contentDescription = "Sync: ${syncState.label}"
                                liveRegion = LiveRegionMode.Polite
                            }
                            .testTag("po_detail_sync_badge")
                    ) {
                        Text(
                            text = syncState.label,
                            style = CarefluxTheme.typography.caption.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            ),
                            color = syncFg
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(CarefluxTheme.shapes.badge)
                        .background(statusContainer)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .semantics {
                            contentDescription = "Status: $displayStatus"
                            liveRegion = LiveRegionMode.Polite
                        }
                        .testTag("po_detail_status_badge")
                ) {
                    Text(
                        text = displayStatus,
                        style = CarefluxTheme.typography.caption.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        ),
                        color = statusContent
                    )
                }
            }
        }

        // Action Toolbar according to allowed transitions
        val canSubmit = currentPo.status != PurchaseOrder.STATUS_SUBMITTED && currentPo.canTransitionTo(PurchaseOrder.STATUS_SUBMITTED)
        val canApprove = currentPo.status != PurchaseOrder.STATUS_APPROVED && currentPo.canTransitionTo(PurchaseOrder.STATUS_APPROVED)
        val canOrder = currentPo.status != PurchaseOrder.STATUS_ORDERED && currentPo.canTransitionTo(PurchaseOrder.STATUS_ORDERED)
        val canClose = currentPo.status != PurchaseOrder.STATUS_CLOSED && currentPo.canTransitionTo(PurchaseOrder.STATUS_CLOSED)
        val canCancel = currentPo.status != PurchaseOrder.STATUS_CANCELLED && currentPo.status != PurchaseOrder.STATUS_CLOSED && currentPo.canTransitionTo(PurchaseOrder.STATUS_CANCELLED)

        if (canSubmit || canApprove || canOrder || canClose || canCancel) {
            Surface(
                color = CarefluxTheme.colors.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(8.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (canSubmit) {
                        CarefluxButton(
                            text = "Submit PO",
                            onClick = { showSubmitConfirm = true },
                            isLoading = isOperating,
                            icon = Icons.Default.Send,
                            testTag = "submit_po_button"
                        )
                    }

                    if (canApprove) {
                        CarefluxButton(
                            text = "Approve PO",
                            onClick = { showApproveConfirm = true },
                            isLoading = isOperating,
                            icon = Icons.Default.CheckCircle,
                            testTag = "approve_po_button"
                        )
                    }

                    if (canOrder) {
                        CarefluxButton(
                            text = "Dispatch / Order",
                            onClick = { showDispatchConfirm = true },
                            isLoading = isOperating,
                            icon = Icons.Default.Send,
                            testTag = "dispatch_po_button"
                        )
                    }

                    if (canClose) {
                        CarefluxButton(
                            text = "Close PO",
                            onClick = { showCloseConfirm = true },
                            isLoading = isOperating,
                            icon = Icons.Default.CheckCircle,
                            testTag = "close_po_button"
                        )
                    }

                    if (canCancel) {
                        CarefluxSecondaryButton(
                            text = "Cancel PO",
                            onClick = {
                                cancelError = null
                                showCancelDialog = true
                            },
                            icon = Icons.Default.Cancel,
                            testTag = "cancel_po_button"
                        )
                    }
                }
            }
        }

        // Detail Content & Line Items
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 12.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Overview Card
            item {
                CarefluxCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Order Summary",
                            style = CarefluxTheme.typography.subheading,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurface
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Created", style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text(dateFormatted, style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurface)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Expected Delivery", style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text(expectedDeliveryFormatted, style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurface)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Total Order Value", style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text(
                                if (currentPo.totalCost > 0.0) "₦%,.2f".format(Locale.getDefault(), currentPo.totalCost) else "₦0.00",
                                style = CarefluxTheme.typography.body.copy(fontWeight = FontWeight.Bold),
                                color = CarefluxTheme.colors.primary
                            )
                        }

                        if (currentPo.notes.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text("Notes:", style = CarefluxTheme.typography.caption, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text(currentPo.notes, style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurface)
                        }
                    }
                }
            }

            // Line Items Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Ordered Items (${poLines.size})",
                        style = CarefluxTheme.typography.headline,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onSurface
                    )

                    val canReceiveAny = currentPo.status == PurchaseOrder.STATUS_ORDERED || currentPo.status == PurchaseOrder.STATUS_PARTIALLY_RECEIVED
                    if (canReceiveAny) {
                        Text(
                            text = "Tap an item to record intake",
                            style = CarefluxTheme.typography.caption,
                            color = CarefluxTheme.colors.primary
                        )
                    }
                }
            }

            // Line Items List
            if (poLines.isEmpty()) {
                item {
                    CarefluxCard(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No line items found for this order.",
                                style = CarefluxTheme.typography.bodySmall,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(poLines, key = { it.id }) { line ->
                    PurchaseOrderLineCard(
                        line = line,
                        poStatus = currentPo.status,
                        onReceiveClick = { lineForGoodsReceipt = line }
                    )
                }
            }

            // Goods Receipt History
            if (receiptHistory.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Receipt History (${receiptHistory.size})",
                        style = CarefluxTheme.typography.headline,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onSurface
                    )
                }
                items(receiptHistory, key = { it.id }) { receipt ->
                    PurchaseReceiptHistoryCard(receipt = receipt)
                }
            }
        }
    }

    // Submit Confirmation Dialog
    if (showSubmitConfirm) {
        AlertDialog(
            onDismissRequest = { showSubmitConfirm = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text("Submit Purchase Order") },
            text = { Text("Submit order ${currentPo.poNumber} for vendor '${currentPo.supplierNameSnapshot}' for management approval?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSubmitConfirm = false
                        isOperating = true
                        viewModel.submitPurchaseOrder(currentPo.id) { success, message ->
                            isOperating = false
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.testTag("confirm_submit_po_button")
                ) {
                    Text("Submit", fontWeight = FontWeight.Bold, color = CarefluxTheme.colors.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSubmitConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Approve Confirmation Dialog
    if (showApproveConfirm) {
        AlertDialog(
            onDismissRequest = { showApproveConfirm = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text("Approve Purchase Order") },
            text = { Text("Approve order ${currentPo.poNumber} for vendor '${currentPo.supplierNameSnapshot}'? Once approved, it can be dispatched.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showApproveConfirm = false
                        isOperating = true
                        viewModel.approvePurchaseOrder(currentPo.id) { success, message ->
                            isOperating = false
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.testTag("confirm_approve_po_button")
                ) {
                    Text("Approve", fontWeight = FontWeight.Bold, color = CarefluxTheme.colors.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showApproveConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Dispatch Confirmation Dialog
    if (showDispatchConfirm) {
        AlertDialog(
            onDismissRequest = { showDispatchConfirm = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text("Dispatch Order to Vendor") },
            text = { Text("Mark order ${currentPo.poNumber} as dispatched to '${currentPo.supplierNameSnapshot}'? The pharmacy can begin logging goods receipts against it.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDispatchConfirm = false
                        isOperating = true
                        viewModel.orderPurchaseOrder(currentPo.id) { success, message ->
                            isOperating = false
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.testTag("confirm_dispatch_po_button")
                ) {
                    Text("Dispatch", fontWeight = FontWeight.Bold, color = CarefluxTheme.colors.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDispatchConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Close Confirmation Dialog
    if (showCloseConfirm) {
        AlertDialog(
            onDismissRequest = { showCloseConfirm = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text("Close Purchase Order") },
            text = { Text("Close order ${currentPo.poNumber}? Closing finalizes the order and prevents further goods receipts.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCloseConfirm = false
                        isOperating = true
                        viewModel.closePurchaseOrder(currentPo.id) { success, message ->
                            isOperating = false
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.testTag("confirm_close_po_button")
                ) {
                    Text("Close Order", fontWeight = FontWeight.Bold, color = CarefluxTheme.colors.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCloseConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Cancel Dialog with Reason
    if (showCancelDialog) {
        AlertDialog(
            onDismissRequest = {
                showCancelDialog = false
                cancelError = null
            },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text("Cancel Purchase Order") },
            text = {
                Column {
                    Text("Are you sure you want to cancel ${currentPo.poNumber}?")
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = cancelReason,
                        onValueChange = {
                            cancelReason = it
                            if (it.isNotBlank()) cancelError = null
                        },
                        label = { Text("Reason for Cancellation *") },
                        placeholder = { Text("e.g. Vendor out of stock") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("po_cancel_reason_input")
                    )
                    if (cancelError != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = cancelError ?: "",
                            style = CarefluxTheme.typography.caption,
                            color = CarefluxTheme.colors.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (cancelReason.trim().isBlank()) {
                            cancelError = "A cancellation reason is required."
                            return@TextButton
                        }
                        showCancelDialog = false
                        isOperating = true
                        viewModel.cancelPurchaseOrder(currentPo.id, cancelReason.trim()) { success, message ->
                            isOperating = false
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.testTag("confirm_cancel_po_button")
                ) {
                    Text("Cancel Order", fontWeight = FontWeight.Bold, color = CarefluxTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showCancelDialog = false
                    cancelError = null
                }) {
                    Text("Back")
                }
            }
        )
    }

    // Goods Receipt Dialog for a specific line item
    lineForGoodsReceipt?.let { line ->
        GoodsReceiptDialog(
            po = currentPo,
            line = line,
            onDismiss = { lineForGoodsReceipt = null },
            onReceiveGoods = { qty, batchNum, expiryDate, unitCost, invoiceNum ->
                viewModel.receiveGoodsReceipt(
                    poId = currentPo.id,
                    poLineId = line.id,
                    quantityReceived = qty,
                    batchNumber = batchNum,
                    expiryDate = expiryDate,
                    unitCost = unitCost,
                    supplierInvoiceNumber = invoiceNum
                ) { success, message ->
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    if (success) {
                        lineForGoodsReceipt = null
                    }
                }
            }
        )
    }
}

/**
 * Line item card showing ordered quantity, received quantity, and receive action.
 */
@Composable
fun PurchaseOrderLineCard(
    line: PurchaseOrderLine,
    poStatus: String,
    onReceiveClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val canReceive = (poStatus == PurchaseOrder.STATUS_ORDERED || poStatus == PurchaseOrder.STATUS_PARTIALLY_RECEIVED) &&
        line.quantityReceived < line.quantityOrdered

    val isFullyReceived = line.quantityReceived >= line.quantityOrdered

    CarefluxCard(
        onClick = if (canReceive) onReceiveClick else null,
        modifier = modifier
            .fillMaxWidth()
            .testTag("po_line_card_${line.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = line.productNameSnapshot,
                        style = CarefluxTheme.typography.subheading,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onSurface
                    )
                    if (line.dosageSnapshot.isNotBlank()) {
                        Text(
                            text = line.dosageSnapshot,
                            style = CarefluxTheme.typography.caption,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                }

                // Progress Badge
                val badgeContainer = if (isFullyReceived) CarefluxTheme.colors.syncSyncedContainer else CarefluxTheme.colors.secondaryContainer
                val badgeContent = if (isFullyReceived) CarefluxTheme.colors.syncSynced else CarefluxTheme.colors.onSecondaryContainer
                Box(
                    modifier = Modifier
                        .clip(CarefluxTheme.shapes.badge)
                        .background(badgeContainer)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (isFullyReceived) "${line.quantityReceived} / ${line.quantityOrdered} Fulfilled" else "${line.quantityReceived} / ${line.quantityOrdered} Recv",
                        style = CarefluxTheme.typography.caption.copy(fontWeight = FontWeight.Bold),
                        color = badgeContent
                    )
                }
            }

            val outstanding = (line.quantityOrdered - line.quantityReceived).coerceAtLeast(0)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Ordered: ${line.quantityOrdered}  •  Received: ${line.quantityReceived}  •  Outstanding: $outstanding",
                style = CarefluxTheme.typography.caption,
                color = CarefluxTheme.colors.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Unit Cost: ₦%,.2f".format(Locale.getDefault(), line.unitCost),
                    style = CarefluxTheme.typography.bodySmall,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )

                Text(
                    text = "Total: ₦%,.2f".format(Locale.getDefault(), line.totalCost),
                    style = CarefluxTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                    color = CarefluxTheme.colors.onSurface
                )
            }

            if (canReceive) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    CarefluxButton(
                        text = "Receive Goods",
                        onClick = onReceiveClick,
                        icon = Icons.Default.Inventory,
                        testTag = "receive_line_button_${line.id}"
                    )
                }
            }
        }
    }
}

/**
 * Dialog for capturing goods receipt transaction against an authoritative PO Line.
 */
@Composable
fun GoodsReceiptDialog(
    po: PurchaseOrder,
    line: PurchaseOrderLine,
    onDismiss: () -> Unit,
    onReceiveGoods: (quantity: Int, batchNumber: String, expiryDate: Long, unitCost: Double, invoiceNumber: String) -> Unit
) {
    val remainingToReceive = (line.quantityOrdered - line.quantityReceived).coerceAtLeast(1)
    var quantityText by remember { mutableStateOf(remainingToReceive.toString()) }
    var batchNumber by remember { mutableStateOf("") }
    var expiryDaysAheadText by remember { mutableStateOf("365") } // Default 1 year ahead
    var unitCostText by remember { mutableStateOf(line.unitCost.toString()) }
    var invoiceNumber by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = {
            Text(
                text = "Receive Goods Intake",
                style = CarefluxTheme.typography.headline,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "${line.productNameSnapshot} (${line.dosageSnapshot})",
                    style = CarefluxTheme.typography.subheading,
                    fontWeight = FontWeight.SemiBold,
                    color = CarefluxTheme.colors.primary
                )

                Text(
                    text = "Remaining to receive: $remainingToReceive units",
                    style = CarefluxTheme.typography.caption,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )

                OutlinedTextField(
                    value = quantityText,
                    onValueChange = { quantityText = it },
                    label = { Text("Quantity Received *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("goods_receipt_qty_input")
                )

                OutlinedTextField(
                    value = batchNumber,
                    onValueChange = { batchNumber = it },
                    label = { Text("Batch / Lot Number *") },
                    placeholder = { Text("e.g. BATCH-2026-08") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("goods_receipt_batch_input")
                )

                OutlinedTextField(
                    value = expiryDaysAheadText,
                    onValueChange = { expiryDaysAheadText = it },
                    label = { Text("Shelf Life in Days (from today) *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("goods_receipt_expiry_days_input")
                )

                OutlinedTextField(
                    value = unitCostText,
                    onValueChange = { unitCostText = it },
                    label = { Text("Unit Cost (₦) *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("goods_receipt_cost_input")
                )

                OutlinedTextField(
                    value = invoiceNumber,
                    onValueChange = { invoiceNumber = it },
                    label = { Text("Supplier Invoice / Waybill No.") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("goods_receipt_invoice_input")
                )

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
                    val qty = quantityText.toIntOrNull()
                    val days = expiryDaysAheadText.toLongOrNull()
                    val cost = unitCostText.toDoubleOrNull()

                    when {
                        qty == null || qty <= 0 -> {
                            validationError = "Please enter a valid positive quantity."
                        }
                        qty > remainingToReceive -> {
                            validationError = "Received quantity cannot exceed outstanding quantity ($remainingToReceive)."
                        }
                        batchNumber.trim().isBlank() -> {
                            validationError = "A batch/lot number is required."
                        }
                        days == null || days <= 0 -> {
                            validationError = "Shelf life days must be a positive number."
                        }
                        cost == null || cost <= 0.0 -> {
                            validationError = "Unit cost must be greater than zero."
                        }
                        else -> {
                            validationError = null
                            val expiryMillis = System.currentTimeMillis() + (days * 24L * 60L * 60L * 1000L)
                            onReceiveGoods(qty, batchNumber.trim(), expiryMillis, cost, invoiceNumber.trim())
                        }
                    }
                },
                modifier = Modifier.testTag("confirm_receive_goods_button")
            ) {
                Text("Confirm Intake", fontWeight = FontWeight.Bold, color = CarefluxTheme.colors.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

/**
 * Card displaying a single completed purchase receipt record.
 */
@Composable
fun PurchaseReceiptHistoryCard(
    receipt: PurchaseReceiptRecord,
    modifier: Modifier = Modifier
) {
    val dateFormat = remember { SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault()) }
    val expiryFormat = remember { SimpleDateFormat("MMM yyyy", Locale.getDefault()) }

    CarefluxCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("receipt_history_card_${receipt.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Batch: ${receipt.batchNumber}",
                    style = CarefluxTheme.typography.subheading,
                    fontWeight = FontWeight.Bold,
                    color = CarefluxTheme.colors.onSurface
                )
                Box(
                    modifier = Modifier
                        .clip(CarefluxTheme.shapes.badge)
                        .background(CarefluxTheme.colors.syncSyncedContainer)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "+${receipt.quantityReceived} units",
                        style = CarefluxTheme.typography.caption,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.syncSynced
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Received: ${dateFormat.format(Date(receipt.receivedAt))}",
                    style = CarefluxTheme.typography.caption,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                Text(
                    text = "Exp: ${expiryFormat.format(Date(receipt.expiryDate))}",
                    style = CarefluxTheme.typography.caption,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Cost: $${String.format(Locale.US, "%.2f", receipt.unitCost)} / unit",
                    style = CarefluxTheme.typography.caption,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                if (receipt.supplierInvoiceNumber.isNotBlank()) {
                    Text(
                        text = "Inv #${receipt.supplierInvoiceNumber}",
                        style = CarefluxTheme.typography.caption,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }
        }
    }
}
