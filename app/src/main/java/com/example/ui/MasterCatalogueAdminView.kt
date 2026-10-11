package com.example.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.CanonicalProduct
import com.example.data.CanonicalIngredientParser
import com.example.ui.theme.CarefluxTheme

@Composable
fun MasterCatalogueAdminView(viewModel: PharmacyViewModel) {
    val context = LocalContext.current
    val products by viewModel.remoteCanonicalProductCatalog.collectAsStateWithLifecycle()
    val catalogueListenerError by viewModel.canonicalCatalogListenerError.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var showEditor by remember { mutableStateOf(false) }
    var editingProduct by remember { mutableStateOf<CanonicalProduct?>(null) }
    var showImportInfo by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Providers/simulators do not consistently expose a filename or CSV MIME type.
        // Accept the selected document and let the parser validate the actual content.
        val csv = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: throw IllegalStateException("Unable to read selected file.")
        }.getOrElse {
            Toast.makeText(context, it.localizedMessage ?: "Unable to read CSV file.", Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        viewModel.importCanonicalProductsCsv(csv) { _, message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    val visible = remember(products, query) {
        products.filter {
            query.isBlank() ||
                it.name.contains(query, true) ||
                it.dosage.contains(query, true) ||
                it.brand.contains(query, true) ||
                it.category.contains(query, true) ||
                it.id.contains(query, true) ||
                it.activeIngredients.any { ingredient -> ingredient.name.contains(query, true) || ingredient.synonyms.any { synonym -> synonym.contains(query, true) } }
        }
    }
    val activeCount = products.count { it.isActive }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
            border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Careflux Master Catalogue", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Authoritative product identity used by pharmacy onboarding. Stock, batches, expiry and selling price remain pharmacy-specific.",
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                    AssistChip(
                        onClick = {},
                        label = { Text(activeCount.toString() + " active", fontSize = 10.sp) },
                        leadingIcon = { Icon(Icons.Filled.Inventory2, null, Modifier.size(15.dp)) }
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { editingProduct = null; showEditor = true }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add Product")
                    }
                    OutlinedButton(onClick = { launcher.launch(arrayOf("text/csv", "application/csv", "application/vnd.ms-excel", "text/plain", "application/octet-stream", "*/*")) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.UploadFile, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import CSV")
                    }
                    OutlinedButton(onClick = { showImportInfo = true }) { Text("CSV format") }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Search catalogue") }
                )
                if (catalogueListenerError != null) {
                    Text(
                        "Catalogue refresh failed: " + catalogueListenerError +
                            ". The catalogue may be stale until the listener reconnects or the underlying issue is resolved.",
                        fontSize = 11.sp,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }
        }

        if (products.isEmpty()) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface)) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.Inventory2, null, Modifier.size(36.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("No products published yet", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Add products manually or import a validated CSV. Nothing is exposed to pharmacy onboarding until it is published here.",
                        fontSize = 11.sp,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 620.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visible, key = { it.id }) { product ->
                    Card(
                        Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = if (product.isActive) CarefluxTheme.colors.surface else CarefluxTheme.colors.surfaceVariant
                        ),
                        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(product.name, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        product.dosage + " • " + product.unitForm + " • " + product.brand,
                                        fontSize = 11.sp,
                                        color = CarefluxTheme.colors.onSurfaceVariant
                                    )
                                }
                                AssistChip(onClick = {}, label = { Text(if (product.isActive) "ACTIVE" else "RETIRED", fontSize = 9.sp) })
                            }
                            Text(
                                "ID " + product.id + " • " + product.category +
                                    " • Min stock " + product.minStockThreshold +
                                    if (product.nafdacRegNumber.isBlank()) "" else " • NAFDAC " + product.nafdacRegNumber,
                                fontSize = 10.sp,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                            if (product.activeIngredients.isNotEmpty()) {
                                Text(
                                    "Active ingredients: " + product.activeIngredients.joinToString(" • ") { ingredient ->
                                        ingredient.name + if (ingredient.strength.isBlank()) "" else " " + ingredient.strength
                                    },
                                    fontSize = 10.sp,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                OutlinedButton(onClick = { editingProduct = product; showEditor = true }) {
                                    Icon(Icons.Filled.Edit, null, Modifier.size(15.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("Edit")
                                }
                                if (product.isActive) {
                                    Spacer(Modifier.width(6.dp))
                                    TextButton(
                                        onClick = {
                                            viewModel.retireCanonicalProduct(product) { _, message ->
                                                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    ) {
                                        Icon(Icons.Filled.Unarchive, null, Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Retire")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        CanonicalProductEditorDialog(
            product = editingProduct,
            onDismiss = { showEditor = false },
            onSave = { product ->
                viewModel.saveCanonicalProduct(product) { success, message ->
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    if (success) showEditor = false
                }
            }
        )
    }

    if (showImportInfo) {
        AlertDialog(
            onDismissRequest = { showImportInfo = false },
            title = { Text("Master Catalogue CSV") },
            text = {
                Text(
                    "Header columns:\n" +
                        "id,name,dosage,category,unitForm,brand,defaultPrice,minStockThreshold,nafdacRegNumber,defaultSupplier,isActive,activeIngredients\n\n" +
                        "Only name, dosage, category, unitForm and brand are required. IDs may be left blank; Careflux will generate stable CP- identifiers. Existing products with the same name + dosage + form + brand are rejected."
                )
            },
            confirmButton = { Button(onClick = { showImportInfo = false }) { Text("Got it") } }
        )
    }
}

@Composable
private fun CanonicalProductEditorDialog(
    product: CanonicalProduct?,
    onDismiss: () -> Unit,
    onSave: (CanonicalProduct) -> Unit
) {
    var name by remember(product) { mutableStateOf(product?.name.orEmpty()) }
    var dosage by remember(product) { mutableStateOf(product?.dosage.orEmpty()) }
    var category by remember(product) { mutableStateOf(product?.category.orEmpty()) }
    var unitForm by remember(product) { mutableStateOf(product?.unitForm.orEmpty()) }
    var brand by remember(product) { mutableStateOf(product?.brand.orEmpty()) }
    var price by remember(product) { mutableStateOf(if (product == null) "" else product.defaultPrice.toString()) }
    var minStock by remember(product) { mutableStateOf(if (product == null) "10" else product.minStockThreshold.toString()) }
    var nafdac by remember(product) { mutableStateOf(product?.nafdacRegNumber.orEmpty()) }
    var supplier by remember(product) { mutableStateOf(product?.defaultSupplier.orEmpty()) }
    var activeIngredients by remember(product) { mutableStateOf(CanonicalIngredientParser.serialize(product?.activeIngredients.orEmpty())) }
    var isActive by remember(product) { mutableStateOf(product?.isActive ?: true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (product == null) "Add Catalogue Product" else "Edit Catalogue Product") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Product name") }, singleLine = true) }
                item { OutlinedTextField(dosage, { dosage = it }, Modifier.fillMaxWidth(), label = { Text("Dosage / strength") }, singleLine = true) }
                item { OutlinedTextField(category, { category = it }, Modifier.fillMaxWidth(), label = { Text("Category") }, singleLine = true) }
                item { OutlinedTextField(unitForm, { unitForm = it }, Modifier.fillMaxWidth(), label = { Text("Unit / dosage form") }, singleLine = true) }
                item { OutlinedTextField(brand, { brand = it }, Modifier.fillMaxWidth(), label = { Text("Brand / manufacturer") }, singleLine = true) }
                item { OutlinedTextField(price, { price = it }, Modifier.fillMaxWidth(), label = { Text("Reference price") }, singleLine = true) }
                item { OutlinedTextField(minStock, { minStock = it }, Modifier.fillMaxWidth(), label = { Text("Minimum stock threshold") }, singleLine = true) }
                item { OutlinedTextField(nafdac, { nafdac = it }, Modifier.fillMaxWidth(), label = { Text("NAFDAC registration") }, singleLine = true) }
                item { OutlinedTextField(supplier, { supplier = it }, Modifier.fillMaxWidth(), label = { Text("Default supplier") }, singleLine = true) }
                item {
                    OutlinedTextField(
                        value = activeIngredients,
                        onValueChange = { activeIngredients = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp),
                        label = { Text("Active ingredients") },
                        supportingText = { Text("Format: name|strength|role|synonym1,synonym2; next ingredient|strength|role|...") }
                    )
                }
                if (product != null) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = isActive, onCheckedChange = { isActive = it })
                            Text("Published for pharmacy onboarding")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        CanonicalProduct(
                            id = product?.id.orEmpty(),
                            name = name,
                            dosage = dosage,
                            category = category,
                            unitForm = unitForm,
                            brand = brand,
                            defaultPrice = price.toDoubleOrNull() ?: 0.0,
                            minStockThreshold = minStock.toIntOrNull() ?: 10,
                            nafdacRegNumber = nafdac,
                            defaultSupplier = supplier,
                            isCustomAdded = true,
                            addedAt = product?.addedAt ?: System.currentTimeMillis(),
                            isActive = isActive,
                            retiredAt = if (isActive) null else product?.retiredAt,
                            retiredBy = if (isActive) "" else product?.retiredBy.orEmpty(),
                            activeIngredients = CanonicalIngredientParser.parse(activeIngredients)
                        )
                    )
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
