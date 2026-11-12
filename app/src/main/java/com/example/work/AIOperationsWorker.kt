package com.example.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.data.CarefluxAIEngine
import com.example.util.InventoryNotificationPolicy
import com.example.util.InventoryExpiryNotificationPolicy
import com.example.data.PharmacyDatabase
import com.example.util.RefillNotificationSchedule
import java.util.Calendar
import kotlinx.coroutines.flow.first

class AIOperationsWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    internal companion object {
        /** Test seam for deterministic schedule-window coverage; production uses the wall clock. */
        var currentTimeMillisProvider: () -> Long = System::currentTimeMillis
    }

    override suspend fun doWork(): Result {
        return try {
            val dao = PharmacyDatabase.getDatabase(context).pharmacyDao()
            val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

        // Session Guard: Do not execute operational notifications without an active authenticated session and branch context
        val authUser = com.example.data.auth.AuthRepository().getCurrentUser()
        val branchId = prefs.getString("cached_branch_id", null)
        val cachedUid = prefs.getString("cached_uid", null)
        if (authUser == null || branchId.isNullOrBlank()) {
            return Result.success()
        }
        if (!cachedUid.isNullOrBlank() && cachedUid != authUser.uid) {
            return Result.success()
        }

        // Refresh the role used for manager-only notification routing from Firestore.
        // If the lookup fails, retain only the last verified role; the dispatcher enforces
        // a bounded freshness window so offline operation remains possible.
        val authoritativeRole = try {
            com.example.data.remote.FirestoreRemoteDataSourceImpl().getPharmacistRole(authUser.uid)
        } catch (_: Exception) {
            null
        }
        if (!authoritativeRole.isNullOrBlank()) {
            prefs.edit()
                .putString("cached_role", authoritativeRole)
                .putString("verified_notification_role_uid", authUser.uid)
                .putLong("verified_notification_role_at", System.currentTimeMillis())
                .apply()
        }

        val pharmacyName = prefs.getString("pharmacy_name", "Community Pharmacy") ?: "Community Pharmacy"
        val branchName = prefs.getString("current_branch_name", null)
            ?: prefs.getString("pharmacy_branch", null)
            ?: prefs.getString("branch_name", null)
            ?: ""
        val pharmacyDisplayName = if (branchName.isNotBlank()) "$pharmacyName ($branchName)" else pharmacyName
        val apiKey = prefs.getString("custom_api_key", null)?.takeIf { it.isNotBlank() } ?: com.example.BuildConfig.GEMINI_API_KEY
        
        // Fetch current snapshot from DB directly with failure recovery
        val inventory: List<com.example.data.InventoryItem>
        val customers: List<com.example.data.Customer>
        val meds: List<com.example.data.CustomerMedication>
        val receipts: List<com.example.data.Receipt>
        val tasks: List<com.example.data.OperationTask>
        val volumes = emptyList<com.example.data.DailyPrescriptionVolume>()

        try {
            inventory = dao.getInventoryForBranch(branchId).first()
            customers = dao.getCustomersForBranch(branchId).first()
            meds = dao.getCustomerMedicationsForBranch(branchId).first()
            receipts = dao.getReceiptsForBranch(branchId).first()
            tasks = dao.getOperationTasksForBranch(branchId).first()
        } catch (e: Exception) {
            e.printStackTrace()
            return Result.retry()
        }

        val branchBatches = try {
            dao.getAllInventoryBatches().first().filter { it.branchId == branchId }
        } catch (e: Exception) {
            e.printStackTrace()
            return Result.retry()
        }
        fun belongsToItem(batch: com.example.data.InventoryBatch, item: com.example.data.InventoryItem): Boolean =
            batch.inventoryItemGlobalId == item.globalId ||
                (batch.inventoryItemGlobalId.isBlank() &&
                    batch.inventoryItemId == item.id && batch.branchId == item.branchId)
        val now = currentTimeMillisProvider()

        suspend fun persistTaskNotification(
            title: String,
            content: String,
            urgency: com.example.util.NotificationUrgency,
            dedupKey: String
        ) {
            val userUid = authUser.uid
            val globalId = java.util.UUID.nameUUIDFromBytes(
                "$branchId|$userUid|$dedupKey".toByteArray(Charsets.UTF_8)
            ).toString()
            val transactionId = globalId
            val createdAt = now
            val notification = com.example.data.AppNotification(
                globalId = globalId,
                clientTransactionId = transactionId,
                branchId = branchId,
                originatingUserUid = userUid,
                recipientScope = "USER",
                recipientUid = userUid,
                title = title,
                content = content,
                urgency = urgency.name,
                targetTab = "operations",
                targetSubTab = "task_queue",
                // Local Room task IDs differ across devices; the durable inbox item
                // opens the task queue, while the OS notification carries this device's local ID.
                targetTaskId = null,
                createdAt = createdAt,
                expiresAt = createdAt + 7L * 24 * 60 * 60 * 1000
            )
            val payload = org.json.JSONObject(
                mapOf(
                    "id" to 0,
                    "globalId" to globalId,
                    "clientTransactionId" to transactionId,
                    "branchId" to branchId,
                    "originatingUserUid" to userUid,
                    "recipientScope" to "USER",
                    "recipientRole" to "",
                    "recipientUid" to userUid,
                    "title" to title,
                    "content" to content,
                    "urgency" to urgency.name,
                    "targetTab" to "operations",
                    "targetSubTab" to "task_queue",
                    "targetTaskId" to 0L,
                    "isRead" to false,
                    "isAcknowledged" to false,
                    "createdAt" to createdAt,
                    "expiresAt" to notification.expiresAt,
                    "version" to 1L
                )
            )
            val outbox = com.example.data.sync.SyncOutboxRecord(
                entityId = globalId,
                entityType = "APP_NOTIFICATION",
                operationType = "UPSERT",
                payloadJson = payload.toString(),
                branchId = branchId,
                originatingUserUid = userUid,
                clientTransactionId = transactionId,
                status = "PENDING"
            )
            dao.executeAppNotificationUpsertTransaction(
                notification = notification,
                branchId = branchId,
                userUid = userUid,
                clientTransactionId = transactionId,
                outboxRecord = outbox
            )
        }

        // Send one notification per outstanding task on each signed-in branch device.
        // Unclaimed tasks ask staff to claim; claimed tasks prompt verification/reconciliation.
        val unclaimedTasks = tasks
            .filter { com.example.util.OperationsTaskNotificationPolicy.isUnclaimed(it, branchId) }
            .sortedBy { it.createdAt }
        val claimedTasks = tasks
            .filter { com.example.util.OperationsTaskNotificationPolicy.isClaimedAndAwaitingWork(it, branchId) }
            .sortedBy { it.createdAt }
        val taskIdentity: (com.example.data.OperationTask) -> String = { task ->
            task.taskGlobalId.takeIf { it.isNotBlank() } ?: "legacy-${task.id}"
        }

        if (com.example.util.OperationsTaskNotificationPolicy.isWithinOperationalHours(now)) {
            (unclaimedTasks.map { it to false } + claimedTasks.map { it to true })
                .sortedBy { it.first.createdAt }
                .forEach { (task, isClaimed) ->
                    val identity = taskIdentity(task)
                    val assignee = task.assignedToName?.takeIf { it.isNotBlank() } ?: "a branch colleague"
                    val state = if (isClaimed) "verify_${task.assignedToUid}" else "claim"
                    val reminderKey = "ops_task_last_notified_${branchId}_${identity}_${state}"
                    val lastNotifiedAt = prefs.getLong(reminderKey, 0L)
                    val interval = if (isClaimed) {
                        com.example.util.OperationsTaskNotificationPolicy.CLAIMED_TASK_REMINDER_INTERVAL_MS
                    } else {
                        com.example.util.OperationsTaskNotificationPolicy.REMINDER_INTERVAL_MS
                    }
                    if (com.example.util.OperationsTaskNotificationPolicy.shouldNotifyTask(
                            createdAt = task.createdAt,
                            lastNotifiedAt = lastNotifiedAt,
                            now = now,
                            reminderIntervalMs = interval
                        )
                    ) {
                        val title = if (isClaimed) {
                            "Verification needed: ${task.title}"
                        } else {
                            "Unclaimed task: ${task.title}"
                        }
                        val content = if (isClaimed) {
                            "Assigned to $assignee. Verify the task and reconcile the recorded findings in Operations."
                        } else {
                            "This task is available for a branch member to claim. Open Operations and take responsibility."
                        }
                        val urgency = if (
                            task.urgency.equals("Critical", true) || task.urgency.equals("High", true)
                        ) com.example.util.NotificationUrgency.CRITICAL
                        else com.example.util.NotificationUrgency.STANDARD
                        val dedupKey = "ops_task_${branchId}_${identity}_${state}_${now / interval}"
                        val dispatched = showNotification(
                            context = context,
                            title = title,
                            content = content,
                            targetTab = "operations",
                            targetSubTab = "task_queue",
                            urgency = urgency,
                            targetBranchId = branchId,
                            targetTaskId = task.id.toLong(),
                            dedupKey = dedupKey,
                            bypassPeakRushWindow = true
                        )
                        if (dispatched) prefs.edit().putLong(reminderKey, now).apply()
                    }
                }
        }

        // Keep the manager-only escalation as a secondary exception alert, not the
        // primary way staff learn about tasks.
        if (unclaimedTasks.isNotEmpty() &&
            com.example.util.OperationsTaskNotificationPolicy.isWithinOperationalHours(now)
        ) {
            val oldest = unclaimedTasks.first()
            val escalationKey = "ops_unclaimed_last_escalation_$branchId"
            val lastEscalationAt = prefs.getLong(escalationKey, 0L)
            val escalationDue = com.example.util.OperationsTaskNotificationPolicy.shouldEscalate(
                oldestCreatedAt = oldest.createdAt,
                lastEscalationAt = lastEscalationAt,
                now = now
            )
            if (escalationDue) {
                val currentRole = authoritativeRole.orEmpty()
                val isManagerDevice = currentRole.equals("Branch Manager", true) ||
                    currentRole.equals("Manager", true) ||
                    currentRole.equals("Admin", true)
                if (isManagerDevice) {
                    val escalationTitle = "Manager escalation: ${unclaimedTasks.size} unclaimed task(s)"
                    val escalationContent = "The oldest outstanding task is '${oldest.title}'. No staff member has claimed responsibility after 30 minutes."
                    val escalationDedupKey = "unclaimed_escalation_${branchId}_${now / (15L * 60 * 1000)}"
                    persistTaskNotification(
                        escalationTitle, escalationContent,
                        com.example.util.NotificationUrgency.CRITICAL,
                        escalationDedupKey
                    )
                    val dispatched = showNotification(
                        context,
                        escalationTitle,
                        escalationContent,
                        targetTab = "operations",
                        targetSubTab = "task_queue",
                        urgency = com.example.util.NotificationUrgency.CRITICAL,
                        targetRole = "Manager",
                        targetBranchId = branchId,
                        targetTaskId = oldest.id.toLong(),
                        dedupKey = escalationDedupKey
                    )
                    if (dispatched) prefs.edit().putLong(escalationKey, now).apply()
                }
            }
        }

        fun matchingBatches(item: com.example.data.InventoryItem): List<com.example.data.InventoryBatch> =
            branchBatches.filter { belongsToItem(it, item) }
        fun hasBatchRecords(item: com.example.data.InventoryItem): Boolean =
            matchingBatches(item).isNotEmpty()
        fun saleableBatchQuantity(item: com.example.data.InventoryItem): Int =
            matchingBatches(item).filter {
                it.status == com.example.data.BatchStatus.ACTIVE &&
                    it.stockQuantity > 0 &&
                    com.example.data.InventoryExpiryRules.isSaleable(it.expiryDate, now)
            }.sumOf { it.stockQuantity }
        fun hasDepletedBatchHistory(item: com.example.data.InventoryItem): Boolean =
            matchingBatches(item).any {
                (it.status == com.example.data.BatchStatus.DEPLETED ||
                    (it.status == com.example.data.BatchStatus.ACTIVE && it.stockQuantity <= 0)) &&
                    com.example.data.InventoryExpiryRules.isSaleable(it.expiryDate, now)
            }
        fun hasPhysicalStock(item: com.example.data.InventoryItem): Boolean =
            InventoryNotificationPolicy.shouldCountForReconciliation(
                if (!hasBatchRecords(item) &&
                    com.example.data.InventoryExpiryRules.isSaleable(item.expiryDate, now)
                ) item.stockQuantity else 0,
                saleableBatchQuantity(item)
            )
        val countableInventory = inventory.filter(::hasPhysicalStock)
        val isOvernight = RefillNotificationSchedule.isOvernightQuietWindow(now)
        val isMorningOpening = RefillNotificationSchedule.isMorningOpeningWindow(now)
        val isMorningRefillOutbound = RefillNotificationSchedule.isMorningRefillOutboundWindow(now)
        val isRefillDispatch = RefillNotificationSchedule.isRefillDispatchWindow(now)
        val isUnconfirmedRefillAlert = RefillNotificationSchedule.isUnconfirmedRefillAlertWindow(now)
        val isMorningReconcile = RefillNotificationSchedule.isMorningStockReconciliationWindow(now)
        val isMorningExpiry = RefillNotificationSchedule.isMorningExpiryWindow(now)
        val isPriorityRefill = RefillNotificationSchedule.isPriorityRefillWindow(now)
        val isPeakRush = RefillNotificationSchedule.isPeakRushWindow(now)
        val isAfternoonRestock = RefillNotificationSchedule.isAfternoonRestockWindow(now)
        val isPriorityExpiry = RefillNotificationSchedule.isPriorityExpiryWindow(now)
        val isEveningTaskDelegation = RefillNotificationSchedule.isEveningTaskDelegationWindow(now)
        val isEveningAudit = RefillNotificationSchedule.isEveningAuditWindow(now)
        val isEveningClosing = RefillNotificationSchedule.isEveningClosingWindow(now)
        val todayStr = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date(now))

        // Snapshot filtering is for notification/insight input only; it never deletes Room rows.
        val validMeds = com.example.util.CustomerMedicationSnapshotPolicy
            .visibleForCurrentSnapshot(meds, customers)

        // 1. Overnight Quiet Window (10 PM - 9 AM)
        if (isOvernight) {
            prefs.edit().putLong("overnight_maintenance_last_run", now).apply()
            try {
                val precomputedInsights = CarefluxAIEngine.generateInsights(apiKey, inventory, customers, validMeds, volumes)
                precomputedInsights?.let {
                    val totalTasks = it.highPriorityTasks.size + it.inventoryAlerts.size
                    prefs.edit().putInt("overnight_cached_task_count", totalTasks).apply()
                }
            } catch (e: Exception) {
                // Silent failover during overnight maintenance
            }
            return Result.success()
        }

        // 2. Peak Rush Suppressor (12 PM - 2 PM)
        if (isPeakRush) {
            return Result.success()
        }

        // Filter medications due for refill
        val sevenDaysMs = 7L * 24 * 60 * 60 * 1000
        val dueRefills = validMeds
            .filter { it.cycleDays > 0 && it.nextRefillDate <= now + sevenDaysMs }
            .sortedBy { it.nextRefillDate }

        val ninetyDaysMs = 90L * 24 * 60 * 60 * 1000
        val expiringBatches = InventoryExpiryNotificationPolicy.selectCandidates(
            inventory = inventory, batches = branchBatches, branchId = branchId,
            nowMs = now, horizonMs = ninetyDaysMs
        )
        val lowStockItems = inventory
            .filter {
                InventoryNotificationPolicy.shouldRecommendRestock(
                    stockQuantity = it.stockQuantity,
                    minRequiredStock = it.minRequiredStock,
                    hasBatchRecords = hasBatchRecords(it),
                    saleableBatchQuantity = saleableBatchQuantity(it),
                    hasDepletedBatchHistory = hasDepletedBatchHistory(it),
                    isLowStock = it.isLowStock
                )
            }
            .sortedBy { if (hasBatchRecords(it)) saleableBatchQuantity(it) else it.stockQuantity }

        // Periodic product spotlights: rotate through genuinely stocked products and
        // products with a known stock-out, rather than sending only a daily digest.
        val inStockSpotlights = countableInventory.sortedBy { it.name.lowercase() }
        val outOfStockSpotlights = inventory.filter { item ->
            (hasBatchRecords(item) && saleableBatchQuantity(item) == 0) ||
                (!hasBatchRecords(item) && item.stockQuantity <= 0 && item.isLowStock)
        }.distinctBy { it.globalId.ifBlank { "local-${it.id}" } }.sortedBy { it.name.lowercase() }
        val lastStockSpotlightAt = prefs.getLong("last_stock_spotlight_at_${branchId}", 0L)
        val stockSpotlightIntervalMs = 60L * 60 * 1000
        if (com.example.util.OperationsTaskNotificationPolicy.isWithinOperationalHours(now) &&
            now - lastStockSpotlightAt >= stockSpotlightIntervalMs &&
            (inStockSpotlights.isNotEmpty() || outOfStockSpotlights.isNotEmpty())
        ) {
            val preferredType = prefs.getString("next_stock_spotlight_type_${branchId}", "OUT")
            val useOutOfStock = when {
                preferredType == "IN" && inStockSpotlights.isEmpty() -> true
                preferredType == "OUT" && outOfStockSpotlights.isEmpty() -> false
                preferredType == "IN" -> false
                else -> true
            }
            val candidates = if (useOutOfStock) outOfStockSpotlights else inStockSpotlights
            val indexKey = if (useOutOfStock) "stock_spotlight_out_index_${branchId}" else "stock_spotlight_in_index_${branchId}"
            val index = (prefs.getInt(indexKey, -1) + 1) % candidates.size
            val item = candidates[index]
            val quantity = if (hasBatchRecords(item)) saleableBatchQuantity(item) else item.stockQuantity.coerceAtLeast(0)
            val title = if (useOutOfStock) "Out of stock: ${item.name}" else "In stock: ${item.name}"
            val dosage = item.dosage.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            val content = if (useOutOfStock) {
                "${item.name}$dosage currently has no saleable stock. Review availability and arrange replenishment."
            } else {
                "${item.name}$dosage has $quantity units available. Minimum stock: ${item.minRequiredStock}. Open inventory to review."
            }
            val dispatched = showNotification(
                context = context,
                title = title,
                content = content,
                targetTab = "inventory",
                targetSubTab = "stock",
                urgency = com.example.util.NotificationUrgency.STANDARD,
                targetBranchId = branchId,
                dedupKey = "stock_spotlight_${branchId}_${if (useOutOfStock) "out" else "in"}_${item.globalId.ifBlank { item.id.toString() }}",
                bypassPeakRushWindow = true
            )
            if (dispatched) {
                prefs.edit()
                    .putLong("last_stock_spotlight_at_${branchId}", now)
                    .putInt(indexKey, index)
                    .putString("next_stock_spotlight_type_${branchId}", if (useOutOfStock) "IN" else "OUT")
                    .apply()
            }
        }

        // Compute today's start timestamp
        val startOfDayCal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startOfDayMs = startOfDayCal.timeInMillis

        // Compute daily metrics for shift closing summary
        val todayReceipts = receipts.filter { it.timestamp >= startOfDayMs && !it.paymentStatus.equals("Cancelled", ignoreCase = true) }
        val todaySalesAmount = todayReceipts.sumOf { it.totalAmount }
        val todaySalesCount = todayReceipts.size
        val todayRegisteredCustomers = RefillNotificationSchedule.countRegistrationsToday(
            dateAddedTimestamps = customers.map { it.dateAdded },
            startOfDayMs = startOfDayMs,
            nowMs = now
        )
        val todayCompletedTasks = tasks.count { it.isCompleted && ((it.verifiedAt ?: it.createdAt) >= startOfDayMs) }
        val pendingTasks = tasks.count { !it.isCompleted }

        val dueTodayCount = validMeds.count { it.cycleDays > 0 && it.nextRefillDate <= startOfDayMs + (24L * 60 * 60 * 1000L) }
            .let { if (it > 0) it else dueRefills.size }
        val hasTwilioGateway = !prefs.getString("twilio_account_sid", null).isNullOrBlank()

        // 2a. Morning Opening Briefing (7:00 AM – 7:29 AM)
        if (isMorningOpening) {
            val lastSent = prefs.getString("last_morning_opening_date", "")
            if (lastSent != todayStr) {
                val title = "🌅 7:00 AM Opening Briefing: AI Stock Reorder & Cold-Chain Check"
                val text = "AI compiled ${lowStockItems.size} stock items at reorder point. Complete 1-tap Cold-Chain Fridge Temp Log & Controlled Vault handover before 9 AM opening."
                val dispatched = showNotification(
                    context, title, text,
                    targetTab = "operations", targetSubTab = "task_queue",
                    urgency = com.example.util.NotificationUrgency.CRITICAL,
                    targetRole = "Pharmacist",
                    dedupKey = "morning_opening_7am_${todayStr}"
                )
                if (dispatched) {
                    prefs.edit().putString("last_morning_opening_date", todayStr).apply()
                }
            }
        }

        // 2b. Automated Patient Refill Outbound Trigger (7:30 AM – 8:14 AM)
        if (isMorningRefillOutbound) {
            val lastSent = prefs.getString("last_refill_outbound_date", "")
            if (lastSent != todayStr) {
                val title = "📲 7:30 AM Refill Command Center ($dueTodayCount Pending)"
                val text = if (hasTwilioGateway) {
                    "Automated WhatsApp/SMS refill reminders dispatched to $dueTodayCount patients due today at $pharmacyDisplayName. Tap to track real-time delivery."
                } else {
                    "$dueTodayCount patient refills due today at $pharmacyDisplayName. Outbound queue ready (Twilio setup pending). Tap to review & dispatch via 1-tap WhatsApp."
                }
                val dispatched = showNotification(
                    context, title, text,
                    targetTab = "customers", targetSubTab = "refill_reminders",
                    urgency = com.example.util.NotificationUrgency.STANDARD,
                    dedupKey = "refill_outbound_730am_${todayStr}"
                )
                if (dispatched) {
                    prefs.edit().putString("last_refill_outbound_date", todayStr).apply()
                }
            }
        }

        // 2c. Refill Queue Dispatch Notification (8:15 AM – 8:44 AM)
        if (isRefillDispatch) {
            val lastSent = prefs.getString("last_refill_dispatch_date", "")
            if (lastSent != todayStr) {
                val confirmedTasks = tasks.filter { !it.isCompleted && (it.category.contains("Refill", ignoreCase = true) || it.title.contains("Refill", ignoreCase = true) || it.title.contains("Pre-label", ignoreCase = true)) }
                val confirmedCount = confirmedTasks.size
                val title: String
                val text: String
                if (confirmedCount > 0) {
                    title = "📦 8:15 AM Refill Queue Dispatch ($confirmedCount Orders)"
                    text = "$confirmedCount patient refill orders ready for pre-labeling & packaging in opening stage. Tap to view and fulfill queue."
                } else {
                    title = "📦 8:15 AM Refill Queue Stage ($dueTodayCount Scheduled)"
                    text = "Pre-opening refill queue active. $dueTodayCount patients due today. Tap to confirm patient responses and queue pre-labeling before 9 AM opening."
                }
                val dispatched = showNotification(
                    context, title, text,
                    targetTab = "customers", targetSubTab = "refill_reminders",
                    urgency = com.example.util.NotificationUrgency.STANDARD,
                    targetRole = "Staff",
                    dedupKey = "refill_dispatch_815am_${todayStr}"
                )
                if (dispatched) {
                    prefs.edit().putString("last_refill_dispatch_date", todayStr).apply()
                }
            }
        }

        // 2d. Unconfirmed Refill Escalation Alert (8:45 AM – 8:59 AM)
        if (isUnconfirmedRefillAlert) {
            val lastSent = prefs.getString("last_unconfirmed_alert_date", "")
            if (lastSent != todayStr) {
                val unconfirmedCount = dueTodayCount.coerceAtLeast(1)
                val title = "⚠️ 8:45 AM Unconfirmed Refill Escalation ($unconfirmedCount Patients)"
                val text = "$unconfirmedCount chronic care patients haven't confirmed refills due today. Flagged for pharmacist follow-up call before morning rush. Tap to view list & call."
                val dispatched = showNotification(
                    context, title, text,
                    targetTab = "customers", targetSubTab = "refill_reminders",
                    urgency = com.example.util.NotificationUrgency.CRITICAL,
                    targetRole = "Pharmacist",
                    dedupKey = "unconfirmed_alert_845am_${todayStr}"
                )
                if (dispatched) {
                    prefs.edit().putString("last_unconfirmed_alert_date", todayStr).apply()
                }
            }
        }

        // 3. Morning Stock Reconciliation Audit Window (9:00 AM – 10:59 AM)
        if (isMorningReconcile && countableInventory.isNotEmpty()) {
            val lastSent = prefs.getString("last_morning_reconcile_date", "")
            if (lastSent != todayStr) {
                val cutoff14Days = System.currentTimeMillis() - (14L * 24 * 60 * 60 * 1000L)
                val overdueCount = countableInventory.count { it.lastReconciledAt < cutoff14Days }
                val reconciledCount = countableInventory.size - overdueCount
                val cycleRatio = reconciledCount.toFloat() / countableInventory.size.toFloat()
                val cycleRatioPctFormatted = String.format(java.util.Locale.US, "%.1f", cycleRatio * 100)

                val title: String
                val text: String
                if (cycleRatio < 0.80f) {
                    title = "Rolling Cycle Count Alert: $reconciledCount/${countableInventory.size} Reconciled ($cycleRatioPctFormatted%)"
                    text = "$reconciledCount of ${countableInventory.size} stocked items reconciled in last 14 days ($overdueCount overdue). Tap to conduct physical count."
                } else {
                    val lastIdx = prefs.getInt("last_reconcile_notification_index", -1)
                    val currIdx = (lastIdx + 1) % countableInventory.size
                    prefs.edit().putInt("last_reconcile_notification_index", currIdx).apply()

                    val targetItem = countableInventory[currIdx]
                    title = RefillNotificationSchedule.formatStockReconciliationTitle(targetItem.name)
                    text = RefillNotificationSchedule.formatStockReconciliationMessage(
                        medicationName = targetItem.name,
                        dosage = targetItem.dosage,
                        batchNo = targetItem.batchNumber
                    )
                }
                val dispatched = showNotification(context, title, text, targetTab = "operations", targetSubTab = "audits", dedupKey = "stock_reconcile_$todayStr")
                if (dispatched) {
                    prefs.edit().putString("last_morning_reconcile_date", todayStr).apply()
                }
            }
        }

        // 4. Priority Refill Reminders (11:00 AM – 1:59 PM)
        if (isPriorityRefill && dueRefills.isNotEmpty()) {
            val lastSent = prefs.getString("last_priority_refill_date", "")
            if (lastSent != todayStr) {
                val lastIndex = prefs.getInt("last_refill_notification_index", -1)
                val currentIndex = (lastIndex + 1) % dueRefills.size
                prefs.edit().putInt("last_refill_notification_index", currentIndex).apply()

                val targetMed = dueRefills[currentIndex]
                val targetPatient = customers.find { it.id == targetMed.customerId }
                if (targetPatient != null) {
                    val patientName = targetPatient.name.trim()
                    val title = RefillNotificationSchedule.formatRefillTitle(patientName)
                    val text = RefillNotificationSchedule.formatRefillMessage(
                        patientName = patientName,
                        medicationName = targetMed.medicationName,
                        dosage = targetMed.customDosage,
                        phone = targetPatient.phoneNumber
                    )
                    val dispatched = showNotification(context, title, text, targetTab = "customers", targetCustomerName = patientName, dedupKey = "priority_refill_$todayStr")
                    if (dispatched) {
                        prefs.edit().putString("last_priority_refill_date", todayStr).apply()
                    }
                }
            }
        }

        // 5. Low-Stock & Reorder Audit (2:00 PM – 3:59 PM)
        if (isAfternoonRestock && lowStockItems.isNotEmpty()) {
            val lastSent = prefs.getString("last_afternoon_restock_date", "")
            if (lastSent != todayStr) {
                // A useful digest is more actionable than rotating through only one
                // low-stock product per day while other shortages remain unseen.
                val outOfStockCount = lowStockItems.count { it.stockQuantity <= 0 }
                val title = if (outOfStockCount > 0) {
                    "Restock review: ${lowStockItems.size} products ($outOfStockCount out of stock)"
                } else {
                    "Restock review: ${lowStockItems.size} products need attention"
                }
                val preview = lowStockItems.take(3).joinToString("; ") { item ->
                    val dosage = item.dosage.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                    "${item.name}$dosage: ${item.stockQuantity} units (minimum ${item.minRequiredStock})"
                }
                val remainingCount = (lowStockItems.size - 3).coerceAtLeast(0)
                val text = buildString {
                    append("Review stock and create purchase orders where needed. ")
                    append(preview)
                    if (remainingCount > 0) append("; plus $remainingCount more product(s)")
                    append(". Tap to review inventory and restock priorities.")
                }
                val dispatched = showNotification(
                    context, title, text,
                    targetTab = "inventory", targetSubTab = "stock",
                    urgency = if (outOfStockCount > 0) com.example.util.NotificationUrgency.CRITICAL else com.example.util.NotificationUrgency.STANDARD,
                    dedupKey = "lowstock_digest_$todayStr"
                )
                if (dispatched) {
                    prefs.edit().putString("last_afternoon_restock_date", todayStr).apply()
                }
            }
        }

        // 6a. Morning Short-Dated & Expiry Warning (10:00 AM – 10:59 AM)
        if (isMorningExpiry && expiringBatches.isNotEmpty()) {
            val lastSent = prefs.getString("last_morning_expiry_date", "")
            if (lastSent != todayStr) {
                val lastExpiryIndex = prefs.getInt("last_expiry_notification_index", -1)
                val currentExpiryIndex = (lastExpiryIndex + 1) % expiringBatches.size
                prefs.edit().putInt("last_expiry_notification_index", currentExpiryIndex).apply()

                val targetBatch = expiringBatches[currentExpiryIndex]
                val targetItem = targetBatch.item
                val batch = targetBatch.batch
                val isExpired = batch.expiryDate in 1L..now
                val title = "🌅 Morning " + RefillNotificationSchedule.formatExpiryTitle(targetItem.name, batch.expiryDate)
                val text = RefillNotificationSchedule.formatExpiryMessage(
                    medicationName = targetItem.name,
                    dosage = targetItem.dosage,
                    batchNo = batch.batchNumber,
                    expiryDateMs = batch.expiryDate,
                    qtyLeft = batch.stockQuantity
                )
                val dispatched = showNotification(
                    context, title, text, 
                    targetTab = "operations", targetSubTab = "exceptions",
                    urgency = if (isExpired) com.example.util.NotificationUrgency.CRITICAL else com.example.util.NotificationUrgency.STANDARD,
                    targetRole = "Pharmacist",
                    dedupKey = "morning_expiry_${todayStr}_${batch.globalId.ifBlank { batch.batchNumber }}"
                )
                if (dispatched) {
                    prefs.edit().putString("last_morning_expiry_date", todayStr).apply()
                }
            }
        }

        // 6b. Afternoon Short-Dated & Expiry Warning (4:00 PM – 5:59 PM)
        if (isPriorityExpiry && expiringBatches.isNotEmpty()) {
            val lastSent = prefs.getString("last_afternoon_expiry_date", "")
            if (lastSent != todayStr) {
                val lastExpiryIndex = prefs.getInt("last_expiry_notification_index", -1)
                val currentExpiryIndex = (lastExpiryIndex + 1) % expiringBatches.size
                prefs.edit().putInt("last_expiry_notification_index", currentExpiryIndex).apply()

                val targetBatch = expiringBatches[currentExpiryIndex]
                val targetItem = targetBatch.item
                val batch = targetBatch.batch
                val isExpired = batch.expiryDate in 1L..now
                val title = "🌆 Afternoon " + RefillNotificationSchedule.formatExpiryTitle(targetItem.name, batch.expiryDate)
                val text = RefillNotificationSchedule.formatExpiryMessage(
                    medicationName = targetItem.name,
                    dosage = targetItem.dosage,
                    batchNo = batch.batchNumber,
                    expiryDateMs = batch.expiryDate,
                    qtyLeft = batch.stockQuantity
                )
                val dispatched = showNotification(
                    context, title, text, 
                    targetTab = "operations", targetSubTab = "exceptions",
                    urgency = if (isExpired) com.example.util.NotificationUrgency.CRITICAL else com.example.util.NotificationUrgency.STANDARD,
                    targetRole = "Pharmacist",
                    dedupKey = "afternoon_expiry_${todayStr}_${batch.globalId.ifBlank { batch.batchNumber }}"
                )
                if (dispatched) {
                    prefs.edit().putString("last_afternoon_expiry_date", todayStr).apply()
                }
            }
        }

        // 7a. Pre-Closing Audit (8:00 PM – 8:59 PM)
        if (isEveningAudit) {
            val lastAuditSentDate = prefs.getString("last_evening_audit_date", "")
            if (lastAuditSentDate != todayStr) {
                val title = RefillNotificationSchedule.formatEveningAuditTitle(pendingTasks)
                val text = RefillNotificationSchedule.formatEveningAuditMessage(pendingTasks)
                val dispatched = showNotification(
                    context, title, text,
                    targetTab = "operations", targetSubTab = "task_queue",
                    urgency = com.example.util.NotificationUrgency.STANDARD,
                    dedupKey = "evening_audit_$todayStr"
                )
                if (dispatched) {
                    prefs.edit().putString("last_evening_audit_date", todayStr).apply()
                }
            }
        }

        // 7b. Final Shift Closing Summary (8:30 PM – 9:59 PM)
        if (isEveningClosing) {
            val lastClosingSentDate = prefs.getString("last_evening_closing_date", "")
            if (lastClosingSentDate != todayStr) {
                val title = RefillNotificationSchedule.formatEveningSummaryTitle(todaySalesCount > 0 || todaySalesAmount > 0)
                val text = RefillNotificationSchedule.formatEveningSummaryMessage(
                    totalSalesAmount = todaySalesAmount,
                    salesCount = todaySalesCount,
                    registeredCustomersCount = todayRegisteredCustomers,
                    completedTasksCount = todayCompletedTasks,
                    pendingTasksCount = pendingTasks
                )
                val targetTab = when {
                    todaySalesCount > 0 -> "receipts"
                    todayRegisteredCustomers > 0 -> "customers"
                    else -> "operations"
                }
                val dispatched = showNotification(
                    context, title, text, 
                    targetTab = targetTab, targetSubTab = "task_queue",
                    urgency = com.example.util.NotificationUrgency.DIGEST,
                    dedupKey = "evening_summary_$todayStr"
                )
                if (dispatched) {
                    prefs.edit().putString("last_evening_closing_date", todayStr).apply()
                }
            }
        }

        // 8. Shift Handover & AI Task Delegation Window (6:00 PM – 7:59 PM)
        if (isEveningTaskDelegation) {
            val lastDelegationDate = prefs.getString("last_ai_delegation_date", "")
            if (lastDelegationDate != todayStr) {
                val insights = CarefluxAIEngine.generateInsights(apiKey, inventory, customers, validMeds, volumes)
                insights?.let {
                    val firstTask = it.highPriorityTasks.firstOrNull()
                    if (firstTask != null) {
                        val title = RefillNotificationSchedule.formatTaskAssignedTitle(firstTask.title)
                        val text = RefillNotificationSchedule.formatTaskAssignedMessage("Careflux AI", firstTask.title)
                        val dispatched = showNotification(
                            context, title, text, 
                            targetTab = "operations", targetSubTab = "task_queue",
                            urgency = com.example.util.NotificationUrgency.STANDARD,
                            dedupKey = "ai_task_${todayStr}_${firstTask.title.hashCode()}"
                        )
                        if (dispatched) {
                            prefs.edit().putString("last_ai_delegation_date", todayStr).apply()
                        }
                    }
                }
            }
        }

        Result.success()
        } catch (e: Throwable) {
            android.util.Log.e("AIOperationsWorker", "Execution error in AIOperationsWorker: ${e.message}", e)
            Result.retry()
        }
    }

    private fun showNotification(
        context: Context,
        title: String,
        content: String,
        targetTab: String = "operations",
        targetSubTab: String = "task_queue",
        targetCustomerName: String? = null,
        urgency: com.example.util.NotificationUrgency = com.example.util.NotificationUrgency.STANDARD,
        targetRole: String? = null,
        targetBranchId: String? = null,
        targetTaskId: Long? = null,
        dedupKey: String? = null,
        bypassPeakRushWindow: Boolean = false
    ): Boolean {
        return com.example.util.SmartNotificationDispatcher.dispatchNotification(
            context = context,
            title = title,
            content = content,
            urgency = urgency,
            targetRole = targetRole,
            targetBranchId = targetBranchId,
            targetTab = targetTab,
            targetSubTab = targetSubTab,
            targetTaskId = targetTaskId,
            targetCustomerName = targetCustomerName,
            dedupKey = dedupKey,
            bypassPeakRushWindow = bypassPeakRushWindow
        )
    }
}
