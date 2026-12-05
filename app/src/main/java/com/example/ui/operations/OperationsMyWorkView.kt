package com.example.ui.operations

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AssignmentTurnedIn
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.OperationTask
import com.example.data.InventoryItem
import com.example.data.InventoryBatch
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.components.operations.CarefluxTaskCard
import com.example.ui.theme.AppThemeManager
import com.example.ui.theme.CarefluxTheme

/**
 * First-class "My Work" destination filtering operational tasks assigned to the active user.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OperationsMyWorkView(
    tasks: List<OperationTask>,
    inventoryItems: List<InventoryItem> = emptyList(),
    inventoryBatches: List<InventoryBatch> = emptyList(),
    customers: List<com.example.data.Customer> = emptyList(),
    onNavigateToPatient: ((com.example.data.Customer) -> Unit)? = null,
    activeStaffName: String,
    currentUserId: String?,
    isManager: Boolean,
    isBranchAssigned: Boolean = true,
    onNavigateToTaskQueue: () -> Unit,
    onVerifyComplianceTask: (OperationTask) -> Unit,
    onApproveTask: (OperationTask) -> Unit,
    onRejectTask: ((OperationTask) -> Unit)? = null,
    onReassignTask: ((OperationTask) -> Unit)? = null,
    onEscalateTask: ((OperationTask) -> Unit)? = null,
    onDeleteTask: (OperationTask) -> Unit,
    onAddToOrderTask: ((OperationTask) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var filterStatus by remember { mutableStateOf(0) } // 0 = Active, 1 = Completed

    val myAllTasks = remember(tasks, activeStaffName, currentUserId) {
        tasks.filter { task ->
            task.assignedToName?.equals(activeStaffName, ignoreCase = true) == true ||
                (!task.assignedToUid.isNullOrEmpty() && task.assignedToUid == currentUserId)
        }
    }

    val filteredTasks = remember(myAllTasks, filterStatus) {
        when (filterStatus) {
            0 -> myAllTasks.filter { !it.isCompleted }
            1 -> myAllTasks.filter { it.isCompleted }
            else -> myAllTasks
        }
    }

    val activeCount = remember(myAllTasks) { myAllTasks.count { !it.isCompleted } }
    val completedCount = remember(myAllTasks) { myAllTasks.count { it.isCompleted } }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isTwoColumn = maxWidth >= 600.dp
        val taskRows = remember(filteredTasks, isTwoColumn) {
            if (isTwoColumn) filteredTasks.chunked(2) else filteredTasks.map { listOf(it) }
        }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("operations_my_work_view"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        item {
            // Header summary
            Card(
                colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("my_work_header_card")
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            tint = CarefluxTheme.colors.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Assigned to $activeStaffName",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurface
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = "Focus list of shift assignments requiring your direct execution, compliance verification, and clinical sign-off.",
                        fontSize = 11.sp,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Status Segmented Filter Chips
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = filterStatus == 0,
                            onClick = { filterStatus = 0 },
                            label = { Text("Active ($activeCount)", fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CarefluxTheme.colors.primary,
                                selectedLabelColor = CarefluxTheme.colors.onPrimary
                            ),
                            modifier = Modifier.testTag("my_work_filter_active")
                        )
                        FilterChip(
                            selected = filterStatus == 1,
                            onClick = { filterStatus = 1 },
                            label = { Text("Completed ($completedCount)", fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CarefluxTheme.colors.primary,
                                selectedLabelColor = CarefluxTheme.colors.onPrimary
                            ),
                            modifier = Modifier.testTag("my_work_filter_completed")
                        )
                    }
                }
            }
        }

        if (filteredTasks.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.3f)),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("my_work_empty_state")
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (filterStatus == 0) Icons.Default.AssignmentTurnedIn else Icons.Default.FormatListBulleted,
                            contentDescription = null,
                            tint = AppThemeManager.okGreen,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = if (filterStatus == 0) "You're All Caught Up!" else "No Completed Tasks in Log",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            text = if (filterStatus == 0) {
                                "No active operational tasks currently assigned to you. Browse the Task Queue to claim unassigned tasks or dispatch new assignments."
                            } else {
                                "You haven't completed any tasks in the active record set yet."
                            },
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )

                        if (filterStatus == 0) {
                            Spacer(modifier = Modifier.height(6.dp))
                            CarefluxSecondaryButton(
                                text = "Explore Task Queue",
                                onClick = onNavigateToTaskQueue,
                                icon = Icons.Default.FormatListBulleted,
                                modifier = Modifier.testTag("btn_my_work_explore_queue")
                            )
                        }
                    }
                }
            }
        } else {
            items(
                items = taskRows,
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
                            onVerifyComplianceClick = onVerifyComplianceTask,
                            onApproveClick = onApproveTask,
                            onRejectClick = onRejectTask,
                            onReassignClick = onReassignTask,
                            onEscalateClick = onEscalateTask,
                            onDeleteClick = if (isManager) onDeleteTask else null,
                            onAddToOrderClick = onAddToOrderTask,
                            testTag = "my_work_task_card_${task.id}"
                        )
                    }
                    if (isTwoColumn && rowTasks.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        // Bottom clearance above app navigation.
        item {
            Spacer(modifier = Modifier.height(88.dp))
        }

    }
    }
}
