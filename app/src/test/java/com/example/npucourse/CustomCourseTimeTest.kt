package com.example.npucourse

import com.example.npucourse.domain.model.*
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import com.example.npucourse.domain.schedule.ScopedCourseEditPlanner
import com.example.npucourse.domain.schedule.CourseEditScope
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import com.example.npucourse.domain.exporter.IcsTimetableExporter
import com.example.npucourse.domain.importer.IcsTimetableParser

class CustomCourseTimeTest {
    private val day = LocalDate.of(2026, 9, 14)
    private val semester = Semester(id = 1, name = "Autumn", startMillis = 0,
        scheduleProfile = ScheduleProfile.CUSTOM,
        customSchedule = listOf(SectionTime(1, "07:40", "08:25"), SectionTime(2, "08:35", "09:20")))
    private val course = Course(id = 1, semesterId = 1, name = "Math", weekday = 1,
        startSection = 1, endSection = 2)

    @Test fun customClockAndIndependentTimesSurviveCalendarRoundTrip() {
        val zone = ZoneId.of("Asia/Shanghai")
        val term = semester.copy(startMillis = day.atStartOfDay(zone).toInstant().toEpochMilli(), totalWeeks = 2)
        val source = listOf(course.copy(endWeek = 2), course.copy(id = 2, name = "Lab", endWeek = 2,
            startTime = "09:10", endTime = "10:30"))
        val parsed = IcsTimetableParser.parse(IcsTimetableExporter.export(term, source, zone),
            term.id, term.startMillis, term.totalWeeks, term.scheduleProfile, zone, term.customSchedule)
        assertTrue(parsed.issues.toString(), parsed.issues.isEmpty())
        val persisted = parsed.courses.mapIndexed { index, imported -> imported.copy(id = index + 1L) }
        val resolution = CourseOccurrenceResolver.forWeek(term, persisted, emptyList(), 1, day)
        assertTrue(resolution.issues.toString(), resolution.issues.isEmpty())
        val occurrence = resolution.occurrences
        assertEquals(setOf("07:40" to "09:20", "09:10" to "10:30"),
            occurrence.map { it.timeRange(term, day)!!.let { time -> time.startTime to time.endTime } }.toSet())
        assertEquals(1, parsed.courses.first { it.name == "Math" }.startSection)
        assertEquals(2, parsed.courses.first { it.name == "Math" }.endSection)
    }

    @Test fun differentClocksInSameSectionsDoNotMergeAcrossWeeks() {
        val zone = ZoneId.of("Asia/Shanghai")
        val term = semester.copy(startMillis = day.atStartOfDay(zone).toInstant().toEpochMilli(), totalWeeks = 2)
        val source = listOf(course.copy(startWeek = 1, endWeek = 1, startTime = "07:41", endTime = "09:19"),
            course.copy(startWeek = 2, endWeek = 2, startTime = "07:42", endTime = "09:18"))
        val parsed = IcsTimetableParser.parse(IcsTimetableExporter.export(term, source, zone),
            term.id, term.startMillis, term.totalWeeks, term.scheduleProfile, zone, term.customSchedule)
        assertTrue(parsed.issues.toString(), parsed.issues.isEmpty())
        assertEquals(2, parsed.courses.size)
        assertEquals(setOf("07:41", "07:42"), parsed.courses.map { it.startTime }.toSet())
    }

    @Test fun customClockAndCourseTimesResolveAtEveryOccurrence() {
        val base = CourseOccurrenceResolver.forWeek(semester, listOf(course), emptyList(), 1, day).occurrences.single()
        assertEquals("07:40", base.timeRange(semester, day)?.startTime)
        val independent = course.copy(startTime = "09:10", endTime = "10:30")
        val occurrence = CourseOccurrenceResolver.forWeek(semester, listOf(independent), emptyList(), 1, day).occurrences.single()
        assertEquals("09:10", occurrence.timeRange(semester, day)?.startTime)
        assertEquals("10:30", occurrence.timeRange(semester, day)?.endTime)
    }

    @Test fun singleOverrideDoesNotLeakIntoAnotherWeek() {
        val change = CourseOverride(courseId = 1, week = 2, targetDay = 2,
            targetStartSection = 1, targetEndSection = 2, targetRoom = "B",
            startTime = "10:00", endTime = "11:20")
        val second = CourseOccurrenceResolver.forWeek(semester, listOf(course), listOf(change), 2, day).occurrences.single()
        val third = CourseOccurrenceResolver.forWeek(semester, listOf(course), listOf(change), 3, day).occurrences.single()
        assertEquals("10:00", second.timeRange(semester, day)?.startTime)
        assertEquals(2, second.weekday)
        assertEquals("07:40", third.timeRange(semester, day)?.startTime)
        assertEquals(1, third.weekday)
    }

    @Test fun malformedOrReversedClocksAreRejected() {
        assertNotNull(ScheduleConfig.validateCustomSchedule(listOf(SectionTime(1, "25:00", "26:00"))))
        assertNotNull(ScheduleConfig.validateCustomSchedule(listOf(SectionTime(1, "09:00", "08:00"))))
        assertNotNull(ScheduleConfig.validateCustomSchedule(listOf(SectionTime(1, "08:00", "09:00"), SectionTime(2, "08:50", "09:40"))))
        assertNull(ScheduleConfig.validateCustomSchedule(semester.customSchedule))
    }

    @Test fun laterScopeIncludesSupplementaryOccurrenceButDoesNotTouchPast() {
        val sparse = course.copy(weekMode = WeekMode.CUSTOM, customWeeks = setOf(1, 3, 5), endWeek = 6)
        val extra = CourseOverride(courseId = 1, week = 4, targetDay = 2, targetStartSection = 1,
            targetEndSection = 2, targetRoom = "B")
        val edit = sparse.copy(startTime = "10:00", endTime = "11:20")
        val plan = ScopedCourseEditPlanner.plan(sparse, edit, CourseEditScope.FROM_WEEK, 3, 6, listOf(extra))
        assertEquals(setOf(3, 4, 5), plan.replaceWeeks)
        assertEquals("10:00", plan.overrides.first().startTime)
        assertNull(plan.course.startTime)
        assertTrue(plan.course.isLocallyModified)
        assertNotNull(plan.course.sourceSnapshot)
    }

    @Test fun allScopeChangesClockAndReplacesPriorOverrides() {
        val plan = ScopedCourseEditPlanner.plan(course, course.copy(startTime = "10:00", endTime = "11:20"),
            CourseEditScope.ALL, 2, 6)
        assertEquals((1..6).toSet(), plan.replaceWeeks)
        assertEquals("10:00", plan.course.startTime)
        assertTrue(plan.overrides.isEmpty())
    }
}
