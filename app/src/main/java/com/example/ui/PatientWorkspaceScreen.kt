package com.example.ui

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.ClinicalIntervention
import com.example.data.Customer
import com.example.data.CustomerMedication
import com.example.data.InventoryItem
import com.example.ui.components.status.ConnectivityBanner
import com.example.ui.components.status.ConnectivityMode
import com.example.ui.components.status.ConnectivityState
import com.example.ui.theme.SlateBackgroundLight
import com.example.ui.theme.SlateBorderLight
import com.example.ui.theme.SlateTextMedium
import com.example.ui.theme.TealPrimary
import com.example.ui.theme.TealSurface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * UI/UX-07.2 presentation layer for the Patient workspace.
 *
 * This screen deliberately stays on top of the existing customer/patient,
 * medication, clinical-intervention and external-lookup paths. It does not
 * introduce a second repository, sync engine or clinical rule engine.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Suppress("UNUSED_PARAMETER")
@Composable
fun PatientWorkspaceScreen(
    customers: List<Customer>,
    customerMeds: List<CustomerMedication>,
    inventoryMeds: List<InventoryItem>,
    clinicalInterventions: List<ClinicalIntervention>,
    targetCustomerQuery: String? = null,
    initialSubTab: String? = null,
    onAddNewCustomerClick: () -> Unit,
    onEditCustomerClick: (Customer) -> Unit,
    onDeleteCustomer: (Customer) -> Unit,
    onAddPrescriptionClick: (Customer) -> Unit,
    onDeletePrescription: (CustomerMedication) -> Unit,
    onAddInterventionClick: (Customer) -> Unit,
    onMessagePatient: ((Customer) -> Unit)? = null,
    viewModel: PharmacyViewModel,
    context: Context
) {
    var query by remember { mutableStateOf(targetCustomerQuery ?: "") }
    var selectedPatient by remember { mutableStateOf<Customer?>(null) }
    var filter by remember {
        mutableStateOf(
            when (initialSubTab) {
                "refill_reminders", "refill", "refills", "reminders", "refill_queue" -> PatientFilter.REFILLS
                "interventions", "clinical", "clinical_followups", "followups" -> PatientFilter.FOLLOW_UP
                "attention" -> PatientFilter.ATTENTION
                else -> PatientFilter.ALL
            }
        )
    }
    val mutationState by viewModel.patientMutationState.collectAsStateWithLifecycle()
    val externalLookupState by viewModel.externalLookupState.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val lastSyncedTime by viewModel.lastSyncedTime.collectAsStateWithLifecycle()
    val outboxRecords by viewModel.outboxRecords.collectAsStateWithLifecycle()

    val pendingCustomerOutboxCount = remember(outboxRecords) {
        outboxRecords.count { record ->
            (record.status == "PENDING" || record.status == "IN_PROGRESS") &&
            (record.entityType == "CUSTOMER" || record.entityType == "CUSTOMER_MEDICATION" || record.entityType == "INTERVENTION")
        }
    }
    val failedCustomerOutboxCount = remember(outboxRecords) {
        outboxRecords.count { record ->
            record.status == "FAILED" &&
            (record.entityType == "CUSTOMER" || record.entityType == "CUSTOMER_MEDICATION" || record.entityType == "INTERVENTION")
        }
    }

    val connectivityState = remember(isOnline, syncState, lastSyncedTime, pendingCustomerOutboxCount, failedCustomerOutboxCount) {
        ConnectivityState(
            mode = resolveConnectivityMode(
                isOnline = isOnline,
                isSyncing = syncState is PharmacyViewModel.SyncState.Syncing,
                hasSyncError = syncState is PharmacyViewModel.SyncState.Error,
                pendingCount = pendingCustomerOutboxCount,
                failedCount = failedCustomerOutboxCount
            ),
            pendingCount = pendingCustomerOutboxCount,
            failedCount = failedCustomerOutboxCount,
            lastSyncedTime = lastSyncedTime,
            errorMessage = if (syncState is PharmacyViewModel.SyncState.Error) (syncState as PharmacyViewModel.SyncState.Error).message else null
        )
    }

    val now = System.currentTimeMillis()
    val horizon = 7L * 24L * 60L * 60L * 1000L

    fun medications(patient: Customer): List<CustomerMedication> = customerMeds.filter { it.customerId == patient.id }
    fun interventions(patient: Customer): List<ClinicalIntervention> = clinicalInterventions.filter { it.customerId == patient.id }
    fun needsRefillAttention(patient: Customer): Boolean = medications(patient).any {
        it.cycleDays > 0 && it.nextRefillDate > 0L && it.nextRefillDate <= now + horizon
    }
    fun hasPendingFollowUp(patient: Customer): Boolean = interventions(patient).any {
        it.currentStatus.equals("Pending", ignoreCase = true)
    }

    LaunchedEffect(targetCustomerQuery, customers) {
        if (!targetCustomerQuery.isNullOrBlank()) {
            val match = customers.firstOrNull {
                it.id.toString() == targetCustomerQuery ||
                    it.name.equals(targetCustomerQuery, ignoreCase = true) ||
                    it.name.contains(targetCustomerQuery, ignoreCase = true) ||
                    it.phoneNumber.contains(targetCustomerQuery, ignoreCase = true)
            }
            query = match?.name ?: targetCustomerQuery
            if (match != null) selectedPatient = match
        }
    }

    val refillCount = customers.count(::needsRefillAttention)
    val followUpCount = customers.count(::hasPendingFollowUp)
    val attentionCount = customers.count { needsRefillAttention(it) || hasPendingFollowUp(it) }
    val normalizedQuery = query.trim()
    val patients = customers.filter { patient ->
        val searchMatch = normalizedQuery.isBlank() ||
            patient.name.contains(normalizedQuery, ignoreCase = true) ||
            patient.phoneNumber.contains(normalizedQuery, ignoreCase = true) ||
            patient.notes.contains(normalizedQuery, ignoreCase = true) ||
            medications(patient).any { it.medicationName.contains(normalizedQuery, ignoreCase = true) }
        val filterMatch = when (filter) {
            PatientFilter.ALL -> true
            PatientFilter.ATTENTION -> needsRefillAttention(patient) || hasPendingFollowUp(patient)
            PatientFilter.REFILLS -> needsRefillAttention(patient)
            PatientFilter.FOLLOW_UP -> hasPendingFollowUp(patient)
        }
        searchMatch && filterMatch
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "PATIENT CARE",
                    style = MaterialTheme.typography.labelMedium,
                    color = TealPrimary,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(2.dp))
                Text("Patients", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    if (customers.isEmpty()) "Manage medicines, refills and follow-ups"
                    else "${customers.size} patient${if (customers.size == 1) "" else "s"} in this workspace",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateTextMedium
                )
            }
            Button(
                onClick = onAddNewCustomerClick,
                modifier = Modifier.height(48.dp).testTag("patient_workspace_add"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary),
                contentPadding = PaddingValues(horizontal = 14.dp)
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text("Add Patient", fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(12.dp))
        Card(
            modifier = Modifier.fillMaxWidth().testTag("patient_workspace_overview"),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = TealSurface),
            border = BorderStroke(1.dp, SlateBorderLight.copy(alpha = 0.7f))
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                PatientOverviewMetric("Patients", customers.size.toString())
                PatientOverviewMetric("Attention", attentionCount.toString())
                PatientOverviewMetric("Refills", refillCount.toString())
                PatientOverviewMetric("Follow-ups", followUpCount.toString())
            }
        }

        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().height(60.dp).testTag("patient_workspace_search"),
            singleLine = true,
            label = { Text("Find a patient") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Search patients") },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear patient search")
                    }
                }
            },
            placeholder = { Text("Name, phone number, or medication") },
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = SlateBorderLight,
                focusedBorderColor = TealPrimary,
                unfocusedContainerColor = SlateBackgroundLight,
                focusedContainerColor = TealSurface
            )
        )

        // External registry access is always explicit. Typing a phone number
        // never starts a remote lookup by itself.
        val cleanPhone = query.filter(Char::isDigit)
        if (cleanPhone.length >= 10) {
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = { viewModel.checkAndAutoSyncExternalPatientByPhone(query) },
                modifier = Modifier.height(48.dp).testTag("explicit_external_lookup_button"),
                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary),
                contentPadding = PaddingValues(horizontal = 14.dp)
            ) {
                Icon(Icons.Filled.CloudDownload, contentDescription = "External patient lookup")
                Spacer(Modifier.width(6.dp))
                Text("Lookup external registry")
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PatientFilterChip("All ${customers.size}", filter == PatientFilter.ALL, { filter = PatientFilter.ALL }, "patient_filter_all")
            PatientFilterChip("Attention $attentionCount", filter == PatientFilter.ATTENTION, { filter = PatientFilter.ATTENTION }, "patient_filter_attention")
            PatientFilterChip("Refills $refillCount", filter == PatientFilter.REFILLS, { filter = PatientFilter.REFILLS }, "patient_filter_refills")
            PatientFilterChip("Follow-ups $followUpCount", filter == PatientFilter.FOLLOW_UP, { filter = PatientFilter.FOLLOW_UP }, "patient_filter_followups")
        }

        if (connectivityState.mode != ConnectivityMode.SYNCED) {
            Spacer(Modifier.height(6.dp))
            ConnectivityBanner(
                state = connectivityState,
                onRetryClick = { viewModel.triggerImmediateSync() },
                modifier = Modifier.fillMaxWidth()
            )
        }

        PatientMutationLifecycleBanner(state = mutationState, onDismiss = { viewModel.clearPatientMutationState() })
        ExternalLookupStatusBanner(status = externalLookupState, onDismiss = { viewModel.resetExternalLookupState() })

        when {
            customers.isEmpty() && query.isBlank() -> PatientWorkspaceEmptyState(
                modifier = Modifier.fillMaxWidth().weight(1f),
                onAddPatient = onAddNewCustomerClick
            )
            patients.isEmpty() -> PatientWorkspaceNoResults(
                modifier = Modifier.fillMaxWidth().weight(1f),
                query = query,
                filter = filter,
                onClear = { query = ""; filter = PatientFilter.ALL }
            )
            else -> LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp)
            ) {
                items(patients, key = { it.id }) { patient ->
                    PatientWorkspaceCard(
                        patient = patient,
                        medications = medications(patient),
                        refillAttention = needsRefillAttention(patient),
                        followUp = hasPendingFollowUp(patient),
                        onOpen = { selectedPatient = patient },
                        onEdit = { onEditCustomerClick(patient) },
                        onAddMedication = { onAddPrescriptionClick(patient) },
                        onAddIntervention = { onAddInterventionClick(patient) }
                    )
                }
            }
        }
    }

    selectedPatient?.let { patient ->
        PatientWorkspaceDetailSheet(
            patient = patient,
            medications = medications(patient),
            interventions = interventions(patient),
            refillAttention = needsRefillAttention(patient),
            onDismiss = { selectedPatient = null },
            onEdit = { selectedPatient = null; onEditCustomerClick(patient) },
            onAddMedication = { onAddPrescriptionClick(patient) },
            onAddIntervention = { onAddInterventionClick(patient) },
            onMessage = onMessagePatient?.let { callback -> { callback(patient) } },
            onDeleteMedication = { onDeletePrescription(it) },
            onDelete = { selectedPatient = null; onDeleteCustomer(patient) }
        )
    }
}

