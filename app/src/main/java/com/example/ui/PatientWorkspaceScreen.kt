package com.example.ui

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import com.example.ui.components.controls.CarefluxSearchField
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
                // Legacy deep links to the retired Attention filter now open the full patient list.
                "attention" -> PatientFilter.ALL
                else -> PatientFilter.ALL
            }
        )
    }
    var refillStatusFilter by remember { mutableStateOf(RefillStatusFilter.ALL) }
    var refillPriorityFirst by remember { mutableStateOf(true) }
    var showRefillSortMenu by remember { mutableStateOf(false) }
    val mutationState by viewModel.patientMutationState.collectAsStateWithLifecycle()
    val externalLookupState by viewModel.externalLookupState.collectAsStateWithLifecycle()
    val now = System.currentTimeMillis()
    val horizon = 7L * 24L * 60L * 60L * 1000L

    fun medications(patient: Customer): List<CustomerMedication> = customerMeds.filter { it.customerId == patient.id }
    fun interventions(patient: Customer): List<ClinicalIntervention> = clinicalInterventions.filter { it.customerId == patient.id }
    fun needsRefillAttention(patient: Customer): Boolean = medications(patient).any {
        it.nextRefillDate > 0L && it.nextRefillDate <= now + horizon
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

    val allRefillItems = customerMeds.mapNotNull { medication ->
        val patient = customers.firstOrNull { it.id == medication.customerId } ?: return@mapNotNull null
        val dueAt = medication.nextRefillDate
        if (dueAt <= 0L || dueAt > now + horizon) return@mapNotNull null
        val searchTerm = query.trim()
        val searchMatch = searchTerm.isBlank() ||
            patient.name.contains(searchTerm, ignoreCase = true) ||
            patient.phoneNumber.contains(searchTerm, ignoreCase = true) ||
            medication.medicationName.contains(searchTerm, ignoreCase = true)
        if (searchMatch) PatientRefillItem(patient, medication) else null
    }
    val overdueRefillCount = allRefillItems.count { refillStatus(it.medication.nextRefillDate, now) == RefillStatusFilter.OVERDUE }
    val dueTodayRefillCount = allRefillItems.count { refillStatus(it.medication.nextRefillDate, now) == RefillStatusFilter.DUE_TODAY }
    val dueSoonRefillCount = allRefillItems.count { refillStatus(it.medication.nextRefillDate, now) == RefillStatusFilter.DUE_SOON }
    val refillItems = allRefillItems
        .filter { refillStatusFilter == RefillStatusFilter.ALL || refillStatus(it.medication.nextRefillDate, now) == refillStatusFilter }
        .sortedWith(
            if (refillPriorityFirst) compareBy<PatientRefillItem> {
                when (refillStatus(it.medication.nextRefillDate, now)) {
                    RefillStatusFilter.OVERDUE -> 0
                    RefillStatusFilter.DUE_TODAY -> 1
                    RefillStatusFilter.DUE_SOON -> 2
                    else -> 3
                }
            }.thenBy { it.medication.nextRefillDate }
            else compareBy { it.medication.nextRefillDate }
        )
    val refillCount = customerMeds.count { it.nextRefillDate > 0L && it.nextRefillDate <= now + horizon }
    val followUpCount = customers.count(::hasPendingFollowUp)
    val normalizedQuery = query.trim()
    val patients = customers.filter { patient ->
        val searchMatch = normalizedQuery.isBlank() ||
            patient.name.contains(normalizedQuery, ignoreCase = true) ||
            patient.phoneNumber.contains(normalizedQuery, ignoreCase = true) ||
            patient.notes.contains(normalizedQuery, ignoreCase = true) ||
            medications(patient).any { it.medicationName.contains(normalizedQuery, ignoreCase = true) }
        val filterMatch = when (filter) {
            PatientFilter.ALL -> true
            PatientFilter.REFILLS -> needsRefillAttention(patient)
            PatientFilter.FOLLOW_UP -> hasPendingFollowUp(patient)
        }
        searchMatch && filterMatch
    }.sortedBy { patient ->
        val earliestRefill = medications(patient).map { it.nextRefillDate }.filter { it > 0L }.minOrNull()
        when {
            earliestRefill != null && earliestRefill < now -> 0
            hasPendingFollowUp(patient) -> 1
            earliestRefill != null && earliestRefill <= now + horizon -> 2
            else -> 3
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Patients", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Medium)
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
                Text("Add Patient", fontWeight = FontWeight.Medium)
            }
        }

        Spacer(Modifier.height(12.dp))
        CarefluxSearchField(
            query = query,
            onQueryChange = { query = it },
            placeholder = "Search name, phone or medication",
            onScanClick = null,
            testTag = "patient_workspace_search"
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
            PatientFilterChip("Refills $refillCount", filter == PatientFilter.REFILLS, { filter = PatientFilter.REFILLS }, "patient_filter_refills")
            PatientFilterChip("Follow-ups $followUpCount", filter == PatientFilter.FOLLOW_UP, { filter = PatientFilter.FOLLOW_UP }, "patient_filter_followups")
        }

        Spacer(Modifier.height(10.dp))

        PatientMutationLifecycleBanner(state = mutationState, onDismiss = { viewModel.clearPatientMutationState() })
        ExternalLookupStatusBanner(status = externalLookupState, onDismiss = { viewModel.resetExternalLookupState() })

        when {
            customers.isEmpty() && query.isBlank() -> PatientWorkspaceEmptyState(
                modifier = Modifier.fillMaxWidth().weight(1f),
                onAddPatient = onAddNewCustomerClick
            )
            filter == PatientFilter.REFILLS -> {
                Column(Modifier.fillMaxWidth().weight(1f)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Medication refills", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            Text("${allRefillItems.size} medications need attention", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                        }
                        Box {
                            TextButton(onClick = { showRefillSortMenu = true }, modifier = Modifier.height(42.dp)) {
                                Text(if (refillPriorityFirst) "Priority first" else "Due date")
                                Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            DropdownMenu(expanded = showRefillSortMenu, onDismissRequest = { showRefillSortMenu = false }) {
                                DropdownMenuItem(text = { Text("Priority first") }, onClick = { refillPriorityFirst = true; showRefillSortMenu = false })
                                DropdownMenuItem(text = { Text("Due date") }, onClick = { refillPriorityFirst = false; showRefillSortMenu = false })
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RefillStatusChip("All ${allRefillItems.size}", refillStatusFilter == RefillStatusFilter.ALL, "refill_status_all") { refillStatusFilter = RefillStatusFilter.ALL }
                        RefillStatusChip("Overdue $overdueRefillCount", refillStatusFilter == RefillStatusFilter.OVERDUE, "refill_status_overdue") { refillStatusFilter = RefillStatusFilter.OVERDUE }
                        RefillStatusChip("Due today $dueTodayRefillCount", refillStatusFilter == RefillStatusFilter.DUE_TODAY, "refill_status_today") { refillStatusFilter = RefillStatusFilter.DUE_TODAY }
                        RefillStatusChip("Due soon $dueSoonRefillCount", refillStatusFilter == RefillStatusFilter.DUE_SOON, "refill_status_soon") { refillStatusFilter = RefillStatusFilter.DUE_SOON }
                    }
                if (refillItems.isEmpty()) {
                    PatientWorkspaceNoResults(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        query = query,
                        filter = filter,
                        onClear = { query = ""; filter = PatientFilter.ALL }
                    )
                } else {
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp)
                    ) {
                        items(refillItems, key = { it.medication.globalId }) { item ->
                            PatientRefillMedicationCard(
                                item = item,
                                inventoryItem = resolveRefillInventoryItem(item.medication, inventoryMeds),
                                onViewPatient = {
                                    query = ""
                                    filter = PatientFilter.ALL
                                    selectedPatient = item.patient
                                }
                            )
                        }
                    }
                }
                }
            }
            patients.isEmpty() -> PatientWorkspaceNoResults(
                modifier = Modifier.fillMaxWidth().weight(1f),
                query = query,
                filter = filter,
                onClear = { query = ""; filter = PatientFilter.ALL }
            )
            else -> LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp)
            ) {
                items(patients, key = { it.id }) { patient ->
                    PatientWorkspaceCard(
                        patient = patient,
                        medications = medications(patient),
                        interventions = interventions(patient),
                        refillAttention = needsRefillAttention(patient),
                        followUp = hasPendingFollowUp(patient),
                        onContactPatient = onMessagePatient?.let { callback -> { callback(patient) } },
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
            onDelete = { selectedPatient = null; onDeleteCustomer(patient) },
            laboratoryPanel = { target ->
                LaboratoryResultsPanel(
                    patient = target,
                    branchId = viewModel.getActiveBranchId(),
                    actorUid = viewModel.getCurrentUserUid(),
                    repository = viewModel.repository,
                    modifier = Modifier.padding(top = 12.dp, bottom = 16.dp)
                )
            }
        )
    }
}

