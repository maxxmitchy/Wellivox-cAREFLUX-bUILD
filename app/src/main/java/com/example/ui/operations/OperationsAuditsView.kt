package com.example.ui.operations

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.InventoryBatch
import com.example.data.InventoryItem
import com.example.data.OperationTask
import com.example.ui.PharmacyViewModel
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.components.operations.CarefluxTaskCard
import com.example.ui.components.operations.requiresVerification
import com.example.ui.theme.AppThemeManager
import com.example.ui.theme.CarefluxTheme
import com.example.ui.theme.TealPrimary
import java.util.Locale

/**
 * Dedicated Audits Surface:
 * Focuses on physical stock cycle-counting, cold-chain checks,
 * and compliance verification sign-offs.
 */
@Composable
fun OperationsAuditsView(
    tasks: List<OperationTask>,
    inventoryItems: List<InventoryItem> = emptyList(),
    inventoryBatches: List<InventoryBatch> = emptyList(),
    customers: List<com.example.data.Customer> = emptyList(),
    onNavigateToPatient: ((com.example.data.Customer) -> Unit)? = null,
    currentUserId: String?,
    isManager: Boolean,
    lastColdChainTemp: Float?,
    lastColdChainUnit: String?,
    lastColdChainTimeMs: Long?,
    reconciledRatio: Float,
    unreconciledCount: Int,
    totalInventoryCount: Int,
    viewModel: PharmacyViewModel,
    isBranchAssigned: Boolean = true,
    onOpenColdChainDialog: () -> Unit,
    onVerifyComplianceTask: (OperationTask) -> Unit,
    onApproveTask: (OperationTask) -> Unit,
    onRejectTask: ((OperationTask) -> Unit)? = null,
    onReassignTask: ((OperationTask) -> Unit)? = null,
    onEscalateTask: ((OperationTask) -> Unit)? = null,
    onDeleteTask: (OperationTask) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val verificationTasks = remember(tasks) {
        tasks.filter { !it.isCompleted && (it.requiresVerification || it.taskType == "EXPIRY_AUDIT" || it.taskType == "INVENTORY_RECONCILE") }
    }

    val isColdChainSafe = lastColdChainTemp != null && lastColdChainTemp in 2.0f..8.0f
    val isColdChainExcursion = lastColdChainTemp != null && (lastColdChainTemp > 8.0f || lastColdChainTemp < 2.0f)
    val isTargetMet = totalInventoryCount > 0 && reconciledRatio >= 0.80f
    val progressColor = when {
        totalInventoryCount == 0 -> CarefluxTheme.colors.onSurfaceVariant
        isTargetMet -> AppThemeManager.okGreen
        else -> Color(0xFFF59E0B)
    }

    val ratioPct = (reconciledRatio * 100).toInt()
    val ratioFormatted = if (totalInventoryCount == 0) {
        "N/A"
    } else if (reconciledRatio > 0f && (reconciledRatio * 100f) < 1.0f) {
        String.format(Locale.US, "%.1f%%", reconciledRatio * 100f)
    } else {
        "$ratioPct%"
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isTwoColumn = maxWidth >= 600.dp
        val auditRows = remember(verificationTasks, isTwoColumn) {
            if (isTwoColumn) verificationTasks.chunked(2) else verificationTasks.map { listOf(it) }
        }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("operations_audits_view"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        // --- 1. Rolling 14-Day Cycle Count Dashboard ---
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("audits_cycle_count_card")
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(progressColor.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isTargetMet) Icons.Default.CheckCircle else Icons.Default.Assessment,
                                    contentDescription = null,
                                    tint = progressColor,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "Rolling 14-Day Cycle Count",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = when {
                                        totalInventoryCount == 0 -> "No inventory cataloged"
                                        isTargetMet -> "Target Met (≥80% Reconciled)"
                                        else -> "Action Needed (<80% Target)"
                                    },
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = progressColor
                                )
                            }
                        }

                        Surface(
                            color = progressColor.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = if (totalInventoryCount == 0) "0 Items" else "$ratioFormatted / 80%",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = progressColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    LinearProgressIndicator(
                        progress = { if (totalInventoryCount == 0) 0f else reconciledRatio.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = progressColor,
                        trackColor = progressColor.copy(alpha = 0.2f)
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val verifiedCount = (totalInventoryCount - unreconciledCount).coerceAtLeast(0)
                        Text(
                            text = if (totalInventoryCount == 0) "No cataloged inventory in this branch" else "$verifiedCount of $totalInventoryCount items count-verified in last 14 days",
                            fontSize = 10.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 16.dp)
                        )

                        if (unreconciledCount > 0 && isBranchAssigned) {
                            CarefluxButton(
                                text = "Generate Audit Tasks",
                                onClick = {
                                    viewModel.dispatchAutomatedVerificationTasks {
                                        Toast.makeText(context, "Cycle count audit tasks dispatched!", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                icon = Icons.Default.Checklist,
                                modifier = Modifier.testTag("btn_generate_audit_tasks")
                            )
                        }
                    }
                }
            }
        }

        // --- 2. Cold-Chain Refrigerator Audit Node ---
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("audits_cold_chain_card")
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AcUnit,
                                contentDescription = null,
                                tint = TealPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    text = "Cold-Chain Quality Assurance",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Refrigerated biologicals & vaccines target: 2.0°C – 8.0°C",
                                    fontSize = 10.sp,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                            }
                        }

                        val badgeBg = when {
                            isColdChainSafe -> AppThemeManager.okGreen.copy(alpha = 0.15f)
                            isColdChainExcursion -> CarefluxTheme.colors.error.copy(alpha = 0.15f)
                            else -> CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.5f)
                        }
                        val badgeColor = when {
                            isColdChainSafe -> AppThemeManager.okGreen
                            isColdChainExcursion -> CarefluxTheme.colors.error
                            else -> CarefluxTheme.colors.onSurfaceVariant
                        }

                        Surface(
                            color = badgeBg,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = if (lastColdChainTemp != null) String.format(Locale.getDefault(), "%.1f°C", lastColdChainTemp) else "--.-°C",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = badgeColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = lastColdChainUnit?.takeIf { it.isNotBlank() }?.let { "Unit: $it" } ?: if (lastColdChainTemp != null) "Cold Storage Unit" else "No reading recorded",
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )

                        CarefluxSecondaryButton(
                            text = "1-Tap Temp Log",
                            onClick = onOpenColdChainDialog,
                            icon = Icons.Default.Thermostat,
                            modifier = Modifier.testTag("btn_log_temp_audits")
                        )
                    }
                }
            }
        }

        // --- 3. Compliance Verification Queue ---
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "COMPLIANCE VERIFICATION QUEUE (${verificationTasks.size})",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = CarefluxTheme.colors.primary,
                    letterSpacing = 1.sp
                )
            }
        }

        if (verificationTasks.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.3f)),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("audits_empty_verification")
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = AppThemeManager.okGreen,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "Zero Unverified Audits",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            text = "All physical stock counts, expiry FEFO checks, and compliance verification tasks have been documented and resolved.",
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(
                items = auditRows,
                key = { row -> row.joinToString("_") { it.id.toString() } }
            ) { rowTasks ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(13.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    rowTasks.forEach { task ->
                        val linkedInventoryItem = remember(task.inventoryItemGlobalId, task.inventoryItemId, task.branchId, inventoryItems) {
                            val branchItems = inventoryItems.filter { it.branchId == task.branchId }
                            val stableId = task.inventoryItemGlobalId?.trim().orEmpty()
                            if (stableId.isNotBlank()) {
                                branchItems.singleOrNull { it.globalId == stableId }
                            } else {
                                task.inventoryItemId?.takeIf { it > 0 }?.let { localId ->
                                    branchItems.singleOrNull { it.id == localId }
                                }
                            }
                        }
                        val activeBatchCount = remember(linkedInventoryItem?.id, linkedInventoryItem?.globalId, task.branchId, inventoryBatches) {
                            if (linkedInventoryItem == null) 0 else inventoryBatches.count { batch ->
                                batch.branchId == task.branchId &&
                                    batch.status == com.example.data.BatchStatus.ACTIVE &&
                                    (
                                        (linkedInventoryItem.globalId.isNotBlank() && batch.inventoryItemGlobalId == linkedInventoryItem.globalId) ||
                                            batch.inventoryItemId == linkedInventoryItem.id
                                    )
                            }
                        }
                        val linkedPatient = remember(task.patientGlobalId, task.branchId, customers) {
                            customers.filter { !task.patientGlobalId.isNullOrBlank() && it.globalId == task.patientGlobalId }.singleOrNull()
                        }
                        CarefluxTaskCard(
                            task = task,
                            inventoryItem = linkedInventoryItem,
                            activeBatchCount = activeBatchCount,
                            patient = linkedPatient,
                            onPatientClick = onNavigateToPatient,
                            modifier = Modifier.weight(1f),
                            currentUserId = currentUserId,
                            isUserSupervisor = isManager,
                            isBranchAssigned = isBranchAssigned,
                            onVerifyComplianceClick = onVerifyComplianceTask,
                            onApproveClick = onApproveTask,
                            onRejectClick = onRejectTask,
                            onReassignClick = onReassignTask,
                            onEscalateClick = onEscalateTask,
                            onDeleteClick = if (isManager) onDeleteTask else null,
                            testTag = "audit_task_card_${task.id}"
                        )
                    }
                    if (isTwoColumn && rowTasks.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        // OperationsWorkspace already provides a bounded content surface above
        // the app's bottom navigation. A large artificial spacer here creates a
        // visible dead zone after the final audit card.
        item {
            Spacer(modifier = Modifier.height(24.dp))
        }

    }
    }
}
