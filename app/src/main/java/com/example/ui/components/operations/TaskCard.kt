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
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Rule
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
            .clip(CarefluxTheme.shapes.card)
            .border(cardBorderWidth, cardBorderColor, CarefluxTheme.shapes.card)
            .clickable { isExpanded = !isExpanded }
            .testTag(testTag),
        colors = CardDefaults.cardColors(
            containerColor = when {
                isHighlighted -> CarefluxTheme.colors.primary.copy(alpha = 0.05f)
                task.isCompleted -> CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.5f)
                else -> CarefluxTheme.colors.surface
            }
        ),
        shape = CarefluxTheme.shapes.card
    ) {
        Column {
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

            Column(modifier = Modifier.padding(CarefluxTheme.spacing.cardPadding)) {
                // Responsive header: badges are allowed to flow; SLA/actions live on their own row.
                // This prevents long status/category labels from stealing the width reserved for
                // due-date and administrative controls.
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TaskPriorityBadge(priority = priority, testTag = "${testTag}_priority_badge")
                    TaskStatusBadge(status = status, testTag = "${testTag}_status_badge")
                    if (isSyncPending) {
                        TaskSyncPendingBadge(testTag = "${testTag}_sync_pending_badge")
                    }
                    if (!task.category.isNullOrBlank()) {
                        val catColor = categoryColor ?: CarefluxTheme.colors.primary
                        val categoryLabel = when (task.category.trim().uppercase()) {
                            "PAT", "PATIENT", "PATIENT_ENGAGEMENT", "PATIENT ENGAGEMENT" -> "PATIENT ENGAGEMENT"
                            else -> task.category.trim().uppercase()
                        }
                        Box(
                            modifier = Modifier
                                .clip(CarefluxTheme.shapes.badge)
                                .background(catColor.copy(alpha = 0.12f))
                                .padding(horizontal = 6.dp, vertical = 2.5.dp)
                        ) {
                            Text(
                                text = categoryLabel,
                                style = CarefluxTheme.typography.taskStatus,
                                color = catColor,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    TaskSlaIndicator(
                        dueTimestampMs = task.dueTimestamp,
                        modifier = Modifier.padding(end = 6.dp)
                    )

                    if (isUserSupervisor && onDeleteClick != null) {
                        val canDelete = isBranchValid && effectiveState != OperationTaskState.RESOLVED
                        Box(
                            modifier = Modifier
                                .sizeIn(
                                    minWidth = CarefluxTheme.spacing.minTouchTarget,
                                    minHeight = CarefluxTheme.spacing.minTouchTarget
                                )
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
                                tint = if (canDelete) CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.7f) else CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.25f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .sizeIn(
                                minWidth = CarefluxTheme.spacing.minTouchTarget,
                                minHeight = CarefluxTheme.spacing.minTouchTarget
                            )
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

                // Keep the header-to-content rhythm compact; the 48dp action row
                // remains intact for accessibility, but does not receive an extra
                // full spacing step before the task content.
                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))

                // Task Title
                Text(
                    text = task.title,
                    style = CarefluxTheme.typography.cardTitle,
                    fontWeight = FontWeight.Medium,
                    color = if (task.isCompleted) CarefluxTheme.colors.onSurfaceVariant else CarefluxTheme.colors.onSurface,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))

                // Assignee / Pool indicator
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val assigneeText = when {
                        isUnassigned -> "UNASSIGNED POOL"
                        isAssignedToMe -> "ASSIGNED: YOU"
                        else -> "ASSIGNED: ${displayAssignee.uppercase()}"
                    }
                    val assigneeBg = if (isUnassigned) CarefluxTheme.colors.warningContainer else CarefluxTheme.colors.primaryContainer
                    val assigneeFg = if (isUnassigned) CarefluxTheme.colors.warning else CarefluxTheme.colors.primary

                    Box(
                        modifier = Modifier
                            .clip(CarefluxTheme.shapes.badge)
                            .background(assigneeBg)
                            .padding(horizontal = 6.dp, vertical = 2.5.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = if (isUnassigned) Icons.Filled.PersonAdd else Icons.Filled.Person,
                                contentDescription = "Assignee",
                                tint = assigneeFg,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = assigneeText,
                                style = CarefluxTheme.typography.taskStatus,
                                color = assigneeFg,
                                maxLines = 1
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
                            .clip(RoundedCornerShape(6.dp))
                            .background(CarefluxTheme.colors.secondaryContainer.copy(alpha = 0.5f))
                            .border(BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("${testTag}_inventory_requirement_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Inventory,
                                contentDescription = "Inventory Requirement",
                                tint = CarefluxTheme.colors.primary,
                                modifier = Modifier.size(15.dp).padding(top = 1.dp)
                            )
                            Column {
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
                                    style = CarefluxTheme.typography.taskStatus,
                                    fontWeight = FontWeight.Medium,
                                    color = CarefluxTheme.colors.primary
                                )
                                Text(
                                    text = "Requires authoritative verification: inspect physical shelf stock, record physical counted quantity, and log compliance notes.",
                                    style = CarefluxTheme.typography.helperText,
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

                // Completed Compliance Audit Block
                if (task.isCompleted) {
                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.sm))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(CarefluxTheme.colors.successContainer.copy(alpha = 0.4f))
                            .border(
                                BorderStroke(1.dp, CarefluxTheme.colors.successBorder.copy(alpha = 0.4f)),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(10.dp)
                            .testTag("${testTag}_audit_block")
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = "Verified",
                                        tint = CarefluxTheme.colors.success,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "VERIFIED BY ${task.verifiedBy?.uppercase() ?: "STAFF"}",
                                        style = CarefluxTheme.typography.taskStatus,
                                        color = CarefluxTheme.colors.success
                                    )
                                }
                                if (task.verifiedAt != null) {
                                    Text(
                                        text = sdf.format(Date(task.verifiedAt)),
                                        style = CarefluxTheme.typography.helperText,
                                        color = CarefluxTheme.colors.onSurfaceVariant
                                    )
                                }
                            }

                            if (!task.verificationChannel.isNullOrBlank()) {
                                Text(
                                    text = "Channel: ${task.verificationChannel}",
                                    style = CarefluxTheme.typography.metadata,
                                    color = CarefluxTheme.colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!task.verificationCustomerName.isNullOrBlank()) {
                                Text(
                                    text = "Patient: ${task.verificationCustomerName}",
                                    style = CarefluxTheme.typography.metadata,
                                    color = CarefluxTheme.colors.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (!task.verificationNotes.isNullOrBlank()) {
                                Text(
                                    text = "“${task.verificationNotes}”",
                                    style = CarefluxTheme.typography.bodySecondary,
                                    fontStyle = FontStyle.Italic,
                                    color = CarefluxTheme.colors.onSurface,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            // Manager Approval Status
                            if (task.isApproved) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(CarefluxTheme.colors.primaryContainer.copy(alpha = 0.5f))
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.TaskAlt,
                                        contentDescription = "Approved",
                                        tint = CarefluxTheme.colors.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "APPROVED BY ${task.approvedBy?.uppercase() ?: "MANAGER"}",
                                        style = CarefluxTheme.typography.taskStatus,
                                        color = CarefluxTheme.colors.primary
                                    )
                                    if (!task.approvalNotes.isNullOrBlank()) {
                                        Text(
                                            text = "• “${task.approvalNotes}”",
                                            style = CarefluxTheme.typography.metadata,
                                            color = CarefluxTheme.colors.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(CarefluxTheme.colors.warningContainer.copy(alpha = 0.5f))
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.HourglassEmpty,
                                            contentDescription = "Pending Sign-Off",
                                            tint = CarefluxTheme.colors.warning,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "Awaiting Manager Sign-Off",
                                            style = CarefluxTheme.typography.metadata,
                                            fontWeight = FontWeight.Medium,
                                            color = CarefluxTheme.colors.warning,
                                            maxLines = 1
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (isUserSupervisor) {
                                            // Supervisor Reject Button
                                            if (onRejectClick != null) {
                                                val canReject = isBranchValid && effectiveState != OperationTaskState.LEGACY_UNRESOLVED
                                                Box(
                                                    modifier = Modifier
                                                        .sizeIn(
                                                            minWidth = CarefluxTheme.spacing.minTouchTarget,
                                                            minHeight = CarefluxTheme.spacing.minTouchTarget
                                                        )
                                                        .clip(CarefluxTheme.shapes.button)
                                                        .background(if (canReject) CarefluxTheme.colors.errorContainer else CarefluxTheme.colors.surfaceVariant)
                                                        .clickable(
                                                            enabled = canReject,
                                                            onClick = { onRejectClick(task) },
                                                            role = Role.Button,
                                                            onClickLabel = "Reject Task"
                                                        )
                                                        .testTag("${testTag}_reject_btn"),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Filled.ThumbDown,
                                                            contentDescription = "Reject",
                                                            modifier = Modifier.size(13.dp),
                                                            tint = if (canReject) CarefluxTheme.colors.error else CarefluxTheme.colors.onSurfaceVariant
                                                        )
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text(
                                                            text = "Reject",
                                                            style = CarefluxTheme.typography.taskStatus,
                                                            color = if (canReject) CarefluxTheme.colors.error else CarefluxTheme.colors.onSurfaceVariant,
                                                            fontWeight = FontWeight.Medium
                                                        )
                                                    }
                                                }
                                            }

                                            // Supervisor Approve Button
                                            if (onApproveClick != null) {
                                                val canApprove = isBranchValid && effectiveState != OperationTaskState.LEGACY_UNRESOLVED
                                                Box(
                                                    modifier = Modifier
                                                        .sizeIn(
                                                            minWidth = CarefluxTheme.spacing.minTouchTarget,
                                                            minHeight = CarefluxTheme.spacing.minTouchTarget
                                                        )
                                                        .clip(CarefluxTheme.shapes.button)
                                                        .background(if (canApprove) CarefluxTheme.colors.primary else CarefluxTheme.colors.surfaceVariant)
                                                        .clickable(
                                                            enabled = canApprove,
                                                            onClick = { onApproveClick(task) },
                                                            role = Role.Button,
                                                            onClickLabel = "Approve Task"
                                                        )
                                                        .testTag("${testTag}_approve_btn"),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.AutoMirrored.Filled.FactCheck,
                                                            contentDescription = "Approve",
                                                            modifier = Modifier.size(13.dp),
                                                            tint = if (canApprove) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant
                                                        )
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text(
                                                            text = "Approve",
                                                            style = CarefluxTheme.typography.taskStatus,
                                                            color = if (canApprove) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant,
                                                            fontWeight = FontWeight.Medium
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            // Non-supervisor explanation
                                            Text(
                                                text = "Supervisor role required",
                                                style = CarefluxTheme.typography.helperText,
                                                color = CarefluxTheme.colors.onSurfaceVariant,
                                                modifier = Modifier.testTag("${testTag}_approve_disabled_explanation")
                                            )
                                        }
                                    }
                                }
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

                // Contextual Operational Actions (when not completed and not awaiting approval)
                val canShowOperationalActions = !task.isCompleted &&
                        effectiveState != OperationTaskState.COMPLETED_PENDING_APPROVAL &&
                        effectiveState != OperationTaskState.RESOLVED &&
                        effectiveState != OperationTaskState.LEGACY_UNRESOLVED

                if (canShowOperationalActions) {
                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // 1. Claim Task Button (Only when UNASSIGNED)
                        if (effectiveState == OperationTaskState.UNASSIGNED && onClaimClick != null) {
                            val canClaim = isBranchValid && !isTaskBeingClaimed
                            Box(
                                modifier = Modifier
                                    .sizeIn(
                                        minWidth = CarefluxTheme.spacing.minTouchTarget,
                                        minHeight = CarefluxTheme.spacing.minTouchTarget
                                    )
                                    .clickable(
                                        enabled = canClaim,
                                        onClick = { onClaimClick(task) },
                                        role = Role.Button,
                                        onClickLabel = "Claim Task"
                                    )
                                    .testTag("${testTag}_claim_btn"),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(CarefluxTheme.shapes.chipPill)
                                        .background(
                                            if (canClaim) CarefluxTheme.colors.primary
                                            else CarefluxTheme.colors.surfaceVariant
                                        )
                                        .padding(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    if (isTaskBeingClaimed) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            color = CarefluxTheme.colors.onPrimary,
                                            strokeWidth = 1.5.dp
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = "Claiming...",
                                            style = CarefluxTheme.typography.taskStatus,
                                            color = CarefluxTheme.colors.onPrimary,
                                            fontWeight = FontWeight.Medium
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Filled.Handshake,
                                            contentDescription = null,
                                            tint = if (canClaim) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = if (isBranchValid) "Claim Task" else "Claim (Locked)",
                                            style = CarefluxTheme.typography.taskStatus,
                                            color = if (canClaim) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }

                        // 2. Reassign Button (Only when ASSIGNED)
                        if (effectiveState == OperationTaskState.ASSIGNED && onReassignClick != null) {
                            val canReassign = isBranchValid
                            Box(
                                modifier = Modifier
                                    .sizeIn(
                                        minWidth = CarefluxTheme.spacing.minTouchTarget,
                                        minHeight = CarefluxTheme.spacing.minTouchTarget
                                    )
                                    .clickable(
                                        enabled = canReassign,
                                        onClick = { onReassignClick(task) },
                                        role = Role.Button,
                                        onClickLabel = "Reassign Task"
                                    )
                                    .testTag("${testTag}_reassign_btn"),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(CarefluxTheme.shapes.chipPill)
                                        .background(
                                            if (canReassign) CarefluxTheme.colors.secondaryContainer
                                            else CarefluxTheme.colors.surfaceVariant
                                        )
                                        .padding(horizontal = 10.dp, vertical = 7.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.SwapHoriz,
                                        contentDescription = "Reassign",
                                        tint = if (canReassign) CarefluxTheme.colors.onSecondaryContainer else CarefluxTheme.colors.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Reassign",
                                        style = CarefluxTheme.typography.taskStatus,
                                        color = if (canReassign) CarefluxTheme.colors.onSecondaryContainer else CarefluxTheme.colors.onSurfaceVariant,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        // 3. Escalate Button (When not already Critical)
                        if (onEscalateClick != null && !task.urgency.equals("CRITICAL", ignoreCase = true)) {
                            val canEscalate = isBranchValid && effectiveState != OperationTaskState.LEGACY_UNRESOLVED
                            Box(
                                modifier = Modifier
                                    .sizeIn(
                                        minWidth = CarefluxTheme.spacing.minTouchTarget,
                                        minHeight = CarefluxTheme.spacing.minTouchTarget
                                    )
                                    .clickable(
                                        enabled = canEscalate,
                                        onClick = { onEscalateClick(task) },
                                        role = Role.Button,
                                        onClickLabel = "Escalate Urgency"
                                    )
                                    .testTag("${testTag}_escalate_btn"),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(CarefluxTheme.shapes.chipPill)
                                        .background(
                                            if (canEscalate) CarefluxTheme.colors.warningContainer
                                            else CarefluxTheme.colors.surfaceVariant
                                        )
                                        .padding(horizontal = 10.dp, vertical = 7.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.TrendingUp,
                                        contentDescription = "Escalate",
                                        tint = if (canEscalate) CarefluxTheme.colors.warning else CarefluxTheme.colors.onSurfaceVariant,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Escalate",
                                        style = CarefluxTheme.typography.taskStatus,
                                        color = if (canEscalate) CarefluxTheme.colors.warning else CarefluxTheme.colors.onSurfaceVariant,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        // 4. Complete / Verify Compliance Button
                        val handleVerify = onVerifyComplianceClick != null || onVerifyClick != null || onCompleteClick != null || onActionClick != null
                        if (handleVerify) {
                            val canComplete = isBranchValid && effectiveState != OperationTaskState.LEGACY_UNRESOLVED
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .widthIn(min = 180.dp)
                                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                    .clickable(
                                        enabled = canComplete,
                                        onClick = {
                                            when {
                                                onVerifyComplianceClick != null -> onVerifyComplianceClick(task)
                                                onVerifyClick != null -> showVerificationSheet = true
                                                onCompleteClick != null -> onCompleteClick(task)
                                                onActionClick != null -> onActionClick(task)
                                            }
                                        },
                                        role = Role.Button,
                                        onClickLabel = "Complete Task"
                                    )
                                    .testTag("${testTag}_complete_btn"),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(CarefluxTheme.shapes.chipPill)
                                        .background(
                                            if (canComplete) CarefluxTheme.colors.success
                                            else CarefluxTheme.colors.surfaceVariant
                                        )
                                        .padding(horizontal = 14.dp, vertical = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = null,
                                        tint = if (canComplete) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    val actionLabel = when {
                                        task.isInventoryWorkflowTask -> "Verify & Reconcile"
                                        onVerifyComplianceClick != null || onVerifyClick != null -> "Complete with Compliance"
                                        else -> "Complete Task"
                                    }
                                    Text(
                                        text = actionLabel,
                                        style = CarefluxTheme.typography.buttonLabel,
                                        color = if (canComplete) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Clip
                                    )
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
                                .clip(CarefluxTheme.shapes.chipPill)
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
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .background(CarefluxTheme.colors.primary, CircleShape)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "$label: ",
                style = CarefluxTheme.typography.metadata,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurfaceVariant
            )
            Text(
                text = detail,
                style = CarefluxTheme.typography.metadata,
                color = CarefluxTheme.colors.onSurface
            )
        }
        Text(
            text = timestamp,
            style = CarefluxTheme.typography.helperText,
            color = CarefluxTheme.colors.onSurfaceVariant
        )
    }
}
