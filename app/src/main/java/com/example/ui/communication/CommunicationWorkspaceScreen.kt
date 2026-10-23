package com.example.ui.communication

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Customer
import com.example.data.CustomerAlert
import com.example.data.OutboundSmsLog
import com.example.data.communication.ClinicalTemplatePreset
import com.example.data.communication.CommunicationDraftItem
import com.example.data.communication.CommunicationLifecycleStep
import com.example.data.communication.CommunicationStatus
import com.example.ui.components.surfaces.CarefluxCard
import com.example.ui.PharmacyViewModel
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxGhostButton
import com.example.ui.components.controls.CarefluxIconButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.theme.CarefluxTheme
import com.example.util.CarefluxMessagingManager
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommunicationWorkspaceScreen(
    viewModel: PharmacyViewModel,
    onNavigateBack: () -> Unit = {}
) {
    val currentStep by viewModel.communicationWorkspaceStep.collectAsState()
    val activeDraft by viewModel.activeCommunicationDraft.collectAsState()
    val drafts by viewModel.communicationDrafts.collectAsState()
    val smsLogs by viewModel.smsLogs.collectAsState()
    val isOnline by viewModel.isOnline.collectAsState()
    val isMessagingEnabled by viewModel.isMessagingEnabled.collectAsState()
    val currentBranchName by viewModel.currentPharmacistBranchName.collectAsState()
    val pharmacistName by viewModel.currentPharmacistName.collectAsState()
    val currentRole by viewModel.currentPharmacistRole.collectAsState()
    val isProfileLoading by viewModel.isProfileLoading.collectAsState()
    // Presentation only: the trusted backend remains the authority for approval permissions.
    val canReviewApprovals = !isProfileLoading && currentRole?.trim()?.equals("Pharmacist", ignoreCase = true) == true
    val customers by viewModel.customers.collectAsState()
    val alerts by viewModel.customerAlerts.collectAsState()
    val medications by viewModel.customerMedications.collectAsState()
    val engagementContext by viewModel.activeCommunicationContext.collectAsStateWithLifecycle()
    val displayDrafts = remember(drafts, smsLogs) {
        drafts.map { it.withLatestDeliveryStatus(smsLogs) }
    }
    val displayActiveDraft = activeDraft?.withLatestDeliveryStatus(smsLogs)

    var activeTabMode by remember { mutableIntStateOf(0) } // 0 = Stepped Workflow, 1 = Approvals & Queue, 2 = Audit Log
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var selectedAuditItem by remember { mutableStateOf<OutboundSmsLog?>(null) }
    var selectedDraftDetail by remember { mutableStateOf<CommunicationDraftItem?>(null) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Workspace-level header adhering to Careflux operational shell hierarchy
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CarefluxTheme.colors.surface)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Patient communication",
                        style = CarefluxTheme.typography.screenTitle,
                        fontWeight = FontWeight.SemiBold,
                        color = CarefluxTheme.colors.onSurface
                    )
                    val displayBranch = currentBranchName?.takeIf { it.isNotBlank() && !it.startsWith("BRANCH_") } ?: "Careflux Pharmacy"
                    Text(
                        text = "$displayBranch • ${drafts.size} draft${if (drafts.size == 1) "" else "s"}",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
                CarefluxButton(
                    text = "New message",
                    onClick = {
                        viewModel.startNewCommunication()
                        activeTabMode = 0
                    },
                    icon = Icons.Default.AddComment,
                    modifier = Modifier.testTag("comm_workspace_new_message_btn"),
                    testTag = "comm_workspace_new_message_button"
                )
            }

            engagementContext?.let { context ->
                Surface(
                    color = CarefluxTheme.colors.surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "ENGAGEMENT CONTEXT",
                            style = CarefluxTheme.typography.taskStatus,
                            color = CarefluxTheme.colors.primary,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = context.opportunityTitle,
                            style = CarefluxTheme.typography.bodySecondary,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            text = context.triggerReason,
                            style = CarefluxTheme.typography.metadata,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Mode Selector: Stepped Workflow, Approval Hub, Full Audit Log
            PrimaryTabRow(
                selectedTabIndex = activeTabMode,
                modifier = Modifier.fillMaxWidth()
            ) {
                Tab(
                    selected = activeTabMode == 0,
                    onClick = { activeTabMode = 0 },
                    text = { Text("New message") },
                    icon = { Icon(Icons.Default.Route, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("tab_workflow_engine")
                )
                Tab(
                    selected = activeTabMode == 1,
                    onClick = { activeTabMode = 1 },
                    text = {
                        val pendingCount = displayDrafts.count {
                            it.status == CommunicationStatus.DRAFT ||
                            (canReviewApprovals && it.status == CommunicationStatus.AWAITING_APPROVAL) ||
                            it.status == CommunicationStatus.APPROVED ||
                            it.status == CommunicationStatus.FAILED
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Tasks")
                            if (pendingCount > 0) {
                                Badge(containerColor = CarefluxTheme.colors.secondary) {
                                    Text(pendingCount.toString())
                                }
                            }
                        }
                    },
                    icon = { Icon(Icons.Default.RuleFolder, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("tab_approvals_queue")
                )
                Tab(
                    selected = activeTabMode == 2,
                    onClick = { activeTabMode = 2 },
                    text = { Text("Message history") },
                    icon = { Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("tab_audit_trail")
                )
            }

            Text(
                text = when (activeTabMode) {
                    0 -> "Create a patient message. You can review it before sending or save it to finish later."
                    1 -> "Continue drafts, review messages awaiting approval, and resolve items waiting to send."
                    else -> "Find previous messages and check whether they were sent, delivered, or need attention."
                },
                style = CarefluxTheme.typography.metadata,
                color = CarefluxTheme.colors.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("comm_workspace_destination_help")
            )

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeTabMode) {
                0 -> {
                    // Stepped Lifecycle Workflow: IDENTIFY → REVIEW → COMPOSE → APPROVE → SEND → VERIFY
                    SteppedWorkflowView(
                        viewModel = viewModel,
                        currentStep = currentStep,
                        canReviewApprovals = canReviewApprovals,
                        activeDraft = displayActiveDraft,
                        customers = customers,
                        alerts = alerts,
                        medications = medications,
                        isOnline = isOnline,
                        pharmacistName = pharmacistName ?: "Staff Pharmacist",
                        snackbarHostState = snackbarHostState,
                        onSwitchToAudit = { activeTabMode = 2 },
                        onSwitchToQueue = { activeTabMode = 1 }
                    )
                }
                1 -> {
                    // Approval & Queue Management Hub
                    ApprovalAndQueueHubView(
                        viewModel = viewModel,
                        drafts = displayDrafts,
                        isOnline = isOnline,
                        canReviewApprovals = canReviewApprovals,
                        snackbarHostState = snackbarHostState,
                        onOpenDraftInWorkflow = { draft, step ->
                            viewModel.setActiveCommunicationDraft(draft)
                            if (!canReviewApprovals && draft.status == CommunicationStatus.AWAITING_APPROVAL) {
                                viewModel.setCommunicationWorkspaceStep(CommunicationLifecycleStep.VERIFY)
                            } else if (viewModel.canNavigateToStep(step)) {
                                viewModel.setCommunicationWorkspaceStep(step)
                            } else {
                                val fallbackStep = if (draft.status == CommunicationStatus.AWAITING_APPROVAL || draft.status == CommunicationStatus.APPROVED) {
                                    CommunicationLifecycleStep.APPROVE
                                } else {
                                    CommunicationLifecycleStep.COMPOSE
                                }
                                viewModel.setCommunicationWorkspaceStep(fallbackStep)
                            }
                            activeTabMode = 0
                        },
                        onViewDraftDetails = { draft ->
                            selectedDraftDetail = draft
                        }
                    )
                }
                2 -> {
                    // Communication Audit Trail View
                    CommunicationAuditTrailView(
                        smsLogs = smsLogs,
                        drafts = displayDrafts,
                        viewModel = viewModel,
                        onInspectLog = { log ->
                            selectedAuditItem = log
                        },
                        snackbarHostState = snackbarHostState
                    )
                }
            }            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp)
        )
    }

    // Detail Dialog for Audit Log
    selectedAuditItem?.let { log ->
        AuditDetailDialog(
            log = log,
            onDismiss = { selectedAuditItem = null },
            onReconcile = {
                viewModel.reconcileMessageDeliveryStatus(log.id) { msg ->
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).run {
                        // feedback handled via callback
                    }
                }
            }
        )
    }

    // Detail Dialog for Draft / Queue Item
    selectedDraftDetail?.let { draft ->
        DraftDetailDialog(
            draft = draft.withLatestDeliveryStatus(smsLogs),
            onDismiss = { selectedDraftDetail = null }
        )
    }
}

/**
 * 7-Step Lifecycle Stepper Engine
 */
@Composable
fun SteppedWorkflowView(
    viewModel: PharmacyViewModel,
    currentStep: CommunicationLifecycleStep,
    canReviewApprovals: Boolean,
    activeDraft: CommunicationDraftItem?,
    customers: List<Customer>,
    alerts: List<CustomerAlert>,
    medications: List<com.example.data.CustomerMedication>,
    isOnline: Boolean,
    pharmacistName: String,
    snackbarHostState: SnackbarHostState,
    onSwitchToAudit: () -> Unit,
    onSwitchToQueue: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "NEW MESSAGE",
                    style = CarefluxTheme.typography.taskStatus,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "${currentStep.stepNumber} of 6 • ${communicationStepDisplayName(currentStep)}",
                    style = CarefluxTheme.typography.bodySecondary,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurface
                )
            }
            Text(
                text = if (currentStep.stepNumber >= 6) "Verification" else "In progress",
                style = CarefluxTheme.typography.metadata,
                color = CarefluxTheme.colors.primary
            )
        }

        // Lifecycle Progress Stepper Bar
        LifecycleStepIndicator(
            currentStep = currentStep,
            viewModel = viewModel,
            canReviewApprovals = canReviewApprovals,
            onStepClicked = { step ->
                if (step == CommunicationLifecycleStep.APPROVE && !canReviewApprovals) {
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar("Only a pharmacist can approve a message.")
                    }
                } else if (!viewModel.canNavigateToStep(step)) {
                    val warning = viewModel.getStepPrerequisiteWarning(step) ?: "Complete the earlier steps before you can ${communicationStepDisplayName(step).lowercase()}."
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar(warning)
                    }
                } else {
                    viewModel.setCommunicationWorkspaceStep(step)
                }
            }
        )

        HorizontalDivider()

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (currentStep) {
                CommunicationLifecycleStep.IDENTIFY -> {
                    IdentifyRecipientView(
                        customers = customers,
                        alerts = alerts,
                        onSelectPatient = { customer, alert ->
                            viewModel.startNewCommunication(customer = customer, alert = alert)
                        }
                    )
                }
                CommunicationLifecycleStep.REVIEW -> {
                    ReviewClinicalContextView(
                        draft = activeDraft,
                        medications = medications,
                        viewModel = viewModel,
                        onProceedToCompose = {
                            viewModel.setCommunicationWorkspaceStep(CommunicationLifecycleStep.COMPOSE)
                        },
                        onChangeRecipient = {
                            viewModel.setCommunicationWorkspaceStep(CommunicationLifecycleStep.IDENTIFY)
                        }
                    )
                }
                CommunicationLifecycleStep.COMPOSE -> {
                    ComposeMessageView(
                        draft = activeDraft,
                        viewModel = viewModel,
                        snackbarHostState = snackbarHostState,
                        onSavedAsDraft = {
                            snackbarHostState.currentSnackbarData?.dismiss()
                        },
                        onSubmitForApproval = {
                            // Advanced to APPROVE in ViewModel
                        }
                    )
                }
                CommunicationLifecycleStep.APPROVE -> {
                    ApproveMessageView(
                        draft = activeDraft,
                        canReviewApprovals = canReviewApprovals,
                        pharmacistName = pharmacistName,
                        viewModel = viewModel,
                        snackbarHostState = snackbarHostState,
                        onReturnToCompose = {
                            viewModel.setCommunicationWorkspaceStep(CommunicationLifecycleStep.COMPOSE)
                        },
                        onReturnToTasks = onSwitchToQueue
                    )
                }
                CommunicationLifecycleStep.SEND -> {
                    SendDispatchView(
                        draft = activeDraft,
                        isOnline = isOnline,
                        viewModel = viewModel,
                        snackbarHostState = snackbarHostState,
                        onBackToApproval = {
                            viewModel.setCommunicationWorkspaceStep(CommunicationLifecycleStep.APPROVE)
                        }
                    )
                }
                CommunicationLifecycleStep.VERIFY -> {
                    VerifyDeliveryView(
                        draft = activeDraft,
                        viewModel = viewModel,
                        onViewAudit = onSwitchToAudit,
                        onNewMessage = {
                            viewModel.startNewCommunication()
                        }
                    )
                }
                CommunicationLifecycleStep.AUDIT -> {
                    LaunchedEffect(Unit) {
                        onSwitchToAudit()
                    }
                }
            }
        }
    }
}

