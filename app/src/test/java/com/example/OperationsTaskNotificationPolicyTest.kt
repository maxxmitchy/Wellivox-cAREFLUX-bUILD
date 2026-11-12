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
    @Test
    fun claimedOpenTasksAreEligibleForVerificationReminders() {
        assertTrue(
            OperationsTaskNotificationPolicy.isClaimedAndAwaitingWork(
                task(assignedToName = "Carl Terrel", assignedToUid = "staff-uid"),
                branch
            )
        )
        assertFalse(
            OperationsTaskNotificationPolicy.isClaimedAndAwaitingWork(
                task(assignedToName = "Carl Terrel", assignedToUid = "staff-uid", isCompleted = true),
                branch
            )
        )
        assertFalse(
            OperationsTaskNotificationPolicy.isClaimedAndAwaitingWork(
                task(branchId = "branch-b", assignedToName = "Carl Terrel", assignedToUid = "staff-uid"),
                branch
            )
        )
        assertFalse(
            OperationsTaskNotificationPolicy.isClaimedAndAwaitingWork(
                task(assignedToName = "Unassigned"),
                branch
            )
        )
    }

    @Test
    fun taskNotificationsAreImmediateThenRespectTheirConfiguredReminderInterval() {
        assertTrue(OperationsTaskNotificationPolicy.shouldNotifyTask(createdAt, 0L, createdAt))
        val lastSent = createdAt + 5L * 60 * 1000
        val interval = OperationsTaskNotificationPolicy.CLAIMED_TASK_REMINDER_INTERVAL_MS
        assertFalse(OperationsTaskNotificationPolicy.shouldNotifyTask(createdAt, lastSent, lastSent + interval - 1, interval))
        assertTrue(OperationsTaskNotificationPolicy.shouldNotifyTask(createdAt, lastSent, lastSent + interval, interval))
        assertFalse(OperationsTaskNotificationPolicy.shouldNotifyTask(createdAt, 0L, createdAt - 1L))
    }

    @Test
    fun operationalNotificationsAreLimitedToSevenAmThroughNineFiftyNinePm() {
        fun time(hour: Int, minute: Int): Long =
            java.util.Calendar.getInstance().apply {
                set(2026, java.util.Calendar.NOVEMBER, 12, hour, minute, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis

        assertFalse(OperationsTaskNotificationPolicy.isWithinOperationalHours(time(6, 59)))
        assertTrue(OperationsTaskNotificationPolicy.isWithinOperationalHours(time(7, 0)))
        assertTrue(OperationsTaskNotificationPolicy.isWithinOperationalHours(time(21, 59)))
        assertFalse(OperationsTaskNotificationPolicy.isWithinOperationalHours(time(22, 0)))
    }

}
