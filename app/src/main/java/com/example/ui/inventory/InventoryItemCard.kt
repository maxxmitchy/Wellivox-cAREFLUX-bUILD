package com.example.ui.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.ui.theme.CarefluxTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val InventoryTeal = Color(0xFF07877F)
private val InventoryTealDark = Color(0xFF08756F)
private val InventoryMuted = Color(0xFF64748B)
private val InventoryDivider = Color(0xFFDCE4EC)

/**
 * Full-width, information-hierarchical stock card.
 *
 * The card's primary actions are explicit, while inventory mutations continue
 * through the existing workspace callbacks and authorization/sync pathways.
 */
@Composable
fun InventoryItemCard(
    item: InventoryItem,
    batches: List<InventoryBatch>,
    cartQuantity: Int = 0,
    onSelect: () -> Unit,
    onAddToCart: () -> Unit,
    onQuickAdjust: () -> Unit,
    onQuickReceive: () -> Unit = {},
    modifier: Modifier = Modifier,
    testTag: String = "inventory_item_card_${item.id}"
) {
    val status = InventoryEvaluation.evaluateItem(item, batches, System.currentTimeMillis())
    var actionMenuExpanded by remember(item.id) { mutableStateOf(false) }
    val activeBatchCount = status.activeBatchCount
    val manufacturer = item.brand.trim().ifBlank { item.supplier.trim() }
    val manufacturerLabel = if (item.brand.isNotBlank()) "MANUFACTURER / BRAND" else "SUPPLIER"
    val dateFormat = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }
    val expiryLabel = status.nearestExpiryDate
        ?.takeIf { it > 0L }
        ?.let { dateFormat.format(Date(it)) }
        ?: "Not recorded"

    val statusColors = when {
        status.isOutOfStock || status.isExpired || status.hasExpiredBatch ->
            Triple(Color(0xFFFEECEC), Color(0xFFB42318), Color(0xFFF6C7C7))
        status.isLowStock ->
            Triple(Color(0xFFFFF2D8), Color(0xFF9A5B00), Color(0xFFF4D9A3))
        status.isExpiringSoon || status.hasExpiringBatch ->
            Triple(Color(0xFFFFF0E3), Color(0xFFB45309), Color(0xFFF6D1B4))
        status.needsReview ->
            Triple(Color(0xFFFFF2D8), Color(0xFF9A5B00), Color(0xFFF4D9A3))
        else ->
            Triple(Color(0xFFE1F7EC), Color(0xFF087443), Color(0xFFB6E8CE))
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clickable(onClickLabel = "View details for ${item.name}", onClick = onSelect),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
        border = BorderStroke(1.dp, Color(0xFFE0E7EF)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Identity row: consistent icon, bounded text, and anchored overflow menu.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFFE0F7F2)),
                    contentAlignment = Alignment.Center
                ) {
                    if (!item.imageUri.isNullOrBlank()) {
                        AsyncImage(
                            model = item.imageUri,
                            contentDescription = "Product image: ${item.name}",
                            modifier = Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(14.dp)),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Inventory2,
                            contentDescription = "Product image unavailable",
                            tint = InventoryTealDark,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = item.name.ifBlank { "Unnamed medication" },
                        fontSize = 18.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CarefluxTheme.colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val identityDetails = listOf(item.dosage, item.unitForm)
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                    if (identityDetails.isNotEmpty()) {
                        Text(
                            text = identityDetails.joinToString(" • "),
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            color = InventoryMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (cartQuantity > 0) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFFE8F2FF),
                            modifier = Modifier.testTag("inventory_item_card_cart_${item.id}")
                        ) {
                            Text(
                                text = "In dispense cart · $cartQuantity",
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFF1D4ED8),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Box {
                    IconButton(
                        onClick = { actionMenuExpanded = true },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("inventory_item_card_menu_${item.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "More stock actions",
                            tint = Color(0xFF475569)
                        )
                    }
                    DropdownMenu(
                        expanded = actionMenuExpanded,
                        onDismissRequest = { actionMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("View details") },
                            onClick = { actionMenuExpanded = false; onSelect() }
                        )
                        DropdownMenuItem(
                            text = { Text("Dispense") },
                            onClick = { actionMenuExpanded = false; onAddToCart() },
                            enabled = item.stockQuantity > 0
                        )
                        DropdownMenuItem(
                            text = { Text("Add new batch") },
                            onClick = { actionMenuExpanded = false; onQuickReceive() }
                        )
                        DropdownMenuItem(
                            text = { Text("Adjust stock") },
                            onClick = { actionMenuExpanded = false; onQuickAdjust() }
                        )
                    }
                }
            }

            // Stock quantity and operational state are the most important scan targets.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = "STOCK AVAILABLE",
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        letterSpacing = 1.1.sp,
                        fontWeight = FontWeight.Medium,
                        color = InventoryMuted
                    )
                    Text(
                        text = "${item.stockQuantity} ${if (item.stockQuantity == 1) "unit" else "units"}",
                        fontSize = 30.sp,
                        lineHeight = 34.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            status.isOutOfStock || status.isExpired -> Color(0xFFB42318)
                            status.isLowStock -> Color(0xFF9A5B00)
                            else -> InventoryTealDark
                        },
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Surface(
                    color = statusColors.first,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, statusColors.third),
                    modifier = Modifier.testTag("inventory_item_card_status_${item.id}")
                ) {
                    Text(
                        text = status.label,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColors.second,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            androidx.compose.material3.HorizontalDivider(color = InventoryDivider)

            // Two-column metadata layout mirrors the approved blueprint.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                InventoryMetadataCell(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.Payments,
                    label = "UNIT / PACK PRICE",
                    value = if (item.price > 0.0) "₦${"%,.2f".format(Locale.US, item.price)}" else "Price not set",
                    iconTint = InventoryTealDark,
                    iconBackground = Color(0xFFE0F7F2),
                    testTag = "inventory_item_card_price_${item.id}"
                )
                InventoryMetadataCell(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.Business,
                    label = manufacturerLabel,
                    value = manufacturer.ifBlank { "Not recorded" },
                    iconTint = Color(0xFF475569),
                    iconBackground = Color(0xFFF0F5FC),
                    testTag = "inventory_item_card_manufacturer_${item.id}"
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                InventoryMetadataCell(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.Inventory2,
                    label = "ACTIVE BATCHES",
                    value = when {
                        activeBatchCount > 0 -> "$activeBatchCount ${if (activeBatchCount == 1) "batch" else "batches"}"
                        item.batchNumber.isNotBlank() -> item.batchNumber
                        else -> "No active batches"
                    },
                    iconTint = Color(0xFF315D91),
                    iconBackground = Color(0xFFEAF3FF),
                    testTag = "inventory_item_card_batches_${item.id}"
                )
                InventoryMetadataCell(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.CalendarMonth,
                    label = "EARLIEST EXPIRY",
                    value = expiryLabel,
                    iconTint = Color(0xFF315D91),
                    iconBackground = Color(0xFFEEF0FF),
                    valueColor = when {
                        status.isExpired || status.hasExpiredBatch -> Color(0xFFB42318)
                        status.isExpiringSoon || status.hasExpiringBatch -> Color(0xFFB45309)
                        else -> CarefluxTheme.colors.onSurface
                    },
                    testTag = "inventory_item_card_expiry_${item.id}"
                )
            }

            if (status.hasBatchDiscrepancy || status.needsReview && !status.isLowStock) {
                Text(
                    text = if (status.hasBatchDiscrepancy) {
                        "Batch totals differ from the recorded stock. Review before making adjustments."
                    } else {
                        "Stock reconciliation is due."
                    },
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = statusColors.second,
                    modifier = Modifier.testTag("inventory_item_card_review_hint_${item.id}")
                )
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val showSideBySide = maxWidth >= 340.dp
                val showViewDetailsButton = maxWidth >= 260.dp

                if (showSideBySide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ViewDetailsAction(
                            modifier = Modifier.weight(1f),
                            itemId = item.id,
                            onClick = onSelect
                        )
                        AddStockAction(
                            modifier = Modifier.weight(1f),
                            itemId = item.id,
                            onClick = onQuickReceive
                        )
                    }
                } else if (showViewDetailsButton) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ViewDetailsAction(
                            modifier = Modifier.fillMaxWidth(),
                            itemId = item.id,
                            onClick = onSelect
                        )
                        AddStockAction(
                            modifier = Modifier.fillMaxWidth(),
                            itemId = item.id,
                            onClick = onQuickReceive
                        )
                    }
                } else {
                    // On extremely narrow cards, keep the primary stock action visible.
                    // View Details remains available in the overflow menu.
                    AddStockAction(
                        modifier = Modifier.fillMaxWidth(),
                        itemId = item.id,
                        onClick = onQuickReceive
                    )
                }
            }
        }
    }
}

