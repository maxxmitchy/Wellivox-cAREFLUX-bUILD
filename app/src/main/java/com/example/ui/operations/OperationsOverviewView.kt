package com.example.ui.operations

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.OperationTask
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.components.operations.CarefluxTaskCard
import com.example.ui.components.operations.OperationTaskState
import com.example.ui.components.operations.resolveEffectiveState
import com.example.ui.components.operations.requiresVerification
import com.example.ui.theme.AppThemeManager
import com.example.ui.theme.CarefluxTheme
import com.example.ui.theme.TealPrimary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.flowOf

/**
 * Concise operational landing surface answering:
 * - What needs attention?
 * - What is assigned to me?
 * - What is overdue?
 * - What requires verification?
 * - What requires approval?
 * - What operational work is unresolved?
 */
@Composable
fun OperationsOverviewView(
    tasks: List<OperationTask>,
    customers: List<com.example.data.Customer> = emptyList(),
    onNavigateToPatient: ((com.example.data.Customer) -> Unit)? = null,
    activeStaffName: String,
    currentUserId: String?,
    isManager: Boolean,
    lastColdChainTemp: Float?,
    lastColdChainUnit: String?,
    lastColdChainTimeMs: Long?,
    reconciledRatio: Float,
    unreconciledCount: Int,
    totalInventoryCount: Int = 0,
    isBranchAssigned: Boolean = true,
    onNavigateToSubTab: (OperationsSubTab) -> Unit,
    onOpenColdChainDialog: () -> Unit,
    onTriggerAuditTasks: () -> Unit,
    onClaimTask: (OperationTask) -> Unit,
    onVerifyComplianceTask: (OperationTask) -> Unit,
    onApproveTask: (OperationTask) -> Unit,
    onRejectTask: ((OperationTask) -> Unit)? = null,
    onReassignTask: ((OperationTask) -> Unit)? = null,
    onEscalateTask: ((OperationTask) -> Unit)? = null,
    onDeleteTask: (OperationTask) -> Unit,
    onAddToOrderTask: ((OperationTask) -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: com.example.ui.PharmacyViewModel? = null
) {
    val emptyInventoryItems = remember { flowOf(emptyList<com.example.data.InventoryItem>()) }
    val emptyInventoryBatches = remember { flowOf(emptyList<com.example.data.InventoryBatch>()) }
    val inventoryItems by (viewModel?.inventoryItems ?: emptyInventoryItems).collectAsState(initial = emptyList())
    val inventoryBatches by (viewModel?.inventoryBatches ?: emptyInventoryBatches).collectAsState(initial = emptyList())

    val now = remember { System.currentTimeMillis() }
    val openTasks = remember(tasks) { tasks.filter { !it.isCompleted } }

    val myTasks = remember(openTasks, activeStaffName, currentUserId) {
        openTasks.filter { task ->
            task.assignedToName?.equals(activeStaffName, ignoreCase = true) == true ||
                (!task.assignedToUid.isNullOrEmpty() && task.assignedToUid == currentUserId)
        }
    }

    val overdueTasks = remember(openTasks, now) {
        openTasks.filter { it.dueTimestamp != null && it.dueTimestamp < now }
    }

    val awaitingVerificationTasks = remember(openTasks) {
        openTasks.filter { it.requiresVerification }
    }

    val awaitingApprovalTasks = remember(tasks) {
        tasks.filter { it.resolveEffectiveState() == OperationTaskState.COMPLETED_PENDING_APPROVAL }
    }

    val criticalTasks = remember(openTasks) {
        openTasks.filter { it.urgency.equals("CRITICAL", ignoreCase = true) || it.urgency.equals("HIGH", ignoreCase = true) }
    }

    val isColdChainSafe = lastColdChainTemp != null && lastColdChainTemp in 2.0f..8.0f
    val isColdChainExcursion = lastColdChainTemp != null && (lastColdChainTemp > 8.0f || lastColdChainTemp < 2.0f)

    val urgentItems = remember(criticalTasks, overdueTasks, awaitingApprovalTasks) {
        (criticalTasks + overdueTasks + awaitingApprovalTasks).distinctBy { it.id }.take(5)
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isTwoColumn = maxWidth >= 600.dp
        val urgentRows = remember(urgentItems, isTwoColumn) {
            if (isTwoColumn) urgentItems.chunked(2) else urgentItems.map { listOf(it) }
        }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("operations_overview_view"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // --- 1. Top Operational Status Bar ---
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("operations_status_card")
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            Text(
                                text = "OPERATIONS PULSE",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.primary,
                                letterSpacing = 1.sp
                            )
                            Text(
                                text = when {
                                    !isBranchAssigned -> "Select an authoritative branch"
                                    criticalTasks.isNotEmpty() || overdueTasks.isNotEmpty() -> "${criticalTasks.size + overdueTasks.size} issues requiring attention"
                                    else -> "All operational nodes nominal"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (!isBranchAssigned || criticalTasks.isNotEmpty() || overdueTasks.isNotEmpty()) {
                                    CarefluxTheme.colors.error
                                } else {
                                    CarefluxTheme.colors.onSurface
                                }
                            )
                        }

                        // Operational Health Badge
                        val healthColor = when {
                            !isBranchAssigned -> CarefluxTheme.colors.error
                            criticalTasks.isNotEmpty() || overdueTasks.isNotEmpty() || isColdChainExcursion -> CarefluxTheme.colors.error
                            openTasks.isNotEmpty() -> CarefluxTheme.colors.warning
                            else -> AppThemeManager.okGreen
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(healthColor.copy(alpha = 0.12f))
                                .border(1.dp, healthColor.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = when {
                                    !isBranchAssigned -> "UNASSIGNED"
                                    criticalTasks.isNotEmpty() -> "CRITICAL ATTENTION"
                                    overdueTasks.isNotEmpty() -> "OVERDUE ITEMS"
                                    isColdChainExcursion -> "COLD-CHAIN ALERT"
                                    openTasks.isNotEmpty() -> "TASKS PENDING"
                                    else -> "HEALTHY"
                                },
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = healthColor
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Summary KPI Metrics Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MetricKpiBox(
                            label = "Open Tasks",
                            count = openTasks.size,
                            color = CarefluxTheme.colors.primary,
                            modifier = Modifier.weight(1f).clickable { onNavigateToSubTab(OperationsSubTab.TASK_QUEUE) },
                            testTag = "kpi_open_tasks"
                        )
                        MetricKpiBox(
                            label = "My Work",
                            count = myTasks.size,
                            color = TealPrimary,
                            modifier = Modifier.weight(1f).clickable { onNavigateToSubTab(OperationsSubTab.MY_WORK) },
                            testTag = "kpi_my_work"
                        )
                        MetricKpiBox(
                            label = "Awaiting Verification",
                            count = awaitingVerificationTasks.size,
                            color = CarefluxTheme.colors.taskAwaitingVerification,
                            modifier = Modifier.weight(1f).clickable { onNavigateToSubTab(OperationsSubTab.AUDITS) },
                            testTag = "kpi_verification"
                        )
                        MetricKpiBox(
                            label = "Overdue",
                            count = overdueTasks.size,
                            color = CarefluxTheme.colors.error,
                            modifier = Modifier.weight(1f).clickable { onNavigateToSubTab(OperationsSubTab.EXCEPTIONS) },
                            testTag = "kpi_overdue"
                        )
                    }
                }
            }
        }

        if (viewModel != null && !android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            item {
                OperationsRuntimeForensicsPanel(
                    viewModel = viewModel,
                    initiallyExpanded = false
                )
            }
        }

        // --- 2. Operational Highlights: Cold-Chain & Cycle Count ---
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Cold-Chain Health Card
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = when {
                            isColdChainExcursion -> CarefluxTheme.colors.errorContainer.copy(alpha = 0.5f)
                            else -> CarefluxTheme.colors.surface
                        }
                    ),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        1.dp,
                        when {
                            isColdChainExcursion -> CarefluxTheme.colors.error
                            isColdChainSafe -> AppThemeManager.okGreen.copy(alpha = 0.4f)
                            else -> CarefluxTheme.colors.outlineVariant
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("overview_cold_chain_card")
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AcUnit,
                                contentDescription = null,
                                tint = when {
                                    isColdChainExcursion -> CarefluxTheme.colors.error
                                    isColdChainSafe -> AppThemeManager.okGreen
                                    else -> CarefluxTheme.colors.primary
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Cold-Chain Node",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurface
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (lastColdChainTemp != null) String.format(Locale.getDefault(), "%.1f°C", lastColdChainTemp) else "--.-°C",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Medium,
                                color = when {
                                    isColdChainSafe -> AppThemeManager.okGreen
                                    isColdChainExcursion -> CarefluxTheme.colors.error
                                    else -> CarefluxTheme.colors.onSurfaceVariant
                                }
                            )
                            Text(
                                text = when {
                                    isColdChainSafe -> "(2°–8°C Safe)"
                                    isColdChainExcursion -> "(Excursion Alert)"
                                    else -> "(Not Recorded)"
                                },
                                fontSize = 10.sp,
                                color = when {
                                    isColdChainSafe -> CarefluxTheme.colors.onSurfaceVariant
                                    isColdChainExcursion -> CarefluxTheme.colors.error
                                    else -> CarefluxTheme.colors.onSurfaceVariant
                                },
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }

                        Text(
                            text = lastColdChainUnit?.takeIf { it.isNotBlank() } ?: (if (lastColdChainTemp != null) "Cold Storage Unit" else "No unit recorded"),
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        CarefluxButton(
                            text = "Log Temperature",
                            onClick = onOpenColdChainDialog,
                            modifier = Modifier.fillMaxWidth().testTag("btn_log_temp_overview")
                        )
                    }
                }

                // Rolling 14-Day Cycle Count Card
                Card(
                    colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("overview_cycle_count_card")
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.FactCheck,
                                contentDescription = null,
                                tint = CarefluxTheme.colors.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "14-Day Cycle Count",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurface
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = if (totalInventoryCount == 0) "No Inventory" else "${(reconciledRatio * 100).toInt()}% Reconciled",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (totalInventoryCount > 0 && reconciledRatio >= 0.8f) AppThemeManager.okGreen else if (totalInventoryCount == 0) CarefluxTheme.colors.onSurfaceVariant else CarefluxTheme.colors.warning
                        )

                        Text(
                            text = if (totalInventoryCount == 0) "No items registered" else if (unreconciledCount > 0) "$unreconciledCount unverified items" else "All shelf items verified",
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        CarefluxSecondaryButton(
                            text = "Audit Workflows",
                            onClick = { onNavigateToSubTab(OperationsSubTab.AUDITS) },
                            icon = Icons.Default.Checklist,
                            modifier = Modifier.fillMaxWidth().testTag("btn_open_audits_overview")
                        )
                    }
                }
            }
        }

        // --- 3. Urgent Action Items Section ---
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "URGENT ITEMS & EXCEPTIONS",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.primary,
                    letterSpacing = 1.sp
                )

                if (urgentItems.isNotEmpty()) {
                    TextButton(
                        onClick = { onNavigateToSubTab(OperationsSubTab.EXCEPTIONS) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("View Exceptions", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.primary)
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(imageVector = Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }

        if (urgentItems.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.3f)),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("overview_empty_urgent")
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = AppThemeManager.okGreen,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "No Urgent Exceptions",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            text = "All priority tasks, cold-chain checks, and pending authorizations are clear. Head to Task Queue to review all active operations.",
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        CarefluxSecondaryButton(
                            text = "Go to Task Queue",
                            onClick = { onNavigateToSubTab(OperationsSubTab.TASK_QUEUE) },
                            icon = Icons.Default.FormatListBulleted
                        )
                    }
                }
            }
        } else {
            items(
                items = urgentRows,
                key = { row -> row.joinToString("_") { it.id.toString() } }
            ) { rowTasks ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(13.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    rowTasks.forEach { task ->
                        val linkedInventoryItem = remember(task.inventoryItemGlobalId, task.inventoryItemId, task.branchId, inventoryItems) {
                            val branchItems = inventoryItems.filter { it.branchId == task.branchId }
                            val stableId = task.inventoryItemGlobalId?.trim().orEmpty()
                            if (stableId.isNotBlank()) {
                                branchItems.singleOrNull { it.globalId == stableId }
                            } else {
                                task.inventoryItemId?.takeIf { it > 0 }?.let { localId ->
                                    branchItems.singleOrNull { it.id == localId }
                                }
                            }
                        }
                        val activeBatchCount = remember(linkedInventoryItem?.id, linkedInventoryItem?.globalId, task.branchId, inventoryBatches) {
                            if (linkedInventoryItem == null) 0 else inventoryBatches.count { batch ->
                                batch.branchId == task.branchId &&
                                    batch.status == com.example.data.BatchStatus.ACTIVE &&
                                    (
                                        (linkedInventoryItem.globalId.isNotBlank() && batch.inventoryItemGlobalId == linkedInventoryItem.globalId) ||
                                            batch.inventoryItemId == linkedInventoryItem.id
                                    )
                            }
                        }
                        val linkedPatient = remember(task.patientGlobalId, task.branchId, customers) {
                            customers.filter { !task.patientGlobalId.isNullOrBlank() && it.globalId == task.patientGlobalId }.singleOrNull()
                        }
                        CarefluxTaskCard(
                            task = task,
                            inventoryItem = linkedInventoryItem,
                            activeBatchCount = activeBatchCount,
                            patient = linkedPatient,
                            onPatientClick = onNavigateToPatient,
                            modifier = Modifier.weight(1f),
                            currentUserId = currentUserId,
                            isUserSupervisor = isManager,
                            isBranchAssigned = isBranchAssigned,
                            onClaimClick = onClaimTask,
                            onVerifyComplianceClick = onVerifyComplianceTask,
                            onApproveClick = onApproveTask,
                            onRejectClick = onRejectTask,
                            onReassignClick = onReassignTask,
                            onEscalateClick = onEscalateTask,
                            onDeleteClick = if (isManager) onDeleteTask else null,
                            onAddToOrderClick = onAddToOrderTask,
                            testTag = "urgent_task_card_${task.id}"
                        )
                    }
                    if (isTwoColumn && rowTasks.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        item {
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
    }
}

@Composable
private fun MetricKpiBox(
    label: String,
    count: Int,
    color: Color,
    modifier: Modifier = Modifier,
    testTag: String = "metric_kpi_box"
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.08f))
            .border(1.dp, color.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
            .padding(vertical = 8.dp, horizontal = 6.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = count.toString(),
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                color = color
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurfaceVariant,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}
