package com.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LaboratoryReportImporterTest {
    @Test
    fun parsesCsvAndMapsAllReportColumns() {
        val imported = LaboratoryReportImporter.fromDelimited(
            "Test,Result,Unit,Reference Interval,Flag\nHaemoglobin,13.4,g/dL,12.0-16.0,N\nWBC,7.2,10^9/L,4.0-11.0,"
        )

        assertEquals(2, imported.values.size)
        assertEquals(ImportedLabValue("Haemoglobin", "13.4", "g/dL", "12.0-16.0", "N"), imported.values[0])
        assertEquals(ImportedLabValue("WBC", "7.2", "10^9/L", "4.0-11.0", ""), imported.values[1])
    }

    @Test
    fun handlesQuotedCommasAndEscapedQuotes() {
        val imported = LaboratoryReportImporter.fromDelimited(
            "Test,Result,Unit,Reference Interval,Flag\n\"ALT, serum\",\"5 \"\"units\"\"\",U/L,0-40,H"
        )

        assertEquals("ALT, serum", imported.values.single().name)
        assertEquals("5 \"units\"", imported.values.single().value)
    }

    @Test
    fun supportsTabSeparatedPastedContent() {
        val imported = LaboratoryReportImporter.fromDelimited(
            "Test\tResult\tUnit\tReference Interval\tFlag\nGlucose\t5.1\tmmol/L\t3.9-6.1\t"
        )

        assertEquals("Glucose", imported.values.single().name)
        assertEquals("5.1", imported.values.single().value)
        assertEquals("mmol/L", imported.values.single().unit)
    }

    @Test
    fun returnsExtractedTextWhenNoRecognizedTableIsPresent() {
        val imported = LaboratoryReportImporter.fromDelimited("Patient note,Value\nComment,repeat test")

        assertTrue(imported.values.isEmpty())
        assertTrue(imported.text.contains("repeat test"))
    }

    @Test
    fun rejectsUnmatchedCsvQuotes() {
        val failure = runCatching {
            LaboratoryReportImporter.fromDelimited("Test,Result\n\"Glucose,5.1")
        }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertTrue(failure?.message.orEmpty().contains("quotation mark"))
    }
}