private enum class PatientFilter { ALL, ATTENTION, REFILLS, FOLLOW_UP }

@Composable
private fun PatientOverviewMetric(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, color = TealPrimary, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = SlateTextMedium, maxLines = 1)
    }
}

@Composable
private fun PatientFilterChip(label: String, selected: Boolean, onClick: () -> Unit, tag: String) {
    AssistChip(
        onClick = onClick,
        label = { Text(label, fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
        modifier = Modifier.height(48.dp).testTag(tag),
        colors = AssistChipDefaults.assistChipColors(
            containerColor = if (selected) TealSurface else SlateBackgroundLight,
            labelColor = if (selected) TealPrimary else SlateTextMedium
        ),
        border = BorderStroke(1.dp, if (selected) TealPrimary else SlateBorderLight)
    )
}

@Composable
private fun PatientWorkspaceCard(
    patient: Customer,
    medications: List<CustomerMedication>,
    refillAttention: Boolean,
    followUp: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onAddMedication: () -> Unit,
    onAddIntervention: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("patient_card_${patient.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, SlateBorderLight.copy(alpha = 0.7f))
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier.size(42.dp).background(TealSurface, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Filled.Person, contentDescription = null, tint = TealPrimary) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        patient.name.ifBlank { "Unnamed patient" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (patient.phoneNumber.isNotBlank()) Text(patient.phoneNumber, style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                }
                TextButton(onClick = onOpen, modifier = Modifier.height(48.dp).testTag("patient_open_${patient.id}")) { Text("Open") }
            }

            if (medications.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Medication, contentDescription = null, modifier = Modifier.size(17.dp), tint = SlateTextMedium)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${medications.size} medication record${if (medications.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateTextMedium
                    )
                }
            }

            if (refillAttention || followUp) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (refillAttention) PatientStatusBadge(Icons.Filled.CalendarMonth, "Refill attention")
                    if (followUp) PatientStatusBadge(Icons.Filled.EventNote, "Follow-up")
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onAddMedication, modifier = Modifier.height(48.dp)) { Text("Add medication") }
                TextButton(onClick = onAddIntervention, modifier = Modifier.height(48.dp)) { Text("Record care") }
                TextButton(onClick = onEdit, modifier = Modifier.height(48.dp)) { Text("Edit") }
            }
        }
    }
}

