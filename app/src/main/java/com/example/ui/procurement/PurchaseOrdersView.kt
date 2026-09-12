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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.PurchaseOrder
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSearchField
import com.example.ui.components.surfaces.CarefluxCard
import com.example.ui.theme.CarefluxTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Purchase Orders operational list view with search, status filtering, and metrics.
 */
@Composable
fun PurchaseOrdersView(
    purchaseOrders: List<PurchaseOrder>,
    isLoading: Boolean,
    branchName: String,
    onSelectPo: (PurchaseOrder) -> Unit,
    onCreatePoClick: () -> Unit,
    modifier: Modifier = Modifier,
    outboxRecords: List<com.example.data.sync.SyncOutboxRecord> = emptyList(),
    errorMessage: String? = null,
    onRetry: (() -> Unit)? = null
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedStatusFilter by rememberSaveable { mutableStateOf("ALL") }

    val statusFilters = listOf(
        "ALL" to "All",
        PurchaseOrder.STATUS_DRAFT to "Draft",
        PurchaseOrder.STATUS_SUBMITTED to "Submitted",
        PurchaseOrder.STATUS_APPROVED to "Approved",
        PurchaseOrder.STATUS_ORDERED to "Ordered",
        PurchaseOrder.STATUS_PARTIALLY_RECEIVED to "Partially Received",
        PurchaseOrder.STATUS_RECEIVED to "Received",
        PurchaseOrder.STATUS_CLOSED to "Closed",
        PurchaseOrder.STATUS_CANCELLED to "Cancelled"
    )

    val normalizedQuery = searchQuery.trim()
    val filteredOrders = remember(purchaseOrders, normalizedQuery, selectedStatusFilter) {
        purchaseOrders.filter { po ->
            val matchesStatus = selectedStatusFilter == "ALL" || po.status.equals(selectedStatusFilter, ignoreCase = true)
            val matchesQuery = normalizedQuery.isBlank() ||
                po.poNumber.contains(normalizedQuery, ignoreCase = true) ||
                po.supplierNameSnapshot.contains(normalizedQuery, ignoreCase = true)
            matchesStatus && matchesQuery
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("purchase_orders_view")
    ) {
        // Section Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Purchase Orders",
                    style = CarefluxTheme.typography.screenTitle,
                    fontWeight = FontWeight.Bold,
                    color = CarefluxTheme.colors.onSurface
                )
                Text(
                    text = "Create, track, and receive procurement orders for $branchName",
                    style = CarefluxTheme.typography.bodySmall,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }

            CarefluxButton(
                text = "New PO",
                onClick = onCreatePoClick,
                icon = Icons.Default.Add,
                testTag = "new_purchase_order_button"
            )
        }

        // Search Field
        CarefluxSearchField(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search PO number or supplier",
            testTag = "po_search_field",
            modifier = Modifier.padding(bottom = 8.dp)
        )

        // Status Filter Chips
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
                .testTag("po_status_filter_row"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 2.dp)
        ) {
            items(statusFilters) { (statusKey, statusLabel) ->
                val isSelected = selectedStatusFilter == statusKey
                val count = if (statusKey == "ALL") {
                    purchaseOrders.size
                } else {
                    purchaseOrders.count { it.status.equals(statusKey, ignoreCase = true) }
                }

                FilterChip(
                    selected = isSelected,
                    onClick = { selectedStatusFilter = statusKey },
                    label = {
                        Text(
                            text = "$statusLabel ($count)",
                            style = CarefluxTheme.typography.caption.copy(fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = CarefluxTheme.colors.primary,
                        selectedLabelColor = CarefluxTheme.colors.onPrimary,
                        containerColor = CarefluxTheme.colors.surface,
                        labelColor = CarefluxTheme.colors.onSurface
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                        .testTag("po_filter_$statusKey")
                )
            }
        }

        // Content Area: Loading / Error / Empty / Data Present
        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("po_loading_state"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(
                            color = CarefluxTheme.colors.primary,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Loading purchase orders...",
                            style = CarefluxTheme.typography.body,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                }
            }
            errorMessage != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("po_error_state")
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "Failed to load purchase orders",
                            style = CarefluxTheme.typography.headline,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.error
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = errorMessage,
                            style = CarefluxTheme.typography.bodySmall,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                        if (onRetry != null) {
                            Spacer(modifier = Modifier.height(12.dp))
                            CarefluxButton(
                                text = "Retry",
                                onClick = onRetry,
                                testTag = "retry_po_button"
                            )
                        }
                    }
                }
            }
            purchaseOrders.isEmpty() && searchQuery.isBlank() && selectedStatusFilter == "ALL" -> {
                PurchaseOrdersEmptyState(
                    onCreatePoClick = onCreatePoClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            }
            filteredOrders.isEmpty() -> {
                PurchaseOrdersNoResultsState(
                    query = searchQuery,
                    statusFilter = selectedStatusFilter,
                    onClearFilters = {
                        searchQuery = ""
                        selectedStatusFilter = "ALL"
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            }
            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("purchase_orders_list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    items(filteredOrders, key = { it.id }) { po ->
                        PurchaseOrderCard(
                            po = po,
                            outboxRecords = outboxRecords,
                            onClick = { onSelectPo(po) }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Individual card item for a Purchase Order in the list.
 */
@Composable
fun PurchaseOrderCard(
    po: PurchaseOrder,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    outboxRecords: List<com.example.data.sync.SyncOutboxRecord> = emptyList()
) {
    val dateFormatted = remember(po.orderDate) {
        if (po.orderDate > 0) {
            SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(po.orderDate))
        } else "Not specified"
    }

    val expectedDeliveryFormatted = remember(po.expectedDeliveryDate) {
        if (po.expectedDeliveryDate > 0) {
            SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(po.expectedDeliveryDate))
        } else null
    }

    val displayStatus = PurchaseOrderStatusPresentation.toDisplayLabel(po.status)
    val statusContainer = PurchaseOrderStatusPresentation.getContainerColor(po.status)
    val statusContent = PurchaseOrderStatusPresentation.getContentColor(po.status)

    val syncState = ProcurementSyncPresentation.resolvePoSyncState(po.poGlobalId, po.clientTransactionId, outboxRecords)

    CarefluxCard(
        onClick = onClick,
        modifier = modifier
            .testTag("po_card_${po.id}")
            .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            // Top Row: PO Number + Badges
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.ReceiptLong,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = po.poNumber.ifBlank { "PO #${po.id}" },
                        style = CarefluxTheme.typography.subheading,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onSurface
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
                                .padding(horizontal = 6.dp, vertical = 3.dp)
                                .semantics {
                                    contentDescription = "Sync: ${syncState.label}"
                                    liveRegion = LiveRegionMode.Polite
                                }
                                .testTag("po_sync_badge_${po.id}")
                        ) {
                            Text(
                                text = syncState.label,
                                style = CarefluxTheme.typography.caption.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp
                                ),
                                color = syncFg
                            )
                        }
                    }

                    // Status Badge with Accessible Text Semantics
                    Box(
                        modifier = Modifier
                            .clip(CarefluxTheme.shapes.badge)
                            .background(statusContainer)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .semantics {
                                contentDescription = "Status: $displayStatus"
                                liveRegion = LiveRegionMode.Polite
                            }
                            .testTag("po_status_badge_${po.id}")
                    ) {
                        Text(
                            text = displayStatus,
                            style = CarefluxTheme.typography.caption.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            ),
                            color = statusContent
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Middle: Supplier Name
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Business,
                    contentDescription = null,
                    tint = CarefluxTheme.colors.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = po.supplierNameSnapshot.ifBlank { "Unassigned Supplier" },
                    style = CarefluxTheme.typography.body,
                    fontWeight = FontWeight.SemiBold,
                    color = CarefluxTheme.colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Bottom Row: Date & Expected Delivery & Total Value
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Ordered: $dateFormatted",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                    if (expectedDeliveryFormatted != null) {
                        Text(
                            text = "Expected: $expectedDeliveryFormatted",
                            style = CarefluxTheme.typography.metadata,
                            color = CarefluxTheme.colors.primary
                        )
                    }
                }

                Text(
                    text = if (po.totalCost > 0.0) "₦%,.2f".format(Locale.getDefault(), po.totalCost) else "₦0.00",
                    style = CarefluxTheme.typography.body.copy(fontWeight = FontWeight.Bold),
                    color = CarefluxTheme.colors.onSurface
                )
            }
        }
    }
}

