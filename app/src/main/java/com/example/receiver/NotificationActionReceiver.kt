package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.example.data.PharmacyDatabase
import com.example.data.PharmacyRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NotificationActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_CLAIM_TASK = "com.example.ACTION_CLAIM_TASK"
        const val ACTION_QUARANTINE_TASK = "com.example.ACTION_QUARANTINE_TASK"
        const val EXTRA_TASK_ID = "EXTRA_TASK_ID"
        const val EXTRA_NOTIFICATION_ID = "EXTRA_NOTIFICATION_ID"
        const val EXTRA_ITEM_NAME = "EXTRA_ITEM_NAME"
        const val EXTRA_BATCH_ID = "EXTRA_BATCH_ID"
        const val EXTRA_BATCH_GLOBAL_ID = "EXTRA_BATCH_GLOBAL_ID"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val taskId = intent.getLongExtra(EXTRA_TASK_ID, -1L).takeIf { it != -1L }
            ?: intent.getStringExtra(EXTRA_TASK_ID)?.toLongOrNull() ?: return
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, taskId.toInt())
        val itemName = intent.getStringExtra(EXTRA_ITEM_NAME) ?: "Item"

        // Cancel the system notification immediately
        try {
            NotificationManagerCompat.from(context).cancel(notificationId)
        } catch (e: Exception) {
            e.printStackTrace()
        }

        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

        // Session & Branch verification
        val authUser = com.example.data.auth.AuthRepository().getCurrentUser()
        val cachedUid = prefs.getString("cached_uid", null)
        val branchId = prefs.getString("cached_branch_id", null)
        if ((authUser == null && cachedUid.isNullOrBlank()) || branchId.isNullOrBlank()) {
            return
        }

        val staffName = prefs.getString("cached_user_name", null)?.takeIf { it.isNotBlank() }
            ?: prefs.getString("cached_name", null)?.takeIf { it.isNotBlank() }
            ?: authUser?.displayName?.takeIf { it.isNotBlank() }
            ?: authUser?.email
            ?: "Staff Pharmacist"
        val userRole = prefs.getString("cached_role", "Staff") ?: "Staff"

        val db = PharmacyDatabase.getDatabase(context)
        val repository = PharmacyRepository(db.pharmacyDao())

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (action) {
                    ACTION_CLAIM_TASK -> {
                        val task = repository.getOperationTaskById(taskId.toInt())
                        // Only claim if task exists and is not already completed
                        if (task != null && !task.isCompleted) {
                            val isUserAdmin = userRole.equals("Admin", ignoreCase = true) || userRole.equals("SuperAdmin", ignoreCase = true)
                            if (task.branchId != branchId && !isUserAdmin) {
                                android.util.Log.e("NotificationActionReceiver", "Cross-branch authorization breach attempt: User in branch $branchId tried claiming task belonging to branch ${task.branchId}. Failing closed.")
                                return@launch
                            }
                            val updated = task.copy(
                                assignedToName = staffName,
                                assignedToUid = authUser?.uid ?: cachedUid.orEmpty()
                            )
                            if (updated.branchId.isBlank() || updated.originatingUserUid.isBlank()) {
                                android.util.Log.e("NotificationActionReceiver", "Task lineage missing. Failing closed.")
                                return@launch
                            }
                            val map: Map<String, Any> = mapOf(
                                "id" to updated.id,
                                "title" to updated.title,
                                "description" to updated.description,
                                "urgency" to updated.urgency,
                                "category" to updated.category,
                                "isCompleted" to updated.isCompleted,
                                "createdAt" to updated.createdAt,
                                "branchId" to updated.branchId,
                                "originatingUserUid" to updated.originatingUserUid,
                                "assignedToName" to (updated.assignedToName ?: ""),
                                "assignedToUid" to (updated.assignedToUid ?: ""),
                                "inventoryItemId" to (updated.inventoryItemId ?: 0),
                                "taskType" to (updated.taskType ?: ""),
                                "dueTimestamp" to (updated.dueTimestamp ?: 0L)
                            )
                            val outbox = com.example.data.sync.SyncOutboxRecord(
                                branchId = updated.branchId,
                                entityType = "TASK",
                                entityId = updated.id.toString(),
                                operationType = "UPSERT",
                                payloadJson = org.json.JSONObject(map).toString(),
                                originatingUserUid = updated.originatingUserUid
                            )
                            repository.updateOperationTaskAndOutbox(updated, outbox)

                            CoroutineScope(Dispatchers.Main).launch {
                                Toast.makeText(
                                    context,
                                    "Task '$taskId' claimed by $staffName",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                    ACTION_QUARANTINE_TASK -> {
                        val isAuthorized = userRole.equals("Pharmacist", ignoreCase = true) ||
                                userRole.equals("Admin", ignoreCase = true) ||
                                userRole.equals("SuperAdmin", ignoreCase = true) ||
                                userRole.equals("Manager", ignoreCase = true)

                        if (!isAuthorized) {
                            CoroutineScope(Dispatchers.Main).launch {
                                Toast.makeText(
                                    context,
                                    "Unauthorized: Quarantine action requires Pharmacist or Manager role",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            return@launch
                        }

                        val task = repository.getOperationTaskById(taskId.toInt())
                        // Do not overwrite verification metadata if already completed
                        if (task != null && !task.isCompleted) {
                            val isUserAdmin = userRole.equals("Admin", ignoreCase = true) || userRole.equals("SuperAdmin", ignoreCase = true)
                            if (task.branchId.isBlank() || (task.branchId != branchId && !isUserAdmin)) {
                                android.util.Log.e("NotificationActionReceiver", "Cross-branch authorization breach attempt: User in branch $branchId tried quarantining task belonging to branch ${task.branchId}. Failing closed.")
                                return@launch
                            }
                            if (task.originatingUserUid.isBlank()) {
                                android.util.Log.e("NotificationActionReceiver", "Task lineage missing. Failing closed.")
                                return@launch
                            }

                            // Authoritatively resolve task item identity
                            val targetItemId = task.inventoryItemId ?: 0
                            if (targetItemId <= 0) {
                                android.util.Log.e("NotificationActionReceiver", "Task $taskId has invalid or missing inventoryItemId ($targetItemId). Failing closed.")
                                return@launch
                            }

                            val parentItem = repository.getInventoryItemById(targetItemId)
                            if (parentItem == null || parentItem.branchId != task.branchId) {
                                android.util.Log.e("NotificationActionReceiver", "Parent item $targetItemId not found or branch mismatch for task $taskId. Failing closed.")
                                return@launch
                            }

                            val activeBatches = repository.getActiveBatchesForItemAndBranchDirect(targetItemId, task.branchId)
                            if (activeBatches.isEmpty()) {
                                android.util.Log.e("NotificationActionReceiver", "No active batches found to quarantine for item $targetItemId in branch ${task.branchId}. Failing closed.")
                                return@launch
                            }

                            val batchIdExtra = intent.getIntExtra(EXTRA_BATCH_ID, -1).takeIf { it > 0 }
                                ?: intent.getStringExtra(EXTRA_BATCH_ID)?.toIntOrNull()
                            val batchGlobalIdExtra = intent.getStringExtra(EXTRA_BATCH_GLOBAL_ID)?.takeIf { it.isNotBlank() }

                            // Reject conflicting task and intent batch identities
                            if (task.inventoryBatchId != null && batchIdExtra != null && task.inventoryBatchId != batchIdExtra) {
                                android.util.Log.e("NotificationActionReceiver", "Conflicting batch ID: task has ${task.inventoryBatchId}, intent extra has $batchIdExtra. Failing closed.")
                                return@launch
                            }
                            if (!task.inventoryBatchGlobalId.isNullOrBlank() && batchGlobalIdExtra != null && task.inventoryBatchGlobalId != batchGlobalIdExtra) {
                                android.util.Log.e("NotificationActionReceiver", "Conflicting batch global ID: task has ${task.inventoryBatchGlobalId}, intent extra has $batchGlobalIdExtra. Failing closed.")
                                return@launch
                            }

                            val effectiveBatchId = task.inventoryBatchId ?: batchIdExtra
                            val effectiveBatchGlobalId = task.inventoryBatchGlobalId?.takeIf { it.isNotBlank() } ?: batchGlobalIdExtra

                            val targetBatch: com.example.data.InventoryBatch? = when {
                                effectiveBatchId != null -> {
                                    val b = repository.getBatchById(effectiveBatchId)
                                    if (b != null &&
                                        b.inventoryItemId == targetItemId &&
                                        b.branchId == task.branchId &&
                                        b.status == com.example.data.BatchStatus.ACTIVE &&
                                        (effectiveBatchGlobalId == null || b.globalId == effectiveBatchGlobalId)
                                    ) {
                                        b
                                    } else {
                                        android.util.Log.e("NotificationActionReceiver", "Specified batchId $effectiveBatchId does not match item $targetItemId, branch ${task.branchId}, or is not ACTIVE. Failing closed.")
                                        null
                                    }
                                }
                                effectiveBatchGlobalId != null -> {
                                    val b = repository.getBatchByBranchAndGlobalId(task.branchId, effectiveBatchGlobalId)
                                    if (b != null &&
                                        b.inventoryItemId == targetItemId &&
                                        b.status == com.example.data.BatchStatus.ACTIVE
                                    ) {
                                        b
                                    } else {
                                        android.util.Log.e("NotificationActionReceiver", "Specified batchGlobalId $effectiveBatchGlobalId does not match item $targetItemId in branch ${task.branchId} or is not ACTIVE. Failing closed.")
                                        null
                                    }
                                }
                                else -> {
                                    android.util.Log.e("NotificationActionReceiver", "Ambiguous batch identity: Task $taskId / Intent has no deterministic batch ID. Failing closed.")
                                    null
                                }
                            }

                            if (targetBatch == null) {
                                return@launch
                            }

                            val now = System.currentTimeMillis()

                            val ledgerEntry = com.example.data.InventoryLedgerEntry(
                                inventoryItemId = parentItem.id,
                                itemName = parentItem.name,
                                batchNumber = targetBatch.batchNumber,
                                transactionType = "QUARANTINE",
                                debitAccount = "SUSPENSE:Quarantine",
                                creditAccount = "BRANCH:${task.branchId}",
                                quantity = targetBatch.stockQuantity,
                                unitPrice = targetBatch.price,
                                totalValue = targetBatch.stockQuantity * targetBatch.price,
                                referenceId = "QUARANTINE_TASK_${task.id}_$now",
                                actorName = staffName,
                                notes = "Quarantined via notification action: ${task.title}",
                                timestamp = now,
                                branchId = task.branchId
                            )

                            val remainingActiveBatches = activeBatches.filter { it.id != targetBatch.id }
                            val calculatedPostMutationStock = remainingActiveBatches.sumOf { it.stockQuantity }

                            val map: Map<String, Any> = mapOf(
                                "id" to parentItem.id,
                                "name" to parentItem.name,
                                "dosage" to parentItem.dosage,
                                "stockQuantity" to calculatedPostMutationStock,
                                "minRequiredStock" to parentItem.minRequiredStock,
                                "category" to parentItem.category,
                                "price" to parentItem.price,
                                "expiryDate" to parentItem.expiryDate,
                                "batchNumber" to parentItem.batchNumber,
                                "supplier" to parentItem.supplier,
                                "unitForm" to parentItem.unitForm,
                                "lastSoldDate" to parentItem.lastSoldDate,
                                "totalSoldQuantity" to parentItem.totalSoldQuantity,
                                "brand" to parentItem.brand,
                                "salesStrategy" to parentItem.salesStrategy,
                                "lastUpdated" to now,
                                "branchId" to task.branchId,
                                "originatingUserUid" to task.originatingUserUid,
                                "imageUri" to (parentItem.imageUri ?: "")
                            )

                            val outbox = com.example.data.sync.SyncOutboxRecord(
                                branchId = task.branchId,
                                entityType = "INVENTORY",
                                entityId = parentItem.id.toString(),
                                operationType = "UPSERT",
                                payloadJson = org.json.JSONObject(map).toString(),
                                originatingUserUid = task.originatingUserUid
                            )

                            val updated = task.copy(
                                isCompleted = true,
                                verifiedBy = staffName,
                                verificationNotes = "Quarantined physical batch '${targetBatch.batchNumber}' via 1-tap notification action shade.",
                                verificationChannel = "SYSTEM_NOTIFICATION_SHADE",
                                verifiedAt = now
                            )

                            val batchToQuarantine = targetBatch.copy(
                                status = com.example.data.BatchStatus.QUARANTINED
                            )

                            repository.executeInventoryBatchMutationTransaction(
                                updatedItem = parentItem,
                                updatedBatches = listOf(batchToQuarantine),
                                ledgerEntry = ledgerEntry,
                                outboxRecord = outbox,
                                taskToUpdate = updated
                            )

                            CoroutineScope(Dispatchers.Main).launch {
                                Toast.makeText(
                                    context,
                                    "Stock for '${task.title}' moved to Quarantine",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                pendingResult.finish()
            }
        }
    }
}
