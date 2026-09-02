package com.example.ui.components.status

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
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
import com.example.ui.theme.CarefluxTheme

/**
 * Rigorous 3-tier clinical severity hierarchy.
 * Distinct from generic UI layout warnings/errors.
 */
enum class ClinicalSeverity {
    CLINICAL_SAFE,
    CLINICAL_REVIEW,
    CLINICAL_CRITICAL
}

data class ClinicalAlert(
    val severity: ClinicalSeverity,
    val title: String,
    val medications: List<String> = emptyList(),
    val clinicalRisk: String,
    val recommendedAction: String,
    val requiresSupervisorOverride: Boolean = false
)

/**
 * Clinical Severity Banner with progressive disclosure.
 */
@Composable
fun ClinicalSeverityBanner(
    alert: ClinicalAlert,
    modifier: Modifier = Modifier,
    initialExpanded: Boolean = alert.severity == ClinicalSeverity.CLINICAL_CRITICAL,
    onOverrideClick: (() -> Unit)? = null,
    testTag: String = "clinical_severity_banner"
) {
    var expanded by remember { mutableStateOf(initialExpanded) }

    val (bgColor, borderColor, textColor, badgeText, icon) = when (alert.severity) {
        ClinicalSeverity.CLINICAL_SAFE -> Tuple5(
            CarefluxTheme.colors.clinicalSafeContainer,
            CarefluxTheme.colors.clinicalSafe,
            CarefluxTheme.colors.onSurface,
            "CLINICALLY VERIFIED",
            Icons.Filled.CheckCircle
        )
        ClinicalSeverity.CLINICAL_REVIEW -> Tuple5(
            CarefluxTheme.colors.clinicalReviewContainer,
            CarefluxTheme.colors.clinicalReviewBorder,
            CarefluxTheme.colors.clinicalReview,
            "CLINICAL REVIEW REQUIRED",
            Icons.Filled.ReportProblem
        )
        ClinicalSeverity.CLINICAL_CRITICAL -> Tuple5(
            CarefluxTheme.colors.clinicalCriticalContainer,
            CarefluxTheme.colors.clinicalCriticalBorder,
            CarefluxTheme.colors.clinicalCritical,
            "CRITICAL CLINICAL CONTRAINDICATION",
            Icons.Filled.Warning
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .border(1.5.dp, borderColor, RoundedCornerShape(10.dp))
            .clickable { expanded = !expanded }
            .padding(12.dp)
            .testTag(testTag)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = "Clinical Severity Icon",
                        tint = textColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = badgeText,
                            style = CarefluxTheme.typography.taskStatus,
                            color = textColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.5.sp
                        )
                        Text(
                            text = alert.title,
                            style = CarefluxTheme.typography.cardTitle,
                            color = CarefluxTheme.colors.onSurface
                        )
                    }
                }

                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "Collapse details" else "Expand details",
                    tint = CarefluxTheme.colors.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                ) {
                    if (alert.medications.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(bottom = 6.dp)
                        ) {
                            Text(
                                text = "Medications: ",
                                style = CarefluxTheme.typography.metadata,
                                fontWeight = FontWeight.Bold,
                                color = CarefluxTheme.colors.onSurfaceVariant
                            )
                            Text(
                                text = alert.medications.joinToString(" + "),
                                style = CarefluxTheme.typography.bodySecondary,
                                fontWeight = FontWeight.SemiBold,
                                color = CarefluxTheme.colors.onSurface
                            )
                        }
                    }

                    Text(
                        text = "Clinical Concern:",
                        style = CarefluxTheme.typography.metadata,
                        fontWeight = FontWeight.Bold,
                        color = CarefluxTheme.colors.onSurfaceVariant
                    )
                    Text(
                        text = alert.clinicalRisk,
                        style = CarefluxTheme.typography.body,
                        color = CarefluxTheme.colors.onSurface,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )

                    Text(
                        text = "Required Pharmacist Action:",
                        style = CarefluxTheme.typography.metadata,
                        fontWeight = FontWeight.Bold,
                        color = textColor
                    )
                    Text(
                        text = alert.recommendedAction,
                        style = CarefluxTheme.typography.body,
                        fontWeight = FontWeight.Medium,
                        color = CarefluxTheme.colors.onSurface,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

                    if (alert.requiresSupervisorOverride && onOverrideClick != null) {
                        Box(
                            modifier = Modifier
                                .clip(CarefluxTheme.shapes.badge)
                                .background(CarefluxTheme.colors.surface)
                                .border(1.dp, borderColor, CarefluxTheme.shapes.badge)
                                .clickable { onOverrideClick() }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("${testTag}_override")
                        ) {
                            Text(
                                text = "Document Pharmacist Intervention / Override",
                                style = CarefluxTheme.typography.buttonLabel,
                                color = textColor,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class Tuple5<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)
