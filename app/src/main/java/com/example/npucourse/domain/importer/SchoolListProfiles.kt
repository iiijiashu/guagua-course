package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseColorPalette
import com.example.npucourse.domain.model.WeekMode

/** Strict row-list profiles grounded in published SHUPL and JUST timetable workbooks. */
object SchoolListProfiles {
    fun parse(
        rows: List<List<String>>,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        selectedWeeks: Set<Int>?,
        worksheetNumber: Int,
        options: SpreadsheetParseOptions
    ): SpreadsheetParseResult? {
        val header = rows.take(20).indexOfFirst(::isShuplHeader)
        if (header >= 0) {
            if (rows.size > 10_000) return recognizedTooLarge()
            return parseShupl(rows, header, semesterId, totalWeeks, maxSection, selectedWeeks,
                worksheetNumber, options).copy(sourceSchoolId = "shupl")
        }
        val justHeader = rows.take(20).indexOfFirst(::isJustHeader)
        if (justHeader >= 0) {
            if (rows.size > 10_000) return recognizedTooLarge()
            return parseJust(rows, justHeader, semesterId, totalWeeks, maxSection, selectedWeeks,
                worksheetNumber, options).copy(sourceSchoolId = "just")
        }
        return null
    }

    private fun isShuplHeader(row: List<String>): Boolean = setOf(
        "承担单位", "课程代码", "课程名称", "教师", "上课班号", "上课时间", "本学期面向年级专业"
    ).all(row::contains)

    private fun isJustHeader(row: List<String>): Boolean = setOf(
        "学院名称", "班级名称", "课程编号", "课程名称", "任课教师", "时间", "上课地点"
    ).all(row::contains)

    private fun recognizedTooLarge() = SpreadsheetParseResult(
        courses = emptyList(),
        issues = listOf(SpreadsheetParseIssue(1, null, "已识别学校课表格式，但数据行超过 10000 行的专用解析上限"))
    )

