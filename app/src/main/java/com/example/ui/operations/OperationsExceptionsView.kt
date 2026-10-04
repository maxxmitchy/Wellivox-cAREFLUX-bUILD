package com.example.ui.operations

import java.util.Locale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.OperationTask
import com.example.ui.components.operations.OperationalExceptionCard
import com.example.ui.components.operations.OperationalExceptionData
import com.example.ui.components.operations.OperationalExceptionType
import com.example.ui.components.operations.OperationTaskState
import com.example.ui.components.operations.resolveEffectiveState
import com.example.ui.components.operations.requiresApproval
import com.example.ui.components.operations.requiresVerification
import com.example.ui.theme.AppThemeManager
import com.example.ui.theme.CarefluxTheme

/**
 * First-class Exceptions Surface answering:
 * 1. "What happened?"
 * 2. "What should I do?"
 *
 * Driven by real operational state: cold-chain breaches, overdue tasks,
 * pending approvals, unassigned critical items, and expiry flags.
 */
@Composable
fun OperationsExceptionsView(
    tasks: List<OperationTask>,
    lastColdChainTemp: Float?,
    lastColdChainUnit: String?,
    isBranchAssigned: Boolean,
    onOpenColdChainDialog: () -> Unit,
    onClaimTask: (OperationTask) -> Unit,
    onVerifyComplianceTask: (OperationTask) -> Unit,
    onApproveTask: (OperationTask) -> Unit,
    modifier: Modifier = Modifier
) {
    val now = remember { System.currentTimeMillis() }
    val openTasks = remember(tasks) { tasks.filter { !it.isCompleted } }
    var selectedSeverity by remember { mutableStateOf("ALL") }

    // Build real exceptions from current operational state
    // The exception list contains both open-task signals and completed-task approval
    // signals, so its cache must be keyed by the authoritative task list itself.
    // Keying only on openTasks can leave a stale approval card when completion,
    // verification, or approval metadata changes while isCompleted stays unchanged.
    val exceptionItems = remember(tasks, lastColdChainTemp, lastColdChainUnit, now) {
        val list = mutableListOf<Pair<OperationalExceptionData, () -> Unit>>()

        // 1. Cold-Chain excursion check
        val unitName = lastColdChainUnit?.takeIf { it.isNotBlank() } ?: "Cold Storage Unit"
        if (lastColdChainTemp != null) {
            if (lastColdChainTemp > 8.0f) {
                list.add(
                    OperationalExceptionData(
                        type = OperationalExceptionType.COLD_CHAIN_EXCURSION,
                        whatHappened = "$unitName logged at ${String.format(Locale.getDefault(), "%.1f°C", lastColdChainTemp)}, exceeding the 8.0°C maximum safe storage threshold.",
                        whatShouldIDo = "Inspect cooling unit door seal, verify power mains, and re-calibrate temperature log.",
                        affectedItem = unitName,
                        severity = "CRITICAL",
                        primaryActionLabel = "Log Calibrated Temp"
                    ) to onOpenColdChainDialog
                )
            } else if (lastColdChainTemp < 2.0f) {
                list.add(
                    OperationalExceptionData(
                        type = OperationalExceptionType.COLD_CHAIN_EXCURSION,
                        whatHappened = "$unitName logged at ${String.format(Locale.getDefault(), "%.1f°C", lastColdChainTemp)}, presenting a freezing risk for biologicals/vaccines.",
                        whatShouldIDo = "Check thermostat controls to prevent product freezing and potency loss.",
                        affectedItem = unitName,
                        severity = "CRITICAL",
                        primaryActionLabel = "Log Calibrated Temp"
                    ) to onOpenColdChainDialog
                )
            }
        }

        // 2. Overdue tasks
        val overdue = openTasks.filter { it.dueTimestamp != null && it.dueTimestamp < now }
        overdue.forEach { task ->
            list.add(
                OperationalExceptionData(
                    type = OperationalExceptionType.OVERDUE_TASK,
                    whatHappened = "Task '${task.title}' has exceeded its operational SLA deadline.",
                    whatShouldIDo = if (task.requiresVerification) "Conduct and submit compliance verification notes." else "Execute task and close out assignment.",
                    affectedItem = task.title,
                    severity = if (task.urgency.equals("CRITICAL", ignoreCase = true)) "CRITICAL" else "HIGH",
                    primaryActionLabel = if (task.requiresVerification) "Verify Task" else "Claim / Complete"
                ) to {
                    if (task.requiresVerification) onVerifyComplianceTask(task) else onClaimTask(task)
                }
            )
        }

        // 3. Unassigned Critical tasks
        val unassignedCritical = openTasks.filter {
            (it.urgency.equals("CRITICAL", ignoreCase = true) || it.urgency.equals("HIGH", ignoreCase = true)) &&
                (it.assignedToName.isNullOrBlank() || it.assignedToName == "All Staff" || it.assignedToUid.isNullOrEmpty())
        }
        unassignedCritical.forEach { task ->
            list.add(
                OperationalExceptionData(
                    type = OperationalExceptionType.UNASSIGNED_TASK,
                    whatHappened = "High-priority task '${task.title}' is currently unassigned to any shift pharmacist.",
                    whatShouldIDo = "Claim this task or delegate to active staff immediately to prevent SLA breach.",
                    affectedItem = task.title,
                    severity = "HIGH",
                    primaryActionLabel = "Claim Task"
                ) to { onClaimTask(task) }
            )
        }

        // 4. Pending supervisor approvals
        // Approval is actionable only after the authoritative lifecycle reaches
        // COMPLETED_PENDING_APPROVAL. Policy (`requiresApproval`) alone must never
        // put an incomplete task into the supervisor approval queue.
        val pendingApproval = tasks.filter { it.resolveEffectiveState(now) == OperationTaskState.COMPLETED_PENDING_APPROVAL }
        pendingApproval.forEach { task ->
            list.add(
                OperationalExceptionData(
                    type = OperationalExceptionType.APPROVAL_REQUIRED,
                    whatHappened = "Task '${task.title}' completed by staff and requires supervisor compliance sign-off.",
                    whatShouldIDo = "Review operational notes and sign off to archive verification audit.",
                    affectedItem = task.title,
                    severity = "MEDIUM",
                    primaryActionLabel = "Supervisor Sign-Off"
                ) to { onApproveTask(task) }
            )
        }

        // 5. Expiry audit tasks
        val expiryTasks = openTasks.filter { it.taskType == "EXPIRY_AUDIT" || it.title.contains("Expiry", ignoreCase = true) }
        expiryTasks.forEach { task ->
            list.add(
                OperationalExceptionData(
                    type = OperationalExceptionType.EXPIRING_STOCK,
                    whatHappened = "Near-expiry shelf audit pending: '${task.title}'.",
                    whatShouldIDo = "Perform physical batch inspection, count stock, and apply FEFO protocols.",
                    affectedItem = task.title,
                    severity = if (task.urgency.equals("CRITICAL", true)) "CRITICAL" else "MEDIUM",
                    primaryActionLabel = "Execute Audit"
                ) to { onVerifyComplianceTask(task) }
            )
        }

        // 6. Low-stock verification tasks
        val lowStockTasks = openTasks.filter { it.taskType == "LOW_STOCK_VERIFICATION" || it.title.contains("Low Stock", ignoreCase = true) }
        lowStockTasks.forEach { task ->
            list.add(
                OperationalExceptionData(
                    type = OperationalExceptionType.LOW_STOCK,
                    whatHappened = "Low-stock verification is pending: '${task.title}'.",
                    whatShouldIDo = "Confirm physical quantity against the authoritative stock balance and reconcile any variance.",
                    affectedItem = task.title,
                    severity = if (task.urgency.equals("CRITICAL", true)) "CRITICAL" else "HIGH",
                    primaryActionLabel = "Verify Stock"
                ) to { onVerifyComplianceTask(task) }
            )
        }

        // 7. Inventory reconciliation / cycle-count tasks
        val reconciliationTasks = openTasks.filter {
            it.taskType == "CYCLE_COUNT" ||
                it.taskType == "INVENTORY_RECONCILE" ||
                it.title.contains("Cycle Count", ignoreCase = true) ||
                it.title.contains("Reconciliation", ignoreCase = true)
        }
        reconciliationTasks.forEach { task ->
            list.add(
                OperationalExceptionData(
                    type = OperationalExceptionType.RECONCILIATION_GAP,
                    whatHappened = "Physical inventory reconciliation is pending: '${task.title}'.",
                    whatShouldIDo = "Perform the physical count, review the variance, and submit the authoritative reconciliation.",
                    affectedItem = task.title,
                    severity = if (task.urgency.equals("CRITICAL", true)) "CRITICAL" else "HIGH",
                    primaryActionLabel = "Reconcile Stock"
                ) to { onVerifyComplianceTask(task) }
            )
        }

        list.distinctBy { "\${it.first.type}:\${it.first.affectedItem}:\${it.first.whatHappened}" }
    }

    val visibleExceptions = remember(exceptionItems, selectedSeverity) {
        if (selectedSeverity == "ALL") exceptionItems
        else exceptionItems.filter { it.first.severity.equals(selectedSeverity, ignoreCase = true) }
    }

    val criticalCount = exceptionItems.count { it.first.severity.equals("CRITICAL", ignoreCase = true) }
    val highCount = exceptionItems.count { it.first.severity.equals("HIGH", ignoreCase = true) }
    val mediumCount = exceptionItems.count { it.first.severity.equals("MEDIUM", ignoreCase = true) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("operations_exceptions_view"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("exceptions_header_card")
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = if (exceptionItems.isNotEmpty()) CarefluxTheme.colors.error else CarefluxTheme.colors.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Operational Exceptions (${visibleExceptions.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = CarefluxTheme.colors.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Action-first exception queue for SLA breaches, safety excursions, unassigned work, and pending approvals.",
                        fontSize = 11.sp,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "ALL" to "All \${exceptionItems.size}",
                            "CRITICAL" to "Critical \${criticalCount}",
                            "HIGH" to "High \${highCount}",
                            "MEDIUM" to "Medium \${mediumCount}"
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = selectedSeverity == key,
                                onClick = { selectedSeverity = key },
                                label = { Text(label, fontSize = 10.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = if (key == "CRITICAL") CarefluxTheme.colors.error else CarefluxTheme.colors.primary,
                                    selectedLabelColor = Color.White
                                ),
                                modifier = Modifier.testTag("exceptions_severity_\${key}")
                            )
                        }
                    }
                }
            }
        }

        if (!isBranchAssigned) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.3f)),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).testTag("exceptions_empty_state")
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = CarefluxTheme.colors.error,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = "Branch Identity Unavailable",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            text = "Select an active branch to monitor operational exceptions and temperature telemetry.",
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        } else if (visibleExceptions.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.3f)),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).testTag("exceptions_empty_state")
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = AppThemeManager.okGreen,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = "Zero Active Exceptions",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            text = "No cold-chain excursions, overdue SLA tasks, or pending supervisor authorizations detected across this branch.",
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(visibleExceptions.size) { index ->
                val (exception, action) = visibleExceptions[index]
                OperationalExceptionCard(
                    exception = exception,
                    onPrimaryAction = action,
                    testTag = "exception_card_$index"
                )
            }
        }
    }
}
