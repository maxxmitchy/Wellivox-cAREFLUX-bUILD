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

val OperationTask.requiresVerification: Boolean
    get() = taskType in listOf("EXPIRY_AUDIT", "CYCLE_COUNT", "LOW_STOCK_VERIFICATION", "STOCK_TRANSFER", "STOCK_TRANSFER_RECEIPT", "INVENTORY_RECONCILE", "PATIENT_FOLLOW_UP") ||
            category in listOf("Clinical Intelligence", "AI Insight", "Stock Transfer", "Patient Follow-up") ||
            title.contains("Verification", ignoreCase = true) ||
            title.contains("Audit", ignoreCase = true) ||
            title.contains("Reconcile", ignoreCase = true) ||
            title.contains("Expiry", ignoreCase = true)

val OperationTask.requiresApproval: Boolean
    get() = (!isApproved && !verifiedBy.isNullOrBlank()) ||
            urgency.equals("CRITICAL", ignoreCase = true) ||
            taskType == "STOCK_TRANSFER" ||
            taskType == "STOCK_TRANSFER_RECEIPT"

