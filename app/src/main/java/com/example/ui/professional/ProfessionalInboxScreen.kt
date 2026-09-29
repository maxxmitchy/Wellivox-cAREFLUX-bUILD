package com.example.ui.professional

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AvailabilityItemApiRequest
import com.example.data.ConsultationDto
import com.example.data.InventoryItem
import com.example.data.PharmacyRepository
import com.example.data.ProfessionalConversationMessageDto
import com.example.data.ProfessionalConversationResponseDto
import com.example.data.ProfessionalConversationSummaryDto
import com.example.data.ProfessionalInboxResponseDto
import com.example.data.RecommendationDto
import com.example.data.ReferralDto
import com.example.data.professional.ProfessionalInboxRepository
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProfessionalInboxScreen(
    repository: ProfessionalInboxRepository = remember { ProfessionalInboxRepository() },
    pharmacyRepository: PharmacyRepository? = null,
    localInventory: List<InventoryItem> = emptyList(),
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var selectedId by remember { mutableStateOf<String?>(null) }
    if (selectedId != null) {
        BackHandler { selectedId = null }
        ProfessionalConversationScreen(
            conversationId = selectedId!!,
            repository = repository,
            pharmacyRepository = pharmacyRepository,
            localInventory = localInventory,
            onBack = { selectedId = null },
            modifier = modifier
        )
    } else {
        if (onNavigateBack != null) {
            BackHandler { onNavigateBack() }
        }
        ProfessionalInboxList(
            repository = repository,
            onOpen = { selectedId = it },
            onNavigateBack = onNavigateBack,
            modifier = modifier
        )
    }
}

@Composable
private fun ProfessionalInboxList(
    repository: ProfessionalInboxRepository,
    onOpen: (String) -> Unit,
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var response by remember { mutableStateOf<ProfessionalInboxResponseDto?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var whatsappConnected by remember { mutableStateOf<Boolean?>(null) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        loading = true
        error = null
        scope.launch {
            repository.getWhatsAppConnection().onSuccess { whatsappConnected = it.success && it.identities.any { identity -> identity.isActive } }
            repository.getInbox()
                .onSuccess {
                    response = it
                    if (!it.success) error = it.error ?: "Unable to load professional inbox."
                }
                .onFailure { error = it.message ?: "Unable to load professional inbox." }
            loading = false
        }
    }
    LaunchedEffect(Unit) { refresh() }

    Column(
        modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onNavigateBack != null) {
                TextButton(onClick = onNavigateBack) {
                    Text("Back")
                }
                Spacer(Modifier.width(4.dp))
            }
            Column(Modifier.weight(1f)) {
                Text("Professional Inbox", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text("WhatsApp conversations requiring pharmacist action", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                whatsappConnected?.let { connected ->
                    Text(if (connected) "WhatsApp connected" else "WhatsApp not connected", style = MaterialTheme.typography.labelSmall, color = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                }
            }
            IconButton(onClick = { refresh() }) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh")
            }
        }
        Spacer(Modifier.height(12.dp))
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            error != null -> ProfessionalError(error!!, { refresh() })
            response?.conversations.isNullOrEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(42.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text("No conversations yet", fontWeight = FontWeight.SemiBold)
                    Text("Inbound WhatsApp conversations will appear here.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(response!!.conversations, key = { it.conversation.conversationId }) { item ->
                    ProfessionalConversationRow(item, onOpen)
                }
            }
        }
    }
}

