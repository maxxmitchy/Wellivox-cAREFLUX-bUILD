package com.example.ui.professional

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.auth.PracticeMode
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.theme.CarefluxTheme

@Composable
fun PracticeModeSelectionScreen(
    onPracticeModeSelected: (PracticeMode) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedMode by remember { mutableStateOf<PracticeMode?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .padding(CarefluxTheme.spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "How will you use Careflux?",
            style = CarefluxTheme.typography.screenTitle,
            color = CarefluxTheme.colors.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
        Text(
            text = "Choose the professional workspace that matches how you practise. You can work independently without registering or joining a pharmacy branch.",
            style = CarefluxTheme.typography.bodySecondary,
            color = CarefluxTheme.colors.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(CarefluxTheme.spacing.lg))

        listOf(
            PracticeMode.SOLO_PHARMACIST to Triple(
                "Independent Pharmacist",
                "For pharmacists who provide consultations, medication reviews, follow-up care or other professional services independently.",
                Icons.Default.Verified
            ),
            PracticeMode.PHARMACY_TEAM to Triple(
                "Pharmacy / Team",
                "For pharmacists working in or managing a pharmacy workspace with branches, staff, inventory and operations.",
                Icons.Default.Business
            )
        ).forEach { (mode, details) ->
            val selected = selectedMode == mode
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        role = Role.RadioButton,
                        onClickLabel = "Select " + details.first
                    ) { selectedMode = mode },
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (selected) CarefluxTheme.colors.primaryContainer
                    else CarefluxTheme.colors.surface
                ),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (selected) CarefluxTheme.colors.primary
                    else CarefluxTheme.colors.outline
                )
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = details.third,
                        contentDescription = null,
                        tint = CarefluxTheme.colors.primary,
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(modifier = Modifier.size(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = details.first,
                            style = CarefluxTheme.typography.cardTitle,
                            fontWeight = FontWeight.Medium,
                            color = CarefluxTheme.colors.onSurface
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = details.second,
                            style = CarefluxTheme.typography.metadata,
                            color = CarefluxTheme.colors.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.sm))
        }

        Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

        CarefluxButton(
            text = when (selectedMode) {
                PracticeMode.SOLO_PHARMACIST -> "Continue to Professional Verification"
                PracticeMode.PHARMACY_TEAM -> "Continue to Pharmacy Workspace"
                null -> "Select a practice option"
            },
            onClick = {
                selectedMode?.let(onPracticeModeSelected)
            },
            modifier = Modifier.fillMaxWidth()
        )

        // Keep a clear visual separation between the primary action and Sign Out.
        Spacer(modifier = Modifier.height(CarefluxTheme.spacing.sm))

        CarefluxSecondaryButton(
            text = "Sign Out",
            onClick = onSignOut,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
