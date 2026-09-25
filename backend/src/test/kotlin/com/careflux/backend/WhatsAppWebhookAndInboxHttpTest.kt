package com.careflux.backend

import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.config.BackendServerConfig
import com.careflux.backend.professional.*
import com.careflux.backend.server.carefluxModule
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.testing.*
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

class WhatsAppWebhookAndInboxHttpTest {

    private lateinit var regStoreFile: File
    private lateinit var routingFile: File
    private lateinit var workflowStoreFile: File

    private lateinit var regStore: DurableProfessionalRegistrationStore
    private lateinit var routingDir: DurableWhatsAppRoutingDirectory
    private lateinit var workflowStore: DurableProfessionalWorkflowStore

    private lateinit var regService: ProfessionalRegistrationService
    private lateinit var workflowService: ProfessionalWorkflowService
    private lateinit var gatewayRouter: WhatsAppGatewayRouter
    private lateinit var authenticator: CarefluxServerAuthenticator

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Before
    fun setUp() {
        BackendServerConfig.resetForTesting()
        BackendServerConfig.setServerCredentials(webhookSecret = "test_webhook_secret_32_bytes_min!")

        regStoreFile = File.createTempFile("reg_store_test", ".json").apply { deleteOnExit() }
        routingFile = File.createTempFile("routing_dir_test", ".json").apply { deleteOnExit() }
        workflowStoreFile = File.createTempFile("wf_store_test", ".json").apply { deleteOnExit() }

        regStore = DurableProfessionalRegistrationStore(regStoreFile)
        routingDir = DurableWhatsAppRoutingDirectory(routingFile)
        workflowStore = DurableProfessionalWorkflowStore(workflowStoreFile)

        regService = ProfessionalRegistrationService(registrationStore = regStore)
        workflowService = ProfessionalWorkflowService(
            workflowStore = workflowStore,
            registrationStore = regStore,
            routingDirectory = routingDir
        )
        gatewayRouter = WhatsAppGatewayRouter(directory = routingDir, registrationStore = regStore)
        authenticator = CarefluxServerAuthenticator()
    }

    @After
    fun tearDown() {
        BackendServerConfig.resetForTesting()
    }

    private fun generateToken(uid: String, role: String = "pharmacist"): String {
        return authenticator.generateToken(uid = uid, role = role, name = "Test User")
    }

    private fun setupVerifiedProfessional(userUid: String, profId: String, name: String, routingKey: String): String {
        val reg = regService.createProfile(userUid, displayName = name, practiceMode = "SOLO_PHARMACIST").registration!!
        regService.submitVerification(userUid, legalName = name, professionalRegistrationNumber = "REG-$profId")
        regService.verifyProfessional(reg.registrationId, verifiedByUserUid = "admin-uid")

        val prof = ProfessionalProfile(
            professionalId = profId,
            userUid = userUid,
            displayName = name,
            verificationStatus = ProfessionalVerificationStatus.VERIFIED
        )
        val ident = WhatsAppIdentity(
            identityId = "WA-$profId",
            professionalId = profId,
            provider = "TWILIO",
            routingKey = routingKey
        )
        gatewayRouter.registerProfessional(prof, ident)
        return generateToken(userUid)
    }

    @Test
    fun webhook_returnsUnauthorizedWhenSecretMissingOrInvalid() = testApplication {
        application {
            carefluxModule(
                backendService = CarefluxRealTrustedMessagingBackend(),
                authenticationProvider = authenticator,
                professionalRegistrationService = regService,
                professionalWorkflowService = workflowService
            )
        }

        val client = createClient { install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) { json() } }

