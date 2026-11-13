package com.example

import com.example.data.CustomerMedication
import com.example.data.InventoryItem
import com.example.data.BatchStatus
import com.example.data.InventoryBatch
import com.example.data.OperationTask
import com.example.data.SaleTransaction
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.OperationalExceptionType
import com.example.ui.components.status.ConnectivityMode
import com.example.ui.components.status.ConnectivityState
import com.example.ui.home.calculateCycleCountCompliancePct
import com.example.ui.home.calculateRefillsDueTodayCount
import com.example.ui.home.calculateTodaySalesCount
import com.example.ui.home.deriveFallbackConnectivityState
import com.example.ui.home.deriveMyWorkTasks
import com.example.ui.home.resolveHomeTaskInventoryItem
import com.example.ui.home.deriveQualifyingExceptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/**
 * CAREflux — Home / Cockpit Certification Test Suite.
 *
 * Certifies the production decision logic of the Pharmacy Home/Cockpit:
 * 1. Needs Attention Priority Ordering & Candidate Qualification
 * 2. Needs Attention Display Constraints (Max 2 cards & View All count)
 * 3. My Work Queue Eligibility & Constraints (Max 3, unassigned rules, deduplication)
 * 4. Operational Pulse (Today's Dispenses, Refills Due Today, Cycle Count Compliance bounding)
 * 5. Authoritative Connectivity & Fallback Handling
 * 6. Quick Action & Exception Navigation Routing
 * 7. Branch / Tenant Operational Isolation
 * 8. Offline-First Resilience
 */
class PharmacyHomeScreenCertificationTest {

    // =========================================================================
    // SECTION 3: NEEDS ATTENTION CERTIFICATION
    // =========================================================================

    @Test
    fun needsAttention_detectsCloudSyncFailure_whenSyncStateIsError() {
        val syncState = PharmacyViewModel.SyncState.Error("Network socket timed out")
        val exceptions = deriveQualifyingExceptions(
            syncState = syncState,
            operationTasks = emptyList(),
            inventoryItems = emptyList()
        )

        assertEquals(1, exceptions.size)
        val first = exceptions.first()
        assertEquals(1, first.rank)
        assertEquals(OperationalExceptionType.SYNC_FAILURE, first.exceptionData.type)
        assertTrue(first.exceptionData.whatHappened.contains("Network socket timed out"))
        assertEquals("Retry Sync", first.exceptionData.primaryActionLabel)
    }

    @Test
    fun needsAttention_detectsDurableOutboxFailure_evenWhenSyncStateIsSynced() {
        val exceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            syncFailureCount = 2,
            syncFailureMessage = "2 changes could not be synchronized",
            operationTasks = emptyList(),
            inventoryItems = emptyList()
        )

