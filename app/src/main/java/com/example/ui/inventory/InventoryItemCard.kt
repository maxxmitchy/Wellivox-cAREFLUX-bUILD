package com.example.ui.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
    val dateFormat = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }
    val expiryLabel = status.nearestExpiryDate
        ?.takeIf { it > 0L }
        ?.let { dateFormat.format(Date(it)) }
        ?: "—"

    val statusColors = when {
        status.isOutOfStock || status.isExpired || status.hasExpiredBatch ->
            Triple(Color(0xFFFEE7E7), Color(0xFFB42318), Color(0xFFF6C7C7))
        status.isLowStock ->
            Triple(Color(0xFFFFF2D8), Color(0xFFB95C00), Color(0xFFF4D9A3))
        status.isExpiringSoon || status.hasExpiringBatch ->
            Triple(Color(0xFFFFF0E3), Color(0xFFB45309), Color(0xFFF6D1B4))
        status.needsReview ->
            Triple(Color(0xFFE9EEFF), Color(0xFF2449C5), Color(0xFFD2DBFF))
        else ->
            Triple(Color(0xFFE1F7EC), Color(0xFF087443), Color(0xFFB6E8CE))
    }
    val quantityColor = when {
        status.isOutOfStock || status.isExpired || status.hasExpiredBatch -> Color(0xFFD71920)
        status.isLowStock -> Color(0xFFD97706)
        status.needsReview -> Color(0xFF2454E8)
        else -> InventoryTealDark
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clickable(onClickLabel = "View details for ${item.name}", onClick = onSelect),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
        border = BorderStroke(1.dp, Color(0xFFE5EAF0)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFE0F7F2)),
                    contentAlignment = Alignment.Center
                ) {
                    if (!item.imageUri.isNullOrBlank()) {
                        AsyncImage(
                            model = item.imageUri,
                            contentDescription = "Product image: ${item.name}",
                            modifier = Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Inventory2,
                            contentDescription = "Product image unavailable",
                            tint = InventoryTealDark,
                            modifier = Modifier.size(25.dp)
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = item.name.ifBlank { "Unnamed medicine" },
                        fontSize = 16.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val dosage = listOf(item.dosage, item.unitForm).map { it.trim() }
                        .filter { it.isNotBlank() }.distinct().joinToString(" · ")
                    if (dosage.isNotBlank()) {
                        Text(
                            text = dosage,
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                            color = InventoryMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (cartQuantity > 0) {
                        Text(
                            text = "In dispense cart · $cartQuantity",
                            fontSize = 10.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF2454E8),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Box {
                    IconButton(
                        onClick = { actionMenuExpanded = true },
                        modifier = Modifier.size(36.dp).testTag("inventory_item_card_menu_${item.id}")
                    ) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More stock actions", tint = Color(0xFF475569))
                    }
                    DropdownMenu(expanded = actionMenuExpanded, onDismissRequest = { actionMenuExpanded = false }) {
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = "STOCK AVAILABLE",
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        letterSpacing = 0.6.sp,
                        fontWeight = FontWeight.Medium,
                        color = InventoryMuted,
                        maxLines = 1
                    )
                    Text(
                        text = "${item.stockQuantity} ${if (item.stockQuantity == 1) "unit" else "units"}",
                        fontSize = 24.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.Bold,
                        color = quantityColor,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Surface(
                    color = statusColors.first,
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(1.dp, statusColors.third),
                    modifier = Modifier.testTag("inventory_item_card_status_${item.id}")
                ) {
                    Text(
                        text = status.label,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColors.second,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            androidx.compose.material3.HorizontalDivider(color = InventoryDivider)

            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    InventoryMetadataText(
                        modifier = Modifier.weight(1f),
                        label = "PRICE / PACK",
                        value = if (item.price > 0.0) "₦${"%,.2f".format(Locale.US, item.price)}" else "Not set",
                        valueTag = "inventory_item_card_price_${item.id}"
                    )
                    Box(modifier = Modifier.width(1.dp).height(39.dp).background(InventoryDivider))
                    InventoryMetadataText(
                        modifier = Modifier.weight(1f),
                        label = if (item.brand.isNotBlank()) "MANUFACTURER" else "SUPPLIER",
                        value = manufacturer.ifBlank { "Not recorded" },
                        valueTag = "inventory_item_card_manufacturer_${item.id}"
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    InventoryMetadataText(
                        modifier = Modifier.weight(1f),
                        label = "BATCHES",
                        value = when {
                            activeBatchCount > 0 -> "$activeBatchCount ${if (activeBatchCount == 1) "batch" else "batches"}"
                            item.batchNumber.isNotBlank() -> item.batchNumber
                            else -> "0 batches"
                        },
                        valueTag = "inventory_item_card_batches_${item.id}"
                    )
                    Box(modifier = Modifier.width(1.dp).height(39.dp).background(InventoryDivider))
                    InventoryMetadataText(
                        modifier = Modifier.weight(1f),
                        label = "EXPIRY",
                        value = expiryLabel,
                        valueColor = when {
                            status.isExpired || status.hasExpiredBatch -> Color(0xFFD71920)
                            status.isExpiringSoon || status.hasExpiringBatch -> Color(0xFFB45309)
                            else -> CarefluxTheme.colors.onSurface
                        },
                        valueTag = "inventory_item_card_expiry_${item.id}"
                    )
                }
            }

            if (status.hasBatchDiscrepancy || status.needsReview && !status.isLowStock) {
                Text(
                    text = if (status.hasBatchDiscrepancy) "Batch totals differ from recorded stock. Review required."
                    else "Stock reconciliation is due.",
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    color = statusColors.second,
                    modifier = Modifier.testTag("inventory_item_card_review_hint_${item.id}")
                )
            }

            Button(
                onClick = onQuickReceive,
                modifier = Modifier.fillMaxWidth().height(44.dp)
                    .testTag("inventory_item_card_add_stock_${item.id}"),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = InventoryTeal, contentColor = Color.White),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(modifier = Modifier.size(5.dp))
                Text(
                    text = "Add Stock",
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
        }
    }
}

@Composable
private fun InventoryMetadataText(
    modifier: Modifier,
    label: String,
    value: String,
    valueColor: Color = CarefluxTheme.colors.onSurface,
    valueTag: String
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            letterSpacing = 0.35.sp,
            fontWeight = FontWeight.Medium,
            color = InventoryMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            fontSize = 13.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(valueTag)
        )
    }
}
