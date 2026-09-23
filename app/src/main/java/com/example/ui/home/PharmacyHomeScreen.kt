package com.example.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EventRepeat
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.OperationTask
import com.example.ui.PharmacyViewModel
import com.example.ui.components.controls.CarefluxGhostButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.components.navigation.CarefluxBottomBar
import com.example.ui.components.navigation.CarefluxTopBar
import com.example.ui.components.operations.CarefluxTaskCard
import com.example.ui.components.operations.OperationalExceptionCard
import com.example.ui.components.operations.OperationalExceptionData
import com.example.ui.components.operations.OperationalExceptionType
import com.example.ui.components.status.ConnectivityBanner
import com.example.ui.components.status.ConnectivityMode
import com.example.ui.components.status.ConnectivityState
import com.example.ui.components.status.resolveConnectivityMode
import com.example.ui.theme.CarefluxTheme
import java.util.Calendar

/**
 * UI/UX-04 Pharmacy Home / Operations Dashboard.
 *
 * Primary operational landing surface:
 * 1. Conditional Offline / Sync status
 * 2. Needs Attention (max 2 actionable operational exceptions)
 * 3. Quick Actions (New Sale, Search Catalog, Log Temp, Add Patient)
 * 4. My Work (max 3 curated tasks for the authenticated user)
 * 5. Operational Pulse (Today's Dispenses, Refills Due Today, Cycle Count Compliance)
 */
