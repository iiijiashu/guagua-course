package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseColorPalette
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.SectionTime
import com.example.npucourse.domain.model.WeekMode
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

/** Strict, bounded RFC 5545 timetable importer with visible partial-failure reporting. */
object IcsTimetableParser {
    private const val MAX_EVENT_COUNT = 2_000
    private const val MALFORMED_PROPERTY_NAME = "__MALFORMED__"
    private val dateTimeWithSeconds = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT)
    private val dateTimeWithoutSeconds = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmm", Locale.ROOT)

    fun parse(
        icsContent: String,
        semesterId: Long,
        semesterStartMillis: Long,
        semesterTotalWeeks: Int,
        scheduleProfile: ScheduleProfile,
        localZone: ZoneId = ZoneId.systemDefault(),
        customSchedule: List<SectionTime> = emptyList()
    ): IcsParseResult {
        require(semesterTotalWeeks > 0) { "semesterTotalWeeks must be positive" }
        require(customSchedule.isEmpty() || ScheduleConfig.validateCustomSchedule(customSchedule) == null) { "自定义作息无效" }
        if (icsContent.length > IcsTextReader.MAX_CHARS) {
            return limitFailure("ICS 文件超过 2,000,000 字符的安全上限")
        }
        val rawEvents = readEvents(icsContent)
        if (rawEvents.exceededLimit) {
            return limitFailure("ICS 文件超过 $MAX_EVENT_COUNT 个事件的安全上限")
        }

        val issues = mutableListOf<IcsParseIssue>()
        if (rawEvents.malformedEnvelope) {
            issues += issue(
                eventNumber = 0,
                summary = null,
                reason = IcsParseIssueReason.MALFORMED_PROPERTY,
                message = "VEVENT 的 BEGIN/END 结构不完整，相关事件已跳过"
            )
        }
        val parsedEvents = rawEvents.events.mapIndexedNotNull { index, event ->
            parseEvent(index + 1, event, localZone, issues)
        }
        val semesterStart = java.time.Instant.ofEpochMilli(semesterStartMillis)
            .atZone(localZone)
            .toLocalDate()
        val semesterEnd = semesterStart.plusWeeks(semesterTotalWeeks.toLong()).minusDays(1)
        val expansion = IcsRecurrenceExpander.expand(
            events = parsedEvents,
            semesterStart = semesterStart,
            semesterEnd = semesterEnd,
            localZone = localZone
        )
        issues += expansion.issues

        val colorAssigner = CourseColorPalette.Assigner()
        val courses = expansion.occurrences.mapNotNull { occurrence ->
            occurrence.toCourse(
                semesterId = semesterId,
                semesterStart = semesterStart,
                semesterTotalWeeks = semesterTotalWeeks,
                scheduleProfile = scheduleProfile,
                customSchedule = customSchedule,
                localZone = localZone,
                issues = issues,
                colorAssigner = colorAssigner
            )
        }
        return IcsParseResult(mergeWeeklyCourses(courses), issues)
    }

    private fun parseEvent(
        eventNumber: Int,
        event: List<IcsProperty>,
        localZone: ZoneId,
        issues: MutableList<IcsParseIssue>
    ): ParsedIcsEvent? {
        val summary = event.firstTextValue("SUMMARY")
        event.first(MALFORMED_PROPERTY_NAME)?.let { malformed ->
            issues += issue(
                eventNumber,
                summary,
                IcsParseIssueReason.MALFORMED_PROPERTY,
                "字段格式错误：${malformed.value.take(120)}"
            )
            return null
        }
        for (propertyName in SINGLE_VALUE_EVENT_PROPERTIES) {
            if (event.all(propertyName).size > 1) {
                issues += issue(
                    eventNumber,
                    summary,
                    IcsParseIssueReason.MALFORMED_PROPERTY,
                    "存在多个 $propertyName 字段，无法安全确定事件语义"
                )
                return null
            }
        }
        val recurrenceIdProperties = event.all("RECURRENCE-ID")
        if (recurrenceIdProperties.size > 1) {
            issues += issue(eventNumber, summary, IcsParseIssueReason.INVALID_RECURRENCE_RULE, "存在多个 RECURRENCE-ID")
            return null
        }
        val recurrenceIdProperty = recurrenceIdProperties.singleOrNull()
        if (recurrenceIdProperty?.parameters?.containsKey("RANGE") == true) {
            issues += issue(
                eventNumber,
                summary,
                IcsParseIssueReason.UNSUPPORTED_RECURRENCE,
                "不支持 RECURRENCE-ID;RANGE=${recurrenceIdProperty.parameters["RANGE"]}，已跳过"
            )
            return null
        }
        val recurrenceId = recurrenceIdProperty?.let { property ->
            parseDateTimeOrIssue(property, localZone, eventNumber, summary, issues) ?: return null
        }
        val cancelled = event.firstValue("STATUS")?.equals("CANCELLED", ignoreCase = true) == true
        if (summary.isNullOrBlank() && recurrenceId == null) {
            issues += issue(eventNumber, null, IcsParseIssueReason.MISSING_SUMMARY, "缺少课程名称 SUMMARY")
            return null
        }

        val rruleProperties = event.all("RRULE")
        if (rruleProperties.size > 1) {
            issues += issue(eventNumber, summary, IcsParseIssueReason.INVALID_RECURRENCE_RULE, "存在多个 RRULE")
            return null
        }
        val rrule = rruleProperties.singleOrNull()?.also { property ->
            if (property.parameters.isNotEmpty()) {
                issues += issue(eventNumber, summary, IcsParseIssueReason.UNSUPPORTED_RECURRENCE, "RRULE 参数不受支持")
                return null
            }
        }?.value

        val rdates = parseDateList(event.all("RDATE"), localZone, eventNumber, summary, issues)
            ?: return null
        val exdates = parseDateList(event.all("EXDATE"), localZone, eventNumber, summary, issues)
            ?: return null
        val hasRecurrence = rrule != null || rdates.isNotEmpty() || exdates.isNotEmpty() || recurrenceId != null
        val uid = event.firstTextValue("UID")?.trim()?.takeIf { it.isNotEmpty() }
        if (hasRecurrence && uid == null) {
            issues += issue(eventNumber, summary, IcsParseIssueReason.MISSING_UID, "周期事件缺少稳定 UID，无法关联例外")
            return null
        }
        if (cancelled && recurrenceId == null) {
            issues += issue(eventNumber, summary, IcsParseIssueReason.UNSUPPORTED_RECURRENCE, "仅支持取消指定 RECURRENCE-ID")
            return null
        }

        val startProperty = event.first("DTSTART")
        val endProperty = event.first("DTEND")
        if (startProperty == null && !(cancelled && recurrenceId != null)) {
            issues += issue(eventNumber, summary, IcsParseIssueReason.MISSING_START, "缺少 DTSTART")
            return null
        }
        if (endProperty == null && !(cancelled && recurrenceId != null)) {
            issues += issue(eventNumber, summary, IcsParseIssueReason.MISSING_END, "缺少 DTEND")
            return null
        }
        val start = startProperty?.let { property ->
            parseDateTimeOrIssue(property, localZone, eventNumber, summary, issues) ?: return null
        }
        val end = endProperty?.let { property ->
            parseDateTimeOrIssue(property, localZone, eventNumber, summary, issues) ?: return null
        }
        if (start != null && end != null &&
            (start.toLocalDate() != end.toLocalDate() || !end.isAfter(start))
        ) {
            issues += issue(
                eventNumber,
                summary,
                IcsParseIssueReason.EVENT_SPANS_DATES,
                "课程结束时间必须晚于开始时间且位于同一天"
            )
            return null
        }

        return ParsedIcsEvent(
            eventNumber = eventNumber,
            uid = uid ?: "__single_event_$eventNumber",
            summary = summary,
            location = event.firstTextValue("LOCATION"),
            description = event.firstTextValue("DESCRIPTION"),
            start = start,
            end = end,
            recurrenceId = recurrenceId,
            cancelled = cancelled,
            recurrenceRule = rrule,
            recurrenceDates = rdates,
            exceptionDates = exdates
        )
    }

    private fun parseDateList(
        properties: List<IcsProperty>,
        localZone: ZoneId,
        eventNumber: Int,
        summary: String?,
        issues: MutableList<IcsParseIssue>
    ): List<ZonedDateTime>? {
        val result = mutableListOf<ZonedDateTime>()
        properties.forEach { property ->
            if (property.value.contains('/')) {
                issues += issue(
                    eventNumber,
                    summary,
                    IcsParseIssueReason.UNSUPPORTED_RECURRENCE,
                    "不支持 PERIOD 形式的 ${property.name}"
                )
                return null
            }
            property.value.split(',').forEach { rawValue ->
                if (rawValue.isBlank()) {
                    issues += issue(eventNumber, summary, IcsParseIssueReason.INVALID_DATE_TIME, "${property.name} 含空日期")
                    return null
                }
                val parsed = parseDateTimeOrIssue(
                    property.copy(value = rawValue.trim()),
                    localZone,
                    eventNumber,
                    summary,
                    issues
                ) ?: return null
                result += parsed
            }
        }
        return result
    }

    private fun IcsOccurrence.toCourse(
        semesterId: Long,
        semesterStart: java.time.LocalDate,
        semesterTotalWeeks: Int,
        scheduleProfile: ScheduleProfile,
        customSchedule: List<SectionTime>,
        localZone: ZoneId,
        issues: MutableList<IcsParseIssue>,
        colorAssigner: CourseColorPalette.Assigner
    ): Course? {
        val localStart = start.withZoneSameInstant(localZone)
        val localEnd = end.withZoneSameInstant(localZone)
        val weekNumber = (ChronoUnit.DAYS.between(semesterStart, localStart.toLocalDate()) / 7).toInt() + 1
        if (weekNumber !in 1..semesterTotalWeeks) {
            issues += issue(eventNumber, summary, IcsParseIssueReason.EVENT_OUTSIDE_SEMESTER, "事件日期不在当前学期范围")
            return null
        }
        if (localStart.toLocalDate() != localEnd.toLocalDate() || !localEnd.isAfter(localStart)) {
            issues += issue(eventNumber, summary, IcsParseIssueReason.EVENT_SPANS_DATES, "递归实例跨越日期或结束时间无效")
            return null
        }
        val schedule = if (scheduleProfile == ScheduleProfile.CUSTOM && customSchedule.isNotEmpty()) customSchedule
            else ScheduleConfig.getSchedule(scheduleProfile, localStart.toLocalDate())
        val startMinutes = localStart.hour * 60 + localStart.minute
        val endMinutes = localEnd.hour * 60 + localEnd.minute
        // Sections determine grid placement only. Keep the actual ICS clock independently,
        // including events outside the school's template and changed times across weeks.
        val (matchedStart, matchedEnd) = schedule.flatMap { from ->
            schedule.filter { it.section >= from.section }.map { to -> from to to }
        }.minBy { (from, to) -> abs(from.startMinutes - startMinutes) + abs(to.endMinutes - endMinutes) }
        val safeSummary = summary?.takeIf { it.isNotBlank() } ?: "未命名课程"
        val (nameCn, nameEn) = extractBilingualNames(safeSummary)
        return Course(
            semesterId = semesterId,
            name = nameCn,
            nameEn = nameEn,
            room = location?.ifBlank { null } ?: "未填写",
            teacher = extractTeacher(description.orEmpty()),
            weekday = localStart.dayOfWeek.value,
            startSection = matchedStart.section,
            endSection = matchedEnd.section,
            startWeek = weekNumber,
            endWeek = weekNumber,
            weekMode = WeekMode.EVERY,
            colorHex = colorAssigner.colorFor(nameCn),
            startTime = localStart.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)),
            endTime = localEnd.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
        )
    }

    private fun readEvents(content: String): EventReadResult {
        val unfolded = mutableListOf<String>()
        // Continuation lines fold into one StringBuilder instead of re-allocating the
        // growing logical line for every physical line (quadratic on adversarial input).
        val folding = StringBuilder()
        content.lineSequence().forEach { raw ->
            val line = raw.removeSuffix("\r")
            if ((line.startsWith(' ') || line.startsWith('\t')) &&
                (folding.isNotEmpty() || unfolded.isNotEmpty())
            ) {
                folding.append(line, 1, line.length)
            } else {
                if (folding.isNotEmpty()) unfolded += folding.toString()
                folding.setLength(0)
                folding.append(line)
            }
        }
        if (folding.isNotEmpty()) unfolded += folding.toString()
        val events = mutableListOf<List<IcsProperty>>()
        var current: MutableList<IcsProperty>? = null
        var valarmDepth = 0
        var malformedEnvelope = false
        unfolded.forEach { line ->
            when {
                line.equals("BEGIN:VEVENT", ignoreCase = true) -> {
                    if (current != null) malformedEnvelope = true
                    current = mutableListOf()
                    valarmDepth = 0
                }
                line.equals("END:VEVENT", ignoreCase = true) -> {
                    if (current == null) {
                        malformedEnvelope = true
                    } else {
                        current?.let(events::add)
                    }
                    current = null
                    if (events.size > MAX_EVENT_COUNT) {
                        return EventReadResult(
                            events = emptyList(),
                            exceededLimit = true,
                            malformedEnvelope = malformedEnvelope
                        )
                    }
                }
                // VALARM 是 VEVENT 的嵌套组件（RFC 5545 3.6.6）：其 SUMMARY/DESCRIPTION
                // 属于闹钟而非事件，整个块内行都不进入事件属性。
                current != null && line.equals("BEGIN:VALARM", ignoreCase = true) -> valarmDepth++
                current != null && valarmDepth > 0 && line.equals("END:VALARM", ignoreCase = true) -> valarmDepth--
                current != null && valarmDepth > 0 -> { /* 闹钟组件内部行 */ }
                current != null && line.isNotBlank() -> current!!.add(
                    IcsContentLineParser.parse(line)
                        ?: IcsProperty(MALFORMED_PROPERTY_NAME, emptyMap(), line)
                )
            }
        }
        if (current != null) malformedEnvelope = true
        return EventReadResult(
            events = events,
            exceededLimit = false,
            malformedEnvelope = malformedEnvelope
        )
    }

    private fun parseDateTimeOrIssue(
        property: IcsProperty,
        localZone: ZoneId,
        eventNumber: Int,
        summary: String?,
        issues: MutableList<IcsParseIssue>
    ): ZonedDateTime? = when (val parsed = parseDateTime(property, localZone)) {
        is DateTimeResult.Success -> parsed.value
        is DateTimeResult.Failure -> {
            issues += issue(eventNumber, summary, parsed.reason, parsed.message)
            null
        }
    }

    private fun parseDateTime(property: IcsProperty, localZone: ZoneId): DateTimeResult {
        val unsupportedParameters = property.parameters.keys - DATE_TIME_PARAMETERS
        if (unsupportedParameters.isNotEmpty()) {
            return DateTimeResult.Failure(
                IcsParseIssueReason.UNSUPPORTED_RECURRENCE,
                "${property.name} 不支持参数：${unsupportedParameters.sorted().joinToString()}"
            )
        }
        val valueType = property.parameters["VALUE"]?.uppercase(Locale.ROOT)
        if (valueType != null && valueType !in setOf("DATE", "DATE-TIME")) {
            return DateTimeResult.Failure(
                IcsParseIssueReason.INVALID_DATE_TIME,
                "${property.name} 不支持 VALUE=$valueType"
            )
        }
        if (valueType == "DATE" ||
            !property.value.contains('T')
        ) {
            return DateTimeResult.Failure(IcsParseIssueReason.UNSUPPORTED_ALL_DAY_EVENT, "全天事件不支持映射为课程节次")
        }
        val raw = property.value
        val utc = raw.endsWith("Z", ignoreCase = true)
        val tzid = property.parameters["TZID"]
        if (utc && tzid != null) {
            return DateTimeResult.Failure(IcsParseIssueReason.INVALID_DATE_TIME, "UTC 日期不能同时声明 TZID=$tzid")
        }
        val timezone = if (utc) ZoneOffset.UTC else if (tzid == null) localZone else try {
            ZoneId.of(tzid)
        } catch (_: Exception) {
            return DateTimeResult.Failure(IcsParseIssueReason.UNKNOWN_TIME_ZONE, "未知时区 TZID=$tzid")
        }
        val clean = if (utc) raw.dropLast(1) else raw
        val value = try {
            when (clean.length) {
                15 -> LocalDateTime.parse(clean, dateTimeWithSeconds)
                13 -> LocalDateTime.parse(clean, dateTimeWithoutSeconds)
                else -> throw DateTimeParseException("Unsupported ICS date shape", clean, 0)
            }
        } catch (_: DateTimeParseException) {
            return DateTimeResult.Failure(IcsParseIssueReason.INVALID_DATE_TIME, "无法解析日期时间 ${property.value}")
        }
        return DateTimeResult.Success(value.atZone(timezone))
    }

    private fun mergeWeeklyCourses(list: List<Course>): List<Course> = list
        .groupBy { CourseMergeKey(it) }
        .values
        .map { group ->
            val first = group.first()
            val weeks = group.map(Course::startWeek).toSortedSet()
            val startWeek = weeks.first()
            val endWeek = weeks.last()
            val mode = when {
                weeks.size == endWeek - startWeek + 1 -> WeekMode.EVERY
                weeks.size > 1 && weeks.all { it % 2 == 1 } && weeks.zipWithNext().all { (a, b) -> b - a == 2 } -> WeekMode.ODD
                weeks.size > 1 && weeks.all { it % 2 == 0 } && weeks.zipWithNext().all { (a, b) -> b - a == 2 } -> WeekMode.EVEN
                else -> WeekMode.CUSTOM
            }
            first.copy(
                startWeek = startWeek,
                endWeek = endWeek,
                weekMode = mode,
                customWeeks = if (mode == WeekMode.CUSTOM) weeks else emptySet()
            )
        }
        .sortedWith(compareBy(Course::weekday, Course::startSection, Course::name))

    private fun extractBilingualNames(raw: String): Pair<String, String?> {
        val parts = raw.split('/', '-', '(', ')').map { it.trim() }.filter { it.isNotEmpty() }
        val hasChinese = raw.any { it.code in 0x4E00..0x9FA5 }
        val hasEnglish = raw.any { it.code !in 0x4E00..0x9FA5 && it.isLetter() }
        if (!hasChinese || !hasEnglish || parts.size < 2) return raw to null
        val cn = parts.firstOrNull { part -> part.any { it.code in 0x4E00..0x9FA5 } } ?: raw
        val en = parts.firstOrNull { part -> part.none { it.code in 0x4E00..0x9FA5 } }
        return cn to en
    }

    private fun extractTeacher(description: String): String =
        Regex("(?:教师|Teacher|Instructor)[：:]\\s*([^\\n,]+)")
            .find(description)?.groupValues?.get(1)?.trim() ?: "未填写"

    private fun limitFailure(message: String) = IcsParseResult(
        courses = emptyList(),
        issues = listOf(issue(0, null, IcsParseIssueReason.RESOURCE_LIMIT_EXCEEDED, message))
    )

    private fun issue(eventNumber: Int, summary: String?, reason: IcsParseIssueReason, message: String) =
        IcsParseIssue(eventNumber, summary, reason, message)

    private fun List<IcsProperty>.first(name: String) = firstOrNull { it.name == name }
    private fun List<IcsProperty>.all(name: String) = filter { it.name == name }
    private fun List<IcsProperty>.firstValue(name: String) = first(name)?.value
    private fun List<IcsProperty>.firstTextValue(name: String) = firstValue(name)?.let(::unescapeText)

    private fun unescapeText(value: String): String = buildString(value.length) {
        var index = 0
        while (index < value.length) {
            if (value[index] != '\\' || index == value.lastIndex) {
                append(value[index++])
            } else {
                when (val escaped = value[index + 1]) {
                    'n', 'N' -> append('\n')
                    '\\', ',', ';' -> append(escaped)
                    else -> append('\\').append(escaped)
                }
                index += 2
            }
        }
    }

    private data class EventReadResult(
        val events: List<List<IcsProperty>>,
        val exceededLimit: Boolean,
        val malformedEnvelope: Boolean
    )
    private sealed interface DateTimeResult {
        data class Success(val value: ZonedDateTime) : DateTimeResult
        data class Failure(val reason: IcsParseIssueReason, val message: String) : DateTimeResult
    }

    private val SINGLE_VALUE_EVENT_PROPERTIES = setOf(
        "UID", "SUMMARY", "DTSTART", "DTEND", "STATUS", "RECURRENCE-ID"
    )
    private val DATE_TIME_PARAMETERS = setOf("TZID", "VALUE")
}
