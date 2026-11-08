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
        val userRole = prefs.getString("cached_role", "Staff") ?: "Staff"
        val userUid = authUser?.uid ?: cachedUid.orEmpty()

        val db = PharmacyDatabase.getDatabase(context)
        val repository = PharmacyRepository(db.pharmacyDao())

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val isSystemAdmin = if (userUid.isNotBlank()) repository.getPharmacistIsSystemAdmin(userUid) else false
                when (action) {
                    ACTION_CLAIM_TASK -> {
                        val task = repository.getOperationTaskById(taskId.toInt())
                        if (task != null) {
                            if (task.branchId.isBlank() || task.branchId != branchId) {
                                android.util.Log.e(
                                    "NotificationActionReceiver",
                                    "Cross-branch or missing-lineage claim attempt for task $taskId. Failing closed."
                                )
                                return@launch
                            }
                            val claimantUid = authUser.uid
                            val claimed = try {
                                repository.claimOperationTaskIfUnassignedAndOutbox(
                                    taskId = task.id,
                                    branchId = branchId,
                                    assigneeName = staffName,
                                    assigneeUid = claimantUid
                                )
                            } catch (error: Exception) {
                                CoroutineScope(Dispatchers.Main).launch {
                                    Toast.makeText(
                                        context,
                                        "Could not claim this task safely. Check your connection and branch access. ${error.localizedMessage.orEmpty()}",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                return@launch
                            }
                            if (claimed) {
                                repository.insertAdminAuditLog(
                                    com.example.data.AdminAuditLog(
                                        adminName = "$staffName ($userRole)",
                                        actionPerformed = "CLAIM_TASK",
                                        timestamp = System.currentTimeMillis(),
                                        affectedNodeId = task.id.toString(),
                                        reason = "Task '${task.title}' claimed from the system notification for branch '$branchId'."
                                    )
                                )
                            }
                            CoroutineScope(Dispatchers.Main).launch {
                                Toast.makeText(
                                    context,
                                    if (claimed) "Task '$taskId' claimed by $staffName"
                                    else "Task is already claimed or no longer available.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                    ACTION_QUARANTINE_TASK -> {
                        val isAuthorized = isSystemAdmin ||
                                userRole.equals("Pharmacist", ignoreCase = true) ||
                                userRole.equals("Branch Manager", ignoreCase = true) ||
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
                            if (task.branchId.isBlank() || (task.branchId != branchId && !isSystemAdmin)) {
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
