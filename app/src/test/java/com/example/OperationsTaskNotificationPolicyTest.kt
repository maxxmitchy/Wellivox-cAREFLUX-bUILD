package com.example

import com.example.data.OperationTask
import com.example.util.OperationsTaskNotificationPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperationsTaskNotificationPolicyTest {
    private val branch = "branch-a"
    private val createdAt = 1_800_000_000_000L

    private fun task(
        branchId: String = branch,
        isCompleted: Boolean = false,
        assignedToName: String? = null,
        assignedToUid: String? = null
    ) = OperationTask(
        title = "Restock review",
        description = "Review low stock",
        urgency = "High",
        category = "Inventory",
        branchId = branchId,
        isCompleted = isCompleted,
        assignedToName = assignedToName,
        assignedToUid = assignedToUid,
        createdAt = createdAt
    )

    @Test
    fun onlyOpenUnassignedTasksInTheActiveBranchAreBroadcast() {
        assertTrue(OperationsTaskNotificationPolicy.isUnclaimed(task(), branch))
        assertTrue(OperationsTaskNotificationPolicy.isUnclaimed(task(assignedToName = "All Staff"), branch))
        assertTrue(OperationsTaskNotificationPolicy.isUnclaimed(task(assignedToName = "Unassigned"), branch))
        assertFalse(OperationsTaskNotificationPolicy.isUnclaimed(task(branchId = "branch-b"), branch))
        assertFalse(OperationsTaskNotificationPolicy.isUnclaimed(task(isCompleted = true), branch))
        assertFalse(OperationsTaskNotificationPolicy.isUnclaimed(task(assignedToName = "Ada"), branch))
        assertFalse(OperationsTaskNotificationPolicy.isUnclaimed(task(assignedToUid = "staff-uid"), branch))
    }

    @Test
    fun firstReminderIsDueAfterFifteenMinutes() {
        assertFalse(
            OperationsTaskNotificationPolicy.shouldSendReminder(
                createdAt, 0L, createdAt + OperationsTaskNotificationPolicy.REMINDER_INTERVAL_MS - 1
            )
        )
        assertTrue(
            OperationsTaskNotificationPolicy.shouldSendReminder(
                createdAt, 0L, createdAt + OperationsTaskNotificationPolicy.REMINDER_INTERVAL_MS
            )
        )
    }

    @Test
    fun subsequentRemindersAreAtLeastFifteenMinutesApart() {
        val lastReminder = createdAt + 20L * 60 * 1000
        assertFalse(
            OperationsTaskNotificationPolicy.shouldSendReminder(
                createdAt, lastReminder, lastReminder + OperationsTaskNotificationPolicy.REMINDER_INTERVAL_MS - 1
            )
        )
        assertTrue(
            OperationsTaskNotificationPolicy.shouldSendReminder(
                createdAt, lastReminder, lastReminder + OperationsTaskNotificationPolicy.REMINDER_INTERVAL_MS
            )
        )
    }

    @Test
    fun managerEscalationStartsAfterThirtyMinutesAndRepeatsEveryFifteen() {
        val firstEscalation = createdAt + OperationsTaskNotificationPolicy.ESCALATION_AFTER_MS
        assertFalse(OperationsTaskNotificationPolicy.shouldEscalate(createdAt, 0L, firstEscalation - 1))
        assertTrue(OperationsTaskNotificationPolicy.shouldEscalate(createdAt, 0L, firstEscalation))
        assertFalse(
            OperationsTaskNotificationPolicy.shouldEscalate(
                createdAt, firstEscalation, firstEscalation + OperationsTaskNotificationPolicy.REMINDER_INTERVAL_MS - 1
            )
        )
        assertTrue(
            OperationsTaskNotificationPolicy.shouldEscalate(
                createdAt, firstEscalation, firstEscalation + OperationsTaskNotificationPolicy.REMINDER_INTERVAL_MS
            )
        )
    }
}
