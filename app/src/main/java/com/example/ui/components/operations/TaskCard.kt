package com.example.ui.components.operations

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.Customer
import com.example.data.InventoryItem
import com.example.data.OperationTask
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
 * Faithful to the Careflux task-card design specification:
 * - Clear task title + concise 1-2 line context + single semantic status pill
 * - Decision-useful metadata chips (category, due/submitted timing, count/batch/context)
 * - Unambiguous ownership label + progressive Details/Evidence toggle + single primary CTA
 * - Expandable drawer revealing count breakdowns, batch evidence, patient/inventory context, and audit trail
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
    isUnassigned: Boolean = task.assignedToUid.isNullOrEmpty() &&
        (task.assignedToName.isNullOrBlank() ||
            task.assignedToName == "All Staff" ||
            task.assignedToName == "Unassigned"),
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
    onAddToOrderClick: ((OperationTask) -> Unit)? = null,
    onClearHighlight: (() -> Unit)? = null,
    testTag: String = "careflux_task_card",
    activeBatchCount: Int = 0
) {
    var isExpanded by remember(task.id) { mutableStateOf(false) }
    var showVerificationSheet by remember { mutableStateOf(false) }
    var showMoreActions by remember { mutableStateOf(false) }
    var showAssigneeDetails by remember { mutableStateOf(false) }

    val nowMs = remember(task.id, task.isCompleted, task.dueTimestamp, task.verifiedAt) {
        System.currentTimeMillis()
    }
    val effectiveState = task.resolveEffectiveState(nowMs)
    val priority = resolveTaskPriority(task.urgency)
    val isOverdue = effectiveState == OperationTaskState.OVERDUE || task.isOverdue(nowMs)
    val isAssignedToMe = !task.assignedToUid.isNullOrEmpty() && task.assignedToUid == currentUserId
    val isBranchValid = isBranchAssigned &&
        task.branchId.isNotBlank() &&
        (currentBranchId.isNullOrBlank() || task.branchId == currentBranchId)

    val isManagerReview = isUserSupervisor &&
        task.isCompleted &&
        task.requiresApproval &&
        !task.isApproved &&
        (onApproveClick != null || onRejectClick != null)

    val statusPill = remember(task, effectiveState, priority, isOverdue) {
        resolveSingleCardStatusPill(task, effectiveState, priority, isOverdue, nowMs)
    }
    val pillColors = when (statusPill.tone) {
        TaskPillTone.CRITICAL -> CarefluxTheme.colors.errorContainer to CarefluxTheme.colors.error
        TaskPillTone.PENDING -> CarefluxTheme.colors.warningContainer to CarefluxTheme.colors.warning
        TaskPillTone.GOOD -> CarefluxTheme.colors.primaryContainer to CarefluxTheme.colors.primary
    }

    val displayTitle = remember(task.title, task.taskType, inventoryItem, patient) {
        resolveTaskDisplayTitle(task, inventoryItem, patient)
    }
    val contextDescription = remember(task.description, task.taskType, inventoryItem, patient) {
        sanitizeTaskDescription(task, inventoryItem, patient)
    }
    val categoryChip = remember(task.category, task.taskType) { formatTaskCategoryChip(task) }
    val timeChip = remember(task.isCompleted, task.verifiedAt, task.dueTimestamp, isOverdue) {
        formatTaskTimeChip(task, isOverdue, nowMs)
    }
    val contextMetricChip = remember(task, inventoryItem, patient, activeBatchCount) {
        formatTaskContextMetricChip(task, inventoryItem, patient, activeBatchCount)
    }
    val batchEvidenceRows = remember(task.verifiedBatchCountsJson) {
        parseVerifiedBatchEvidence(task.verifiedBatchCountsJson)
    }
    val (ownerPrefix, ownerBold) = remember(task.isCompleted, task.verifiedBy, isUnassigned, isAssignedToMe, displayAssignee) {
        formatTaskOwnershipLabel(task, isUnassigned, isAssignedToMe, displayAssignee)
    }

    val canShowOperationalActions = !task.isCompleted &&
        effectiveState != OperationTaskState.COMPLETED_PENDING_APPROVAL &&
        effectiveState != OperationTaskState.RESOLVED &&
        effectiveState != OperationTaskState.LEGACY_UNRESOLVED

    val canClaim = canShowOperationalActions && isUnassigned && onClaimClick != null
    val canExecute = canShowOperationalActions &&
        (effectiveState == OperationTaskState.ASSIGNED || effectiveState == OperationTaskState.OVERDUE) &&
        isAssignedToMe &&
        isBranchValid &&
        (onVerifyComplianceClick != null || onVerifyClick != null || onCompleteClick != null || onActionClick != null || onAddToOrderClick != null)
    val showPrimaryAction = isManagerReview || canClaim || canExecute
    val primaryActionEnabled = isBranchValid &&
        effectiveState != OperationTaskState.LEGACY_UNRESOLVED &&
        (!canClaim || !isTaskBeingClaimed)
    val primaryActionLabel = resolvePrimaryActionLabel(
        task = task,
        canClaim = canClaim,
        isTaskBeingClaimed = isTaskBeingClaimed,
        isManagerReview = isManagerReview
    )

    val detailsButtonLabel = when {
        isExpanded -> "Hide"
        task.isCompleted && (task.requiresApproval || task.verifiedCountedQuantity != null || batchEvidenceRows.isNotEmpty()) -> "Evidence"
        else -> "Details"
    }

    val canDelete = isUserSupervisor &&
        onDeleteClick != null &&
        isBranchValid &&
        effectiveState != OperationTaskState.RESOLVED
    val canReassign = canShowOperationalActions &&
        effectiveState == OperationTaskState.ASSIGNED &&
        onReassignClick != null &&
        isBranchValid
    val canEscalate = canShowOperationalActions &&
        onEscalateClick != null &&
        !task.urgency.equals("CRITICAL", ignoreCase = true) &&
        isBranchValid
    val hasOverflowMenu = canReassign || canEscalate

    val cardShape = RoundedCornerShape(17.dp)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
        border = BorderStroke(
            width = if (isHighlighted) 1.5.dp else 1.dp,
            color = if (isHighlighted) CarefluxTheme.colors.primary else CarefluxTheme.colors.outline
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Notification target highlight strip (when navigated from notification/deep link)
            if (isHighlighted) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CarefluxTheme.colors.primary)
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .testTag("${testTag}_highlight_banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.NotificationsActive,
                            contentDescription = "Notification target",
                            tint = CarefluxTheme.colors.onPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "TARGET TASK",
                            style = CarefluxTheme.typography.taskStatus,
                            color = CarefluxTheme.colors.onPrimary,
                            fontWeight = FontWeight.Bold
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
                                    onClickLabel = "Clear highlight"
                                )
                                .testTag("${testTag}_clear_highlight"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Clear highlight",
                                tint = CarefluxTheme.colors.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                // 1. Top Row: Task title + concise contextual description + single status pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayTitle,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 19.sp,
                            letterSpacing = (-0.2).sp,
                            color = CarefluxTheme.colors.onSurface,
                            softWrap = true,
                            modifier = Modifier.testTag("${testTag}_title")
                        )
                        if (contextDescription.isNotBlank()) {
                            Text(
                                text = contextDescription,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .testTag("${testTag}_description_preview")
                            )
                        }
                    }

                    if (statusPill.label == "High priority" || statusPill.label == "Action needed") {
                        BlinkingTaskStatusDot(
                            color = pillColors.second,
                            statusLabel = statusPill.label,
                            modifier = Modifier.testTag("${testTag}_priority_badge")
                        )
                    } else {
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = pillColors.first,
                            modifier = Modifier.testTag("${testTag}_priority_badge")
                        ) {
                            Text(
                                text = statusPill.label,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = pillColors.second,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                // 2. Decision-useful metadata chips (.meta)
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    MetaContextChip(text = categoryChip)
                    timeChip?.let { MetaContextChip(text = it) }
                    contextMetricChip?.let { MetaContextChip(text = it) }
                    if (isSyncPending) {
                        MetaContextChip(text = "Sync queued")
                    }
                }

                // Branch Fail-Closed Notice (only when branch authorization/lineage fails)
                if (!isBranchValid) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(CarefluxTheme.colors.errorContainer)
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .testTag("${testTag}_branch_unassigned_explanation"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = "Branch required",
                            tint = CarefluxTheme.colors.error,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Actions disabled until active branch lineage is verified.",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.error
                        )
                    }
                }

                // 3. Ownership gets its own full-width row so the assignee is never
                // hidden behind the footer actions. Tapping it reveals the complete name.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 13.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            role = Role.Button,
                            onClickLabel = "View full assignee details"
                        ) { showAssigneeDetails = true }
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                        .testTag("${testTag}_assignee_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Person,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = ownerPrefix.trim().ifBlank { "Assigned to" },
                            fontSize = 10.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                        Text(
                            text = ownerBold,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CarefluxTheme.colors.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("${testTag}_assignee_name")
                        )
                    }
                    Icon(
                        imageVector = Icons.Filled.ChevronRight,
                        contentDescription = "View full assignee details",
                        tint = CarefluxTheme.colors.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }

                HorizontalDivider(
                    color = CarefluxTheme.colors.outline,
                    modifier = Modifier.padding(top = 8.dp, bottom = 12.dp)
                )

                // 4. Action footer: keep destructive, secondary and primary actions together.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("${testTag}_action_footer"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        if (canDelete) {
                            IconButton(
                                onClick = { onDeleteClick?.invoke(task) },
                                modifier = Modifier
                                    .size(CarefluxTheme.spacing.minTouchTarget)
                                    .testTag("${testTag}_delete_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = "Delete task",
                                    tint = CarefluxTheme.colors.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }

                        if (hasOverflowMenu) {
                            Box {
                                IconButton(
                                    onClick = { showMoreActions = true },
                                    modifier = Modifier
                                        .size(CarefluxTheme.spacing.minTouchTarget)
                                        .testTag("${testTag}_more_actions_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.MoreVert,
                                        contentDescription = "More task actions",
                                        tint = CarefluxTheme.colors.onSurfaceVariant,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = showMoreActions,
                                    onDismissRequest = { showMoreActions = false }
                                ) {
                                    if (canReassign) {
                                        DropdownMenuItem(
                                            text = { Text("Reassign") },
                                            leadingIcon = { Icon(Icons.Filled.SwapHoriz, contentDescription = null) },
                                            onClick = {
                                                showMoreActions = false
                                                onReassignClick?.invoke(task)
                                            }
                                        )
                                    }
                                    if (canEscalate) {
                                        DropdownMenuItem(
                                            text = { Text("Escalate") },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.TrendingUp, contentDescription = null) },
                                            onClick = {
                                                showMoreActions = false
                                                onEscalateClick?.invoke(task)
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Surface(
                            onClick = { isExpanded = !isExpanded },
                            shape = RoundedCornerShape(9.dp),
                            color = CarefluxTheme.colors.surface,
                            border = BorderStroke(1.dp, CarefluxTheme.colors.outline),
                            modifier = Modifier
                                .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                .testTag("${testTag}_details_btn")
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = detailsButtonLabel,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CarefluxTheme.colors.onSurface,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        if (showPrimaryAction) {
                            val ctaTag = when {
                                isManagerReview -> "${testTag}_review_btn"
                                canClaim -> "${testTag}_claim_btn"
                                task.taskType?.uppercase(Locale.getDefault()) in setOf("RESTOCK", "RESTOCK_DECISION") -> "${testTag}_add_to_order_btn"
                                else -> "${testTag}_complete_btn"
                            }
                            Surface(
                                onClick = {
                                    when {
                                        isManagerReview -> onApproveClick?.invoke(task)
                                        canClaim -> onClaimClick?.invoke(task)
                                        task.taskType?.uppercase(Locale.getDefault()) in setOf("RESTOCK", "RESTOCK_DECISION") && onAddToOrderClick != null -> onAddToOrderClick(task)
                                        onVerifyComplianceClick != null -> onVerifyComplianceClick(task)
                                        onVerifyClick != null -> showVerificationSheet = true
                                        onCompleteClick != null -> onCompleteClick(task)
                                        onActionClick != null -> onActionClick(task)
                                    }
                                },
                                enabled = primaryActionEnabled,
                                shape = RoundedCornerShape(9.dp),
                                color = if (primaryActionEnabled) CarefluxTheme.colors.primary else CarefluxTheme.colors.surfaceVariant,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                    .testTag(ctaTag)
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = primaryActionLabel,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (primaryActionEnabled) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }

                // 4. Expandable Details Drawer (.expand)
                AnimatedVisibility(
                    visible = isExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                            .testTag("${testTag}_expanded_details")
                    ) {
                        HorizontalDivider(
                            color = CarefluxTheme.colors.outline,
                            modifier = Modifier.padding(bottom = 11.dp)
                        )

                        // Rejection Banner (if previously rejected by supervisor)
                        if (task.approvalNotes?.startsWith("REJECTED:") == true) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(CarefluxTheme.colors.errorContainer)
                                    .padding(10.dp)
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
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "Approval rejected · correction required",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = CarefluxTheme.colors.error
                                        )
                                        val reason = task.approvalNotes.removePrefix("REJECTED:").trim()
                                        if (reason.isNotBlank()) {
                                            Text(
                                                text = reason,
                                                fontSize = 12.sp,
                                                color = CarefluxTheme.colors.onErrorContainer
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Legacy unresolved notice
                        if (effectiveState == OperationTaskState.LEGACY_UNRESOLVED) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(CarefluxTheme.colors.warningContainer)
                                    .padding(10.dp)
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
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Missing required audit lineage. Contact branch admin for migration.",
                                        fontSize = 12.sp,
                                        color = CarefluxTheme.colors.onWarningContainer
                                    )
                                }
                            }
                        }

                        inventoryItem?.let { item ->
                            val productLabel = listOf(item.name.trim(), item.dosage.trim())
                                .filter { it.isNotBlank() }
                                .joinToString(" · ")
                            if (productLabel.isNotBlank()) {
                                TaskDetailRow(label = "Product", value = productLabel)
                            }
                        }

                        // Live inventory snapshot is shown only until physical-count evidence exists.
                        // Once evidence is present, the evidence section below is the single source
                        // of count/threshold rows, avoiding duplicate labels and mixed snapshots.
                        if (inventoryItem != null && !task.isCompleted && task.verifiedCountedQuantity == null) {
                            if (task.taskType == "PRICE_VERIFICATION") {
                                val formattedPrice = NumberFormat.getNumberInstance(Locale.US).apply {
                                    minimumFractionDigits = 2
                                    maximumFractionDigits = 2
                                }.format(inventoryItem.price)
                                TaskDetailRow(label = "Current selling price", value = "₦$formattedPrice")
                            } else {
                                TaskDetailRow(label = "System quantity", value = "${inventoryItem.stockQuantity} units")
                                TaskDetailRow(label = "Minimum stock", value = "${inventoryItem.minRequiredStock} units")
                            }
                            if (inventoryItem.lastReconciledAt > 0L) {
                                TaskDetailRow(
                                    label = "Last reconciled",
                                    value = formatShortTimestamp(inventoryItem.lastReconciledAt, nowMs)
                                )
                            }
                        }

                        // Verification evidence is a distinct snapshot. Treat negative values as
                        // legacy "not recorded" sentinels, never as physical stock quantities.
                        if (task.verifiedCountedQuantity != null) {
                            val validSystemQuantity = task.verifiedSystemQuantity?.takeIf { it >= 0 }
                            val validCountedQuantity = task.verifiedCountedQuantity.takeIf { it >= 0 }
                            val calculatedVariance = if (validSystemQuantity != null && validCountedQuantity != null) {
                                validCountedQuantity - validSystemQuantity
                            } else null
                            val storedVariance = task.verifiedStockVariance
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Verification evidence",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                                TaskDetailRow(
                                    label = "System quantity at count",
                                    value = validSystemQuantity?.let { "$it units" } ?: "Not recorded"
                                )
                                TaskDetailRow(
                                    label = "Physical count",
                                    value = validCountedQuantity?.let { "$it units" } ?: "Not recorded",
                                    valueColor = if (validCountedQuantity == null) CarefluxTheme.colors.warning else CarefluxTheme.colors.onSurface
                                )
                                TaskDetailRow(
                                    label = "Net variance",
                                    value = calculatedVariance?.let { if (it > 0) "+$it units" else "$it units" } ?: "Unavailable",
                                    valueColor = when {
                                        calculatedVariance == null -> CarefluxTheme.colors.warning
                                        calculatedVariance == 0 -> CarefluxTheme.colors.primary
                                        else -> CarefluxTheme.colors.onSurface
                                    }
                                )
                                if (calculatedVariance != null && storedVariance != null && calculatedVariance != storedVariance) {
                                    Text(
                                        text = "Stored variance differs from the system/count calculation. Review this record before approval.",
                                        fontSize = 10.sp,
                                        color = CarefluxTheme.colors.error
                                    )
                                }
                                if (validCountedQuantity == null) {
                                    Text(
                                        text = "A valid non-negative physical count is missing from this evidence snapshot.",
                                        fontSize = 10.sp,
                                        color = CarefluxTheme.colors.warning
                                    )
                                }
                                inventoryItem?.let { item ->
                                    TaskDetailRow(
                                        label = "Current minimum stock",
                                        value = "${item.minRequiredStock} units",
                                        valueColor = if (validCountedQuantity != null && validCountedQuantity < item.minRequiredStock) {
                                            CarefluxTheme.colors.warning
                                        } else {
                                            CarefluxTheme.colors.onSurface
                                        }
                                    )
                                }
                                batchEvidenceRows.forEach { batchRow ->
                                    val signed = if (batchRow.variance > 0) "+${batchRow.variance}" else batchRow.variance.toString()
                                    TaskDetailRow(
                                        label = "Batch ${batchRow.batchNumber}",
                                        value = "${batchRow.countedQuantity} units ($signed)"
                                    )
                                }
                            }
                        }

                        // Linked Patient context (clickable if navigation callback provided)
                        if (patient != null || !task.verificationCustomerName.isNullOrBlank()) {
                            val pName = patient?.name?.trim()?.takeIf { it.isNotBlank() }
                                ?: task.verificationCustomerName.orEmpty().trim()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (patient != null && onPatientClick != null) {
                                            Modifier.clickable { onPatientClick(patient) }
                                        } else Modifier
                                    )
                                    .padding(vertical = 5.dp)
                                    .testTag("${testTag}_patient_context"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Patient",
                                    fontSize = 12.sp,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = pName,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (patient != null && onPatientClick != null) {
                                            CarefluxTheme.colors.primary
                                        } else {
                                            CarefluxTheme.colors.onSurface
                                        }
                                    )
                                    if (patient != null && onPatientClick != null) {
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = "Open patient profile",
                                            tint = CarefluxTheme.colors.primary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (!task.verificationNotes.isNullOrBlank()) {
                            TaskDetailRow(label = "Verification note", value = task.verificationNotes)
                        }

                        if (task.requiresApproval && task.isApproved) {
                            TaskDetailRow(
                                label = "Approval",
                                value = "Approved by ${task.approvedBy ?: "Supervisor"}",
                                valueColor = CarefluxTheme.colors.primary
                            )
                        }

                        // Concise audit summary row matching HTML `.detail` cadence
                        val auditParts = buildList {
                            add("Created ${formatShortTimestamp(task.createdAt, nowMs)}")
                            if (task.verifiedAt != null && !task.verifiedBy.isNullOrBlank()) {
                                add("Verified by ${task.verifiedBy}")
                            }
                            if (task.isApproved && !task.approvedBy.isNullOrBlank()) {
                                add("Approved by ${task.approvedBy}")
                            }
                        }
                        TaskDetailRow(
                            label = "Audit trail",
                            value = auditParts.joinToString(" · ")
                        )

                        // Outbox sync notice (only when mutation awaits remote push)
                        if (isSyncPending) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(CarefluxTheme.colors.badgeBlueContainer)
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                                    .testTag("${testTag}_sync_pending_banner"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.HourglassEmpty,
                                    contentDescription = "Pending Sync",
                                    tint = CarefluxTheme.colors.badgeBlue,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Saved in local outbox; syncing with branch.",
                                    fontSize = 11.sp,
                                    color = CarefluxTheme.colors.badgeBlue
                                )
                            }
                        }

                        // Supervisor Approval Controls (inside expanded evidence drawer)
                        if (task.isCompleted && task.requiresApproval && !task.isApproved) {
                            if (isUserSupervisor && (onApproveClick != null || onRejectClick != null)) {
                                val canAct = isBranchValid && effectiveState != OperationTaskState.LEGACY_UNRESOLVED
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (onRejectClick != null) {
                                        Surface(
                                            onClick = { onRejectClick(task) },
                                            enabled = canAct,
                                            shape = RoundedCornerShape(9.dp),
                                            color = if (canAct) CarefluxTheme.colors.errorContainer else CarefluxTheme.colors.surfaceVariant,
                                            modifier = Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                                .testTag("${testTag}_reject_btn")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.ThumbDown,
                                                    contentDescription = null,
                                                    tint = if (canAct) CarefluxTheme.colors.error else CarefluxTheme.colors.onSurfaceVariant,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = "Reject",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (canAct) CarefluxTheme.colors.error else CarefluxTheme.colors.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                    if (onApproveClick != null) {
                                        Surface(
                                            onClick = { onApproveClick(task) },
                                            enabled = canAct,
                                            shape = RoundedCornerShape(9.dp),
                                            color = if (canAct) CarefluxTheme.colors.primary else CarefluxTheme.colors.surfaceVariant,
                                            modifier = Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                                .testTag("${testTag}_approve_btn")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.FactCheck,
                                                    contentDescription = null,
                                                    tint = if (canAct) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = "Approve",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (canAct) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            } else if (!isUserSupervisor) {
                                Text(
                                    text = "Awaiting manager approval to close this task.",
                                    fontSize = 12.sp,
                                    color = CarefluxTheme.colors.onSurfaceVariant,
                                    modifier = Modifier
                                        .padding(top = 8.dp)
                                        .testTag("${testTag}_approve_disabled_explanation")
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAssigneeDetails) {
        Dialog(onDismissRequest = { showAssigneeDetails = false }) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CarefluxTheme.colors.surface,
                border = BorderStroke(1.dp, CarefluxTheme.colors.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${testTag}_assignee_details")
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Person,
                            contentDescription = null,
                            tint = CarefluxTheme.colors.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Task assignment",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurface,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 9.dp)
                        )
                        IconButton(
                            onClick = { showAssigneeDetails = false },
                            modifier = Modifier.size(CarefluxTheme.spacing.minTouchTarget)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Close assignee details",
                                tint = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = ownerPrefix.trim().ifBlank { "Assigned to" },
                        fontSize = 11.sp,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                    Text(
                        text = ownerBold,
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CarefluxTheme.colors.onSurface,
                        modifier = Modifier.testTag("${testTag}_assignee_full_name")
                    )
                }
            }
        }
    }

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

@Composable
private fun MetaContextChip(
    text: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(7.dp))
            .background(CarefluxTheme.colors.surfaceVariant)
            .padding(horizontal = 8.dp, vertical = 5.dp)
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            color = CarefluxTheme.colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TaskDetailRow(
    label: String,
    value: String,
    valueColor: Color = CarefluxTheme.colors.onSurface
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = CarefluxTheme.colors.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            text = value,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f, fill = false)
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
            textAlign = TextAlign.End,
            softWrap = true,
            modifier = Modifier.widthIn(max = 76.dp)
        )
    }
}


@Composable
private fun BlinkingTaskStatusDot(
    color: Color,
    statusLabel: String,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition()
    val dotAlpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.28f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse
        )
    )

    Box(
        modifier = modifier
            .size(7.dp)
            .alpha(dotAlpha)
            .background(color = color, shape = CircleShape)
            .semantics { contentDescription = statusLabel }
    )
}
