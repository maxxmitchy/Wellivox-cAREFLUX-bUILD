package com.example.ui

import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.*
import com.example.data.communication.CommunicationDraftItem
import com.example.data.communication.CommunicationStatus
import com.example.data.sync.SyncOutboxRecord
import com.example.ui.theme.*
import com.example.ui.components.surfaces.CarefluxCard
import com.example.ui.components.surfaces.CarefluxStatCard
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.components.controls.CarefluxDestructiveButton
import com.example.ui.components.controls.CarefluxIconButton
import com.example.ui.components.controls.CarefluxGhostButton
import com.example.ui.components.controls.CarefluxSearchField
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

/**
 * Categorization of Pharmacy Engagement Opportunities.
 * Distinguishes patient care adherence from pharmacy inventory management.
 */
enum class OpportunityCategory(val displayName: String) {
    PATIENT("Patient Opportunity"),
    INVENTORY("Inventory Opportunity")
}

/**
 * Specific operational or clinical trigger types.
 */
enum class OpportunityType(val displayName: String) {
    REFILL_DUE("Refill Due"),
    OVERDUE_REFILL("Overdue Refill"),
    MEDICATION_RESTOCKED("Restock Availability"),
    NEAR_EXPIRY("Near Expiry Risk"),
    STOCKOUT_RISK("Stockout Continuity Risk"),
    OVERSTOCK_SURPLUS("Overstock Surplus"),
    SLOW_MOVING("Dormant Inventory")
}

enum class EngagementStatus(val displayName: String) {
    IDENTIFIED("Identified"),
    STAGED("Staged"),
    AWAITING_APPROVAL("Awaiting Approval"),
    APPROVED("Approved"),
    QUEUED("Queued"),
    CONTACTED("Contacted"),
    DELIVERED("Delivered"),
    DELIVERY_FAILED("Delivery failed"),
    RESPONDED("Responded"),
    RESOLVED("Resolved"),
    RESCHEDULED("Rescheduled"),
    DISMISSED("Dismissed"),
    EXPIRED("Expired")
}

enum class EngagementOutcome(val displayName: String) {
    NONE("No outcome recorded"),
    REFILL_COMPLETED("Refill completed"),
    REFILL_DECLINED("Refill declined"),
    CUSTOMER_RESPONDED("Customer responded"),
    CUSTOMER_VISITED("Customer visited"),
    MEDICATION_COLLECTED("Medication collected"),
    STOCK_RESOLVED("Stock issue resolved"),
    OPPORTUNITY_DISMISSED("Opportunity dismissed"),
    RESCHEDULED("Engagement rescheduled")
}

/**
 * Concrete domain model for a pharmacy opportunity.
 * Derived entirely from real inventory, patient records, and prescription data.
 */
data class PharmacyOpportunity(
    val id: String,
    val title: String,
    val category: OpportunityCategory,
    val type: OpportunityType,
    val triggerReason: String,             // WHAT happened
    val clinicalOrOperationalImpact: String,// WHY it matters
    val affectedWho: String,                // WHO is affected
    val affectedItem: InventoryItem,
    val affectedCustomers: List<Customer>,
    val timingLabel: String,
    val recommendedAction: String,          // RECOMMENDED ACTION
    val defaultTemplate: String,
    val recommendedChannel: String,         // "SMS" or "WhatsApp"
    val estimatedValue: Double?,            // Strictly labeled as estimate, null if not defensible
    val estimatedValueLabel: String?,       // "Estimated opportunity value", "Estimated stock value at risk"
    val priorityScore: Int,
    val requiresCommunication: Boolean,
    // Closed-loop engagement lifecycle. Defaults preserve existing opportunity generation.
    val engagementStatus: EngagementStatus = EngagementStatus.IDENTIFIED,
    val engagementOutcome: EngagementOutcome = EngagementOutcome.NONE,
    val customerIds: List<Int> = affectedCustomers.map { it.id },
    val branchId: String = affectedItem.branchId,
    /** Stable identity for one underlying trigger occurrence. */
    val occurrenceKey: String = id
)

