package com.example.ui.components.operations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.Customer
import com.example.data.InventoryItem
import com.example.data.OperationTask
import org.json.JSONArray
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

enum class TaskPillTone {
    CRITICAL,
    PENDING,
    GOOD
}

data class TaskStatusPillModel(
    val label: String,
    val tone: TaskPillTone
)

data class TaskBatchEvidenceRow(
    val batchNumber: String,
    val recordedQuantity: Int,
    val countedQuantity: Int,
    val variance: Int
)

fun parseVerifiedBatchEvidence(json: String?): List<TaskBatchEvidenceRow> {
    val raw = json?.trim().orEmpty()
    if (raw.isEmpty()) return emptyList()
    return runCatching {
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index) ?: return@mapNotNull null
            if (!obj.has("recordedQuantity") || !obj.has("countedQuantity")) {
                return@mapNotNull null
            }
            val recordedQuantity = obj.optInt("recordedQuantity", -1)
            val countedQuantity = obj.optInt("countedQuantity", -1)
            // Negative values are legacy/missing-data sentinels, not physical stock.
            if (recordedQuantity < 0 || countedQuantity < 0) return@mapNotNull null
            val batchNumber = obj.optString("batchNumber", "").trim()
                .ifBlank { "Batch ${index + 1}" }
            TaskBatchEvidenceRow(
                batchNumber = batchNumber,
                recordedQuantity = recordedQuantity,
                countedQuantity = countedQuantity,
                variance = countedQuantity - recordedQuantity
            )
        }
    }.getOrDefault(emptyList())
}

fun resolveTaskDisplayTitle(
    task: OperationTask,
    inventoryItem: InventoryItem? = null,
    patient: Customer? = null
): String {
    task.title.trim().takeIf { it.isNotBlank() }?.let { return it }

    val product = inventoryItem?.name?.trim()?.takeIf { it.isNotBlank() }
    val patientName = patient?.name?.trim()?.takeIf { it.isNotBlank() }
        ?: task.verificationCustomerName?.trim()?.takeIf { it.isNotBlank() }
    return when (task.taskType?.uppercase(Locale.getDefault())) {
        "CYCLE_COUNT" -> if (product != null) "Verify $product stock" else "Verify inventory stock"
        "LOW_STOCK_VERIFICATION" -> if (product != null) "Verify low stock: $product" else "Verify low stock"
        "EXPIRY_AUDIT" -> if (product != null) "Review $product expiry" else "Review product expiry"
        "INVENTORY_RECONCILE" -> if (product != null) "Review $product stock discrepancy" else "Review stock discrepancy"
        "PRICE_VERIFICATION" -> if (product != null) "Verify $product price" else "Verify selling price"
        "COLD_CHAIN" -> "Review refrigerator temperature"
        "RESTOCK", "RESTOCK_DECISION" -> if (product != null) "Follow up $product replenishment" else "Follow up replenishment"
        "PATIENT_FOLLOW_UP" -> if (patientName != null) "Follow up with $patientName" else "Complete patient follow-up"
        "QUARANTINE_ACTION" -> if (product != null) "Review quarantined $product" else "Review quarantined stock"
        "STOCK_TRANSFER", "STOCK_TRANSFER_RECEIPT" -> "Verify stock transfer"
        "CONTROLLED_DRUG_AUDIT" -> "Review controlled-drug register"
        "COMPLIANCE_AUDIT" -> "Complete compliance audit"
        else -> "Operational task"
    }
}

fun sanitizeTaskDescription(
    task: OperationTask,
    inventoryItem: InventoryItem? = null,
    patient: Customer? = null
): String {
    var cleaned = task.description.trim()
    if (cleaned.startsWith("Assignee:", ignoreCase = true) && cleaned.contains("|")) {
        cleaned = cleaned.substringAfter("|").trim()
    }
    if (cleaned.startsWith("instructions:", ignoreCase = true)) {
        cleaned = cleaned.substringAfter(":").trim()
    }
    if (cleaned.contains("| instructions:", ignoreCase = true)) {
        val before = cleaned.substringBefore("| instructions:").trim()
        val after = cleaned.substringAfter("| instructions:").trim()
        cleaned = if (after.isNotBlank()) after else before
    }
    if (cleaned.isNotBlank()) {
        return cleaned
    }
    val productName = inventoryItem?.name?.trim()?.takeIf { it.isNotBlank() }
    val patientName = patient?.name?.trim()?.takeIf { it.isNotBlank() }
        ?: task.verificationCustomerName?.trim()?.takeIf { it.isNotBlank() }
    return when (task.taskType) {
        "CYCLE_COUNT", "LOW_STOCK_VERIFICATION" ->
            if (productName != null) "Count physical stock for $productName and reconcile any difference."
            else "Count physical shelf stock and reconcile any difference."
        "EXPIRY_AUDIT" ->
            if (productName != null) "Inspect batch expiry dates for $productName and log disposition."
            else "Check active batch expiry dates and record the verified outcome."
        "INVENTORY_RECONCILE" ->
            if (productName != null) "Investigate recorded discrepancy for $productName."
            else "Investigate recorded quantity discrepancy before adjusting stock."
        "PRICE_VERIFICATION" ->
            if (productName != null) "Confirm the active selling price for $productName."
            else "Confirm the branch selling price on the shelf."
        "RESTOCK", "RESTOCK_DECISION" ->
            if (productName != null) "Review replenishment order for $productName."
            else "Review replenishment status and update branch stock."
        "COLD_CHAIN" -> "Check refrigerator reading against expected range and document outcome."
        "PATIENT_FOLLOW_UP" ->
            if (patientName != null) "Follow up with $patientName on scheduled care."
            else "Complete scheduled patient clinical follow-up."
        else -> ""
    }
}

