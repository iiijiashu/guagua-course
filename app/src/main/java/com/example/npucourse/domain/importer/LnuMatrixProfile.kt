package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseColorPalette
import com.example.npucourse.domain.model.WeekMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Parser for the 99-column weekly matrix published by Liaoning University's Asia Australia Business College. */
object LnuMatrixProfile {
    private const val COLUMN_COUNT = 99
    private const val FIRST_CLASS_COLUMN = 1
    private const val COLUMNS_PER_DAY = 14
    private const val DEPARTMENT = "亚澳商学院"
    private val classHeaders = listOf("思创 CT1") + (1..12).map { it.toString() } + "思创 CT2"
    private val headerRows = listOf(2, 7, 12)
    private val dayNames = listOf("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY")
    private val slots = listOf(
        Slot(3, 1, 1), Slot(4, 2, 2), Slot(5, 3, 3), Slot(6, 4, 4),
        Slot(8, 5, 5), Slot(9, 6, 6), Slot(10, 7, 7), Slot(11, 8, 8),
        Slot(13, 9, 10), Slot(14, 11, 12)
    )
    private val datePattern = Regex("""(?i)^\s*(MONDAY|TUESDAY|WEDNESDAY|THURSDAY|FRIDAY|SATURDAY|SUNDAY)\b.*?([0-3]?\d)\s*([A-Z]{3})\s*$""")
    private val monthDayFormatter = DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d MMM").toFormatter(Locale.ENGLISH)
    private val timePattern = Regex("""(\d{1,2}:\d{2})\s*[-–—]\s*(\d{1,2}:\d{2})""")
    private val roomPattern = Regex("""(?:(博雅楼|博文楼|励行楼|方圆楼|则行楼|博文|励行|方圆|则行)\s*)?(\d{3})(?:\s*[（(][^）)]*[）)])?\s*$""")
    private val sourceYearPattern = Regex("""(20\d{2})年秋季""")