        // Missing secret header
        val resp1 = client.post("/webhook/whatsapp") {
            contentType(ContentType.Application.Json)
            setBody("""{"providerEventId":"e1","whatsappIdentityId":"w1","routingKey":"rk","senderPhone":"+123","messageId":"m1","messageText":"hi"}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, resp1.status)

        // Invalid secret header
        val resp2 = client.post("/webhook/whatsapp") {
            header("X-Careflux-Webhook-Secret", "wrong_secret")
            contentType(ContentType.Application.Json)
            setBody("""{"providerEventId":"e1","whatsappIdentityId":"w1","routingKey":"rk","senderPhone":"+123","messageId":"m1","messageText":"hi"}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, resp2.status)

        // Query-string secrets must never authenticate webhook requests.
        val resp3 = client.post("/webhook/whatsapp?secret=test_webhook_secret_32_bytes_min!") {
            contentType(ContentType.Application.Json)
            setBody("""{"providerEventId":"e1","whatsappIdentityId":"w1","routingKey":"rk","senderPhone":"+123","messageId":"m1","messageText":"hi"}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, resp3.status)
    }

    @Test
    fun webhook_returnsBadRequestOnMalformedPayload() = testApplication {
        application {
            carefluxModule(
                backendService = CarefluxRealTrustedMessagingBackend(),
                authenticationProvider = authenticator,
                professionalRegistrationService = regService,
                professionalWorkflowService = workflowService
            )
        }

        val client = createClient { install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) { json() } }

        val resp = client.post("/webhook/whatsapp") {
            header("X-Careflux-Webhook-Secret", "test_webhook_secret_32_bytes_min!")
            contentType(ContentType.Application.Json)
            setBody("""invalid json payload""")
        }
        assertEquals(HttpStatusCode.BadRequest, resp.status)
    }

    @Test
    fun webhook_routesValidInboundMessageSuccessfully() = testApplication {
        setupVerifiedProfessional("user-sol", "PRO_SOL", "Pharm. Sol", "sol-routing")

        application {
            carefluxModule(
                backendService = CarefluxRealTrustedMessagingBackend(),
                authenticationProvider = authenticator,
                professionalRegistrationService = regService,
                professionalWorkflowService = workflowService
            )
        }

        val client = createClient { install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) { json() } }

        val payload = WhatsAppWebhookPayload(
            provider = "TWILIO",
            providerEventId = "evt-100",
            whatsappIdentityId = "WA-PRO_SOL",
            routingKey = "sol-routing",
            senderPhone = "+23480011122233",
            senderDisplayName = "Patient Mary",
            messageId = "msg-100",
            messageText = "Hello, do you have Paracetamol 500mg?",
            receivedAt = 10000L
        )

        val resp = client.post("/webhook/whatsapp") {
            header("X-Careflux-Webhook-Secret", "test_webhook_secret_32_bytes_min!")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }

        assertEquals(HttpStatusCode.OK, resp.status)
        val responseBody = json.decodeFromString<WhatsAppWebhookResponse>(resp.bodyAsText())
        assertTrue(responseBody.success)
        assertFalse(responseBody.isDuplicate)
        assertEquals("msg-100", responseBody.messageId)
        assertEquals("PRO_SOL", responseBody.professionalId)
    }

    @Test
    fun inbox_unauthenticatedReturnsUnauthorized() = testApplication {
        application {
            carefluxModule(
                backendService = CarefluxRealTrustedMessagingBackend(),
                authenticationProvider = authenticator,
                professionalRegistrationService = regService,
                professionalWorkflowService = workflowService
            )
        }

        val client = createClient { install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) { json() } }

        val resp = client.get("/professional/inbox")
        assertEquals(HttpStatusCode.Unauthorized, resp.status)
    }

    @Test
    fun inbox_unverifiedProfessionalReturnsForbidden() = testApplication {
        val reg = regService.createProfile("user-unver", displayName = "Unverified", practiceMode = "SOLO_PHARMACIST").registration!!
        val token = generateToken("user-unver")

        application {
            carefluxModule(
                backendService = CarefluxRealTrustedMessagingBackend(),
                authenticationProvider = authenticator,
                professionalRegistrationService = regService,
                professionalWorkflowService = workflowService
            )
        }

        val client = createClient { install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) { json() } }

        val resp = client.get("/professional/inbox") {
            header("Authorization", "Bearer $token")
        }
        assertEquals(HttpStatusCode.Forbidden, resp.status)
    }

    @Test
    fun inbox_verifiedProfessionalRetrievesIsolatedConversationsAndRejectsCrossAccess() = testApplication {
        val tokenSol = setupVerifiedProfessional("user-sol", "PRO_SOL", "Pharm. Sol", "sol-routing")
        val tokenEve = setupVerifiedProfessional("user-eve", "PRO_EVE", "Pharm. Eve", "eve-routing")

        // Route message to Sol
        gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "TWILIO",
                providerEventId = "evt-sol-1",
                whatsappIdentityId = "WA-PRO_SOL",
                routingKey = "sol-routing",
                senderPhone = "+2348000000001",
                messageId = "msg-sol-1",
                messageText = "Message for Sol",
                receivedAt = 1000L
            )
        )

        application {
            carefluxModule(
                backendService = CarefluxRealTrustedMessagingBackend(),
                authenticationProvider = authenticator,
                professionalRegistrationService = regService,
                professionalWorkflowService = workflowService
            )
        }

        val client = createClient { install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) { json() } }

        // Sol's Inbox
        val solInboxResp = client.get("/professional/inbox") {
            header("Authorization", "Bearer $tokenSol")
        }
        assertEquals(HttpStatusCode.OK, solInboxResp.status)
        val solInbox = json.decodeFromString<ProfessionalInboxResponse>(solInboxResp.bodyAsText())
        assertTrue(solInbox.success)
        assertEquals(1, solInbox.conversations.size)
        val convSol = solInbox.conversations[0]
        assertEquals("PRO_SOL", convSol.professionalId)

        // Eve's Inbox (must be empty!)
        val eveInboxResp = client.get("/professional/inbox") {
            header("Authorization", "Bearer $tokenEve")
        }
        assertEquals(HttpStatusCode.OK, eveInboxResp.status)
        val eveInbox = json.decodeFromString<ProfessionalInboxResponse>(eveInboxResp.bodyAsText())
        assertTrue(eveInbox.success)
        assertEquals(0, eveInbox.conversations.size)

        // Eve attempts to access Sol's conversation detail -> MUST BE FORBIDDEN (403)
        val crossAccessResp = client.get("/professional/inbox/${convSol.conversationId}") {
            header("Authorization", "Bearer $tokenEve")
        }
        assertEquals(HttpStatusCode.Forbidden, crossAccessResp.status)
    }

    @Test
    fun whatsappStatus_returnsConnectionState() = testApplication {
        val tokenSol = setupVerifiedProfessional("user-sol", "PRO_SOL", "Pharm. Sol", "sol-routing")

        application {
            carefluxModule(
                backendService = CarefluxRealTrustedMessagingBackend(),
                authenticationProvider = authenticator,
                professionalRegistrationService = regService,
                professionalWorkflowService = workflowService
            )
        }

        val client = createClient { install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) { json() } }

        val resp = client.get("/professional/whatsapp/status") {
            header("Authorization", "Bearer $tokenSol")
        }
        assertEquals(HttpStatusCode.OK, resp.status)
        val status = json.decodeFromString<WhatsAppStatusResponse>(resp.bodyAsText())
        assertTrue(status.success)
        assertTrue(status.connected)
        assertEquals("sol-routing", status.routingKey)
    }
}
