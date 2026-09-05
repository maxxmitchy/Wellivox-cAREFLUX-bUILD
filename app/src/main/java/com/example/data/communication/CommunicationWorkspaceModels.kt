package com.example.data.communication

import java.util.UUID

/**
 * Authoritative statuses for the Pharmacist Communication & Messaging Workspace.
 * Each status has distinct clinical, audit, and delivery semantics.
 */
enum class CommunicationStatus(val displayName: String, val description: String) {
    DRAFT(
        displayName = "Draft",
        description = "Composed but not submitted or approved for clinical dispatch."
    ),
    AWAITING_APPROVAL(
        displayName = "Awaiting approval",
        description = "Submitted for clinical verification and pharmacist sign-off."
    ),
    APPROVED(
        displayName = "Approved",
        description = "Clinically verified and authorized by pharmacist. Ready for explicit dispatch."
    ),
    QUEUED(
        displayName = "Queued",
        description = "Durable entry recorded in local outbox/log, queued for transmission."
    ),
    SENDING(
        displayName = "Sending",
        description = "Actively communicating with trusted messaging gateway."
    ),
    SENT(
        displayName = "Sent",
        description = "Confirmed successfully dispatched by provider/gateway."
    ),
    DELIVERED(
        displayName = "Delivered",
        description = "Confirmed delivered to patient device by telecommunications carrier."
    ),
    FAILED(
        displayName = "Failed",
        description = "Dispatch attempt rejected or failed by network/provider."
    ),
    OFFLINE_PENDING(
        displayName = "Offline / Sync pending",
        description = "Device offline. Persisted durably in Outbox; never claimed as sent."
    )
}

/**
 * Stepped Lifecycle for the Communication Workspace:
 * IDENTIFY → REVIEW → COMPOSE → APPROVE → SEND → VERIFY → AUDIT
 */
enum class CommunicationLifecycleStep(val stepNumber: Int, val title: String) {
    IDENTIFY(1, "Identify"),
    REVIEW(2, "Review"),
    COMPOSE(3, "Compose"),
    APPROVE(4, "Approve"),
    SEND(5, "Send"),
    VERIFY(6, "Verify"),
    AUDIT(7, "Audit")
}

/**
 * In-memory / persisted draft & approval tracking item for the Communication Workspace.
 */
data class CommunicationDraftItem(
    val id: String = UUID.randomUUID().toString(),
    val clientTransactionId: String = "TX_COMM_${UUID.randomUUID().toString().take(12)}",
    val globalId: String = "MSG_COMM_${UUID.randomUUID().toString().take(12)}",
    val branchId: String = "",
    val originatingUserUid: String = "",
    val customerId: Int? = null,
    val customerName: String = "",
    val phoneNumber: String = "",
    val channel: String = "SMS", // "SMS" or "WhatsApp"
    val messageType: String = "Refill Due", // "Refill Due", "Daily Remind", "Ready for Pickup", "Clinical Follow-up", "Stock Shortage", "General"
    val messageContent: String = "",
    val templateContentSid: String? = null,
    val templateVariablesJson: String? = null,
    val status: CommunicationStatus = CommunicationStatus.DRAFT,
    val approvalId: String? = null,
    val approvalNotes: String? = null,
    val approvedByUid: String? = null,
    val approvedByName: String? = null,
    val approvedAt: Long? = null,
    val providerMessageId: String? = null,
    val errorMessage: String? = null,
    val isRetryable: Boolean = false,
    val costEstimate: String = "Carrier Standard Rate",
    val outboundSmsLogId: Int? = null,
    val associatedAlertId: Int? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * Standard Clinical Templates for Community Pharmacy Patient Engagement.
 * Templates utilize placeholders only and do not assert unverified clinical or operational facts.
 */
data class ClinicalTemplatePreset(
    val id: String,
    val title: String,
    val category: String,
    val channelRecommended: String,
    val templateText: String,
    val description: String
) {
    companion object {
        val PRESETS = listOf(
            ClinicalTemplatePreset(
                id = "tmpl_refill_ready",
                title = "Prescription Ready Notice",
                category = "Ready for Pickup",
                channelRecommended = "SMS",
                templateText = "Hello {NAME}, regarding your prescription for {MED} at Careflux Pharmacy ({BRANCH}): please visit our pharmacy for pickup. Please bring your valid ID or prescription slip.",
                description = "Notification prompting patient for prescription collection."
            ),
            ClinicalTemplatePreset(
                id = "tmpl_refill_due",
                title = "Maintenance Refill Reminder",
                category = "Refill Due",
                channelRecommended = "SMS",
                templateText = "Hello {NAME}, this is a reminder regarding your medication {MED} at Careflux Pharmacy ({BRANCH}). Please contact us to review your refill schedule or therapy continuity.",
                description = "Adherence touchpoint for ongoing maintenance medications."
            ),
            ClinicalTemplatePreset(
                id = "tmpl_adherence_check",
                title = "Medication Therapy Check-in",
                category = "Daily Remind",
                channelRecommended = "WhatsApp",
                templateText = "Hello {NAME}, Careflux Pharmacy ({BRANCH}) checking in regarding your medication {MED}. Please reach out to our pharmacist team if you have any questions regarding your administration or regimen.",
                description = "Follow-up touchpoint for patient pharmacotherapy support."
            ),
            ClinicalTemplatePreset(
                id = "tmpl_welfare_followup",
                title = "Care Plan Welfare Follow-Up",
                category = "Clinical Follow-up",
                channelRecommended = "WhatsApp",
                templateText = "Hello {NAME}, Careflux Pharmacy ({BRANCH}) is checking in regarding your care plan. Please feel free to reach out to our pharmacist team if you need clinical guidance or support.",
                description = "Care continuity follow-up following a clinical interaction."
            ),
            ClinicalTemplatePreset(
                id = "tmpl_stock_replenished",
                title = "Medication Stock Availability Update",
                category = "Stock Shortage",
                channelRecommended = "SMS",
                templateText = "Hello {NAME}, regarding your inquiry about {MED} at Careflux Pharmacy ({BRANCH}): please contact our pharmacist desk to check current inventory availability and options.",
                description = "Follow-up update for patients inquiring about medication supply."
            ),
            ClinicalTemplatePreset(
                id = "tmpl_general_care",
                title = "General Clinical Care Advisory",
                category = "General",
                channelRecommended = "SMS",
                templateText = "Hello {NAME}, this is a health update from Careflux Pharmacy ({BRANCH}). Please contact our pharmacist desk at your earliest convenience regarding your care regimen.",
                description = "Clinical notice prompting direct patient dialogue."
            )
        )
    }
}
