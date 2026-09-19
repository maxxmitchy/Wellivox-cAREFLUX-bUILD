package com.example.ui.triage

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TriageIntakeUxTest {
    private fun source(): String {
        val candidates = listOf(
            File("src/main/java/com/example/ui/triage/GuidedPatientAssessmentFlow.kt"),
            File("../main/java/com/example/ui/triage/GuidedPatientAssessmentFlow.kt"),
            File("app/src/main/java/com/example/ui/triage/GuidedPatientAssessmentFlow.kt")
        )
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("GuidedPatientAssessmentFlow.kt not found")
    }

    @Test
    fun intakeRemovesLegacyStepBanner() {
        val source = source()
        assertFalse(source.contains("Step 1 of 3: Identify patient"))
    }

    @Test
    fun intakeKeepsPrimaryAssessmentActionAndClinicalSections() {
        val source = source()
        assertTrue(source.contains("PATIENT CONTEXT"))
        assertTrue(source.contains("Presenting Complaint / Chief Symptoms"))
        assertTrue(source.contains("Matching Clinical Protocol"))
        assertTrue(source.contains("start_assessment_button"))
    }
}
