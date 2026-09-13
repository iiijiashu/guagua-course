package com.example.npucourse.notification

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import java.time.ZonedDateTime

internal data class LiveCourseCard(
    val name: String,
    val room: String,
    val startMillis: Long,
    val endMillis: Long,
    val timeLabel: String
)

internal data class LiveCoursePlan(val card: LiveCourseCard?, val nextChangeMillis: Long)

/** One transition alarm, not a minute ticker. The system renders the countdown. */
internal object LiveCoursePlanner {
    fun plan(
        courses: List<Course>,
        semester: Semester,
        overrides: List<CourseOverride>,
        now: ZonedDateTime
    ): LiveCoursePlan {
        val date = now.toLocalDate()
        val schedule = ScheduleConfig.getSchedule(semester.scheduleProfile, date)
        val meetings = CourseOccurrenceResolver.forDate(semester, courses, overrides, date, now.zone)
            .occurrences.mapNotNull { occurrence ->
                val start = schedule.firstOrNull { it.section == occurrence.startSection } ?: return@mapNotNull null
                val end = schedule.firstOrNull { it.section == occurrence.endSection } ?: return@mapNotNull null
                LiveCourseCard(
                    occurrence.course.displayShortTitle,
                    occurrence.room,
                    date.atTime(start.startMinutes / 60, start.startMinutes % 60).atZone(now.zone).toInstant().toEpochMilli(),
                    date.atTime(end.endMinutes / 60, end.endMinutes % 60).atZone(now.zone).toInstant().toEpochMilli(),
                    "${start.startTime}–${end.endTime}"
                )
            }.sortedBy { it.startMillis }
        val timestamp = now.toInstant().toEpochMilli()
        val midnight = date.plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        val first = meetings.firstOrNull() ?: return LiveCoursePlan(null, midnight)
        val windowStart = first.startMillis - 60 * 60_000L
        val windowEnd = meetings.maxOf { it.endMillis }
        val card = if (timestamp in windowStart until windowEnd) {
            meetings.firstOrNull { timestamp >= it.startMillis && timestamp < it.endMillis }
                ?: meetings.firstOrNull { it.startMillis > timestamp }
        } else null
        val nextChange = (meetings.flatMap { listOf(it.startMillis, it.endMillis) } + windowStart + midnight)
            .filter { it > timestamp }.minOrNull() ?: midnight
        return LiveCoursePlan(card, nextChange)
    }
}