fun resolveSingleCardStatusPill(
    task: OperationTask,
    effectiveState: OperationTaskState,
    priority: TaskPriorityType,
    isOverdue: Boolean,
    nowMs: Long = System.currentTimeMillis()
): TaskStatusPillModel {
    if (effectiveState == OperationTaskState.LEGACY_UNRESOLVED) {
        return TaskStatusPillModel("Blocked", TaskPillTone.CRITICAL)
    }
    if (task.isCompleted && task.requiresApproval && !task.isApproved) {
        return TaskStatusPillModel("Needs approval", TaskPillTone.PENDING)
    }
    if (effectiveState == OperationTaskState.RESOLVED || task.isCompleted) {
        return TaskStatusPillModel("Completed", TaskPillTone.GOOD)
    }
    if (isOverdue) {
        return TaskStatusPillModel(
            label = if (priority == TaskPriorityType.CRITICAL || priority == TaskPriorityType.HIGH) "Urgent" else "Overdue",
            tone = TaskPillTone.CRITICAL
        )
    }
    if (priority == TaskPriorityType.CRITICAL) {
        return TaskStatusPillModel("Urgent", TaskPillTone.CRITICAL)
    }
    if (priority == TaskPriorityType.HIGH) {
        return TaskStatusPillModel("High priority", TaskPillTone.CRITICAL)
    }
    val dueAt = task.dueTimestamp ?: 0L
    if (dueAt > 0L && isSameLocalDay(dueAt, nowMs)) {
        return TaskStatusPillModel("Due today", TaskPillTone.PENDING)
    }
    return when (priority) {
        TaskPriorityType.MEDIUM -> TaskStatusPillModel("Action needed", TaskPillTone.PENDING)
        TaskPriorityType.LOW -> TaskStatusPillModel("Ready", TaskPillTone.GOOD)
        else -> TaskStatusPillModel("Action needed", TaskPillTone.PENDING)
    }
}

fun formatTaskCategoryChip(task: OperationTask): String {
    return when (task.taskType?.uppercase(Locale.getDefault())) {
        "COLD_CHAIN" -> "Cold chain"
        "CYCLE_COUNT", "EXPIRY_AUDIT", "LOW_STOCK_VERIFICATION", "INVENTORY_RECONCILE", "QUARANTINE_ACTION", "STOCK_TRANSFER" -> "Inventory"
        "PRICE_VERIFICATION" -> "Pricing"
        "RESTOCK", "RESTOCK_DECISION" -> "Procurement"
        "PATIENT_FOLLOW_UP" -> "Patient care"
        "CONTROLLED_DRUG_AUDIT", "COMPLIANCE_AUDIT" -> "Compliance"
        else -> {
            val raw = task.category.trim()
            if (raw.isBlank() || raw.equals("Manual", ignoreCase = true)) {
                "General"
            } else {
                raw.replace('_', ' ')
                    .lowercase(Locale.getDefault())
                    .replaceFirstChar { ch ->
                        if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
                    }
            }
        }
    }
}

fun formatTaskTimeChip(
    task: OperationTask,
    isOverdue: Boolean,
    nowMs: Long = System.currentTimeMillis()
): String? {
    if (task.isCompleted && task.verifiedAt != null && task.verifiedAt > 0L) {
        return "Submitted ${formatShortTimestamp(task.verifiedAt, nowMs)}"
    }
    val dueAt = task.dueTimestamp ?: 0L
    if (dueAt <= 0L) return null
    return if (isOverdue && !task.isCompleted) {
        "Overdue · ${formatCompactDuration(nowMs - dueAt)}"
    } else {
        "Due ${formatShortTimestamp(dueAt, nowMs)}"
    }
}

