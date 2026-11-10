package com.example.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.CarefluxPharmacyPromotionApi
import com.example.data.isEligiblePromotionInventoryItem

@Composable
fun PharmacyPromotionsScreen(viewModel: PharmacyViewModel) {
    val context = LocalContext.current
    val branchId = viewModel.currentPharmacistBranchId.collectAsStateWithLifecycle().value.orEmpty()
    val pharmacyContext by viewModel.pharmacyPromotionContext.collectAsStateWithLifecycle()
    val history by viewModel.pharmacyPromotionHistory.collectAsStateWithLifecycle()
    val inventoryItems by viewModel.inventoryItems.collectAsStateWithLifecycle()
    val inventoryBatches by viewModel.inventoryBatches.collectAsStateWithLifecycle()
    val eligibleInventoryItems = remember(inventoryItems, inventoryBatches, branchId) {
        val now = System.currentTimeMillis()
        inventoryItems.filter { item ->
            isEligiblePromotionInventoryItem(item, inventoryBatches, branchId, now)
        }
    }
    val isLoading by viewModel.pharmacyPromotionLoading.collectAsStateWithLifecycle()
    val error by viewModel.pharmacyPromotionError.collectAsStateWithLifecycle()

    var type by remember { mutableStateOf("discount") }
    var inventoryItemGlobalId by remember { mutableStateOf("") }
    var inventoryPickerExpanded by remember { mutableStateOf(false) }
    var headline by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var badge by remember { mutableStateOf("SPECIAL OFFER") }
    var cta by remember { mutableStateOf("Explore offer") }
    var theme by remember { mutableStateOf("green") }
    var startsAt by remember { mutableStateOf("") }
    var endsAt by remember { mutableStateOf("") }
    var imageUri by remember { mutableStateOf<Uri?>(null) }
    var imageName by remember { mutableStateOf("") }
    var contentType by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf<String?>(null) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val mime = context.contentResolver.getType(uri).orEmpty()
            if (mime in setOf("image/jpeg", "image/png", "image/webp")) {
                imageUri = uri
                contentType = mime
                imageName = when (mime) {
                    "image/jpeg" -> "promotion.jpg"
                    "image/png" -> "promotion.png"
                    else -> "promotion.webp"
                }
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                confirmation = "Choose a JPG, PNG or WebP image."
            }
        }
    }

    LaunchedEffect(branchId) {
        inventoryItemGlobalId = ""
        inventoryPickerExpanded = false
        if (branchId.isNotBlank()) viewModel.loadPharmacyPromotionContext()
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Pharmacy promotions", style = MaterialTheme.typography.headlineSmall)
        Text("Submit a sponsored product or service promotion for independent system-admin review.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (pharmacyContext != null) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(pharmacyContext!!.pharmacyName, style = MaterialTheme.typography.titleMedium)
                    Text(pharmacyContext!!.branchName, style = MaterialTheme.typography.bodySmall)
                    Text("${pharmacyContext!!.remaining} of ${pharmacyContext!!.dailyLimit} submissions remaining today",
                        style = MaterialTheme.typography.titleSmall)
                    Text("Quota date: ${pharmacyContext!!.localDate} (${pharmacyContext!!.timeZone})",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            Text("Pharmacy permissions and daily quota are being verified.", style = MaterialTheme.typography.bodySmall)
        }

        if (!error.isNullOrBlank()) Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
        if (!confirmation.isNullOrBlank()) Text(confirmation.orEmpty(), color = MaterialTheme.colorScheme.primary)
        if (isLoading) CircularProgressIndicator()

        Box {
            val selectedInventoryItem = eligibleInventoryItems.firstOrNull { it.globalId == inventoryItemGlobalId }
            OutlinedButton(
                onClick = { inventoryPickerExpanded = true },
                enabled = eligibleInventoryItems.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(selectedInventoryItem?.let { "${it.name} • ${it.dosage}" } ?: "Choose branch inventory item")
            }
            DropdownMenu(
                expanded = inventoryPickerExpanded,
                onDismissRequest = { inventoryPickerExpanded = false },
            ) {
                eligibleInventoryItems
                    .sortedBy { it.name.lowercase() }
                    .forEach { item ->
                        DropdownMenuItem(
                            text = { Text("${item.name} • ${item.dosage}") },
                            onClick = {
                                inventoryItemGlobalId = item.globalId
                                inventoryPickerExpanded = false
                            },
                        )
                    }
            }
        }
        OutlinedTextField(value = type, onValueChange = { type = it.trim() }, label = { Text("Promotion type (discount / health_service / bundle / campaign)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(value = headline, onValueChange = { headline = it.take(180) }, label = { Text("Headline") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(value = title, onValueChange = { title = it.take(180) }, label = { Text("Promotion title") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(value = description, onValueChange = { description = it.take(1200) }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
        OutlinedTextField(value = badge, onValueChange = { badge = it.take(60) }, label = { Text("Badge label") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(value = cta, onValueChange = { cta = it.take(60) }, label = { Text("Button label") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(value = theme, onValueChange = { theme = it.trim() }, label = { Text("Theme (green / sand / dark)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(value = startsAt, onValueChange = { startsAt = it }, label = { Text("Starts at (ISO-8601 with timezone offset)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(value = endsAt, onValueChange = { endsAt = it }, label = { Text("Ends at (ISO-8601 with timezone offset)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { imagePicker.launch(arrayOf("image/jpeg", "image/png", "image/webp")) }, enabled = !isLoading) {
                Text(if (imageUri == null) "Choose banner" else "Change banner")
            }
            Text(if (imageUri == null) "No banner selected" else imageName, style = MaterialTheme.typography.bodySmall)
        }

        Button(
            onClick = {
                confirmation = null
                val uri = imageUri
                if (branchId.isBlank() || pharmacyContext?.canSubmit != true || pharmacyContext?.remaining == 0) {
                    confirmation = "This branch is not eligible to submit another promotion."
                    return@Button
                }
                if (uri == null || eligibleInventoryItems.none { it.globalId == inventoryItemGlobalId } || headline.isBlank() || title.isBlank() ||
                    badge.isBlank() || cta.isBlank() || startsAt.isBlank() || endsAt.isBlank()) {
                    confirmation = "Complete the required fields and choose a banner image."
                    return@Button
                }
                val submission = CarefluxPharmacyPromotionApi.PromotionSubmission(
                    inventoryItemGlobalId = inventoryItemGlobalId, type = type, headline = headline, title = title,
                    description = description, badgeLabel = badge, ctaLabel = cta,
                    theme = theme, startsAt = startsAt, endsAt = endsAt, imagePath = "",
                )
                viewModel.submitPharmacyPromotion(uri, imageName, contentType, submission) { success, message ->
                    confirmation = message
                    if (success) {
                        inventoryItemGlobalId = ""; headline = ""; title = ""; description = ""
                        imageUri = null; imageName = ""; contentType = ""
                    }
                }
            },
            enabled = !isLoading && !viewModel.hasPendingPharmacyPromotionAttempt &&
                pharmacyContext?.canSubmit == true && (pharmacyContext?.remaining ?: 0) > 0,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Submit for review") }

        if (viewModel.hasPendingPharmacyPromotionAttempt) {
            Text(
                "An earlier submission is unresolved. Retry it using its saved request identity; do not create a different promotion yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
            Button(
                onClick = {
                    viewModel.retryPendingPharmacyPromotion { success, message ->
                        confirmation = message
                        if (success) {
                            inventoryItemGlobalId = ""; headline = ""; title = ""; description = ""
                            imageUri = null; imageName = ""; contentType = ""
                        }
                    }
                },
                enabled = !isLoading && pharmacyContext?.canSubmit == true,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Retry saved submission") }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Your promotion submissions", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { viewModel.loadPharmacyPromotionHistory() }) { Text("Refresh") }
        }
        if (history.isEmpty()) Text("No promotion submissions for this pharmacy yet.", style = MaterialTheme.typography.bodySmall)
        history.forEach { item ->
            Card(modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall)
                    Text(item.headline, style = MaterialTheme.typography.bodySmall)
                    Text("Status: ${item.status.replace('_', ' ')}", style = MaterialTheme.typography.labelMedium)
                    if (!item.reviewReason.isNullOrBlank()) Text("Review note: ${item.reviewReason}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
