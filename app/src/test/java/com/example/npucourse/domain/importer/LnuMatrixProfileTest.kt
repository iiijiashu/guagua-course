package com.example.npucourse.domain.importer

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LnuMatrixProfileTest {
    @Test
    fun exactProfileRequiresSourceClassSelection() {
        val result = requireNotNull(LnuMatrixProfile.parse(sampleRows(), listOf("B4:E5"), 9, 16, 12,
            null, 1, SpreadsheetParseOptions(semesterStartMillis = semesterStart(), semesterZoneId = "UTC")))

        assertTrue(result.requiresClassSelection)
        assertEquals(listOf("思创 CT1") + (1..12).map { it.toString() } + "思创 CT2", result.availableClasses)
        assertEquals(listOf("亚澳商学院"), result.availableDepartments)
        assertTrue(result.courses.isEmpty())
    }

    @Test
    fun selectedClassCapturesOwnAndHorizontallyMergedCoursesWithRawOrigins() {
        val rows = sampleRows().also {
            it[3][1] = "VBE1011 People and Organisation\nSalman Zulfiqar\n博雅楼407"
            it[5][2] = "商务英语1\n陈聪 317"
            it[8][3] = "相邻二班课程\n教师\n博文楼999"
        }
        val result = requireNotNull(LnuMatrixProfile.parse(rows, listOf("B4:E5", "C6:C7", "D9:D10"), 9, 16, 12,
            null, 1, options("1")))

        assertEquals(listOf("VBE1011 People and Organisation", "商务英语1"), result.courses.map { it.name })
        assertEquals(listOf(1, 3), result.courses.map { it.startSection })
        assertEquals(listOf(2, 4), result.courses.map { it.endSection })
        assertEquals(setOf(1), result.courses.first().customWeeks)
        assertEquals("Salman Zulfiqar", result.courses.first().teacher)
        assertEquals("博雅楼407", result.courses.first().room)
        assertEquals("博文楼317", result.courses.last().room)
        assertEquals("B4", result.records.first().rawFields["源单元格"])
        assertEquals("B4:E5", result.records.first().rawFields["合并区域"])
        assertEquals(rows[3][1], result.records.first().rawFields["原始内容"])
        assertEquals(4, result.records.first().sourceRowNumber)
        assertEquals("2025-08-25", result.records.first().parsedDate)
        assertFalse(result.courses.any { it.name.contains("相邻二班") })
    }

    @Test
    fun sourceCalendarDeterminesSelectedWorksheetWeek() {
        val rows = sampleRows("6 Oct")
        rows[3][2] = "Melusie L1 417"
        val result = requireNotNull(LnuMatrixProfile.parse(rows, listOf("C4:C5"), 9, 16, 12,
            null, 7, options("1")))

        assertEquals(7, result.courses.single().startWeek)
        assertEquals(setOf(7), result.courses.single().customWeeks)
        assertEquals(7, result.records.single().sourceWorksheetNumber)
        assertEquals("2025-10-06", result.records.single().parsedDate)
        assertEquals("未填写", result.courses.single().teacher)
        assertTrue(result.courses.single().note.contains("Melusie L1 417"))
    }

    @Test
    fun realSampleSpacingAndEmptyRepeatedHeaderBlocksRemainRecognized() {
        val rows = sampleRows("22 Sep")
        rows[1][29] = "WEDNESDAY 三 24Sep"
        for (column in 43..70) rows[7][column] = ""
        rows[3][44] = "Khanyi L3\n320"
        val result = requireNotNull(LnuMatrixProfile.parse(rows, listOf("AS4:AS5"), 9, 16, 12,
            null, 5, options("1")))

        assertEquals(5, result.courses.single().startWeek)
        assertEquals("Khanyi L3", result.courses.single().name)
    }

    @Test
    fun oneSheetNeverGuessesSeveralSelectedWeeks() {
        val rows = sampleRows().also { it[3][2] = "Melusie L1 417" }
        val result = requireNotNull(LnuMatrixProfile.parse(rows, listOf("C4:C5"), 9, 16, 12,
            setOf(1, 2), 1, SpreadsheetParseOptions(selectedClassName = "1")))

        assertTrue(result.requiresWeekSelection)
        assertTrue(result.courses.isEmpty())
        assertTrue(result.issues.single().message.contains("只选择一个周次"))
    }

    @Test
    fun eveningCourseBeyondCurrentClockIsRetainedAsInvalidRawRecord() {
        val rows = sampleRows().also { it[13][2] = "商务英语1\n马爽 则行楼231" }
        val result = requireNotNull(LnuMatrixProfile.parse(rows, listOf("C14:C15"), 9, 16, 8,
            null, 1, options("1")))

        assertTrue(result.courses.isEmpty())
        assertEquals(ImportedRecordStatus.INVALID, result.records.single().status)
        assertEquals("C14", result.records.single().rawFields["源单元格"])
        assertTrue(result.issues.single().message.contains("超过当前作息"))
    }

    @Test
    fun similarWideMatrixWithoutExactLnuMarkersIsNotClaimed() {
        val rows = sampleRows().also { it[0][1] = "其他学院2024级课程表" }
        assertNull(LnuMatrixProfile.parse(rows, listOf("B4:E5"), 9, 16, 12,
            null, 1, options("1")))
    }

    private fun options(className: String) = SpreadsheetParseOptions(
        semesterStartMillis = semesterStart(), semesterZoneId = "UTC", selectedClassName = className
    )

    private fun semesterStart() = LocalDate.of(2025, 8, 25).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun sampleRows(monday: String = "25 Aug"): MutableList<MutableList<String>> {
        val rows = MutableList(24) { MutableList(99) { "" } }
        rows[0][1] = "亚澳商学院2024级2025年秋季课程表 （Timetable for 2024 Intakes)--【LU Courses】"
        val start = when (monday) {
            "25 Aug" -> LocalDate.of(2025, 8, 25)
            "22 Sep" -> LocalDate.of(2025, 9, 22)
            "6 Oct" -> LocalDate.of(2025, 10, 6)
            else -> error("unsupported fixture date")
        }
        val days = listOf("MONDAY 一", "TUESDAY 二", "WEDNESDAY 三", "THURSDAY 四", "FRIDAY 五", "SATURDAY 六", "SUNDAY 日")
        val months = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)
        val classes = listOf("思创 CT1") + (1..12).map { it.toString() } + "思创 CT2"
        for (day in 0..6) {
            val column = 1 + day * 14
            rows[1][column] = "${days[day]} ${start.plusDays(day.toLong()).format(months)}"
            for (headerRow in listOf(2, 7, 12)) classes.forEachIndexed { offset, name -> rows[headerRow][column + offset] = name }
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
        rows[15][0] = "Teaching Weeks: 1-16；特殊变动将根据学校要求统一安排。\n课表更新将同步更新在亚澳商学院官网。"
        return rows
    }
}
