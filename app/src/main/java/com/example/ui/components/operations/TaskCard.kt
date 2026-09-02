package com.example.ui.components.operations

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Rule
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.font.FontWeight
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
 * Reusable Operational Task Card.
 * Adheres strictly to the Careflux Operational Grammar:
 * DETECT -> PRIORITIZE -> ASSIGN/CLAIM -> ACT -> VERIFY -> CLOSE -> AUDIT
 */
@Composable
fun CarefluxTaskCard(
    task: OperationTask,
    currentUserId: String?,
    onClaimClick: ((OperationTask) -> Unit)? = null,
    onCompleteClick: ((OperationTask) -> Unit)? = null,
    onVerifyClick: ((task: OperationTask, verifier: String, channel: String, notes: String) -> Unit)? = null,
    onApproveClick: ((OperationTask) -> Unit)? = null,
    onActionClick: ((OperationTask) -> Unit)? = null,
    modifier: Modifier = Modifier,
    isUserSupervisor: Boolean = false,
    testTag: String = "careflux_task_card"
) {
    var isExpanded by remember { mutableStateOf(false) }
    var showVerificationSheet by remember { mutableStateOf(false) }

    val status = task.resolveOperationalStatus()
    val priority = resolveTaskPriority(task.urgency)
    val isAssignedToMe = !task.assignedToUid.isNullOrEmpty() && task.assignedToUid == currentUserId
    val isUnassigned = task.assignedToUid.isNullOrEmpty()

    val cardBorderColor = when (status) {
        TaskStatusType.OVERDUE -> CarefluxTheme.colors.taskOverdueBorder
        TaskStatusType.AWAITING_APPROVAL -> CarefluxTheme.colors.taskAwaitingApprovalBorder
        TaskStatusType.AWAITING_VERIFICATION -> CarefluxTheme.colors.taskAwaitingVerificationBorder
        else -> CarefluxTheme.colors.outline
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(CarefluxTheme.shapes.card)
            .border(1.dp, cardBorderColor, CarefluxTheme.shapes.card)
            .clickable { isExpanded = !isExpanded }
            .testTag(testTag),
        colors = CardDefaults.cardColors(
            containerColor = if (task.isCompleted) CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.5f) else CarefluxTheme.colors.surface
        ),
        shape = CarefluxTheme.shapes.card
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // Header Row: Category / Urgency / Status / Expand Icon
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TaskPriorityBadge(priority = priority)
                    TaskStatusBadge(status = status)
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    TaskSlaIndicator(dueTimestampMs = task.dueTimestamp)
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (isExpanded) "Collapse task" else "Expand task",
                        tint = CarefluxTheme.colors.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Task Title
            Text(
                text = task.title,
                style = CarefluxTheme.typography.cardTitle,
                fontWeight = FontWeight.Bold,
                color = if (task.isCompleted) CarefluxTheme.colors.onSurfaceVariant else CarefluxTheme.colors.onSurface
            )

            // Category & Ownership Row
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TaskOwnerChip(
                    ownerName = task.assignedToName,
                    isClaimedByMe = isAssignedToMe
                )

                if (!task.category.isNullOrEmpty()) {
                    Text(
                        text = "•  ${task.category.uppercase()}",
                        style = CarefluxTheme.typography.metadata,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                }
            }

            // Progressive Disclosure Details
            AnimatedVisibility(visible = isExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                ) {
                    HorizontalDivider(
                        color = CarefluxTheme.colors.outline.copy(alpha = 0.5f),
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

                    // Operational context / instructions
                    if (!task.description.isNullOrEmpty()) {
                        Text(
                            text = "Work Instructions:",
                            style = CarefluxTheme.typography.metadata,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                        Text(
                            text = task.description,
                            style = CarefluxTheme.typography.body,
                            color = CarefluxTheme.colors.onSurface,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }

                    // Task Type or batch context
                    if (!task.taskType.isNullOrEmpty()) {
                        Text(
                            text = "Operational Task Type:",
                            style = CarefluxTheme.typography.metadata,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.clinicalReview
                        )
                        Text(
                            text = task.taskType,
                            style = CarefluxTheme.typography.bodySecondary,
                            color = CarefluxTheme.colors.onSurface,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }

                    // Approval requirement banner
                    if (task.approvedBy != null || task.isApproved) {
                        TaskApprovalBanner(
                            approvalStatus = if (task.isApproved) "approved" else "pending",
                            approvedByName = task.approvedBy,
                            approvedAt = task.approvedAt,
                            approvalNotes = task.approvalNotes,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }

                    // Verification details (if already recorded)
                    if (!task.verifiedBy.isNullOrEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(CarefluxTheme.colors.taskAwaitingVerificationContainer.copy(alpha = 0.5f))
                                .padding(8.dp)
                        ) {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Filled.VerifiedUser,
                                        contentDescription = null,
                                        tint = CarefluxTheme.colors.taskAwaitingVerification,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Verified by ${task.verifiedBy} via ${task.verificationChannel ?: "Internal Audit"}",
                                        style = CarefluxTheme.typography.metadata,
                                        fontWeight = FontWeight.Bold,
                                        color = CarefluxTheme.colors.taskAwaitingVerification
                                    )
                                }
                                if (!task.verificationNotes.isNullOrEmpty()) {
                                    Text(
                                        text = task.verificationNotes,
                                        style = CarefluxTheme.typography.bodySecondary,
                                        color = CarefluxTheme.colors.onSurface,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    // Task Audit Timeline
                    TaskAuditTimeline(task = task)
                }
            }

            // Contextual Action Row
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (task.isCompleted) {
                    Text(
                        text = "Completed & Verified",
                        style = CarefluxTheme.typography.metadata,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.success
                    )
                } else {
                    // Action button based on state
                    if (isUnassigned && onClaimClick != null) {
                        CarefluxButton(
                            text = "Claim Task",
                            onClick = { onClaimClick(task) },
                            icon = Icons.Filled.PersonAdd,
                            testTag = "${testTag}_claim"
                        )
                    } else if (!task.isApproved && task.approvedBy != null && isUserSupervisor && onApproveClick != null) {
                        CarefluxButton(
                            text = "Approve Task",
                            onClick = { onApproveClick(task) },
                            icon = Icons.Filled.Check,
                            testTag = "${testTag}_approve"
                        )
                    } else if (task.verifiedBy.isNullOrEmpty() && onVerifyClick != null) {
                        CarefluxButton(
                            text = "Verify & Complete",
                            onClick = { showVerificationSheet = true },
                            icon = Icons.Filled.Rule,
                            testTag = "${testTag}_verify"
                        )
                    } else if (onCompleteClick != null) {
                        CarefluxButton(
                            text = "Mark Complete",
                            onClick = { onCompleteClick(task) },
                            icon = Icons.Filled.CheckCircle,
                            testTag = "${testTag}_complete"
                        )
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

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        shape = CarefluxTheme.shapes.dialog,
        title = {
            Text(
                text = "Verify Operational Completion",
                style = CarefluxTheme.typography.cardTitle,
                fontWeight = FontWeight.Bold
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

                Text("Verifier Name", style = CarefluxTheme.typography.metadata, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = verifier,
                    onValueChange = { verifier = it },
                    placeholder = { Text("e.g., Pharm. Emeka or Staff ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))

                Text("Verification Channel", style = CarefluxTheme.typography.metadata, fontWeight = FontWeight.Bold)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(vertical = 4.dp)
                ) {
                    listOf("Phone Call", "WhatsApp", "Counter", "Physical Count").forEach { ch ->
                        val isSelected = channel == ch
                        Box(
                            modifier = Modifier
                                .clip(CarefluxTheme.shapes.badge)
                                .background(if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.secondaryContainer)
                                .clickable { channel = ch }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = ch,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = if (isSelected) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurface
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))

                Text("Audit Notes / Confirmation Details", style = CarefluxTheme.typography.metadata, fontWeight = FontWeight.Bold)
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
                fontWeight = FontWeight.Bold,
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
            fontWeight = FontWeight.Bold,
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
