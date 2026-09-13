package com.example.npucourse.domain.exporter

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs

object IcsTimetableExporter {

    private val outputFormat = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val utcOutputFormat = DateTimeFormatter
        .ofPattern("yyyyMMdd'T'HHmmss'Z'")
        .withZone(ZoneOffset.UTC)

    /** Emits one VEVENT per real occurrence so odd/custom weeks and seasonal schedules stay exact. */
    fun export(
        semester: Semester,
        courses: List<Course>,
        zoneId: ZoneId = ZoneId.of("Asia/Shanghai"),
        overrides: List<CourseOverride> = emptyList(),
        generatedAt: Instant = Instant.now()
    ): String {
        val output = StringBuilder()
        output.appendIcsLine("BEGIN:VCALENDAR")
        output.appendIcsLine("VERSION:2.0")
        output.appendIcsLine("PRODID:-//NPU Course Pro//CN")
        output.appendIcsLine("CALSCALE:GREGORIAN")
        output.appendIcsLine("X-WR-TIMEZONE:${zoneId.id}")
        appendVTimezone(output, zoneId)

        val semesterStartDate = Instant.ofEpochMilli(semester.startMillis)
            .atZone(zoneId)
            .toLocalDate()
        for (week in 1..semester.totalWeeks) {
            val weekStartDate = semesterStartDate.plusWeeks((week - 1).toLong())
            val resolution = CourseOccurrenceResolver.forWeek(
                semester = semester,
                courses = courses,
                overrides = overrides,
                week = week,
                scheduleDate = weekStartDate
            )
            require(resolution.issues.isEmpty()) {
                "Cannot export invalid timetable occurrence: ${resolution.issues.first()}"
            }
            resolution.occurrences.forEach { occurrence ->
                val date = weekStartDate.plusDays((occurrence.weekday - 1).toLong())
                val schedule = ScheduleConfig.getSchedule(semester.scheduleProfile, date)
                val start = requireNotNull(
                    schedule.firstOrNull { it.section == occurrence.startSection }
                ) { "Start section ${occurrence.startSection} is outside ${semester.scheduleProfile}" }
                val end = requireNotNull(
                    schedule.firstOrNull { it.section == occurrence.endSection }
                ) { "End section ${occurrence.endSection} is outside ${semester.scheduleProfile}" }
                val startDateTime = date.atTime(LocalTime.parse(start.startTime))
                val endDateTime = date.atTime(LocalTime.parse(end.endTime))

                output.appendIcsLine("BEGIN:VEVENT")
                output.appendIcsLine("UID:${semester.id}-${occurrence.course.id}-$week@npucourse")
                output.appendIcsLine("DTSTAMP:${utcOutputFormat.format(generatedAt)}")
                output.appendIcsLine("SUMMARY:${escape(occurrence.course.name)}")
                output.appendIcsLine("LOCATION:${escape(occurrence.room)}")
                output.appendIcsLine(
                    "DESCRIPTION:${escape("教师：${occurrence.course.teacher} · 节次：第${occurrence.startSection}-${occurrence.endSection}节")}"
                )
                output.appendIcsLine(
                    "DTSTART;TZID=${zoneId.id}:${startDateTime.format(outputFormat)}"
                )
                output.appendIcsLine(
                    "DTEND;TZID=${zoneId.id}:${endDateTime.format(outputFormat)}"
                )
                output.appendIcsLine("END:VEVENT")
            }
        }
        output.appendIcsLine("END:VCALENDAR")
        return output.toString()
    }

    /**
     * RFC 5545 requires every referenced TZID to be defined by a VTIMEZONE in the same
     * stream; strict clients (e.g. Outlook) otherwise treat DTSTART as floating time and
     * shift the timetable. China has had no DST since 1991, so one STANDARD observance
     * with a fixed offset is exact for Asia/Shanghai.
     */
    private fun appendVTimezone(output: StringBuilder, zoneId: ZoneId) {
        val offsetSeconds = zoneId.rules.getOffset(Instant.EPOCH).totalSeconds
        val offsetText = formatGmtOffset(offsetSeconds)
        output.appendIcsLine("BEGIN:VTIMEZONE")
        output.appendIcsLine("TZID:${zoneId.id}")
        output.appendIcsLine("BEGIN:STANDARD")
        output.appendIcsLine("DTSTART:19700101T000000")
        output.appendIcsLine("TZOFFSETFROM:$offsetText")
        output.appendIcsLine("TZOFFSETTO:$offsetText")
        output.appendIcsLine("TZNAME:${zoneId.id}")
        output.appendIcsLine("END:STANDARD")
        output.appendIcsLine("END:VTIMEZONE")
    }

    private fun formatGmtOffset(totalSeconds: Int): String {
        val sign = if (totalSeconds < 0) "-" else "+"
        val absolute = abs(totalSeconds)
        val hours = absolute / 3600
        val minutes = (absolute % 3600) / 60
        return "%s%02d%02d".format(sign, hours, minutes)
    }

    private fun StringBuilder.appendIcsLine(value: String) {
        var utf8Octets = 0
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val text = String(Character.toChars(codePoint))
            val codePointOctets = text.toByteArray(StandardCharsets.UTF_8).size
            if (utf8Octets + codePointOctets > MAX_CONTENT_LINE_OCTETS) {
                append("\r\n ")
                utf8Octets = 1 // Continuation whitespace is part of the physical line.
            }
            append(text)
            utf8Octets += codePointOctets
            index += Character.charCount(codePoint)
        }
        append("\r\n")
    }

    private fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\r\n", "\\n")
        .replace("\n", "\\n")
        .replace(";", "\\;")
        .replace(",", "\\,")

    private const val MAX_CONTENT_LINE_OCTETS = 75
}
