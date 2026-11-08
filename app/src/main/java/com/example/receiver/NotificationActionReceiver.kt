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

        // Session & Branch verification: must be authenticated and authorized
        val authUser = com.example.data.auth.AuthRepository().getCurrentUser()
        val cachedUid = prefs.getString("cached_uid", null)
        val branchId = prefs.getString("cached_branch_id", null)
        if (authUser == null || branchId.isNullOrBlank()) {
            return
        }
        if (!cachedUid.isNullOrBlank() && cachedUid != authUser.uid) {
            return
        }

        val staffName = prefs.getString("cached_user_name", null)?.takeIf { it.isNotBlank() }
            ?: prefs.getString("cached_name", null)?.takeIf { it.isNotBlank() }
            ?: authUser?.displayName?.takeIf { it.isNotBlank() }
            ?: authUser?.email
            ?: "Staff Pharmacist"
        val userUid = authUser?.uid ?: cachedUid.orEmpty()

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
                            // Same-branch actions use the active local staff + branch
                            // assignment cache. Remote System Admin authority is queried
                            // only for a cross-branch override.
                            val isCrossBranch = task.branchId != branchId
                            val isSystemAdmin = isCrossBranch && userUid.isNotBlank() &&
                                runCatching { repository.getPharmacistIsSystemAdmin(userUid) }.getOrDefault(false)
                            if (isCrossBranch && !isSystemAdmin) {
                                android.util.Log.e("NotificationActionReceiver", "Cross-branch authorization breach attempt: User in branch $branchId tried claiming task belonging to branch ${task.branchId}. Failing closed.")
                                return@launch
                            }
                            val hasTaskBranchAccess = isSystemAdmin ||
                                repository.isUserLocallyAuthorizedForBranch(userUid, task.branchId)
                            if (!hasTaskBranchAccess) {
                                android.util.Log.e(
                                    "NotificationActionReceiver",
                                    "Claim action denied: user $userUid is no longer authorized for branch ${task.branchId}."
                                )
                                return@launch
                            }
                            val isActuallyUnassigned = task.assignedToUid.isNullOrBlank() &&
                                (task.assignedToName.isNullOrBlank() ||
                                    task.assignedToName.equals("All Staff", ignoreCase = true) ||
                                    task.assignedToName.equals("Unassigned", ignoreCase = true))
                            if (!isActuallyUnassigned) {
                                android.util.Log.w(
                                    "NotificationActionReceiver",
                                    "Ignored stale Claim Task action for already-assigned task ${task.taskGlobalId}."
                                )
                                CoroutineScope(Dispatchers.Main).launch {
                                    Toast.makeText(context, "This task has already been claimed.", Toast.LENGTH_SHORT).show()
                                }
                                return@launch
                            }
                            if (task.taskGlobalId.isBlank()) {
                                android.util.Log.e(
                                    "NotificationActionReceiver",
                                    "Cannot claim task without stable taskGlobalId; refusing a local-only assignment."
                                )
                                CoroutineScope(Dispatchers.Main).launch {
                                    Toast.makeText(context, "Refresh this task in Operations before claiming it.", Toast.LENGTH_SHORT).show()
                                }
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
                            // TASK outbox uploads require taskGlobalId. Send the complete
                            // task snapshot so this assignment cannot overwrite remote
                            // verification, approval, or stable inventory/batch identity.
                            val map: Map<String, Any> = mapOf(
                                "id" to updated.id,
                                "taskGlobalId" to updated.taskGlobalId,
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
                                "verifiedBy" to (updated.verifiedBy ?: ""),
                                "verificationNotes" to (updated.verificationNotes ?: ""),
                                "verificationChannel" to (updated.verificationChannel ?: ""),
                                "verificationCustomerName" to (updated.verificationCustomerName ?: ""),
                                "verifiedAt" to (updated.verifiedAt ?: 0L),
                                "isApproved" to updated.isApproved,
                                "approvedBy" to (updated.approvedBy ?: ""),
                                "approvedAt" to (updated.approvedAt ?: 0L),
                                "approvalNotes" to (updated.approvalNotes ?: ""),
                                "inventoryItemId" to (updated.inventoryItemId ?: 0),
                                "inventoryItemGlobalId" to (updated.inventoryItemGlobalId ?: ""),
                                "taskType" to (updated.taskType ?: ""),
                                "dueTimestamp" to (updated.dueTimestamp ?: 0L),
                                "inventoryBatchId" to (updated.inventoryBatchId ?: 0),
                                "inventoryBatchGlobalId" to (updated.inventoryBatchGlobalId ?: "")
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
                        val task = repository.getOperationTaskById(taskId.toInt())
                        // Do not overwrite verification metadata if already completed
                        if (task != null && !task.isCompleted) {
                            if (task.branchId.isBlank()) {
                                android.util.Log.e("NotificationActionReceiver", "Task has no branch. Failing closed.")
                                return@launch
                            }
                            // System Admin is a remote-only override and is checked
                            // solely when the task is outside the selected branch.
                            val isCrossBranch = task.branchId != branchId
                            val isSystemAdmin = isCrossBranch && userUid.isNotBlank() &&
                                runCatching { repository.getPharmacistIsSystemAdmin(userUid) }.getOrDefault(false)
                            if (isCrossBranch && !isSystemAdmin) {
                                android.util.Log.e("NotificationActionReceiver", "Cross-branch authorization breach attempt: User in branch $branchId tried quarantining task belonging to branch ${task.branchId}. Failing closed.")
                                return@launch
                            }
                            val hasTaskBranchAccess = isSystemAdmin ||
                                repository.isUserLocallyAuthorizedForBranch(userUid, task.branchId)
                            if (!hasTaskBranchAccess) {
                                android.util.Log.e(
                                    "NotificationActionReceiver",
                                    "Quarantine action denied: user $userUid is no longer authorized for branch ${task.branchId}."
                                )
                                return@launch
                            }
                            val authoritativeRole = repository.getCachedPharmacistRole(userUid).orEmpty()
                            val hasQuarantineRole = authoritativeRole.equals("Pharmacist", ignoreCase = true) ||
                                authoritativeRole.equals("Branch Manager", ignoreCase = true) ||
                                authoritativeRole.equals("BRANCH_MANAGER", ignoreCase = true) ||
                                authoritativeRole.equals("Manager", ignoreCase = true)
                            if (!isSystemAdmin && !hasQuarantineRole) {
                                CoroutineScope(Dispatchers.Main).launch {
                                    Toast.makeText(
                                        context,
                                        "Unauthorized: Quarantine action requires Pharmacist or Manager role",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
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

                            val batchIdExtra = intent.getIntExtra(EXTRA_BATCH_ID, -1).takeIf { it > 0 }
                                ?: intent.getStringExtra(EXTRA_BATCH_ID)?.toIntOrNull()
                            val batchGlobalIdExtra = intent.getStringExtra(EXTRA_BATCH_GLOBAL_ID)?.takeIf { it.isNotBlank() }

                            try {
                                val success = repository.executeQuarantineTaskAuthoritativeTransaction(
                                    taskId = taskId.toInt(),
                                    targetItemId = targetItemId,
                                    branchId = task.branchId,
                                    actorName = staffName,
                                    actorUid = userUid,
                                    targetBatchId = batchIdExtra,
                                    targetBatchGlobalId = batchGlobalIdExtra,
                                    verificationNotes = "Quarantined physical batch via 1-tap notification action shade.",
                                    verificationChannel = "SYSTEM_NOTIFICATION_SHADE"
                                )

                                if (success) {
                                    CoroutineScope(Dispatchers.Main).launch {
                                        Toast.makeText(
                                            context,
                                            "Stock for '${task.title}' moved to Quarantine",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            } catch (e: Exception) {
                                android.util.Log.e("NotificationActionReceiver", "Quarantine transaction aborted: ${e.message}", e)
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
