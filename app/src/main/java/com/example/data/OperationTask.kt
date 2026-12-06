package com.example.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "operations_tasks",
    indices = [
        Index(value = ["isCompleted"]),
        Index(value = ["createdAt"]),
        Index(value = ["category"]),
        Index(value = ["assignedToUid"]),
        Index(value = ["branchId"]),
        Index(value = ["inventoryItemId"]),
        Index(value = ["taskType"]),
        Index(value = ["inventoryBatchId"]),
        Index(value = ["inventoryBatchGlobalId"]),
        Index(value = ["taskGlobalId"]),
        Index(value = ["inventoryItemGlobalId"]),
        Index(value = ["patientGlobalId"])
    ]
)
data class OperationTask(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val title: String,
    val description: String,
    val urgency: String, // High, Medium, Low
    val category: String, // Manual, AI Insight, Patient Follow-up, Revenue & Retention, Clinical Intelligence, Stock Transfer
    val isCompleted: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val verifiedBy: String? = null,
    val verificationNotes: String? = null,
    /** Immutable physical count captured when inventory verification succeeds. */
    val verifiedCountedQuantity: Int? = null,
    /** System stock immediately before the verification reconciliation. */
    val verifiedSystemQuantity: Int? = null,
    /** Reconciliation delta captured at verification time. */
    val verifiedStockVariance: Int? = null,
    /** Immutable per-batch physical count evidence captured during multi-batch verification. */
    val verifiedBatchCountsJson: String? = null,
    val verificationChannel: String? = null,
    val verificationCustomerName: String? = null,
    val verifiedAt: Long? = null,
    val isApproved: Boolean = false,
    val approvedBy: String? = null,
    val approvedAt: Long? = null,
    val approvalNotes: String? = null,
    val assignedToName: String? = null,
    val assignedToUid: String? = null,
    val branchId: String = "",
    val originatingUserUid: String = "",
    val inventoryItemId: Int? = null,
    val taskType: String? = null, // EXPIRY_AUDIT, CYCLE_COUNT, LOW_STOCK_VERIFICATION, STOCK_TRANSFER, GENERAL, LEGACY_UNRESOLVED
    val dueTimestamp: Long? = null,
    val inventoryBatchId: Int? = null,
    val inventoryBatchGlobalId: String? = null,
    /** Device-independent inventory identity; inventoryItemId remains a local Room join key. */
    val inventoryItemGlobalId: String? = null,
    /** Stable patient identity shared across installations; patientId remains a local Room join key. */
    val patientId: Int? = null,
    val patientGlobalId: String? = null,
    /** Stable task identity shared across installations; id remains a local Room key. */
    @ColumnInfo(defaultValue = "''")
    val taskGlobalId: String = ""
)


/**
 * Returns true only when a change made while the verification form was open
 * invalidates the staff member's authority or the inventory target they counted.
 * Descriptive metadata (title, description, urgency, due date, etc.) may safely
 * refresh without forcing the user to discard a physical count.
 */
internal fun OperationTask.hasVerificationConflictWith(latest: OperationTask): Boolean {
    fun stableOrLocalIdChanged(
        localId: Int?,
        latestLocalId: Int?,
        globalId: String?,
        latestGlobalId: String?
    ): Boolean {
        val currentGlobal = globalId?.takeIf { it.isNotBlank() }
        val latestGlobal = latestGlobalId?.takeIf { it.isNotBlank() }
        return if (currentGlobal != null && latestGlobal != null) {
            currentGlobal != latestGlobal
        } else {
            localId != latestLocalId
        }
    }

    val currentAssigneeUid = assignedToUid?.takeIf { it.isNotBlank() }
    val latestAssigneeUid = latest.assignedToUid?.takeIf { it.isNotBlank() }
    val assigneeChanged = if (currentAssigneeUid != null && latestAssigneeUid != null) {
        currentAssigneeUid != latestAssigneeUid
    } else {
        !assignedToName.isNullOrBlank() &&
            !latest.assignedToName.isNullOrBlank() &&
            !assignedToName.equals(latest.assignedToName, ignoreCase = true)
    }

    return id != latest.id ||
        (taskGlobalId.isNotBlank() && latest.taskGlobalId.isNotBlank() && taskGlobalId != latest.taskGlobalId) ||
        branchId != latest.branchId ||
        originatingUserUid != latest.originatingUserUid ||
        isCompleted != latest.isCompleted ||
        assigneeChanged ||
        taskType != latest.taskType ||
        stableOrLocalIdChanged(inventoryItemId, latest.inventoryItemId, inventoryItemGlobalId, latest.inventoryItemGlobalId) ||
        stableOrLocalIdChanged(inventoryBatchId, latest.inventoryBatchId, inventoryBatchGlobalId, latest.inventoryBatchGlobalId) ||
        stableOrLocalIdChanged(patientId, latest.patientId, patientGlobalId, latest.patientGlobalId)
}


/**
 * Applies only evidence entered in the verification form to the latest persisted
 * task. Task identity and assignment must continue to come from the persisted row.
 */
internal fun OperationTask.withVerificationEvidence(
    verificationBatchId: Int? = null,
    verificationBatchGlobalId: String? = null,
    verificationBatchCountsJson: String? = null
): OperationTask = copy(
    inventoryBatchId = verificationBatchId ?: inventoryBatchId,
    inventoryBatchGlobalId = verificationBatchGlobalId?.takeIf { it.isNotBlank() } ?: inventoryBatchGlobalId,
    verifiedBatchCountsJson = verificationBatchCountsJson?.takeIf { it.isNotBlank() } ?: verifiedBatchCountsJson
)
