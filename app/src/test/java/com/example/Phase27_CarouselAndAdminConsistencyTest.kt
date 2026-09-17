package com.example

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.ai.*
import com.example.data.auth.AuthRepository
import com.example.data.auth.PharmacistUser
import com.example.data.remote.RemoteDataSource
import com.example.ui.AIContentEngineViewModel
import com.example.ui.CarouselResponse
import com.example.ui.CarouselSlide
import com.example.ui.ContentEngineState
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

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class Phase27_CarouselAndAdminConsistencyTest {

    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var repository: PharmacyRepository
    private lateinit var mockProvider: MockAIProvider
    private lateinit var mockRemoteDataSource: MockRemoteDataSource
    private lateinit var mockAuthRepository: MockAuthRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            PharmacyDatabase::class.java
        ).allowMainThreadQueries().build()

        dao = database.pharmacyDao()
        mockRemoteDataSource = MockRemoteDataSource()
        mockAuthRepository = MockAuthRepository()
        repository = PharmacyRepository(dao, mockRemoteDataSource)

        mockProvider = MockAIProvider()
        CarefluxAIEngine.currentProvider = mockProvider
        CarefluxAIEngine.clearCache()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun createItem(
        id: Int,
        name: String,
        category: String = "Vitamins",
        stockQuantity: Int = 10,
        branchId: String = "1"
    ): InventoryItem {
        return InventoryItem(
            id = id,
            globalId = "INV_$id",
            name = name,
            category = category,
            dosage = "100mg",
            unitForm = "Tablet",
            stockQuantity = stockQuantity,
            minRequiredStock = 2,
            price = 500.0,
            expiryDate = System.currentTimeMillis() + 86400000L * 30,
            branchId = branchId
        )
    }

    // ==========================================
    // PART A: ADMIN CONSISTENCY & AUDIT CONTRACT
    // ==========================================

    @Test
    fun testForceSyncNode_AuthoritativeCompletionPath() = runBlocking {
        val adminUser = PharmacistUser(
            uid = "ADMIN_001",
            email = "admin@wellivox.com",
            displayName = "Dr. Admin",
            role = "System Administrator",
            branchId = "1"
        )
        mockAuthRepository.currentUser = adminUser

        val viewModel = PharmacyViewModel(
            repository = repository,
            authRepository = mockAuthRepository
        )

        var callbackInvoked = false
        var successResult = false
        var resultMessage = ""

        viewModel.forceSyncNode("NODE_ALPHA", "POS-Terminal-1") { success, msg ->
            callbackInvoked = true
            successResult = success
            resultMessage = msg
        }

        assertTrue(callbackInvoked)
        assertTrue(successResult)
        assertTrue(resultMessage.contains("Node sync forced"))

        val auditLogs = dao.getAllAdminAuditLogsDirect()
        assertEquals(1, auditLogs.size)
        val log = auditLogs.first()
        assertEquals("Dr. Admin", log.adminName)
        assertEquals("FORCE_SYNC_NODE", log.actionPerformed)
        assertEquals("NODE_ALPHA", log.affectedNodeId)
        assertEquals("POS-Terminal-1", log.affectedNodeModel)
    }

    @Test
    fun testUpdateNodeStatus_AuthoritativeCompletionPath() = runBlocking {
        val adminUser = PharmacistUser(
            uid = "ADMIN_001",
            email = "admin@wellivox.com",
            displayName = "Dr. Admin",
            role = "System Administrator",
            branchId = "1"
        )
        mockAuthRepository.currentUser = adminUser

        val viewModel = PharmacyViewModel(
            repository = repository,
            authRepository = mockAuthRepository
        )

        var callbackInvoked = false
        var successResult = false

        viewModel.updateNodeStatus("NODE_BETA", "SUSPEND", "Security maintenance") { success, _ ->
            callbackInvoked = true
            successResult = success
        }

        assertTrue(callbackInvoked)
        assertTrue(successResult)

        val auditLogs = dao.getAllAdminAuditLogsDirect()
        assertEquals(1, auditLogs.size)
        val log = auditLogs.first()
        assertEquals("Dr. Admin", log.adminName)
        assertEquals("SUSPEND_NODE", log.actionPerformed)
        assertEquals("NODE_BETA", log.affectedNodeId)
        assertEquals("Security maintenance", log.reason)
    }

    @Test
    fun testToggleCarefluxAi_AuthoritativeCompletionPath() = runBlocking {
        val adminUser = PharmacistUser(
            uid = "ADMIN_001",
            email = "admin@wellivox.com",
            displayName = "Dr. Admin",
            role = "System Administrator",
            branchId = "1"
        )
        mockAuthRepository.currentUser = adminUser

        val viewModel = PharmacyViewModel(
            repository = repository,
            authRepository = mockAuthRepository
        )

        var callbackInvoked = false
        var successResult = false

        viewModel.toggleCarefluxAi("NODE_GAMMA", "Tablet-2", true) { success, _ ->
            callbackInvoked = true
            successResult = success
        }

        assertTrue(callbackInvoked)
        assertTrue(successResult)

        val auditLogs = dao.getAllAdminAuditLogsDirect()
        assertEquals(1, auditLogs.size)
        val log = auditLogs.first()
        assertEquals("Dr. Admin", log.adminName)
        assertEquals("ENABLE_AI_SUPPORT", log.actionPerformed)
        assertEquals("NODE_GAMMA", log.affectedNodeId)
    }

    // ==========================================
    // PART B: EDUCATIONAL CAROUSEL AI PROPOSAL
    // ==========================================

    @Test
    fun testGenerateCarouselProposal_ValidProposalLifecycle() = runBlocking {
        val item1 = createItem(1, "Vitamin C 1000mg", "Supplements", 20, "1")
        val item2 = createItem(2, "Zinc 50mg", "Supplements", 15, "1")
        val items = listOf(item1, item2)

        mockProvider.customCarouselResponse = CarouselResponse(
            topicTitle = "Immune System Essentials",
            caption = "Boost your natural defenses! #Wellness #Immunity",
            slides = listOf(
                CarouselSlide(
                    slideNumber = 1,
                    heading = "Nutrition & Immunity",
                    text = "A balanced diet provides essential micronutrients for white blood cells.",
                    keyPoints = listOf("Citrus fruits", "Leafy greens", "Adequate hydration")
                ),
                CarouselSlide(
                    slideNumber = 2,
                    heading = "Key Micronutrients",
                    text = "Zinc and Vitamin C work synergistically to support immune function.",
                    keyPoints = listOf("Antioxidant action", "Cellular defense"),
                    recommendedProducts = listOf("Vitamin C 1000mg", "Zinc 50mg")
                )
            )
        )

        val proposal = CarefluxAIEngine.generateCarouselProposal(
            apiKey = "TEST_KEY",
            items = items,
            theme = "Modern Blue",
            branchId = 1
        )

        assertEquals(AITaskType.HEALTH_CAROUSEL, proposal.taskType)
        assertEquals(AIValidationStatus.VALIDATED, proposal.validationStatus)
        assertEquals(AIReviewStatus.PENDING_REVIEW, proposal.reviewStatus)
        assertEquals(1, proposal.branchId)
        assertTrue(proposal.evidenceReferences.isNotEmpty())
        assertNull(proposal.confidence) // Nullable, not hardcoded
        assertEquals("Immune System Essentials", proposal.payload.topicTitle)

        // Record proposal in audit log
        AIAuditRecorder.recordProposalGenerated(dao, proposal)

        val logs = dao.getAllAdminAuditLogsDirect()
        assertEquals(1, logs.size)
        val log = logs.first()
        assertEquals("AI_PROPOSAL_GENERATED", log.actionPerformed)
        assertEquals(proposal.proposalId, log.affectedNodeId)
        assertTrue(log.reason.contains("VALIDATED"))
    }

    @Test
    fun testGenerateCarouselProposal_RejectsFabricatedProduct() = runBlocking {
        val item1 = createItem(1, "Vitamin C 1000mg", "Supplements", 20, "1")
        val items = listOf(item1)

        // Mock AI returns a product that is not in inventory
        mockProvider.customCarouselResponse = CarouselResponse(
            topicTitle = "Immune Support",
            caption = "#Health",
            slides = listOf(
                CarouselSlide(
                    slideNumber = 1,
                    heading = "Supplements to Consider",
                    text = "Some supplements might help.",
                    keyPoints = listOf("Talk to your doctor"),
                    recommendedProducts = listOf("Fabricated Unregistered Drug 500mg")
                )
            )
        )

        val proposal = CarefluxAIEngine.generateCarouselProposal(
            apiKey = "TEST_KEY",
            items = items,
            theme = "Modern Blue",
            branchId = 1
        )

        assertEquals(AIValidationStatus.REJECTED, proposal.validationStatus)
        assertTrue(proposal.rejectionReason?.contains("FABRICATED_PRODUCT_REFERENCE") == true)
        assertEquals(AIReviewStatus.PENDING_REVIEW, proposal.reviewStatus)
    }

    @Test
    fun testGenerateCarouselProposal_RejectsPiiLeak() = runBlocking {
        val item1 = createItem(1, "Vitamin C 1000mg", "Supplements", 20, "1")
        val items = listOf(item1)

        // Mock AI injects a patient phone number in the slide
        mockProvider.customCarouselResponse = CarouselResponse(
            topicTitle = "Immune Support",
            caption = "#Health Call 08012345678 for details",
            slides = listOf(
                CarouselSlide(
                    slideNumber = 1,
                    heading = "Contact Info",
                    text = "Patient details: PT_001",
                    keyPoints = listOf("Call 08012345678"),
                    recommendedProducts = listOf("Vitamin C 1000mg")
                )
            )
        )

        val proposal = CarefluxAIEngine.generateCarouselProposal(
            apiKey = "TEST_KEY",
            items = items,
            theme = "Modern Blue",
            branchId = 1
        )

        assertEquals(AIValidationStatus.REJECTED, proposal.validationStatus)
        assertTrue(proposal.rejectionReason?.contains("PII_LEAK_IN_CAROUSEL") == true)
    }

    @Test
    fun testGenerateCarouselProposal_RejectsCrossBranchInventory() = runBlocking {
        val itemBranch2 = createItem(1, "Vitamin C 1000mg", "Supplements", 20, "2")
        val items = listOf(itemBranch2)

        val proposal = CarefluxAIEngine.generateCarouselProposal(
            apiKey = "TEST_KEY",
            items = items,
            theme = "Modern Blue",
            branchId = 1 // Requested branch 1, but item is branch 2
        )

        assertEquals(AIValidationStatus.REJECTED, proposal.validationStatus)
        assertTrue(proposal.rejectionReason?.contains("BRANCH_ISOLATION_FAILURE") == true)
    }

    @Test
    fun testViewModelProceedToGenerateCarousel_SuccessfulFlow() = runBlocking {
        val item1 = createItem(1, "Vitamin C 1000mg", "Supplements", 20, "1")
        dao.insertInventoryItem(item1)

        mockProvider.customCarouselResponse = CarouselResponse(
            topicTitle = "Everyday Wellness",
            caption = "Stay energized! #Careflux",
            slides = listOf(
                CarouselSlide(
                    slideNumber = 1,
                    heading = "Daily Vitamins",
                    text = "Maintain overall well-being with proper nutrient intake.",
                    keyPoints = listOf("Healthy meals", "Good sleep"),
                    recommendedProducts = listOf("Vitamin C 1000mg")
                )
            )
        )

        val contentViewModel = AIContentEngineViewModel(repository)
        contentViewModel.generateContent(
            theme = "Warm Sunset",
            focus = "Educational",
            selectedItemIds = listOf(1)
        )

        val state = contentViewModel.uiState.first()
        assertTrue("Expected Success state but got $state", state is ContentEngineState.Success)

        val carousels = dao.getAllAICarouselsDirect()
        assertEquals(1, carousels.size)
        assertEquals("Everyday Wellness", carousels.first().topicTitle)

        val auditLogs = dao.getAllAdminAuditLogsDirect()
        assertEquals(1, auditLogs.size)
        assertEquals("AI_PROPOSAL_GENERATED", auditLogs.first().actionPerformed)
    }

    // --- Mocks ---
    class MockRemoteDataSource : RemoteDataSource {
        var lastUpdatedNodeStatus: Pair<String, Boolean>? = null
        var lastToggledCarefluxAi: Pair<String, Boolean>? = null

        override fun getCurrentUserUid(): String? = "ADMIN_001"
        override fun getCurrentUserEmail(): String? = "admin@wellivox.com"

        override suspend fun updateNodeStatus(nodeId: String, isSuspended: Boolean, reason: String): Result<Unit> {
            lastUpdatedNodeStatus = Pair(nodeId, isSuspended)
            return Result.success(Unit)
        }

        override suspend fun toggleCarefluxAi(nodeId: String, isAiEnabled: Boolean): Result<Unit> {
            lastToggledCarefluxAi = Pair(nodeId, isAiEnabled)
            return Result.success(Unit)
        }

        override suspend fun upsertDocument(collection: String, documentId: String, data: Map<String, Any?>): Result<Unit> {
            return Result.success(Unit)
        }

        override suspend fun addDocument(collection: String, data: Map<String, Any?>): Result<String> {
            return Result.success("MOCK_DOC_ID")
        }

        override suspend fun getDocumentsWhereEquals(collection: String, field: String, value: Any): Result<List<Map<String, Any>>> {
            return Result.success(emptyList())
        }

        override suspend fun getDocument(collection: String, documentId: String): Result<Map<String, Any>?> {
            return Result.success(emptyMap())
        }

        override suspend fun getAllDocuments(collection: String): Result<List<Map<String, Any>>> {
            return Result.success(emptyList())
        }

        override suspend fun unregisterDevice(deviceId: String): Result<Unit> = Result.success(Unit)
    }

    class MockAuthRepository : AuthRepository {
        var currentUser: PharmacistUser? = null
        override fun getCurrentUser(): PharmacistUser? = currentUser
        override suspend fun logout() { currentUser = null }
        override suspend fun deleteAccount(): Result<Unit> = Result.success(Unit)
    }
}
