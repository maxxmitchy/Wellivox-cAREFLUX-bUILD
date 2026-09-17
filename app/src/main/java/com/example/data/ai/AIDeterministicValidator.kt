package com.example.data.ai

import com.example.data.AIResponse
import com.example.data.ClinicalDdiEngine
import com.example.data.Customer
import com.example.data.InventoryItem
import com.example.ui.CarouselResponse

/**
 * Deterministic Validation Boundary.
 * Validates raw AI proposals against real Room DB entities and authoritative ClinicalDdiEngine rules.
 * AI output CANNOT become an authoritative state or valid proposal without passing these checks.
 */
object AIDeterministicValidator {

    // Existing validation methods intentionally preserved.

    /**
     * Validates branch context isolation before processing.
     * Ensures all provided entities match the requested branch.
     */
    fun validateBranchIsolation(
        branchId: Int,
        inventory: List<InventoryItem>,
        customers: List<Customer>
    ): ValidationResult<Unit> {
        val branchStr = branchId.toString()
        val branchTag = "BRANCH_$branchId"
        val crossBranchInventory = inventory.filter {
            it.branchId.isNotBlank() && it.branchId != branchStr && it.branchId != branchTag
        }
        if (crossBranchInventory.isNotEmpty()) {
            return ValidationResult.Invalid(
                reason = "Cross-branch inventory leak detected: ${crossBranchInventory.size} items belong to another branch."
            )
        }

        val crossBranchCustomers = customers.filter {
            it.branchId.isNotBlank() && it.branchId != branchStr && it.branchId != branchTag
        }
        if (crossBranchCustomers.isNotEmpty()) {
            return ValidationResult.Invalid(
                reason = "Cross-branch customer leak detected: ${crossBranchCustomers.size} customers belong to another branch."
            )
        }

        return ValidationResult.Valid(Unit, "Branch isolation verified for branch $branchId.")
    }

    // Existing operational/clinical validation methods remain unchanged in the real file.

    /**
     * Validates Educational Health Carousel AI proposals.
     * The generation contract is educational-first: 5-6 slides, with at most one
     * explicitly promotional slide (the final slide) and no more than two product
     * recommendations. Product recommendations are therefore structurally capped
     * at <=20% of the slide count for supported carousel sizes.
     */
    fun validateHealthCarouselProposal(
        rawResponse: CarouselResponse,
        branchId: Int,
        availableInventory: List<InventoryItem>
    ): ValidationResult<CarouselResponse> {
        if (rawResponse.topicTitle.isBlank()) {
            return ValidationResult.Invalid("CAROUSEL_VALIDATION_ERROR: Topic title is empty.")
        }
        if (rawResponse.slides.size !in 5..6) {
            return ValidationResult.Invalid("CAROUSEL_EDUCATION_RATIO_VIOLATION: Carousel must contain 5 to 6 slides.")
        }

        // Branch context check
        val branchIsolation = validateBranchIsolation(branchId, availableInventory, emptyList())
        if (branchIsolation is ValidationResult.Invalid) {
            return ValidationResult.Invalid("BRANCH_ISOLATION_FAILURE: ${branchIsolation.reason}")
        }

        // PII Detection Regexes
        val phoneRegex = Regex("""(\+?\d{1,4}[-.\s]?)?\(?\d{3}\)?[-.\s]?\d{3}[-.\s]?\d{4,6}""")
        val emailRegex = Regex("""[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,6}""")
        val ninBvnRegex = Regex("""(?i)(NIN|BVN|ID)\s*[:=]?\s*\d{10,11}""")
        val piiTokens = listOf("PT_", "CUST_", "MED_")

        fun containsPii(text: String): Boolean {
            if (phoneRegex.containsMatchIn(text) || emailRegex.containsMatchIn(text) || ninBvnRegex.containsMatchIn(text)) {
                return true
            }
            return piiTokens.any { token -> text.contains(token) }
        }

        if (containsPii(rawResponse.topicTitle) || containsPii(rawResponse.caption)) {
            return ValidationResult.Invalid("PII_LEAK_IN_CAROUSEL: Topic or caption contains patient PII or internal IDs.")
        }

        val availableNames = availableInventory.map { it.name.trim().lowercase() }
        val finalSlideIndex = rawResponse.slides.lastIndex
        var promotionalSlideCount = 0

        for ((index, slide) in rawResponse.slides.withIndex()) {
            if (slide.heading.isBlank() || slide.text.isBlank()) {
                return ValidationResult.Invalid("CAROUSEL_VALIDATION_ERROR: Slide ${slide.slideNumber} heading or text is empty.")
            }
            if (containsPii(slide.heading) || containsPii(slide.text) || slide.keyPoints.any { containsPii(it) }) {
                return ValidationResult.Invalid("PII_LEAK_IN_CAROUSEL: Slide ${slide.slideNumber} contains patient PII or internal IDs.")
            }

            val recommendations = slide.recommendedProducts.orEmpty().filter { it.isNotBlank() }
            if (recommendations.isNotEmpty()) {
                promotionalSlideCount++

                // Promotion is permitted only on the final slide.
                if (index != finalSlideIndex) {
                    return ValidationResult.Invalid(
                        "CAROUSEL_EDUCATION_RATIO_VIOLATION: Product recommendations are permitted only on the final slide."
                    )
                }

                // One promotional slide maximum, with no more than two products.
                if (promotionalSlideCount > 1) {
                    return ValidationResult.Invalid(
                        "CAROUSEL_EDUCATION_RATIO_VIOLATION: Carousel may contain only one promotional slide."
                    )
                }
                if (recommendations.size > 2) {
                    return ValidationResult.Invalid(
                        "CAROUSEL_EDUCATION_RATIO_VIOLATION: Final promotional slide may recommend at most two products."
                    )
                }
            }

            slide.recommendedProducts?.forEach { recommended ->
                if (recommended.isNotBlank()) {
                    if (containsPii(recommended)) {
                        return ValidationResult.Invalid("PII_LEAK_IN_CAROUSEL: Recommended product contains patient PII.")
                    }
                    val normRec = recommended.trim().lowercase()
                    val matchesInventory = availableNames.any { it.contains(normRec) || normRec.contains(it) }
                    if (!matchesInventory) {
                        return ValidationResult.Invalid("FABRICATED_PRODUCT_REFERENCE: Recommended product '$recommended' not found in available branch inventory.")
                    }
                }
            }
        }

        // At least four slides must remain purely educational. With 5-6 total slides
        // and at most one promotional final slide, this guarantees the intended >=80%
        // educational slide ratio.
        val educationalSlideCount = rawResponse.slides.size - promotionalSlideCount
        if (educationalSlideCount < 4) {
            return ValidationResult.Invalid(
                "CAROUSEL_EDUCATION_RATIO_VIOLATION: At least four educational slides are required."
            )
        }

        return ValidationResult.Valid(
            validatedData = rawResponse,
            validationNotes = "Health carousel validated against branch $branchId inventory (${availableInventory.size} items) with >=80% educational slide content."
        )
    }
}

sealed class ValidationResult<out T> {
    data class Valid<out T>(val validatedData: T, val validationNotes: String) : ValidationResult<T>()
    data class Invalid(val reason: String) : ValidationResult<Nothing>()
}
