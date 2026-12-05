package com.example.ui.operations

import android.content.Context
import android.widget.Toast
import java.util.Locale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.OperationTask
import com.example.data.PurchaseOrder
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.OperationTaskState
import com.example.ui.components.operations.resolveEffectiveState
import com.example.ui.components.operations.requiresVerification
import com.example.ui.theme.AppThemeManager
import com.example.ui.theme.CarefluxTheme
import com.example.ui.theme.TealPrimary

/**
 * Careflux Operations Workspace (Slice 1 - Foundation):
 * First-class workspace establishing a dedicated UI home for branch operations,
 * task queues, clinical & shelf verification, cold-chain checks, and supervisor sign-offs.
 */
@Composable
fun OperationsWorkspace(
    viewModel: PharmacyViewModel,
    modifier: Modifier = Modifier,
    initialSubTab: String? = null,
    targetSubTab: String? = initialSubTab,
    highlightTaskId: Long? = null,
    targetTaskId: Long? = highlightTaskId,
    onClearDeepLink: (() -> Unit)? = null,
    onNavigateToTab: ((String, String?) -> Unit)? = null,
    onNavigateToPatient: ((com.example.data.Customer) -> Unit)? = null
) {
    val context = LocalContext.current
    val sharedPrefs = remember { context.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE) }

    // State collections
    val operationTasks by viewModel.operationTasks.collectAsStateWithLifecycle()
    val claimingTaskIds by viewModel.claimingTaskIds.collectAsStateWithLifecycle()
    val purchaseOrders by viewModel.purchaseOrders.collectAsStateWithLifecycle()
    val customers by viewModel.customers.collectAsStateWithLifecycle()
    val customerOrderInbox by viewModel.customerOrderInbox.collectAsStateWithLifecycle()
    val customerOrderInboxError by viewModel.customerOrderInboxError.collectAsStateWithLifecycle()
    val prescriptionReviewQueue by viewModel.prescriptionReviewQueue.collectAsStateWithLifecycle()
    val prescriptionReviewLoading by viewModel.prescriptionReviewLoading.collectAsStateWithLifecycle()
    val prescriptionReviewError by viewModel.prescriptionReviewError.collectAsStateWithLifecycle()
    val prescriptionDocumentUrl by viewModel.prescriptionDocumentUrl.collectAsStateWithLifecycle()
    val prescriptionDecisionResult by viewModel.prescriptionDecisionResult.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    val staffList by viewModel.branchStaffList.collectAsStateWithLifecycle()
    val totalInventory by viewModel.inventoryItems.collectAsStateWithLifecycle()
    val inventoryBatches by viewModel.inventoryBatches.collectAsStateWithLifecycle()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val currentBranchId by viewModel.currentPharmacistBranchId.collectAsStateWithLifecycle()
    val branchName by viewModel.currentPharmacistBranchName.collectAsStateWithLifecycle()
    val currentPharmacistName by viewModel.currentPharmacistName.collectAsStateWithLifecycle()
    val currentPharmacistRole by viewModel.currentPharmacistRole.collectAsStateWithLifecycle()

    val isBranchAssigned = !currentBranchId.isNullOrBlank()
    val activeStaffName = currentPharmacistName?.takeIf { it.isNotBlank() } ?: "Duty Pharmacist"
    val currentUserId = remember { viewModel.getCurrentUserUid() }
    val isSystemAdmin by viewModel.isSystemAdmin.collectAsStateWithLifecycle()
    val isManager = isSystemAdmin || (currentPharmacistRole ?: "").let { role ->
        role.contains("manager", ignoreCase = true) ||
        role.contains("owner", ignoreCase = true)
    }

    // Branch-scoped authoritative cold-chain state from local SharedPreferences:
    val fridgeTempKey = remember(currentBranchId) {
        if (!currentBranchId.isNullOrBlank()) "last_fridge_temp_$currentBranchId" else "last_fridge_temp"
    }
    val fridgeTimeKey = remember(currentBranchId) {
        if (!currentBranchId.isNullOrBlank()) "last_fridge_time_$currentBranchId" else "last_fridge_time"
    }
    val fridgeUnitKey = remember(currentBranchId) {
        if (!currentBranchId.isNullOrBlank()) "last_fridge_unit_$currentBranchId" else "last_fridge_unit"
    }

    var lastLoggedFridgeTemp by remember(fridgeTempKey) {
        mutableStateOf<Float?>(
            if (sharedPrefs.contains(fridgeTempKey)) sharedPrefs.getFloat(fridgeTempKey, 0f)
            else if (currentBranchId.isNullOrBlank() && sharedPrefs.contains("last_fridge_temp")) sharedPrefs.getFloat("last_fridge_temp", 0f)
            else null
        )
    }
    var lastLoggedTimeMs by remember(fridgeTimeKey) {
        mutableStateOf<Long?>(
            if (sharedPrefs.contains(fridgeTimeKey)) sharedPrefs.getLong(fridgeTimeKey, 0L)
            else if (currentBranchId.isNullOrBlank() && sharedPrefs.contains("last_fridge_time")) sharedPrefs.getLong("last_fridge_time", 0L)
            else null
        )
    }
    var lastLoggedFridgeUnit by remember(fridgeUnitKey) {
        mutableStateOf<String?>(
            if (sharedPrefs.contains(fridgeUnitKey)) sharedPrefs.getString(fridgeUnitKey, null)
            else if (currentBranchId.isNullOrBlank() && sharedPrefs.contains("last_fridge_unit")) sharedPrefs.getString("last_fridge_unit", null)
            else null
        )
    }

    // Rolling 14-Day Cycle Count Calculation
    val fourteenDaysAgo = remember { System.currentTimeMillis() - (14L * 24L * 60L * 60L * 1000L) }
    val reconciledRatio = remember(totalInventory, fourteenDaysAgo) {
        if (totalInventory.isEmpty()) 0.0f
        else {
            val countReconciled = totalInventory.count { it.lastReconciledAt >= fourteenDaysAgo }
            countReconciled.toFloat() / totalInventory.size.toFloat()
        }
    }
    val unreconciledCount = remember(totalInventory, fourteenDaysAgo) {
        totalInventory.count { it.lastReconciledAt < fourteenDaysAgo }
    }

    // Active sub-tab
    var activeSubTab by rememberSaveable { mutableStateOf(OperationsSubTab.OVERVIEW) }

    val canReviewPrescriptions = currentPharmacistRole.equals("Pharmacist", ignoreCase = true)

    LaunchedEffect(activeSubTab, currentBranchId, canReviewPrescriptions) {
        if (activeSubTab == OperationsSubTab.CUSTOMER_ORDERS && !currentBranchId.isNullOrBlank() && canReviewPrescriptions) {
            viewModel.loadPrescriptionReviewQueue()
        }
    }
    LaunchedEffect(prescriptionDocumentUrl, canReviewPrescriptions) {
        val url = prescriptionDocumentUrl
        if (!url.isNullOrBlank()) {
            if (canReviewPrescriptions) runCatching { uriHandler.openUri(url) }
            viewModel.clearPrescriptionDocumentUrl()
        }
    }

    var highlightedTaskId by remember { mutableStateOf<Long?>(null) }

    // Dialog states
    var taskForComplianceDialog by remember { mutableStateOf<OperationTask?>(null) }
    var taskForClaimConfirm by remember { mutableStateOf<OperationTask?>(null) }
    var taskForEscalationConfirm by remember { mutableStateOf<OperationTask?>(null) }
    var taskForApprovalDialog by remember { mutableStateOf<OperationTask?>(null) }
    var taskForRejectDialog by remember { mutableStateOf<OperationTask?>(null) }
    var taskForReassignDialog by remember { mutableStateOf<OperationTask?>(null) }
    var taskForDeleteConfirm by remember { mutableStateOf<OperationTask?>(null) }
    var showColdChainDialog by remember { mutableStateOf(false) }
    var taskForRestockOrder by remember { mutableStateOf<OperationTask?>(null) }
    var isAddingRestockItem by remember { mutableStateOf(false) }

    val onEscalateTaskAction: (OperationTask) -> Unit = { task ->
        taskForEscalationConfirm = task
    }

    // Respond to deep links
    val effectiveSubTab = targetSubTab ?: initialSubTab
    val effectiveTaskId = targetTaskId ?: highlightTaskId
    LaunchedEffect(effectiveSubTab, effectiveTaskId) {
        if (!effectiveSubTab.isNullOrBlank()) {
            val matched = OperationsSubTab.entries.find {
                it.id.equals(effectiveSubTab, ignoreCase = true) || it.name.equals(effectiveSubTab, ignoreCase = true)
            }
            if (matched != null) {
                activeSubTab = matched
            }
        }
        if (effectiveTaskId != null && effectiveTaskId > 0L) {
            highlightedTaskId = effectiveTaskId
            activeSubTab = OperationsSubTab.TASK_QUEUE
        }
    }

    // Sub-tab badge counts
    val now = remember { System.currentTimeMillis() }
    val myTasksCount = remember(operationTasks, activeStaffName, currentUserId) {
        operationTasks.count {
            !it.isCompleted && (it.assignedToName?.equals(activeStaffName, ignoreCase = true) == true ||
                (!it.assignedToUid.isNullOrEmpty() && it.assignedToUid == currentUserId))
        }
    }
    val queueTasksCount = remember(operationTasks) {
        operationTasks.count { !it.isCompleted }
    }
    val exceptionsCount = remember(operationTasks, lastLoggedFridgeTemp, now) {
        val openTasks = operationTasks.filter { !it.isCompleted }
        val exceptionKeys = mutableSetOf<String>()

        if (lastLoggedFridgeTemp != null && (lastLoggedFridgeTemp!! > 8.0f || lastLoggedFridgeTemp!! < 2.0f)) {
            exceptionKeys += "COLD_CHAIN_EXCURSION"
        }
        openTasks.filter { it.dueTimestamp != null && it.dueTimestamp < now }
            .forEach { exceptionKeys += "OVERDUE_TASK:" + it.title }
        openTasks.filter {
            (it.urgency.equals("CRITICAL", ignoreCase = true) || it.urgency.equals("HIGH", ignoreCase = true)) &&
                (it.assignedToName.isNullOrBlank() || it.assignedToName == "All Staff" || it.assignedToUid.isNullOrEmpty())
        }.forEach { exceptionKeys += "UNASSIGNED_TASK:" + it.title }
        operationTasks.filter { it.resolveEffectiveState() == OperationTaskState.COMPLETED_PENDING_APPROVAL }
            .forEach { exceptionKeys += "APPROVAL_REQUIRED:" + it.title }
        openTasks.filter { it.taskType == "EXPIRY_AUDIT" || it.title.contains("Expiry", ignoreCase = true) }
            .forEach { exceptionKeys += "EXPIRING_STOCK:" + it.title }
        openTasks.filter { it.taskType == "LOW_STOCK_VERIFICATION" || it.title.contains("Low Stock", ignoreCase = true) }
            .forEach { exceptionKeys += "LOW_STOCK:" + it.title }
        openTasks.filter {
            it.taskType == "CYCLE_COUNT" ||
                it.taskType == "INVENTORY_RECONCILE" ||
                it.title.contains("Cycle Count", ignoreCase = true) ||
                it.title.contains("Reconciliation", ignoreCase = true)
        }.forEach { exceptionKeys += "RECONCILIATION_GAP:" + it.title }

        exceptionKeys.size
    }
    val auditsCount = remember(operationTasks) {
        operationTasks.count { !it.isCompleted && (it.requiresVerification || it.taskType == "EXPIRY_AUDIT" || it.taskType == "INVENTORY_RECONCILE") }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("operations_workspace")
    ) {
        // Workspace Top Header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(CarefluxTheme.colors.surface)
                .padding(top = 12.dp, start = 16.dp, end = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "CAREFLUX WORKSPACE",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.primary,
                            letterSpacing = 1.sp
                        )
                        Box(
                            modifier = Modifier
                                .size(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(CarefluxTheme.colors.outlineVariant)
                        )
                        Text(
                            text = branchName?.takeIf { it.isNotBlank() } ?: (if (isBranchAssigned) "Branch: $currentBranchId" else "Unassigned Branch"),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "Operations",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                // Quick Cold-Chain status chip
                val isColdExcursion = lastLoggedFridgeTemp != null && (lastLoggedFridgeTemp!! > 8.0f || lastLoggedFridgeTemp!! < 2.0f)
                val isColdSafe = lastLoggedFridgeTemp != null && lastLoggedFridgeTemp!! in 2.0f..8.0f
                val chipColor = when {
                    isColdSafe -> AppThemeManager.okGreen.copy(alpha = 0.12f)
                    isColdExcursion -> CarefluxTheme.colors.error.copy(alpha = 0.12f)
                    else -> CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.5f)
                }
                val chipBorderColor = when {
                    isColdSafe -> AppThemeManager.okGreen.copy(alpha = 0.3f)
                    isColdExcursion -> CarefluxTheme.colors.error.copy(alpha = 0.3f)
                    else -> CarefluxTheme.colors.outlineVariant
                }
                val chipContentColor = when {
                    isColdSafe -> AppThemeManager.okGreen
                    isColdExcursion -> CarefluxTheme.colors.error
                    else -> CarefluxTheme.colors.onSurfaceVariant
                }

                Surface(
                    onClick = { showColdChainDialog = true },
                    shape = RoundedCornerShape(8.dp),
                    color = chipColor,
                    border = BorderStroke(1.dp, chipBorderColor),
                    modifier = Modifier.testTag("btn_quick_cold_chain")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AcUnit,
                            contentDescription = "Cold-chain",
                            tint = chipContentColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (lastLoggedFridgeTemp != null) String.format(Locale.getDefault(), "%.1f°C", lastLoggedFridgeTemp) else "--.-°C",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = chipContentColor
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            val syncStatusText = when {
                !isOnline -> "Offline · changes stay on this device"
                syncState is PharmacyViewModel.SyncState.Syncing -> "Checking for updates"
                syncState is PharmacyViewModel.SyncState.Error -> "Sync needs attention"
                else -> "Up to date"
            }
            val syncStatusColor = when {
                !isOnline -> CarefluxTheme.colors.warning
                syncState is PharmacyViewModel.SyncState.Error -> CarefluxTheme.colors.error
                else -> CarefluxTheme.colors.primary
            }
            Row(
                modifier = Modifier.fillMaxWidth().testTag("local_first_sync_status"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(RoundedCornerShape(50))
                        .background(syncStatusColor)
                )
                Text(
                    text = "Showing saved data",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CarefluxTheme.colors.onSurface
                )
                Text(
                    text = "· $syncStatusText",
                    fontSize = 11.sp,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Sub-Tab Navigation Bar
            ScrollableTabRow(
                selectedTabIndex = activeSubTab.ordinal,
                edgePadding = 12.dp,
                containerColor = CarefluxTheme.colors.surface,
                contentColor = CarefluxTheme.colors.primary,
                indicator = { tabPositions ->
                    if (activeSubTab.ordinal < tabPositions.size) {
                        TabRowDefaults.SecondaryIndicator(
                            Modifier.tabIndicatorOffset(tabPositions[activeSubTab.ordinal]),
                            color = CarefluxTheme.colors.primary,
                            height = 3.dp
                        )
                    }
                },
                divider = { HorizontalDivider(color = CarefluxTheme.colors.outlineVariant) },
                modifier = Modifier.fillMaxWidth().testTag("operations_sub_tabs")
            ) {
                OperationsSubTab.entries.forEach { tab ->
                    val isSelected = activeSubTab == tab
                    val badgeCount = when (tab) {
                        OperationsSubTab.MY_WORK -> myTasksCount
                        OperationsSubTab.TASK_QUEUE -> queueTasksCount
                        OperationsSubTab.EXCEPTIONS -> exceptionsCount
                        OperationsSubTab.AUDITS -> auditsCount
                        OperationsSubTab.CUSTOMER_ORDERS -> customerOrderInbox.count { (it["status"] as? String) == "pending_acceptance" } + (if (canReviewPrescriptions) prescriptionReviewQueue.count { it.status == "pending_review" } else 0)
                        else -> 0
                    }

                    Tab(
                        selected = isSelected,
                        onClick = { activeSubTab = tab },
                        modifier = Modifier
                            .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                            .testTag("operations_tab_${tab.id}"),
                        text = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant
                                )
                                Text(
                                    text = tab.label,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Medium,
                                    color = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Clip
                                )
                                if (badgeCount > 0) {
                                    val badgeBg = if (tab == OperationsSubTab.EXCEPTIONS) CarefluxTheme.colors.error else CarefluxTheme.colors.primary
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (isSelected) badgeBg else badgeBg.copy(alpha = 0.15f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = badgeCount.toString(),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (isSelected) Color.White else badgeBg
                                        )
                                    }
                                }
                            }
                        }
                    )
                }
            }
        }

        // Branch Identity Fail-Closed Banner
        if (!isBranchAssigned) {
            Surface(
                color = CarefluxTheme.colors.errorContainer,
                border = BorderStroke(1.dp, CarefluxTheme.colors.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag("branch_unassigned_banner")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Branch Unassigned",
                        tint = CarefluxTheme.colors.error,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Branch Identity Unavailable",
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            color = CarefluxTheme.colors.error
                        )
                        Text(
                            text = "Operational queues, cold-chain telemetry, and compliance audits require an authoritative branch selection.",
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onErrorContainer
                        )
                    }
                }
            }
        }

        // Workspace Sub-surface Content
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 12.dp)
                .testTag("operations_workspace_content")
        ) {
            when (activeSubTab) {
                OperationsSubTab.OVERVIEW -> {
                    OperationsOverviewView(
                        tasks = operationTasks,
                        customers = customers,
                        onNavigateToPatient = onNavigateToPatient,
                        activeStaffName = activeStaffName,
                        currentUserId = currentUserId,
                        isManager = isManager,
                        lastColdChainTemp = lastLoggedFridgeTemp,
                        lastColdChainUnit = lastLoggedFridgeUnit,
                        lastColdChainTimeMs = lastLoggedTimeMs,
                        reconciledRatio = reconciledRatio,
                        unreconciledCount = unreconciledCount,
                        totalInventoryCount = totalInventory.size,
                        isBranchAssigned = isBranchAssigned,
                        onNavigateToSubTab = { activeSubTab = it },
                        onOpenColdChainDialog = { showColdChainDialog = true },
                        onTriggerAuditTasks = {
                            viewModel.dispatchAutomatedVerificationTasks {
                                Toast.makeText(context, "Audit tasks generated!", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onClaimTask = { task ->
                            taskForClaimConfirm = task
                        },
                        onVerifyComplianceTask = { task -> taskForComplianceDialog = task },
                        onApproveTask = { task -> taskForApprovalDialog = task },
                        onRejectTask = { task -> taskForRejectDialog = task },
                        onReassignTask = { task -> taskForReassignDialog = task },
                        onEscalateTask = onEscalateTaskAction,
                        onDeleteTask = { task -> taskForDeleteConfirm = task },
                        onAddToOrderTask = { task -> taskForRestockOrder = task },
                        viewModel = viewModel
                    )
                }

                OperationsSubTab.MY_WORK -> {
                    OperationsMyWorkView(
                        tasks = operationTasks,
                        inventoryItems = totalInventory,
                        inventoryBatches = inventoryBatches,
                        customers = customers,
                        onNavigateToPatient = onNavigateToPatient,
                        activeStaffName = activeStaffName,
                        currentUserId = currentUserId,
                        isManager = isManager,
                        isBranchAssigned = isBranchAssigned,
                        onNavigateToTaskQueue = { activeSubTab = OperationsSubTab.TASK_QUEUE },
                        onVerifyComplianceTask = { task -> taskForComplianceDialog = task },
                        onApproveTask = { task -> taskForApprovalDialog = task },
                        onRejectTask = { task -> taskForRejectDialog = task },
                        onReassignTask = { task -> taskForReassignDialog = task },
                        onEscalateTask = onEscalateTaskAction,
                        onDeleteTask = { task -> taskForDeleteConfirm = task },
                         onAddToOrderTask = { task -> taskForRestockOrder = task }
                    )
                }

                OperationsSubTab.TASK_QUEUE -> {
                    OperationsTaskQueueView(
                        tasks = operationTasks,
                        inventoryItems = totalInventory,
                        customers = customers,
                        onNavigateToPatient = onNavigateToPatient,
                        activeStaffName = activeStaffName,
                        currentUserId = currentUserId,
                        isManager = isManager,
                        staffList = staffList,
                        highlightTaskId = highlightedTaskId,
                        viewModel = viewModel,
                        isBranchAssigned = isBranchAssigned,
                        onClaimTask = { task ->
                            taskForClaimConfirm = task
                        },
                        onVerifyComplianceTask = { task -> taskForComplianceDialog = task },
                        onApproveTask = { task -> taskForApprovalDialog = task },
                        onRejectTask = { task -> taskForRejectDialog = task },
                        onReassignTask = { task -> taskForReassignDialog = task },
                        onEscalateTask = onEscalateTaskAction,
                        onDeleteTask = { task -> taskForDeleteConfirm = task },
                         onAddToOrderTask = { task -> taskForRestockOrder = task },
                        onClearHighlight = {
                            highlightedTaskId = null
                            onClearDeepLink?.invoke()
                        }
                    )
                }

                OperationsSubTab.EXCEPTIONS -> {
                    OperationsExceptionsView(
                        tasks = operationTasks,
                        lastColdChainTemp = lastLoggedFridgeTemp,
                        lastColdChainUnit = lastLoggedFridgeUnit,
                        isBranchAssigned = isBranchAssigned,
                        onOpenColdChainDialog = { showColdChainDialog = true },
                        onClaimTask = { task ->
                            taskForClaimConfirm = task
                        },
                        onVerifyComplianceTask = { task -> taskForComplianceDialog = task },
                        onApproveTask = { task -> taskForApprovalDialog = task }
                    )
                }

                OperationsSubTab.CUSTOMER_ORDERS -> {
                    CustomerOrdersInboxView(
                        orders = customerOrderInbox,
                        isBranchAssigned = isBranchAssigned,
                        errorMessage = customerOrderInboxError,
                        prescriptionReviews = prescriptionReviewQueue,
                        prescriptionReviewsLoading = prescriptionReviewLoading,
                        prescriptionReviewError = prescriptionReviewError,
                        prescriptionDecisionResult = prescriptionDecisionResult,
                        canReviewPrescriptions = canReviewPrescriptions,
                        onRefreshPrescriptionReviews = { viewModel.loadPrescriptionReviewQueue() },
                        onOpenPrescriptionDocument = { reviewId -> viewModel.openPrescriptionDocument(reviewId) },
                        onDecidePrescriptionReview = { reviewId, decision, reason ->
                            viewModel.decidePrescriptionReview(reviewId, decision, reason)
                        },
                        onDismissPrescriptionDecision = { viewModel.clearPrescriptionDecisionResult() }
                    )
                }

                OperationsSubTab.AUDITS -> {
                    OperationsAuditsView(
                        tasks = operationTasks,
                        inventoryItems = totalInventory,
                        inventoryBatches = inventoryBatches,
                        customers = customers,
                        onNavigateToPatient = onNavigateToPatient,
                        currentUserId = currentUserId,
                        isManager = isManager,
                        lastColdChainTemp = lastLoggedFridgeTemp,
                        lastColdChainUnit = lastLoggedFridgeUnit,
                        lastColdChainTimeMs = lastLoggedTimeMs,
                        reconciledRatio = reconciledRatio,
                        unreconciledCount = unreconciledCount,
                        totalInventoryCount = totalInventory.size,
                        viewModel = viewModel,
                        isBranchAssigned = isBranchAssigned,
                        onOpenColdChainDialog = { showColdChainDialog = true },
                        onVerifyComplianceTask = { task -> taskForComplianceDialog = task },
                        onApproveTask = { task -> taskForApprovalDialog = task },
                        onRejectTask = { task -> taskForRejectDialog = task },
                        onReassignTask = { task -> taskForReassignDialog = task },
                        onEscalateTask = onEscalateTaskAction,
                        onDeleteTask = { task -> taskForDeleteConfirm = task }
                    )
                }
            }
        }
    }

    // Claim confirmation — make task ownership explicit before committing the assignment.
    taskForClaimConfirm?.let { task ->
        val isClaiming = task.id in claimingTaskIds
        val dueLabel = task.dueTimestamp?.takeIf { it > 0L }?.let {
            java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(it))
        } ?: "No deadline set"
        AlertDialog(
            onDismissRequest = { if (!isClaiming) taskForClaimConfirm = null },
            title = { Text("Take this task?", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(task.title, fontWeight = FontWeight.Medium)
                    Text(
                        "This task will be assigned to you so the team can see who is responsible.",
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                    Surface(
                        color = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Current owner", color = CarefluxTheme.colors.onSurfaceVariant)
                                Text(
                                    task.assignedToName?.takeIf { it.isNotBlank() } ?: "Unassigned · Branch team",
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Due", color = CarefluxTheme.colors.onSurfaceVariant)
                                Text(dueLabel, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.claimOperationTask(task, activeStaffName) { claimed ->
                            if (claimed) taskForClaimConfirm = null
                        }
                    },
                    enabled = !isClaiming
                ) {
                    Text(if (isClaiming) "Taking task…" else "Take task")
                }
            },
            dismissButton = {
                TextButton(onClick = { taskForClaimConfirm = null }, enabled = !isClaiming) {
                    Text("Cancel")
                }
            }
        )
    }

    // Escalation confirmation — show the consequence before increasing task urgency.
    taskForEscalationConfirm?.let { task ->
        var isEscalating by remember(task.id) { mutableStateOf(false) }
        val isMaxUrgency = task.urgency.equals("CRITICAL", ignoreCase = true)
        val nextUrgency = when (task.urgency.uppercase()) {
            "LOW" -> "Medium"
            "MEDIUM", "NORMAL" -> "High"
            "HIGH" -> "Critical"
            else -> "Critical"
        }
        AlertDialog(
            onDismissRequest = { if (!isEscalating) taskForEscalationConfirm = null },
            title = { Text("Escalate this task?", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(task.title, fontWeight = FontWeight.Medium)
                    Text(
                        "Escalation raises the task's urgency and records the change in its audit history.",
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                    Surface(
                        color = CarefluxTheme.colors.warningContainer.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(task.urgency, color = CarefluxTheme.colors.onSurfaceVariant)
                            Icon(Icons.Filled.ArrowForward, contentDescription = null, tint = CarefluxTheme.colors.onSurfaceVariant)
                            Text(nextUrgency, fontWeight = FontWeight.SemiBold, color = CarefluxTheme.colors.warning)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (!isEscalating && !isMaxUrgency) {
                            isEscalating = true
                            viewModel.escalateOperationTask(task) { success, msg ->
                                isEscalating = false
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                if (success) taskForEscalationConfirm = null
                            }
                        }
                    },
                    enabled = !isEscalating && !isMaxUrgency
                ) {
                    Text(when {
                        isEscalating -> "Escalating…"
                        isMaxUrgency -> "Already at maximum"
                        else -> "Escalate task"
                    })
                }
            },
            dismissButton = {
                TextButton(onClick = { taskForEscalationConfirm = null }, enabled = !isEscalating) {
                    Text("Cancel")
                }
            }
        )
    }

    // Dialog: Compliance Verification Dialog
    taskForComplianceDialog?.let { task ->
        OperationsComplianceDialog(
            task = task,
            viewModel = viewModel,
            onDismiss = { taskForComplianceDialog = null }
        )
    }

    // Dialog: Supervisor Approval Dialog
    taskForApprovalDialog?.let { task ->
        OperationsManagerApprovalDialog(
            task = task,
            viewModel = viewModel,
            onDismiss = { taskForApprovalDialog = null }
        )
    }

    // Dialog: Supervisor Rejection Dialog
    taskForRejectDialog?.let { task ->
        OperationsRejectDialog(
            task = task,
            viewModel = viewModel,
            onDismiss = { taskForRejectDialog = null }
        )
    }

    // Dialog: Live Reassign Task Dialog
    taskForReassignDialog?.let { task ->
        OperationsReassignDialog(
            task = task,
            staffList = staffList,
            viewModel = viewModel,
            onDismiss = { taskForReassignDialog = null }
        )
    }

    // Dialog: Cold-Chain 1-Tap Temperature Logging Dialog
    if (showColdChainDialog) {
        OperationsColdChainDialog(
            viewModel = viewModel,
            operationTasks = operationTasks,
            activeStaffName = activeStaffName,
            initialTemp = lastLoggedFridgeTemp,
            initialUnit = lastLoggedFridgeUnit,
            onTempLogged = { newTemp, unitName ->
                val branchId = currentBranchId
                val tKey = if (!branchId.isNullOrBlank()) "last_fridge_temp_$branchId" else "last_fridge_temp"
                val uKey = if (!branchId.isNullOrBlank()) "last_fridge_unit_$branchId" else "last_fridge_unit"
                val timeKey = if (!branchId.isNullOrBlank()) "last_fridge_time_$branchId" else "last_fridge_time"
                val nowMs = System.currentTimeMillis()
                sharedPrefs.edit()
                    .putFloat(tKey, newTemp)
                    .putString(uKey, unitName)
                    .putLong(timeKey, nowMs)
                    .apply()
                lastLoggedFridgeTemp = newTemp
                lastLoggedFridgeUnit = unitName
                lastLoggedTimeMs = nowMs
            },
            onDismiss = { showColdChainDialog = false }
        )
    }

    // Restock tasks feed the existing branch-scoped procurement drafts.
    taskForRestockOrder?.let { task ->
        val linkedItem = totalInventory.firstOrNull {
            it.id == task.inventoryItemId && it.branchId == currentBranchId
        }
        val branchDrafts = purchaseOrders
            .filter { it.branchId == currentBranchId && it.status == PurchaseOrder.STATUS_DRAFT }
            .sortedByDescending { it.updatedAt }
            .take(8)

        if (linkedItem == null) {
            LaunchedEffect(task.id) {
                Toast.makeText(context, "The linked inventory item could not be found in this branch.", Toast.LENGTH_LONG).show()
                taskForRestockOrder = null
            }
        } else {
            AddRestockToOrderDialog(
                item = linkedItem,
                draftOrders = branchDrafts,
                isSaving = isAddingRestockItem,
                onDismiss = { if (!isAddingRestockItem) taskForRestockOrder = null },
                onSave = { poId, quantity, unitCost ->
                    isAddingRestockItem = true
                    viewModel.addInventoryItemToDraftPurchaseOrder(
                        poId = poId,
                        inventoryItemId = linkedItem.id.toLong(),
                        quantity = quantity,
                        unitCost = unitCost
                    ) { success, message ->
                        isAddingRestockItem = false
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        if (success) taskForRestockOrder = null
                    }
                },
                onCreateDraft = {
                    taskForRestockOrder = null
                    onNavigateToTab?.invoke("procurement", null)
                }
            )
        }
    }

    // Dialog: Task Deletion Confirmation
    taskForDeleteConfirm?.let { task ->
        AlertDialog(
            onDismissRequest = { taskForDeleteConfirm = null },
            title = { Text("Delete Operational Task", fontWeight = FontWeight.Medium) },
            text = { Text("Are you sure you want to permanently delete '${task.title}'? This action cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteOperationTask(task)
                        Toast.makeText(context, "Task deleted", Toast.LENGTH_SHORT).show()
                        taskForDeleteConfirm = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CarefluxTheme.colors.error)
                ) {
                    Text("Delete", color = Color.White, fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(onClick = { taskForDeleteConfirm = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}