    fun parse(
        rows: List<List<String>>,
        merges: List<String>,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        selectedWeeks: Set<Int>?,
        worksheetNumber: Int,
        options: SpreadsheetParseOptions
    ): SpreadsheetParseResult? {
        if (!matchesProfile(rows, merges)) return null

        val selectedClass = options.selectedClassName?.trim()
        if (selectedClass == null) return result(requiresClassSelection = true)
        val classOffset = classHeaders.indexOf(selectedClass)
        if (classOffset < 0) {
            return result(
                issues = listOf(SpreadsheetParseIssue(3, selectedClass, "所选班级不在辽宁大学源课表的班级列中，请重新选择")),
                requiresClassSelection = true
            )
        }

        val sourceMonthDays = sourceMonthDays(rows)?.takeIf(::areConsecutive) ?: return result(
            issues = listOf(SpreadsheetParseIssue(2, null, "七天日期表头无法确认，未读取课程"))
        )
        val sourceYear = sourceYearPattern.find(rows.cell(0, 1))?.groupValues?.get(1)?.toIntOrNull()
            ?: return result(issues = listOf(SpreadsheetParseIssue(1, null, "工作表标题没有明确学年，未读取课程")))
        val weekResolution = resolveWeek(sourceMonthDays.first(), sourceYear, totalWeeks, selectedWeeks, options)
        if (weekResolution.requiresSelection) {
            return result(issues = weekResolution.issue?.let(::listOf).orEmpty(), requiresWeekSelection = true)
        }
        val week = weekResolution.week ?: return result(issues = listOf(requireNotNull(weekResolution.issue)))
        val monday = weekResolution.monday
        if (monday != null && sourceMonthDays.indices.any { sourceMonthDays[it] != MonthDay.from(monday.plusDays(it.toLong())) }) {
            return result(issues = listOf(SpreadsheetParseIssue(2, null, "日期表头不是连续七天，未读取课程")))
        }

        val mergeRanges = merges.mapNotNull(MergeRange::parse)
        val seenAnchors = mutableSetOf<Cell>()
        val courses = mutableListOf<Course>()
        val records = mutableListOf<ImportedRecord>()
        val issues = mutableListOf<SpreadsheetParseIssue>()
        val colors = CourseColorPalette.Assigner()
        val title = rows.cell(0, 1).trim()
        val footer = rows.cell(15, 0).trim()

        for (dayIndex in 0..6) {
            val selectedColumn = FIRST_CLASS_COLUMN + dayIndex * COLUMNS_PER_DAY + classOffset
            val dayHeader = rows.cell(1, FIRST_CLASS_COLUMN + dayIndex * COLUMNS_PER_DAY).trim()
            for (slot in slots) {
                val selectedCell = Cell(slot.row, selectedColumn)
                val merge = mergeRanges.firstOrNull { selectedCell in it }
                val anchor = merge?.anchor ?: selectedCell
                if (!seenAnchors.add(anchor)) continue
                val raw = rows.cell(anchor.row, anchor.column).trim()
                if (raw.isEmpty()) continue

                val span = sectionSpan(anchor, merge)
                val coordinate = anchor.coordinate()
                val mergeText = merge?.coordinate().orEmpty()
                val rawFields = linkedMapOf(
                    "工作表标题" to title,
                    "日期表头" to dayHeader,
                    "班级表头" to selectedClass,
                    "时间表头" to span?.timeText(rows).orEmpty(),
                    "源单元格" to coordinate,
                    "合并区域" to mergeText,
                    "原始内容" to raw,
                    "页脚说明" to footer
                )
                val parsed = parseCell(raw)
                val parsedDate = monday?.plusDays(dayIndex.toLong())?.toString()
                val invalidMessage = when {
                    merge != null && !merge.isWithinDay(dayIndex) -> "源单元格 $coordinate 的合并区域跨越了不同日期"
                    span == null -> "源单元格 $coordinate 的纵向合并跨越了不连续时间段"
                    span.endSection > maxSection -> "源单元格 $coordinate 使用第 ${span.endSection} 节，超过当前作息的 $maxSection 节"
                    else -> null
                }
                val record = ImportedRecord(
                    sourceWorksheetNumber = worksheetNumber,
                    sourceRowNumber = anchor.row + 1,
                    academicTerm = title,
                    weekText = "第${week}周",
                    dateText = dayHeader,
                    classTime = span?.timeText(rows).orEmpty(),
                    courseName = parsed.name,
                    teacher = parsed.teacher,
                    room = parsed.room,
                    classComposition = selectedClass,
                    teachingClassName = selectedClass,
                    department = DEPARTMENT,
                    rawFields = rawFields,
                    parsedWeek = week,
                    parsedDate = parsedDate,
                    weekday = dayIndex + 1,
                    startSection = span?.startSection,
                    endSection = span?.endSection,
                    status = if (invalidMessage == null) ImportedRecordStatus.SCHEDULED else ImportedRecordStatus.INVALID
                )
                records += record
                if (invalidMessage != null) {
                    issues += SpreadsheetParseIssue(anchor.row + 1, parsed.name, invalidMessage)
                    continue
                }
                val validSpan = requireNotNull(span)
                courses += Course(
                    semesterId = semesterId,
                    name = parsed.name,
                    room = parsed.room.ifBlank { "未填写" },
                    teacher = parsed.teacher.ifBlank { "未填写" },
                    weekday = dayIndex + 1,
                    startSection = validSpan.startSection,
                    endSection = validSpan.endSection,
                    startWeek = week,
                    endWeek = week,
                    weekMode = WeekMode.CUSTOM,
                    customWeeks = setOf(week),
                    colorHex = colors.colorFor(parsed.name),
                    note = "辽宁大学亚澳商学院源单元格 $coordinate；原文：$raw",
                    startTime = validSpan.startTime(rows),
                    endTime = validSpan.endTime(rows)
                )
            }
        }
        return result(courses = courses, issues = issues, records = records)
    }

    private fun matchesProfile(rows: List<List<String>>, merges: List<String>): Boolean {
        if (rows.size < 16 || rows.maxOfOrNull { it.size } != COLUMN_COUNT || merges.isEmpty()) return false
        val title = rows.cell(0, 1)
        if (DEPARTMENT !in title || "Timetable for 2024 Intakes" !in title || "LU Courses" !in title) return false
        if (rows.cell(15, 0).let { "Teaching Weeks:" !in it || DEPARTMENT !in it }) return false
        if (rows.cell(3, 0).trim() != "8:30-9:15" || !rows.cell(13, 0).trim().startsWith("17:45-19:20")) return false
        for (dayIndex in 0..6) {
            val start = FIRST_CLASS_COLUMN + dayIndex * COLUMNS_PER_DAY
            val date = datePattern.matchEntire(rows.cell(1, start)) ?: return false
            if (!date.groupValues[1].equals(dayNames[dayIndex], ignoreCase = true)) return false
            for (headerRow in headerRows) {
                val actual = (0 until COLUMNS_PER_DAY).map { rows.cell(headerRow, start + it).trim() }
                if (headerRow == headerRows.first() && actual != classHeaders) return false
                if (headerRow != headerRows.first() && actual != classHeaders && actual.any { it.isNotEmpty() }) return false
            }
        }
        return true
    }