@Composable
private fun EngagementCompactMetric(
    value: Int,
    label: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Text(
            text = value.toString(),
            style = CarefluxTheme.typography.kpiNumber,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        Text(
            text = label,
            style = CarefluxTheme.typography.metadata,
            color = CarefluxTheme.colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun CustomerEngagementTab(
    viewModel: PharmacyViewModel,
    onNavigateToWorkspace: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Collect authoritative state from ViewModel
    val inventory by viewModel.inventoryItems.collectAsStateWithLifecycle()
    val batches by viewModel.inventoryBatches.collectAsStateWithLifecycle()
    val customers by viewModel.customers.collectAsStateWithLifecycle()
    val customerMeds by viewModel.customerMedications.collectAsStateWithLifecycle()
    val smsLogs by viewModel.smsLogs.collectAsStateWithLifecycle()
    val drafts by viewModel.communicationDrafts.collectAsStateWithLifecycle()
    val engagementRecords by viewModel.engagementRecords.collectAsStateWithLifecycle()

    // Navigation and Filtering State
    var activeSubTab by remember { mutableStateOf(0) } // 0 = Needs Action, 1 = Staged / Scheduled, 2 = History / Outcomes
    var categoryFilter by remember { mutableStateOf<OpportunityCategory?>(null) } // null = All
    var searchQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var selectedOpportunity by remember { mutableStateOf<PharmacyOpportunity?>(null) }
    var selectedCustomer by remember { mutableStateOf<Customer?>(null) }
    var inventoryActionMessage by remember { mutableStateOf<String?>(null) }
    var rescheduleEngagementId by remember { mutableStateOf<Int?>(null) }

    // Staging Feedback State
    var showStagingSuccessDialog by remember { mutableStateOf(false) }
    var lastStagedCount by remember { mutableStateOf(0) }
    var lastStagedTitle by remember { mutableStateOf("") }

    val formatPrice: (Double) -> String = { "₦%,.2f".format(it) }

    val engagementMetrics = remember(engagementRecords) {
        val active = engagementRecords.count {
            it.status in setOf(
                "IDENTIFIED", "STAGED", "AWAITING_APPROVAL",
                "APPROVED", "QUEUED", "CONTACTED"
            )
        }
        val delivered = engagementRecords.count { it.status == "DELIVERED" }
        val resolved = engagementRecords.count { it.status == "RESOLVED" }
        val refills = engagementRecords.count { it.outcome == "REFILL_COMPLETED" }
        listOf("Active" to active, "Delivered" to delivered, "Resolved" to resolved, "Refills" to refills)
    }

    // Inventory opportunities are operational work, not patient communication.
    // Creating a real OperationTask keeps the action durable, branch-scoped and offline-first.
    fun createInventoryActionTask(opportunity: PharmacyOpportunity) {
        scope.launch {
            val branchId = viewModel.getActiveBranchId()
            val userUid = viewModel.getCurrentUserUid()
            if (branchId.isBlank() || userUid.isBlank() || opportunity.affectedItem.branchId != branchId) {
                inventoryActionMessage = "This action could not be created because the active branch context is unavailable."
                return@launch
            }

            val clientTransactionId = "ENG_INV_${opportunity.id}_${branchId}"
            val taskType = when (opportunity.type) {
                OpportunityType.NEAR_EXPIRY -> "EXPIRY_AUDIT"
                OpportunityType.STOCKOUT_RISK -> "LOW_STOCK_VERIFICATION"
                else -> "GENERAL"
            }
            val urgency = when {
                opportunity.priorityScore >= 90 -> "High"
                opportunity.priorityScore >= 75 -> "Medium"
                else -> "Low"
            }
            val task = OperationTask(
                title = "Review: ${opportunity.title}",
                description = "${opportunity.triggerReason} ${opportunity.recommendedAction}",
                urgency = urgency,
                category = "Manual",
                branchId = branchId,
                originatingUserUid = userUid,
                inventoryItemId = opportunity.affectedItem.id,
                taskType = taskType,
                dueTimestamp = System.currentTimeMillis()
            )
            val taskMap = mapOf(
                "id" to task.id,
                "title" to task.title,
                "description" to task.description,
                "urgency" to task.urgency,
                "category" to task.category,
                "isCompleted" to task.isCompleted,
                "createdAt" to task.createdAt,
                "assignedToName" to (task.assignedToName ?: ""),
                "assignedToUid" to (task.assignedToUid ?: ""),
                "branchId" to task.branchId,
                "originatingUserUid" to task.originatingUserUid,
                "inventoryItemId" to (task.inventoryItemId ?: 0),
                "taskType" to (task.taskType ?: ""),
                "dueTimestamp" to (task.dueTimestamp ?: 0L),
                "inventoryBatchId" to (task.inventoryBatchId ?: 0),
                "inventoryBatchGlobalId" to (task.inventoryBatchGlobalId ?: "")
            )
            val outbox = SyncOutboxRecord(
                branchId = branchId,
                entityType = "TASK",
                entityId = "0",
                operationType = "UPSERT",
                payloadJson = org.json.JSONObject(taskMap).toString(),
                originatingUserUid = userUid,
                clientTransactionId = clientTransactionId
            )
            val inserted = runCatching {
                viewModel.repository.insertOperationTaskIfUniqueAndOutbox(task, outbox)
            }.getOrElse {
                inventoryActionMessage = "The operational task could not be saved. No inventory state was changed."
                return@launch
            }
            inventoryActionMessage = if (inserted) {
                "Operational task created for ${opportunity.affectedItem.name}. It is available in the task queue and will sync when connectivity is available."
            } else {
                "An active task already exists for this inventory action."
            }
        }
    }

    // --- REAL-DATA OPPORTUNITY LOGIC ENGINE ---
    // Purely derived from real inventory, batches, customer records, and customer medication profiles.
    // Absolutely NO mock records or fabricated conversions.
    val opportunities = remember(inventory, batches, customers, customerMeds, engagementRecords) {
        generatePharmacyOpportunities(
            inventory = inventory,
            batches = batches,
            customers = customers,
            customerMeds = customerMeds
        ).mapNotNull { opportunity ->
            val activeCustomers = opportunity.affectedCustomers.filter { customer ->
                !engagementRecords.any {
                    it.opportunityId == opportunity.id &&
                        it.customerId == customer.id &&
                        it.occurrenceKey == opportunity.occurrenceKey &&
                        it.status in setOf("RESOLVED", "DISMISSED", "EXPIRED")
                }
            }
            if (opportunity.affectedCustomers.isNotEmpty() && activeCustomers.isEmpty()) {
                null
            } else {
                val linked = engagementRecords.firstOrNull {
                    it.opportunityId == opportunity.id &&
                        it.customerId in activeCustomers.map { customer -> customer.id } &&
                        it.occurrenceKey == opportunity.occurrenceKey &&
                        it.status !in setOf("RESOLVED", "DISMISSED", "EXPIRED")
                }
                linked?.let {
                    opportunity.copy(
                        affectedCustomers = activeCustomers,
                        customerIds = activeCustomers.map { customer -> customer.id },
                        engagementStatus = runCatching { EngagementStatus.valueOf(it.status) }.getOrDefault(EngagementStatus.IDENTIFIED),
                        engagementOutcome = runCatching { EngagementOutcome.valueOf(it.outcome) }.getOrDefault(EngagementOutcome.NONE)
                    )
                } ?: opportunity.copy(
                    affectedCustomers = activeCustomers,
                    customerIds = activeCustomers.map { customer -> customer.id }
                )
            }
        }
    }

    // Filter by category and search query
    val filteredOpportunities = opportunities.filter { opp ->
        val matchesCategory = categoryFilter == null || opp.category == categoryFilter
        val matchesQuery = searchQuery.isBlank() ||
            opp.title.contains(searchQuery, ignoreCase = true) ||
            opp.affectedItem.name.contains(searchQuery, ignoreCase = true) ||
            opp.triggerReason.contains(searchQuery, ignoreCase = true)
        matchesCategory && matchesQuery
    }

    // Pending Staged Drafts (Draft, Awaiting Approval, Approved, Queued)
    val stagedDrafts = drafts.filter {
        it.status == CommunicationStatus.DRAFT ||
        it.status == CommunicationStatus.AWAITING_APPROVAL ||
        it.status == CommunicationStatus.APPROVED ||
        it.status == CommunicationStatus.QUEUED
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 88.dp)
    ) {
        // --- 1. WORKSPACE HEADER ---
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("CUSTOMER ENGAGEMENT", style = CarefluxTheme.typography.taskStatus, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.primary)
                        Text("Engagement & Opportunities", style = CarefluxTheme.typography.screenTitle, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurface)
                        Text("Customer and pharmacy follow-ups", style = CarefluxTheme.typography.bodySecondary, color = CarefluxTheme.colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (onNavigateToWorkspace != null) {
                        CarefluxIconButton(
                            onClick = onNavigateToWorkspace,
                            icon = Icons.Filled.Message,
                            contentDescription = "Open communication workspace",
                            tint = CarefluxTheme.colors.primary,
                            testTag = "open_communication_workspace_icon"
                        )
                    }
                }
                CarefluxCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    testTag = "engagement_metrics_summary"
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            EngagementCompactMetric(
                                value = opportunities.count { it.category == OpportunityCategory.PATIENT },
                                label = "Opportunities",
                                modifier = Modifier.weight(1f).testTag("engagement_stat_action")
                            )
                            EngagementCompactMetric(
                                value = stagedDrafts.size,
                                label = "Drafts",
                                modifier = Modifier.weight(1f).testTag("engagement_stat_staged")
                            )
                            EngagementCompactMetric(
                                value = smsLogs.size,
                                label = "Messages",
                                modifier = Modifier.weight(1f).testTag("engagement_stat_history")
                            )
                        }
                        HorizontalDivider(color = CarefluxTheme.colors.outlineVariant.copy(alpha = 0.7f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            engagementMetrics.forEach { metric ->
                                EngagementCompactMetric(
                                    value = metric.second,
                                    label = metric.first,
                                    modifier = Modifier.weight(1f).testTag("engagement_metric_" + metric.first.lowercase())
                                )
                            }
                        }
                    }
                }
            }
        }

        // --- 2. THREE PRIMARY WORKSPACE SUB-TABS ---
        item {
            val subTabLabels = listOf("Needs Action", "Staged", "History")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                subTabLabels.forEachIndexed { index, title ->
                    Surface(
                        onClick = { activeSubTab = index },
                        shape = RoundedCornerShape(14.dp),
                        color = if (activeSubTab == index) {
                            CarefluxTheme.colors.primary.copy(alpha = 0.18f)
                        } else {
                            CarefluxTheme.colors.surface
                        },
                        contentColor = CarefluxTheme.colors.onSurface,
                        border = BorderStroke(
                            1.dp,
                            if (activeSubTab == index) CarefluxTheme.colors.primary
                            else CarefluxTheme.colors.outlineVariant
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                            .testTag("engagement_view_${title.lowercase().replace(' ', '_')}")
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = title,
                                style = CarefluxTheme.typography.buttonLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // =============================================================
        // SUB-TAB 0: NEEDS ACTION
        // =============================================================
        if (activeSubTab == 0) {
            // Category Filter Chips and Search
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = categoryFilter == null,
                                onClick = { categoryFilter = null },
                                label = { Text("All (${opportunities.size})", fontSize = 10.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = CarefluxTheme.colors.primary.copy(alpha = 0.2f),
                                    selectedLabelColor = CarefluxTheme.colors.onSurface
                                ),
                                modifier = Modifier.height(30.dp)
                            )
                            val patientCount = opportunities.count { it.category == OpportunityCategory.PATIENT }
                            FilterChip(
                                selected = categoryFilter == OpportunityCategory.PATIENT,
                                onClick = { categoryFilter = OpportunityCategory.PATIENT },
                                label = { Text("Patient ($patientCount)", fontSize = 10.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = CarefluxTheme.colors.primary.copy(alpha = 0.2f),
                                    selectedLabelColor = CarefluxTheme.colors.onSurface
                                ),
                                modifier = Modifier.height(30.dp)
                            )
                            val inventoryCount = opportunities.count { it.category == OpportunityCategory.INVENTORY }
                            FilterChip(
                                selected = categoryFilter == OpportunityCategory.INVENTORY,
                                onClick = { categoryFilter = OpportunityCategory.INVENTORY },
                                label = { Text("Inventory ($inventoryCount)", fontSize = 10.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = CarefluxTheme.colors.primary.copy(alpha = 0.2f),
                                    selectedLabelColor = CarefluxTheme.colors.onSurface
                                ),
                                modifier = Modifier.height(30.dp)
                            )
                        }
                        CarefluxIconButton(
                            onClick = { showSearch = !showSearch },
                            icon = Icons.Filled.Search,
                            contentDescription = if (showSearch) "Hide engagement search" else "Search engagements",
                            tint = CarefluxTheme.colors.primary,
                            testTag = "engagement_search_toggle"
                        )
                    }
                    if (showSearch || searchQuery.isNotBlank()) {
                        CarefluxSearchField(
                            query = searchQuery,
                            onQueryChange = { searchQuery = it },
                            placeholder = "Search by medication, reason, or condition...",
                            modifier = Modifier.fillMaxWidth(),
                            testTag = "engagement_search"
                        )
                    }
                }
            }

            if (filteredOpportunities.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CarefluxTheme.colors.surface, RoundedCornerShape(12.dp))
                            .border(1.dp, CarefluxTheme.colors.outlineVariant, RoundedCornerShape(12.dp))
                            .padding(horizontal = 24.dp, vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                                tint = CarefluxTheme.colors.primary
                            )
                            Text(
                                text = "No engagement opportunities right now",
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurface,
                                fontSize = 13.sp
                            )
                            Text(
                                text = if (searchQuery.isNotBlank() || categoryFilter != null) {
                                    "No opportunities matched your active filter or search query."
                                } else {
                                    "All patient refill schedules, inventory expiry dates, and stock thresholds are currently in good order."
                                },
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                fontSize = 11.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(280.dp)
                            )
                        }
                    }
                }
            } else {
                items(filteredOpportunities, key = { it.id }) { opp ->
                    OpportunityItemCard(
                        opportunity = opp,
                        formatPrice = formatPrice,
                        onStageClick = {
                            if (opp.category == OpportunityCategory.INVENTORY) {
                                createInventoryActionTask(opp)
                            } else {
                                val customer = opp.affectedCustomers.firstOrNull()
                                if (customer != null) {
                                    viewModel.startCommunicationForOpportunity(
                                        customer = customer,
                                        opportunityId = opp.id,
                                        opportunityTitle = opp.title,
                                        opportunityType = opp.type.displayName,
                                        triggerReason = opp.triggerReason,
                                        recommendedAction = opp.recommendedAction,
                                        occurrenceKey = opp.occurrenceKey
                                    )
                                    onNavigateToWorkspace?.invoke()
                                } else {
                                    selectedOpportunity = opp
                                }
                            }
                        },
                        onCustomerClick = { customer -> selectedCustomer = customer }
                    )
                }
            }
        }

        // =============================================================
        // SUB-TAB 1: STAGED / SCHEDULED
        // =============================================================
        else if (activeSubTab == 1) {
            item {
                CarefluxCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = CarefluxTheme.colors.outlineVariant,
                    contentPadding = PaddingValues(0.dp),
                    testTag = "staged_communications_header"
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Staged Patient Communications",
                                style = CarefluxTheme.typography.sectionTitle,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurface
                            )
                            Text(
                                text = "Drafts staged from opportunities must be clinically verified and approved in the Communication Workspace.",
                                style = CarefluxTheme.typography.bodySecondary,
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                fontSize = 10.sp
                            )
                        }

                        if (onNavigateToWorkspace != null) {
                            CarefluxButton(
                                text = "Open Workspace",
                                onClick = onNavigateToWorkspace,
                                icon = Icons.Filled.Launch,
                                modifier = Modifier.height(36.dp),
                                testTag = "open_communication_workspace"
                            )
                        }
                    }
                }
            }

            if (stagedDrafts.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CarefluxTheme.colors.surface, RoundedCornerShape(12.dp))
                            .border(1.dp, CarefluxTheme.colors.outlineVariant, RoundedCornerShape(12.dp))
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.Inbox, null, modifier = Modifier.size(36.dp), tint = CarefluxTheme.colors.onSurfaceVariant)
                            Text("No communications currently staged", fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurface, fontSize = 13.sp)
                            Text(
                                text = "Select an opportunity from 'Needs Action' and click 'Stage for Review' to prepare messages for pharmacist sign-off.",
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                fontSize = 11.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(280.dp)
                            )
                        }
                    }
                }
            } else {
                items(stagedDrafts, key = { it.id }) { draft ->
                    StagedDraftListItem(
                        draft = draft,
                        onOpenWorkspace = onNavigateToWorkspace
                    )
                }
            }
        }

        // =============================================================
        // SUB-TAB 2: HISTORY / OUTCOMES
        // =============================================================
        else {
            // Operational Metrics Strip (Strictly factual from real data)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Operational Communication Metrics", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurfaceVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val totalSent = smsLogs.size
                        val deliveredCount = smsLogs.count { it.deliveryStatus.equals("Delivered", ignoreCase = true) }
                        val failedCount = smsLogs.count { it.deliveryStatus.equals("Failed", ignoreCase = true) }
                        val inTransitCount = smsLogs.count {
                            it.deliveryStatus.equals("Sent", ignoreCase = true) || it.deliveryStatus.equals("Queued", ignoreCase = true)
                        }

                        OperationalMetricCard(
                            label = "Total Staged",
                            value = "${stagedDrafts.size}",
                            icon = Icons.Filled.EditNote,
                            tint = CarefluxTheme.colors.primary,
                            modifier = Modifier.weight(1f)
                        )
                        OperationalMetricCard(
                            label = "Dispatched",
                            value = "$totalSent",
                            icon = Icons.Filled.Send,
                            tint = CarefluxTheme.colors.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        OperationalMetricCard(
                            label = "Delivered",
                            value = "$deliveredCount",
                            icon = Icons.Filled.CheckCircle,
                            tint = CarefluxTheme.colors.primary,
                            modifier = Modifier.weight(1f)
                        )
                        OperationalMetricCard(
                            label = "Failed",
                            value = "$failedCount",
                            icon = Icons.Filled.ErrorOutline,
                            tint = if (failedCount > 0) WarningRed else CarefluxTheme.colors.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Honest Attribution Statement
            item {
                CarefluxCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = SlateBackgroundLight,
                    borderColor = CarefluxTheme.colors.outlineVariant,
                    contentPadding = PaddingValues(0.dp),
                    testTag = "sales_attribution_notice"
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Info, null, tint = CarefluxTheme.colors.primary, modifier = Modifier.size(16.dp))
                        Column {
                            Text(
                                text = "Sales attribution not yet available",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurface
                            )
                            Text(
                                text = "Careflux logs operational delivery status strictly. Transaction revenue is recorded authoritatively at the pharmacy counter upon physical dispensing.",
                                fontSize = 9.sp,
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                lineHeight = 13.sp
                            )
                        }
                    }
                }
            }

            // CLOSED-LOOP ENGAGEMENTS
            item {
                Text("Closed-loop engagements", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurfaceVariant)
            }
            if (engagementRecords.isEmpty()) {
                item {
                    CarefluxCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("No engagement outcomes recorded yet", fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurface)
                            Text(
                                "Engagements will remain traceable from staging through delivery, response, visit, resolution, rescheduling, or dismissal.",
                                style = CarefluxTheme.typography.bodySecondary,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(engagementRecords.take(20), key = { "engagement_" + it.id }) { engagement ->
                    CarefluxCard(modifier = Modifier.fillMaxWidth()) {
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
                                    Text(engagement.customerName, style = CarefluxTheme.typography.sectionTitle, fontWeight = FontWeight.Medium)
                                    Text(engagement.title, style = CarefluxTheme.typography.bodySecondary, color = CarefluxTheme.colors.onSurfaceVariant)
                                }
                                Surface(
                                    color = CarefluxTheme.colors.surface,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
                                ) {
                                    Text(
                                        engagement.status.replace("_", " "),
                                        style = CarefluxTheme.typography.metadata,
                                        color = CarefluxTheme.colors.primary,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            if (engagement.outcome != "NONE") {
                                Text(
                                    "Outcome: " + engagement.outcome.replace("_", " ").lowercase().replaceFirstChar { it.uppercase() },
                                    style = CarefluxTheme.typography.metadata,
                                    color = CarefluxTheme.colors.primary,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CarefluxGhostButton(
                                    text = "Contacted",
                                    onClick = {
                                        viewModel.recordEngagementOutcome(
                                            engagement.id,
                                            "CONTACTED",
                                            "NONE",
                                            notes = "Contact recorded manually in the engagement workspace."
                                        )
                                    },
                                    enabled = isValidEngagementTransition(engagement.status, "CONTACTED") &&
                                        isValidEngagementOutcome("CONTACTED", "NONE")
                                )
                                CarefluxGhostButton(
                                    text = "Responded",
                                    onClick = { viewModel.recordEngagementOutcome(engagement.id, "RESPONDED", "CUSTOMER_RESPONDED") },
                                    enabled = isValidEngagementTransition(engagement.status, "RESPONDED") && isValidEngagementOutcome("RESPONDED", "CUSTOMER_RESPONDED")
                                )
                                CarefluxGhostButton(
                                    text = "Visited",
                                    onClick = { viewModel.recordEngagementOutcome(engagement.id, "RESPONDED", "CUSTOMER_VISITED") },
                                    enabled = isValidEngagementTransition(engagement.status, "RESPONDED") && isValidEngagementOutcome("RESPONDED", "CUSTOMER_VISITED")
                                )
                                CarefluxGhostButton(
                                    text = "Resolve",
                                    onClick = { viewModel.recordEngagementOutcome(engagement.id, "RESOLVED", "REFILL_COMPLETED") },
                                    enabled = isValidEngagementTransition(engagement.status, "RESOLVED") && isValidEngagementOutcome("RESOLVED", "REFILL_COMPLETED")
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CarefluxGhostButton(
                                    text = "Declined",
                                    onClick = { viewModel.recordEngagementOutcome(engagement.id, "RESPONDED", "REFILL_DECLINED") },
                                    enabled = isValidEngagementTransition(engagement.status, "RESPONDED") && isValidEngagementOutcome("RESPONDED", "REFILL_DECLINED")
                                )
                                CarefluxGhostButton(
                                    text = "Collected",
                                    onClick = { viewModel.recordEngagementOutcome(engagement.id, "RESOLVED", "MEDICATION_COLLECTED") },
                                    enabled = isValidEngagementTransition(engagement.status, "RESOLVED") && isValidEngagementOutcome("RESOLVED", "MEDICATION_COLLECTED")
                                )
                                CarefluxGhostButton(
                                    text = "Stock Resolved",
                                    onClick = { viewModel.recordEngagementOutcome(engagement.id, "RESOLVED", "STOCK_RESOLVED") },
                                    enabled = isValidEngagementTransition(engagement.status, "RESOLVED") && isValidEngagementOutcome("RESOLVED", "STOCK_RESOLVED")
                                )
                                CarefluxSecondaryButton(
                                    text = "Reschedule",
                                    onClick = { rescheduleEngagementId = engagement.id },
                                    enabled = isValidEngagementTransition(engagement.status, "RESCHEDULED") && isValidEngagementOutcome("RESCHEDULED", "RESCHEDULED")
                                )
                                CarefluxDestructiveButton(
                                    text = "Dismiss",
                                    onClick = { viewModel.recordEngagementOutcome(engagement.id, "DISMISSED", "OPPORTUNITY_DISMISSED") },
                                    enabled = isValidEngagementTransition(engagement.status, "DISMISSED") && isValidEngagementOutcome("DISMISSED", "OPPORTUNITY_DISMISSED")
                                )
                            }
                        }
                    }
                }
            }

            // Real Communication History Log
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Gateway Broadcast History", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurfaceVariant)
                    if (smsLogs.isNotEmpty()) {
                        CarefluxDestructiveButton(
                            text = "Clear History",
                            onClick = { viewModel.clearAllSmsLogs() },
                            icon = Icons.Filled.DeleteSweep,
                            modifier = Modifier.height(32.dp),
                            testTag = "clear_communication_history"
                        )
                    }
                }
            }

            if (smsLogs.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CarefluxTheme.colors.surface, RoundedCornerShape(12.dp))
                            .border(1.dp, CarefluxTheme.colors.outlineVariant, RoundedCornerShape(12.dp))
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.History, null, modifier = Modifier.size(36.dp), tint = CarefluxTheme.colors.onSurfaceVariant)
                            Text("No communication history recorded yet", fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurface, fontSize = 13.sp)
                            Text(
                                text = "Approved messages sent via the Communication Workspace will appear here with carrier delivery receipts.",
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                fontSize = 11.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(280.dp)
                            )
                        }
                    }
                }
            } else {
                items(smsLogs.sortedByDescending { it.timestamp }) { log ->
                    SmsLogListItem(log = log)
                }
            }
        }
    }

    if (rescheduleEngagementId != null) {
        AlertDialog(
            onDismissRequest = { rescheduleEngagementId = null },
            title = { Text("Reschedule engagement", style = CarefluxTheme.typography.sectionTitle) },
            text = {
                Text(
                    "Choose when this engagement should return for follow-up.",
                    style = CarefluxTheme.typography.bodySecondary
                )
            },
            confirmButton = {
                CarefluxButton(
                    text = "Tomorrow",
                    onClick = {
                        val id = rescheduleEngagementId
                        if (id != null) viewModel.recordEngagementOutcome(id, "RESCHEDULED", "RESCHEDULED", scheduledFor = System.currentTimeMillis() + 24L * 60L * 60L * 1000L)
                        rescheduleEngagementId = null
                    }
                )
            },
            dismissButton = {
                CarefluxSecondaryButton(
                    text = "In 7 days",
                    onClick = {
                        val id = rescheduleEngagementId
                        if (id != null) viewModel.recordEngagementOutcome(id, "RESCHEDULED", "RESCHEDULED", scheduledFor = System.currentTimeMillis() + 7L * 24L * 60L * 60L * 1000L)
                        rescheduleEngagementId = null
                    }
                )
            }
        )
    }

    // =============================================================
    // CUSTOMER PROFILE DIALOG
    if (selectedCustomer != null) {
        val customer = selectedCustomer!!
        val branchId = viewModel.getActiveBranchId()
        val customerMedications = customerMeds.filter {
            it.customerId == customer.id && (it.branchId.isBlank() || branchId.isBlank() || it.branchId == branchId)
        }
        val engagementTimeline = engagementRecords
            .filter { it.customerId == customer.id && it.branchId == branchId }
            .map { engagement ->
                CustomerTimelineEvent(
                    timestamp = engagement.lastEventAt,
                    title = "Engagement: " + engagement.status.replace("_", " ").lowercase().replaceFirstChar { ch -> ch.uppercase() },
                    detail = buildString {
                        append(engagement.title)
                        if (engagement.outcome != "NONE") {
                            append(" • ")
                            append(engagement.outcome.replace("_", " ").lowercase().replaceFirstChar { ch -> ch.uppercase() })
                        }
                        if (engagement.notes.isNotBlank()) append(" • ").append(engagement.notes)
                    },
                    icon = when {
                        engagement.outcome == "REFILL_COMPLETED" ||
                            engagement.outcome == "MEDICATION_COLLECTED" ||
                            engagement.status == "RESOLVED" -> Icons.Filled.TaskAlt
                        engagement.outcome == "CUSTOMER_RESPONDED" ||
                            engagement.status == "RESPONDED" -> Icons.Filled.Reply
                        engagement.status == "DELIVERED" -> Icons.Filled.CheckCircle
                        engagement.status == "DISMISSED" -> Icons.Filled.Block
                        else -> Icons.Filled.Chat
                    }
                )
            }

        val timeline = (customerMedications.map {
            CustomerTimelineEvent(
                timestamp = it.dateAdded,
                title = "Medication profile added",
                detail = "Medication profile entry",
                icon = Icons.Filled.Medication
            )
        } + engagementTimeline).sortedByDescending { it.timestamp }
        Dialog(onDismissRequest = { selectedCustomer = null }) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                shape = RoundedCornerShape(16.dp),
                color = CarefluxTheme.colors.background,
                tonalElevation = 2.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    CarefluxCustomerProfile(
                        customer = customer,
                        medications = customerMedications,
                        timeline = timeline,
                        onClose = { selectedCustomer = null }
                    )
                }
            }
        }
    }

    // STAGING COCKPIT DIALOG (Stage for Review)
    // =============================================================
    if (selectedOpportunity != null) {
        val opp = selectedOpportunity!!

        var templateText by remember(opp) { mutableStateOf(opp.defaultTemplate) }
        // Prefer the recommended channel only when at least one selected opportunity patient is eligible.
        var selectedChannel by remember {
            mutableStateOf(
                when {
                    opp.affectedCustomers.any { verifyChannelConsent(it, opp.recommendedChannel) } -> opp.recommendedChannel
                    opp.affectedCustomers.any { verifyChannelConsent(it, "WhatsApp") } -> "WhatsApp"
                    else -> "SMS"
                }
            )
        }

        // Managed patient selection
        var includedCustomerIds by remember(opp) {
            mutableStateOf(opp.affectedCustomers.associate { it.id to true })
        }

        // Real contact recency check (flags contacts within 7 days; no arbitrary positional block)
        val timeNow = System.currentTimeMillis()
        val sevenDaysMs = 7L * 24 * 60 * 60 * 1000L

        Dialog(
            onDismissRequest = { selectedOpportunity = null }
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CarefluxTheme.colors.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(
                                    modifier = Modifier
                                        .background(
                                            if (opp.category == OpportunityCategory.PATIENT) CarefluxTheme.colors.primary.copy(alpha = 0.15f) else SlateBackgroundLight,
                                            RoundedCornerShape(4.dp)
                                        )
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = opp.category.displayName.uppercase(Locale.ROOT),
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (opp.category == OpportunityCategory.PATIENT) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = opp.type.displayName,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = CarefluxTheme.colors.onSurface
                                )
                            }
                            Text(
                                text = "Stage Opportunity for Review",
                                style = CarefluxTheme.typography.sectionTitle,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        CarefluxIconButton(
                            onClick = { selectedOpportunity = null },
                            icon = Icons.Filled.Close,
                            contentDescription = "Dismiss",
                            tint = CarefluxTheme.colors.onSurfaceVariant,
                            testTag = "dismiss_stage_opportunity"
                        )
                    }

                    HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)

                    // Context Card: Affected Medication & Operational Impact
                    CarefluxCard(
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = SlateBackgroundLight,
                        borderColor = CarefluxTheme.colors.outlineVariant,
                        contentPadding = PaddingValues(0.dp),
                        testTag = "opportunity_context"
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    text = "${opp.affectedItem.name} ${opp.affectedItem.dosage}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = CarefluxTheme.colors.onSurface
                                )
                                Text(
                                    text = "${opp.affectedItem.stockQuantity} in stock",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (opp.affectedItem.isLowStock) WarningRed else CarefluxTheme.colors.primary
                                )
                            }
                            Text(
                                text = opp.triggerReason,
                                fontSize = 10.sp,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    }

                    // Channel Selector: Only real supported communication channels
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("COMMUNICATION CHANNEL", fontSize = 9.sp, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurfaceVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf("SMS", "WhatsApp").forEach { channel ->
                                val isSelected = selectedChannel == channel
                                val isChannelSupported = opp.affectedCustomers.any { verifyChannelConsent(it, channel) }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            when {
                                                isSelected -> CarefluxTheme.colors.primary.copy(alpha = 0.12f)
                                                !isChannelSupported -> SlateBackgroundLight.copy(alpha = 0.5f)
                                                else -> SlateBackgroundLight
                                            }
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.outlineVariant,
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .clickable(enabled = isChannelSupported) { selectedChannel = channel }
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Icon(
                                            imageVector = if (channel == "SMS") Icons.Filled.Sms else Icons.Filled.ChatBubble,
                                            contentDescription = null,
                                            tint = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Text(
                                            text = if (isChannelSupported) channel else "$channel (Unavailable)",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Message Template Editor
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("MESSAGE TEMPLATE", fontSize = 9.sp, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text("Dynamic tag: [Name]", fontSize = 8.sp, color = CarefluxTheme.colors.primary, fontWeight = FontWeight.Medium)
                        }
                        OutlinedTextField(
                            value = templateText,
                            onValueChange = { templateText = it },
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = TextStyle(fontSize = 11.sp, color = CarefluxTheme.colors.onSurface),
                            minLines = 2,
                            maxLines = 4,
                            shape = RoundedCornerShape(8.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                unfocusedContainerColor = SlateBackgroundLight,
                                focusedContainerColor = SlateBackgroundLight,
                                unfocusedBorderColor = CarefluxTheme.colors.outlineVariant,
                                focusedBorderColor = CarefluxTheme.colors.primary
                            )
                        )
                    }

                    // Target Audience & Eligibility / Consent Table
                    val selectedTargetCount = opp.affectedCustomers.count { includedCustomerIds[it.id] ?: true }
                    val eligibleTargetCount = opp.affectedCustomers.count {
                        (includedCustomerIds[it.id] ?: true) && verifyChannelConsent(it, selectedChannel)
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("PATIENT AUDIENCE & CONSENT", fontSize = 9.sp, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurfaceVariant)
                            Text("$selectedTargetCount of ${opp.affectedCustomers.size} selected", fontSize = 9.sp, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.primary)
                        }

                        CarefluxCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 130.dp),
                            containerColor = SlateBackgroundLight,
                            borderColor = CarefluxTheme.colors.outlineVariant,
                            contentPadding = PaddingValues(0.dp),
                            testTag = "patient_audience_consent"
                        ) {
                            if (opp.affectedCustomers.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("No specific patient profiles linked. This is an operational inventory action.", fontSize = 10.sp, color = CarefluxTheme.colors.onSurfaceVariant)
                                }
                            } else {
                                LazyColumn(modifier = Modifier.padding(4.dp)) {
                                    items(opp.affectedCustomers) { customer ->
                                        val isSelected = includedCustomerIds[customer.id] ?: true

                                        // Explicit channel-specific consent verification
                                        val hasChannelConsent = verifyChannelConsent(customer, selectedChannel)

                                        // Real channel-specific contact recency check (last 7 days)
                                        val isRecentlyContacted = isRecentlyContactedOnChannel(
                                            customerPhoneNumber = customer.phoneNumber,
                                            channel = selectedChannel,
                                            logs = smsLogs,
                                            currentTimeMs = timeNow,
                                            recencyWindowMs = sevenDaysMs
                                        )

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Checkbox(
                                                    checked = isSelected,
                                                    onCheckedChange = { isChecked ->
                                                        val map = includedCustomerIds.toMutableMap()
                                                        map[customer.id] = isChecked
                                                        includedCustomerIds = map
                                                    },
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Column {
                                                    Text(
                                                        text = customer.name,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = CarefluxTheme.colors.onSurface
                                                    )
                                                    Text(
                                                        text = customer.phoneNumber,
                                                        fontSize = 8.sp,
                                                        color = CarefluxTheme.colors.onSurfaceVariant
                                                    )
                                                }
                                            }

                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                if (isRecentlyContacted) {
                                                    Box(
                                                        modifier = Modifier
                                                            .background(PendingOrange.copy(alpha = 0.15f), RoundedCornerShape(4.dp))
                                                            .padding(horizontal = 4.dp, vertical = 1.dp)
                                                    ) {
                                                        Text("Contacted <7d", color = PendingOrange, fontSize = 7.sp, fontWeight = FontWeight.Medium)
                                                    }
                                                }

                                                Box(
                                                    modifier = Modifier
                                                        .background(
                                                            if (hasChannelConsent) OKGreenContainer else WarningRedContainerSoft,
                                                            RoundedCornerShape(4.dp)
                                                        )
                                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                                ) {
                                                    Text(
                                                        text = if (hasChannelConsent) "$selectedChannel Opt-in" else "No $selectedChannel Consent",
                                                        color = if (hasChannelConsent) OKGreenText else WarningRed,
                                                        fontSize = 7.sp,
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

                    // Estimate Disclaimer & Staging CTA
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            if (opp.estimatedValue != null) {
                                Text(
                                    text = opp.estimatedValueLabel ?: "ESTIMATED VALUE",
                                    fontSize = 7.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                                Text(
                                    text = formatPrice(opp.estimatedValue),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = CarefluxTheme.colors.primary
                                )
                            }
                        }

                        CarefluxButton(
                            text = if (eligibleTargetCount == selectedTargetCount) "Stage for Review" else "Stage " + eligibleTargetCount + " Eligible",
                            onClick = {
                                val branchId = viewModel.getActiveBranchId()
                                val userUid = viewModel.getCurrentUserUid()

                                if (branchId.isBlank() || userUid.isBlank()) {
                                    android.widget.Toast.makeText(
                                        context,
                                        "Authentication required: Active branch and verified user identity must be active.",
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                    return@CarefluxButton
                                }

                                val stagedDrafts = stageOpportunityForReview(
                                    opportunity = opp,
                                    selectedCustomerIds = includedCustomerIds,
                                    selectedChannel = selectedChannel,
                                    templateText = templateText,
                                    branchId = branchId,
                                    originatingUserUid = userUid
                                )

                                stagedDrafts.forEach { draft ->
                                    viewModel.saveCommunicationDraft(draft)
                                    draft.customerId?.let { customerId ->
                                        customers.firstOrNull { it.id == customerId }?.let { customer ->
                                            viewModel.createOrStageEngagement(
                                                customer = customer,
                                                opportunityId = opp.id,
                                                opportunityTitle = opp.title,
                                                opportunityType = opp.type.displayName,
                                                triggerReason = opp.triggerReason,
                                                recommendedAction = opp.recommendedAction,
                                                communicationDraftKey = draft.id,
                                                 occurrenceKey = opp.occurrenceKey
                                            )
                                        }
                                    }
                                }

                                lastStagedCount = stagedDrafts.size
                                lastStagedTitle = opp.title
                                selectedOpportunity = null
                                showStagingSuccessDialog = true
                            },
                            icon = Icons.Filled.Assignment,
                            enabled = eligibleTargetCount > 0,
                            modifier = Modifier.height(36.dp),
                            testTag = "stage_opportunity_for_review"
                        )
                    }
                }
            }
        }
    }

    // =============================================================
    // INVENTORY ACTION FEEDBACK
    // =============================================================
    if (inventoryActionMessage != null) {
        Dialog(onDismissRequest = { inventoryActionMessage = null }) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CarefluxTheme.colors.surface,
                modifier = Modifier.padding(16.dp),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Filled.TaskAlt,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.primary,
                        modifier = Modifier.size(32.dp)
                    )
                    Text(
                        "Inventory action",
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                        color = CarefluxTheme.colors.onSurface
                    )
                    Text(
                        inventoryActionMessage!!,
                        fontSize = 11.sp,
                        color = CarefluxTheme.colors.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    CarefluxButton(
                        text = "Done",
                        onClick = { inventoryActionMessage = null },
                        modifier = Modifier.fillMaxWidth(),
                        testTag = "engagement_inventory_action_done"
                    )
                }
            }
        }
    }

    // =============================================================
    // STAGED CONFIRMATION DIALOG
    // =============================================================
    if (showStagingSuccessDialog) {
        Dialog(onDismissRequest = { showStagingSuccessDialog = false }) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CarefluxTheme.colors.surface,
                modifier = Modifier.padding(16.dp),
                border = BorderStroke(1.dp, CarefluxTheme.colors.primary)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .background(OKGreenContainer, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.Check, "Success", tint = CarefluxTheme.colors.primary, modifier = Modifier.size(24.dp))
                    }

                    Text("Staged for Pharmacist Review", fontWeight = FontWeight.Medium, fontSize = 14.sp, color = CarefluxTheme.colors.onSurface)

                    Text(
                        text = "Staged $lastStagedCount message(s) for '$lastStagedTitle' as Drafts in the Communication Workspace. In accordance with clinical governance, patient communications require licensed pharmacist review and approval prior to transmission.",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurfaceVariant,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center
                    )

                    if (onNavigateToWorkspace != null) {
                        CarefluxButton(
                            text = "Open Communication Workspace",
                            onClick = {
                                showStagingSuccessDialog = false
                                onNavigateToWorkspace()
                            },
                            icon = Icons.Filled.Launch,
                            modifier = Modifier.fillMaxWidth().height(36.dp),
                            testTag = "staging_open_workspace"
                        )

                        CarefluxSecondaryButton(
                            text = "Done",
                            onClick = { showStagingSuccessDialog = false },
                            modifier = Modifier.fillMaxWidth().height(36.dp),
                            testTag = "staging_done"
                        )

                    }
                }
            }
        }
    }
}

