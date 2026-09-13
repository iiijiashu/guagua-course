package com.example.npucourse.domain.schedule

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.model.WeekMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class CourseOccurrenceResolverTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val semester = Semester(
        id = 7,
        name = "2026 秋",
        startMillis = LocalDate.of(2026, 8, 31).atStartOfDay(zone).toInstant().toEpochMilli(),
        scheduleProfile = ScheduleProfile.CHANG_AN_OFFICIAL_13,
        totalWeeks = 20
    )
    private val oddWeekCourse = Course(
        id = 11,
        semesterId = semester.id,
        name = "Flight Dynamics",
        room = "QM101",
        weekday = 1,
        startSection = 1,
        endSection = 2,
        startWeek = 1,
        endWeek = 19,
        weekMode = WeekMode.ODD
    )

    @Test
    fun `inactive base week can still appear as supplemental override`() {
        val override = CourseOverride(
            courseId = oddWeekCourse.id,
            week = 2,
            targetDay = 2,
            targetStartSection = 3,
            targetEndSection = 4,
            targetRoom = "教西B202"
        )

        val result = CourseOccurrenceResolver.forDate(
            semester = semester,
            courses = listOf(oddWeekCourse),
            overrides = listOf(override),
            date = LocalDate.of(2026, 9, 8),
            zone = zone
        ).occurrences

        with(result.single()) {
            assertEquals(2, week)
            assertEquals(3, startSection)
            assertEquals(4, endSection)
            assertEquals("教西B202", room)
        }
    }

    @Test
    fun `cancelled override removes the base occurrence`() {
        val override = CourseOverride(
            courseId = oddWeekCourse.id,
            week = 1,
            targetDay = 1,
            targetStartSection = 1,
            targetEndSection = 2,
            targetRoom = null,
            isCancelled = true
        )

        val result = CourseOccurrenceResolver.forDate(
            semester,
            listOf(oddWeekCourse),
            listOf(override),
            LocalDate.of(2026, 8, 31),
            zone
        ).occurrences

        assertTrue(result.isEmpty())
    }

    @Test
    fun `moved override disappears from original day and appears on target day`() {
        val override = CourseOverride(
            courseId = oddWeekCourse.id,
            week = 1,
            targetDay = 2,
            targetStartSection = 5,
            targetEndSection = 6,
            targetRoom = null
        )
        val overrides = listOf(override)

        val monday = CourseOccurrenceResolver.forDate(
            semester,
            listOf(oddWeekCourse),
            overrides,
            LocalDate.of(2026, 8, 31),
            zone
        ).occurrences
        val tuesday = CourseOccurrenceResolver.forDate(
            semester,
            listOf(oddWeekCourse),
            overrides,
            LocalDate.of(2026, 9, 1),
            zone
        ).occurrences

        assertTrue(monday.isEmpty())
        assertEquals(5, tuesday.single().startSection)
    }

    @Test
    fun `highest id override wins for a duplicated course week`() {
        val older = CourseOverride(
            id = 4,
            courseId = oddWeekCourse.id,
            week = 1,
            targetDay = 2,
            targetStartSection = 3,
            targetEndSection = 4,
            targetRoom = "旧教室"
        )
        val newer = older.copy(id = 9, targetStartSection = 7, targetEndSection = 8, targetRoom = "新教室")

        val result = CourseOccurrenceResolver.forDate(
            semester,
            listOf(oddWeekCourse),
            listOf(newer, older),
            LocalDate.of(2026, 9, 1),
            zone
        )

        assertEquals(7, result.occurrences.single().startSection)
        assertEquals("新教室", result.occurrences.single().room)
    }

    @Test
    fun `invalid override is reported without leaking the base meeting`() {
        val invalid = CourseOverride(
            id = 3,
            courseId = oddWeekCourse.id,
            week = 1,
            targetDay = 9,
            targetStartSection = 1,
            targetEndSection = 2,
            targetRoom = null
        )

        val result = CourseOccurrenceResolver.forDate(
            semester,
            listOf(oddWeekCourse),
            listOf(invalid),
            LocalDate.of(2026, 8, 31),
            zone
        )

        assertTrue(result.occurrences.isEmpty())
        assertEquals(CourseOccurrenceIssueReason.INVALID_OVERRIDE_TARGET, result.issues.single().reason)
    }
}
