package com.example.ui

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
import com.example.ui.theme.SlateBackgroundLight
import com.example.ui.theme.SlateBorderLight
import com.example.ui.theme.SlateTextMedium
import com.example.ui.theme.TealPrimary
import com.example.ui.theme.TealSurface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** UI/UX-07.2 presentation layer for the Patient workspace. */
@OptIn(ExperimentalMaterial3Api::class)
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
    viewModel: PharmacyViewModel,
    context: Context
) {
    var query by remember { mutableStateOf(targetCustomerQuery ?: "") }
    var selected by remember { mutableStateOf<Customer?>(null) }
    var filter by remember {
        mutableStateOf(
            when (initialSubTab) {
                "refill_reminders", "refill", "refills", "reminders", "refill_queue" -> PatientFilter.REFILLS
                "interventions", "clinical", "clinical_followups", "followups" -> PatientFilter.FOLLOW_UP
                else -> PatientFilter.ALL
            }
        )
    }
    val mutationState by viewModel.patientMutationState.collectAsStateWithLifecycle()
    val externalLookupState by viewModel.externalLookupState.collectAsStateWithLifecycle()
    val now = System.currentTimeMillis()
    val horizon = 7L * 24L * 60L * 60L * 1000L
    fun meds(p: Customer) = customerMeds.filter { it.customerId == p.id }
    fun interventions(p: Customer) = clinicalInterventions.filter { it.customerId == p.id }
    fun refill(p: Customer) = meds(p).any { it.cycleDays > 0 && it.nextRefillDate <= now + horizon }
    fun followUp(p: Customer) = interventions(p).any { it.currentStatus.equals("Pending", true) }

    LaunchedEffect(targetCustomerQuery, customers) {
        if (!targetCustomerQuery.isNullOrBlank()) {
            val match = customers.firstOrNull {
                it.id.toString() == targetCustomerQuery ||
                    it.name.equals(targetCustomerQuery, true) ||
                    it.name.contains(targetCustomerQuery, true) ||
                    it.phoneNumber.contains(targetCustomerQuery, true)
            }
            query = match?.name ?: targetCustomerQuery
            if (match != null) selected = match
        }
    }

    val refillCount = customers.count(::refill)
    val followUpCount = customers.count(::followUp)
    val attentionCount = customers.count { refill(it) || followUp(it) }
    val patients = customers.filter { p ->
        val q = query.trim()
        val searchMatch = q.isBlank() || p.name.contains(q, true) || p.phoneNumber.contains(q, true) ||
            p.notes.contains(q, true) || meds(p).any { it.medicationName.contains(q, true) }
        val filterMatch = when (filter) {
            PatientFilter.ALL -> true
            PatientFilter.ATTENTION -> refill(p) || followUp(p)
            PatientFilter.REFILLS -> refill(p)
            PatientFilter.FOLLOW_UP -> followUp(p)
        }
        searchMatch && filterMatch
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Patients", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    if (customers.isEmpty()) "Manage medicines, refills and follow-ups"
                    else "${customers.size} patient${if (customers.size == 1) "" else "s"} in this workspace",
                    style = MaterialTheme.typography.bodySmall, color = SlateTextMedium
                )
            }
            Button(
                onClick = onAddNewCustomerClick,
                modifier = Modifier.height(48.dp).testTag("patient_workspace_add"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary),
                contentPadding = PaddingValues(horizontal = 14.dp)
            ) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(5.dp)); Text("Add Patient", fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("patient_workspace_search"),
            leadingIcon = { Icon(Icons.Filled.Search, "Search patients") },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }, Modifier.size(48.dp)) { Icon(Icons.Filled.Close, "Clear patient search") } },
            placeholder = { Text("Search name, phone or medication") }, shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = SlateBorderLight, focusedBorderColor = TealPrimary,
                unfocusedContainerColor = SlateBackgroundLight, focusedContainerColor = TealSurface
            )
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PatientFilterChip("All ${customers.size}", filter == PatientFilter.ALL, { filter = PatientFilter.ALL }, "patient_filter_all")
            PatientFilterChip("Attention $attentionCount", filter == PatientFilter.ATTENTION, { filter = PatientFilter.ATTENTION }, "patient_filter_attention")
            PatientFilterChip("Refills $refillCount", filter == PatientFilter.REFILLS, { filter = PatientFilter.REFILLS }, "patient_filter_refills")
            PatientFilterChip("Follow-ups $followUpCount", filter == PatientFilter.FOLLOW_UP, { filter = PatientFilter.FOLLOW_UP }, "patient_filter_followups")
        }
        PatientMutationLifecycleBanner(mutationState) { viewModel.clearPatientMutationState() }
        ExternalLookupStatusBanner(externalLookupState) { viewModel.resetExternalLookupState() }

        when {
            customers.isEmpty() && query.isBlank() -> PatientWorkspaceEmptyState(onAddNewCustomerClick)
            patients.isEmpty() -> PatientWorkspaceNoResults(query, filter) { query = ""; filter = PatientFilter.ALL }
            else -> LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp)
            ) {
                items(patients, key = { it.id }) { p ->
                    PatientWorkspaceCard(
                        patient = p, medications = meds(p), refillAttention = refill(p), followUp = followUp(p),
                        onOpen = { selected = p }, onEdit = { onEditCustomerClick(p) },
                        onAddMedication = { onAddPrescriptionClick(p) }, onAddIntervention = { onAddInterventionClick(p) }
                    )
                }
            }
        }
    }

    selected?.let { p ->
        PatientWorkspaceDetailSheet(
            patient = p, medications = meds(p), interventions = interventions(p), refillAttention = refill(p),
            onDismiss = { selected = null }, onEdit = { selected = null; onEditCustomerClick(p) },
            onAddMedication = { onAddPrescriptionClick(p) }, onAddIntervention = { onAddInterventionClick(p) },
            onDelete = { selected = null; onDeleteCustomer(p) }
        )
    }
}

