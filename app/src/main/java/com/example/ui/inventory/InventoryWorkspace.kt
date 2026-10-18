package com.example.ui.inventory

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.ui.PharmacyViewModel
import com.example.ui.components.controls.CarefluxSearchField
import com.example.ui.components.operations.BannerType
import com.example.ui.components.operations.CarefluxBanner
import com.example.ui.components.status.ConnectivityMode
import com.example.ui.components.status.resolveConnectivityMode
import com.example.ui.theme.CarefluxTheme

/**
 * Operational stock-control workspace for Nigerian pharmacy operations.
 * Interaction model: Find → Understand → Act → Verify.
 */
@Composable
fun InventoryWorkspace(
    viewModel: PharmacyViewModel,
    inventory: List<InventoryItem>,
    isLoading: Boolean,
    onAddNewProduct: () -> Unit,
    onAddToCart: (InventoryItem) -> Unit,
    cartQuantityByItemId: Map<Int, Int> = emptyMap(),
    onEditMedicine: (InventoryItem) -> Unit,
    onDeleteMedicine: (InventoryItem, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val now = System.currentTimeMillis()

    // Authoritative batches and branch state
    val batches by viewModel.inventoryBatches.collectAsStateWithLifecycle()
    val ledgerEntries by viewModel.inventoryLedgerEntries.collectAsStateWithLifecycle()
    val destinationBranches by viewModel.allBranches.collectAsStateWithLifecycle()
    val branchName by viewModel.currentPharmacistBranchName.collectAsStateWithLifecycle()
    val activeBranchId by viewModel.currentPharmacistBranchId.collectAsStateWithLifecycle()
    val outboxRecords by viewModel.outboxRecords.collectAsStateWithLifecycle()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val pendingSyncCount = remember(outboxRecords, activeBranchId) {
        outboxRecords.count {
            it.branchId == activeBranchId && (it.status == "PENDING" || it.status == "IN_PROGRESS")
        }
    }
    val failedSyncCount = remember(outboxRecords, activeBranchId) {
        outboxRecords.count {
            it.branchId == activeBranchId && (it.status == "FAILED" || it.status == "BLOCKED")
        }
    }
    val connectivityMode = resolveConnectivityMode(
        isOnline = isOnline,
        isSyncing = syncState == PharmacyViewModel.SyncState.Syncing,
        hasSyncError = syncState is PharmacyViewModel.SyncState.Error,
        pendingCount = pendingSyncCount,
        failedCount = failedSyncCount
    )
    val connectivityBanner = when (connectivityMode) {
        ConnectivityMode.SYNCED -> null
        ConnectivityMode.SYNCING -> "Inventory changes are syncing." to BannerType.INFO
        ConnectivityMode.OFFLINE -> "Working offline. Changes will queue on this device." to BannerType.WARNING
        ConnectivityMode.SYNC_DELAYED -> "Inventory synchronization is delayed." to BannerType.WARNING
        ConnectivityMode.SYNC_ERROR -> "Inventory sync issue ($failedSyncCount failed). Tap Sync Now to retry." to BannerType.ERROR
        ConnectivityMode.PENDING_UPLOAD -> "$pendingSyncCount changes queued for cloud synchronization." to BannerType.INFO
    }
    val canonicalProducts by viewModel.activeRemoteCanonicalProductCatalog.collectAsStateWithLifecycle()

    // Local workspace filters and search state (persisted across navigation)
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedAttentionFilter by rememberSaveable { mutableStateOf(AttentionFilter.ALL) }
    var selectedCategory by rememberSaveable { mutableStateOf<String?>(null) }
    var sortOrder by rememberSaveable { mutableStateOf(InventorySortOrder.NAME_ASC) }
    var isSortMenuExpanded by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showMasterCatalogueDialog by rememberSaveable { mutableStateOf(false) }
    var hasOfferedMasterCatalogue by rememberSaveable { mutableStateOf(false) }
    var isImportingCatalogue by remember { mutableStateOf(false) }
    var showIngredientIntelligence by rememberSaveable { mutableStateOf(false) }
    var showAddStockDialog by rememberSaveable { mutableStateOf(false) }
    var showFilterDialog by rememberSaveable { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var bulkSelectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedBulkItemIds by remember { mutableStateOf(emptySet<Int>()) }

    LaunchedEffect(inventory.isEmpty(), canonicalProducts.isNotEmpty()) {
        if (inventory.isEmpty() && canonicalProducts.isNotEmpty() && !hasOfferedMasterCatalogue) {
            showMasterCatalogueDialog = true
            hasOfferedMasterCatalogue = true
        }
    }

    // Navigation & active sheet/dialog state
    var selectedItemForDetail by remember { mutableStateOf<InventoryItem?>(null) }
    var itemForReceiveDialog by remember { mutableStateOf<InventoryItem?>(null) }
    var itemForAdjustDialog by remember { mutableStateOf<InventoryItem?>(null) }
    var itemForReconcileDialog by remember { mutableStateOf<InventoryItem?>(null) }
    var itemForTransferDialog by remember { mutableStateOf<InventoryItem?>(null) }

    // Map batches by inventoryItemId for fast lookup
    val batchesByItem = remember(batches) {
        batches.groupBy { it.inventoryItemId }
    }

    // Evaluate summary counts for the attention cards
    val attentionCounts = remember(inventory, batches) {
        var low = 0
        var outOfStock = 0
        var expiring = 0
        var expired = 0
        var needsReview = 0

        inventory.forEach { item ->
            val itemB = batchesByItem[item.id] ?: emptyList()
            val eval = InventoryEvaluation.evaluateItem(item, itemB, now)
            if (eval.isLowStock) low++
            if (eval.isOutOfStock) outOfStock++
            if (eval.isExpiringSoon || eval.hasExpiringBatch) expiring++
            if (eval.isExpired || eval.hasExpiredBatch) expired++
            if (eval.needsReview) needsReview++
        }

        mapOf(
            AttentionFilter.ALL to inventory.size,
            AttentionFilter.LOW_STOCK to low,
            AttentionFilter.OUT_OF_STOCK to outOfStock,
            AttentionFilter.EXPIRING to expiring,
            AttentionFilter.EXPIRED to expired,
            AttentionFilter.NEEDS_REVIEW to needsReview
        )
    }

    // Categories available in the current branch
    val availableCategories = remember(inventory) {
        inventory.map { it.category.trim() }.filter { it.isNotBlank() }.distinct().sorted()
    }

    // Filtered and sorted inventory list
    val filteredItems by remember(inventory, batchesByItem, searchQuery, selectedAttentionFilter, selectedCategory, sortOrder) {
        derivedStateOf {
            inventory.asSequence()
                .filter { item ->
                    val itemB = batchesByItem[item.id] ?: emptyList()
                    // 1. Attention filter
                    val eval = InventoryEvaluation.evaluateItem(item, itemB, now)
                    InventoryEvaluation.matchesAttentionFilter(eval, selectedAttentionFilter)
                }
                .filter { item ->
                    // 2. Category filter
                    selectedCategory == null || item.category.trim().equals(selectedCategory, ignoreCase = true)
                }
                .filter { item ->
                    // 3. Search query
                    val itemB = batchesByItem[item.id] ?: emptyList()
                    InventoryEvaluation.matchesQuery(item, itemB, searchQuery)
                }
                .sortedWith { a, b ->
                    when (sortOrder) {
                        InventorySortOrder.NAME_ASC -> a.name.compareTo(b.name, ignoreCase = true)
                        InventorySortOrder.STOCK_ASC -> a.stockQuantity.compareTo(b.stockQuantity)
                        InventorySortOrder.STOCK_DESC -> b.stockQuantity.compareTo(a.stockQuantity)
                        InventorySortOrder.EXPIRY_SOONEST -> {
                            val expA = if (a.expiryDate > 0) a.expiryDate else Long.MAX_VALUE
                            val expB = if (b.expiryDate > 0) b.expiryDate else Long.MAX_VALUE
                            expA.compareTo(expB)
                        }
                        InventorySortOrder.RECENTLY_UPDATED -> b.lastUpdated.compareTo(a.lastUpdated)
                    }
                }
                .toList()
        }
    }

    // Dedicated Product Detail Screen View
    if (selectedItemForDetail != null) {
        val currentItem = inventory.find { it.id == selectedItemForDetail!!.id } ?: selectedItemForDetail!!
        InventoryDetailSheet(
            item = currentItem,
            batches = batchesByItem[currentItem.id] ?: emptyList(),
            ledgerEntries = ledgerEntries,
            onBack = { selectedItemForDetail = null },
            onAddToCart = {
                onAddToCart(currentItem)
                Toast.makeText(context, "Added ${currentItem.name} to dispense queue", Toast.LENGTH_SHORT).show()
            },
            onReceiveStock = { itemForReceiveDialog = currentItem },
            onAdjustStock = { itemForAdjustDialog = currentItem },
            onTransferStock = { itemForTransferDialog = currentItem },
            onReconcileStock = { itemForReconcileDialog = currentItem },
            onEditDetails = {
                selectedItemForDetail = null
                onEditMedicine(currentItem)
            },
            onDelete = { item, reason ->
                selectedItemForDetail = null
                onDeleteMedicine(item, reason)
            }
        )
    } else {
        // Main Inventory Workspace Layout
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(CarefluxTheme.colors.background)
                .testTag("inventory_workspace")
        ) {
            // -------------------------------------------------------------
            // LAYER 1–4: Compact stock workspace controls
            // -------------------------------------------------------------
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "INVENTORY & STOCK",
                        style = CarefluxTheme.typography.taskStatus,
                        color = CarefluxTheme.colors.primary,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Stock Inventory",
                        style = CarefluxTheme.typography.screenTitle,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )
                    val displayBranch = branchName?.takeIf { it.isNotBlank() && !it.startsWith("BRANCH_") } ?: "Branch"
                    Text(
                        text = "${inventory.size} ${if (inventory.size == 1) "item" else "items"} in $displayBranch",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { showAddStockDialog = true },
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.primary),
                        modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget).testTag("add_medicine_button"),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add Stock", style = CarefluxTheme.typography.body.copy(fontWeight = FontWeight.Medium))
                    }
                    Box {
                        IconButton(
                            onClick = { showMoreMenu = true },
                            modifier = Modifier.size(CarefluxTheme.spacing.minTouchTarget).testTag("stock_more_button")
                        ) { Icon(Icons.Default.MoreVert, contentDescription = "More stock options") }
                        DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Select products") },
                                onClick = { bulkSelectionMode = true; showMoreMenu = false }
                            )
                            DropdownMenuItem(
                                text = { Text("Ingredients") },
                                onClick = { showIngredientIntelligence = true; showMoreMenu = false }
                            )
                        }
                    }
                }
            }
            connectivityBanner?.let { (message, type) ->
                CarefluxBanner(
                    message = message,
                    type = type,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    testTag = "inventory_connectivity_banner"
                )
            }
            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                CarefluxSearchField(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "Search medicine, brand, dosage or batch",
                    onScanClick = null,
                    testTag = "inventory_search_field"
                )
            }
            if (bulkSelectionMode) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(selectedBulkItemIds.size.toString() + " selected", style = CarefluxTheme.typography.body, fontWeight = FontWeight.Medium)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { selectedBulkItemIds = emptySet(); bulkSelectionMode = false }) { Text("Cancel") }
                            Button(
                                onClick = {
                                    val selected = inventory.filter { it.id in selectedBulkItemIds }
                                    viewModel.deleteInventoryItemsBulk(selected) { success, msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                        if (success) { selectedBulkItemIds = emptySet(); bulkSelectionMode = false }
                                    }
                                },
                                enabled = selectedBulkItemIds.isNotEmpty(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFFB3261E),
                                    contentColor = Color.White,
                                    disabledContainerColor = Color(0xFFB3261E).copy(alpha = 0.38f),
                                    disabledContentColor = Color.White.copy(alpha = 0.72f)
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Delete selected")
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    OutlinedButton(
                        onClick = { showFilterDialog = true },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget).testTag("stock_filter_button")
                    ) {
                        Icon(Icons.Default.FilterList, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(if (selectedAttentionFilter == AttentionFilter.ALL) "Filter" else selectedAttentionFilter.label, style = CarefluxTheme.typography.metadata, fontSize = 11.sp)
                    }
                }
                Box(modifier = Modifier.weight(1f)) {
                    OutlinedButton(
                        onClick = { showSortMenu = true },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget).testTag("stock_category_button")
                    ) {
                        Text(selectedCategory ?: "All Categories", style = CarefluxTheme.typography.metadata, fontSize = 11.sp, maxLines = 1)
                    }
                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                        DropdownMenuItem(text = { Text("All Categories") }, onClick = { selectedCategory = null; showSortMenu = false })
                        availableCategories.forEach { category ->
                            DropdownMenuItem(text = { Text(category, maxLines = 1) }, onClick = { selectedCategory = category; showSortMenu = false })
                        }
                    }
                }
                Box {
                    OutlinedButton(
                        onClick = { isSortMenuExpanded = true },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget).testTag("stock_sort_button")
                    ) {
                        Icon(Icons.Default.Sort, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(sortOrder.label, style = CarefluxTheme.typography.metadata, fontSize = 11.sp)
                    }
                    DropdownMenu(expanded = isSortMenuExpanded, onDismissRequest = { isSortMenuExpanded = false }) {
                        InventorySortOrder.values().forEach { order ->
                            DropdownMenuItem(text = { Text(order.label) }, onClick = { sortOrder = order; isSortMenuExpanded = false })
                        }
                    }
                }
            }
            // -------------------------------------------------------------
            // LAYER 5: Product Inventory List & Truthful Empty States
            // -------------------------------------------------------------
            if (isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = CarefluxTheme.colors.primary)
                }
            } else if (filteredItems.isEmpty()) {
                // Truthful Empty States
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Inventory2,
                            contentDescription = null,
                            tint = CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(48.dp)
                        )

                        val emptyMessage = when {
                            searchQuery.isNotBlank() -> "No products match \"$searchQuery\"."
                            selectedAttentionFilter == AttentionFilter.LOW_STOCK -> "No low-stock products right now."
                            selectedAttentionFilter == AttentionFilter.OUT_OF_STOCK -> "No out-of-stock products right now."
                            selectedAttentionFilter == AttentionFilter.EXPIRING -> "No products expiring in the next 90 days."
                            selectedAttentionFilter == AttentionFilter.EXPIRED -> "No expired stock found."
                            selectedAttentionFilter == AttentionFilter.NEEDS_REVIEW -> "No products currently require review."
                            inventory.isEmpty() -> "No products in this branch yet."
                            else -> "No products match the selected filters."
                        }

                        Text(
                            text = emptyMessage,
                            style = CarefluxTheme.typography.body,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            fontWeight = FontWeight.Medium
                        )

                        if (searchQuery.isNotBlank() || selectedAttentionFilter != AttentionFilter.ALL || selectedCategory != null) {
                            TextButton(
                                onClick = {
                                    searchQuery = ""
                                    selectedAttentionFilter = AttentionFilter.ALL
                                    selectedCategory = null
                                }
                            ) {
                                Text("Clear all filters")
                            }
                        } else if (inventory.isEmpty()) {
                            Button(onClick = onAddNewProduct) {
                                Text("Add First Product")
                            }
                        }
                    }
                }
            } else {
                // Active Stock List
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = filteredItems,
                        key = { it.id }
                    ) { item ->
                        val itemBatches = batchesByItem[item.id] ?: emptyList()
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (bulkSelectionMode) {
                                Checkbox(
                                    checked = item.id in selectedBulkItemIds,
                                    onCheckedChange = { checked ->
                                        selectedBulkItemIds = if (checked) selectedBulkItemIds + item.id else selectedBulkItemIds - item.id
                                    }
                                )
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                InventoryItemCard(
                                    item = item,
                                    batches = itemBatches,
                                    cartQuantity = cartQuantityByItemId[item.id] ?: 0,
                                    onSelect = {
                                        if (!bulkSelectionMode) {
                                            selectedItemForDetail = item
                                        } else {
                                            selectedBulkItemIds = if (item.id in selectedBulkItemIds) selectedBulkItemIds - item.id else selectedBulkItemIds + item.id
                                        }
                                    },
                                    onAddToCart = {
                                        if (item.stockQuantity <= 0) {
                                            Toast.makeText(context, "Item out of stock", Toast.LENGTH_SHORT).show()
                                        } else {
                                            onAddToCart(item)
                                            Toast.makeText(context, "Added " + item.name + " to dispense", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onQuickAdjust = { itemForAdjustDialog = item },
                                    onQuickReceive = { itemForReceiveDialog = item }
                                )
                            }
                        }
                    }

                    // Bottom clearance
                    item {
                        Spacer(modifier = Modifier.height(20.dp))
                    }
                }
            }
        }
    }

    if (showFilterDialog) {
        FilterStockDialog(
            selectedAttentionFilter = selectedAttentionFilter,
            onAttentionFilterSelected = { selectedAttentionFilter = it },
            onClear = {
                selectedAttentionFilter = AttentionFilter.ALL
                selectedCategory = null
                searchQuery = ""
            },
            onDismiss = { showFilterDialog = false }
        )
    }

    if (showAddStockDialog) {
        AddStockDialog(
            onDismiss = { showAddStockDialog = false },
            onFromCatalogue = {
                showAddStockDialog = false
                showMasterCatalogueDialog = true
            },
            onManual = {
                showAddStockDialog = false
                onAddNewProduct()
            }
        )
    }

    if (showIngredientIntelligence) {
        IngredientIntelligenceDialog(
            inventory = inventory,
            catalogue = canonicalProducts,
            onDismiss = { showIngredientIntelligence = false }
        )
    }

    if (showMasterCatalogueDialog) {
        MasterCatalogueImportDialog(
            products = canonicalProducts,
            inventory = inventory,
            isImporting = isImportingCatalogue,
            onDismiss = { if (!isImportingCatalogue) showMasterCatalogueDialog = false },
            onImport = { selected ->
                isImportingCatalogue = true
                viewModel.importMasterCatalogueMemberships(selected) { success, msg ->
                    isImportingCatalogue = false
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    if (success) showMasterCatalogueDialog = false
                }
            }
        )
    }

    // -------------------------------------------------------------
    // MODAL DIALOGS: Receive, Adjust, Reconcile, Transfer
    // -------------------------------------------------------------

    // 1. Receive Stock Dialog
    itemForReceiveDialog?.let { item ->
        ReceiveStockDialog(
            item = item,
            batches = batchesByItem[item.id] ?: emptyList(),
            onDismiss = { itemForReceiveDialog = null },
            onConfirm = { qty, batchNumber, expiryDate, supplier, costPrice, sellingPrice, notes, onResult ->
                viewModel.receiveStockBatch(
                    item = item,
                    quantity = qty,
                    batchNumber = batchNumber,
                    expiryDate = expiryDate,
                    supplier = supplier,
                    costPrice = costPrice,
                    price = sellingPrice,
                    notes = notes
                ) { success, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    onResult(success, msg)
                    if (success) {
                        itemForReceiveDialog = null
                    }
                }
            }
        )
    }

    // 2. Adjust Stock Dialog
    itemForAdjustDialog?.let { item ->
        AdjustStockDialog(
            item = item,
            batches = batchesByItem[item.id] ?: emptyList(),
            onDismiss = { itemForAdjustDialog = null },
            onConfirm = { newQuantity, reason, targetBatchId, targetBatchGlobalId ->
                viewModel.updateStockLevel(
                    item = item,
                    newQuantity = newQuantity,
                    reason = reason,
                    targetBatchId = targetBatchId,
                    targetBatchGlobalId = targetBatchGlobalId
                )
                Toast.makeText(context, "Stock level adjusted for ${item.name}", Toast.LENGTH_SHORT).show()
                itemForAdjustDialog = null
            }
        )
    }

    // 3. Reconcile Stock Dialog
    itemForReconcileDialog?.let { item ->
        ReconcileStockDialog(
            item = item,
            batches = batchesByItem[item.id] ?: emptyList(),
            onDismiss = { itemForReconcileDialog = null },
            onConfirm = { verifiedQuantity, reason, targetBatchId, targetBatchGlobalId ->
                viewModel.reconcileItemStock(
                    item = item,
                    verifiedQuantity = verifiedQuantity,
                    reason = reason,
                    targetBatchId = targetBatchId,
                    targetBatchGlobalId = targetBatchGlobalId
                )
                Toast.makeText(context, "Cycle count recorded for ${item.name}", Toast.LENGTH_SHORT).show()
                itemForReconcileDialog = null
            }
        )
    }

    // 4. Branch Transfer Dialog
    itemForTransferDialog?.let { item ->
        TransferStockDialog(
            item = item,
            currentBranchName = branchName ?: "Current Branch",
            destinationBranches = destinationBranches,
            onDismiss = { itemForTransferDialog = null },
            onConfirm = { quantity, destinationBranch, reason ->
                viewModel.performBranchTransfer(
                    item = item,
                    quantity = quantity,
                    destinationBranch = destinationBranch,
                    reason = reason
                )
                Toast.makeText(context, "Initiated transfer of $quantity units of ${item.name}", Toast.LENGTH_SHORT).show()
                itemForTransferDialog = null
            }
        )
    }
}


