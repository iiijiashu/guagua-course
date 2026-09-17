package com.example.npucourse.notification

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.Semester
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class LiveCoursePlannerTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 9, 7)
    private val semester = Semester(id = 1, name = "秋", startMillis = day.atStartOfDay(zone).toInstant().toEpochMilli())
    private val first = Course(id = 1, semesterId = 1, name = "数学", room = "A101", weekday = 1, startSection = 1, endSection = 2)
    private val last = first.copy(id = 2, name = "物理", room = "B202", startSection = 9, endSection = 10)
    private val schedule = ScheduleConfig.getSchedule(semester.scheduleProfile, day)
    private fun start(section: Int) = day.atStartOfDay(zone).plusMinutes(schedule.first { it.section == section }.startMinutes.toLong())
    private fun end(section: Int) = day.atStartOfDay(zone).plusMinutes(schedule.first { it.section == section }.endMinutes.toLong())

    @Test fun `local notifications and reminders work for every school with the same timetable`() {
        val now = start(1).minusMinutes(20)
        val expectedCard = LiveCoursePlanner.plan(listOf(first), semester, emptyList(), now)
        val expectedAlarms = com.example.npucourse.domain.scheduler.RollingAlarmPlanner.plan(
            listOf(first), semester, 10, now.toInstant().toEpochMilli(), zone)
        assertNotNull(expectedCard.card)
        assertTrue(expectedAlarms.alarms.isNotEmpty())
        for (school in listOf("gmu", "xust", "lnu", "custom", "unregistered")) {
            val local = semester.copy(schoolId = school)
            assertEquals(expectedCard, LiveCoursePlanner.plan(listOf(first), local, emptyList(), now))
            assertEquals(expectedAlarms, com.example.npucourse.domain.scheduler.RollingAlarmPlanner.plan(
                listOf(first), local, 10, now.toInstant().toEpochMilli(), zone))
        }
    }

    @Test fun `window starts exactly sixty minutes before first class`() {
        val before = LiveCoursePlanner.plan(listOf(first, last), semester, emptyList(), start(1).minusMinutes(60).minusNanos(1_000_000))
        assertNull(before.card)
        assertEquals(start(1).minusMinutes(60).toInstant().toEpochMilli(), before.nextChangeMillis)
        val opening = LiveCoursePlanner.plan(listOf(first, last), semester, emptyList(), start(1).minusMinutes(60))
        assertEquals("数学", opening.card?.name)
        assertEquals(start(1).toInstant().toEpochMilli(), opening.nextChangeMillis)
    }

    @Test fun `long break keeps next class visible until final class ends`() {
        val gap = LiveCoursePlanner.plan(listOf(last, first), semester, emptyList(), end(2).plusMinutes(10))
        assertEquals("物理", gap.card?.name)
        assertEquals(start(9).toInstant().toEpochMilli(), gap.nextChangeMillis)
        val ending = LiveCoursePlanner.plan(listOf(first, last), semester, emptyList(), end(10))
        assertNull(ending.card)
        assertEquals(day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), ending.nextChangeMillis)
    }

    @Test fun `course boundaries are half open and target changes at previous end`() {
        assertEquals("数学", LiveCoursePlanner.plan(listOf(first, last), semester, emptyList(), start(1)).card?.name)
        assertEquals("物理", LiveCoursePlanner.plan(listOf(first, last), semester, emptyList(), end(2)).card?.name)
    }

    @Test fun `cancel and moved occurrence use shared resolver`() {
        val cancelled = CourseOverride(courseId = 1, week = 1, targetDay = 1, targetStartSection = 1, targetEndSection = 2, targetRoom = null, isCancelled = true)
        assertNull(LiveCoursePlanner.plan(listOf(first), semester, listOf(cancelled), start(1)).card)
        val moved = cancelled.copy(isCancelled = false, targetDay = 2, targetStartSection = 3, targetEndSection = 4, targetRoom = "C303")
        assertNull(LiveCoursePlanner.plan(listOf(first), semester, listOf(moved), start(1)).card)
        val tuesday = start(3).plusDays(1)
        val result = LiveCoursePlanner.plan(listOf(first), semester, listOf(moved), tuesday)
        assertEquals("C303", result.card?.room)
        assertEquals(tuesday.toInstant().toEpochMilli(), result.card?.startMillis)
    }

    @Test fun `no class or semester outside range only schedules next day`() {
        val now = day.minusDays(1).atTime(12, 0).atZone(zone)
        val plan = LiveCoursePlanner.plan(listOf(first), semester, emptyList(), now)
        assertNull(plan.card)
        assertEquals(day.atStartOfDay(zone).toInstant().toEpochMilli(), plan.nextChangeMillis)
    }
}
