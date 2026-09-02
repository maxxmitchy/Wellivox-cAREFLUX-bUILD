package com.example.ui.components.operations

import com.example.data.OperationTask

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
 * Helper to compute task status from OperationTask entity fields.
 */
fun OperationTask.resolveOperationalStatus(): TaskStatusType {
    val now = System.currentTimeMillis()
    return when {
        isCompleted -> TaskStatusType.RESOLVED
        isApproved -> TaskStatusType.RESOLVED
        !verifiedBy.isNullOrEmpty() && verifiedAt != null -> TaskStatusType.RESOLVED
        dueTimestamp != null && dueTimestamp < now -> TaskStatusType.OVERDUE
        !assignedToUid.isNullOrEmpty() -> TaskStatusType.CLAIMED
        else -> TaskStatusType.PENDING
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