@Composable
fun PharmacyHomeScreen(
    viewModel: PharmacyViewModel,
    onNavigateToTab: (tab: String, subTab: String?) -> Unit,
    onNewSaleClick: () -> Unit,
    onSearchCatalogClick: () -> Unit,
    onLogTempClick: () -> Unit,
    onAddPatientClick: () -> Unit,
    onViewAllOperationsClick: () -> Unit,
    onSyncRetryClick: () -> Unit = { viewModel.triggerImmediateSync() },
    onTaskClaimClick: (OperationTask) -> Unit = { task ->
        val staffName = viewModel.currentPharmacistName.value ?: "Staff Pharmacist"
        viewModel.claimOperationTask(task, staffName)
    },
    onTaskActionClick: (OperationTask) -> Unit = { task ->
        onNavigateToTab("operations", "task_queue")
    },
    onMenuClick: () -> Unit = {},
    onCartClick: () -> Unit = {},
    onConnectivityClick: () -> Unit = {},
    onThemeToggleClick: () -> Unit = {},
    isDarkTheme: Boolean = false,
    /** Canonical shell connectivity state supplied by MainActivity. */
    connectivityStateOverride: ConnectivityState? = null,
    includeScaffold: Boolean = false,
    modifier: Modifier = Modifier
) {
    val branchName by viewModel.currentPharmacistBranchName.collectAsStateWithLifecycle()
    val branchLocation by viewModel.currentPharmacistBranchLocation.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val lastSyncedTime by viewModel.lastSyncedTime.collectAsStateWithLifecycle()
    val outboxRecords by viewModel.outboxRecords.collectAsStateWithLifecycle()
    val cartItems by viewModel.cart.collectAsStateWithLifecycle()
    val operationTasks by viewModel.operationTasks.collectAsStateWithLifecycle()

    val pendingOutboxCount = remember(outboxRecords) {
        outboxRecords.count { record ->
            record.status == "PENDING" || record.status == "IN_PROGRESS"
        }
    }
    val failedOutboxCount = remember(outboxRecords) {
        outboxRecords.count { record -> record.status == "FAILED" || record.status == "BLOCKED" }
    }
    val latestOutboxError = remember(outboxRecords) {
        outboxRecords
            .filter { (it.status == "FAILED" || it.status == "BLOCKED") && !it.errorMessage.isNullOrBlank() }
            .maxByOrNull { maxOf(it.lastAttemptAt, it.createdAt) }
            ?.errorMessage
    }
    val authoritativeLastSynced = remember(outboxRecords, lastSyncedTime) {
        outboxRecords.filter { it.status == "SYNCED" && it.lastAttemptAt > 0L }
            .maxOfOrNull { it.lastAttemptAt } ?: lastSyncedTime
    }

    // The application shell owns the authoritative connectivity contract.
    // Keep the fallback for standalone callers/tests.
    val connectivityState = connectivityStateOverride ?: remember(isOnline, syncState, pendingOutboxCount, failedOutboxCount, authoritativeLastSynced) {
        deriveFallbackConnectivityState(
            isOnline = isOnline,
            syncState = syncState,
            lastSyncedTime = authoritativeLastSynced,
            pendingCount = pendingOutboxCount,
            failedCount = failedOutboxCount,
            outboxErrorMessage = latestOutboxError
        )
    }

    if (includeScaffold) {
        Scaffold(
            topBar = {
                CarefluxTopBar(
                    pharmacyName = branchName ?: "Careflux Pharmacy",
                    branchLocation = branchLocation.ifBlank { "Location unavailable" },
                    connectivityState = connectivityState,
                    cartItemCount = cartItems.sumOf { it.quantity },
                    isDarkTheme = isDarkTheme,
                    onMenuClick = onMenuClick,
                    onConnectivityClick = onConnectivityClick,
                    onCartClick = onCartClick,
                    onThemeToggleClick = onThemeToggleClick
                )
            },
            bottomBar = {
                CarefluxBottomBar(
                    activeTab = "home",
                    onTabSelected = { tab -> onNavigateToTab(tab, null) },
                    cartItemCount = cartItems.sumOf { it.quantity },
                    pendingTasksCount = operationTasks.count { !it.isCompleted }
                )
            },
            containerColor = CarefluxTheme.colors.background,
            modifier = modifier
        ) { innerPadding ->
            PharmacyHomeContent(
                viewModel = viewModel,
                connectivityState = connectivityState,
                onNavigateToTab = onNavigateToTab,
                onNewSaleClick = onNewSaleClick,
                onSearchCatalogClick = onSearchCatalogClick,
                onLogTempClick = onLogTempClick,
                onAddPatientClick = onAddPatientClick,
                onViewAllOperationsClick = onViewAllOperationsClick,
                onSyncRetryClick = onSyncRetryClick,
                onTaskClaimClick = onTaskClaimClick,
                onTaskActionClick = onTaskActionClick,
                modifier = Modifier.padding(innerPadding)
            )
        }
    } else {
        PharmacyHomeContent(
            viewModel = viewModel,
            connectivityState = connectivityState,
            onNavigateToTab = onNavigateToTab,
            onNewSaleClick = onNewSaleClick,
            onSearchCatalogClick = onSearchCatalogClick,
            onLogTempClick = onLogTempClick,
            onAddPatientClick = onAddPatientClick,
            onViewAllOperationsClick = onViewAllOperationsClick,
            onSyncRetryClick = onSyncRetryClick,
            onTaskClaimClick = onTaskClaimClick,
            onTaskActionClick = onTaskActionClick,
            modifier = modifier
        )
    }
}

/**
 * Scrollable Home surface containing the five prioritized operational zones.
 */
