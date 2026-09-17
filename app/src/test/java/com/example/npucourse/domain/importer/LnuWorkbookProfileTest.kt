package com.example.npucourse.domain.importer

import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LnuWorkbookProfileTest {
    @Test
    fun thirteenWeeksAreAggregatedForOneWholeReplacement() {
        val result = requireNotNull(LnuWorkbookProfile.parse(workbook(), 91, 16, 12, null, options("1")))

        assertEquals(13, result.courses.size)
        assertEquals((1..13).toList(), result.courses.map { it.startWeek })
        assertEquals((1..13).toList(), result.records.map { it.sourceWorksheetNumber })
        assertEquals(1, result.courses.map { it.colorHex }.distinct().size)
        assertFalse(result.requiresWorksheetSelection)
        assertFalse(result.requiresClassSelection)
    }

    @Test
    fun workbookRequestsClassWithoutOfferingUnsafeSingleSheetChoice() {
        val result = requireNotNull(LnuWorkbookProfile.parse(workbook(), 91, 16, 12, null, options(null)))

        assertTrue(result.requiresClassSelection)
        assertFalse(result.requiresWorksheetSelection)
        assertEquals((1..13).toList(), result.availableWorksheetNumbers)
        assertTrue(result.courses.isEmpty())
    }

    @Test
    fun oneMalformedWeekFailsClosedAsRecognizedWorkbook() {
        val sheets = workbook().toMutableList()
        sheets[6] = sheets[6].copy(rows = sheets[6].rows.map { it.toMutableList() }.also { it[0][1] = "格式损坏" })
        val error = expectFormatException {
            LnuWorkbookProfile.parse(sheets, 91, 16, 12, null, options("1"))
        }

        assertTrue(error.message.orEmpty().contains("第 7 个工作表格式不一致"))
    }

    @Test
    fun duplicateWeekDateFailsClosedBeforeAnyCourseIsReturned() {
        val sheets = workbook().toMutableList()
        sheets[5] = sheet(6, LocalDate.of(2025, 9, 22))
        val error = expectFormatException {
            LnuWorkbookProfile.parse(sheets, 91, 16, 12, null, options("1"))
        }

        assertTrue(error.message.orEmpty().contains("不唯一或不是连续周"))
    }

    @Test
    fun thirteenExplicitConsecutiveWeeksWorkWithoutSemesterDate() {
        val options = SpreadsheetParseOptions(selectedClassName = "1")
        val result = requireNotNull(LnuWorkbookProfile.parse(workbook(), 91, 20, 12, (3..15).toSet(), options))

        assertEquals((3..15).toList(), result.courses.map { it.startWeek })
        assertEquals("2025-08-25", result.records.first().parsedDate)
    }

    @Test
    fun unrelatedWorkbookIsNotClaimed() {
        val sheet = LnuWorkbookSheet(1, listOf(listOf("普通课表")), emptyList())
        assertNull(LnuWorkbookProfile.parse(listOf(sheet), 91, 16, 12, null, options("1")))
    }

    private fun expectFormatException(block: () -> Unit): SpreadsheetFormatException {
        try {
            block()
        } catch (error: SpreadsheetFormatException) {
            return error
        }
        throw AssertionError("Expected SpreadsheetFormatException")
    }

    private fun options(className: String?) = SpreadsheetParseOptions(
        semesterStartMillis = LocalDate.of(2025, 8, 25).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        semesterZoneId = "UTC",
        selectedClassName = className
    )

    private fun workbook() = (1..13).map { number ->
        sheet(number, LocalDate.of(2025, 8, 25).plusWeeks((number - 1).toLong()))
    }

    private fun sheet(number: Int, monday: LocalDate): LnuWorkbookSheet {
        val rows = MutableList(24) { MutableList(99) { "" } }
        rows[0][1] = "亚澳商学院2024级2025年秋季课程表 （Timetable for 2024 Intakes)--【LU Courses】"
        val dayNames = listOf("MONDAY 一", "TUESDAY 二", "WEDNESDAY 三", "THURSDAY 四", "FRIDAY 五", "SATURDAY 六", "SUNDAY 日")
        val dateFormat = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        val classes = listOf("思创 CT1") + (1..12).map { it.toString() } + "思创 CT2"
        for (day in 0..6) {
            val firstColumn = 1 + day * 14
            rows[1][firstColumn] = "${dayNames[day]} ${monday.plusDays(day.toLong()).format(dateFormat)}"
            for (headerRow in listOf(2, 7, 12)) classes.forEachIndexed { offset, name ->
                rows[headerRow][firstColumn + offset] = name
            }
        }
        rows[3][0] = "8:30-9:15"
        rows[4][0] = "9:20-10:05"
        rows[5][0] = "10:25-11:10"
        rows[6][0] = "11:15-12:00"
        rows[7][0] = "LUNCH"
        rows[8][0] = "13:30-14:15"
        rows[9][0] = "14:20-15:05"
        rows[10][0] = "15:25-16:10"
        rows[11][0] = "16:15-17:00"
        rows[12][0] = "DINNER"
        rows[13][0] = "17:45-19:20\n(5 mins' break)"
        rows[14][0] = "19:30-21:05\n(5 mins' break)"
        rows[15][0] = "Teaching Weeks: 1-16；课表更新在亚澳商学院官网同步。"
        rows[3][2] = "每周课程\n教师甲\n博雅楼407"
        return LnuWorkbookSheet(number, rows, listOf("C4:C5"))
    }
}
