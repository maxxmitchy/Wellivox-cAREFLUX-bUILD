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
            approvalId = "APPR_TEST_03",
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
            approvalId = "APPR_TEST_04",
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
            approvalId = "APPR_TEST_05",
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
        val sid = sentLog.providerMessageId!!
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
            approvalId = "APPR_TEST_NO_BRANCH",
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
            approvalId = "APPR_TEST_NO_USER",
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
            approvalId = "APPR_TEST_FAIL",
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
            approvalId = "APPR_TEST_LINEAGE",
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

    // --- UI/UX-08.4 Invariant Tests ---

    @Test
    fun testSaveDraft_ApprovedWithNullApprovalId_NormalizedToDraftAndMetadataCleared() = runBlocking {
        val draft = CommunicationDraftItem(
            id = "DRAFT_NULL_APPR_ID",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Testing null approvalId normalization",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = null,
            approvalNotes = "Some notes",
            approvedByUid = pharmacistUid,
            approvedByName = "Dr. Amaka Pharmacist",
            approvedAt = 123456789L
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        val saved = viewModel.communicationDrafts.value.first { it.id == draft.id }
        assertEquals(CommunicationStatus.DRAFT, saved.status)
        assertNull("approvalId must be cleared", saved.approvalId)
        assertNull("approvalNotes must be cleared", saved.approvalNotes)
        assertNull("approvedByUid must be cleared", saved.approvedByUid)
        assertNull("approvedByName must be cleared", saved.approvedByName)
        assertNull("approvedAt must be cleared", saved.approvedAt)
    }

    @Test
    fun testSaveDraft_ApprovedWithBlankApprovalId_NormalizedToDraftAndMetadataCleared() = runBlocking {
        val draft = CommunicationDraftItem(
            id = "DRAFT_BLANK_APPR_ID",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Testing blank approvalId normalization",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "   ",
            approvalNotes = "Some notes",
            approvedByUid = pharmacistUid,
            approvedByName = "Dr. Amaka Pharmacist",
            approvedAt = 123456789L
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        val saved = viewModel.communicationDrafts.value.first { it.id == draft.id }
        assertEquals(CommunicationStatus.DRAFT, saved.status)
        assertNull("approvalId must be cleared", saved.approvalId)
        assertNull("approvalNotes must be cleared", saved.approvalNotes)
        assertNull("approvedByUid must be cleared", saved.approvedByUid)
        assertNull("approvedByName must be cleared", saved.approvedByName)
        assertNull("approvedAt must be cleared", saved.approvedAt)
    }

    @Test
    fun testApprovedDraft_ChangingMessageContent_InvalidatesApproval() = runBlocking {
        val initialDraft = CommunicationDraftItem(
            id = "DRAFT_CHANGE_CONTENT",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Initial valid message",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_001",
            approvalNotes = "Initial approval",
            approvedByUid = pharmacistUid,
            approvedByName = "Dr. Amaka Pharmacist",
            approvedAt = System.currentTimeMillis()
        )
        viewModel.saveCommunicationDraft(initialDraft)
        viewModel.setCommunicationWorkspaceStepForTesting(CommunicationLifecycleStep.SEND)
        ShadowLooper.idleMainLooper()

        val modifiedDraft = initialDraft.copy(messageContent = "Modified message content")
        viewModel.saveCommunicationDraft(modifiedDraft)
        ShadowLooper.idleMainLooper()

        val saved = viewModel.communicationDrafts.value.first { it.id == initialDraft.id }
        assertEquals(CommunicationStatus.DRAFT, saved.status)
        assertNull(saved.approvalId)
        assertNull(saved.approvalNotes)
        assertNull(saved.approvedByUid)
        assertNull(saved.approvedByName)
        assertNull(saved.approvedAt)
        assertEquals(CommunicationLifecycleStep.APPROVE, viewModel.communicationWorkspaceStep.value)
    }

    @Test
    fun testApprovedDraft_ChangingPhoneNumber_InvalidatesApproval() = runBlocking {
        val initialDraft = CommunicationDraftItem(
            id = "DRAFT_CHANGE_PHONE",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Initial valid message",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_002",
            approvalNotes = "Initial approval",
            approvedByUid = pharmacistUid,
            approvedByName = "Dr. Amaka Pharmacist",
            approvedAt = System.currentTimeMillis()
        )
        viewModel.saveCommunicationDraft(initialDraft)
        ShadowLooper.idleMainLooper()

        val modifiedDraft = initialDraft.copy(phoneNumber = "+2348099998888")
        viewModel.saveCommunicationDraft(modifiedDraft)
        ShadowLooper.idleMainLooper()

        val saved = viewModel.communicationDrafts.value.first { it.id == initialDraft.id }
        assertEquals(CommunicationStatus.DRAFT, saved.status)
        assertNull(saved.approvalId)
        assertNull(saved.approvalNotes)
        assertNull(saved.approvedByUid)
        assertNull(saved.approvedByName)
        assertNull(saved.approvedAt)
    }

    @Test
    fun testApprovedDraft_ChangingChannel_InvalidatesApproval() = runBlocking {
        val initialDraft = CommunicationDraftItem(
            id = "DRAFT_CHANGE_CHANNEL",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Initial valid message",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_003",
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(initialDraft)
        ShadowLooper.idleMainLooper()

        val modifiedDraft = initialDraft.copy(channel = "WhatsApp")
        viewModel.saveCommunicationDraft(modifiedDraft)
        ShadowLooper.idleMainLooper()

        val saved = viewModel.communicationDrafts.value.first { it.id == initialDraft.id }
        assertEquals(CommunicationStatus.DRAFT, saved.status)
        assertNull(saved.approvalId)
    }

    @Test
    fun testApprovedDraft_ChangingMessageType_InvalidatesApproval() = runBlocking {
        val initialDraft = CommunicationDraftItem(
            id = "DRAFT_CHANGE_TYPE",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Initial valid message",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_004",
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(initialDraft)
        ShadowLooper.idleMainLooper()

        val modifiedDraft = initialDraft.copy(messageType = "Clinical Follow-up")
        viewModel.saveCommunicationDraft(modifiedDraft)
        ShadowLooper.idleMainLooper()

        val saved = viewModel.communicationDrafts.value.first { it.id == initialDraft.id }
        assertEquals(CommunicationStatus.DRAFT, saved.status)
        assertNull(saved.approvalId)
    }

    @Test
    fun testApprovedDraft_ChangingGlobalId_InvalidatesApproval() = runBlocking {
        val initialDraft = CommunicationDraftItem(
            id = "DRAFT_CHANGE_GLOBAL_ID",
            globalId = "GLOBAL_ID_INITIAL",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Initial valid message",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_005",
            approvalNotes = "Initial approval",
            approvedByUid = pharmacistUid,
            approvedByName = "Dr. Amaka Pharmacist",
            approvedAt = System.currentTimeMillis()
        )
        viewModel.saveCommunicationDraft(initialDraft)
        viewModel.setCommunicationWorkspaceStepForTesting(CommunicationLifecycleStep.SEND)
        ShadowLooper.idleMainLooper()

        val modifiedDraft = initialDraft.copy(globalId = "GLOBAL_ID_CHANGED")
        viewModel.saveCommunicationDraft(modifiedDraft)
        ShadowLooper.idleMainLooper()

        val saved = viewModel.communicationDrafts.value.first { it.id == initialDraft.id }
        assertEquals(CommunicationStatus.DRAFT, saved.status)
        assertNull(saved.approvalId)
        assertNull(saved.approvalNotes)
        assertNull(saved.approvedByUid)
        assertNull(saved.approvedByName)
        assertNull(saved.approvedAt)
        assertEquals(CommunicationLifecycleStep.APPROVE, viewModel.communicationWorkspaceStep.value)
    }

    @Test
    fun testApprovedDraft_ChangingBranchId_InvalidatesApproval() = runBlocking {
        val initialDraft = CommunicationDraftItem(
            id = "DRAFT_CHANGE_BRANCH",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Initial valid message",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_006",
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(initialDraft)
        ShadowLooper.idleMainLooper()

        val modifiedDraft = initialDraft.copy(branchId = "BRANCH_NEW_002")
        viewModel.saveCommunicationDraft(modifiedDraft)
        ShadowLooper.idleMainLooper()

        val saved = viewModel.communicationDrafts.value.first { it.id == initialDraft.id }
        assertEquals(CommunicationStatus.DRAFT, saved.status)
        assertNull(saved.approvalId)
    }

    @Test
    fun testActiveBranchMissing_ApprovalAndDispatchRejected() = runBlocking {
        viewModel.setActiveBranchIdForTesting("")

        val draft = CommunicationDraftItem(
            id = "DRAFT_NO_ACTIVE_BRANCH",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Test missing active branch",
            channel = "SMS",
            messageType = "General",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.AWAITING_APPROVAL
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        // 1. Approval rejected
        var approveResult: Boolean? = null
        var approveMsg: String? = null
        viewModel.approveCommunication(draft.id, "Approval test") { success, msg ->
            approveResult = success
            approveMsg = msg
        }
        waitForCondition { approveResult != null }
        assertFalse("Approval must fail when active branch is missing", approveResult == true)
        assertTrue(approveMsg?.contains("branch", ignoreCase = true) == true)

        // 2. Dispatch rejected even if draft claims APPROVED with approvalId
        val approvedDraft = draft.copy(
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_VALID_99"
        )
        viewModel.saveCommunicationDraft(approvedDraft)
        ShadowLooper.idleMainLooper()

        var dispatchResult: Boolean? = null
        var dispatchMsg: String? = null
        viewModel.dispatchCommunication(approvedDraft.id) { success, msg ->
            dispatchResult = success
            dispatchMsg = msg
        }
        waitForCondition { dispatchResult != null }
        assertFalse("Dispatch must fail when active branch is missing", dispatchResult == true)
        assertTrue(dispatchMsg?.contains("branch", ignoreCase = true) == true)
        assertEquals(0, mockMessagingProvider.dispatchedSmsRequests.size)
    }

    @Test
    fun testDraftBranchMissing_ApprovalAndDispatchRejected() = runBlocking {
        viewModel.setActiveBranchIdForTesting(branchA)

        val draft = CommunicationDraftItem(
            id = "DRAFT_NO_DRAFT_BRANCH",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Test missing draft branch",
            channel = "SMS",
            messageType = "General",
            branchId = "", // Missing branch on draft
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.AWAITING_APPROVAL
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        // 1. Approval rejected
        var approveResult: Boolean? = null
        var approveMsg: String? = null
        viewModel.approveCommunication(draft.id, "Approval test") { success, msg ->
            approveResult = success
            approveMsg = msg
        }
        waitForCondition { approveResult != null }
        assertFalse("Approval must fail when draft branch is missing", approveResult == true)
        assertTrue(approveMsg?.contains("branch", ignoreCase = true) == true)

        // 2. Dispatch rejected
        val approvedDraft = draft.copy(
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_VALID_98"
        )
        viewModel.saveCommunicationDraft(approvedDraft)
        ShadowLooper.idleMainLooper()

        var dispatchResult: Boolean? = null
        var dispatchMsg: String? = null
        viewModel.dispatchCommunication(approvedDraft.id) { success, msg ->
            dispatchResult = success
            dispatchMsg = msg
        }
        waitForCondition { dispatchResult != null }
        assertFalse("Dispatch must fail when draft branch is missing", dispatchResult == true)
        assertTrue(dispatchMsg?.contains("branch", ignoreCase = true) == true)
        assertEquals(0, mockMessagingProvider.dispatchedSmsRequests.size)
    }

    @Test
    fun testBranchMismatch_ApprovalAndDispatchRejected() = runBlocking {
        viewModel.setActiveBranchIdForTesting(branchA)

        val draft = CommunicationDraftItem(
            id = "DRAFT_BRANCH_MISMATCH",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Test mismatched branches",
            channel = "SMS",
            messageType = "General",
            branchId = "BRANCH_DIFFERENT", // Does not match branchA
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.AWAITING_APPROVAL
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        // 1. Approval rejected
        var approveResult: Boolean? = null
        var approveMsg: String? = null
        viewModel.approveCommunication(draft.id, "Approval test") { success, msg ->
            approveResult = success
            approveMsg = msg
        }
        waitForCondition { approveResult != null }
        assertFalse("Approval must fail when active branch != draft branch", approveResult == true)
        assertTrue(approveMsg?.contains("Inconsistent branch context", ignoreCase = true) == true)

        // 2. Dispatch rejected
        val approvedDraft = draft.copy(
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_VALID_97"
        )
        viewModel.saveCommunicationDraft(approvedDraft)
        ShadowLooper.idleMainLooper()

        var dispatchResult: Boolean? = null
        var dispatchMsg: String? = null
        viewModel.dispatchCommunication(approvedDraft.id) { success, msg ->
            dispatchResult = success
            dispatchMsg = msg
        }
        waitForCondition { dispatchResult != null }
        assertFalse("Dispatch must fail when active branch != draft branch", dispatchResult == true)
        assertTrue(dispatchMsg?.contains("Inconsistent branch context", ignoreCase = true) == true)
        assertEquals(0, mockMessagingProvider.dispatchedSmsRequests.size)
    }

    @Test
    fun testValidApprovedWithApprovalIdAndMatchingBranch_RemainsDispatchable() = runBlocking {
        viewModel.setOnlineForTesting(true)
        viewModel.setActiveBranchIdForTesting(branchA)

        val draft = CommunicationDraftItem(
            id = "DRAFT_LEGIT_DISPATCHABLE",
            customerId = 101,
            customerName = "Tunde Adebayo",
            phoneNumber = validPhone,
            messageContent = "Fully legitimate dispatchable message",
            channel = "SMS",
            messageType = "Clinical Follow-up",
            branchId = branchA,
            originatingUserUid = pharmacistUid,
            status = CommunicationStatus.APPROVED,
            approvalId = "APPR_VALID_AUTHORITATIVE",
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        val saved = viewModel.communicationDrafts.value.first { it.id == draft.id }
        assertEquals(CommunicationStatus.APPROVED, saved.status)
        assertEquals("APPR_VALID_AUTHORITATIVE", saved.approvalId)

        var dispatchCompleted = false
        var dispatchSuccess = false
        var dispatchMsg: String? = null
        viewModel.dispatchCommunication(draft.id) { success, msg ->
            dispatchCompleted = true
            dispatchSuccess = success
            dispatchMsg = msg
        }
        waitForCondition { dispatchCompleted }

        assertTrue("Valid APPROVED message with approvalId must dispatch successfully: $dispatchMsg", dispatchSuccess)
        assertEquals(1, mockMessagingProvider.dispatchedSmsRequests.size)
        assertEquals(validPhone, mockMessagingProvider.dispatchedSmsRequests.first().recipientPhone)
    }
}
