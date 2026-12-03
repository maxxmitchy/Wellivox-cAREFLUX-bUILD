package com.example.ui.components.operations

import com.example.data.OperationTask

/**
 * Authoritative effective operational task state enum representing
 * the single authoritative interpretation of task lifecycle:
 * UNASSIGNED -> ASSIGNED -> COMPLETED_PENDING_APPROVAL -> RESOLVED
 * (with OVERDUE and LEGACY_UNRESOLVED conditions).
 */
enum class OperationTaskState {
    UNASSIGNED,
    ASSIGNED,
    COMPLETED_PENDING_APPROVAL,
    RESOLVED,
    OVERDUE,
    LEGACY_UNRESOLVED
}

/**
 * Normalized operational task status enum covering full task lifecycle:
 * DETECT -> PRIORITIZE -> ASSIGN/CLAIM -> ACT -> VERIFY -> CLOSE -> AUDIT
 */
enum class TaskStatusType {
    PENDING,
    ASSIGNED,
    CLAIMED,
    IN_PROGRESS,
    BLOCKED,
    AWAITING_APPROVAL,
    AWAITING_VERIFICATION,
    OVERDUE,
    RESOLVED,
    CANCELLED
}

/**
 * Task priority reflecting operational urgency.
 */
enum class TaskPriorityType {
    CRITICAL,
    HIGH,
    MEDIUM,
    LOW
}

/**
 * Pharmacy operational domain category.
 */
enum class TaskCategoryType {
    DISPENSING,
    INVENTORY,
    CLINICAL,
    PROCUREMENT,
    COLD_CHAIN,
    COMPLIANCE,
    CUSTOMER_CARE,
    GENERAL
}

/**
 * Deterministic resolution rule:
 * For tasks requiring approval:
 *   Resolved means verified/completed + valid approval.
 * For tasks not requiring approval:
 *   Resolved means valid completion/verification according to task semantics.
 * Legacy unresolved tasks are never resolved.
 */
fun OperationTask.isResolved(): Boolean {
    if (taskType == "LEGACY_UNRESOLVED") return false
    if (!isCompleted) return false
    if (requiresVerification) {
        if (verifiedAt == null || verifiedBy.isNullOrBlank()) return false
    }
    if (requiresApproval) {
        if (!isApproved || approvedAt == null || approvedBy.isNullOrBlank()) return false
    }
    return true
}

/**
 * Derived overdue evaluation:
 * dueTimestamp > 0 && !isResolved() && currentTime > dueTimestamp
 */
fun OperationTask.isOverdue(currentTimeMillis: Long = System.currentTimeMillis()): Boolean {
    val due = dueTimestamp ?: 0L
    return due > 0L && !isResolved() && currentTimeMillis > due
}

/**
 * Evaluates the single authoritative effective lifecycle state of an OperationTask.
 */
fun OperationTask.resolveEffectiveState(currentTimeMillis: Long = System.currentTimeMillis()): OperationTaskState {
    if (taskType == "LEGACY_UNRESOLVED") return OperationTaskState.LEGACY_UNRESOLVED
    if (isResolved()) return OperationTaskState.RESOLVED

    // Check if completed/verified but waiting on required approval
    if (isCompleted) {
        val verificationSatisfied = !requiresVerification || (verifiedAt != null && !verifiedBy.isNullOrBlank())
        if (verificationSatisfied && requiresApproval && (!isApproved || approvedAt == null || approvedBy.isNullOrBlank())) {
            return OperationTaskState.COMPLETED_PENDING_APPROVAL
        }
    }

    // Overdue check
    if (isOverdue(currentTimeMillis)) {
        return OperationTaskState.OVERDUE
    }

    // Assignment check
    return if (!assignedToUid.isNullOrBlank() || (!assignedToName.isNullOrBlank() && assignedToName != "All Staff" && assignedToName != "Unassigned")) {
        OperationTaskState.ASSIGNED
    } else {
        OperationTaskState.UNASSIGNED
    }
}

/**
 * Helper to compute task status from OperationTask entity fields.
 */
fun OperationTask.resolveOperationalStatus(currentTimeMillis: Long = System.currentTimeMillis()): TaskStatusType {
    val effective = resolveEffectiveState(currentTimeMillis)
    return when (effective) {
        OperationTaskState.RESOLVED -> TaskStatusType.RESOLVED
        OperationTaskState.COMPLETED_PENDING_APPROVAL -> TaskStatusType.AWAITING_APPROVAL
        OperationTaskState.OVERDUE -> TaskStatusType.OVERDUE
        OperationTaskState.ASSIGNED -> TaskStatusType.CLAIMED
        OperationTaskState.UNASSIGNED -> if (requiresVerification) TaskStatusType.AWAITING_VERIFICATION else TaskStatusType.PENDING
        OperationTaskState.LEGACY_UNRESOLVED -> TaskStatusType.BLOCKED
    }
}


