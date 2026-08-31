package com.example.data.ai

import com.example.data.AIResponse
import com.example.ui.CarouselResponse

/**
 * Pluggable AI Provider Interface for Careflux.
 * Isolates all external LLM / Generative AI implementations.
 */
interface AIProvider {
    val providerName: String

    /**
     * Generates structured operational insights and inventory restock priorities.
     */
    suspend fun generateOperationalInsights(
        context: AIOperationalContext,
        apiKey: String
    ): AIProviderResult<AIResponse>

    /**
     * Generates a near-expiry clinical & sales strategy briefing.
     */
    suspend fun generateExpiryBriefing(
        context: AIExpiryBriefingContext,
        apiKey: String
    ): AIProviderResult<String>

    /**
     * Generates a structured clinical briefing proposal.
     */
    suspend fun generateStructuredClinicalBriefing(
        context: AIExpiryBriefingContext,
        apiKey: String
    ): AIProviderResult<ClinicalBriefingProposalData> {
        // Default adapter for providers that generate prose briefing
        val result = generateExpiryBriefing(context, apiKey)
        return when (result) {
            is AIProviderResult.Success -> {
                AIProviderResult.Success(
                    data = ClinicalBriefingProposalData(
                        productName = context.name,
                        brandName = context.brand,
                        markdownPresentation = result.data,
                        evidenceReferences = result.evidenceReferences
                    ),
                    model = result.model,
                    promptVersion = result.promptVersion,
                    latencyMs = result.latencyMs,
                    evidenceReferences = result.evidenceReferences
                )
            }
            is AIProviderResult.Fallback -> {
                AIProviderResult.Fallback(
                    data = ClinicalBriefingProposalData(
                        productName = context.name,
                        brandName = context.brand,
                        markdownPresentation = result.data
                    ),
                    reason = result.reason,
                    model = result.model
                )
            }
            is AIProviderResult.Error -> {
                AIProviderResult.Error(result.code, result.message, result.isRetryable)
            }
        }
    }

    /**
     * Generates social/health education carousel content.
     */
    suspend fun generateCarousel(
        prompt: String,
        theme: String,
        apiKey: String
    ): AIProviderResult<CarouselResponse>

    /**
     * Generates Near-Expiry Pharmacist Clinical Briefing & Refill Draft Assistant payload.
     */
    suspend fun generateNearExpiryRefillBriefing(
        context: AINearExpiryBriefingContext,
        apiKey: String
    ): AIProviderResult<NearExpiryBriefingPayload>
}
