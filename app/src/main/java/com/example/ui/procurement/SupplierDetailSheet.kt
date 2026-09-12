package com.example.ui.procurement

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.PurchaseOrder
import com.example.data.Supplier
import com.example.ui.PharmacyViewModel
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.components.surfaces.CarefluxCard
import com.example.ui.theme.CarefluxTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Detailed view for an individual Supplier showing profile, contact info, payment terms,
 * derived truthful procurement metrics, lifecycle actions, and linked purchase orders.
 */
@Composable
fun SupplierDetailSheet(
    supplier: Supplier,
    linkedPurchaseOrders: List<PurchaseOrder>,
    onBack: () -> Unit,
    onCreatePoWithSupplier: () -> Unit,
    onSelectPo: (PurchaseOrder) -> Unit,
    viewModel: PharmacyViewModel? = null,
    onEditSupplier: ((Supplier) -> Unit)? = null,
    onDeactivateSupplier: ((Supplier) -> Unit)? = null,
    onReactivateSupplier: ((Supplier) -> Unit)? = null,
    onDeleteSupplier: ((Supplier) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val statusLabel = if (supplier.isActive) "Active" else "Inactive"
    val statusContainer = if (supplier.isActive) CarefluxTheme.colors.syncSyncedContainer else CarefluxTheme.colors.secondaryContainer
    val statusContent = if (supplier.isActive) CarefluxTheme.colors.syncSynced else CarefluxTheme.colors.onSecondaryContainer

    var showEditDialog by remember { mutableStateOf(false) }
    var showDeactivateConfirmDialog by remember { mutableStateOf(false) }
    var showReactivateConfirmDialog by remember { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var showCannotDeleteDialog by remember { mutableStateOf(false) }

    val createdDateFormatted = remember(supplier.createdAt) {
        if (supplier.createdAt > 0) {
            SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(supplier.createdAt))
        } else "Not specified"
    }

    val outboxRecords = if (viewModel != null) viewModel.outboxRecords.collectAsStateWithLifecycle().value else emptyList()
    val syncState = ProcurementSyncPresentation.resolveSupplierSyncState(supplier.globalId, outboxRecords)

    // Derived truthful procurement metrics
    val totalOrdersCount = linkedPurchaseOrders.size
    val openOrdersCount = remember(linkedPurchaseOrders) {
        linkedPurchaseOrders.count {
            it.status !in setOf(
                PurchaseOrder.STATUS_RECEIVED,
                PurchaseOrder.STATUS_CANCELLED,
                PurchaseOrder.STATUS_CLOSED
            )
        }
    }
    val latestPo = remember(linkedPurchaseOrders) {
        linkedPurchaseOrders.maxByOrNull { it.createdAt }
    }
    val totalSpend = remember(linkedPurchaseOrders) {
        linkedPurchaseOrders.sumOf { it.totalCost }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .testTag("supplier_detail_sheet_${supplier.id}")
    ) {
        // Top Bar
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
                    .testTag("supplier_detail_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to Suppliers",
                    tint = CarefluxTheme.colors.onSurface
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = supplier.name,
                    style = CarefluxTheme.typography.screenTitle,
                    fontWeight = FontWeight.Bold,
                    color = CarefluxTheme.colors.onSurface
                )
                Text(
                    text = "Registered Vendor • $statusLabel",
                    style = CarefluxTheme.typography.bodySmall,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }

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
                            .testTag("supplier_detail_sync_badge")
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
                            contentDescription = "Vendor Status: $statusLabel"
                            liveRegion = LiveRegionMode.Polite
                        }
                        .testTag("supplier_detail_status_badge")
                ) {
                    Text(
                        text = statusLabel,
                        style = CarefluxTheme.typography.caption.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        ),
                        color = statusContent
                    )
                }
            }
        }

        // Inactive warning banner
        if (!supplier.isActive) {
            Surface(
                color = CarefluxTheme.colors.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .testTag("inactive_supplier_warning_banner"),
                shape = RoundedCornerShape(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.error,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Vendor is currently INACTIVE. New Purchase Orders cannot be issued until reactivated. Historical order history is preserved.",
                        style = CarefluxTheme.typography.caption,
                        color = CarefluxTheme.colors.onErrorContainer
                    )
                }
            }
        }

        // Action Toolbar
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
                    .padding(8.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CarefluxSecondaryButton(
                    text = "Edit",
                    onClick = {
                        if (onEditSupplier != null) {
                            onEditSupplier(supplier)
                        } else {
                            showEditDialog = true
                        }
                    },
                    icon = Icons.Default.Edit,
                    testTag = "edit_supplier_button"
                )

                if (supplier.isActive) {
                    CarefluxSecondaryButton(
                        text = "Deactivate",
                        onClick = {
                            if (onDeactivateSupplier != null) {
                                onDeactivateSupplier(supplier)
                            } else {
                                showDeactivateConfirmDialog = true
                            }
                        },
                        icon = Icons.Default.Block,
                        testTag = "deactivate_supplier_button"
                    )
                } else {
                    CarefluxSecondaryButton(
                        text = "Reactivate",
                        onClick = {
                            if (onReactivateSupplier != null) {
                                onReactivateSupplier(supplier)
                            } else {
                                showReactivateConfirmDialog = true
                            }
                        },
                        icon = Icons.Default.CheckCircle,
                        testTag = "reactivate_supplier_button"
                    )
                }

                CarefluxSecondaryButton(
                    text = "Delete",
                    onClick = {
                        if (onDeleteSupplier != null) {
                            onDeleteSupplier(supplier)
                        } else {
                            if (linkedPurchaseOrders.isNotEmpty()) {
                                showCannotDeleteDialog = true
                            } else {
                                showDeleteConfirmDialog = true
                            }
                        }
                    },
                    icon = Icons.Default.Delete,
                    testTag = "delete_supplier_button"
                )

                CarefluxButton(
                    text = "Create Order",
                    onClick = {
                        if (!supplier.isActive) {
                            Toast.makeText(context, "Cannot create purchase order for an inactive supplier.", Toast.LENGTH_SHORT).show()
                        } else {
                            onCreatePoWithSupplier()
                        }
                    },
                    icon = Icons.Default.Add,
                    testTag = "create_po_for_supplier_button"
                )
            }
        }

        // Body Content
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 12.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Truthful Derived Procurement Metrics Card
            item {
                CarefluxCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Procurement Summary",
                            style = CarefluxTheme.typography.subheading,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurface
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text("Total Orders", style = CarefluxTheme.typography.caption, color = CarefluxTheme.colors.onSurfaceVariant)
                                Text(
                                    text = "$totalOrdersCount",
                                    style = CarefluxTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                    color = CarefluxTheme.colors.onSurface,
                                    modifier = Modifier.testTag("supplier_total_orders_stat")
                                )
                            }

                            Column {
                                Text("Open Orders", style = CarefluxTheme.typography.caption, color = CarefluxTheme.colors.onSurfaceVariant)
                                Text(
                                    text = "$openOrdersCount",
                                    style = CarefluxTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                    color = CarefluxTheme.colors.onSurface,
                                    modifier = Modifier.testTag("supplier_open_orders_stat")
                                )
                            }

                            Column {
                                Text("Latest PO", style = CarefluxTheme.typography.caption, color = CarefluxTheme.colors.onSurfaceVariant)
                                Text(
                                    text = latestPo?.poNumber ?: "None",
                                    style = CarefluxTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                    color = CarefluxTheme.colors.onSurface,
                                    modifier = Modifier.testTag("supplier_latest_order_stat")
                                )
                            }

                            Column {
                                Text("Total Spend", style = CarefluxTheme.typography.caption, color = CarefluxTheme.colors.onSurfaceVariant)
                                Text(
                                    text = "₦${String.format(Locale.getDefault(), "%,.2f", totalSpend)}",
                                    style = CarefluxTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                    color = CarefluxTheme.colors.primary,
                                    modifier = Modifier.testTag("supplier_total_spend_stat")
                                )
                            }
                        }
                    }
                }
            }

            // Vendor Information Card
            item {
                CarefluxCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Vendor Information",
                            style = CarefluxTheme.typography.subheading,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurface
                        )

                        if (supplier.contactPerson.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Contact Person: ", style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                                Text(supplier.contactPerson, style = CarefluxTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = CarefluxTheme.colors.onSurface)
                            }
                        }

                        if (supplier.phone.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Call, contentDescription = null, tint = CarefluxTheme.colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(supplier.phone, style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurface)
                            }
                        }

                        if (supplier.email.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Email, contentDescription = null, tint = CarefluxTheme.colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(supplier.email, style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurface)
                            }
                        }

                        if (supplier.address.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.LocationOn, contentDescription = null, tint = CarefluxTheme.colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(supplier.address, style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurface)
                            }
                        }

                        Divider(color = CarefluxTheme.colors.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Payment Terms", style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text(supplier.paymentTerms.ifBlank { "Net 30" }, style = CarefluxTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold), color = CarefluxTheme.colors.onSurface)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Standard Lead Time", style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text("${supplier.leadTimeDays} days", style = CarefluxTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold), color = CarefluxTheme.colors.onSurface)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Onboarded", style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text(createdDateFormatted, style = CarefluxTheme.typography.bodySmall, color = CarefluxTheme.colors.onSurface)
                        }
                    }
                }
            }

            // Linked Purchase Orders Section
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Orders for this Supplier (${linkedPurchaseOrders.size})",
                        style = CarefluxTheme.typography.headline,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onSurface
                    )
                }
            }

            if (linkedPurchaseOrders.isEmpty()) {
                item {
                    CarefluxCard(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No purchase orders logged with this vendor yet.",
                                style = CarefluxTheme.typography.bodySmall,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(linkedPurchaseOrders, key = { it.id }) { po ->
                    PurchaseOrderCard(
                        po = po,
                        onClick = { onSelectPo(po) }
                    )
                }
            }
        }
    }

    // Edit Supplier Dialog
    if (showEditDialog) {
        EditSupplierDialog(
            supplier = supplier,
            onDismiss = { showEditDialog = false },
            onUpdateSupplier = { name, contactPerson, email, phone, address, paymentTerms, leadTimeDays ->
                if (viewModel != null) {
                    viewModel.updateSupplier(
                        supplierId = supplier.id,
                        name = name,
                        contactPerson = contactPerson,
                        email = email,
                        phone = phone,
                        address = address,
                        paymentTerms = paymentTerms,
                        leadTimeDays = leadTimeDays,
                        expectedVersion = supplier.version
                    ) { success, message ->
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        if (success) {
                            showEditDialog = false
                        }
                    }
                }
            }
        )
    }

    // Deactivate Confirmation Dialog
    if (showDeactivateConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeactivateConfirmDialog = false },
            title = {
                Text("Deactivate Supplier", fontWeight = FontWeight.Bold)
            },
            text = {
                Text("Are you sure you want to deactivate '${supplier.name}'? Inactive suppliers cannot be selected for new Purchase Orders, but all historical orders and audit trails remain preserved.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (viewModel != null) {
                            viewModel.deactivateSupplier(
                                supplierId = supplier.id,
                                expectedVersion = supplier.version
                            ) { success, message ->
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                if (success) {
                                    showDeactivateConfirmDialog = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.testTag("confirm_deactivate_supplier_button")
                ) {
                    Text("Deactivate", fontWeight = FontWeight.Bold, color = CarefluxTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeactivateConfirmDialog = false },
                    modifier = Modifier.testTag("cancel_deactivate_supplier_button")
                ) {
                    Text("Cancel")
                }
            },
            modifier = Modifier.testTag("deactivate_supplier_dialog")
        )
    }

    // Reactivate Confirmation Dialog
    if (showReactivateConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showReactivateConfirmDialog = false },
            title = {
                Text("Reactivate Supplier", fontWeight = FontWeight.Bold)
            },
            text = {
                Text("Reactivate '${supplier.name}' as an active medical vendor for this branch? You will be able to issue new Purchase Orders immediately.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (viewModel != null) {
                            viewModel.reactivateSupplier(
                                supplierId = supplier.id,
                                expectedVersion = supplier.version
                            ) { success, message ->
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                if (success) {
                                    showReactivateConfirmDialog = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.testTag("confirm_reactivate_supplier_button")
                ) {
                    Text("Reactivate", fontWeight = FontWeight.Bold, color = CarefluxTheme.colors.primary)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showReactivateConfirmDialog = false },
                    modifier = Modifier.testTag("cancel_reactivate_supplier_button")
                ) {
                    Text("Cancel")
                }
            },
            modifier = Modifier.testTag("reactivate_supplier_dialog")
        )
    }

    // Delete Confirmation Dialog (for suppliers without POs)
    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            title = {
                Text("Delete Supplier", fontWeight = FontWeight.Bold)
            },
            text = {
                Text("Are you sure you want to permanently delete '${supplier.name}'? This supplier has no linked purchase orders and will be safely removed.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (viewModel != null) {
                            viewModel.deleteSupplier(supplier.id) { success, message ->
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                if (success) {
                                    showDeleteConfirmDialog = false
                                    onBack()
                                }
                            }
                        }
                    },
                    modifier = Modifier.testTag("confirm_delete_supplier_button")
                ) {
                    Text("Delete", fontWeight = FontWeight.Bold, color = CarefluxTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteConfirmDialog = false },
                    modifier = Modifier.testTag("cancel_delete_supplier_button")
                ) {
                    Text("Cancel")
                }
            },
            modifier = Modifier.testTag("delete_supplier_dialog")
        )
    }

    // Cannot Delete Dialog (for suppliers with POs)
    if (showCannotDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showCannotDeleteDialog = false },
            title = {
                Text("Cannot Delete Supplier", fontWeight = FontWeight.Bold)
            },
            text = {
                Text("'${supplier.name}' has ${linkedPurchaseOrders.size} linked purchase order(s). To maintain audit integrity and prevent orphaned procurement history, suppliers with purchase orders cannot be deleted. Please deactivate the supplier instead.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCannotDeleteDialog = false
                        showDeactivateConfirmDialog = true
                    }
                ) {
                    Text("Deactivate Instead", fontWeight = FontWeight.Bold, color = CarefluxTheme.colors.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCannotDeleteDialog = false }) {
                    Text("Dismiss")
                }
            }
        )
    }
}
