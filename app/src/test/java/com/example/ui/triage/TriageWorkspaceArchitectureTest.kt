package com.example.ui.triage

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class TriageWorkspaceArchitectureTest {

    private fun source(path: String): String {
        val candidates = listOf(
            File("src/main/java/com/example/ui/triage/$path"),
            File("../main/java/com/example/ui/triage/$path"),
            File("app/src/main/java/com/example/ui/triage/$path")
        )
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("Could not locate source file: $path")
    }

    @Test
    fun workspaceShellOwnsClinicalProgressAndPatientContext() {
        val source = source("TriageWorkspaceShell.kt")
        assertTrue(source.contains("TriageProgressHeader"))
        assertTrue(source.contains("TriagePatientContextBar"))
        assertTrue(source.contains("AssessmentStep.PHARMACIST_REVIEW"))
        assertTrue(source.contains("AssessmentStep.COMPLETE"))
        assertTrue(source.contains("triage_workspace_shell"))
    }

    @Test
    fun guidedFlowDelegatesWorkspaceChromeToReusableShell() {
        val source = source("GuidedPatientAssessmentFlow.kt")
        assertTrue(source.contains("TriageWorkspaceShell("))
        assertTrue(source.contains("hasRedFlag = evalResult.redFlagTriggered"))
        assertTrue(source.contains("isSaving = session.isSaving"))
        assertTrue(!source.contains("Step 1 of 3: Identify patient"))
    }
}
