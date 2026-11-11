package com.example.ui.inventory

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.PharmacyDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private const val TARGET_BATCH_GLOBAL_ID = "8ee12f78-951c-4096-946e-b0aa72851437"
private const val TARGET_BRANCH_ID = "CF-171047"
private const val TARGET_BATCH_NUMBER = "25G0975"

/** Temporary read-only diagnostic for one local Room batch-to-parent relationship. */
@Composable
fun InventoryIdentityDiagnosticScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember {
        mutableStateOf("Ready. Run the diagnostic to inspect batch $TARGET_BATCH_NUMBER.")
    }
    var isRunning by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Inventory identity diagnostic", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(
            "Read-only inspection of the local batch-to-parent relationship. No stock, batch, outbox or Firestore data will be changed.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(
            onClick = {
                if (isRunning) return@Button
                isRunning = true
                scope.launch {
                    report = withContext(Dispatchers.IO) {
                        runCatching {
                            val dao = PharmacyDatabase.getDatabase(context).pharmacyDao()
                            // Search the entire local Room batch table, not only the
                            // historically affected branch. The active APK may be signed
                            // into another branch or the batch may have moved branches.
                            val allLocalBatches = dao.getAllInventoryBatches().first()
                            val exactGlobalMatches = allLocalBatches.filter {
                                it.globalId.trim() == TARGET_BATCH_GLOBAL_ID
                            }
                            val batchNumberMatches = allLocalBatches.filter {
                                it.batchNumber.trim().equals(TARGET_BATCH_NUMBER, ignoreCase = true)
                            }
                            val candidates = if (exactGlobalMatches.isNotEmpty()) exactGlobalMatches else batchNumberMatches

                            if (candidates.isEmpty()) {
                                return@runCatching buildString {
                                    appendLine("status: NOT_FOUND_ANYWHERE_IN_LOCAL_ROOM")
                                    appendLine("searchedBatchGlobalId: $TARGET_BATCH_GLOBAL_ID")
                                    appendLine("searchedBatchNumber: $TARGET_BATCH_NUMBER")
                                    appendLine("historicalBranchId: $TARGET_BRANCH_ID")
                                    appendLine("localBatchRowsScanned: ${allLocalBatches.size}")
                                    appendLine("The target batch is not present in this installation's local inventory_batches table.")
                                }
                            }

                            buildString {
                                appendLine("status: FOUND_LOCAL_CANDIDATE")
                                appendLine("matchMode: ${if (exactGlobalMatches.isNotEmpty()) "exact_batch_globalId" else "batch_number_only_check_globalId"}")
                                appendLine("localBatchRowsScanned: ${allLocalBatches.size}")
                                appendLine("candidateCount: ${candidates.size}")
                                candidates.forEachIndexed { index, batch ->
                                    val parentByLocalId = dao.getInventoryItemByIdAndBranch(batch.inventoryItemId, batch.branchId)
                                    val parentByStableId = batch.inventoryItemGlobalId.trim()
                                        .takeIf { it.isNotEmpty() }
                                        ?.let { dao.getInventoryItemByGlobalIdAndBranch(it, batch.branchId) }

                                    appendLine()
                                    appendLine("candidate[${index + 1}]:")
                                    appendLine("  batch.globalId: ${batch.globalId}")
                                    appendLine("  batch.batchNumber: ${batch.batchNumber}")
                                    appendLine("  batch.branchId: ${batch.branchId}")
                                    appendLine("  batch.localId: ${batch.id}")
                                    appendLine("  batch.inventoryItemId: ${batch.inventoryItemId}")
                                    appendLine("  batch.inventoryItemGlobalId: ${batch.inventoryItemGlobalId}")
                                    appendLine("  batch.status: ${batch.status}")
                                    appendLine("  parent_by_local_id:")
                                    if (parentByLocalId == null) appendLine("    NOT_FOUND") else {
                                        appendLine("    id: ${parentByLocalId.id}")
                                        appendLine("    globalId: ${parentByLocalId.globalId}")
                                        appendLine("    name: ${parentByLocalId.name}")
                                        appendLine("    brand: ${parentByLocalId.brand}")
                                        appendLine("    canonicalProductId: ${parentByLocalId.canonicalProductId}")
                                        appendLine("    branchId: ${parentByLocalId.branchId}")
                                    }
                                    appendLine("  parent_by_batch_inventoryItemGlobalId:")
                                    if (parentByStableId == null) {
                                        appendLine(if (batch.inventoryItemGlobalId.isBlank()) "    NOT_AVAILABLE_BLANK_BATCH_GLOBAL_ID" else "    NOT_FOUND")
                                    } else {
                                        appendLine("    id: ${parentByStableId.id}")
                                        appendLine("    globalId: ${parentByStableId.globalId}")
                                        appendLine("    name: ${parentByStableId.name}")
                                        appendLine("    brand: ${parentByStableId.brand}")
                                        appendLine("    canonicalProductId: ${parentByStableId.canonicalProductId}")
                                        appendLine("    branchId: ${parentByStableId.branchId}")
                                    }
                                    appendLine("  checks:")
                                    appendLine("    batch_parent_branch_match: ${parentByLocalId?.branchId == batch.branchId}")
                                    appendLine("    batch_global_parent_matches_local_parent: ${parentByLocalId != null && batch.inventoryItemGlobalId.isNotBlank() && batch.inventoryItemGlobalId == parentByLocalId.globalId}")
                                    appendLine("    stable_global_id_lookup_matches_local_parent: ${parentByStableId != null && parentByLocalId?.globalId == parentByStableId.globalId}")
                                }
                            }
                            /*
                             * All reads above are local Room SELECTs. No write or sync is triggered.
                             */
                            /* old single-batch report intentionally replaced by the candidate report */
                            /*
                            val parentByLocalId = dao.getInventoryItemByIdAndBranch(batch.inventoryItemId, batch.branchId)
                            val parentByStableId = batch.inventoryItemGlobalId.trim()
                                .takeIf { it.isNotEmpty() }
                                ?.let { dao.getInventoryItemByGlobalIdAndBranch(it, batch.branchId) }

                            buildString {
                                appendLine("status: COMPLETE")
                                appendLine("lookup: ${if (batch.globalId == TARGET_BATCH_GLOBAL_ID) "exact_batch_globalId" else "branch_and_batchNumber_fallback"}")
                                appendLine("batch.globalId: ${batch.globalId}")
                                appendLine("batch.batchNumber: ${batch.batchNumber}")
                                appendLine("batch.branchId: ${batch.branchId}")
                                appendLine("batch.localId: ${batch.id}")
                                appendLine("batch.inventoryItemId: ${batch.inventoryItemId}")
                                appendLine("batch.inventoryItemGlobalId: ${batch.inventoryItemGlobalId}")
                                appendLine("batch.status: ${batch.status}")
                                appendLine()
                                appendLine("parent_by_local_id:")
                                if (parentByLocalId == null) appendLine("  NOT_FOUND") else {
                                    appendLine("  id: ${parentByLocalId.id}")
                                    appendLine("  globalId: ${parentByLocalId.globalId}")
                                    appendLine("  name: ${parentByLocalId.name}")
                                    appendLine("  brand: ${parentByLocalId.brand}")
                                    appendLine("  canonicalProductId: ${parentByLocalId.canonicalProductId}")
                                    appendLine("  branchId: ${parentByLocalId.branchId}")
                                }
                                appendLine()
                                appendLine("parent_by_batch_inventoryItemGlobalId:")
                                if (parentByStableId == null) {
                                    appendLine(if (batch.inventoryItemGlobalId.isBlank()) "  NOT_AVAILABLE_BLANK_BATCH_GLOBAL_ID" else "  NOT_FOUND")
                                } else {
                                    appendLine("  id: ${parentByStableId.id}")
                                    appendLine("  globalId: ${parentByStableId.globalId}")
                                    appendLine("  name: ${parentByStableId.name}")
                                    appendLine("  brand: ${parentByStableId.brand}")
                                    appendLine("  canonicalProductId: ${parentByStableId.canonicalProductId}")
                                    appendLine("  branchId: ${parentByStableId.branchId}")
                                }
                                appendLine()
                                appendLine("identity_checks:")
                                appendLine("  batch_and_local_parent_branch_match: ${parentByLocalId?.branchId == batch.branchId}")
                                appendLine("  batch_global_parent_matches_local_parent: ${parentByLocalId != null && batch.inventoryItemGlobalId.isNotBlank() && batch.inventoryItemGlobalId == parentByLocalId.globalId}")
                                appendLine("  stable_global_id_lookup_matches_local_parent: ${parentByStableId != null && parentByLocalId?.globalId == parentByStableId.globalId}")
                            }
                            */
                        }.getOrElse { error ->
                            "status: ERROR\nmessage: ${error.message ?: error::class.java.simpleName}"
                        }
                    }
                    isRunning = false
                }
            },
            enabled = !isRunning,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (isRunning) CircularProgressIndicator() else Text("Run read-only diagnostic")
        }
        OutlinedButton(
            onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Inventory identity diagnostic", report))
                Toast.makeText(context, "Diagnostic copied", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Copy diagnostic report") }
        Text(report, style = MaterialTheme.typography.bodySmall)
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back to inventory") }
    }
}
