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
import com.example.application.triage.CompleteTriage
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

    TriageWorkspaceShell(
        step = currentStep,
        patient = selectedCustomer,
        patientDisplayName = patientDisplayName,
        hasRedFlag = evalResult.redFlagTriggered,
        isSaving = isSaving,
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
                                val condition = selectedProtocol ?: conditions.first()
                                val completion = CompleteTriage(
                                    encounterId = encounterId,
                                    encounterStartedAt = encounterStartedAt,
                                    existingCustomer = selectedCustomer,
                                    patientDisplayName = patientDisplayName,
                                    patientDisplayPhone = patientDisplayPhone,
                                    condition = condition,
                                    branchId = activeBranchId,
                                    pharmacistUid = pharmacistUid,
                                    disposition = selectedDisposition,
                                    carePlanText = carePlanText,
                                    followUpDays = followUpDays,
                                    pharmacistNotes = pharmacistNotes,
                                    evaluation = evalResult,
                                    resolveCustomer = { name, phone, conditionName ->
                                        viewModel.getOrCreateCustomerForTriage(
                                            customerName = name,
                                            customerPhone = phone,
                                            conditionName = conditionName
                                        )
                                    }
                                )
                                selectedCustomer = completion.customer

                                val (success, message) = viewModel.persistTriageEncounterAwait(
                                    encounter = completion.encounter,
                                    customerName = completion.customer.name,
                                    conditionName = completion.conditionName,
                                    checkedSymptoms = completion.findingsSummary,
                                    recommendedMed = completion.recommendationSummary,
                                    followUpDays = completion.followUpDays
                                )

                                isSaving = false
                                if (success) {
                                    viewModel.incrementTriageUsage(condition)
                                    completedEncounter = completion.encounter
                                    currentStep = AssessmentStep.COMPLETE
                                    Toast.makeText(
                                        context,
                                        "Triage Encounter Recorded Successfully",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    Toast.makeText(
                                        context,
                                        "Failed to record encounter: $message",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            } catch (e: Exception) {
                                isSaving = false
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
        verticalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        // ==========================================
        // SECTION 1: PATIENT IDENTIFICATION
        // ==========================================
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            border = null,
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            Column(modifier = Modifier.padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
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
            Column(modifier = Modifier.padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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