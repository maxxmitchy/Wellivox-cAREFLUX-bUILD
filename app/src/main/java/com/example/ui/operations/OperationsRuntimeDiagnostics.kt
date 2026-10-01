package com.example.ui.operations

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.PharmacyDatabase
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.requiresVerification
import com.example.ui.theme.AppThemeManager
import com.example.ui.theme.CarefluxTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class OperationsForensicSnapshot(
    val probedAtMs: Long = 0L,
    val isProbing: Boolean = true,
    // A. Auth
    val firebaseAuthUid: String = "UNPROBED",
    val firebaseAuthEmail: String = "UNPROBED",
    val viewModelUid: String = "UNPROBED",
    val remoteDataSourceUid: String = "UNPROBED",
    val vmPharmacistName: String = "UNPROBED",
    val vmPharmacistRole: String = "UNPROBED",
    val vmIsSystemAdmin: Boolean = false,
    // B. Active Branch Resolution
    val vmActiveBranchId: String = "UNPROBED",
    val vmActiveBranchName: String = "UNPROBED",
    val syncPrefsBranchId: String = "UNPROBED",
    val syncPrefsUserUid: String = "UNPROBED",
    val syncPrefsLastSyncEpoch: Long = 0L,
    val appSettingsCachedBranchId: String = "UNPROBED",
    val remotePharmacistSummary: String = "UNPROBED",
    // C. Branch Authorization
    val localUserBranchAccessSummary: String = "UNPROBED",
    val isAuthorizedForActiveBranch: String = "UNPROBED",
    val remoteUserBranchAccessSummary: String = "UNPROBED",
    // D. CloudSyncWorker & Bootstrap
    val workManagerImmediateStatus: String = "UNPROBED",
    val workManagerPeriodicStatus: String = "UNPROBED",
    val vmSyncStateLabel: String = "UNPROBED",
    val bootstrapState: String = "UNPROBED",
    val bootstrapBranchId: String = "UNPROBED",
    val bootstrapProductCount: Int = -1,
    val bootstrapBatchCount: Int = -1,
    val bootstrapError: String = "NONE",
    val outboxPendingCount: Int = 0,
    val outboxFailedCount: Int = 0,
    val outboxSampleFailedError: String = "NONE",
    // E. Live Firestore Remote Probes
    val remoteInventoryQueryStatus: String = "UNPROBED",
    val remoteInventoryTotalDocs: Int = -1,
    val remoteInventoryClassifiedProducts: Int = -1,
    val remoteInventoryClassifiedBatches: Int = -1,
    val remoteInventoryMisclassifiedProducts: Int = -1,
    val remoteInventorySampleIds: String = "NONE",
    val remoteTasksQueryStatus: String = "UNPROBED",
    val remoteTasksTotalDocs: Int = -1,
    val remoteTasksParseableNumericIds: Int = -1,
    val remoteTasksCompositeIdSkipped: Int = -1,
    val remoteTasksSampleIds: String = "NONE",
    // F. Local Room Counts & ViewModel Flows
    val roomInventoryForBranch: Int = 0,
    val roomInventoryAllBranches: Int = 0,
    val roomInventoryDistinctBranches: String = "NONE",
    val roomBatchesForBranch: Int = 0,
    val roomBatchesAllBranches: Int = 0,
    val roomTasksForBranch: Int = 0,
    val roomTasksAllBranches: Int = 0,
    val roomTasksDistinctBranches: String = "NONE",
    val vmInventoryFlowCount: Int = 0,
    val vmTasksFlowCount: Int = 0,
    val vmOpenTasksCount: Int = 0,
    val vmMyWorkCount: Int = 0,
    val vmAuditsCount: Int = 0,
    val vmOverdueCount: Int = 0,
    // G. Automated Forensic Diagnosis
    val primaryFindings: List<String> = emptyList()
) {
    fun toFormattedReport(): String {
        val ts = if (probedAtMs > 0L) {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(probedAtMs))
        } else "PENDING"
        return buildString {
            appendLine("=== CAREFLUX RUNTIME FORENSIC DIAGNOSTICS ($ts) ===")
            appendLine("[A. AUTHENTICATED USER]")
            appendLine("  FirebaseAuth UID   : $firebaseAuthUid")
            appendLine("  FirebaseAuth Email : $firebaseAuthEmail")
            appendLine("  ViewModel UID      : $viewModelUid")
            appendLine("  RemoteDS UID       : $remoteDataSourceUid")
            appendLine("  VM Staff Name/Role : $vmPharmacistName / $vmPharmacistRole (sysAdmin=$vmIsSystemAdmin)")
            appendLine("[B. ACTIVE BRANCH RESOLUTION]")
            appendLine("  VM BranchId / Name : $vmActiveBranchId / $vmActiveBranchName")
            appendLine("  sync_prefs branchId: $syncPrefsBranchId (uid=$syncPrefsUserUid, lastSync=$syncPrefsLastSyncEpoch)")
            appendLine("  app_settings branch: $appSettingsCachedBranchId")
            appendLine("  Remote Pharmacist  : $remotePharmacistSummary")
            appendLine("[C. BRANCH AUTHORIZATION]")
            appendLine("  Room branch_access : $localUserBranchAccessSummary")
            appendLine("  isAuthorized(...)  : $isAuthorizedForActiveBranch")
            appendLine("  Remote access doc  : $remoteUserBranchAccessSummary")
            appendLine("[D. CLOUDSYNCWORKER & BOOTSTRAP]")
            appendLine("  VM SyncState       : $vmSyncStateLabel")
            appendLine("  WorkManager Imm/Per: $workManagerImmediateStatus | $workManagerPeriodicStatus")
            appendLine("  Bootstrap State    : $bootstrapState (branch=$bootstrapBranchId, prod=$bootstrapProductCount, batch=$bootstrapBatchCount, err=$bootstrapError)")
            appendLine("  Room Outbox        : pending=$outboxPendingCount, failed=$outboxFailedCount (sampleErr=$outboxSampleFailedError)")
            appendLine("[E. FIRESTORE REMOTE PROBE (branch=$vmActiveBranchId)]")
            appendLine("  branch_inventory   : status=$remoteInventoryQueryStatus, total=$remoteInventoryTotalDocs, productDocs=$remoteInventoryClassifiedProducts, batchDocs=$remoteInventoryClassifiedBatches, misclassifiedProducts=$remoteInventoryMisclassifiedProducts")
            appendLine("  inv sample docs    : $remoteInventorySampleIds")
            appendLine("  branch_op_tasks    : status=$remoteTasksQueryStatus, total=$remoteTasksTotalDocs, numericIdOk=$remoteTasksParseableNumericIds, compositeIdSkipped=$remoteTasksCompositeIdSkipped")
            appendLine("  task sample docs   : $remoteTasksSampleIds")
            appendLine("[F. LOCAL ROOM & VIEWMODEL STATE]")
            appendLine("  Room inventory     : activeBranch=$roomInventoryForBranch, totalAllBranches=$roomInventoryAllBranches (branches=$roomInventoryDistinctBranches)")
            appendLine("  Room batches       : activeBranch=$roomBatchesForBranch, totalAllBranches=$roomBatchesAllBranches")
            appendLine("  Room tasks         : activeBranch=$roomTasksForBranch, totalAllBranches=$roomTasksAllBranches (branches=$roomTasksDistinctBranches)")
            appendLine("  VM Flows           : inv=$vmInventoryFlowCount, tasks=$vmTasksFlowCount (open=$vmOpenTasksCount, myWork=$vmMyWorkCount, audits=$vmAuditsCount, overdue=$vmOverdueCount)")
            appendLine("[G. AUTOMATED FORENSIC FINDINGS]")
            if (primaryFindings.isEmpty()) {
                appendLine("  - No anomalies detected or probe still running.")
            } else {
                primaryFindings.forEach { appendLine("  * $it") }
            }
        }
    }
}

