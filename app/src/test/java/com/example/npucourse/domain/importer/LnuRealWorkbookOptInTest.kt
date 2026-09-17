package com.example.npucourse.domain.importer

import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Run with NPUCOURSE_LNU_SAMPLE_XLSX pointing to the public LNU workbook. */
class LnuRealWorkbookOptInTest {
    @Test
    fun publicThirteenWeekWorkbookImportsAllClassOneMeetingsInOnePass() {
        val sample = System.getenv("NPUCOURSE_LNU_SAMPLE_XLSX")?.let(::File)
        assumeTrue("Set NPUCOURSE_LNU_SAMPLE_XLSX to run the public LNU workbook test", sample?.isFile == true)

        val result = requireNotNull(sample).inputStream().use { input ->
            SpreadsheetTimetableParser.parse(
                input = input,
                semesterId = 91,
                totalWeeks = 16,
                maxSection = 12,
                options = SpreadsheetParseOptions(
                    semesterStartMillis = LocalDate.of(2025, 8, 25).atStartOfDay()
                        .toInstant(ZoneOffset.UTC).toEpochMilli(),
                    semesterZoneId = "UTC",
                    selectedClassName = "1"
                )
            )
        }

        val expectedPerWeek = listOf(18, 16, 20, 16, 19, 3, 10, 16, 17, 16, 17, 16, 17)
        assertEquals(201, result.courses.size)
        assertEquals(201, result.records.size)
        assertEquals(expectedPerWeek, (1..13).map { week -> result.courses.count { it.startWeek == week } })
        assertEquals((1..13).toSet(), result.records.map { it.sourceWorksheetNumber }.toSet())
        assertTrue(result.records.all { it.rawFields["源单元格"].orEmpty().isNotBlank() })
        assertTrue(result.records.all { it.rawFields["原始内容"].orEmpty().isNotBlank() })
        assertTrue(result.courses.all { course -> course.customWeeks == setOf(course.startWeek) })
        assertFalse(result.requiresWorksheetSelection)
        assertFalse(result.requiresClassSelection)
    }
}
