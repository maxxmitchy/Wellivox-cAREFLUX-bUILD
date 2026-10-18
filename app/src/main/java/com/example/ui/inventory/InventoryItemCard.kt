package com.example.ui.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import coil.compose.AsyncImage
import com.example.ui.theme.CarefluxTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * High-speed operational stock row/card tailored for Nigerian pharmacy counters.
 * Emphasizes readable stock quantity, clear status, dosage/form, and quick action.
 */
@OptIn(ExperimentalLayoutApi::class)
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
    val now = System.currentTimeMillis()
    val status = InventoryEvaluation.evaluateItem(item, batches, now)
    var actionMenuExpanded by remember { mutableStateOf(false) }

    // Status styling tokens
    val (statusBg, statusFg, statusBorder) = when {
        status.isOutOfStock -> Triple(
            Color(0xFFFDE8E8),
            Color(0xFF9B1C1C),
            Color(0xFFF8B4B4)
        )
        status.isExpired -> Triple(
            Color(0xFFFDE8E8),
            Color(0xFFC81E1E),
            Color(0xFFF8B4B4)
        )
        status.hasExpiredBatch -> Triple(
            Color(0xFFFEF3C7),
            Color(0xFF991B1B),
            Color(0xFFFCA5A5)
        )
        status.isLowStock -> Triple(
            Color(0xFFFEF08A).copy(alpha = 0.6f),
            Color(0xFF854D0E),
            Color(0xFFFACC15)
        )
        status.isExpiringSoon || status.hasExpiringBatch -> Triple(
            Color(0xFFFEF3C7),
            Color(0xFFB45309),
            Color(0xFFFCD34D)
        )
        status.needsReview -> Triple(
            Color(0xFFE0E7FF),
            Color(0xFF3730A3),
            Color(0xFFC7D2FE)
        )
        else -> Triple(
            CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.5f),
            CarefluxTheme.colors.onSurfaceVariant,
            CarefluxTheme.colors.outlineVariant
        )
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clickable(onClickLabel = "View details for ${item.name}", onClick = onSelect),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = CarefluxTheme.colors.surface
        ),
        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            // Row 1: Product identity + image + stock figure.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.55f))
                        .border(1.dp, CarefluxTheme.colors.outlineVariant, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (!item.imageUri.isNullOrBlank()) {
                        AsyncImage(
                            model = item.imageUri,
                            contentDescription = "Product image: ${item.name}",
                            modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Image,
                            contentDescription = "No product image",
                            tint = CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = item.name.ifBlank { "Unnamed Medication" },
                        style = CarefluxTheme.typography.sectionTitle,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    val specParts = mutableListOf<String>()
                    if (item.dosage.isNotBlank()) specParts.add(item.dosage)
                    if (item.unitForm.isNotBlank()) specParts.add(item.unitForm)
                    if (specParts.isNotEmpty()) {
                        Text(
                            text = specParts.joinToString(" • "),
                            style = CarefluxTheme.typography.body,
                            fontSize = 12.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (cartQuantity > 0) {
                        Surface(
                            color = CarefluxTheme.colors.primaryContainer.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(5.dp),
                            border = BorderStroke(
                                1.dp,
                                CarefluxTheme.colors.primary.copy(alpha = 0.22f)
                            ),
                            modifier = Modifier.testTag("inventory_item_card_cart_" + item.id)
                        ) {
                            Text(
                                text = "In cart · " + cartQuantity,
                                style = CarefluxTheme.typography.metadata,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.primary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    if (item.brand.isNotBlank() && !item.brand.equals(item.name, ignoreCase = true)) {
                        Text(
                            text = "Brand: ${item.brand}",
                            style = CarefluxTheme.typography.metadata,
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                }

                Column(
                    horizontalAlignment = Alignment.End
                ) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = "${item.stockQuantity}",
                            style = CarefluxTheme.typography.kpiNumber,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (status.isOutOfStock) Color(0xFFC81E1E) else CarefluxTheme.colors.onSurface
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = if (item.stockQuantity == 1) "unit" else "units",
                            style = CarefluxTheme.typography.metadata,
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.height(3.dp))

                    Surface(
                        color = statusBg,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, statusBorder)
                    ) {
                        Text(
                            text = status.label,
                            color = statusFg,
                            style = CarefluxTheme.typography.metadata,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(5.dp))

            // Row 2: Secondary Context Pills (Category, Expiry, Batch, Price)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Category
                if (item.category.isNotBlank()) {
                    Surface(
                        color = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = item.category,
                            style = CarefluxTheme.typography.metadata,
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                // Selling Price
                if (item.price > 0) {
                    Text(
                        text = "₦%,.2f".format(Locale.getDefault(), item.price),
                        style = CarefluxTheme.typography.metadata,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )
                }

                // Batch Info
                if (status.activeBatchCount > 1) {
                    Text(
                        text = "${status.activeBatchCount} batches",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                } else if (item.batchNumber.isNotBlank()) {
                    Text(
                        text = "Batch: ${item.batchNumber}",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }

                // Expiry info
                if (status.nearestExpiryDate != null && status.nearestExpiryDate > 0) {
                    val sdf = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
                    val expiryStr = sdf.format(Date(status.nearestExpiryDate))
                    Text(
                        text = if (status.isExpired) "Expired $expiryStr" else "Exp: $expiryStr",
                        style = CarefluxTheme.typography.metadata,
                        color = if (status.isExpired || status.isExpiringSoon || status.hasExpiredBatch || status.hasExpiringBatch) statusFg else CarefluxTheme.colors.onSurfaceVariant,
                        fontWeight = if (status.isExpired || status.isExpiringSoon || status.hasExpiredBatch || status.hasExpiringBatch) FontWeight.Medium else FontWeight.Normal
                    )
                }

                // Min required stock info when low
                if (status.isLowStock) {
                    Text(
                        text = "Min threshold: ${item.minRequiredStock}",
                        style = CarefluxTheme.typography.metadata,
                        color = statusFg
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Compact secondary actions. The card itself remains the primary target.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Tap for stock details",
                    style = CarefluxTheme.typography.metadata,
                    fontSize = 10.sp,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                Spacer(modifier = Modifier.width(4.dp))
                Box {
                    IconButton(
                        onClick = { actionMenuExpanded = true },
                        modifier = Modifier.size(CarefluxTheme.spacing.minTouchTarget)
                    ) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Stock actions")
                    }
                    DropdownMenu(
                        expanded = actionMenuExpanded,
                        onDismissRequest = { actionMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Dispense") },
                            onClick = { actionMenuExpanded = false; onAddToCart() },
                            enabled = item.stockQuantity > 0
                        )
                        DropdownMenuItem(
                            text = { Text("Add New Batch") },
                            onClick = { actionMenuExpanded = false; onQuickReceive() }
                        )
                        DropdownMenuItem(
                            text = { Text("Adjust Stock") },
                            onClick = { actionMenuExpanded = false; onQuickAdjust() }
                        )
                    }
                }
            }
        }
    }
}
