package com.example

import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.example.ui.triage.AssessmentStep
import com.example.ui.triage.TriageWorkspaceShell
import com.example.ui.theme.MyApplicationTheme
import org.junit.Rule
import org.junit.Test

class TriageWorkspaceVisualTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun workspaceShell_exposesUnifiedProgressChromeAcrossAllStages() {
        AssessmentStep.values().forEach { step ->
            composeTestRule.setContent {
                MyApplicationTheme {
                    TriageWorkspaceShell(
                        step = step,
                        patient = null,
                        patientDisplayName = "Ada Patient"
                    )
                }
            }

            composeTestRule.onNodeWithTag("triage_workspace_shell").assertExists()
            composeTestRule.onNodeWithTag("triage_progress_header").assertIsDisplayed()
            composeTestRule.onNodeWithTag("triage_progress_steps").assertIsDisplayed()
            composeTestRule.onNodeWithText(
                when (step) {
                    AssessmentStep.PATIENT_AND_PROTOCOL -> "Patient"
                    AssessmentStep.STRUCTURED_QUESTIONS -> "Assessment"
                    AssessmentStep.PHARMACIST_REVIEW -> "Review"
                    AssessmentStep.COMPLETE -> "Complete"
                }
            ).assertIsDisplayed()
        }
    }
}
