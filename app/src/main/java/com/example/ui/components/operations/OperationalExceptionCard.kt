package com.example.ui.components.operations

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CrisisAlert
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Payment
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.ProductionQuantityLimits
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.automirrored.filled.Rule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxDestructiveButton
import com.example.ui.components.controls.CarefluxWarningButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.theme.CarefluxTheme

enum class OperationalExceptionType {
    LOW_STOCK,
    STOCKOUT,
    EXPIRING_STOCK,
    EXPIRED_STOCK,
    COLD_CHAIN_EXCURSION,
    SYNC_DELAY,
    SYNC_FAILURE,
    PAYMENT_DISCREPANCY,
    RECONCILIATION_GAP,
    CLINICAL_REVIEW_REQUIRED,
    CLINICAL_CRITICAL,
    APPROVAL_REQUIRED,
    AUTHORIZATION_REQUIRED,
    COMMUNICATION_FAILED,
    UNASSIGNED_TASK,
    OVERDUE_TASK
}

data class OperationalExceptionData(
    val type: OperationalExceptionType,
    val whatHappened: String,
    val whatShouldIDo: String,
    val affectedItem: String? = null,
    val severity: String? = null,
    val primaryActionLabel: String = "Take Action",
    val secondaryActionLabel: String? = null
)

/**
 * Operational Exception Card answering:
 * 1. "What happened?"
 * 2. "What should I do?"
 */