// =============================================================
// COMPOSABLE CARDS & COMPONENTS
// =============================================================

@Composable
fun OpportunityItemCard(
    opportunity: PharmacyOpportunity,
    formatPrice: (Double) -> String,
    onStageClick: () -> Unit,
    onCustomerClick: (Customer) -> Unit
) {
    CarefluxCard(
        modifier = Modifier.fillMaxWidth(),
        borderColor = CarefluxTheme.colors.outlineVariant,
        contentPadding = PaddingValues(0.dp),
        testTag = "opportunity_item_card"
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Top Row: Category, Type & Timing Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // Category Badge
                    Box(
                        modifier = Modifier
                            .background(
                                if (opportunity.category == OpportunityCategory.PATIENT) CarefluxTheme.colors.primary.copy(alpha = 0.15f) else SlateBackgroundLight,
                                RoundedCornerShape(4.dp)
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = opportunity.category.displayName.uppercase(Locale.ROOT),
                            color = if (opportunity.category == OpportunityCategory.PATIENT) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    // Priority beacon
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(
                                when {
                                    opportunity.priorityScore >= 90 -> WarningRed
                                    opportunity.priorityScore >= 75 -> PendingOrange
                                    else -> CarefluxTheme.colors.primary
                                },
                                CircleShape
                            )
                    )

                    Text(
                        text = opportunity.type.displayName,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )
                }

                // Timing / Status Pill
                Box(
                    modifier = Modifier
                        .background(SlateBackgroundLight, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = opportunity.timingLabel,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }

            // Title
            Text(
                text = opportunity.title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurface
            )

            // Reason & Impact (WHAT & WHY)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Trigger: ${opportunity.triggerReason}",
                    fontSize = 10.sp,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    lineHeight = 14.sp
                )
                Text(
                    text = "Impact: ${opportunity.clinicalOrOperationalImpact}",
                    fontSize = 10.sp,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    lineHeight = 14.sp
                )
            }

            // Engagement lifecycle state
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("ENGAGEMENT", fontSize = 8.sp, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurfaceVariant)
                Box(
                    modifier = Modifier
                        .background(CarefluxTheme.colors.primary.copy(alpha = 0.10f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        opportunity.engagementStatus.displayName.uppercase(Locale.ROOT),
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.primary
                    )
                }
                if (opportunity.engagementOutcome != EngagementOutcome.NONE) {
                    Text(
                        opportunity.engagementOutcome.displayName,
                        fontSize = 8.sp,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }

            // Who is affected
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Filled.Group, null, modifier = Modifier.size(11.dp), tint = CarefluxTheme.colors.onSurfaceVariant)
                Text(
                    text = opportunity.affectedWho,
                    fontSize = 9.sp,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    fontWeight = FontWeight.Medium
                )
            }

            if (opportunity.category == OpportunityCategory.PATIENT && opportunity.affectedCustomers.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Person, contentDescription = null, modifier = Modifier.size(14.dp), tint = CarefluxTheme.colors.primary)
                    Text("Customer context", fontSize = 9.sp, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurfaceVariant)
                    opportunity.affectedCustomers.take(2).forEach { customer ->
                        AssistChip(
                            onClick = { onCustomerClick(customer) },
                            label = { Text(customer.name.ifBlank { "Customer" }, fontSize = 9.sp, maxLines = 1) },
                            leadingIcon = { Icon(Icons.Filled.PersonOutline, contentDescription = null, modifier = Modifier.size(12.dp)) },
                            modifier = Modifier.height(30.dp)
                        )
                    }
                    if (opportunity.affectedCustomers.size > 2) {
                        Text("+" + (opportunity.affectedCustomers.size - 2), fontSize = 9.sp, color = CarefluxTheme.colors.onSurfaceVariant)
                    }
                }
            }

            HorizontalDivider(color = CarefluxTheme.colors.outlineVariant.copy(alpha = 0.5f))

            // Footer: Recommended Action & CTA
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Estimated value if available
                if (opportunity.estimatedValue != null) {
                    Column {
                        Text(
                            text = (opportunity.estimatedValueLabel ?: "ESTIMATED VALUE").uppercase(Locale.ROOT),
                            fontSize = 7.sp,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                        Text(
                            text = formatPrice(opportunity.estimatedValue),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.primary
                        )
                    }
                } else {
                    Text(
                        text = "Clinical Continuity Alert",
                        fontSize = 9.sp,
                        color = CarefluxTheme.colors.onSurfaceVariant,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (opportunity.requiresCommunication) {
                    CarefluxSecondaryButton(
                        text = "Stage for Review",
                        onClick = onStageClick,
                        icon = Icons.Filled.ChevronRight,
                        modifier = Modifier.height(32.dp),
                        testTag = "engagement_stage_for_review"
                    )
                } else {
                    CarefluxButton(
                        text = "Review action",
                        icon = Icons.Filled.TaskAlt,
                        onClick = onStageClick,
                        testTag = "engagement_inventory_action_button"
                    )
                }
            }
        }
    }
}