/**
 * Empty state when no purchase orders exist in the current branch.
 */
@Composable
fun PurchaseOrdersEmptyState(
    onCreatePoClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .testTag("po_empty_state")
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CarefluxTheme.colors.secondaryContainer,
                modifier = Modifier.size(64.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Description,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.primary,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "No purchase orders yet",
                style = CarefluxTheme.typography.headline,
                fontWeight = FontWeight.Bold,
                color = CarefluxTheme.colors.onSurface
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "Draft your first purchase order to replenish pharmaceutical stock from verified vendors.",
                style = CarefluxTheme.typography.bodySmall,
                color = CarefluxTheme.colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            Spacer(modifier = Modifier.height(16.dp))

            CarefluxButton(
                text = "Create Purchase Order",
                onClick = onCreatePoClick,
                icon = Icons.Default.Add,
                testTag = "empty_create_po_button"
            )
        }
    }
}

/**
 * No results state when query or status filter returns zero purchase orders.
 */
@Composable
fun PurchaseOrdersNoResultsState(
    query: String,
    statusFilter: String,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .testTag("po_no_results_state")
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "No matching purchase orders",
                style = CarefluxTheme.typography.headline,
                fontWeight = FontWeight.Bold,
                color = CarefluxTheme.colors.onSurface
            )

            Spacer(modifier = Modifier.height(6.dp))

            val filterLabel = if (statusFilter != "ALL") "status '$statusFilter'" else null
            val queryLabel = if (query.isNotBlank()) "query '$query'" else null
            val criteria = listOfNotNull(queryLabel, filterLabel).joinToString(" and ")

            Text(
                text = "No purchase orders matched $criteria.",
                style = CarefluxTheme.typography.bodySmall,
                color = CarefluxTheme.colors.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(16.dp))

            TextButton(
                onClick = onClearFilters,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("clear_po_filters_button")
            ) {
                Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Clear filters")
            }
        }
    }
}
