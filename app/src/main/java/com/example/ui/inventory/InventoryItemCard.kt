package com.example.ui.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.ui.theme.CarefluxTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Compact, operational inventory card.
 *
 * Keeps stock evaluation and every action callback owned by the existing
 * inventory workflow. This composable only changes presentation.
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
    val dateFormat = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }
    val expiryLabel = status.nearestExpiryDate
        ?.takeIf { it > 0L }
        ?.let { dateFormat.format(Date(it)) }
        ?: "—"

    val statusColor = when {
        status.isOutOfStock || status.isExpired || status.hasExpiredBatch -> CarefluxTheme.colors.error
        status.isLowStock -> CarefluxTheme.colors.warning
        status.isExpiringSoon || status.hasExpiringBatch -> CarefluxTheme.colors.warning
        status.needsReview -> CarefluxTheme.colors.info
        else -> CarefluxTheme.colors.success
    }
    val quantityColor = when {
        status.isOutOfStock || status.isExpired || status.hasExpiredBatch -> CarefluxTheme.colors.error
        status.isLowStock -> CarefluxTheme.colors.warning
        status.needsReview -> CarefluxTheme.colors.info
        else -> CarefluxTheme.colors.primary
    }
    val reviewHint = when {
        status.hasBatchDiscrepancy -> "Batch mismatch · Review"
        status.needsReview && !status.isLowStock -> "Reconciliation due"
        else -> null
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .heightIn(min = 188.dp)
            .testTag(testTag),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Product identity: stable two-line title, one-line formulation.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 43.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = item.name.ifBlank { "Unnamed medicine" },
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("inventory_item_card_name_${item.id}")
                    )
                    val dosage = listOf(item.dosage, item.unitForm)
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .joinToString(" · ")
                    Text(
                        text = dosage.ifBlank { " " },
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        color = CarefluxTheme.colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (cartQuantity > 0) {
                        Text(
                            text = "In dispense cart · $cartQuantity",
                            fontSize = 9.sp,
                            lineHeight = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CarefluxTheme.colors.info,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { actionMenuExpanded = true },
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("inventory_item_card_menu_${item.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "More stock actions",
                            tint = CarefluxTheme.colors.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = actionMenuExpanded,
                        onDismissRequest = { actionMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("View details / Edit item") },
                            onClick = { actionMenuExpanded = false; onSelect() }
                        )
                        DropdownMenuItem(
                            text = { Text("Dispense") },
                            onClick = { actionMenuExpanded = false; onAddToCart() },
                            enabled = item.stockQuantity > 0
                        )
                        DropdownMenuItem(
                            text = { Text("Add stock") },
                            onClick = { actionMenuExpanded = false; onQuickReceive() }
                        )
                        DropdownMenuItem(
                            text = { Text("Adjust stock") },
                            onClick = { actionMenuExpanded = false; onQuickAdjust() }
                        )
                    }
                }
            }

            // Status and quantity share one compact visual block.
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Text(
                        text = status.label.uppercase(Locale.getDefault()),
                        modifier = Modifier.testTag("inventory_item_card_status_${item.id}"),
                        fontSize = 9.sp,
                        lineHeight = 11.sp,
                        letterSpacing = 0.45.sp,
                        fontWeight = FontWeight.Bold,
                        color = statusColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    modifier = Modifier.testTag("inventory_item_card_quantity_${item.id}"),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = item.stockQuantity.toString(),
                        fontSize = 22.sp,
                        lineHeight = 25.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.sp,
                        color = quantityColor,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = if (item.stockQuantity == 1) "unit" else "units",
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                }
            }

            HorizontalDivider(
                color = CarefluxTheme.colors.divider.copy(alpha = 0.9f),
                thickness = 1.dp
            )

            // Price and nearest expiry remain the two primary supporting facts.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 38.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                InventoryMetadataText(
                    modifier = Modifier.weight(1f),
                    label = "PRICE",
                    value = if (item.price > 0.0) {
                        "₦${"%,.2f".format(Locale.US, item.price)}"
                    } else {
                        "Not set"
                    },
                    valueTag = "inventory_item_card_price_${item.id}"
                )
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(36.dp)
                        .background(CarefluxTheme.colors.divider)
                )
                InventoryMetadataText(
                    modifier = Modifier.weight(1f),
                    label = "EXPIRY",
                    value = expiryLabel,
                    valueColor = when {
                        status.isExpired || status.hasExpiredBatch -> CarefluxTheme.colors.error
                        status.isExpiringSoon || status.hasExpiringBatch -> CarefluxTheme.colors.warning
                        else -> CarefluxTheme.colors.onSurface
                    },
                    valueTag = "inventory_item_card_expiry_${item.id}"
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            // Batch/reconciliation context is deliberately concise and never hidden.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${activeBatchCount} ${if (activeBatchCount == 1) "batch" else "batches"}",
                    fontSize = 9.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = CarefluxTheme.colors.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.testTag("inventory_item_card_batches_${item.id}")
                )
                if (reviewHint != null) {
                    Text(
                        text = reviewHint,
                        fontSize = 8.sp,
                        lineHeight = 10.sp,
                        color = if (status.hasBatchDiscrepancy) {
                            CarefluxTheme.colors.error
                        } else {
                            CarefluxTheme.colors.warning
                        },
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("inventory_item_card_review_hint_${item.id}")
                    )
                }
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
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = label,
            fontSize = 8.sp,
            lineHeight = 10.sp,
            letterSpacing = 0.55.sp,
            fontWeight = FontWeight.Bold,
            color = CarefluxTheme.colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(valueTag)
        )
    }
}
