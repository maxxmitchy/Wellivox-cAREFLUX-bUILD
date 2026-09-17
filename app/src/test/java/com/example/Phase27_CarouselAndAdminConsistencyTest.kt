package com.example

import com.example.data.*
import com.example.data.ai.*
import com.example.ui.CarouselResponse
import com.example.ui.CarouselSlide
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class Phase27_CarouselAndAdminConsistencyTest {

    private lateinit var mockProvider: MockAIProvider

    @Before
    fun setUp() {
        mockProvider = MockAIProvider()
        CarefluxAIEngine.currentProvider = mockProvider
        CarefluxAIEngine.clearCache()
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
    // CAROUSEL PROPOSAL LIFECYCLE & VALIDATIONS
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
                CarouselSlide(slideNumber = 1, heading = "Nutrition & Immunity", text = "A balanced diet provides essential micronutrients.", keyPoints = listOf("Citrus fruits", "Leafy greens")),
                CarouselSlide(slideNumber = 2, heading = "Sleep & Recovery", text = "Adequate rest allows cellular defense regeneration.", keyPoints = listOf("7-8 hours", "Consistent schedule")),
                CarouselSlide(slideNumber = 3, heading = "Hydration Balance", text = "Water maintains cellular health and mucous membranes.", keyPoints = listOf("Drink water")),
                CarouselSlide(slideNumber = 4, heading = "Physical Activity", text = "Moderate exercise promotes good circulation.", keyPoints = listOf("Daily walk")),
                CarouselSlide(
                    slideNumber = 5,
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
    }

    @Test
    fun testGenerateCarouselProposal_RejectsFabricatedProduct() = runBlocking {
        val item1 = createItem(1, "Vitamin C 1000mg", "Supplements", 20, "1")
        val items = listOf(item1)

        // Mock AI returns a product that is not in inventory on the final slide
        mockProvider.customCarouselResponse = CarouselResponse(
            topicTitle = "Immune Support",
            caption = "#Health",
            slides = listOf(
                CarouselSlide(slideNumber = 1, heading = "Nutrition", text = "Eat healthy meals.", keyPoints = listOf("Fruits")),
                CarouselSlide(slideNumber = 2, heading = "Sleep", text = "Get enough sleep.", keyPoints = listOf("Rest")),
                CarouselSlide(slideNumber = 3, heading = "Hydration", text = "Drink plenty of water.", keyPoints = listOf("Water")),
                CarouselSlide(slideNumber = 4, heading = "Exercise", text = "Move regularly.", keyPoints = listOf("Activity")),
                CarouselSlide(
                    slideNumber = 5,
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
                CarouselSlide(slideNumber = 1, heading = "Contact Info", text = "Patient details: PT_001", keyPoints = listOf("Call 08012345678")),
                CarouselSlide(slideNumber = 2, heading = "Nutrition", text = "Eat healthy meals.", keyPoints = listOf("Fruits")),
                CarouselSlide(slideNumber = 3, heading = "Sleep", text = "Get enough sleep.", keyPoints = listOf("Rest")),
                CarouselSlide(slideNumber = 4, heading = "Hydration", text = "Drink plenty of water.", keyPoints = listOf("Water")),
                CarouselSlide(slideNumber = 5, heading = "Supplements", text = "Consider vitamin support.", keyPoints = listOf("Consult pharmacist"), recommendedProducts = listOf("Vitamin C 1000mg"))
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

    // ==========================================
    // 80/20 DETERMINISTIC VALIDATOR TESTS
    // ==========================================

    @Test
    fun testValidateCarousel_Pass_5EducationalSlides_NoProducts() {
        val inventory = listOf(createItem(1, "Vitamin C 1000mg", "Vitamins", 10, "1"))
        val response = CarouselResponse(
            topicTitle = "Daily Wellness Guide",
            caption = "Educational health carousel #Wellness",
            slides = listOf(
                CarouselSlide(slideNumber = 1, heading = "Balanced Nutrition", text = "Eat fruits and vegetables.", keyPoints = listOf("Fiber", "Vitamins")),
                CarouselSlide(slideNumber = 2, heading = "Restful Sleep", text = "Prioritize sleep hygiene.", keyPoints = listOf("Dark room", "Routine")),
                CarouselSlide(slideNumber = 3, heading = "Hydration", text = "Drink adequate fluids throughout the day.", keyPoints = listOf("8 glasses")),
                CarouselSlide(slideNumber = 4, heading = "Mental Wellbeing", text = "Practice mindfulness and stress management.", keyPoints = listOf("Breathing", "Breaks")),
                CarouselSlide(slideNumber = 5, heading = "Active Movement", text = "Take daily walks.", keyPoints = listOf("30 mins"))
            )
        )

        val result = AIDeterministicValidator.validateHealthCarouselProposal(response, 1, inventory)
        assertTrue(result is ValidationResult.Valid)
    }

    @Test
    fun testValidateCarousel_Pass_5Slides_ProductsOnlyOnFinalSlide_AtMostTwoProducts() {
        val inventory = listOf(
            createItem(1, "Vitamin C 1000mg", "Vitamins", 10, "1"),
            createItem(2, "Zinc 50mg", "Minerals", 10, "1")
        )
        val response = CarouselResponse(
            topicTitle = "Immune Support",
            caption = "Stay strong during season changes #Immunity",
            slides = listOf(
                CarouselSlide(slideNumber = 1, heading = "Immune Basics", text = "The immune system guards your body.", keyPoints = listOf("Defense")),
                CarouselSlide(slideNumber = 2, heading = "Nutritional Fuel", text = "Eat micronutrient-rich food.", keyPoints = listOf("Vegetables")),
                CarouselSlide(slideNumber = 3, heading = "Stress Reduction", text = "Chronic stress weakens immunity.", keyPoints = listOf("Relaxation")),
                CarouselSlide(slideNumber = 4, heading = "Adequate Sleep", text = "Cells repair during sleep.", keyPoints = listOf("Deep sleep")),
                CarouselSlide(slideNumber = 5, heading = "Targeted Support", text = "Consult your pharmacist about supplements.", keyPoints = listOf("Consultation"), recommendedProducts = listOf("Vitamin C 1000mg", "Zinc 50mg"))
            )
        )

        val result = AIDeterministicValidator.validateHealthCarouselProposal(response, 1, inventory)
        assertTrue(result is ValidationResult.Valid)
    }

    @Test
    fun testValidateCarousel_Pass_6EducationalSlides_NoProducts() {
        val inventory = listOf(createItem(1, "Vitamin C 1000mg", "Vitamins", 10, "1"))
        val response = CarouselResponse(
            topicTitle = "Heart Health Essentials",
            caption = "Protect your cardiovascular health #HeartHealth",
            slides = listOf(
                CarouselSlide(slideNumber = 1, heading = "Heart Basics", text = "Understand cardiovascular function.", keyPoints = listOf("Circulation")),
                CarouselSlide(slideNumber = 2, heading = "Healthy Diet", text = "Reduce excess sodium and saturated fats.", keyPoints = listOf("Whole grains")),
                CarouselSlide(slideNumber = 3, heading = "Aerobic Exercise", text = "Engage in regular cardio exercise.", keyPoints = listOf("Jogging", "Cycling")),
                CarouselSlide(slideNumber = 4, heading = "Blood Pressure", text = "Check blood pressure regularly.", keyPoints = listOf("Routine checks")),
                CarouselSlide(slideNumber = 5, heading = "Stress Relief", text = "Manage chronic stress.", keyPoints = listOf("Meditation")),
                CarouselSlide(slideNumber = 6, heading = "Medical Consultation", text = "Always consult your doctor.", keyPoints = listOf("Annual checkup"))
            )
        )

        val result = AIDeterministicValidator.validateHealthCarouselProposal(response, 1, inventory)
        assertTrue(result is ValidationResult.Valid)
    }

    @Test
    fun testValidateCarousel_Pass_6Slides_ProductsOnlyOnFinalSlide_AtMostTwoProducts() {
        val inventory = listOf(
            createItem(1, "Omega 3 Fish Oil", "Cardio", 10, "1")
        )
        val response = CarouselResponse(
            topicTitle = "Heart Health Essentials",
            caption = "Protect your cardiovascular health #HeartHealth",
            slides = listOf(
                CarouselSlide(slideNumber = 1, heading = "Heart Basics", text = "Understand cardiovascular function.", keyPoints = listOf("Circulation")),
                CarouselSlide(slideNumber = 2, heading = "Healthy Diet", text = "Reduce excess sodium and saturated fats.", keyPoints = listOf("Whole grains")),
                CarouselSlide(slideNumber = 3, heading = "Aerobic Exercise", text = "Engage in regular cardio exercise.", keyPoints = listOf("Jogging", "Cycling")),
                CarouselSlide(slideNumber = 4, heading = "Blood Pressure", text = "Check blood pressure regularly.", keyPoints = listOf("Routine checks")),
                CarouselSlide(slideNumber = 5, heading = "Stress Relief", text = "Manage chronic stress.", keyPoints = listOf("Meditation")),
                CarouselSlide(slideNumber = 6, heading = "Cardiovascular Support", text = "Ask your pharmacist about essential fatty acids.", keyPoints = listOf("Lipid balance"), recommendedProducts = listOf("Omega 3 Fish Oil"))
            )
        )

        val result = AIDeterministicValidator.validateHealthCarouselProposal(response, 1, inventory)
        assertTrue(result is ValidationResult.Valid)
    }

    @Test
    fun testValidateCarousel_Pass_FinalSlideWithExactlyTwoValidProducts() {
        val inventory = listOf(
            createItem(1, "Vitamin C 1000mg", "Vitamins", 10, "1"),
            createItem(2, "Zinc 50mg", "Minerals", 10, "1")
        )
        val response = CarouselResponse(
            topicTitle = "Seasonal Wellness",
            caption = "#SeasonalWellness",
            slides = listOf(
                CarouselSlide(slideNumber = 1, heading = "Slide 1", text = "Educational text 1", keyPoints = listOf("Point 1")),
                CarouselSlide(slideNumber = 2, heading = "Slide 2", text = "Educational text 2", keyPoints = listOf("Point 2")),
                CarouselSlide(slideNumber = 3, heading = "Slide 3", text = "Educational text 3", keyPoints = listOf("Point 3")),
                CarouselSlide(slideNumber = 4, heading = "Slide 4", text = "Educational text 4", keyPoints = listOf("Point 4")),
                CarouselSlide(slideNumber = 5, heading = "Slide 5", text = "Educational text 5", keyPoints = listOf("Point 5"), recommendedProducts = listOf("Vitamin C 1000mg", "Zinc 50mg", "")) // Blank ignored
            )
        )

        val result = AIDeterministicValidator.validateHealthCarouselProposal(response, 1, inventory)
        assertTrue(result is ValidationResult.Valid)
    }

    @Test
    fun testValidateCarousel_Fail_3Slides() {
        val inventory = listOf(createItem(1, "Vitamin C 1000mg", "Vitamins", 10, "1"))
        val response = CarouselResponse(
            topicTitle = "Too Short",
            caption = "#Short",
            slides = listOf(
                CarouselSlide(slideNumber = 1, heading = "Slide 1", text = "Educational text 1", keyPoints = listOf("Point 1")),
                CarouselSlide(slideNumber = 2, heading = "Slide 2", text = "Educational text 2", keyPoints = listOf("Point 2")),
                CarouselSlide(slideNumber = 3, heading = "Slide 3", text = "Educational text 3", keyPoints = listOf("Point 3"))
            )
        )

        val result = AIDeterministicValidator.validateHealthCarouselProposal(response, 1, inventory)
        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).reason.contains("CAROUSEL_EDUCATION_RATIO_VIOLATION"))
    }

    @Test
    fun testValidateCarousel_Fail_4Slides() {
        val inventory = listOf(createItem(1, "Vitamin C 1000mg", "Vitamins", 10, "1"))
        val response = CarouselResponse(
            topicTitle = "Four Slides",
            caption = "#Four",
            slides = listOf(
                CarouselSlide(slideNumber = 1, heading = "Slide 1", text = "Educational text 1", keyPoints = listOf("Point 1")),
                CarouselSlide(slideNumber = 2, heading = "Slide 2", text = "Educational text 2", keyPoints = listOf("Point 2")),
                CarouselSlide(slideNumber = 3, heading = "Slide 3", text = "Educational text 3", keyPoints = listOf("Point 3")),
                CarouselSlide(slideNumber = 4, heading = "Slide 4", text = "Educational text 4", keyPoints = listOf("Point 4"))
            )
        )

        val result = AIDeterministicValidator.validateHealthCarouselProposal(response, 1, inventory)
        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).reason.contains("CAROUSEL_EDUCATION_RATIO_VIOLATION"))
    }

    @Test
    fun testValidateCarousel_Fail_7Slides() {
        val inventory = listOf(createItem(1, "Vitamin C 1000mg", "Vitamins", 10, "1"))
        val response = CarouselResponse(
            topicTitle = "Seven Slides",
            caption = "#Seven",
            slides = (1..7).map {
                CarouselSlide(slideNumber = it, heading = "Slide $it", text = "Educational text $it", keyPoints = listOf("Point $it"))
            }
        )

        val result = AIDeterministicValidator.validateHealthCarouselProposal(response, 1, inventory)
        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).reason.contains("CAROUSEL_EDUCATION_RATIO_VIOLATION"))
    }

    @Test
    fun testValidateCarousel_Fail_RecommendationOnSlide1() {
        val inventory = listOf(createItem(1, "Vitamin C 1000mg", "Vitamins", 10, "1"))
        val response = CarouselResponse(
            topicTitle = "Premature Recommendation",
            caption = "#PromoFirst",
            slides = listOf(
                CarouselSlide(slideNumber = 1, heading = "Slide 1", text = "Buy this product now!", keyPoints = listOf("Promo"), recommendedProducts = listOf("Vitamin C 1000mg")),
                CarouselSlide(slideNumber = 2, heading = "Slide 2", text = "Educational text 2", keyPoints = listOf("Point 2")),
                CarouselSlide(slideNumber = 3, heading = "Slide 3", text = "Educational text 3", keyPoints = listOf("Point 3")),
                CarouselSlide(slideNumber = 4, heading = "Slide 4", text = "Educational text 4", keyPoints = listOf("Point 4")),
                CarouselSlide(slideNumber = 5, heading = "Slide 5", text = "Educational text 5", keyPoints = listOf("Point 5"))
            )
        )

        val result = AIDeterministicValidator.validateHealthCarouselProposal(response, 1, inventory)
        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).reason.contains("CAROUSEL_EDUCATION_RATIO_VIOLATION"))
    }

    @Test
    fun testValidateCarousel_Fail_RecommendationOnAnyNonFinalSlide() {
        val inventory = listOf(createItem(1, "Vitamin C 1000mg", "Vitamins", 10, "1"))
        val response = CarouselResponse(
            topicTitle = "Mid Carousel Promo",
            caption = "#MidPromo",
            slides = listOf(
                CarouselSlide(slideNumber = 1, heading = "Slide 1", text = "Educational text 1", keyPoints = listOf("Point 1")),
                CarouselSlide(slideNumber = 2, heading = "Slide 2", text = "Educational text 2", keyPoints = listOf("Point 2")),
                CarouselSlide(slideNumber = 3, heading = "Slide 3", text = "Midway product mention", keyPoints = listOf("Point 3"), recommendedProducts = listOf("Vitamin C 1000mg")),
                CarouselSlide(slideNumber = 4, heading = "Slide 4", text = "Educational text 4", keyPoints = listOf("Point 4")),
                CarouselSlide(slideNumber = 5, heading = "Slide 5", text = "Educational text 5", keyPoints = listOf("Point 5"))
            )
        )

        val result = AIDeterministicValidator.validateHealthCarouselProposal(response, 1, inventory)
        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).reason.contains("CAROUSEL_EDUCATION_RATIO_VIOLATION"))
    }

    @Test
    fun testValidateCarousel_Fail_RecommendationsOnTwoDifferentSlides() {
        val inventory = listOf(
            createItem(1, "Vitamin C 1000mg", "Vitamins", 10, "1"),
            createItem(2, "Zinc 50mg", "Minerals", 10, "1")
        )
        val response = CarouselResponse(
            topicTitle = "Dual Promo",
            caption = "#DualPromo",
            slides = listOf(
                CarouselSlide(slideNumber = 1, heading = "Slide 1", text = "Educational text 1", keyPoints = listOf("Point 1")),
                CarouselSlide(slideNumber = 2, heading = "Slide 2", text = "Educational text 2", keyPoints = listOf("Point 2")),
                CarouselSlide(slideNumber = 3, heading = "Slide 3", text = "Promo 1", keyPoints = listOf("Point 3"), recommendedProducts = listOf("Vitamin C 1000mg")),
                CarouselSlide(slideNumber = 4, heading = "Slide 4", text = "Educational text 4", keyPoints = listOf("Point 4")),
                CarouselSlide(slideNumber = 5, heading = "Slide 5", text = "Promo 2", keyPoints = listOf("Point 5"), recommendedProducts = listOf("Zinc 50mg"))
            )
        )

        val result = AIDeterministicValidator.validateHealthCarouselProposal(response, 1, inventory)
        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).reason.contains("CAROUSEL_EDUCATION_RATIO_VIOLATION"))
    }

    @Test
    fun testValidateCarousel_Fail_FinalSlideWith3Products() {
        val inventory = listOf(
            createItem(1, "Vitamin C 1000mg", "Vitamins", 10, "1"),
            createItem(2, "Zinc 50mg", "Minerals", 10, "1"),
            createItem(3, "Vitamin D3", "Vitamins", 10, "1")
        )
        val response = CarouselResponse(
            topicTitle = "Too Many Products",
            caption = "#TooMany",
            slides = listOf(
                CarouselSlide(slideNumber = 1, heading = "Slide 1", text = "Educational text 1", keyPoints = listOf("Point 1")),
                CarouselSlide(slideNumber = 2, heading = "Slide 2", text = "Educational text 2", keyPoints = listOf("Point 2")),
                CarouselSlide(slideNumber = 3, heading = "Slide 3", text = "Educational text 3", keyPoints = listOf("Point 3")),
                CarouselSlide(slideNumber = 4, heading = "Slide 4", text = "Educational text 4", keyPoints = listOf("Point 4")),
                CarouselSlide(slideNumber = 5, heading = "Slide 5", text = "Three products listed", keyPoints = listOf("Point 5"), recommendedProducts = listOf("Vitamin C 1000mg", "Zinc 50mg", "Vitamin D3"))
            )
        )

        val result = AIDeterministicValidator.validateHealthCarouselProposal(response, 1, inventory)
        assertTrue(result is ValidationResult.Invalid)
        assertTrue((result as ValidationResult.Invalid).reason.contains("CAROUSEL_EDUCATION_RATIO_VIOLATION"))
    }
}
