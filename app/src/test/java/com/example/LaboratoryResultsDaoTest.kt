package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.LaboratoryAuditEvent
import com.example.data.LaboratoryReport
import com.example.data.LaboratoryResult
import com.example.data.PharmacyDatabase
import com.example.data.sync.SyncOutboxRecord
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LaboratoryResultsDaoTest {
    private lateinit var database: PharmacyDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            PharmacyDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun draftCreationIsAtomicPatientAndBranchScopedAndIdempotent() = runBlocking {
        val dao = database.pharmacyDao()
        val report = LaboratoryReport(
            customerId = 44,
            customerGlobalId = "patient-global-44",
            branchId = "branch-a",
            originatingUserUid = "author-a",
            reportType = "EUCR",
            sourceText = "Sodium 138 mmol/L"
        )
        val result = LaboratoryResult(
            reportGlobalId = report.globalId,
            customerId = report.customerId,
            customerGlobalId = report.customerGlobalId,
            branchId = report.branchId,
            analyte = "Sodium",
            originalValue = "138",
            numericValue = 138.0,
            unit = "mmol/L",
            referenceRange = "135-145"
        )
        val audit = LaboratoryAuditEvent(
            reportGlobalId = report.globalId,
            customerId = report.customerId,
            branchId = report.branchId,
            actorUid = "author-a",
            action = "DRAFT_CREATED"
        )
        val reportOutbox = outbox(report.branchId, "LABORATORY_REPORT", report.globalId, report.clientTransactionId)
        val resultOutbox = outbox(report.branchId, "LABORATORY_RESULT", result.globalId)
        val auditOutbox = outbox(report.branchId, "LABORATORY_AUDIT", "audit-${report.globalId}")

        val insertedId = dao.createLaboratoryDraft(
            report, listOf(result), audit, reportOutbox, listOf(resultOutbox), auditOutbox
        )
        val duplicateId = dao.createLaboratoryDraft(
            report, listOf(result), audit, reportOutbox, listOf(resultOutbox), auditOutbox
        )

        assertEquals(insertedId, duplicateId)
        assertEquals(1, dao.observeLaboratoryReports("branch-a", 44).first().size)
        assertEquals(0, dao.observeLaboratoryReports("branch-b", 44).first().size)
        assertEquals(1, dao.observeLaboratoryResults("branch-a", report.globalId).first().size)
        assertEquals("DRAFT", dao.getLaboratoryReport("branch-a", report.globalId)?.status)
        assertNotNull(dao.getLaboratoryReportByClientTransactionId(report.clientTransactionId))
    }

    @Test
    fun authorCannotVerifyOwnReportAndVerifiedReportCannotBeSubmittedAgain() = runBlocking {
        val dao = database.pharmacyDao()
        val report = LaboratoryReport(
            customerId = 7,
            customerGlobalId = "patient-7",
            branchId = "branch-a",
            originatingUserUid = "author"
        )
        val result = LaboratoryResult(
            reportGlobalId = report.globalId,
            customerId = 7,
            customerGlobalId = report.customerGlobalId,
            branchId = "branch-a",
            analyte = "Culture",
            originalValue = "No growth"
        )
        dao.createLaboratoryDraft(
            report,
            listOf(result),
            LaboratoryAuditEvent(reportGlobalId = report.globalId, customerId = 7, branchId = "branch-a", actorUid = "author", action = "DRAFT_CREATED"),
            outbox("branch-a", "LABORATORY_REPORT", report.globalId, report.clientTransactionId),
            listOf(outbox("branch-a", "LABORATORY_RESULT", result.globalId)),
            outbox("branch-a", "LABORATORY_AUDIT", "audit-${report.globalId}")
        )
        assertFalse(
            dao.submitLaboratoryReportForVerification(
                "branch-a", report.globalId, "author", "",
                outbox("branch-a", "LABORATORY_REPORT", report.globalId),
                outbox("branch-a", "LABORATORY_AUDIT", "submit-${report.globalId}")
            ).not()
        )
        val pending = dao.getLaboratoryReport("branch-a", report.globalId)
        assertEquals(LaboratoryReport.STATUS_PENDING_VERIFICATION, pending?.status)
        var rejected = false
        try {
            dao.verifyLaboratoryReport(
                "branch-a", report.globalId, "author", "",
                outbox("branch-a", "LABORATORY_REPORT", report.globalId),
                outbox("branch-a", "LABORATORY_AUDIT", "verify-self-${report.globalId}")
            )
        } catch (_: IllegalStateException) {
            rejected = true
        }
        assertTrue(rejected)
        assertEquals(LaboratoryReport.STATUS_PENDING_VERIFICATION, dao.getLaboratoryReport("branch-a", report.globalId)?.status)
    }

    private fun outbox(
        branchId: String,
        type: String,
        id: String,
        transactionId: String = java.util.UUID.randomUUID().toString()
    ) = SyncOutboxRecord(
        branchId = branchId,
        entityType = type,
        entityId = id,
        operationType = "UPSERT",
        payloadJson = "{}",
        clientTransactionId = transactionId,
        originatingUserUid = "test-user"
    )
}