@Composable
private fun AddStockDialog(
    onDismiss: () -> Unit,
    onFromCatalogue: () -> Unit,
    onManual: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Stock") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Choose how this product should be added to this pharmacy's stock.",
                    style = CarefluxTheme.typography.body,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                OutlinedButton(onClick = onFromCatalogue, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text("From Careflux Catalogue", fontWeight = FontWeight.Medium)
                        Text(
                            "Select an existing canonical product.",
                            style = CarefluxTheme.typography.metadata,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                }
                OutlinedButton(onClick = onManual, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text("Add manually", fontWeight = FontWeight.Medium)
                        Text(
                            "Create a pharmacy-specific product.",
                            style = CarefluxTheme.typography.metadata,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}


@Composable
private fun FilterStockDialog(
    selectedAttentionFilter: AttentionFilter,
    onAttentionFilterSelected: (AttentionFilter) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Filter Stock") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Show products that need attention.",
                    style = CarefluxTheme.typography.body,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                AttentionFilter.values().forEach { filter ->
                    val selected = selectedAttentionFilter == filter
                    FilterChip(
                        selected = selected,
                        onClick = { onAttentionFilterSelected(filter) },
                        label = {
                            Text(
                                filter.label,
                                style = CarefluxTheme.typography.body,
                                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = CarefluxTheme.colors.primary,
                            selectedLabelColor = CarefluxTheme.colors.onPrimary,
                            containerColor = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.4f)
                        )
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
        dismissButton = {
            TextButton(onClick = onClear) { Text("Clear") }
        }
    )
}