private enum class PatientFilter { ALL, ATTENTION, REFILLS, FOLLOW_UP }

@Composable
private fun PatientFilterChip(label: String, selected: Boolean, onClick: () -> Unit, tag: String) {
    AssistChip(
        onClick = onClick,
        label = { Text(label, fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
        modifier = Modifier.height(40.dp).testTag(tag),
        colors = AssistChipDefaults.assistChipColors(
            containerColor = if (selected) TealSurface else SlateBackgroundLight,
            labelColor = if (selected) TealPrimary else SlateTextMedium
        ),
        border = BorderStroke(1.dp, if (selected) TealPrimary else SlateBorderLight)
    )
}

@Composable
private fun PatientWorkspaceCard(
    patient: Customer, medications: List<CustomerMedication>, refillAttention: Boolean, followUp: Boolean,
    onOpen: () -> Unit, onEdit: () -> Unit, onAddMedication: () -> Unit, onAddIntervention: () -> Unit
) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).testTag("patient_card_${patient.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, SlateBorderLight.copy(alpha = 0.7f))
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.size(42.dp).background(TealSurface, RoundedCornerShape(12.dp)), Alignment.Center) {
                    Icon(Icons.Filled.Person, null, tint = TealPrimary)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(patient.name.ifBlank { "Unnamed patient" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (patient.phoneNumber.isNotBlank()) Text(patient.phoneNumber, style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                }
                TextButton(onClick = onEdit, Modifier.height(48.dp)) { Text("Open") }
            }
            if (medications.isNotEmpty()) {
                Spacer(Modifier.height(8.dp)); Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Medication, null, Modifier.size(17.dp), tint = SlateTextMedium); Spacer(Modifier.width(6.dp))
                    Text("${medications.size} active medication${if (medications.size == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                }
            }
            if (refillAttention || followUp) {
                Spacer(Modifier.height(8.dp)); Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (refillAttention) PatientStatusBadge(Icons.Filled.CalendarMonth, "Refill attention")
                    if (followUp) PatientStatusBadge(Icons.Filled.EventNote, "Follow-up")
                }
            }
            Spacer(Modifier.height(8.dp)); HorizontalDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onAddMedication, Modifier.height(48.dp)) { Text("Add medication") }
                TextButton(onClick = onAddIntervention, Modifier.height(48.dp)) { Text("Record care") }
            }
        }
    }
}

@Composable
private fun PatientStatusBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    Row(Modifier.background(TealSurface, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 5.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(14.dp), tint = TealPrimary); Spacer(Modifier.width(4.dp)); Text(label, 11.sp, TealPrimary, FontWeight.SemiBold)
    }
}

