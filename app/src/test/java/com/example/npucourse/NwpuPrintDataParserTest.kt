package com.example.npucourse

import com.example.npucourse.domain.importer.NwpuPrintDataParser
import com.example.npucourse.domain.model.ScheduleProfile
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class NwpuPrintDataParserTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val semesterStartMillis = LocalDate.of(2026, 8, 31)
        .atStartOfDay(zone)
        .toInstant()
        .toEpochMilli()

    @Test
    fun `official envelope ignores bell periods and preserves string room names`() {
        val payload = """
            {"studentTableVm":{
              "activities":[{"courseName":"示例课程","weekday":1,"startUnit":1,"endUnit":2,"weekIndexes":[1,2,3],"room":"教学楼 A101","teachers":["示例老师"]}],
              "timeTableLayout":{"courseUnitList":[{"name":"第一节","startTime":"08:30","endTime":"09:15"},{"name":"第二节","startTime":"09:25","endTime":"10:10"}]}
            }}
        """.trimIndent()
        val result = NwpuPrintDataParser.parse(payload, 7, semesterStartMillis, 20, ScheduleProfile.CHANG_AN_OFFICIAL_13, zone)
        assertTrue("Bell periods must not become incomplete courses", result.issues.isEmpty())
        assertEquals("教学楼 A101", result.courses.single().room)
        assertEquals("示例老师", result.courses.single().teacher)
    }

    @Test
    fun `missing official activities is rejected instead of parsing unrelated metadata`() {
        val payload = """{"studentTableVm":{"other":[{"courseName":"不是排课","weekday":1,"startUnit":1,"endUnit":2,"weekIndexes":[1]}]}}"""
        assertThrows(com.example.npucourse.domain.importer.NwpuExtractException::class.java) {
            NwpuPrintDataParser.parse(payload, 7, semesterStartMillis, 20, ScheduleProfile.CHANG_AN_OFFICIAL_13, zone)
        }
    }

    @Test
    fun `a malformed real activity still prevents complete replacement`() {
        val payload = """{"studentTableVm":{"activities":[
          {"courseName":"合法课程","weekday":1,"startUnit":1,"endUnit":2,"weekIndexes":[1]},
          {"courseName":"不完整课程","startUnit":1,"endUnit":2,"weekIndexes":[1]}
        ]}}"""
        val result = NwpuPrintDataParser.parse(payload, 7, semesterStartMillis, 20, ScheduleProfile.CHANG_AN_OFFICIAL_13, zone)
        assertEquals(1, result.courses.size)
        assertEquals(1, result.issues.size)
        assertEquals("不完整课程", result.issues.single().courseName)
    }

    @Test
    fun `explicit sections outside the active schedule are skipped visibly`() {
        val payload = """
            [
              {"courseName":"合法课程","weekday":1,"startSection":13,"endSection":13,"startWeek":1,"endWeek":1},
              {"courseName":"越界课程","weekday":1,"startSection":14,"endSection":14,"startWeek":1,"endWeek":1}
            ]
        """.trimIndent()

        val result = NwpuPrintDataParser.parse(
            payload = payload,
            semesterId = 7,
            semesterStartMillis = semesterStartMillis,
            semesterTotalWeeks = 20,
            scheduleProfile = ScheduleProfile.CHANG_AN_OFFICIAL_13,
            localZone = zone
        )

        assertEquals(listOf("合法课程"), result.courses.map { it.name })
        assertTrue(result.issues.any { it.courseName == "越界课程" && "节次" in it.message })
    }

    @Test
    fun `noncontiguous section arrays never invent intervening classes`() {
        val payload = """
            [
              {"courseName":"连续课程","weekday":1,"units":[1,2,3],"startWeek":1,"endWeek":1},
              {"courseName":"断裂课程","weekday":2,"units":[1,3],"startWeek":1,"endWeek":1}
            ]
        """.trimIndent()

        val result = NwpuPrintDataParser.parse(
            payload = payload,
            semesterId = 7,
            semesterStartMillis = semesterStartMillis,
            semesterTotalWeeks = 20,
            scheduleProfile = ScheduleProfile.CHANG_AN_OFFICIAL_13,
            localZone = zone
        )

        assertEquals(listOf("连续课程"), result.courses.map { it.name })
        assertEquals(1, result.courses.single().startSection)
        assertEquals(3, result.courses.single().endSection)
        assertTrue(result.issues.any { it.courseName == "断裂课程" && "节次" in it.message })
    }
}
