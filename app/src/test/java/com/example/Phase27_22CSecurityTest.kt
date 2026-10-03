package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.BackendApprovalApiRequest
import com.example.data.BackendApprovalApiResponse
import com.example.data.BackendDeliveryStatusApiResponse
import com.example.data.BackendSendMessageApiRequest
import com.example.data.BackendSendMessageApiResponse
import com.example.data.CarefluxBackendApiService
import com.example.transport.CarefluxBackendMessagingTransport
import com.example.transport.DeliveryStatusResult
import com.example.transport.OutboundMessageRequest
import com.example.transport.TransportDispatchResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase27_22CSecurityTest {

    // A. Android contains no privileged messaging-provider credentials in source
    @Test
    fun testA_AndroidContainsNoMessagingProviderPrivilegedCredentials() {
        val appSrcDir = File("src/main/java")
        if (appSrcDir.exists()) {
            val forbiddenKeywords = listOf(
                "ACCOUNT_SID",
                "AUTH_TOKEN",
                "API_KEY_SID",
                "API_KEY_SECRET",
                "SMS_NUMBER",
                "WHATSAPP_SENDER"
            )

            val violatingFiles = mutableListOf<String>()
            appSrcDir.walkTopDown().filter { it.extension == "kt" || it.extension == "java" }.forEach { file ->
                val text = file.readText()
                for (kw in forbiddenKeywords) {
                    if (text.contains(kw)) {
                        violatingFiles.add("${file.name} contains $kw")
                    }
                }
            }

            assertTrue(
                "Android app source files must not contain privileged messaging-provider credential symbols: $violatingFiles",
                violatingFiles.isEmpty()
            )
        }
    }

    // B. Android contains no provider-specific Basic Auth construction
    @Test
    fun testB_AndroidContainsNoProviderSpecificBasicAuthConstruction() {
        val appSrcDir = File("src/main/java")
        if (appSrcDir.exists()) {
            val violatingFiles = mutableListOf<String>()
            appSrcDir.walkTopDown().filter { it.extension == "kt" || it.extension == "java" }.forEach { file ->
                val text = file.readText()
                if (text.contains("Authorization: Basic", ignoreCase = true) ||
                    text.contains("BasicCredentials", ignoreCase = true) ||
                    text.contains("Base64.getEncoder", ignoreCase = true)
                ) {
                    violatingFiles.add(file.name)
                }
            }

            assertTrue(
                "Android app source files must not construct provider-specific Basic Auth: $violatingFiles",
                violatingFiles.isEmpty()
            )
        }
    }

    // C. Android client sends requests to Backend API contract
    @Test
    fun testC_AndroidClientUsesBackendApiContract() = runBlocking {
        var recordedAuth: String? = null
        var recordedReq: BackendSendMessageApiRequest? = null

        val mockApi = object : CarefluxBackendApiService {
            override suspend fun sendMessage(
                authHeader: String,
                request: BackendSendMessageApiRequest
            ): BackendSendMessageApiResponse {
                recordedAuth = authHeader
                recordedReq = request
                return BackendSendMessageApiResponse(
                    success = true,
                    providerMessageId = "SM_BACKEND_DISPATCH_999",
                    channel = request.channel,
                    provider = "CarefluxBackend",
                    status = "queued"
                )
            }

            override suspend fun approveMessage(
                authHeader: String,
                request: BackendApprovalApiRequest
            ): BackendApprovalApiResponse = BackendApprovalApiResponse(
                success = false,
                errorCode = "TEST_DOUBLE_UNIMPLEMENTED",
                error = "Approval is not exercised by this messaging transport test double"
            )

            override suspend fun getMessageStatus(
                authHeader: String,
                providerMessageId: String
            ): BackendDeliveryStatusApiResponse {
                recordedAuth = authHeader
                return BackendDeliveryStatusApiResponse(
                    providerMessageId = providerMessageId,
                    status = "DELIVERED",
                    rawStatus = "delivered",
                    isTerminal = true
                )
            }
        }

        val clientTransport = CarefluxBackendMessagingTransport(
            apiService = mockApi,
            clientTokenProvider = { "CAREFLUX_BEARER_TOKEN" }
        )

        val outRequest = OutboundMessageRequest(
            globalId = "MSG_PHASE27_22C",
            clientTransactionId = "TX_PHASE27_22C",
            branchId = "BRANCH_01",
            originatingUserUid = "USR_PHARMA_01",
            recipientPhone = "+2348147578314",
            messageContent = "Test Phase 27.22C Backend Contract",
            channel = "SMS"
        )

        val result = clientTransport.dispatchSms(outRequest)
        assertTrue(result is TransportDispatchResult.Success)
        assertEquals("Bearer CAREFLUX_BEARER_TOKEN", recordedAuth)
        assertEquals("MSG_PHASE27_22C", recordedReq?.globalId)
        assertEquals("TX_PHASE27_22C", recordedReq?.clientTransactionId)
        assertEquals("BRANCH_01", recordedReq?.branchId)
    }

    // D. WhatsApp Template Reference and Variables preserved in client transport
    @Test
    fun testD_WhatsAppTemplateFieldsPreserved() = runBlocking {
        var recordedReq: BackendSendMessageApiRequest? = null

        val mockApi = object : CarefluxBackendApiService {
            override suspend fun sendMessage(
                authHeader: String,
                request: BackendSendMessageApiRequest
            ): BackendSendMessageApiResponse {
                recordedReq = request
                return BackendSendMessageApiResponse(
                    success = true,
                    providerMessageId = "MM_WA_DISPATCH_111",
                    channel = "WHATSAPP",
                    provider = "CarefluxBackend",
                    status = "queued"
                )
            }

            override suspend fun approveMessage(
                authHeader: String,
                request: BackendApprovalApiRequest
            ): BackendApprovalApiResponse = BackendApprovalApiResponse(
                success = false,
                errorCode = "TEST_DOUBLE_UNIMPLEMENTED",
                error = "Approval is not exercised by this messaging transport test double"
            )

            override suspend fun getMessageStatus(
                authHeader: String,
                providerMessageId: String
            ): BackendDeliveryStatusApiResponse {
                return BackendDeliveryStatusApiResponse(
                    providerMessageId = providerMessageId,
                    status = "DELIVERED",
                    isTerminal = true
                )
            }
        }

        val clientTransport = CarefluxBackendMessagingTransport(
            apiService = mockApi,
            clientTokenProvider = { "CAREFLUX_BEARER_TOKEN" }
        )

        val outRequest = OutboundMessageRequest(
            globalId = "MSG_WA_PHASE27",
            clientTransactionId = "TX_WA_PHASE27",
            branchId = "BRANCH_01",
            originatingUserUid = "USR_PHARMA_01",
            recipientPhone = "+2348147578314",
            messageContent = "WhatsApp Refill",
            channel = "WHATSAPP",
            templateReference = "HXfe5ab5f00277942d4d4200328b4d403c",
            templateVariablesJson = """{"1":"Chinedu","2":"Panadol"}"""
        )

        val result = clientTransport.dispatchWhatsApp(outRequest)
        assertTrue(result is TransportDispatchResult.Success)
        assertEquals("HXfe5ab5f00277942d4d4200328b4d403c", recordedReq?.templateReference)
        assertEquals("""{"1":"Chinedu","2":"Panadol"}""", recordedReq?.templateVariablesJson)
    }
}