/**
 * Plain-language labels for the existing communication lifecycle.
 * These labels affect presentation only; lifecycle states and guards remain unchanged.
 */
private fun communicationStepDisplayName(step: CommunicationLifecycleStep): String = when (step) {
    CommunicationLifecycleStep.IDENTIFY -> "Choose patient"
    CommunicationLifecycleStep.REVIEW -> "Review patient"
    CommunicationLifecycleStep.COMPOSE -> "Write message"
    CommunicationLifecycleStep.APPROVE -> "Get approval"
    CommunicationLifecycleStep.SEND -> "Send message"
    CommunicationLifecycleStep.VERIFY -> "Check delivery"
    CommunicationLifecycleStep.AUDIT -> "Message history"
}

/**
 * Step Indicator Bar
 */
@Composable
fun LifecycleStepIndicator(
    currentStep: CommunicationLifecycleStep,
    viewModel: PharmacyViewModel,
    canReviewApprovals: Boolean,
    onStepClicked: (CommunicationLifecycleStep) -> Unit
) {
    // Group the underlying six guarded lifecycle steps into three understandable
    // stages. The domain lifecycle and its prerequisite checks remain unchanged.
    val stageTitles = listOf("Patient", "Message", "Delivery")
    val stageDescriptions = listOf("Choose & review", "Write & approve", "Send & confirm")
    val stageTargets = listOf(
        CommunicationLifecycleStep.IDENTIFY,
        CommunicationLifecycleStep.COMPOSE,
        CommunicationLifecycleStep.SEND
    )
    val stageLastSteps = listOf(
        CommunicationLifecycleStep.REVIEW,
        CommunicationLifecycleStep.APPROVE,
        CommunicationLifecycleStep.VERIFY
    )
    val activeStage = when (currentStep) {
        CommunicationLifecycleStep.IDENTIFY, CommunicationLifecycleStep.REVIEW -> 0
        CommunicationLifecycleStep.COMPOSE, CommunicationLifecycleStep.APPROVE -> 1
        CommunicationLifecycleStep.SEND, CommunicationLifecycleStep.VERIFY -> 2
        CommunicationLifecycleStep.AUDIT -> 2
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        stageTitles.indices.forEach { index ->
            val isCurrent = index == activeStage
            val isCompleted = currentStep != CommunicationLifecycleStep.AUDIT &&
                currentStep.stepNumber > stageLastSteps[index].stepNumber
            val targetStep = stageTargets[index]
            val isAllowed = viewModel.canNavigateToStep(targetStep) &&
                (targetStep != CommunicationLifecycleStep.APPROVE || canReviewApprovals)

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 76.dp)
                    .testTag(
                        when (index) {
                            0 -> "step_chip_identify"
                            1 -> "step_chip_compose"
                            else -> "step_chip_send"
                        }
                    )
                    .clickable { onStepClicked(targetStep) }
                    .semantics {
                        role = Role.Tab
                        stateDescription = when {
                            isCurrent -> "Current stage"
                            isCompleted -> "Earlier stage"
                            !isAllowed -> "Stage has prerequisites"
                            else -> "Next stage"
                        }
                    },
                color = if (isCurrent) CarefluxTheme.colors.primary.copy(alpha = 0.09f)
                    else CarefluxTheme.colors.surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    width = if (isCurrent) 1.5.dp else 1.dp,
                    color = if (isCurrent) CarefluxTheme.colors.primary
                        else CarefluxTheme.colors.outlineVariant
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(22.dp),
                            shape = CircleShape,
                            color = when {
                                isCurrent -> CarefluxTheme.colors.primary
                                isCompleted -> CarefluxTheme.colors.primary.copy(alpha = 0.14f)
                                else -> CarefluxTheme.colors.surfaceVariant
                            }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (isCompleted) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = "Completed",
                                        tint = CarefluxTheme.colors.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                } else {
                                    Text(
                                        text = (index + 1).toString(),
                                        style = CarefluxTheme.typography.metadata,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isCurrent) Color.White
                                            else CarefluxTheme.colors.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Text(
                            text = stageTitles[index],
                            style = CarefluxTheme.typography.bodySecondary,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isCurrent) CarefluxTheme.colors.primary
                                else CarefluxTheme.colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = stageDescriptions[index],
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Stage 1: IDENTIFY
 * Search and select patient or alert target.
 * Mandatory: Searching or opening a patient never triggers external sends.
 */
@Composable
fun IdentifyRecipientView(
    customers: List<Customer>,
    alerts: List<CustomerAlert>,
    onSelectPatient: (Customer?, CustomerAlert?) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("ALL") } // ALL, ALERTS, SMS_OPTED

    val filteredCustomers = remember(customers, searchQuery, selectedFilter) {
        customers.filter { c ->
            val matchesQuery = searchQuery.isBlank() ||
                c.name.contains(searchQuery, ignoreCase = true) ||
                c.phoneNumber.contains(searchQuery) ||
                c.notes.contains(searchQuery, ignoreCase = true) ||
                c.allergies.contains(searchQuery, ignoreCase = true)

            val matchesFilter = when (selectedFilter) {
                "SMS_OPTED" -> c.consentSmsRefills
                "ALERTS" -> alerts.any { it.customerName.equals(c.name, ignoreCase = true) || it.phoneNumber == c.phoneNumber }
                else -> true
            }
            matchesQuery && matchesFilter
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // Clinical Scope Callout
        Surface(
            color = CarefluxTheme.colors.surface,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    Icons.Default.Info,
                    contentDescription = null,
                    tint = CarefluxTheme.colors.primary,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = "Step 1 of 6: Choose a patient. Searching or selecting a patient does not send a message.",
                    style = CarefluxTheme.typography.bodySecondary,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Search Bar
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search by name, phone number, notes, or allergies…") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotBlank()) {
                    CarefluxIconButton(
                        onClick = { searchQuery = "" },
                        icon = Icons.Default.Clear,
                        contentDescription = "Clear",
                        testTag = "comm_recipient_search_clear"
                    )
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("comm_recipient_search_input")
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Quick Filter Chips
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            FilterChip(
                selected = selectedFilter == "ALL",
                onClick = { selectedFilter = "ALL" },
                label = { Text("All patients (${customers.size})") }
            )
            FilterChip(
                selected = selectedFilter == "ALERTS",
                onClick = { selectedFilter = "ALERTS" },
                label = { Text("Clinical alerts (${alerts.size})") }
            )
            FilterChip(
                selected = selectedFilter == "SMS_OPTED",
                onClick = { selectedFilter = "SMS_OPTED" },
                label = { Text("SMS consent") }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (filteredCustomers.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.PersonOff,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.outlineVariant,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "No patients match your search.",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(filteredCustomers, key = { it.id }) { customer ->
                    val customerAlert = alerts.firstOrNull { it.customerName.equals(customer.name, ignoreCase = true) || it.phoneNumber == customer.phoneNumber }
                    PatientIdentifyCard(
                        customer = customer,
                        associatedAlert = customerAlert,
                        onSelect = {
                            onSelectPatient(customer, customerAlert)
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun PatientIdentifyCard(
    customer: Customer,
    associatedAlert: CustomerAlert?,
    onSelect: () -> Unit
) {
    CarefluxCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("patient_card_" + customer.id)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = customer.name,
                        style = CarefluxTheme.typography.sectionTitle,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = customer.phoneNumber.ifBlank { "No phone recorded" },
                        style = CarefluxTheme.typography.bodySecondary,
                        fontFamily = FontFamily.Monospace,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }

                if (customer.consentSmsRefills) {
                    AssistChip(
                        onClick = {},
                        label = { Text("SMS consent recorded", fontSize = 11.sp) },
                        leadingIcon = {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(12.dp))
                        },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = CarefluxTheme.colors.primary.copy(alpha = 0.12f),
                            labelColor = CarefluxTheme.colors.primary
                        )
                    )
                } else {
                    AssistChip(
                        onClick = {},
                        label = { Text("No SMS consent", fontSize = 11.sp) },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = CarefluxTheme.colors.surface,
                            labelColor = CarefluxTheme.colors.onSurfaceVariant
                        )
                    )
                }
            }

            if (associatedAlert != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = CarefluxTheme.colors.secondary.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Default.NotificationImportant,
                            contentDescription = null,
                            tint = CarefluxTheme.colors.secondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${associatedAlert.alertType}: ${associatedAlert.medicationName}",
                            style = CarefluxTheme.typography.bodySecondary,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            CarefluxButton(
                text = "Select for clinical review",
                onClick = onSelect,
                icon = Icons.AutoMirrored.Filled.ArrowForward,
                modifier = Modifier.fillMaxWidth(),
                testTag = "select_patient_btn_" + customer.id
            )
        }
    }
}

/**
 * Stage 2: REVIEW
 * Clinical Context & Fatigue Safeguards Review
 */
@Composable
fun ReviewClinicalContextView(
    draft: CommunicationDraftItem?,
    medications: List<com.example.data.CustomerMedication>,
    viewModel: PharmacyViewModel,
    onProceedToCompose: () -> Unit,
    onChangeRecipient: () -> Unit
) {
    if (draft == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No recipient selected. Please return to Identify step.")
        }
        return
    }

    val customerMeds = remember(draft.customerId, medications) {
        draft.customerId?.let { id -> medications.filter { it.customerId == id } } ?: emptyList()
    }
    val customer = viewModel.customers.value.firstOrNull { it.id == draft.customerId }
        ?: viewModel.customers.value.firstOrNull {
            draft.phoneNumber.isNotBlank() && it.phoneNumber == draft.phoneNumber
        }
    val smsConsent = customer?.consentSmsRefills == true
    val whatsappConsent = customer?.consentWhatsApp == true
    val hasChannelConsent = smsConsent || whatsappConsent
    val isQuietHours = remember { CarefluxMessagingManager.isQuietHours() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = "Clinical & Safety Review",
            style = CarefluxTheme.typography.sectionTitle,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = "Confirm the patient, communication consent, and clinical context before composing.",
            style = CarefluxTheme.typography.bodySecondary,
            color = CarefluxTheme.colors.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(10.dp))

        CarefluxCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "RECIPIENT",
                        style = CarefluxTheme.typography.metadata,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.primary
                    )
                    CarefluxGhostButton(text = "Change patient", onClick = onChangeRecipient)
                }
                Text(
                    text = draft.customerName.ifBlank { "Unregistered Recipient" },
                    style = CarefluxTheme.typography.sectionTitle,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = draft.phoneNumber.ifBlank { "No phone number recorded" },
                    style = CarefluxTheme.typography.bodySecondary,
                    fontFamily = FontFamily.Monospace
                )

                HorizontalDivider()

                Text(
                    text = "COMMUNICATION CONSENT",
                    style = CarefluxTheme.typography.metadata,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.primary
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AssistChip(
                        onClick = {},
                        enabled = false,
                        label = { Text(if (smsConsent) "SMS consent recorded" else "SMS consent required") },
                        leadingIcon = {
                            Icon(
                                if (smsConsent) Icons.Default.CheckCircle else Icons.Default.Block,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    )
                    AssistChip(
                        onClick = {},
                        enabled = false,
                        label = { Text(if (whatsappConsent) "WhatsApp consent recorded" else "WhatsApp consent required") },
                        leadingIcon = {
                            Icon(
                                if (whatsappConsent) Icons.Default.CheckCircle else Icons.Default.Block,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    )
                }
                if (!hasChannelConsent) {
                    Surface(
                        color = CarefluxTheme.colors.errorContainer.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Policy,
                                contentDescription = null,
                                tint = CarefluxTheme.colors.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "No approved communication channel is recorded for this patient. Update the patient's consent in the Patient profile before submitting an external message.",
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurface
                            )
                        }
                    }
                } else {
                    Text(
                        text = "Only channels with recorded patient consent can be submitted.",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }

                HorizontalDivider()

                Text(
                    text = "DELIVERY SAFEGUARDS",
                    style = CarefluxTheme.typography.metadata,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.primary
                )
                Text(
                    text = if (isQuietHours) {
                        "Quiet hours are active (9:00 PM–8:00 AM). Non-critical messages will hold until the delivery window."
                    } else {
                        "Delivery window is open. Frequency guard: maximum 2 automated messages per day per recipient."
                    },
                    style = CarefluxTheme.typography.bodySecondary,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = "Active Prescribed Regimens (${customerMeds.size})",
            style = CarefluxTheme.typography.sectionTitle,
            fontWeight = FontWeight.Medium
        )

        Spacer(modifier = Modifier.height(6.dp))

        if (customerMeds.isEmpty()) {
            Text(
                text = "No active prescription regimens on file for this patient profile.",
                style = CarefluxTheme.typography.metadata,
                color = CarefluxTheme.colors.onSurfaceVariant
            )
        } else {
            customerMeds.forEach { med ->
                Surface(
                    color = CarefluxTheme.colors.surface,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = med.medicationName,
                                style = CarefluxTheme.typography.bodySecondary,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "${med.customDosage} • ${med.cycleDays} days supply",
                                style = CarefluxTheme.typography.bodySecondary,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "Cycle: ${med.cycleDays}d",
                            style = CarefluxTheme.typography.metadata,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        CarefluxButton(
            text = if (hasChannelConsent) "Proceed to compose" else "Update consent to continue",
            onClick = onProceedToCompose,
            enabled = hasChannelConsent,
            icon = if (hasChannelConsent) Icons.AutoMirrored.Filled.ArrowForward else Icons.Default.Policy,
            modifier = Modifier.fillMaxWidth(),
            testTag = "proceed_to_compose_btn"
        )

        Spacer(modifier = Modifier.height(12.dp))
    }
}

/**
 * Stage 3: COMPOSE
 * Composing does NOT approve or send.
 */
@Composable
fun ComposeMessageView(
    draft: CommunicationDraftItem?,
    viewModel: PharmacyViewModel,
    snackbarHostState: SnackbarHostState,
    onSavedAsDraft: () -> Unit,
    onSubmitForApproval: () -> Unit
) {
    if (draft == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No active draft. Please identify a recipient first.")
        }
        return
    }

    var messageText by remember(draft.id) { mutableStateOf(draft.messageContent) }
    var selectedChannel by remember(draft.id) { mutableStateOf(draft.channel) }
    var selectedCategory by remember(draft.id) { mutableStateOf(draft.messageType) }
    val coroutineScope = rememberCoroutineScope()
    val engagementRecords by viewModel.engagementRecords.collectAsStateWithLifecycle()
    val engagementContext = engagementRecords.firstOrNull {
        it.communicationDraftKey == draft.id || (it.customerId == draft.customerId && it.status !in setOf("RESOLVED", "DISMISSED", "EXPIRED"))
    }
    val customer = viewModel.customers.value.firstOrNull { it.id == draft.customerId } ?: viewModel.customers.value.firstOrNull { it.phoneNumber == draft.phoneNumber && draft.phoneNumber.isNotBlank() }
    val smsConsent = customer?.consentSmsRefills == true
    val whatsappConsent = customer?.consentWhatsApp == true
    val channelAllowed = when (selectedChannel) { "SMS" -> smsConsent; "WhatsApp" -> whatsappConsent; else -> false }
    LaunchedEffect(smsConsent, whatsappConsent, draft.id) {
        if (selectedChannel == "SMS" && !smsConsent) selectedChannel = if (whatsappConsent) "WhatsApp" else ""
        else if (selectedChannel == "WhatsApp" && !whatsappConsent) selectedChannel = if (smsConsent) "SMS" else ""
    }

    val charCount = messageText.length
    val smsSegments = if (charCount == 0) 1 else ((charCount - 1) / 160) + 1

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // Mandatory Non-Approval Disclaimer Banner
        Surface(
            color = CarefluxTheme.colors.surface,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.LockClock,
                    contentDescription = null,
                    tint = CarefluxTheme.colors.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "DRAFT STATE: Composing a message does not approve or send it. Explicit clinical review and pharmacist sign-off are required prior to external dispatch.",
                    style = CarefluxTheme.typography.metadata,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Channel & Category Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Channel:",
                style = CarefluxTheme.typography.metadata,
                fontWeight = FontWeight.Medium
            )
            FilterChip(
                selected = selectedChannel == "SMS",
                onClick = { if (smsConsent) selectedChannel = "SMS" },
                enabled = smsConsent,
                label = { Text(if (smsConsent) "SMS (Standard)" else "SMS · consent required") },
                leadingIcon = { Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("channel_sms_chip")
            )
            FilterChip(
                selected = selectedChannel == "WhatsApp",
                onClick = { if (whatsappConsent) selectedChannel = "WhatsApp" },
                enabled = whatsappConsent,
                label = { Text(if (whatsappConsent) "WhatsApp" else "WhatsApp · consent required") },
                leadingIcon = { Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("channel_whatsapp_chip")
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (!channelAllowed) {
            Surface(
                color = CarefluxTheme.colors.surface,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Policy, contentDescription = null, tint = CarefluxTheme.colors.onSurfaceVariant)
                    Text("This channel is unavailable until the customer has recorded consent for it. Select an available channel before submitting.", style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        engagementContext?.let { context ->
            CarefluxCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("RECOMMENDED ENGAGEMENT", style = CarefluxTheme.typography.taskStatus, color = CarefluxTheme.colors.primary, fontWeight = FontWeight.Medium)
                    Text(context.recommendedAction, style = CarefluxTheme.typography.bodySecondary, color = CarefluxTheme.colors.onSurface)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        Text(
            text = if (engagementContext != null) "Recommended templates" else "Clinical template presets",
            style = CarefluxTheme.typography.bodySecondary,
            fontWeight = FontWeight.Medium,
            color = CarefluxTheme.colors.onSurface
        )
        Spacer(modifier = Modifier.height(4.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            items(ClinicalTemplatePreset.PRESETS) { preset ->
                val available = (preset.channelRecommended == "SMS" && smsConsent) || (preset.channelRecommended == "WhatsApp" && whatsappConsent)
                SuggestionChip(
                    onClick = {
                        if (!available) return@SuggestionChip
                        messageText = preset.templateText
                            .replace("{NAME}", draft.customerName.ifBlank { "Patient" })
                            .replace("{MED}", "your medication")
                            .replace("{BRANCH}", draft.branchId.ifBlank { "Careflux" })
                        selectedCategory = preset.category
                        selectedChannel = preset.channelRecommended
                    },
                    enabled = available,
                    label = { Text(preset.title, fontSize = 12.sp) }
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Message Body Editor
        OutlinedTextField(
            value = messageText,
            onValueChange = { messageText = it },
            label = { Text("Message Body (Patient Facing)") },
            placeholder = { Text("Type professional clinical communication...") },
            minLines = 4,
            maxLines = 8,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp, max = 220.dp)
                .testTag("comm_message_body_input"),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = CarefluxTheme.colors.onSurface,
                unfocusedTextColor = CarefluxTheme.colors.onSurface,
                cursorColor = CarefluxTheme.colors.primary,
                focusedLabelColor = CarefluxTheme.colors.primary,
                unfocusedLabelColor = CarefluxTheme.colors.onSurfaceVariant,
                focusedBorderColor = CarefluxTheme.colors.primary,
                unfocusedBorderColor = CarefluxTheme.colors.outlineVariant
            )
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Message length indicator. Provider pricing is intentionally not exposed in the clinical composition workflow.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$charCount chars",
                style = CarefluxTheme.typography.metadata,
                color = CarefluxTheme.colors.onSurfaceVariant
            )
            Text(
                text = "$smsSegments segment${if (smsSegments == 1) "" else "s"}",
                style = CarefluxTheme.typography.metadata,
                color = CarefluxTheme.colors.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Actions: Save Draft vs Submit for Clinical Approval
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CarefluxSecondaryButton(
                text = "Save draft",
                onClick = {
                    val updated = draft.copy(
                        messageContent = messageText,
                        channel = selectedChannel,
                        messageType = selectedCategory,
                        status = CommunicationStatus.DRAFT
                    )
                    viewModel.saveCommunicationDraft(updated)
                    onSavedAsDraft()
                },
                icon = Icons.Default.Save,
                modifier = Modifier.weight(1f),
                testTag = "save_as_draft_btn"
            )

            CarefluxButton(
                text = "Submit for Approval",
                enabled = messageText.isNotBlank() && channelAllowed,
                onClick = {
                    val updated = draft.copy(
                        messageContent = messageText,
                        channel = selectedChannel,
                        messageType = selectedCategory,
                    )
                    viewModel.saveCommunicationDraft(updated)
                    viewModel.submitDraftForApproval(draft.id) { success, msg ->
                        if (success) {
                            onSubmitForApproval()
                        }
                    }
                },
                icon = Icons.Default.AssignmentTurnedIn,
                modifier = Modifier
                    .weight(1.5f)
                    .testTag("submit_for_approval_btn")
            )
        }
    }
}

/**
 * Stage 4: APPROVE
 * Explicit Pharmacist Clinical Sign-off
 */
@Composable
fun ApproveMessageView(
    draft: CommunicationDraftItem?,
    canReviewApprovals: Boolean,
    pharmacistName: String,
    viewModel: PharmacyViewModel,
    snackbarHostState: SnackbarHostState,
    onReturnToCompose: () -> Unit,
    onReturnToTasks: () -> Unit
) {
    if (draft == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No draft available for approval.")
        }
        return
    }

    if (!canReviewApprovals) {
        val approvalReadOnlyTitle = if (draft.status == CommunicationStatus.AWAITING_APPROVAL) {
            "Waiting for pharmacist approval"
        } else {
            "Pharmacist review required"
        }
        val approvalReadOnlyMessage = when (draft.status) {
            CommunicationStatus.AWAITING_APPROVAL -> "You can review this message, but only a pharmacist can approve it. Sending remains blocked until approval is recorded."
            CommunicationStatus.APPROVED -> "This message is marked approved but has no recorded approval reference. Ask a pharmacist to review it before sending."
            else -> "Only a pharmacist can complete clinical approval for this message."
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = approvalReadOnlyTitle,
                style = CarefluxTheme.typography.sectionTitle,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = approvalReadOnlyMessage,
                style = CarefluxTheme.typography.bodySecondary,
                color = CarefluxTheme.colors.onSurfaceVariant
            )
            CarefluxCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Message preview", style = CarefluxTheme.typography.metadata, fontWeight = FontWeight.Medium)
                        StatusSemanticBadge(status = draft.status)
                    }
                    Text("To: ${draft.customerName.ifBlank { "Patient" }}", style = CarefluxTheme.typography.bodySecondary)
                    Text("${draft.channel} • ${draft.phoneNumber}", style = CarefluxTheme.typography.metadata, color = CarefluxTheme.colors.onSurfaceVariant)
                    Text(draft.messageContent, style = CarefluxTheme.typography.bodySecondary, color = CarefluxTheme.colors.onSurface)
                }
            }
            CarefluxSecondaryButton(
                text = "Back to Tasks",
                onClick = onReturnToTasks,
                modifier = Modifier.fillMaxWidth()
            )
        }
        return
    }

    var signOffConfirmed by remember { mutableStateOf(false) }
    var approvalNotes by remember { mutableStateOf("") }
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = "Clinical Verification & Approval",
            style = CarefluxTheme.typography.sectionTitle,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = "Review the exact outbound message, confirm your clinical sign-off, then approve it for dispatch.",
            style = CarefluxTheme.typography.bodySecondary,
            color = CarefluxTheme.colors.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(10.dp))

        CarefluxCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "OUTBOUND PREVIEW",
                        style = CarefluxTheme.typography.metadata,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.primary
                    )
                    AssistChip(onClick = {}, label = { Text(draft.status.displayName, fontSize = 11.sp) })
                }
                Text(
                    text = "To: ${draft.customerName.ifBlank { "Patient" }}",
                    style = CarefluxTheme.typography.bodySecondary,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "${draft.channel} • ${draft.phoneNumber}",
                    style = CarefluxTheme.typography.metadata,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                Surface(
                    color = CarefluxTheme.colors.surface,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = draft.messageContent,
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurface,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        CarefluxCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "PHARMACIST CLINICAL SIGN-OFF",
                    style = CarefluxTheme.typography.metadata,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.primary
                )
                Surface(
                    color = CarefluxTheme.colors.surface,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "Reviewing clinician",
                            style = CarefluxTheme.typography.metadata,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                        Text(
                            text = pharmacistName.ifBlank { "Staff Pharmacist" },
                            style = CarefluxTheme.typography.bodySecondary,
                            color = CarefluxTheme.colors.onSurface,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Checkbox(
                        checked = signOffConfirmed,
                        onCheckedChange = { signOffConfirmed = it },
                        modifier = Modifier.testTag("clinical_signoff_checkbox")
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "I clinically verify that this message is appropriate, medically justified, and respects patient privacy protocols.",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurface
                    )
                }

                OutlinedTextField(
                    value = approvalNotes,
                    onValueChange = { approvalNotes = it },
                    label = { Text("Clinical approval notes (optional)") },
                    placeholder = { Text("Add a concise clinical rationale if needed") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("approval_notes_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = CarefluxTheme.colors.onSurface,
                        unfocusedTextColor = CarefluxTheme.colors.onSurface,
                        cursorColor = CarefluxTheme.colors.primary,
                        focusedLabelColor = CarefluxTheme.colors.primary,
                        unfocusedLabelColor = CarefluxTheme.colors.onSurfaceVariant
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CarefluxSecondaryButton(
                text = "Edit content",
                onClick = onReturnToCompose,
                modifier = Modifier.weight(1f)
            )
            CarefluxButton(
                text = "Approve for dispatch",
                onClick = {
                    viewModel.approveCommunication(draft.id, approvalNotes) { success, msg ->
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(msg)
                        }
                    }
                },
                enabled = signOffConfirmed,
                icon = Icons.Default.CheckCircle,
                modifier = Modifier.weight(1.5f),
                testTag = "approve_communication_btn"
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

/**
 * Stage 5: SEND
 * Explicit External Dispatch Action Required.
 * Differentiates Online live dispatch from Offline outbox queuing.
 */
@Composable
fun SendDispatchView(
    draft: CommunicationDraftItem?,
    isOnline: Boolean,
    viewModel: PharmacyViewModel,
    snackbarHostState: SnackbarHostState,
    onBackToApproval: () -> Unit
) {
    if (draft == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No approved draft ready for dispatch.")
        }
        return
    }

    var isDispatching by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            text = "Step 5 of 6: Send message",
            style = CarefluxTheme.typography.sectionTitle,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = "Check the recipient and message before sending. Required approval must be complete first.",
            style = CarefluxTheme.typography.bodySecondary,
            color = CarefluxTheme.colors.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(14.dp))

        val isAuthoritativelyApproved = draft.status == CommunicationStatus.APPROVED && !draft.approvalId.isNullOrBlank()

        if (!isAuthoritativelyApproved) {
            Surface(
                color = CarefluxTheme.colors.errorContainer,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.error,
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        Text(
                            text = "Clinical Approval Required",
                            style = CarefluxTheme.typography.sectionTitle,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.error
                        )
                        Text(
                            text = "This message has not yet received clinical sign-off. Return to the Approval step to obtain clinical approval before dispatching.",
                            style = CarefluxTheme.typography.bodySecondary,
                            color = CarefluxTheme.colors.onSurface
                        )
                    }
                }
            }
        } else {
            // Approval Confirmation Badge
            Surface(
                color = CarefluxTheme.colors.primary.copy(alpha = 0.10f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Default.Verified,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        Text(
                            text = "Status: APPROVED by ${draft.approvedByName ?: "Staff Pharmacist"}",
                            style = CarefluxTheme.typography.sectionTitle,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.primary
                        )
                        draft.approvalId?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                text = "Approval ID: $it",
                                style = CarefluxTheme.typography.metadata,
                                fontFamily = FontFamily.Monospace,
                                color = CarefluxTheme.colors.primary
                            )
                        }
                        draft.approvalNotes?.let {
                            Text(
                                text = "Clinical note: $it",
                                style = CarefluxTheme.typography.bodySecondary,
                                color = CarefluxTheme.colors.primary
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Connectivity Gate Notice
        CarefluxCard(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        if (isOnline) Icons.Default.CloudQueue else Icons.Default.CloudOff,
                        contentDescription = null,
                        tint = if (isOnline) CarefluxTheme.colors.primary else CarefluxTheme.colors.secondary
                    )
                    Text(
                        text = if (isOnline) "Network Status: Online (Live Carrier Dispatch)" else "Network Status: Offline (Durable Outbox Mode)",
                        style = CarefluxTheme.typography.sectionTitle,
                        fontWeight = FontWeight.Medium,
                        color = if (isOnline) CarefluxTheme.colors.primary else CarefluxTheme.colors.secondary
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = if (isOnline) {
                        "Clicking dispatch will transmit this message immediately through the Careflux Multi-Channel Gateway (${draft.channel}). Delivery is verified separately after carrier acknowledgment; dispatch does not claim confirmed delivery."
                    } else {
                        "Device is currently offline. Clicking queue will durably store the message in Room and the local Outbox. The system will NEVER claim this message was sent until network transmission completes."
                    },
                    style = CarefluxTheme.typography.bodySecondary,
                    color = if (isOnline) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurface
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Dispatch Summary Card
        CarefluxCard(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = "DISPATCH MANIFEST",
                    style = CarefluxTheme.typography.metadata,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = "Recipient: ${draft.customerName} (${draft.phoneNumber})", style = CarefluxTheme.typography.bodySecondary)
                Text(text = "Channel: ${draft.channel}", style = CarefluxTheme.typography.bodySecondary)
                Text(text = "Message Type: ${draft.messageType}", style = CarefluxTheme.typography.bodySecondary)
                Text(text = "Cost Estimate: ${draft.costEstimate}", style = CarefluxTheme.typography.bodySecondary)
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = CarefluxTheme.colors.surface,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = draft.messageContent,
                        style = CarefluxTheme.typography.bodySecondary,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        // Big Explicit Dispatch Action Button
        CarefluxButton(
            text = if (isDispatching) "Transmitting via gateway..." else if (isOnline) "Dispatch live message via " + draft.channel else "Queue in outbox for dispatch (offline)",
            onClick = {
                isDispatching = true
                viewModel.dispatchCommunication(draft.id) { success, message ->
                    isDispatching = false
                    coroutineScope.launch { snackbarHostState.showSnackbar(message) }
                }
            },
            enabled = !isDispatching && isAuthoritativelyApproved,
            isLoading = isDispatching,
            icon = if (isDispatching) null else if (isOnline) Icons.Default.Send else Icons.Default.MoveToInbox,
            modifier = Modifier.fillMaxWidth().height(54.dp).testTag("explicit_dispatch_btn")
        )
        Spacer(modifier = Modifier.height(8.dp))

        CarefluxGhostButton(text = "Back to approval review", onClick = onBackToApproval, modifier = Modifier.fillMaxWidth())
    }
}

/**
 * Stage 6: VERIFY
 * Real-time Delivery Verification and Outbox Status
 */
@Composable
fun VerifyDeliveryView(
    draft: CommunicationDraftItem?,
    viewModel: PharmacyViewModel,
    onViewAudit: () -> Unit,
    onNewMessage: () -> Unit
) {
    if (draft == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Select a message to check its status.")
        }
        return
    }

    var reconciliationMsg by remember { mutableStateOf<String?>(null) }
    var isCheckingDelivery by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Step 6 of 6: Check delivery",
            style = CarefluxTheme.typography.sectionTitle,
            fontWeight = FontWeight.Medium
        )

        Spacer(modifier = Modifier.height(20.dp))

        when (draft.status) {
            CommunicationStatus.SENT, CommunicationStatus.DELIVERED -> {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = CarefluxTheme.colors.primary,
                    modifier = Modifier.size(64.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = if (draft.status == CommunicationStatus.DELIVERED) "Delivered to patient’s device" else "Sent — awaiting delivery confirmation",
                    style = CarefluxTheme.typography.sectionTitle,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.primary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Delivery reference: ${draft.providerMessageId ?: "CONFIRMED"}",
                    style = CarefluxTheme.typography.bodySecondary,
                    fontFamily = FontFamily.Monospace,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }
            CommunicationStatus.OFFLINE_PENDING -> {
                Icon(
                    Icons.Default.HourglassBottom,
                    contentDescription = null,
                    tint = CarefluxTheme.colors.secondary,
                    modifier = Modifier.size(64.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Waiting to sync",
                    style = CarefluxTheme.typography.sectionTitle,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurface
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Saved on this device. It has not been sent yet.",
                    style = CarefluxTheme.typography.bodySecondary,
                    textAlign = TextAlign.Center,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            CommunicationStatus.FAILED -> {
                Icon(
                    Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = CarefluxTheme.colors.error,
                    modifier = Modifier.size(64.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Message could not be sent",
                    style = CarefluxTheme.typography.sectionTitle,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.error
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = draft.errorMessage ?: "Network or gateway failure",
                    style = CarefluxTheme.typography.bodySecondary,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            else -> {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(12.dp))
                Text("Message status: ${draft.status.displayName}")
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Action Buttons: Reconcile delivery status, view audit, new message
        if (draft.status == CommunicationStatus.SENT) {
            CarefluxSecondaryButton(
                text = "Refresh delivery status",
                onClick = {
                    draft.outboundSmsLogId?.let { logId ->
                        isCheckingDelivery = true
                        viewModel.reconcileMessageDeliveryStatus(logId) { resultMsg ->
                            isCheckingDelivery = false
                            reconciliationMsg = resultMsg
                        }
                    }
                },
                enabled = !isCheckingDelivery,
                icon = if (!isCheckingDelivery) Icons.Default.Sync else null,
                modifier = Modifier.fillMaxWidth(),
                testTag = "verify_delivery_btn"
            )
        }

        reconciliationMsg?.let { msg ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = msg,
                style = CarefluxTheme.typography.bodySecondary,
                color = CarefluxTheme.colors.primary
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CarefluxButton(
                text = "Message history",
                onClick = onViewAudit,
                icon = Icons.Default.ListAlt,
                modifier = Modifier
                    .weight(1f)
                    .testTag("view_in_audit_btn")
            )

            CarefluxButton(
                text = "New message",
                onClick = onNewMessage,
                icon = Icons.Default.Add,
                modifier = Modifier
                    .weight(1f)
                    .testTag("new_communication_btn")
            )
        }
    }
}

/**
 * Tab 2: Approvals & Queue Hub
 * Manages drafts, items awaiting clinical approval, approved items ready for send, and queued/offline items.
 */
@Composable
fun ApprovalAndQueueHubView(
    viewModel: PharmacyViewModel,
    drafts: List<CommunicationDraftItem>,
    isOnline: Boolean,
    canReviewApprovals: Boolean,
    snackbarHostState: SnackbarHostState,
    onOpenDraftInWorkflow: (CommunicationDraftItem, CommunicationLifecycleStep) -> Unit,
    onViewDraftDetails: (CommunicationDraftItem) -> Unit
) {
    var selectedQueueFilter by remember(canReviewApprovals) { mutableStateOf("ACTION_REQUIRED") }

    val filteredDrafts = remember(drafts, selectedQueueFilter, canReviewApprovals) {
        when (selectedQueueFilter) {
            "ACTION_REQUIRED" -> drafts.filter {
                it.status == CommunicationStatus.DRAFT ||
                    (canReviewApprovals && it.status == CommunicationStatus.AWAITING_APPROVAL) ||
                    it.status == CommunicationStatus.APPROVED ||
                    it.status == CommunicationStatus.FAILED
            }
            "AWAITING_APPROVAL" -> drafts.filter { it.status == CommunicationStatus.AWAITING_APPROVAL }
            "APPROVED" -> drafts.filter { it.status == CommunicationStatus.APPROVED }
            "OFFLINE_PENDING" -> drafts.filter { it.status == CommunicationStatus.OFFLINE_PENDING }
            "QUEUED" -> drafts.filter { it.status == CommunicationStatus.QUEUED }
            "DRAFT" -> drafts.filter { it.status == CommunicationStatus.DRAFT }
            "FAILED" -> drafts.filter { it.status == CommunicationStatus.FAILED }
            else -> drafts
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = "Start here for drafts, approvals and failed deliveries. Messages waiting to sync or send remain available in the filters.",
            style = CarefluxTheme.typography.metadata,
            color = CarefluxTheme.colors.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp)
        )

        // Quick Filters
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            item {
                FilterChip(
                    selected = selectedQueueFilter == "ACTION_REQUIRED",
                    onClick = { selectedQueueFilter = "ACTION_REQUIRED" },
                    label = {
                        Text("Needs attention (${drafts.count { it.status == CommunicationStatus.DRAFT || (canReviewApprovals && it.status == CommunicationStatus.AWAITING_APPROVAL) || it.status == CommunicationStatus.APPROVED || it.status == CommunicationStatus.FAILED }})")
                    }
                )
            }
            item {
                FilterChip(
                    selected = selectedQueueFilter == "ALL",
                    onClick = { selectedQueueFilter = "ALL" },
                    label = { Text("All tasks (${drafts.size})") }
                )
            }
            if (canReviewApprovals) item {
                FilterChip(
                    selected = selectedQueueFilter == "AWAITING_APPROVAL",
                    onClick = { selectedQueueFilter = "AWAITING_APPROVAL" },
                    label = {
                        Text("Needs approval (${drafts.count { it.status == CommunicationStatus.AWAITING_APPROVAL }})")
                    }
                )
            }
            item {
                FilterChip(
                    selected = selectedQueueFilter == "APPROVED",
                    onClick = { selectedQueueFilter = "APPROVED" },
                    label = {
                        Text("Ready to send (${drafts.count { it.status == CommunicationStatus.APPROVED }})")
                    }
                )
            }
            item {
                FilterChip(
                    selected = selectedQueueFilter == "OFFLINE_PENDING",
                    onClick = { selectedQueueFilter = "OFFLINE_PENDING" },
                    label = {
                        Text("Waiting to sync (${drafts.count { it.status == CommunicationStatus.OFFLINE_PENDING }})")
                    }
                )
            }
            item {
                FilterChip(
                    selected = selectedQueueFilter == "QUEUED",
                    onClick = { selectedQueueFilter = "QUEUED" },
                    label = {
                        Text("Queued to send (${drafts.count { it.status == CommunicationStatus.QUEUED }})")
                    }
                )
            }
            item {
                FilterChip(
                    selected = selectedQueueFilter == "FAILED",
                    onClick = { selectedQueueFilter = "FAILED" },
                    label = {
                        Text("Delivery issues (${drafts.count { it.status == CommunicationStatus.FAILED }})")
                    }
                )
            }
            item {
                FilterChip(
                    selected = selectedQueueFilter == "DRAFT",
                    onClick = { selectedQueueFilter = "DRAFT" },
                    label = {
                        Text("Drafts (${drafts.count { it.status == CommunicationStatus.DRAFT }})")
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (filteredDrafts.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.Inbox,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.outlineVariant,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Nothing to do here right now.",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(filteredDrafts, key = { it.id }) { draft ->
                    QueueItemCard(
                        draft = draft,
                        isOnline = isOnline,
                        canReviewApprovals = canReviewApprovals,
                        onOpen = { step -> onOpenDraftInWorkflow(draft, step) },
                        onViewDetails = { onViewDraftDetails(draft) },
                        onDelete = { viewModel.deleteCommunicationDraft(draft.id) }
                    )
                }
            }
        }
    }
}

@Composable
fun QueueItemCard(
    draft: CommunicationDraftItem,
    isOnline: Boolean,
    canReviewApprovals: Boolean,
    onOpen: (CommunicationLifecycleStep) -> Unit,
    onViewDetails: () -> Unit,
    onDelete: () -> Unit
) {
    val nextActionHint = when (draft.status) {
        CommunicationStatus.DRAFT -> "Continue editing or save for later."
        CommunicationStatus.AWAITING_APPROVAL -> "Waiting for pharmacist approval. It cannot be sent yet."
        CommunicationStatus.APPROVED -> "Approved. Sending still requires an explicit action."
        CommunicationStatus.OFFLINE_PENDING -> "Saved on this device. It has not been sent yet."
        CommunicationStatus.QUEUED -> "Queued for sending. Check the status if it remains pending."
        CommunicationStatus.SENDING -> "Sending is in progress."
        CommunicationStatus.SENT -> "Sent. Delivery confirmation may still be pending."
        CommunicationStatus.DELIVERED -> "Delivery confirmed."
        CommunicationStatus.FAILED -> "Review the error and choose the next step."
    }

    CarefluxCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("queue_card_${draft.id}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = draft.customerName.ifBlank { "Unregistered recipient" },
                        style = CarefluxTheme.typography.sectionTitle,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )
                    Text(
                        text = "${draft.channel} • ${draft.phoneNumber.ifBlank { "No phone" }}",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
                StatusSemanticBadge(status = draft.status)
            }

            Text(
                text = draft.messageContent.ifBlank { "No message content yet." },
                style = CarefluxTheme.typography.bodySecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                color = CarefluxTheme.colors.onSurface
            )

            Text(
                text = nextActionHint,
                style = CarefluxTheme.typography.metadata,
                color = CarefluxTheme.colors.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CarefluxSecondaryButton(
                    text = "Details",
                    onClick = onViewDetails,
                    modifier = Modifier.weight(1f)
                )
                when (draft.status) {
                    CommunicationStatus.DRAFT -> CarefluxButton(
                        text = "Continue draft",
                        onClick = { onOpen(CommunicationLifecycleStep.COMPOSE) },
                        modifier = Modifier.weight(1f)
                    )
                    CommunicationStatus.AWAITING_APPROVAL -> CarefluxButton(
                        text = if (canReviewApprovals) "Open review" else "View status",
                        onClick = {
                            onOpen(if (canReviewApprovals) CommunicationLifecycleStep.APPROVE else CommunicationLifecycleStep.VERIFY)
                        },
                        modifier = Modifier.weight(1.25f)
                    )
                    CommunicationStatus.APPROVED -> CarefluxButton(
                        text = when {
                            !draft.approvalId.isNullOrBlank() -> "Send message"
                            canReviewApprovals -> "Open review"
                            else -> "View status"
                        },
                        onClick = {
                            onOpen(
                                when {
                                    !draft.approvalId.isNullOrBlank() -> CommunicationLifecycleStep.SEND
                                    canReviewApprovals -> CommunicationLifecycleStep.APPROVE
                                    else -> CommunicationLifecycleStep.VERIFY
                                }
                            )
                        },
                        modifier = Modifier.weight(1.25f)
                    )
                    CommunicationStatus.OFFLINE_PENDING, CommunicationStatus.QUEUED -> CarefluxButton(
                        text = if (isOnline) "Check status" else "Check sync status",
                        onClick = { onOpen(CommunicationLifecycleStep.VERIFY) },
                        modifier = Modifier.weight(1f)
                    )
                    else -> CarefluxButton(
                        text = "View status",
                        onClick = { onOpen(CommunicationLifecycleStep.VERIFY) },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (draft.status == CommunicationStatus.DRAFT) {
                    CarefluxIconButton(
                        onClick = onDelete,
                        icon = Icons.Default.DeleteOutline,
                        contentDescription = "Delete draft",
                        tint = CarefluxTheme.colors.error,
                        testTag = "delete_draft_btn_${draft.id}"
                    )
                }
            }
        }
    }
}

/**
 * Tab 3: Communication Audit Trail View
 * Lists all historical communications stored in Room + Outbox.
 */
@Composable
fun CommunicationAuditTrailView(
    smsLogs: List<OutboundSmsLog>,
    drafts: List<CommunicationDraftItem>,
    viewModel: PharmacyViewModel,
    onInspectLog: (OutboundSmsLog) -> Unit,
    snackbarHostState: SnackbarHostState
) {
    var auditSearch by remember { mutableStateOf("") }
    var selectedStatusFilter by remember { mutableStateOf("ALL") }

    val filteredLogs = remember(smsLogs, auditSearch, selectedStatusFilter) {
        smsLogs.filter { log ->
            val matchesSearch = auditSearch.isBlank() ||
                log.recipientPhone.contains(auditSearch) ||
                log.messageContent.contains(auditSearch, ignoreCase = true) ||
                (log.providerMessageId ?: "").contains(auditSearch, ignoreCase = true)

            val matchesStatus = when (selectedStatusFilter) {
                "SENT" -> log.deliveryStatus.equals("sent", ignoreCase = true)
                "DELIVERED" -> log.deliveryStatus.equals("delivered", ignoreCase = true)
                "FAILED" -> log.deliveryStatus.equals("failed", ignoreCase = true)
                "BLOCKED" -> log.deliveryStatus.equals("blocked", ignoreCase = true)
                "QUEUED" -> log.deliveryStatus.equals("queued", ignoreCase = true)
                else -> true
            }
            matchesSearch && matchesStatus
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // Search
        OutlinedTextField(
            value = auditSearch,
            onValueChange = { auditSearch = it },
            placeholder = { Text("Search by phone number, message text, or delivery reference…") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("audit_search_input")
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Status Filter Chips
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            item { FilterChip(selected = selectedStatusFilter == "ALL", onClick = { selectedStatusFilter = "ALL" }, label = { Text("All (${smsLogs.size})") }) }
            item { FilterChip(selected = selectedStatusFilter == "SENT", onClick = { selectedStatusFilter = "SENT" }, label = { Text("Sent") }) }
            item { FilterChip(selected = selectedStatusFilter == "DELIVERED", onClick = { selectedStatusFilter = "DELIVERED" }, label = { Text("Delivered") }) }
            item { FilterChip(selected = selectedStatusFilter == "FAILED", onClick = { selectedStatusFilter = "FAILED" }, label = { Text("Failed") }) }
            item { FilterChip(selected = selectedStatusFilter == "BLOCKED", onClick = { selectedStatusFilter = "BLOCKED" }, label = { Text("Blocked") }) }
            item { FilterChip(selected = selectedStatusFilter == "QUEUED", onClick = { selectedStatusFilter = "QUEUED" }, label = { Text("Queued to send") }) }
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (filteredLogs.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.HistoryEdu,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.outlineVariant,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "No message history yet.",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(filteredLogs, key = { it.id }) { log ->
                    AuditLogItemCard(
                        log = log,
                        onInspect = { onInspectLog(log) },
                        onRetry = {
                            viewModel.retryCommunicationDispatch(log.id) { success, msg ->
                                // Handled via callback
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun AuditLogItemCard(
    log: OutboundSmsLog,
    onInspect: () -> Unit,
    onRetry: () -> Unit
) {
    val dateStr = remember(log.timestamp) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(log.timestamp))
    }

    CarefluxCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("audit_item_${log.id}")
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        if (log.channel.equals("WhatsApp", ignoreCase = true)) Icons.Default.Chat else Icons.Default.Sms,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = log.recipientPhone,
                        style = CarefluxTheme.typography.bodySecondary,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Monospace
                    )
                }

                StatusStringBadge(status = log.deliveryStatus)
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = log.messageContent,
                style = CarefluxTheme.typography.bodySecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$dateStr • ${log.messageType}",
                    style = CarefluxTheme.typography.metadata,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val isRetryable = log.deliveryStatus.equals("TRANSIENT_FAILED", ignoreCase = true) || log.deliveryStatus.equals("QUEUED", ignoreCase = true)
                    if (isRetryable) {
                        CarefluxGhostButton(text = "Retry", onClick = onRetry, testTag = "retry_delivery_btn")
                    }

                    CarefluxGhostButton(text = "Details", onClick = onInspect)
                }
            }
        }
    }
}

/**
 * Semantic Badge for all 8 distinct communication states
 */
@Composable
fun StatusSemanticBadge(status: CommunicationStatus) {
    val label = when (status) {
        CommunicationStatus.AWAITING_APPROVAL -> "Needs approval"
        CommunicationStatus.APPROVED -> "Ready to send"
        CommunicationStatus.OFFLINE_PENDING -> "Waiting to sync"
        CommunicationStatus.QUEUED -> "Queued to send"
        CommunicationStatus.FAILED -> "Failed — needs attention"
        else -> status.displayName
    }
    val color = when (status) {
        CommunicationStatus.FAILED -> CarefluxTheme.colors.error
        CommunicationStatus.SENT, CommunicationStatus.DELIVERED -> CarefluxTheme.colors.primary
        CommunicationStatus.AWAITING_APPROVAL, CommunicationStatus.OFFLINE_PENDING, CommunicationStatus.QUEUED, CommunicationStatus.SENDING -> CarefluxTheme.colors.secondary
        else -> CarefluxTheme.colors.onSurfaceVariant
    }
    Surface(
        color = CarefluxTheme.colors.surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(Modifier.size(7.dp).background(color, CircleShape))
            Text(label, color = color, style = CarefluxTheme.typography.metadata, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun StatusStringBadge(status: String) {
    val normalized = status.lowercase()
    val label = when {
        normalized == "transient_failed" -> "Temporary failure"
        normalized == "queued" -> "Queued to send"
        normalized == "offline_pending" || normalized.contains("sync pending") -> "Waiting to sync"
        normalized == "blocked" -> "Blocked"
        normalized == "failed" -> "Failed"
        normalized == "sent" -> "Sent"
        normalized == "delivered" -> "Delivered"
        normalized == "sending" -> "Sending"
        else -> status.replace("_", " ").lowercase().replaceFirstChar { it.uppercase() }
    }
    val color = when {
        normalized.contains("failed") || normalized.contains("blocked") -> CarefluxTheme.colors.error
        normalized.contains("delivered") || normalized.contains("sent") -> CarefluxTheme.colors.primary
        normalized.contains("queued") -> CarefluxTheme.colors.secondary
        else -> CarefluxTheme.colors.onSurfaceVariant
    }
    Surface(
        color = CarefluxTheme.colors.surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(Modifier.size(7.dp).background(color, CircleShape))
            Text(label, color = color, style = CarefluxTheme.typography.metadata, fontWeight = FontWeight.Medium)
        }
    }
}

/**
 * Inspection Dialog for Audit Log Record
 */
@Composable
fun AuditDetailDialog(
    log: OutboundSmsLog,
    onDismiss: () -> Unit,
    onReconcile: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Message details",
                fontWeight = FontWeight.Medium
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(text = "Global Message ID: ${log.globalId}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(text = "Client Transaction ID: ${log.clientTransactionId}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(text = "Provider message ID: ${log.providerMessageId ?: "None"}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(text = "Recipient: ${log.recipientPhone}")
                Text(text = "Channel: ${log.channel}")
                Text(text = "Delivery Status: ${log.deliveryStatus}", fontWeight = FontWeight.Medium)
                Text(text = "Originating User: ${log.originatingUserUid}")
                Text(text = "Branch: ${log.branchId}")
                Text(text = "Cost Estimate: ${log.costEstimate}")
                log.errorMessage?.let {
                    Text(text = "Error: $it", color = CarefluxTheme.colors.error)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(text = "Message Content:", fontWeight = FontWeight.Medium)
                Surface(
                    color = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = log.messageContent,
                        style = CarefluxTheme.typography.bodySecondary,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
        },
        confirmButton = { CarefluxButton(text = "Close", onClick = onDismiss) },
        dismissButton = {
            if (log.deliveryStatus.equals("sent", ignoreCase = true)) {
                CarefluxButton(text = "Refresh delivery status", onClick = { onReconcile(); onDismiss() })
            }
        }
    )
}

/**
 * Inspection Dialog for Draft / Queue Item
 */
@Composable
fun DraftDetailDialog(
    draft: CommunicationDraftItem,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Message details",
                fontWeight = FontWeight.Medium
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(text = "Draft ID: ${draft.id}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(text = "Client Tx ID: ${draft.clientTransactionId}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(text = "Global ID: ${draft.globalId}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(text = "Recipient: ${draft.customerName} (${draft.phoneNumber})")
                Text(text = "Channel: ${draft.channel}")
                Text(text = "Status: ${draft.status.displayName}", fontWeight = FontWeight.Medium)
                Text(text = "Approved By: ${draft.approvedByName ?: "Not Yet Approved"}")
                draft.approvalNotes?.let {
                    Text(text = "Approval Notes: $it")
                }
                Text(text = "Cost: ${draft.costEstimate}")
            }
        },
        confirmButton = {
            CarefluxButton(text = "Close", onClick = onDismiss)
        }
    )
}
