package com.example.ui.operations

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.OperationTask
import com.example.ui.PharmacyViewModel
import com.example.ui.components.operations.CarefluxTaskCard
import com.example.ui.components.operations.TaskQueueCounts
import com.example.ui.components.operations.TaskQueueSummaryBar
import com.example.ui.components.operations.requiresVerification
import com.example.ui.theme.AppThemeManager
import com.example.ui.theme.CarefluxTheme
import com.example.ui.theme.TealPrimary

/**
 * Dedicated Operations Task Queue:
 * Comprehensive task management with filters, sorting, search,
 * manager live delegation, and deep-link highlight resolution.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OperationsTaskQueueView(
    tasks: List<OperationTask>,
    activeStaffName: String,
    currentUserId: String?,
    isManager: Boolean,
    staffList: List<Map<String, Any>>,
    highlightTaskId: Long?,
    viewModel: PharmacyViewModel,
    isBranchAssigned: Boolean,
    onClaimTask: (OperationTask) -> Unit,
    onVerifyComplianceTask: (OperationTask) -> Unit,
    onApproveTask: (OperationTask) -> Unit,
    onDeleteTask: (OperationTask) -> Unit,
    onClearHighlight: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var selectedFilterKey by remember { mutableStateOf("all") } // all, my_tasks, unassigned, verification, overdue, resolved
    var sortMode by remember { mutableIntStateOf(0) } // 0 = Latest First, 1 = Urgency Priority, 2 = Near Due / SLA
    var searchQuery by remember { mutableStateOf("") }
    var showCreatorForm by remember { mutableStateOf(false) }

    val now = remember { System.currentTimeMillis() }

    // Calculate counts for Summary Bar
    val counts = remember(tasks, activeStaffName, currentUserId, now) {
        val open = tasks.filter { !it.isCompleted }
        TaskQueueCounts(
            allCount = open.size,
            myTasksCount = open.count {
                it.assignedToName?.equals(activeStaffName, ignoreCase = true) == true ||
                    (!it.assignedToUid.isNullOrEmpty() && it.assignedToUid == currentUserId)
            },
            unassignedCount = open.count {
                it.assignedToName.isNullOrBlank() || it.assignedToName == "All Staff" || it.assignedToUid.isNullOrEmpty()
            },
            verificationCount = open.count { it.requiresVerification },
            overdueCount = open.count { it.dueTimestamp != null && it.dueTimestamp < now }
        )
    }

    // Filter tasks
    val filteredTasks = remember(tasks, selectedFilterKey, searchQuery, activeStaffName, currentUserId, now) {
        var list = when (selectedFilterKey) {
            "my_tasks" -> tasks.filter {
                !it.isCompleted && (it.assignedToName?.equals(activeStaffName, ignoreCase = true) == true ||
                    (!it.assignedToUid.isNullOrEmpty() && it.assignedToUid == currentUserId))
            }
            "unassigned" -> tasks.filter {
                !it.isCompleted && (it.assignedToName.isNullOrBlank() || it.assignedToName == "All Staff" || it.assignedToUid.isNullOrEmpty())
            }
            "verification" -> tasks.filter { !it.isCompleted && it.requiresVerification }
            "overdue" -> tasks.filter { !it.isCompleted && it.dueTimestamp != null && it.dueTimestamp < now }
            "resolved" -> tasks.filter { it.isCompleted }
            else -> tasks.filter { !it.isCompleted }
        }

        if (searchQuery.isNotBlank()) {
            val q = searchQuery.trim().lowercase()
            list = list.filter {
                it.title.lowercase().contains(q) ||
                    it.description.lowercase().contains(q) ||
                    (it.assignedToName?.lowercase()?.contains(q) == true) ||
                    it.category.lowercase().contains(q)
            }
        }
        list
    }

    // Sort tasks
    val sortedTasks = remember(filteredTasks, sortMode) {
        when (sortMode) {
            1 -> filteredTasks.sortedWith(
                compareByDescending<OperationTask> {
                    when (it.urgency.uppercase()) {
                        "CRITICAL" -> 4
                        "HIGH" -> 3
                        "MEDIUM" -> 2
                        else -> 1
                    }
                }.thenByDescending { it.createdAt }
            )
            2 -> filteredTasks.sortedWith(
                compareBy<OperationTask> { it.dueTimestamp ?: Long.MAX_VALUE }
                    .thenByDescending { it.createdAt }
            )
            else -> filteredTasks.sortedByDescending { it.createdAt }
        }
    }

    val listState = rememberLazyListState()

    // Auto-scroll to highlighted task
    LaunchedEffect(highlightTaskId, sortedTasks) {
        if (highlightTaskId != null && highlightTaskId > 0L) {
            val idx = sortedTasks.indexOfFirst { it.id.toLong() == highlightTaskId }
            if (idx >= 0) {
                listState.animateScrollToItem(idx)
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .testTag("operations_task_queue_view"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // --- 1. Search & Filter Bar ---
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Search field
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search tasks by title, category, assignee...", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search", modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CarefluxTheme.colors.primary,
                        unfocusedBorderColor = CarefluxTheme.colors.outlineVariant
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("task_queue_search_input")
                )

                // Task Queue Summary & Filter Bar
                TaskQueueSummaryBar(
                    counts = counts,
                    selectedFilter = selectedFilterKey,
                    onFilterSelected = { selectedFilterKey = it },
                    testTag = "task_queue_filter_bar"
                )

                // Sort Options & Resolved Toggle Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Sort,
                            contentDescription = "Sort order",
                            tint = CarefluxTheme.colors.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            "Sort:",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )

                        val sortOptions = listOf(
                            0 to "⏱️ Latest",
                            1 to "🚨 Priority",
                            2 to "⏳ SLA / Due"
                        )

                        sortOptions.forEach { (modeId, label) ->
                            val isSelected = sortMode == modeId
                            Surface(
                                onClick = { sortMode = modeId },
                                shape = RoundedCornerShape(6.dp),
                                color = if (isSelected) TealPrimary.copy(alpha = 0.15f) else Color.Transparent,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) TealPrimary else CarefluxTheme.colors.outlineVariant
                                )
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    if (isSelected) {
                                        Box(
                                            modifier = Modifier
                                                .size(5.dp)
                                                .clip(CircleShape)
                                                .background(TealPrimary)
                                        )
                                    }
                                    Text(
                                        text = label,
                                        fontSize = 10.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) TealPrimary else CarefluxTheme.colors.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    // Resolved history button
                    val isResolvedActive = selectedFilterKey == "resolved"
                    Surface(
                        onClick = {
                            selectedFilterKey = if (isResolvedActive) "all" else "resolved"
                        },
                        shape = RoundedCornerShape(6.dp),
                        color = if (isResolvedActive) CarefluxTheme.colors.primary.copy(alpha = 0.15f) else Color.Transparent,
                        border = BorderStroke(1.dp, if (isResolvedActive) CarefluxTheme.colors.primary else CarefluxTheme.colors.outlineVariant),
                        modifier = Modifier.padding(start = 6.dp).testTag("filter_resolved_btn")
                    ) {
                        Text(
                            text = if (isResolvedActive) "✓ Showing Resolved" else "Resolved",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isResolvedActive) CarefluxTheme.colors.primary else CarefluxTheme.colors.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // --- 2. Manager's Live Task Dispatch Form ---
        if (isManager) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = TealPrimary.copy(alpha = 0.08f)),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, TealPrimary.copy(alpha = 0.3f)),
                    modifier = Modifier.fillMaxWidth().testTag("manager_task_dispatch_card")
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showCreatorForm = !showCreatorForm },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.AddCircle, contentDescription = null, tint = TealPrimary)
                                Text(
                                    text = "Delegate Operational Task",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Icon(
                                imageVector = if (showCreatorForm) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = TealPrimary
                            )
                        }

                        AnimatedVisibility(visible = showCreatorForm) {
                            var selectedCategory by remember { mutableStateOf("Patient Engagement") }
                            var selectedTemplate by remember { mutableStateOf("Select Task Theme Action") }
                            var selectedAssigneeName by remember { mutableStateOf("All Staff") }
                            var selectedAssigneeUid by remember { mutableStateOf("") }
                            var customInstructions by remember { mutableStateOf("") }
                            var urgencyLevel by remember { mutableStateOf("Medium") }

                            var catDropdownExp by remember { mutableStateOf(false) }
                            var templateDropdownExp by remember { mutableStateOf(false) }
                            var staffDropdownExp by remember { mutableStateOf(false) }
                            var urgencyDropdownExp by remember { mutableStateOf(false) }

                            val categoriesAndTemplates = mapOf(
                                "Patient Engagement" to listOf(
                                    "Register New Patient",
                                    "Send Welcome Message",
                                    "48-Hour Follow-Up",
                                    "7-Day Follow-Up",
                                    "Confirm Medication Adherence",
                                    "Contact Inactive Patient",
                                    "Confirm Symptom Improvement"
                                ),
                                "Revenue & Retention" to listOf(
                                    "Send Refill Reminder",
                                    "Recover Missed Refill Patient",
                                    "Product Availability Follow-Up"
                                ),
                                "Clinical Intelligence" to listOf(
                                    "Record BP Reading",
                                    "Record Blood Sugar Reading",
                                    "Verify Prescription Completion",
                                    "Record Disease Condition",
                                    "Upload Patient Outcome",
                                    "Report Adverse Drug Reaction"
                                ),
                                "Growth & Compliance" to listOf(
                                    "Register Referral",
                                    "Collect Testimonial",
                                    "Shelf Audit Check",
                                    "Temperature Verification Check"
                                )
                            )

                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(top = 12.dp)
                            ) {
                                // Category Picker
                                Box {
                                    OutlinedButton(
                                        onClick = { catDropdownExp = true },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("Category: $selectedCategory", fontSize = 12.sp)
                                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = TealPrimary)
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = catDropdownExp,
                                        onDismissRequest = { catDropdownExp = false }
                                    ) {
                                        categoriesAndTemplates.keys.forEach { cat ->
                                            DropdownMenuItem(
                                                text = { Text(cat, fontSize = 13.sp) },
                                                onClick = {
                                                    selectedCategory = cat
                                                    selectedTemplate = "Select Task Theme Action"
                                                    catDropdownExp = false
                                                }
                                            )
                                        }
                                    }
                                }

                                // Task Action Template Picker
                                Box {
                                    OutlinedButton(
                                        onClick = { templateDropdownExp = true },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("Action: $selectedTemplate", fontSize = 12.sp)
                                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = TealPrimary)
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = templateDropdownExp,
                                        onDismissRequest = { templateDropdownExp = false }
                                    ) {
                                        categoriesAndTemplates[selectedCategory]?.forEach { action ->
                                            DropdownMenuItem(
                                                text = { Text(action, fontSize = 13.sp) },
                                                onClick = {
                                                    selectedTemplate = action
                                                    templateDropdownExp = false
                                                }
                                            )
                                        }
                                    }
                                }

                                // Assignee Selector
                                Box {
                                    OutlinedButton(
                                        onClick = { staffDropdownExp = true },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("Assign To: $selectedAssigneeName", fontSize = 12.sp)
                                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = TealPrimary)
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = staffDropdownExp,
                                        onDismissRequest = { staffDropdownExp = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("All Staff / Broadcast", fontSize = 13.sp) },
                                            onClick = {
                                                selectedAssigneeName = "All Staff"
                                                selectedAssigneeUid = ""
                                                staffDropdownExp = false
                                            }
                                        )
                                        staffList.forEach { s ->
                                            val nameStr = s["displayName"]?.toString() ?: "Staff Pharmacist"
                                            val uIdStr = s["uid"]?.toString() ?: ""
                                            val roleStr = s["role"]?.toString() ?: "Staff"
                                            DropdownMenuItem(
                                                text = { Text("$nameStr ($roleStr)", fontSize = 13.sp) },
                                                onClick = {
                                                    selectedAssigneeName = nameStr
                                                    selectedAssigneeUid = uIdStr
                                                    staffDropdownExp = false
                                                }
                                            )
                                        }
                                    }
                                }

                                // Urgency Picker
                                Box {
                                    OutlinedButton(
                                        onClick = { urgencyDropdownExp = true },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("Urgency: $urgencyLevel", fontSize = 12.sp)
                                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = TealPrimary)
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = urgencyDropdownExp,
                                        onDismissRequest = { urgencyDropdownExp = false }
                                    ) {
                                        listOf("High", "Medium", "Low").forEach { urg ->
                                            DropdownMenuItem(
                                                text = { Text(urg, fontSize = 13.sp) },
                                                onClick = {
                                                    urgencyLevel = urg
                                                    urgencyDropdownExp = false
                                                }
                                            )
                                        }
                                    }
                                }

                                // Custom Instructions
                                OutlinedTextField(
                                    value = customInstructions,
                                    onValueChange = { customInstructions = it },
                                    label = { Text("Instructions / Comments") },
                                    placeholder = { Text("Special requirements or context details...", color = AppThemeManager.slateTextMedium) },
                                    modifier = Modifier.fillMaxWidth(),
                                    minLines = 2,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = TealPrimary,
                                        unfocusedBorderColor = AppThemeManager.unfocusedTextFieldBorder,
                                        focusedLabelColor = TealPrimary
                                    )
                                )

                                Button(
                                    onClick = {
                                        if (selectedTemplate == "Select Task Theme Action") {
                                            Toast.makeText(context, "Please select an operational action template.", Toast.LENGTH_SHORT).show()
                                            return@Button
                                        }
                                        val formattedDesc = "Assignee: $selectedAssigneeName | instructions: ${customInstructions.trim().ifBlank { "Standard operational protocol deployment." }}"
                                        viewModel.addOperationTask(
                                            title = selectedTemplate,
                                            description = formattedDesc,
                                            urgency = urgencyLevel,
                                            category = selectedCategory,
                                            assignedToName = selectedAssigneeName,
                                            assignedToUid = selectedAssigneeUid
                                        )
                                        Toast.makeText(context, "Task assigned in real-time!", Toast.LENGTH_SHORT).show()
                                        selectedTemplate = "Select Task Theme Action"
                                        customInstructions = ""
                                        showCreatorForm = false
                                    },
                                    modifier = Modifier.align(Alignment.End).testTag("btn_dispatch_task"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = TealPrimary,
                                        contentColor = Color.Black
                                    )
                                ) {
                                    Icon(Icons.Default.SendToMobile, contentDescription = null, tint = Color.Black)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Dispatch Task", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        // --- 3. Task List Content ---
        if (!isBranchAssigned) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.3f)),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).testTag("task_queue_unassigned_state")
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
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "Branch Identity Unavailable",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            text = "Select an active branch to dispatch and manage operational task queues.",
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        } else if (sortedTasks.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surfaceVariant.copy(alpha = 0.3f)),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CarefluxTheme.colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).testTag("task_queue_empty_state")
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
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = if (searchQuery.isNotBlank()) "No Matching Tasks" else "No Tasks in this Queue",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Text(
                            text = if (searchQuery.isNotBlank()) {
                                "No operational tasks match '$searchQuery'. Try adjusting your query or resetting the filter."
                            } else {
                                "There are no operational tasks currently in the '${selectedFilterKey.replace("_", " ")}' view."
                            },
                            fontSize = 11.sp,
                            color = CarefluxTheme.colors.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(sortedTasks, key = { it.id }) { task ->
                val isTargeted = highlightTaskId != null && task.id.toLong() == highlightTaskId

                CarefluxTaskCard(
                    task = task,
                    currentUserId = currentUserId,
                    isHighlighted = isTargeted,
                    isUserSupervisor = isManager,
                    onClaimClick = onClaimTask,
                    onVerifyComplianceClick = onVerifyComplianceTask,
                    onApproveClick = onApproveTask,
                    onDeleteClick = if (isManager) onDeleteTask else null,
                    onClearHighlight = onClearHighlight,
                    testTag = "task_queue_card_${task.id}"
                )
            }
        }
    }
}