private data class PatientRefillItem(
    val patient: Customer,
    val medication: CustomerMedication
)

/**
 * Resolves a refill's inventory row without trusting a sender-device Room ID.
 *
 * A stable canonical product ID is authoritative when present. The local Room
 * ID is only a legacy fallback for records that predate canonical linking.
 * Ambiguous matches are deliberately treated as unlinked rather than guessing.
 */
internal fun resolveRefillInventoryItem(
    medication: CustomerMedication,
    inventoryItems: List<InventoryItem>
): InventoryItem? {
    val branchMatches: (InventoryItem) -> Boolean = { item ->
        medication.branchId.isBlank() || item.branchId == medication.branchId
    }

    val canonicalProductId = medication.canonicalProductId.trim()
    if (canonicalProductId.isNotBlank()) {
        val matches = inventoryItems.filter {
            branchMatches(it) && it.canonicalProductId.trim() == canonicalProductId
        }
        return matches.singleOrNull()
    }

    if (medication.inventoryItemId <= 0) return null
    val legacyMatches = inventoryItems.filter {
        branchMatches(it) && it.id == medication.inventoryItemId
    }
    return legacyMatches.singleOrNull()
}

private enum class RefillStatusFilter { ALL, OVERDUE, DUE_TODAY, DUE_SOON }

