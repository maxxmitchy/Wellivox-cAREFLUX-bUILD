package com.example.ui.triage

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class TriageQuestionExperienceTest {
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
    fun questionExperienceUsesFocusedAnswerOptions() {
        val source = source()
        assertTrue(source.contains("private fun TriageAnswerOption"))
        assertTrue(source.contains("Present / confirmed"))
        assertTrue(source.contains("Absent / denied"))
        assertTrue(source.contains("Cannot be established reliably"))
    }

    @Test
    fun safetyCriticalQuestionIsExplicitlyMarked() {
        val source = source()
        assertTrue(source.contains("SAFETY CHECK"))
        assertTrue(source.contains("Safety-critical question"))
        assertTrue(source.contains("Safety finding triggered. Review this finding before final disposition."))
    }

    @Test
    fun nextActionRequiresAnAnswer() {
        val source = source()
        assertTrue(source.contains("enabled = answer != null"))
    }
}
