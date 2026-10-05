package com.example.ui.inventory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.CanonicalProduct
import com.example.data.InventoryItem

@Composable
fun MasterCatalogueImportDialog(
    products: List<CanonicalProduct>,
    inventory: List<InventoryItem>,
    onDismiss: () -> Unit,
    onImport: (List<CanonicalProduct>) -> Unit,
    isImporting: Boolean = false
) {
    var query by remember { mutableStateOf("") }
    val existingIds = remember(inventory) { inventory.map { it.canonicalProductId }.filter { it.isNotBlank() }.toSet() }
    val available = remember(products, existingIds, query) {
        products.filter { it.id !in existingIds && (
            query.isBlank() ||
                it.name.contains(query, ignoreCase = true) ||
                it.brand.contains(query, ignoreCase = true) ||
                it.dosage.contains(query, ignoreCase = true) ||
                it.category.contains(query, ignoreCase = true)
        ) }
    }
    var selectedIds by remember(products, existingIds) { mutableStateOf(available.map { it.id }.toSet()) }

    AlertDialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        title = { Text("Build inventory from Careflux catalogue") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Select the products this pharmacy stocks. Imported products start with zero stock; configure quantity, price, batches and expiry from physical stock.")
                TextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search catalogue") })
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { selectedIds = available.map { it.id }.toSet() }, enabled = !isImporting) { Text("Select visible") }
                    OutlinedButton(onClick = { selectedIds = emptySet() }, enabled = !isImporting) { Text("Clear") }
                }
                Text(selectedIds.size.toString() + " selected • " + available.size + " available")
                LazyColumn(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(available, key = { it.id }) { product ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Checkbox(checked = product.id in selectedIds, onCheckedChange = { checked -> selectedIds = if (checked) selectedIds + product.id else selectedIds - product.id }, enabled = !isImporting)
                            Column(modifier = Modifier.padding(top = 8.dp)) {
                                Text(product.name)
                                Text(product.dosage + " • " + product.unitForm + " • " + product.brand)
                            }
                        }
                    }
                }
                if (isImporting) CircularProgressIndicator()
            }
        },
        confirmButton = { Button(onClick = { onImport(available.filter { it.id in selectedIds }) }, enabled = selectedIds.isNotEmpty() && !isImporting) { Text("Add selected to inventory") } },
        dismissButton = { OutlinedButton(onClick = onDismiss, enabled = !isImporting) { Text("Cancel") } }
    )
}
