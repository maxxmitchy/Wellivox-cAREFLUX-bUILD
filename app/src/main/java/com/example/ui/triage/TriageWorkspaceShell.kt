package com.example.ui.triage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import com.example.data.Customer
import com.example.ui.theme.SlateTextMedium
import com.example.ui.theme.TealPrimary
import com.example.ui.theme.TealSurface

/**
 * Shared clinical workspace chrome for every stage of a pharmacy triage encounter.
 *
 * Presentation only: encounter state and clinical decisions remain outside this shell.
 */
@Composable
fun TriageWorkspaceShell(
    step: AssessmentStep,
    patient: Customer?,
    patientDisplayName: String,
    hasRedFlag: Boolean = false,
    isSaving: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val stepIndex = when (step) {
        AssessmentStep.PATIENT_AND_PROTOCOL -> 0
        AssessmentStep.STRUCTURED_QUESTIONS -> 1
        AssessmentStep.PHARMACIST_REVIEW -> 2
        AssessmentStep.COMPLETE -> 3
    }

    val stepLabels = listOf("Patient", "Assessment", "Review", "Complete")

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("triage_workspace_shell"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TriageProgressHeader(
            currentIndex = stepIndex,
            labels = stepLabels,
            isSaving = isSaving
        )

        if (patient != null || (patientDisplayName.isNotBlank() && patientDisplayName != "Unspecified Patient")) {
            TriagePatientContextBar(
                patient = patient,
                fallbackName = patientDisplayName,
                hasRedFlag = hasRedFlag
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            content()
        }
    }
}

@Composable
private fun TriageProgressHeader(
    currentIndex: Int,
    labels: List<String>,
    isSaving: Boolean
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "CLINICAL TRIAGE",
                    style = MaterialTheme.typography.labelSmall,
                    color = TealPrimary,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Text(
                    text = labels.getOrElse(currentIndex) { "Assessment" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = if (isSaving) "Saving…" else (currentIndex + 1).toString() + " of " + labels.size,
                style = MaterialTheme.typography.labelMedium,
                color = if (isSaving) TealPrimary else SlateTextMedium,
                fontWeight = FontWeight.SemiBold
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            labels.indices.forEach { index ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(
                            color = if (index <= currentIndex) TealPrimary
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(4.dp)
                        )
                )
            }
        }
    }
}

@Composable
private fun TriagePatientContextBar(
    patient: Customer?,
    fallbackName: String,
    hasRedFlag: Boolean
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("triage_patient_context"),
        color = if (hasRedFlag) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
        } else {
            TealSurface.copy(alpha = 0.72f)
        },
        shape = RoundedCornerShape(10.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (hasRedFlag) Icons.Filled.WarningAmber else Icons.Filled.Person,
                contentDescription = null,
                tint = if (hasRedFlag) MaterialTheme.colorScheme.error else TealPrimary,
                modifier = Modifier.size(20.dp)
            )

            Spacer(Modifier.width(9.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = patient?.name?.ifBlank { fallbackName } ?: fallbackName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )

                val details = patient?.let {
                    listOfNotNull(
                        it.age.takeIf { age -> age > 0 }?.let { age -> age.toString() + " yrs" },
                        it.gender.takeIf { gender -> gender.isNotBlank() }
                    ).joinToString(" • ")
                }.orEmpty()

                if (details.isNotBlank()) {
                    Text(
                        text = details,
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateTextMedium
                    )
                }
            }

            if (hasRedFlag) {
                Text(
                    text = "ATTENTION",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold
                )
            } else if (patient != null) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = "Patient identified",
                    tint = TealPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
