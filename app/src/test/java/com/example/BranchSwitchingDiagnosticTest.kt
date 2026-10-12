package com.example

import com.example.ui.BranchAuthDiagnostic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BranchSwitchingDiagnosticTest {

    private fun findSourceFile(subPath: String): File {
        val candidates = listOf(
            File("src/main/java", subPath),
            File("app/src/main/java", subPath),
            File("../main/java", subPath),
            File(subPath)
        )
        return candidates.firstOrNull { it.exists() } ?: File(subPath)
    }

    @Test
    fun testDiagnosticFormattingAndRedaction() {
        val originalError = "PERMISSION_DENIED: Missing or insufficient permissions"
        val diagnostic = BranchAuthDiagnostic(
            operation = "switchActiveBranch (registered_pharmacists update)",
            profileApproved = true,
            profileSuspended = false,
            rootBranchMatch = false,
            membershipExists = true,
            membershipApproved = true,
            membershipBranchMatch = true,
            originalError = originalError,
            diagnosticError = null
        )

        val summary = diagnostic.toDisplaySummary()

        // Must preserve original error at start
        assertTrue("Summary must begin with original error", summary.startsWith(originalError))
        assertTrue("Summary must include operation", summary.contains("switchActiveBranch"))
        assertTrue("Summary must include profile approval state", summary.contains("Profile: approved, active/not suspended"))
        assertTrue("Summary must include root branch match", summary.contains("rootBranchMatch=false"))
        assertTrue("Summary must include membership approval state", summary.contains("Membership: exists=true, approved"))
        assertTrue("Summary must include membership branch match", summary.contains("branchMatch=true"))

        // Redaction verification: No UIDs, emails, tokens, or doc maps
        val sensitivePatterns = listOf(
            "EQ1gQYVOudRiFzERb2RxMjvaEsx2",
            "@gmail.com",
            "@example.com",
            "eyJ",
            "token=",
            "apiKey="
        )
        for (pattern in sensitivePatterns) {
            assertFalse("Diagnostic summary must not leak sensitive value: $pattern", summary.contains(pattern))
        }
    }

    @Test
    fun testDiagnosticFailurePreservesOriginalException() {
        val originalError = "PERMISSION_DENIED: Missing or insufficient permissions"
        val diagnostic = BranchAuthDiagnostic(
            operation = "switchActiveBranch (registered_pharmacists update)",
            profileApproved = null,
            profileSuspended = null,
            rootBranchMatch = false,
            membershipExists = false,
            membershipApproved = null,
            membershipBranchMatch = false,
            originalError = originalError,
            diagnosticError = "UNAVAILABLE: network timeout"
        )

        val summary = diagnostic.toDisplaySummary()

        // Original error must NEVER be masked by diagnostic failure
        assertTrue("Original error must be preserved when diagnostic query fails", summary.contains(originalError))
        assertTrue("Diagnostic error note must be appended without masking original error", summary.contains("network timeout"))
    }


    @Test
    fun testDeniedDiagnosticReadsAreNotReportedAsMissingDocuments() {
        val diagnostic = BranchAuthDiagnostic(
            operation = "switchActiveBranch (registered_pharmacists update)",
            profileApproved = null,
            profileSuspended = null,
            rootBranchMatch = false,
            membershipExists = false,
            membershipApproved = null,
            membershipBranchMatch = false,
            originalError = "PERMISSION_DENIED: Missing or insufficient permissions",
            diagnosticError = "profile read: denied; membership read: denied",
            profileReadStatus = "denied",
            membershipReadStatus = "denied"
        )

        val summary = diagnostic.toDisplaySummary()
        assertTrue(summary.contains("Profile: unknown (profile read denied)"))
        assertTrue(summary.contains("rootBranchMatch=unknown"))
        assertTrue(summary.contains("Membership: exists=unknown"))
        assertTrue(summary.contains("membership read denied"))
        assertFalse(summary.contains("Profile: missing"))
        assertFalse(summary.contains("Membership: exists=false"))
    }

    @Test
    fun testDiagnosticUnapprovedProfileFormatting() {
        val diagnostic = BranchAuthDiagnostic(
            operation = "switchActiveBranch (registered_pharmacists update)",
            profileApproved = false,
            profileSuspended = true,
            rootBranchMatch = false,
            membershipExists = true,
            membershipApproved = false,
            membershipBranchMatch = true,
            originalError = "PERMISSION_DENIED"
        )

        val summary = diagnostic.toDisplaySummary()
        assertTrue(summary.contains("not approved"))
        assertTrue(summary.contains("suspended"))
        assertTrue(summary.contains("pending/unapproved"))
    }

    @Test
    fun testWizardUiContainsDiagnosticElementsAndTestTags() {
        val wizardFile = findSourceFile("com/example/ui/workspace/PharmacySetupWizard.kt")
        assertTrue("PharmacySetupWizard.kt must exist at ${wizardFile.absolutePath}", wizardFile.exists())
        val source = wizardFile.readText()

        assertTrue("Must include wizard_auth_diagnostic_card testTag", source.contains("\"wizard_auth_diagnostic_card\""))
        assertTrue("Must include diagnostic_failed_operation testTag", source.contains("\"diagnostic_failed_operation\""))
        assertTrue("Must include diagnostic_profile_status testTag", source.contains("\"diagnostic_profile_status\""))
        assertTrue("Must include diagnostic_root_branch_match testTag", source.contains("\"diagnostic_root_branch_match\""))
        assertTrue("Must include diagnostic_membership_status testTag", source.contains("\"diagnostic_membership_status\""))
        assertTrue("Must include diagnostic_membership_branch_match testTag", source.contains("\"diagnostic_membership_branch_match\""))

        // UI must clear diagnostic on dismiss
        assertTrue("Dismissing error must clear diagnostic", source.contains("viewModel.clearAuthDiagnostic()"))

        // UI must not display UID, email, or token in diagnostic card
        val cardStart = source.indexOf("wizard_auth_diagnostic_card")
        val cardEnd = source.indexOf("AnimatedContent(", cardStart)
        val cardSource = source.substring(cardStart, if (cardEnd > cardStart) cardEnd else source.length)
        assertFalse("Diagnostic card must not render UID", cardSource.contains("currentUser.uid"))
        assertFalse("Diagnostic card must not render user email", cardSource.contains("currentUser.email"))
    }

    @Test
    fun testViewModelDiagnosticMethodAndStateSignatures() {
        val vmFile = findSourceFile("com/example/ui/PharmacyViewModel.kt")
        assertTrue("PharmacyViewModel.kt must exist at ${vmFile.absolutePath}", vmFile.exists())
        val source = vmFile.readText()

        assertTrue("Must declare lastAuthDiagnostic StateFlow", source.contains("val lastAuthDiagnostic: StateFlow<BranchAuthDiagnostic?>"))
        assertTrue("Must declare clearAuthDiagnostic method", source.contains("fun clearAuthDiagnostic()"))
        assertTrue("Must declare compileAuthDiagnostic helper", source.contains("compileAuthDiagnostic("))
        assertTrue("switchActiveBranch must compile diagnostic on failure", source.contains("compileAuthDiagnostic("))
    }
}
