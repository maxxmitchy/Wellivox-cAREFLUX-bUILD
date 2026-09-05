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
            status = CommunicationStatus.APPROVED,
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        var dispatchCompleted = false
        var resultMsg: String? = null
        viewModel.dispatchCommunication(draft.id) { success, msg ->
            dispatchCompleted = true
            resultMsg = msg
        }
        waitForCondition { dispatchCompleted }

        assertTrue("Dispatch should complete: $resultMsg", dispatchCompleted)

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
            status = CommunicationStatus.APPROVED,
            approvedByName = "Dr. Amaka Pharmacist"
        )
        viewModel.saveCommunicationDraft(draft)
        ShadowLooper.idleMainLooper()

        var dispatchCompleted = false
        var resultMsg: String? = null
        viewModel.dispatchCommunication(draft.id) { success, msg ->
            dispatchCompleted = true
            resultMsg = msg
        }
        waitForCondition { dispatchCompleted }

        assertTrue("Offline queuing should complete: $resultMsg", dispatchCompleted)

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
            status = CommunicationStatus.APPROVED,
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
}
