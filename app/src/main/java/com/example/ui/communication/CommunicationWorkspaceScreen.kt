package com.example.ui.communication

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import com.example.data.Customer
import com.example.data.CustomerAlert
import com.example.data.OutboundSmsLog
import com.example.data.communication.ClinicalTemplatePreset
import com.example.data.communication.CommunicationDraftItem
import com.example.data.communication.CommunicationLifecycleStep
import com.example.data.communication.CommunicationStatus
import com.example.ui.PharmacyViewModel
import com.example.ui.components.status.ConnectivityBanner
import com.example.ui.components.status.ConnectivityMode
import com.example.ui.components.status.ConnectivityState
import com.example.ui.components.status.resolveConnectivityMode
import com.example.ui.theme.CarefluxTheme
import com.example.util.TwilioMessagingManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommunicationWorkspaceScreen(
    viewModel: PharmacyViewModel,
    onNavigateBack: () -> Unit
) {
    val currentStep by viewModel.communicationWorkspaceStep.collectAsState()
    val activeDraft by viewModel.activeCommunicationDraft.collectAsState()
    val drafts by viewModel.communicationDrafts.collectAsState()
    val smsLogs by viewModel.smsLogs.collectAsState()
    val isOnline by viewModel.isOnline.collectAsState()
    val isMessagingEnabled by viewModel.isMessagingEnabled.collectAsState()
    val currentBranchName by viewModel.currentPharmacistBranchName.collectAsState()
    val pharmacistName by viewModel.currentPharmacistName.collectAsState()
    val customers by viewModel.customers.collectAsState()
    val alerts by viewModel.customerAlerts.collectAsState()
    val medications by viewModel.customerMedications.collectAsState()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val lastSyncedTime by viewModel.lastSyncedTime.collectAsStateWithLifecycle()
    val outboxRecords by viewModel.outboxRecords.collectAsStateWithLifecycle()

    val pendingCommOutboxCount = remember(outboxRecords) {
        outboxRecords.count { record ->
            (record.status == "PENDING" || record.status == "IN_PROGRESS") &&
            record.entityType == "OUTBOUND_MESSAGE"
        }
    }
    val failedCommOutboxCount = remember(outboxRecords) {
        outboxRecords.count { record ->
            record.status == "FAILED" &&
            record.entityType == "OUTBOUND_MESSAGE"
        }
    }

    val connectivityState = remember(isOnline, syncState, pendingCommOutboxCount, failedCommOutboxCount, lastSyncedTime) {
        ConnectivityState(
            mode = resolveConnectivityMode(
                isOnline = isOnline,
                isSyncing = syncState is PharmacyViewModel.SyncState.Syncing,
                hasSyncError = syncState is PharmacyViewModel.SyncState.Error,
                pendingCount = pendingCommOutboxCount,
                failedCount = failedCommOutboxCount
            ),
            pendingCount = pendingCommOutboxCount,
            failedCount = failedCommOutboxCount,
            lastSyncedTime = lastSyncedTime,
            errorMessage = if (syncState is PharmacyViewModel.SyncState.Error) (syncState as PharmacyViewModel.SyncState.Error).message else null
        )
    }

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
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier
                        .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                        .testTag("comm_workspace_back_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "COMMUNICATION",
                        style = CarefluxTheme.typography.taskStatus,
                        color = CarefluxTheme.colors.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Communication Workspace",
                        style = CarefluxTheme.typography.screenTitle,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onSurface
                    )
                    val displayBranch = currentBranchName?.takeIf { it.isNotBlank() && !it.startsWith("BRANCH_") } ?: "Careflux Pharmacy"
                    Text(
                        text = "${drafts.size} draft${if (drafts.size == 1) "" else "s"} • $displayBranch",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
                Button(
                    onClick = {
                        viewModel.startNewCommunication()
                        activeTabMode = 0
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.primary),
                    modifier = Modifier
                        .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                        .testTag("comm_workspace_new_message_btn"),
                    contentPadding = PaddingValues(horizontal = 14.dp)
                ) {
                    Icon(Icons.Default.AddComment, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("New Message", style = CarefluxTheme.typography.body.copy(fontWeight = FontWeight.Bold))
                }
            }

            // Contextual Truthful Sync / Connectivity Banner
            if (connectivityState.mode != ConnectivityMode.SYNCED) {
                ConnectivityBanner(
                    state = connectivityState,
                    onRetryClick = { viewModel.triggerImmediateSync() },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    testTag = "communication_connectivity_banner"
                )
            }

            // Mode Selector: Stepped Workflow, Approval Hub, Full Audit Log
            PrimaryTabRow(
                selectedTabIndex = activeTabMode,
                modifier = Modifier.fillMaxWidth()
            ) {
                Tab(
                    selected = activeTabMode == 0,
                    onClick = { activeTabMode = 0 },
                    text = { Text("Clinical Workflow") },
                    icon = { Icon(Icons.Default.Route, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("tab_workflow_engine")
                )
                Tab(
                    selected = activeTabMode == 1,
                    onClick = { activeTabMode = 1 },
                    text = {
                        val pendingCount = drafts.count {
                            it.status == CommunicationStatus.AWAITING_APPROVAL ||
                            it.status == CommunicationStatus.APPROVED ||
                            it.status == CommunicationStatus.OFFLINE_PENDING
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Queue & Approvals")
                            if (pendingCount > 0) {
                                Badge(containerColor = MaterialTheme.colorScheme.error) {
                                    Text(pendingCount.toString())
                                }
                            }
                        }
                    },
                    icon = { Icon(Icons.Default.RuleFolder, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("tab_approvals_queue")
                )
                Tab(
                    selected = activeTabMode == 2,
                    onClick = { activeTabMode = 2 },
                    text = { Text("Audit Trail") },
                    icon = { Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("tab_audit_trail")
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeTabMode) {
                0 -> {
                    // Stepped Lifecycle Workflow: IDENTIFY → REVIEW → COMPOSE → APPROVE → SEND → VERIFY
                    SteppedWorkflowView(
                        viewModel = viewModel,
                        currentStep = currentStep,
                        activeDraft = activeDraft,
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
                        drafts = drafts,
                        isOnline = isOnline,
                        snackbarHostState = snackbarHostState,
                        onOpenDraftInWorkflow = { draft, step ->
                            viewModel.setActiveCommunicationDraft(draft)
                            if (viewModel.canNavigateToStep(step)) {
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
                        drafts = drafts,
                        viewModel = viewModel,
                        onInspectLog = { log ->
                            selectedAuditItem = log
                        },
                        snackbarHostState = snackbarHostState
                    )
                }
            }

            }        }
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
            draft = draft,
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

    package com.example.ui.communication

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import com.example.data.Customer
import com.example.data.CustomerAlert
import com.example.data.OutboundSmsLog
import com.example.data.communication.ClinicalTemplatePreset
import com.example.data.communication.CommunicationDraftItem
import com.example.data.communication.CommunicationLifecycleStep
import com.example.data.communication.CommunicationStatus
import com.example.ui.PharmacyViewModel
import com.example.ui.components.status.ConnectivityBanner
import com.example.ui.components.status.ConnectivityMode
import com.example.ui.components.status.ConnectivityState
import com.example.ui.components.status.resolveConnectivityMode
import com.example.ui.theme.CarefluxTheme
import com.example.util.TwilioMessagingManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommunicationWorkspaceScreen(
    viewModel: PharmacyViewModel,
    onNavigateBack: () -> Unit
) {
    val currentStep by viewModel.communicationWorkspaceStep.collectAsState()
    val activeDraft by viewModel.activeCommunicationDraft.collectAsState()
    val drafts by viewModel.communicationDrafts.collectAsState()
    val smsLogs by viewModel.smsLogs.collectAsState()
    val isOnline by viewModel.isOnline.collectAsState()
    val isMessagingEnabled by viewModel.isMessagingEnabled.collectAsState()
    val currentBranchName by viewModel.currentPharmacistBranchName.collectAsState()
    val pharmacistName by viewModel.currentPharmacistName.collectAsState()
    val customers by viewModel.customers.collectAsState()
    val alerts by viewModel.customerAlerts.collectAsState()
    val medications by viewModel.customerMedications.collectAsState()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val lastSyncedTime by viewModel.lastSyncedTime.collectAsStateWithLifecycle()
    val outboxRecords by viewModel.outboxRecords.collectAsStateWithLifecycle()

    val pendingCommOutboxCount = remember(outboxRecords) {
        outboxRecords.count { record ->
            (record.status == "PENDING" || record.status == "IN_PROGRESS") &&
            record.entityType == "OUTBOUND_MESSAGE"
        }
    }
    val failedCommOutboxCount = remember(outboxRecords) {
        outboxRecords.count { record ->
            record.status == "FAILED" &&
            record.entityType == "OUTBOUND_MESSAGE"
        }
    }

    val connectivityState = remember(isOnline, syncState, pendingCommOutboxCount, failedCommOutboxCount, lastSyncedTime) {
        ConnectivityState(
            mode = resolveConnectivityMode(
                isOnline = isOnline,
                isSyncing = syncState is PharmacyViewModel.SyncState.Syncing,
                hasSyncError = syncState is PharmacyViewModel.SyncState.Error,
                pendingCount = pendingCommOutboxCount,
                failedCount = failedCommOutboxCount
            ),
            pendingCount = pendingCommOutboxCount,
            failedCount = failedCommOutboxCount,
            lastSyncedTime = lastSyncedTime,
            errorMessage = if (syncState is PharmacyViewModel.SyncState.Error) (syncState as PharmacyViewModel.SyncState.Error).message else null
        )
    }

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
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier
                        .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                        .testTag("comm_workspace_back_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "COMMUNICATION",
                        style = CarefluxTheme.typography.taskStatus,
                        color = CarefluxTheme.colors.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Communication Workspace",
                        style = CarefluxTheme.typography.screenTitle,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onSurface
                    )
                    val displayBranch = currentBranchName?.takeIf { it.isNotBlank() && !it.startsWith("BRANCH_") } ?: "Careflux Pharmacy"
                    Text(
                        text = "${drafts.size} draft${if (drafts.size == 1) "" else "s"} • $displayBranch",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
                Button(
                    onClick = {
                        viewModel.startNewCommunication()
                        activeTabMode = 0
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.primary),
                    modifier = Modifier
                        .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                        .testTag("comm_workspace_new_message_btn"),
                    contentPadding = PaddingValues(horizontal = 14.dp)
                ) {
                    Icon(Icons.Default.AddComment, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("New Message", style = CarefluxTheme.typography.body.copy(fontWeight = FontWeight.Bold))
                }
            }

            // Contextual Truthful Sync / Connectivity Banner
            if (connectivityState.mode != ConnectivityMode.SYNCED) {
                ConnectivityBanner(
                    state = connectivityState,
                    onRetryClick = { viewModel.triggerImmediateSync() },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    testTag = "communication_connectivity_banner"
                )
            }

            // Mode Selector: Stepped Workflow, Approval Hub, Full Audit Log
            PrimaryTabRow(
                selectedTabIndex = activeTabMode,
                modifier = Modifier.fillMaxWidth()
            ) {
                Tab(
                    selected = activeTabMode == 0,
                    onClick = { activeTabMode = 0 },
                    text = { Text("Clinical Workflow") },
                    icon = { Icon(Icons.Default.Route, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("tab_workflow_engine")
                )
                Tab(
                    selected = activeTabMode == 1,
                    onClick = { activeTabMode = 1 },
                    text = {
                        val pendingCount = drafts.count {
                            it.status == CommunicationStatus.AWAITING_APPROVAL ||
                            it.status == CommunicationStatus.APPROVED ||
                            it.status == CommunicationStatus.OFFLINE_PENDING
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Queue & Approvals")
                            if (pendingCount > 0) {
                                Badge(containerColor = MaterialTheme.colorScheme.error) {
                                    Text(pendingCount.toString())
                                }
                            }
                        }
                    },
                    icon = { Icon(Icons.Default.RuleFolder, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("tab_approvals_queue")
                )
                Tab(
                    selected = activeTabMode == 2,
                    onClick = { activeTabMode = 2 },
                    text = { Text("Audit Trail") },
                    icon = { Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("tab_audit_trail")
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeTabMode) {
                0 -> {
                    // Stepped Lifecycle Workflow: IDENTIFY → REVIEW → COMPOSE → APPROVE → SEND → VERIFY
                    SteppedWorkflowView(
                        viewModel = viewModel,
                        currentStep = currentStep,
                        activeDraft = activeDraft,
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
                        drafts = drafts,
                        isOnline = isOnline,
                        snackbarHostState = snackbarHostState,
                        onOpenDraftInWorkflow = { draft, step ->
                            viewModel.setActiveCommunicationDraft(draft)
                            if (viewModel.canNavigateToStep(step)) {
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
                        drafts = drafts,
                        viewModel = viewModel,
                        onInspectLog = { log ->
                            selectedAuditItem = log
                        },
                        snackbarHostState = snackbarHostState
                    )
                }
            }

            }        }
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
            draft = draft,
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
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "WORKFLOW",
                    style = CarefluxTheme.typography.taskStatus,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${currentStep.stepNumber} of 6 • ${currentStep.title}",
                    style = CarefluxTheme.typography.bodySecondary,
                    fontWeight = FontWeight.Bold,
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
            onStepClicked = { step ->
                if (!viewModel.canNavigateToStep(step)) {
                    val warning = viewModel.getStepPrerequisiteWarning(step) ?: "Prerequisites not met for ${step.title} step."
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
                        pharmacistName = pharmacistName,
                        viewModel = viewModel,
                        snackbarHostState = snackbarHostState,
                        onReturnToCompose = {
                            viewModel.setCommunicationWorkspaceStep(CommunicationLifecycleStep.COMPOSE)
                        }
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
 * Step Indicator Bar
 */
@Composable
fun LifecycleStepIndicator(
    currentStep: CommunicationLifecycleStep,
    viewModel: PharmacyViewModel,
    onStepClicked: (CommunicationLifecycleStep) -> Unit
) {
    val steps = CommunicationLifecycleStep.values().filter { it != CommunicationLifecycleStep.AUDIT }

    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(steps) { step ->
            val isCurrent = step == currentStep
            val isCompleted = step.stepNumber < currentStep.stepNumber
            val isAllowed = viewModel.canNavigateToStep(step)

            FilterChip(
                selected = isCurrent,
                onClick = { onStepClicked(step) },
                label = {
                    Text(
                        text = "${step.stepNumber}. ${step.title}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                        color = if (!isAllowed && !isCurrent) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f) else Color.Unspecified
                    )
                },
                leadingIcon = {
                    if (isCompleted) {
                        Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = Color(0xFF10B981),
                            modifier = Modifier.size(16.dp)
                        )
                    } else if (isCurrent) {
                        Icon(
                            Icons.Default.RadioButtonChecked,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    } else if (!isAllowed) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = "Step locked: prerequisites not met",
                            tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(
                            Icons.Default.RadioButtonUnchecked,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer
                ),
                modifier = Modifier
                    .testTag("step_chip_${step.name.lowercase()}")
                    .semantics {
                        role = Role.Tab
                        stateDescription = when {
                            isCurrent -> "Current step"
                            isCompleted -> "Completed step"
                            !isAllowed -> "Locked step"
                            else -> "Available step"
                        }
                    }
            )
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
            .padding(16.dp)
    ) {
        // Clinical Scope Callout
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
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
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = "Step 1 of 6: Identify Target Patient. Selecting or searching a patient never transmits external messages or shares data over the network.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Search Bar
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search by patient name, phone (+234), or condition...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotBlank()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Clear, contentDescription = "Clear")
                    }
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
                label = { Text("All Patients (${customers.size})") }
            )
            FilterChip(
                selected = selectedFilter == "ALERTS",
                onClick = { selectedFilter = "ALERTS" },
                label = { Text("Has Clinical Alert (${alerts.size})") }
            )
            FilterChip(
                selected = selectedFilter == "SMS_OPTED",
                onClick = { selectedFilter = "SMS_OPTED" },
                label = { Text("SMS Opt-In") }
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
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "No matching patients found in branch registry.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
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
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("patient_card_${customer.id}")
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = customer.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = customer.phoneNumber.ifBlank { "No phone recorded" },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (customer.consentSmsRefills) {
                    AssistChip(
                        onClick = {},
                        label = { Text("SMS Opt-In", fontSize = 11.sp) },
                        leadingIcon = {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(12.dp))
                        },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = Color(0xFFD1FAE5),
                            labelColor = Color(0xFF065F46)
                        )
                    )
                } else {
                    AssistChip(
                        onClick = {},
                        label = { Text("No SMS Opt-In", fontSize = 11.sp) },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
            }

            if (associatedAlert != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = Color(0xFFFEF3C7),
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
                            tint = Color(0xFFB45309),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${associatedAlert.alertType}: ${associatedAlert.medicationName}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF92400E)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Button(
                onClick = onSelect,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("select_patient_btn_${customer.id}")
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Select for Clinical Review")
            }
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
        if (draft.customerId != null) {
            medications.filter { it.customerId == draft.customerId }
        } else {
            emptyList()
        }
    }

    // Fatigue guard checks
    val isQuietHours = remember { TwilioMessagingManager.isQuietHours() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            text = "Step 2 of 6: Clinical & Safety Review",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Verify patient context, medication history, and communication frequency safeguard rules.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(14.dp))

        // Recipient Summary Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "TARGET RECIPIENT",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    TextButton(onClick = onChangeRecipient) {
                        Text("Change Patient")
                    }
                }
                Text(
                    text = draft.customerName.ifBlank { "Unregistered Recipient" },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = draft.phoneNumber,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Originating Branch: ${draft.branchId.ifBlank { "Branch Default" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Communication Guardrails & Fatigue Shield Card
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (isQuietHours) Color(0xFFFEF3C7) else Color(0xFFEFF6FF)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        if (isQuietHours) Icons.Default.Bedtime else Icons.Default.Shield,
                        contentDescription = null,
                        tint = if (isQuietHours) Color(0xFFB45309) else Color(0xFF1D4ED8)
                    )
                    Text(
                        text = "Anti-Fatigue & Delivery Policy Guardrails",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isQuietHours) Color(0xFF92400E) else Color(0xFF1E40AF)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isQuietHours) "Currently in Quiet Hours (9:00 PM – 8:00 AM). Non-critical messages will hold until morning window."
                               else "Delivery Window: Open (Outside Quiet Hours).",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Frequency Guard: Max 2 automated messages / day per recipient.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Active Medications for Context
        Text(
            text = "Active Prescribed Regimens (${customerMeds.size})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(6.dp))

        if (customerMeds.isEmpty()) {
            Text(
                text = "No active prescription regimens on file for this patient profile.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(customerMeds) { med ->
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = med.medicationName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${med.customDosage} • ${med.cycleDays} days supply",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "Cycle: ${med.cycleDays}d",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = onProceedToCompose,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("proceed_to_compose_btn")
        ) {
            Text("Proceed to Compose Message")
            Spacer(modifier = Modifier.width(6.dp))
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
        }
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

    val charCount = messageText.length
    val smsSegments = if (charCount == 0) 1 else ((charCount - 1) / 160) + 1
    val costEstimate = if (selectedChannel == "WhatsApp") "Standard WhatsApp Rate" else "$smsSegments SMS Segment${if (smsSegments > 1) "s" else ""} (Carrier Standard Rate)"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        // Mandatory Non-Approval Disclaimer Banner
        Surface(
            color = Color(0xFFFEF3C7),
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
                    tint = Color(0xFFB45309),
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "DRAFT STATE: Composing a message does not approve or send it. Explicit clinical review and pharmacist sign-off are required prior to external dispatch.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF92400E),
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
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
            FilterChip(
                selected = selectedChannel == "SMS",
                onClick = { selectedChannel = "SMS" },
                label = { Text("SMS (Standard)") },
                leadingIcon = { Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("channel_sms_chip")
            )
            FilterChip(
                selected = selectedChannel == "WhatsApp",
                onClick = { selectedChannel = "WhatsApp" },
                label = { Text("WhatsApp") },
                leadingIcon = { Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("channel_whatsapp_chip")
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Clinical Templates Carousel
        Text(
            text = "Clinical Template Presets",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(4.dp))

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(ClinicalTemplatePreset.PRESETS) { preset ->
                SuggestionChip(
                    onClick = {
                        val replaced = preset.templateText
                            .replace("{NAME}", draft.customerName.ifBlank { "Patient" })
                            .replace("{MED}", "your medication")
                            .replace("{BRANCH}", draft.branchId.ifBlank { "Careflux" })
                        messageText = replaced
                        selectedCategory = preset.category
                        selectedChannel = preset.channelRecommended
                    },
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
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .testTag("comm_message_body_input")
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Telephony Metrics (Character Count, Segments, Cost)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "$charCount chars • $smsSegments segment(s)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Estimated Provider Cost: $costEstimate",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Actions: Save Draft vs Submit for Clinical Approval
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = {
                    val updated = draft.copy(
                        messageContent = messageText,
                        channel = selectedChannel,
                        messageType = selectedCategory,
                        costEstimate = costEstimate,
                        status = CommunicationStatus.DRAFT
                    )
                    viewModel.saveCommunicationDraft(updated)
                    onSavedAsDraft()
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("save_as_draft_btn")
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Save Draft")
            }

            Button(
                onClick = {
                    val updated = draft.copy(
                        messageContent = messageText,
                        channel = selectedChannel,
                        messageType = selectedCategory,
                        costEstimate = costEstimate
                    )
                    viewModel.saveCommunicationDraft(updated)
                    viewModel.submitDraftForApproval(draft.id) { success, msg ->
                        if (success) {
                            onSubmitForApproval()
                        }
                    }
                },
                enabled = messageText.isNotBlank(),
                modifier = Modifier
                    .weight(1.5f)
                    .testTag("submit_for_approval_btn")
            ) {
                Icon(Icons.Default.AssignmentTurnedIn, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Submit for Approval")
            }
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
    pharmacistName: String,
    viewModel: PharmacyViewModel,
    snackbarHostState: SnackbarHostState,
    onReturnToCompose: () -> Unit
) {
    if (draft == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No draft available for approval.")
        }
        return
    }

    var signOffConfirmed by remember { mutableStateOf(false) }
    var approvalNotes by remember { mutableStateOf("") }
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            text = "Step 4 of 6: Clinical Verification & Approval",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Pharmacist clinical sign-off is required before any message can be queued or dispatched.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Message Preview Screen
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "OUTBOUND PREVIEW (${draft.channel})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    AssistChip(
                        onClick = {},
                        label = { Text(draft.status.displayName, fontSize = 11.sp) }
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "To: ${draft.customerName} (${draft.phoneNumber})",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.height(8.dp))

                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = draft.messageContent,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Pharmacist Sign-Off Card
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFFF0FDF4)),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF86EFAC)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "Pharmacist Clinical Sign-Off",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF166534)
                )
                Text(
                    text = "Reviewing Clinician: $pharmacistName",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF15803D)
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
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
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF14532D)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = approvalNotes,
                    onValueChange = { approvalNotes = it },
                    label = { Text("Clinical Approval Notes (Optional)") },
                    placeholder = { Text("e.g. Refill overdue by 4 days, hypertension maintenance") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("approval_notes_input")
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onReturnToCompose,
                modifier = Modifier.weight(1f)
            ) {
                Text("Edit Content")
            }

            Button(
                onClick = {
                    viewModel.approveCommunication(draft.id, approvalNotes) { success, msg ->
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(msg)
                        }
                    }
                },
                enabled = signOffConfirmed,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                modifier = Modifier
                    .weight(1.5f)
                    .testTag("approve_communication_btn")
            ) {
                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Approve for Dispatch")
            }
        }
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
            text = "Step 5 of 6: Explicit External Dispatch",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Final gate before network transmission. External actions are NEVER triggered automatically.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(14.dp))

        val isAuthoritativelyApproved = draft.status == CommunicationStatus.APPROVED && !draft.approvalId.isNullOrBlank()

        if (!isAuthoritativelyApproved) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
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
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        Text(
                            text = "Clinical Approval Required",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = "This message has not yet received clinical sign-off. Return to the Approval step to obtain clinical approval before dispatching.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
        } else {
            // Approval Confirmation Badge
            Surface(
                color = Color(0xFFEEF2FF),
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
                        tint = Color(0xFF4F46E5),
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        Text(
                            text = "Status: APPROVED by ${draft.approvedByName ?: "Staff Pharmacist"}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF3730A3)
                        )
                        draft.approvalId?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                text = "Approval ID: $it",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFF4338CA)
                            )
                        }
                        draft.approvalNotes?.let {
                            Text(
                                text = "Clinical note: $it",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF4338CA)
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Connectivity Gate Notice
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (isOnline) Color(0xFFF0FDF4) else Color(0xFFFFFBEB)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        if (isOnline) Icons.Default.CloudQueue else Icons.Default.CloudOff,
                        contentDescription = null,
                        tint = if (isOnline) Color(0xFF16A34A) else Color(0xFFD97706)
                    )
                    Text(
                        text = if (isOnline) "Network Status: Online (Live Carrier Dispatch)" else "Network Status: Offline (Durable Outbox Mode)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isOnline) Color(0xFF15803D) else Color(0xFFB45309)
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = if (isOnline) {
                        "Clicking dispatch will transmit this message immediately through the Careflux Multi-Channel Gateway (${draft.channel}). Delivery is verified separately after carrier acknowledgment; dispatch does not claim confirmed delivery."
                    } else {
                        "Device is currently offline. Clicking queue will durably store the message in Room and the local Outbox. The system will NEVER claim this message was sent until network transmission completes."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isOnline) Color(0xFF166534) else Color(0xFF92400E)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Dispatch Summary Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "DISPATCH MANIFEST",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = "Recipient: ${draft.customerName} (${draft.phoneNumber})", style = MaterialTheme.typography.bodyMedium)
                Text(text = "Channel: ${draft.channel}", style = MaterialTheme.typography.bodyMedium)
                Text(text = "Message Type: ${draft.messageType}", style = MaterialTheme.typography.bodyMedium)
                Text(text = "Cost Estimate: ${draft.costEstimate}", style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = draft.messageContent,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        // Big Explicit Dispatch Action Button
        Button(
            onClick = {
                isDispatching = true
                viewModel.dispatchCommunication(draft.id) { success, message ->
                    isDispatching = false
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar(message)
                    }
                }
            },
            enabled = !isDispatching && isAuthoritativelyApproved,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isOnline) Color(0xFF2563EB) else Color(0xFFD97706)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .testTag("explicit_dispatch_btn")
        ) {
            if (isDispatching) {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text("Transmitting via Gateway...")
            } else {
                Icon(
                    if (isOnline) Icons.Default.Send else Icons.Default.MoveToInbox,
                    contentDescription = null
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isOnline) "Dispatch Live Message via ${draft.channel}" else "Queue in Outbox for Dispatch (Offline)",
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        TextButton(
            onClick = onBackToApproval,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Back to Approval Review")
        }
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
            Text("No dispatch status to verify.")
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
            text = "Step 6 of 6: Delivery Verification",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(20.dp))

        when (draft.status) {
            CommunicationStatus.SENT, CommunicationStatus.DELIVERED -> {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = Color(0xFF10B981),
                    modifier = Modifier.size(64.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = if (draft.status == CommunicationStatus.DELIVERED) "Delivered to Handset" else "Confirmed Sent via Gateway",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF065F46)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Provider Ref: ${draft.providerMessageId ?: "CONFIRMED"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            CommunicationStatus.OFFLINE_PENDING -> {
                Icon(
                    Icons.Default.HourglassBottom,
                    contentDescription = null,
                    tint = Color(0xFFF59E0B),
                    modifier = Modifier.size(64.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Offline / Sync Pending",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF92400E)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Message safely persisted in local Room Outbox. Never claimed as sent. Will dispatch when network connection is restored.",
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            CommunicationStatus.FAILED -> {
                Icon(
                    Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(64.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Dispatch Failed",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = draft.errorMessage ?: "Network or gateway failure",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            else -> {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(12.dp))
                Text("Processing Status: ${draft.status.displayName}...")
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Action Buttons: Reconcile delivery status, view audit, new message
        if (draft.status == CommunicationStatus.SENT) {
            OutlinedButton(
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
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("verify_delivery_btn")
            ) {
                if (isCheckingDelivery) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                } else {
                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text("Reconcile Carrier Delivery Status")
            }
        }

        reconciliationMsg?.let { msg ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onViewAudit,
                modifier = Modifier
                    .weight(1f)
                    .testTag("view_in_audit_btn")
            ) {
                Icon(Icons.Default.ListAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("View in Audit")
            }

            Button(
                onClick = onNewMessage,
                modifier = Modifier
                    .weight(1f)
                    .testTag("new_communication_btn")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("New Message")
            }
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
    snackbarHostState: SnackbarHostState,
    onOpenDraftInWorkflow: (CommunicationDraftItem, CommunicationLifecycleStep) -> Unit,
    onViewDraftDetails: (CommunicationDraftItem) -> Unit
) {
    var selectedQueueFilter by remember { mutableStateOf("ALL") }

    val filteredDrafts = remember(drafts, selectedQueueFilter) {
        when (selectedQueueFilter) {
            "AWAITING_APPROVAL" -> drafts.filter { it.status == CommunicationStatus.AWAITING_APPROVAL }
            "APPROVED" -> drafts.filter { it.status == CommunicationStatus.APPROVED }
            "OFFLINE_PENDING" -> drafts.filter { it.status == CommunicationStatus.OFFLINE_PENDING || it.status == CommunicationStatus.QUEUED }
            "DRAFT" -> drafts.filter { it.status == CommunicationStatus.DRAFT }
            else -> drafts
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        // Quick Filters
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            item {
                FilterChip(
                    selected = selectedQueueFilter == "ALL",
                    onClick = { selectedQueueFilter = "ALL" },
                    label = { Text("All Items (${drafts.size})") }
                )
            }
            item {
                FilterChip(
                    selected = selectedQueueFilter == "AWAITING_APPROVAL",
                    onClick = { selectedQueueFilter = "AWAITING_APPROVAL" },
                    label = {
                        Text("Awaiting Approval (${drafts.count { it.status == CommunicationStatus.AWAITING_APPROVAL }})")
                    }
                )
            }
            item {
                FilterChip(
                    selected = selectedQueueFilter == "APPROVED",
                    onClick = { selectedQueueFilter = "APPROVED" },
                    label = {
                        Text("Approved (${drafts.count { it.status == CommunicationStatus.APPROVED }})")
                    }
                )
            }
            item {
                FilterChip(
                    selected = selectedQueueFilter == "OFFLINE_PENDING",
                    onClick = { selectedQueueFilter = "OFFLINE_PENDING" },
                    label = {
                        Text("Offline / Queued (${drafts.count { it.status == CommunicationStatus.OFFLINE_PENDING || it.status == CommunicationStatus.QUEUED }})")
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

        Spacer(modifier = Modifier.height(12.dp))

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
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "No communication items in this queue section.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filteredDrafts, key = { it.id }) { draft ->
                    QueueItemCard(
                        draft = draft,
                        isOnline = isOnline,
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
    onOpen: (CommunicationLifecycleStep) -> Unit,
    onViewDetails: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("queue_card_${draft.id}")
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = draft.customerName.ifBlank { "Unregistered" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${draft.phoneNumber} • ${draft.channel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusSemanticBadge(status = draft.status)
            }

            Spacer(modifier = Modifier.height(8.dp))

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = draft.messageContent.ifBlank { "(Empty draft content)" },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(8.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = "Delete Draft",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onViewDetails) {
                        Text("Inspect")
                    }

                    when (draft.status) {
                        CommunicationStatus.DRAFT -> {
                            Button(onClick = { onOpen(CommunicationLifecycleStep.COMPOSE) }) {
                                Text("Resume")
                            }
                        }
                        CommunicationStatus.AWAITING_APPROVAL -> {
                            Button(
                                onClick = { onOpen(CommunicationLifecycleStep.APPROVE) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD97706))
                            ) {
                                Text("Sign-Off")
                            }
                        }
                        CommunicationStatus.APPROVED -> {
                            if (!draft.approvalId.isNullOrBlank()) {
                                Button(
                                    onClick = { onOpen(CommunicationLifecycleStep.SEND) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB))
                                ) {
                                    Text("Dispatch")
                                }
                            } else {
                                Button(
                                    onClick = { onOpen(CommunicationLifecycleStep.APPROVE) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD97706))
                                ) {
                                    Text("Sign-Off")
                                }
                            }
                        }
                        CommunicationStatus.OFFLINE_PENDING, CommunicationStatus.QUEUED -> {
                            Button(onClick = { onOpen(CommunicationLifecycleStep.VERIFY) }) {
                                Text("Verify Queue")
                            }
                        }
                        else -> {
                            Button(onClick = { onOpen(CommunicationLifecycleStep.VERIFY) }) {
                                Text("View")
                            }
                        }
                    }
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
                (log.twilioSid ?: "").contains(auditSearch, ignoreCase = true)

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
            .padding(16.dp)
    ) {
        // Search
        OutlinedTextField(
            value = auditSearch,
            onValueChange = { auditSearch = it },
            placeholder = { Text("Search audit logs by phone, content, or carrier SID...") },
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
            item { FilterChip(selected = selectedStatusFilter == "QUEUED", onClick = { selectedStatusFilter = "QUEUED" }, label = { Text("Queued") }) }
        }

        Spacer(modifier = Modifier.height(12.dp))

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
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "No immutable audit logs recorded yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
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

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("audit_item_${log.id}")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        if (log.channel.equals("WhatsApp", ignoreCase = true)) Icons.Default.Chat else Icons.Default.Sms,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = log.recipientPhone,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }

                StatusStringBadge(status = log.deliveryStatus)
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = log.messageContent,
                style = MaterialTheme.typography.bodySmall,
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
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val isRetryable = log.deliveryStatus.equals("TRANSIENT_FAILED", ignoreCase = true) || log.deliveryStatus.equals("QUEUED", ignoreCase = true)
                    if (isRetryable) {
                        TextButton(onClick = onRetry) {
                            Text("Retry", color = MaterialTheme.colorScheme.error)
                        }
                    }

                    TextButton(onClick = onInspect) {
                        Text("Audit Details")
                    }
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
    val (bgColor, textColor) = when (status) {
        CommunicationStatus.DRAFT -> Color(0xFFF1F5F9) to Color(0xFF475569)
        CommunicationStatus.AWAITING_APPROVAL -> Color(0xFFFEF3C7) to Color(0xFFB45309)
        CommunicationStatus.APPROVED -> Color(0xFFEEF2FF) to Color(0xFF4338CA)
        CommunicationStatus.QUEUED -> Color(0xFFE0F2FE) to Color(0xFF0369A1)
        CommunicationStatus.SENDING -> Color(0xFFE0E7FF) to Color(0xFF3730A3)
        CommunicationStatus.SENT -> Color(0xFFD1FAE5) to Color(0xFF065F46)
        CommunicationStatus.DELIVERED -> Color(0xFFCCFBF1) to Color(0xFF0F766E)
        CommunicationStatus.FAILED -> Color(0xFFFEE2E2) to Color(0xFFB91C1C)
        CommunicationStatus.OFFLINE_PENDING -> Color(0xFFFFFBEB) to Color(0xFFD97706)
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(12.dp)
    ) {
        Text(
            text = status.displayName,
            color = textColor,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun StatusStringBadge(status: String) {
    val s = status.lowercase()
    val (bgColor, textColor) = when {
        s.contains("delivered") -> Color(0xFFCCFBF1) to Color(0xFF0F766E)
        s.contains("sent") -> Color(0xFFD1FAE5) to Color(0xFF065F46)
        s.contains("queued") -> Color(0xFFE0F2FE) to Color(0xFF0369A1)
        s.contains("failed") -> Color(0xFFFEE2E2) to Color(0xFFB91C1C)
        s.contains("blocked") -> Color(0xFFFEF2F2) to Color(0xFF991B1B)
        else -> Color(0xFFF1F5F9) to Color(0xFF475569)
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(12.dp)
    ) {
        Text(
            text = status.uppercase(),
            color = textColor,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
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
                text = "Communication Audit Record #${log.id}",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(text = "Global Message ID: ${log.globalId}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(text = "Client Transaction ID: ${log.clientTransactionId}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(text = "Provider SID: ${log.twilioSid ?: "None"}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(text = "Recipient: ${log.recipientPhone}")
                Text(text = "Channel: ${log.channel}")
                Text(text = "Delivery Status: ${log.deliveryStatus}", fontWeight = FontWeight.Bold)
                Text(text = "Originating User: ${log.originatingUserUid}")
                Text(text = "Branch: ${log.branchId}")
                Text(text = "Cost Estimate: ${log.costEstimate}")
                log.errorMessage?.let {
                    Text(text = "Error: $it", color = MaterialTheme.colorScheme.error)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(text = "Message Content:", fontWeight = FontWeight.SemiBold)
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = log.messageContent,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Close")
            }
        },
        dismissButton = {
            if (log.deliveryStatus.equals("sent", ignoreCase = true)) {
                OutlinedButton(onClick = {
                    onReconcile()
                    onDismiss()
                }) {
                    Text("Check Carrier Delivery")
                }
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
                text = "Draft & Authorization Details",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(text = "Draft ID: ${draft.id}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(text = "Client Tx ID: ${draft.clientTransactionId}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(text = "Global ID: ${draft.globalId}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(text = "Recipient: ${draft.customerName} (${draft.phoneNumber})")
                Text(text = "Channel: ${draft.channel}")
                Text(text = "Status: ${draft.status.displayName}", fontWeight = FontWeight.Bold)
                Text(text = "Approved By: ${draft.approvedByName ?: "Not Yet Approved"}")
                draft.approvalNotes?.let {
                    Text(text = "Approval Notes: $it")
                }
                Text(text = "Cost: ${draft.costEstimate}")
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}
