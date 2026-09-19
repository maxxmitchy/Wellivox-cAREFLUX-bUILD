package com.example.ui.triage

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class TriageCompletionUxTest {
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
    fun completionUsesClinicalHandoffHierarchy() {
        val source = source()
        assertTrue(source.contains("Assessment complete"))
        assertTrue(source.contains("Clinical outcome"))
        assertTrue(source.contains("Care plan"))
        assertTrue(source.contains("Record & sync"))
    }

    @Test
    fun completionKeepsNewAssessmentAsPrimaryNextAction() {
        val source = source()
        assertTrue(source.contains("start_new_assessment_button"))
        assertTrue(source.contains("New assessment"))
    }

    @Test
    fun completionUsesReusableSummaryComponents() {
        val source = source()
        assertTrue(source.contains("TriageCompletionSection"))
        assertTrue(source.contains("TriageCompletionRow"))
    }
}
