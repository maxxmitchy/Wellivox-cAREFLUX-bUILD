package com.example.ui.components.operations

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.example.data.OperationTask

/**
 * Domain-specific thin compositional wrapper delegating to canonical [CarefluxTaskCard].
 * Maintained for compositional consistency across branch operations while eliminating code duplication.
 */
@Composable
fun BranchOperationTaskCard(
    task: OperationTask,
    onClaimTask: () -> Unit,
    onVerifyCompliance: () -> Unit,
    onApproveTask: () -> Unit,
    onDeleteTask: () -> Unit,
    onClearHighlight: () -> Unit,
    modifier: Modifier = Modifier,
    isHighlighted: Boolean = false,
    isUnassigned: Boolean = task.assignedToUid.isNullOrEmpty(),
    isTaskBeingClaimed: Boolean = false,
    isManager: Boolean = false,
    displayAssignee: String = task.assignedToName ?: "Unassigned",
    categoryColor: Color? = null,
    testTag: String = "branch_operation_task_card"
) {
    CarefluxTaskCard(
        task = task,
        modifier = modifier,
        isHighlighted = isHighlighted,
        isUnassigned = isUnassigned,
        isTaskBeingClaimed = isTaskBeingClaimed,
        isUserSupervisor = isManager,
        displayAssignee = displayAssignee,
        categoryColor = categoryColor,
        onClaimClick = { onClaimTask() },
        onVerifyComplianceClick = { onVerifyCompliance() },
        onApproveClick = { onApproveTask() },
        onDeleteClick = { onDeleteTask() },
        onClearHighlight = onClearHighlight,
        testTag = testTag
    )
}