    private fun parseShupl(
        rows: List<List<String>>,
        headerIndex: Int,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        selectedWeeks: Set<Int>?,
        worksheetNumber: Int,
        options: SpreadsheetParseOptions
    ): SpreadsheetParseResult {
        val headers = rows[headerIndex]
        val nameColumn = headers.indexOf("课程名称")
        val timeColumn = headers.indexOf("上课时间")
        val classColumn = headers.indexOf("本学期面向年级专业")
        val departmentColumn = headers.indexOf("承担单位")
        val availableClasses = linkedSetOf<String>()
        val availableDepartments = linkedSetOf<String>()
        rows.drop(headerIndex + 1).forEach { row ->
            shuplSelectionKey(headers, row)?.let(availableClasses::add)
            value(row, departmentColumn).trim().takeIf(String::isNotEmpty)?.let(availableDepartments::add)
        }
        val selectedClasses = options.selectedClassNames
            .map(String::trim)
            .filterTo(linkedSetOf(), String::isNotEmpty)
        if (selectedClasses.isEmpty()) {
            options.selectedClassName?.trim()?.takeIf(String::isNotEmpty)?.let(selectedClasses::add)
        }
        if (selectedClasses.isEmpty() && availableClasses.isNotEmpty()) {
            return SpreadsheetParseResult(
                courses = emptyList(), issues = emptyList(),
                availableClasses = availableClasses.toList(),
                availableDepartments = availableDepartments.toList(),
                requiresClassSelection = true,
                requiresCourseSelection = true
            )
        }
        val selectedDepartment = options.selectedDepartment?.trim()?.takeIf(String::isNotEmpty)
        val output = Output(semesterId)
        var requiresWeeks = false
        for (rowIndex in headerIndex + 1 until rows.size) {
            val row = rows[rowIndex]
            if (row.all(String::isBlank)) continue
            val audience = value(row, classColumn).trim()
            if (shuplSelectionKey(headers, row) !in selectedClasses) continue
            val department = value(row, departmentColumn).trim()
            if (selectedDepartment != null && department != selectedDepartment) continue
            val name = value(row, nameColumn).trim()
            if (name.isBlank()) continue
            val rawTime = value(row, timeColumn).trim()
            val base = sourceRecord(
                headers = headers,
                row = row,
                worksheetNumber = worksheetNumber,
                sourceRowNumber = rowIndex + 1,
                courseName = name,
                classTime = rawTime,
                teacher = value(row, headers.indexOf("教师")),
                room = "",
                classComposition = audience,
                teachingClassName = value(row, headers.indexOf("上课班号")),
                department = department,
                content = ""
            )
            if (rawTime.isBlank()) {
                output.unscheduled(base, "课程未列出上课时间，已保留为待安排记录")
                continue
            }
            val meetings = parseShuplMeetings(rawTime)
            if (meetings == null) {
                output.invalid(base, "上课时间包含无法确认的内容，未导入其中任何节次")
                continue
            }
            meetings.forEach { meeting ->
                val sourceWeeks = meeting.localRule?.activeWeeks() ?: selectedWeeks
                val prepared = base.forMeeting(meeting)
                if (sourceWeeks == null) {
                    requiresWeeks = true
                    output.invalid(prepared, "该节次未提供周次范围，请选择适用周次")
                    return@forEach
                }
                val weeks = sourceWeeks.filterTo(linkedSetOf()) { week ->
                    when (meeting.parity) {
                        WeekMode.ODD -> week % 2 == 1
                        WeekMode.EVEN -> week % 2 == 0
                        else -> true
                    }
                }
                when {
                    weeks.isEmpty() -> output.invalid(prepared, "适用周次与该节次单双周规则没有交集")
                    weeks.any { it !in 1..totalWeeks } -> output.invalid(prepared, "节次周次超出当前学期")
                    meeting.start !in 1..maxSection || meeting.end !in meeting.start..maxSection ->
                        output.invalid(prepared, "节次超出当前作息范围")
                    else -> output.scheduled(
                        prepared, weeks, meeting.start, meeting.end, meeting.weekday,
                        value(row, headers.indexOf("学分")).toFloatOrNull() ?: 0f
                    )
                }
            }
        }
        if (output.records.isEmpty() && selectedClasses.isNotEmpty()) {
            output.issues += SpreadsheetParseIssue(headerIndex + 1, null, "没有找到所选教学班的记录")
        }
        return output.result().copy(
            requiresWeekSelection = requiresWeeks,
            availableClasses = availableClasses.toList(),
            availableDepartments = availableDepartments.toList(),
            requiresCourseSelection = true
        )
    }

    private data class Meeting(
        val weekday: Int,
        val start: Int,
        val end: Int,
        val parity: WeekMode?,
        val localRule: ParsedWeekRule?,
        val localWeekText: String?
    )

    private fun parseShuplMeetings(raw: String): List<Meeting>? {
        val pattern = Regex(
            "(?:(?:星期|周)\\s*)?([一二三四五六日天])?\\s*" +
                "(?:[（(]\\s*(单|双)(?:周)?\\s*[）)])?\\s*" +
                "(\\d{1,2})\\s*[-~～—–至]\\s*(\\d{1,2})(?:\\s*节)?" +
                "(?:\\s*(?:[（(]\\s*([^（）()]{1,30})\\s*[）)]|(单|双)(?:周)?))?"
        )
        val matches = pattern.findAll(raw).toList()
        if (matches.isEmpty()) return null
        val remainder = StringBuilder(raw)
        matches.asReversed().forEach { remainder.delete(it.range.first, it.range.last + 1) }
        if (remainder.toString().replace(Regex("[\\s,，;；、/]+"), "").isNotEmpty()) return null
        val result = mutableListOf<Meeting>()
        var previousWeekday: Int? = null
        for (match in matches) {
            val explicitWeekday = match.groupValues[1].takeIf(String::isNotBlank)?.let(::weekday)
            val currentWeekday = explicitWeekday ?: previousWeekday ?: return null
            previousWeekday = currentWeekday
            val start = match.groupValues[3].toIntOrNull() ?: return null
            val end = match.groupValues[4].toIntOrNull() ?: return null
            val prefixParity = match.groupValues[2].trim().takeIf(String::isNotEmpty)
            val suffix = (match.groupValues[5].ifBlank { match.groupValues[6] })
                .trim().takeIf(String::isNotEmpty)
            if (prefixParity != null && suffix != null && prefixParity.removeSuffix("周") != suffix.removeSuffix("周")) {
                return null
            }
            val weekText = suffix ?: prefixParity
            val parity = when (weekText) {
                "单", "单周" -> WeekMode.ODD
                "双", "双周" -> WeekMode.EVEN
                else -> null
            }
            val localRule = weekText?.takeUnless { parity != null }?.let(WeekRuleParser::parse)
            if (weekText != null && parity == null && localRule == null) return null
            result += Meeting(currentWeekday, start, end, parity, localRule, weekText)
        }
        return result
    }

