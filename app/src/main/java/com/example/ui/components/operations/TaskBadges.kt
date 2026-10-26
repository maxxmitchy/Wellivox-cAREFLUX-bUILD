package com.example.ui.components.operations

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AssignmentTurnedIn
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.automirrored.filled.Rule
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CarefluxTheme

/**
 * Task Status Badge: text + icon + semantic colors.
 * Accessible: Never relies on color alone.
 */
@Composable
fun TaskStatusBadge(
    status: TaskStatusType,
    modifier: Modifier = Modifier,
    testTag: String = "task_status_badge"
) {
    val (label, icon, fgColor, bgColor, borderColor) = when (status) {
        TaskStatusType.PENDING -> StatusTuple(
            "PENDING",
            Icons.Filled.Schedule,
            CarefluxTheme.colors.taskPending,
            CarefluxTheme.colors.taskPendingContainer,
            CarefluxTheme.colors.taskPendingBorder
        )
        TaskStatusType.ASSIGNED -> StatusTuple(
            "ASSIGNED",
            Icons.Filled.Person,
            CarefluxTheme.colors.taskClaimed,
            CarefluxTheme.colors.taskClaimedContainer,
            CarefluxTheme.colors.taskClaimedBorder
        )
        TaskStatusType.CLAIMED -> StatusTuple(
            "CLAIMED",
            Icons.Filled.Person,
            CarefluxTheme.colors.taskClaimed,
            CarefluxTheme.colors.taskClaimedContainer,
            CarefluxTheme.colors.taskClaimedBorder
        )
        TaskStatusType.IN_PROGRESS -> StatusTuple(
            "IN PROGRESS",
            Icons.Filled.PlayArrow,
            CarefluxTheme.colors.taskInProgress,
            CarefluxTheme.colors.taskInProgressContainer,
            CarefluxTheme.colors.taskInProgressBorder
        )
        TaskStatusType.BLOCKED -> StatusTuple(
            "BLOCKED",
            Icons.Filled.Block,
            CarefluxTheme.colors.taskBlocked,
            CarefluxTheme.colors.taskBlockedContainer,
            CarefluxTheme.colors.taskBlockedBorder
        )
        TaskStatusType.AWAITING_APPROVAL -> StatusTuple(
            "AWAITING MANAGER APPROVAL",
            Icons.Filled.Lock,
            CarefluxTheme.colors.taskAwaitingApproval,
            CarefluxTheme.colors.taskAwaitingApprovalContainer,
            CarefluxTheme.colors.taskAwaitingApprovalBorder
        )
        TaskStatusType.AWAITING_VERIFICATION -> StatusTuple(
            "AWAITING VERIFICATION",
            Icons.AutoMirrored.Filled.Rule,
            CarefluxTheme.colors.taskAwaitingVerification,
            CarefluxTheme.colors.taskAwaitingVerificationContainer,
            CarefluxTheme.colors.taskAwaitingVerificationBorder
        )
        TaskStatusType.OVERDUE -> StatusTuple(
            "OVERDUE",
            Icons.Filled.ReportProblem,
            CarefluxTheme.colors.taskOverdue,
            CarefluxTheme.colors.taskOverdueContainer,
            CarefluxTheme.colors.taskOverdueBorder
        )
        TaskStatusType.RESOLVED -> StatusTuple(
            "RESOLVED",
            Icons.Filled.CheckCircle,
            CarefluxTheme.colors.taskResolved,
            CarefluxTheme.colors.taskResolvedContainer,
            CarefluxTheme.colors.taskResolvedBorder
        )
        TaskStatusType.CANCELLED -> StatusTuple(
            "CANCELLED",
            Icons.Filled.Block,
            CarefluxTheme.colors.taskPending,
            CarefluxTheme.colors.taskPendingContainer,
            CarefluxTheme.colors.taskPendingBorder
        )
    }

    Box(
        modifier = modifier
            .clip(CarefluxTheme.shapes.badge)
            .background(bgColor)
            .border(1.dp, borderColor, CarefluxTheme.shapes.badge)
            .padding(horizontal = 6.dp, vertical = 2.5.dp)
            .testTag(testTag)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(11.dp)
            )
            Spacer(modifier = Modifier.width(3.dp))
            Text(
                text = label,
                style = CarefluxTheme.typography.taskStatus,
                color = fgColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip
            )
        }
    }
}

