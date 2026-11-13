package com.example.ui.home

import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.data.OperationTask
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.OperationTaskState
import com.example.ui.components.operations.OperationalExceptionData
import com.example.ui.components.operations.OperationalExceptionType
import com.example.ui.components.operations.resolveEffectiveState

/**
 * A single actionable exception in the home queue.
 *
 * rank is the cross-domain priority; sortTimestamp and stableKey provide
 * deterministic ordering within a priority without depending on source-list order.
 */
data class PrioritizedHomeException(
    val rank: Int,
    val exceptionData: OperationalExceptionData,
    val onAction: () -> Unit = {},
    val sortTimestamp: Long = Long.MAX_VALUE,
    val stableKey: String = ""
)

private const val HOME_EXPIRY_WINDOW_MS = 90L * 24L * 60L * 60L * 1000L

fun deriveQualifyingExceptions(
    syncState: PharmacyViewModel.SyncState,
    syncFailureCount: Int = 0,
    syncFailureMessage: String? = null,
    operationTasks: List<OperationTask>,
    inventoryItems: List<InventoryItem>,
    inventoryBatches: List<InventoryBatch> = emptyList(),
    nowMs: Long = System.currentTimeMillis(),
    canReviewApprovals: Boolean = false,
    onSyncRetryClick: () -> Unit = {},
    onNavigateToTab: (tab: String, subTab: String?) -> Unit = { _, _ -> },
    onTaskActionClick: (OperationTask) -> Unit = {}
): List<PrioritizedHomeException> {
    val candidates = mutableListOf<PrioritizedHomeException>()

    fun addTaskException(
        task: OperationTask,
        rank: Int,
        type: OperationalExceptionType,
        happened: String,
        nextStep: String,
        actionLabel: String
    ) {
        candidates += PrioritizedHomeException(
            rank = rank,
            exceptionData = OperationalExceptionData(
                type = type,
                whatHappened = happened,
                whatShouldIDo = nextStep,
                primaryActionLabel = actionLabel
            ),
            onAction = { onTaskActionClick(task) },
            sortTimestamp = task.dueTimestamp?.takeIf { it > 0L } ?: task.createdAt,
            stableKey = "task:${task.taskGlobalId.ifBlank { task.id.toString() }}"
        )
    }

    // P1 — sync failures remain in the complete engine result; the home UI
    // intentionally filters them because the top-bar sync control owns recovery.
    if (syncState is PharmacyViewModel.SyncState.Error || syncFailureCount > 0) {
        val durableFailure = syncFailureCount > 0
        val errorMsg = syncFailureMessage?.takeIf { it.isNotBlank() }
            ?: (syncState as? PharmacyViewModel.SyncState.Error)?.message.orEmpty()
        candidates += PrioritizedHomeException(
            rank = 1,
            exceptionData = OperationalExceptionData(
                type = OperationalExceptionType.SYNC_FAILURE,
                whatHappened = if (durableFailure) {
                    val noun = if (syncFailureCount == 1) "change needs" else "changes need"
                    "$syncFailureCount $noun synchronization."
                } else {
                    "Cloud synchronization failed: ${errorMsg.ifBlank { "The changes could not be synchronized." }}"
                },
                whatShouldIDo = if (durableFailure) {
                    "Retry synchronization to clear the failed changes."
                } else {
                    "Retry synchronization and review the error if it continues."
                },
                primaryActionLabel = "Retry Sync"
            ),
            onAction = onSyncRetryClick,
            sortTimestamp = 0L,
            stableKey = "sync:failure"
        )
    }

    val taskStates = operationTasks.associateWith { it.resolveEffectiveState(nowMs) }

    // P2 — every approval-pending task is shown only to a manager/reviewer.
    if (canReviewApprovals) {
        operationTasks
            .filter { taskStates[it] == OperationTaskState.COMPLETED_PENDING_APPROVAL }
            .forEach { task ->
                addTaskException(
                    task = task,
                    rank = 2,
                    type = OperationalExceptionType.APPROVAL_REQUIRED,
                    happened = task.title,
                    nextStep = "Completed and verified. Awaiting your approval.",
                    actionLabel = "Review Task"
                )
            }
    }

    // P3 — all actionable critical tasks. Exclude completed, approval-pending,
    // and legacy records that cannot be safely acted on through this workflow.
    val criticalTaskIds = operationTasks.asSequence()
        .filter { task ->
            task.urgency.equals("CRITICAL", ignoreCase = true) &&
                taskStates[task] !in setOf(
                    OperationTaskState.RESOLVED,
                    OperationTaskState.COMPLETED_PENDING_APPROVAL,
                    OperationTaskState.LEGACY_UNRESOLVED
                )
        }
        .onEach { task ->
            addTaskException(
                task = task,
                rank = 3,
                type = OperationalExceptionType.UNASSIGNED_TASK,
                happened = task.title,
                nextStep = task.description.ifBlank { "Immediate staff resolution required." },
                actionLabel = "Act on Task"
            )
        }
        .map { it.id }
        .toSet()

    // P4 — all overdue actionable tasks; critical tasks are already represented
    // at P3 and are not duplicated.
    operationTasks
        .filter { task ->
            taskStates[task] == OperationTaskState.OVERDUE && task.id !in criticalTaskIds
        }
        .forEach { task ->
            addTaskException(
                task = task,
                rank = 4,
                type = OperationalExceptionType.OVERDUE_TASK,
                happened = "Overdue: ${task.title}",
                nextStep = "Task has passed its target operational deadline.",
                actionLabel = "Resolve Now"
            )
        }

    // Inventory exceptions are derived per item/batch, not one representative
    // record per category. The supplied inventory item stream is branch-scoped.
    val expiryCutoff = nowMs + HOME_EXPIRY_WINDOW_MS
    // Index batch records once. The ViewModel exposes the all-branch batch stream,
    // so every lookup is keyed by the inventory item's branch and stable identity.
    val batchesByBranchAndGlobalItem = inventoryBatches
        .filter { it.inventoryItemGlobalId.isNotBlank() }
        .groupBy { it.branchId to it.inventoryItemGlobalId }
    val batchesByBranchAndLocalItem = inventoryBatches
        .groupBy { it.branchId to it.inventoryItemId }

    inventoryItems.forEach { item ->
        val branchKey = item.branchId
        val itemBatches = if (item.globalId.isNotBlank()) {
            val stableMatches = batchesByBranchAndGlobalItem[branchKey to item.globalId].orEmpty()
            val legacyMatches = batchesByBranchAndLocalItem[branchKey to item.id]
                .orEmpty()
                .filter { it.inventoryItemGlobalId.isBlank() }
            stableMatches + legacyMatches
        } else {
            batchesByBranchAndLocalItem[branchKey to item.id].orEmpty()
        }

        // P5 — stockout. A zero/negative stock position is only actionable when
        // the branch has configured a positive minimum stock threshold.
        if (item.stockQuantity <= 0 && item.minRequiredStock > 0) {
            candidates += PrioritizedHomeException(
                rank = 5,
                exceptionData = OperationalExceptionData(
                    type = OperationalExceptionType.STOCKOUT,
                    whatHappened = "${item.name} is out of stock (0 units).",
                    whatShouldIDo = "Review replenishment status in inventory.",
                    affectedItem = item.name,
                    severity = "CRITICAL",
                    primaryActionLabel = "Review Stock"
                ),
                onAction = { onNavigateToTab("inventory", null) },
                sortTimestamp = item.lastUpdated,
                stableKey = "stockout:${item.globalId.ifBlank { item.id.toString() }}"
            )
        } else if (item.stockQuantity > 0 && item.minRequiredStock > 0 &&
            item.stockQuantity <= item.minRequiredStock
        ) {
            // P8 — low stock, excluding stockouts already emitted above.
            candidates += PrioritizedHomeException(
                rank = 8,
                exceptionData = OperationalExceptionData(
                    type = OperationalExceptionType.LOW_STOCK,
                    whatHappened = "${item.name} is below its minimum stock level (${item.stockQuantity} remaining; minimum ${item.minRequiredStock}).",
                    whatShouldIDo = "Review replenishment before the item runs out.",
                    affectedItem = item.name,
                    severity = "WARNING",
                    primaryActionLabel = "Review Stock"
                ),
                onAction = { onNavigateToTab("inventory", null) },
                sortTimestamp = item.lastUpdated,
                stableKey = "low-stock:${item.globalId.ifBlank { item.id.toString() }}"
            )
        }

        // Prefer batch-level expiry data whenever batches exist. Fall back to the
        // legacy item-level expiry only when there is no batch lineage for the item.
        if (itemBatches.isNotEmpty()) {
            itemBatches.forEach batchLoop@ { batch ->
                if (batch.stockQuantity <= 0 || batch.status == BatchStatus.QUARANTINED ||
                    batch.status == BatchStatus.DEPLETED || batch.status == BatchStatus.DAMAGED
                ) return@batchLoop

                val expired = batch.status == BatchStatus.EXPIRED ||
                    (batch.expiryDate > 0L && batch.expiryDate <= nowMs)
                val expiring = !expired && batch.status == BatchStatus.ACTIVE &&
                    batch.expiryDate > nowMs && batch.expiryDate <= expiryCutoff

                when {
                    expired -> candidates += PrioritizedHomeException(
                        rank = 6,
                        exceptionData = OperationalExceptionData(
                            type = OperationalExceptionType.EXPIRED_STOCK,
                            whatHappened = "Batch ${batch.batchNumber.ifBlank { "unlabelled" }} of ${item.name} is expired (${batch.stockQuantity} units).",
                            whatShouldIDo = "Quarantine the expired batch and record its disposition.",
                            affectedItem = item.name,
                            severity = "CRITICAL",
                            primaryActionLabel = "Review Stock"
                        ),
                        onAction = { onNavigateToTab("inventory", null) },
                        sortTimestamp = batch.expiryDate.takeIf { it > 0L } ?: batch.updatedAt,
                        stableKey = "expired:${batch.globalId.ifBlank { "${item.id}:${batch.id}" }}"
                    )
                    expiring -> candidates += PrioritizedHomeException(
                        rank = 7,
                        exceptionData = OperationalExceptionData(
                            type = OperationalExceptionType.EXPIRING_STOCK,
                            whatHappened = "Batch ${batch.batchNumber.ifBlank { "unlabelled" }} of ${item.name} expires within 90 days.",
                            whatShouldIDo = "Review the batch, apply FEFO, and plan clearance or replenishment.",
                            affectedItem = item.name,
                            severity = if (batch.expiryDate - nowMs <= 7L * 24L * 60L * 60L * 1000L) "HIGH" else "WARNING",
                            primaryActionLabel = "Review Expiry"
                        ),
                        onAction = { onNavigateToTab("inventory", null) },
                        sortTimestamp = batch.expiryDate,
                        stableKey = "expiring:${batch.globalId.ifBlank { "${item.id}:${batch.id}" }}"
                    )
                }
            }
        } else if (item.stockQuantity > 0 && item.expiryDate > 0L && item.expiryDate <= expiryCutoff) {
            val expired = item.expiryDate <= nowMs
            candidates += PrioritizedHomeException(
                rank = if (expired) 6 else 7,
                exceptionData = OperationalExceptionData(
                    type = if (expired) OperationalExceptionType.EXPIRED_STOCK else OperationalExceptionType.EXPIRING_STOCK,
                    whatHappened = if (expired) {
                        "${item.name} has expired stock (${item.stockQuantity} units recorded)."
                    } else {
                        "${item.name} expires within 90 days."
                    },
                    whatShouldIDo = if (expired) {
                        "Quarantine the expired stock and record its disposition."
                    } else {
                        "Review FEFO and plan clearance before expiry."
                    },
                    affectedItem = item.name,
                    severity = if (expired) "CRITICAL" else "WARNING",
                    primaryActionLabel = if (expired) "Review Stock" else "Review Expiry"
                ),
                onAction = { onNavigateToTab("inventory", null) },
                sortTimestamp = item.expiryDate,
                stableKey = "${if (expired) "expired" else "expiring"}:${item.globalId.ifBlank { item.id.toString() }}"
            )
        }
    }

    // Stable, deterministic order: domain priority, oldest deadline/expiry first,
    // then stable identity. This prevents source ordering from changing the carousel.
    return candidates
        .distinctBy { it.stableKey.ifBlank { "${it.rank}:${it.exceptionData.type}:${it.exceptionData.whatHappened}" } }
        .sortedWith(compareBy<PrioritizedHomeException>({ it.rank }, { it.sortTimestamp }, { it.stableKey }))
}
