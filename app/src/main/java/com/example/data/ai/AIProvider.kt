package com.example.data.ai

import com.example.data.AIResponse
import com.example.ui.CarouselResponse

/**
 * Pluggable AI Provider Interface.
 * Completely decouples business domains from specific vendor SDKs.
 */
interface AIProvider {
    val providerName: String

    suspend fun generateOperationalInsights(
        context: AIOperationalContext,
        apiKey: String
    ): AIProviderResult<AIResponse>

    suspend fun generateExpiryBriefing(
        context: AIExpiryBriefingContext,
        apiKey: String
    ): AIProviderResult<String>

    suspend fun generateCarousel(
        prompt: String,
        theme: String,
        apiKey: String
    ): AIProviderResult<CarouselResponse>
}
