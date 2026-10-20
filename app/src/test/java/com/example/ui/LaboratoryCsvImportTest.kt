package com.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LaboratoryCsvImportTest {
    @Test fun parsesHeaderAndPreservesUnitsRangesAndFlags() {
        val rows = parseLaboratoryCsv(
            "Test,Result,Unit,Reference range,Flag\nHaemoglobin,12.4,g/dL,12-16,L"
        )
        assertEquals(1, rows.size)
        assertEquals("Haemoglobin", rows[0].name)
        assertEquals("12.4", rows[0].value)
        assertEquals("g/dL", rows[0].unit)
        assertEquals("12-16", rows[0].range)
        assertEquals("L", rows[0].flag)
    }

    @Test fun handlesQuotedCommasAndEscapedQuotes() {
        val rows = parseLaboratoryCsv(
            "Test,Result,Unit,Reference range,Flag\n\"Culture, aerobic\",\"No growth, after 48h\",,,"
        )
        assertEquals(1, rows.size)
        assertEquals("Culture, aerobic", rows[0].name)
        assertEquals("No growth, after 48h", rows[0].value)
    }

    @Test fun skipsBlankOrIncompleteRows() {
        val rows = parseLaboratoryCsv("Test,Result\n,,\nCreatinine,")
        assertTrue(rows.isEmpty())
    }

    @Test fun supportsHeaderlessPaste() {
        val rows = parseLaboratoryCsv("WBC,7.2,10^9/L,4-11,N\nPlatelets,250,10^9/L,150-400,")
        assertEquals(2, rows.size)
        assertEquals("Platelets", rows[1].name)
    }

    @Test fun preservesNewlinesInsideQuotedCells() {
        val rows = parseLaboratoryCsv("Test,Result,Unit\\nComment,\\"No growth\\n after 48h\\",,")
        assertEquals(1, rows.size)
        assertEquals("No growth\\n after 48h", rows[0].value)
    }

    @Test fun rejectsUnclosedQuotedCell() {
        assertTrue(parseLaboratoryCsv("Test,Result\\nCulture,\\"No growth").isEmpty())
    }
}\n