private fun refillStatus(dueAt: Long, now: Long): RefillStatusFilter {
    val dayFormat = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
    val dueDay = dayFormat.format(Date(dueAt))
    val today = dayFormat.format(Date(now))
    return when {
        dueDay < today -> RefillStatusFilter.OVERDUE
        dueDay == today -> RefillStatusFilter.DUE_TODAY
        else -> RefillStatusFilter.DUE_SOON
    }
}

@Composable
private fun RefillStatusChip(label: String, selected: Boolean, testTag: String, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1) },
        modifier = Modifier.height(40.dp).testTag(testTag),
        shape = RoundedCornerShape(50),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = TealPrimary,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimary
        )
    )
}

@Composable
private fun PatientRefillMedicationCard(
    item: PatientRefillItem,
    inventoryItem: InventoryItem?,
    onViewPatient: () -> Unit
) {
    val date = Date(item.medication.nextRefillDate)
    val dueLabel = SimpleDateFormat("d MMMM", Locale.getDefault()).format(date)
    val status = refillStatus(item.medication.nextRefillDate, System.currentTimeMillis())
    val statusLabel = when (status) {
        RefillStatusFilter.OVERDUE -> "OVERDUE"
        RefillStatusFilter.DUE_TODAY -> "DUE TODAY"
        else -> "DUE SOON"
    }
    val statusColor = when (status) {
        RefillStatusFilter.OVERDUE -> MaterialTheme.colorScheme.error
        RefillStatusFilter.DUE_TODAY -> MaterialTheme.colorScheme.tertiary
        else -> TealPrimary
    }
    val stockLabel = when {
        inventoryItem == null -> "Stock not linked"
        inventoryItem.stockQuantity > 0 -> "In stock"
        else -> "Out of stock"
    }
    val stockColor = when {
        inventoryItem == null -> SlateTextMedium
        inventoryItem.stockQuantity > 0 -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.error
    }
    val medicationTitle = item.medication.medicationName +
        inventoryItem?.dosage?.takeIf { it.isNotBlank() && !item.medication.medicationName.contains(it, ignoreCase = true) }
            ?.let { " · $it" }.orEmpty()

    Card(
        modifier = Modifier.fillMaxWidth().testTag("patient_refill_" + item.medication.id),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, SlateBorderLight.copy(alpha = 0.8f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        medicationTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        item.medication.customDosage.ifBlank { "Dosage not specified" },
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateTextMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(shape = RoundedCornerShape(50), color = statusColor.copy(alpha = 0.12f)) {
                    Text(
                        statusLabel,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.height(7.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("•", color = stockColor, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(5.dp))
                Text(stockLabel, style = MaterialTheme.typography.bodySmall, color = stockColor)
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = SlateBorderLight.copy(alpha = 0.7f))
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        item.patient.name.ifBlank { "Unnamed patient" },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text("Due $dueLabel", style = MaterialTheme.typography.labelSmall, color = statusColor)
                }
                OutlinedButton(
                    onClick = onViewPatient,
                    modifier = Modifier.height(34.dp).testTag("patient_refill_view_" + item.medication.id),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.65f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    Text("View patient", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Spacer(Modifier.width(3.dp))
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

private enum class PatientFilter { ALL, REFILLS, FOLLOW_UP }

@Composable
private fun PatientFilterChip(label: String, selected: Boolean, onClick: () -> Unit, tag: String) {
    AssistChip(
        onClick = onClick,
        label = { Text(label, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal) },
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
    interventions: List<ClinicalIntervention>,
    refillAttention: Boolean,
    followUp: Boolean,
    onContactPatient: (() -> Unit)?,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onAddMedication: () -> Unit,
    onAddIntervention: () -> Unit
) {
    val initials = patient.name.trim().split(Regex("\\s+"))
        .filter { it.isNotBlank() }.take(2)
        .mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifBlank { "P" }
    val hasContact = patient.phoneNumber.isNotBlank() || patient.email.isNotBlank()
    val ageLabel = patient.age.takeIf { it > 0 }?.let { "${it} yrs" }
    val genderLabel = patient.gender.takeIf { it.isNotBlank() }
    val nextRefill = medications.map { it.nextRefillDate }.filter { it > 0L }.minOrNull()
    val todayKey = SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date())
    val refillDayKey = nextRefill?.let { SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date(it)) }
    val refillIsOverdue = refillDayKey?.let { it < todayKey } == true
    val refillDueLabel = when {
        nextRefill == null -> "Date needs review"
        refillDayKey!! < todayKey -> {
            val today = java.util.Calendar.getInstance().apply {
                timeInMillis = System.currentTimeMillis()
                set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            }
            val due = java.util.Calendar.getInstance().apply {
                timeInMillis = nextRefill
                set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            }
            val days = ((today.timeInMillis - due.timeInMillis) / 86_400_000L).toInt().coerceAtLeast(1)
            days.toString() + (if (days == 1) " day overdue" else " days overdue")
        }
        refillDayKey == todayKey -> "Due today"
        else -> {
            val days = ((nextRefill!! - System.currentTimeMillis()) / 86_400_000L).toInt().coerceAtLeast(1)
            "Due in " + days + (if (days == 1) " day" else " days")
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth().testTag("patient_card_${patient.id}"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, SlateBorderLight.copy(alpha = 0.75f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            // Compact identity: all original patient details remain available without separate chips.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier.size(36.dp).background(TealSurface, RoundedCornerShape(9.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        initials,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = TealPrimary
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Text(
                        patient.name.ifBlank { "Unnamed patient" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (hasContact) {
                        Text(
                            listOf(patient.phoneNumber, patient.email).filter { it.isNotBlank() }.joinToString(" · "),
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            color = SlateTextMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text(
                            "No contact details added",
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            color = SlateTextMedium,
                            maxLines = 1
                        )
                    }
                    val demographics = listOfNotNull(ageLabel, genderLabel)
                    val metadata = buildList {
                        addAll(demographics)
                        add(medications.size.toString() + if (medications.size == 1) " medication" else " medications")
                    }
                    Text(
                        metadata.joinToString(" · "),
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        color = SlateTextMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("patient_demographics_${patient.id}")
                    )
                }
                IconButton(
                    onClick = onOpen,
                    modifier = Modifier.size(36.dp).testTag("patient_open_${patient.id}")
                ) {
                    Icon(
                        Icons.Filled.ChevronRight,
                        contentDescription = "Open patient details",
                        modifier = Modifier.size(20.dp),
                        tint = TealPrimary
                    )
                }
            }

            // Only show genuine outstanding work. No empty refill row or duplicate medication-count strip.
            if (refillAttention) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.10f), RoundedCornerShape(8.dp))
                        .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.28f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 9.dp, vertical = 8.dp)
                        .testTag("patient_refill_banner_${patient.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text("REFILL", fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp, color = MaterialTheme.colorScheme.error)
                    Text(if (refillIsOverdue) "Medication refill overdue" else "Medication refill due", modifier = Modifier.weight(1f), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(refillDueLabel, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error, maxLines = 1)
                }
            }
            if (followUp) {
                val pendingFollowUp = interventions.firstOrNull { it.currentStatus.equals("Pending", ignoreCase = true) }
                val followUpLabel = pendingFollowUp?.presentation?.takeIf { it.isNotBlank() }
                    ?: pendingFollowUp?.interventionType?.replace('_', ' ')?.lowercase(Locale.getDefault())?.replaceFirstChar { it.titlecase(Locale.getDefault()) }
                    ?: "Patient follow-up"
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = if (refillAttention) 5.dp else 8.dp)
                        .background(Color(0x1FF5BD58), RoundedCornerShape(8.dp)).border(1.dp, Color(0x665B4927), RoundedCornerShape(8.dp))
                        .padding(horizontal = 9.dp, vertical = 8.dp).testTag("patient_followup_banner_${patient.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text("FOLLOW-UP", fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp, color = Color(0xFFFFC45C))
                    Text(followUpLabel, modifier = Modifier.weight(1f), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Pending", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFFC45C), maxLines = 1)
                }
            }

            // Keep all three existing actions and callbacks, with compact but usable targets.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val primaryActionLabel = when {
                    refillAttention && onContactPatient != null -> "Contact patient"
                    followUp -> "Start follow-up"
                    else -> "Add medication"
                }
                val primaryAction: () -> Unit = when {
                    refillAttention && onContactPatient != null -> onContactPatient
                    followUp -> onAddIntervention
                    else -> onAddMedication
                }
                val secondaryActionLabel = if (followUp) "Add medication" else "Record care"
                val secondaryAction: () -> Unit = if (followUp) onAddMedication else onAddIntervention
                Button(
                    onClick = primaryAction,
                    modifier = Modifier.weight(1.2f).heightIn(min = 40.dp).testTag("patient_card_primary_action_${patient.id}"),
                    shape = RoundedCornerShape(7.dp),
                    contentPadding = PaddingValues(horizontal = 5.dp, vertical = 6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    Text(primaryActionLabel, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = secondaryAction,
                    modifier = Modifier.weight(1f).heightIn(min = 40.dp).testTag("patient_card_record_care_${patient.id}"),
                    shape = RoundedCornerShape(7.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                    border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.45f))
                ) {
                    Icon(Icons.Filled.EventNote, contentDescription = null, modifier = Modifier.size(14.dp), tint = TealPrimary)
                    Spacer(Modifier.width(3.dp))
                    Text(secondaryActionLabel, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, color = TealPrimary)
                }
                OutlinedButton(
                    onClick = onEdit,
                    modifier = Modifier.weight(0.65f).heightIn(min = 40.dp).testTag("patient_card_edit_${patient.id}"),
                    shape = RoundedCornerShape(7.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                    border = BorderStroke(1.dp, SlateBorderLight)
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(13.dp), tint = SlateTextMedium)
                    Spacer(Modifier.width(2.dp))
                    Text("Edit", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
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
        Text(label, fontSize = 11.sp, color = TealPrimary, fontWeight = FontWeight.Medium)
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
        Text("No patients yet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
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
            imageVector = Icons.Filled.Search,
            contentDescription = null,
            tint = SlateTextMedium,
            modifier = Modifier.size(32.dp)
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = if (query.isBlank()) "No patients in this queue" else "No matching patients",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (query.isBlank()) "There are no patients matching this filter right now." else "Try another name, phone number or medication.",
            style = MaterialTheme.typography.bodySmall,
            color = SlateTextMedium,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = onClear, modifier = Modifier.height(48.dp)) { Text("Clear filters") }
    }
}


@Composable
private fun PatientDetailStatusChip(
    text: String,
    color: Color,
    background: Color,
    border: Color,
    testTag: String
) {
    Row(
        Modifier.background(background, RoundedCornerShape(7.dp))
            .border(1.dp, border, RoundedCornerShape(7.dp))
            .padding(horizontal = 9.dp, vertical = 6.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.size(5.dp).background(color, CircleShape))
        Text(text, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
private fun PatientDetailSmallButton(
    text: String,
    testTag: String,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 32.dp).testTag(testTag),
        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF7DE9F2))
    ) {
        Text(text, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PatientDetailEmptyCard(
    title: String,
    subtitle: String,
    icon: String
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 9.dp)
            .background(Color(0xFF0A1825), RoundedCornerShape(13.dp))
            .border(1.dp, Color(0xFF142B3D), RoundedCornerShape(13.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            Modifier.size(32.dp).background(Color(0xFF102C3B), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(icon, color = Color(0xFF6BDCEA), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFEAF4FA))
            Text(subtitle, fontSize = 10.sp, color = Color(0xFF8DA2B2), modifier = Modifier.padding(top = 3.dp))
        }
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
    onDelete: () -> Unit,
    laboratoryPanel: @Composable (Customer) -> Unit
) {
    var showDeleteConfirmation by remember { mutableStateOf(false) }
    var medicationToDelete by remember { mutableStateOf<CustomerMedication?>(null) }
    val scrollState = rememberScrollState()
    val sheetBackground = Color(0xFF07121D)
    val cardBackground = Color(0xFF0B1A28)
    val cardBorder = Color(0xFF1A3447)
    val mutedText = Color(0xFF8DA2B2)
    val refillColor = Color(0xFFFF7478)
    val followUpColor = Color(0xFFF5BF63)
    val pendingFollowUp = interventions
        .filter { it.currentStatus.equals("Pending", ignoreCase = true) }
        .maxByOrNull { it.dateAdded }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("patient_detail_sheet"),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = sheetBackground,
        contentColor = Color(0xFFEFF7FC),
        tonalElevation = 0.dp,
        dragHandle = {
            Box(
                Modifier.padding(top = 9.dp, bottom = 8.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .background(Color(0xFF9AABB8), CircleShape)
            )
        }
    ) {
        Column(
            Modifier.fillMaxWidth()
                .heightIn(max = 780.dp)
                .testTag("patient_detail_sheet_content")
        ) {
            Column(
                Modifier.weight(1f, fill = true)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.size(44.dp)
                            .background(Color(0xFF103343), RoundedCornerShape(14.dp))
                            .border(1.dp, Color(0xFF1C5061), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            patient.name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                                .take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("")
                                .ifBlank { "?" },
                            color = Color(0xFF67E9F5),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            patient.name.ifBlank { "Unnamed patient" },
                            fontSize = 17.sp,
                            lineHeight = 21.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFEFF7FC),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (patient.phoneNumber.isNotBlank()) {
                            Text(patient.phoneNumber, fontSize = 11.sp, color = mutedText, modifier = Modifier.padding(top = 3.dp))
                        }
                        val demographics = listOfNotNull(
                            patient.age.takeIf { it > 0 }?.let { "$it yrs" },
                            patient.gender.takeIf { it.isNotBlank() }
                        ).joinToString(" · ")
                        if (demographics.isNotBlank()) {
                            Text(demographics, fontSize = 11.sp, color = Color(0xFFB4C4CF), modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Close patient details", tint = Color(0xFFD6E2E9))
                    }
                }

                Row(
                    Modifier.fillMaxWidth().padding(top = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (refillAttention) {
                        PatientDetailStatusChip(
                            text = "Refill attention",
                            color = refillColor,
                            background = Color(0xFF2B171D),
                            border = Color(0xFF593139),
                            testTag = "patient_detail_refill_status"
                        )
                    }
                    if (pendingFollowUp != null) {
                        PatientDetailStatusChip(
                            text = "Follow-up pending",
                            color = followUpColor,
                            background = Color(0xFF292316),
                            border = Color(0xFF584727),
                            testTag = "patient_detail_followup_status"
                        )
                    }
                    PatientDetailStatusChip(
                        text = "${medications.size} ${if (medications.size == 1) "medication" else "medications"}",
                        color = Color(0xFF9BB2C2),
                        background = Color(0xFF102131),
                        border = Color(0xFF1C3A4F),
                        testTag = "patient_detail_medication_count"
                    )
                }

                if (patient.allergies.isNotBlank() || patient.notes.isNotBlank()) {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 14.dp)
                            .background(Color(0xFF21191D), RoundedCornerShape(12.dp))
                            .border(1.dp, Color(0xFF55343B), RoundedCornerShape(12.dp))
                            .padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (patient.allergies.isNotBlank()) {
                            Text("ALLERGIES", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = refillColor, letterSpacing = 0.5.sp)
                            Text(patient.allergies, fontSize = 11.sp, color = Color(0xFFF0D9DA))
                        }
                        if (patient.notes.isNotBlank()) {
                            if (patient.allergies.isNotBlank()) HorizontalDivider(color = Color(0xFF55343B))
                            Text("PATIENT NOTES", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = mutedText, letterSpacing = 0.5.sp)
                            Text(patient.notes, fontSize = 11.sp, color = Color(0xFFD5E0E7))
                        }
                    }
                }

                Box(
                    Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 1.dp)
                        .height(1.dp).background(cardBorder)
                )

                Column(Modifier.fillMaxWidth().padding(top = 15.dp)) {
                    laboratoryPanel(patient)
                }

                Column(Modifier.fillMaxWidth().padding(top = 17.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Medications", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFEFF7FC))
                            Text(
                                "${medications.size} active ${if (medications.size == 1) "medication" else "medications"}",
                                fontSize = 10.sp,
                                color = mutedText,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                    if (medications.isEmpty()) {
                        PatientDetailEmptyCard(
                            title = "No medication records",
                            subtitle = "Medications added for this patient will appear here.",
                            icon = "✚"
                        )
                    } else {
                        Column(
                            Modifier.fillMaxWidth().padding(top = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            medications.take(8).forEach { medication ->
                                Column(
                                    Modifier.fillMaxWidth()
                                        .background(
                                            androidx.compose.ui.graphics.Brush.linearGradient(
                                                listOf(Color(0xFF0C1D2C), Color(0xFF091725))
                                            ),
                                            RoundedCornerShape(14.dp)
                                        )
                                        .border(1.dp, cardBorder, RoundedCornerShape(14.dp))
                                        .padding(12.dp)
                                        .testTag("patient_detail_medication_${medication.id}")
                                ) {
                                    Row(verticalAlignment = Alignment.Top) {
                                        Box(
                                            Modifier.size(33.dp).background(Color(0xFF102D3C), RoundedCornerShape(10.dp)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Filled.Medication, contentDescription = null, tint = Color(0xFF6CE2EE), modifier = Modifier.size(17.dp))
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                medication.medicationName.ifBlank { "Medication" },
                                                fontSize = 12.sp,
                                                lineHeight = 16.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFFEAF4FA),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (medication.customDosage.isNotBlank()) {
                                                Text(medication.customDosage, fontSize = 10.sp, color = Color(0xFFBDCBD4), modifier = Modifier.padding(top = 3.dp))
                                            }
                                            if (medication.nextRefillDate > 0L) {
                                                val refillDate = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(medication.nextRefillDate))
                                                val daysOverdue = ((System.currentTimeMillis() - medication.nextRefillDate) / 86_400_000L).toInt()
                                                val refillLabel = if (medication.nextRefillDate < System.currentTimeMillis()) {
                                                    "Refill: $refillDate · ${daysOverdue.coerceAtLeast(1)} ${if (daysOverdue == 1) "day" else "days"} overdue"
                                                } else {
                                                    "Refill: $refillDate"
                                                }
                                                Text(
                                                    refillLabel,
                                                    fontSize = 10.sp,
                                                    color = if (medication.nextRefillDate < System.currentTimeMillis()) refillColor else mutedText,
                                                    modifier = Modifier.padding(top = 4.dp)
                                                )
                                            }
                                        }
                                        TextButton(
                                            onClick = { medicationToDelete = medication },
                                            contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp),
                                            modifier = Modifier.heightIn(min = 32.dp).testTag("patient_detail_remove_medication_${medication.id}")
                                        ) {
                                            Text("Remove", fontSize = 10.sp, color = refillColor, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                    Row(
                                        Modifier.fillMaxWidth().padding(top = 10.dp)
                                            .border(width = 0.dp, color = Color.Transparent)
                                            .then(Modifier),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(6.dp).background(Color(0xFF4BD5A0), CircleShape))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Prescription record", fontSize = 9.sp, color = mutedText)
                                    }
                                }
                            }
                            if (medications.size > 8) {
                                Text("+ ${medications.size - 8} more medication records", fontSize = 10.sp, color = mutedText)
                            }
                        }
                    }
                }

                Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Clinical care", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFEFF7FC))
                            Text(
                                if (interventions.isEmpty()) "No records yet" else "${interventions.size} clinical ${if (interventions.size == 1) "record" else "records"}",
                                fontSize = 10.sp,
                                color = mutedText,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                    if (interventions.isEmpty()) {
                        PatientDetailEmptyCard(
                            title = "No clinical interventions",
                            subtitle = "Care notes and interventions will appear here.",
                            icon = "＋"
                        )
                    } else {
                        Column(
                            Modifier.fillMaxWidth().padding(top = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            interventions.sortedByDescending { it.dateAdded }.take(5).forEach { intervention ->
                                Column(
                                    Modifier.fillMaxWidth().background(cardBackground, RoundedCornerShape(13.dp))
                                        .border(1.dp, cardBorder, RoundedCornerShape(13.dp)).padding(11.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            intervention.interventionType.ifBlank { "Clinical intervention" },
                                            Modifier.weight(1f),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (intervention.currentStatus.isNotBlank()) {
                                            Text(intervention.currentStatus, fontSize = 9.sp, color = if (intervention.currentStatus.equals("Pending", true)) followUpColor else mutedText)
                                        }
                                    }
                                    if (intervention.presentation.isNotBlank()) Text(intervention.presentation, fontSize = 10.sp, color = mutedText, modifier = Modifier.padding(top = 4.dp))
                                    if (intervention.testResults.isNotBlank()) Text("Tests: ${intervention.testResults}", fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp))
                                    if (intervention.recommendation.isNotBlank()) Text("Recommendation: ${intervention.recommendation}", fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp))
                                    if (intervention.actionTaken.isNotBlank()) Text("Action taken: ${intervention.actionTaken}", fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp))
                                    if (intervention.outcome.isNotBlank()) Text("Outcome: ${intervention.outcome}", fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp))
                                    val followUpState = listOfNotNull(
                                        if (intervention.followUpDay3Sent) "3-day follow-up sent" else null,
                                        if (intervention.followUpDay7Sent) "7-day follow-up sent" else null,
                                        if (intervention.followUpDay14Sent) "14-day follow-up sent" else null
                                    ).joinToString(" · ")
                                    if (followUpState.isNotBlank()) Text(followUpState, fontSize = 9.sp, color = mutedText, modifier = Modifier.padding(top = 5.dp))
                                }
                            }
                            if (interventions.size > 5) Text("+ ${interventions.size - 5} more clinical records", fontSize = 10.sp, color = mutedText)
                        }
                    }
                    Text(
                        if (pendingFollowUp != null) "Follow-up is pending." else "No pending follow-up recorded.",
                        fontSize = 10.sp,
                        color = mutedText,
                        modifier = Modifier.padding(top = 9.dp)
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 17.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Button(
                        onClick = onAddMedication,
                        modifier = Modifier.weight(1f).height(43.dp).testTag("patient_detail_quick_medication"),
                        shape = RoundedCornerShape(11.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D9ED), contentColor = Color(0xFF03212A)),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text("＋ Medication", fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onAddIntervention,
                        modifier = Modifier.weight(1f).height(43.dp).testTag("patient_detail_quick_record_care"),
                        shape = RoundedCornerShape(11.dp),
                        border = BorderStroke(1.dp, Color(0xFF1D899A)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF71E1ED)),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text("Record care", fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            Column(
                Modifier.fillMaxWidth()
                    .background(Color(0xFF07131E))
                    .border(BorderStroke(1.dp, Color(0xFF183144)))
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (onMessage != null) {
                        OutlinedButton(
                            onClick = onMessage,
                            modifier = Modifier.weight(1f).height(40.dp).testTag("patient_detail_message"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0xFF1D6574)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF83E6EE)),
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) { Text("Message patient", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
                    }
                    OutlinedButton(
                        onClick = onEdit,
                        modifier = Modifier.weight(1f).height(40.dp).testTag("patient_detail_edit"),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Color(0xFF284154)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFC0D0DA)),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) { Text("Edit patient", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = { showDeleteConfirmation = true },
                        modifier = Modifier.height(34.dp).testTag("patient_detail_delete"),
                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.dp)
                    ) { Text("Delete patient", fontSize = 10.sp, color = refillColor) }
                }
            }
        }
    }

    medicationToDelete?.let { medication ->
        AlertDialog(
            onDismissRequest = { medicationToDelete = null },
            title = {
                Text(
                    text = "Remove Medication Record?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium
                )
            },
            text = {
                Text(
                    text = "Are you sure you want to remove ${medication.medicationName} from this patient's medication records? This record will be permanently deleted.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        medicationToDelete = null
                        onDeleteMedication(medication)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("confirm_remove_medication_button")
                ) {
                    Text("Remove Record", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { medicationToDelete = null },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("cancel_remove_medication_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            title = {
                Text(
                    text = "Delete Patient Record?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium
                )
            },
            text = {
                Text(
                    text = "Are you sure you want to delete ${patient.name.ifBlank { "this patient" }}? All associated prescriptions and care notes will be removed from this workspace.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirmation = false
                        onDelete()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("confirm_delete_patient_button")
                ) {
                    Text("Delete Patient", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteConfirmation = false },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("cancel_delete_patient_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}