    private fun sourceMonthDays(rows: List<List<String>>): List<MonthDay>? = (0..6).map { dayIndex ->
        val header = rows.cell(1, FIRST_CLASS_COLUMN + dayIndex * COLUMNS_PER_DAY)
        val match = datePattern.matchEntire(header) ?: return null
        runCatching { MonthDay.parse("${match.groupValues[2]} ${match.groupValues[3]}", monthDayFormatter) }.getOrNull()
            ?: return null
    }

    private fun resolveWeek(
        sourceMonday: MonthDay,
        sourceYear: Int,
        totalWeeks: Int,
        selectedWeeks: Set<Int>?,
        options: SpreadsheetParseOptions
    ): WeekResolution {
        if (selectedWeeks != null && (selectedWeeks.size != 1 || selectedWeeks.single() !in 1..totalWeeks)) {
            return WeekResolution(requiresSelection = true,
                issue = SpreadsheetParseIssue(2, null, "辽宁大学每个工作表只对应一个自然周，请只选择一个周次"))
        }
        val monday = runCatching { sourceMonday.atYear(sourceYear) }.getOrNull()
            ?: return WeekResolution(issue = SpreadsheetParseIssue(2, null, "日期表头无效，无法确认周次"))
        if (monday.dayOfWeek != DayOfWeek.MONDAY) {
            return WeekResolution(issue = SpreadsheetParseIssue(2, null, "源表的周一日期与标题年份不一致，未读取课程"))
        }
        val startMillis = options.semesterStartMillis
        if (startMillis == null) {
            return selectedWeeks?.singleOrNull()?.let { WeekResolution(week = it, monday = monday) }
                ?: WeekResolution(requiresSelection = true)
        }
        val zone = runCatching { ZoneId.of(options.semesterZoneId) }.getOrNull()
            ?: return WeekResolution(issue = SpreadsheetParseIssue(2, null, "目标学期时区无效，无法确认周次"))
        val semesterStart = Instant.ofEpochMilli(startMillis).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(semesterStart, monday)
        if (days < 0 || days % 7L != 0L) {
            return WeekResolution(issue = SpreadsheetParseIssue(2, null, "工作表日期与目标学期起始日不能对应到完整周次"))
        }
        val week = (days / 7L + 1L).toInt()
        if (week !in 1..totalWeeks) {
            return WeekResolution(issue = SpreadsheetParseIssue(2, null, "工作表日期超出目标学期 $totalWeeks 周范围"))
        }
        if (selectedWeeks != null && selectedWeeks.single() != week) {
            return WeekResolution(issue = SpreadsheetParseIssue(2, null, "所选周次与工作表日期对应的第${week}周不一致"))
        }
        return WeekResolution(week = week, monday = monday)
    }

    private fun areConsecutive(days: List<MonthDay>): Boolean = (1999..2004).any { year ->
        val first = runCatching { days.first().atYear(year) }.getOrNull() ?: return@any false
        days.indices.all { days[it] == MonthDay.from(first.plusDays(it.toLong())) }
    }

    private fun sectionSpan(anchor: Cell, merge: MergeRange?): SectionSpan? {
        val minRow = merge?.minRow ?: anchor.row
        val maxRow = merge?.maxRow ?: anchor.row
        val sameBlock = listOf(3..6, 8..11, 13..14).any { minRow in it && maxRow in it }
        if (!sameBlock) return null
        val first = slots.firstOrNull { it.row == minRow } ?: return null
        val last = slots.firstOrNull { it.row == maxRow } ?: return null
        return SectionSpan(first.row, last.row, first.startSection, last.endSection)
    }