fun formatTaskContextMetricChip(
    task: OperationTask,
    inventoryItem: InventoryItem?,
    patient: Customer?,
    activeBatchCount: Int
): String? {
    val verifiedSystem = task.verifiedSystemQuantity?.takeIf { it >= 0 }
    val verifiedCount = task.verifiedCountedQuantity?.takeIf { it >= 0 }
    if (verifiedSystem != null && verifiedCount != null) {
        val variance = verifiedCount - verifiedSystem
        val signed = if (variance > 0) "+$variance" else variance.toString()
        return "Net change $signed"
    }
    if (verifiedCount != null) {
        return "Counted $verifiedCount units"
    }
    val batchEvidence = parseVerifiedBatchEvidence(task.verifiedBatchCountsJson)
    if (batchEvidence.isNotEmpty()) {
        return "${batchEvidence.size} ${if (batchEvidence.size == 1) "batch" else "batches"}"
    }
    if (activeBatchCount > 0) {
        return "$activeBatchCount ${if (activeBatchCount == 1) "batch" else "batches"}"
    }
    if (task.taskType == "PRICE_VERIFICATION" && inventoryItem != null) {
        val formattedPrice = NumberFormat.getNumberInstance(Locale.US).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }.format(inventoryItem.price)
        return "₦$formattedPrice"
    }
    if (inventoryItem != null) {
        return "On hand: ${inventoryItem.stockQuantity}"
    }
    val patientName = patient?.name?.trim()?.takeIf { it.isNotBlank() }
        ?: task.verificationCustomerName?.trim()?.takeIf { it.isNotBlank() }
    if (patientName != null) {
        return patientName
    }
    if (task.requiresApproval && !task.isApproved && task.isCompleted) {
        return "Requires review"
    }
    return null
}

fun formatTaskOwnershipLabel(
    task: OperationTask,
    isUnassigned: Boolean,
    isAssignedToMe: Boolean,
    displayAssignee: String
): Pair<String, String> {
    if (task.isCompleted) {
        val completer = task.verifiedBy?.trim()?.takeIf { it.isNotBlank() }
            ?: displayAssignee.takeIf { it.isNotBlank() && !it.equals("Unassigned", ignoreCase = true) }
            ?: "Branch staff"
        return "Completed by " to completer
    }
    if (isUnassigned) {
        return "Unassigned · " to "Branch team"
    }
    if (isAssignedToMe) {
        return "Assigned to " to "You"
    }
    return "Assigned to " to displayAssignee.ifBlank { "Staff" }
}

fun resolvePrimaryActionLabel(
    task: OperationTask,
    canClaim: Boolean,
    isTaskBeingClaimed: Boolean,
    isManagerReview: Boolean
): String {
    if (isManagerReview) return "Review"
    if (canClaim) return if (isTaskBeingClaimed) "Claiming…" else "Take task"
    return when (task.taskType?.uppercase(Locale.getDefault())) {
        "CYCLE_COUNT", "LOW_STOCK_VERIFICATION", "EXPIRY_AUDIT", "INVENTORY_RECONCILE", "QUARANTINE_ACTION", "STOCK_TRANSFER" -> "Verify stock"
        "COLD_CHAIN" -> "Log reading"
        "PRICE_VERIFICATION" -> "Verify price"
        "RESTOCK", "RESTOCK_DECISION" -> "Add to order"
        else -> "Complete"
    }
}

private fun isSameLocalDay(timeA: Long, timeB: Long): Boolean {
    val calA = Calendar.getInstance().apply { timeInMillis = timeA }
    val calB = Calendar.getInstance().apply { timeInMillis = timeB }
    return calA.get(Calendar.YEAR) == calB.get(Calendar.YEAR) &&
        calA.get(Calendar.DAY_OF_YEAR) == calB.get(Calendar.DAY_OF_YEAR)
}

internal fun formatShortTimestamp(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    return if (isSameLocalDay(timestampMs, nowMs)) {
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timestampMs))
    } else {
        SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(timestampMs))
    }
}

private fun formatCompactDuration(durationMs: Long): String {
    val totalMinutes = (abs(durationMs) / 60_000L).coerceAtLeast(1L)
    val hours = totalMinutes / 60L
    val days = hours / 24L
    return when {
        days >= 1L -> "${days}d"
        hours >= 1L -> "${hours}h ${totalMinutes % 60L}m".removeSuffix(" 0m")
        else -> "${totalMinutes} min"
    }
}

@Composable
fun <T> ResponsiveTaskCardGrid(
    items: List<T>,
    modifier: Modifier = Modifier,
    twoColumnMinWidth: Dp = 600.dp,
    gap: Dp = 13.dp,
    itemContent: @Composable (item: T, itemModifier: Modifier) -> Unit
) {
    if (items.isEmpty()) return
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        if (maxWidth >= twoColumnMinWidth) {
            val rows = items.chunked(2)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(gap)
            ) {
                rows.forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            itemContent(rowItems[0], Modifier.fillMaxWidth())
                        }
                        if (rowItems.size > 1) {
                            Box(modifier = Modifier.weight(1f)) {
                                itemContent(rowItems[1], Modifier.fillMaxWidth())
                            }
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(gap)
            ) {
                items.forEach { item ->
                    itemContent(item, Modifier.fillMaxWidth())
                }
            }
        }
    }
}
