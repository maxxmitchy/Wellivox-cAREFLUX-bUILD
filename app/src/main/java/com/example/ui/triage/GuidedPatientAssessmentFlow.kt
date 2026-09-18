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

    // Active Encounter state
    var encounterId by remember { mutableStateOf("") }
    var encounterStartedAt by remember { mutableStateOf(0L) }
    var currentQuestionIndex by remember { mutableStateOf(0) }
    var answers by remember { mutableStateOf(mapOf<Int, TriageAnswer>()) }

    // Final disposition & completion state
    var selectedDisposition by remember { mutableStateOf<TriageDisposition?>(null) }
    var carePlanText by remember { mutableStateOf("") }
    var followUpDays by remember { mutableStateOf(7) }
    var pharmacistNotes by remember { mutableStateOf("") }
    var completedEncounter by remember { mutableStateOf<TriageEncounter?>(null) }
    var isSaving by remember { mutableStateOf(false) }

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
    val evalResult = remember(parsedQuestions, answers) {
        DeterministicTriageEvaluator.evaluate(parsedQuestions, answers)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("guided_assessment_container")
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
                        encounterId = "enc-" + UUID.randomUUID().toString().take(8)
                        encounterStartedAt = System.currentTimeMillis()
                        currentQuestionIndex = 0
                        answers = emptyMap()
                        carePlanText = selectedProtocol?.recommendedOtcs ?: ""
                        followUpDays = 7
                        selectedDisposition = null
                        pharmacistNotes = ""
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
                    currentQuestionIndex = currentQuestionIndex,
                    answers = answers,
                    onAnswerSelected = { qIdx, answer ->
                        answers = answers + (qIdx to answer)
                    },
                    onQuestionIndexChange = { currentQuestionIndex = it },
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
                    answers = answers,
                    evalResult = evalResult,
                    selectedDisposition = selectedDisposition,
                    onSelectDisposition = { selectedDisposition = it },
                    carePlanText = carePlanText,
                    onCarePlanTextChange = { carePlanText = it },
                    followUpDays = followUpDays,
                    onFollowUpDaysChange = { followUpDays = it },
                    pharmacistNotes = pharmacistNotes,
                    onPharmacistNotesChange = { pharmacistNotes = it },
                    activeBranchId = activeBranchId,
                    pharmacistUid = pharmacistUid,
                    encounterStartedAt = encounterStartedAt,
                    isSaving = isSaving,
                    onJumpToQuestion = { qIdx ->
                        currentQuestionIndex = qIdx
                        currentStep = AssessmentStep.STRUCTURED_QUESTIONS
                    },
                    onCompleteEncounter = {
                        isSaving = true
                        coroutineScope.launch {
                            try {
                                val customer = if (selectedCustomer != null && (selectedCustomer?.id ?: 0) > 0) {
                                    selectedCustomer!!
                                } else {
                                    viewModel.getOrCreateCustomerForTriage(
                                        customerName = patientDisplayName.ifBlank { "Walk-in Patient" },
                                        customerPhone = patientDisplayPhone,
                                        conditionName = selectedProtocol?.conditionName ?: "General Triage"
                                    )
                                }
                                selectedCustomer = customer

                                val completionTime = System.currentTimeMillis()
                                val clientTx = "triage_tx_${encounterId}_$completionTime"

                                // Build comprehensive structured clinical finding text for the downstream dossier/intervention
                                val findingsSummary = buildString {
                                    appendLine("TRIAGE ASSESSMENT FINDINGS:")
                                    evalResult.findings.forEach { f ->
                                        val flagTag = if (f.isRedFlag) " [RED FLAG]" else ""
                                        val uncertTag = if (f.isUncertain) " [UNCERTAIN]" else ""
                                        appendLine("• ${f.question}: ${f.answer}$flagTag$uncertTag")
                                    }
                                    appendLine("Red Flag Triggered: ${evalResult.redFlagTriggered}")
                                    if (evalResult.triggeredRedFlags.isNotEmpty()) {
                                        appendLine("Triggered Red Flags: ${evalResult.triggeredRedFlags.joinToString { it.question }}")
                                    }
                                    if (evalResult.uncertainQuestions.isNotEmpty()) {
                                        appendLine("Uncertain Criteria: ${evalResult.uncertainQuestions.joinToString { it.question }}")
                                    }
                                }

                                val findingsJsonArray = org.json.JSONArray().apply {
                                    evalResult.findings.forEach { f ->
                                        put(org.json.JSONObject().apply {
                                            put("question", f.question)
                                            put("answer", f.answer.name)
                                            put("isRedFlag", f.isRedFlag)
                                            put("isUncertain", f.isUncertain)
                                        })
                                    }
                                }

                                val encounter = TriageEncounter(
                                    encounterId = encounterId,
                                    patientId = customer.id,
                                    branchId = activeBranchId,
                                    pharmacistUid = pharmacistUid,
                                    protocolId = selectedProtocol?.id ?: 0,
                                    protocolVersion = selectedProtocol?.version ?: 1L,
                                    protocolLastModifiedTimestamp = selectedProtocol?.lastUpdated ?: 0L,
                                    startedAt = encounterStartedAt,
                                    completedAt = completionTime,
                                    disposition = selectedDisposition,
                                    redFlagTriggered = evalResult.redFlagTriggered,
                                    findingsJson = findingsJsonArray.toString(),
                                    pharmacistNotes = pharmacistNotes.trim(),
                                    clientTransactionId = clientTx,
                                    dateAdded = completionTime,
                                    syncStatus = "LOCAL_QUEUED"
                                )

                                if (!encounter.isValid()) {
                                    isSaving = false
                                    val errors = encounter.validationErrors().joinToString(", ")
                                    Toast.makeText(context, "Encounter validation failed: $errors", Toast.LENGTH_LONG).show()
                                    return@launch
                                }

                                val recommendationSummary = "Disposition: ${selectedDisposition?.label ?: "None"}. " +
                                        "Plan: $carePlanText. Pharmacist Notes: $pharmacistNotes"

                                viewModel.persistTriageEncounter(
                                    encounter = encounter,
                                    customerName = customer.name,
                                    conditionName = selectedProtocol?.conditionName ?: "General Triage",
                                    checkedSymptoms = findingsSummary,
                                    recommendedMed = recommendationSummary,
                                    followUpDays = followUpDays
                                ) { success, msg ->
                                    isSaving = false
                                    if (success) {
                                        selectedProtocol?.let { viewModel.incrementTriageUsage(it) }
                                        completedEncounter = encounter
                                        currentStep = AssessmentStep.COMPLETE
                                        Toast.makeText(context, "Triage Encounter Recorded Successfully", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "Failed to record encounter: $msg", Toast.LENGTH_LONG).show()
                                    }
                                }
                            } catch (e: Exception) {
                                isSaving = false
                                Toast.makeText(context, "Failed to resolve patient or encounter: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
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
                    encounter = completedEncounter,
                    patientName = patientDisplayName,
                    patientPhone = patientDisplayPhone,
                    protocol = selectedProtocol ?: conditions.first(),
                    carePlan = carePlanText,
                    disposition = selectedDisposition,
                    followUpDays = followUpDays,
                    onStartNewAssessment = {
                        selectedCustomer = null
                        isNewCustomerMode = false
                        newCustomerName = ""
                        newCustomerPhone = ""
                        presentingComplaint = ""
                        selectedProtocol = null
                        currentQuestionIndex = 0
                        answers = emptyMap()
                        selectedDisposition = null
                        carePlanText = ""
                        pharmacistNotes = ""
                        completedEncounter = null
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
            .padding(start = 4.dp, top = 6.dp, end = 4.dp, bottom = 96.dp)
            .testTag("patient_protocol_selection_screen"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Step Banner
        Surface(
            color = TealPrimary.copy(alpha = 0.08f),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.3f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(TealPrimary, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.PersonSearch, contentDescription = null, tint = Color.Black)
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Clinical Triage Assessment",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium,
                        color = TealPrimary
                    )
                    Text(
                        text = "Step 1 of 3: Identify patient, record presenting complaint, and select protocol",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateTextMedium
                    )
                }
            }
        }

        // ==========================================
        // SECTION 1: PATIENT IDENTIFICATION
        // ==========================================
        Card(
            colors = CardDefaults.cardColors(containerColor = TealSurface),
            border = BorderStroke(1.dp, SlateBorderLight),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Patient Identification",
                                fontWeight = FontWeight.Bold,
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
                            fontWeight = FontWeight.SemiBold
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
                                        fontWeight = FontWeight.Bold,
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
                                    Text("Change", fontWeight = FontWeight.Bold)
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
                                                    fontWeight = FontWeight.SemiBold,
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
        Card(
            colors = CardDefaults.cardColors(containerColor = TealSurface),
            border = BorderStroke(1.dp, SlateBorderLight),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Hearing, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Column {
                        Text(
                            text = "CLINICAL INPUT",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.semantics { heading() },
                            color = SlateTextMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Presenting Complaint / Chief Symptoms *",
                            fontWeight = FontWeight.Bold,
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
                    fontWeight = FontWeight.SemiBold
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
        Card(
            colors = CardDefaults.cardColors(containerColor = TealSurface),
            border = BorderStroke(1.dp, SlateBorderLight),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                            fontWeight = FontWeight.Bold,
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
                                    fontWeight = FontWeight.Bold,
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
                                fontWeight = FontWeight.Bold,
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
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            filteredProtocols.forEach { protocol ->
                                val qCount = remember(protocol.questionsJson) { parseProtocolQuestions(protocol.questionsJson).size }
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = TealSurface),
                                    border = BorderStroke(1.dp, SlateBorderLight.copy(alpha = 0.7f)),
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
                                                fontWeight = FontWeight.Bold,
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
                                                fontWeight = FontWeight.Bold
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
            color = TealSurface,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, SlateBorderLight),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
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
                    Text("Begin Guided Question Assessment", fontWeight = FontWeight.Bold, fontSize = 14.sp)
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
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("No structured questions are defined for protocol: ${protocol.conditionName}")
            Spacer(modifier = Modifier.height(16.dp))
            Button(onClick = onCancelAssessment) {
                Text("Return to Protocol Selection")
            }
        }
        return
    }

    val currentQuestion = questions.getOrElse(currentQuestionIndex) { questions.first() }
    val currentAnswer = answers[currentQuestionIndex]
    val totalQuestions = questions.size
    val remainingCount = totalQuestions - (currentQuestionIndex + 1)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .testTag("structured_questions_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Top Context Banner (Persistent Information)
        Surface(
            color = TealSurface,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, SlateBorderLight),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Person, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = patientName,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TealPrimary
                            )
                        }
                        Text(
                            text = "Presentation: ${presentingComplaint.take(50)}${if (presentingComplaint.length > 50) "..." else ""}",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateTextMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        color = TealPrimary.copy(alpha = 0.1f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = protocol.conditionName,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = TealPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Progress Indicator
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Question ${currentQuestionIndex + 1} of $totalQuestions",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelMedium,
                        color = TealTertiary
                    )
                    Text(
                        text = if (remainingCount > 0) "$remainingCount remaining" else "Final Question",
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateTextMedium
                    )
                }
                LinearProgressIndicator(
                    progress = (currentQuestionIndex + 1).toFloat() / totalQuestions.toFloat(),
                    color = TealPrimary,
                    trackColor = SlateBorderLight,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                )
            }
        }

        // Active Question Focus Card
        Card(
            colors = CardDefaults.cardColors(containerColor = TealSurface),
            border = BorderStroke(
                1.5.dp,
                if (currentQuestion.isRedFlag) WarningRed.copy(alpha = 0.8f) else TealPrimary.copy(alpha = 0.5f)
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Badges
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = TealPrimary.copy(alpha = 0.15f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "QUESTION ${currentQuestionIndex + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = TealPrimary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }

                        if (currentQuestion.required) {
                            Surface(
                                color = TealSecondary,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "REQUIRED",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = SlateTextMedium,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }

                        if (currentQuestion.isRedFlag) {
                            Surface(
                                color = WarningRedContainerSoft,
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, WarningRed.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = "⚠️ RED FLAG CRITERION",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = WarningRed,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    // Question Text
                    Text(
                        text = currentQuestion.question,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .padding(vertical = 12.dp)
                            .testTag("active_question_text")
                    )

                    // Structured Answer Controls (YES / NO / UNCERTAIN)
                    Text(
                        text = "Pharmacist Structured Finding:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = SlateTextMedium
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // YES Control
                        val isYes = currentAnswer == TriageAnswer.YES
                        val yesContainerColor = when {
                            isYes && currentQuestion.isRedFlag -> WarningRed
                            isYes -> TealPrimary
                            else -> SlateBackgroundLight
                        }
                        val yesContentColor = when {
                            isYes && currentQuestion.isRedFlag -> Color.White
                            isYes -> Color.Black
                            else -> SlateTextMedium
                        }

                        Button(
                            onClick = { onAnswerSelected(currentQuestionIndex, TriageAnswer.YES) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = yesContainerColor,
                                contentColor = yesContentColor
                            ),
                            border = BorderStroke(
                                1.dp,
                                if (isYes) Color.Transparent else SlateBorderLight
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("answer_yes_button")
                        ) {
                            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("YES", fontWeight = FontWeight.Bold)
                        }

                        // NO Control
                        val isNo = currentAnswer == TriageAnswer.NO
                        Button(
                            onClick = { onAnswerSelected(currentQuestionIndex, TriageAnswer.NO) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isNo) SlateTextMedium else SlateBackgroundLight,
                                contentColor = if (isNo) Color.White else SlateTextMedium
                            ),
                            border = BorderStroke(
                                1.dp,
                                if (isNo) Color.Transparent else SlateBorderLight
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("answer_no_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("NO", fontWeight = FontWeight.Bold)
                        }

                        // UNCERTAIN Control
                        val isUncertain = currentAnswer == TriageAnswer.UNCERTAIN
                        Button(
                            onClick = { onAnswerSelected(currentQuestionIndex, TriageAnswer.UNCERTAIN) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isUncertain) Color(0xFFF59E0B) else SlateBackgroundLight,
                                contentColor = if (isUncertain) Color.Black else SlateTextMedium
                            ),
                            border = BorderStroke(
                                1.dp,
                                if (isUncertain) Color.Transparent else SlateBorderLight
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1.1f)
                                .height(48.dp)
                                .testTag("answer_uncertain_button")
                        ) {
                            Icon(Icons.Filled.HelpOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("UNCERTAIN", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }

                    // Real-time Deterministic Feedback Banner
                    AnimatedVisibility(
                        visible = currentAnswer != null,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        when (currentAnswer) {
                            TriageAnswer.YES -> {
                                if (currentQuestion.isRedFlag) {
                                    Surface(
                                        color = WarningRedContainerSoft,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, WarningRed),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Filled.Warning, contentDescription = null, tint = WarningRed, modifier = Modifier.size(20.dp))
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "🚨 Red-Flag Finding Triggered: This positive symptom satisfies clinical referral / escalation criteria.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = WarningRedTitle,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                } else {
                                    Surface(
                                        color = TealPrimary.copy(alpha = 0.08f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "✓ Positive clinical presentation confirmed.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TealTertiary,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }
                            }

                            TriageAnswer.NO -> {
                                Surface(
                                    color = SlateBackgroundLight,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "✓ Negative finding recorded (symptom denied).",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SlateTextMedium,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }

                            TriageAnswer.UNCERTAIN -> {
                                Surface(
                                    color = Color(0xFFFEF3C7),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, Color(0xFFF59E0B)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Filled.Help, contentDescription = null, tint = Color(0xFFB45309), modifier = Modifier.size(20.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "❓ Uncertain Criterion: Preserved as uncertain. Will be highlighted during final pharmacist review.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFF78350F),
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }

                            null -> {}
                        }
                    }
                }

                // Question Quick Jump Navigator
                Column(modifier = Modifier.padding(top = 16.dp)) {
                    Text(
                        text = "Question Navigator (Tap to jump):",
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateTextMedium,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        itemsIndexed(questions) { idx, q ->
                            val ans = answers[idx]
                            val isCurrent = idx == currentQuestionIndex
                            val navBg = when {
                                ans == TriageAnswer.YES && q.isRedFlag -> WarningRed
                                ans == TriageAnswer.UNCERTAIN -> Color(0xFFF59E0B)
                                ans != null -> TealPrimary
                                else -> SlateBackgroundLight
                            }
                            val navText = when {
                                ans == TriageAnswer.YES && q.isRedFlag -> Color.White
                                ans == TriageAnswer.UNCERTAIN -> Color.Black
                                ans != null -> Color.Black
                                else -> SlateTextMedium
                            }

                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(navBg)
                                    .border(
                                        if (isCurrent) 2.dp else 1.dp,
                                        if (isCurrent) Color.White else SlateBorderLight,
                                        CircleShape
                                    )
                                    .carefluxTappable { onQuestionIndexChange(idx) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${idx + 1}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = navText
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bottom Navigation Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = { if (currentQuestionIndex > 0) onQuestionIndexChange(currentQuestionIndex - 1) },
                enabled = currentQuestionIndex > 0,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SlateBackgroundLight,
                    contentColor = SlateTextMedium
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .testTag("previous_question_button")
            ) {
                Icon(Icons.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Previous")
            }

            Spacer(modifier = Modifier.width(10.dp))

            if (currentQuestionIndex < totalQuestions - 1) {
                Button(
                    onClick = { onQuestionIndexChange(currentQuestionIndex + 1) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TealPrimary,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1.2f)
                        .height(44.dp)
                        .testTag("next_question_button")
                ) {
                    Text("Next Question", fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(Icons.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            } else {
                Button(
                    onClick = onProceedToReview,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TealPrimary,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(44.dp)
                        .testTag("proceed_to_review_button")
                ) {
                    Icon(Icons.Filled.AssignmentTurnedIn, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Proceed to Review", fontWeight = FontWeight.Bold)
                }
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .testTag("pharmacist_review_screen"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Review Header Banner
        Surface(
            color = TealSurface,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, SlateBorderLight),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Pharmacist Review & Final Disposition",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                    color = TealPrimary
                )
                Text(
                    text = "Patient: $patientName ($patientPhone) • Presentation: $presentingComplaint",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateTextMedium
                )
                Text(
                    text = "Protocol: ${protocol.conditionName} • ${protocol.category}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TealTertiary
                )
            }
        }

        // ==========================================
        // 1. DETERMINISTIC ASSESSMENT FINDINGS
        // ==========================================
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (evalResult.redFlagTriggered) WarningRedContainerSoft else TealSurface
            ),
            border = BorderStroke(
                1.dp,
                if (evalResult.redFlagTriggered) WarningRed else SlateBorderLight
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (evalResult.redFlagTriggered) Icons.Filled.Warning else Icons.Filled.Verified,
                        contentDescription = null,
                        tint = if (evalResult.redFlagTriggered) WarningRed else TealPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (evalResult.redFlagTriggered) {
                            "⚠️ Critical Red Flags Identified (${evalResult.triggeredRedFlags.size})"
                        } else {
                            "Deterministic Findings: No Red Flags"
                        },
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (evalResult.redFlagTriggered) WarningRedTitle else TealTertiary
                    )
                }

                if (evalResult.redFlagTriggered) {
                    Text(
                        text = "The deterministic engine identified symptoms meeting urgent referral criteria. The pharmacist retains final decision authority over the disposition.",
                        style = MaterialTheme.typography.bodySmall,
                        color = WarningRedTitle
                    )
                    evalResult.triggeredRedFlags.forEach { rf ->
                        Surface(
                            color = WarningRedContainer,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Emergency, contentDescription = null, tint = WarningRed, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = rf.question,
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = WarningRedTitle
                                )
                            }
                        }
                    }
                }

                if (evalResult.uncertainQuestions.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "❓ Uncertain Findings (${evalResult.uncertainQuestions.size}) requiring pharmacist clinical scrutiny:",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFB45309)
                    )
                    evalResult.uncertainQuestions.forEach { uq ->
                        Surface(
                            color = Color(0xFFFEF3C7),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "• ${uq.question}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF78350F),
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }

                // Incomplete warnings
                if (!evalResult.canCompleteEncounter) {
                    Surface(
                        color = WarningRedContainerSoft,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, WarningRed),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "⛔ Missing Required Questions (${evalResult.unansweredRequiredQuestions.size}):",
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodySmall,
                                color = WarningRed
                            )
                            evalResult.unansweredRequiredQuestions.forEach { rq ->
                                Text(
                                    text = "• ${rq.question}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = WarningRedTitle
                                )
                            }
                            TextButton(
                                onClick = onBackToQuestions,
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Text("Return to Answer Questions", color = WarningRed, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // ==========================================
        // 2. ALL QUESTION FINDINGS SUMMARY TABLE
        // ==========================================
        Card(
            colors = CardDefaults.cardColors(containerColor = TealSurface),
            border = BorderStroke(1.dp, SlateBorderLight),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Structured Findings Summary",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall,
                    color = TealTertiary
                )
                questions.forEachIndexed { idx, q ->
                    val ans = answers[idx]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .carefluxTappable { onJumpToQuestion(idx) }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${idx + 1}. ${q.question}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Surface(
                            color = when (ans) {
                                TriageAnswer.YES -> if (q.isRedFlag) WarningRedContainerSoft else TealPrimary.copy(alpha = 0.15f)
                                TriageAnswer.NO -> SlateBackgroundLight
                                TriageAnswer.UNCERTAIN -> Color(0xFFFEF3C7)
                                null -> WarningRedContainerSoft
                            },
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = ans?.name ?: "UNANSWERED",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = when (ans) {
                                    TriageAnswer.YES -> if (q.isRedFlag) WarningRed else TealPrimary
                                    TriageAnswer.NO -> SlateTextMedium
                                    TriageAnswer.UNCERTAIN -> Color(0xFFB45309)
                                    null -> WarningRed
                                },
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }

        // ==========================================
        // 3. PHARMACIST FINAL DISPOSITION
        // ==========================================
        Card(
            colors = CardDefaults.cardColors(containerColor = TealSurface),
            border = BorderStroke(1.dp, SlateBorderLight),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Gavel, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Pharmacist Final Clinical Disposition *",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall,
                        color = TealTertiary
                    )
                }

                Text(
                    text = "Select your professional clinical determination based on the structured assessment:",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateTextMedium
                )

                TriageDisposition.values().forEach { disposition ->
                    val isSelected = selectedDisposition == disposition
                    val cardBorder = if (isSelected) {
                        when (disposition) {
                            TriageDisposition.EMERGENCY_ESCALATION -> BorderStroke(2.dp, WarningRed)
                            TriageDisposition.REFERRAL -> BorderStroke(2.dp, Color(0xFFF59E0B))
                            else -> BorderStroke(2.dp, TealPrimary)
                        }
                    } else BorderStroke(1.dp, SlateBorderLight)

                    val cardBg = if (isSelected) {
                        when (disposition) {
                            TriageDisposition.EMERGENCY_ESCALATION -> WarningRedContainerSoft
                            TriageDisposition.REFERRAL -> Color(0xFFFEF3C7)
                            else -> TealPrimary.copy(alpha = 0.12f)
                        }
                    } else SlateBackgroundLight

                    Surface(
                        color = cardBg,
                        border = cardBorder,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .carefluxTappable { onSelectDisposition(disposition) }
                            .testTag("disposition_${disposition.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = { onSelectDisposition(disposition) },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = if (disposition == TriageDisposition.EMERGENCY_ESCALATION) WarningRed else TealPrimary
                                )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = disposition.label,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (isSelected && disposition == TriageDisposition.EMERGENCY_ESCALATION) WarningRed else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = disposition.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SlateTextMedium
                                )
                            }
                        }
                    }
                }
            }
        }

        // ==========================================
        // 4. CARE PLAN, FOLLOW-UP, & NOTES
        // ==========================================
        Card(
            colors = CardDefaults.cardColors(containerColor = TealSurface),
            border = BorderStroke(1.dp, SlateBorderLight),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Care Plan & Follow-Up Schedule",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall,
                    color = TealTertiary
                )

                OutlinedTextField(
                    value = carePlanText,
                    onValueChange = onCarePlanTextChange,
                    label = { Text("Recommended Care Plan & OTCs") },
                    placeholder = { Text("e.g. Paracetamol 1g TDS, Honey & Lemon linctus...") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "Scheduled Follow-Up Timeline:",
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateTextMedium,
                    fontWeight = FontWeight.SemiBold
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val presets = listOf(
                        3 to "3 Days (Acute)",
                        7 to "7 Days (Standard)",
                        14 to "14 Days",
                        30 to "30 Days (Chronic)"
                    )
                    presets.forEach { (days, label) ->
                        FilterChip(
                            selected = followUpDays == days,
                            onClick = { onFollowUpDaysChange(days) },
                            label = { Text(label, fontSize = 11.sp) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                OutlinedTextField(
                    value = pharmacistNotes,
                    onValueChange = onPharmacistNotesChange,
                    label = { Text("Pharmacist Clinical Rationale & Notes (Optional)") },
                    placeholder = { Text("Record patient response, referral recipient, or additional clinical observations...") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // ==========================================
        // 5. PROVENANCE & AUDIT INFO
        // ==========================================
        Surface(
            color = SlateBackgroundLight,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Branch: $activeBranchId",
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateTextMedium
                    )
                    Text(
                        text = "Pharmacist UID: ${pharmacistUid.take(16)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateTextMedium
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "Encounter: In-Progress",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = TealPrimary
                    )
                    Text(
                        text = "Started: ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(encounterStartedAt))}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateTextMedium
                    )
                }
            }
        }

        // Actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onBackToQuestions,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Text("Back to Questions")
            }

            Button(
                onClick = onCompleteEncounter,
                enabled = canComplete && !isSaving,
                colors = ButtonDefaults.buttonColors(
                    containerColor = TealPrimary,
                    contentColor = Color.Black
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1.5f)
                    .height(48.dp)
                    .testTag("complete_encounter_button")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.Black)
                } else {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Complete Encounter", fontWeight = FontWeight.Bold)
                }
            }
        }

        if (!canComplete) {
            val reasons = mutableListOf<String>()
            if (!evalResult.canCompleteEncounter) reasons.add("unanswered required questions")
            if (selectedDisposition == null) reasons.add("pharmacist disposition selection")
            Text(
                text = "Required before completion: ${reasons.joinToString(", ")}",
                style = MaterialTheme.typography.labelSmall,
                color = WarningRed,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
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
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
            .testTag("encounter_complete_screen"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .size(72.dp)
                .background(TealPrimary.copy(alpha = 0.15f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Verified,
                contentDescription = null,
                tint = TealPrimary,
                modifier = Modifier.size(48.dp)
            )
        }

        Text(
            text = "Triage Encounter Completed",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = TealPrimary
        )

        Text(
            text = "Clinical assessment and triage encounter saved locally and queued for branch synchronization.",
            style = MaterialTheme.typography.bodyMedium,
            color = SlateTextMedium,
            textAlign = TextAlign.Center
        )

        // Summary Card
        Card(
            colors = CardDefaults.cardColors(containerColor = TealSurface),
            border = BorderStroke(1.dp, SlateBorderLight),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Encounter ID:", style = MaterialTheme.typography.labelSmall, color = SlateTextMedium)
                    Text(encounter?.encounterId ?: "enc-completed", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Patient:", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                    Text(patientName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Protocol:", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                    Text("${protocol.conditionName} (v${encounter?.protocolVersion ?: protocol.version})", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Pharmacist Disposition:", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                    Text(
                        disposition?.label ?: "Completed",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = TealPrimary
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Red Flags Triggered:", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                    Text(
                        if (encounter?.redFlagTriggered == true) "YES (Urgent)" else "NO",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = if (encounter?.redFlagTriggered == true) WarningRed else OKGreenText
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Follow-Up Scheduled:", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                    Text("$followUpDays Days", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Sync Status:", style = MaterialTheme.typography.bodySmall, color = SlateTextMedium)
                    Text("Saved Locally / Outbox Queued", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = TealPrimary)
                }
            }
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
                Text("Share Care Plan via WhatsApp", color = Color.White, fontWeight = FontWeight.Bold)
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
                Text("New Assessment", fontWeight = FontWeight.Bold)
            }
        }
    }
}
