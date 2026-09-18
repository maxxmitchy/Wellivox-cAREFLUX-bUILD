package com.example.ui.procurement

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.InventoryItem
import com.example.data.PurchaseOrder
import com.example.data.Supplier
import com.example.ui.BulkTransferTabContent
import com.example.ui.CanonicalProductPickerModal
import com.example.ui.AddCustomCanonicalProductModal
import com.example.ui.PharmacyViewModel
import com.example.ui.ReorderTabContent
import com.example.ui.TransferLedgerContent
import com.example.ui.UniversalCatalogTabContent
import com.example.ui.components.status.ConnectivityBanner
import com.example.ui.components.status.ConnectivityMode
import com.example.ui.components.status.ConnectivityState
import com.example.ui.components.status.resolveConnectivityMode
import com.example.ui.theme.CarefluxTheme
import kotlinx.coroutines.launch

/**
 * Top-level tabs for Procurement & Supply Workspace.
 */
enum class ProcurementSubTab(val title: String, val icon: ImageVector) {
    PURCHASE_ORDERS("Orders", Icons.Default.ReceiptLong),
    SUPPLIERS("Suppliers", Icons.Default.Business),
    SUGGESTED_REORDERS("Reorders", Icons.Default.ShoppingCart),
    TRANSFERS("Transfers", Icons.Default.SwapHoriz),
    LEDGER("Ledger", Icons.Default.History),
    CATALOG("Catalog", Icons.Default.MenuBook)
}

/**
 * Coherent, production-grade Procurement Workspace establishing the correct
 * information architecture for the Procurement/Supply phase.
 */
