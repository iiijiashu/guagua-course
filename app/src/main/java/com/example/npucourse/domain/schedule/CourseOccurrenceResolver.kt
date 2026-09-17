package com.example.npucourse.domain.schedule

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.Semester
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class EffectiveCourseOccurrence(
    val course: Course,
    val week: Int,
    val weekday: Int,
    val startSection: Int,
    val endSection: Int,
    val room: String,
    val isOverride: Boolean,
    val startTime: String? = course.startTime,
    val endTime: String? = course.endTime
) {
    fun timeRange(semester: Semester, date: LocalDate) = ScheduleConfig.resolveTime(
        semester, startSection, endSection, startTime, endTime, date
    )
}

enum class CourseOccurrenceIssueReason {
    COURSE_NOT_PERSISTED,
    SEMESTER_MISMATCH,
    INVALID_WEEKDAY,
    INVALID_COURSE_TARGET,
    OVERRIDE_COURSE_NOT_FOUND,
    INVALID_OVERRIDE_WEEK,
    INVALID_OVERRIDE_TARGET
}

data class CourseOccurrenceIssue(
    val courseId: Long,
    val week: Int,
    val reason: CourseOccurrenceIssueReason
)

data class CourseOccurrenceResolution(
    val occurrences: List<EffectiveCourseOccurrence>,
    val issues: List<CourseOccurrenceIssue>
)

/** Resolves the one effective meeting for each course/week across every app surface. */
object CourseOccurrenceResolver {

    fun forDate(
        semester: Semester,
        courses: List<Course>,
        overrides: List<CourseOverride>,
        date: LocalDate,
        zone: ZoneId = ZoneId.systemDefault()
    ): CourseOccurrenceResolution {
        val week = weekFor(semester, date, zone)
            ?: return CourseOccurrenceResolution(emptyList(), emptyList())
        val resolution = forWeek(
            semester = semester,
            courses = courses,
            overrides = overrides,
            week = week,
            scheduleDate = date
        )
        return resolution.copy(
            occurrences = resolution.occurrences.filter { it.weekday == date.dayOfWeek.value }
        )
    }

    fun forWeek(
        semester: Semester,
        courses: List<Course>,
        overrides: List<CourseOverride>,
        week: Int,
        scheduleDate: LocalDate
    ): CourseOccurrenceResolution {
        require(week in 1..semester.totalWeeks) {
            "week must be within the semester"
        }

        val issues = linkedSetOf<CourseOccurrenceIssue>()
        val maxSection = ScheduleConfig.getSchedule(semester, scheduleDate)
            .maxOfOrNull { it.section }
            ?: 0
        val latestOverrides = selectLatestOverrides(overrides)
        val courseIds = courses.mapTo(hashSetOf()) { it.id }

        latestOverrides.values.forEach { override ->
            val reason = when {
                override.courseId !in courseIds ->
                    CourseOccurrenceIssueReason.OVERRIDE_COURSE_NOT_FOUND
                override.week !in 1..semester.totalWeeks ->
                    CourseOccurrenceIssueReason.INVALID_OVERRIDE_WEEK
                else -> null
            }
            if (reason != null) {
                issues += CourseOccurrenceIssue(override.courseId, override.week, reason)
            }
        }

        val occurrences = courses.mapNotNull { course ->
            val baseIssue = when {
                course.id <= 0 -> CourseOccurrenceIssueReason.COURSE_NOT_PERSISTED
                course.semesterId != semester.id -> CourseOccurrenceIssueReason.SEMESTER_MISMATCH
                course.weekday !in 1..7 -> CourseOccurrenceIssueReason.INVALID_WEEKDAY
                ScheduleConfig.validateTimeRange(course.startTime, course.endTime) != null ->
                    CourseOccurrenceIssueReason.INVALID_COURSE_TARGET
                course.startSection !in 1..maxSection ||
                    course.endSection !in course.startSection..maxSection ->
                    CourseOccurrenceIssueReason.INVALID_COURSE_TARGET
                else -> null
            }
            if (baseIssue != null) {
                issues += CourseOccurrenceIssue(course.id, week, baseIssue)
                return@mapNotNull null
            }

            val override = latestOverrides[course.id to week]
            if (override != null) {
                if (override.isCancelled) return@mapNotNull null
                val validTarget = override.targetDay in 1..7 &&
                    override.targetStartSection in 1..maxSection &&
                    override.targetEndSection in override.targetStartSection..maxSection &&
                    ScheduleConfig.validateTimeRange(override.startTime, override.endTime) == null
                if (!validTarget) {
                    issues += CourseOccurrenceIssue(
                        courseId = course.id,
                        week = week,
                        reason = CourseOccurrenceIssueReason.INVALID_OVERRIDE_TARGET
                    )
                    return@mapNotNull null
                }
                return@mapNotNull EffectiveCourseOccurrence(
                    course = course,
                    week = week,
                    weekday = override.targetDay,
                    startSection = override.targetStartSection,
                    endSection = override.targetEndSection,
                    room = override.targetRoom?.takeIf { it.isNotBlank() } ?: course.room,
                    isOverride = true,
                    startTime = override.startTime,
                    endTime = override.endTime
                )
            }

            if (!course.isActiveInWeek(week)) return@mapNotNull null
            EffectiveCourseOccurrence(
                course = course,
                week = week,
                weekday = course.weekday,
                startSection = course.startSection,
                endSection = course.endSection,
                room = course.room,
                isOverride = false
            )
        }.sortedWith(
            compareBy(
                EffectiveCourseOccurrence::weekday,
                EffectiveCourseOccurrence::startSection,
                { it.course.id }
            )
        )

        return CourseOccurrenceResolution(occurrences, issues.toList())
    }

    fun weekFor(
        semester: Semester,
        date: LocalDate,
        zone: ZoneId = ZoneId.systemDefault()
    ): Int? {
        val startDate = Instant.ofEpochMilli(semester.startMillis).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(startDate, date)
        if (days < 0) return null
        return ((days / 7).toInt() + 1).takeIf { it in 1..semester.totalWeeks }
    }

    private fun selectLatestOverrides(
        overrides: List<CourseOverride>
    ): Map<Pair<Long, Int>, CourseOverride> = buildMap {
        overrides.forEach { candidate ->
            val key = candidate.courseId to candidate.week
            val current = this[key]
            if (current == null || candidate.id >= current.id) {
                put(key, candidate)
            }
        }
    }
}