@Composable
private fun PatientWorkspaceEmptyState(onAddPatient: () -> Unit) {
    Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 18.dp), Alignment.CenterHorizontally, Arrangement.Center) {
        Box(Modifier.size(64.dp).background(TealSurface, RoundedCornerShape(18.dp)), Alignment.Center) { Icon(Icons.Filled.Person, null, TealPrimary, Modifier.size(34.dp)) }
        Spacer(Modifier.height(14.dp)); Text("No patients yet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp)); Text("Add your first patient to manage medicines, refills and clinical follow-ups.", MaterialTheme.typography.bodyMedium, SlateTextMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
        Spacer(Modifier.height(16.dp)); Button(onClick = onAddPatient, Modifier.height(48.dp), RoundedCornerShape(12.dp), ButtonDefaults.buttonColors(containerColor = TealPrimary)) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Add Patient") }
    }
}

@Composable
private fun PatientWorkspaceNoResults(query: String, filter: PatientFilter, onClear: () -> Unit) {
    Column(Modifier.fillMaxWidth().weight(1f), Alignment.CenterHorizontally, Arrangement.Center) {
        Icon(if (filter == PatientFilter.ATTENTION) Icons.Filled.WarningAmber else Icons.Filled.Search, null, SlateTextMedium, Modifier.size(32.dp))
        Spacer(Modifier.height(10.dp)); Text(if (query.isBlank()) "Nothing needs attention" else "No matching patients", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp)); Text(if (query.isBlank()) "There are no patients in this queue right now." else "Try another name, phone number or medication.", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
        Spacer(Modifier.height(10.dp)); TextButton(onClick = onClear, Modifier.height(48.dp)) { Text("Clear filters") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PatientWorkspaceDetailSheet(
    patient: Customer, medications: List<CustomerMedication>, interventions: List<ClinicalIntervention>, refillAttention: Boolean,
    onDismiss: () -> Unit, onEdit: () -> Unit, onAddMedication: () -> Unit, onAddIntervention: () -> Unit, onDelete: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, Modifier.testTag("patient_detail_sheet")) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).background(TealSurface, RoundedCornerShape(14.dp)), Alignment.Center) { Icon(Icons.Filled.Person, null, TealPrimary) }
                Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) {
                    Text(patient.name.ifBlank { "Unnamed patient" }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    if (patient.phoneNumber.isNotBlank()) Text(patient.phoneNumber, color = SlateTextMedium)
                }
                IconButton(onClick = onDismiss, Modifier.size(48.dp)) { Icon(Icons.Filled.Close, "Close patient details") }
            }
            Spacer(Modifier.height(14.dp))
            if (refillAttention) { PatientStatusBadge(Icons.Filled.CalendarMonth, "Refill attention"); Spacer(Modifier.height(10.dp)) }
            if (patient.notes.isNotBlank()) { Text("Notes", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold); Spacer(Modifier.height(4.dp)); Text(patient.notes); Spacer(Modifier.height(12.dp)) }
            Text("Medications", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold); Spacer(Modifier.height(6.dp))
            if (medications.isEmpty()) Text("No medication records yet.", color = SlateTextMedium) else medications.take(5).forEach { m ->
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = SlateBackgroundLight)) {
                    Column(Modifier.padding(10.dp)) {
                        Text(m.medicationName, fontWeight = FontWeight.SemiBold)
                        if (m.nextRefillDate > 0L) Text("Next refill: ${SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(m.nextRefillDate))}", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                    }
                }; Spacer(Modifier.height(6.dp))
            }
            if (medications.size > 5) Text("+ ${medications.size - 5} more medication records", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
            Spacer(Modifier.height(14.dp)); Text("Clinical follow-up", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold); Spacer(Modifier.height(4.dp))
            Text(if (interventions.any { it.currentStatus.equals("Pending", true) }) "Follow-up is pending." else "No pending follow-up recorded.", color = SlateTextMedium)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAddMedication, Modifier.weight(1f).height(48.dp), colors = ButtonDefaults.buttonColors(containerColor = TealPrimary)) { Text("Medication") }
                Button(onClick = onAddIntervention, Modifier.weight(1f).height(48.dp), colors = ButtonDefaults.buttonColors(containerColor = TealPrimary)) { Text("Record care") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onEdit, Modifier.height(48.dp)) { Text("Edit patient") }
                TextButton(onClick = onDelete, Modifier.height(48.dp)) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
