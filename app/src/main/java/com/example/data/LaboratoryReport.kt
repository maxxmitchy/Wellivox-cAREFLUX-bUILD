package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * Structured, patient-linked laboratory records. The original report remains the
 * source of truth; structured values are a transcription and must be verified.
 */
@Entity(
    tableName = "laboratory_reports",
    indices = [
        Index(value = ["globalId"], unique = true),
        Index(value = ["clientTransactionId"], unique = true),
        Index(value = ["branchId", "customerId", "reportedAt"]),
        Index(value = ["branchId", "accessionNumber"])
    ]
)
data class LaboratoryReport(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val globalId: String = UUID.randomUUID().toString(),
    val clientTransactionId: String = UUID.randomUUID().toString(),
    val customerId: Int,
    val customerGlobalId: String,
    val branchId: String,
    val originatingUserUid: String,
    val laboratoryName: String = "",
    val reportType: String = "",
    val accessionNumber: String = "",
    val specimenType: String = "",
    val collectedAt: Long? = null,
    val reportedAt: Long = System.currentTimeMillis(),
    val sourceDocumentUri: String = "",
    val sourceDocumentSha256: String = "",
    val sourceText: String = "",
    val status: String = STATUS_DRAFT,
    val verifiedByUid: String = "",
    val verifiedAt: Long? = null,
    val amendmentOfGlobalId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val version: Long = 1L
) {
    companion object {
        const val STATUS_DRAFT = "DRAFT"
        const val STATUS_PENDING_VERIFICATION = "PENDING_VERIFICATION"
        const val STATUS_VERIFIED = "VERIFIED"
        const val STATUS_AMENDED = "AMENDED"
    }
}

@Entity(
    tableName = "laboratory_results",
    indices = [
        Index(value = ["globalId"], unique = true),
        Index(value = ["reportGlobalId"]),
        Index(value = ["branchId", "customerId"])
    ]
)
data class LaboratoryResult(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val globalId: String = UUID.randomUUID().toString(),
    val reportGlobalId: String,
    val customerId: Int,
    val customerGlobalId: String,
    val branchId: String,
    val analyte: String,
    val originalValue: String,
    val numericValue: Double? = null,
    val unit: String = "",
    val referenceRange: String = "",
    val originalFlag: String = "",
    val specimen: String = "",
    val method: String = "",
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "laboratory_audit_events",
    indices = [
        Index(value = ["reportGlobalId", "occurredAt"]),
        Index(value = ["branchId", "customerId"])
    ]
)
data class LaboratoryAuditEvent(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val reportGlobalId: String,
    val customerId: Int,
    val branchId: String,
    val actorUid: String,
    val action: String,
    val reason: String = "",
    val occurredAt: Long = System.currentTimeMillis(),
    val clientTransactionId: String = UUID.randomUUID().toString()
)
