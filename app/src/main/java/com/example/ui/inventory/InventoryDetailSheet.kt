package com.example.ui.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoveDown
import androidx.compose.material.icons.filled.SyncAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.data.InventoryLedgerEntry
import com.example.ui.theme.CarefluxTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dedicated Product Detail Experience.
 * Answers: "Tell me everything I need to know before I act on this stock."
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InventoryDetailSheet(
    item: InventoryItem,
    batches: List<InventoryBatch>,
    ledgerEntries: List<InventoryLedgerEntry>,
    onBack: () -> Unit,
    onAddToCart: () -> Unit,
    onReceiveStock: () -> Unit,
    onAdjustStock: () -> Unit,
    onTransferStock: () -> Unit,
    onReconcileStock: () -> Unit,
    onEditDetails: () -> Unit,
    onSetReplenishmentIntent: (String) -> Unit,
    onSetPriceReviewInterval: (Int) -> Unit,
    onSetPrescriptionStatus: (String) -> Unit,
    canEditPrescriptionStatus: Boolean = false,
    onDelete: (item: InventoryItem, reason: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val now = System.currentTimeMillis()
    val status = remember(item, batches) {
        InventoryEvaluation.evaluateItem(item, batches, now)
    }

    val itemBatches = remember(batches, item.id) {
        batches.filter { it.inventoryItemId == item.id }
    }

    val itemLedger = remember(ledgerEntries, item.id) {
        ledgerEntries.filter { it.inventoryItemId == item.id }.sortedByDescending { it.timestamp }
    }

    val sdf = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())
    val dateSdf = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())

    var showDeleteDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .testTag("inventory_detail_sheet")
    ) {
        // Top Bar Navigation
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(CarefluxTheme.spacing.minTouchTarget)
                    .testTag("detail_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to inventory list",
                    tint = CarefluxTheme.colors.onSurface
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "Product Details & Stock Actions",
                style = CarefluxTheme.typography.screenTitle,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurface
            )
        }

        HorizontalDivider(thickness = 1.dp, color = CarefluxTheme.colors.outlineVariant)

        // Main Scrollable Body
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // -------------------------------------------------------------
            // LAYER 1: Header Identity & Primary Stock Figure
            // -------------------------------------------------------------
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = item.name,
                                style = CarefluxTheme.typography.screenTitle,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurface
                            )

                            val sub = mutableListOf<String>()
                            if (item.dosage.isNotBlank()) sub.add(item.dosage)
                            if (item.unitForm.isNotBlank()) sub.add(item.unitForm)
                            if (item.brand.isNotBlank() && !item.brand.equals(item.name, ignoreCase = true)) {
                                sub.add("Brand: ${item.brand}")
                            }
                            if (sub.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = sub.joinToString(" • "),
                                    style = CarefluxTheme.typography.body,
                                    fontSize = 14.sp,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                            }
                        }

                        // Stock figure badge
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "${item.stockQuantity}",
                                style = CarefluxTheme.typography.kpiNumber,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (status.isOutOfStock) Color(0xFFC81E1E) else CarefluxTheme.colors.primary
                            )
                            Text(
                                text = "units on hand",
                                style = CarefluxTheme.typography.metadata,
                                fontSize = 12.sp,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Surface(
                                color = when {
                                    status.isOutOfStock || status.isExpired -> Color(0xFFFDE8E8)
                                    status.isLowStock || status.isExpiringSoon -> Color(0xFFFEF3C7)
                                    else -> Color(0xFFDEF7EC)
                                },
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
                            ) {
                                Text(
                                    text = status.label,
                                    color = when {
                                        status.isOutOfStock || status.isExpired -> Color(0xFF9B1C1C)
                                        status.isLowStock || status.isExpiringSoon -> Color(0xFFB45309)
                                        else -> Color(0xFF03543F)
                                    },
                                    style = CarefluxTheme.typography.metadata,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }

            // -------------------------------------------------------------
            // LAYER 2: Operational Stock Actions Bar
            // -------------------------------------------------------------
            Text(
                text = "Operational Actions",
                style = CarefluxTheme.typography.sectionTitle,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurface
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Dispense / Add to Cart
                if (item.stockQuantity > 0) {
                    Button(
                        onClick = onAddToCart,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget).testTag("action_dispense")
                    ) {
                        Icon(Icons.Default.AddShoppingCart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Dispense / Sell")
                    }
                }

                // Receive Stock
                FilledTonalButton(
                    onClick = onReceiveStock,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget).testTag("action_receive_stock")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Receive Stock")
                }

                // Adjust Stock Level
                OutlinedButton(
                    onClick = onAdjustStock,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget).testTag("action_adjust_stock")
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Adjust Stock")
                }

                // Reconcile Count
                OutlinedButton(
                    onClick = onReconcileStock,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget).testTag("action_reconcile_stock")
                ) {
                    Icon(Icons.Default.CheckCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Reconcile Count")
                }

                // Branch Transfer
                if (item.stockQuantity > 0) {
                    OutlinedButton(
                        onClick = onTransferStock,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget).testTag("action_transfer_stock")
                    ) {
                        Icon(Icons.Default.SyncAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Branch Transfer")
                    }
                }

                // Edit Metadata
                OutlinedButton(
                    onClick = onEditDetails,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget).testTag("action_edit_details")
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Edit Details")
                }

                // Delete / Decommission
                OutlinedButton(
                    onClick = { showDeleteDialog = true },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = CarefluxTheme.colors.error),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.error.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                        .testTag("action_delete_item")
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Delete Product")
                }
            }

            // -------------------------------------------------------------
            // LAYER 3: Stock Position & Thresholds
            // -------------------------------------------------------------
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Stock Position & Review Status",
                        style = CarefluxTheme.typography.sectionTitle,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Minimum Required Stock", style = CarefluxTheme.typography.body, color = CarefluxTheme.colors.onSurfaceVariant)
                        Text(
                            text = "${item.minRequiredStock} units",
                            style = CarefluxTheme.typography.body,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Stock Health Status", style = CarefluxTheme.typography.body, color = CarefluxTheme.colors.onSurfaceVariant)
                        Text(
                            text = if (item.stockQuantity <= item.minRequiredStock) "Below threshold (${item.minRequiredStock} units)" else "Above threshold",
                            style = CarefluxTheme.typography.body,
                            fontWeight = FontWeight.Medium,
                            color = if (item.stockQuantity <= item.minRequiredStock) Color(0xFFB45309) else CarefluxTheme.colors.onSurface
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(
                            "Selling-price review interval",
                            style = CarefluxTheme.typography.body,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            "How often this branch asks staff to confirm the current selling price.",
                            style = CarefluxTheme.typography.helperText,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(30, 60, 90, 120, 180, 365).forEach { days ->
                                FilterChip(
                                    selected = item.priceReviewIntervalDays == days,
                                    onClick = { onSetPriceReviewInterval(days) },
                                    label = { Text("${days}d", fontSize = 10.sp) },
                                    modifier = Modifier.testTag("price_review_interval_${days}")
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(
                            "Replenishment preference",
                            style = CarefluxTheme.typography.body,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            "Controls whether this branch receives automatic restock prompts.",
                            style = CarefluxTheme.typography.helperText,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(
                                "AUTO" to "Automatic",
                                "ACTIVE" to "Restock",
                                "DO_NOT_RESTOCK" to "Do not restock",
                                "SEASONAL" to "Seasonal"
                            ).forEach { (value, label) ->
                                FilterChip(
                                    selected = item.replenishmentIntent == value,
                                    onClick = { onSetReplenishmentIntent(value) },
                                    label = { Text(label, fontSize = 10.sp) },
                                    modifier = Modifier.testTag("replenishment_intent_${value.lowercase()}")
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Last Reconciled", style = CarefluxTheme.typography.body, color = CarefluxTheme.colors.onSurfaceVariant)
                        val reconStr = if (item.lastReconciledAt > 0) sdf.format(Date(item.lastReconciledAt)) else "Never reconciled"
                        Text(
                            text = reconStr,
                            style = CarefluxTheme.typography.body,
                            fontWeight = FontWeight.Medium,
                            color = if (status.needsReview) Color(0xFFB45309) else CarefluxTheme.colors.onSurface
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Last Updated", style = CarefluxTheme.typography.body, color = CarefluxTheme.colors.onSurfaceVariant)
                        val updatedStr = if (item.lastUpdated > 0) sdf.format(Date(item.lastUpdated)) else "N/A"
                        Text(text = updatedStr, style = CarefluxTheme.typography.body)
                    }
                }
            }

            // -------------------------------------------------------------
            // LAYER 4: Batch & Expiry Breakdown
            // -------------------------------------------------------------
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Batch Lots Breakdown",
                            style = CarefluxTheme.typography.sectionTitle,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            text = "${itemBatches.size} active lot(s)",
                            style = CarefluxTheme.typography.metadata,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }

                    if (itemBatches.isEmpty()) {
                        Surface(
                            color = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.4f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = "Primary Lot: ${item.batchNumber.ifBlank { "Unassigned" }}",
                                    style = CarefluxTheme.typography.body,
                                    fontWeight = FontWeight.Medium
                                )
                                if (item.expiryDate > 0) {
                                    Text(
                                        text = "Expiry: ${dateSdf.format(Date(item.expiryDate))}",
                                        style = CarefluxTheme.typography.metadata,
                                        color = CarefluxTheme.colors.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        itemBatches.forEach { batch ->
                            val isExp = batch.expiryDate in 1 until now
                            val isExpiring = !isExp && batch.expiryDate in now..(now + InventoryEvaluation.NINETY_DAYS_MS)

                            Surface(
                                color = if (isExp) Color(0xFFFDE8E8) else if (isExpiring) Color(0xFFFEF3C7) else CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.3f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Batch ${batch.batchNumber}",
                                            style = CarefluxTheme.typography.body,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = "${batch.stockQuantity} units",
                                            style = CarefluxTheme.typography.body,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        val expStr = if (batch.expiryDate > 0) dateSdf.format(Date(batch.expiryDate)) else "No expiry recorded"
                                        Text(
                                            text = "Exp: $expStr",
                                            style = CarefluxTheme.typography.metadata,
                                            color = if (isExp) Color(0xFF9B1C1C) else if (isExpiring) Color(0xFFB45309) else CarefluxTheme.colors.onSurfaceVariant
                                        )
                                        Text(
                                            text = "Status: ${batch.status}",
                                            style = CarefluxTheme.typography.metadata,
                                            color = CarefluxTheme.colors.onSurfaceVariant
                                        )
                                    }

                                    if (batch.supplier.isNotBlank()) {
                                        Text(
                                            text = "Supplier: ${batch.supplier}",
                                            style = CarefluxTheme.typography.metadata,
                                            color = CarefluxTheme.colors.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // -------------------------------------------------------------
            // LAYER 5: Commercial & Supplier Context
            // -------------------------------------------------------------
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Commercial Information",
                        style = CarefluxTheme.typography.sectionTitle,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Retail Selling Price", style = CarefluxTheme.typography.body, color = CarefluxTheme.colors.onSurfaceVariant)
                        Text(
                            text = if (item.price > 0) "₦%,.2f".format(Locale.getDefault(), item.price) else "Not set",
                            style = CarefluxTheme.typography.body,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.primary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Category", style = CarefluxTheme.typography.body, color = CarefluxTheme.colors.onSurfaceVariant)
                        Text(
                            text = item.category.ifBlank { "General" },
                            style = CarefluxTheme.typography.body,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Prescription classification", style = CarefluxTheme.typography.body, color = CarefluxTheme.colors.onSurfaceVariant)
                        if (canEditPrescriptionStatus) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    "PRESCRIPTION_REQUIRED" to "Prescription",
                                    "NON_PRESCRIPTION" to "Non-prescription",
                                    "UNCLASSIFIED" to "Unclassified"
                                ).forEach { (value, label) ->
                                    FilterChip(
                                        selected = item.prescriptionStatus == value,
                                        onClick = { onSetPrescriptionStatus(value) },
                                        label = { Text(label, fontSize = 10.sp) },
                                        modifier = Modifier.testTag("inventory_prescription_status_$value")
                                    )
                                }
                            }
                        } else {
                            Text(
                                when (item.prescriptionStatus) {
                                    "PRESCRIPTION_REQUIRED" -> "Prescription required"
                                    "NON_PRESCRIPTION" -> "Non-prescription"
                                    else -> "Unclassified"
                                },
                                style = CarefluxTheme.typography.body,
                                fontWeight = FontWeight.Medium
                            )
                            Text("Only an approved pharmacist can change this classification.", style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant)
                        }
                        if (item.prescriptionStatus == "UNCLASSIFIED") {
                            Text(
                                "Unclassified products are withheld from normal non-prescription checkout until a pharmacist classifies them.",
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.error
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Primary Supplier", style = CarefluxTheme.typography.body, color = CarefluxTheme.colors.onSurfaceVariant)
                        Text(
                            text = item.supplier.ifBlank { "Not specified" },
                            style = CarefluxTheme.typography.body
                        )
                    }

                    if (item.totalSoldQuantity > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Total Units Dispensed", style = CarefluxTheme.typography.body, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text(
                                text = "${item.totalSoldQuantity} units",
                                style = CarefluxTheme.typography.body,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // -------------------------------------------------------------
            // LAYER 6: Stock History / Audit Ledger
            // -------------------------------------------------------------
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Historical Inventory Movements",
                            style = CarefluxTheme.typography.sectionTitle,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Icon(Icons.Default.History, contentDescription = null, tint = CarefluxTheme.colors.onSurfaceVariant)
                    }

                    if (itemLedger.isEmpty()) {
                        Text(
                            text = "No recent ledger entries recorded for this product.",
                            style = CarefluxTheme.typography.body,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        itemLedger.take(10).forEach { entry ->
                            Surface(
                                color = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.25f),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.transactionType.replace("_", " "),
                                            style = CarefluxTheme.typography.body,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 13.sp
                                        )
                                        Text(
                                            text = sdf.format(Date(entry.timestamp)),
                                            style = CarefluxTheme.typography.metadata,
                                            fontSize = 11.sp,
                                            color = CarefluxTheme.colors.onSurfaceVariant
                                        )
                                        if (entry.notes.isNotBlank()) {
                                            Text(
                                                text = entry.notes,
                                                style = CarefluxTheme.typography.metadata,
                                                fontSize = 11.sp,
                                                color = CarefluxTheme.colors.onSurfaceVariant
                                            )
                                        }
                                    }

                                    Text(
                                        text = "${entry.quantity} units",
                                        style = CarefluxTheme.typography.body,
                                        fontWeight = FontWeight.Medium,
                                        color = CarefluxTheme.colors.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }

        if (showDeleteDialog) {
            DeleteInventoryItemDialog(
                item = item,
                onDismiss = { showDeleteDialog = false },
                onConfirm = { deletedItem, reason ->
                    showDeleteDialog = false
                    onDelete(deletedItem, reason)
                }
            )
        }
    }
}