/**
 * Helper to resolve TaskPriorityType from urgency string.
 */
fun resolveTaskPriority(urgency: String?): TaskPriorityType {
    return when (urgency?.lowercase()) {
        "critical" -> TaskPriorityType.CRITICAL
        "high" -> TaskPriorityType.HIGH
        "low" -> TaskPriorityType.LOW
        else -> TaskPriorityType.MEDIUM
    }
}

/**
 * Helper to resolve TaskCategoryType from category string.
 */
fun resolveTaskCategory(category: String?): TaskCategoryType {
    return when (category?.lowercase()) {
        "dispensing" -> TaskCategoryType.DISPENSING
        "inventory", "stock", "stockout", "expiry" -> TaskCategoryType.INVENTORY
        "clinical", "triage", "intervention" -> TaskCategoryType.CLINICAL
        "procurement", "order" -> TaskCategoryType.PROCUREMENT
        "cold_chain", "coldchain" -> TaskCategoryType.COLD_CHAIN
        "compliance", "audit" -> TaskCategoryType.COMPLIANCE
        "customer", "patient", "refill" -> TaskCategoryType.CUSTOMER_CARE
        else -> TaskCategoryType.GENERAL
    }
}

val OperationTask.requiresVerification: Boolean
    get() = isInventoryWorkflowTask ||
            taskType in listOf("EXPIRY_AUDIT", "CYCLE_COUNT", "LOW_STOCK_VERIFICATION", "STOCK_TRANSFER", "STOCK_TRANSFER_RECEIPT", "INVENTORY_RECONCILE", "PATIENT_FOLLOW_UP", "QUARANTINE_ACTION", "PRICE_VERIFICATION", "RESTOCK_DECISION") ||
            category in listOf("Clinical Intelligence", "AI Insight", "Stock Transfer", "Patient Follow-up", "Audits", "Inventory") ||
            title.contains("Verification", ignoreCase = true) ||
            title.contains("Audit", ignoreCase = true) ||
            title.contains("Reconcile", ignoreCase = true) ||
            title.contains("Expiry", ignoreCase = true)

val OperationTask.requiresApproval: Boolean
    get() = (!approvedBy.isNullOrBlank() || approvedAt != null) ||
            urgency.equals("CRITICAL", ignoreCase = true) ||
            taskType in listOf("STOCK_TRANSFER", "STOCK_TRANSFER_RECEIPT", "CONTROLLED_DRUG_AUDIT", "COMPLIANCE_AUDIT") ||
            category in listOf("Stock Transfer", "Clinical Intelligence", "Audits", "Compliance") ||
            title.contains("Approval", ignoreCase = true)

/**
 * Outcome of executing an authoritative inventory reconciliation for an operational task.
 */
data class TaskInventoryReconciliationResult(
    val isSuccess: Boolean,
    val errorMessage: String? = null
)

/**
 * Single authoritative classification for inventory-controlled workflow tasks.
 * Supported task types:
 * - EXPIRY_AUDIT
 * - CYCLE_COUNT
 * - LOW_STOCK_VERIFICATION
 * - INVENTORY_RECONCILE
 * - QUARANTINE_ACTION
 *
 * Preserves supported categories: "Audits", "Inventory".
 * Avoids title-string matching as primary source of truth (only legacy fallback when taskType is blank).
 */
/**
 * Procurement tasks with a stable inventory link render their product identity in the
 * dedicated operational panel rather than repeating it in the generic task header.
 */
val OperationTask.isLinkedProcurementTask: Boolean
    get() = inventoryItemId != null && inventoryItemId > 0 &&
        taskType in setOf("RESTOCK", "RESTOCK_DECISION")

val OperationTask.isInventoryWorkflowTask: Boolean
    get() {
        if (inventoryItemId == null || inventoryItemId <= 0) return false
        if (taskType == "GENERAL" || taskType == "LEGACY_UNRESOLVED") return false
        val supportedTypes = setOf(
            "EXPIRY_AUDIT",
            "CYCLE_COUNT",
            "LOW_STOCK_VERIFICATION",
            "INVENTORY_RECONCILE",
            "QUARANTINE_ACTION"
        )
        if (taskType in supportedTypes) return true
        if (category in listOf("Audits", "Inventory")) return true
        if (taskType.isNullOrBlank()) {
            return title.contains("Audit", ignoreCase = true) ||
                   title.contains("Cycle Count", ignoreCase = true) ||
                   title.contains("Reconcile", ignoreCase = true) ||
                   title.contains("Expiry", ignoreCase = true)
        }
        return false
    }



