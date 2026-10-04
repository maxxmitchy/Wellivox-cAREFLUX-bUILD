package com.example.ui.home

import com.example.data.InventoryItem
import com.example.data.OperationTask
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.OperationTaskState
import com.example.ui.components.operations.OperationalExceptionData
import com.example.ui.components.operations.OperationalExceptionType
import com.example.ui.components.operations.resolveEffectiveState

/**
 * Home Attention Engine
 *
 * The homepage is a decision surface, not a second task-state machine.
 * It consumes authoritative operational state and emits only high-confidence
 * exceptions that are actionable for the current user.
 */
data class PrioritizedHomeException(
    val rank: Int,
    val exceptionData: OperationalExceptionData,
    val onAction: () -> Unit = {}
)

fun deriveQualifyingExceptions(
    syncState: PharmacyViewModel.SyncState,
    syncFailureCount: Int = 0,
    syncFailureMessage: String? = null,
    operationTasks: List<OperationTask>,
    inventoryItems: List<InventoryItem>,
    nowMs: Long = System.currentTimeMillis(),
    canReviewApprovals: Boolean = false,
    onSyncRetryClick: () -> Unit = {},
    onNavigateToTab: (tab: String, subTab: String?) -> Unit = { _, _ -> },
    onTaskActionClick: (OperationTask) -> Unit = {}
): List<PrioritizedHomeException> {
    val list = mutableListOf<PrioritizedHomeException>()

    // P1 — durable synchronization failure.
    if (syncState is PharmacyViewModel.SyncState.Error || syncFailureCount > 0) {
        val durableFailure = syncFailureCount > 0
        val errorMsg = syncFailureMessage
            ?.takeIf { it.isNotBlank() }
            ?: (syncState as? PharmacyViewModel.SyncState.Error)?.message.orEmpty()

        val whatHappened = if (durableFailure) {
            val noun = if (syncFailureCount == 1) "change needs" else "changes need"
            "$syncFailureCount $noun synchronization."
        } else {
            "Cloud synchronization failed: ${errorMsg.ifBlank { "The changes could not be synchronized." }}"
        }

        val whatShouldIDo = if (durableFailure) {
            "Retry synchronization to clear the failed changes."
        } else {
            "Retry synchronization and review the error if it continues."
        }

        list += PrioritizedHomeException(
            rank = 1,
            exceptionData = OperationalExceptionData(
                type = OperationalExceptionType.SYNC_FAILURE,
                whatHappened = whatHappened,
                whatShouldIDo = whatShouldIDo,
                primaryActionLabel = "Retry Sync"
            ),
            onAction = onSyncRetryClick
        )
    }

    // P2 — approval is a role-gated lifecycle state, not a raw-field inference.
    val approvalTask = if (canReviewApprovals) {
        operationTasks
            .filter { it.resolveEffectiveState(nowMs) == OperationTaskState.COMPLETED_PENDING_APPROVAL }
            .minWithOrNull(
                compareBy<OperationTask>(
                    { it.dueTimestamp ?: Long.MAX_VALUE },
                    { it.createdAt },
                    { it.id }
                )
            )
    } else {
        null
    }

    if (approvalTask != null) {
        list += PrioritizedHomeException(
            rank = 2,
            exceptionData = OperationalExceptionData(
                type = OperationalExceptionType.APPROVAL_REQUIRED,
                whatHappened = approvalTask.title,
                whatShouldIDo = "Completed and verified. Awaiting your approval.",
                primaryActionLabel = "Review Task"
            ),
            onAction = { onNavigateToTab("operations", "task_queue") }
        )
    }

    // P3 — critical task that is still actionable.
    val criticalTask = operationTasks
        .filter { task ->
            task.urgency.equals("CRITICAL", ignoreCase = true) &&
                task.resolveEffectiveState(nowMs) !in setOf(
                    OperationTaskState.RESOLVED,
                    OperationTaskState.COMPLETED_PENDING_APPROVAL,
                    OperationTaskState.LEGACY_UNRESOLVED
                )
        }
        .minWithOrNull(
            compareBy<OperationTask>(
                { it.dueTimestamp ?: Long.MAX_VALUE },
                { it.createdAt },
                { it.id }
            )
        )

    if (criticalTask != null) {
        list += PrioritizedHomeException(
            rank = 3,
            exceptionData = OperationalExceptionData(
                type = OperationalExceptionType.UNASSIGNED_TASK,
                whatHappened = criticalTask.title,
                whatShouldIDo = criticalTask.description.ifBlank { "Immediate staff resolution required." },
                primaryActionLabel = "Act on Task"
            ),
            onAction = { onTaskActionClick(criticalTask) }
        )
    }

    // P4 — overdue task. Approval-pending work is intentionally absent because
    // it is not actionable by a non-manager.
    val overdueTask = operationTasks
        .filter { task ->
            task.resolveEffectiveState(nowMs) == OperationTaskState.OVERDUE &&
                task.id != criticalTask?.id
        }
        .minWithOrNull(
            compareBy<OperationTask>(
                { it.dueTimestamp ?: Long.MAX_VALUE },
                { it.createdAt },
                { it.id }
            )
        )

    if (overdueTask != null) {
        list += PrioritizedHomeException(
            rank = 4,
            exceptionData = OperationalExceptionData(
                type = OperationalExceptionType.OVERDUE_TASK,
                whatHappened = "Overdue: ${overdueTask.title}",
                whatShouldIDo = "Task has passed its target operational deadline.",
                primaryActionLabel = "Resolve Now"
            ),
            onAction = { onTaskActionClick(overdueTask) }
        )
    }

    // P5 — stockout only when the branch has declared a minimum stock level.
    val stockoutItem = inventoryItems
        .filter { it.stockQuantity <= 0 && it.minRequiredStock > 0 }
        .minWithOrNull(compareBy<InventoryItem>({ it.minRequiredStock }, { it.id }))

    if (stockoutItem != null) {
        list += PrioritizedHomeException(
            rank = 5,
            exceptionData = OperationalExceptionData(
                type = OperationalExceptionType.STOCKOUT,
                whatHappened = "${stockoutItem.name} is out of stock (0 units).",
                whatShouldIDo = "Review replenishment status in inventory.",
                affectedItem = stockoutItem.name,
                primaryActionLabel = "Review Stock"
            ),
            onAction = { onNavigateToTab("inventory", null) }
        )
    }

    return list.sortedWith(
        compareBy<PrioritizedHomeException>({ it.rank }, { it.exceptionData.whatHappened })
    )
}
