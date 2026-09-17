package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseColorPalette
import com.example.npucourse.domain.model.WeekMode

/** Repeated class blocks in the official 承德医学院 class workbook, not a generic matrix parser. */
object CdmcMatrixProfile {
    private val title = Regex("^承德医学院\\s+(.+?)\\s+班级课表$")
    private val teacherLine = Regex("^\\[([^\\n]*)]$")
    private val timeLine = Regex("^[（(](.*?)\\[(\\d{1,2})-(\\d{1,2})节][）)]$")
    private val unitLabel = Regex("^(?:I|II|III|IV|V|VI|VII|VIII|IX|X)单元$")

    @Suppress("UNUSED_PARAMETER")
    fun parse(
        rows: List<List<String>>, merges: List<String>, semesterId: Long, totalWeeks: Int,
        maxSection: Int, selectedWeeks: Set<Int>?, worksheetNumber: Int,
        options: SpreadsheetParseOptions
    ): SpreadsheetParseResult? {
        val starts = rows.mapIndexedNotNull { index, row ->
            title.matchEntire(row.firstOrNull().orEmpty().trim())?.let { index to it.groupValues[1] }
        }
        if (starts.isEmpty()) return null
        val classes = starts.map { it.second }.distinct()
        if (rows.size > 50_000 || starts.size > 5_000) return SpreadsheetParseResult(emptyList(),
            listOf(SpreadsheetParseIssue(1, null, "承德医学院班级课表超过读取上限。")))
        val selected = options.selectedClassName
        if (selected == null || selected !in classes) return SpreadsheetParseResult(
            emptyList(), if (selected == null) emptyList() else listOf(SpreadsheetParseIssue(1, null, "未找到所选班级，请重新选择。")),
            availableClasses = classes, requiresClassSelection = true
        )
        val records = mutableListOf<ImportedRecord>()
        val courses = mutableListOf<Course>()
        val issues = mutableListOf<SpreadsheetParseIssue>()
        val colors = CourseColorPalette.Assigner()
        var requiresWeeks = false
        fun invalid(record: ImportedRecord, message: String) {
            records += record.copy(status = ImportedRecordStatus.INVALID)
            issues += SpreadsheetParseIssue(record.sourceRowNumber, record.courseName, message)
        }
        for ((blockIndex, entry) in starts.withIndex()) {
            val (start, className) = entry
            if (className != selected) continue
            val end = starts.getOrNull(blockIndex + 1)?.first ?: rows.size
            val block = rows.subList(start, end)
            val headerOffset = block.take(5).indexOfFirst { row ->
                (1..7).all { col -> weekday(row.getOrNull(col).orEmpty()) == col }
            }
            if (headerOffset < 0) {
                issues += SpreadsheetParseIssue(start + 1, null, "所选班级的星期表头不完整，未猜测列位置。")
                continue
            }
            val header = start + headerOffset
            val meta = block.take(headerOffset).flatten().firstOrNull { it.contains("学年学期") }.orEmpty()
            val term = Regex("学年学期[:：]\\s*([0-9-]+)").find(meta)?.groupValues?.get(1).orEmpty()
            val remarks = block.filter { it.firstOrNull().orEmpty().trim().startsWith("备注") }
                .flatMap { it.drop(1) }.filter(String::isNotBlank).joinToString("\n")
            for (r in header + 1 until end) {
                val row = rows[r]
                if (!unitLabel.matches(row.firstOrNull().orEmpty().trim())) continue
                for (c in 1..7) {
                    val original = row.getOrNull(c).orEmpty().trim()
                    if (original.isBlank()) continue
                    val raw = linkedMapOf(
                        "课表标题" to rows[start].firstOrNull().orEmpty(), "学期与班级信息" to meta,
                        "课表备注" to remarks, "时段标识" to row.firstOrNull().orEmpty(),
                        "原始单元格" to original, "源单元格" to "${('A'.code + c).toChar()}${r + 1}"
                    ).apply { for (day in 1..7) put(rows[header].getOrNull(day).orEmpty(), row.getOrNull(day).orEmpty()) }
                    fun base(name: String) = ImportedRecord(
                        sourceWorksheetNumber = worksheetNumber, sourceRowNumber = r + 1,
                        academicTerm = term, courseName = name, classComposition = className,
                        teachingClassName = className, content = remarks, rawFields = raw,
                        weekday = c, status = ImportedRecordStatus.UNSCHEDULED
                    )
                    val lines = original.lines().map(String::trim).filter(String::isNotBlank)
                    var offset = 0
                    while (offset < lines.size) {
                        val name = lines[offset]
                        val teacher = lines.getOrNull(offset + 1)?.let(teacherLine::matchEntire)
                        val time = lines.getOrNull(offset + 2)?.let(timeLine::matchEntire)
                        if (teacher == null || time == null) {
                            invalid(base(lines.drop(offset).joinToString("\n")), "课程格不符合“课程/教师/周次节次/教室”结构，已保留原文，未按单元编号猜测节次。")
                            break
                        }
                        // A missing room is allowed, but must not consume the next course's name.
                        val nextIsCourse = lines.getOrNull(offset + 4)?.let(teacherLine::matches) == true &&
                            lines.getOrNull(offset + 5)?.let(timeLine::matches) == true
                        val room = if (nextIsCourse) "" else lines.getOrNull(offset + 3).orEmpty()
                        offset += if (nextIsCourse || offset + 3 >= lines.size) 3 else 4
                        val weekText = time.groupValues[1]
                        val first = time.groupValues[2].toInt()
                        val last = time.groupValues[3].toInt()
                        val record = base(name).copy(teacher = teacher.groupValues[1], room = room,
                            weekText = weekText, classTime = "${rows[header][c]} $first-$last 节",
                            startSection = first, endSection = last)
                        if (first !in 1..maxSection || last !in first..maxSection) {
                            invalid(record, "课程明确节次超出当前作息范围。"); continue
                        }
                        if (weekText.isBlank() && selectedWeeks == null) {
                            requiresWeeks = true
                            invalid(record, "课程未填写周次，请选择适用周次。"); continue
                        }
                        val rule = WeekRuleParser.parse(weekText.ifBlank { WeekRuleParser.formatCustomWeeks(selectedWeeks.orEmpty()) })
                        if (rule == null || rule.startWeek !in 1..totalWeeks || rule.endWeek !in rule.startWeek..totalWeeks) {
                            invalid(record, "课程周次无法识别，或超出当前学期。"); continue
                        }
                        val active = (rule.startWeek..rule.endWeek).filterTo(linkedSetOf()) {
                            when (rule.weekMode) {
                                WeekMode.EVERY -> true; WeekMode.ODD -> it % 2 != 0; WeekMode.EVEN -> it % 2 == 0
                                WeekMode.CUSTOM -> it in rule.customWeeks
                            }
                        }
                        records += record.copy(status = ImportedRecordStatus.SCHEDULED, parsedWeeks = active,
                            parsedStartWeek = rule.startWeek, parsedEndWeek = rule.endWeek, parsedWeekMode = rule.weekMode)
                        courses += Course(semesterId = semesterId, name = name, teacher = record.teacher, room = room,
                            weekday = c, startSection = first, endSection = last, startWeek = rule.startWeek,
                            endWeek = rule.endWeek, weekMode = rule.weekMode, customWeeks = rule.customWeeks,
                            colorHex = colors.colorFor(name), note = "承德医学院 $className 班级课表\n$remarks")
                    }
                }
            }
        }
        return SpreadsheetParseResult(courses, issues, records = records, availableClasses = classes,
            requiresWeekSelection = requiresWeeks)
    }

    private fun weekday(value: String): Int? = when (value.trim()) {
        "星期一" -> 1; "星期二" -> 2; "星期三" -> 3; "星期四" -> 4
        "星期五" -> 5; "星期六" -> 6; "星期日", "星期天" -> 7; else -> null
    }
}