    private fun parseJust(
        rows: List<List<String>>,
        headerIndex: Int,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        selectedWeeks: Set<Int>?,
        worksheetNumber: Int,
        options: SpreadsheetParseOptions
    ): SpreadsheetParseResult {
        val headers = rows[headerIndex]
        val nameColumn = headers.indexOf("课程名称")
        val timeColumn = headers.indexOf("时间")
        val classColumn = headers.indexOf("班级名称")
        val departmentColumn = headers.indexOf("学院名称")
        val availableClasses = linkedSetOf<String>()
        val availableDepartments = linkedSetOf<String>()
        rows.drop(headerIndex + 1).forEach { row ->
            value(row, classColumn).trim().takeIf(String::isNotEmpty)?.let(availableClasses::add)
            value(row, departmentColumn).trim().takeIf(String::isNotEmpty)?.let(availableDepartments::add)
        }
        val selectedClass = options.selectedClassName?.trim()?.takeIf(String::isNotEmpty)
            ?: availableClasses.singleOrNull()
        if (selectedClass == null && availableClasses.isNotEmpty()) {
            return SpreadsheetParseResult(
                courses = emptyList(), issues = emptyList(),
                availableClasses = availableClasses.toList(),
                availableDepartments = availableDepartments.toList(),
                requiresClassSelection = true
            )
        }
        val selectedDepartment = options.selectedDepartment?.trim()?.takeIf(String::isNotEmpty)
        val output = Output(semesterId)
        var requiresWeeks = false
        for (rowIndex in headerIndex + 1 until rows.size) {
            val row = rows[rowIndex]
            if (row.all(String::isBlank)) continue
            val className = value(row, classColumn).trim()
            if (selectedClass != null && className != selectedClass) continue
            val department = value(row, departmentColumn).trim()
            if (selectedDepartment != null && department != selectedDepartment) continue
            val name = value(row, nameColumn).trim()
            if (name.isBlank()) continue
            val rawTime = value(row, timeColumn).trim()
            val base = sourceRecord(
                headers = headers,
                row = row,
                worksheetNumber = worksheetNumber,
                sourceRowNumber = rowIndex + 1,
                courseName = name,
                classTime = rawTime,
                teacher = value(row, headers.indexOf("任课教师")),
                room = value(row, headers.indexOf("上课地点")),
                classComposition = className,
                teachingClassName = value(row, headers.indexOf("课程编号")),
                department = department,
                content = value(row, headers.indexOf("课程性质"))
            )
            if (rawTime.isBlank()) {
                output.unscheduled(base, "课程未列出上课时间，已保留为待安排记录")
                continue
            }
            val weekPart = rawTime.substringBefore("星期").trim().trimEnd(';', '；', ',', '，')
                .replace(Regex("[;；]?\\s*连续周\\s*$"), "")
            val rule = WeekRuleParser.parse(weekPart.ifBlank {
                WeekRuleParser.formatCustomWeeks(selectedWeeks.orEmpty())
            })
            if (weekPart.isBlank() && selectedWeeks == null) requiresWeeks = true
            val activeWeeks = rule?.activeWeeks().orEmpty()
            val meetingText = rawTime.drop(weekPart.length).replace(Regex("^[;；]?\\s*连续周\\s*"), "")
            val meetings = parseJustMeetings(meetingText)
            if (meetings == null) {
                output.invalid(base, "时间字段无法完整拆分，已保留原文")
                continue
            }
            meetings.forEach { parsed ->
                val record = base.copy(
                    weekText = weekPart,
                    parsedWeeks = activeWeeks,
                    parsedStartWeek = activeWeeks.minOrNull(),
                    parsedEndWeek = activeWeeks.maxOrNull(),
                    parsedWeekMode = rule?.weekMode,
                    weekday = parsed.weekday,
                    startSection = parsed.start,
                    endSection = parsed.end
                )
                when {
                    parsed.dayPart != null -> output.invalid(
                        record,
                        "“${parsed.dayPart}”节次需要该校作息映射，未猜测其在全天课表中的节次"
                    )
                    activeWeeks.isEmpty() -> output.invalid(record, "周次缺失或无法识别")
                    activeWeeks.any { it !in 1..totalWeeks } -> output.invalid(record, "周次超出当前学期")
                    parsed.start !in 1..maxSection || parsed.end !in parsed.start..maxSection ->
                        output.invalid(record, "节次超出当前作息范围")
                    else -> output.scheduled(record, activeWeeks, parsed.start, parsed.end, parsed.weekday,
                        value(row, headers.indexOf("学分")).toFloatOrNull() ?: 0f)
                }
            }
        }
        if (output.records.isEmpty() && !options.selectedClassName.isNullOrBlank()) {
            output.issues += SpreadsheetParseIssue(headerIndex + 1, null, "没有找到所选班级的记录")
        }
        return output.result().copy(
            requiresWeekSelection = requiresWeeks,
            availableClasses = availableClasses.toList(),
            availableDepartments = availableDepartments.toList()
        )
    }

