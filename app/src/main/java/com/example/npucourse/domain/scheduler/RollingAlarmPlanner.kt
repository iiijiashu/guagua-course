package com.example.npucourse.domain.scheduler

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.schedule.CourseOccurrenceIssueReason
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

data class PlannedCourseAlarm(
    val courseId: Long,
    val courseName: String,
    val room: String,
    val week: Int,
    val weekday: Int,
    val startSection: Int,
    val startTime: String,
    val occurrenceEpochDay: Long,
    val courseStartMillis: Long,
    val triggerAtMillis: Long
) {
    val identity: String
        get() = "$courseId:$occurrenceEpochDay:$startSection"
}

enum class AlarmPlanningIssueReason {
    COURSE_NOT_PERSISTED,
    SEMESTER_MISMATCH,
    INVALID_WEEKDAY,
    INVALID_SECTION_RANGE,
    OVERRIDE_COURSE_NOT_FOUND,
    INVALID_OVERRIDE_WEEK,
    INVALID_OVERRIDE_TARGET,
    UNKNOWN_SECTION_TIME
}

data class AlarmPlanningIssue(
    val courseId: Long,
    val reason: AlarmPlanningIssueReason
)

data class RollingAlarmPlan(
    val windowStartMillis: Long,
    val windowEndMillis: Long,
    val alarms: List<PlannedCourseAlarm>,
    val issues: List<AlarmPlanningIssue>
)

/** Pure calculation for the small set of alarms registered with Android. */
object RollingAlarmPlanner {

    const val WINDOW_HOURS = 48L
    const val DEFAULT_MAX_ACTIVE_ALARMS = 4
    const val MAX_REMINDER_MINUTES = 180

    fun plan(
        courses: List<Course>,
        semester: Semester,
        reminderMinutes: Int,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        maxActiveAlarms: Int = DEFAULT_MAX_ACTIVE_ALARMS,
        overrides: List<CourseOverride> = emptyList()
    ): RollingAlarmPlan {
        require(reminderMinutes in 0..MAX_REMINDER_MINUTES) {
            "reminderMinutes must be between 0 and $MAX_REMINDER_MINUTES"
        }
        require(semester.totalWeeks > 0) { "semester.totalWeeks must be positive" }
        require(maxActiveAlarms > 0) { "maxActiveAlarms must be positive" }

        val windowStart = Instant.ofEpochMilli(nowMillis)
        val windowEnd = windowStart.plus(Duration.ofHours(WINDOW_HOURS))
        val firstCourseDate = windowStart.atZone(zoneId).toLocalDate()
        val lastCourseDate = windowEnd
            .plus(Duration.ofMinutes(reminderMinutes.toLong()))
            .atZone(zoneId)
            .toLocalDate()
        val issues = linkedSetOf<AlarmPlanningIssue>()
        val candidates = mutableListOf<PlannedCourseAlarm>()

        var date = firstCourseDate
        while (!date.isAfter(lastCourseDate)) {
            val resolution = CourseOccurrenceResolver.forDate(
                semester = semester,
                courses = courses,
                overrides = overrides,
                date = date,
                zone = zoneId
            )
            resolution.issues.forEach { issue ->
                issues += AlarmPlanningIssue(issue.courseId, issue.reason.toAlarmReason())
            }
            resolution.occurrences.forEach { occurrence ->
                    val course = occurrence.course
                    val section = ScheduleConfig.getSchedule(semester.scheduleProfile, date)
                        .firstOrNull { it.section == occurrence.startSection }
                    if (section == null) {
                        issues += AlarmPlanningIssue(
                            courseId = course.id,
                            reason = AlarmPlanningIssueReason.UNKNOWN_SECTION_TIME
                        )
                        return@forEach
                    }

                    val startTime = runCatching { LocalTime.parse(section.startTime) }.getOrNull()
                    if (startTime == null) {
                        issues += AlarmPlanningIssue(
                            courseId = course.id,
                            reason = AlarmPlanningIssueReason.UNKNOWN_SECTION_TIME
                        )
                        return@forEach
                    }

                    val courseStart = date.atTime(startTime).atZone(zoneId).toInstant()
                    val triggerAt = courseStart.minus(Duration.ofMinutes(reminderMinutes.toLong()))
                    if (triggerAt.isAfter(windowStart) && !triggerAt.isAfter(windowEnd)) {
                        candidates += PlannedCourseAlarm(
                            courseId = course.id,
                            courseName = course.name,
                            room = occurrence.room,
                            week = occurrence.week,
                            weekday = occurrence.weekday,
                            startSection = occurrence.startSection,
                            startTime = section.startTime,
                            occurrenceEpochDay = date.toEpochDay(),
                            courseStartMillis = courseStart.toEpochMilli(),
                            triggerAtMillis = triggerAt.toEpochMilli()
                        )
                    }
            }
            date = date.plusDays(1)
        }

        val alarms = candidates
            .sortedWith(compareBy(PlannedCourseAlarm::triggerAtMillis, PlannedCourseAlarm::courseId))
            .distinctBy(PlannedCourseAlarm::identity)
            .take(maxActiveAlarms)
        return RollingAlarmPlan(
            windowStartMillis = windowStart.toEpochMilli(),
            windowEndMillis = windowEnd.toEpochMilli(),
            alarms = alarms,
            issues = issues.toList()
        )
    }

    private fun CourseOccurrenceIssueReason.toAlarmReason(): AlarmPlanningIssueReason = when (this) {
        CourseOccurrenceIssueReason.COURSE_NOT_PERSISTED ->
            AlarmPlanningIssueReason.COURSE_NOT_PERSISTED
        CourseOccurrenceIssueReason.SEMESTER_MISMATCH ->
            AlarmPlanningIssueReason.SEMESTER_MISMATCH
        CourseOccurrenceIssueReason.INVALID_WEEKDAY ->
            AlarmPlanningIssueReason.INVALID_WEEKDAY
        CourseOccurrenceIssueReason.INVALID_COURSE_TARGET ->
            AlarmPlanningIssueReason.INVALID_SECTION_RANGE
        CourseOccurrenceIssueReason.OVERRIDE_COURSE_NOT_FOUND ->
            AlarmPlanningIssueReason.OVERRIDE_COURSE_NOT_FOUND
        CourseOccurrenceIssueReason.INVALID_OVERRIDE_WEEK ->
            AlarmPlanningIssueReason.INVALID_OVERRIDE_WEEK
        CourseOccurrenceIssueReason.INVALID_OVERRIDE_TARGET ->
            AlarmPlanningIssueReason.INVALID_OVERRIDE_TARGET
    }
}
