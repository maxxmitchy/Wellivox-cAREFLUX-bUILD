package com.example.ui.triage

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.application.triage.TriageCompletionRequest
import com.example.application.triage.TriageEncounterSession
import com.example.data.Customer
import com.example.data.TriageCondition
import com.example.data.TriageQuestion
import com.example.data.triage.*
import com.example.ui.PharmacyViewModel
import com.example.ui.theme.*
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

enum class AssessmentStep {
    PATIENT_AND_PROTOCOL,
    STRUCTURED_QUESTIONS,
    PHARMACIST_REVIEW,
    COMPLETE
}

private val moshiLocal = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
private val questionsAdapter = moshiLocal.adapter<List<TriageQuestion>>(
    Types.newParameterizedType(List::class.java, TriageQuestion::class.java)
)

private fun parseProtocolQuestions(json: String): List<TriageQuestion> {
    return try {
        questionsAdapter.fromJson(json) ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuidedPatientAssessmentFlow(
    conditions: List<TriageCondition>,
    customers: List<Customer>,
    viewModel: PharmacyViewModel,
    initialProtocol: TriageCondition? = null,
    onBrowseLibrary: () -> Unit,
    onProtocolAssigned: () -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var currentStep by remember { mutableStateOf(AssessmentStep.PATIENT_AND_PROTOCOL) }

    // Patient selection state
    var selectedCustomer by remember { mutableStateOf<Customer?>(null) }
    var isNewCustomerMode by remember { mutableStateOf(false) }
    var newCustomerName by remember { mutableStateOf("") }
    var newCustomerPhone by remember { mutableStateOf("") }
    var customerSearchQuery by remember { mutableStateOf("") }

    // Presentation & Protocol selection state
    var presentingComplaint by remember { mutableStateOf("") }
    var selectedProtocol by remember { mutableStateOf<TriageCondition?>(initialProtocol) }
    var protocolSearchQuery by remember { mutableStateOf("") }

    // If an initial protocol was passed in from the library, adopt it
    LaunchedEffect(initialProtocol) {
        if (initialProtocol != null) {
            selectedProtocol = initialProtocol
            onProtocolAssigned()
        }
    }

    var session by remember { mutableStateOf(TriageEncounterSession()) }

    val activeBranchId = remember { viewModel.getActiveBranchId() }
    val pharmacistUid = remember { viewModel.getCurrentUserUid() }

    val patientDisplayName = remember(selectedCustomer, isNewCustomerMode, newCustomerName) {
        if (isNewCustomerMode) newCustomerName.trim() else selectedCustomer?.name ?: "Unspecified Patient"
    }
    val patientDisplayPhone = remember(selectedCustomer, isNewCustomerMode, newCustomerPhone) {
        if (isNewCustomerMode) newCustomerPhone.trim() else selectedCustomer?.phoneNumber ?: ""
    }

    val parsedQuestions = remember(selectedProtocol) {
        selectedProtocol?.let { parseProtocolQuestions(it.questionsJson) } ?: emptyList()
    }

    // Current deterministic evaluation
    val evalResult = if (session.isStarted) session.evaluation
    else DeterministicTriageEvaluator.evaluate(parsedQuestions, emptyMap())

    TriageWorkspaceShell(
        step = currentStep,
        patient = selectedCustomer,
        patientDisplayName = patientDisplayName,
        hasRedFlag = evalResult.redFlagTriggered,
        isSaving = session.isSaving,
        modifier = Modifier.testTag("guided_assessment_container")
    ) {
        when (currentStep) {
            AssessmentStep.PATIENT_AND_PROTOCOL -> {
                PatientAndProtocolSelectionStep(
                    customers = customers,
                    conditions = conditions,
                    selectedCustomer = selectedCustomer,
                    onSelectCustomer = { selectedCustomer = it },
                    isNewCustomerMode = isNewCustomerMode,
                    onToggleNewCustomerMode = {
                        isNewCustomerMode = it
                        if (it) selectedCustomer = null
                    },
                    newCustomerName = newCustomerName,
                    onNewCustomerNameChange = { newCustomerName = it },
                    newCustomerPhone = newCustomerPhone,
                    onNewCustomerPhoneChange = { newCustomerPhone = it },
                    customerSearchQuery = customerSearchQuery,
                    onCustomerSearchQueryChange = { customerSearchQuery = it },
                    presentingComplaint = presentingComplaint,
                    onPresentingComplaintChange = { presentingComplaint = it },
                    selectedProtocol = selectedProtocol,
                    onSelectProtocol = { selectedProtocol = it },
                    protocolSearchQuery = protocolSearchQuery,
                    onProtocolSearchQueryChange = { protocolSearchQuery = it },
                    activeBranchId = activeBranchId,
                    onStartAssessment = {
                        val protocol = selectedProtocol ?: return@PatientAndProtocolSelectionStep
                        session = session.copy(
                            selectedCustomer = selectedCustomer,
                            isNewCustomerMode = isNewCustomerMode,
                            newCustomerName = newCustomerName,
                            newCustomerPhone = newCustomerPhone,
                            presentingComplaint = presentingComplaint
                        ).start(
                            protocol = protocol,
                            encounterId = "enc-" + UUID.randomUUID().toString().take(8),
                            startedAt = System.currentTimeMillis()
                        )
                        currentStep = AssessmentStep.STRUCTURED_QUESTIONS
                    },
                    onBrowseLibrary = onBrowseLibrary
                )
            }

            AssessmentStep.STRUCTURED_QUESTIONS -> {
                StructuredQuestionsStep(
                    patientName = patientDisplayName,
                    patientPhone = patientDisplayPhone,
                    presentingComplaint = presentingComplaint,
                    protocol = selectedProtocol ?: conditions.first(),
                    questions = parsedQuestions,
                    currentQuestionIndex = session.currentQuestionIndex,
                    answers = session.answers,
                    onAnswerSelected = { qIdx, answer ->
                        session = session.answerQuestion(qIdx, answer)
                    },
                    onQuestionIndexChange = { index ->
                        session = session.moveToQuestion(index)
                    },
                    onProceedToReview = {
                        currentStep = AssessmentStep.PHARMACIST_REVIEW
                    },
                    onCancelAssessment = {
                        currentStep = AssessmentStep.PATIENT_AND_PROTOCOL
                    }
                )
            }

            AssessmentStep.PHARMACIST_REVIEW -> {
                PharmacistReviewStep(
                    patientName = patientDisplayName,
                    patientPhone = patientDisplayPhone,
                    presentingComplaint = presentingComplaint,
                    protocol = selectedProtocol ?: conditions.first(),
                    questions = parsedQuestions,
                    answers = session.answers,
                    evalResult = evalResult,
                    selectedDisposition = session.disposition,
                    onSelectDisposition = { session = session.selectDisposition(it) },
                    carePlanText = session.carePlan,
                    onCarePlanTextChange = { session = session.updateCarePlan(it) },
                    followUpDays = session.followUpDays,
                    onFollowUpDaysChange = { session = session.updateFollowUpDays(it) },
                    pharmacistNotes = session.pharmacistNotes,
                    onPharmacistNotesChange = { session = session.updatePharmacistNotes(it) },
                    activeBranchId = activeBranchId,
                    pharmacistUid = pharmacistUid,
                    encounterStartedAt = session.startedAt,
                    isSaving = session.isSaving,
                    onJumpToQuestion = { qIdx ->
                        session = session.moveToQuestion(qIdx)
                        currentStep = AssessmentStep.STRUCTURED_QUESTIONS
                    },
                    onCompleteEncounter = {
                        session = session.markSaving(true)
                        coroutineScope.launch {
                            try {
                                val condition = selectedProtocol ?: conditions.first()
                                val completion = viewModel.completeTriage(
                                    TriageCompletionRequest(
                                        encounterId = session.encounterId,
                                        encounterStartedAt = session.startedAt,
                                        existingCustomer = session.selectedCustomer,
                                        patientDisplayName = patientDisplayName,
                                        patientDisplayPhone = patientDisplayPhone,
                                        condition = condition,
                                        branchId = activeBranchId,
                                        pharmacistUid = pharmacistUid,
                                        disposition = session.disposition,
                                        carePlanText = session.carePlan,
                                        followUpDays = session.followUpDays,
                                        pharmacistNotes = session.pharmacistNotes,
                                        evaluation = evalResult
                                    )
                                )
                                selectedCustomer = completion.customer
                                session = session.copy(selectedCustomer = completion.customer)

                                session = session.markSaving(false)
                                if (completion.persistenceResult.success) {
                                    viewModel.incrementTriageUsage(condition)
                                    session = session.complete(completion.encounter)
                                    currentStep = AssessmentStep.COMPLETE
                                    Toast.makeText(
                                        context,
                                        "Triage Encounter Recorded Successfully",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    Toast.makeText(
                                        context,
                                        "Failed to record encounter: ${completion.persistenceResult.message}",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            } catch (e: Exception) {
                                session = session.markSaving(false)
                                Toast.makeText(
                                    context,
                                    "Failed to complete triage: ${e.localizedMessage}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    },
                    onBackToQuestions = {
                        currentStep = AssessmentStep.STRUCTURED_QUESTIONS
                    }
                )
            }

            AssessmentStep.COMPLETE -> {
                EncounterCompleteStep(
                    encounter = session.completedEncounter,
                    patientName = session.patientDisplayName,
                    patientPhone = session.patientDisplayPhone,
                    protocol = session.protocol ?: selectedProtocol ?: conditions.first(),
                    carePlan = session.carePlan,
                    disposition = session.disposition,
                    followUpDays = session.followUpDays,
                    onStartNewAssessment = {
                        selectedCustomer = null
                        isNewCustomerMode = false
                        newCustomerName = ""
                        newCustomerPhone = ""
                        presentingComplaint = ""
                        selectedProtocol = null
                        session = TriageEncounterSession()
                        currentStep = AssessmentStep.PATIENT_AND_PROTOCOL
                    },
                    onBrowseLibrary = onBrowseLibrary
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PatientAndProtocolSelectionStep(
    customers: List<Customer>,
    conditions: List<TriageCondition>,
    selectedCustomer: Customer?,
    onSelectCustomer: (Customer?) -> Unit,
    isNewCustomerMode: Boolean,
    onToggleNewCustomerMode: (Boolean) -> Unit,
    newCustomerName: String,
    onNewCustomerNameChange: (String) -> Unit,
    newCustomerPhone: String,
    onNewCustomerPhoneChange: (String) -> Unit,
    customerSearchQuery: String,
    onCustomerSearchQueryChange: (String) -> Unit,
    presentingComplaint: String,
    onPresentingComplaintChange: (String) -> Unit,
    selectedProtocol: TriageCondition?,
    onSelectProtocol: (TriageCondition?) -> Unit,
    protocolSearchQuery: String,
    onProtocolSearchQueryChange: (String) -> Unit,
    activeBranchId: String,
    onStartAssessment: () -> Unit,
    onBrowseLibrary: () -> Unit
) {
    val filteredCustomers = remember(customers, customerSearchQuery) {
        if (customerSearchQuery.isBlank()) customers.take(8)
        else customers.filter {
            it.name.contains(customerSearchQuery, ignoreCase = true) ||
            it.phoneNumber.contains(customerSearchQuery)
        }.take(8)
    }

    val filteredProtocols = remember(conditions, protocolSearchQuery, presentingComplaint) {
        val query = if (protocolSearchQuery.isNotBlank()) protocolSearchQuery else presentingComplaint
        if (query.isBlank()) conditions
        else {
            conditions.filter { cond ->
                cond.conditionName.contains(query, ignoreCase = true) ||
                cond.keySymptoms.contains(query, ignoreCase = true) ||
                cond.category.contains(query, ignoreCase = true) ||
                cond.briefDescription.contains(query, ignoreCase = true)
            }
        }
    }

    val isPatientValid = if (isNewCustomerMode) {
        newCustomerName.trim().isNotBlank() && newCustomerPhone.trim().isNotBlank()
    } else {
        selectedCustomer != null
    }

    val canProceed = isPatientValid && presentingComplaint.trim().isNotBlank() && selectedProtocol != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp)
            .testTag("patient_protocol_selection_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ==========================================
        // SECTION 1: PATIENT IDENTIFICATION
        // ==========================================
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 1.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("triage_patient_section")
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Badge, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Column {
                            Text(
                                text = "PATIENT CONTEXT",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.semantics { heading() },
                                color = SlateTextMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Patient Identification",
                                fontWeight = FontWeight.Medium,
                                style = MaterialTheme.typography.titleSmall,
                                color = TealTertiary
                            )
                        }
                    }
                    TextButton(
                        onClick = { onToggleNewCustomerMode(!isNewCustomerMode) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (isNewCustomerMode) "Select Registered" else "Register Walk-in",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                if (isNewCustomerMode) {
                    OutlinedTextField(
                        value = newCustomerName,
                        onValueChange = onNewCustomerNameChange,
                        label = { Text("Patient Full Name *") },
                        placeholder = { Text("e.g. Amina Bello") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_patient_name_field")
                    )
                    OutlinedTextField(
                        value = newCustomerPhone,
                        onValueChange = onNewCustomerPhoneChange,
                        label = { Text("Phone / WhatsApp Number *") },
                        placeholder = { Text("e.g. +2348012345678") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_patient_phone_field")
                    )
                } else {
                    if (selectedCustomer != null) {
                        Surface(
                            color = TealPrimary.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = selectedCustomer.name,
                                        fontWeight = FontWeight.Medium,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = TealPrimary
                                    )
                                    Text(
                                        text = "Phone: ${selectedCustomer.phoneNumber} • Age: ${selectedCustomer.age} • Gender: ${selectedCustomer.gender}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SlateTextMedium
                                    )
                                    Text(
                                        text = "Branch: ${selectedCustomer.branchId.ifBlank { activeBranchId }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SlateTextMedium
                                    )
                                }
                                TextButton(onClick = { onSelectCustomer(null) }) {
                                    Text("Change", fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = customerSearchQuery,
                            onValueChange = onCustomerSearchQueryChange,
                            label = { Text("Search Existing Patient Database") },
                            placeholder = { Text("Search by name or phone...") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("patient_search_input")
                        )

                        if (filteredCustomers.isEmpty()) {
                            Text(
                                text = "No registered patients match this query. Use 'Register Walk-in' to add.",
                                style = MaterialTheme.typography.bodySmall,
                                color = SlateTextMedium,
                                modifier = Modifier.padding(4.dp)
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SlateBackgroundLight)
                                    .padding(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                filteredCustomers.forEach { customer ->
                                    Surface(
                                        color = Color.Transparent,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(6.dp))
                                            .carefluxTappable { onSelectCustomer(customer) }
                                            .padding(horizontal = 8.dp, vertical = 6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column {
                                                Text(
                                                    text = customer.name,
                                                    fontWeight = FontWeight.Medium,
                                                    style = MaterialTheme.typography.bodyMedium
                                                )
                                                Text(
                                                    text = "${customer.phoneNumber} • ${customer.gender}, ${customer.age}y",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = SlateTextMedium
                                                )
                                            }
                                            Icon(
                                                Icons.Filled.ChevronRight,
                                                contentDescription = "Select",
                                                tint = SlateTextMedium,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ==========================================
        // SECTION 2: PRESENTING COMPLAINT
        // ==========================================
        Surface(
            color = TealSurface.copy(alpha = 0.78f),
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 1.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("triage_complaint_section")
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Hearing, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Column {
                        Text(
                            text = "CLINICAL INPUT",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.semantics { heading() },
                            color = SlateTextMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Presenting Complaint / Chief Symptoms *",
                            fontWeight = FontWeight.Medium,
                            style = MaterialTheme.typography.titleSmall,
                            color = TealTertiary
                        )
                    }
                }

                OutlinedTextField(
                    value = presentingComplaint,
                    onValueChange = onPresentingComplaintChange,
                    placeholder = { Text("e.g. Persistent wet cough with yellow sputum for 4 days, mild fever...") },
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("presenting_complaint_field")
                )

                Text(
                    text = "Quick Presentation Suggestions:",
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateTextMedium,
                    fontWeight = FontWeight.Medium
                )

                val suggestions = listOf(
                    "Acute Productive Cough",
                    "Persistent Dry Cough",
                    "Severe Throbbing Headache",
                    "Chest Tightness & Wheeze",
                    "Abdominal Pain & Diarrhea",
                    "Skin Rash with Itching",
                    "Pediatric High Fever",
                    "Sore Throat & Painful Swallowing"
                )

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(suggestions) { item ->
                        SuggestionChip(
                            onClick = {
                                onPresentingComplaintChange(
                                    if (presentingComplaint.isBlank()) item
                                    else "$presentingComplaint, $item"
                                )
                            },
                            label = { Text(item, fontSize = 11.sp) },
                            colors = SuggestionChipDefaults.suggestionChipColors(
                                containerColor = SlateBackgroundLight
                            )
                        )
                    }
                }
            }
        }

        // ==========================================
        // SECTION 3: RELEVANT PROTOCOL SELECTION
        // ==========================================
        Surface(
            color = TealSurface.copy(alpha = 0.78f),
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 1.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("triage_protocol_section")
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.MenuBook, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Matching Clinical Protocol *",
                            fontWeight = FontWeight.Medium,
                            style = MaterialTheme.typography.titleSmall,
                            color = TealTertiary
                        )
                    }
                    TextButton(onClick = onBrowseLibrary, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text("Open Full Library", fontSize = 12.sp)
                    }
                }

                if (selectedProtocol != null) {
                    Surface(
                        color = TealPrimary.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = selectedProtocol.conditionName,
                                    fontWeight = FontWeight.Medium,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TealPrimary
                                )
                                TextButton(onClick = { onSelectProtocol(null) }) {
                                    Text("Change Protocol")
                                }
                            }
                            Text(
                                text = "Category: ${selectedProtocol.category} • Protocol ID: #${selectedProtocol.id}",
                                style = MaterialTheme.typography.bodySmall,
                                color = SlateTextMedium
                            )
                            if (selectedProtocol.briefDescription.isNotBlank()) {
                                Text(
                                    text = selectedProtocol.briefDescription,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SlateTextMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                            val qList = remember(selectedProtocol.questionsJson) { parseProtocolQuestions(selectedProtocol.questionsJson) }
                            val redFlagCount = remember(qList) { qList.count { it.isRedFlag } }
                            Text(
                                text = "${qList.size} structured assessment questions (${redFlagCount} red-flag criteria)",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = if (redFlagCount > 0) WarningRedTitle else TealTertiary,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = protocolSearchQuery,
                        onValueChange = onProtocolSearchQueryChange,
                        placeholder = { Text("Filter protocols by condition, symptom...") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("protocol_filter_input")
                    )

                    if (filteredProtocols.isEmpty()) {
                        Text(
                            text = "No matching protocols found. Browse the full library or search different keywords.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateTextMedium
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 190.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            filteredProtocols.forEach { protocol ->
                                val qCount = remember(protocol.questionsJson) { parseProtocolQuestions(protocol.questionsJson).size }
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = Color.Transparent),
                                    border = null,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .carefluxTappable { onSelectProtocol(protocol) }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = protocol.conditionName,
                                                fontWeight = FontWeight.Medium,
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                            Text(
                                                text = "${protocol.category} • $qCount questions",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = SlateTextMedium
                                            )
                                        }
                                        Column(
                                            horizontalAlignment = Alignment.End,
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Icon(
                                                Icons.Filled.CheckCircleOutline,
                                                contentDescription = "Select",
                                                tint = TealPrimary
                                            )
                                            Text(
                                                text = "Select",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = TealPrimary,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ==========================================
        // START ASSESSMENT ACTION
        // ==========================================
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("triage_start_assessment")
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = onStartAssessment,
                    enabled = canProceed,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TealPrimary,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("start_assessment_button")
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Begin Guided Question Assessment", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                }

                if (!canProceed) {
                    val missing = mutableListOf<String>()
                    if (!isPatientValid) missing.add("Patient selection")
                    if (presentingComplaint.isBlank()) missing.add("Presenting complaint")
                    if (selectedProtocol == null) missing.add("Triage protocol")
                    Text(
                        text = "Required before assessment: ${missing.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateTextMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun StructuredQuestionsStep(
    patientName: String,
    patientPhone: String,
    presentingComplaint: String,
    protocol: TriageCondition,
    questions: List<TriageQuestion>,
    currentQuestionIndex: Int,
    answers: Map<Int, TriageAnswer>,
    onAnswerSelected: (Int, TriageAnswer) -> Unit,
    onQuestionIndexChange: (Int) -> Unit,
    onProceedToReview: () -> Unit,
    onCancelAssessment: () -> Unit
) {
    if (questions.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "No structured questions are defined for ${protocol.conditionName}.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(14.dp))
            OutlinedButton(onClick = onCancelAssessment) {
                Text("Return to protocol selection")
            }
        }
        return
    }

    val safeIndex = currentQuestionIndex.coerceIn(0, questions.lastIndex)
    val question = questions[safeIndex]
    val answer = answers[safeIndex]
    val answeredCount = answers.size
    val total = questions.size
    val progress = (safeIndex + 1).toFloat() / total.toFloat()
    val isLast = safeIndex == questions.lastIndex

    Column(
        modifier = Modifier.fillMaxSize().testTag("structured_questions_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = protocol.conditionName,
                    style = MaterialTheme.typography.labelMedium,
                    color = TealPrimary,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Clinical assessment",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium
                )
            }
            TextButton(onClick = onCancelAssessment) { Text("Exit") }
        }

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Question ${safeIndex + 1} of ${total}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "${answeredCount} answered",
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateTextMedium
                )
            }
            LinearProgressIndicator(
                progress = { progress },
                color = TealPrimary,
                trackColor = SlateBackgroundLight,
                modifier = Modifier.fillMaxWidth().height(4.dp)
            )
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .testTag("triage_question_workspace"),
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(14.dp),
            tonalElevation = 1.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        if (question.isRedFlag) {
                            Icon(
                                Icons.Filled.WarningAmber,
                                contentDescription = "Safety-critical question",
                                tint = WarningRed,
                                modifier = Modifier.size(19.dp)
                            )
                            Text(
                                text = "SAFETY CHECK",
                                style = MaterialTheme.typography.labelSmall,
                                color = WarningRed,
                                fontWeight = FontWeight.Medium
                            )
                        } else {
                            Text(
                                text = "CLINICAL FINDING",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateTextMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        if (question.required) {
                            Text(
                                text = "Required",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateTextMedium
                            )
                        }
                    }

                    Text(
                        text = question.question,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("active_question_text")
                    )

                    if (question.isRedFlag) {
                        Text(
                            text = "Check this finding carefully before continuing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = WarningRedTitle
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Record finding",
                        style = MaterialTheme.typography.labelMedium,
                        color = SlateTextMedium,
                        fontWeight = FontWeight.Medium
                    )

                    TriageAnswerOption(
                        label = "Yes",
                        supportingText = "Present / confirmed",
                        selected = answer == TriageAnswer.YES,
                        emphasis = if (question.isRedFlag) AnswerEmphasis.CRITICAL else AnswerEmphasis.NORMAL,
                        onClick = { onAnswerSelected(safeIndex, TriageAnswer.YES) },
                        testTag = "answer_yes_button"
                    )
                    TriageAnswerOption(
                        label = "No",
                        supportingText = "Absent / denied",
                        selected = answer == TriageAnswer.NO,
                        emphasis = AnswerEmphasis.NORMAL,
                        onClick = { onAnswerSelected(safeIndex, TriageAnswer.NO) },
                        testTag = "answer_no_button"
                    )
                    TriageAnswerOption(
                        label = "Uncertain",
                        supportingText = "Cannot be established reliably",
                        selected = answer == TriageAnswer.UNCERTAIN,
                        emphasis = AnswerEmphasis.UNCERTAIN,
                        onClick = { onAnswerSelected(safeIndex, TriageAnswer.UNCERTAIN) },
                        testTag = "answer_uncertain_button"
                    )
                }

                when (answer) {
                    TriageAnswer.YES -> {
                        Surface(
                            color = if (question.isRedFlag) WarningRedContainerSoft else TealPrimary.copy(alpha = 0.08f),
                            shape = RoundedCornerShape(8.dp),
                            border = if (question.isRedFlag) BorderStroke(1.dp, WarningRed.copy(alpha = 0.65f)) else null,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (question.isRedFlag) Icons.Filled.WarningAmber else Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = if (question.isRedFlag) WarningRed else TealPrimary,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (question.isRedFlag)
                                        "Safety finding triggered. Review this finding before final disposition."
                                    else
                                        "Finding recorded as present.",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = if (question.isRedFlag) WarningRedTitle else TealTertiary
                                )
                            }
                        }
                    }
                    TriageAnswer.NO -> {
                        Text(
                            text = "Finding recorded as absent.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateTextMedium
                        )
                    }
                    TriageAnswer.UNCERTAIN -> {
                        Surface(
                            color = Color(0xFFFEF3C7),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, Color(0xFFF59E0B)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Uncertain finding will remain visible for pharmacist review.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF78350F),
                                modifier = Modifier.padding(11.dp)
                            )
                        }
                    }
                    null -> {}
                }

                Text(
                    text = presentingComplaint,
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateTextMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { if (safeIndex > 0) onQuestionIndexChange(safeIndex - 1) else onCancelAssessment() },
                modifier = Modifier.weight(0.85f).height(46.dp)
            ) {
                Text(if (safeIndex > 0) "Back" else "Exit")
            }

            Button(
                onClick = {
                    if (!isLast) onQuestionIndexChange(safeIndex + 1) else onProceedToReview()
                },
                enabled = answer != null,
                colors = ButtonDefaults.buttonColors(
                    containerColor = TealPrimary,
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .weight(1.35f)
                    .height(46.dp)
                    .testTag(if (isLast) "proceed_to_review_button" else "next_question_button")
            ) {
                Text(if (isLast) "Review assessment" else "Next", fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(5.dp))
                Icon(Icons.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
    }
}

private enum class AnswerEmphasis { NORMAL, CRITICAL, UNCERTAIN }

@Composable
private fun TriageAnswerOption(
    label: String,
    supportingText: String,
    selected: Boolean,
    emphasis: AnswerEmphasis,
    onClick: () -> Unit,
    testTag: String
) {
    val selectedColor = when (emphasis) {
        AnswerEmphasis.CRITICAL -> WarningRed
        AnswerEmphasis.UNCERTAIN -> Color(0xFFF59E0B)
        AnswerEmphasis.NORMAL -> TealPrimary
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .testTag(testTag)
            .carefluxTappable(onClick = onClick),
        color = if (selected) selectedColor.copy(alpha = 0.12f) else SlateBackgroundLight,
        shape = RoundedCornerShape(9.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) selectedColor else SlateBorderLight
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) selectedColor else SlateTextMedium,
                        shape = CircleShape
                    )
                    .padding(4.dp),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(selectedColor, CircleShape)
                    )
                }
            }
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(supportingText, style = MaterialTheme.typography.labelSmall, color = SlateTextMedium)
            }
            if (selected) {
                Icon(Icons.Filled.CheckCircle, contentDescription = "Selected", tint = selectedColor, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PharmacistReviewStep(
    patientName: String,
    patientPhone: String,
    presentingComplaint: String,
    protocol: TriageCondition,
    questions: List<TriageQuestion>,
    answers: Map<Int, TriageAnswer>,
    evalResult: TriageEvaluationResult,
    selectedDisposition: TriageDisposition?,
    onSelectDisposition: (TriageDisposition) -> Unit,
    carePlanText: String,
    onCarePlanTextChange: (String) -> Unit,
    followUpDays: Int,
    onFollowUpDaysChange: (Int) -> Unit,
    pharmacistNotes: String,
    onPharmacistNotesChange: (String) -> Unit,
    activeBranchId: String,
    pharmacistUid: String,
    encounterStartedAt: Long,
    isSaving: Boolean,
    onJumpToQuestion: (Int) -> Unit,
    onCompleteEncounter: () -> Unit,
    onBackToQuestions: () -> Unit
) {
    val canComplete = evalResult.canCompleteEncounter && selectedDisposition != null
    val answeredCount = answers.size

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp)
            .testTag("pharmacist_review_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 1.dp
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text("Review assessment", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Medium)
                Text(
                    "Confirm the clinical findings, resolve uncertainty, then record your professional disposition.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateTextMedium
                )
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = if (evalResult.redFlagTriggered) WarningRedContainerSoft else TealSurface,
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 1.dp,
            border = if (evalResult.redFlagTriggered) BorderStroke(1.dp, WarningRed.copy(alpha = 0.65f)) else null
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(patientName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    listOfNotNull(patientPhone.takeIf { it.isNotBlank() }, protocol.conditionName).joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateTextMedium
                )
                Text(
                    presentingComplaint,
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateTextMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        TriageReviewSection("01", "Safety & clinical signals") {
            if (evalResult.redFlagTriggered) {
                Text(
                    "${evalResult.triggeredRedFlags.size} safety-critical finding(s) require pharmacist review.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WarningRedTitle,
                    fontWeight = FontWeight.Medium
                )
                evalResult.triggeredRedFlags.forEach { finding ->
                    TriageReviewFinding(
                        text = finding.question,
                        state = "RED FLAG",
                        emphasis = ReviewFindingEmphasis.CRITICAL,
                        onClick = {
                            questions.indexOfFirst { it.question == finding.question }
                                .takeIf { it >= 0 }?.let(onJumpToQuestion)
                        }
                    )
                }
            } else {
                Text(
                    "No red-flag criteria were triggered by the deterministic assessment.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TealTertiary
                )
            }

            if (evalResult.uncertainQuestions.isNotEmpty()) {
                Text(
                    "${evalResult.uncertainQuestions.size} uncertain finding(s) need review.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF92400E),
                    fontWeight = FontWeight.Medium
                )
                evalResult.uncertainQuestions.forEach { finding ->
                    TriageReviewFinding(
                        text = finding.question,
                        state = "UNCERTAIN",
                        emphasis = ReviewFindingEmphasis.UNCERTAIN,
                        onClick = {
                            questions.indexOfFirst { it.question == finding.question }
                                .takeIf { it >= 0 }?.let(onJumpToQuestion)
                        }
                    )
                }
            }

            if (!evalResult.canCompleteEncounter) {
                Surface(color = WarningRedContainerSoft, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "${evalResult.unansweredRequiredQuestions.size} required question(s) remain unanswered.",
                            style = MaterialTheme.typography.bodySmall,
                            color = WarningRed,
                            fontWeight = FontWeight.Medium
                        )
                        TextButton(onClick = onBackToQuestions, contentPadding = PaddingValues(0.dp)) {
                            Text("Return to assessment", color = WarningRed)
                        }
                    }
                }
            }
        }

        TriageReviewSection("02", "Assessment findings") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "${answeredCount} of ${questions.size} questions answered",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium
                )
                Text("Tap a finding to review", style = MaterialTheme.typography.labelSmall, color = SlateTextMedium)
            }

            questions.forEachIndexed { index, question ->
                val answer = answers[index]
                TriageReviewFinding(
                    text = question.question,
                    state = answer?.name ?: "UNANSWERED",
                    emphasis = when {
                        answer == TriageAnswer.YES && question.isRedFlag -> ReviewFindingEmphasis.CRITICAL
                        answer == TriageAnswer.UNCERTAIN -> ReviewFindingEmphasis.UNCERTAIN
                        answer == null -> ReviewFindingEmphasis.MISSING
                        else -> ReviewFindingEmphasis.NORMAL
                    },
                    onClick = { onJumpToQuestion(index) }
                )
            }
        }

        TriageReviewSection("03", "Pharmacist disposition") {
            Text("Your professional clinical determination", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)

            TriageDisposition.values().forEach { disposition ->
                val selected = selectedDisposition == disposition
                val critical = disposition == TriageDisposition.EMERGENCY_ESCALATION
                val referral = disposition == TriageDisposition.REFERRAL

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("triage_disposition_" + disposition.name.lowercase())
                        .carefluxTappable { onSelectDisposition(disposition) },
                    color = when {
                        selected && critical -> WarningRedContainerSoft
                        selected && referral -> Color(0xFFFEF3C7)
                        selected -> TealPrimary.copy(alpha = 0.09f)
                        else -> Color.Transparent
                    },
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(
                        if (selected) 1.5.dp else 1.dp,
                        when {
                            selected && critical -> WarningRed
                            selected && referral -> Color(0xFFF59E0B)
                            selected -> TealPrimary
                            else -> SlateBorderLight
                        }
                    )
                ) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = selected,
                            onClick = { onSelectDisposition(disposition) },
                            colors = RadioButtonDefaults.colors(selectedColor = if (critical) WarningRed else TealPrimary)
                        )
                        Spacer(Modifier.width(7.dp))
                        Column(Modifier.weight(1f)) {
                            Text(disposition.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(disposition.description, style = MaterialTheme.typography.labelSmall, color = SlateTextMedium)
                        }
                    }
                }
            }
        }

        TriageReviewSection("04", "Care plan & follow-up") {
            OutlinedTextField(
                value = carePlanText,
                onValueChange = onCarePlanTextChange,
                label = { Text("Care plan") },
                placeholder = { Text("Treatment, counselling, monitoring or referral instructions") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            Text("Follow-up", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                items(listOf(3 to "3 days", 7 to "7 days", 14 to "14 days", 30 to "30 days")) { (days, label) ->
                    FilterChip(selected = followUpDays == days, onClick = { onFollowUpDaysChange(days) }, label = { Text(label) })
                }
            }

            OutlinedTextField(
                value = pharmacistNotes,
                onValueChange = onPharmacistNotesChange,
                label = { Text("Clinical notes") },
                placeholder = { Text("Additional observations or rationale") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )
        }

        TriageReviewSection("05", "Encounter record") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("Branch", style = MaterialTheme.typography.labelSmall, color = SlateTextMedium)
                    Text(activeBranchId, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Encounter", style = MaterialTheme.typography.labelSmall, color = SlateTextMedium)
                    Text("In progress", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = TealPrimary)
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onBackToQuestions, modifier = Modifier.weight(0.9f).height(48.dp)) {
                Text("Back")
            }
            Button(
                onClick = onCompleteEncounter,
                enabled = canComplete && !isSaving,
                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary, contentColor = Color.Black),
                modifier = Modifier.weight(1.5f).height(48.dp).testTag("complete_encounter_button")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(Modifier.size(19.dp), color = Color.Black)
                } else {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Complete encounter", fontWeight = FontWeight.Medium)
                }
            }
        }

        if (!canComplete) {
            val reasons = buildList {
                if (!evalResult.canCompleteEncounter) add("required questions")
                if (selectedDisposition == null) add("disposition")
            }
            Text(
                "Required before completion: ${reasons.joinToString(" • ")}",
                style = MaterialTheme.typography.labelSmall,
                color = WarningRed,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private enum class ReviewFindingEmphasis { NORMAL, CRITICAL, UNCERTAIN, MISSING }

@Composable
private fun TriageReviewSection(
    number: String,
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(number, style = MaterialTheme.typography.labelSmall, color = TealPrimary, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(9.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        }
        content()
    }
}

@Composable
private fun TriageReviewFinding(
    text: String,
    state: String,
    emphasis: ReviewFindingEmphasis,
    onClick: () -> Unit
) {
    val stateColor = when (emphasis) {
        ReviewFindingEmphasis.CRITICAL -> WarningRed
        ReviewFindingEmphasis.UNCERTAIN -> Color(0xFFB45309)
        ReviewFindingEmphasis.MISSING -> WarningRed
        ReviewFindingEmphasis.NORMAL -> TealPrimary
    }

    Row(
        modifier = Modifier.fillMaxWidth().carefluxTappable(onClick = onClick).padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).background(stateColor, CircleShape))
        Spacer(Modifier.width(9.dp))
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(8.dp))
        Text(state.replace('_', ' '), style = MaterialTheme.typography.labelSmall, color = stateColor, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun EncounterCompleteStep(
    encounter: TriageEncounter?,
    patientName: String,
    patientPhone: String,
    protocol: TriageCondition,
    carePlan: String,
    disposition: TriageDisposition?,
    followUpDays: Int,
    onStartNewAssessment: () -> Unit,
    onBrowseLibrary: () -> Unit
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 8.dp)
            .verticalScroll(rememberScrollState())
            .testTag("encounter_complete_screen"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("triage_completion_header"),
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 1.dp
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "ASSESSMENT COMPLETE",
                    style = MaterialTheme.typography.labelSmall,
                    color = TealPrimary,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.8.sp
                )
                Text(
                    text = "Clinical encounter recorded",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Review the handoff below before leaving the encounter.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateTextMedium
                )
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = TealSurface,
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 1.dp
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(40.dp).background(TealPrimary.copy(alpha = 0.12f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = "Completed", tint = TealPrimary)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(patientName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        protocol.conditionName + " • " + (disposition?.label ?: "Completed"),
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateTextMedium
                    )
                }
            }
        }

        TriageCompletionSection("01", "Clinical outcome") {
            TriageCompletionRow("Disposition", disposition?.label ?: "Completed", emphasized = true)
            TriageCompletionRow(
                "Safety",
                if (encounter?.redFlagTriggered == true) "Red flag identified" else "No red flag identified",
                warning = encounter?.redFlagTriggered == true
            )
            TriageCompletionRow("Follow-up", followUpDays.toString() + " days")
        }

        TriageCompletionSection("02", "Care plan") {
            if (carePlan.isBlank()) {
                Text("No care plan text was recorded.", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
            } else {
                Text(carePlan, style = MaterialTheme.typography.bodyMedium)
            }
        }

        TriageCompletionSection("03", "Record & sync") {
            TriageCompletionRow("Encounter", encounter?.encounterId ?: "Saved")
            TriageCompletionRow(
                "Protocol",
                protocol.conditionName + " • v" + (encounter?.protocolVersion ?: protocol.version)
            )
            TriageCompletionRow("Sync", "Saved locally • queued for branch synchronization")
        }

        // WhatsApp Share Button
        if (patientPhone.isNotBlank()) {
            Button(
                onClick = {
                    val message = "Hello $patientName,\n\n" +
                            "This is a follow-up regarding your consultation for ${protocol.conditionName}.\n\n" +
                            "Clinical Assessment: ${disposition?.label}\n" +
                            "Recommended Care: $carePlan\n" +
                            "Follow-up scheduled in $followUpDays days.\n\n" +
                            "Please contact our pharmacy if your symptoms worsen or if you experience any urgent changes."
                    val encoded = Uri.encode(message)
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        data = Uri.parse("https://api.whatsapp.com/send?phone=$patientPhone&text=$encoded")
                    }
                    try {
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Triage advice", message))
                        Toast.makeText(context, "WhatsApp not available. Advice copied to clipboard.", Toast.LENGTH_SHORT).show()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
            ) {
                Icon(Icons.Filled.Share, contentDescription = null, tint = Color.White)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Share Care Plan via WhatsApp", color = Color.White, fontWeight = FontWeight.Medium)
            }
        }

        // Return Actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onBrowseLibrary,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
            ) {
                Text("Protocol Library")
            }

            Button(
                onClick = onStartNewAssessment,
                colors = ButtonDefaults.buttonColors(
                    containerColor = TealPrimary,
                    contentColor = Color.Black
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1.2f)
                    .height(46.dp)
                    .testTag("start_new_assessment_button")
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("New assessment", fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun TriageCompletionSection(
    number: String,
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("triage_completion_section_$number"),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(number, style = MaterialTheme.typography.labelSmall, color = TealPrimary, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(9.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            }
            content()
        }
    }
}

@Composable
private fun TriageCompletionRow(
    label: String,
    value: String,
    emphasized: Boolean = false,
    warning: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = SlateTextMedium)
        Spacer(Modifier.width(16.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (emphasized) FontWeight.Medium else FontWeight.Medium,
            color = if (warning) WarningRed else MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}