suspend fun collectOperationsForensicSnapshot(
    context: Context,
    viewModel: PharmacyViewModel
): OperationsForensicSnapshot = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

    val fbUser = runCatching { com.google.firebase.auth.FirebaseAuth.getInstance().currentUser }.getOrNull()
    val fbUid = fbUser?.uid ?: "NULL"
    val fbEmail = fbUser?.email ?: "NULL"
    val vmUid = runCatching { viewModel.getCurrentUserUid() }.getOrDefault("ERROR")
    val remoteDsUid = runCatching { viewModel.repository.getCurrentUserUid() ?: "NULL" }.getOrDefault("ERROR")

    val vmName = viewModel.currentPharmacistName.value ?: "NULL"
    val vmRole = viewModel.currentPharmacistRole.value ?: "NULL"
    val vmSysAdmin = viewModel.isSystemAdmin.value
    val vmBranchId = viewModel.currentPharmacistBranchId.value ?: "NULL"
    val vmBranchName = viewModel.currentPharmacistBranchName.value ?: "NULL"

    val syncPrefs = context.getSharedPreferences("careflux_sync_prefs", Context.MODE_PRIVATE)
    val syncPrefsBranch = syncPrefs.getString("current_branch_id", null) ?: "NULL"
    val syncPrefsUid = syncPrefs.getString("current_user_uid", null) ?: "NULL"
    val syncPrefsLastSync = syncPrefs.getLong("last_successful_sync_epoch", 0L)

    val appSettingsPrefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    val appCachedBranch = appSettingsPrefs.getString("cached_branch_id", null) ?: "NULL"

    val bootstrapPrefs = context.getSharedPreferences("careflux_inventory_bootstrap", Context.MODE_PRIVATE)
    val bootState = bootstrapPrefs.getString("state", null) ?: "UNSET"
    val bootBranch = bootstrapPrefs.getString("branchId", null) ?: "UNSET"
    val bootProdCount = bootstrapPrefs.getInt("productDocumentCount", -1)
    val bootBatchCount = bootstrapPrefs.getInt("batchDocumentCount", -1)
    val bootError = bootstrapPrefs.getString("error", null) ?: "NONE"

    val effectiveUid = when {
        fbUid != "NULL" && fbUid.isNotBlank() -> fbUid
        vmUid.isNotBlank() && vmUid != "ERROR" -> vmUid
        syncPrefsUid != "NULL" && syncPrefsUid.isNotBlank() -> syncPrefsUid
        else -> ""
    }
    val effectiveBranchId = when {
        vmBranchId != "NULL" && vmBranchId.isNotBlank() -> vmBranchId
        syncPrefsBranch != "NULL" && syncPrefsBranch.isNotBlank() -> syncPrefsBranch
        appCachedBranch != "NULL" && appCachedBranch.isNotBlank() -> appCachedBranch
        else -> ""
    }

    val dao = runCatching { PharmacyDatabase.getDatabase(context).pharmacyDao() }.getOrNull()

    val localUser = runCatching {
        if (dao != null && effectiveUid.isNotBlank()) dao.getUserByGlobalId(effectiveUid) else null
    }.getOrNull()

    val localAccessRows = runCatching {
        if (dao != null && effectiveUid.isNotBlank()) {
            dao.getUserBranchAccessByGlobalIdDirect(effectiveUid)
        } else emptyList()
    }.getOrDefault(emptyList())

    val localAccessSummary = buildString {
        append("localUser=")
        if (localUser == null) {
            append("NULL")
        } else {
            append("id=${localUser.id},role=${localUser.role},active=${localUser.isActive}")
        }
        append(" | accessRows(${localAccessRows.size})=")
        if (localAccessRows.isEmpty()) {
            append("NONE")
        } else {
            append(localAccessRows.joinToString("; ") { "${it.branchId}(primary=${it.isPrimary})" })
        }
    }

    val isAuthorizedStr = runCatching {
        if (effectiveUid.isBlank() || effectiveBranchId.isBlank()) {
            "FALSE (blank uid='$effectiveUid' or branch='$effectiveBranchId')"
        } else {
            viewModel.repository.isUserAuthorizedForBranch(effectiveUid, effectiveBranchId).toString()
        }
    }.getOrElse { "ERROR: ${it.message}" }

    // WorkManager status
    val wmImmStatus = if (isRobolectric) "SKIPPED_IN_TEST" else runCatching {
        val infos = androidx.work.WorkManager.getInstance(context).getWorkInfosForUniqueWork("ImmediateCloudSync").get()
        if (infos.isEmpty()) "NONE" else infos.joinToString { "${it.state}(runs=${it.runAttemptCount})" }
    }.getOrElse { "ERR: ${it.javaClass.simpleName}" }

    val wmPerStatus = if (isRobolectric) "SKIPPED_IN_TEST" else runCatching {
        val infos = androidx.work.WorkManager.getInstance(context).getWorkInfosForUniqueWork("PeriodicCloudSync").get()
        if (infos.isEmpty()) "NONE" else infos.joinToString { "${it.state}(runs=${it.runAttemptCount})" }
    }.getOrElse { "ERR: ${it.javaClass.simpleName}" }

    val syncStateLabel = when (val s = viewModel.syncState.value) {
        is PharmacyViewModel.SyncState.Syncing -> "Syncing"
        is PharmacyViewModel.SyncState.Synced -> "Synced"
        is PharmacyViewModel.SyncState.Error -> "Error(${s.message})"
        else -> s.toString()
    }

    // Room counts
    val allRoomInv: List<com.example.data.InventoryItem> = runCatching {
        dao?.getAllInventoryItems()?.firstOrNull().orEmpty()
    }.getOrDefault(emptyList())
    val branchRoomInv = runCatching {
        if (effectiveBranchId.isNotBlank()) dao?.getActiveInventoryByBranchDirect(effectiveBranchId).orEmpty() else emptyList()
    }.getOrDefault(emptyList())
    val invBranches = allRoomInv.map { it.branchId.ifBlank { "<blank>" } }.distinct().joinToString(",").ifBlank { "NONE" }

    val allRoomBatches = runCatching { dao?.getAllInventoryBatches()?.firstOrNull().orEmpty() }.getOrDefault(emptyList())
    val branchRoomBatches = runCatching {
        if (effectiveBranchId.isNotBlank()) dao?.getBatchesForBranchDirect(effectiveBranchId).orEmpty() else emptyList()
    }.getOrDefault(emptyList())

    val allRoomTasks = runCatching { dao?.getAllOperationTasks()?.firstOrNull().orEmpty() }.getOrDefault(emptyList())
    val branchRoomTasks = runCatching {
        if (effectiveBranchId.isNotBlank()) dao?.getOperationTasksForBranch(effectiveBranchId)?.firstOrNull().orEmpty() else emptyList()
    }.getOrDefault(emptyList())
    val taskBranches = allRoomTasks.map { it.branchId.ifBlank { "<blank>" } }.distinct().joinToString(",").ifBlank { "NONE" }

    val actionableOutbox = viewModel.actionableOutboxRecords.value
    val pendingOutbox = actionableOutbox.count { it.status == "PENDING" || it.status == "IN_PROGRESS" }
    val failedOutbox = actionableOutbox.count { it.status == "FAILED" || it.status == "BLOCKED" }
    val sampleFailedErr = actionableOutbox.firstOrNull { it.status == "FAILED" || it.status == "BLOCKED" }?.let {
        "${it.entityType}/${it.operationType}: ${it.errorMessage ?: "no error msg"}"
    } ?: "NONE"

    // Live Firestore Remote Probes (skip blocking network in Robolectric unless fake data source is wired)
    var remotePharmSummary = "SKIPPED"
    var remoteAccessSummary = "SKIPPED"
    var remoteInvStatus = "SKIPPED"
    var remoteInvTotal = -1
    var remoteInvProd = -1
    var remoteInvBatch = -1
    var remoteInvMisclassified = -1
    var remoteInvSamples = "NONE"
    var remoteTaskStatus = "SKIPPED"
    var remoteTaskTotal = -1
    var remoteTaskNumericOk = -1
    var remoteTaskCompositeSkipped = -1
    var remoteTaskSamples = "NONE"

    if (!isRobolectric) {
        if (effectiveUid.isNotBlank()) {
            remotePharmSummary = withTimeoutOrNull(6000L) {
                runCatching {
                    val doc = viewModel.repository.getRemoteDocument("pharmacists", effectiveUid).getOrThrow()
                    if (doc == null) {
                        "MISSING (pharmacists/$effectiveUid does not exist)"
                    } else {
                        "EXISTS(branchId=${doc["branchId"]}, activeBranchId=${doc["activeBranchId"]}, role=${doc["role"]}, isApproved=${doc["isApproved"]})"
                    }
                }.getOrElse { "ERROR(${it.javaClass.simpleName}: ${it.message})" }
            } ?: "TIMEOUT(6s)"
        } else {
            remotePharmSummary = "NO_UID"
        }

        if (effectiveUid.isNotBlank() && effectiveBranchId.isNotBlank()) {
            val accessDocId = "${effectiveUid}_${effectiveBranchId}"
            remoteAccessSummary = withTimeoutOrNull(6000L) {
                runCatching {
                    val doc = viewModel.repository.getRemoteDocument("user_branch_access", accessDocId).getOrThrow()
                    if (doc == null) {
                        "MISSING (user_branch_access/$accessDocId does not exist)"
                    } else {
                        "EXISTS(branchId=${doc["branchId"]}, role=${doc["role"]}, isActive=${doc["isActive"]})"
                    }
                }.getOrElse { "ERROR(${it.javaClass.simpleName}: ${it.message})" }
            } ?: "TIMEOUT(6s)"
        } else {
            remoteAccessSummary = "NO_UID_OR_BRANCH"
        }

        if (effectiveBranchId.isNotBlank()) {
            withTimeoutOrNull(8000L) {
                runCatching {
                    val docs = viewModel.repository.getRemoteDocumentsWhereEquals(
                        "branch_inventory",
                        "branchId",
                        effectiveBranchId
                    ).getOrThrow()
                    remoteInvStatus = "OK"
                    remoteInvTotal = docs.size
                    val prodDocs = docs.filter { doc ->
                        val entityType = doc["entityType"] as? String
                        val legacyInventoryItemId = (doc["inventoryItemId"] as? Number)?.toInt()
                        val hasLegacyBatchShape =
                            legacyInventoryItemId != null &&
                                legacyInventoryItemId != 0 &&
                                doc["batchNumber"] != null
                        val isBatchDocument = entityType == "INVENTORY_BATCH" || hasLegacyBatchShape
                        !isBatchDocument
                    }
                    val batchDocs = docs.filter { doc ->
                        val entityType = doc["entityType"] as? String
                        val legacyInventoryItemId = (doc["inventoryItemId"] as? Number)?.toInt()
                        val hasLegacyBatchShape =
                            legacyInventoryItemId != null &&
                                legacyInventoryItemId != 0 &&
                                doc["batchNumber"] != null
                        entityType == "INVENTORY_BATCH" || hasLegacyBatchShape
                    }
                    val misclassified = docs.filter { doc ->
                        val entityType = doc["entityType"] as? String
                        val legacyInventoryItemId = (doc["inventoryItemId"] as? Number)?.toInt()
                        val hasLegacyBatchShape =
                            legacyInventoryItemId != null &&
                                legacyInventoryItemId != 0 &&
                                doc["batchNumber"] != null
                        entityType != "INVENTORY_BATCH" &&
                            hasLegacyBatchShape &&
                            (doc["name"] as? String)?.isNotBlank() == true
                    }
                    remoteInvProd = prodDocs.size
                    remoteInvBatch = batchDocs.size
                    remoteInvMisclassified = misclassified.size
                    remoteInvSamples = docs.take(3).joinToString(" | ") { d ->
                        "id=${d["id"]}, itemId=${d["inventoryItemId"]}, type=${d["entityType"]}, hasBatch=${d["batchNumber"] != null}, hasStatus=${d["status"] != null}, name=${d["name"]}"
                    }.ifBlank { "EMPTY" }
                }.onFailure { err ->
                    remoteInvStatus = "ERR(${err.javaClass.simpleName}: ${err.message})"
                }
            } ?: run {
                remoteInvStatus = "TIMEOUT(8s)"
            }

            withTimeoutOrNull(8000L) {
                runCatching {
                    val docs = viewModel.repository.getRemoteDocumentsWhereEquals(
                        "branch_operation_tasks",
                        "branchId",
                        effectiveBranchId
                    ).getOrThrow()
                    remoteTaskStatus = "OK"
                    remoteTaskTotal = docs.size
                    var numericOk = 0
                    var compositeSkipped = 0
                    docs.forEach { doc ->
                        val parsed = (doc["id"] as? Number)?.toInt()
                            ?: (doc["id"] as? String)?.toIntOrNull()
                        if (parsed != null && parsed > 0) {
                            numericOk++
                        } else {
                            val suffixInt = (doc["id"] as? String)?.substringAfterLast("_")?.toIntOrNull()
                            if (suffixInt != null && suffixInt > 0) {
                                compositeSkipped++
                            }
                        }
                    }
                    remoteTaskNumericOk = numericOk
                    remoteTaskCompositeSkipped = compositeSkipped
                    remoteTaskSamples = docs.take(3).joinToString(" | ") { d ->
                        "id=${d["id"]}, uid=${d["originatingUserUid"]}, title=${d["title"]}"
                    }.ifBlank { "EMPTY" }
                }.onFailure { err ->
                    remoteTaskStatus = "ERR(${err.javaClass.simpleName}: ${err.message})"
                }
            } ?: run {
                remoteTaskStatus = "TIMEOUT(8s)"
            }
        } else {
            remoteInvStatus = "SKIPPED_NO_BRANCH"
            remoteTaskStatus = "SKIPPED_NO_BRANCH"
        }
    }

    val vmInv = viewModel.inventoryItems.value
    val vmTasks = viewModel.operationTasks.value
    val openCount = vmTasks.count { !it.isCompleted }
    val myWorkCount = vmTasks.count {
        !it.isCompleted && (it.assignedToName?.equals(vmName, ignoreCase = true) == true ||
            (!it.assignedToUid.isNullOrEmpty() && it.assignedToUid == effectiveUid))
    }
    val auditsCount = vmTasks.count {
        !it.isCompleted && (it.requiresVerification || it.taskType == "EXPIRY_AUDIT" || it.taskType == "INVENTORY_RECONCILE")
    }
    val overdueCount = vmTasks.count { !it.isCompleted && it.dueTimestamp != null && it.dueTimestamp < now }

    val findings = mutableListOf<String>()
    if (fbUid == "NULL" && vmUid.isBlank()) {
        findings.add("GATE 1 BLOCKED: No authenticated Firebase user (FirebaseAuth.currentUser is null).")
    }
    if (effectiveBranchId.isBlank()) {
        findings.add("GATE 2 BLOCKED: Active branchId is blank (vmBranchId=$vmBranchId, syncPrefs=$syncPrefsBranch). UI flows emit emptyList() when branchId is blank.")
    }
    if (vmBranchId != syncPrefsBranch && syncPrefsBranch != "NULL") {
        findings.add("BRANCH MISMATCH: ViewModel branchId ($vmBranchId) != careflux_sync_prefs branchId ($syncPrefsBranch).")
    }
    if (isAuthorizedStr == "false") {
        findings.add("GATE 3 BLOCKED: repository.isUserAuthorizedForBranch('$effectiveUid', '$effectiveBranchId') returned FALSE (local Room user_branch_access has ${localAccessRows.size} rows). CloudSyncWorker aborts when unauthorized.")
    }
    if (remoteInvStatus.startsWith("ERR")) {
        findings.add("GATE 5 FIRESTORE INVENTORY ERROR: $remoteInvStatus")
    }
    if (remoteTaskStatus.startsWith("ERR")) {
        findings.add("GATE 5 FIRESTORE TASKS ERROR: $remoteTaskStatus")
    }
    if (remoteInvMisclassified > 0) {
        findings.add("ROOT CAUSE CONFIRMED (INVENTORY): $remoteInvMisclassified of $remoteInvTotal remote branch_inventory docs are product docs with both inventoryItemId!=0 and batchNumber!=null, causing CloudSyncWorker lines 1409-1415 (hasLegacyBatchShape) to misclassify them as batches (productDocs=$remoteInvProd)!")
    }
    if (remoteTaskCompositeSkipped > 0) {
        findings.add("ROOT CAUSE CONFIRMED (TASKS): $remoteTaskCompositeSkipped of $remoteTaskTotal remote branch_operation_tasks docs have composite doc.id ('branchId_taskId') that overwrote doc['id'] in getDocumentsWhereEquals(), causing CloudSyncWorker line 1654 (.toIntOrNull()) to return null and skip them!")
    }
    if (remoteInvTotal == 0 && remoteInvStatus == "OK") {
        findings.add("REMOTE INVENTORY EMPTY: Firestore collection 'branch_inventory' has 0 documents for branchId='$effectiveBranchId'.")
    }
    if (remoteTaskTotal == 0 && remoteTaskStatus == "OK") {
        findings.add("REMOTE TASKS EMPTY: Firestore collection 'branch_operation_tasks' has 0 documents for branchId='$effectiveBranchId'.")
    }
    if (allRoomInv.isNotEmpty() && branchRoomInv.isEmpty()) {
        findings.add("LOCAL ROOM BRANCH MISMATCH (INVENTORY): Room has ${allRoomInv.size} inventory items under branches [$invBranches], but 0 for active branch '$effectiveBranchId'.")
    }
    if (allRoomTasks.isNotEmpty() && branchRoomTasks.isEmpty()) {
        findings.add("LOCAL ROOM BRANCH MISMATCH (TASKS): Room has ${allRoomTasks.size} tasks under branches [$taskBranches], but 0 for active branch '$effectiveBranchId'.")
    }

    val snapshot = OperationsForensicSnapshot(
        probedAtMs = now,
        isProbing = false,
        firebaseAuthUid = fbUid,
        firebaseAuthEmail = fbEmail,
        viewModelUid = vmUid,
        remoteDataSourceUid = remoteDsUid,
        vmPharmacistName = vmName,
        vmPharmacistRole = vmRole,
        vmIsSystemAdmin = vmSysAdmin,
        vmActiveBranchId = vmBranchId,
        vmActiveBranchName = vmBranchName,
        syncPrefsBranchId = syncPrefsBranch,
        syncPrefsUserUid = syncPrefsUid,
        syncPrefsLastSyncEpoch = syncPrefsLastSync,
        appSettingsCachedBranchId = appCachedBranch,
        remotePharmacistSummary = remotePharmSummary,
        localUserBranchAccessSummary = localAccessSummary,
        isAuthorizedForActiveBranch = isAuthorizedStr,
        remoteUserBranchAccessSummary = remoteAccessSummary,
        workManagerImmediateStatus = wmImmStatus,
        workManagerPeriodicStatus = wmPerStatus,
        vmSyncStateLabel = syncStateLabel,
        bootstrapState = bootState,
        bootstrapBranchId = bootBranch,
        bootstrapProductCount = bootProdCount,
        bootstrapBatchCount = bootBatchCount,
        bootstrapError = bootError,
        outboxPendingCount = pendingOutbox,
        outboxFailedCount = failedOutbox,
        outboxSampleFailedError = sampleFailedErr,
        remoteInventoryQueryStatus = remoteInvStatus,
        remoteInventoryTotalDocs = remoteInvTotal,
        remoteInventoryClassifiedProducts = remoteInvProd,
        remoteInventoryClassifiedBatches = remoteInvBatch,
        remoteInventoryMisclassifiedProducts = remoteInvMisclassified,
        remoteInventorySampleIds = remoteInvSamples,
        remoteTasksQueryStatus = remoteTaskStatus,
        remoteTasksTotalDocs = remoteTaskTotal,
        remoteTasksParseableNumericIds = remoteTaskNumericOk,
        remoteTasksCompositeIdSkipped = remoteTaskCompositeSkipped,
        remoteTasksSampleIds = remoteTaskSamples,
        roomInventoryForBranch = branchRoomInv.size,
        roomInventoryAllBranches = allRoomInv.size,
        roomInventoryDistinctBranches = invBranches,
        roomBatchesForBranch = branchRoomBatches.size,
        roomBatchesAllBranches = allRoomBatches.size,
        roomTasksForBranch = branchRoomTasks.size,
        roomTasksAllBranches = allRoomTasks.size,
        roomTasksDistinctBranches = taskBranches,
        vmInventoryFlowCount = vmInv.size,
        vmTasksFlowCount = vmTasks.size,
        vmOpenTasksCount = openCount,
        vmMyWorkCount = myWorkCount,
        vmAuditsCount = auditsCount,
        vmOverdueCount = overdueCount,
        primaryFindings = findings
    )

    if (!isRobolectric) {
        runCatching {
            Log.i("CarefluxForensics", snapshot.toFormattedReport())
        }
    }

    snapshot
}

