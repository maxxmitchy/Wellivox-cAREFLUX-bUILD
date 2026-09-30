package com.careflux.backend

import com.careflux.backend.auth.AuthenticatedActor
import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.persistence.DurableFileBackendPersistenceStore
import com.careflux.backend.professional.InMemoryProfessionalRegistrationStore
import com.careflux.backend.professional.InMemoryWhatsAppRoutingDirectory
import com.careflux.backend.professional.ProfessionalProfile
import com.careflux.backend.professional.ProfessionalRegistration
import com.careflux.backend.professional.ProfessionalRegistrationService
import com.careflux.backend.professional.ProfessionalRegistrationStatus
import com.careflux.backend.professional.ProfessionalVerificationStatus
import com.careflux.backend.professional.WhatsAppGatewayRouter
import com.careflux.backend.professional.WhatsAppIdentity
import com.careflux.backend.professional.WhatsAppInboundEvent
import com.careflux.backend.server.createCarefluxServer
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend
import io.ktor.server.engine.ApplicationEngine
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.TimeUnit

class ProfessionalInboxHttpIntegrationTest {
    private lateinit var tempDir: File
    private lateinit var authenticator: CarefluxServerAuthenticator
    private lateinit var registrationService: ProfessionalRegistrationService
    private lateinit var routingDirectory: InMemoryWhatsAppRoutingDirectory
    private var server: ApplicationEngine? = null
    private var port: Int = 0

    private val mediaType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    @Before
    fun setUp() {
        tempDir = File(System.getProperty("java.io.tmpdir"), "careflux_inbox_http_" + UUID.randomUUID())
        tempDir.mkdirs()
        authenticator = CarefluxServerAuthenticator()
        val store = InMemoryProfessionalRegistrationStore()
        registrationService = ProfessionalRegistrationService(store)
        routingDirectory = InMemoryWhatsAppRoutingDirectory()

        store.saveRegistration(
            ProfessionalRegistration(
                registrationId = "REG_1",
                professionalId = "PRO_1",
                userUid = "pharmacist-1",
                status = ProfessionalRegistrationStatus.VERIFIED,
                displayName = "Pharmacist One",
                createdAt = 1L,
                updatedAt = 1L
            )
        )
        store.saveRegistration(
            ProfessionalRegistration(
                registrationId = "REG_2",
                professionalId = "PRO_2",
                userUid = "pharmacist-2",
                status = ProfessionalRegistrationStatus.VERIFIED,
                displayName = "Pharmacist Two",
                createdAt = 1L,
                updatedAt = 1L
            )
        )

        authenticator.registerSession(
            "token-1",
            AuthenticatedActor(uid = "pharmacist-1", organizationId = "ORG_1", authorizedBranches = emptySet(), role = "Pharmacist")
        )
        authenticator.registerSession(
            "token-2",
            AuthenticatedActor(uid = "pharmacist-2", organizationId = "ORG_1", authorizedBranches = emptySet(), role = "Pharmacist")
        )

        val router = WhatsAppGatewayRouter(routingDirectory, store)
        router.registerProfessional(
            ProfessionalProfile("PRO_1", "pharmacist-1", "Pharmacist One", ProfessionalVerificationStatus.VERIFIED),
            WhatsAppIdentity("WA_1", "PRO_1", "TEST", routingKey = "route-one")
        )

        val backend = CarefluxRealTrustedMessagingBackend(
            authProvider = authenticator,
            persistenceStore = DurableFileBackendPersistenceStore(tempDir),
            messagingProvider = CarefluxHttpServerIntegrationTest.MockMessagingProvider()
        )

        ServerSocket(0).use { port = it.localPort }
        server = createCarefluxServer(
            host = "127.0.0.1",
            port = port,
            backendService = backend,
            authenticationProvider = authenticator,
            professionalRegistrationService = registrationService,
            professionalRoutingDirectory = routingDirectory,
            whatsappWebhookAuthenticator = com.careflux.backend.professional.WhatsAppWebhookAuthenticator { secret -> secret == "test-secret" }
        )
        server?.start(wait = false)
        Thread.sleep(300)
    }

    @After
    fun tearDown() {
        server?.stop(500, 1_000)
        tempDir.deleteRecursively()
    }

    @Test
    fun webhook_withoutSecret_isRejected() {
        val response = postWebhook("")
        assertEquals(401, response.code)
    }

    @Test
    fun verifiedProfessional_canReadOwnInbox() {
        val router = WhatsAppGatewayRouter(
            routingDirectory,
            registrationService.routingRegistrationStore()
        )
        router.routeInbound(
            WhatsAppInboundEvent(
                provider = "TEST",
                providerEventId = "evt-1",
                whatsappIdentityId = "WA_1",
                routingKey = "route-one",
                senderPhone = "+2348012345678",
                messageId = "msg-1",
                messageText = "Do you have amoxicillin?",
                receivedAt = 1000L
            )
        )

        val response = get("/professional/inbox", "token-1")
        assertEquals(200, response.code)
    }

    @Test
    fun professionalCannotReadAnotherProfessionalsConversation() {
        val router = WhatsAppGatewayRouter(
            routingDirectory,
            registrationService.routingRegistrationStore()
        )
        val routed = router.routeInbound(
            WhatsAppInboundEvent(
                provider = "TEST",
                providerEventId = "evt-2",
                whatsappIdentityId = "WA_1",
                routingKey = "route-one",
                senderPhone = "+2348099998888",
                messageId = "msg-2",
                messageText = "Hello",
                receivedAt = 2000L
            )
        )

        val response = get("/professional/inbox/" + routed.conversation.conversationId, "token-2")
        assertEquals(403, response.code)
    }

    @Test
    fun webhookWithCorrectSecret_routesInboundMessage() {
        val body = """{"provider":"TEST","providerEventId":"evt-webhook-1","whatsappIdentityId":"WA_1","routingKey":"route-one","senderPhone":"+2348077776666","senderDisplayName":"Amina","messageId":"msg-webhook-1","messageText":"I need Progerix","receivedAt":3000}"""

        val request = Request.Builder()
            .url("http://127.0.0.1:$port/webhooks/whatsapp/inbound")
            .addHeader("X-Careflux-Webhook-Secret", "test-secret")
            .post(body.toRequestBody(mediaType))
            .build()

        client.newCall(request).execute().use { assertEquals(200, it.code) }
    }

    private fun get(path: String, token: String): HttpResult {
        val request = Request.Builder()
            .url("http://127.0.0.1:$port$path")
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(request).execute().use { return HttpResult(it.code, it.body?.string().orEmpty()) }
    }

    private fun postWebhook(secret: String): HttpResult {
        val request = Request.Builder()
            .url("http://127.0.0.1:$port/webhooks/whatsapp/inbound")
            .addHeader("X-Careflux-Webhook-Secret", secret)
            .post("""{"provider":"TEST"}""".toRequestBody(mediaType))
            .build()
        client.newCall(request).execute().use { return HttpResult(it.code, it.body?.string().orEmpty()) }
    }

    private data class HttpResult(val code: Int, val body: String)
}
