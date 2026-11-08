package com.example.util

import com.example.data.OperationTask

/**
 * Deterministic policy for branch-scoped unclaimed task reminders.
 * The worker persists dispatch timestamps; this policy only decides when an alert is due.
 */
object OperationsTaskNotificationPolicy {
    const val REMINDER_INTERVAL_MS = 15L * 60 * 1000
    const val ESCALATION_AFTER_MS = 30L * 60 * 1000

    fun isUnclaimed(task: OperationTask, branchId: String): Boolean {
        if (branchId.isBlank() || task.branchId != branchId || task.isCompleted) return false
        if (!task.assignedToUid.isNullOrBlank()) return false
        return task.assignedToName.isNullOrBlank() ||
            task.assignedToName.equals("All Staff", ignoreCase = true) ||
            task.assignedToName.equals("Unassigned", ignoreCase = true)
    }

    fun shouldSendReminder(
        oldestCreatedAt: Long,
        lastReminderAt: Long,
        now: Long
    ): Boolean {
        val lastReminder = if (lastReminderAt > 0L) lastReminderAt else oldestCreatedAt
        val dueAt = maxOf(
            oldestCreatedAt + REMINDER_INTERVAL_MS,
            lastReminder + REMINDER_INTERVAL_MS
        )
        return now >= dueAt
    }

    fun shouldEscalate(
        oldestCreatedAt: Long,
        lastEscalationAt: Long,
        now: Long
    ): Boolean {
        return now >= oldestCreatedAt + ESCALATION_AFTER_MS &&
            (lastEscalationAt <= 0L || now - lastEscalationAt >= REMINDER_INTERVAL_MS)
    }
}
