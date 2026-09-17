package com.example.npucourse.domain.importer

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale

internal data class IcsExpansionResult(
    val occurrences: List<IcsOccurrence>,
    val issues: List<IcsParseIssue>
)

/** Expands a deliberately bounded weekly subset of RFC 5545 recurrence semantics. */
internal object IcsRecurrenceExpander {
    private const val MAX_SERIES_DAYS = 3_660L
    private const val MAX_OCCURRENCES_PER_SERIES = 512
    private const val MAX_TOTAL_OCCURRENCES = 4_096
    private val dateTimeWithSeconds = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT)
    private val dateTimeWithoutSeconds = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmm", Locale.ROOT)

    fun expand(
        events: List<ParsedIcsEvent>,
        semesterStart: LocalDate,
        semesterEnd: LocalDate,
        localZone: ZoneId
    ): IcsExpansionResult {
        val occurrences = mutableListOf<IcsOccurrence>()
        val issues = mutableListOf<IcsParseIssue>()
        for ((_, group) in events.groupBy(ParsedIcsEvent::uid)) {
            val masters = group.filter { it.recurrenceId == null }
            val exceptions = group.filter { it.recurrenceId != null }
            if (masters.isEmpty()) {
                exceptions.forEach { event ->
                    issues += event.issue(
                        IcsParseIssueReason.ORPHAN_RECURRENCE_EXCEPTION,
                        "找不到 UID=${event.uid} 对应的主事件"
                    )
                }
                continue
            }
            if (masters.size > 1) {
                masters.drop(1).forEach { event ->
                    issues += event.issue(
                        IcsParseIssueReason.INVALID_RECURRENCE_RULE,
                        "同一 UID 存在多个主事件，无法确定递归基线"
                    )
                }
                continue
            }
            val master = masters.single()
            val result = expandSeries(master, exceptions, semesterStart, semesterEnd, localZone)
            issues += result.issues
            if (occurrences.size + result.occurrences.size > MAX_TOTAL_OCCURRENCES) {
                issues += master.issue(
                    IcsParseIssueReason.RESOURCE_LIMIT_EXCEEDED,
                    "ICS 展开结果超过 $MAX_TOTAL_OCCURRENCES 个实例，已停止导入"
                )
                return IcsExpansionResult(emptyList(), issues)
            }
            occurrences += result.occurrences
        }
        return IcsExpansionResult(occurrences, issues)
    }

    private fun expandSeries(
        master: ParsedIcsEvent,
        exceptions: List<ParsedIcsEvent>,
        semesterStart: LocalDate,
        semesterEnd: LocalDate,
        localZone: ZoneId
    ): IcsExpansionResult {
        if (master.cancelled) return IcsExpansionResult(emptyList(), emptyList())
        val start = master.start
            ?: return failure(master, IcsParseIssueReason.MISSING_START, "递归主事件缺少 DTSTART")
        val end = master.end
            ?: return failure(master, IcsParseIssueReason.MISSING_END, "递归主事件缺少 DTEND")
        val duration = java.time.Duration.between(start.toInstant(), end.toInstant())
        val identities = linkedMapOf<java.time.Instant, IcsOccurrence>()
        identities[start.toInstant()] = master.occurrence(start, end)

        if (master.recurrenceRule != null) {
            when (val parsed = parseRule(master.recurrenceRule, start.zone)) {
                is RuleResult.Failure -> return failure(master, parsed.reason, parsed.message)
                is RuleResult.Success -> {
                    val semesterHorizon = semesterEnd.plusDays(2)
                        .atStartOfDay(localZone)
                        .withZoneSameInstant(start.zone)
                        .toLocalDate()
                    val exceptionHorizon = exceptions.mapNotNull(ParsedIcsEvent::recurrenceId)
                        .map { it.withZoneSameInstant(start.zone).toLocalDate() }
                        .maxOrNull()
                    val horizon = if (exceptionHorizon == null) {
                        semesterHorizon
                    } else {
                        maxOf(semesterHorizon, exceptionHorizon)
                    }
                    when (val generated = generateWeekly(start, parsed.rule, horizon)) {
                        is GenerationResult.Failure -> return failure(master, generated.reason, generated.message)
                        is GenerationResult.Success -> generated.starts.forEach { occurrenceStart ->
                            identities.putIfAbsent(
                                occurrenceStart.toInstant(),
                                master.occurrence(occurrenceStart, occurrenceStart.plus(duration))
                            )
                        }
                    }
                }
            }
        }
        master.recurrenceDates.forEach { occurrenceStart ->
            identities.putIfAbsent(
                occurrenceStart.toInstant(),
                master.occurrence(occurrenceStart, occurrenceStart.plus(duration))
            )
        }
        master.exceptionDates.forEach { identities.remove(it.toInstant()) }
        if (identities.size > MAX_OCCURRENCES_PER_SERIES) {
            return failure(
                master,
                IcsParseIssueReason.RESOURCE_LIMIT_EXCEEDED,
                "单个周期事件超过 $MAX_OCCURRENCES_PER_SERIES 个实例"
            )
        }

        val issues = mutableListOf<IcsParseIssue>()
        val seenRecurrenceIds = mutableSetOf<java.time.Instant>()
        exceptions.sortedBy(ParsedIcsEvent::eventNumber).forEach { exception ->
            val recurrenceId = requireNotNull(exception.recurrenceId).toInstant()
            if (!seenRecurrenceIds.add(recurrenceId)) {
                issues += exception.issue(IcsParseIssueReason.INVALID_RECURRENCE_RULE, "同一 RECURRENCE-ID 存在多个例外")
                return@forEach
            }
            val original = identities[recurrenceId]
            if (original == null) {
                issues += exception.issue(
                    IcsParseIssueReason.ORPHAN_RECURRENCE_EXCEPTION,
                    "RECURRENCE-ID 不属于主事件的有效递归集合"
                )
                return@forEach
            }
            if (exception.cancelled) {
                identities.remove(recurrenceId)
                return@forEach
            }
            val movedStart = exception.start
            val movedEnd = exception.end
            if (movedStart == null || movedEnd == null) {
                issues += exception.issue(IcsParseIssueReason.MISSING_START, "移动例外必须包含 DTSTART 与 DTEND")
                return@forEach
            }
            identities[recurrenceId] = IcsOccurrence(
                eventNumber = exception.eventNumber,
                summary = exception.summary ?: original.summary,
                location = exception.location ?: original.location,
                description = exception.description ?: original.description,
                start = movedStart,
                end = movedEnd
            )
        }

        val inSemester = identities.values
            .filter { occurrence ->
                occurrence.start.withZoneSameInstant(localZone).toLocalDate() in semesterStart..semesterEnd
            }
            .sortedBy { it.start.toInstant() }
        if (inSemester.isEmpty()) {
            issues += master.issue(IcsParseIssueReason.EVENT_OUTSIDE_SEMESTER, "事件在当前学期内没有有效实例")
        }
        return IcsExpansionResult(inSemester, issues)
    }

    private fun parseRule(raw: String, zone: ZoneId): RuleResult {
        val values = linkedMapOf<String, String>()
        for (part in raw.split(';')) {
            val separator = part.indexOf('=')
            if (separator <= 0 || separator == part.lastIndex) {
                return RuleResult.Failure(IcsParseIssueReason.INVALID_RECURRENCE_RULE, "RRULE 字段格式错误：$part")
            }
            val key = part.substring(0, separator).uppercase(Locale.ROOT)
            val value = part.substring(separator + 1).uppercase(Locale.ROOT)
            if (values.put(key, value) != null) {
                return RuleResult.Failure(IcsParseIssueReason.INVALID_RECURRENCE_RULE, "RRULE 重复字段：$key")
            }
        }
        val unsupported = values.keys - setOf("FREQ", "INTERVAL", "COUNT", "UNTIL", "BYDAY", "WKST")
        if (unsupported.isNotEmpty()) {
            return RuleResult.Failure(
                IcsParseIssueReason.UNSUPPORTED_RECURRENCE,
                "不支持 RRULE 字段：${unsupported.sorted().joinToString()}"
            )
        }
        if (values["FREQ"] != "WEEKLY") {
            return RuleResult.Failure(IcsParseIssueReason.UNSUPPORTED_RECURRENCE, "仅支持 FREQ=WEEKLY")
        }
        if (values.containsKey("COUNT") && values.containsKey("UNTIL")) {
            return RuleResult.Failure(IcsParseIssueReason.INVALID_RECURRENCE_RULE, "COUNT 与 UNTIL 不能同时出现")
        }
        val interval = values["INTERVAL"]?.toIntOrNull() ?: if (values.containsKey("INTERVAL")) -1 else 1
        if (interval !in 1..52) {
            return RuleResult.Failure(IcsParseIssueReason.INVALID_RECURRENCE_RULE, "INTERVAL 必须在 1..52")
        }
        val count = values["COUNT"]?.toIntOrNull()
        if (values.containsKey("COUNT") && (count == null || count !in 1..MAX_OCCURRENCES_PER_SERIES)) {
            return RuleResult.Failure(
                IcsParseIssueReason.RESOURCE_LIMIT_EXCEEDED,
                "COUNT 必须在 1..$MAX_OCCURRENCES_PER_SERIES"
            )
        }
        val byDayRaw = values["BYDAY"]?.split(',')
        val byDays = byDayRaw?.mapNotNull(::parseDayOfWeek)
        if (byDayRaw != null && (byDays.isNullOrEmpty() || byDays.size != byDayRaw.size)) {
            return RuleResult.Failure(IcsParseIssueReason.UNSUPPORTED_RECURRENCE, "BYDAY 仅支持 MO..SU，不支持序号星期")
        }
        val rawWeekStart = values["WKST"]
        val weekStart = rawWeekStart?.let(::parseDayOfWeek) ?: DayOfWeek.MONDAY
        if (rawWeekStart != null && parseDayOfWeek(rawWeekStart) == null) {
            return RuleResult.Failure(IcsParseIssueReason.INVALID_RECURRENCE_RULE, "WKST 必须是 MO..SU")
        }
        val until = values["UNTIL"]?.let { value ->
            parseUntil(value, zone) ?: return RuleResult.Failure(
                IcsParseIssueReason.INVALID_RECURRENCE_RULE,
                "无法解析 UNTIL=$value"
            )
        }
        return RuleResult.Success(WeeklyRule(interval, count, until, byDays?.toSet(), weekStart))
    }

    private fun generateWeekly(
        start: ZonedDateTime,
        rule: WeeklyRule,
        horizonDate: LocalDate
    ): GenerationResult {
        val totalDays = ChronoUnit.DAYS.between(start.toLocalDate(), horizonDate)
        if (totalDays > MAX_SERIES_DAYS) {
            return GenerationResult.Failure(
                IcsParseIssueReason.RESOURCE_LIMIT_EXCEEDED,
                "周期跨度超过 $MAX_SERIES_DAYS 天的安全上限"
            )
        }
        val acceptedDays = rule.byDays ?: setOf(start.dayOfWeek)
        val anchorWeek = start.toLocalDate().startOfWeek(rule.weekStart)
        val starts = mutableListOf<ZonedDateTime>()
        var cursor = start.toLocalDate()
        while (!cursor.isAfter(horizonDate)) {
            val weekIndex = ChronoUnit.WEEKS.between(anchorWeek, cursor.startOfWeek(rule.weekStart))
            val candidate = ZonedDateTime.of(cursor, start.toLocalTime(), start.zone)
            val matches = weekIndex >= 0 &&
                weekIndex % rule.interval == 0L &&
                cursor.dayOfWeek in acceptedDays &&
                !candidate.isBefore(start) &&
                (rule.until == null || !candidate.isAfter(rule.until))
            if (matches) {
                starts += candidate
                if (rule.count != null && starts.size >= rule.count) break
                if (starts.size > MAX_OCCURRENCES_PER_SERIES) {
                    return GenerationResult.Failure(
                        IcsParseIssueReason.RESOURCE_LIMIT_EXCEEDED,
                        "单个 RRULE 展开超过 $MAX_OCCURRENCES_PER_SERIES 个实例"
                    )
                }
            }
            cursor = cursor.plusDays(1)
        }
        return GenerationResult.Success(starts)
    }

    private fun parseUntil(raw: String, zone: ZoneId): ZonedDateTime? = try {
        when {
            raw.length == 8 -> LocalDate.parse(raw, DateTimeFormatter.BASIC_ISO_DATE)
                .atTime(LocalTime.MAX)
                .atZone(zone)
            raw.endsWith('Z') -> parseLocalDateTime(raw.dropLast(1))?.atZone(ZoneOffset.UTC)
            else -> parseLocalDateTime(raw)?.atZone(zone)
        }
    } catch (_: DateTimeParseException) {
        null
    }

    private fun parseLocalDateTime(raw: String): LocalDateTime? = try {
        when (raw.length) {
            15 -> LocalDateTime.parse(raw, dateTimeWithSeconds)
            13 -> LocalDateTime.parse(raw, dateTimeWithoutSeconds)
            else -> null
        }
    } catch (_: DateTimeParseException) {
        null
    }

    private fun parseDayOfWeek(raw: String): DayOfWeek? = when (raw) {
        "MO" -> DayOfWeek.MONDAY
        "TU" -> DayOfWeek.TUESDAY
        "WE" -> DayOfWeek.WEDNESDAY
        "TH" -> DayOfWeek.THURSDAY
        "FR" -> DayOfWeek.FRIDAY
        "SA" -> DayOfWeek.SATURDAY
        "SU" -> DayOfWeek.SUNDAY
        else -> null
    }

    private fun LocalDate.startOfWeek(firstDay: DayOfWeek): LocalDate {
        val delta = (dayOfWeek.value - firstDay.value + 7) % 7
        return minusDays(delta.toLong())
    }

    private fun ParsedIcsEvent.occurrence(start: ZonedDateTime, end: ZonedDateTime) = IcsOccurrence(
        eventNumber = eventNumber,
        summary = summary,
        location = location,
        description = description,
        start = start,
        end = end
    )

    private fun ParsedIcsEvent.issue(reason: IcsParseIssueReason, message: String) =
        IcsParseIssue(eventNumber, summary, reason, message)

    private fun failure(event: ParsedIcsEvent, reason: IcsParseIssueReason, message: String) =
        IcsExpansionResult(emptyList(), listOf(event.issue(reason, message)))

    private data class WeeklyRule(
        val interval: Int,
        val count: Int?,
        val until: ZonedDateTime?,
        val byDays: Set<DayOfWeek>?,
        val weekStart: DayOfWeek
    )

    private sealed interface RuleResult {
        data class Success(val rule: WeeklyRule) : RuleResult
        data class Failure(val reason: IcsParseIssueReason, val message: String) : RuleResult
    }

    private sealed interface GenerationResult {
        data class Success(val starts: List<ZonedDateTime>) : GenerationResult
        data class Failure(val reason: IcsParseIssueReason, val message: String) : GenerationResult
    }
}