@Composable
fun PharmacyHomeContent(
    viewModel: PharmacyViewModel,
    connectivityState: ConnectivityState,
    onNavigateToTab: (tab: String, subTab: String?) -> Unit,
    onNewSaleClick: () -> Unit,
    onSearchCatalogClick: () -> Unit,
    onLogTempClick: () -> Unit,
    onAddPatientClick: () -> Unit,
    onViewAllOperationsClick: () -> Unit,
    onSyncRetryClick: () -> Unit,
    onTaskClaimClick: (OperationTask) -> Unit,
    onTaskActionClick: (OperationTask) -> Unit,
    modifier: Modifier = Modifier
) {
    val operationTasks by viewModel.operationTasks.collectAsStateWithLifecycle()
    val inventoryItems by viewModel.inventoryItems.collectAsStateWithLifecycle()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val claimingTaskIds by viewModel.claimingTaskIds.collectAsStateWithLifecycle()
    val currentPharmacistName by viewModel.currentPharmacistName.collectAsStateWithLifecycle()
    val currentUserId = remember(viewModel) { viewModel.getCurrentUserUid() }

    // Pulse state flows
    val saleTransactions by viewModel.saleTransactions.collectAsStateWithLifecycle()
    val customerMeds by viewModel.customerMedications.collectAsStateWithLifecycle()
    val reconciled14DaysRatio by viewModel.reconciled14DaysRatio.collectAsStateWithLifecycle()

    val (startOfDay, endOfDay) = remember {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val start = cal.timeInMillis
        val end = start + (24L * 60 * 60 * 1000L) - 1L
        Pair(start, end)
    }

    // 1. Needs Attention Candidate Derivation
    val qualifyingExceptions = remember(
        syncState,
        connectivityState.mode,
        connectivityState.failedCount,
        connectivityState.errorMessage,
        operationTasks,
        inventoryItems
    ) {
        deriveQualifyingExceptions(
            syncState = syncState,
            syncFailureCount = connectivityState.failedCount,
            syncFailureMessage = connectivityState.errorMessage,
            operationTasks = operationTasks,
            inventoryItems = inventoryItems,
            onSyncRetryClick = onSyncRetryClick,
            onNavigateToTab = onNavigateToTab,
            onTaskActionClick = onTaskActionClick
        )
    }

    // Sync failures remain actionable through the top-bar sync pill, not as a duplicate home card.
    val hasSyncIssue = connectivityState.failedCount > 0 || syncState is PharmacyViewModel.SyncState.Error
    val displayExceptions = qualifyingExceptions.filterNot {
        it.exceptionData.type == OperationalExceptionType.SYNC_FAILURE
    }

    // 2. My Work Queue Derivation (Max 3)
    val myWorkTasks = remember(operationTasks, currentUserId) {
        deriveMyWorkTasks(
            operationTasks = operationTasks,
            currentUserId = currentUserId
        )
    }

    // 3. Operational Pulse Calculations
    val todaySalesCount = remember(saleTransactions, startOfDay) {
        calculateTodaySalesCount(
            saleTransactions = saleTransactions,
            startOfDay = startOfDay
        )
    }

    val refillsDueTodayCount = remember(customerMeds, startOfDay, endOfDay) {
        calculateRefillsDueTodayCount(
            customerMeds = customerMeds,
            startOfDay = startOfDay,
            endOfDay = endOfDay
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .testTag("pharmacy_home_content"),
        contentPadding = PaddingValues(
            start = CarefluxTheme.spacing.md,
            end = CarefluxTheme.spacing.md,
            top = CarefluxTheme.spacing.sm,
            bottom = CarefluxTheme.spacing.xxl
        ),
        verticalArrangement = Arrangement.spacedBy(CarefluxTheme.spacing.lg)
    ) {
        // Section 1: Conditional Offline / Sync Status
        if (connectivityState.mode != ConnectivityMode.SYNCED && connectivityState.failedCount == 0) {
            item(key = "offline_sync_banner") {
                ConnectivityBanner(
                    state = connectivityState,
                    onRetryClick = onSyncRetryClick,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Section 2: Needs Attention (sync failures are represented only by the top-bar pill)
        if (displayExceptions.isNotEmpty() || !hasSyncIssue) {
            item(key = "needs_attention_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Needs Attention",
                            style = CarefluxTheme.typography.sectionTitle,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            text = "Actionable exceptions requiring immediate intervention",
                            style = CarefluxTheme.typography.helperText,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                    if (displayExceptions.size > 2) {
                        TextButton(
                            onClick = onViewAllOperationsClick,
                            modifier = Modifier
                                .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
                                .testTag("needs_attention_view_all")
                        ) {
                            Text(
                                text = "View all (${displayExceptions.size})",
                                style = CarefluxTheme.typography.buttonLabel,
                                color = CarefluxTheme.colors.primary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            if (displayExceptions.isEmpty()) {
                item(key = "needs_attention_empty") {
                    Card(
                        shape = CarefluxTheme.shapes.card,
                        colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("needs_attention_empty_card")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(CarefluxTheme.spacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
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
                            Column {
                                Text(
                                    text = "Nothing needs your attention right now",
                                    style = CarefluxTheme.typography.cardTitle,
                                    fontWeight = FontWeight.Medium,
                                    color = CarefluxTheme.colors.onSurface
                                )
                                Text(
                                    text = "No actionable exceptions detected.",
                                    style = CarefluxTheme.typography.helperText,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            } else {
                items(
                    items = displayExceptions.take(2),
                    key = { "exc_${it.rank}_${it.exceptionData.whatHappened.take(20)}" }
                ) { exceptionItem ->
                    OperationalExceptionCard(
                        exception = exceptionItem.exceptionData,
                        onPrimaryAction = exceptionItem.onAction,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Section 3: Quick Actions (Exact 4 actions in compact horizontal shelf)
        item(key = "quick_actions_shelf") {
            Column(verticalArrangement = Arrangement.spacedBy(CarefluxTheme.spacing.xs)) {
                Text(
                    text = "Quick Actions",
                    style = CarefluxTheme.typography.sectionTitle,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurface
                )
                Text(
                    text = "Standard pharmacy counter and shelf workflows",
                    style = CarefluxTheme.typography.helperText,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("quick_actions_row"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HomeQuickActionButton(
                        title = "New Sale",
                        icon = Icons.Filled.PointOfSale,
                        onClick = onNewSaleClick,
                        modifier = Modifier.weight(1f),
                        testTag = "quick_action_new_sale"
                    )
                    HomeQuickActionButton(
                        title = "Search",
                        icon = Icons.Filled.Search,
                        onClick = onSearchCatalogClick,
                        modifier = Modifier.weight(1f),
                        testTag = "quick_action_search_catalog"
                    )
                    HomeQuickActionButton(
                        title = "Log Temp",
                        icon = Icons.Filled.AcUnit,
                        onClick = onLogTempClick,
                        modifier = Modifier.weight(1f),
                        testTag = "quick_action_log_temp"
                    )
                    HomeQuickActionButton(
                        title = "Add Patient",
                        icon = Icons.Filled.PersonAdd,
                        onClick = onAddPatientClick,
                        modifier = Modifier.weight(1f),
                        testTag = "quick_action_add_patient"
                    )
                }
            }
        }

        // Section 4: My Work Queue (Max 3)
        item(key = "my_work_header") {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "My Work",
                    style = CarefluxTheme.typography.sectionTitle,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurface
                )
                Text(
                    text = "Pending tasks assigned to you or ready to claim",
                    style = CarefluxTheme.typography.helperText,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }
        }

        if (myWorkTasks.isEmpty()) {
            item(key = "my_work_empty") {
                Card(
                    shape = CarefluxTheme.shapes.card,
                    colors = CardDefaults.cardColors(
                        containerColor = CarefluxTheme.colors.surface
                    ),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("my_work_empty_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(CarefluxTheme.spacing.md),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "No pending tasks assigned to you.",
                            style = CarefluxTheme.typography.cardTitle,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        val unassignedCount = operationTasks.count { !it.isCompleted && it.assignedToUid.isNullOrEmpty() }
                        if (unassignedCount > 0) {
                            Text(
                                text = "There are $unassignedCount unassigned task(s) available in the Operations Center pool.",
                                style = CarefluxTheme.typography.helperText,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                            CarefluxSecondaryButton(
                                text = "Browse Unassigned Tasks",
                                onClick = onViewAllOperationsClick,
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .testTag("my_work_browse_unassigned")
                            )
                        } else {
                            Text(
                                text = "The branch task board is clear. All operational assignments are up to date.",
                                style = CarefluxTheme.typography.helperText,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        } else {
            items(
                items = myWorkTasks,
                key = { "task_${it.id}" }
            ) { task ->
                val isBeingClaimed = claimingTaskIds.contains(task.id)
                CarefluxTaskCard(
                    task = task,
                    currentUserId = currentUserId,
                    isUnassigned = task.assignedToUid.isNullOrEmpty(),
                    isTaskBeingClaimed = isBeingClaimed,
                    displayAssignee = if (task.assignedToUid == currentUserId) "You" else (task.assignedToName ?: "Unassigned"),
                    onClaimClick = { onTaskClaimClick(task) },
                    onActionClick = { onTaskActionClick(task) },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item(key = "my_work_footer_action") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CarefluxGhostButton(
                        text = "View all operations tasks",
                        icon = Icons.AutoMirrored.Filled.ArrowForward,
                        onClick = onViewAllOperationsClick,
                        modifier = Modifier.testTag("my_work_view_all_footer")
                    )
                }
            }
        }

        // Section 5: Operational Pulse (Secondary Metrics)
        item(key = "operational_pulse_section") {
            Column(verticalArrangement = Arrangement.spacedBy(CarefluxTheme.spacing.xs)) {
                Text(
                    text = "Operational Pulse",
                    style = CarefluxTheme.typography.sectionTitle,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurface
                )
                Text(
                    text = "Secondary branch cadence and compliance indicators",
                    style = CarefluxTheme.typography.helperText,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("operational_pulse_row"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OperationalPulseCard(
                        title = "Today's Dispenses",
                        value = todaySalesCount.toString(),
                        caption = "Completed transactions",
                        icon = Icons.Filled.ReceiptLong,
                        onClick = { onNavigateToTab("analytics", null) },
                        modifier = Modifier.weight(1f),
                        testTag = "pulse_dispenses"
                    )
                    OperationalPulseCard(
                        title = "Refills Due Today",
                        value = refillsDueTodayCount.toString(),
                        caption = "Scheduled care",
                        icon = Icons.Filled.EventRepeat,
                        onClick = { onNavigateToTab("customers", null) },
                        modifier = Modifier.weight(1f),
                        testTag = "pulse_refills"
                    )
                    val compliancePct = calculateCycleCountCompliancePct(reconciled14DaysRatio)
                    OperationalPulseCard(
                        title = "Cycle Count",
                        value = "$compliancePct%",
                        caption = "14-day compliance",
                        icon = Icons.Filled.Speed,
                        onClick = { onNavigateToTab("inventory", null) },
                        modifier = Modifier.weight(1f),
                        testTag = "pulse_compliance"
                    )
                }
            }
        }
    }
}

/**
 * Compact, accessible 48dp quick action button for the operational shelf.
 */
@Composable
private fun HomeQuickActionButton(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "home_quick_action"
) {
    Surface(
        onClick = onClick,
        shape = CarefluxTheme.shapes.card,
        color = CarefluxTheme.colors.surface,
        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
        shadowElevation = 0.dp,
        modifier = modifier
            .defaultMinSize(minHeight = 56.dp, minWidth = 48.dp)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = CarefluxTheme.colors.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = title,
                style = CarefluxTheme.typography.metadata,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Subtle secondary operational pulse card for cadence monitoring.
 */
@Composable
private fun OperationalPulseCard(
    title: String,
    value: String,
    caption: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "pulse_card"
) {
    Card(
        shape = CarefluxTheme.shapes.card,
        colors = CardDefaults.cardColors(
            containerColor = CarefluxTheme.colors.surface
        ),
        border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant.copy(alpha = 0.6f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = modifier
            .defaultMinSize(minHeight = 56.dp)
            .clickable(
                role = Role.Button,
                onClick = onClick,
                onClickLabel = "$title: $value"
            )
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CarefluxTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = title,
                    style = CarefluxTheme.typography.helperText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.8f),
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = value,
                style = CarefluxTheme.typography.cardTitle,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurface
            )
            Text(
                text = caption,
                style = CarefluxTheme.typography.metadata,
                fontSize = 10.sp,
                color = CarefluxTheme.colors.onSurfaceVariant.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// =========================================================================
// Pure Deterministic Home & Cockpit Decision Logic
// =========================================================================

data class PrioritizedHomeException(
    val rank: Int,
    val exceptionData: OperationalExceptionData,
    val onAction: () -> Unit = {}
)

fun deriveQualifyingExceptions(
    syncState: PharmacyViewModel.SyncState,
    syncFailureCount: Int = 0,
    syncFailureMessage: String? = null,
    operationTasks: List<OperationTask>,
    inventoryItems: List<com.example.data.InventoryItem>,
    nowMs: Long = System.currentTimeMillis(),
    onSyncRetryClick: () -> Unit = {},
    onNavigateToTab: (tab: String, subTab: String?) -> Unit = { _, _ -> },
    onTaskActionClick: (OperationTask) -> Unit = {}
): List<PrioritizedHomeException> {
    val list = mutableListOf<PrioritizedHomeException>()

    // Priority 1: Cloud Sync Failure
    // The shell's durable outbox count is authoritative for persisted sync failures.
    // Keep this actionable card complementary to the top connectivity banner: the banner
    // communicates global status, while Needs Attention describes the work to clear.
    if (syncState is PharmacyViewModel.SyncState.Error || syncFailureCount > 0) {
        val durableFailure = syncFailureCount > 0
        val errorMsg = syncFailureMessage
            ?.takeIf { it.isNotBlank() }
            ?: (syncState as? PharmacyViewModel.SyncState.Error)?.message.orEmpty()
        val whatHappened = if (durableFailure) {
            val noun = if (syncFailureCount == 1) "change needs" else "changes need"
            "$syncFailureCount $noun synchronization."
        } else {
            "Cloud synchronization failed: ${errorMsg.ifBlank { "The changes could not be synchronized." }}"
        }
        val whatShouldIDo = if (durableFailure) {
            "Retry synchronization to clear the failed changes."
        } else {
            "Retry synchronization and review the error if it continues."
        }
        list.add(
            PrioritizedHomeException(
                rank = 1,
                exceptionData = OperationalExceptionData(
                    type = OperationalExceptionType.SYNC_FAILURE,
                    whatHappened = whatHappened,
                    whatShouldIDo = whatShouldIDo,
                    primaryActionLabel = "Retry Sync"
                ),
                onAction = onSyncRetryClick
            )
        )
    }

    // Priority 2: Tasks requiring Manager Approval
    val approvalTask = operationTasks.firstOrNull {
        !it.isApproved && !it.verifiedBy.isNullOrBlank()
    }
    if (approvalTask != null) {
        list.add(
            PrioritizedHomeException(
                rank = 2,
                exceptionData = OperationalExceptionData(
                    type = OperationalExceptionType.APPROVAL_REQUIRED,
                    whatHappened = approvalTask.title,
                    whatShouldIDo = "Verification completed. Awaiting supervisor approval.",
                    primaryActionLabel = "Review Task"
                ),
                onAction = { onNavigateToTab("operations", "task_queue") }
            )
        )
    }

    // Priority 3: Critical Urgency tasks
    val criticalTask = operationTasks.firstOrNull {
        !it.isCompleted && it.urgency.equals("CRITICAL", ignoreCase = true) && it.id != approvalTask?.id
    }
    if (criticalTask != null) {
        list.add(
            PrioritizedHomeException(
                rank = 3,
                exceptionData = OperationalExceptionData(
                    type = OperationalExceptionType.UNASSIGNED_TASK,
                    whatHappened = criticalTask.title,
                    whatShouldIDo = criticalTask.description.ifBlank { "Immediate staff resolution required." },
                    primaryActionLabel = "Act on Task"
                ),
                onAction = { onTaskActionClick(criticalTask) }
            )
        )
    }

    // Priority 4: Overdue Tasks
    val overdueTask = operationTasks.firstOrNull {
        !it.isCompleted && (it.dueTimestamp ?: 0L) > 0L && (it.dueTimestamp ?: 0L) < nowMs &&
        it.id != approvalTask?.id && it.id != criticalTask?.id
    }
    if (overdueTask != null) {
        list.add(
            PrioritizedHomeException(
                rank = 4,
                exceptionData = OperationalExceptionData(
                    type = OperationalExceptionType.OVERDUE_TASK,
                    whatHappened = "Overdue: ${overdueTask.title}",
                    whatShouldIDo = "Task has passed its target operational deadline.",
                    primaryActionLabel = "Resolve Now"
                ),
                onAction = { onTaskActionClick(overdueTask) }
            )
        )
    }

    // Priority 5: Stockout (Stock Quantity strictly zero or less)
    val stockoutItem = inventoryItems.firstOrNull { it.stockQuantity <= 0 }
    if (stockoutItem != null) {
        list.add(
            PrioritizedHomeException(
                rank = 5,
                exceptionData = OperationalExceptionData(
                    type = OperationalExceptionType.STOCKOUT,
                    whatHappened = "${stockoutItem.name} is out of stock (0 units).",
                    whatShouldIDo = "Review replenishment status in inventory.",
                    affectedItem = stockoutItem.name,
                    primaryActionLabel = "Review Stock"
                ),
                onAction = { onNavigateToTab("inventory", null) }
            )
        )
    }

    list.sortBy { it.rank }
    return list
}

fun deriveMyWorkTasks(
    operationTasks: List<OperationTask>,
    currentUserId: String?
): List<OperationTask> {
    val incomplete = operationTasks.filter { !it.isCompleted }
    val assignedToMe = incomplete.filter { !it.assignedToUid.isNullOrEmpty() && it.assignedToUid == currentUserId }
    val claimableUrgent = incomplete.filter {
        it.assignedToUid.isNullOrEmpty() && (
            it.urgency.equals("CRITICAL", ignoreCase = true) ||
            it.urgency.equals("HIGH", ignoreCase = true)
        )
    }
    return (assignedToMe + claimableUrgent).distinctBy { it.id }.take(3)
}

fun calculateTodaySalesCount(
    saleTransactions: List<com.example.data.SaleTransaction>,
    startOfDay: Long
): Int {
    return saleTransactions.count { it.createdAt >= startOfDay }
}

fun calculateRefillsDueTodayCount(
    customerMeds: List<com.example.data.CustomerMedication>,
    startOfDay: Long,
    endOfDay: Long
): Int {
    return customerMeds.count {
        it.nextRefillDate in startOfDay..endOfDay
    }
}

fun calculateCycleCountCompliancePct(
    reconciled14DaysRatio: Float
): Int {
    return (reconciled14DaysRatio * 100).toInt().coerceIn(0, 100)
}

fun deriveFallbackConnectivityState(
    isOnline: Boolean,
    syncState: PharmacyViewModel.SyncState,
    lastSyncedTime: Long,
    pendingCount: Int = 0,
    failedCount: Int = 0,
    outboxErrorMessage: String? = null
): ConnectivityState {
    val mode = resolveConnectivityMode(
        isOnline = isOnline,
        isSyncing = syncState is PharmacyViewModel.SyncState.Syncing,
        hasSyncError = syncState is PharmacyViewModel.SyncState.Error,
        pendingCount = pendingCount,
        failedCount = failedCount
    )
    return ConnectivityState(
        mode = mode,
        pendingCount = pendingCount,
        failedCount = failedCount,
        lastSyncedTime = lastSyncedTime,
        errorMessage = if (syncState is PharmacyViewModel.SyncState.Error) {
            syncState.message
        } else {
            outboxErrorMessage
        }
    )
}

