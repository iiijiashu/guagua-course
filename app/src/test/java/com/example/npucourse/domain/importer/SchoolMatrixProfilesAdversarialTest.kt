package com.example.npucourse.domain.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Red-team test for the PKU matrix profile: SchoolMatrixProfiles.parsePku builds its day columns
 * via `val days = (1..6).map { col("星期" + "一二三四五六"[it - 1]) to it }` (line 59), so a
 * populated 星期日 column is never visited: the course is neither imported nor flagged with an
 * issue. This test asserts the DESIRED behaviour and is expected to FAIL (red) until fixed.
 *
 * No production code is modified by this file.
 */
class SchoolMatrixProfilesAdversarialTest {
    // Same column set as the published PKU workbook fixture, plus 星期日 after 星期六.
    private val pkuHeaders = listOf(
        "序号", "执行计划编号", "课程号", "课程名称", "班号", "课类", "本科课类", "双学位课程类别",
        "先修课要求", "学分", "周数", "任课教师", "星期一", "星期二", "星期三", "星期四", "星期五",
        "星期六", "星期日", "上课教室", "期末考核方式", "期末考试时间", "备注"
    )

    private fun pkuRow(vararg values: Pair<String, String>): List<String> {
        val map = values.toMap()
        return pkuHeaders.map { map[it] ?: "" }
    }

    private fun parse(rows: List<List<String>>) = SchoolMatrixProfiles.parse(
        rows, emptyList(), 1, 20, 13, null, 1, SpreadsheetParseOptions()
    )

    private fun workbook(vararg rows: List<String>) =
        listOf(listOf("2025年春季学期本科课表"), pkuHeaders) + rows

    @Test
    fun defectSundayOnlyCourseIsSilentlyTurnedIntoAnUnscheduledRecord() {
        val result = parse(workbook(pkuRow("课程名称" to "数理统计", "周数" to "1--16", "星期日" to "3--4")))!!
        // The PKU profile is engaged (this really is the PKU path, not an unmatched fallback).
        assertEquals("pku", result.sourceSchoolId)
        // Desired: the Sunday meeting must be imported (or at least reported), not silently reduced
        // to an unscheduled record without any weekday information and without any issue.
        assertTrue(
            "星期日课程被静默丢弃；实际 courses=${result.courses.map { "周${it.weekday} ${it.name}" }}, " +
                "records=${result.records.map { "${it.status} weekday=${it.weekday} classTime=${it.classTime}" }}, " +
                "issues=${result.issues.map { "${it.rowNumber}:${it.message}" }}",
            result.courses.any { it.name == "数理统计" && it.weekday == 7 } ||
                result.issues.any { it.message.contains("星期日") }
        )
    }

    @Test
    fun defectSundayColumnDroppedWithoutTraceWhenOtherDaysAlsoFilled() {
        val result = parse(
            workbook(
                pkuRow("课程名称" to "数理统计", "周数" to "1--16", "星期一" to "1--2", "星期日" to "3--4")
            )
        )!!
        // Desired: a weekday==7 course with sections 3-4 alongside the Monday course. Actual: the
        // Sunday cell is never read, so only the Monday course exists and no issue mentions it.
        assertTrue(
            "星期日列被丢弃；实际 courses=${result.courses.map { "周${it.weekday} ${it.startSection}-${it.endSection} ${it.name}" }}, " +
                "issues=${result.issues.map { "${it.rowNumber}:${it.message}" }}",
            result.courses.any { it.name == "数理统计" && it.weekday == 7 && it.startSection == 3 && it.endSection == 4 }
        )
    }

}
