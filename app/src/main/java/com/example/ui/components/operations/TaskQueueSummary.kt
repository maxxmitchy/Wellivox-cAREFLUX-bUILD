package com.example.ui.components.operations

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CarefluxTheme

data class TaskQueueCounts(
    val allCount: Int = 0,
    val myTasksCount: Int = 0,
    val unassignedCount: Int = 0,
    val verificationCount: Int = 0,
    val overdueCount: Int = 0
)

/**
 * Filter and summary bar for operational task queues.
 */
@Composable
fun TaskQueueSummaryBar(
    counts: TaskQueueCounts,
    selectedFilter: String,
    onFilterSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "task_queue_summary_bar"
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 4.dp)
            .testTag(testTag)
    ) {
        TaskCounterChip(
            label = "All",
            count = counts.allCount,
            isSelected = selectedFilter == "all",
            onClick = { onFilterSelected("all") },
            testTag = "${testTag}_all"
        )

        TaskCounterChip(
            label = "My Tasks",
            count = counts.myTasksCount,
            isSelected = selectedFilter == "my_tasks",
            onClick = { onFilterSelected("my_tasks") },
            badgeColor = CarefluxTheme.colors.primary,
            testTag = "${testTag}_my_tasks"
        )

        TaskCounterChip(
            label = "Unassigned",
            count = counts.unassignedCount,
            isSelected = selectedFilter == "unassigned",
            onClick = { onFilterSelected("unassigned") },
            badgeColor = if (counts.unassignedCount > 0) CarefluxTheme.colors.warning else null,
            testTag = "${testTag}_unassigned"
        )

        TaskCounterChip(
            label = "Verification",
            count = counts.verificationCount,
            isSelected = selectedFilter == "verification",
            onClick = { onFilterSelected("verification") },
            badgeColor = if (counts.verificationCount > 0) CarefluxTheme.colors.taskAwaitingVerification else null,
            testTag = "${testTag}_verification"
        )

        if (counts.overdueCount > 0) {
            TaskCounterChip(
                label = "Overdue",
                count = counts.overdueCount,
                isSelected = selectedFilter == "overdue",
                onClick = { onFilterSelected("overdue") },
                badgeColor = CarefluxTheme.colors.error,
                testTag = "${testTag}_overdue"
            )
        }
    }
}

@Composable
fun TaskCounterChip(
    label: String,
    count: Int,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeColor: Color? = null,
    testTag: String = "task_counter_chip"
) {
    val chipBg = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.surface
    val chipBorder = if (isSelected) CarefluxTheme.colors.primary else CarefluxTheme.colors.outlineVariant
    val textColor = if (isSelected) CarefluxTheme.colors.onPrimary else CarefluxTheme.colors.onSurface

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .defaultMinSize(minHeight = CarefluxTheme.spacing.minTouchTarget)
            .clip(CarefluxTheme.shapes.chipPill)
            .background(chipBg)
            .border(1.dp, chipBorder, CarefluxTheme.shapes.chipPill)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag(testTag)
    ) {
        Text(
            text = label,
            style = CarefluxTheme.typography.bodySecondary,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor
        )
        Spacer(modifier = Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .clip(CarefluxTheme.shapes.badge)
                .background(
                    if (isSelected) CarefluxTheme.colors.surface.copy(alpha = 0.25f)
                    else badgeColor ?: CarefluxTheme.colors.secondaryContainer
                )
                .padding(horizontal = 5.dp, vertical = 1.dp)
        ) {
            Text(
                text = count.toString(),
                style = CarefluxTheme.typography.taskStatus,
                fontWeight = FontWeight.SemiBold,
                color = if (isSelected) CarefluxTheme.colors.onPrimary else if (badgeColor != null) Color.White else CarefluxTheme.colors.onSurfaceVariant
            )
        }
    }
}
