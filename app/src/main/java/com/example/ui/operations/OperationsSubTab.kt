package com.example.ui.operations

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * First-class destinations for the Careflux Operations Workspace:
 * - OVERVIEW: Concise operational landing surface answering what needs attention
 * - MY_WORK: Tasks claimed by or assigned directly to the active user
 * - TASK_QUEUE: The full operational queue with filters and sorting
 * - EXCEPTIONS: Operational exceptions requiring intervention
 * - AUDITS: Cold-chain and cycle-count verification audits
 */
enum class OperationsSubTab(val tabId: String, val title: String, val icon: ImageVector) {
    OVERVIEW("overview", "Overview", Icons.Default.Dashboard),
    MY_WORK("my_work", "My Work", Icons.Default.Person),
    TASK_QUEUE("task_queue", "Task Queue", Icons.Default.FormatListBulleted),
    EXCEPTIONS("exceptions", "Exceptions", Icons.Default.Warning),
    CUSTOMER_ORDERS("customer_orders", "Customer Orders", Icons.Default.ShoppingCart),
    AUDITS("audits", "Audits", Icons.Default.FactCheck);

    val id: String get() = tabId
    val label: String get() = title
}