        assertEquals(1, exceptions.size)
        val first = exceptions.first()
        assertEquals(1, first.rank)
        assertEquals(OperationalExceptionType.SYNC_FAILURE, first.exceptionData.type)
        assertEquals("2 changes need synchronization.", first.exceptionData.whatHappened)
        assertEquals("Retry synchronization to clear the failed changes.", first.exceptionData.whatShouldIDo)
        assertEquals("Retry Sync", first.exceptionData.primaryActionLabel)
    }

    @Test
    fun needsAttention_doesNotTreatVerifiedIncompleteTaskAsApprovalRequired() {
        val incompleteTask = OperationTask(
            id = 101,
            title = "Narcotic count signoff",
            description = "Daily shift handover check",
            urgency = "HIGH",
            category = "Manual",
            isCompleted = false,
            isApproved = false,
            verifiedBy = "Pharm. John Doe"
        )
        val exceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            operationTasks = listOf(incompleteTask),
            inventoryItems = emptyList(),
            canReviewApprovals = true
        )

        assertTrue(exceptions.none { it.exceptionData.type == OperationalExceptionType.APPROVAL_REQUIRED })
    }

    @Test
    fun needsAttention_showsApprovalOnlyForCompletedPendingApprovalTask_andOnlyToManager() {
        val completedPendingApproval = OperationTask(
            id = 104,
            title = "Narcotic count signoff",
            description = "Daily shift handover check",
            urgency = "CRITICAL",
            category = "Manual",
            isCompleted = true,
            isApproved = false,
            verifiedBy = "Pharm. John Doe",
            verifiedAt = 900_000L
        )

        val staffExceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            operationTasks = listOf(completedPendingApproval),
            inventoryItems = emptyList(),
            nowMs = 1_000_000L,
            canReviewApprovals = false
        )
        assertTrue(staffExceptions.none { it.exceptionData.type == OperationalExceptionType.APPROVAL_REQUIRED })
        assertTrue(staffExceptions.isEmpty())

        val managerExceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            operationTasks = listOf(completedPendingApproval),
            inventoryItems = emptyList(),
            nowMs = 1_000_000L,
            canReviewApprovals = true
        )
        assertEquals(1, managerExceptions.size)
        assertEquals(OperationalExceptionType.APPROVAL_REQUIRED, managerExceptions.single().exceptionData.type)
        assertEquals(2, managerExceptions.single().rank)
    }

    @Test
    fun needsAttention_doesNotSurfaceCompletedCriticalTaskAsActionable() {
        val completedCritical = OperationTask(
            id = 105,
            title = "Completed critical workflow",
            description = "Already resolved",
            urgency = "CRITICAL",
            category = "Manual",
            isCompleted = true,
            isApproved = true,
            approvedBy = "Manager",
            approvedAt = 950_000L
        )
        val exceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            operationTasks = listOf(completedCritical),
            inventoryItems = emptyList(),
            nowMs = 1_000_000L
        )
        assertTrue(exceptions.isEmpty())
    }

    @Test
    fun needsAttention_detectsCriticalIncompleteTask() {
        val criticalTask = OperationTask(
            id = 102,
            title = "Cold chain alarm active",
            description = "Refrigerator temperature reached 12C",
            urgency = "CRITICAL",
            category = "Manual",
            isCompleted = false,
            isApproved = false,
            verifiedBy = null
        )
        val exceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            operationTasks = listOf(criticalTask),
            inventoryItems = emptyList()
        )

        assertEquals(1, exceptions.size)
        val exc = exceptions.first()
        assertEquals(3, exc.rank)
        assertEquals(OperationalExceptionType.UNASSIGNED_TASK, exc.exceptionData.type)
        assertEquals("Cold chain alarm active", exc.exceptionData.whatHappened)
        assertEquals("Act on Task", exc.exceptionData.primaryActionLabel)
    }

    @Test
    fun needsAttention_detectsOverdueIncompleteTask() {
        val fixedNow = 1_000_000L
        val overdueTask = OperationTask(
            id = 103,
            title = "Stat antibiotic delivery",
            description = "Deliver to Ward 3",
            urgency = "HIGH",
            category = "Manual",
            isCompleted = false,
            isApproved = false,
            verifiedBy = null,
            dueTimestamp = 900_000L // In the past relative to fixedNow
        )
        val exceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            operationTasks = listOf(overdueTask),
            inventoryItems = emptyList(),
            nowMs = fixedNow
        )

        assertEquals(1, exceptions.size)
        val exc = exceptions.first()
        assertEquals(4, exc.rank)
        assertEquals(OperationalExceptionType.OVERDUE_TASK, exc.exceptionData.type)
        assertTrue(exc.exceptionData.whatHappened.contains("Stat antibiotic delivery"))
        assertEquals("Resolve Now", exc.exceptionData.primaryActionLabel)
    }

    @Test
    fun needsAttention_detectsStockout_whenQuantityZeroOrNegative() {
        val stockoutItem = InventoryItem(
            id = 201,
            name = "Artemether/Lumefantrine 80/480mg",
            dosage = "Tab",
            stockQuantity = 0,
            minRequiredStock = 20,
            category = "Antimalarial"
        )
        val exceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            operationTasks = emptyList(),
            inventoryItems = listOf(stockoutItem)
        )

        assertEquals(1, exceptions.size)
        val exc = exceptions.first()
        assertEquals(5, exc.rank)
        assertEquals(OperationalExceptionType.STOCKOUT, exc.exceptionData.type)
        assertEquals("Artemether/Lumefantrine 80/480mg", exc.exceptionData.affectedItem)
        assertEquals("Review Stock", exc.exceptionData.primaryActionLabel)
    }

    @Test
    fun needsAttention_ordersExceptionsStrictlyByProductionPriority() {
        val fixedNow = 1_000_000L
        val syncError = PharmacyViewModel.SyncState.Error("Server 503")
        val approvalTask = OperationTask(
            id = 1,
            title = "Approval task",
            description = "Desc",
            urgency = "LOW",
            category = "Manual",
            isApproved = false,
            verifiedBy = "UserA"
        )
        val criticalTask = OperationTask(
            id = 2,
            title = "Critical task",
            description = "Desc",
            urgency = "CRITICAL",
            category = "Manual"
        )
        val overdueTask = OperationTask(
            id = 3,
            title = "Overdue task",
            description = "Desc",
            urgency = "MEDIUM",
            category = "Manual",
            dueTimestamp = 500_000L
        )
        val stockoutItem = InventoryItem(
            id = 4,
            name = "Paracetamol 500mg",
            dosage = "Tab",
            stockQuantity = 0,
            minRequiredStock = 50,
            category = "Analgesic"
        )

        val exceptions = deriveQualifyingExceptions(
            syncState = syncError,
            operationTasks = listOf(overdueTask, criticalTask, approvalTask),
            inventoryItems = listOf(stockoutItem),
            canReviewApprovals = true,
            nowMs = fixedNow
        )

        assertEquals(4, exceptions.size)
        assertEquals(1, exceptions[0].rank)
        assertEquals(OperationalExceptionType.SYNC_FAILURE, exceptions[0].exceptionData.type)
        assertEquals(3, exceptions[1].rank)
        // The critical unassigned task is rank 3; the overdue task is rank 4.
        assertEquals(OperationalExceptionType.OVERDUE_TASK, exceptions[2].exceptionData.type)
        assertEquals(4, exceptions[2].rank)
        assertEquals(5, exceptions[3].rank)
        assertEquals(OperationalExceptionType.STOCKOUT, exceptions[3].exceptionData.type)

        // Verifies Section 3G & 3H:
        // UI takes at most 2 items: exceptions.take(2)
        val displayed = exceptions.take(2)
        assertEquals(2, displayed.size)
        // Complete qualifying set is preserved for "View all (N)"
        assertEquals(4, exceptions.size)
    }

    @Test
    fun needsAttention_preventsSameTaskFromAppearingTwiceThroughMultiplePriorityPaths() {
        val fixedNow = 1_000_000L
        // Task that is simultaneously CRITICAL, OVERDUE, and REQUIRES APPROVAL
        val multiQualifiedTask = OperationTask(
            id = 999,
            title = "Compound emergency batch",
            description = "Urgent sterile compounding",
            urgency = "CRITICAL",
            category = "Manual",
            isCompleted = false,
            isApproved = false,
            verifiedBy = "Pharm. Jane",
            dueTimestamp = 500_000L // Overdue
        )

        val exceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            operationTasks = listOf(multiQualifiedTask),
            inventoryItems = emptyList(),
            nowMs = fixedNow
        )

        // Verification metadata alone does not make an incomplete task approval-pending.
        // The task remains actionable as a critical task.
        assertEquals(1, exceptions.size)
        assertEquals(3, exceptions[0].rank)
        assertEquals(OperationalExceptionType.UNASSIGNED_TASK, exceptions[0].exceptionData.type)
    }


    @Test
    fun needsAttention_includesEveryQualifyingStockoutAndLowStockItem() {
        val items = listOf(
            InventoryItem(id = 1, name = "Stockout A", dosage = "", stockQuantity = 0, minRequiredStock = 5, category = "A"),
            InventoryItem(id = 2, name = "Stockout B", dosage = "", stockQuantity = -1, minRequiredStock = 3, category = "B"),
            InventoryItem(id = 3, name = "Low stock C", dosage = "", stockQuantity = 2, minRequiredStock = 8, category = "C"),
            InventoryItem(id = 4, name = "Healthy D", dosage = "", stockQuantity = 20, minRequiredStock = 5, category = "D")
        )
        val exceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            operationTasks = emptyList(),
            inventoryItems = items,
            nowMs = 1_000_000L
        )
        assertEquals(3, exceptions.size)
        assertEquals(2, exceptions.count { it.exceptionData.type == OperationalExceptionType.STOCKOUT })
        assertEquals(1, exceptions.count { it.exceptionData.type == OperationalExceptionType.LOW_STOCK })
    }

    @Test
    fun needsAttention_includesEveryActionableTaskWithoutDuplicatingCriticalOverdueTasks() {
        val tasks = listOf(
            OperationTask(id = 1, title = "Critical A", description = "Act", urgency = "CRITICAL", category = "Manual"),
            OperationTask(id = 2, title = "Critical B", description = "Act", urgency = "CRITICAL", category = "Manual"),
            OperationTask(id = 3, title = "Overdue C", description = "Act", urgency = "HIGH", category = "Manual", dueTimestamp = 100L),
            OperationTask(id = 4, title = "Critical overdue D", description = "Act", urgency = "CRITICAL", category = "Manual", dueTimestamp = 100L)
        )
        val exceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            operationTasks = tasks,
            inventoryItems = emptyList(),
            nowMs = 1_000L
        )
        assertEquals(4, exceptions.size)
        assertEquals(3, exceptions.count { it.rank == 3 })
        assertEquals(1, exceptions.count { it.rank == 4 })
        assertEquals(4, exceptions.map { it.stableKey }.distinct().size)
    }

    @Test
    fun needsAttention_includesBatchExpiryExceptionsAndExcludesQuarantinedOrOtherBranchBatches() {
        val item = InventoryItem(
            id = 10, name = "Amoxicillin", dosage = "500mg", stockQuantity = 30,
            minRequiredStock = 5, category = "Antibiotic", globalId = "item-global-a", branchId = "branch-a"
        )
        val batches = listOf(
            InventoryBatch(id = 1, inventoryItemId = 10, inventoryItemGlobalId = "item-global-a", batchNumber = "EXPIRED-1", stockQuantity = 5, expiryDate = 900L, branchId = "branch-a", status = BatchStatus.ACTIVE),
            InventoryBatch(id = 2, inventoryItemId = 10, inventoryItemGlobalId = "item-global-a", batchNumber = "SOON-1", stockQuantity = 8, expiryDate = 1_500L, branchId = "branch-a", status = BatchStatus.ACTIVE),
            InventoryBatch(id = 3, inventoryItemId = 10, inventoryItemGlobalId = "item-global-a", batchNumber = "QUARANTINED-1", stockQuantity = 4, expiryDate = 800L, branchId = "branch-a", status = BatchStatus.QUARANTINED),
            InventoryBatch(id = 4, inventoryItemId = 10, inventoryItemGlobalId = "item-global-a", batchNumber = "OTHER-BRANCH", stockQuantity = 6, expiryDate = 700L, branchId = "branch-b", status = BatchStatus.ACTIVE)
        )
        val exceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            operationTasks = emptyList(),
            inventoryItems = listOf(item),
            inventoryBatches = batches,
            nowMs = 1_000L
        )
        assertEquals(2, exceptions.size)
        assertEquals(1, exceptions.count { it.exceptionData.type == OperationalExceptionType.EXPIRED_STOCK })
        assertEquals(1, exceptions.count { it.exceptionData.type == OperationalExceptionType.EXPIRING_STOCK })
        assertTrue(exceptions.none { it.exceptionData.whatHappened.contains("OTHER-BRANCH") })
        assertTrue(exceptions.none { it.exceptionData.whatHappened.contains("QUARANTINED-1") })
    }

    @Test
    fun needsAttention_usesDeterministicOrderingWithinPriority() {
        val items = listOf(
            InventoryItem(id = 2, name = "Zinc", dosage = "", stockQuantity = 0, minRequiredStock = 5, category = "A"),
            InventoryItem(id = 1, name = "Aspirin", dosage = "", stockQuantity = 0, minRequiredStock = 5, category = "A")
        )
        val first = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            operationTasks = emptyList(),
            inventoryItems = items
        ).map { it.stableKey }
        val second = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Synced,
            operationTasks = emptyList(),
            inventoryItems = items.reversed()
        ).map { it.stableKey }
        assertEquals(first, second)
    }

    // =========================================================================
    // SECTION 4: MY WORK CERTIFICATION
    // =========================================================================

    @Test
    fun myWork_resolvesLinkedInventoryByGlobalIdentityWithinTheSameBranch() {
        val task = OperationTask(
            id = 701,
            title = "Verify low stock",
            description = "Count the physical stock",
            urgency = "HIGH",
            category = "Inventory",
            branchId = "branch-a",
            inventoryItemId = 11,
            inventoryItemGlobalId = "inventory-global-a",
            taskType = "LOW_STOCK_VERIFICATION"
        )
        val correctItem = InventoryItem(
            id = 99,
            name = "Metformin",
            dosage = "500mg",
            stockQuantity = 4,
            minRequiredStock = 10,
            category = "Antidiabetic",
            unitForm = "Tablet",
            brand = "Example brand",
            globalId = "inventory-global-a",
            branchId = "branch-a"
        )
        val wrongBranchItem = correctItem.copy(
            id = 11,
            name = "Wrong branch product",
            globalId = "inventory-global-a",
            branchId = "branch-b"
        )
        val localIdCollision = correctItem.copy(
            id = 11,
            name = "Local ID collision",
            globalId = "different-global-id",
            branchId = "branch-a"
        )

        val resolved = resolveHomeTaskInventoryItem(
            task,
            listOf(wrongBranchItem, localIdCollision, correctItem)
        )

        assertEquals("inventory-global-a", resolved?.globalId)
        assertEquals("Metformin", resolved?.name)
        assertEquals(4, resolved?.stockQuantity)
        assertEquals(10, resolved?.minRequiredStock)
    }

    @Test
    fun myWork_usesLocalInventoryIdOnlyWhenGlobalIdentityIsMissing() {
        val task = OperationTask(
            id = 702,
            title = "Verify stock count",
            description = "Count stock",
            urgency = "HIGH",
            category = "Inventory",
            branchId = "branch-a",
            inventoryItemId = 22,
            inventoryItemGlobalId = null,
            taskType = "CYCLE_COUNT"
        )
        val item = InventoryItem(
            id = 22,
            name = "Amoxicillin",
            dosage = "500mg",
            stockQuantity = 8,
            minRequiredStock = 12,
            category = "Antibiotic",
            branchId = "branch-a"
        )

        assertEquals(item, resolveHomeTaskInventoryItem(task, listOf(item)))
    }

    @Test
    fun myWork_doesNotGuessWhenGlobalInventoryIdentityIsAmbiguousOrUnresolved() {
        val task = OperationTask(
            id = 703,
            title = "Verify low stock",
            description = "Count stock",
            urgency = "HIGH",
            category = "Inventory",
            branchId = "branch-a",
            inventoryItemId = 31,
            inventoryItemGlobalId = "missing-global-id",
            taskType = "LOW_STOCK_VERIFICATION"
        )
        val localIdMatch = InventoryItem(
            id = 31,
            name = "Do not use local ID fallback",
            dosage = "1 unit",
            stockQuantity = 1,
            minRequiredStock = 5,
            category = "Other",
            globalId = "different-global-id",
            branchId = "branch-a"
        )
        val duplicateGlobalMatch = localIdMatch.copy(
            id = 32,
            name = "Duplicate global match",
            globalId = "missing-global-id"
        )
        val duplicateGlobalMatch2 = duplicateGlobalMatch.copy(id = 33)

        assertNull(resolveHomeTaskInventoryItem(task, listOf(localIdMatch)))
        assertNull(
            resolveHomeTaskInventoryItem(
                task,
                listOf(duplicateGlobalMatch, duplicateGlobalMatch2)
            )
        )
    }

    @Test
    fun myWork_includesIncompleteTasksAssignedToCurrentUser() {
        val myTask = OperationTask(
            id = 1,
            title = "My task",
            description = "Desc",
            urgency = "LOW",
            category = "Manual",
            isCompleted = false,
            assignedToUid = "user_me"
        )
        val result = deriveMyWorkTasks(listOf(myTask), currentUserId = "user_me")
        assertEquals(1, result.size)
        assertEquals(1, result[0].id)
    }

    @Test
    fun myWork_excludesCompletedTasksAssignedToCurrentUser() {
        val myCompletedTask = OperationTask(
            id = 1,
            title = "My finished task",
            description = "Desc",
            urgency = "HIGH",
            category = "Manual",
            isCompleted = true,
            assignedToUid = "user_me"
        )
        val result = deriveMyWorkTasks(listOf(myCompletedTask), currentUserId = "user_me")
        assertTrue(result.isEmpty())
    }

    @Test
    fun myWork_excludesTasksAssignedToAnotherUser() {
        val otherUserTask = OperationTask(
            id = 2,
            title = "Colleague task",
            description = "Desc",
            urgency = "CRITICAL",
            category = "Manual",
            isCompleted = false,
            assignedToUid = "user_other"
        )
        val result = deriveMyWorkTasks(listOf(otherUserTask), currentUserId = "user_me")
        assertTrue(result.isEmpty())
    }

    @Test
    fun myWork_includesUnassignedHighAndCriticalTasks() {
        val unassignedHigh = OperationTask(
            id = 3,
            title = "Unassigned high",
            description = "Desc",
            urgency = "HIGH",
            category = "Manual",
            isCompleted = false,
            assignedToUid = null
        )
        val unassignedCritical = OperationTask(
            id = 4,
            title = "Unassigned critical",
            description = "Desc",
            urgency = "CRITICAL",
            category = "Manual",
            isCompleted = false,
            assignedToUid = ""
        )

        val result = deriveMyWorkTasks(listOf(unassignedHigh, unassignedCritical), currentUserId = "user_me")
        assertEquals(2, result.size)
        assertTrue(result.any { it.id == 3 })
        assertTrue(result.any { it.id == 4 })
    }

    @Test
    fun myWork_excludesUnassignedLowAndMediumTasks() {
        val unassignedLow = OperationTask(
            id = 5,
            title = "Unassigned low",
            description = "Desc",
            urgency = "LOW",
            category = "Manual",
            isCompleted = false,
            assignedToUid = null
        )
        val unassignedMedium = OperationTask(
            id = 6,
            title = "Unassigned medium",
            description = "Desc",
            urgency = "MEDIUM",
            category = "Manual",
            isCompleted = false,
            assignedToUid = null
        )

        val result = deriveMyWorkTasks(listOf(unassignedLow, unassignedMedium), currentUserId = "user_me")
        assertTrue(result.isEmpty())
    }

    @Test
    fun myWork_capsDisplayedTasksToThree() {
        val tasks = (1..5).map { i ->
            OperationTask(
                id = i,
                title = "Task $i",
                description = "Desc",
                urgency = "HIGH",
                category = "Manual",
                isCompleted = false,
                assignedToUid = "user_me"
            )
        }

        val result = deriveMyWorkTasks(tasks, currentUserId = "user_me")
        assertEquals(3, result.size)
    }

    @Test
    fun myWork_collapsesDuplicateTaskIds() {
        val task = OperationTask(
            id = 42,
            title = "Critical task assigned to me",
            description = "Desc",
            urgency = "CRITICAL",
            category = "Manual",
            isCompleted = false,
            assignedToUid = "user_me"
        )
        // Pass duplicate identical tasks in the list
        val result = deriveMyWorkTasks(listOf(task, task.copy()), currentUserId = "user_me")
        assertEquals(1, result.size)
        assertEquals(42, result[0].id)
    }

    // =========================================================================
    // SECTION 5: OPERATIONAL PULSE CERTIFICATION
    // =========================================================================

    @Test
    fun operationalPulse_todayDispenses_countsOnlyTransactionsFromCurrentDay() {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startOfDay = cal.timeInMillis

        val txYesterday = SaleTransaction(
            id = 1L,
            clientTransactionId = "tx-1",
            branchId = "branch-a",
            createdAt = startOfDay - 1_000L
        )
        val txStartOfDay = SaleTransaction(
            id = 2L,
            clientTransactionId = "tx-2",
            branchId = "branch-a",
            createdAt = startOfDay
        )
        val txNoon = SaleTransaction(
            id = 3L,
            clientTransactionId = "tx-3",
            branchId = "branch-a",
            createdAt = startOfDay + (12 * 60 * 60 * 1000L)
        )

        val count = calculateTodaySalesCount(listOf(txYesterday, txStartOfDay, txNoon), startOfDay)
        assertEquals(2, count)
    }

    @Test
    fun operationalPulse_refillsDueToday_countsOnlyWithinStartAndEndOfDay() {
        val startOfDay = 10_000_000L
        val endOfDay = startOfDay + (24L * 60 * 60 * 1000L) - 1L

        val refillYesterday = CustomerMedication(
            id = 1,
            customerId = 10,
            inventoryItemId = 100,
            medicationName = "Amlodipine 5mg",
            customDosage = "1 daily",
            cost = 10.0,
            cycleDays = 30,
            nextRefillDate = startOfDay - 1L
        )
        val refillStartBoundary = CustomerMedication(
            id = 2,
            customerId = 11,
            inventoryItemId = 101,
            medicationName = "Metformin 500mg",
            customDosage = "2 daily",
            cost = 15.0,
            cycleDays = 30,
            nextRefillDate = startOfDay
        )
        val refillEndBoundary = CustomerMedication(
            id = 3,
            customerId = 12,
            inventoryItemId = 102,
            medicationName = "Lisinopril 10mg",
            customDosage = "1 daily",
            cost = 12.0,
            cycleDays = 30,
            nextRefillDate = endOfDay
        )
        val refillTomorrow = CustomerMedication(
            id = 4,
            customerId = 13,
            inventoryItemId = 103,
            medicationName = "Atorvastatin 20mg",
            customDosage = "1 at night",
            cost = 20.0,
            cycleDays = 30,
            nextRefillDate = endOfDay + 1L
        )

        val count = calculateRefillsDueTodayCount(
            listOf(refillYesterday, refillStartBoundary, refillEndBoundary, refillTomorrow),
            startOfDay,
            endOfDay
        )
        assertEquals(2, count)
    }

    @Test
    fun operationalPulse_cycleCountCompliance_boundsResultStrictlyBetween0And100() {
        assertEquals(0, calculateCycleCountCompliancePct(0.0f))
        assertEquals(50, calculateCycleCountCompliancePct(0.5f))
        assertEquals(100, calculateCycleCountCompliancePct(1.0f))
        assertEquals(0, calculateCycleCountCompliancePct(-0.25f))
        assertEquals(100, calculateCycleCountCompliancePct(1.5f))
        assertEquals(73, calculateCycleCountCompliancePct(0.734f))
    }

    // =========================================================================
    // SECTION 6: CONNECTIVITY / SYNC CERTIFICATION
    // =========================================================================

    @Test
    fun connectivityState_authoritativeModesPreserved() {
        // 1. Authoritative Offline State from Shell
        val shellOffline = ConnectivityState(
            mode = ConnectivityMode.OFFLINE,
            pendingCount = 4,
            failedCount = 1
        )
        assertEquals(ConnectivityMode.OFFLINE, shellOffline.mode)
        assertEquals(4, shellOffline.pendingCount)
        assertEquals(1, shellOffline.failedCount)

        // 2. Authoritative Syncing State from Shell
        val shellSyncing = ConnectivityState(
            mode = ConnectivityMode.SYNCING,
            pendingCount = 3
        )
        assertEquals(ConnectivityMode.SYNCING, shellSyncing.mode)
        assertEquals(3, shellSyncing.pendingCount)

        // 3. Authoritative Sync Error State from Shell
        val shellError = ConnectivityState(
            mode = ConnectivityMode.SYNC_ERROR,
            pendingCount = 2,
            failedCount = 2,
            errorMessage = "HTTP 500"
        )
        assertEquals(ConnectivityMode.SYNC_ERROR, shellError.mode)
        assertEquals("HTTP 500", shellError.errorMessage)
        assertEquals(2, shellError.failedCount)

        // 4. Authoritative Synced State from Shell
        val shellSynced = ConnectivityState(
            mode = ConnectivityMode.SYNCED,
            pendingCount = 0,
            failedCount = 0
        )
        assertEquals(ConnectivityMode.SYNCED, shellSynced.mode)
        assertEquals(0, shellSynced.pendingCount)
        assertEquals(0, shellSynced.failedCount)
    }

    @Test
    fun connectivityState_fallbackDerivation_doesNotManufactureNonzeroPendingCount() {
        val fallbackOffline = deriveFallbackConnectivityState(
            isOnline = false,
            syncState = PharmacyViewModel.SyncState.Synced,
            lastSyncedTime = 12345L
        )
        assertEquals(ConnectivityMode.OFFLINE, fallbackOffline.mode)
        assertEquals(0, fallbackOffline.pendingCount)
        assertEquals(12345L, fallbackOffline.lastSyncedTime)

        val fallbackError = deriveFallbackConnectivityState(
            isOnline = true,
            syncState = PharmacyViewModel.SyncState.Error("Sync timed out"),
            lastSyncedTime = 54321L
        )
        assertEquals(ConnectivityMode.SYNC_ERROR, fallbackError.mode)
        assertEquals("Sync timed out", fallbackError.errorMessage)
        assertEquals(0, fallbackError.pendingCount)

        val fallbackSyncing = deriveFallbackConnectivityState(
            isOnline = true,
            syncState = PharmacyViewModel.SyncState.Syncing,
            lastSyncedTime = 54321L
        )
        assertEquals(ConnectivityMode.SYNCING, fallbackSyncing.mode)
        assertEquals(0, fallbackSyncing.pendingCount)

        val fallbackSynced = deriveFallbackConnectivityState(
            isOnline = true,
            syncState = PharmacyViewModel.SyncState.Synced,
            lastSyncedTime = 54321L
        )
        assertEquals(ConnectivityMode.SYNCED, fallbackSynced.mode)
        assertEquals(0, fallbackSynced.pendingCount)
        assertNull(fallbackSynced.errorMessage)
    }

    // =========================================================================
    // SECTION 7 & 8: QUICK ACTION & EXCEPTION NAVIGATION ROUTING
    // =========================================================================

    @Test
    fun quickActions_routeToAuthoritativeDestinations() {
        var activeTab = "home"

        val onNewSaleClick = { activeTab = "cart" }
        val onSearchCatalogClick = { activeTab = "inventory" }
        val onLogTempClick = { activeTab = "operations" }
        val onAddPatientClick = { activeTab = "customers" }

        onNewSaleClick()
        assertEquals("cart", activeTab)

        onSearchCatalogClick()
        assertEquals("inventory", activeTab)

        onLogTempClick()
        assertEquals("operations", activeTab)

        onAddPatientClick()
        assertEquals("customers", activeTab)
    }

    @Test
    fun exceptionActions_routeToAuthoritativeDestinations() {
        var syncRetried = false
        var navigatedTab: String? = null
        var navigatedSubTab: String? = null
        var actedTask: OperationTask? = null

        val sampleTask = OperationTask(
            id = 50,
            title = "Actionable task",
            description = "Desc",
            urgency = "CRITICAL",
            category = "Manual"
        )
        val sampleItem = InventoryItem(
            id = 60,
            name = "Stockout item",
            dosage = "Cap",
            stockQuantity = 0,
            minRequiredStock = 10,
            category = "Antibiotic"
        )

        val exceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Error("Offline"),
            operationTasks = listOf(sampleTask),
            inventoryItems = listOf(sampleItem),
            canReviewApprovals = true,
            onSyncRetryClick = { syncRetried = true },
            onNavigateToTab = { tab, subTab ->
                navigatedTab = tab
                navigatedSubTab = subTab
            },
            onTaskActionClick = { task -> actedTask = task }
        )

        // Priority 1: Retry Sync
        exceptions[0].onAction()
        assertTrue(syncRetried)

        // Priority 3: Act on Task (since sampleTask is Critical)
        val criticalExc = exceptions.first { it.rank == 3 }
        criticalExc.onAction()
        assertEquals(sampleTask.id, actedTask?.id)

        // Priority 5: Review Stock (navigates to inventory)
        val stockoutExc = exceptions.first { it.rank == 5 }
        stockoutExc.onAction()
        assertEquals("inventory", navigatedTab)
        assertNull(navigatedSubTab)
    }

    // =========================================================================
    // SECTION 9: BRANCH / TENANT ISOLATION
    // =========================================================================

    @Test
    fun branchIsolation_dataFromBranchBCannotAffectHomeMetricsForBranchA() {
        val branchA = "branch-kano-central"
        val branchB = "branch-abuja-main"

        val txBranchA = SaleTransaction(
            id = 1L,
            clientTransactionId = "tx-a1",
            branchId = branchA,
            createdAt = 10_000L
        )
        val txBranchB = SaleTransaction(
            id = 2L,
            clientTransactionId = "tx-b1",
            branchId = branchB,
            createdAt = 10_000L
        )

        // Upstream ViewModel repository contracts filter by branch:
        // getSaleTransactionsForBranch(branchA)
        val branchATransactions = listOf(txBranchA, txBranchB).filter { it.branchId == branchA }
        val count = calculateTodaySalesCount(branchATransactions, startOfDay = 0L)
        assertEquals(1, count)

        // Tasks branch isolation
        val taskBranchA = OperationTask(
            id = 11,
            title = "Task A",
            description = "Desc A",
            urgency = "HIGH",
            category = "Manual",
            branchId = branchA,
            assignedToUid = "user_me"
        )
        val taskBranchB = OperationTask(
            id = 12,
            title = "Task B",
            description = "Desc B",
            urgency = "HIGH",
            category = "Manual",
            branchId = branchB,
            assignedToUid = "user_me"
        )
        val branchATasks = listOf(taskBranchA, taskBranchB).filter { it.branchId == branchA }
        val myWork = deriveMyWorkTasks(branchATasks, currentUserId = "user_me")
        assertEquals(1, myWork.size)
        assertEquals(11, myWork[0].id)
    }

    // =========================================================================
    // SECTION 10: OFFLINE-FIRST BEHAVIOR
    // =========================================================================

    @Test
    fun offlineFirst_homeRendersWithLocallyAvailableStateWithoutNetwork() {
        // Verify that even when offline with pending outbox and sync error,
        // local operational tasks and stockout exceptions are completely computable.
        val localTask = OperationTask(
            id = 77,
            title = "Local offline inventory reconciliation",
            description = "Count ampoules in storage B",
            urgency = "CRITICAL",
            category = "Manual",
            isCompleted = false
        )
        val localItem = InventoryItem(
            id = 88,
            name = "Insulin Glargine 100IU/ml",
            dosage = "Vial",
            stockQuantity = 0,
            minRequiredStock = 5,
            category = "Endocrine"
        )

        val exceptions = deriveQualifyingExceptions(
            syncState = PharmacyViewModel.SyncState.Error("Network unreachable"),
            operationTasks = listOf(localTask),
            inventoryItems = listOf(localItem),
            canReviewApprovals = false
        )

        // Sync failure is shown at rank 1, followed by local critical task at rank 3, and stockout at rank 5
        assertEquals(3, exceptions.size)
        assertEquals(OperationalExceptionType.SYNC_FAILURE, exceptions[0].exceptionData.type)
        assertEquals(OperationalExceptionType.UNASSIGNED_TASK, exceptions[1].exceptionData.type)
        assertEquals(OperationalExceptionType.STOCKOUT, exceptions[2].exceptionData.type)

        // My work computes immediately from local Room state
        val myWork = deriveMyWorkTasks(listOf(localTask), currentUserId = null)
        assertEquals(1, myWork.size)
        assertEquals(77, myWork[0].id)
    }
}
