package com.example.npucourse.domain.importer

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SchoolMatrixProfilesTest {
    private val pkuHeaders = listOf("序号", "执行计划编号", "课程号", "课程名称", "班号", "课类", "本科课类", "双学位课程类别", "先修课要求", "学分", "周数", "任课教师", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "上课教室", "期末考核方式", "期末考试时间", "备注")
    private fun pkuRow(weeks: String = "1--16", tue: String = "7--8 单周", thu: String = "7--8") =
        MutableList(22) { "" }.apply {
            this[1] = "BZ2425200135460_29242"; this[2] = "00135460"; this[3] = "数理统计"
            this[4] = "1"; this[9] = "3"; this[10] = weeks; this[11] = "李秋月"
            this[13] = tue; this[15] = thu; this[18] = "二教525"
        }
    private val mbaHeader = listOf("周次", "星期", "日期", "第一节", "第二节", "第三节", "第四节", "第五节", "第六节", "第七节", "第八节", "第九节", "教室")
    private fun mbaRow(week: String = "第3周", day: String = "周六", date: String = "9.2", name: String = "能源金融") =
        MutableList(13) { "" }.apply { this[0] = week; this[1] = day; this[2] = date; this[3] = name; this[7] = name }
    private fun parse(rows: List<List<String>>, merges: List<String> = emptyList(), selectedWeeks: Set<Int>? = null,
        options: SpreadsheetParseOptions = SpreadsheetParseOptions()) = SchoolMatrixProfiles.parse(
        rows, merges, 1, 20, 13, selectedWeeks, 1, options)

    @Test fun pkuSeparatesWeekdayColumnsAndAppliesParityOnlyToItsCell() {
        val result = parse(listOf(listOf("2025年春季学期本科课表"), pkuHeaders, pkuRow()))!!
        assertEquals(2, result.courses.size)
        val tuesday = result.courses.first { it.weekday == 2 }
        val thursday = result.courses.first { it.weekday == 4 }
        assertEquals((1..16 step 2).toSet(), tuesday.customWeeks)
        assertEquals((1..16).toSet(), thursday.customWeeks)
        assertEquals("00135460", result.records.first().rawFields["课程号"])
        assertEquals("李秋月", tuesday.teacher)
        assertEquals("二教525", tuesday.room)
    }

    @Test fun pkuDoesNotBorrowMissingWeeksOrTeachersFromPreviousCourse() {
        val result = parse(listOf(listOf("2025年春季学期本科课表"), pkuHeaders,
            pkuRow(), pkuRow(weeks = "").apply { this[11] = "" }))!!
        assertTrue(result.requiresWeekSelection)
        assertEquals(2, result.courses.size)
        assertEquals(2, result.records.count { it.status == ImportedRecordStatus.INVALID })
        assertTrue(result.records.filter { it.sourceRowNumber == 4 }.all { it.teacher.isBlank() })
    }

    @Test fun pkuUsesExplicitWeekChoiceForMissingWeekRowsAndPreservesUnscheduled() {
        val result = parse(listOf(listOf("2025年春季学期本科课表"), pkuHeaders,
            pkuRow(weeks = ""), pkuRow(weeks = "", tue = "", thu = "")), selectedWeeks = setOf(2, 3, 5))!!
        assertFalse(result.requiresWeekSelection)
        assertEquals(setOf(3, 5), result.courses.first { it.weekday == 2 }.customWeeks)
        assertEquals(1, result.records.count { it.status == ImportedRecordStatus.UNSCHEDULED })
    }

    @Test fun unrelatedWeekdayMatrixDoesNotTriggerSchoolProfile() {
        assertNull(parse(listOf(listOf("普通课表"), pkuHeaders, pkuRow())))
        assertNull(parse(listOf(listOf("2025年春季学期本科课表"), listOf("课程", "星期一", "星期二"))))
    }

    @Test fun pkuSundayColumnParsesLikeOtherDays() {
        val headers = pkuHeaders.toMutableList().apply { add(indexOf("星期六") + 1, "星期日") }
        fun row(tuesday: String, sunday: String) = MutableList(23) { "" }.apply {
            this[1] = "BZ2425200135460_29242"; this[2] = "00135460"; this[3] = "数理统计"; this[4] = "1"
            this[9] = "3"; this[10] = "1--16"; this[11] = "李秋月"
            this[13] = tuesday; this[18] = sunday; this[19] = "二教525"
        }
        val result = parse(listOf(listOf("2025年春季学期本科课表"), headers, row("7--8 单周", "3--4")))!!
        assertEquals("pku", result.sourceSchoolId)
        assertEquals(2, result.courses.size)
        val sunday = result.courses.first { it.weekday == 7 }
        assertEquals(3, sunday.startSection)
        assertEquals(4, sunday.endSection)
        assertEquals((1..16).toSet(), sunday.customWeeks)
        assertEquals("二教525", sunday.room)
        assertEquals((1..16 step 2).toSet(), result.courses.first { it.weekday == 2 }.customWeeks)
    }

    @Test fun mbaRecoversNumericDisplayDateFromSourceYearAndWeekdayAndUsesMergeSpan() {
        val rows = listOf(listOf("2025-2026第一学期MBA2024级集中班课表"), mbaHeader, mbaRow(date = "9.1999999999999993"),
            listOf("《能源金融》16课时 1学分 冯静"))
        val result = parse(rows, listOf("D3:G3", "H3:K3"))!!
        assertEquals(2, result.courses.size)
        assertEquals(setOf(1 to 4, 5 to 8), result.courses.map { it.startSection to it.endSection }.toSet())
        assertTrue(result.records.all { it.parsedDate == "2025-09-20" })
        assertTrue(result.records.all { it.dateText == "9.1999999999999993" })
        assertEquals("冯静", result.courses.first().teacher)
        assertEquals(setOf(3), result.courses.first().customWeeks)
    }

    @Test fun mbaPreservesVerticalWeekMergeAndDoesNotImportRestAsCourse() {
        val rows = listOf(listOf("2025-2026第一学期MBA2024级集中班课表"), mbaHeader,
            mbaRow(week = "第2周", day = "周四", date = "9.11"),
            mbaRow(week = "", day = "周五", date = "9.12", name = "休息"),
            mbaRow(week = "", day = "周六", date = "9.13"))
        val result = parse(rows, listOf("A3:A5", "D3:G3", "H3:K3", "D5:G5", "H5:K5"))!!
        assertEquals(4, result.courses.size)
        assertTrue(result.courses.all { it.customWeeks == setOf(2) })
        assertTrue(result.records.none { it.courseName == "休息" })
    }

    @Test fun mbaRetainsInvalidDateOrDifferentSemesterWithoutInventingSchedule() {
        val rows = listOf(listOf("2025-2026第一学期MBA2024级集中班课表"), mbaHeader,
            mbaRow(day = "周日", date = "9.2")) // Neither 2 nor 20 September 2025 is Sunday.
        val invalid = parse(rows, listOf("D3:G3", "H3:K3"))!!
        assertTrue(invalid.courses.isEmpty())
        assertEquals(2, invalid.records.size)
        val wrongSemester = parse(rows.dropLast(1) + listOf(mbaRow()), listOf("D3:G3", "H3:K3"), options =
            SpreadsheetParseOptions(semesterStartMillis = LocalDate.of(2026, 9, 1).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli(), semesterZoneId = "Asia/Shanghai"))!!
        assertTrue(wrongSemester.courses.isEmpty())
        assertTrue(wrongSemester.issues.any { it.message.contains("开学日期") })
    }
}
