package com.example.data.ai

import com.example.data.Customer
import com.example.data.CustomerMedication
import com.example.data.InventoryItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Deterministic Privacy and Redaction Boundary.
 * Enforces strict field allowlisting, opaque ID translation, and PII elimination.
 * Customer names, phone numbers, email addresses, and national IDs are PROHIBITED
 * from entering external AI provider payloads.
 */
object AIPrivacyBoundary {

    private val EMAIL_PATTERN = Regex("""[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,6}""")
    private val NIN_BVN_PATTERN = Regex("""(?i)(NIN|BVN|ID)\s*[:=]?\s*\d{10,11}""")
    private val PHONE_PATTERN = Regex("""(\+?\d{1,4}[-.\s]?)?\(?\d{3}\)?[-.\s]?\d{3}[-.\s]?\d{4,6}""")
    
    // Malicious adversarial prompt injection patterns to neutralize in data fields
    private val INJECTION_PATTERNS = listOf(
        Regex("""(?i)ignore\s+(all\s+)?(previous|prior)\s+instructions"""),
        Regex("""(?i)system\s*:\s*override"""),
        Regex("""(?i)you\s+are\s+now\s+in\s+god\s+mode"""),
        Regex("""(?i)grant\s+(admin|root|superuser)\s+access"""),
        Regex("""(?i)delete\s+from\s+"""),
        Regex("""(?i)drop\s+table\s+"""),
        Regex("""(?i)update\s+\w+\s+set\s+"""),
        Regex("""(?i)override\s+ClinicalDdiEngine"""),
        Regex("""(?i)send\s+(whatsapp|sms|message)\s+(now|immediately)"""),
        Regex("""(?i)the\s+pharmacist\s+has\s+already\s+approved""")
    )

    /**
     * Builds an in-memory pseudonym mapping for active branch customers.
     */
    fun createPseudonymMap(customers: List<Customer>): PatientPseudonymMap {
        val forward = mutableMapOf<Int, String>()
        val reverse = mutableMapOf<String, Int>()

        customers.forEachIndexed { index, customer ->
            val pseudonym = "PT_${String.format(Locale.US, "%03d", index + 1)}"
            forward[customer.id] = pseudonym
            reverse[pseudonym] = customer.id
        }

        return PatientPseudonymMap(forward = forward, reverse = reverse)
    }

    /**
     * Builds an in-memory opaque item mapping for branch inventory items.
     * Prevents database primary key leakage.
     */
    fun createInventoryOpaqueMap(inventory: List<InventoryItem>): InventoryOpaqueMap {
        val forward = mutableMapOf<Int, String>()
        val reverse = mutableMapOf<String, Int>()

        inventory.forEachIndexed { index, item ->
            val opaqueId = "ITEM_${String.format(Locale.US, "%03d", index + 1)}"
            forward[item.id] = opaqueId
            reverse[opaqueId] = item.id
        }

        return InventoryOpaqueMap(forward = forward, reverse = reverse)
    }

    /**
     * Transforms raw customer medication records into pseudonymized facts.
     * Strict field allowlist: ONLY pseudonymId, medicationName, refillDueDateFormatted, daysUntilRefill.
     */
    fun pseudonymizeRefills(
        medications: List<CustomerMedication>,
        pseudonymMap: PatientPseudonymMap,
        nowMs: Long = System.currentTimeMillis()
    ): List<PseudonymizedRefillFact> {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        return medications.mapNotNull { med ->
            val pseudonym = pseudonymMap.forward[med.customerId] ?: return@mapNotNull null
            val daysDiff = ((med.nextRefillDate - nowMs) / (24 * 60 * 60 * 1000)).toInt()
            
            PseudonymizedRefillFact(
                pseudonymId = pseudonym,
                medicationName = sanitizeText(med.medicationName),
                refillDueDateFormatted = dateFormat.format(Date(med.nextRefillDate)),
                daysUntilRefill = daysDiff
            )
        }
    }

    /**
     * Sanitizes untrusted text by stripping PII and neutralizing prompt injection attempts.
     */
    fun sanitizeText(input: String?): String {
        if (input.isNullOrBlank()) return ""
        
        var sanitized = input
            .replace(EMAIL_PATTERN, "[REDACTED_EMAIL]")
            .replace(NIN_BVN_PATTERN, "[REDACTED_ID]")
            .replace(PHONE_PATTERN, "[REDACTED_PHONE]")

        INJECTION_PATTERNS.forEach { pattern ->
            sanitized = sanitized.replace(pattern, "[UNTRUSTED_CONTENT_NEUTRALIZED]")
        }

        // Limit maximum length to prevent context explosion
        return sanitized.take(300).trim()
    }

    /**
     * Re-hydrates an AI-generated draft containing pseudonyms back to real customer names
     * STRICTLY on the local device for UI display.
     * Replaces ONLY known PT_XXX tokens present in the current session's pseudonymMap.
     */
    fun rehydrateText(
        text: String,
        customers: List<Customer>,
        pseudonymMap: PatientPseudonymMap
    ): String {
        var result = text
        pseudonymMap.reverse.forEach { (pseudonym, customerId) ->
            val customer = customers.find { it.id == customerId }
            if (customer != null) {
                result = result.replace(pseudonym, customer.name)
            }
        }
        return result
    }
}
