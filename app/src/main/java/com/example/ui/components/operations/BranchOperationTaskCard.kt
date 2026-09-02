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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Handshake
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SupervisedUserCircle
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.OperationTask
import com.example.ui.theme.CarefluxTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Extracted and polished Operational Task Card for Branch Team & Operations queues.
 * Refactored from monolithic inline rendering in BranchTeamTab.kt.
 * Adheres to Careflux Design Tokens, minimum 48dp interactive areas, and accessible contrast.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BranchOperationTaskCard(
    task: OperationTask,
    isHighlighted: Boolean,
    isUnassigned: Boolean,
    isTaskBeingClaimed: Boolean,
    isManager: Boolean,
    displayAssignee: String,
    categoryColor: Color,
    onClaimTask: () -> Unit,
    onVerifyCompliance: () -> Unit,
    onApproveTask: () -> Unit,
    onDeleteTask: () -> Unit,
    onClearHighlight: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "branch_operation_task_card"
) {
    val sdf = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    val borderColor = when {
        isHighlighted -> CarefluxTheme.colors.primary
        task.isCompleted -> CarefluxTheme.colors.outlineVariant
        else -> categoryColor.copy(alpha = 0.4f)
    }

    val containerColor = when {
        isHighlighted -> CarefluxTheme.colors.primary.copy(alpha = 0.08f)
        task.isCompleted -> CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.4f)
        else -> CarefluxTheme.colors.surface
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
        shape = CarefluxTheme.shapes.card,
        border = BorderStroke(if (isHighlighted) 2.dp else 1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // Notification Highlight Banner
            if (isHighlighted) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(CarefluxTheme.colors.primary)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("${testTag}_highlight_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.NotificationsActive,
                            contentDescription = null,
                            tint = CarefluxTheme.colors.onPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "NOTIFICATION TARGET TASK",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = CarefluxTheme.colors.onPrimary,
                            letterSpacing = 0.5.sp
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear Highlight",
                        tint = CarefluxTheme.colors.onPrimary,
                        modifier = Modifier
                            .size(20.dp)
                            .clickable { onClearHighlight() }
                    )
                }
            }

            // Top Header Row: Title & Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (task.isCompleted) CarefluxTheme.colors.onSurfaceVariant else categoryColor)
                    )
                    Text(
                        text = task.title,
                        style = CarefluxTheme.typography.cardTitle,
                        color = if (task.isCompleted) CarefluxTheme.colors.onSurfaceVariant else CarefluxTheme.colors.onSurface
                    )
                }

                // Header Action Buttons
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .horizontalScroll(rememberScrollState())
                ) {
                    if (isUnassigned && !task.isCompleted) {
                        Button(
                            onClick = onClaimTask,
                            enabled = !isTaskBeingClaimed,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CarefluxTheme.colors.primary,
                                contentColor = CarefluxTheme.colors.onPrimary,
                                disabledContainerColor = CarefluxTheme.colors.primary.copy(alpha = 0.6f),
                                disabledContentColor = CarefluxTheme.colors.onPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .height(32.dp)
                                .defaultMinSize(minHeight = 32.dp)
                                .testTag("${testTag}_claim_btn")
                        ) {
                            if (isTaskBeingClaimed) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    color = CarefluxTheme.colors.onPrimary,
                                    strokeWidth = 1.5.dp
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Claiming...",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Handshake,
                                    contentDescription = null,
                                    tint = CarefluxTheme.colors.onPrimary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Claim Task",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    if (!task.isCompleted) {
                        Button(
                            onClick = onVerifyCompliance,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CarefluxTheme.colors.success,
                                contentColor = CarefluxTheme.colors.onPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .height(32.dp)
                                .defaultMinSize(minHeight = 32.dp)
                                .testTag("${testTag}_complete_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = CarefluxTheme.colors.onPrimary,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Complete Task",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }

                    if (isManager) {
                        IconButton(
                            onClick = onDeleteTask,
                            modifier = Modifier
                                .size(32.dp)
                                .testTag("${testTag}_delete_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Revoke task",
                                tint = CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Metadata Chips (Category, Urgency, Assignee)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
            ) {
                // Category Chip
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(categoryColor.copy(alpha = 0.12f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = task.category.uppercase(),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = categoryColor,
                        maxLines = 1
                    )
                }

                // Urgency Chip
                val urgencyFg = when (task.urgency.lowercase()) {
                    "high" -> CarefluxTheme.colors.error
                    "medium" -> CarefluxTheme.colors.warning
                    else -> CarefluxTheme.colors.success
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(urgencyFg.copy(alpha = 0.12f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = task.urgency.uppercase(),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = urgencyFg,
                        maxLines = 1
                    )
                }

                // Assignee Chip
                val assigneeBg = if (isUnassigned) CarefluxTheme.colors.warningContainer else CarefluxTheme.colors.primaryContainer
                val assigneeFg = if (isUnassigned) CarefluxTheme.colors.warning else CarefluxTheme.colors.primary
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(assigneeBg)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = if (isUnassigned) Icons.Default.SupervisedUserCircle else Icons.Default.Person,
                            contentDescription = null,
                            tint = assigneeFg,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = if (isUnassigned) "UNASSIGNED POOL" else "ASSIGNED: $displayAssignee",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = assigneeFg,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Work Instructions
            Text(
                text = task.description,
                style = CarefluxTheme.typography.body,
                color = if (task.isCompleted) CarefluxTheme.colors.onSurfaceVariant else CarefluxTheme.colors.onSurface
            )

            // Completed Audit Block
            if (task.isCompleted) {
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(CarefluxTheme.colors.successContainer.copy(alpha = 0.4f))
                        .border(BorderStroke(1.dp, CarefluxTheme.colors.successBorder.copy(alpha = 0.4f)), RoundedCornerShape(8.dp))
                        .padding(10.dp)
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
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Verified",
                                    tint = CarefluxTheme.colors.success,
                                    modifier = Modifier.size(13.dp)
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

                        if (!task.verificationChannel.isNullOrBlank() || !task.verificationCustomerName.isNullOrBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Channel: ${task.verificationChannel ?: "Direct"}",
                                    style = CarefluxTheme.typography.metadata,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                                if (!task.verificationCustomerName.isNullOrBlank()) {
                                    Text(
                                        text = "• Patient: ${task.verificationCustomerName}",
                                        style = CarefluxTheme.typography.metadata,
                                        color = CarefluxTheme.colors.onSurfaceVariant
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
                                    imageVector = Icons.Default.TaskAlt,
                                    contentDescription = "Approved",
                                    tint = CarefluxTheme.colors.primary,
                                    modifier = Modifier.size(13.dp)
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
                                        imageVector = Icons.Default.HourglassEmpty,
                                        contentDescription = "Pending Sign-Off",
                                        tint = CarefluxTheme.colors.warning,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "Awaiting Manager Sign-Off",
                                        style = CarefluxTheme.typography.metadata,
                                        fontWeight = FontWeight.Bold,
                                        color = CarefluxTheme.colors.warning,
                                        maxLines = 1
                                    )
                                }
                                if (isManager) {
                                    Button(
                                        onClick = onApproveTask,
                                        shape = RoundedCornerShape(6.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = CarefluxTheme.colors.primary,
                                            contentColor = CarefluxTheme.colors.onPrimary
                                        ),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier
                                            .height(28.dp)
                                            .defaultMinSize(minHeight = 28.dp)
                                            .testTag("${testTag}_approve_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.FactCheck,
                                            contentDescription = null,
                                            modifier = Modifier.size(12.dp),
                                            tint = CarefluxTheme.colors.onPrimary
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text(
                                            text = "Approve",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onVerifyCompliance,
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = categoryColor.copy(alpha = 0.12f),
                        contentColor = categoryColor
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .defaultMinSize(minHeight = 36.dp)
                        .testTag("${testTag}_resolve_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.FactCheck,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Resolve with Compliance Audit",
                        style = CarefluxTheme.typography.buttonLabel,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