@Composable
fun StagedDraftListItem(
    draft: CommunicationDraftItem,
    onOpenWorkspace: (() -> Unit)?
) {
    val formatter = remember { SimpleDateFormat("MMM dd • HH:mm", Locale.getDefault()) }
    val formattedDate = formatter.format(Date(draft.createdAt))

    CarefluxCard(
        modifier = Modifier.fillMaxWidth(),
        borderColor = CarefluxTheme.colors.outlineVariant,
        contentPadding = PaddingValues(0.dp),
        testTag = "staged_draft_item"
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = draft.customerName.ifBlank { "Patient (${draft.phoneNumber})" },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )
                    Box(
                        modifier = Modifier
                            .background(CarefluxTheme.colors.primary.copy(alpha = 0.1f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Text(draft.channel, color = CarefluxTheme.colors.primary, fontSize = 8.sp, fontWeight = FontWeight.Medium)
                    }
                }

                // Status Badge
                Box(
                    modifier = Modifier
                        .background(
                            when (draft.status) {
                                CommunicationStatus.DRAFT -> SlateBackgroundLight
                                CommunicationStatus.AWAITING_APPROVAL -> PendingOrange.copy(alpha = 0.15f)
                                CommunicationStatus.APPROVED -> OKGreenContainer
                                CommunicationStatus.QUEUED -> CarefluxTheme.colors.primary.copy(alpha = 0.15f)
                                else -> SlateBackgroundLight
                            },
                            RoundedCornerShape(4.dp)
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = draft.status.displayName,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Medium,
                        color = when (draft.status) {
                            CommunicationStatus.DRAFT -> CarefluxTheme.colors.onSurfaceVariant
                            CommunicationStatus.AWAITING_APPROVAL -> PendingOrange
                            CommunicationStatus.APPROVED -> OKGreenText
                            CommunicationStatus.QUEUED -> CarefluxTheme.colors.primary
                            else -> CarefluxTheme.colors.onSurfaceVariant
                        }
                    )
                }
            }

            Text(
                text = draft.messageContent,
                fontSize = 10.sp,
                color = CarefluxTheme.colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Staged: $formattedDate • Type: ${draft.messageType}",
                    fontSize = 8.sp,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )

                if (onOpenWorkspace != null) {
                    Text(
                        text = "Review in Workspace →",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.primary,
                        modifier = Modifier.clickable { onOpenWorkspace() }
                    )
                }
            }
        }
    }
}

