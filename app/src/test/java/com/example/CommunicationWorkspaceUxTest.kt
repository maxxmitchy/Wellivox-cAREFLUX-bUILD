package com.example

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommunicationWorkspaceUxTest {

    private fun sourceFile(): File {
        val relative = "src/main/java/com/example/ui/communication/CommunicationWorkspaceScreen.kt"
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("../$relative"),
            File("../../$relative")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("CommunicationWorkspaceScreen.kt not found from ${File(".").absolutePath}")
    }

    @Test
    fun communicationWorkspaceExplainsConsentBeforeComposition() {
        val source = sourceFile().readText()
        assertTrue(source.contains("COMMUNICATION CONSENT"))
        assertTrue(source.contains("Update the patient's consent in the Patient profile"))
        assertTrue(source.contains("Proceed to compose"))
        assertTrue(source.contains("enabled = hasChannelConsent"))
    }

    private fun vmSourceFile(): File {
        val relative = "src/main/java/com/example/ui/PharmacyViewModel.kt"
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("../$relative"),
            File("../../$relative")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("PharmacyViewModel.kt not found from ${File(".").absolutePath}")
    }

    private fun backendApiSourceFile(): File {
        val relative = "src/main/java/com/example/data/CarefluxBackendApiService.kt"
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("../$relative"),
            File("../../$relative")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("CarefluxBackendApiService.kt not found from ${File(".").absolutePath}")
    }

    @Test
    fun missingWhatsAppConsentUsesCompactClickablePillWithActionableTip() {
        val source = sourceFile().readText()
        assertTrue(source.contains("""label = { Text(if (whatsappConsent) "WhatsApp consent recorded" else "WhatsApp") }"""))
        assertTrue(source.contains("""Icons.Default.Block"""))
        assertTrue(source.contains("""snackbarHostState.showSnackbar("""))
        assertTrue(source.contains("""Update consent in the Patient profile to enable it."""))
        assertTrue(source.contains("""contentDescription = if (whatsappConsent) "WhatsApp consent recorded" else "WhatsApp unavailable: consent required""""))
    }

    @Test
    fun submissionRetainsClientConsentPreflight() {
        val source = vmSourceFile().readText()
        assertTrue(source.contains("channelHasConsent"))
        assertTrue(source.contains("no recorded consent for the selected communication channel"))
    }

    @Test
    fun compositionDoesNotExposeProviderPricingAndInputHasVisibleTextColors() {
        val source = sourceFile().readText()
        assertFalse(source.contains("Estimated Provider Cost"))
        assertFalse(source.contains("Carrier Standard Rate"))
        assertTrue(source.contains("comm_message_body_input"))
        assertTrue(source.contains("focusedTextColor = CarefluxTheme.colors.onSurface"))
        assertTrue(source.contains("unfocusedTextColor = CarefluxTheme.colors.onSurface"))
    }

    @Test
    fun approvalApiCallsAuthoritativeBackendInsteadOfDefaultMock() {
        val source = backendApiSourceFile().readText()
        assertTrue(source.contains("@POST(\"messaging/approve\")"))
        assertTrue(source.contains("suspend fun approveMessage("))
        assertFalse(source.contains("Not implemented in default mock"))
    }

    @Test
    fun approvalShowsAuthoritativeClinicianAndVisibleApprovalAction() {
        val source = sourceFile().readText()
        assertTrue(source.contains("Reviewing clinician"))
        assertTrue(source.contains("Approve for dispatch"))
        assertTrue(source.contains("approval_notes_input"))
    }

    @Test
    fun queueCardsExposeOperationalContextBeforeActions() {
        val source = sourceFile().readText()
        assertTrue(source.contains("draft.customerName.ifBlank"))
        assertTrue(source.contains("draft.messageContent.ifBlank"))
        assertTrue(source.contains("Open review"))
        assertTrue(source.contains("delete_draft_btn_"))
    }


    @Test
    fun queueSeparatesDeliveryFailuresFromMessagesWaitingToSync() {
        val source = sourceFile().readText()
        assertTrue(source.contains("CommunicationStatus.FAILED }"))
        assertTrue(source.contains("CommunicationStatus.OFFLINE_PENDING }"))
        assertTrue(source.contains("CommunicationStatus.QUEUED }"))
        assertTrue(source.contains("Delivery issues ("))
        assertTrue(source.contains("Waiting to sync ("))
        assertTrue(source.contains("Queued to send ("))
        assertTrue(source.contains("Ready to send ("))
    }

    @Test
    fun queueCardsExplainWhatEachMessageStateMeans() {
        val source = sourceFile().readText()
        assertTrue(source.contains("Waiting for pharmacist approval. It cannot be sent yet."))
        assertTrue(source.contains("Approved. Sending still requires an explicit action."))
        assertTrue(source.contains("Saved on this device. It has not been sent yet."))
        assertTrue(source.contains("Sent. Delivery confirmation may still be pending."))
        assertTrue(source.contains("Delivery confirmed."))
        assertTrue(source.contains("Review the error and choose the next step."))
    }

    @Test
    fun taskHubDefaultsToHumanActionableWorkAndKeepsBackgroundStatesAccessible() {
        val source = sourceFile().readText()
        assertTrue(source.contains("mutableStateOf(\"ACTION_REQUIRED\")"))
        val start = source.indexOf("\"ACTION_REQUIRED\" -> drafts.filter")
        val end = source.indexOf("\"AWAITING_APPROVAL\" -> drafts.filter", startIndex = start)
        assertTrue(start >= 0)
        assertTrue(end > start)
        val actionFilter = source.substring(start, end)
        assertTrue(actionFilter.contains("CommunicationStatus.DRAFT"))
        assertTrue(actionFilter.contains("CommunicationStatus.AWAITING_APPROVAL"))
        assertTrue(actionFilter.contains("CommunicationStatus.APPROVED"))
        assertTrue(actionFilter.contains("CommunicationStatus.FAILED"))
        assertFalse(actionFilter.contains("CommunicationStatus.OFFLINE_PENDING"))
        assertFalse(actionFilter.contains("CommunicationStatus.QUEUED"))
        assertTrue(source.contains("Messages waiting to sync or send remain available in the filters."))
    }

    @Test
    fun messageHistoryUsesPlainLanguageForTechnicalDeliveryStates() {
        val source = sourceFile().readText()
        assertTrue(source.contains("normalized == \"queued\" -> \"Queued to send\""))
        assertTrue(source.contains("normalized == \"transient_failed\" -> \"Temporary failure\""))
        assertTrue(source.contains("Refresh delivery status"))
        assertTrue(source.contains("No message history yet."))
    }

    @Test
    fun approvalActionsArePresentedForPharmacistsAndBranchManagers() {
        val source = sourceFile().readText()
        assertTrue(source.contains("currentRole?.trim()?.equals(\"Pharmacist\", ignoreCase = true) == true"))
        assertTrue(source.contains("currentRole?.trim()?.equals(\"Branch Manager\", ignoreCase = true) == true"))
        val approvalViewStart = source.indexOf("fun ApproveMessageView(")
        val readOnlyGate = source.indexOf("if (!canReviewApprovals)", approvalViewStart)
        val approvalControls = source.indexOf("var signOffConfirmed", readOnlyGate)
        assertTrue(approvalViewStart >= 0 && readOnlyGate > approvalViewStart && approvalControls > readOnlyGate)
        assertTrue(source.substring(readOnlyGate, approvalControls).contains("return"))
        assertTrue(source.contains("if (!canReviewApprovals)"))
        assertTrue(source.contains("Only an authorized pharmacist or branch manager can approve this message."))
        assertTrue(source.contains("if (canReviewApprovals) item {"))
        assertTrue(source.contains("Waiting for pharmacist approval"))
        assertTrue(source.contains("This message is marked approved but has no recorded approval reference."))
        assertTrue(source.contains("onOpen(if (canReviewApprovals) CommunicationLifecycleStep.APPROVE else CommunicationLifecycleStep.VERIFY)"))
    }
    @Test
    fun workspaceProjectsLatestDeliveryLogStateIntoDraftViews() {
        val source = sourceFile().readText()
        assertTrue(source.contains("drafts.map { it.withLatestDeliveryStatus(smsLogs) }"))
        assertTrue(source.contains("activeDraft?.withLatestDeliveryStatus(smsLogs)"))
        assertTrue(source.contains("draft.withLatestDeliveryStatus(smsLogs)"))
    }

    @Test
    fun patientSelectionUsesAccuratePlainLanguageSearchAndConsentLabels() {
        val source = sourceFile().readText()
        assertTrue(source.contains("Search by name, phone number, notes, or allergies…"))
        assertTrue(source.contains("Clinical alerts ("))
        assertTrue(source.contains("SMS consent recorded"))
        assertTrue(source.contains("No SMS consent"))
        assertTrue(source.contains("No patients match your search."))
    }

    @Test
    fun deliveryVerificationExplainsSentDeliveredAndOfflineStatesClearly() {
        val source = sourceFile().readText()
        assertTrue(source.contains("Delivered to patient’s device"))
        assertTrue(source.contains("Sent — awaiting delivery confirmation"))
        assertTrue(source.contains("Saved on this device. It has not been sent yet."))
        assertTrue(source.contains("Message could not be sent"))
        assertTrue(source.contains("Refresh delivery status"))
        assertTrue(source.contains("Message history"))
    }

    @Test
    fun guidedWorkflowUsesPlainLanguageWithoutChangingLifecycleStates() {
        val source = sourceFile().readText()
        assertTrue(source.contains("CommunicationLifecycleStep.IDENTIFY -> \"Choose patient\""))
        assertTrue(source.contains("CommunicationLifecycleStep.REVIEW -> \"Review patient\""))
        assertTrue(source.contains("CommunicationLifecycleStep.COMPOSE -> \"Write message\""))
        assertTrue(source.contains("CommunicationLifecycleStep.APPROVE -> \"Get approval\""))
        assertTrue(source.contains("CommunicationLifecycleStep.VERIFY -> \"Check delivery\""))
        assertTrue(source.contains("viewModel.canNavigateToStep(targetStep)"))
    }

    @Test
    fun workspaceUsesThreeClearStagesInsteadOfSixSmallStepChips() {
        val source = sourceFile().readText()
        assertTrue(source.contains("""stageTitles = listOf("Patient", "Message", "Delivery")"""))
        assertTrue(source.contains("""stageDescriptions = listOf("Choose & review", "Write & approve", "Send & confirm")"""))
        assertTrue(source.contains(""""step_chip_identify""""))
        assertTrue(source.contains(""""step_chip_compose""""))
        assertTrue(source.contains(""""step_chip_send""""))
        assertTrue(source.contains("""text = "Patient communication""""))
        assertFalse(source.contains("""text = "NEW MESSAGE""""))
        assertFalse(source.contains("""Searching or selecting a patient does not send a message."""))
        assertFalse(source.contains("""Create a patient message. You can review it before sending or save it to finish later."""))
        val headerStart = source.indexOf("// Workspace-level header adhering to Careflux operational shell hierarchy")
        val headerEnd = source.indexOf("engagementContext?.let", startIndex = headerStart)
        assertTrue("Workspace header boundary must exist", headerStart >= 0 && headerEnd > headerStart)
        val workspaceHeader = source.substring(headerStart, headerEnd)
        assertFalse(workspaceHeader.contains("""text = "New message""""))
    }

    @Test
    fun onlyUnsubmittedDraftsExposeDeleteActionInQueue() {
        val source = sourceFile().readText()
        assertTrue(source.contains("if (draft.status == CommunicationStatus.DRAFT)"))
        assertTrue(source.contains("delete_draft_btn_"))
    }

    @Test
    fun addingCustomerMedicationUsesOneAuthoritativeTransaction() {
        val source = vmSourceFile().readText()
        val start = source.indexOf("fun addCustomerMedication(")
        val end = source.indexOf("fun updateCustomerMedication(", startIndex = start)
        assertTrue("addCustomerMedication() must exist", start >= 0)
        assertTrue("addCustomerMedication() boundary must exist", end > start)
        val block = source.substring(start, end)
        assertTrue(block.contains("clientTransactionId = clientTransactionId"))
        assertTrue(block.contains("repository.executeCustomerMedicationUpsertTransaction("))
        assertTrue(block.contains("entityId = med.globalId"))
        assertFalse(block.contains("repository.insertCustomerMedicationAndOutbox("))
        assertFalse(block.contains("syncCustomerMedicationToBranch("))
    }

}
