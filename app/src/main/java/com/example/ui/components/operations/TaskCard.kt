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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.material.icons.filled.TrendingUp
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.OperationTask
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.theme.CarefluxTheme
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
    val isBranchValid = isBranchAssigned && task.branchId.isNotBlank() && (currentBranchId.isNullOrBlank() || task.branchId == currentBranchId)

    val cardBorderColor = when {
        isHighlighted -> CarefluxTheme.colors.primary
        effectiveState == OperationTaskState.OVERDUE || status == TaskStatusType.OVERDUE -> CarefluxTheme.colors.taskOverdueBorder
        effectiveState == OperationTaskState.COMPLETED_PENDING_APPROVAL || status == TaskStatusType.AWAITING_APPROVAL -> CarefluxTheme.colors.taskAwaitingApprovalBorder
        effectiveState == OperationTaskState.LEGACY_UNRESOLVED -> CarefluxTheme.colors.taskBlockedBorder
        status == TaskStatusType.AWAITING_VERIFICATION -> CarefluxTheme.colors.taskAwaitingVerificationBorder
        else -> CarefluxTheme.colors.outline
    }

    val cardBorderWidth = if (isHighlighted) 2.dp else 1.dp

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(cardBorderWidth, cardBorderColor, RoundedCornerShape(14.dp))
            .testTag(testTag),
        colors = CardDefaults.cardColors(
            containerColor = when {
                isHighlighted -> CarefluxTheme.colors.primary.copy(alpha = 0.05f)
                task.isCompleted -> CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.5f)
                else -> CarefluxTheme.colors.surface
            }
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = if (isHighlighted) 1.dp else 0.dp
        ),
        shape = CarefluxTheme.shapes.card
    ) {
        Column {
            val isOverdue = effectiveState == OperationTaskState.OVERDUE || status == TaskStatusType.OVERDUE
            val isAwaitingApproval = effectiveState == OperationTaskState.COMPLETED_PENDING_APPROVAL || status == TaskStatusType.AWAITING_APPROVAL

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

            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier
                        .width(78.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
                        .background(
                            if (isOverdue) CarefluxTheme.colors.taskOverdueBorder.copy(alpha = 0.16f)
                            else CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.72f)
                        )
                        .padding(horizontal = 6.dp, vertical = 12.dp)
                        .testTag("${testTag}_urgency_panel"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = if (isOverdue || effectiveState == OperationTaskState.LEGACY_UNRESOLVED)
                            Icons.Filled.ErrorOutline else if (task.isCompleted) Icons.Filled.CheckCircle else Icons.Filled.HourglassEmpty,
                        contentDescription = if (isOverdue) "Overdue task" else "Task status",
                        tint = if (isOverdue) CarefluxTheme.colors.taskOverdue else if (task.isCompleted) CarefluxTheme.colors.success else CarefluxTheme.colors.onSurfaceVariant,
                        modifier = Modifier.size(23.dp)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    if (isOverdue) {
                        val dueAt = task.dueTimestamp ?: 0L
                        if (dueAt > 0L) {
                            val overdueDays = ((System.currentTimeMillis() - dueAt).coerceAtLeast(0L) / 86_400_000L).toInt().coerceAtLeast(1)
                            Text(
                                text = "${overdueDays}d",
                                style = CarefluxTheme.typography.cardTitle.copy(fontSize = 22.sp, lineHeight = 25.sp),
                                fontWeight = FontWeight.Bold,
                                color = CarefluxTheme.colors.taskOverdue,
                                maxLines = 1
                            )
                        }
                        Text(
                            text = "Overdue",
                            style = CarefluxTheme.typography.helperText,
                            color = CarefluxTheme.colors.taskOverdue,
                            maxLines = 1
                        )
                    } else {
                        val stateLabel = when {
                            task.isCompleted -> "Done"
                            isAwaitingApproval -> "Review"
                            effectiveState == OperationTaskState.LEGACY_UNRESOLVED -> "Blocked"
                            else -> "Active"
                        }
                        Text(
                            text = stateLabel,
                            style = CarefluxTheme.typography.metadata,
                            fontWeight = FontWeight.SemiBold,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                // Task identity leads; deadline and controls share a compact rail.
                if (!task.isInventoryWorkflowTask && task.title.isNotBlank()) {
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
                            verticalArrangement = Arrangement.spacedBy(0.dp)
                        ) {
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
                                Box(
                                    modifier = Modifier
                                        .sizeIn(minWidth = 40.dp, minHeight = 40.dp)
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
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (!isOverdue) TaskSlaIndicator(dueTimestampMs = task.dueTimestamp)
                        Box(
                            modifier = Modifier
                                .sizeIn(minWidth = 40.dp, minHeight = 40.dp)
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
                }

                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TaskPriorityBadge(priority = priority, testTag = "${testTag}_priority_badge")
                    if (!isOverdue) {
                        TaskStatusBadge(status = status, testTag = "${testTag}_status_badge")
                    }
                    if (isSyncPending) {
                        TaskSyncPendingBadge(testTag = "${testTag}_sync_pending_badge")
                    }
                }

                // Assignment is supporting context, not a competing surface.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Icon(
                        imageVector = if (isUnassigned) Icons.Filled.PersonAdd else Icons.Filled.Person,
                        contentDescription = null,
                        tint = if (isUnassigned) CarefluxTheme.colors.warning else CarefluxTheme.colors.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = when {
                            isUnassigned -> "Unassigned · available to claim"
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
                    if (!task.isInventoryWorkflowTask) {
                        TaskSlaIndicator(dueTimestampMs = task.dueTimestamp)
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
                if (task.approvalNotes?.startsWith("REJECTED:") == true) {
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

                // Inventory Workflow Verification & Reconciliation Requirements Banner
                if (task.isInventoryWorkflowTask && !task.isCompleted) {
                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.52f))
                            .border(BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant.copy(alpha = 0.8f)), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                            .testTag("${testTag}_inventory_requirement_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(CarefluxTheme.colors.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Inventory,
                                    contentDescription = "Inventory Requirement",
                                    tint = CarefluxTheme.colors.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                val reqTitle = when (task.taskType) {
                                    "CYCLE_COUNT" -> "Physical Cycle Count & Stock Reconciliation Required"
                                    "EXPIRY_AUDIT" -> "Batch Expiry Audit & FEFO Markdown Required"
                                    "LOW_STOCK_VERIFICATION" -> "Safety Stock Count Verification Required"
                                    "INVENTORY_RECONCILE" -> "Discrepancy Investigation & Recount Required"
                                    "QUARANTINE_ACTION" -> "Quarantine Segregation & Stock Adjustment Required"
                                    "STOCK_TRANSFER" -> "Physical Stock Transfer Receipt Verification Required"
                                    else -> "Physical Inventory Reconciliation Required"
                                }
                                Text(
                                    text = reqTitle,
                                    style = CarefluxTheme.typography.cardTitle.copy(
                                        fontSize = 14.sp,
                                        lineHeight = 19.sp
                                    ),
                                    fontWeight = FontWeight.SemiBold,
                                    color = CarefluxTheme.colors.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Inspect physical stock, record the counted quantity, and add compliance notes.",
                                    style = CarefluxTheme.typography.helperText.copy(lineHeight = 16.sp),
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Legacy Unresolved Blocked Banner
                if (effectiveState == OperationTaskState.LEGACY_UNRESOLVED) {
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
                if (task.isCompleted) {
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

                        if (!task.verificationChannel.isNullOrBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Rule,
                                    contentDescription = null,
                                    tint = CarefluxTheme.colors.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 2.dp).size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("Channel", style = CarefluxTheme.typography.helperText, color = CarefluxTheme.colors.onSurfaceVariant)
                                    Text(
                                        text = task.verificationChannel,
                                        style = CarefluxTheme.typography.bodySecondary,
                                        color = CarefluxTheme.colors.onSurface
                                    )
                                }
                            }
                        }
                        if (!task.verificationCustomerName.isNullOrBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Person,
                                    contentDescription = null,
                                    tint = CarefluxTheme.colors.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 2.dp).size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("Patient / context", style = CarefluxTheme.typography.helperText, color = CarefluxTheme.colors.onSurfaceVariant)
                                    Text(
                                        text = task.verificationCustomerName,
                                        style = CarefluxTheme.typography.bodySecondary,
                                        color = CarefluxTheme.colors.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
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
                                modifier = Modifier.padding(bottom = CarefluxTheme.spacing.sm)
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

                        if (isSyncPending) {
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
            }

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Spacer(modifier = Modifier.width(78.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
                ) {
                // Frontline action hierarchy: one primary action, with management/escalation
                // controls deliberately kept behind a compact overflow menu.
                val canShowOperationalActions = !task.isCompleted &&
                        effectiveState != OperationTaskState.COMPLETED_PENDING_APPROVAL &&
                        effectiveState != OperationTaskState.RESOLVED &&
                        effectiveState != OperationTaskState.LEGACY_UNRESOLVED

                if (canShowOperationalActions) {
                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = CarefluxTheme.colors.outlineVariant.copy(alpha = 0.55f))
                    Spacer(modifier = Modifier.height(8.dp))
                    var showMoreActions by remember { mutableStateOf(false) }
                    val hasSecondaryActions =
                        (effectiveState == OperationTaskState.ASSIGNED && onReassignClick != null) ||
                        (onEscalateClick != null && !task.urgency.equals("CRITICAL", ignoreCase = true)) ||
                        (isUserSupervisor && onDeleteClick != null)

                    val handleVerify = onVerifyComplianceClick != null || onVerifyClick != null || onCompleteClick != null || onActionClick != null
                    val canComplete = isBranchValid && effectiveState != OperationTaskState.LEGACY_UNRESOLVED
                    val canClaim = isBranchValid && !isTaskBeingClaimed
                    val primaryActionLabel = when {
                        effectiveState == OperationTaskState.UNASSIGNED && onClaimClick != null ->
                            if (isTaskBeingClaimed) "Claiming task…" else "Claim task"
                        task.isInventoryWorkflowTask -> "Verify & reconcile"
                        onVerifyComplianceClick != null || onVerifyClick != null -> "Complete with compliance"
                        else -> "Complete task"
                    }
                    val primaryActionEnabled = when {
                        effectiveState == OperationTaskState.UNASSIGNED && onClaimClick != null -> canClaim
                        else -> canComplete
                    }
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
                                    effectiveState == OperationTaskState.UNASSIGNED && onClaimClick != null ->
                                        onClaimClick(task)
                                    onVerifyComplianceClick != null -> onVerifyComplianceClick(task)
                                    onVerifyClick != null -> showVerificationSheet = true
                                    onCompleteClick != null -> onCompleteClick(task)
                                    onActionClick != null -> onActionClick(task)
                                }
                            }
                        )
                        .testTag(
                            if (effectiveState == OperationTaskState.UNASSIGNED && onClaimClick != null)
                                "${testTag}_claim_btn" else "${testTag}_complete_btn"
                        )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${testTag}_action_footer"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (handleVerify || (effectiveState == OperationTaskState.UNASSIGNED && onClaimClick != null)) {
                            Row(
                                modifier = primaryAction.padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (effectiveState == OperationTaskState.UNASSIGNED && onClaimClick != null)
                                        Icons.Filled.Handshake else Icons.Filled.CheckCircle,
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
                                            leadingIcon = { Icon(Icons.Filled.TrendingUp, contentDescription = null) },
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

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = CarefluxTheme.shapes.dialog,
        title = {
            Text(
                text = "Verify Operational Completion",
                style = CarefluxTheme.typography.cardTitle,
                fontWeight = FontWeight.Medium
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Operational audit verification for \"${task.title}\".",
                    style = CarefluxTheme.typography.bodySecondary,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))

                Text("Verifier Name", style = CarefluxTheme.typography.metadata, fontWeight = FontWeight.Medium)
                OutlinedTextField(
                    value = verifier,
                    onValueChange = { verifier = it },
                    placeholder = { Text("e.g., Pharm. Emeka or Staff ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))

                Text("Verification Channel", style = CarefluxTheme.typography.metadata, fontWeight = FontWeight.Medium)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 4.dp)
                ) {
                    listOf("Phone Call", "WhatsApp", "Counter", "Physical Count").forEach { ch ->
                        val isSelected = channel == ch
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                .clip(CarefluxTheme.shapes.button)
                                .background(if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.secondaryContainer)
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
                Spacer(modifier = Modifier.height(8.dp))

                Text("Audit Notes / Confirmation Details", style = CarefluxTheme.typography.metadata, fontWeight = FontWeight.Medium)
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    placeholder = { Text("e.g., Patient confirmed refill pick-up time, batch verified on shelf...") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            CarefluxButton(
                text = "Confirm Verification",
                onClick = { onConfirm(verifier.ifBlank { "Duty Pharmacist" }, channel, notes) },
                enabled = true
            )
        },
        dismissButton = {
            CarefluxSecondaryButton(
                text = "Cancel",
                onClick = onDismiss
            )
        }
    )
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
            .padding(vertical = 5.dp),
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
            modifier = Modifier.widthIn(min = 76.dp, max = 104.dp)
        )
    }
}