@Composable
private fun InventoryMetadataCell(
    modifier: Modifier,
    icon: ImageVector,
    label: String,
    value: String,
    iconTint: Color,
    iconBackground: Color,
    valueColor: Color = CarefluxTheme.colors.onSurface,
    testTag: String
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(iconBackground),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(21.dp)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = label,
                fontSize = 10.sp,
                lineHeight = 13.sp,
                letterSpacing = 0.35.sp,
                fontWeight = FontWeight.Medium,
                color = InventoryMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = valueColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(testTag)
            )
        }
    }
}


@Composable
private fun ViewDetailsAction(
    modifier: Modifier,
    itemId: String,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(48.dp).testTag("inventory_item_card_view_details_\$itemId"),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, InventoryTeal),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = InventoryTealDark),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)
    ) {
        Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.size(4.dp))
        Text(
            text = "View Details",
            fontSize = 12.sp,
            lineHeight = 14.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip
        )
    }
}

@Composable
private fun AddStockAction(
    modifier: Modifier,
    itemId: String,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(48.dp).testTag("inventory_item_card_add_stock_\$itemId"),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = InventoryTeal,
            contentColor = Color.White
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)
    ) {
        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.size(4.dp))
        Text(
            text = "Add Stock",
            fontSize = 12.sp,
            lineHeight = 14.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip
        )
    }
}