@Composable
private fun PatientStatusBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    Row(
        modifier = Modifier.background(TealSurface, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = TealPrimary)
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 11.sp, color = TealPrimary, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PatientWorkspaceEmptyState(modifier: Modifier = Modifier, onAddPatient: () -> Unit) {
    Column(
        modifier = modifier.padding(horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier.size(64.dp).background(TealSurface, RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Filled.Person, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(34.dp)) }
        Spacer(Modifier.height(14.dp))
        Text("No patients yet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Add your first patient to manage medicines, refills and clinical follow-ups.",
            style = MaterialTheme.typography.bodyMedium,
            color = SlateTextMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp)
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onAddPatient, modifier = Modifier.height(48.dp), shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = TealPrimary)) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Add Patient")
        }
    }
}

@Composable
private fun PatientWorkspaceNoResults(
    modifier: Modifier = Modifier,
    query: String,
    filter: PatientFilter,
    onClear: () -> Unit
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = if (filter == PatientFilter.ATTENTION) Icons.Filled.WarningAmber else Icons.Filled.Search,
            contentDescription = null,
            tint = SlateTextMedium,
            modifier = Modifier.size(32.dp)
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = if (query.isBlank()) "Nothing needs attention" else "No matching patients",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (query.isBlank()) "There are no patients in this queue right now." else "Try another name, phone number or medication.",
            style = MaterialTheme.typography.bodySmall,
            color = SlateTextMedium,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = onClear, modifier = Modifier.height(48.dp)) { Text("Clear filters") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PatientWorkspaceDetailSheet(
    patient: Customer,
    medications: List<CustomerMedication>,
    interventions: List<ClinicalIntervention>,
    refillAttention: Boolean,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onAddMedication: () -> Unit,
    onAddIntervention: () -> Unit,
    onMessage: (() -> Unit)?,
    onDeleteMedication: (CustomerMedication) -> Unit,
    onDelete: () -> Unit
) {
    var showDeleteConfirmation by remember { mutableStateOf(false) }
    var medicationToDelete by remember { mutableStateOf<CustomerMedication?>(null) }
    val scrollState = rememberScrollState()

    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag("patient_detail_sheet")) {
        Column(Modifier.fillMaxWidth().verticalScroll(scrollState).padding(horizontal = 20.dp).navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(48.dp).background(TealSurface, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Filled.Person, contentDescription = null, tint = TealPrimary) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(patient.name.ifBlank { "Unnamed patient" }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    if (patient.phoneNumber.isNotBlank()) Text(patient.phoneNumber, color = SlateTextMedium)
                    val demographics = listOfNotNull(
                        patient.age.takeIf { it > 0 }?.let { "$it yrs" },
                        patient.gender.takeIf { it.isNotBlank() }
                    ).joinToString(" • ")
                    if (demographics.isNotBlank()) Text(demographics, color = SlateTextMedium)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) { Icon(Icons.Filled.Close, contentDescription = "Close patient details") }
            }

            Spacer(Modifier.height(14.dp))
            if (refillAttention) { PatientStatusBadge(Icons.Filled.CalendarMonth, "Refill attention"); Spacer(Modifier.height(10.dp)) }

            if (patient.allergies.isNotBlank()) {
                Text("Allergies", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(patient.allergies, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
            }

            if (patient.notes.isNotBlank()) {
                Text("Notes", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(patient.notes)
                Spacer(Modifier.height(12.dp))
            }

            Text("Medications", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            if (medications.isEmpty()) {
                Text("No medication records yet.", color = SlateTextMedium)
            } else {
                medications.take(8).forEach { medication ->
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = SlateBackgroundLight)) {
                        Column(Modifier.padding(10.dp)) {
                            Text(medication.medicationName, fontWeight = FontWeight.SemiBold)
                            if (medication.customDosage.isNotBlank()) Text(medication.customDosage, style = MaterialTheme.typography.bodySmall)
                            if (medication.nextRefillDate > 0L) {
                                Text(
                                    "Next refill: ${SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(medication.nextRefillDate))}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SlateTextMedium
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { medicationToDelete = medication }, modifier = Modifier.height(48.dp)) {
                                    Text("Remove", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                if (medications.size > 8) Text("+ ${medications.size - 8} more medication records", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
            }

            Spacer(Modifier.height(14.dp))
            Text("Clinical care", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            if (interventions.isEmpty()) {
                Text("No clinical intervention records yet.", color = SlateTextMedium)
            } else {
                interventions.sortedByDescending { it.dateAdded }.take(5).forEach { intervention ->
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = SlateBackgroundLight)) {
                        Column(Modifier.padding(10.dp)) {
                            Text(intervention.interventionType.ifBlank { "Clinical intervention" }, fontWeight = FontWeight.SemiBold)
                            if (intervention.currentStatus.isNotBlank()) Text("Status: ${intervention.currentStatus}", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                            if (intervention.presentation.isNotBlank()) Text("Presentation: ${intervention.presentation}", style = MaterialTheme.typography.bodySmall)
                            if (intervention.testResults.isNotBlank()) Text("Tests: ${intervention.testResults}", style = MaterialTheme.typography.bodySmall)
                            if (intervention.recommendation.isNotBlank()) Text("Recommendation: ${intervention.recommendation}", style = MaterialTheme.typography.bodySmall)
                            if (intervention.actionTaken.isNotBlank()) Text("Action taken: ${intervention.actionTaken}", style = MaterialTheme.typography.bodySmall)
                            if (intervention.outcome.isNotBlank()) Text("Outcome: ${intervention.outcome}", style = MaterialTheme.typography.bodySmall)
                            val followUpState = listOfNotNull(
                                if (intervention.followUpDay3Sent) "3-day follow-up sent" else null,
                                if (intervention.followUpDay7Sent) "7-day follow-up sent" else null,
                                if (intervention.followUpDay14Sent) "14-day follow-up sent" else null
                            ).joinToString(" • ")
                            if (followUpState.isNotBlank()) Text(followUpState, style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                if (interventions.size > 5) Text("+ ${interventions.size - 5} more clinical records", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
            }

            Spacer(Modifier.height(4.dp))
            Text(
                if (interventions.any { it.currentStatus.equals("Pending", ignoreCase = true) }) "Follow-up is pending." else "No pending follow-up recorded.",
                color = SlateTextMedium
            )

            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAddMedication, modifier = Modifier.weight(1f).height(48.dp), colors = ButtonDefaults.buttonColors(containerColor = TealPrimary)) { Text("Medication") }
                Button(onClick = onAddIntervention, modifier = Modifier.weight(1f).height(48.dp), colors = ButtonDefaults.buttonColors(containerColor = TealPrimary)) { Text("Record care") }
            }
            onMessage?.let { messageAction ->
                TextButton(onClick = messageAction, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Message patient") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onEdit, modifier = Modifier.height(48.dp)) { Text("Edit patient") }
                TextButton(onClick = { showDeleteConfirmation = true }, modifier = Modifier.height(48.dp)) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    medicationToDelete?.let { medication ->
        AlertDialog(
            onDismissRequest = { medicationToDelete = null },
            title = { Text("Remove medication record?") },
            text = { Text("Remove ${medication.medicationName} from this patient's medication records? This uses the existing deletion flow.") },
            confirmButton = {
                TextButton(onClick = { medicationToDelete = null; onDeleteMedication(medication) }, modifier = Modifier.height(48.dp)) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { medicationToDelete = null }, modifier = Modifier.height(48.dp)) { Text("Cancel") }
            }
        )
    }

    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            title = { Text("Delete patient?") },
            text = { Text("This will use the existing patient deletion flow. Make sure you intend to remove ${patient.name.ifBlank { "this patient" }}.") },
            confirmButton = {
                TextButton(onClick = { showDeleteConfirmation = false; onDelete() }, modifier = Modifier.height(48.dp)) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmation = false }, modifier = Modifier.height(48.dp)) { Text("Cancel") }
            }
        )
    }
}
