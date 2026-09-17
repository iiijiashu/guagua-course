package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseColorPalette
import java.time.LocalTime

/** Baoding personal timetable export; deliberately separate from the NCEPU MBA workbook. */
internal object NcepuPersonalTimetableProfile {
    private val code = Regex("(?<![A-Za-z0-9])([A-Za-z]?\\d{6,}-\\d+)(?=\\s)")
    private val blockLabel = Regex("^第([一二三四五六七八九十]|\\d{1,2})大节(?:\\s+([\\s\\S]+))?$")
    private val clockRange = Regex("^(\\d{1,2}:\\d{2})\\s*[-—–~～至]\\s*(\\d{1,2}:\\d{2})$")
    private val sections = Regex("\\[(\\d{1,2})\\s*[-—–~～至]\\s*(\\d{1,2})]\\s*节\\s*$")
    private val weekField = Regex("(?:^|\\s)([0-9][0-9\\s,，、;；\\-—–~～至单双]*?)\\s*[\\[(（]周[\\])）]")
    private val classroomTag = Regex("[（(]课堂派[^()（）\\r\\n]*[）)]")
    private val remarkLabel = Regex("(?:备注|无课表课程)\\s*[:：]")

    private data class Block(val first: Int, val last: Int, val startTime: String?, val endTime: String?)
    private data class Merge(val row: Int, val col: Int, val endRow: Int, val endCol: Int)

