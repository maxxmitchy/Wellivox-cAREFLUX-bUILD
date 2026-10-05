package com.example.ui.inventory

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.CanonicalProduct
import com.example.data.IngredientIntelligenceEngine
import com.example.data.InventoryItem
import com.example.ui.theme.CarefluxTheme

@Composable
fun IngredientIntelligenceDialog(
    inventory: List<InventoryItem>,
    catalogue: List<CanonicalProduct>,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val results = remember(query, inventory, catalogue) {
        IngredientIntelligenceEngine.search(query, inventory, catalogue)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(),
        title = { Text("Inventory Intelligence") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Search your current inventory by active ingredient. Use + for a combination, e.g. cetirizine + ammonium chloride.",
                    fontSize = 12.sp,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    label = { Text("Ingredient or combination") }
                )

                if (query.isNotBlank() && results.isEmpty()) {
                    Text(
                        "No stocked canonical products match this ingredient query.",
                        fontSize = 12.sp,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(results, key = { it.inventoryItem.id }) { match ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surfaceVariant)
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(match.product.name, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                                    Text(
                                        "${match.product.dosage} • ${match.product.unitForm} • Stock ${match.inventoryItem.stockQuantity}",
                                        fontSize = 11.sp
                                    )
                                    Text("Why this matched", fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                                    match.matchedIngredients.forEach { ingredient ->
                                        Text(
                                            "• " + ingredient.name +
                                                if (ingredient.strength.isBlank()) "" else " " + ingredient.strength +
                                                if (ingredient.role.isBlank()) "" else " — " + ingredient.role,
                                            fontSize = 11.sp,
                                            color = CarefluxTheme.colors.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
