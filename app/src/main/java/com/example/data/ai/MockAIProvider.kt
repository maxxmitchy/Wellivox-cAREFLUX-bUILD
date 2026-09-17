package com.example.data.ai

import com.example.data.AIResponse
import com.example.data.AITask
import com.example.data.Alert
import com.example.data.Goal
import com.example.data.Opportunity
import com.example.data.WhatsAppMessage
import com.example.ui.CarouselResponse
import com.example.ui.CarouselSlide

/**
 * Deterministic Mock AI Provider for testing and CI.
 * Requires 0 API keys and never makes external network calls.
 */
class MockAIProvider(
    var simulatedModel: String = "mock-gemini-test",
    var simulatedLatencyMs: Long = 10L,
    var shouldFail: Boolean = false,
    var failureCode: String = "MOCK_FAILURE",
    var failureMessage: String = "Simulated mock provider failure",
    var isRetryable: Boolean = false,
    var customInsightsResponse: AIResponse? = null,
    var customBriefingResponse: String? = null,
    var customStructuredBriefingResponse: ClinicalBriefingProposalData? = null,
    var customNearExpiryBriefingResponse: NearExpiryBriefingPayload? = null,
    var customCarouselResponse: CarouselResponse? = null,
    var operationalInsightsCallCount: Int = 0,
    var nearExpiryBriefingCallCount: Int = 0,
    var structuredClinicalBriefingCallCount: Int = 0,
    var expiryBriefingCallCount: Int = 0,
    var carouselCallCount: Int = 0
) : AIProvider {

    fun resetCallCounts() {
        operationalInsightsCallCount = 0
        nearExpiryBriefingCallCount = 0
        structuredClinicalBriefingCallCount = 0
        expiryBriefingCallCount = 0
        carouselCallCount = 0
    }

    override val providerName: String = "MockAIProvider"

    override suspend fun generateOperationalInsights(
        context: AIOperationalContext,
        apiKey: String
    ): AIProviderResult<AIResponse> {
        operationalInsightsCallCount++
        if (shouldFail) {
            return AIProviderResult.Error(
                code = failureCode,
                message = failureMessage,
                isRetryable = isRetryable
            )
        }

        val response = customInsightsResponse ?: AIResponse(
            highPriorityTasks = listOf(
                AITask(
                    title = "Review Restocks for Branch ${context.branchId}",
                    description = "There are ${context.lowStockItems.size} items below threshold.",
                    urgency = "High"
                )
            ),
            inventoryAlerts = context.lowStockItems.map {
                AITask(
                    title = "${it.name} is running low",
                    description = "Stock level: ${it.stockQuantity}",
                    urgency = "High"
                )
            }.ifEmpty {
                listOf(AITask("Stock Levels OK", "All items have adequate inventory.", "Low"))
            },
            patientFollowUps = context.pseudonymizedRefills.take(3).map {
                AITask(
                    title = "Follow up with ${it.pseudonymId}",
                    description = "Refill due: ${it.medicationName} (${it.refillDueDateFormatted})",
                    urgency = "Medium"
                )
            },
            businessOpportunities = listOf(
                Opportunity("Promote BP Monitor", "Increase sales with health screenings.")
            ),
            riskAlerts = emptyList(),
            staffPerformanceGoals = listOf(
                Goal("Complete follow-ups", "Target: 5")
            ),
            suggestedWhatsAppMessages = context.pseudonymizedRefills.take(1).map {
                WhatsAppMessage(
                    to = it.pseudonymId,
                    message = "Hello from Careflux! Your refill for ${it.medicationName} is due."
                )
            }
        )

        return AIProviderResult.Success(
            data = response,
            model = simulatedModel,
            promptVersion = "MOCK_OPS_V1",
            latencyMs = simulatedLatencyMs,
            evidenceReferences = listOf("EVID_BRANCH_${context.branchId}")
        )
    }

    override suspend fun generateExpiryBriefing(
        context: AIExpiryBriefingContext,
        apiKey: String
    ): AIProviderResult<String> {
        expiryBriefingCallCount++
        if (shouldFail) {
            return AIProviderResult.Error(
                code = failureCode,
                message = failureMessage,
                isRetryable = isRetryable
            )
        }

        val briefing = customBriefingResponse ?: """
            # PRODUCT SNAPSHOT
            - **Brand Name**: ${context.brand.ifEmpty { "Generic" }}
            - **Generic Ingredients**: ${context.name} (${context.dosage})
            - **Pharmacological Class**: ${context.category}
            - **Main Clinical Uses**: Indicated for ${context.category} therapy.
            - **Adult Dosage**: Standard dose as indicated for ${context.name} ${context.dosage}.
            - **Pediatric Dosage**: Refer to pediatrician.
            - **Duration of Use**: 5 to 7 days standard course.
            - **Important Counselling Points**: Take after meals. Complete full course.
            - **Major Contraindications**: Known hypersensitivity.

            # QUICK PHARMACIST EDUCATION
            ${context.name} is used for ${context.category} conditions. Deplete near-expiry stock (Qty: ${context.stockQuantity}) using FEFO protocols.
        """.trimIndent()

        return AIProviderResult.Success(
            data = briefing,
            model = simulatedModel,
            promptVersion = "MOCK_EXPIRY_V1",
            latencyMs = simulatedLatencyMs,
            evidenceReferences = listOf(context.opaqueItemId)
        )
    }

    override suspend fun generateStructuredClinicalBriefing(
        context: AIExpiryBriefingContext,
        apiKey: String
    ): AIProviderResult<ClinicalBriefingProposalData> {
        structuredClinicalBriefingCallCount++
        if (shouldFail) {
            return AIProviderResult.Error(
                code = failureCode,
                message = failureMessage,
                isRetryable = isRetryable
            )
        }

        val data = customStructuredBriefingResponse ?: ClinicalBriefingProposalData(
            productName = context.name,
            brandName = context.brand,
            activeIngredients = listOf(context.name),
            drugClasses = listOf(context.category),
            mainClinicalUses = listOf("Treatment of ${context.category} conditions"),
            contraindicatedConditions = listOf("Known hypersensitivity"),
            counsellingPoints = listOf("Take after meals", "Complete full course"),
            markdownPresentation = customBriefingResponse ?: generateExpiryBriefing(context, apiKey).let {
                if (it is AIProviderResult.Success) it.data else ""
            },
            evidenceReferences = listOf(context.opaqueItemId)
        )

        return AIProviderResult.Success(
            data = data,
            model = simulatedModel,
            promptVersion = "MOCK_CLINICAL_STRUCT_V1",
            latencyMs = simulatedLatencyMs,
            evidenceReferences = listOf(context.opaqueItemId)
        )
    }

    override suspend fun generateCarousel(
        prompt: String,
        theme: String,
        apiKey: String
    ): AIProviderResult<CarouselResponse> {
        carouselCallCount++
        if (shouldFail) {
            return AIProviderResult.Error(
                code = failureCode,
                message = failureMessage,
                isRetryable = isRetryable
            )
        }

        val carousel = customCarouselResponse ?: CarouselResponse(
            topicTitle = "Mock Health Education",
            caption = "#Careflux #HealthTips",
            slides = listOf(
                CarouselSlide(slideNumber = 1, heading = "Stay Healthy", text = "Follow health practices daily.", keyPoints = listOf("Drink water", "Get rest")),
                CarouselSlide(slideNumber = 2, heading = "Balanced Diet", text = "Eat nutritious foods.", keyPoints = listOf("Fruits", "Vegetables")),
                CarouselSlide(slideNumber = 3, heading = "Active Lifestyle", text = "Engage in daily exercise.", keyPoints = listOf("Walking", "Stretching")),
                CarouselSlide(slideNumber = 4, heading = "Regular Checkups", text = "Consult healthcare professionals.", keyPoints = listOf("Annual review", "Screening")),
                CarouselSlide(slideNumber = 5, heading = "Supportive Care", text = "Consider appropriate supplements if advised.", keyPoints = listOf("Follow advice"), recommendedProducts = listOf("Vitamin C"))
            )
        )

        return AIProviderResult.Success(
            data = carousel,
            model = simulatedModel,
            promptVersion = "MOCK_CAROUSEL_V1",
            latencyMs = simulatedLatencyMs
        )
    }

    override suspend fun generateNearExpiryRefillBriefing(
        context: AINearExpiryBriefingContext,
        apiKey: String
    ): AIProviderResult<NearExpiryBriefingPayload> {
        nearExpiryBriefingCallCount++
        if (shouldFail) {
            return AIProviderResult.Error(
                code = failureCode,
                message = failureMessage,
                isRetryable = isRetryable
            )
        }

        val lossValue = context.stockQuantity * context.price
        val data = customNearExpiryBriefingResponse ?: NearExpiryBriefingPayload(
            productName = context.productName,
            brandName = context.brandName,
            batchNumber = context.batchNumber,
            daysUntilExpiry = context.daysUntilExpiry,
            expiryDateFormatted = context.expiryDateFormatted,
            stockQuantity = context.stockQuantity,
            estimatedLossValue = lossValue,
            refillCandidateCount = context.refillCandidates.size,
            refillCandidates = context.refillCandidates,
            ddiStatus = context.ddiStatus,
            contraindications = context.knownContraindications.ifEmpty { listOf("Known hypersensitivity") },
            interactionClaims = emptyList(),
            counsellingPoints = listOf(
                "Verify correct dosage (${context.dosage}) and adherence schedule.",
                "Ensure patient stores medication appropriately away from heat and moisture.",
                "Reinforce completion of the full prescribed course."
            ),
            followUpQuestions = listOf(
                "Are you experiencing any unexpected side effects or dizziness?",
                "Do you have sufficient supply until your next scheduled clinic visit?"
            ),
            evidenceReferences = listOf(
                "EVID_INV_${context.opaqueItemId}_mock",
                "EVID_BATCH_${context.batchNumber.take(8)}_mock",
                "EVID_DDI_${context.opaqueItemId}_mock"
            ) + context.refillCandidates.map { "EVID_REFILL_${it.pseudonymId}_mock" },
            evidenceGaps = emptyList(),
            patientMessageDraft = if (context.refillCandidates.isNotEmpty()) {
                "Hello from Careflux Pharmacy! This is a friendly reminder that your prescription for ${context.productName} may be due for a refill soon. Please visit or contact us to arrange your convenient refill."
            } else {
                ""
            },
            markdownPresentation = """
                # CLINICAL BRIEFING: ${context.productName} (${context.brandName.ifEmpty { "Generic" }})
                - **Batch Identity**: ${context.batchNumber} | **Expiry**: ${context.expiryDateFormatted} (${context.daysUntilExpiry} days remaining)
                - **Current Branch Stock**: ${context.stockQuantity} ${context.unitForm}s (Estimated Loss Exposure: ₦${"%,.2f".format(lossValue)})
                - **Clinical DDI Screening**: ${context.ddiStatus} (${context.knownContraindications.joinToString().ifEmpty { "None detected" }})
                - **Identified Refill Opportunities**: ${context.refillCandidates.size} active patient(s) in branch
            """.trimIndent(),
            isAiGenerated = true
        )

        return AIProviderResult.Success(
            data = data,
            model = simulatedModel,
            promptVersion = "MOCK_NEAR_EXPIRY_V1",
            latencyMs = simulatedLatencyMs,
            evidenceReferences = data.evidenceReferences
        )
    }
}