    private fun parseCell(raw: String): ParsedCell {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val name = lines.firstOrNull().orEmpty()
        val details = lines.drop(1)
        var room = ""
        var teacher = ""
        for (detail in details) {
            if (detail.contains('周')) continue
            val roomMatch = roomPattern.find(detail)
            if (roomMatch != null && roomMatch.range.last == detail.lastIndex) {
                if (room.isEmpty()) {
                    val building = roomMatch.groupValues[1]
                    room = (if (building.isBlank()) "博文楼" else building) + roomMatch.groupValues[2]
                }
                val beforeRoom = detail.substring(0, roomMatch.range.first).trim()
                if (teacher.isEmpty() && beforeRoom.isNotEmpty()) teacher = beforeRoom
            } else if (teacher.isEmpty()) {
                teacher = detail
            }
        }
        return ParsedCell(name = name, teacher = teacher, room = room)
    }

    private fun result(
        courses: List<Course> = emptyList(),
        issues: List<SpreadsheetParseIssue> = emptyList(),
        records: List<ImportedRecord> = emptyList(),
        requiresWeekSelection: Boolean = false,
        requiresClassSelection: Boolean = false
    ) = SpreadsheetParseResult(
        courses = courses,
        issues = issues,
        requiresWeekSelection = requiresWeekSelection,
        records = records,
        availableClasses = classHeaders,
        availableDepartments = listOf(DEPARTMENT),
        requiresClassSelection = requiresClassSelection
    )

    private fun List<List<String>>.cell(row: Int, column: Int): String = getOrNull(row)?.getOrNull(column).orEmpty()

    private data class Slot(val row: Int, val startSection: Int, val endSection: Int)
    private data class Cell(val row: Int, val column: Int) {
        fun coordinate(): String = columnName(column) + (row + 1)
    }
    private data class MergeRange(val minRow: Int, val minColumn: Int, val maxRow: Int, val maxColumn: Int) {
        val anchor get() = Cell(minRow, minColumn)
        operator fun contains(cell: Cell) = cell.row in minRow..maxRow && cell.column in minColumn..maxColumn
        fun coordinate() = "${Cell(minRow, minColumn).coordinate()}:${Cell(maxRow, maxColumn).coordinate()}"
        fun isWithinDay(dayIndex: Int): Boolean {
            val first = FIRST_CLASS_COLUMN + dayIndex * COLUMNS_PER_DAY
            return minColumn >= first && maxColumn < first + COLUMNS_PER_DAY
        }

        companion object {
            private val pattern = Regex("""^\$?([A-Za-z]+)\$?(\d+):\$?([A-Za-z]+)\$?(\d+)$""")
            fun parse(raw: String): MergeRange? {
                val match = pattern.matchEntire(raw.trim()) ?: return null
                val minColumn = columnIndex(match.groupValues[1]) ?: return null
                val minRow = match.groupValues[2].toIntOrNull()?.minus(1) ?: return null
                val maxColumn = columnIndex(match.groupValues[3]) ?: return null
                val maxRow = match.groupValues[4].toIntOrNull()?.minus(1) ?: return null
                if (minRow < 0 || minColumn < 0 || maxRow < minRow || maxColumn < minColumn) return null
                return MergeRange(minRow, minColumn, maxRow, maxColumn)
            }
        }
    }
    private data class SectionSpan(val firstRow: Int, val lastRow: Int, val startSection: Int, val endSection: Int) {
        fun timeText(rows: List<List<String>>) = (firstRow..lastRow).map { rows.cell(it, 0).lineSequence().first().trim() }
            .filter { it.isNotEmpty() }.joinToString(" / ")
        fun startTime(rows: List<List<String>>) = timePattern.find(rows.cell(firstRow, 0))?.groupValues?.get(1)
        fun endTime(rows: List<List<String>>) = timePattern.find(rows.cell(lastRow, 0))?.groupValues?.get(2)
    }
    private data class ParsedCell(val name: String, val teacher: String, val room: String)
    private data class WeekResolution(
        val week: Int? = null,
        val monday: LocalDate? = null,
        val requiresSelection: Boolean = false,
        val issue: SpreadsheetParseIssue? = null
    )

    private fun columnName(index: Int): String {
        var value = index + 1
        val result = StringBuilder()
        while (value > 0) {
            val remainder = (value - 1) % 26
            result.append(('A'.code + remainder).toChar())
            value = (value - 1) / 26
        }
        return result.reverse().toString()
    }

    private fun columnIndex(name: String): Int? {
        var result = 0
        for (character in name.uppercase(Locale.ROOT)) {
            if (character !in 'A'..'Z') return null
            result = result * 26 + (character - 'A' + 1)
            if (result > COLUMN_COUNT) return null
        }
        return result - 1
    }
}
