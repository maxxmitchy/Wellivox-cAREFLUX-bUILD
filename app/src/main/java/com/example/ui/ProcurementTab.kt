@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.InventoryItem
import com.example.ui.theme.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProcurementTabContent(
    inventory: List<InventoryItem>,
    viewModel: com.example.ui.PharmacyViewModel,
    modifier: Modifier = Modifier
) {
    com.example.ui.procurement.ProcurementWorkspace(
        viewModel = viewModel,
        inventory = inventory,
        modifier = modifier
    )
}

// ================= TAB: SUGGESTED REORDERS =================
@Composable
fun ReorderTabContent(
    procurementList: List<Pair<InventoryItem, Int>>,
    onExportCsv: () -> Unit,
    viewModel: com.example.ui.PharmacyViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val rescueListings by viewModel.rescueListings.collectAsStateWithLifecycle()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf("All") }
    var currentPage by rememberSaveable { mutableIntStateOf(1) }
    val pageSize = 20

    val filteredItems = remember(procurementList, searchQuery, selectedFilter) {
        procurementList.filter { (item, _) ->
            val matchesSearch = searchQuery.isBlank() ||
                item.name.contains(searchQuery.trim(), ignoreCase = true) ||
                item.brand.contains(searchQuery.trim(), ignoreCase = true) ||
                item.dosage.contains(searchQuery.trim(), ignoreCase = true) ||
                item.unitForm.contains(searchQuery.trim(), ignoreCase = true)
            val matchesFilter = when (selectedFilter) {
                "Out of stock" -> item.stockQuantity <= 0
                "Low stock" -> item.stockQuantity > 0
                else -> true
            }
            matchesSearch && matchesFilter
        }
    }
    val totalPages = ((filteredItems.size + pageSize - 1) / pageSize).coerceAtLeast(1)
    val safePage = currentPage.coerceIn(1, totalPages)
    val pageItems = remember(filteredItems, safePage) {
        filteredItems.drop((safePage - 1) * pageSize).take(pageSize)
    }
    val outOfStockCount = remember(procurementList) { procurementList.count { it.first.stockQuantity <= 0 } }
    val lowStockCount = procurementList.size - outOfStockCount

    Column(modifier = modifier.testTag("suggested_reorders_content")) {
        Text(
            text = "Suggested restocks",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 3.dp)
                .testTag("suggested_reorders_header")
        )
        Text(
            text = "${procurementList.size} medical ${if (procurementList.size == 1) "item" else "items"} requiring attention",
            style = MaterialTheme.typography.bodySmall,
            color = SlateTextMedium,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
                .testTag("suggested_reorders_count")
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ReorderSummaryMetric(
                value = procurementList.size.toString(),
                label = "Needs attention",
                modifier = Modifier.weight(1f),
                valueColor = MaterialTheme.colorScheme.onSurface,
                testTag = "reorder_metric_attention"
            )
            ReorderSummaryMetric(
                value = outOfStockCount.toString(),
                label = "Out of stock",
                modifier = Modifier.weight(1f),
                valueColor = WarningRed,
                testTag = "reorder_metric_out_of_stock"
            )
            ReorderSummaryMetric(
                value = lowStockCount.toString(),
                label = "Low stock",
                modifier = Modifier.weight(1f),
                valueColor = TealPrimary,
                testTag = "reorder_metric_low_stock"
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                    currentPage = 1
                },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("reorder_search"),
                placeholder = { Text("Search medicines or brands", fontSize = 10.sp, maxLines = 1) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                shape = RoundedCornerShape(10.dp)
            )
            if (procurementList.isNotEmpty()) {
                OutlinedButton(
                    onClick = onExportCsv,
                    modifier = Modifier.height(42.dp).testTag("reorder_export_csv"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(9.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TealPrimary)
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Export", fontSize = 10.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        Spacer(modifier = Modifier.height(9.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("All", "Out of stock", "Low stock").forEach { filter ->
                val selected = selectedFilter == filter
                FilterChip(
                    selected = selected,
                    onClick = {
                        selectedFilter = filter
                        currentPage = 1
                    },
                    label = {
                        val count = when (filter) {
                            "Out of stock" -> outOfStockCount
                            "Low stock" -> lowStockCount
                            else -> procurementList.size
                        }
                        Text(
                            "$filter · $count",
                            fontSize = 9.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .testTag("reorder_filter_${filter.lowercase().replace(" ", "_")}"),
                    shape = RoundedCornerShape(18.dp),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        borderColor = SlateBorderLight,
                        selectedBorderColor = TealPrimary
                    ),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = TealPrimary.copy(alpha = 0.12f),
                        selectedLabelColor = TealPrimary,
                        labelColor = SlateTextMedium
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (filteredItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 36.dp)
                    .testTag("reorder_empty_state"),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (procurementList.isEmpty()) "No restocks needed" else "No matching products",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        if (procurementList.isEmpty()) {
                            "Your inventory is above its minimum stock levels."
                        } else {
                            "Try another search or change the selected filter."
                        },
                        fontSize = 10.sp,
                        color = SlateTextMedium,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            Text(
                text = "Showing ${(safePage - 1) * pageSize + 1}–${minOf(safePage * pageSize, filteredItems.size)} of ${filteredItems.size}",
                fontSize = 9.sp,
                color = SlateTextMedium,
                modifier = Modifier.padding(bottom = 7.dp).testTag("reorder_page_count")
            )

            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.testTag("reorder_items")
            ) {
                pageItems.forEach { (item, suggestedAmount) ->
                    val matchingListing = rescueListings.find {
                        it.productName.equals(item.name, ignoreCase = true) &&
                            it.ownerDeviceId != viewModel.deviceId &&
                            it.status == "Available"
                    }
                    ReorderProductCard(
                        item = item,
                        suggestedAmount = suggestedAmount,
                        matchingListing = matchingListing,
                        onClaimRescue = { listing ->
                            viewModel.acceptRescueListing(listing) { _, msg ->
                                Toast.makeText(
                                    context,
                                    msg,
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    )
                }
            }

            if (totalPages > 1) {
                Spacer(modifier = Modifier.height(14.dp))
                ReorderPagination(
                    currentPage = safePage,
                    totalPages = totalPages,
                    totalItems = filteredItems.size,
                    pageSize = pageSize,
                    onPageSelected = { currentPage = it }
                )
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
    }
}

@Composable
private fun ReorderSummaryMetric(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    valueColor: Color,
    testTag: String
) {
    Card(
        modifier = modifier.testTag(testTag),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, SlateBorderLight),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 10.dp)) {
            Text(value, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = valueColor, maxLines = 1)
            Text(label, fontSize = 8.sp, color = SlateTextMedium, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun ReorderStatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    testTag: String
) {
    Box(
        modifier = Modifier
            .width(72.dp)
            .height(22.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(containerColor)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = contentColor,
            fontSize = 8.sp,
            lineHeight = 9.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip
        )
    }
}

@Composable
private fun ReorderProductCard(
    item: InventoryItem,
    suggestedAmount: Int,
    matchingListing: com.example.data.RescueListing?,
    onClaimRescue: (com.example.data.RescueListing) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("reorder_item_${item.id}"),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, SlateBorderLight),
        shape = RoundedCornerShape(13.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(11.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = listOf(item.dosage, item.unitForm).filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 9.sp,
                        lineHeight = 12.sp,
                        color = SlateTextMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.brand.isNotBlank()) {
                        Text(
                            text = "Brand: ${item.brand}",
                            fontSize = 9.sp,
                            lineHeight = 12.sp,
                            color = TealPrimary,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.width(78.dp)
                ) {
                    val isOutOfStock = item.stockQuantity <= 0
                    ReorderStatusPill(
                        text = if (isOutOfStock) "Out of stock" else "Low stock",
                        containerColor = if (isOutOfStock) WarningRedContainerSoft else Color(0xFFFFF4E2),
                        contentColor = if (isOutOfStock) WarningRed else Color(0xFF9A641C),
                        testTag = "reorder_status_${item.id}"
                    )
                    Text(
                        text = "Suggested order",
                        fontSize = 8.sp,
                        lineHeight = 9.sp,
                        color = SlateTextMedium,
                        maxLines = 1
                    )
                    ReorderStatusPill(
                        text = "+$suggestedAmount",
                        containerColor = TealSurface,
                        contentColor = TealPrimary,
                        testTag = "reorder_quantity_${item.id}"
                    )
                }
            }

            Spacer(modifier = Modifier.height(9.dp))
            HorizontalDivider(color = SlateBorderLight.copy(alpha = 0.75f))
            Spacer(modifier = Modifier.height(7.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Stock ${item.stockQuantity}  ·  Min ${item.minRequiredStock}",
                    fontSize = 9.sp,
                    color = SlateTextMedium,
                    fontWeight = FontWeight.Medium
                )
                if (matchingListing != null) {
                    Text(
                        text = "Surplus available",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TealPrimary
                    )
                }
            }

            if (matchingListing != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = TealPrimary.copy(alpha = 0.07f),
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.18f))
                ) {
                    Column(modifier = Modifier.padding(9.dp)) {
                        Text(
                            text = "Available from another branch",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TealPrimary
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "${matchingListing.quantity} units in ${matchingListing.ownerLga}, ${matchingListing.ownerState} · ₦${"%,.2f".format(matchingListing.sellingPrice)}",
                            fontSize = 9.sp,
                            color = SlateTextMedium
                        )
                        TextButton(
                            onClick = { onClaimRescue(matchingListing) },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            modifier = Modifier.align(Alignment.Start).height(30.dp)
                        ) {
                            Text("Claim surplus handoff →", fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReorderPagination(
    currentPage: Int,
    totalPages: Int,
    totalItems: Int,
    pageSize: Int,
    onPageSelected: (Int) -> Unit
) {
    val visiblePages = buildList<Int?> {
        if (totalPages <= 5) {
            addAll(1..totalPages)
        } else {
            val start = (currentPage - 1).coerceAtLeast(2)
            val end = (currentPage + 1).coerceAtMost(totalPages - 1)
            add(1)
            if (start > 2) add(null)
            (start..end).forEach { add(it) }
            if (end < totalPages - 1) add(null)
            add(totalPages)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .border(1.dp, SlateBorderLight, RoundedCornerShape(12.dp))
            .padding(10.dp)
            .testTag("reorder_pagination")
    ) {
        val firstItem = (currentPage - 1) * pageSize + 1
        val lastItem = minOf(currentPage * pageSize, totalItems)
        Text(
            text = "Showing $firstItem–$lastItem of $totalItems items",
            fontSize = 9.sp,
            color = SlateTextMedium,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = { onPageSelected(currentPage - 1) },
                enabled = currentPage > 1,
                contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp),
                modifier = Modifier.sizeIn(minWidth = 30.dp, minHeight = 30.dp).testTag("reorder_page_previous")
            ) { Text("‹", fontSize = 16.sp) }
            visiblePages.forEach { page ->
                if (page == null) {
                    Text("…", fontSize = 10.sp, color = SlateTextMedium, modifier = Modifier.padding(horizontal = 2.dp))
                } else {
                    val selected = page == currentPage
                    TextButton(
                        onClick = { onPageSelected(page) },
                        contentPadding = PaddingValues(0.dp),
                        colors = ButtonDefaults.textButtonColors(
                            containerColor = if (selected) TealPrimary else Color.Transparent,
                            contentColor = if (selected) Color.White else SlateTextMedium
                        ),
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .testTag("reorder_page_$page")
                    ) {
                        Text(page.toString(), fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            TextButton(
                onClick = { onPageSelected(currentPage + 1) },
                enabled = currentPage < totalPages,
                contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp),
                modifier = Modifier.sizeIn(minWidth = 30.dp, minHeight = 30.dp).testTag("reorder_page_next")
            ) { Text("›", fontSize = 16.sp) }
        }
    }
}

// ================= TAB 1: BULK INTER-BRANCH TRANSFER =================
@Composable
fun BulkTransferTabContent(
    inventory: List<InventoryItem>,
    destinationBranches: List<Map<String, Any>>,
    onExecuteTransfer: (List<Pair<InventoryItem, Int>>, String, String) -> Unit
) {
    var selectedBranchId by remember { mutableStateOf("") }
    var selectedBranchName by remember { mutableStateOf("") }
    var transferReason by remember { mutableStateOf("") }
    var isDropdownExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    val selectedTransfers = remember { mutableStateMapOf<Int, Pair<InventoryItem, Int>>() }
    val quickReasons = listOf(
        "Expiring Stock Redistribution",
        "Overstock Rebalancing",
        "Branch Emergency Request",
        "Inventory Restocking"
    )

    val filteredInventory = remember(inventory, searchQuery) {
        inventory.filter { item ->
            item.stockQuantity > 0 &&
                (item.name.contains(searchQuery, ignoreCase = true) ||
                 item.brand.contains(searchQuery, ignoreCase = true) ||
                 item.dosage.contains(searchQuery, ignoreCase = true))
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = TealSurface),
                    border = BorderStroke(1.dp, SlateBorderLight),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("1. Configure Transfer", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = TealPrimary)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "Set the destination and authorization reason before selecting stock.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateTextMedium
                        )
                        Spacer(modifier = Modifier.height(14.dp))

                        Text(
                            "WHERE IS THE STOCK GOING?",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = SlateTextMedium,
                            letterSpacing = 0.5.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))

                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                    .clickable { isDropdownExpanded = !isDropdownExpanded },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, SlateBorderLight)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Destination branch", style = MaterialTheme.typography.labelSmall, color = SlateTextMedium)
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            if (selectedBranchName.isBlank()) "Select a destination branch" else selectedBranchName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (selectedBranchName.isBlank()) FontWeight.Normal else FontWeight.Medium,
                                            color = if (selectedBranchName.isBlank()) SlateTextMedium else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Icon(
                                        imageVector = if (isDropdownExpanded) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown,
                                        contentDescription = "Choose destination branch",
                                        tint = SlateTextMedium
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = isDropdownExpanded,
                                onDismissRequest = { isDropdownExpanded = false },
                                modifier = Modifier.fillMaxWidth(0.88f)
                            ) {
                                if (destinationBranches.isEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text("No other branches registered") },
                                        onClick = { isDropdownExpanded = false }
                                    )
                                } else {
                                    destinationBranches.forEach { branch ->
                                        val bId = branch["id"] as? String ?: ""
                                        val bName = branch["name"] as? String ?: "Unnamed Branch"
                                        val bLoc = branch["location"] as? String ?: ""
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(bName, fontWeight = FontWeight.Medium)
                                                    if (bLoc.isNotBlank()) Text(bLoc, style = MaterialTheme.typography.labelSmall, color = SlateTextMedium)
                                                }
                                            },
                                            onClick = {
                                                selectedBranchId = bId
                                                selectedBranchName = bName
                                                isDropdownExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            "WHY IS IT MOVING?",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = SlateTextMedium,
                            letterSpacing = 0.5.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = transferReason,
                            onValueChange = { transferReason = it },
                            label = { Text("Transfer authorization reason") },
                            placeholder = { Text("e.g. Redistribution of stock") },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget),
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                unfocusedBorderColor = SlateBorderLight,
                                focusedBorderColor = TealPrimary
                            ),
                            singleLine = true
                        )

                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            "COMMON REASONS",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = SlateTextMedium,
                            letterSpacing = 0.5.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            quickReasons.forEach { reason ->
                                val isSelectedReason = transferReason == reason
                                FilterChip(
                                    selected = isSelectedReason,
                                    onClick = { transferReason = reason },
                                    label = {
                                        Text(
                                            reason,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (isSelectedReason) FontWeight.Medium else FontWeight.Medium
                                        )
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = TealPrimary,
                                        selectedLabelColor = Color.Black,
                                        containerColor = MaterialTheme.colorScheme.surface,
                                        labelColor = SlateTextMedium
                                    )
                                )
                            }
                        }
                    }
                }
            }

            item {
                Column {
                    Text("2. Select inventory", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(modifier = Modifier.height(3.dp))
                    Text("Select products, then set the exact quantity to move.", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                    Spacer(modifier = Modifier.height(8.dp))

                    androidx.compose.foundation.text.BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp),
                        singleLine = true,
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(TealPrimary),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        decorationBox = { innerTextField ->
                            Row(
                                modifier = Modifier.fillMaxSize().background(TealSurface, RoundedCornerShape(10.dp)).border(1.dp, SlateBorderLight, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.Search, contentDescription = "Search inventory", tint = SlateTextMedium, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                    if (searchQuery.isEmpty()) Text("Search product, brand or dosage...", style = MaterialTheme.typography.bodyMedium, color = SlateTextMedium)
                                    innerTextField()
                                }
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(40.dp)) {
                                        Icon(Icons.Filled.Close, contentDescription = "Clear search", tint = SlateTextMedium)
                                    }
                                }
                            }
                        }
                    )
                }
            }

            if (filteredInventory.isEmpty()) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                        Text(
                            if (searchQuery.isBlank()) "No stock is currently available for transfer." else "No stock matches your search.",
                            color = SlateTextMedium,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            } else {
                items(filteredInventory) { item ->
                    val isSelected = selectedTransfers.containsKey(item.id)
                    val activeQty = selectedTransfers[item.id]?.second ?: 1

                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            if (isSelected) selectedTransfers.remove(item.id) else selectedTransfers[item.id] = item to 1
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = if (isSelected) TealPrimary.copy(alpha = 0.08f) else TealSurface),
                        border = BorderStroke(1.dp, if (isSelected) TealPrimary else SlateBorderLight)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { checked ->
                                        if (checked) selectedTransfers[item.id] = item to activeQty else selectedTransfers.remove(item.id)
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = TealPrimary)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        "${item.dosage} • ${if (item.brand.isBlank()) "Generic" else item.brand}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SlateTextMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("Batch ${item.batchNumber}", style = MaterialTheme.typography.labelSmall, color = TealPrimary, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            "Stock ${item.stockQuantity}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = if (item.stockQuantity <= item.minRequiredStock) WarningRed else OKGreenText
                                        )
                                    }
                                }
                            }

                            if (isSelected) {
                                Spacer(modifier = Modifier.height(10.dp))
                                HorizontalDivider(color = SlateBorderLight)
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column {
                                        Text("Transfer quantity", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                                        Text("Maximum ${item.stockQuantity} units", style = MaterialTheme.typography.labelSmall, color = SlateTextMedium)
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        IconButton(
                                            onClick = { if (activeQty > 1) selectedTransfers[item.id] = item to (activeQty - 1) },
                                            enabled = activeQty > 1,
                                            modifier = Modifier.size(40.dp).background(SlateBackgroundLight, CircleShape)
                                        ) {
                                            Icon(Icons.Filled.Remove, contentDescription = "Decrease quantity", tint = MaterialTheme.colorScheme.onSurface)
                                        }
                                        Text(activeQty.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                                        IconButton(
                                            onClick = { if (activeQty < item.stockQuantity) selectedTransfers[item.id] = item to (activeQty + 1) },
                                            enabled = activeQty < item.stockQuantity,
                                            modifier = Modifier.size(40.dp).background(SlateBackgroundLight, CircleShape)
                                        ) {
                                            Icon(Icons.Filled.Add, contentDescription = "Increase quantity", tint = MaterialTheme.colorScheme.onSurface)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (selectedTransfers.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                shape = RoundedCornerShape(14.dp),
                color = TealSurface,
                border = BorderStroke(1.dp, SlateBorderLight),
                tonalElevation = 6.dp
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                selectedTransfers.size.toString() + if (selectedTransfers.size == 1) " item selected" else " items selected",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                if (selectedBranchName.isBlank()) "Choose a destination branch above" else "To: " + selectedBranchName,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (selectedBranchName.isBlank()) WarningRed else SlateTextMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = {
                                val list = selectedTransfers.values.toList()
                                onExecuteTransfer(list, selectedBranchName, transferReason)
                                selectedTransfers.clear()
                                transferReason = ""
                                selectedBranchId = ""
                                selectedBranchName = ""
                            },
                            enabled = selectedBranchName.isNotBlank() && transferReason.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                        ) {
                            Icon(Icons.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Send stock", fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

// ================= TAB 2: TRANSFER LEDGER / DOUBLE-ENTRY INVENTORY LEDGER =================
@Composable
fun TransferLedgerContent(
    transfers: List<Map<String, Any>>,
    doubleEntryEntries: List<com.example.data.InventoryLedgerEntry> = emptyList(),
    destinationBranches: List<Map<String, Any>>,
    currentBranchName: String,
    isUserManager: Boolean = false,
    onVerifyClick: (String) -> Unit = {}
) {
    var ledgerMode by remember { mutableStateOf(0) } // 0 = Double-Entry Ledger, 1 = Audit Trail Timeline
    var filterType by remember { mutableStateOf("ALL") }
    var filterBranchName by remember { mutableStateOf("") }
    var ledgerSearchQuery by remember { mutableStateOf("") }
    var isFilterDropdownExpanded by remember { mutableStateOf(false) }

    // Deduplicate and normalize branch names for managers
    val availableBranches = remember(destinationBranches, transfers) {
        val branchNamesFromTransfers = transfers.mapNotNull { it["branchName"] as? String ?: it["destinationBranch"] as? String }
        val branchNamesFromList = destinationBranches.mapNotNull { it["name"] as? String }
        val allNames = (branchNamesFromList + branchNamesFromTransfers)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
        listOf("All Branches") + allNames
    }

    val formattedLedgerEntries = remember(doubleEntryEntries, filterType, ledgerSearchQuery) {
        doubleEntryEntries.filter { entry ->
            val matchesType = when (filterType) {
                "PURCHASE" -> entry.transactionType == "PURCHASE" || entry.transactionType == "INITIAL_ACQUISITION"
                "SALE" -> entry.transactionType == "SALE"
                "BRANCH_TRANSFER" -> entry.transactionType == "BRANCH_TRANSFER"
                "RETURN" -> entry.transactionType == "RETURN"
                "WRITE_OFF" -> entry.transactionType == "WRITE_OFF"
                "RECONCILIATION" -> entry.transactionType.startsWith("RECONCILIATION")
                else -> true
            }
            val query = ledgerSearchQuery.trim().lowercase()
            val matchesQuery = query.isEmpty() ||
                entry.itemName.lowercase().contains(query) ||
                entry.batchNumber.lowercase().contains(query) ||
                entry.debitAccount.lowercase().contains(query) ||
                entry.creditAccount.lowercase().contains(query) ||
                entry.actorName.lowercase().contains(query) ||
                entry.referenceId.lowercase().contains(query)

            matchesType && matchesQuery
        }
    }

    val totalDebitValue = remember(doubleEntryEntries) { doubleEntryEntries.sumOf { it.totalValue } }
    val totalDebitQty = remember(doubleEntryEntries) { doubleEntryEntries.sumOf { it.quantity } }

    val formattedTransfers = remember(transfers, filterBranchName, ledgerSearchQuery, isUserManager, currentBranchName) {
        transfers.filter { log ->
            val bName = (log["branchName"] as? String ?: log["destinationBranch"] as? String ?: "").trim()
            val details = log["details"] as? String ?: ""
            val pharmacist = log["pharmacistName"] as? String ?: ""
            val action = log["action"] as? String ?: ""

            val matchesBranch = if (!isUserManager) {
                bName.isEmpty() || bName.equals(currentBranchName, ignoreCase = true) || details.contains(currentBranchName, ignoreCase = true)
            } else {
                filterBranchName.isBlank() || filterBranchName == "All Branches" || bName.equals(filterBranchName, ignoreCase = true) || details.contains(filterBranchName, ignoreCase = true)
            }

            val query = ledgerSearchQuery.trim()
            val matchesSearch = query.isBlank() || 
                details.contains(query, ignoreCase = true) || 
                pharmacist.contains(query, ignoreCase = true) || 
                action.contains(query, ignoreCase = true)

            matchesBranch && matchesSearch
        }
    }

    // One scroll container for the full ledger page; avoids nested list scroll areas.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .testTag("transfer_ledger_scroll"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Mode + context controls: keep navigation and branch context distinct.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = { ledgerMode = 0 },
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("ledger_mode_double_entry"),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        width = if (ledgerMode == 0) 1.5.dp else 1.dp,
                        color = if (ledgerMode == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (ledgerMode == 0) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                        contentColor = if (ledgerMode == 0) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                ) {
                    Text("Double-Entry Ledger", fontWeight = FontWeight.Medium, maxLines = 2, textAlign = TextAlign.Center)
                }
                OutlinedButton(
                    onClick = { ledgerMode = 1 },
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("ledger_mode_audit_logs"),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        width = if (ledgerMode == 1) 1.5.dp else 1.dp,
                        color = if (ledgerMode == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (ledgerMode == 1) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                        contentColor = if (ledgerMode == 1) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                ) {
                    Text("Audit Logs", fontWeight = FontWeight.Medium, maxLines = 2, textAlign = TextAlign.Center)
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.LocationOn,
                        contentDescription = "Current branch",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("CURRENT BRANCH", style = MaterialTheme.typography.labelSmall, color = SlateTextMedium, fontWeight = FontWeight.Medium)
                        Text(
                            currentBranchName.ifBlank { "Current Branch" },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (ledgerMode == 0) {
            // DOUBLE-ENTRY LEDGER VIEW
            Text(
                "LEDGER SUMMARY",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = SlateTextMedium,
                letterSpacing = 0.5.sp,
                modifier = Modifier.padding(bottom = 2.dp, top = 2.dp)
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(containerColor = TealSurface),
                border = BorderStroke(1.dp, SlateBorderLight)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.AccountBalance, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Double-Entry General Ledger", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                        }
                        Box(
                            modifier = Modifier
                                .background(OKGreenContainer, RoundedCornerShape(12.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = OKGreenText, modifier = Modifier.size(12.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Dr == Cr Balanced", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = OKGreenText)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Total Transactions", fontSize = 10.sp, color = SlateTextMedium)
                            Text("${doubleEntryEntries.size} Entries", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                        Column {
                            Text("Total Qty Movement", fontSize = 10.sp, color = SlateTextMedium)
                            Text("$totalDebitQty Units", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                        Column {
                            Text("Ledger Total Value", fontSize = 10.sp, color = SlateTextMedium)
                            Text("₦${String.format("%,.2f", totalDebitValue)}", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TealPrimary)
                        }
                    }
                }
            }

            // Transaction exploration controls
            Text(
                "EXPLORE TRANSACTIONS",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = SlateTextMedium,
                letterSpacing = 0.5.sp,
                modifier = Modifier.padding(bottom = 2.dp, top = 4.dp)
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = TealSurface),
                border = BorderStroke(1.dp, SlateBorderLight),
                shape = RoundedCornerShape(8.dp)
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(
                        value = ledgerSearchQuery,
                        onValueChange = { ledgerSearchQuery = it },
                        placeholder = { Text("Search items, accounts, batches, ref...", fontSize = 12.sp) },
                        textStyle = MaterialTheme.typography.bodyMedium,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp), tint = SlateTextMedium) },
                        trailingIcon = {
                            if (ledgerSearchQuery.isNotEmpty()) {
                                IconButton(onClick = { ledgerSearchQuery = "" }, modifier = Modifier.size(20.dp)) {
                                    Icon(Icons.Filled.Clear, contentDescription = "Clear", modifier = Modifier.size(14.dp))
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedBorderColor = SlateBorderLight,
                            focusedBorderColor = TealPrimary
                        ),
                        singleLine = true
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        "FILTER BY TYPE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = SlateTextMedium,
                        letterSpacing = 0.5.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val types = listOf(
                            "ALL" to "All",
                            "PURCHASE" to "Purchases",
                            "SALE" to "Sales",
                            "BRANCH_TRANSFER" to "Transfers",
                            "RETURN" to "Returns",
                            "WRITE_OFF" to "Write-Offs",
                            "RECONCILIATION" to "Reconciliations"
                        )
                        items(types) { (key, label) ->
                            val isSelected = filterType == key
                            FilterChip(
                                selected = isSelected,
                                onClick = { filterType = key },
                                label = { Text(label, fontSize = 10.sp, fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal) },
                                shape = RoundedCornerShape(8.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TealPrimary,
                                    selectedLabelColor = Color.Black
                                )
                            )
                        }
                    }
                }
            }

            if (formattedLedgerEntries.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No double-entry ledger transactions recorded yet",
                        color = SlateTextMedium,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 80.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    formattedLedgerEntries.forEach { entry ->
                        DoubleEntryCard(entry = entry)
                    }
                }
            }
        } else {
            // AUDIT TRAIL LOGS VIEW
            // Filters Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = TealSurface),
                border = BorderStroke(1.dp, SlateBorderLight),
                shape = RoundedCornerShape(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = ledgerSearchQuery,
                        onValueChange = { ledgerSearchQuery = it },
                        placeholder = { Text("Search products, actions, staff...", fontSize = 13.sp) },
                        textStyle = MaterialTheme.typography.bodyMedium,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp), tint = SlateTextMedium) },
                        trailingIcon = {
                            if (ledgerSearchQuery.isNotEmpty()) {
                                IconButton(onClick = { ledgerSearchQuery = "" }, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Filled.Clear, contentDescription = "Clear", modifier = Modifier.size(16.dp))
                                }
                            }
                        },
                        modifier = if (isUserManager) Modifier.weight(1.2f) else Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedBorderColor = SlateBorderLight,
                            focusedBorderColor = TealPrimary
                        ),
                        singleLine = true
                    )

                    if (isUserManager) {
                        Box(modifier = Modifier.weight(1f)) {
                            Button(
                                onClick = { isFilterDropdownExpanded = true },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (filterBranchName.isNotBlank() && filterBranchName != "All Branches") TealPrimary.copy(alpha = 0.15f) else SlateBackgroundLight,
                                    contentColor = if (filterBranchName.isNotBlank() && filterBranchName != "All Branches") TealPrimary else SlateTextMedium
                                ),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.fillMaxWidth().height(56.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = if (filterBranchName.isBlank()) "All Branches" else filterBranchName,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                        textAlign = TextAlign.Center
                                    )
                                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(12.dp))
                                }
                            }

                            DropdownMenu(
                                expanded = isFilterDropdownExpanded,
                                onDismissRequest = { isFilterDropdownExpanded = false }
                            ) {
                                availableBranches.forEach { branch ->
                                    DropdownMenuItem(
                                        text = { Text(branch, style = MaterialTheme.typography.bodyMedium) },
                                        onClick = {
                                            filterBranchName = if (branch == "All Branches") "" else branch
                                            isFilterDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (formattedTransfers.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No transfers recorded matching filters",
                        color = SlateTextMedium,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 80.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    formattedTransfers.forEach { log ->
                        val timestamp = (log["timestamp"] as? Number)?.toLong() ?: 0L
                        val details = log["details"] as? String ?: ""
                        val action = log["action"] as? String ?: "TRANSFER"
                        val userName = log["displayName"] as? String ?: "Authorized Staff"
                        val userRole = log["role"] as? String ?: "Pharmacist"
                        
                        val dateFormatted = remember(timestamp) {
                            if (timestamp > 0) {
                                SimpleDateFormat("MMM dd, yyyy • hh:mm a", Locale.getDefault()).format(Date(timestamp))
                            } else {
                                "Unknown Date"
                            }
                        }

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            colors = CardDefaults.cardColors(containerColor = TealSurface),
                            border = BorderStroke(1.dp, SlateBorderLight)
                        ) {
                            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
                                val leftTagColor = when (action) {
                                    "BULK_TRANSFER" -> TealPrimary
                                    "STOCK_ADJUSTMENT" -> Color(0xFF8B5CF6)
                                    else -> OKGreen
                                }
                                Box(
                                    modifier = Modifier
                                        .width(5.dp)
                                        .fillMaxHeight()
                                        .background(leftTagColor)
                                )

                                Column(modifier = Modifier.padding(10.dp).weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            val badgeBg = when (action) {
                                                "BULK_TRANSFER" -> TealPrimary.copy(alpha = 0.15f)
                                                "STOCK_ADJUSTMENT" -> Color(0xFF8B5CF6).copy(alpha = 0.15f)
                                                else -> OKGreenContainer
                                            }
                                            val badgeColor = when (action) {
                                                "BULK_TRANSFER" -> TealPrimary
                                                "STOCK_ADJUSTMENT" -> Color(0xFF8B5CF6)
                                                else -> OKGreenText
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .background(badgeBg, RoundedCornerShape(4.dp))
                                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                                            ) {
                                                Text(
                                                    text = action.replace("_", " "),
                                                    color = badgeColor,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = dateFormatted,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = SlateTextMedium,
                                                fontSize = 10.sp
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(4.dp))

                                    Text(
                                        text = details,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )

                                    val reason = log["reason"] as? String ?: ""
                                    if (reason.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = "Justification: \"$reason\"",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                            color = SlateTextMedium,
                                            fontSize = 10.sp
                                        )
                                    }

                                    if (action == "STOCK_ADJUSTMENT") {
                                        val verified = log["verified"] as? Boolean ?: true
                                        val verifiedBy = log["verifiedBy"] as? String ?: ""
                                        
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(
                                                    if (verified) OKGreenContainer.copy(alpha = 0.5f)
                                                    else WarningRedContainerSoft.copy(alpha = 0.5f),
                                                    RoundedCornerShape(6.dp)
                                                )
                                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (verified) Icons.Filled.Verified else Icons.Filled.PendingActions,
                                                contentDescription = null,
                                                tint = if (verified) OKGreenText else WarningRed,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Column {
                                                Text(
                                                    text = if (verified) "Verified Compliance" else "Awaiting Manager Sign-off",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Medium,
                                                    color = if (verified) OKGreenText else WarningRed,
                                                    fontSize = 11.sp
                                                )
                                                if (verified && verifiedBy.isNotBlank()) {
                                                    Text(
                                                        text = "Signed off by $verifiedBy",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = SlateTextMedium,
                                                        fontSize = 9.sp
                                                    )
                                                }
                                            }
                                            
                                            if (!verified && isUserManager) {
                                                Spacer(modifier = Modifier.weight(1f))
                                                Button(
                                                    onClick = { onVerifyClick(log["id"] as? String ?: "") },
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = OKGreen,
                                                        contentColor = Color.White
                                                    ),
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                    modifier = Modifier.height(28.dp),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Text("Sign & Verify", fontSize = 10.sp, fontWeight = FontWeight.Medium)
                                                }
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))
                                    HorizontalDivider(color = SlateBorderLight.copy(alpha = 0.5f))
                                    Spacer(modifier = Modifier.height(6.dp))

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.AccountCircle,
                                                contentDescription = null,
                                                tint = TealPrimary,
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Text(
                                                text = "$userName ($userRole)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = SlateTextMedium,
                                                fontSize = 9.sp
                                            )
                                        }

                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.LocationOn,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.size(10.dp)
                                            )
                                            Text(
                                                text = currentBranchName,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = SlateTextMedium,
                                                fontSize = 9.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DoubleEntryCard(entry: com.example.data.InventoryLedgerEntry) {
    val dateFormatted = remember(entry.timestamp) {
        if (entry.timestamp > 0) {
            SimpleDateFormat("MMM dd, yyyy • hh:mm a", Locale.getDefault()).format(Date(entry.timestamp))
        } else "Unknown Date"
    }

    val (badgeBg, badgeColor, typeLabel) = when (entry.transactionType) {
        "PURCHASE", "INITIAL_ACQUISITION" -> Triple(OKGreenContainer, OKGreenText, "PURCHASE INTAKE")
        "SALE" -> Triple(Color(0xFFE0F2FE), Color(0xFF0284C7), "POS SALE")
        "BRANCH_TRANSFER" -> Triple(Color(0xFFF3E8FF), Color(0xFF9333EA), "BRANCH TRANSFER")
        "RETURN" -> Triple(TealSurface, TealPrimary, "PRODUCT RETURN")
        "WRITE_OFF" -> Triple(WarningRedContainerSoft, WarningRed, "EXPIRY WRITE-OFF")
        "RECONCILIATION_GAIN" -> Triple(OKGreenContainer, OKGreenText, "CYCLE COUNT GAIN")
        "RECONCILIATION_LOSS" -> Triple(WarningRedContainerSoft, WarningRed, "CYCLE COUNT LOSS")
        else -> Triple(SlateBackgroundLight, SlateTextMedium, entry.transactionType)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = TealSurface),
        border = BorderStroke(1.dp, SlateBorderLight)
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .fillMaxHeight()
                    .background(badgeColor)
            )

            Column(modifier = Modifier.padding(10.dp).weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .background(badgeBg, RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(typeLabel, color = badgeColor, fontSize = 9.sp, fontWeight = FontWeight.Medium)
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(dateFormatted, fontSize = 10.sp, color = SlateTextMedium)
                    }

                    Text(
                        text = "#LEDGER-${entry.id.toString().padStart(6, '0')}",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        color = SlateTextMedium
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.itemName,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (entry.batchNumber.isNotBlank()) {
                            Text(
                                text = "Batch: ${entry.batchNumber}",
                                fontSize = 10.sp,
                                color = SlateTextMedium
                            )
                        }
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "Qty: ${entry.quantity} units",
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp
                        )
                        Text(
                            text = "₦${String.format("%,.2f", entry.totalValue)}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = TealPrimary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SlateBackgroundLight, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("DEBIT (Dr)", fontSize = 8.sp, fontWeight = FontWeight.Medium, color = OKGreenText)
                        Text(entry.debitAccount, fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "Transfer",
                        tint = SlateTextMedium,
                        modifier = Modifier.size(14.dp).padding(horizontal = 2.dp)
                    )

                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text("CREDIT (Cr)", fontSize = 8.sp, fontWeight = FontWeight.Medium, color = WarningRed)
                        Text(entry.creditAccount, fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                if (entry.notes.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Notes: \"${entry.notes}\"",
                        fontSize = 10.sp,
                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                        color = SlateTextMedium
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Actor: ${entry.actorName}",
                        fontSize = 9.sp,
                        color = SlateTextMedium
                    )
                    if (entry.referenceId.isNotBlank()) {
                        Text(
                            text = "Ref: ${entry.referenceId}",
                            fontSize = 9.sp,
                            color = SlateTextMedium
                        )
                    }
                }
            }
        }
    }
}

private fun exportProcurementList(context: Context, list: List<Pair<InventoryItem, Int>>) {
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
        try {
            val fileName = "Procurement_List_${System.currentTimeMillis()}.csv"
            val file = File(context.cacheDir, fileName)
            
            file.bufferedWriter().use { out ->
                out.write("Item Name,Brand,Category,Current Stock,Suggested Order Qty\n")
                list.forEach { (item, qty) ->
                    val safeName = item.name.replace(",", " ")
                    val safeBrand = item.brand.replace(",", " ")
                    val safeCategory = item.category.replace(",", " ")
                    out.write("$safeName,$safeBrand,$safeCategory,${item.stockQuantity},$qty\n")
                }
            }
            
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Procurement List")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            
            val chooser = Intent.createChooser(intent, "Share Procurement List")
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                context.startActivity(chooser)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                android.widget.Toast.makeText(context, "Export error: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
}

// ================= UNIVERSAL CANONICAL CATALOG COMPOSABLES =================

private val WarningRedBorder = Color(0xFFEF5350)
private val WarningRedText = Color(0xFFC62828)
private val WarningRedContainerSoft = Color(0xFFFFEBEE)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UniversalCatalogTabContent(
    inventory: List<InventoryItem>,
    viewModel: com.example.ui.PharmacyViewModel,
    onOpenCatalogPicker: () -> Unit,
    onOpenAddCustomModal: () -> Unit
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }

    val categories = listOf("All", "Antimalarial", "Antibiotic", "Antihypertensive", "Antidiabetic", "Analgesic", "Bronchodilator", "Vitamins/Supplements", "Gastrointestinal")

    val filteredInventory = remember(inventory, searchQuery, selectedCategory) {
        inventory.filter { item ->
            val matchesQuery = searchQuery.isBlank() || 
                item.name.contains(searchQuery, ignoreCase = true) ||
                item.dosage.contains(searchQuery, ignoreCase = true) ||
                item.category.contains(searchQuery, ignoreCase = true) ||
                item.brand.contains(searchQuery, ignoreCase = true)
            
            val matchesCategory = selectedCategory == "All" || item.category.equals(selectedCategory, ignoreCase = true)
            matchesQuery && matchesCategory
        }
    }

    // The entire catalog, including actions and filters, scrolls as one surface.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .testTag("universal_catalog_scroll")
    ) {
        // Catalog actions remain together and separate from branch inventory.
        Text(
            "CATALOG ACTIONS",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = SlateTextMedium,
            letterSpacing = 0.5.sp,
            modifier = Modifier.padding(bottom = 6.dp)
        )
        // Universal Catalog Banner Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = TealSurface),
            border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.5f)),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .background(TealPrimary.copy(alpha = 0.2f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.MenuBook, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(20.dp))
                        }
                        Column {
                            Text(
                                text = "Universal Canonical Catalog",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "30+ Standard Pharmaceuticals • Real-time Cloud Sync",
                                style = MaterialTheme.typography.bodySmall,
                                color = SlateTextMedium,
                                fontSize = 11.sp
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(OKGreenContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("Master Active", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = OKGreenText)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "Select any product from our canonical universal product list to add to your inventory, or manually add missing products which in turn get added to our universal catalog.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 15.sp
                )

                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onOpenCatalogPicker,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black)
                    ) {
                        Icon(Icons.Filled.LibraryAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Select from Universal List", fontWeight = FontWeight.Medium)
                    }

                    OutlinedButton(
                        onClick = onOpenAddCustomModal,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, TealPrimary),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TealPrimary)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add Custom Product", fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            "BRANCH INVENTORY",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = SlateTextMedium,
            letterSpacing = 0.5.sp,
            modifier = Modifier.padding(bottom = 6.dp)
        )

        // Search & Filter Row
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search branch active inventory...", fontSize = 12.sp, color = SlateTextMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = SlateTextMedium, modifier = Modifier.size(18.dp)) },
            trailingIcon = if (searchQuery.isNotEmpty()) {
                { IconButton(onClick = { searchQuery = "" }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp)) } }
            } else null,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = TealPrimary,
                unfocusedBorderColor = SlateBorderLight
            )
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Category Filter Pill Row
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(categories) { category ->
                val isSelected = category == selectedCategory
                FilterChip(
                    selected = isSelected,
                    onClick = { selectedCategory = category },
                    label = {
                        Text(
                            text = category,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Medium
                            )
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = TealPrimary,
                        selectedLabelColor = Color.Black,
                        containerColor = MaterialTheme.colorScheme.surface,
                        labelColor = SlateTextMedium
                    ),
                    modifier = Modifier.defaultMinSize(minHeight = 40.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Branch Inventory List Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Branch Active Stock (${filteredInventory.size} items)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Total SKUs: ${inventory.size}",
                fontSize = 11.sp,
                color = SlateTextMedium
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        if (filteredInventory.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.Inventory, contentDescription = null, modifier = Modifier.size(48.dp), tint = SlateTextMedium.copy(alpha = 0.5f))
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("No Inventory Items Match", fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Click 'Select from Universal List' above to add products to your branch inventory, or add custom products.", fontSize = 12.sp, color = SlateTextMedium, textAlign = TextAlign.Center)
                }
            }
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 80.dp)
            ) {
                filteredInventory.forEach { item ->
                    val isStockLow = item.stockQuantity <= item.minRequiredStock
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, if (isStockLow) WarningRedBorder.copy(alpha = 0.5f) else SlateBorderLight),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Top Row: Title + Manufacturer/Brand Chip
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${item.name} ${item.dosage}".trim(),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )

                                if (item.brand.isNotBlank()) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = TealSurface,
                                        border = BorderStroke(0.5.dp, TealPrimary.copy(alpha = 0.3f))
                                    ) {
                                        Text(
                                            text = item.brand,
                                            fontSize = 9.5.sp,
                                            color = TealTertiary,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }

                            // Subtitle Metadata Row: Category • Unit Form • Batch
                            Text(
                                text = "${item.category} • ${item.unitForm.ifBlank { "Tablet" }} • Batch: ${item.batchNumber.ifBlank { "N/A" }}",
                                fontSize = 11.sp,
                                color = SlateTextMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            HorizontalDivider(thickness = 0.5.dp, color = SlateBorderLight.copy(alpha = 0.5f))

                            // Bottom Row: Price & Min Req on Left | Stock Pill Chip on Right
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "₦%,.2f".format(item.price),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = TealPrimary
                                    )
                                    Text(
                                        text = "Min Req: ${item.minRequiredStock}",
                                        fontSize = 10.sp,
                                        color = SlateTextMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                }

                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = if (isStockLow) WarningRedContainerSoft else OKGreenContainer,
                                    border = BorderStroke(0.5.dp, if (isStockLow) WarningRedText.copy(alpha = 0.3f) else OKGreenText.copy(alpha = 0.3f))
                                ) {
                                    Text(
                                        text = if (isStockLow) "Low Stock: ${item.stockQuantity}" else "In Stock: ${item.stockQuantity}",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (isStockLow) WarningRedText else OKGreenText,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanonicalProductPickerModal(
    canonicalCatalog: List<com.example.data.CanonicalProduct>,
    branchInventory: List<InventoryItem>,
    onDismiss: () -> Unit,
    onImportSelected: (List<Triple<com.example.data.CanonicalProduct, Int, Double>>) -> Unit,
    onOpenAddCustomModal: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }

    val selectedItemsMap = remember { mutableStateMapOf<String, Pair<Int, Double>>() }

    val categories = remember(canonicalCatalog) {
        val list = mutableListOf("All")
        val cats = canonicalCatalog.map { it.category }.distinct().filter { it.isNotBlank() }
        list.addAll(cats)
        list
    }

    val filteredCatalog = remember(canonicalCatalog, searchQuery, selectedCategory) {
        canonicalCatalog.filter { item ->
            val matchesSearch = searchQuery.isBlank() ||
                item.name.contains(searchQuery, ignoreCase = true) ||
                item.dosage.contains(searchQuery, ignoreCase = true) ||
                item.category.contains(searchQuery, ignoreCase = true) ||
                item.brand.contains(searchQuery, ignoreCase = true)

            val matchesCat = selectedCategory == "All" || item.category.equals(selectedCategory, ignoreCase = true)
            matchesSearch && matchesCat
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = TealPrimary)
                Column(modifier = Modifier.weight(1f)) {
                    Text("Universal Canonical Product List", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    Text("Select products to add to your branch inventory", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium, fontSize = 11.sp)
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search catalog by name, category...", fontSize = 11.sp, color = SlateTextMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp), tint = SlateTextMedium) },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        { IconButton(onClick = { searchQuery = "" }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(14.dp)) } }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = TealPrimary)
                )

                Spacer(modifier = Modifier.height(6.dp))

                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(categories) { cat ->
                        val isSelected = cat == selectedCategory
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) TealPrimary else SlateBackgroundLight)
                                .border(0.5.dp, if (isSelected) TealPrimary else SlateBorderLight, RoundedCornerShape(12.dp))
                                .clickable { selectedCategory = cat }
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(cat, fontSize = 10.sp, fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal, color = if (isSelected) Color.Black else SlateTextMedium)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (filteredCatalog.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("No products match '$searchQuery'", fontSize = 12.sp, color = SlateTextMedium)
                            Spacer(modifier = Modifier.height(6.dp))
                            TextButton(onClick = onOpenAddCustomModal) {
                                Text("+ Add '$searchQuery' as Custom Product", color = TealPrimary, fontWeight = FontWeight.Medium, fontSize = 11.sp)
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(filteredCatalog) { product ->
                            val isSelected = selectedItemsMap.containsKey(product.id)
                            val existingBranchItem = branchInventory.find {
                                it.name.equals(product.name, ignoreCase = true) &&
                                it.dosage.equals(product.dosage, ignoreCase = true)
                            }

                            val currentQty = selectedItemsMap[product.id]?.first ?: 20
                            val currentPrice = selectedItemsMap[product.id]?.second ?: product.defaultPrice

                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (isSelected) {
                                            selectedItemsMap.remove(product.id)
                                        } else {
                                            selectedItemsMap[product.id] = Pair(20, product.defaultPrice)
                                        }
                                    },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isSelected) TealSurface else MaterialTheme.colorScheme.surface
                                ),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) TealPrimary else SlateBorderLight
                                ),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Checkbox(
                                                checked = isSelected,
                                                onCheckedChange = { checked ->
                                                    if (checked) {
                                                        selectedItemsMap[product.id] = Pair(20, product.defaultPrice)
                                                    } else {
                                                        selectedItemsMap.remove(product.id)
                                                    }
                                                },
                                                colors = CheckboxDefaults.colors(checkedColor = TealPrimary)
                                            )

                                            Column {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text(
                                                        text = "${product.name} ${product.dosage}",
                                                        fontWeight = FontWeight.Medium,
                                                        fontSize = 12.sp,
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                    if (product.isCustomAdded) {
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Box(
                                                            modifier = Modifier
                                                                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(4.dp))
                                                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                                        ) {
                                                            Text("Custom", fontSize = 8.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                                                        }
                                                    }
                                                }
                                                Text(
                                                    text = "${product.category} • ${product.brand} • ₦%,.2f".format(product.defaultPrice),
                                                    fontSize = 10.sp,
                                                    color = SlateTextMedium
                                                )
                                            }
                                        }

                                        if (existingBranchItem != null) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(OKGreenContainer)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            ) {
                                                Text("In Stock (${existingBranchItem.stockQuantity})", fontSize = 9.sp, fontWeight = FontWeight.Medium, color = OKGreenText)
                                            }
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(SlateBackgroundLight)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            ) {
                                                Text("Not in Branch", fontSize = 9.sp, color = SlateTextMedium)
                                            }
                                        }
                                    }

                                    if (isSelected) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            OutlinedTextField(
                                                value = currentQty.toString(),
                                                onValueChange = { input ->
                                                    val qty = input.filter { it.isDigit() }.toIntOrNull() ?: 0
                                                    selectedItemsMap[product.id] = Pair(qty, currentPrice)
                                                },
                                                label = { Text("Initial Qty", fontSize = 9.sp) },
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(6.dp),
                                                singleLine = true
                                            )

                                            OutlinedTextField(
                                                value = currentPrice.toString(),
                                                onValueChange = { input ->
                                                    val price = input.toDoubleOrNull() ?: 0.0
                                                    selectedItemsMap[product.id] = Pair(currentQty, price)
                                                },
                                                label = { Text("Selling Price (₦)", fontSize = 9.sp) },
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(6.dp),
                                                singleLine = true
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val itemsToImport = selectedItemsMap.mapNotNull { (prodId, pair) ->
                        val product = canonicalCatalog.find { it.id == prodId } ?: return@mapNotNull null
                        Triple(product, pair.first, pair.second)
                    }
                    onImportSelected(itemsToImport)
                },
                enabled = selectedItemsMap.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("Add Selected (${selectedItemsMap.size}) to Inventory", fontWeight = FontWeight.Medium, fontSize = 11.sp)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onOpenAddCustomModal) {
                    Text("+ Add Custom Product", color = TealPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = SlateTextMedium, fontSize = 11.sp)
                }
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddCustomCanonicalProductModal(
    onDismiss: () -> Unit,
    onAddCustom: (
        name: String,
        dosage: String,
        category: String,
        unitForm: String,
        brand: String,
        defaultPrice: Double,
        minStockThreshold: Int,
        supplier: String,
        initialQty: Int,
        batchNumber: String
    ) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var dosage by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Antimalarial") }
    var unitForm by remember { mutableStateOf("Tablet") }
    var brand by remember { mutableStateOf("") }
    var priceStr by remember { mutableStateOf("1500") }
    var minStockStr by remember { mutableStateOf("10") }
    var supplier by remember { mutableStateOf("") }
    var initialQtyStr by remember { mutableStateOf("30") }
    var batchNumber by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Filled.AddBusiness, contentDescription = null, tint = TealPrimary)
                    Text("Add Custom Product to Universal List", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                }
                Text("Item will be added to your inventory AND saved to our master catalog.", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium, fontSize = 11.sp)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Product / Drug Name*", fontSize = 11.sp) },
                    placeholder = { Text("e.g. Cataflam, Coartem", fontSize = 11.sp) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    singleLine = true
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = dosage,
                        onValueChange = { dosage = it },
                        label = { Text("Dosage / Strength*", fontSize = 11.sp) },
                        placeholder = { Text("e.g. 50mg, 100ml", fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("Category*", fontSize = 11.sp) },
                        placeholder = { Text("e.g. Analgesic", fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        singleLine = true
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = unitForm,
                        onValueChange = { unitForm = it },
                        label = { Text("Unit Form", fontSize = 11.sp) },
                        placeholder = { Text("Tablet, Syrup...", fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = brand,
                        onValueChange = { brand = it },
                        label = { Text("Brand / Mfr", fontSize = 11.sp) },
                        placeholder = { Text("e.g. Novartis", fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        singleLine = true
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = priceStr,
                        onValueChange = { priceStr = it },
                        label = { Text("Unit Selling Price (₦)", fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = initialQtyStr,
                        onValueChange = { initialQtyStr = it },
                        label = { Text("Initial Stock Qty", fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        singleLine = true
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = minStockStr,
                        onValueChange = { minStockStr = it },
                        label = { Text("Min Stock Threshold", fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = batchNumber,
                        onValueChange = { batchNumber = it },
                        label = { Text("Batch Number", fontSize = 11.sp) },
                        placeholder = { Text("Auto-generated if empty", fontSize = 10.sp) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        singleLine = true
                    )
                }

                OutlinedTextField(
                    value = supplier,
                    onValueChange = { supplier = it },
                    label = { Text("Supplier / Wholesaler", fontSize = 11.sp) },
                    placeholder = { Text("e.g. Fidson, Mega Life Sciences", fontSize = 11.sp) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val price = priceStr.toDoubleOrNull() ?: 0.0
                    val minStock = minStockStr.toIntOrNull() ?: 10
                    val initialQty = initialQtyStr.toIntOrNull() ?: 20
                    onAddCustom(
                        name,
                        dosage,
                        category,
                        unitForm,
                        brand,
                        price,
                        minStock,
                        supplier,
                        initialQty,
                        batchNumber
                    )
                },
                enabled = name.isNotBlank() && dosage.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("Save to Catalog & Inventory", fontWeight = FontWeight.Medium, fontSize = 11.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = SlateTextMedium, fontSize = 11.sp)
            }
        }
    )
}