@Composable
fun OperationalExceptionCard(
    exception: OperationalExceptionData,
    onPrimaryAction: () -> Unit,
    onSecondaryAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    testTag: String = "operational_exception_card",
    compact: Boolean = false
) {
    var showDetails by remember(exception, testTag) { mutableStateOf(false) }

    // Action links use semantic foreground colors with strong contrast in both themes,
    // rather than applying the brand teal to every kind of exception.
    val actionColor = when (exception.type) {
        OperationalExceptionType.STOCKOUT,
        OperationalExceptionType.EXPIRED_STOCK,
        OperationalExceptionType.COLD_CHAIN_EXCURSION,
        OperationalExceptionType.SYNC_FAILURE,
        OperationalExceptionType.CLINICAL_CRITICAL,
        OperationalExceptionType.OVERDUE_TASK -> CarefluxTheme.colors.onErrorContainer

        OperationalExceptionType.LOW_STOCK,
        OperationalExceptionType.EXPIRING_STOCK,
        OperationalExceptionType.SYNC_DELAY,
        OperationalExceptionType.PAYMENT_DISCREPANCY,
        OperationalExceptionType.RECONCILIATION_GAP,
        OperationalExceptionType.APPROVAL_REQUIRED,
        OperationalExceptionType.COMMUNICATION_FAILED -> CarefluxTheme.colors.onWarningContainer

        OperationalExceptionType.CLINICAL_REVIEW_REQUIRED -> CarefluxTheme.colors.clinicalReview

        else -> CarefluxTheme.colors.onPrimaryContainer
    }

    val (icon, tintColor, containerColor, borderColor, categoryLabel) = when (exception.type) {
        OperationalExceptionType.STOCKOUT -> {
            val isCritical = exception.severity.equals("CRITICAL", ignoreCase = true)
            Quint(
                Icons.Filled.ProductionQuantityLimits,
                if (isCritical) CarefluxTheme.colors.error else CarefluxTheme.colors.warning,
                if (isCritical) CarefluxTheme.colors.errorContainer else CarefluxTheme.colors.warningContainer,
                if (isCritical) CarefluxTheme.colors.errorBorder else CarefluxTheme.colors.warningBorder,
                if (isCritical) "CRITICAL STOCKOUT" else "STOCKOUT"
            )
        }
        OperationalExceptionType.LOW_STOCK -> Quint(
            Icons.Filled.Warning,
            CarefluxTheme.colors.warning,
            CarefluxTheme.colors.warningContainer,
            CarefluxTheme.colors.warningBorder,
            "LOW STOCK WARNING"
        )
        OperationalExceptionType.EXPIRING_STOCK -> Quint(
            Icons.Filled.EventBusy,
            CarefluxTheme.colors.warning,
            CarefluxTheme.colors.warningContainer,
            CarefluxTheme.colors.warningBorder,
            "FEFO EXPIRY AUDIT"
        )
        OperationalExceptionType.EXPIRED_STOCK -> Quint(
            Icons.Filled.Block,
            CarefluxTheme.colors.error,
            CarefluxTheme.colors.errorContainer,
            CarefluxTheme.colors.errorBorder,
            "EXPIRED BATCH QUARANTINE"
        )
        OperationalExceptionType.COLD_CHAIN_EXCURSION -> Quint(
            Icons.Filled.AcUnit,
            CarefluxTheme.colors.error,
            CarefluxTheme.colors.errorContainer,
            CarefluxTheme.colors.errorBorder,
            "COLD-CHAIN TEMPERATURE ALERT"
        )
        OperationalExceptionType.CLINICAL_CRITICAL -> Quint(
            Icons.Filled.CrisisAlert,
            CarefluxTheme.colors.clinicalCritical,
            CarefluxTheme.colors.clinicalCriticalContainer,
            CarefluxTheme.colors.clinicalCriticalBorder,
            "CLINICAL CONTRAINDICATION"
        )
        OperationalExceptionType.CLINICAL_REVIEW_REQUIRED -> Quint(
            Icons.Filled.ReportProblem,
            CarefluxTheme.colors.clinicalReview,
            CarefluxTheme.colors.clinicalReviewContainer,
            CarefluxTheme.colors.clinicalReviewBorder,
            "CLINICAL REVIEW NEEDED"
        )
        OperationalExceptionType.SYNC_FAILURE -> Quint(
            Icons.Filled.CloudOff,
            CarefluxTheme.colors.error,
            CarefluxTheme.colors.errorContainer,
            CarefluxTheme.colors.errorBorder,
            "CLOUD SYNC RECONCILIATION"
        )
        OperationalExceptionType.SYNC_DELAY -> Quint(
            Icons.Filled.CloudOff,
            CarefluxTheme.colors.warning,
            CarefluxTheme.colors.warningContainer,
            CarefluxTheme.colors.warningBorder,
            "OUTBOX LATENCY"
        )
        OperationalExceptionType.PAYMENT_DISCREPANCY -> Quint(
            Icons.Filled.Payment,
            CarefluxTheme.colors.warning,
            CarefluxTheme.colors.warningContainer,
            CarefluxTheme.colors.warningBorder,
            "PAYMENT RECONCILIATION"
        )
        OperationalExceptionType.RECONCILIATION_GAP -> Quint(
            Icons.AutoMirrored.Filled.Rule,
            CarefluxTheme.colors.warning,
            CarefluxTheme.colors.warningContainer,
            CarefluxTheme.colors.warningBorder,
            "PHYSICAL COUNT VARIANCE"
        )
        OperationalExceptionType.APPROVAL_REQUIRED -> Quint(
            Icons.Filled.Lock,
            CarefluxTheme.colors.approvalRequired,
            CarefluxTheme.colors.approvalRequiredContainer,
            CarefluxTheme.colors.approvalRequiredBorder,
            "SUPERVISOR APPROVAL REQUIRED"
        )
        OperationalExceptionType.AUTHORIZATION_REQUIRED -> Quint(
            Icons.Filled.Security,
            CarefluxTheme.colors.authRequired,
            CarefluxTheme.colors.authRequiredContainer,
            CarefluxTheme.colors.authRequiredBorder,
            "ROLE AUTHORIZATION REQUIRED"
        )
        OperationalExceptionType.COMMUNICATION_FAILED -> Quint(
            Icons.Filled.NotificationsActive,
            CarefluxTheme.colors.warning,
            CarefluxTheme.colors.warningContainer,
            CarefluxTheme.colors.warningBorder,
            "CLIENT MESSAGING FAILED"
        )
        OperationalExceptionType.UNASSIGNED_TASK -> Quint(
            Icons.Filled.PersonAdd,
            CarefluxTheme.colors.primary,
            CarefluxTheme.colors.primaryContainer,
            CarefluxTheme.colors.outlineVariant,
            "UNASSIGNED ACTION"
        )
        OperationalExceptionType.OVERDUE_TASK -> Quint(
            Icons.Filled.Error,
            CarefluxTheme.colors.taskOverdue,
            CarefluxTheme.colors.taskOverdueContainer,
            CarefluxTheme.colors.taskOverdueBorder,
            "SLA BREACH / OVERDUE"
        )
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            // Compact Home attention cards share one fixed height across inventory,
            // SLA and task exceptions so the two-column row stays visually aligned.
            .then(if (compact) Modifier.height(196.dp) else Modifier)
            .clip(CarefluxTheme.shapes.card)
            .then(
                if (compact) Modifier.clickable(
                    role = Role.Button,
                    onClickLabel = "View full exception details"
                ) { showDetails = true } else Modifier
            )
            .border(1.5.dp, borderColor, CarefluxTheme.shapes.card)
            .testTag(testTag),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        shape = CarefluxTheme.shapes.card
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (compact) Modifier.fillMaxHeight() else Modifier)
                .padding(if (compact) 10.dp else 12.dp)
        ) {
            // Header Row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(if (compact) 28.dp else 32.dp)
                        .clip(CircleShape)
                        .background(tintColor.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tintColor,
                        modifier = Modifier.size(if (compact) 16.dp else 18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = categoryLabel,
                        style = CarefluxTheme.typography.taskStatus,
                        fontWeight = FontWeight.SemiBold,
                        color = tintColor,
                        letterSpacing = 0.3.sp,
                        maxLines = if (compact) 2 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!exception.affectedItem.isNullOrEmpty()) {
                        Text(
                            text = exception.affectedItem,
                            style = CarefluxTheme.typography.cardTitle,
                            fontWeight = FontWeight.SemiBold,
                            color = CarefluxTheme.colors.onSurface,
                            maxLines = if (compact) 2 else 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(if (compact) 6.dp else 8.dp))

            if (!compact) {
                Text(
                    text = "What happened?",
                    style = CarefluxTheme.typography.metadata,
                    fontWeight = FontWeight.SemiBold,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }
            Text(
                text = exception.whatHappened,
                style = CarefluxTheme.typography.body,
                color = CarefluxTheme.colors.onSurface,
                maxLines = if (compact) 3 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = if (compact) 6.dp else 8.dp)
            )

            if (!compact) {
                Text(
                    text = "What should I do?",
                    style = CarefluxTheme.typography.metadata,
                    fontWeight = FontWeight.SemiBold,
                    color = tintColor
                )
            }
            Text(
                text = exception.whatShouldIDo,
                style = CarefluxTheme.typography.body,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onSurface,
                maxLines = if (compact) 3 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = if (compact) 8.dp else 12.dp)
            )

            // Keep actions anchored to the bottom edge of every compact card.
            if (compact) {
                Spacer(modifier = Modifier.weight(1f))
            }

            // Keep exception actions lightweight: text links with a trailing arrow,
            // rather than another row of filled buttons.
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (exception.secondaryActionLabel != null && onSecondaryAction != null) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(role = Role.Button, onClickLabel = exception.secondaryActionLabel) {
                                onSecondaryAction()
                            }
                            .padding(vertical = 6.dp)
                            .testTag("${testTag}_secondary"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = exception.secondaryActionLabel,
                            style = CarefluxTheme.typography.buttonLabel,
                            color = actionColor,
                            fontWeight = FontWeight.Medium
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = actionColor,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button, onClickLabel = exception.primaryActionLabel, onClick = onPrimaryAction)
                        .padding(vertical = 6.dp)
                        .testTag("${testTag}_primary"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = exception.primaryActionLabel,
                        style = CarefluxTheme.typography.buttonLabel,
                        color = actionColor,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = actionColor,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }

    if (showDetails) {
        AlertDialog(
            onDismissRequest = { showDetails = false },
            title = {
                Text(
                    text = categoryLabel,
                    color = tintColor,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!exception.affectedItem.isNullOrBlank()) {
                        Text(
                            text = exception.affectedItem,
                            fontWeight = FontWeight.SemiBold,
                            color = CarefluxTheme.colors.onSurface
                        )
                    }
                    Text(
                        text = "What happened?",
                        fontWeight = FontWeight.SemiBold,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                    Text(text = exception.whatHappened, color = CarefluxTheme.colors.onSurface)
                    Text(
                        text = "What should I do?",
                        fontWeight = FontWeight.SemiBold,
                        color = tintColor
                    )
                    Text(text = exception.whatShouldIDo, color = CarefluxTheme.colors.onSurface)
                    if (!exception.severity.isNullOrBlank()) {
                        Text(
                            text = "Priority: " + exception.severity,
                            fontWeight = FontWeight.Medium,
                            color = tintColor
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDetails = false
                        onPrimaryAction()
                    },
                    modifier = Modifier.testTag("${testTag}_details_primary")
                ) {
                    Text(exception.primaryActionLabel)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDetails = false }) {
                    Text("Close")
                }
            }
        )
    }
}

private data class Quint<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)
