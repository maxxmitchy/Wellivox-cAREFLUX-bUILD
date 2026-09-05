package com.example

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.communication.CommunicationDraftItem
import com.example.data.communication.CommunicationLifecycleStep
import com.example.data.communication.CommunicationStatus
import com.example.transport.*
import com.example.ui.PharmacyViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase27_28CommunicationWorkspaceTest {

    private lateinit var dao: PharmacyDao
    private lateinit var mockMessagingProvider: MockMessagingProvider
    private lateinit var viewModel: PharmacyViewModel

    private val branchA = "BRANCH_TEST_A"
    private val pharmacistUid = "USR_TEST_PHARMACIST_01"
    private val validPhone = "+2348033333333"

    private suspend fun waitForCondition(timeoutMs: Long = 2500, condition: () -> Boolean) {
        val start = System.currentTimeMillis()
        while (!condition() && (System.currentTimeMillis() - start) < timeoutMs) {
            kotlinx.coroutines.delay(25)
            ShadowLooper.idleMainLooper()
        }
    }

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        viewModel = PharmacyViewModel(app)

        dao = viewModel.repository.pharmacyDao
        mockMessagingProvider = MockMessagingProvider(MockMessagingProvider.SimulatedBehavior.SUCCESS)
        viewModel.repository.testMessagingTransportGateway = mockMessagingProvider

        runBlocking {
            dao.insertOrganization(Organization(id = 1, name = "Careflux Test Org", code = "CTO_01"))
            dao.insertUser(
                User(
                    id = 1,
                    fullName = "Dr. Amaka Pharmacist",
                    role = "Pharmacist",
                    phoneNumber = "+2348011111111",
                    globalId = pharmacistUid
                )
            )
            dao.insertUserBranchAccess(
                UserBranchAccess(id = 1, userId = 1, branchId = branchA)
            )

            dao.insertCustomer(
                Customer(
                    id = 101,
                    name = "Tunde Adebayo",
                    phoneNumber = validPhone,
                    consentSmsRefills = true,
                    branchId = branchA,
                    originatingUserUid = pharmacistUid
                )
            )
            dao.insertCustomerBranch(
                CustomerBranch(
                    customerId = 101,
                    branchId = branchA,
                    originatingUserUid = pharmacistUid,
                    clientTransactionId = "TX_INIT_01"
                )
            )
        }

        viewModel.setActiveBranchIdForTesting(branchA)
        viewModel.setCurrentPharmacistNameForTesting("Dr. Amaka Pharmacist")
        viewModel.setCurrentUserUidForTesting(pharmacistUid)
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        mockMessagingProvider.reset()
    }

    @Test
    fun testIdentifyStage_DoesNotTransmitMessageOrShareData() = runBlocking {
        // Capture initial count before identifying
        val initialSmsCount = dao.getAllSmsLogs().first().size

        // Pharmacist identifies a patient
        val customer = dao.getCustomerById(101)
        assertNotNull(customer)

        viewModel.startNewCommunication(customer = customer)
        ShadowLooper.idleMainLooper()

        // Verify active draft was created and workspace step advanced to REVIEW
        val activeDraft = viewModel.activeCommunicationDraft.value
        assertNotNull(activeDraft)
        assertEquals(customer?.name, activeDraft?.customerName)
        assertEquals(validPhone, activeDraft?.phoneNumber)
        assertEquals(CommunicationStatus.DRAFT, activeDraft?.status)
        assertEquals(CommunicationLifecycleStep.REVIEW, viewModel.communicationWorkspaceStep.value)

        // Strict Guarantee: Selecting or viewing a patient NEVER sends messages or writes new logs
        assertEquals(initialSmsCount, dao.getAllSmsLogs().first().size)
        assertEquals(0, mockMessagingProvider.dispatchedSmsRequests.size)
        assertEquals(0, mockMessagingProvider.dispatchedWhatsAppRequests.size)
    }

    @Test
    fun testComposeStage_MaintainsDraftState_DoesNotApprove() = runBlocking {
        val draft = CommunicationDraftItem(
            id = "DRAFT_TEST_01",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Your Metformin 500mg prescription is ready for pickup at Careflux.",
            channel = "SMS",
            messageType = "Refill Due",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.DRAFT
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        // Verifies draft is in local drafts
        val storedDraft = viewModel.communicationDrafts.value.firstOrNull { it.id == "DRAFT_TEST_01" }
        assertNotNull(storedDraft)
        assertEquals(CommunicationStatus.DRAFT, storedDraft?.status)

        // Attempting to dispatch a DRAFT must fail because clinical approval is mandatory
        var dispatchSuccess: Boolean? = null
        var dispatchMessage: String? = null
        viewModel.dispatchCommunication(draft.id) { success, msg ->
            dispatchSuccess = success
            dispatchMessage = msg
        }
        waitForCondition { dispatchSuccess != null }

        assertFalse("Dispatching a draft without approval must fail", dispatchSuccess == true)
        assertTrue(dispatchMessage?.contains("Must be in APPROVED status", ignoreCase = true) == true)

        // Verify no message was dispatched to the network
        assertEquals(0, mockMessagingProvider.dispatchedSmsRequests.size)
    }

    @Test
    fun testApprovalGate_EnforcesPharmacistSignOff() = runBlocking {
        val draft = CommunicationDraftItem(
            id = "DRAFT_TEST_02",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Refill overdue by 3 days.",
            channel = "SMS",
            messageType = "Refill Due",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.DRAFT
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        // Submit for approval
        var submitted = false
        viewModel.submitDraftForApproval(draft.id) { success, _ ->
            submitted = success
        }
        waitForCondition { submitted }

        var currentDraft = viewModel.communicationDrafts.value.first { it.id == draft.id }
        assertEquals(CommunicationStatus.AWAITING_APPROVAL, currentDraft.status)

        // Clinician approves with clinical justification notes
        var approved = false
        viewModel.approveCommunication(draft.id, "Verified with patient adherence profile") { success, _ ->
            approved = success
        }
        waitForCondition { approved }

        currentDraft = viewModel.communicationDrafts.value.first { it.id == draft.id }
        assertEquals(CommunicationStatus.APPROVED, currentDraft.status)
        assertEquals("Dr. Amaka Pharmacist", currentDraft.approvedByName)
        assertEquals("Verified with patient adherence profile", currentDraft.approvalNotes)
        assertNotNull(currentDraft.approvedAt)
    }

    @Test
    fun testSendStage_Online_DispatchesViaGateway_MarksSent() = runBlocking {
        viewModel.setOnlineForTesting(true)

        val draft = CommunicationDraftItem(
            id = "DRAFT_TEST_03",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Your blood pressure reading follow-up is scheduled.",
            channel = "SMS",
            messageType = "Clinical Follow-up",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_MOCK_TEST_03",
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        var dispatchCompleted = false
        var dispatchSuccess = false
        var resultMsg: String? = null
        viewModel.dispatchCommunication(draft.id) { success, msg ->
            dispatchCompleted = true
            dispatchSuccess = success
            resultMsg = msg
        }
        waitForCondition { dispatchCompleted }

        assertTrue("Dispatch should complete successfully: $resultMsg", dispatchSuccess)

        // Verify draft state updated to SENT
        val updatedDraft = viewModel.communicationDrafts.value.first { it.id == draft.id }
        assertEquals(CommunicationStatus.SENT, updatedDraft.status)
        assertNotNull(updatedDraft.providerMessageId)

        // Verify provider actually received the request
        assertEquals(1, mockMessagingProvider.dispatchedSmsRequests.size)
        val sentRequest = mockMessagingProvider.dispatchedSmsRequests.first()
        assertEquals(validPhone, sentRequest.recipientPhone)
        assertEquals(branchA, sentRequest.branchId)

        // Verify immutable audit log recorded in Room
        val logs = dao.getAllSmsLogs().first()
        val latestLog = logs.firstOrNull { it.recipientPhone == validPhone && it.deliveryStatus.equals("sent", ignoreCase = true) }
        assertNotNull(latestLog)
        assertEquals("SENT", latestLog?.deliveryStatus?.uppercase())
    }

    @Test
    fun testSendStage_Offline_QueuesInRoomAndOutbox_NeverClaimsSent() = runBlocking {
        // Simulate offline environment
        viewModel.setOnlineForTesting(false)

        val draft = CommunicationDraftItem(
            id = "DRAFT_TEST_04",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Vaccine clinic reminder for tomorrow morning.",
            channel = "WhatsApp",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_MOCK_TEST_04",
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        var dispatchCompleted = false
        var dispatchSuccess = false
        var resultMsg: String? = null
        viewModel.dispatchCommunication(draft.id) { success, msg ->
            dispatchCompleted = true
            dispatchSuccess = success
            resultMsg = msg
        }
        waitForCondition { dispatchCompleted }

        assertTrue("Dispatch callback must be invoked", dispatchCompleted)
        assertFalse("Offline queueing does not report online dispatch success", dispatchSuccess)
        assertTrue(resultMsg?.contains("queued in Outbox", ignoreCase = true) == true)

        // Verify draft state updated to OFFLINE_PENDING (never claimed as SENT!)
        val updatedDraft = viewModel.communicationDrafts.value.first { it.id == draft.id }
        assertEquals(CommunicationStatus.OFFLINE_PENDING, updatedDraft.status)

        // Verify provider was NEVER contacted while offline
        assertEquals(0, mockMessagingProvider.dispatchedWhatsAppRequests.size)
        assertEquals(0, mockMessagingProvider.dispatchedSmsRequests.size)

        // Verify durable outbox record and Room log were created with QUEUED status
        val pendingOutbox = dao.getPendingOutboxRecords()
        val messageOutbox = pendingOutbox.filter { it.entityType == "OUTBOUND_MESSAGE" }
        assertTrue(messageOutbox.isNotEmpty())
        assertEquals(branchA, messageOutbox.first().branchId)

        val smsLogs = dao.getAllSmsLogs().first()
        val offlineLog = smsLogs.firstOrNull { it.clientTransactionId == draft.clientTransactionId }
        assertNotNull(offlineLog)
        assertEquals("QUEUED", offlineLog?.deliveryStatus?.uppercase())
        assertNotEquals("SENT", offlineLog?.deliveryStatus?.uppercase())
    }

    @Test
    fun testReconciliation_UpdatesCarrierDeliveryStatus() = runBlocking {
        viewModel.setOnlineForTesting(true)

        val draft = CommunicationDraftItem(
            id = "DRAFT_TEST_05",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Your lab test results are ready for clinical review.",
            channel = "SMS",
            messageType = "Clinical Follow-up",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_MOCK_TEST_05",
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        var dispatched = false
        viewModel.dispatchCommunication(draft.id) { _, _ -> dispatched = true }
        waitForCondition { dispatched }

        val logs = dao.getAllSmsLogs().first()
        val sentLog = logs.first { it.recipientPhone == validPhone && it.deliveryStatus.equals("sent", ignoreCase = true) }
        assertEquals("SENT", sentLog.deliveryStatus.uppercase())

        // Simulate provider confirming delivery
        val sid = sentLog.twilioSid!!
        mockMessagingProvider.messageStatusStore[sid] = DeliveryStatusResult.StatusKnown(
            providerMessageId = sid,
            status = "DELIVERED",
            rawStatus = "delivered",
            isTerminal = true
        )

        var reconciliationFeedback: String? = null
        viewModel.reconcileMessageDeliveryStatus(sentLog.id) { feedback ->
            reconciliationFeedback = feedback
        }
        waitForCondition { reconciliationFeedback != null }

        assertTrue(reconciliationFeedback?.contains("DELIVERED", ignoreCase = true) == true)

        val refreshedLog = dao.getSmsLogById(sentLog.id)
        assertNotNull(refreshedLog)
        assertEquals("DELIVERED", refreshedLog?.deliveryStatus?.uppercase())
    }

    @Test
    fun testCommunicationStatus_AllNineStatusesDistinct() {
        val allStatuses = CommunicationStatus.values()
        assertEquals(9, allStatuses.size)

        // Assert all expected statuses exist with unique display names
        val displayNames = allStatuses.map { it.displayName }.toSet()
        assertEquals(allStatuses.size, displayNames.size)

        assertTrue(allStatuses.contains(CommunicationStatus.DRAFT))
        assertTrue(allStatuses.contains(CommunicationStatus.AWAITING_APPROVAL))
        assertTrue(allStatuses.contains(CommunicationStatus.APPROVED))
        assertTrue(allStatuses.contains(CommunicationStatus.QUEUED))
        assertTrue(allStatuses.contains(CommunicationStatus.SENDING))
        assertTrue(allStatuses.contains(CommunicationStatus.SENT))
        assertTrue(allStatuses.contains(CommunicationStatus.DELIVERED))
        assertTrue(allStatuses.contains(CommunicationStatus.FAILED))
        assertTrue(allStatuses.contains(CommunicationStatus.OFFLINE_PENDING))
    }

    @Test
    fun testMissingBranchIdentity_FailsClosed() = runBlocking {
        // Unset active branch identity
        viewModel.setActiveBranchIdForTesting("")

        val draft = CommunicationDraftItem(
            id = "DRAFT_TEST_NO_BRANCH",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Test message missing branch context",
            channel = "SMS",
            messageType = "General",
            branchId = "", // Missing branch lineage
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_MOCK_NO_BRANCH",
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        var resultSuccess: Boolean? = null
        var errorMsg: String? = null
        viewModel.dispatchCommunication(draft.id) { success, msg ->
            resultSuccess = success
            errorMsg = msg
        }
        waitForCondition { resultSuccess != null }

        assertFalse("Dispatch must fail closed without branch identity", resultSuccess == true)
        assertTrue(errorMsg?.contains("branch", ignoreCase = true) == true)
        assertEquals(0, mockMessagingProvider.dispatchedSmsRequests.size)
    }

    @Test
    fun testMissingUserIdentity_FailsClosed() = runBlocking {
        // Unset authenticated user identity
        viewModel.setCurrentUserUidForTesting("")

        val draft = CommunicationDraftItem(
            id = "DRAFT_TEST_NO_USER",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Test message missing authenticated user identity",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = "", // Missing originating user lineage
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_MOCK_NO_USER",
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        var resultSuccess: Boolean? = null
        var errorMsg: String? = null
        viewModel.dispatchCommunication(draft.id) { success, msg ->
            resultSuccess = success
            errorMsg = msg
        }
        waitForCondition { resultSuccess != null }

        assertFalse("Dispatch must fail closed without authenticated user identity", resultSuccess == true)
        assertTrue(errorMsg?.contains("user", ignoreCase = true) == true || errorMsg?.contains("identity", ignoreCase = true) == true)
        assertEquals(0, mockMessagingProvider.dispatchedSmsRequests.size)
    }

    @Test
    fun testProviderFailure_RemainsFailed() = runBlocking {
        viewModel.setOnlineForTesting(true)
        mockMessagingProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.TRANSIENT_FAILURE

        val draft = CommunicationDraftItem(
            id = "DRAFT_TEST_FAIL",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Clinical advisory under network outage",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_MOCK_FAIL",
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        var dispatchFinished = false
        var errorMsg: String? = null
        viewModel.dispatchCommunication(draft.id) { success, msg ->
            dispatchFinished = true
            errorMsg = msg
        }
        waitForCondition { dispatchFinished }

        val failedDraft = viewModel.communicationDrafts.value.first { it.id == draft.id }
        assertEquals(CommunicationStatus.FAILED, failedDraft.status)
        assertNotNull(failedDraft.errorMessage)
        assertTrue(failedDraft.isRetryable)

        // Verify Room log is recorded as TRANSIENT_FAILED and never claimed SENT
        val logs = dao.getAllSmsLogs().first()
        val latestLog = logs.firstOrNull { it.clientTransactionId == draft.clientTransactionId }
        assertNotNull(latestLog)
        assertNotEquals("SENT", latestLog?.deliveryStatus?.uppercase())
    }

    @Test
    fun testRetryOccursOnlyForRetryableFailures() = runBlocking {
        viewModel.setOnlineForTesting(true)

        // 1. Insert permanent failure log in Room
        val permanentFailedLog = OutboundSmsLog(
            id = 991,
            globalId = "MSG_PERM_FAIL",
            clientTransactionId = "TX_PERM_FAIL",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Permanent rejection notice",
            deliveryStatus = "FAILED", // Permanent terminal failure
            channel = "SMS",
            retryCount = 0
        )
        dao.insertSmsLog(permanentFailedLog)

        var retryPermanentSuccess: Boolean? = null
        var retryPermanentMsg: String? = null
        viewModel.retryCommunicationDispatch(991) { success, msg ->
            retryPermanentSuccess = success
            retryPermanentMsg = msg
        }
        waitForCondition { retryPermanentSuccess != null }

        assertFalse("Retry on permanently failed message must be rejected", retryPermanentSuccess == true)
        assertTrue(retryPermanentMsg?.contains("Cannot retry", ignoreCase = true) == true || retryPermanentMsg?.contains("failed", ignoreCase = true) == true)

        // 2. Insert transient failure log in Room
        val transientFailedLog = OutboundSmsLog(
            id = 992,
            globalId = "MSG_TRANSIENT_FAIL",
            clientTransactionId = "TX_TRANSIENT_FAIL",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            recipientPhone = validPhone,
            messageContent = "Transient timeout notice",
            deliveryStatus = "TRANSIENT_FAILED", // Retryable failure
            channel = "SMS",
            retryCount = 0
        )
        dao.insertSmsLog(transientFailedLog)

        mockMessagingProvider.simulatedBehavior = MockMessagingProvider.SimulatedBehavior.SUCCESS
        var retryTransientSuccess: Boolean? = null
        viewModel.retryCommunicationDispatch(992) { success, _ ->
            retryTransientSuccess = success
        }
        waitForCondition { retryTransientSuccess != null }

        assertTrue("Retry on transient failure should succeed", retryTransientSuccess == true)
        val retriedLog = dao.getSmsLogById(992)
        assertEquals("SENT", retriedLog?.deliveryStatus?.uppercase())
    }

    @Test
    fun testTemplateGeneration_DoesNotInventUnsupportedFacts() {
        val presets = com.example.data.communication.ClinicalTemplatePreset.PRESETS
        assertTrue(presets.isNotEmpty())

        for (preset in presets) {
            val text = preset.templateText
            // Verify no unsupported operational or clinical assertions are baked into templates as fact
            assertFalse("Template '${preset.id}' should not claim verified status as fact", text.contains("is verified", ignoreCase = true))
            assertFalse("Template '${preset.id}' should not claim replenishment or reserved allocation without proof", text.contains("replenished", ignoreCase = true) && text.contains("reserved", ignoreCase = true))
            assertFalse("Template '${preset.id}' should not claim consultation today without verification", text.contains("consultation today", ignoreCase = true))
            assertFalse("Template '${preset.id}' should not claim rigid refill timeline as fact", text.contains("in the next 3 days", ignoreCase = true))
        }
    }

    @Test
    fun testMessageLineageAndIdempotencyPreserved() = runBlocking {
        viewModel.setOnlineForTesting(true)
        val customTxId = "TX_IDEMP_TEST_${UUID.randomUUID().toString().take(8)}"
        val customGlobalId = "MSG_GLOBAL_${UUID.randomUUID().toString().take(8)}"

        val draft = CommunicationDraftItem(
            id = "DRAFT_LINEAGE_TEST",
            globalId = customGlobalId,
            clientTransactionId = customTxId,
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Lineage and idempotency verification.",
            channel = "SMS",
            messageType = "Refill Due",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_MOCK_LINEAGE",
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        var dispatchDone = false
        viewModel.dispatchCommunication(draft.id) { _, _ -> dispatchDone = true }
        waitForCondition { dispatchDone }

        val dispatchedReq = mockMessagingProvider.dispatchedSmsRequests.firstOrNull { it.clientTransactionId == customTxId }
        assertNotNull("Authoritative transport gateway must receive unchanged clientTransactionId", dispatchedReq)
        assertEquals(customGlobalId, dispatchedReq?.globalId)
        assertEquals(branchA, dispatchedReq?.branchId)
        assertEquals(pharmacistUid, dispatchedReq?.originatingUserUid)

        val recordedLog = dao.getAllSmsLogs().first().firstOrNull { it.clientTransactionId == customTxId }
        assertNotNull(recordedLog)
        assertEquals(branchA, recordedLog?.branchId)
        assertEquals(pharmacistUid, recordedLog?.originatingUserUid)
    }

    @Test
    fun testApprovedDraft_FieldMutation_InvalidatesApprovalToDraft() = runBlocking {
        // 1. Setup an APPROVED draft with authoritative approvalId
        val draft = CommunicationDraftItem(
            id = "DRAFT_MUTATION_TEST",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Your blood pressure medication is approved for dispatch.",
            channel = "SMS",
            messageType = "Clinical Follow-up",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_INITIAL_123",
            approvalNotes = "Clinically verified",
            approvedByName = "Dr. Amaka Pharmacist",
            approvedByUid = pharmacistUid,
            approvedAt = System.currentTimeMillis()
        )
        viewModel.saveCommunicationDraft(draft)
        viewModel.setCommunicationWorkspaceStepForTesting(CommunicationLifecycleStep.SEND)
        ShadowLooper.idleMainLooper()

        val initialStored = viewModel.communicationDrafts.value.first { it.id == draft.id }
        assertEquals(CommunicationStatus.APPROVED, initialStored.status)
        assertEquals("APPR_INITIAL_123", initialStored.approvalId)
        assertEquals(CommunicationLifecycleStep.SEND, viewModel.communicationWorkspaceStep.value)

        // 2. Mutate an approval-bound field (messageContent)
        val modifiedDraft = initialStored.copy(
            messageContent = "TAMPERED: Modified message content without re-approval."
        )
        viewModel.saveCommunicationDraft(modifiedDraft)
        ShadowLooper.idleMainLooper()

        // 3. Verify approval is invalidated and state resets to DRAFT
        val postMutationDraft = viewModel.communicationDrafts.value.first { it.id == draft.id }
        assertEquals("Mutation of messageContent must invalidate approval to DRAFT", CommunicationStatus.DRAFT, postMutationDraft.status)
        assertNull("approvalId must be cleared", postMutationDraft.approvalId)
        assertNull("approvalNotes must be cleared", postMutationDraft.approvalNotes)
        assertNull("approvedByName must be cleared", postMutationDraft.approvedByName)
        assertNull("approvedByUid must be cleared", postMutationDraft.approvedByUid)
        assertNull("approvedAt must be cleared", postMutationDraft.approvedAt)
        assertEquals("Workspace step must revert back to APPROVE", CommunicationLifecycleStep.APPROVE, viewModel.communicationWorkspaceStep.value)

        // 4. Attempting to dispatch this invalidated draft must fail closed
        var dispatchSuccess: Boolean? = null
        var dispatchMsg: String? = null
        viewModel.dispatchCommunication(draft.id) { success, msg ->
            dispatchSuccess = success
            dispatchMsg = msg
        }
        waitForCondition { dispatchSuccess != null }

        assertFalse("Dispatching mutated/invalidated draft must fail", dispatchSuccess == true)
        assertTrue(dispatchMsg?.contains("APPROVED", ignoreCase = true) == true)
        assertEquals(0, mockMessagingProvider.dispatchedSmsRequests.size)
    }

    @Test
    fun testApprovedDraft_PhoneNumberMutation_InvalidatesApprovalToDraft() = runBlocking {
        val draft = CommunicationDraftItem(
            id = "DRAFT_PHONE_MUTATION_TEST",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Appointment confirmation.",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_PHONE_TEST_01",
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        // Mutate recipient phone number
        val modifiedDraft = draft.copy(phoneNumber = "+2348099999999")
        viewModel.saveCommunicationDraft(modifiedDraft)
        ShadowLooper.idleMainLooper()

        val postMutation = viewModel.communicationDrafts.value.first { it.id == draft.id }
        assertEquals(CommunicationStatus.DRAFT, postMutation.status)
        assertNull(postMutation.approvalId)
    }

    @Test
    fun testAuthoritativeApprovalRequired_CannotDispatchWithoutApprovalId() = runBlocking {
        viewModel.setOnlineForTesting(true)

        // Directly injecting APPROVED status without approvalId must be rejected
        val illegitimateDraft = CommunicationDraftItem(
            id = "DRAFT_NO_APPROVAL_ID",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Bypassing approval endpoint.",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = null // Missing authoritative approval
        )
        viewModel.saveCommunicationDraft(illegitimateDraft)
        ShadowLooper.idleMainLooper()

        // saveCommunicationDraft must demote this to DRAFT
        val stored = viewModel.communicationDrafts.value.first { it.id == illegitimateDraft.id }
        assertEquals("Draft lacking approvalId cannot be stored as APPROVED", CommunicationStatus.DRAFT, stored.status)

        var dispatchSuccess: Boolean? = null
        var dispatchMsg: String? = null
        viewModel.dispatchCommunication(illegitimateDraft.id) { success, msg ->
            dispatchSuccess = success
            dispatchMsg = msg
        }
        waitForCondition { dispatchSuccess != null }

        assertFalse("Cannot dispatch without valid approvalId", dispatchSuccess == true)
        assertEquals(0, mockMessagingProvider.dispatchedSmsRequests.size)
    }

    @Test
    fun testBranchMismatch_FailsClosed() = runBlocking {
        viewModel.setOnlineForTesting(true)
        viewModel.setActiveBranchIdForTesting(branchA)

        // Draft belongs to a different branch than active branch
        val mismatchedDraft = CommunicationDraftItem(
            id = "DRAFT_BRANCH_MISMATCH",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Branch authorization test.",
            channel = "SMS",
            messageType = "General",
            branchId = "BRANCH_TEST_B", // Mismatch with branchA!
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.AWAITING_APPROVAL
        )
        viewModel.saveCommunicationDraft(mismatchedDraft)
        ShadowLooper.idleMainLooper()

        // 1. Approval must fail closed due to branch context mismatch
        var approveSuccess: Boolean? = null
        var approveMsg: String? = null
        viewModel.approveCommunication(mismatchedDraft.id, "Attempting approval across branch boundary") { success, msg ->
            approveSuccess = success
            approveMsg = msg
        }
        waitForCondition { approveSuccess != null }

        assertFalse("Cross-branch approval must fail closed", approveSuccess == true)
        assertTrue(approveMsg?.contains("branch", ignoreCase = true) == true)

        // 2. Dispatch must also fail closed due to branch context mismatch
        val approvedMismatched = mismatchedDraft.copy(
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_FAKE_01"
        )
        viewModel.saveCommunicationDraft(approvedMismatched)
        ShadowLooper.idleMainLooper()

        var dispatchSuccess: Boolean? = null
        var dispatchMsg: String? = null
        viewModel.dispatchCommunication(approvedMismatched.id) { success, msg ->
            dispatchSuccess = success
            dispatchMsg = msg
        }
        waitForCondition { dispatchSuccess != null }

        assertFalse("Cross-branch dispatch must fail closed", dispatchSuccess == true)
        assertTrue(dispatchMsg?.contains("branch", ignoreCase = true) == true)
        assertEquals(0, mockMessagingProvider.dispatchedSmsRequests.size)
    }

    @Test
    fun testUnauthenticatedSession_RejectsApprovalAndDispatch() = runBlocking {
        // Clear all auth overrides to simulate logged-out session
        com.example.data.auth.AuthRepository.clearTestOverrides()

        val draft = CommunicationDraftItem(
            id = "DRAFT_UNAUTH_TEST",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Unauthenticated clinical action test.",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.AWAITING_APPROVAL
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        // 1. Approval must fail closed without authenticated session
        var approveSuccess: Boolean? = null
        var approveMsg: String? = null
        viewModel.approveCommunication(draft.id, "Unauthenticated note") { success, msg ->
            approveSuccess = success
            approveMsg = msg
        }
        waitForCondition { approveSuccess != null }

        assertFalse("Approval must fail closed without authenticated user", approveSuccess == true)
        assertTrue(approveMsg?.contains("Authentication", ignoreCase = true) == true)

        // 2. Dispatch must fail closed without authenticated session
        val approvedDraft = draft.copy(
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_VALID_123"
        )
        viewModel.saveCommunicationDraft(approvedDraft)
        ShadowLooper.idleMainLooper()

        var dispatchSuccess: Boolean? = null
        var dispatchMsg: String? = null
        viewModel.dispatchCommunication(approvedDraft.id) { success, msg ->
            dispatchSuccess = success
            dispatchMsg = msg
        }
        waitForCondition { dispatchSuccess != null }

        assertFalse("Dispatch must fail closed without authenticated user", dispatchSuccess == true)
        assertTrue(dispatchMsg?.contains("identity", ignoreCase = true) == true || dispatchMsg?.contains("Authentication", ignoreCase = true) == true)
        assertEquals(0, mockMessagingProvider.dispatchedSmsRequests.size)
    }
}
