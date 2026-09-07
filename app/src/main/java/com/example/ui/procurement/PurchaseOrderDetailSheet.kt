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
    val poLines by viewModel.getPurchaseOrderLinesFlow(po.id).collectAsStateWithLifecycle(initialValue = emptyList())

    // Dialog states
    var showApproveConfirm by remember { mutableStateOf(false) }
    var showDispatchConfirm by remember { mutableStateOf(false) }
    var showCancelDialog by remember { mutableStateOf(false) }
    var cancelReason by remember { mutableStateOf("") }
    var lineForGoodsReceipt by remember { mutableStateOf<PurchaseOrderLine?>(null) }
    var isOperating by remember { mutableStateOf(false) }

    val displayStatus = PurchaseOrderStatusPresentation.toDisplayLabel(po.status)
    val statusContainer = PurchaseOrderStatusPresentation.getContainerColor(po.status)
    val statusContent = PurchaseOrderStatusPresentation.getContentColor(po.status)

    val dateFormatted = remember(po.orderDate) {
        if (po.orderDate > 0) {
            SimpleDateFormat("MMM dd, yyyy • hh:mm a", Locale.getDefault()).format(Date(po.orderDate))
        } else "Not specified"
    }

    val expectedDeliveryFormatted = remember(po.expectedDeliveryDate) {
        if (po.expectedDeliveryDate > 0) {
            SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(po.expectedDeliveryDate))
        } else "Not specified"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .testTag("po_detail_sheet_${po.id}")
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
                    text = po.poNumber.ifBlank { "PO #${po.id}" },
                    style = CarefluxTheme.typography.screenTitle,
                    fontWeight = FontWeight.Bold,
                    color = CarefluxTheme.colors.onSurface
                )
                Text(
                    text = po.supplierNameSnapshot,
                    style = CarefluxTheme.typography.bodySmall,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }

            // Status Badge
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

        // Action Toolbar according to allowed transitions
        val canApprove = po.status != PurchaseOrder.STATUS_APPROVED && po.canTransitionTo(PurchaseOrder.STATUS_APPROVED)
        val canOrder = po.status != PurchaseOrder.STATUS_ORDERED && po.canTransitionTo(PurchaseOrder.STATUS_ORDERED)
        val canCancel = po.status != PurchaseOrder.STATUS_CANCELLED && po.status != PurchaseOrder.STATUS_CLOSED && po.canTransitionTo(PurchaseOrder.STATUS_CANCELLED)

        if (canApprove || canOrder || canCancel) {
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

                    if (canCancel) {
                        CarefluxSecondaryButton(
                            text = "Cancel PO",
                            onClick = { showCancelDialog = true },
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
                                if (po.totalCost > 0.0) "₦%,.2f".format(Locale.getDefault(), po.totalCost) else "₦0.00",
                                style = CarefluxTheme.typography.body.copy(fontWeight = FontWeight.Bold),
                                color = CarefluxTheme.colors.primary
                            )
                        }

                        if (po.notes.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text("Notes:", style = CarefluxTheme.typography.caption, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text(po.notes, style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurface)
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

                    val canReceiveAny = po.status == PurchaseOrder.STATUS_ORDERED || po.status == PurchaseOrder.STATUS_PARTIALLY_RECEIVED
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
                        poStatus = po.status,
                        onReceiveClick = { lineForGoodsReceipt = line }
                    )
                }
            }
        }
    }

    // Approve Confirmation Dialog
    if (showApproveConfirm) {
        AlertDialog(
            onDismissRequest = { showApproveConfirm = false },
            title = { Text("Approve Purchase Order") },
            text = { Text("Approve order ${po.poNumber} for vendor '${po.supplierNameSnapshot}'? Once approved, it can be dispatched.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showApproveConfirm = false
                        isOperating = true
                        viewModel.approvePurchaseOrder(po.id) { success, message ->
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
            title = { Text("Dispatch Order to Vendor") },
            text = { Text("Mark order ${po.poNumber} as dispatched to '${po.supplierNameSnapshot}'? The pharmacy can begin logging goods receipts against it.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDispatchConfirm = false
                        isOperating = true
                        viewModel.orderPurchaseOrder(po.id) { success, message ->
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

    // Cancel Dialog with Reason
    if (showCancelDialog) {
        AlertDialog(
            onDismissRequest = { showCancelDialog = false },
            title = { Text("Cancel Purchase Order") },
            text = {
                Column {
                    Text("Are you sure you want to cancel ${po.poNumber}?")
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = cancelReason,
                        onValueChange = { cancelReason = it },
                        label = { Text("Reason for Cancellation") },
                        placeholder = { Text("e.g. Vendor out of stock") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("po_cancel_reason_input")
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCancelDialog = false
                        isOperating = true
                        viewModel.cancelPurchaseOrder(po.id, cancelReason) { success, message ->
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
                TextButton(onClick = { showCancelDialog = false }) {
                    Text("Back")
                }
            }
        )
    }

    // Goods Receipt Dialog for a specific line item
    lineForGoodsReceipt?.let { line ->
        GoodsReceiptDialog(
            po = po,
            line = line,
            onDismiss = { lineForGoodsReceipt = null },
            onReceiveGoods = { qty, batchNum, expiryDate, unitCost, invoiceNum ->
                viewModel.receiveGoodsReceipt(
                    poId = po.id,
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
                        text = "${line.quantityReceived} / ${line.quantityOrdered} Recv",
                        style = CarefluxTheme.typography.caption.copy(fontWeight = FontWeight.Bold),
                        color = badgeContent
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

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
                        batchNumber.trim().isBlank() -> {
                            validationError = "A batch/lot number is required."
                        }
                        days == null || days <= 0 -> {
                            validationError = "Shelf life days must be a positive number."
                        }
                        cost == null || cost < 0.0 -> {
                            validationError = "Please enter a valid unit cost."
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
