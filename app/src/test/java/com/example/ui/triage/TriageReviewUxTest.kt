package com.example.ui.triage

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class TriageReviewUxTest {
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
    fun reviewIsOrganizedAsClinicalDecisionWorkspace() {
        val source = source()
        assertTrue(source.contains("Safety & clinical signals"))
        assertTrue(source.contains("Assessment findings"))
        assertTrue(source.contains("Pharmacist disposition"))
        assertTrue(source.contains("Care plan & follow-up"))
        assertTrue(source.contains("Encounter record"))
    }

    @Test
    fun reviewKeepsDeterministicFindingsDistinctFromPharmacistDisposition() {
        val source = source()
        assertTrue(source.contains("No red-flag criteria were triggered by the deterministic assessment."))
        assertTrue(source.contains("Your professional clinical determination"))
        assertTrue(source.contains("ReviewFindingEmphasis.CRITICAL"))
    }

    @Test
    fun reviewCanJumpBackToSourceQuestion() {
        val source = source()
        assertTrue(source.contains("onJumpToQuestion(index)"))
        assertTrue(source.contains("onBackToQuestions"))
    }
}
