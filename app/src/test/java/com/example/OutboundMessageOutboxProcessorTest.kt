package com.example

import android.content.Context
import java.io.File
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.Customer
import com.example.data.CustomerBranch
import com.example.data.Organization
import com.example.data.OutboundSmsLog
import com.example.data.PharmacyDatabase
import com.example.data.PharmacyRepository
import com.example.data.User
import com.example.data.UserBranchAccess
import com.example.data.sync.SyncOutboxRecord
import com.example.transport.DeliveryStatusResult
import com.example.transport.MessagingTransportGateway
import com.example.transport.OutboundMessageRequest
import com.example.transport.TransportDispatchResult
import com.example.work.processOutboundMessageOutbox
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OutboundMessageOutboxProcessorTest {
    private lateinit var db: PharmacyDatabase
    private lateinit var dao: com.example.data.PharmacyDao
    private lateinit var repository: PharmacyRepository
    private lateinit var gateway: TestGateway

    private val branchId = "BRANCH_OUTBOUND_TEST"
    private val userUid = "USER_OUTBOUND_TEST"

    private class TestGateway : MessagingTransportGateway {
        var smsCalls = 0
        var whatsAppCalls = 0
        var nextSmsResult: TransportDispatchResult = TransportDispatchResult.Success(
            providerMessageId = "MSG_PROVIDER_TEST",
            channel = "SMS",
            provider = "TestGateway"
        )

        override suspend fun dispatchSms(request: OutboundMessageRequest): TransportDispatchResult {
            smsCalls++
            return nextSmsResult
        }

        override suspend fun dispatchWhatsApp(request: OutboundMessageRequest): TransportDispatchResult {
            whatsAppCalls++
            return TransportDispatchResult.Success(
                providerMessageId = "WA_PROVIDER_TEST",
                channel = "WHATSAPP",
                provider = "TestGateway"
            )
        }

        override suspend fun queryDeliveryStatus(providerMessageId: String): DeliveryStatusResult =
            DeliveryStatusResult.StatusKnown(
                providerMessageId = providerMessageId,
                status = "SENT",
                rawStatus = "sent"
            )
    }

    @Before
    fun setUp(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.pharmacyDao()
        gateway = TestGateway()
        repository = PharmacyRepository(dao).also { it.testMessagingTransportGateway = gateway }

        dao.insertOrganization(Organization(id = 1, name = "Outbox Test Org", code = "OUTBOX_TEST"))
        dao.insertUser(
            User(
                id = 1,
                fullName = "Messaging Pharmacist",
                role = "Pharmacist",
                phoneNumber = "+2348011111111",
                globalId = userUid
            )
        )
        dao.insertUserBranchAccess(UserBranchAccess(id = 1, userId = 1, branchId = branchId))

        val recipientId = dao.insertCustomer(
            Customer(
                name = "Outbox Test Recipient",
                phoneNumber = "+2348033333333",
                branchId = branchId,
                originatingUserUid = userUid,
                consentWhatsApp = false
            )
        ).toInt()
        dao.insertCustomerBranch(
            CustomerBranch(
                customerId = recipientId,
                branchId = branchId,
                originatingUserUid = userUid
            )
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun createOutbox(
        status: String = "QUEUED",
        suffix: String = "01",
        channel: String = "SMS"
    ): SyncOutboxRecord {
        val globalId = "MSG_OUTBOX_$suffix"
        val txId = "TX_OUTBOX_$suffix"
        val log = OutboundSmsLog(
            globalId = globalId,
            clientTransactionId = txId,
            branchId = branchId,
            originatingUserUid = userUid,
            recipientPhone = "+2348033333333",
            messageContent = "Your prescription is ready for collection.",
            deliveryStatus = status,
            channel = channel
        )
        val payload = JSONObject()
            .put("action", "INITIATE")
            .put("globalId", globalId)
            .put("clientTransactionId", txId)
            .put("branchId", branchId)
            .put("originatingUserUid", userUid)
            .put("recipientPhone", log.recipientPhone)
            .put("messageContent", log.messageContent)
            .put("channel", channel)
            .put("deliveryStatus", "QUEUED")
            .toString()
        val outbox = SyncOutboxRecord(
            entityType = "OUTBOUND_MESSAGE",
            entityId = globalId,
            operationType = "UPSERT",
            payloadJson = payload,
            branchId = branchId,
            originatingUserUid = userUid,
            clientTransactionId = txId
        )
        dao.executeOutboundMessageInitiateTransaction(log, branchId, userUid, txId, outbox)
        return requireNotNull(dao.getOutboxRecordByClientTxId(txId))
    }

    private fun payloadMap(record: SyncOutboxRecord): Map<String, Any?> {
        val json = JSONObject(record.payloadJson)
        val keys = json.keys()
        val values = mutableMapOf<String, Any?>()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = json.get(key)
            values[key] = if (value == JSONObject.NULL) null else value
        }
        return values
    }

    @Test
    fun queuedInitiationSendsOnceAndTerminalReplayDoesNotDuplicate() = runBlocking {
        val record = createOutbox()
        val payload = payloadMap(record)

        val first = processOutboundMessageOutbox(record, payload, dao, repository, userUid)
        assertTrue(first.isSuccess)
        assertEquals(1, gateway.smsCalls)
        assertEquals("SENT", dao.getSmsLogByGlobalId(record.entityId)?.deliveryStatus)

        val replay = processOutboundMessageOutbox(record, payload, dao, repository, userUid)
        assertTrue(replay.isSuccess)
        assertEquals("Terminal replay must not send twice", 1, gateway.smsCalls)
    }

    @Test
    fun retryableTransportFailureLeavesOutboxRetryable() = runBlocking {
        gateway.nextSmsResult = TransportDispatchResult.Failed(
            error = "Temporary network failure",
            isRetryable = true,
            errorCode = "NETWORK_TEMPORARY",
            provider = "TestGateway"
        )
        val record = createOutbox(suffix = "02")

        val first = processOutboundMessageOutbox(record, payloadMap(record), dao, repository, userUid)
        assertTrue(first.isFailure)
        assertEquals("TRANSIENT_FAILED", dao.getSmsLogByGlobalId(record.entityId)?.deliveryStatus)

        gateway.nextSmsResult = TransportDispatchResult.Success(
            providerMessageId = "MSG_PROVIDER_RECOVERED",
            channel = "SMS",
            provider = "TestGateway"
        )
        val retry = processOutboundMessageOutbox(record, payloadMap(record), dao, repository, userUid)
        assertTrue(retry.isSuccess)
        assertEquals("SENT", dao.getSmsLogByGlobalId(record.entityId)?.deliveryStatus)
        assertEquals(2, gateway.smsCalls)
    }

    @Test
    fun statusUpdateOutboxIsAcknowledgedWithoutAnotherProviderCall() = runBlocking {
        val record = createOutbox(suffix = "03")
        val log = requireNotNull(dao.getSmsLogByGlobalId(record.entityId))
        val statusTxId = "TX_OUTBOX_03:STATUS:SENT:2"
        dao.executeOutboundMessageStatusUpdateTransaction(
            id = log.id,
            newStatus = "SENT",
            providerMessageId = "ALREADY_SENT",
            clientTransactionId = statusTxId,
            branchId = branchId,
            userUid = userUid
        )
        val statusRecord = requireNotNull(dao.getOutboxRecordByClientTxId(statusTxId))

        val result = processOutboundMessageOutbox(statusRecord, payloadMap(statusRecord), dao, repository, userUid)
        assertTrue(result.isSuccess)
        assertEquals(0, gateway.smsCalls)
        assertEquals(0, gateway.whatsAppCalls)
    }

    @Test
    fun malformedOutboxIdentityFailsClosedWithoutDispatch() = runBlocking {
        val record = createOutbox(suffix = "04")
        val validPayload = payloadMap(record)
        val invalidPayloads = listOf(
            validPayload + ("globalId" to "MSG_DIFFERENT"),
            validPayload + ("branchId" to "BRANCH_DIFFERENT"),
            validPayload + ("originatingUserUid" to "USER_DIFFERENT"),
            validPayload + ("clientTransactionId" to "TX_DIFFERENT")
        )

        invalidPayloads.forEach { payload ->
            val result = processOutboundMessageOutbox(record, payload, dao, repository, userUid)
            assertTrue(result.isFailure)
        }
        val forgedActor = "USER_DIFFERENT"
        val mismatchedActorRecord = record.copy(originatingUserUid = forgedActor)
        val mismatchedActorPayload = validPayload + ("originatingUserUid" to forgedActor)
        assertTrue(
            processOutboundMessageOutbox(
                mismatchedActorRecord,
                mismatchedActorPayload,
                dao,
                repository,
                userUid
            ).isFailure
        )
        assertEquals(0, gateway.smsCalls)
    }

    @Test
    fun whatsappReplayIsBlockedWhenExplicitConsentIsMissing() = runBlocking {
        val record = createOutbox(suffix = "07", channel = "WHATSAPP")

        val result = processOutboundMessageOutbox(record, payloadMap(record), dao, repository, userUid)

        assertTrue(result.isSuccess)
        assertEquals("No WhatsApp message may be sent without recorded consent", 0, gateway.whatsAppCalls)
        assertEquals(0, gateway.smsCalls)
        val updatedLog = requireNotNull(dao.getSmsLogByGlobalId(record.entityId))
        assertEquals("FAILED", updatedLog.deliveryStatus)
        assertTrue(updatedLog.errorMessage.orEmpty().contains("consent", ignoreCase = true))
    }

    @Test
    fun cloudSyncWorkerRoutesOutboundMessagesThroughTheDedicatedProcessor() {
        val relative = "src/main/java/com/example/work/CloudSyncWorker.kt"
        val candidates = listOf(File(relative), File("app/$relative"), File("../$relative"), File("../../$relative"))
        val workerSource = candidates.firstOrNull { it.exists() }?.readText()
            ?: error("CloudSyncWorker.kt not found from ${File(".").absolutePath}")
        assertTrue(workerSource.contains("if (inProgressRecord.entityType == \"OUTBOUND_MESSAGE\")"))
        assertTrue(workerSource.contains("return processOutboundMessageOutbox("))
    }

    @Test
    fun invalidInitiationOperationIsRejectedWithoutDispatch() = runBlocking {
        val record = createOutbox(suffix = "06").copy(operationType = "DELETE")

        val result = processOutboundMessageOutbox(record, payloadMap(record), dao, repository, userUid)
        assertTrue(result.isFailure)
        assertEquals(0, gateway.smsCalls)
    }

    @Test
    fun terminalFailedMessageIsAcknowledgedWithoutAutomaticRetry() = runBlocking {
        val record = createOutbox(status = "FAILED", suffix = "05")

        val result = processOutboundMessageOutbox(record, payloadMap(record), dao, repository, userUid)
        assertTrue(result.isSuccess)
        assertEquals(0, gateway.smsCalls)
    }
}