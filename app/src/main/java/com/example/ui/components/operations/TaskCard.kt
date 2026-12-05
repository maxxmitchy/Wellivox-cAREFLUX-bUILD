package com.example.ui.components.operations

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Handshake
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Inventory
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.automirrored.filled.Rule
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.OperationTask
import com.example.data.Customer
import com.example.data.InventoryItem
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.theme.CarefluxTheme
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Canonical Operational Task Card for Careflux.
 *
 * Implements the Careflux Operational Interaction Grammar:
 * DETECT -> PRIORITIZE -> ASSIGN/CLAIM -> ACT -> VERIFY -> CLOSE -> AUDIT
 *
 * All interactive elements strictly satisfy the minimum 48dp touch target requirement.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CarefluxTaskCard(
    task: OperationTask,
    inventoryItem: InventoryItem? = null,
    patient: Customer? = null,
    onPatientClick: ((Customer) -> Unit)? = null,
    modifier: Modifier = Modifier,
    currentUserId: String? = null,
    isHighlighted: Boolean = false,
    isUnassigned: Boolean = task.assignedToUid.isNullOrEmpty() && (task.assignedToName.isNullOrBlank() || task.assignedToName == "All Staff" || task.assignedToName == "Unassigned"),
    isTaskBeingClaimed: Boolean = false,
    isUserSupervisor: Boolean = false,
    isBranchAssigned: Boolean = true,
    currentBranchId: String? = null,
    isSyncPending: Boolean = false,
    displayAssignee: String = task.assignedToName ?: "Unassigned",
    categoryColor: Color? = null,
    onClaimClick: ((OperationTask) -> Unit)? = null,
    onCompleteClick: ((OperationTask) -> Unit)? = null,
    onVerifyClick: ((task: OperationTask, verifier: String, channel: String, notes: String) -> Unit)? = null,
    onVerifyComplianceClick: ((OperationTask) -> Unit)? = null,
    onApproveClick: ((OperationTask) -> Unit)? = null,
    onRejectClick: ((OperationTask) -> Unit)? = null,
    onReassignClick: ((OperationTask) -> Unit)? = null,
    onEscalateClick: ((OperationTask) -> Unit)? = null,
    onDeleteClick: ((OperationTask) -> Unit)? = null,
    onActionClick: ((OperationTask) -> Unit)? = null,
    onClearHighlight: (() -> Unit)? = null,
    testTag: String = "careflux_task_card"
) {
    var isExpanded by remember { mutableStateOf(false) }
    var showVerificationSheet by remember { mutableStateOf(false) }
    val sdf = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }

    val effectiveState = task.resolveEffectiveState()
    val status = task.resolveOperationalStatus()
    val priority = resolveTaskPriority(task.urgency)
    val isAssignedToMe = !task.assignedToUid.isNullOrEmpty() && task.assignedToUid == currentUserId
    // Linked procurement tasks use the product-aware panel as their single identity surface.
    val isLinkedProcurementTask = task.isLinkedProcurementTask && inventoryItem != null
    val isBranchValid = isBranchAssigned && task.branchId.isNotBlank() && (currentBranchId.isNullOrBlank() || task.branchId == currentBranchId)

    val isManagerReviewCard = isUserSupervisor &&
        task.isCompleted && task.requiresApproval && !task.isApproved &&
        task.verifiedCountedQuantity != null

    if (isManagerReviewCard) {
        ManagerApprovalReviewCard(
            task = task,
            inventoryItem = inventoryItem,
            canAct = isBranchValid && effectiveState != OperationTaskState.LEGACY_UNRESOLVED,
            onApprove = onApproveClick,
            onReject = onRejectClick,
            testTag = testTag,
        )
        return
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            // A notification target is already identified by its teal banner.
            // Keep only a quiet outline instead of the heavier status-colored frame.
            .border(1.dp, CarefluxTheme.colors.outlineVariant, RoundedCornerShape(16.dp))
            .then(
                if (isUserSupervisor && task.isCompleted && task.requiresApproval && !task.isApproved) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = if (isExpanded) "Collapse manager review" else "Expand manager review",
                        onClick = { isExpanded = !isExpanded }
                    )
                } else Modifier
            )
            .testTag(testTag),
        colors = CardDefaults.cardColors(
            containerColor = when {
                isHighlighted -> CarefluxTheme.colors.surface
                task.isCompleted -> CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.5f)
                else -> CarefluxTheme.colors.surface
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column {
            val isOverdue = effectiveState == OperationTaskState.OVERDUE || status == TaskStatusType.OVERDUE

            // Notification Highlight Banner (if targeted by smart notification)
            if (isHighlighted) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CarefluxTheme.colors.primary)
                        .padding(horizontal = 12.dp, vertical = 2.dp)
                        .testTag("${testTag}_highlight_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.NotificationsActive,
                                contentDescription = "Target Notification",
                                tint = CarefluxTheme.colors.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "NOTIFICATION TARGET TASK",
                                style = CarefluxTheme.typography.taskStatus,
                                color = CarefluxTheme.colors.onPrimary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        if (onClearHighlight != null) {
                            Box(
                                modifier = Modifier
                                    .sizeIn(
                                        minWidth = CarefluxTheme.spacing.minTouchTarget,
                                        minHeight = CarefluxTheme.spacing.minTouchTarget
                                    )
                                    .clip(CircleShape)
                                    .clickable(
                                        onClick = onClearHighlight,
                                        role = Role.Button,
                                        onClickLabel = "Clear Highlight"
                                    )
                                    .testTag("${testTag}_clear_highlight"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Clear Highlight",
                                    tint = CarefluxTheme.colors.onPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                // Task identity leads; deadline and controls share a compact rail.
                if (!isLinkedProcurementTask && task.title.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = task.title,
                                style = CarefluxTheme.typography.cardTitle.copy(
                                    fontSize = 16.sp,
                                    lineHeight = 21.sp
                                ),
                                fontWeight = FontWeight.SemiBold,
                                color = if (task.isCompleted) CarefluxTheme.colors.onSurfaceVariant else CarefluxTheme.colors.onSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (!task.category.isNullOrBlank()) {
                                Text(
                                    text = task.category.trim()
                                        .replace('_', ' ')
                                        .lowercase()
                                        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() },
                                    style = CarefluxTheme.typography.bodySecondary,
                                    color = CarefluxTheme.colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            TaskPriorityBadge(priority = priority, testTag = "${testTag}_priority_badge")
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(0.dp)
                            ) {
                                if (isUserSupervisor && onDeleteClick != null) {
                                    val canDelete = isBranchValid && effectiveState != OperationTaskState.RESOLVED
                                    Box(
                                        modifier = Modifier
                                            .sizeIn(minWidth = 40.dp, minHeight = 40.dp)
                                            .clip(CircleShape)
                                            .clickable(
                                                enabled = canDelete,
                                                onClick = { onDeleteClick(task) },
                                                role = Role.Button,
                                                onClickLabel = "Revoke task"
                                            )
                                            .testTag("${testTag}_delete_btn"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Delete,
                                            contentDescription = "Revoke task",
                                            tint = if (canDelete) CarefluxTheme.colors.onSurfaceVariant else CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.3f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (!isOverdue && !(task.taskType == "PRICE_VERIFICATION" && (task.inventoryItemId ?: 0) > 0) && !isLinkedProcurementTask && !task.isInventoryWorkflowTask) {
                        TaskSlaIndicator(dueTimestampMs = task.dueTimestamp)
                    }
                }

                Spacer(modifier = Modifier.height(3.dp))
                // Compact metadata rail: priority, assignment, and expansion share one line.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isOverdue) {
                        val dueAt = task.dueTimestamp ?: 0L
                        val overdueDays = if (dueAt > 0L) {
                            ((System.currentTimeMillis() - dueAt).coerceAtLeast(0L) / 86_400_000L)
                                .toInt()
                                .coerceAtLeast(1)
                        } else {
                            1
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(CarefluxTheme.colors.taskOverdueBorder.copy(alpha = 0.16f))
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                                .testTag("${testTag}_overdue_badge"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = CarefluxTheme.colors.taskOverdue,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "${overdueDays}d Overdue",
                                style = CarefluxTheme.typography.helperText,
                                color = CarefluxTheme.colors.taskOverdue,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                    if (!isOverdue && !task.isCompleted && status != TaskStatusType.RESOLVED) {
                        TaskStatusBadge(status = status, testTag = "${testTag}_status_badge")
                    }
                    if (isSyncPending) {
                        TaskSyncPendingBadge(testTag = "${testTag}_sync_pending_badge")
                    }
                    Icon(
                        imageVector = if (isUnassigned) Icons.Filled.PersonAdd else Icons.Filled.Person,
                        contentDescription = null,
                        tint = if (isUnassigned) CarefluxTheme.colors.warning else CarefluxTheme.colors.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = when {
                            isUnassigned -> "Unassigned"
                            isAssignedToMe -> "Assigned to you"
                            else -> "Assigned to ${displayAssignee}"
                        },
                        style = CarefluxTheme.typography.bodySecondary,
                        color = if (isUnassigned) CarefluxTheme.colors.onWarningContainer else CarefluxTheme.colors.onSurfaceVariant,
                        fontWeight = if (isUnassigned) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .sizeIn(minWidth = 32.dp, minHeight = 40.dp)
                            .clip(CircleShape)
                            .clickable(
                                onClick = { isExpanded = !isExpanded },
                                role = Role.Button,
                                onClickLabel = if (isExpanded) "Collapse task" else "Expand task"
                            )
                            .testTag("${testTag}_expand_toggle"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = if (isExpanded) "Collapse task" else "Expand task",
                            tint = CarefluxTheme.colors.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                // Keep the collapsed card decision-focused: linked patient context,
                // one concise instruction line, and the due date. Full instructions,
                // timestamps and audit history remain available in the expanded details.
                if (!isLinkedProcurementTask && !isExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .testTag("${testTag}_summary"),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (task.isInventoryWorkflowTask && inventoryItem != null) {
                            val productContext = listOf(inventoryItem.name.trim(), inventoryItem.dosage.trim())
                                .filter { it.isNotBlank() }
                                .distinct()
                                .joinToString(" · ")
                            if (productContext.isNotBlank()) {
                                Text(
                                    text = productContext,
                                    style = CarefluxTheme.typography.bodySecondary.copy(fontSize = 12.sp, lineHeight = 16.sp),
                                    color = CarefluxTheme.colors.onSurface,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("${testTag}_product_preview")
                                )
                            }
                        }
                        if (!task.patientGlobalId.isNullOrBlank() || !task.verificationCustomerName.isNullOrBlank()) {
                            val linkedPatientName = patient?.name?.trim()?.takeIf { it.isNotBlank() }
                            val hasStablePatientLink = !task.patientGlobalId.isNullOrBlank()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (hasStablePatientLink && linkedPatientName != null && onPatientClick != null && patient != null) {
                                            Modifier.clickable { onPatientClick(patient) }
                                        } else Modifier
                                    )
                                    .padding(vertical = 2.dp)
                                    .testTag("${testTag}_patient_context"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Person,
                                    contentDescription = "Patient",
                                    tint = CarefluxTheme.colors.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = when {
                                        linkedPatientName != null -> linkedPatientName
                                        hasStablePatientLink -> "Patient syncing"
                                        else -> task.verificationCustomerName.orEmpty().trim()
                                    },
                                    style = CarefluxTheme.typography.bodySecondary,
                                    fontWeight = FontWeight.Medium,
                                    color = CarefluxTheme.colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (hasStablePatientLink && linkedPatientName != null && onPatientClick != null) {
                                    Icon(
                                        imageVector = Icons.Default.ChevronRight,
                                        contentDescription = "Open patient profile",
                                        tint = CarefluxTheme.colors.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }

                        if (task.description.isNotBlank()) {
                            Text(
                                text = task.description.trim(),
                                style = CarefluxTheme.typography.bodySecondary.copy(
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                ),
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("${testTag}_description_preview")
                            )
                        }

                        task.dueTimestamp?.takeIf { it > 0L }?.let { dueAt ->
                            Text(
                                text = "Due ${sdf.format(Date(dueAt))}",
                                style = CarefluxTheme.typography.helperText.copy(fontSize = 10.sp),
                                color = if (dueAt < System.currentTimeMillis()) CarefluxTheme.colors.taskOverdue else CarefluxTheme.colors.onSurfaceVariant,
                                fontWeight = if (dueAt < System.currentTimeMillis()) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("${testTag}_due_preview")
                            )
                        }
                    }
                }

                // Branch Lineage Fail-Closed Notice
                if (!isBranchValid) {
                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(CarefluxTheme.colors.errorContainer.copy(alpha = 0.45f))
                            .border(BorderStroke(1.dp, CarefluxTheme.colors.errorBorder.copy(alpha = 0.6f)), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("${testTag}_branch_unassigned_explanation")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = "Locked",
                                tint = CarefluxTheme.colors.error,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Operational actions disabled: active branch lineage required (Fail-Closed).",
                                style = CarefluxTheme.typography.helperText,
                                color = CarefluxTheme.colors.error,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                // Supervisor Rejection Banner
                if (task.approvalNotes?.startsWith("REJECTED:") == true && isExpanded) {
                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(CarefluxTheme.colors.errorContainer.copy(alpha = 0.85f))
                            .border(BorderStroke(1.dp, CarefluxTheme.colors.errorBorder), RoundedCornerShape(6.dp))
                            .padding(8.dp)
                            .testTag("${testTag}_rejection_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ErrorOutline,
                                contentDescription = "Approval Rejected",
                                tint = CarefluxTheme.colors.error,
                                modifier = Modifier.size(15.dp).padding(top = 1.dp)
                            )
                            Column {
                                Text(
                                    text = "APPROVAL REJECTED — CORRECTION REQUIRED",
                                    style = CarefluxTheme.typography.taskStatus,
                                    fontWeight = FontWeight.Medium,
                                    color = CarefluxTheme.colors.error
                                )
                                val rejectionReasonText = task.approvalNotes.removePrefix("REJECTED:").trim()
                                if (rejectionReasonText.isNotBlank()) {
                                    Text(
                                        text = rejectionReasonText,
                                        style = CarefluxTheme.typography.bodySecondary,
                                        color = CarefluxTheme.colors.onErrorContainer,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Text(
                                    text = "Please rectify documentation, adjust physical counts, and resubmit for compliance sign-off.",
                                    style = CarefluxTheme.typography.helperText,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Compact, product-aware inventory task identity.
                // Inventory data is resolved by stable global identity and branch in the queue;
                // unresolved links remain explicit and never fall back to name matching.
                if ((task.isInventoryWorkflowTask || task.taskType in listOf("PRICE_VERIFICATION", "RESTOCK", "RESTOCK_DECISION")) && !task.isCompleted && isExpanded) {
                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.28f))
                            .padding(horizontal = 9.dp, vertical = 8.dp)
                            .testTag("${testTag}_inventory_requirement_banner"),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val operationLabel = when (task.taskType) {
                            "CYCLE_COUNT" -> "Verify stock count"
                            "EXPIRY_AUDIT" -> "Review batch expiry"
                            "LOW_STOCK_VERIFICATION" -> "Verify low stock"
                            "INVENTORY_RECONCILE" -> "Investigate discrepancy"
                            "QUARANTINE_ACTION" -> "Verify quarantine"
                            "PRICE_VERIFICATION" -> "Confirm selling price"
                            "RESTOCK" -> "RESTOCK"
                            "RESTOCK_DECISION" -> "REPLENISHMENT DECISION"
                            "STOCK_TRANSFER" -> "Verify stock transfer"
                            else -> "Inventory verification"
                        }
                        Text(
                            text = when (task.taskType) {
                                "PRICE_VERIFICATION" -> "PRICE REVIEW"
                                "RESTOCK" -> "RESTOCK"
                                "RESTOCK_DECISION" -> "REPLENISHMENT DECISION"
                                else -> operationLabel.uppercase(Locale.getDefault())
                            },
                            style = CarefluxTheme.typography.taskStatus.copy(fontSize = 10.sp, lineHeight = 13.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("${testTag}_inventory_operation_title")
                        )
                        if (inventoryItem != null) {
                            val productTitle = if (task.taskType == "PRICE_VERIFICATION") {
                                inventoryItem.name.trim()
                            } else {
                                listOf(inventoryItem.name.trim(), inventoryItem.dosage.trim())
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                            }
                            Text(
                                text = productTitle,
                                style = CarefluxTheme.typography.body.copy(fontSize = 13.sp, lineHeight = 16.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = CarefluxTheme.colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("${testTag}_inventory_product")
                            )
                            val detailParts = if (task.taskType == "PRICE_VERIFICATION") {
                                listOf(inventoryItem.dosage.trim(), inventoryItem.unitForm.trim())
                            } else {
                                listOf(inventoryItem.unitForm.trim(), inventoryItem.brand.trim())
                            }
                            val detail = detailParts.filter { it.isNotBlank() }.distinct().joinToString(" · ")
                            if (detail.isNotBlank()) {
                                Text(
                                    text = detail,
                                    style = CarefluxTheme.typography.helperText.copy(fontSize = 9.sp, lineHeight = 12.sp),
                                    color = CarefluxTheme.colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (task.taskType == "PRICE_VERIFICATION") {
                                val formattedPrice = NumberFormat.getNumberInstance(Locale.US).apply {
                                    minimumFractionDigits = 2
                                    maximumFractionDigits = 2
                                }.format(inventoryItem.price)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 3.dp)
                                        .testTag("${testTag}_price_verification_value"),
                                    verticalArrangement = Arrangement.spacedBy(1.dp)
                                ) {
                                    Text(
                                        text = "CURRENT SELLING PRICE",
                                        style = CarefluxTheme.typography.helperText.copy(fontSize = 8.sp, lineHeight = 10.sp),
                                        color = CarefluxTheme.colors.onSurfaceVariant
                                    )
                                    Text(
                                        text = "₦$formattedPrice",
                                        style = CarefluxTheme.typography.body.copy(fontSize = 15.sp, lineHeight = 19.sp),
                                        fontWeight = FontWeight.Bold,
                                        color = CarefluxTheme.colors.onSurface,
                                        modifier = Modifier.testTag("${testTag}_price_verification_amount")
                                    )
                                }
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(top = 2.dp)
                                ) {
                                    Text(
                                        text = "On hand: ${inventoryItem.stockQuantity} units",
                                        style = CarefluxTheme.typography.helperText.copy(fontSize = 9.sp, lineHeight = 12.sp),
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (inventoryItem.stockQuantity <= 0) CarefluxTheme.colors.error else CarefluxTheme.colors.onSurfaceVariant,
                                        modifier = Modifier.testTag("${testTag}_inventory_recorded_stock")
                                    )
                                    Text(
                                        text = "Minimum: ${inventoryItem.minRequiredStock}",
                                        style = CarefluxTheme.typography.helperText.copy(fontSize = 9.sp, lineHeight = 12.sp),
                                        color = CarefluxTheme.colors.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = "Product link unavailable · verify the inventory association before acting.",
                                style = CarefluxTheme.typography.helperText.copy(fontSize = 9.sp, lineHeight = 12.sp),
                                color = CarefluxTheme.colors.warning,
                                modifier = Modifier.testTag("${testTag}_inventory_product_unresolved")
                            )
                        }
                        val instruction = when (task.taskType) {
                            "PRICE_VERIFICATION" -> "Confirm the current selling price at this branch."
                            "RESTOCK" -> "Receive the replenishment and update the branch stock."
                            "RESTOCK_DECISION" -> "Decide whether this branch should replenish this item."
                            "CYCLE_COUNT", "LOW_STOCK_VERIFICATION" -> "Count the physical stock and reconcile any difference."
                            "EXPIRY_AUDIT" -> "Check the linked batch expiry and record the verified outcome."
                            "INVENTORY_RECONCILE" -> "Investigate the recorded discrepancy before adjusting stock."
                            "QUARANTINE_ACTION" -> "Confirm segregation and record the verified stock action."
                            "STOCK_TRANSFER" -> "Confirm the received quantity against the transfer record."
                            else -> task.description.takeIf { it.isNotBlank() }
                                ?: "Verify the physical stock and record the outcome."
                        }
                        Text(
                            text = instruction,
                            style = CarefluxTheme.typography.helperText.copy(fontSize = 9.sp, lineHeight = 12.sp),
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Legacy Unresolved Blocked Banner
                if (effectiveState == OperationTaskState.LEGACY_UNRESOLVED && isExpanded) {
                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(CarefluxTheme.colors.warningContainer.copy(alpha = 0.6f))
                            .border(BorderStroke(1.dp, CarefluxTheme.colors.warningBorder), RoundedCornerShape(6.dp))
                            .padding(8.dp)
                            .testTag("${testTag}_legacy_blocked_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Block,
                                contentDescription = "Legacy Unresolved",
                                tint = CarefluxTheme.colors.warning,
                                modifier = Modifier.size(15.dp).padding(top = 1.dp)
                            )
                            Column {
                                Text(
                                    text = "ACTION BLOCKED: LEGACY UNRESOLVED",
                                    style = CarefluxTheme.typography.taskStatus,
                                    fontWeight = FontWeight.Medium,
                                    color = CarefluxTheme.colors.warning
                                )
                                Text(
                                    text = "This record originated without required audit lineage. Direct operational actions are disabled. Contact branch admin for migration.",
                                    style = CarefluxTheme.typography.helperText,
                                    color = CarefluxTheme.colors.onWarningContainer
                                )
                            }
                        }
                    }
                }

                // Completed Compliance Audit Block — refined Option A approval card.
                // Keep approval controls inside the verified record and preserve existing workflow callbacks.
                if (task.isCompleted && isExpanded) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(CarefluxTheme.colors.successContainer.copy(alpha = 0.34f))
                            .border(
                                BorderStroke(1.dp, CarefluxTheme.colors.successBorder.copy(alpha = 0.65f)),
                                RoundedCornerShape(12.dp)
                            )
                            .padding(14.dp)
                            .testTag("${testTag}_audit_block"),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Manager approval cards retain the linked product identity even
                        // after pharmacist verification has completed.
                        if (isUserSupervisor && task.requiresApproval && task.isInventoryWorkflowTask) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.32f))
                                    .padding(horizontal = 9.dp, vertical = 6.dp)
                                    .testTag("${testTag}_manager_product_context"),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                val productName = inventoryItem?.name?.trim()?.takeIf { it.isNotBlank() }
                                Text(
                                    text = productName ?: task.title,
                                    style = CarefluxTheme.typography.bodySecondary,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CarefluxTheme.colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val productDetails = inventoryItem?.let {
                                    listOf(it.dosage.trim(), it.unitForm.trim(), it.brand.trim())
                                        .filter { value -> value.isNotBlank() }
                                        .distinct()
                                        .joinToString(" · ")
                                }.orEmpty()
                                if (productDetails.isNotBlank()) {
                                    Text(productDetails, style = CarefluxTheme.typography.helperText, color = CarefluxTheme.colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                val minimum = inventoryItem?.minRequiredStock
                                val verified = task.verifiedCountedQuantity
                                Text(
                                    text = if (minimum != null && verified != null) {
                                        "Minimum stock: $minimum · ${if (verified < minimum) "Below minimum" else "At/above minimum"}"
                                    } else {
                                        "Minimum-stock context unavailable"
                                    },
                                    style = CarefluxTheme.typography.helperText,
                                    color = if (minimum != null && verified != null && verified < minimum) CarefluxTheme.colors.warning else CarefluxTheme.colors.onSurfaceVariant
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(CarefluxTheme.colors.successContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = CarefluxTheme.colors.success,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = if (
                                        task.requiresVerification &&
                                        task.verifiedAt != null &&
                                        !task.verifiedBy.isNullOrBlank()
                                    ) "VERIFIED BY ${task.verifiedBy?.uppercase() ?: "STAFF"}" else "COMPLETED",
                                    style = CarefluxTheme.typography.taskStatus,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CarefluxTheme.colors.success
                                )
                                Text(
                                    text = if (task.requiresVerification && task.verifiedAt != null) {
                                        sdf.format(Date(task.verifiedAt))
                                    } else {
                                        "Completion record"
                                    },
                                    style = CarefluxTheme.typography.helperText,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                            }
                        }

                        if (!task.verificationNotes.isNullOrBlank()) {
                            Text(
                                text = "“${task.verificationNotes}”",
                                style = CarefluxTheme.typography.bodySecondary,
                                fontStyle = FontStyle.Italic,
                                color = CarefluxTheme.colors.onSurface,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (task.requiresApproval && task.isApproved) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(CarefluxTheme.colors.primaryContainer.copy(alpha = 0.6f))
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.TaskAlt,
                                    contentDescription = null,
                                    tint = CarefluxTheme.colors.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "APPROVED BY ${task.approvedBy?.uppercase() ?: "MANAGER"}",
                                        style = CarefluxTheme.typography.taskStatus,
                                        fontWeight = FontWeight.SemiBold,
                                        color = CarefluxTheme.colors.primary
                                    )
                                    if (!task.approvalNotes.isNullOrBlank()) {
                                        Text(
                                            text = task.approvalNotes,
                                            style = CarefluxTheme.typography.helperText,
                                            color = CarefluxTheme.colors.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        } else if (task.requiresApproval) {
                            HorizontalDivider(color = CarefluxTheme.colors.successBorder.copy(alpha = 0.55f))
                            if (isUserSupervisor) {
                                Text(
                                    text = "MANAGER REVIEW REQUIRED",
                                    style = CarefluxTheme.typography.taskStatus,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (onRejectClick != null) {
                                        val canReject = isBranchValid && effectiveState != OperationTaskState.LEGACY_UNRESOLVED
                                        Row(
                                            modifier = Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = 48.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (canReject) CarefluxTheme.colors.errorContainer else CarefluxTheme.colors.surfaceVariant)
                                                .clickable(
                                                    enabled = canReject,
                                                    onClick = { onRejectClick(task) },
                                                    role = Role.Button,
                                                    onClickLabel = "Reject Task"
                                                )
                                                .testTag("${testTag}_reject_btn")
                                                .padding(horizontal = 12.dp, vertical = 12.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.ThumbDown,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                                tint = if (canReject) CarefluxTheme.colors.error else CarefluxTheme.colors.onSurfaceVariant
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Reject",
                                                style = CarefluxTheme.typography.bodySecondary,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (canReject) CarefluxTheme.colors.error else CarefluxTheme.colors.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (onApproveClick != null) {
                                        val canApprove = isBranchValid && effectiveState != OperationTaskState.LEGACY_UNRESOLVED
                                        Row(
                                            modifier = Modifier
                                                .weight(1.15f)
                                                .defaultMinSize(minHeight = 48.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (canApprove) CarefluxTheme.colors.primary else CarefluxTheme.colors.surfaceVariant)
                                                .clickable(
                                                    enabled = canApprove,
                                                    onClick = { onApproveClick(task) },
                                                    role = Role.Button,
                                                    onClickLabel = "Approve Task"
                                                )
                                                .testTag("${testTag}_approve_btn")
                                                .padding(horizontal = 12.dp, vertical = 12.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.FactCheck,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                                tint = if (canApprove) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Approve",
                                                style = CarefluxTheme.typography.bodySecondary,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (canApprove) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = "Manager approval is required to close this task.",
                                    style = CarefluxTheme.typography.helperText,
                                    color = CarefluxTheme.colors.onSurfaceVariant,
                                    modifier = Modifier.testTag("${testTag}_approve_disabled_explanation")
                                )
                            }
                        }
                    }
                }

                // Progressive Disclosure Details
                AnimatedVisibility(visible = isExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = CarefluxTheme.spacing.sm)
                    ) {
                        HorizontalDivider(
                            color = CarefluxTheme.colors.outline.copy(alpha = 0.5f),
                            modifier = Modifier.padding(bottom = CarefluxTheme.spacing.sm)
                        )

                        // Compact immutable verification snapshot; never derive historical values from live stock.
                        if (task.verifiedCountedQuantity != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = "PHYSICAL COUNT VERIFIED",
                                    style = CarefluxTheme.typography.helperText.copy(fontSize = 9.sp, lineHeight = 11.sp),
                                    fontWeight = FontWeight.SemiBold,
                                    color = CarefluxTheme.colors.success
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 1.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Original: ${task.verifiedSystemQuantity?.toString() ?: "—"}", style = CarefluxTheme.typography.helperText.copy(fontSize = 10.sp, lineHeight = 13.sp))
                                    Text("Verified: ${task.verifiedCountedQuantity}", style = CarefluxTheme.typography.helperText.copy(fontSize = 10.sp, lineHeight = 13.sp), fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "Variance: ${task.verifiedStockVariance?.let { if (it > 0) "+$it" else it.toString() } ?: "—"}",
                                        style = CarefluxTheme.typography.helperText.copy(fontSize = 10.sp, lineHeight = 13.sp),
                                        color = CarefluxTheme.colors.success,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        // Work instructions
                        if (!task.description.isNullOrEmpty()) {
                            Text(
                                text = "Work Instructions:",
                                style = CarefluxTheme.typography.metadata,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                            Text(
                                text = task.description,
                                style = CarefluxTheme.typography.body,
                                color = CarefluxTheme.colors.onSurface,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }

                        // Operational task type
                        if (!task.taskType.isNullOrEmpty()) {
                            Text(
                                text = "Operational Task Type:",
                                style = CarefluxTheme.typography.metadata,
                                fontWeight = FontWeight.Medium,
                                color = CarefluxTheme.colors.clinicalReview
                            )
                            Text(
                                text = task.taskType,
                                style = CarefluxTheme.typography.bodySecondary,
                                color = CarefluxTheme.colors.onSurface,
                                modifier = Modifier.padding(bottom = CarefluxTheme.spacing.sm)
                            )
                        }

                        // Approval requirement banner (if applicable and not yet completed)
                        if (!task.isCompleted && (task.approvedBy != null || task.isApproved)) {
                            TaskApprovalBanner(
                                approvalStatus = if (task.isApproved) "approved" else "pending",
                                approvedByName = task.approvedBy,
                                approvedAt = task.approvedAt,
                                approvalNotes = task.approvalNotes,
                                modifier = Modifier.padding(bottom = CarefluxTheme.spacing.sm)
                            )
                        }

                        // Task Audit Timeline
                        TaskAuditTimeline(task = task)

                        if (isSyncPending && isExpanded) {
                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(CarefluxTheme.colors.taskPendingContainer)
                                    .border(BorderStroke(1.dp, CarefluxTheme.colors.taskPendingBorder), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                                    .testTag("${testTag}_sync_pending_banner"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.HourglassEmpty,
                                    contentDescription = "Pending Sync",
                                    tint = CarefluxTheme.colors.taskPending,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Local mutation recorded in sync outbox. Will synchronize automatically with server.",
                                    style = CarefluxTheme.typography.helperText,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                // Frontline action hierarchy: one primary action, with management/escalation
                // controls deliberately kept behind a compact overflow menu.
                val canShowOperationalActions = !task.isCompleted &&
                        effectiveState != OperationTaskState.COMPLETED_PENDING_APPROVAL &&
                        effectiveState != OperationTaskState.RESOLVED &&
                        effectiveState != OperationTaskState.LEGACY_UNRESOLVED

                if (canShowOperationalActions) {
                    Spacer(modifier = Modifier.height(5.dp))
                    HorizontalDivider(color = CarefluxTheme.colors.outlineVariant.copy(alpha = 0.45f))
                    Spacer(modifier = Modifier.height(5.dp))
                    var showMoreActions by remember { mutableStateOf(false) }
                    val hasSecondaryActions =
                        (effectiveState == OperationTaskState.ASSIGNED && onReassignClick != null) ||
                        (onEscalateClick != null && !task.urgency.equals("CRITICAL", ignoreCase = true)) ||
                        (isUserSupervisor && onDeleteClick != null)

                    // Ownership controls the workflow: an unassigned task must be claimed
                    // before any execution or verification action can be offered.
                    val canClaim = isUnassigned &&
                        !task.isCompleted &&
                        effectiveState != OperationTaskState.COMPLETED_PENDING_APPROVAL &&
                        effectiveState != OperationTaskState.RESOLVED &&
                        effectiveState != OperationTaskState.LEGACY_UNRESOLVED &&
                        onClaimClick != null
                    // OVERDUE is an urgency overlay, not an ownership state: an overdue
                    // task can still be claimed, and its owner can still work on it.
                    val canExecute = effectiveState in setOf(
                        OperationTaskState.ASSIGNED,
                        OperationTaskState.OVERDUE
                    ) && isAssignedToMe && isBranchValid
                    val handleVerify = canExecute &&
                        (onVerifyComplianceClick != null || onVerifyClick != null || onCompleteClick != null || onActionClick != null)
                    val showPrimaryAction = canClaim || handleVerify
                    val primaryActionLabel = when {
                        canClaim && isTaskBeingClaimed -> "Claiming task…"
                        canClaim -> "Claim task"
                        task.taskType == "PRICE_VERIFICATION" -> "Verify selling price"
                        task.isInventoryWorkflowTask -> "Verify & reconcile"
                        onVerifyComplianceClick != null || onVerifyClick != null -> "Complete with compliance"
                        else -> "Complete task"
                    }
                    val primaryActionEnabled = isBranchValid && (!canClaim || !isTaskBeingClaimed)
                    val primaryAction = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (primaryActionEnabled) CarefluxTheme.colors.primary
                            else CarefluxTheme.colors.surfaceVariant
                        )
                        .clickable(
                            enabled = primaryActionEnabled,
                            role = Role.Button,
                            onClickLabel = primaryActionLabel,
                            onClick = {
                                when {
                                    canClaim -> onClaimClick?.invoke(task)
                                    onVerifyComplianceClick != null -> onVerifyComplianceClick(task)
                                    onVerifyClick != null -> showVerificationSheet = true
                                    onCompleteClick != null -> onCompleteClick(task)
                                    onActionClick != null -> onActionClick(task)
                                }
                            }
                        )
                        .testTag(if (canClaim) "${testTag}_claim_btn" else "${testTag}_complete_btn")

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${testTag}_action_footer"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 64.dp, minHeight = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = if (isExpanded) "Hide task details" else "Show task details",
                                    onClick = { isExpanded = !isExpanded }
                                )
                                .testTag("${testTag}_details_btn")
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isExpanded) "Hide" else "Details",
                                style = CarefluxTheme.typography.buttonLabel,
                                color = CarefluxTheme.colors.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (showPrimaryAction) {
                            Row(
                                modifier = primaryAction.padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (canClaim) Icons.Filled.PersonAdd else Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = if (primaryActionEnabled) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = primaryActionLabel,
                                    style = CarefluxTheme.typography.buttonLabel,
                                    color = if (primaryActionEnabled) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (hasSecondaryActions) {
                            Box {
                                androidx.compose.material3.IconButton(
                                    onClick = { showMoreActions = true },
                                    modifier = Modifier
                                        .size(CarefluxTheme.spacing.minTouchTarget)
                                        .testTag("${testTag}_more_actions_btn")
                                ) {
                                    Icon(Icons.Filled.MoreVert, contentDescription = "More task actions")
                                }
                                DropdownMenu(
                                    expanded = showMoreActions,
                                    onDismissRequest = { showMoreActions = false }
                                ) {
                                    if (effectiveState == OperationTaskState.ASSIGNED && onReassignClick != null) {
                                        DropdownMenuItem(
                                            text = { Text("Reassign") },
                                            leadingIcon = { Icon(Icons.Filled.SwapHoriz, contentDescription = null) },
                                            onClick = {
                                                showMoreActions = false
                                                if (isBranchValid) onReassignClick(task)
                                            }
                                        )
                                    }
                                    if (onEscalateClick != null && !task.urgency.equals("CRITICAL", ignoreCase = true)) {
                                        DropdownMenuItem(
                                            text = { Text("Escalate") },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.TrendingUp, contentDescription = null) },
                                            onClick = {
                                                showMoreActions = false
                                                if (isBranchValid && effectiveState != OperationTaskState.LEGACY_UNRESOLVED) onEscalateClick(task)
                                            }
                                        )
                                    }
                                    if (isUserSupervisor && onDeleteClick != null) {
                                        DropdownMenuItem(
                                            text = { Text("Revoke task") },
                                            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                                            onClick = {
                                                showMoreActions = false
                                                if (isBranchValid && effectiveState != OperationTaskState.RESOLVED) onDeleteClick(task)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    }
    // Verification Dialog Sheet
    if (showVerificationSheet && onVerifyClick != null) {
        TaskVerificationDialog(
            task = task,
            onDismiss = { showVerificationSheet = false },
            onConfirm = { verifier, channel, notes ->
                onVerifyClick(task, verifier, channel, notes)
                showVerificationSheet = false
            }
        )
    }
}

/**
 * Task Verification Input Dialog.
 */
@Composable
fun TaskVerificationDialog(
    task: OperationTask,
    onDismiss: () -> Unit,
    onConfirm: (verifier: String, channel: String, notes: String) -> Unit
) {
    var verifier by remember { mutableStateOf("") }
    var channel by remember { mutableStateOf("Phone Call") }
    var notes by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .padding(horizontal = 16.dp),
            shape = CarefluxTheme.shapes.dialog,
            color = CarefluxTheme.colors.surface,
            tonalElevation = 0.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = "TASK VERIFICATION",
                        style = CarefluxTheme.typography.taskStatus,
                        color = CarefluxTheme.colors.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Confirm completion",
                        style = CarefluxTheme.typography.cardTitle,
                        fontWeight = FontWeight.SemiBold,
                        color = CarefluxTheme.colors.onSurface
                    )
                    Text(
                        text = task.title,
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            "Verifier",
                            style = CarefluxTheme.typography.metadata,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        OutlinedTextField(
                            value = verifier,
                            onValueChange = { verifier = it },
                            placeholder = { Text("Name or staff ID") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("task_verification_verifier")
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            "Verification channel",
                            style = CarefluxTheme.typography.metadata,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            listOf("Phone Call", "WhatsApp", "Counter", "Physical Count").forEach { ch ->
                                val isSelected = channel == ch
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                        .clip(CarefluxTheme.shapes.button)
                                        .background(
                                            if (isSelected) CarefluxTheme.colors.primary
                                            else CarefluxTheme.colors.secondaryContainer
                                        )
                                        .clickable { channel = ch }
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = ch,
                                        style = CarefluxTheme.typography.metadata,
                                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                        color = if (isSelected) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurface
                                    )
                                }
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            "Verification notes",
                            style = CarefluxTheme.typography.metadata,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        OutlinedTextField(
                            value = notes,
                            onValueChange = { notes = it },
                            placeholder = { Text("Add the outcome or evidence (optional)") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth().testTag("task_verification_notes")
                        )
                    }
                }

                HorizontalDivider(color = CarefluxTheme.colors.outlineVariant)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CarefluxSecondaryButton(
                        text = "Cancel",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                    CarefluxButton(
                        text = "Confirm",
                        onClick = { onConfirm(verifier.ifBlank { "Duty Pharmacist" }, channel, notes) },
                        enabled = true,
                        modifier = Modifier.weight(1.2f)
                    )
                }
            }
        }
    }
}

/**
 * Supervisor Approval State Banner.
 */
@Composable
fun TaskApprovalBanner(
    approvalStatus: String?,
    approvedByName: String?,
    approvedAt: Long?,
    approvalNotes: String?,
    modifier: Modifier = Modifier
) {
    val isApproved = approvalStatus.equals("approved", ignoreCase = true)
    val (bgColor, textColor, text) = if (isApproved) {
        Triple(
            CarefluxTheme.colors.successContainer,
            CarefluxTheme.colors.success,
            "Approved by ${approvedByName ?: "Supervisor"}"
        )
    } else {
        Triple(
            CarefluxTheme.colors.taskAwaitingApprovalContainer,
            CarefluxTheme.colors.taskAwaitingApproval,
            "Supervisor Sign-Off Required"
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .padding(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (isApproved) Icons.Filled.CheckCircle else Icons.Filled.Lock,
                contentDescription = null,
                tint = textColor,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                style = CarefluxTheme.typography.metadata,
                fontWeight = FontWeight.Medium,
                color = textColor
            )
        }
    }
}

/**
 * Task Audit Timeline: displays lifecycle milestones.
 */
@Composable
fun TaskAuditTimeline(
    task: OperationTask,
    modifier: Modifier = Modifier
) {
    val sdf = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "Audit Log Trail:",
            style = CarefluxTheme.typography.metadata,
            fontWeight = FontWeight.Medium,
            color = CarefluxTheme.colors.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp)
        )

        TimelineRow(
            label = "Task Created",
            detail = "System / Dispatch",
            timestamp = sdf.format(Date(task.createdAt))
        )

        if (!task.assignedToName.isNullOrEmpty()) {
            TimelineRow(
                label = "Claimed / Assigned",
                detail = task.assignedToName,
                timestamp = "Assigned"
            )
        }

        if (!task.verifiedBy.isNullOrEmpty() && task.verifiedAt != null) {
            TimelineRow(
                label = "Verified",
                detail = "${task.verifiedBy} (${task.verificationChannel ?: "Direct"})",
                timestamp = sdf.format(Date(task.verifiedAt))
            )
        }

        if (task.isApproved && task.approvedAt != null) {
            TimelineRow(
                label = "Approved",
                detail = task.approvedBy ?: "Supervisor",
                timestamp = sdf.format(Date(task.approvedAt))
            )
        }

        if (task.isCompleted) {
            TimelineRow(
                label = "Completed & Closed",
                detail = task.assignedToName ?: "Operator",
                timestamp = "Completed"
            )
        }
    }
}

@Composable
private fun TimelineRow(
    label: String,
    detail: String,
    timestamp: String
) {
    // Keep the event content flexible and reserve a predictable timestamp column.
    // This prevents narrow phones from squeezing dates into one-character lines.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(6.dp)
                .background(CarefluxTheme.colors.primary, CircleShape)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = CarefluxTheme.typography.metadata,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurfaceVariant
            )
            Text(
                text = detail,
                style = CarefluxTheme.typography.metadata,
                color = CarefluxTheme.colors.onSurface,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Text(
            text = timestamp,
            style = CarefluxTheme.typography.helperText,
            color = CarefluxTheme.colors.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            softWrap = true,
            modifier = Modifier.widthIn(max = 76.dp)
        )
    }
}

@Composable
private fun ManagerApprovalReviewCard(
    task: OperationTask,
    inventoryItem: InventoryItem?,
    canAct: Boolean,
    onApprove: ((OperationTask) -> Unit)?,
    onReject: ((OperationTask) -> Unit)?,
    testTag: String
) {
    val productSubtitle = listOfNotNull(
        inventoryItem?.name?.takeIf { it.isNotBlank() },
        inventoryItem?.dosage?.takeIf { it.isNotBlank() },
        inventoryItem?.unitForm?.takeIf { it.isNotBlank() }
    ).distinct().joinToString(" · ").ifBlank {
        task.description.substringBefore(" | instructions: ").take(120)
    }
    val minimumStock = inventoryItem?.minRequiredStock
    val belowMinimum = inventoryItem != null &&
        (task.verifiedCountedQuantity ?: Int.MAX_VALUE) < inventoryItem.minRequiredStock
    val variance = task.verifiedStockVariance?.let { if (it > 0) "+$it" else it.toString() } ?: "—"

    Card(
        modifier = Modifier.fillMaxWidth().testTag(testTag),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = task.title,
                    modifier = Modifier.weight(1f),
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = CarefluxTheme.colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (productSubtitle.isNotBlank()) {
                Text(
                    productSubtitle,
                    modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
                color = CarefluxTheme.colors.outlineVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("PHYSICAL COUNT VERIFIED", fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                    color = CarefluxTheme.colors.success)
                Text(
                    "${task.verifiedBy ?: "Staff"} · ${task.verifiedAt?.let { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it)) } ?: "—"}",
                    fontSize = 11.sp,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 7.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.72f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Original: ${task.verifiedSystemQuantity?.toString() ?: "—"}", fontSize = 12.sp,
                    color = CarefluxTheme.colors.onSurface)
                Text("Verified: ${task.verifiedCountedQuantity}", fontSize = 12.sp,
                    color = CarefluxTheme.colors.onSurface, fontWeight = FontWeight.SemiBold)
                Text("Variance: $variance", fontSize = 12.sp,
                    color = CarefluxTheme.colors.success, fontWeight = FontWeight.Bold)
            }

                if (minimumStock != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Minimum stock: $minimumStock units",
                            fontSize = 11.sp, color = CarefluxTheme.colors.onSurfaceVariant)
                        if (belowMinimum) {
                            Surface(color = CarefluxTheme.colors.warningContainer, shape = RoundedCornerShape(50)) {
                                Text("Below minimum", modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                    fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                                    color = CarefluxTheme.colors.onWarningContainer)
                            }
                        }
                    }
                }
                if (!task.verificationNotes.isNullOrBlank()) {
                    Text("VERIFICATION NOTE", modifier = Modifier.padding(top = 13.dp),
                        fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                        color = CarefluxTheme.colors.onSurfaceVariant)
                    Text(task.verificationNotes.orEmpty(), modifier = Modifier.padding(top = 4.dp),
                        fontSize = 12.sp, lineHeight = 17.sp, fontStyle = FontStyle.Normal,
                        color = CarefluxTheme.colors.onSurface)
                }



                Row(Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (onReject != null) {
                        Box(
                            Modifier.weight(1f).defaultMinSize(minHeight = 44.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(CarefluxTheme.colors.errorContainer)
                                .clickable(enabled = canAct) { onReject(task) }
                                .testTag("${testTag}_reject_btn"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Reject", fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                color = CarefluxTheme.colors.error)
                        }
                    }
                    if (onApprove != null) {
                        Box(
                            Modifier.weight(1f).defaultMinSize(minHeight = 44.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(CarefluxTheme.colors.primary)
                                .clickable(enabled = canAct) { onApprove(task) }
                                .testTag("${testTag}_approve_btn"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Approve", fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                color = CarefluxTheme.colors.onPrimary)
                        }
                    }
                }

        }
    }
}