@Composable
fun OperationsRuntimeForensicsPanel(
    viewModel: PharmacyViewModel,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = true
) {
    val context = LocalContext.current
    val isRobolectric = remember { Build.FINGERPRINT.equals("robolectric", ignoreCase = true) }
    val ioScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.IO) }

    val currentBranchId by viewModel.currentPharmacistBranchId.collectAsStateWithLifecycle()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val inventoryItems by viewModel.inventoryItems.collectAsStateWithLifecycle()
    val operationTasks by viewModel.operationTasks.collectAsStateWithLifecycle()

    var snapshot by remember { mutableStateOf(OperationsForensicSnapshot()) }
    var isExpanded by remember { mutableStateOf(initiallyExpanded) }
    var probeTrigger by remember { mutableIntStateOf(0) }

    DisposableEffect(currentBranchId, syncState, inventoryItems.size, operationTasks.size, probeTrigger) {
        if (!isRobolectric) {
            val job = ioScope.launch {
                val result = collectOperationsForensicSnapshot(context, viewModel)
                withContext(Dispatchers.Main) {
                    snapshot = result
                }
            }
            onDispose { job.cancel() }
        } else {
            onDispose { }
        }
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.45f)
        ),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, CarefluxTheme.colors.primary.copy(alpha = 0.4f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("operations_runtime_forensics_panel")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { isExpanded = !isExpanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.BugReport,
                        contentDescription = "Runtime Forensics",
                        tint = CarefluxTheme.colors.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Column {
                        Text(
                            text = "TEMP RUNTIME FORENSICS (READ-ONLY)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.primary
                        )
                        Text(
                            text = "UID: ${snapshot.firebaseAuthUid.take(8)}… | Branch: ${snapshot.vmActiveBranchId} | AuthZ: ${snapshot.isAuthorizedForActiveBranch} | Room Inv/Task: ${snapshot.roomInventoryForBranch}/${snapshot.roomTasksForBranch}",
                            fontSize = 10.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = {
                            snapshot = snapshot.copy(isProbing = true)
                            probeTrigger++
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Re-probe Forensics",
                            tint = CarefluxTheme.colors.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(
                                ClipData.newPlainText("CarefluxForensics", snapshot.toFormattedReport())
                            )
                            Toast.makeText(context, "Forensic report copied to clipboard", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy Forensic Report",
                            tint = CarefluxTheme.colors.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (isExpanded) "Collapse" else "Expand",
                        tint = CarefluxTheme.colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            AnimatedVisibility(visible = isExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)

                    if (snapshot.primaryFindings.isNotEmpty()) {
                        Surface(
                            color = CarefluxTheme.colors.errorContainer.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, CarefluxTheme.colors.error.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "ACTIVE PIPELINE BLOCKERS / FINDINGS:",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CarefluxTheme.colors.error
                                )
                                snapshot.primaryFindings.forEach { finding ->
                                    Text(
                                        text = "• $finding",
                                        fontSize = 10.sp,
                                        color = CarefluxTheme.colors.onErrorContainer,
                                        fontFamily = FontFamily.Monospace,
                                        lineHeight = 13.sp
                                    )
                                }
                            }
                        }
                    }

                    ForensicSectionRow(
                        label = "1. Auth & UID",
                        value = "FB_UID=${snapshot.firebaseAuthUid} (${snapshot.firebaseAuthEmail}) | VM_UID=${snapshot.viewModelUid} | Role=${snapshot.vmPharmacistRole} | SysAdmin=${snapshot.vmIsSystemAdmin}"
                    )
                    ForensicSectionRow(
                        label = "2. Branch Resolution",
                        value = "VM_Branch=${snapshot.vmActiveBranchId} (${snapshot.vmActiveBranchName}) | SyncPrefs_Branch=${snapshot.syncPrefsBranchId} | AppSettings_Branch=${snapshot.appSettingsCachedBranchId} | RemotePharmacist=${snapshot.remotePharmacistSummary}"
                    )
                    ForensicSectionRow(
                        label = "3. Branch AuthZ",
                        value = "isAuthorized=${snapshot.isAuthorizedForActiveBranch} | LocalRoomAccess=[${snapshot.localUserBranchAccessSummary}] | RemoteAccessDoc=${snapshot.remoteUserBranchAccessSummary}"
                    )
                    ForensicSectionRow(
                        label = "4. CloudSync & Bootstrap",
                        value = "SyncState=${snapshot.vmSyncStateLabel} | WM_Imm=${snapshot.workManagerImmediateStatus} | Bootstrap=${snapshot.bootstrapState} (branch=${snapshot.bootstrapBranchId}, prod=${snapshot.bootstrapProductCount}, batch=${snapshot.bootstrapBatchCount}, err=${snapshot.bootstrapError}) | Outbox(pending=${snapshot.outboxPendingCount}, failed=${snapshot.outboxFailedCount}, err=${snapshot.outboxSampleFailedError})"
                    )
                    ForensicSectionRow(
                        label = "5. Firestore Remote Probe",
                        value = "branch_inventory: ${snapshot.remoteInventoryQueryStatus} (total=${snapshot.remoteInventoryTotalDocs}, classifiedProd=${snapshot.remoteInventoryClassifiedProducts}, classifiedBatch=${snapshot.remoteInventoryClassifiedBatches}, misclassifiedProd=${snapshot.remoteInventoryMisclassifiedProducts}) [${snapshot.remoteInventorySampleIds}]\n" +
                            "branch_operation_tasks: ${snapshot.remoteTasksQueryStatus} (total=${snapshot.remoteTasksTotalDocs}, numericIdOk=${snapshot.remoteTasksParseableNumericIds}, compositeIdSkipped=${snapshot.remoteTasksCompositeIdSkipped}) [${snapshot.remoteTasksSampleIds}]"
                    )
                    ForensicSectionRow(
                        label = "6. Local Room & VM State",
                        value = "Room Inv(branch=${snapshot.roomInventoryForBranch}, all=${snapshot.roomInventoryAllBranches}, branches=[${snapshot.roomInventoryDistinctBranches}]) | Room Batch(branch=${snapshot.roomBatchesForBranch}, all=${snapshot.roomBatchesAllBranches}) | Room Tasks(branch=${snapshot.roomTasksForBranch}, all=${snapshot.roomTasksAllBranches}, branches=[${snapshot.roomTasksDistinctBranches}]) | VM Flows(inv=${snapshot.vmInventoryFlowCount}, tasks=${snapshot.vmTasksFlowCount}, open=${snapshot.vmOpenTasksCount}, myWork=${snapshot.vmMyWorkCount}, audits=${snapshot.vmAuditsCount}, overdue=${snapshot.vmOverdueCount})"
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                viewModel.triggerImmediateSync()
                                probeTrigger++
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Trigger CloudSyncWorker & Re-probe", fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ForensicSectionRow(
    label: String,
    value: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(CarefluxTheme.colors.surface.copy(alpha = 0.7f))
            .padding(horizontal = 8.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = CarefluxTheme.colors.primary
        )
        Text(
            text = value,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = CarefluxTheme.colors.onSurface,
            lineHeight = 13.sp
        )
    }
}
