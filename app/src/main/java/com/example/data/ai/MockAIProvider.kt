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
    var customStructuredBriefingResponse: ClinicalBriefingProposalData? = null
) : AIProvider {

    override val providerName: String = "MockAIProvider"

    override suspend fun generateOperationalInsights(
        context: AIOperationalContext,
        apiKey: String
    ): AIProviderResult<AIResponse> {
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
        if (shouldFail) {
            return AIProviderResult.Error(
                code = failureCode,
                message = failureMessage,
                isRetryable = isRetryable
            )
        }

        val carousel = CarouselResponse(
            topicTitle = "Mock Health Education",
            caption = "#Careflux #HealthTips",
            slides = listOf(
                CarouselSlide(
                    slideNumber = 1,
                    heading = "Stay Healthy",
                    text = "Follow your medication schedule daily.",
                    keyPoints = listOf("Drink water", "Take on time"),
                    recommendedProducts = listOf("Vitamin C")
                )
            )
        )

        return AIProviderResult.Success(
            data = carousel,
            model = simulatedModel,
            promptVersion = "MOCK_CAROUSEL_V1",
            latencyMs = simulatedLatencyMs
        )
    }
}