@Composable
private fun ProfessionalConversationRow(item: ProfessionalConversationSummaryDto, onOpen: (String) -> Unit) {
    val message = item.lastMessage
    Card(
        Modifier.fillMaxWidth().clickable { onOpen(item.conversation.conversationId) },
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(44.dp), RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Chat, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.conversation.patientContactId, fontWeight = FontWeight.SemiBold)
                Text(
                    message?.content ?: "New conversation",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2
                )
                Text(
                    item.conversation.status.replace('_', ' '),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(formatTime(item.conversation.lastMessageAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ProfessionalConversationScreen(
    conversationId: String,
    repository: ProfessionalInboxRepository,
    pharmacyRepository: PharmacyRepository?,
    localInventory: List<InventoryItem>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var detail by remember { mutableStateOf<ProfessionalConversationResponseDto?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var medicine by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var networkResults by remember { mutableStateOf<List<Map<String, Any>>>(emptyList()) }
    var activeRequestId by remember { mutableStateOf<String?>(null) }
    var recordedAvailability by remember { mutableStateOf<List<AvailabilityItemApiRequest>>(emptyList()) }
    var activeRecommendation by remember { mutableStateOf<RecommendationDto?>(null) }
    var activeReferral by remember { mutableStateOf<ReferralDto?>(null) }
    var activeConsultation by remember { mutableStateOf<ConsultationDto?>(null) }
    var actionInProgress by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        loading = true
        scope.launch {
            repository.getConversation(conversationId)
                .onSuccess { detail = it; if (!it.success) error = it.error ?: "Unable to load conversation." }
                .onFailure { error = it.message ?: "Unable to load conversation." }
            loading = false
        }
    }
    LaunchedEffect(conversationId) { refresh() }

    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Inbox") }
            Text("Conversation", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(
                enabled = !actionInProgress,
                onClick = {
                    actionInProgress = true
                    scope.launch {
                        val lastPatientText = detail?.messages?.lastOrNull { it.direction == "INBOUND" }?.content
                        repository.escalateConsultation(conversationId, null, lastPatientText)
                            .onSuccess { res ->
                                if (res.success && res.consultation != null) {
                                    activeConsultation = res.consultation
                                    notice = if (res.consultation.highRiskFlagged) {
                                        "Clinical consultation started (High-risk clinical indicators flagged for pharmacist review)."
                                    } else {
                                        "Escalated to pharmacist clinical consultation."
                                    }
                                    refresh()
                                } else {
                                    notice = res.error ?: "Unable to escalate to consultation."
                                }
                            }
                            .onFailure { notice = it.message ?: "Unable to escalate to consultation." }
                        actionInProgress = false
                    }
                }
            ) {
                Text("Consult")
            }
            IconButton(onClick = { refresh() }) { Icon(Icons.Default.Refresh, contentDescription = "Refresh") }
        }

        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        if (error != null) {
            ProfessionalError(error!!, { refresh() })
            return@Column
        }

        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            detail?.conversation?.let { conversation ->
                item {
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text("Patient contact", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(conversation.patientContactId, fontWeight = FontWeight.Medium)
                            Text(
                                conversation.status.replace('_', ' ') + " · " + conversation.interactionType.replace('_', ' '),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            activeConsultation?.let { consult ->
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (consult.highRiskFlagged) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(
                                if (consult.highRiskFlagged) "High-Risk Clinical Consultation (${consult.status})" else "Clinical Consultation (${consult.status})",
                                fontWeight = FontWeight.SemiBold
                            )
                            if (consult.highRiskReasons.isNotEmpty()) {
                                Text("Flagged indicators: " + consult.highRiskReasons.joinToString(", "), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
            items(detail?.messages.orEmpty(), key = { it.messageId }) { MessageBubble(it) }
            if (notice != null) item { Text(notice!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        }

        Surface(tonalElevation = 2.dp) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Medicine request", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(medicine, { medicine = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Medicine / product") })
                OutlinedTextField(location, { location = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Patient location (optional)") })
                Button(
                    onClick = {
                        searching = true
                        notice = null
                        scope.launch {
                            repository.createMedicineRequest(conversationId, medicine, location)
                                .onSuccess { result ->
                                    val requestId = result.medicineRequest?.medicineRequestId
                                    if (requestId == null) {
                                        notice = result.error ?: "Medicine request was not created."
                                    } else {
                                        activeRequestId = requestId
                                        activeRecommendation = null
                                        activeReferral = null
                                        val network = pharmacyRepository?.searchAccessiblePharmacyInventory(medicine)
                                            ?.getOrElse { emptyList() }
                                            .orEmpty()
                                        networkResults = network

                                        if (network.isEmpty()) {
                                            val query = medicine.trim().lowercase()
                                            val localMatches = localInventory.filter {
                                                it.stockQuantity > 0 &&
                                                    listOf(it.name, it.brand, it.dosage, it.unitForm).joinToString(" ").lowercase().contains(query)
                                            }.take(20)
                                            if (localMatches.isEmpty()) {
                                                recordedAvailability = emptyList()
                                                notice = "Request recorded. No matching stock is available in the accessible pharmacy network."
                                            } else {
                                                val items = localMatches.map {
                                                    AvailabilityItemApiRequest(
                                                        pharmacyId = it.branchId.ifBlank { "CURRENT_PHARMACY" },
                                                        branchId = it.branchId,
                                                        productId = it.globalId.ifBlank { it.id.toString() },
                                                        displayName = listOf(it.name, it.dosage).filter { v -> v.isNotBlank() }.joinToString(" "),
                                                        availableQuantity = it.stockQuantity,
                                                        inventoryUpdatedAt = it.lastUpdated
                                                    )
                                                }
                                                repository.recordAvailability(requestId, items)
                                                    .onSuccess {
                                                        recordedAvailability = items
                                                        notice = "Availability recorded from the current branch inventory."
                                                    }
                                                    .onFailure { notice = "Request saved, but availability could not be recorded: " + (it.message ?: "unknown error") }
                                            }
                                        } else {
                                            val items = network.map {
                                                AvailabilityItemApiRequest(
                                                    pharmacyId = it["pharmacyId"]?.toString()?.ifBlank { it["branchId"]?.toString() ?: "" } ?: "",
                                                    branchId = it["branchId"]?.toString().orEmpty(),
                                                    productId = it["globalId"]?.toString()?.ifBlank { it["id"]?.toString() ?: "" } ?: "",
                                                    displayName = listOf(it["name"]?.toString().orEmpty(), it["dosage"]?.toString().orEmpty())
                                                        .filter { v -> v.isNotBlank() }.joinToString(" "),
                                                    availableQuantity = (it["resolvedStockQuantity"] as? Number)?.toInt(),
                                                    inventoryUpdatedAt = (it["lastUpdated"] as? Number)?.toLong()
                                                )
                                            }.filter { it.branchId.isNotBlank() && it.productId.isNotBlank() }

                                            repository.recordAvailability(requestId, items)
                                                .onSuccess {
                                                    recordedAvailability = items
                                                    notice = "Availability found across " + items.size + " accessible pharmacy result(s)."
                                                }
                                                .onFailure { notice = "Request saved, but availability could not be recorded: " + (it.message ?: "unknown error") }
                                        }
                                    }
                                }
                                .onFailure { notice = it.message ?: "Unable to create medicine request." }
                            searching = false
                        }
                    },
                    enabled = medicine.isNotBlank() && !searching,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (searching) CircularProgressIndicator(Modifier.size(18.dp))
                    else {
                        Icon(Icons.Default.Search, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Find Medicine")
                    }
                }
                if (recordedAvailability.isNotEmpty()) {
                    Text("Accessible pharmacy availability", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    recordedAvailability.take(20).forEach { item ->
                        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(item.displayName, fontWeight = FontWeight.SemiBold)
                                Text("Pharmacy: ${item.pharmacyId} · Branch: ${item.branchId}", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "Available: ${item.availableQuantity ?: 0}" +
                                        (item.inventoryUpdatedAt?.let { " · Last updated " + formatTime(it) } ?: ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                val reqId = activeRequestId
                                if (reqId != null && activeRecommendation == null) {
                                    OutlinedButton(
                                        enabled = !actionInProgress,
                                        onClick = {
                                            actionInProgress = true
                                            scope.launch {
                                                repository.createRecommendation(
                                                    medicineRequestId = reqId,
                                                    pharmacyId = item.pharmacyId,
                                                    branchId = item.branchId,
                                                    productId = item.productId
                                                ).onSuccess { res ->
                                                    if (res.success && res.recommendation != null) {
                                                        activeRecommendation = res.recommendation
                                                        notice = "Draft recommendation prepared for ${item.displayName}. Confirm and send to patient."
                                                    } else {
                                                        notice = res.error ?: "Unable to create recommendation."
                                                    }
                                                }.onFailure {
                                                    notice = it.message ?: "Unable to create recommendation."
                                                }
                                                actionInProgress = false
                                            }
                                        }
                                    ) {
                                        Text("Select & Recommend")
                                    }
                                }
                            }
                        }
                    }
                }
                activeRecommendation?.let { rec ->
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Recommendation (${rec.status})", fontWeight = FontWeight.SemiBold)
                            Text("Product: ${rec.productId} · Pharmacy: ${rec.pharmacyId} (${rec.branchId})", style = MaterialTheme.typography.bodySmall)
                            if (rec.status == "DRAFT") {
                                Button(
                                    enabled = !actionInProgress,
                                    onClick = {
                                        actionInProgress = true
                                        scope.launch {
                                            repository.sendRecommendation(rec.recommendationId)
                                                .onSuccess { res ->
                                                    if (res.success && res.recommendation != null) {
                                                        activeRecommendation = res.recommendation
                                                        notice = "Recommendation sent via trusted WhatsApp backend."
                                                        refresh()
                                                    } else {
                                                        notice = res.error ?: "Recommendation delivery failed."
                                                    }
                                                }
                                                .onFailure {
                                                    notice = it.message ?: "Recommendation delivery failed."
                                                }
                                            actionInProgress = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Send Recommendation via WhatsApp")
                                }
                            } else if (rec.status == "SENT" && activeReferral == null) {
                                OutlinedButton(
                                    enabled = !actionInProgress,
                                    onClick = {
                                        actionInProgress = true
                                        scope.launch {
                                            repository.createReferral(rec.recommendationId)
                                                .onSuccess { res ->
                                                    if (res.success && res.referral != null) {
                                                        activeReferral = res.referral
                                                        notice = "Pharmacy referral created (${res.referral.referralId})."
                                                    } else {
                                                        notice = res.error ?: "Unable to create referral."
                                                    }
                                                }
                                                .onFailure {
                                                    notice = it.message ?: "Unable to create referral."
                                                }
                                            actionInProgress = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Create Pharmacy Referral")
                                }
                            }
                        }
                    }
                }
                activeReferral?.let { ref ->
                    Text("Active Referral: ${ref.referralId} (${ref.status})", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ProfessionalConversationMessageDto) {
    val inbound = message.direction == "INBOUND"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (inbound) Arrangement.Start else Arrangement.End) {
        Surface(
            color = if (inbound) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(Modifier.widthIn(max = 320.dp).padding(10.dp)) {
                Text(message.content, style = MaterialTheme.typography.bodyMedium)
                Text(formatTime(message.receivedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ProfessionalError(message: String, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
            Icon(Icons.Default.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(8.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRetry) { Text("Try again") }
        }
    }
}

private fun formatTime(timestamp: Long): String {
    if (timestamp <= 0L) return ""
    return if (android.text.format.DateUtils.isToday(timestamp)) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
    } else {
        SimpleDateFormat("dd MMM", Locale.getDefault()).format(Date(timestamp))
    }
}