    fun parse(rows: List<List<String>>, rawMerges: List<String>, semesterId: Long, totalWeeks: Int,
        maxSection: Int, worksheetNumber: Int): SpreadsheetParseResult? {
        val title = rows.take(3).flatten().firstOrNull {
            it.contains("华北电力大学") && it.contains("学生个人课表")
        } ?: return null
        val courses = mutableListOf<Course>()
        val records = mutableListOf<ImportedRecord>()
        val issues = mutableListOf<SpreadsheetParseIssue>()
        fun result() = SpreadsheetParseResult(courses, issues, records = records, sourceSchoolId = "ncepu")
        if (rows.size > 500 || rawMerges.size > 2_000) {
            issues += SpreadsheetParseIssue(1, null, "华北电力个人课表超过读取上限。")
            return result()
        }
        val merges = rawMerges.map { merge(it) }
        if (merges.any { it == null }) {
            issues += SpreadsheetParseIssue(1, null, "个人课表合并范围无效，请核对源文件。")
            return result()
        }
        val validMerges = merges.filterNotNull()
        val header = rows.take(20).indexOfFirst { row -> row.mapNotNull(SpreadsheetGridParser::weekdayOf).toSet().size >= 5 }
        if (header < 0) {
            issues += SpreadsheetParseIssue(1, null, "华北电力个人课表缺少完整星期表头。")
            return result()
        }
        val days = rows[header].mapIndexedNotNull { c, value -> SpreadsheetGridParser.weekdayOf(value)?.let { c to it } }.toMap()
        if (days.size != days.values.toSet().size || days.keys.min() != 1) {
            issues += SpreadsheetParseIssue(header + 1, null, "华北电力个人课表星期列重复或位置不明确。")
            return result()
        }
        val term = rows.take(header).flatten().firstNotNullOfOrNull {
            Regex("学年学期\\s*[:：]\\s*(\\d{4}-\\d{4}-[12])").find(it)?.groupValues?.get(1)
        }.orEmpty()
        val colors = CourseColorPalette.Assigner()
        fun base(row: Int, col: Int, original: String, name: String = "") = ImportedRecord(
            sourceWorksheetNumber = worksheetNumber, sourceRowNumber = row + 1, academicTerm = term,
            courseName = name, content = original, status = ImportedRecordStatus.UNSCHEDULED,
            rawFields = linkedMapOf("课表标题" to title, "时段标识" to rows[row].firstOrNull().orEmpty(),
                "源单元格" to "${('A'.code + col).toChar()}${row + 1}", "原始单元格" to original))
        fun invalid(record: ImportedRecord, message: String) {
            records += record.copy(status = ImportedRecordStatus.INVALID, warnings = listOf(message))
            issues += SpreadsheetParseIssue(record.sourceRowNumber, record.courseName.ifBlank { null }, message)
        }

        for (r in header + 1 until rows.size) {
            val row = rows[r]
            if (row.all(String::isBlank)) continue
            val label = row.firstOrNull().orEmpty().trim()
            if (label.startsWith("备注") || label.startsWith("无课表课程")) {
                // Keep every remark, including practice weeks without an actual time slot.
                for ((c, value) in row.withIndex()) {
                    if (value.isBlank()) continue
                    for (part in value.split(remarkLabel).filter(String::isNotBlank)) {
                        val starts = code.findAll(part).toList()
                        if (starts.isEmpty()) {
                            val text = part.trim().trim(';', '；').trim()
                            if (text.isNotEmpty()) records += base(r, c, text, "课表备注")
                            continue
                        }
                        val prefix = part.substring(0, starts.first().range.first).trim().trim(';', '；').trim()
                        if (prefix.isNotEmpty()) records += base(r, c, prefix, "课表备注")
                        for ((i, match) in starts.withIndex()) {
                            val text = part.substring(match.range.first, starts.getOrNull(i + 1)?.range?.first ?: part.length)
                                .trim().trim(';', '；').trim()
                            val description = text.removePrefix(match.value).trim()
                            records += base(r, c, text, description).copy(
                                rawFields = base(r, c, text).rawFields + ("课程号" to match.value),
                                warnings = listOf("未提供明确上课时间，已保留原文，未排入课表。"))
                        }
                    }
                }
                continue
            }
            val block = parseBlock(label)
            if (block == null) {
                invalid(base(r, 0, row.joinToString("\n")), "大节或上课时刻无法识别，已保留该行，未猜测节次。")
                continue
            }
            // Non-weekday columns must not quietly discard an extra meeting.
            for (c in 1 until row.size) if (c !in days && row[c].isNotBlank()) {
                invalid(base(r, c, row[c]), "课程所在列没有明确星期，已保留原文。")
            }
            for ((c, day) in days) {
                val original = row.getOrNull(c).orEmpty().trim()
                if (original.isBlank()) continue
                val covering = validMerges.filter { r in it.row..it.endRow && c in it.col..it.endCol }
                if (covering.size > 1 || covering.any { it.row != it.endRow || it.col != it.endCol }) {
                    invalid(base(r, c, original), "课程跨星期、跨大节或重叠合并，无法确定排课位置。")
                    continue
                }
                val starts = code.findAll(original).toList()
                if (starts.isEmpty()) {
                    invalid(base(r, c, original), "课程格缺少课程号，无法确定课程边界。")
                    continue
                }
                if (original.substring(0, starts.first().range.first).isNotBlank()) {
                    invalid(base(r, c, original.substring(0, starts.first().range.first)), "课程号之前存在无法识别的内容。")
                }
                for ((i, match) in starts.withIndex()) {
                    val text = original.substring(match.range.first, starts.getOrNull(i + 1)?.range?.first ?: original.length).trim()
                    var record = base(r, c, original).copy(weekday = day, content = text,
                        rawFields = base(r, c, original).rawFields + mapOf("课程号" to match.value, "课程块" to text))
                    val body = text.removePrefix(match.value).replace(classroomTag, " ").trim()
                    val period = sections.find(body)
                    val week = weekField.findAll(body).toList().singleOrNull()
                    if (period == null || week == null || week.range.last >= period.range.first) {
                        invalid(record, "课程格缺少明确周次或 [01-02]节 等节次，已保留原文。")
                        continue
                    }
                    val heading = body.substring(0, week.range.first).trim()
                    val headingLines = heading.lines().map(String::trim).filter(String::isNotBlank)
                    // Exported cells retain field lines; spaces inside a multi-teacher line are meaningful.
                    // For the compact print form, commas bind the teacher list into one token.
                    val fields = if (headingLines.size >= 2) headingLines else
                        heading.replace(Regex("\\s*([,，、])\\s*"), "$1").split(Regex("\\s+"))
                    val room = body.substring(week.range.last + 1, period.range.first).trim().lines().joinToString("") { it.trim() }
                    if (fields.size < 2 || room.isBlank() || Regex("[\\[(（]周[\\])）]").containsMatchIn(room)) {
                        invalid(record, "课程名、教师或教室不完整，已保留原文。")
                        continue
                    }
                    val name = fields.dropLast(1).joinToString(if (headingLines.size >= 2) "" else " ")
                    val teacher = fields.last()
                    val first = period.groupValues[1].toInt()
                    val last = period.groupValues[2].toInt()
                    val weekText = week.groupValues[1].trim()
                    record = record.copy(courseName = name, teacher = teacher, room = room, weekText = weekText,
                        classTime = "${rows[header][c]} $first-$last 节", startSection = first, endSection = last)
                    if (name.length > 200 || teacher.length > 120 || room.length > 120) {
                        invalid(record, "课程字段超过长度限制。"); continue
                    }
                    if (first !in 1..maxSection || last !in first..maxSection) {
                        invalid(record, "课程明确节次超出当前作息范围。"); continue
                    }
                    if (first != block.first || last != block.last) {
                        invalid(record, "课程明确节次与所在大节冲突，请核对源课表。"); continue
                    }
                    val rule = WeekRuleParser.parse(weekText)
                    if (rule == null || rule.startWeek !in 1..totalWeeks || rule.endWeek !in rule.startWeek..totalWeeks) {
                        invalid(record, "课程周次无法识别，或超出当前学期。"); continue
                    }
                    val course = Course(semesterId = semesterId, name = name, teacher = teacher, room = room,
                        weekday = day, startSection = first, endSection = last, startWeek = rule.startWeek,
                        endWeek = rule.endWeek, weekMode = rule.weekMode, customWeeks = rule.customWeeks,
                        startTime = block.startTime, endTime = block.endTime, colorHex = colors.colorFor(name),
                        note = "华北电力大学个人课表\n$text")
                    courses += course
                    records += record.copy(status = ImportedRecordStatus.SCHEDULED,
                        parsedWeeks = (rule.startWeek..rule.endWeek).filter(course::isActiveInWeek).toSet(),
                        parsedStartWeek = rule.startWeek, parsedEndWeek = rule.endWeek, parsedWeekMode = rule.weekMode)
                }
            }
        }
        if (courses.isEmpty() && records.isEmpty() && issues.isEmpty()) {
            issues += SpreadsheetParseIssue(header + 1, null, "个人课表中没有可识别的课程。")
        }
        return result()
    }

