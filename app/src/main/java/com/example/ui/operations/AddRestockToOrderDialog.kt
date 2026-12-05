package com.example.ui.operations

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.InventoryItem
import com.example.data.PurchaseOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AddRestockToOrderDialog(
    item: InventoryItem,
    draftOrders: List<PurchaseOrder>,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (purchaseOrderId: Long, quantity: Int, unitCost: Double) -> Unit,
    onCreateDraft: () -> Unit
) {
    var selectedPoId by remember(draftOrders) { mutableStateOf(draftOrders.firstOrNull()?.id) }
    var quantityText by remember(item.id) {
        mutableStateOf((item.minRequiredStock * 2 - item.stockQuantity).coerceAtLeast(1).toString())
    }
    var unitCostText by remember(item.id) { mutableStateOf("") }
    val quantity = quantityText.toIntOrNull()
    val unitCost = unitCostText.toDoubleOrNull()

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text("Add " + item.name + " to order", fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = listOf(item.dosage, item.unitForm).filter { it.isNotBlank() }.joinToString(" · ")
                        .ifBlank { "Inventory item" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = quantityText,
                    onValueChange = { quantityText = it.filter(Char::isDigit).take(7) },
                    label = { Text("Order quantity") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = unitCostText,
                    onValueChange = { unitCostText = it.filter { ch -> ch.isDigit() || ch == '.' }.take(12) },
                    label = { Text("Supplier unit cost (₦)") },
                    supportingText = { Text("Enter the current supplier cost; selling price is not assumed.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "If this item is already on the selected draft, its existing line quantity will be increased instead of creating a duplicate.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider()
                Text("Recent draft orders", style = MaterialTheme.typography.titleSmall)
                if (draftOrders.isEmpty()) {
                    Text(
                        "There are no editable drafts for this branch yet. Create a draft in Procurement, then return here to add this item.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(draftOrders, key = { it.id }) { po ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable(enabled = !isSaving) { selectedPoId = po.id }
                                    .padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedPoId == po.id,
                                    onClick = { selectedPoId = po.id },
                                    enabled = !isSaving
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(po.poNumber, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        text = po.supplierNameSnapshot + " · Updated " +
                                            SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(po.updatedAt)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "₦" + String.format(Locale.getDefault(), "%,.0f", po.totalCost),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(selectedPoId ?: return@Button, quantity ?: return@Button, unitCost ?: return@Button) },
                enabled = !isSaving && draftOrders.isNotEmpty() &&
                    selectedPoId != null && (quantity ?: 0) > 0 &&
                    unitCost != null && unitCost >= 0.0
            ) {
                if (isSaving) CircularProgressIndicator(strokeWidth = 2.dp)
                else Text("Add to draft")
            }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (draftOrders.isEmpty()) {
                    TextButton(onClick = onCreateDraft, enabled = !isSaving) { Text("Open procurement") }
                }
                TextButton(onClick = onDismiss, enabled = !isSaving) { Text("Cancel") }
            }
        },
        shape = RoundedCornerShape(18.dp)
    )
}