@Composable
fun ProcurementWorkspace(
    viewModel: PharmacyViewModel,
    inventory: List<InventoryItem>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    // Observe authoritative ViewModel procurement flows
    val purchaseOrders by viewModel.purchaseOrders.collectAsStateWithLifecycle()
    val suppliers by viewModel.suppliers.collectAsStateWithLifecycle()
    val branches by viewModel.allBranches.collectAsStateWithLifecycle()
    val currentBranchId by viewModel.currentPharmacistBranchId.collectAsStateWithLifecycle()
    val currentBranchName by viewModel.currentPharmacistBranchName.collectAsStateWithLifecycle()
    val transfersList by viewModel.branchTransfers.collectAsStateWithLifecycle()
    val ledgerEntries by viewModel.inventoryLedgerEntries.collectAsStateWithLifecycle()
    val currentRole by viewModel.currentPharmacistRole.collectAsStateWithLifecycle()
    val canonicalCatalog by viewModel.canonicalProductCatalog.collectAsStateWithLifecycle()

    // Connectivity & Outbox Tracking for Procurement
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val lastSyncedTime by viewModel.lastSyncedTime.collectAsStateWithLifecycle()
    val outboxRecords by viewModel.outboxRecords.collectAsStateWithLifecycle()

    val pendingProcurementCount = remember(outboxRecords) {
        outboxRecords.count { record ->
            (record.status == "PENDING" || record.status == "IN_PROGRESS") &&
                (record.entityType == "PURCHASE_ORDER" ||
                 record.entityType == "PURCHASE_ORDER_LINE" ||
                 record.entityType == "SUPPLIER" ||
                 record.entityType == "PURCHASE_RECEIPT")
        }
    }

    val failedProcurementCount = remember(outboxRecords) {
        outboxRecords.count { record ->
            record.status == "FAILED" &&
                (record.entityType == "PURCHASE_ORDER" ||
                 record.entityType == "PURCHASE_ORDER_LINE" ||
                 record.entityType == "SUPPLIER" ||
                 record.entityType == "PURCHASE_RECEIPT")
        }
    }

    val connectivityState = remember(isOnline, syncState, pendingProcurementCount, failedProcurementCount, lastSyncedTime) {
        ConnectivityState(
            mode = resolveConnectivityMode(
                isOnline = isOnline,
                isSyncing = syncState is PharmacyViewModel.SyncState.Syncing,
                hasSyncError = syncState is PharmacyViewModel.SyncState.Error,
                pendingCount = pendingProcurementCount,
                failedCount = failedProcurementCount
            ),
            pendingCount = pendingProcurementCount,
            failedCount = failedProcurementCount,
            lastSyncedTime = lastSyncedTime,
            errorMessage = if (syncState is PharmacyViewModel.SyncState.Error) (syncState as PharmacyViewModel.SyncState.Error).message else null
        )
    }

    // Active sub-navigation tab
    var activeSubTab by rememberSaveable { mutableStateOf(ProcurementSubTab.PURCHASE_ORDERS) }

    // Selected items for detail drilldowns
    var selectedPoForDetail by remember { mutableStateOf<PurchaseOrder?>(null) }
    var selectedSupplierForDetail by remember { mutableStateOf<Supplier?>(null) }

    // Dialog state
    var showCreatePoDialog by remember { mutableStateOf(false) }
    var preselectedSupplierIdForPo by remember { mutableStateOf<Long?>(null) }
    var showCreateSupplierDialog by remember { mutableStateOf(false) }
    var showCanonicalPickerModal by remember { mutableStateOf(false) }
    var showAddCustomModal by remember { mutableStateOf(false) }

    // Destination branches excluding current
    val destinationBranches = remember(branches, currentBranchId) {
        branches.filter { it["id"] as? String != currentBranchId }
    }

    // Suggested reorders list based on minRequiredStock
    val reordersList = remember(inventory) {
        inventory.filter { it.stockQuantity <= it.minRequiredStock }.map { item ->
            val suggestedAmount = if (item.minRequiredStock > 0) {
                ((item.minRequiredStock * 3) - item.stockQuantity).coerceAtLeast(item.minRequiredStock)
            } else {
                10
            }
            item to suggestedAmount
        }
    }

    val displayBranch = currentBranchName?.takeIf { it.isNotBlank() && !it.startsWith("BRANCH_") } ?: "Current Branch"

    // If detail sheet is open, show it full-bleed
    if (selectedPoForDetail != null) {
        val currentPo = selectedPoForDetail!!
        // Re-read latest instance of current PO from state
        val livePo = purchaseOrders.firstOrNull { it.id == currentPo.id } ?: currentPo
        PurchaseOrderDetailSheet(
            po = livePo,
            viewModel = viewModel,
            onBack = { selectedPoForDetail = null }
        )
    } else if (selectedSupplierForDetail != null) {
        val currentSupplier = selectedSupplierForDetail!!
        val liveSupplier = suppliers.firstOrNull { it.id == currentSupplier.id } ?: currentSupplier
        val linkedOrders = remember(purchaseOrders, liveSupplier.id) {
            purchaseOrders.filter { it.supplierId == liveSupplier.id }
        }
        SupplierDetailSheet(
            supplier = liveSupplier,
            linkedPurchaseOrders = linkedOrders,
            viewModel = viewModel,
            onBack = { selectedSupplierForDetail = null },
            onCreatePoWithSupplier = {
                preselectedSupplierIdForPo = liveSupplier.id
                showCreatePoDialog = true
            },
            onSelectPo = { po ->
                selectedPoForDetail = po
            }
        )
    } else {
        // Main Workspace Surface
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(CarefluxTheme.colors.background)
                .testTag("procurement_workspace")
        ) {
            // LAYER 1: Header / Context
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "PROCUREMENT & SUPPLY",
                    style = CarefluxTheme.typography.taskStatus,
                    color = CarefluxTheme.colors.primary,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Procurement Workspace",
                        style = CarefluxTheme.typography.screenTitle,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onSurface
                    )
                    Text(
                        text = displayBranch,
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }

            // LAYER 2: Contextual Truthful Sync / Connectivity Banner
            if (connectivityState.mode != ConnectivityMode.SYNCED) {
                ConnectivityBanner(
                    state = connectivityState,
                    onRetryClick = { viewModel.triggerImmediateSync() },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    testTag = "procurement_connectivity_banner"
                )
            }

            // LAYER 3: Primary Navigation Tabs
            Text(
                text = "SUPPLY OPERATIONS",
                style = CarefluxTheme.typography.taskStatus,
                color = CarefluxTheme.colors.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            Spacer(modifier = Modifier.height(2.dp))
            ScrollableTabRow(
                selectedTabIndex = activeSubTab.ordinal,
                edgePadding = 4.dp,
                containerColor = CarefluxTheme.colors.surface,
                contentColor = CarefluxTheme.colors.primary,
                indicator = { tabPositions ->
                    if (activeSubTab.ordinal < tabPositions.size) {
                        TabRowDefaults.SecondaryIndicator(
                            Modifier.tabIndicatorOffset(tabPositions[activeSubTab.ordinal]),
                            color = CarefluxTheme.colors.primary
                        )
                    }
                },
                divider = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("procurement_tabs_row")
            ) {
                ProcurementSubTab.values().forEach { tab ->
                    val isSelected = activeSubTab == tab
                    Tab(
                        selected = isSelected,
                        onClick = { activeSubTab = tab },
                        modifier = Modifier
                            .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                            .testTag("procurement_tab_${tab.name.lowercase()}"),
                        text = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = tab.title,
                                    style = CarefluxTheme.typography.caption.copy(
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // LAYER 4: Active View Sub-Pane
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 16.dp)
            ) {
                when (activeSubTab) {
                    ProcurementSubTab.PURCHASE_ORDERS -> {
                        PurchaseOrdersView(
                            purchaseOrders = purchaseOrders,
                            isLoading = false,
                            branchName = displayBranch,
                            onSelectPo = { po -> selectedPoForDetail = po },
                            onCreatePoClick = {
                                preselectedSupplierIdForPo = null
                                showCreatePoDialog = true
                            }
                        )
                    }
                    ProcurementSubTab.SUPPLIERS -> {
                        SuppliersView(
                            suppliers = suppliers,
                            isLoading = false,
                            branchName = displayBranch,
                            onSelectSupplier = { supplier -> selectedSupplierForDetail = supplier },
                            onCreateSupplierClick = { showCreateSupplierDialog = true }
                        )
                    }
                    ProcurementSubTab.SUGGESTED_REORDERS -> {
                        ReorderTabContent(
                            procurementList = reordersList,
                            onExportCsv = { exportProcurementListHelper(context, reordersList) },
                            viewModel = viewModel
                        )
                    }
                    ProcurementSubTab.TRANSFERS -> {
                        BulkTransferTabContent(
                            inventory = inventory,
                            destinationBranches = destinationBranches,
                            onExecuteTransfer = { transfers, destBranch, reason ->
                                viewModel.performBulkBranchTransfer(transfers, destBranch, reason)
                            }
                        )
                    }
                    ProcurementSubTab.LEDGER -> {
                        TransferLedgerContent(
                            transfers = transfersList,
                            doubleEntryEntries = ledgerEntries,
                            destinationBranches = branches,
                            currentBranchName = displayBranch,
                            isUserManager = currentRole == "Branch Manager" || viewModel.isCurrentUserAdmin(),
                            onVerifyClick = { logId -> viewModel.verifyStockAdjustment(logId) }
                        )
                    }
                    ProcurementSubTab.CATALOG -> {
                        UniversalCatalogTabContent(
                            inventory = inventory,
                            viewModel = viewModel,
                            onOpenCatalogPicker = { showCanonicalPickerModal = true },
                            onOpenAddCustomModal = { showAddCustomModal = true }
                        )
                    }
                }
            }
        }
    }

    // Modal: Create Purchase Order
    if (showCreatePoDialog) {
        CreatePurchaseOrderDialog(
            suppliers = suppliers,
            inventory = inventory,
            preselectedSupplierId = preselectedSupplierIdForPo,
            onDismiss = {
                showCreatePoDialog = false
                preselectedSupplierIdForPo = null
            },
            onCreatePo = { supplierId, supplierName, expectedDeliveryDate, notes, lineItems ->
                viewModel.createPurchaseOrder(
                    supplierId = supplierId,
                    supplierName = supplierName,
                    expectedDeliveryDate = expectedDeliveryDate,
                    notes = notes,
                    lineItems = lineItems
                ) { success, msg, newPoId ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    if (success) {
                        showCreatePoDialog = false
                        preselectedSupplierIdForPo = null
                        if (newPoId != null) {
                            val created = purchaseOrders.firstOrNull { it.id == newPoId }
                            if (created != null) selectedPoForDetail = created
                        }
                    }
                }
            }
        )
    }

    // Modal: Create Supplier
    if (showCreateSupplierDialog) {
        CreateSupplierDialog(
            onDismiss = { showCreateSupplierDialog = false },
            onCreateSupplier = { name, contact, email, phone, address, terms, leadDays ->
                viewModel.createSupplier(
                    name = name,
                    contactPerson = contact,
                    email = email,
                    phone = phone,
                    address = address,
                    paymentTerms = terms,
                    leadTimeDays = leadDays
                ) { success, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    if (success) showCreateSupplierDialog = false
                }
            }
        )
    }

    // Modal: Canonical Product Picker
    if (showCanonicalPickerModal) {
        CanonicalProductPickerModal(
            canonicalCatalog = canonicalCatalog,
            branchInventory = inventory,
            onDismiss = { showCanonicalPickerModal = false },
            onImportSelected = { selectedItems ->
                viewModel.addProductsFromCanonicalCatalog(selectedItems) { success, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    if (success) showCanonicalPickerModal = false
                }
            },
            onOpenAddCustomModal = {
                showCanonicalPickerModal = false
                showAddCustomModal = true
            }
        )
    }

    // Modal: Add Custom Canonical Product
    if (showAddCustomModal) {
        AddCustomCanonicalProductModal(
            onDismiss = { showAddCustomModal = false },
            onAddCustom = { name, dosage, category, unitForm, brand, price, minStock, supplier, initialQty, batch ->
                viewModel.addCustomCanonicalProduct(
                    name = name,
                    dosage = dosage,
                    category = category,
                    unitForm = unitForm,
                    brand = brand,
                    defaultPrice = price,
                    minStockThreshold = minStock,
                    supplier = supplier,
                    initialQty = initialQty,
                    batchNumber = batch
                ) { success, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    if (success) showAddCustomModal = false
                }
            }
        )
    }
}

/**
 * Helper to export suggested reorders CSV.
 */
private fun exportProcurementListHelper(context: android.content.Context, list: List<Pair<InventoryItem, Int>>) {
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
        try {
            val fileName = "Procurement_List_${System.currentTimeMillis()}.csv"
            val file = java.io.File(context.cacheDir, fileName)
            file.printWriter().use { out ->
                out.println("Product Name,Dosage,Current Stock,Min Stock,Suggested Reorder Qty,Unit Price,Estimated Cost")
                list.forEach { (item, suggestedQty) ->
                    val estCost = suggestedQty * item.price
                    out.println("\"${item.name}\",\"${item.dosage}\",${item.stockQuantity},${item.minRequiredStock},$suggestedQty,${item.price},$estCost")
                }
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(android.content.Intent.createChooser(shareIntent, "Export Suggested Reorders"))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