@Composable
fun OperationalMetricCard(
    label: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    modifier: Modifier = Modifier
) {
    CarefluxCard(
        modifier = modifier,
        borderColor = CarefluxTheme.colors.outlineVariant,
        contentPadding = PaddingValues(0.dp),
        testTag = "operational_metric_card"
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(label, fontSize = 8.sp, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurfaceVariant, maxLines = 1)
                Icon(icon, null, tint = tint, modifier = Modifier.size(10.dp))
            }
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.onSurface)
        }
    }
}

@Composable
fun SmsLogListItem(log: OutboundSmsLog) {
    val formatter = remember { SimpleDateFormat("HH:mm • MMM dd", Locale.getDefault()) }
    val formattedDate = formatter.format(Date(log.timestamp))

    CarefluxCard(
        modifier = Modifier.fillMaxWidth(),
        borderColor = CarefluxTheme.colors.outlineVariant.copy(alpha = 0.5f),
        contentPadding = PaddingValues(0.dp),
        testTag = "sms_log_item"
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Phone: ${log.recipientPhone}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface
                    )
                    Text(
                        text = formattedDate,
                        fontSize = 8.sp,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = log.messageContent,
                    fontSize = 10.sp,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                modifier = Modifier
                    .background(
                        when {
                            log.deliveryStatus.equals("Delivered", ignoreCase = true) -> OKGreenContainer
                            log.deliveryStatus.equals("Failed", ignoreCase = true) -> WarningRedContainerSoft
                            else -> SlateBackgroundLight
                        },
                        RoundedCornerShape(4.dp)
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = log.deliveryStatus,
                    color = when {
                        log.deliveryStatus.equals("Delivered", ignoreCase = true) -> OKGreenText
                        log.deliveryStatus.equals("Failed", ignoreCase = true) -> WarningRed
                        else -> CarefluxTheme.colors.onSurfaceVariant
                    },
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/**
 * Pure, deterministic domain function for generating pharmacy engagement opportunities.
 * Strictly branch-safe and backed by real database models (no synthetic fallbacks or mock data).
 */
fun generatePharmacyOpportunities(
    inventory: List<InventoryItem>,
    batches: List<InventoryBatch> = emptyList(),
    customers: List<Customer>,
    customerMeds: List<CustomerMedication>,
    currentTimeMs: Long = System.currentTimeMillis()
): List<PharmacyOpportunity> {
    val list = mutableListOf<PharmacyOpportunity>()
    val oneDayMs = 24L * 60 * 60 * 1000L
    val sevenDaysMs = 7L * oneDayMs
    val ninetyDaysMs = 90L * oneDayMs

    // Index inventory by ID for branch-safe lookup
    val inventoryById = inventory.associateBy { it.id }
    val activeBatches = batches.filter { it.status == BatchStatus.ACTIVE && it.stockQuantity > 0 }

    // -------------------------------------------------------------
    // PATIENT OPPORTUNITIES: Refill Due & Overdue Refills
    // -------------------------------------------------------------
    val dueMedications = customerMeds.filter { med ->
        med.nextRefillDate in 1L..(currentTimeMs + sevenDaysMs)
    }

    // Group by inventoryItemId if available, or normalized medication name
    val dueByMedKey = dueMedications.groupBy { med ->
        if (med.inventoryItemId > 0) "item_${med.inventoryItemId}" else "name_${med.medicationName.trim().lowercase(Locale.ROOT)}"
    }

    dueByMedKey.forEach { (_, medsGroup) ->
        val repMed = medsGroup.first()

        // Branch-safe matching: require strict branch alignment if item exists
        val matchedItem = inventoryById[repMed.inventoryItemId]
            ?: inventory.find {
                it.name.trim().equals(repMed.medicationName.trim(), ignoreCase = true) &&
                repMed.branchId.isNotBlank() && it.branchId.isNotBlank() && it.branchId == repMed.branchId
            }

        // Truthful constraint: Only generate opportunity if real matched inventory item exists in the pharmacy catalog
        if (matchedItem != null && matchedItem.branchId.isNotBlank() && repMed.branchId.isNotBlank() && matchedItem.branchId == repMed.branchId) {
            val patientIds = medsGroup.map { it.customerId }.distinct()
            val targetedPatients = customers.filter { patient ->
                patientIds.contains(patient.id) &&
                patient.branchId.isNotBlank() && matchedItem.branchId.isNotBlank() && patient.branchId == matchedItem.branchId
            }

            if (targetedPatients.isNotEmpty()) {
                val isOverdue = medsGroup.any { it.nextRefillDate < currentTimeMs }
                val earliestDate = medsGroup.minOf { it.nextRefillDate }
                val timing = if (earliestDate < currentTimeMs) {
                    val daysOver = ((currentTimeMs - earliestDate) / oneDayMs).coerceAtLeast(1)
                    "Overdue by ${daysOver}d"
                } else {
                    val daysDue = ((earliestDate - currentTimeMs) / oneDayMs).coerceAtLeast(0)
                    if (daysDue == 0L) "Due today" else "Due in ${daysDue}d"
                }

                val type = if (isOverdue) OpportunityType.OVERDUE_REFILL else OpportunityType.REFILL_DUE
                val title = if (isOverdue) "Overdue Refill: ${matchedItem.name}" else "Refill Due: ${matchedItem.name}"
                val estRevenue = targetedPatients.sumOf { p ->
                    medsGroup.find { it.customerId == p.id }?.cost?.takeIf { it > 0.0 } ?: matchedItem.price
                }

                list.add(
                    PharmacyOpportunity(
                        id = "refill_${matchedItem.id}_${repMed.id}",
                        occurrenceKey = "refill_${matchedItem.id}_${repMed.id}_${earliestDate / oneDayMs}",
                        title = title,
                        category = OpportunityCategory.PATIENT,
                        type = type,
                        triggerReason = "Refill schedule indicates ${targetedPatients.size} patient(s) due or overdue for medication continuation.",
                        clinicalOrOperationalImpact = "Continuous pharmacotherapy prevents lapse in chronic illness control and reduces complication risks.",
                        affectedWho = "${targetedPatients.size} patient(s) taking ${matchedItem.name}",
                        affectedItem = matchedItem,
                        affectedCustomers = targetedPatients,
                        timingLabel = timing,
                        recommendedAction = "Review prescription adherence and stage refill advisory for pharmacist approval.",
                        defaultTemplate = "Hello [Name], this is Careflux Pharmacy regarding your medication ${matchedItem.name} (${matchedItem.dosage}). Please contact us or visit to review your refill schedule.",
                        recommendedChannel = "SMS",
                        estimatedValue = if (estRevenue > 0.0) estRevenue else null,
                        estimatedValueLabel = "Estimated opportunity value",
                        priorityScore = 95 + (if (isOverdue) 10 else 0) + targetedPatients.size,
                        requiresCommunication = true
                    )
                )
            }
        }
    }

    // -------------------------------------------------------------
    // PATIENT OPPORTUNITIES: Medication RestOCKED for Waiting Patients
    // Strictly truthful: require actual replenishment evidence (receivedAt > 0 or dateReceived within 30 days)
    // Generic item.lastUpdated is NOT proof of replenishment and must not be used as fallback.
    // -------------------------------------------------------------
    val thirtyDaysAgoMs = currentTimeMs - (30L * oneDayMs)
    val restockedItems = inventory.filter { item ->
        val hasStock = !item.isLowStock && item.stockQuantity > item.minRequiredStock && item.stockQuantity > 0
        if (!hasStock) return@filter false

        // Check if active batches reflect authoritative recent receipt
        activeBatches.any { b ->
            b.inventoryItemId == item.id && (
                (b.receivedAt in (thirtyDaysAgoMs + 1)..currentTimeMs) ||
                (b.dateReceived in (thirtyDaysAgoMs + 1)..currentTimeMs)
            )
        }
    }

    restockedItems.forEach { item ->
        val waitingPatientIds = customerMeds
            .filter { med ->
                (med.inventoryItemId == item.id || med.medicationName.trim().equals(item.name.trim(), ignoreCase = true)) &&
                item.branchId.isNotBlank() && med.branchId.isNotBlank() && med.branchId == item.branchId
            }
            .map { it.customerId }
            .distinct()

        val targets = customers.filter { cust ->
            waitingPatientIds.contains(cust.id) &&
            item.branchId.isNotBlank() && cust.branchId.isNotBlank() && cust.branchId == item.branchId
        }

        if (targets.isNotEmpty()) {
            list.add(
                PharmacyOpportunity(
                    id = "restock_${item.id}",
                    occurrenceKey = "restock_${item.id}_${activeBatches.filter { b -> b.inventoryItemId == item.id }.maxOfOrNull { maxOf(it.receivedAt, it.dateReceived) } ?: 0L}",
                    title = "Restock Availability: ${item.name}",
                    category = OpportunityCategory.PATIENT,
                    type = OpportunityType.MEDICATION_RESTOCKED,
                    triggerReason = "${item.name} stock has been replenished (${item.stockQuantity} units available).",
                    clinicalOrOperationalImpact = "Patients awaiting supply can now resume or refill their prescribed treatments.",
                    affectedWho = "${targets.size} registered patient(s) prescribed this medication",
                    affectedItem = item,
                    affectedCustomers = targets,
                    timingLabel = "In Stock (${item.stockQuantity} units)",
                    recommendedAction = "Stage restock notification for pharmacist review to prompt timely collection.",
                    defaultTemplate = "Hello [Name], your prescribed medication ${item.name} (${item.dosage}) is back in stock at Careflux Pharmacy. Contact us to reserve your pickup.",
                    recommendedChannel = "SMS",
                    estimatedValue = if (item.price > 0.0) targets.size * item.price else null,
                    estimatedValueLabel = "Estimated opportunity value",
                    priorityScore = 85 + targets.size,
                    requiresCommunication = true
                )
            )
        }
    }

    // -------------------------------------------------------------
    // INVENTORY OPPORTUNITIES: Near-Expiry Risk
    // Batch-level precision when InventoryBatch records exist; fallback to item expiryDate
    // -------------------------------------------------------------
    if (activeBatches.isNotEmpty()) {
        val nearExpiryBatches = activeBatches.filter { batch ->
            batch.expiryDate in 1L..(currentTimeMs + ninetyDaysMs) && batch.stockQuantity > 0
        }

        // Group by inventoryItemId
        nearExpiryBatches.groupBy { it.inventoryItemId }.forEach { (itemId, batchGroup) ->
            val item = inventoryById[itemId]
            if (item != null) {
                val totalExpiringUnits = batchGroup.sumOf { it.stockQuantity }
                val earliestExpiry = batchGroup.minOf { it.expiryDate }
                val daysRemaining = ((earliestExpiry - currentTimeMs) / oneDayMs).coerceAtLeast(1)
                val batchNumbers = batchGroup.map { it.batchNumber.ifBlank { "N/A" } }.distinct().joinToString(", ")

                val relevantPatients = customers.filter { cust ->
                    item.branchId.isNotBlank() && cust.branchId.isNotBlank() && cust.branchId == item.branchId &&
                    customerMeds.any { med ->
                        med.customerId == cust.id &&
                        med.branchId.isNotBlank() && med.branchId == item.branchId &&
                        (med.inventoryItemId == item.id || med.medicationName.trim().equals(item.name.trim(), ignoreCase = true))
                    }
                }

                val valueAtRisk = totalExpiringUnits * item.price
                list.add(
                    PharmacyOpportunity(
                        id = "expiry_${item.id}",
                        occurrenceKey = "expiry_${item.id}_${earliestExpiry / oneDayMs}",
                        title = "Near Expiry: ${item.name} ${item.dosage}",
                        category = OpportunityCategory.INVENTORY,
                        type = OpportunityType.NEAR_EXPIRY,
                        triggerReason = "$totalExpiringUnits units across batch(es) [$batchNumbers] approaching expiration in $daysRemaining days.",
                        clinicalOrOperationalImpact = "Unused stock risks expiration, resulting in clinical write-off and financial loss.",
                        affectedWho = "Pharmacy inventory ($totalExpiringUnits units) and ${relevantPatients.size} patient(s) in profile",
                        affectedItem = item,
                        affectedCustomers = relevantPatients,
                        timingLabel = "Expires in ${daysRemaining}d",
                        recommendedAction = if (relevantPatients.isNotEmpty()) {
                            "Stage adherence advisory to active patients or prioritize FEFO dispensing at the counter."
                        } else {
                            "Enforce FEFO dispensing at POS or arrange supplier return/credit where eligible."
                        },
                        defaultTemplate = "Hello [Name], care check-in from Careflux Pharmacy regarding your maintenance ${item.name} (${item.dosage}). Please consult our pharmacist regarding your current therapy schedule.",
                        recommendedChannel = "SMS",
                        estimatedValue = if (valueAtRisk > 0.0) valueAtRisk else null,
                        estimatedValueLabel = "Estimated stock value at risk",
                        priorityScore = (90 - daysRemaining.toInt()).coerceAtLeast(30),
                        requiresCommunication = relevantPatients.isNotEmpty()
                    )
                )
            }
        }
    } else {
        val nearExpiryItems = inventory.filter {
            it.expiryDate in 1L..(currentTimeMs + ninetyDaysMs) && it.stockQuantity > 0
        }
        nearExpiryItems.forEach { item ->
            val daysRemaining = ((item.expiryDate - currentTimeMs) / oneDayMs).coerceAtLeast(1)
            val relevantPatients = customers.filter { cust ->
                item.branchId.isNotBlank() && cust.branchId.isNotBlank() && cust.branchId == item.branchId &&
                customerMeds.any { med ->
                    med.customerId == cust.id &&
                    med.branchId.isNotBlank() && med.branchId == item.branchId &&
                    (med.inventoryItemId == item.id || med.medicationName.trim().equals(item.name.trim(), ignoreCase = true))
                }
            }

            val valueAtRisk = item.stockQuantity * item.price
            list.add(
                PharmacyOpportunity(
                    id = "expiry_${item.id}",
                    occurrenceKey = "expiry_${item.id}_${item.expiryDate / oneDayMs}",
                    title = "Near Expiry: ${item.name} ${item.dosage}",
                    category = OpportunityCategory.INVENTORY,
                    type = OpportunityType.NEAR_EXPIRY,
                    triggerReason = "${item.stockQuantity} units approaching expiration in $daysRemaining days (Batch: ${item.batchNumber.ifBlank { "N/A" }}).",
                    clinicalOrOperationalImpact = "Unused stock risks expiration, resulting in clinical write-off and financial loss.",
                    affectedWho = "Pharmacy inventory (${item.stockQuantity} units) and ${relevantPatients.size} patient(s) in profile",
                    affectedItem = item,
                    affectedCustomers = relevantPatients,
                    timingLabel = "Expires in ${daysRemaining}d",
                    recommendedAction = if (relevantPatients.isNotEmpty()) {
                        "Stage adherence advisory to active patients or prioritize FEFO dispensing at the counter."
                    } else {
                        "Enforce FEFO dispensing at POS or arrange supplier return/credit where eligible."
                    },
                    defaultTemplate = "Hello [Name], care check-in from Careflux Pharmacy regarding your maintenance ${item.name} (${item.dosage}). Please consult our pharmacist regarding your current therapy schedule.",
                    recommendedChannel = "SMS",
                    estimatedValue = if (valueAtRisk > 0.0) valueAtRisk else null,
                    estimatedValueLabel = "Estimated stock value at risk",
                    priorityScore = (90 - daysRemaining.toInt()).coerceAtLeast(30),
                    requiresCommunication = relevantPatients.isNotEmpty()
                )
            )
        }
    }

    // -------------------------------------------------------------
    // INVENTORY OPPORTUNITIES: Stockout Continuity Risk (Low Stock & Zero Stock)
    // -------------------------------------------------------------
    val stockoutRiskItems = inventory.filter { item ->
        (item.isLowStock || item.stockQuantity <= item.minRequiredStock) && item.stockQuantity >= 0 && item.minRequiredStock > 0
    }
    stockoutRiskItems.forEach { item ->
        val activePatients = customers.filter { cust ->
            item.branchId.isNotBlank() && cust.branchId.isNotBlank() && cust.branchId == item.branchId &&
            customerMeds.any { med ->
                med.customerId == cust.id &&
                med.branchId.isNotBlank() && med.branchId == item.branchId &&
                (med.inventoryItemId == item.id || med.medicationName.trim().equals(item.name.trim(), ignoreCase = true))
            }
        }

        val triggerText = if (item.stockQuantity == 0) {
            "Zero balance: 0 units in stock (reorder minimum: ${item.minRequiredStock}). Stockout in effect."
        } else {
            "Critically low balance: ${item.stockQuantity} units left (reorder minimum: ${item.minRequiredStock})."
        }

        val timing = if (item.stockQuantity == 0) "Stockout (0 units)" else "Critical: ${item.stockQuantity} units"

        list.add(
            PharmacyOpportunity(
                id = "lowstock_${item.id}",
                occurrenceKey = "lowstock_${item.id}_${if (item.stockQuantity == 0) "ZERO" else "LOW"}_${item.lastReconciledAt}",
                title = "Stockout Risk: ${item.name}",
                category = OpportunityCategory.INVENTORY,
                type = OpportunityType.STOCKOUT_RISK,
                triggerReason = triggerText,
                clinicalOrOperationalImpact = "Imminent or active stockout prevents fulfilling prescriptions for active patients.",
                affectedWho = "${activePatients.size} patient(s) on active regimen and pharmacy reserve",
                affectedItem = item,
                affectedCustomers = activePatients,
                timingLabel = timing,
                recommendedAction = "Place reorder with distributor and notify affected patients for timely reserve.",
                defaultTemplate = "Hello [Name], your maintenance medication ${item.name} currently has limited stock at Careflux Pharmacy. Contact us if you need your refill reserved.",
                recommendedChannel = "SMS",
                estimatedValue = if (activePatients.isNotEmpty() && item.price > 0.0) activePatients.size * item.price else null,
                estimatedValueLabel = "Estimated opportunity value",
                priorityScore = if (item.stockQuantity == 0) 96 else 92,
                requiresCommunication = activePatients.isNotEmpty()
            )
        )
    }

    // -------------------------------------------------------------
    // INVENTORY OPPORTUNITIES: Overstock Working Capital Surplus
    // -------------------------------------------------------------
    val overstockItems = inventory.filter {
        it.stockQuantity > (it.minRequiredStock * 3) && it.stockQuantity > 30 && it.minRequiredStock > 0
    }
    overstockItems.take(5).forEach { item ->
        val excessUnits = item.stockQuantity - item.minRequiredStock
        val excessValue = excessUnits * item.price
        list.add(
            PharmacyOpportunity(
                id = "overstock_${item.id}",
                title = "Overstock Surplus: ${item.name}",
                category = OpportunityCategory.INVENTORY,
                type = OpportunityType.OVERSTOCK_SURPLUS,
                triggerReason = "Holding ${item.stockQuantity} units (${excessUnits} units above reorder threshold).",
                clinicalOrOperationalImpact = "Excess holding ties up operational working capital and elevates shelf-life exposure.",
                affectedWho = "Pharmacy operational capital",
                affectedItem = item,
                affectedCustomers = emptyList(),
                timingLabel = "Surplus: ${item.stockQuantity} units",
                recommendedAction = "Review reorder minimums or adjust dispensing prioritization for chronic care.",
                defaultTemplate = "",
                recommendedChannel = "SMS",
                estimatedValue = if (excessValue > 0.0) excessValue else null,
                estimatedValueLabel = "Estimated surplus capital",
                priorityScore = 45,
                requiresCommunication = false
            )
        )
    }

    // -------------------------------------------------------------
    // INVENTORY OPPORTUNITIES: Dormant / Slow-Moving Inventory
    // -------------------------------------------------------------
    val dormantItems = inventory.filter {
        it.totalSoldQuantity == 0 && it.stockQuantity > 15 && it.lastSoldDate == 0L
    }
    dormantItems.take(5).forEach { item ->
        val tiedCapital = item.stockQuantity * item.price
        list.add(
            PharmacyOpportunity(
                id = "dormant_${item.id}",
                title = "Dormant Inventory: ${item.name}",
                category = OpportunityCategory.INVENTORY,
                type = OpportunityType.SLOW_MOVING,
                triggerReason = "Zero dispensations recorded with ${item.stockQuantity} units sitting in stock.",
                clinicalOrOperationalImpact = "Stagnant inventory risks expiration without benefiting patient community.",
                affectedWho = "Pharmacy stock movement",
                affectedItem = item,
                affectedCustomers = emptyList(),
                timingLabel = "0 dispensations",
                recommendedAction = "Review formulary suitability or consult prescribing clinicians regarding availability.",
                defaultTemplate = "",
                recommendedChannel = "SMS",
                estimatedValue = if (tiedCapital > 0.0) tiedCapital else null,
                estimatedValueLabel = "Estimated capital tied up",
                priorityScore = 40,
                requiresCommunication = false
            )
        )
    }

    // Truthful empty state: return sorted by priorityScore
    return list.sortedByDescending { it.priorityScore }
}

/**
 * Production Stage for Review helper function.
 * Converts affected customers into governed CommunicationDraftItem instances with DRAFT status,
 * strictly tagged with active branchId, user identity, and the user-selected communication channel.
 *
 * CRITICAL ENFORCEMENT: Enforces customer channel consent before generating a draft.
 * Unauthorized customer/channel combinations are filtered out and will NOT produce CommunicationDraftItem records.
 * Unknown or unsupported communication channels produce 0 drafts.
 */
fun stageOpportunityForReview(
    opportunity: PharmacyOpportunity,
    selectedCustomerIds: Map<Int, Boolean>,
    selectedChannel: String,
    templateText: String,
    branchId: String,
    originatingUserUid: String
): List<CommunicationDraftItem> {
    if (branchId.isBlank() || originatingUserUid.isBlank()) {
        return emptyList()
    }

    val targetsToStage = opportunity.affectedCustomers.filter { customer ->
        // Only stage customers explicitly selected (or if map contains id mapped to true)
        val isUserSelected = selectedCustomerIds[customer.id] == true
        val isChannelAuthorized = verifyChannelConsent(customer, selectedChannel)
        isUserSelected && isChannelAuthorized
    }

    return targetsToStage.map { customer ->
        val customized = templateText.replace("[Name]", customer.name)
        val cleanPhone = com.example.util.CarefluxMessagingManager.sanitizeE164Phone(customer.phoneNumber)
        val txId = "TX_${UUID.randomUUID().toString().take(12)}"
        val globalId = "MSG_${UUID.randomUUID().toString().take(12)}"

        CommunicationDraftItem(
            id = "DRAFT_OPP_${UUID.randomUUID().toString().take(10)}",
            globalId = globalId,
            clientTransactionId = txId,
            branchId = branchId,
            originatingUserUid = originatingUserUid,
            customerId = customer.id,
            customerName = customer.name,
            phoneNumber = cleanPhone,
            messageContent = customized,
            channel = selectedChannel, // Dynamic! Respects user selection!
            messageType = opportunity.type.name,
            status = CommunicationStatus.DRAFT // Governed! Enters as DRAFT
        )
    }
}

/**
 * Verifies whether a customer has valid consent for the given communication channel.
 *
 * Semantics in CAREflux:
 * - "SMS": Authorized if customer.consentSmsRefills is true.
 * - "WhatsApp": Authorized only when the patient's explicit `consentWhatsApp` field is true.
 *   Legacy patients default to false and must be explicitly opted in.
 * - Unknown or unsupported channels: Returns false (fail closed).
 */
fun verifyChannelConsent(customer: Customer, channel: String): Boolean {
    return when (channel) {
        "SMS" -> customer.consentSmsRefills
        "WhatsApp" -> customer.consentWhatsApp
        else -> false
    }
}

/**
 * Evaluates whether a customer was recently contacted via the specific communication channel within the given cutoff period.
 */
fun isRecentlyContactedOnChannel(
    customerPhoneNumber: String,
    channel: String,
    logs: List<OutboundSmsLog>,
    currentTimeMs: Long = System.currentTimeMillis(),
    recencyWindowMs: Long = 7L * 24 * 60 * 60 * 1000L
): Boolean {
    val cleanPhone = com.example.util.CarefluxMessagingManager.sanitizeE164Phone(customerPhoneNumber)
    val recentLog = logs
        .filter { it.recipientPhone == cleanPhone && it.channel.equals(channel, ignoreCase = true) }
        .maxByOrNull { it.timestamp }
    return recentLog != null && (currentTimeMs - recentLog.timestamp) < recencyWindowMs
}


