package com.careflux.backend

import com.careflux.backend.auth.AuthenticatedActor
import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.model.BackendUserRecord
import com.careflux.backend.professional.*
import com.careflux.backend.server.createCarefluxServer
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend
import com.careflux.backend.model.*
import com.careflux.backend.provider.BackendMessagingProvider
import io.ktor.server.engine.ApplicationEngine
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ProfessionalWorkflowIntegrationTest {

    private lateinit var server: ApplicationEngine
    private var port: Int = 0
    private val client = OkHttpClient()
    private val json = Json { ignoreUnknownKeys = true }

    private lateinit var authenticator: CarefluxServerAuthenticator
    private lateinit var regStore: InMemoryProfessionalRegistrationStore
    private lateinit var regService: ProfessionalRegistrationService
    private lateinit var routingDirectory: InMemoryWhatsAppRoutingDirectory
    private lateinit var gatewayRouter: WhatsAppGatewayRouter
    private lateinit var workflowStore: InMemoryProfessionalWorkflowStore
    private lateinit var workflowService: ProfessionalWorkflowService
    private lateinit var pharmacist1ProfessionalId: String

    @Before
    fun setUp() {
        port = ServerSocket(0).use { it.localPort }

        authenticator = CarefluxServerAuthenticator()
        regStore = InMemoryProfessionalRegistrationStore()
        regService = ProfessionalRegistrationService(regStore)
        routingDirectory = InMemoryWhatsAppRoutingDirectory()
        gatewayRouter = WhatsAppGatewayRouter(routingDirectory, regStore)
        workflowStore = InMemoryProfessionalWorkflowStore()

        // Setup verified pharmacist 1
        authenticator.registerSession(
            "pharm-token-1",
            AuthenticatedActor(
                uid = "uid-pharm-1",
                organizationId = "ORG_1",
                authorizedBranches = setOf("BRANCH_1", "BRANCH_VI"),
                authorizedPharmacies = setOf("PHARM_CENTRAL"),
                authorizedMessagingScopes = setOf("MSG_PROF_1"),
                role = "Pharmacist"
            )
        )
        val created1 = regService.getOrCreateProfile("uid-pharm-1", "Pharm. Alice")
        val sub1 = regService.submitVerification("uid-pharm-1", "Alice Alabi", "PCN-111")
        regService.verify(sub1.registrationId, "admin-reviewer")
        val profile1 = regService.getOrCreateProfile("uid-pharm-1", "Pharm. Alice").first
        pharmacist1ProfessionalId = profile1.professionalId

        // Setup verified pharmacist 2 (different professional)
        authenticator.registerSession(
            "pharm-token-2",
            AuthenticatedActor(
                uid = "uid-pharm-2",
                organizationId = "ORG_1",
                authorizedBranches = setOf("BRANCH_1"),
                authorizedPharmacies = setOf("PHARM_CENTRAL"),
                role = "Pharmacist"
            )
        )
        val created2 = regService.getOrCreateProfile("uid-pharm-2", "Pharm. Bob")
        val sub2 = regService.submitVerification("uid-pharm-2", "Bob Adeleke", "PCN-222")
        regService.verify(sub2.registrationId, "admin-reviewer")

        // Register WhatsApp identity for Pharmacist 1 with their real professionalId
        gatewayRouter.registerProfessional(
            profile1,
            WhatsAppIdentity(
                identityId = "WA_ALICE",
                professionalId = profile1.professionalId,
                provider = "META",
                routingKey = "alice-pharma"
            )
        )

        val backend = CarefluxRealTrustedMessagingBackend(
            authProvider = authenticator,
            persistenceStore = com.careflux.backend.persistence.DurableFileBackendPersistenceStore(
                java.io.File(System.getProperty("java.io.tmpdir"), "test_workflow_store_" + System.currentTimeMillis())
            ),
            messagingProvider = object : BackendMessagingProvider {
                override suspend fun sendSms(request: BackendSendMessageRequest) = BackendSendMessageResponse(
                    success = true, providerMessageId = "TEST_SMS", channel = "SMS", provider = "TEST", status = "queued"
                )
                override suspend fun sendWhatsApp(request: BackendSendMessageRequest) = BackendSendMessageResponse(
                    success = true, providerMessageId = "TEST_WA_" + request.globalId, channel = "WHATSAPP", provider = "TEST", status = "queued"
                )
                override suspend fun queryDeliveryStatus(providerMessageId: String) = BackendDeliveryStatusResponse(
                    providerMessageId = providerMessageId, status = "SENT", isTerminal = false
                )
            }
        )
        workflowService = ProfessionalWorkflowService(
            workflowStore = workflowStore,
            registrationStore = regStore,
            routingDirectory = routingDirectory,
            authenticationProvider = authenticator,
            trustedMessagingBackend = backend,
            referralFulfillmentExecutor = InMemoryProfessionalReferralFulfillmentExecutor(),
            availabilityProvider = InMemoryPharmacyAvailabilityProvider(
                listOf(
                    AuthoritativeAvailability(
                        pharmacyId = "PHARM_1",
                        branchId = "BR_1",
                        productId = "P_AMOX",
                        displayName = "Amox 500mg",
                        availableQuantity = 25,
                        inventoryItemGlobalId = "INV_AMOX_1",
                        inventoryVersion = 7L,
                        observedAt = 1000L
                    ),
                    // Alternate target used by the HTTP referral lineage test.
                    // It must be present in authoritative availability; the test must not
                    // bypass the same production invariant enforced by the service.
                    AuthoritativeAvailability(
                        pharmacyId = "PHARM_ALT",
                        branchId = "BR_ALT",
                        productId = "P_AMOX",
                        displayName = "Amox 500mg",
                        availableQuantity = 10,
                        inventoryItemGlobalId = "INV_AMOX_ALT",
                        inventoryVersion = 3L,
                        observedAt = 1000L
                    )
                )
            ),
            messagingScopeProvider = InMemoryProfessionalMessagingScopeProvider(
                mapOf(
                    profile1.professionalId to ProfessionalMessagingScope(
                        scopeId = "MSG_PROF_1",
                        organizationId = "ORG_1",
                        whatsappIdentityId = "WA_ALICE"
                    )
                )
            )
        )

        server = createCarefluxServer(
            host = "127.0.0.1",
            port = port,
            backendService = backend,
            authenticationProvider = authenticator,
            professionalRegistrationService = regService,
            professionalWorkflowService = workflowService
        )
        server.start(wait = false)
    }

    @After
    fun tearDown() {
        server.stop(100, 500)
    }

    @Test
    fun clientCannotAuthorAvailabilityThroughHttp() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-client-authored-stock",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348100000001",
                messageId = "wamid-client-authored-stock",
                messageText = "Need Amoxicillin",
                receivedAt = 1000L
            )
        )
        val request = workflowService.createMedicineRequest(
            "uid-pharm-1",
            routed.conversation.conversationId,
            "Amoxicillin 500mg"
        )
        val response = post(
            "/professional/workflow/availability",
            "pharm-token-1",
            """{"medicineRequestId":"${request.medicineRequestId}","items":[{"pharmacyId":"ATTACKER_PHARM","branchId":"ATTACKER_BRANCH","productId":"FAKE","displayName":"Fake stock","availableQuantity":9999}]}"""
        )
        assertEquals(400, response.code)
        val parsed = json.decodeFromString<ProfessionalWorkflowResponse>(response.body)
        assertFalse(parsed.success)
        assertEquals("CLIENT_AVAILABILITY_REJECTED", parsed.errorCode)
        assertEquals(MedicineRequestStatus.REQUESTED, workflowStore.getMedicineRequest(request.medicineRequestId)?.status)
        assertTrue(workflowStore.getAvailabilityResults(request.medicineRequestId).isEmpty())
    }

    @Test
    fun authoritativeAvailabilityCarriesInventoryProvenanceIntoWorkflow() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-authoritative-availability",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348100000002",
                messageId = "wamid-authoritative-availability",
                messageText = "Need Amoxicillin",
                receivedAt = 1000L
            )
        )
        val request = workflowService.createMedicineRequest(
            "uid-pharm-1",
            routed.conversation.conversationId,
            "Amoxicillin 500mg"
        )
        val result = workflowService.searchAuthoritativeAvailability(
            "uid-pharm-1",
            request.medicineRequestId
        )
        assertEquals(MedicineRequestStatus.AVAILABLE, result.first.status)
        val amoxicillinAvailability = result.second.single {
            it.inventoryItemGlobalId == "INV_AMOX_1"
        }
        assertEquals(7L, amoxicillinAvailability.inventoryVersion)
        assertEquals(1000L, amoxicillinAvailability.observedAt)
    }

    @Test
    fun idempotencyKeyReuseWithDifferentPayload_failsClosed() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-idempotency-conflict",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348100000003",
                messageId = "wamid-idempotency-conflict",
                messageText = "Need medicine",
                receivedAt = 1000L
            )
        )
        val first = workflowService.createMedicineRequest(
            "uid-pharm-1",
            routed.conversation.conversationId,
            "Metformin 500mg",
            clientRequestId = "IDEMPOTENCY-CONFLICT-1"
        )
        assertThrows(IllegalStateException::class.java) {
            workflowService.createMedicineRequest(
                "uid-pharm-1",
                routed.conversation.conversationId,
                "Metformin 850mg",
                clientRequestId = "IDEMPOTENCY-CONFLICT-1"
            )
        }
        assertEquals(first.medicineRequestId, workflowStore.getMedicineRequestByClientRequestId("IDEMPOTENCY-CONFLICT-1")?.medicineRequestId)
    }

    @Test
    fun pharmacyReferralActionsRequireAuthenticatedBranchAuthorization() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-referral-auth",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348100000004",
                messageId = "wamid-referral-auth",
                messageText = "Need medicine",
                receivedAt = 1000L
            )
        )
        val request = workflowService.createMedicineRequest("uid-pharm-1", routed.conversation.conversationId, "Medicine")
        workflowService.searchAvailability("uid-pharm-1", request.medicineRequestId)
        workflowService.recordAvailability(
            "uid-pharm-1",
            request.medicineRequestId,
            listOf(AvailabilityResult("AV_REF_AUTH", request.medicineRequestId, "PHARM_A", "BRANCH_A", "PROD_A", "Medicine", inventoryItemGlobalId = "TEST_INV_1", observedAt = 1000L))
        )
        val recommendation = workflowService.createRecommendation("uid-pharm-1", request.medicineRequestId, "PHARM_A", "BRANCH_A", "PROD_A")
        workflowService.sendRecommendation("uid-pharm-1", recommendation.recommendationId, "pharm-token-1")
        val referral = workflowService.createReferral("uid-pharm-1", recommendation.recommendationId)
        assertThrows(SecurityException::class.java) {
            workflowService.confirmReferralAsAuthenticatedActor("pharm-token-1", referral.referralId)
        }
    }

    @Test
    fun recordAvailability_afterSearch_advancesToAvailable_withoutInvalidTransition() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-state-1",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348100000001",
                messageId = "wamid-state-1",
                messageText = "Need malaria medicine",
                receivedAt = 1000L
            )
        )
        val request = workflowService.createMedicineRequest(
            "uid-pharm-1",
            routed.conversation.conversationId,
            "Artemether 80mg"
        )
        workflowService.searchAvailability("uid-pharm-1", request.medicineRequestId)

        val (updated, _) = workflowService.recordAvailability(
            "uid-pharm-1",
            request.medicineRequestId,
            listOf(
                AvailabilityResult(
                    "AV_STATE_1",
                    request.medicineRequestId,
                    "PHARM_A",
                    "BRANCH_A",
                    "PROD_A",
                    "Artemether 80mg", inventoryItemGlobalId = "TEST_INV_2", observedAt = 1000L)
            )
        )

        assertEquals(MedicineRequestStatus.AVAILABLE, updated.status)
    }

    @Test
    fun recommendation_cannot_target_unrecordedAvailability() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-state-2",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348100000002",
                messageId = "wamid-state-2",
                messageText = "Need amoxicillin",
                receivedAt = 1000L
            )
        )
        val request = workflowService.createMedicineRequest(
            "uid-pharm-1",
            routed.conversation.conversationId,
            "Amoxicillin 500mg"
        )
        workflowService.searchAvailability("uid-pharm-1", request.medicineRequestId)
        workflowService.recordAvailability(
            "uid-pharm-1",
            request.medicineRequestId,
            listOf(
                AvailabilityResult(
                    "AV_STATE_2",
                    request.medicineRequestId,
                    "PHARM_A",
                    "BRANCH_A",
                    "PROD_A",
                    "Amoxicillin 500mg", inventoryItemGlobalId = "TEST_INV_3", observedAt = 1000L)
            )
        )

        assertThrows(IllegalStateException::class.java) {
            workflowService.createRecommendation(
                "uid-pharm-1",
                request.medicineRequestId,
                "PHARM_OTHER",
                "BRANCH_OTHER",
                "PROD_OTHER"
            )
        }
    }

    @Test
    fun soloProfessional_canSendRecommendationWithoutPharmacyBranchAuthorization() {
        authenticator.registerSession(
            "solo-token",
            AuthenticatedActor(
                uid = "uid-solo-1",
                organizationId = "ORG_SOLO",
                authorizedBranches = emptySet(),
                authorizedMessagingScopes = setOf("MSG_SOLO_1"),
                role = "Pharmacist"
            )
        )
        val soloProfile = regService.getOrCreateProfile("uid-solo-1", "Pharm. Solo").first
        val soloSubmission = regService.submitVerification("uid-solo-1", "Solo Pharmacist", "PCN-SOLO")
        regService.verify(soloSubmission.registrationId, "admin-reviewer")
        val verifiedSoloProfile = regService.getOrCreateProfile("uid-solo-1", "Pharm. Solo").first
        gatewayRouter.registerProfessional(
            verifiedSoloProfile,
            WhatsAppIdentity(
                identityId = "WA_SOLO",
                professionalId = verifiedSoloProfile.professionalId,
                provider = "META",
                routingKey = "solo-professional"
            )
        )

        val soloWorkflowService = ProfessionalWorkflowService(
            workflowStore = workflowStore,
            registrationStore = regStore,
            routingDirectory = routingDirectory,
            authenticationProvider = authenticator,
            trustedMessagingBackend = workflowService.trustedMessagingBackend!!,
            availabilityProvider = InMemoryPharmacyAvailabilityProvider(
                listOf(
                    AuthoritativeAvailability(
                        pharmacyId = "PHARM_EXTERNAL",
                        branchId = "BRANCH_EXTERNAL",
                        productId = "P_SOLO",
                        displayName = "External medicine",
                        availableQuantity = 10,
                        inventoryItemGlobalId = "INV_SOLO",
                        inventoryVersion = 3L,
                        observedAt = 1000L
                    )
                )
            ),
            messagingScopeProvider = InMemoryProfessionalMessagingScopeProvider(
                mapOf(
                    verifiedSoloProfile.professionalId to ProfessionalMessagingScope(
                        scopeId = "MSG_SOLO_1",
                        organizationId = "ORG_SOLO",
                        whatsappIdentityId = "WA_SOLO"
                    )
                )
            )
        )

        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-solo-professional",
                whatsappIdentityId = "WA_SOLO",
                routingKey = "solo-professional",
                senderPhone = "+2348100000100",
                messageId = "wamid-solo-professional",
                messageText = "Need external medicine",
                receivedAt = 1000L
            )
        )
        val request = soloWorkflowService.createMedicineRequest(
            "uid-solo-1",
            routed.conversation.conversationId,
            "External medicine"
        )
        soloWorkflowService.searchAuthoritativeAvailability("uid-solo-1", request.medicineRequestId)
        val recommendation = soloWorkflowService.createRecommendation(
            "uid-solo-1",
            request.medicineRequestId,
            "PHARM_EXTERNAL",
            "BRANCH_EXTERNAL",
            "P_SOLO"
        )

        val sent = soloWorkflowService.sendRecommendation(
            "uid-solo-1",
            recommendation.recommendationId,
            "solo-token"
        )

        assertEquals(RecommendationStatus.SENT, sent.status)
        assertEquals("BRANCH_EXTERNAL", sent.branchId)
    }

    @Test
    fun sendRecommendation_separatesSourceBranchFromMessagingAuthorization() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-branch-boundary",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348100000099",
                messageId = "wamid-branch-boundary",
                messageText = "Need Amoxicillin",
                receivedAt = 1000L
            )
        )

        val request = workflowService.createMedicineRequest(
            "uid-pharm-1",
            routed.conversation.conversationId,
            "Amoxicillin 500mg"
        )
        workflowService.recordAvailability(
            "uid-pharm-1",
            request.medicineRequestId,
            listOf(
                AvailabilityResult(
                    "AV_BRANCH_BOUNDARY",
                    request.medicineRequestId,
                    "PHARM_SOURCE",
                    "BRANCH_SOURCE",
                    "PROD_AMOX",
                    "Amoxicillin 500mg", inventoryItemGlobalId = "TEST_INV_4", observedAt = 1000L)
            )
        )
        val recommendation = workflowService.createRecommendation(
            "uid-pharm-1",
            request.medicineRequestId,
            "PHARM_SOURCE",
            "BRANCH_SOURCE",
            "PROD_AMOX"
        )

        val sent = workflowService.sendRecommendation(
            "uid-pharm-1",
            recommendation.recommendationId,
            "pharm-token-1"
        )

        assertEquals(RecommendationStatus.SENT, sent.status)
        assertEquals("BRANCH_SOURCE", sent.branchId)
        assertEquals(MedicineRequestStatus.RECOMMENDED, workflowStore.getMedicineRequest(request.medicineRequestId)?.status)
    }


    @Test
    fun alternateReferral_cannotReplaceAlreadyUnavailableReferralTwice() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-alt-repeat",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348111111111",
                messageId = "wamid-alt-repeat",
                messageText = "Need medicine",
                receivedAt = 1000L
            )
        )
        val req = workflowService.createMedicineRequest("uid-pharm-1", routed.conversation.conversationId, "Medicine X")
        workflowService.searchAvailability("uid-pharm-1", req.medicineRequestId)
        workflowService.recordAvailability(
            "uid-pharm-1",
            req.medicineRequestId,
            listOf(
                AvailabilityResult("AV_ALT_REPEAT", req.medicineRequestId, "PHARM_A", "BR_A", "PROD_X", "Medicine X", inventoryItemGlobalId = "TEST_INV_5", observedAt = 1000L),
                AvailabilityResult("AV_ALT_REPEAT_B", req.medicineRequestId, "PHARM_B", "BR_B", "PROD_X", "Medicine X", inventoryItemGlobalId = "TEST_INV_5B", observedAt = 1000L)
            )
        )
        val rec = workflowService.createRecommendation("uid-pharm-1", req.medicineRequestId, "PHARM_A", "BR_A", "PROD_X")
        workflowService.sendRecommendation("uid-pharm-1", rec.recommendationId, "pharm-token-1")
        val referral = workflowService.createReferral("uid-pharm-1", rec.recommendationId)

        workflowService.handlePharmacyUnavailableAndCreateAlternate(
            "uid-pharm-1", referral.referralId, "PHARM_B", "BR_B", reason = "Stockout"
        )

        assertThrows(IllegalStateException::class.java) {
            workflowService.handlePharmacyUnavailableAndCreateAlternate(
                "uid-pharm-1", referral.referralId, "PHARM_C", "BR_C", reason = "Stockout again"
            )
        }
    }

    @Test
    fun concurrentRecommendationSend_isSingleTransition() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-send-race",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348122222222",
                messageId = "wamid-send-race",
                messageText = "Need medicine",
                receivedAt = 1000L
            )
        )
        val req = workflowService.createMedicineRequest("uid-pharm-1", routed.conversation.conversationId, "Medicine Y")
        workflowService.searchAvailability("uid-pharm-1", req.medicineRequestId)
        workflowService.recordAvailability(
            "uid-pharm-1",
            req.medicineRequestId,
            listOf(AvailabilityResult("AV_SEND_RACE", req.medicineRequestId, "PHARM_A", "BR_A", "PROD_Y", "Medicine Y", inventoryItemGlobalId = "TEST_INV_6", observedAt = 1000L))
        )
        val rec = workflowService.createRecommendation("uid-pharm-1", req.medicineRequestId, "PHARM_A", "BR_A", "PROD_Y")

        val executor = Executors.newFixedThreadPool(2)
        val successes = java.util.concurrent.CopyOnWriteArrayList<Recommendation>()
        val failures = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        repeat(2) {
            executor.submit {
                try {
                    successes.add(workflowService.sendRecommendation("uid-pharm-1", rec.recommendationId, "pharm-token-1"))
                } catch (t: Throwable) {
                    failures.add(t)
                }
            }
        }
        executor.shutdown()
        executor.awaitTermination(5, TimeUnit.SECONDS)

        assertEquals(1, successes.size)
        assertEquals(1, failures.size)
        assertEquals(RecommendationStatus.SENT, workflowStore.getRecommendation(rec.recommendationId)?.status)
        assertEquals(MedicineRequestStatus.RECOMMENDED, workflowStore.getMedicineRequest(req.medicineRequestId)?.status)
    }

    @Test
    fun completeWorkflow_fromConversationToFulfillment_succeeds() {
        // 1. Inbound WhatsApp message routes to Alice
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-100",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348033334444",
                messageId = "wamid-100",
                messageText = "Hello, do you have Artemether 80mg in stock?",
                receivedAt = 1000L
            )
        )
        val aliceProId = regStore.getByUserUid("uid-pharm-1")!!.professionalId
        assertEquals(aliceProId, routed.professionalId)
        val convId = routed.conversation.conversationId

        // 2. Create Medicine Request
        val medReq = workflowService.createMedicineRequest(
            actingUserUid = "uid-pharm-1",
            conversationId = convId,
            requestedProductText = "Artemether 80mg",
            patientLocationText = "Victoria Island, Lagos"
        )
        assertEquals(MedicineRequestStatus.REQUESTED, medReq.status)
        assertEquals("Artemether 80mg", medReq.requestedProductText)

        // 3. Search Availability
        val searched = workflowService.searchAvailability("uid-pharm-1", medReq.medicineRequestId)
        assertEquals(MedicineRequestStatus.SEARCHED, searched.status)

        // 4. Record Availability
        val availResult = AvailabilityResult(
            availabilityResultId = "AV_1",
            medicineRequestId = medReq.medicineRequestId,
            pharmacyId = "PHARM_CENTRAL",
            branchId = "BRANCH_VI",
            productId = "PROD_ARTEMETHER",
            displayName = "Artemether 80mg 6 tabs",
            availableQuantity = 25, inventoryItemGlobalId = "TEST_INV_7", observedAt = 1000L)
        val (availableReq, results) = workflowService.recordAvailability(
            "uid-pharm-1",
            medReq.medicineRequestId,
            listOf(availResult)
        )
        assertEquals(MedicineRequestStatus.AVAILABLE, availableReq.status)
        assertEquals(1, results.size)

        // 5. Create Recommendation
        val draftRec = workflowService.createRecommendation(
            actingUserUid = "uid-pharm-1",
            medicineRequestId = medReq.medicineRequestId,
            pharmacyId = "PHARM_CENTRAL",
            branchId = "BRANCH_VI",
            productId = "PROD_ARTEMETHER"
        )
        assertEquals(RecommendationStatus.DRAFT, draftRec.status)

        // 6. Send Recommendation
        val sentRec = workflowService.sendRecommendation("uid-pharm-1", draftRec.recommendationId, "pharm-token-1")
        assertEquals(RecommendationStatus.SENT, sentRec.status)
        assertNotNull(sentRec.sentAt)

        val updatedReq = workflowStore.getMedicineRequest(medReq.medicineRequestId)!!
        assertEquals(MedicineRequestStatus.RECOMMENDED, updatedReq.status)

        // 7. Create Referral
        val referral = workflowService.createReferral("uid-pharm-1", sentRec.recommendationId)
        assertEquals(ReferralStatus.REFERRED, referral.status)
        assertEquals("PHARM_CENTRAL", referral.pharmacyId)

        // 8. Pharmacy Confirms Referral
        val confirmed = workflowService.confirmReferralAsAuthenticatedActor(
            "pharm-token-1",
            referral.referralId
        )
        assertEquals(ReferralStatus.CONFIRMED, confirmed.status)

        // 9. Pharmacy Fulfills Referral
        val fulfilled = workflowService.fulfillReferralAsAuthenticatedActor(
            "pharm-token-1",
            referral.referralId
        )
        assertEquals(ReferralStatus.FULFILLED, fulfilled.status)
        assertNotNull(fulfilled.fulfillmentId)

        val finalReq = workflowStore.getMedicineRequest(medReq.medicineRequestId)!!
        assertEquals(MedicineRequestStatus.FULFILLED, finalReq.status)
    }

    @Test
    fun referralCreation_isIdempotentAndReturnsSingleReferral() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-ref-idempotent",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348070000001",
                messageId = "wamid-ref-idempotent",
                messageText = "Need Amoxicillin 500mg",
                receivedAt = 1000L
            )
        )
        val req = workflowService.createMedicineRequest(
            "uid-pharm-1",
            routed.conversation.conversationId,
            "Amoxicillin 500mg"
        )
        workflowService.recordAvailability(
            "uid-pharm-1",
            req.medicineRequestId,
            listOf(
                AvailabilityResult(
                    "AV_REF_IDEMP",
                    req.medicineRequestId,
                    "PHARM_CENTRAL",
                    "BRANCH_VI",
                    "P_AMOX",
                    "Amoxicillin 500mg",
                    inventoryItemGlobalId = "INV_REF_IDEMP",
                    observedAt = 1000L
                )
            )
        )
        val rec = workflowService.createRecommendation(
            "uid-pharm-1",
            req.medicineRequestId,
            "PHARM_CENTRAL",
            "BRANCH_VI",
            "P_AMOX"
        )
        workflowService.sendRecommendation("uid-pharm-1", rec.recommendationId, "pharm-token-1")

        val first = workflowService.createReferral("uid-pharm-1", rec.recommendationId)
        val second = workflowService.createReferral("uid-pharm-1", rec.recommendationId)

        assertEquals(first.referralId, second.referralId)
        assertEquals(1, workflowStore.getReferralsByMedicineRequest(req.medicineRequestId).size)
        assertEquals(
            1,
            workflowStore.getReferralEvents(first.referralId)
                .count { it.type == ReferralEventType.REFERRED }
        )
    }

    @Test
    fun concurrentReferralCreation_returnsSingleReferralAndSingleEvent() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-ref-concurrent",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348070000004",
                messageId = "wamid-ref-concurrent",
                messageText = "Need Amoxicillin 500mg",
                receivedAt = 1000L
            )
        )
        val req = workflowService.createMedicineRequest("uid-pharm-1", routed.conversation.conversationId, "Amoxicillin 500mg")
        workflowService.recordAvailability(
            "uid-pharm-1",
            req.medicineRequestId,
            listOf(AvailabilityResult("AV_REF_CONCURRENT", req.medicineRequestId, "PHARM_CENTRAL", "BRANCH_VI", "P_AMOX", "Amoxicillin 500mg", inventoryItemGlobalId = "INV_REF_CONCURRENT", observedAt = 1000L))
        )
        val rec = workflowService.createRecommendation("uid-pharm-1", req.medicineRequestId, "PHARM_CENTRAL", "BRANCH_VI", "P_AMOX")
        workflowService.sendRecommendation("uid-pharm-1", rec.recommendationId, "pharm-token-1")

        val executor = Executors.newFixedThreadPool(8)
        val results = java.util.concurrent.CopyOnWriteArrayList<Referral>()
        repeat(8) {
            executor.submit {
                results += workflowService.createReferral("uid-pharm-1", rec.recommendationId)
            }
        }
        executor.shutdown()
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))

        assertEquals(8, results.size)
        assertEquals(1, results.map { it.referralId }.distinct().size)
        assertEquals(
            1,
            workflowStore.getReferralEvents(results.first().referralId)
                .count { it.type == ReferralEventType.REFERRED }
        )
    }

    @Test
    fun referralActions_requireAuthenticatedPharmacyMembershipAndOperatorRole() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-ref-authz",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348070000002",
                messageId = "wamid-ref-authz",
                messageText = "Need Amoxicillin 500mg",
                receivedAt = 1000L
            )
        )
        val req = workflowService.createMedicineRequest("uid-pharm-1", routed.conversation.conversationId, "Amoxicillin 500mg")
        workflowService.recordAvailability(
            "uid-pharm-1",
            req.medicineRequestId,
            listOf(AvailabilityResult("AV_REF_AUTHZ", req.medicineRequestId, "PHARM_CENTRAL", "BRANCH_VI", "P_AMOX", "Amoxicillin 500mg", inventoryItemGlobalId = "INV_REF_AUTHZ", observedAt = 1000L))
        )
        val rec = workflowService.createRecommendation("uid-pharm-1", req.medicineRequestId, "PHARM_CENTRAL", "BRANCH_VI", "P_AMOX")
        workflowService.sendRecommendation("uid-pharm-1", rec.recommendationId, "pharm-token-1")
        val referral = workflowService.createReferral("uid-pharm-1", rec.recommendationId)

        assertThrows(SecurityException::class.java) {
            workflowService.confirmReferralAsAuthenticatedActor("pharm-token-2", referral.referralId)
        }
        assertEquals(ReferralStatus.REFERRED, workflowStore.getReferral(referral.referralId)!!.status)

        authenticator.registerSession(
            "tech-token",
            AuthenticatedActor(
                uid = "uid-tech",
                organizationId = "ORG_1",
                authorizedBranches = setOf("BRANCH_VI"),
                authorizedPharmacies = setOf("PHARM_CENTRAL"),
                role = "Tech"
            )
        )
        assertThrows(IllegalStateException::class.java) {
            workflowService.confirmReferralAsAuthenticatedActor("tech-token", referral.referralId)
        }
        assertEquals(ReferralStatus.REFERRED, workflowStore.getReferral(referral.referralId)!!.status)
    }

    @Test
    fun fulfillmentAuthorityFailure_doesNotMarkReferralFulfilled() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-ref-fail-fulfill",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348070000003",
                messageId = "wamid-ref-fail-fulfill",
                messageText = "Need Amoxicillin 500mg",
                receivedAt = 1000L
            )
        )
        val req = workflowService.createMedicineRequest("uid-pharm-1", routed.conversation.conversationId, "Amoxicillin 500mg")
        workflowService.recordAvailability(
            "uid-pharm-1",
            req.medicineRequestId,
            listOf(AvailabilityResult("AV_REF_FAIL", req.medicineRequestId, "PHARM_CENTRAL", "BRANCH_VI", "P_AMOX", "Amoxicillin 500mg", inventoryItemGlobalId = "INV_REF_FAIL", observedAt = 1000L))
        )
        val rec = workflowService.createRecommendation("uid-pharm-1", req.medicineRequestId, "PHARM_CENTRAL", "BRANCH_VI", "P_AMOX")
        workflowService.sendRecommendation("uid-pharm-1", rec.recommendationId, "pharm-token-1")
        val referral = workflowService.createReferral("uid-pharm-1", rec.recommendationId)
        workflowService.confirmReferralAsAuthenticatedActor("pharm-token-1", referral.referralId)

        val failClosedService = ProfessionalWorkflowService(
            workflowStore = workflowStore,
            registrationStore = regStore,
            routingDirectory = routingDirectory,
            authenticationProvider = authenticator,
            trustedMessagingBackend = workflowService.trustedMessagingBackend,
            referralFulfillmentExecutor = FailClosedProfessionalReferralFulfillmentExecutor()
        )
        assertThrows(IllegalStateException::class.java) {
            failClosedService.fulfillReferralAsAuthenticatedActor("pharm-token-1", referral.referralId)
        }
        assertEquals(ReferralStatus.CONFIRMED, workflowStore.getReferral(referral.referralId)!!.status)
    }

    @Test
    fun productionDefaultWorkflowPersistence_failsClosed() {
        val store = FailClosedProfessionalWorkflowStore()
        assertThrows(IllegalStateException::class.java) {
            store.getMedicineRequest("ANY")
        }
        assertThrows(IllegalStateException::class.java) {
            store.saveReferralEventIfAbsent(
                ReferralEvent(
                    eventId = "EVT_FAIL_CLOSED",
                    referralId = "REF_FAIL_CLOSED",
                    type = ReferralEventType.REFERRED,
                    actorId = "actor",
                    createdAt = 1L
                )
            )
        }
    }

    @Test
    fun alternateReferral_preservesOriginalReferralHistoryAndLineage() {
        // Inbound message and setup
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-200",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348055556666",
                messageId = "wamid-200",
                messageText = "Need Augmentin 625mg urgently",
                receivedAt = 1000L
            )
        )
        val medReq = workflowService.createMedicineRequest(
            "uid-pharm-1",
            routed.conversation.conversationId,
            "Augmentin 625mg"
        )
        workflowService.searchAvailability("uid-pharm-1", medReq.medicineRequestId)
        workflowService.recordAvailability(
            "uid-pharm-1",
            medReq.medicineRequestId,
            listOf(
                AvailabilityResult("AV_AUG", medReq.medicineRequestId, "PHARM_A", "BRANCH_A", "PROD_AUG", "Augmentin", inventoryItemGlobalId = "TEST_INV_8", observedAt = 1000L),
                AvailabilityResult("AV_AUG_ALT", medReq.medicineRequestId, "PHARM_B", "BRANCH_B", "PROD_AUG_ALT", "Augmentin alternate", inventoryItemGlobalId = "INV_AUG_ALT", observedAt = 1000L)
            )
        )
        val rec = workflowService.createRecommendation(
            "uid-pharm-1",
            medReq.medicineRequestId,
            "PHARM_A",
            "BRANCH_A",
            "PROD_AUG"
        )
        workflowService.sendRecommendation("uid-pharm-1", rec.recommendationId, "pharm-token-1")
        val originalReferral = workflowService.createReferral("uid-pharm-1", rec.recommendationId)

        assertEquals("PHARM_A", originalReferral.pharmacyId)
        assertEquals("BRANCH_A", originalReferral.branchId)
        assertNull(originalReferral.sourceReferralId)

        // Pharmacy A is out of stock -> Pharmacist selects Alternate Pharmacy B
        val (updatedOriginal, alternateReferral) = workflowService.handlePharmacyUnavailableAndCreateAlternate(
            actingUserUid = "uid-pharm-1",
            originalReferralId = originalReferral.referralId,
            alternatePharmacyId = "PHARM_B",
            alternateBranchId = "BRANCH_B",
            alternateProductId = "PROD_AUG_ALT",
            reason = "Original pharmacy stock depleted on arrival"
        )

        // 1. Original referral status is PHARMACY_UNAVAILABLE and historical pharmacy is PRESERVED (NOT overwritten)
        assertEquals(ReferralStatus.PHARMACY_UNAVAILABLE, updatedOriginal.status)
        assertEquals("PHARM_A", updatedOriginal.pharmacyId)
        assertEquals("BRANCH_A", updatedOriginal.branchId)

        // 2. Alternate referral is a BRAND NEW record
        assertNotEquals(originalReferral.referralId, alternateReferral.referralId)
        assertEquals(ReferralStatus.REFERRED, alternateReferral.status)
        assertEquals("PHARM_B", alternateReferral.pharmacyId)
        assertEquals("BRANCH_B", alternateReferral.branchId)
        assertEquals("PROD_AUG_ALT", alternateReferral.productId)

        // 3. Complete attribution lineage is preserved
        assertEquals(originalReferral.referralId, alternateReferral.sourceReferralId)

        // 4. Events recorded for both
        val originalEvents = workflowStore.getReferralEvents(originalReferral.referralId)
        assertTrue(originalEvents.any { it.type == ReferralEventType.PHARMACY_UNAVAILABLE })

        val alternateEvents = workflowStore.getReferralEvents(alternateReferral.referralId)
        assertTrue(alternateEvents.any { it.type == ReferralEventType.ALTERNATIVE_SELECTED })
    }

    @Test
    fun clinicalConsultation_requiresExplicitDomainEscalation_andSurfacesHighRiskContent() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-300",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348077778888",
                messageId = "wamid-300",
                messageText = "I have crushing chest pain and shortness of breath after taking my pills",
                receivedAt = 1000L
            )
        )

        // High-risk message must trigger clinical triage flag
        val consultation = workflowService.escalateToConsultation(
            actingUserUid = "uid-pharm-1",
            conversationId = routed.conversation.conversationId,
            patientMessageText = "I have crushing chest pain and shortness of breath after taking my pills"
        )

        assertTrue(consultation.isHighRiskClinical)
        assertTrue(consultation.triageNote?.contains("HIGH_RISK") == true)
        assertEquals(ConsultationStatus.STARTED, consultation.status)

        // Advance consultation
        val inProgress = workflowService.updateConsultationStatus(
            "uid-pharm-1",
            consultation.consultationId,
            ConsultationEvent.RESPONSE_STARTED
        )
        assertEquals(ConsultationStatus.IN_PROGRESS, inProgress.status)

        val completed = workflowService.updateConsultationStatus(
            "uid-pharm-1",
            consultation.consultationId,
            ConsultationEvent.COMPLETED
        )
        assertEquals(ConsultationStatus.COMPLETED, completed.status)
        assertNotNull(completed.completedAt)

        val closed = workflowService.updateConsultationStatus(
            "uid-pharm-1",
            consultation.consultationId,
            ConsultationEvent.CLOSED
        )
        assertEquals(ConsultationStatus.CLOSED, closed.status)
    }

    @Test
    fun crossProfessionalAccess_failsClosed() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-400",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348088889999",
                messageId = "wamid-400",
                messageText = "Looking for Paracetamol",
                receivedAt = 1000L
            )
        )

        // Pharmacist Bob (uid-pharm-2) attempts to create medicine request on Pharmacist Alice's conversation
        assertThrows(IllegalStateException::class.java) {
            workflowService.createMedicineRequest(
                actingUserUid = "uid-pharm-2",
                conversationId = routed.conversation.conversationId,
                requestedProductText = "Paracetamol"
            )
        }

        // Pharmacist Bob attempts to escalate Alice's conversation
        assertThrows(IllegalStateException::class.java) {
            workflowService.escalateToConsultation(
                actingUserUid = "uid-pharm-2",
                conversationId = routed.conversation.conversationId
            )
        }
    }

    @Test
    fun unverifiedOrSuspendedProfessional_cannotPerformWorkflowActions() {
        // Setup unverified user
        authenticator.registerSession(
            "unverified-token",
            AuthenticatedActor(uid = "uid-unv", organizationId = "ORG_1", authorizedBranches = setOf("BRANCH_1"), role = "Pharmacist")
        )
        regService.getOrCreateProfile("uid-unv", "Unverified Person")

        // Unregistered user throws SecurityException
        assertThrows(SecurityException::class.java) {
            workflowService.createMedicineRequest(
                actingUserUid = "unknown-uid",
                conversationId = "CONV_ANY",
                requestedProductText = "Any"
            )
        }

        // Unverified user throws IllegalStateException
        assertThrows(IllegalStateException::class.java) {
            workflowService.createMedicineRequest(
                actingUserUid = "uid-unv",
                conversationId = "CONV_ANY",
                requestedProductText = "Any"
            )
        }

        // Suspend Pharmacist Alice
        val aliceReg = regStore.getByUserUid("uid-pharm-1")!!
        regStore.saveRegistration(aliceReg.copy(status = ProfessionalRegistrationStatus.SUSPENDED))

        assertThrows(IllegalStateException::class.java) {
            workflowService.createMedicineRequest(
                actingUserUid = "uid-pharm-1",
                conversationId = "CONV_ANY",
                requestedProductText = "Any"
            )
        }
    }

    @Test
    fun concurrentDuplicateMedicineRequest_isIdempotent() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-500",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348099990000",
                messageId = "wamid-500",
                messageText = "Metformin 500mg",
                receivedAt = 1000L
            )
        )

        val executor = Executors.newFixedThreadPool(10)
        val clientRequestId = "REQ_TX_12345"
        val results = java.util.concurrent.CopyOnWriteArrayList<MedicineRequest>()

        for (i in 1..10) {
            executor.submit {
                val req = workflowService.createMedicineRequest(
                    actingUserUid = "uid-pharm-1",
                    conversationId = routed.conversation.conversationId,
                    requestedProductText = "Metformin 500mg",
                    clientRequestId = clientRequestId
                )
                results.add(req)
            }
        }

        executor.shutdown()
        executor.awaitTermination(5, TimeUnit.SECONDS)

        assertEquals(10, results.size)
        val firstId = results.first().medicineRequestId
        // All 10 concurrent requests return the EXACT same medicineRequestId
        assertTrue(results.all { it.medicineRequestId == firstId })
    }

    @Test
    fun httpEndpoints_enforceAuthentication_andWorkflowExecution() {
        // 1. Unauthenticated -> 401
        val unauth = post("/professional/workflow/medicine-request", null, """{"conversationId":"C","requestedProductText":"P"}""")
        assertEquals(401, unauth.code)

        // 2. Inbound WhatsApp message via router
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-600",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348012340000",
                messageId = "wamid-600",
                messageText = "Need Amoxicillin",
                receivedAt = 1000L
            )
        )

        // 3. Create Medicine Request via HTTP
        val createMedRes = post(
            "/professional/workflow/medicine-request",
            "pharm-token-1",
            """{"conversationId":"${routed.conversation.conversationId}","requestedProductText":"Amoxicillin 500mg"}"""
        )
        assertEquals(200, createMedRes.code)
        val parsedMed = json.decodeFromString<ProfessionalWorkflowResponse>(createMedRes.body)
        assertTrue(parsedMed.success)
        assertNotNull(parsedMed.medicineRequest)
        val medReqId = parsedMed.medicineRequest!!.medicineRequestId

        // 4. Record Availability via HTTP
        val availRes = post(
            "/professional/workflow/availability",
            "pharm-token-1",
            """{"medicineRequestId":"$medReqId"}"""
        )
        assertEquals(200, availRes.code)

        // 5. Create Recommendation via HTTP
        val recRes = post(
            "/professional/workflow/recommendation",
            "pharm-token-1",
            """{"medicineRequestId":"$medReqId","pharmacyId":"PHARM_1","branchId":"BR_1","productId":"P_AMOX"}"""
        )
        assertEquals(200, recRes.code)
        val parsedRec = json.decodeFromString<ProfessionalWorkflowResponse>(recRes.body)
        val recId = parsedRec.recommendation!!.recommendationId

        // 6. Send Recommendation via HTTP
        val sendRes = post(
            "/professional/workflow/recommendation/send",
            "pharm-token-1",
            """{"recommendationId":"$recId"}"""
        )
        assertEquals(200, sendRes.code)

        // 7. Create Referral via HTTP
        val refRes = post(
            "/professional/workflow/referral",
            "pharm-token-1",
            """{"recommendationId":"$recId"}"""
        )
        assertEquals(200, refRes.code)
        val parsedRef = json.decodeFromString<ProfessionalWorkflowResponse>(refRes.body)
        val refId = parsedRef.referral!!.referralId

        // 8. Alternate Referral via HTTP
        val altRes = post(
            "/professional/workflow/referral/alternate",
            "pharm-token-1",
            """{"originalReferralId":"$refId","alternatePharmacyId":"PHARM_ALT","alternateBranchId":"BR_ALT","reason":"Out of stock"}"""
        )
        assertEquals(200, altRes.code)
        val parsedAlt = json.decodeFromString<ProfessionalWorkflowResponse>(altRes.body)
        assertEquals("PHARMACY_UNAVAILABLE", parsedAlt.referral?.status?.name)
        assertEquals("REFERRED", parsedAlt.alternateReferral?.status?.name)
        assertEquals(refId, parsedAlt.alternateReferral?.sourceReferralId)
    }

    @Test
    fun durableWorkflowStore_persistsWorkflowStateAcrossRecreation() {
        val file = File.createTempFile("careflux-workflow-", ".json")
        file.deleteOnExit()
        file.delete()

        val request = MedicineRequest(
            medicineRequestId = "MEDREQ_PERSIST_1",
            conversationId = "CONV_PERSIST_1",
            professionalId = "PROF_PERSIST_1",
            patientContactId = "CONTACT_PERSIST_1",
            requestedProductText = "Amoxicillin 500mg",
            status = MedicineRequestStatus.REQUESTED,
            createdAt = 100L,
            updatedAt = 100L
        )

        DurableProfessionalWorkflowStore(file).apply {
            getOrCreateMedicineRequest("CLIENT_PERSIST_1") { request }
        }

        val recreated = DurableProfessionalWorkflowStore(file)
        assertEquals(request, recreated.getMedicineRequest("MEDREQ_PERSIST_1"))
        assertEquals(
            request,
            recreated.getMedicineRequestByClientRequestId("CLIENT_PERSIST_1")
        )
    }

    @Test
    fun sendRecommendation_usesTrustedBackend_rejectsProviderFailure_andSucceedsOnRetry() {
        var shouldFailProvider = true
        val toggleBackend = CarefluxRealTrustedMessagingBackend(
            authProvider = authenticator,
            persistenceStore = com.careflux.backend.persistence.DurableFileBackendPersistenceStore(
                File(System.getProperty("java.io.tmpdir"), "test_retry_store_" + java.util.UUID.randomUUID())
            ),
            messagingProvider = object : BackendMessagingProvider {
                override suspend fun sendSms(request: BackendSendMessageRequest) = BackendSendMessageResponse(
                    success = true, providerMessageId = "SMS_1", channel = "SMS", provider = "TEST", status = "queued"
                )
                override suspend fun sendWhatsApp(request: BackendSendMessageRequest): BackendSendMessageResponse {
                    return if (shouldFailProvider) {
                        BackendSendMessageResponse(
                            success = false,
                            error = "Temporary provider outage",
                            errorCode = "503",
                            errorCategory = com.careflux.backend.model.BackendErrorCategory.TEMPORARY_PROVIDER_FAILURE,
                            isRetryable = true,
                            provider = "TEST"
                        )
                    } else {
                        BackendSendMessageResponse(
                            success = true,
                            providerMessageId = "WA_PROVIDER_" + request.globalId,
                            channel = "WHATSAPP",
                            provider = "TEST",
                            status = "sent"
                        )
                    }
                }
                override suspend fun queryDeliveryStatus(providerMessageId: String) = BackendDeliveryStatusResponse(
                    providerMessageId = providerMessageId, status = "DELIVERED", isTerminal = true
                )
            }
        )

        val retryWorkflowService = ProfessionalWorkflowService(
            workflowStore = workflowStore,
            registrationStore = regStore,
            routingDirectory = routingDirectory,
            authenticationProvider = authenticator,
            trustedMessagingBackend = toggleBackend,
            messagingScopeProvider = InMemoryProfessionalMessagingScopeProvider(
                mapOf(
                    pharmacist1ProfessionalId to ProfessionalMessagingScope(
                        scopeId = "MSG_PROF_1",
                        organizationId = "ORG_1",
                        whatsappIdentityId = "WA_ALICE"
                    )
                )
            )
        )

        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-prov-fail",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348066667777",
                messageId = "wamid-prov-fail",
                messageText = "Do you have Ciprofloxacin 500mg?",
                receivedAt = 1000L
            )
        )
        val req = retryWorkflowService.createMedicineRequest(
            "uid-pharm-1",
            routed.conversation.conversationId,
            "Ciprofloxacin 500mg"
        )
        retryWorkflowService.recordAvailability(
            "uid-pharm-1",
            req.medicineRequestId,
            listOf(AvailabilityResult("AV_CIPRO", req.medicineRequestId, "PHARM_1", "BR_1", "PROD_CIPRO", "Ciprofloxacin 500mg", inventoryItemGlobalId = "TEST_INV_9", observedAt = 1000L))
        )
        val rec = retryWorkflowService.createRecommendation(
            "uid-pharm-1",
            req.medicineRequestId,
            "PHARM_1",
            "BR_1",
            "PROD_CIPRO"
        )

        // 1. Provider fails -> sendRecommendation throws, state remains DRAFT / AVAILABLE, referral blocked
        assertThrows(IllegalStateException::class.java) {
            retryWorkflowService.sendRecommendation("uid-pharm-1", rec.recommendationId, "pharm-token-1")
        }
        assertEquals(RecommendationStatus.DRAFT, workflowStore.getRecommendation(rec.recommendationId)?.status)
        assertEquals(MedicineRequestStatus.AVAILABLE, workflowStore.getMedicineRequest(req.medicineRequestId)?.status)
        assertTrue(
            routingDirectory.listMessages(routed.conversation.conversationId)
                .none { it.direction == MessageDirection.OUTBOUND }
        )
        assertThrows(IllegalStateException::class.java) {
            retryWorkflowService.createReferral("uid-pharm-1", rec.recommendationId)
        }

        // 2. Provider recovers -> retry succeeds, outbound message persisted with providerMessageId
        shouldFailProvider = false
        val sent = retryWorkflowService.sendRecommendation("uid-pharm-1", rec.recommendationId, "pharm-token-1")
        assertEquals(RecommendationStatus.SENT, sent.status)
        assertEquals(MedicineRequestStatus.RECOMMENDED, workflowStore.getMedicineRequest(req.medicineRequestId)?.status)

        val outboundMessages = routingDirectory.listMessages(routed.conversation.conversationId)
            .filter { it.direction == MessageDirection.OUTBOUND }
        assertEquals(1, outboundMessages.size)
        assertEquals("WA_PROVIDER_" + rec.recommendationId, outboundMessages.first().providerMessageId)
        assertNotNull(toggleBackend.persistenceStore.getMessageByGlobalId(rec.recommendationId))
        assertTrue(toggleBackend.persistenceStore.getAllAuditLogs().any { it.globalId == rec.recommendationId })
    }

    @Test
    fun durableStores_failClosedOnCorruptPersistence_andSurviveFullReload() {
        val corruptWorkflowFile = File.createTempFile("corrupt-wf-", ".json").apply {
            deleteOnExit()
            writeText("{corrupt json", Charsets.UTF_8)
        }
        val corruptRoutingFile = File.createTempFile("corrupt-rt-", ".json").apply {
            deleteOnExit()
            writeText("{corrupt json", Charsets.UTF_8)
        }
        val corruptRegFile = File.createTempFile("corrupt-reg-", ".json").apply {
            deleteOnExit()
            writeText("{corrupt json", Charsets.UTF_8)
        }

        assertThrows(IllegalStateException::class.java) {
            DurableProfessionalWorkflowStore(corruptWorkflowFile)
        }
        assertThrows(IllegalStateException::class.java) {
            DurableWhatsAppRoutingDirectory(corruptRoutingFile)
        }
        assertThrows(IllegalStateException::class.java) {
            DurableProfessionalRegistrationStore(corruptRegFile)
        }
    }

    @Test
    fun crossProfessionalIsolation_blocksAccessAcrossAllWorkflowEntities() {
        val routed = gatewayRouter.routeInbound(
            WhatsAppInboundEvent(
                provider = "META",
                providerEventId = "evt-iso-all",
                whatsappIdentityId = "WA_ALICE",
                routingKey = "alice-pharma",
                senderPhone = "+2348044445555",
                messageId = "wamid-iso-all",
                messageText = "Need Losartan 50mg",
                receivedAt = 1000L
            )
        )
        val req = workflowService.createMedicineRequest("uid-pharm-1", routed.conversation.conversationId, "Losartan 50mg")
        workflowService.recordAvailability(
            "uid-pharm-1",
            req.medicineRequestId,
            listOf(AvailabilityResult("AV_LOS", req.medicineRequestId, "PHARM_1", "BR_1", "PROD_LOS", "Losartan 50mg", inventoryItemGlobalId = "TEST_INV_10", observedAt = 1000L))
        )
        val rec = workflowService.createRecommendation("uid-pharm-1", req.medicineRequestId, "PHARM_1", "BR_1", "PROD_LOS")
        val consultation = workflowService.escalateToConsultation("uid-pharm-1", routed.conversation.conversationId)

        // Pharmacist Bob (uid-pharm-2) cannot search, record availability, create/send recommendation, refer, or update consultation
        assertThrows(IllegalStateException::class.java) {
            workflowService.searchAvailability("uid-pharm-2", req.medicineRequestId)
        }
        assertThrows(IllegalStateException::class.java) {
            workflowService.recordAvailability(
                "uid-pharm-2",
                req.medicineRequestId,
                listOf(AvailabilityResult("AV_BOB", req.medicineRequestId, "PHARM_2", "BR_2", "PROD_LOS", "Losartan 50mg", inventoryItemGlobalId = "TEST_INV_11", observedAt = 1000L))
            )
        }
        assertThrows(IllegalStateException::class.java) {
            workflowService.createRecommendation("uid-pharm-2", req.medicineRequestId, "PHARM_1", "BR_1", "PROD_LOS")
        }
        assertThrows(IllegalStateException::class.java) {
            workflowService.sendRecommendation("uid-pharm-2", rec.recommendationId, "pharm-token-2")
        }
        assertThrows(IllegalStateException::class.java) {
            workflowService.updateConsultationStatus("uid-pharm-2", consultation.consultationId, ConsultationEvent.RESPONSE_STARTED)
        }

        workflowService.sendRecommendation("uid-pharm-1", rec.recommendationId, "pharm-token-1")
        val referral = workflowService.createReferral("uid-pharm-1", rec.recommendationId)

        assertThrows(IllegalStateException::class.java) {
            workflowService.createReferral("uid-pharm-2", rec.recommendationId)
        }
        assertThrows(IllegalStateException::class.java) {
            workflowService.handlePharmacyUnavailableAndCreateAlternate(
                "uid-pharm-2",
                referral.referralId,
                "PHARM_2",
                "BR_2",
                reason = "Hijack attempt"
            )
        }
    }

    private data class HttpResult(val code: Int, val body: String)

    private fun post(path: String, token: String?, body: String): HttpResult {
        val reqBuilder = Request.Builder()
            .url("http://127.0.0.1:$port$path")
            .post(body.toRequestBody("application/json".toMediaType()))

        if (!token.isNullOrBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }

        client.newCall(reqBuilder.build()).execute().use {
            return HttpResult(it.code, it.body?.string().orEmpty())
        }
    }
}