    private data class JustMeeting(
        val weekday: Int,
        val start: Int,
        val end: Int,
        val dayPart: String?
    )

    private fun parseJustMeetings(raw: String): List<JustMeeting>? {
        val pattern = Regex(
            "星期([一二三四五六日天])\\s*(?:(上午|下午|晚上)\\s*)?(?:第\\s*)?(\\d{1,2})" +
                "\\s*[-~～—–至]\\s*(?:(上午|下午|晚上)\\s*)?(?:第\\s*)?(\\d{1,2})(?:\\s*节)?"
        )
        val matches = pattern.findAll(raw).toList()
        if (matches.isEmpty()) return null
        val remainder = StringBuilder(raw)
        matches.asReversed().forEach { remainder.delete(it.range.first, it.range.last + 1) }
        if (remainder.toString().replace(Regex("[\\s,，;；、/]+"), "").isNotEmpty()) return null
        return matches.mapNotNull { match ->
            val weekday = weekday(match.groupValues[1]) ?: return@mapNotNull null
            val start = match.groupValues[3].toIntOrNull() ?: return@mapNotNull null
            val end = match.groupValues[5].toIntOrNull() ?: return@mapNotNull null
            val firstPart = match.groupValues[2].ifBlank { null }
            val secondPart = match.groupValues[4].ifBlank { null }
            val dayPart = when {
                firstPart == null && secondPart == null -> null
                firstPart != null && (secondPart == null || secondPart == firstPart) -> firstPart
                else -> "${firstPart.orEmpty()}至${secondPart.orEmpty()}"
            }
            JustMeeting(weekday, start, end, dayPart)
        }.takeIf { it.size == matches.size }
    }

    private fun ImportedRecord.forMeeting(meeting: Meeting): ImportedRecord = copy(
        weekText = meeting.localWeekText.orEmpty(),
        classTime = "星期${weekdayLabel(meeting.weekday)} ${meeting.start}-${meeting.end}节" +
            meeting.localWeekText?.let { "（$it）" }.orEmpty(),
        parsedWeeks = meeting.localRule?.activeWeeks().orEmpty(),
        parsedStartWeek = meeting.localRule?.startWeek,
        parsedEndWeek = meeting.localRule?.endWeek,
        parsedWeekMode = meeting.parity ?: meeting.localRule?.weekMode,
        weekday = meeting.weekday,
        startSection = meeting.start,
        endSection = meeting.end
    )

