package com.example.npucourse

import com.example.npucourse.domain.importer.IcsTimetableParser
import com.example.npucourse.domain.model.ScheduleProfile
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Red-team fuzz probes for IcsTimetableParser: nested VALARM components are not component-aware.
 * "defect*" asserts the desired behaviour (red before the fix, green after); the VALARM block is
 * now skipped as a nested component (RFC 5545 3.6.6) so its SUMMARY/DESCRIPTION never become
 * event properties.
 */
class IcsAdversarialTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val semesterStartMillis = LocalDate.of(2026, 8, 31).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun parse(events: String) = IcsTimetableParser.parse(
        icsContent = "BEGIN:VCALENDAR\n$events\nEND:VCALENDAR",
        semesterId = 7,
        semesterStartMillis = semesterStartMillis,
        semesterTotalWeeks = 20,
        scheduleProfile = ScheduleProfile.CHANG_AN_OFFICIAL_13,
        localZone = zone
    )

    @Test
    fun defectValarmSummaryIsTreatedAsASecondEventSummaryAndRejectsTheCourse() {
        val event = """
            BEGIN:VEVENT
            UID:valarm-summary
            SUMMARY:操作系统
            DTSTART;TZID=Asia/Shanghai:20260831T083000
            DTEND;TZID=Asia/Shanghai:20260831T091500
            LOCATION:教东A101
            BEGIN:VALARM
            TRIGGER:-PT15M
            ACTION:DISPLAY
            SUMMARY:操作系统
            END:VALARM
            END:VEVENT
        """.trimIndent()
        val result = parse(event)
        println(
            "[actual] VALARM with SUMMARY -> courses=${result.courses.map { it.name }} " +
                "issues=${result.issues.map { "${it.reason}:${it.message}" }}"
        )
        // Desired: the alarm is a nested component (RFC 5545 3.6.6); the course must import.
        // Actual (red): courses=[] with issue "存在多个 SUMMARY 字段，无法安全确定事件语义".
        assertTrue(
            "含 VALARM 的正常 VEVENT 被整条拒绝；实际 courses=${result.courses.map { it.name }} " +
                "issues=${result.issues.map { "${it.reason}:${it.message}" }}",
            result.courses.any { it.name == "操作系统" }
        )
    }

    @Test
    fun defectValarmDescriptionIsSkippedSoEventOwnDescriptionProvidesTeacher() {
        // The alarm's DESCRIPTION appears BEFORE the event's own DESCRIPTION, and
        // firstTextValue("DESCRIPTION") picks the first flat-list occurrence.
        val event = """
            BEGIN:VEVENT
            UID:valarm-description
            SUMMARY:操作系统
            DTSTART;TZID=Asia/Shanghai:20260831T083000
            DTEND;TZID=Asia/Shanghai:20260831T091500
            BEGIN:VALARM
            TRIGGER:-PT15M
            ACTION:DISPLAY
            DESCRIPTION:闹钟提醒
            END:VALARM
            LOCATION:教东A101
            DESCRIPTION:教师：张老师
            END:VEVENT
        """.trimIndent()
        val result = parse(event)
        // Desired: 闹钟组件内的 DESCRIPTION 不进入事件属性；教师取自事件自身的 DESCRIPTION。
        assertEquals("张老师", result.courses.single().teacher)
    }

    @Test
    fun defectValarmWithDistinctSummaryDoesNotLeakIntoEventProperties() {
        val event = """
            BEGIN:VEVENT
            UID:valarm-distinct-summary
            SUMMARY:操作系统
            DTSTART;TZID=Asia/Shanghai:20260831T083000
            DTEND;TZID=Asia/Shanghai:20260831T091500
            LOCATION:教东A101
            BEGIN:VALARM
            TRIGGER:-PT15M
            ACTION:DISPLAY
            SUMMARY:上课提醒
            DESCRIPTION:别迟到
            END:VALARM
            END:VEVENT
        """.trimIndent()
        val result = parse(event)
        // Desired: VALARM 的 SUMMARY（“上课提醒”）与 DESCRIPTION 都不影响事件本身。
        assertEquals(listOf("操作系统"), result.courses.map { it.name })
        assertEquals("未填写", result.courses.single().teacher)
    }
}