/**
 * Operation Task State Badge: text + icon + semantic colors based on authoritative OperationTaskState.
 * Consistent presentation: UNASSIGNED → ASSIGNED → COMPLETED_PENDING_APPROVAL → RESOLVED,
 * plus OVERDUE and LEGACY_UNRESOLVED.
 */
@Composable
fun OperationTaskStateBadge(
    state: OperationTaskState,
    modifier: Modifier = Modifier,
    testTag: String = "operation_task_state_badge"
) {
    val (label, icon, fgColor, bgColor, borderColor) = when (state) {
        OperationTaskState.UNASSIGNED -> StatusTuple(
            "UNASSIGNED",
            Icons.Filled.Schedule,
            CarefluxTheme.colors.taskPending,
            CarefluxTheme.colors.taskPendingContainer,
            CarefluxTheme.colors.taskPendingBorder
        )
        OperationTaskState.ASSIGNED -> StatusTuple(
            "ASSIGNED",
            Icons.Filled.Person,
            CarefluxTheme.colors.taskClaimed,
            CarefluxTheme.colors.taskClaimedContainer,
            CarefluxTheme.colors.taskClaimedBorder
        )
        OperationTaskState.COMPLETED_PENDING_APPROVAL -> StatusTuple(
            "AWAITING MANAGER APPROVAL",
            Icons.Filled.Lock,
            CarefluxTheme.colors.taskAwaitingApproval,
            CarefluxTheme.colors.taskAwaitingApprovalContainer,
            CarefluxTheme.colors.taskAwaitingApprovalBorder
        )
        OperationTaskState.RESOLVED -> StatusTuple(
            "RESOLVED",
            Icons.Filled.CheckCircle,
            CarefluxTheme.colors.taskResolved,
            CarefluxTheme.colors.taskResolvedContainer,
            CarefluxTheme.colors.taskResolvedBorder
        )
        OperationTaskState.OVERDUE -> StatusTuple(
            "OVERDUE",
            Icons.Filled.ReportProblem,
            CarefluxTheme.colors.taskOverdue,
            CarefluxTheme.colors.taskOverdueContainer,
            CarefluxTheme.colors.taskOverdueBorder
        )
        OperationTaskState.LEGACY_UNRESOLVED -> StatusTuple(
            "LEGACY UNRESOLVED",
            Icons.Filled.Block,
            CarefluxTheme.colors.taskBlocked,
            CarefluxTheme.colors.taskBlockedContainer,
            CarefluxTheme.colors.taskBlockedBorder
        )
    }

    Box(
        modifier = modifier
            .clip(CarefluxTheme.shapes.badge)
            .background(bgColor)
            .border(1.dp, borderColor, CarefluxTheme.shapes.badge)
            .padding(horizontal = 6.dp, vertical = 2.5.dp)
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = fgColor,
                modifier = Modifier.size(10.dp)
            )
            Spacer(modifier = Modifier.width(3.5.dp))
            Text(
                text = label,
                style = CarefluxTheme.typography.taskStatus,
                color = fgColor,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip
            )
        }
    }
}

/**
 * Task Priority Badge (CRITICAL, HIGH, MEDIUM, LOW).
 */
@Composable
fun TaskPriorityBadge(
    priority: TaskPriorityType,
    modifier: Modifier = Modifier,
    testTag: String = "task_priority_badge"
) {
    val (label, fgColor, bgColor) = when (priority) {
        TaskPriorityType.CRITICAL -> PriorityTuple("CRITICAL", CarefluxTheme.colors.error, CarefluxTheme.colors.errorContainer)
        TaskPriorityType.HIGH -> PriorityTuple("HIGH", CarefluxTheme.colors.warning, CarefluxTheme.colors.warningContainer)
        TaskPriorityType.MEDIUM -> PriorityTuple("MEDIUM", CarefluxTheme.colors.primary, CarefluxTheme.colors.primaryContainer)
        TaskPriorityType.LOW -> PriorityTuple("LOW", CarefluxTheme.colors.onSurfaceVariant, CarefluxTheme.colors.secondaryContainer)
    }

    Box(
        modifier = modifier
            .clip(CarefluxTheme.shapes.badge)
            .background(bgColor)
            .padding(horizontal = 6.dp, vertical = 2.5.dp)
            .testTag(testTag)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (priority == TaskPriorityType.CRITICAL || priority == TaskPriorityType.HIGH) {
                Icon(
                    imageVector = Icons.Filled.PriorityHigh,
                    contentDescription = null,
                    tint = fgColor,
                    modifier = Modifier.size(11.dp)
                )
                Spacer(modifier = Modifier.width(2.dp))
            }
            Text(
                text = label,
                style = CarefluxTheme.typography.taskStatus,
                color = fgColor
            )
        }
    }
}

