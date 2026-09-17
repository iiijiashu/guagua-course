package com.example.npucourse.domain.importer

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SchoolListPublicWorkbooksTest {
    @Test
    fun `published SHUPL workbook imports one uniquely selected teaching class`() {
        val sample = publicSample("shupl-2025-autumn.xlsx") ?: return

        val result = sample.inputStream().use { input ->
            SpreadsheetTimetableParser.parse(
                input = input,
                semesterId = 1,
                totalWeeks = 20,
                maxSection = 12,
                selectedWeeks = (1..16).toSet(),
                options = SpreadsheetParseOptions(
                    selectedClassNames = setOf("20A003007 / 001 / 大学英语3")
                )
            )
        }

        assertFalse(result.requiresClassSelection)
        assertTrue(result.requiresCourseSelection)
        assertEquals(1_000, result.availableClasses.size)
        assertEquals(2, result.courses.size)
        assertEquals(2, result.records.size)
        assertEquals(setOf(1, 4), result.courses.map { it.weekday }.toSet())
        assertEquals(48, result.courses.sumOf { course ->
            course.customWeeks.size * (course.endSection - course.startSection + 1)
        })
        assertTrue(result.records.all { it.rawFields["课程代码"] == "20A003007" })
    }

    @Test
    fun `published JUST workbook preserves ambiguous daypart meetings without shifting them`() {
        val sample = publicSample("just-2025-autumn.xls") ?: return

        val result = sample.inputStream().use { input ->
            SpreadsheetTimetableParser.parse(
                input = input,
                semesterId = 1,
                totalWeeks = 20,
                maxSection = 12,
                options = SpreadsheetParseOptions(
                    selectedClassName = "矩阵理论1班（机械）"
                )
            )
        }

        assertTrue(result.courses.isEmpty())
        assertEquals(2, result.records.size)
        assertEquals(setOf(3, 5), result.records.mapNotNull { it.weekday }.toSet())
        assertTrue(result.records.all { it.status == ImportedRecordStatus.INVALID })
        assertTrue(result.records.all { it.parsedWeeks == (3..14).toSet() })
        assertTrue(result.issues.all { "未猜测" in it.message })
    }

    private fun publicSample(name: String): File? {
        val directory = System.getenv("NPUCOURSE_SCHOOL_SAMPLE_DIR")
            ?.takeIf(String::isNotBlank)
            ?: return null
        return File(directory, name).takeIf(File::isFile)
    }
}