    private fun sourceRecord(
        headers: List<String>,
        row: List<String>,
        worksheetNumber: Int,
        sourceRowNumber: Int,
        courseName: String,
        classTime: String,
        teacher: String,
        room: String,
        classComposition: String,
        teachingClassName: String,
        department: String,
        content: String
    ) = ImportedRecord(
        sourceWorksheetNumber = worksheetNumber,
        sourceRowNumber = sourceRowNumber,
        classTime = classTime,
        courseName = courseName,
        content = content,
        teacher = teacher,
        room = room,
        classComposition = classComposition,
        teachingClassName = teachingClassName,
        department = department,
        rawFields = fields(headers, row),
        status = ImportedRecordStatus.INVALID
    )

    private class Output(private val semesterId: Long) {
        val records = mutableListOf<ImportedRecord>()
        val courses = mutableListOf<Course>()
        val issues = mutableListOf<SpreadsheetParseIssue>()
        private val colors = CourseColorPalette.Assigner()

        fun invalid(record: ImportedRecord, message: String) {
            records += record.copy(status = ImportedRecordStatus.INVALID)
            issues += SpreadsheetParseIssue(record.sourceRowNumber, record.courseName, message)
        }

        fun unscheduled(record: ImportedRecord, message: String) {
            records += record.copy(status = ImportedRecordStatus.UNSCHEDULED)
            issues += SpreadsheetParseIssue(record.sourceRowNumber, record.courseName, message)
        }

        fun scheduled(
            record: ImportedRecord,
            weeks: Set<Int>,
            start: Int,
            end: Int,
            weekday: Int,
            credit: Float
        ) {
            val normalized = record.copy(
                parsedWeeks = weeks,
                parsedStartWeek = weeks.min(),
                parsedEndWeek = weeks.max(),
                parsedWeekMode = WeekMode.CUSTOM,
                weekday = weekday,
                startSection = start,
                endSection = end,
                status = ImportedRecordStatus.SCHEDULED
            )
            records += normalized
            courses += Course(
                semesterId = semesterId,
                name = record.courseName.take(200),
                room = record.room.trim().ifBlank { "未填写" }.take(120),
                teacher = record.teacher.trim().ifBlank { "未填写" }.take(120),
                weekday = weekday,
                startSection = start,
                endSection = end,
                startWeek = weeks.min(),
                endWeek = weeks.max(),
                weekMode = WeekMode.CUSTOM,
                customWeeks = weeks,
                credit = credit,
                colorHex = colors.colorFor(record.courseName),
                note = "学校课表导入；来源行：${record.sourceRowNumber}"
            )
        }

        fun result() = SpreadsheetParseResult(courses, issues, records = records)
    }

    private fun ParsedWeekRule.activeWeeks(): Set<Int> = (startWeek..endWeek).filterTo(linkedSetOf()) { week ->
        when (weekMode) {
            WeekMode.EVERY -> true
            WeekMode.ODD -> week % 2 == 1
            WeekMode.EVEN -> week % 2 == 0
            WeekMode.CUSTOM -> week in customWeeks
        }
    }

    private fun shuplSelectionKey(headers: List<String>, row: List<String>): String? {
        val parts = listOf(
            value(row, headers.indexOf("课程代码")).trim(),
            value(row, headers.indexOf("上课班号")).trim(),
            value(row, headers.indexOf("课程名称")).trim()
        )
        if (parts.take(2).any(String::isBlank)) return null
        return parts.filter(String::isNotBlank).joinToString(" / ")
    }

    private fun fields(headers: List<String>, row: List<String>): Map<String, String> {
        val result = linkedMapOf<String, String>()
        headers.forEachIndexed { index, header ->
            val base = header.ifBlank { "列${index + 1}" }
            var key = base
            var suffix = 2
            while (key in result) key = "$base ($suffix)".also { suffix++ }
            result[key] = value(row, index)
        }
        return result
    }

    private fun value(row: List<String>, column: Int): String = row.getOrNull(column).orEmpty()

    private fun weekday(raw: String): Int? = when (raw.trim().removePrefix("星期").removePrefix("周")) {
        "一" -> 1; "二" -> 2; "三" -> 3; "四" -> 4; "五" -> 5; "六" -> 6
        "日", "天" -> 7
        else -> null
    }

    private fun weekdayLabel(weekday: Int): Char = "一二三四五六日"[weekday - 1]
}
