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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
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
import com.example.data.Supplier
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSearchField
import com.example.ui.components.surfaces.CarefluxCard
import com.example.ui.theme.CarefluxTheme

/**
 * Suppliers operational directory list view with search, active/inactive filter, and contact info.
 */
@Composable
fun SuppliersView(
    suppliers: List<Supplier>,
    isLoading: Boolean,
    branchName: String,
    onSelectSupplier: (Supplier) -> Unit,
    onCreateSupplierClick: () -> Unit,
    modifier: Modifier = Modifier,
    outboxRecords: List<com.example.data.sync.SyncOutboxRecord> = emptyList(),
    errorMessage: String? = null,
    onRetry: (() -> Unit)? = null
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var statusFilter by rememberSaveable { mutableStateOf("ACTIVE") } // ALL, ACTIVE, INACTIVE

    val normalizedQuery = searchQuery.trim()
    val filteredSuppliers = remember(suppliers, normalizedQuery, statusFilter) {
        suppliers.filter { supplier ->
            val matchesStatus = when (statusFilter) {
                "ACTIVE" -> supplier.isActive
                "INACTIVE" -> !supplier.isActive
                else -> true
            }
            val matchesQuery = normalizedQuery.isBlank() ||
                supplier.name.contains(normalizedQuery, ignoreCase = true) ||
                supplier.contactPerson.contains(normalizedQuery, ignoreCase = true) ||
                supplier.phone.contains(normalizedQuery, ignoreCase = true) ||
                supplier.email.contains(normalizedQuery, ignoreCase = true)
            matchesStatus && matchesQuery
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("suppliers_view")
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
                    text = "Suppliers Directory",
                    style = CarefluxTheme.typography.screenTitle,
                    fontWeight = FontWeight.Bold,
                    color = CarefluxTheme.colors.onSurface
                )
                Text(
                    text = "Registered medical vendors and terms for $branchName",
                    style = CarefluxTheme.typography.bodySmall,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }

            CarefluxButton(
                text = "New Supplier",
                onClick = onCreateSupplierClick,
                icon = Icons.Default.Add,
                testTag = "new_supplier_button"
            )
        }

        // Search Field
        CarefluxSearchField(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search supplier, contact, phone...",
            testTag = "supplier_search_field",
            modifier = Modifier.padding(bottom = 8.dp)
        )

        // Status Filter Chips
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
                .testTag("supplier_filter_row"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 2.dp)
        ) {
            val filters = listOf(
                "ACTIVE" to "Active",
                "ALL" to "All",
                "INACTIVE" to "Inactive"
            )
            items(filters) { (key, label) ->
                val isSelected = statusFilter == key
                val count = when (key) {
                    "ACTIVE" -> suppliers.count { it.isActive }
                    "INACTIVE" -> suppliers.count { !it.isActive }
                    else -> suppliers.size
                }

                FilterChip(
                    selected = isSelected,
                    onClick = { statusFilter = key },
                    label = {
                        Text(
                            text = "$label ($count)",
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
                        .testTag("supplier_filter_$key")
                )
            }
        }

        // Content Area
        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("suppliers_loading_state"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(
                            color = CarefluxTheme.colors.primary,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Loading suppliers...",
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
                        .testTag("suppliers_error_state")
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "Failed to load suppliers",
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
                                testTag = "retry_suppliers_button"
                            )
                        }
                    }
                }
            }
            suppliers.isEmpty() && searchQuery.isBlank() && statusFilter == "ACTIVE" -> {
                SuppliersEmptyState(
                    onCreateSupplierClick = onCreateSupplierClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            }
            filteredSuppliers.isEmpty() -> {
                SuppliersNoResultsState(
                    query = searchQuery,
                    filter = statusFilter,
                    onClearFilters = {
                        searchQuery = ""
                        statusFilter = "ALL"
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
                        .testTag("suppliers_list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    items(filteredSuppliers, key = { it.id }) { supplier ->
                        SupplierCard(
                            supplier = supplier,
                            outboxRecords = outboxRecords,
                            onClick = { onSelectSupplier(supplier) }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Individual card item for a Supplier.
 */
@Composable
fun SupplierCard(
    supplier: Supplier,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    outboxRecords: List<com.example.data.sync.SyncOutboxRecord> = emptyList()
) {
    val statusLabel = if (supplier.isActive) "Active" else "Inactive"
    val statusContainer = if (supplier.isActive) CarefluxTheme.colors.syncSyncedContainer else CarefluxTheme.colors.secondaryContainer
    val statusContent = if (supplier.isActive) CarefluxTheme.colors.syncSynced else CarefluxTheme.colors.onSecondaryContainer

    val syncState = ProcurementSyncPresentation.resolveSupplierSyncState(supplier.globalId, outboxRecords)

    CarefluxCard(
        onClick = onClick,
        modifier = modifier
            .testTag("supplier_card_${supplier.id}")
            .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            // Top Row: Supplier Name + Badges
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Business,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = supplier.name,
                        style = CarefluxTheme.typography.subheading,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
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
                                .testTag("supplier_sync_badge_${supplier.id}")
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

                    Box(
                        modifier = Modifier
                            .clip(CarefluxTheme.shapes.badge)
                            .background(statusContainer)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .semantics {
                                contentDescription = "Vendor Status: $statusLabel"
                                liveRegion = LiveRegionMode.Polite
                            }
                            .testTag("supplier_status_badge_${supplier.id}")
                    ) {
                        Text(
                            text = statusLabel,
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

            // Contact Person & Phone
            if (supplier.contactPerson.isNotBlank() || supplier.phone.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (supplier.contactPerson.isNotBlank()) {
                        Text(
                            text = supplier.contactPerson,
                            style = CarefluxTheme.typography.body,
                            color = CarefluxTheme.colors.onSurface
                        )
                    }
                    if (supplier.contactPerson.isNotBlank() && supplier.phone.isNotBlank()) {
                        Text(
                            text = " • ",
                            style = CarefluxTheme.typography.body,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                    if (supplier.phone.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Call,
                                contentDescription = null,
                                tint = CarefluxTheme.colors.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = supplier.phone,
                                style = CarefluxTheme.typography.bodySmall,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
            }

            // Email or Address snippet
            if (supplier.email.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Email,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.onSurfaceVariant,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = supplier.email,
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
            }

            // Bottom Meta: Payment Terms + Lead Time
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.onSurfaceVariant,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Lead: ${supplier.leadTimeDays} days",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }

                Text(
                    text = "Terms: ${supplier.paymentTerms.ifBlank { "Standard" }}",
                    style = CarefluxTheme.typography.metadata.copy(fontWeight = FontWeight.Medium),
                    color = CarefluxTheme.colors.primary
                )
            }
        }
    }
}

/**
 * Empty state when no suppliers are registered in the branch.
 */
@Composable
fun SuppliersEmptyState(
    onCreateSupplierClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .testTag("suppliers_empty_state")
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
                        imageVector = Icons.Default.Business,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.primary,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "No suppliers registered",
                style = CarefluxTheme.typography.headline,
                fontWeight = FontWeight.Bold,
                color = CarefluxTheme.colors.onSurface
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "Add verified pharmaceutical vendors to begin drafting Purchase Orders and managing deliveries.",
                style = CarefluxTheme.typography.bodySmall,
                color = CarefluxTheme.colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            Spacer(modifier = Modifier.height(16.dp))

            CarefluxButton(
                text = "Register Supplier",
                onClick = onCreateSupplierClick,
                icon = Icons.Default.Add,
                testTag = "empty_register_supplier_button"
            )
        }
    }
}

/**
 * No results state when query returns zero suppliers.
 */
@Composable
fun SuppliersNoResultsState(
    query: String,
    filter: String,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .testTag("suppliers_no_results_state")
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "No matching suppliers",
                style = CarefluxTheme.typography.headline,
                fontWeight = FontWeight.Bold,
                color = CarefluxTheme.colors.onSurface
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "No suppliers matched your search query or filter.",
                style = CarefluxTheme.typography.bodySmall,
                color = CarefluxTheme.colors.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(16.dp))

            TextButton(
                onClick = onClearFilters,
                modifier = Modifier
                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                    .testTag("clear_supplier_filters_button")
            ) {
                Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Clear filters")
            }
        }
    }
}
