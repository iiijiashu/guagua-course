package com.example.npucourse

import com.example.npucourse.domain.exporter.IcsTimetableExporter
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.model.WeekMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class IcsTimetableExporterTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun `odd course exports only real occurrences without weekly rule`() {
        val semester = semester(LocalDate.of(2026, 8, 31), ScheduleProfile.CHANG_AN_OFFICIAL_13, 5)
        val course = course(semester.id, WeekMode.ODD, 1, 5)

        val output = IcsTimetableExporter.export(semester, listOf(course), zone)

        assertEquals(3, "BEGIN:VEVENT".toRegex().findAll(output).count())
        assertFalse(output.contains("RRULE"))
        assertTrue(output.contains("20260831T083000"))
        assertTrue(output.contains("20260914T083000"))
        assertTrue(output.contains("20260928T083000"))
    }

    @Test
    fun `custom course exports only selected weeks`() {
        val semester = semester(LocalDate.of(2026, 8, 31), ScheduleProfile.CHANG_AN_OFFICIAL_13, 6)
        val course = course(semester.id, WeekMode.CUSTOM, 1, 6, setOf(2, 5))

        val output = IcsTimetableExporter.export(semester, listOf(course), zone)

        assertEquals(2, "BEGIN:VEVENT".toRegex().findAll(output).count())
        assertTrue(output.contains("20260907T083000"))
        assertTrue(output.contains("20260928T083000"))
    }

    @Test
    fun `YouYi occurrences use each event date seasonal schedule`() {
        val semester = semester(LocalDate.of(2026, 4, 27), ScheduleProfile.YOU_YI_12, 2)
        val course = course(semester.id, WeekMode.EVERY, 1, 2).copy(startSection = 7, endSection = 7)

        val output = IcsTimetableExporter.export(semester, listOf(course), zone)

        assertTrue(output.contains("20260427T140000"))
        assertTrue(output.contains("20260504T143000"))
    }

    @Test
    fun `single instance move and cancellation change exported occurrences`() {
        val semester = semester(LocalDate.of(2026, 8, 31), ScheduleProfile.CHANG_AN_OFFICIAL_13, 2)
        val course = course(semester.id, WeekMode.EVERY, 1, 2)
        val overrides = listOf(
            CourseOverride(
                id = 1,
                courseId = course.id,
                week = 1,
                targetDay = 3,
                targetStartSection = 13,
                targetEndSection = 13,
                targetRoom = "教东A102"
            ),
            CourseOverride(
                id = 2,
                courseId = course.id,
                week = 2,
                targetDay = 1,
                targetStartSection = 1,
                targetEndSection = 1,
                targetRoom = null,
                isCancelled = true
            )
        )

        val output = IcsTimetableExporter.export(semester, listOf(course), zone, overrides)

        assertEquals(1, "BEGIN:VEVENT".toRegex().findAll(output).count())
        assertTrue(output.contains("20260902T204000"))
        assertTrue(output.contains("DTEND;TZID=Asia/Shanghai:20260902T212500"))
        assertTrue(output.contains("LOCATION:教东A102"))
        assertFalse(output.contains("20260907T083000"))
    }

    @Test
    fun `makeup override exports an occurrence in an otherwise inactive week`() {
        val semester = semester(LocalDate.of(2026, 8, 31), ScheduleProfile.CHANG_AN_OFFICIAL_13, 2)
        val oddCourse = course(semester.id, WeekMode.ODD, 1, 2)
        val makeup = CourseOverride(
            id = 3,
            courseId = oddCourse.id,
            week = 2,
            targetDay = 4,
            targetStartSection = 7,
            targetEndSection = 8,
            targetRoom = "航海楼201"
        )

        val output = IcsTimetableExporter.export(
            semester = semester,
            courses = listOf(oddCourse),
            zoneId = zone,
            overrides = listOf(makeup)
        )

        assertEquals(2, "BEGIN:VEVENT".toRegex().findAll(output).count())
        assertTrue(output.contains("20260910T140000"))
        assertTrue(output.contains("DTEND;TZID=Asia/Shanghai:20260910T154000"))
        assertTrue(output.contains("LOCATION:航海楼201"))
    }

    @Test
    fun `exports VTIMEZONE defining the referenced TZID`() {
        val semester = semester(LocalDate.of(2026, 8, 31), ScheduleProfile.CHANG_AN_OFFICIAL_13, 1)

        val output = IcsTimetableExporter.export(
            semester,
            listOf(course(semester.id, WeekMode.EVERY, 1, 1)),
            zone
        )

        assertTrue(output.contains("BEGIN:VTIMEZONE"))
        assertTrue(output.contains("TZID:Asia/Shanghai"))
        assertTrue(output.contains("TZOFFSETFROM:+0800"))
        assertTrue(output.contains("TZOFFSETTO:+0800"))
        assertTrue(output.contains("END:VTIMEZONE"))
        // The definition must precede the first event so clients can resolve the TZID.
        assertTrue(output.indexOf("BEGIN:VTIMEZONE") < output.indexOf("BEGIN:VEVENT"))
    }

    @Test
    fun `events include utc dtstamp and utf8 safe folded content lines`() {
        val semester = semester(LocalDate.of(2026, 8, 31), ScheduleProfile.CHANG_AN_OFFICIAL_13, 1)
        val longName = "Advanced Flight Dynamics 高等飞行动力学 ✈ ".repeat(8)
        val longRoom = "玛丽女王工程学院实验中心 QMUL-LAB-204 ".repeat(4)
        val longCourse = course(semester.id, WeekMode.EVERY, 1, 1).copy(
            name = longName,
            room = longRoom,
            teacher = "Dr. Chen 陈老师 ".repeat(6)
        )

        val output = IcsTimetableExporter.export(
            semester = semester,
            courses = listOf(longCourse),
            zoneId = zone,
            generatedAt = Instant.parse("2026-08-16T03:04:05Z")
        )

        assertTrue(output.contains("DTSTAMP:20260816T030405Z"))
        output.split("\r\n")
            .filter(String::isNotEmpty)
            .forEach { physicalLine ->
                assertTrue(
                    "Line exceeds 75 UTF-8 octets: $physicalLine",
                    physicalLine.toByteArray(Charsets.UTF_8).size <= 75
                )
            }
        val unfolded = output.replace("\r\n ", "")
        assertTrue(unfolded.contains("SUMMARY:$longName"))
        assertTrue(unfolded.contains("LOCATION:$longRoom"))
        assertFalse(output.contains('\uFFFD'))
    }

    private fun semester(date: LocalDate, profile: ScheduleProfile, totalWeeks: Int) = Semester(
        id = 9,
        name = "测试学期",
        startMillis = date.atStartOfDay(zone).toInstant().toEpochMilli(),
        campus = profile.campus,
        scheduleProfile = profile,
        totalWeeks = totalWeeks
    )

    private fun course(
        semesterId: Long,
        mode: WeekMode,
        startWeek: Int,
        endWeek: Int,
        customWeeks: Set<Int> = emptySet()
    ) = Course(
        id = 11,
        semesterId = semesterId,
        name = "飞行力学",
        room = "教东A101",
        teacher = "教师",
        weekday = 1,
        startSection = 1,
        endSection = 1,
        startWeek = startWeek,
        endWeek = endWeek,
        weekMode = mode,
        customWeeks = customWeeks
    )
}
