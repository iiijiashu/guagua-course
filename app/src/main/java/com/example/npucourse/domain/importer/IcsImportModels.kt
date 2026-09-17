package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course
import java.time.ZonedDateTime

enum class IcsParseIssueReason {
    MALFORMED_PROPERTY,
    MISSING_SUMMARY,
    MISSING_START,
    MISSING_END,
    MISSING_UID,
    INVALID_DATE_TIME,
    UNKNOWN_TIME_ZONE,
    UNSUPPORTED_ALL_DAY_EVENT,
    EVENT_OUTSIDE_SEMESTER,
    EVENT_SPANS_DATES,
    UNSUPPORTED_RECURRENCE,
    INVALID_RECURRENCE_RULE,
    ORPHAN_RECURRENCE_EXCEPTION,
    RESOURCE_LIMIT_EXCEEDED,
    UNMATCHED_SCHEDULE
}

data class IcsParseIssue(
    val eventNumber: Int,
    val summary: String?,
    val reason: IcsParseIssueReason,
    val message: String
)

data class IcsParseResult(
    val courses: List<Course>,
    val issues: List<IcsParseIssue>
)

internal data class IcsProperty(
    val name: String,
    val parameters: Map<String, String>,
    val value: String
)

internal data class ParsedIcsEvent(
    val eventNumber: Int,
    val uid: String,
    val summary: String?,
    val location: String?,
    val description: String?,
    val start: ZonedDateTime?,
    val end: ZonedDateTime?,
    val recurrenceId: ZonedDateTime?,
    val cancelled: Boolean,
    val recurrenceRule: String?,
    val recurrenceDates: List<ZonedDateTime>,
    val exceptionDates: List<ZonedDateTime>
)

internal data class IcsOccurrence(
    val eventNumber: Int,
    val summary: String?,
    val location: String?,
    val description: String?,
    val start: ZonedDateTime,
    val end: ZonedDateTime
)

internal data class CourseMergeKey(
    val semesterId: Long,
    val name: String,
    val nameEn: String?,
    val room: String,
    val teacher: String,
    val weekday: Int,
    val startSection: Int,
    val endSection: Int,
    val colorHex: Long,
    val startTime: String?,
    val endTime: String?
) {
    constructor(course: Course) : this(
        course.semesterId,
        course.name,
        course.nameEn,
        course.room,
        course.teacher,
        course.weekday,
        course.startSection,
        course.endSection,
        course.colorHex,
        course.startTime,
        course.endTime
    )
}