/**
 * Task Owner Chip: Unassigned vs Claimed by active user vs Assigned to colleague.
 */
@Composable
fun TaskOwnerChip(
    ownerName: String?,
    isClaimedByMe: Boolean,
    modifier: Modifier = Modifier,
    testTag: String = "task_owner_chip"
) {
    val (label, iconTint) = when {
        ownerName.isNullOrBlank() -> "Unassigned" to CarefluxTheme.colors.onSurfaceVariant
        isClaimedByMe -> "Assigned to You" to CarefluxTheme.colors.primary
        else -> ownerName to CarefluxTheme.colors.onSurface
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(CarefluxTheme.shapes.badge)
            .background(CarefluxTheme.colors.secondaryContainer.copy(alpha = 0.7f))
            .padding(horizontal = 6.dp, vertical = 2.5.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = Icons.Filled.Person,
            contentDescription = "Assignee",
            tint = iconTint,
            modifier = Modifier.size(11.dp)
        )
        Spacer(modifier = Modifier.width(3.dp))
        Text(
            text = label,
            style = CarefluxTheme.typography.metadata,
            color = iconTint
        )
    }
}

/**
 * Task SLA Indicator: shows remaining hours or overdue duration.
 */
@Composable
fun TaskSlaIndicator(
    dueTimestampMs: Long?,
    modifier: Modifier = Modifier,
    testTag: String = "task_sla_indicator"
) {
    if (dueTimestampMs == null || dueTimestampMs <= 0L) return

    val now = System.currentTimeMillis()
    val diffMs = dueTimestampMs - now
    val isOverdue = diffMs < 0
    val absHours = Math.abs(diffMs) / (1000 * 60 * 60)
    val absMins = (Math.abs(diffMs) / (1000 * 60)) % 60

    val text = when {
        isOverdue && absHours > 24 -> "Overdue by ${absHours / 24}d"
        isOverdue && absHours > 0 -> "Overdue by ${absHours}h"
        isOverdue -> "Overdue by ${absMins}m"
        absHours > 24 -> "Due in ${absHours / 24}d"
        absHours > 0 -> "Due in ${absHours}h ${absMins}m"
        else -> "Due in ${absMins}m"
    }

    val color = if (isOverdue) CarefluxTheme.colors.taskOverdue else CarefluxTheme.colors.onSurfaceVariant

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.testTag(testTag)
    ) {
        Icon(
            imageVector = if (isOverdue) Icons.Filled.ReportProblem else Icons.Filled.AccessTime,
            contentDescription = "SLA status",
            tint = color,
            modifier = Modifier.size(11.dp)
        )
        Spacer(modifier = Modifier.width(3.dp))
        Text(
            text = text,
            style = CarefluxTheme.typography.metadata,
            fontWeight = if (isOverdue) FontWeight.Medium else FontWeight.Normal,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip
        )
    }
}

/**
 * Task Sync Status Badge: Shows unambiguous indicator when a task mutation is in the local outbox awaiting sync.
 */
@Composable
fun TaskSyncPendingBadge(
    modifier: Modifier = Modifier,
    testTag: String = "task_sync_pending_badge"
) {
    Box(
        modifier = modifier
            .clip(CarefluxTheme.shapes.badge)
            .background(CarefluxTheme.colors.taskPendingContainer)
            .border(1.dp, CarefluxTheme.colors.taskPendingBorder, CarefluxTheme.shapes.badge)
            .padding(horizontal = 6.dp, vertical = 2.5.dp)
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.HourglassEmpty,
                contentDescription = "Pending Sync",
                tint = CarefluxTheme.colors.taskPending,
                modifier = Modifier.size(10.dp)
            )
            Text(
                text = "PENDING SYNC",
                style = CarefluxTheme.typography.taskStatus,
                color = CarefluxTheme.colors.taskPending,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

private data class StatusTuple(
    val label: String,
    val icon: ImageVector,
    val fg: Color,
    val bg: Color,
    val border: Color
)

private data class PriorityTuple(
    val label: String,
    val fg: Color,
    val bg: Color
)
