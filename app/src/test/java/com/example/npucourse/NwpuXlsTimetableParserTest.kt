package com.example.npucourse

import com.example.npucourse.domain.importer.SpreadsheetFormatException
import com.example.npucourse.domain.importer.SpreadsheetTimetableParser
import com.example.npucourse.domain.model.WeekMode
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exercises the .xls (BIFF8) path against a real NWPU JW export: a matrix sheet with weekday
 * columns, Chinese-numeral period rows, stacked multi-course cells and a name-only cell.
 */
class NwpuXlsTimetableParserTest {

    private fun parseFixture(selectedWeeks: Set<Int>? = (1..19).toSet()): com.example.npucourse.domain.importer.SpreadsheetParseResult {
        val input = System.getenv("NPUCOURSE_NWPU_CLASS_XLS")?.let { File(it).inputStream() }
            ?: javaClass.classLoader?.getResourceAsStream("nwpu_class_timetable.xls")
        assumeTrue("Set NPUCOURSE_NWPU_CLASS_XLS to an authorized local NWPU class workbook", input != null)
        return requireNotNull(input).use { SpreadsheetTimetableParser.parse(
            it,
            semesterId = 42,
            totalWeeks = 19,
            maxSection = 12,
            selectedWeeks = selectedWeeks
        ) }
    }

    @Test
    fun realNwpuExportProducesEveryMeetingWithoutIssues() {
        val result = parseFixture()

        // 27 meetings with explicit details + the name-only 大学体育（3）(板块) via row fallback.
        assertEquals(28, result.courses.size)
        assertTrue(result.issues.joinToString { it.message }, result.issues.isEmpty())
        assertFalse(result.requiresWeekSelection)
        assertFalse(result.requiresWorksheetSelection)
        assertEquals(listOf(1), result.availableWorksheetNumbers)
    }

    @Test
    fun fullFormLineParsesFieldsWeeksAndCredit() {
        val course = parseFixture().courses.first { it.name == "物联网通信技术" && it.weekday == 1 }

        assertEquals(1, course.startSection)
        assertEquals(2, course.endSection)
        assertEquals("3-209", course.room)
        assertEquals("王松", course.teacher)
        assertEquals(3.0f, course.credit, 1e-6f)
        assertEquals(WeekMode.CUSTOM, course.weekMode)
        assertEquals((1..5).toSet() + (7..13).toSet(), course.customWeeks)
        assertEquals(1, course.startWeek)
        assertEquals(13, course.endWeek)
    }

    @Test
    fun stackedCellLinesBecomeSeparateMeetingsWithOverridablePeriods() {
        val courses = parseFixture().courses

        // 离散数学 sits in a second line of the Tuesday 1-2 cell for a single week.
        val singleWeek = courses.first { it.name == "离散数学" && it.weekday == 2 && it.startSection == 1 }
        assertEquals(14, singleWeek.startWeek)
        assertEquals(14, singleWeek.endWeek)
        assertEquals(WeekMode.EVERY, singleWeek.weekMode)

        // (9-11节) overrides the row label so the Thursday evening design course spans 3 sections.
        val design = courses.first { it.name == "计算机组成原理课程设计" && it.weekday == 4 }
        assertEquals(9, design.startSection)
        assertEquals(11, design.endSection)
        assertEquals(WeekMode.EVERY, design.weekMode)
        assertEquals(10, design.startWeek)
        assertEquals(17, design.endWeek)

        val latePractice = courses.first {
            it.name == "计算机组成原理实践" && it.weekday == 4 && it.startSection == 11
        }
        assertEquals(11, latePractice.endSection)
        assertEquals(6, latePractice.startWeek)
        assertEquals(9, latePractice.endWeek)
    }

    @Test
    fun nameOnlyCellInheritsRowPeriodsAndSelectedWeeks() {
        val course = parseFixture().courses.first { it.name.startsWith("大学体育") }

        assertEquals(2, course.weekday)
        assertEquals(7, course.startSection)
        assertEquals(8, course.endSection)
        assertEquals("未填写", course.room)
        assertEquals("未填写", course.teacher)
        assertEquals(0f, course.credit, 1e-6f)
        assertEquals(WeekMode.EVERY, course.weekMode)
        assertEquals(1, course.startWeek)
        assertEquals(19, course.endWeek)
    }

    @Test
    fun missingWeekSelectionDefersNameOnlyCourses() {
        val result = parseFixture(selectedWeeks = null)

        assertEquals(27, result.courses.size)
        assertTrue(result.requiresWeekSelection)
        assertEquals(1, result.issues.size)
        assertTrue(result.issues.single().message.contains("周次"))
    }

    @Test
    fun semesterHeaderAndNoteRowsAreIgnored() {
        val names = parseFixture().courses.map { it.name }.toSet()
        assertFalse(names.any { it.contains("2026-2027") || it.startsWith("注") || it.contains("专业") })
        assertTrue("毛泽东思想和中国特色社会主义理论体系概论" in names)
    }

    @Test
    fun corruptOle2FailsWithReadableError() {
        val garbage = ByteArray(504).also {
            System.arraycopy(
                byteArrayOf(
                    0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
                    0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
                ), 0, it, 0, 8
            )
        }
        try {
            SpreadsheetTimetableParser.parse(ByteArrayInputStream(garbage), 1, 19, 12)
            throw AssertionError("expected SpreadsheetFormatException")
        } catch (expected: SpreadsheetFormatException) {
            assertTrue(expected.message!!.contains("xls") || expected.message!!.contains("Excel"))
        }
    }
}
