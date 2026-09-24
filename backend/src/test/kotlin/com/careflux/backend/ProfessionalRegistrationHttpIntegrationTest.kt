package com.careflux.backend

import com.careflux.backend.auth.AuthenticatedActor
import com.careflux.backend.auth.CarefluxServerAuthenticator
import com.careflux.backend.professional.InMemoryProfessionalRegistrationStore
import com.careflux.backend.professional.ProfessionalRegistrationResponse
import com.careflux.backend.professional.ProfessionalRegistrationService
import com.careflux.backend.server.createCarefluxServer
import com.careflux.backend.service.CarefluxRealTrustedMessagingBackend
import com.careflux.backend.persistence.DurableFileBackendPersistenceStore
import io.ktor.server.engine.ApplicationEngine
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.TimeUnit

class ProfessionalRegistrationHttpIntegrationTest {

    private lateinit var tempDir: File
    private lateinit var authenticator: CarefluxServerAuthenticator
    private lateinit var registrationService: ProfessionalRegistrationService
    private var server: ApplicationEngine? = null
    private var port: Int = 0

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val mediaType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    @Before
    fun setUp() {
        tempDir = File(System.getProperty("java.io.tmpdir"), "careflux_prof_http_" + UUID.randomUUID())
        tempDir.mkdirs()
        authenticator = CarefluxServerAuthenticator()
        registrationService = ProfessionalRegistrationService(InMemoryProfessionalRegistrationStore())

        authenticator.registerSession(
            "pharmacist-token",
            AuthenticatedActor(
                uid = "pharmacist-1",
                organizationId = "ORG_1",
                authorizedBranches = emptySet(),
                role = "Pharmacist"
            )
        )
        authenticator.registerSession(
            "admin-token",
            AuthenticatedActor(
                uid = "admin-1",
                organizationId = "ORG_1",
                authorizedBranches = emptySet(),
                role = "Admin"
            )
        )
        authenticator.registerSession(
            "non-admin-token",
            AuthenticatedActor(
                uid = "tech-1",
                organizationId = "ORG_1",
                authorizedBranches = emptySet(),
                role = "PharmacyTech"
            )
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
            professionalRegistrationService = registrationService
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
    fun soloPharmacist_can_create_and_submit_registration_but_cannot_self_verify() {
        val profileResponse = post(
            "/professional/profile",
            "pharmacist-token",
            """{"displayName":"Jane Pharmacist"}"""
        )
        assertEquals(200, profileResponse.code)

        val submissionResponse = post(
            "/professional/verification",
            "pharmacist-token",
            """{"legalName":"Jane Pharmacist","professionalRegistrationNumber":"PHARM-123"}"""
        )
        assertEquals(200, submissionResponse.code)

        val decoded = json.decodeFromString<ProfessionalRegistrationResponse>(submissionResponse.body)
        val registrationId = decoded.registration?.registrationId
        assertNotNull(registrationId)

        val selfReviewResponse = post(
            "/professional/verification/review",
            "pharmacist-token",
            """{"registrationId":"$registrationId","approve":true}"""
        )
        assertEquals(403, selfReviewResponse.code)
    }

    @Test
    fun authorized_admin_can_verify_registered_pharmacist() {
        post(
            "/professional/profile",
            "pharmacist-token",
            """{"displayName":"Jane Pharmacist"}"""
        )
        val submission = post(
            "/professional/verification",
            "pharmacist-token",
            """{"legalName":"Jane Pharmacist","professionalRegistrationNumber":"PHARM-123"}"""
        )
        val registrationId = json.decodeFromString<ProfessionalRegistrationResponse>(submission.body)
            .registration!!.registrationId

        val review = post(
            "/professional/verification/review",
            "admin-token",
            """{"registrationId":"$registrationId","approve":true}"""
        )
        assertEquals(200, review.code)

        val registration = json.decodeFromString<ProfessionalRegistrationResponse>(review.body).registration
        assertEquals("VERIFIED", registration?.status?.name)
    }

    @Test
    fun registration_endpoints_require_authentication() {
        val request = Request.Builder()
            .url("http://127.0.0.1:$port/professional/registration")
            .get()
            .build()

        client.newCall(request).execute().use {
            assertEquals(401, it.code)
        }
    }

    @Test
    fun authorized_admin_can_reject_and_pharmacist_can_resubmit() {
        post(
            "/professional/profile",
            "pharmacist-token",
            """{"displayName":"Jane Pharmacist"}"""
        )
        val submission = post(
            "/professional/verification",
            "pharmacist-token",
            """{"legalName":"Jane Pharmacist","professionalRegistrationNumber":"PHARM-123"}"""
        )
        val registrationId = json.decodeFromString<ProfessionalRegistrationResponse>(submission.body)
            .registration!!.registrationId

        // Admin rejects
        val rejection = post(
            "/professional/verification/review",
            "admin-token",
            """{"registrationId":"$registrationId","approve":false,"rejectionReason":"Need license photocopy"}"""
        )
        assertEquals(200, rejection.code)
        val rejectedReg = json.decodeFromString<ProfessionalRegistrationResponse>(rejection.body).registration
        assertEquals("REJECTED", rejectedReg?.status?.name)
        assertEquals("Need license photocopy", rejectedReg?.rejectionReason)

        // Pharmacist resubmits
        val resubmission = post(
            "/professional/verification",
            "pharmacist-token",
            """{"legalName":"Jane Pharmacist","professionalRegistrationNumber":"PHARM-123-RESUB"}"""
        )
        assertEquals(200, resubmission.code)
        val resubmittedReg = json.decodeFromString<ProfessionalRegistrationResponse>(resubmission.body).registration
        assertEquals("VERIFICATION_SUBMITTED", resubmittedReg?.status?.name)
    }

    @Test
    fun self_review_rejection_is_forbidden() {
        post(
            "/professional/profile",
            "pharmacist-token",
            """{"displayName":"Jane Pharmacist"}"""
        )
        val submission = post(
            "/professional/verification",
            "pharmacist-token",
            """{"legalName":"Jane Pharmacist","professionalRegistrationNumber":"PHARM-123"}"""
        )
        val registrationId = json.decodeFromString<ProfessionalRegistrationResponse>(submission.body)
            .registration!!.registrationId

        val selfReject = post(
            "/professional/verification/review",
            "pharmacist-token",
            """{"registrationId":"$registrationId","approve":false,"rejectionReason":"Self reject"}"""
        )
        assertEquals(403, selfReject.code)
    }

    @Test
    fun non_admin_role_cannot_review_verification() {
        post(
            "/professional/profile",
            "pharmacist-token",
            """{"displayName":"Jane Pharmacist"}"""
        )
        val submission = post(
            "/professional/verification",
            "pharmacist-token",
            """{"legalName":"Jane Pharmacist","professionalRegistrationNumber":"PHARM-123"}"""
        )
        val registrationId = json.decodeFromString<ProfessionalRegistrationResponse>(submission.body)
            .registration!!.registrationId

        val techReview = post(
            "/professional/verification/review",
            "non-admin-token",
            """{"registrationId":"$registrationId","approve":true}"""
        )
        assertEquals(403, techReview.code)
    }

    @Test
    fun review_missing_registration_returns_404() {
        val review = post(
            "/professional/verification/review",
            "admin-token",
            """{"registrationId":"REG_NON_EXISTENT","approve":true}"""
        )
        assertEquals(404, review.code)
    }

    @Test
    fun get_registration_lifecycle() {
        // Before profile creation -> 404
        val notFoundRes = get("/professional/registration", "pharmacist-token")
        assertEquals(404, notFoundRes.code)

        // Create profile
        post(
            "/professional/profile",
            "pharmacist-token",
            """{"displayName":"Jane Pharmacist"}"""
        )

        // After profile creation -> 200
        val foundRes = get("/professional/registration", "pharmacist-token")
        assertEquals(200, foundRes.code)
        val decoded = json.decodeFromString<ProfessionalRegistrationResponse>(foundRes.body)
        assertNotNull(decoded.profile)
        assertNotNull(decoded.registration)
        assertEquals("Jane Pharmacist", decoded.profile?.displayName)
    }

    @Test
    fun malformed_requests_return_400() {
        val badProfile = post("/professional/profile", "pharmacist-token", "{malformed_json")
        assertEquals(400, badProfile.code)

        val badVerification = post("/professional/verification", "pharmacist-token", "{malformed_json")
        assertEquals(400, badVerification.code)

        val badReview = post("/professional/verification/review", "admin-token", "{malformed_json")
        assertEquals(400, badReview.code)
    }

    @Test
    fun verified_professional_cannot_re_submit_verification() {
        post(
            "/professional/profile",
            "pharmacist-token",
            """{"displayName":"Jane Pharmacist"}"""
        )
        val submission = post(
            "/professional/verification",
            "pharmacist-token",
            """{"legalName":"Jane Pharmacist","professionalRegistrationNumber":"PHARM-123"}"""
        )
        val registrationId = json.decodeFromString<ProfessionalRegistrationResponse>(submission.body)
            .registration!!.registrationId

        post(
            "/professional/verification/review",
            "admin-token",
            """{"registrationId":"$registrationId","approve":true}"""
        )

        // Attempt second verification submission
        val secondSubmission = post(
            "/professional/verification",
            "pharmacist-token",
            """{"legalName":"Jane Pharmacist","professionalRegistrationNumber":"PHARM-456"}"""
        )
        assertEquals(400, secondSubmission.code)
    }

    private fun get(path: String, token: String): HttpResult {
        val request = Request.Builder()
            .url("http://127.0.0.1:$port$path")
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()

        client.newCall(request).execute().use {
            return HttpResult(it.code, it.body?.string().orEmpty())
        }
    }

    private fun post(path: String, token: String, body: String): HttpResult {
        val request = Request.Builder()
            .url("http://127.0.0.1:$port$path")
            .addHeader("Authorization", "Bearer $token")
            .post(body.toRequestBody(mediaType))
            .build()

        client.newCall(request).execute().use {
            return HttpResult(it.code, it.body?.string().orEmpty())
        }
    }

    private data class HttpResult(val code: Int, val body: String)
}