    private fun merge(raw: String): Merge? {
        val match = Regex("^([A-Z]{1,3})([1-9]\\d{0,5}):([A-Z]{1,3})([1-9]\\d{0,5})$").matchEntire(raw) ?: return null
        fun column(text: String) = text.fold(0) { value, ch -> value * 26 + ch.code - 'A'.code + 1 } - 1
        val r = match.groupValues[2].toInt() - 1
        val c = column(match.groupValues[1])
        val endRow = match.groupValues[4].toInt() - 1
        val endCol = column(match.groupValues[3])
        return Merge(r, c, endRow, endCol).takeIf { endRow >= r && endCol >= c &&
            endRow < SpreadsheetTimetableParser.MAX_ROWS && endCol < SpreadsheetTimetableParser.MAX_COLUMNS }
    }

    private fun parseBlock(label: String): Block? {
        val match = blockLabel.matchEntire(label) ?: return null
        val number = match.groupValues[1].toIntOrNull()
            ?: ("一二三四五六七八九十".indexOf(match.groupValues[1]) + 1)
        if (number !in 1..16) return null
        val time = match.groupValues[2].trim()
        if (time.isEmpty()) return Block(number * 2 - 1, number * 2, null, null)
        val clocks = clockRange.matchEntire(time) ?: return null
        fun clock(raw: String): LocalTime? = runCatching {
            val fields = raw.split(':')
            LocalTime.of(fields[0].toInt(), fields[1].toInt())
        }.getOrNull()
        val start = clock(clocks.groupValues[1]) ?: return null
        val end = clock(clocks.groupValues[2]) ?: return null
        if (end <= start) return null
        return Block(number * 2 - 1, number * 2, start.toString(), end.toString())
    }
}
