package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.CourseColorPalette
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoUnit
import java.util.Locale

data class LnuWorkbookSheet(
    val worksheetNumber: Int,
    val rows: List<List<String>>,
    val merges: List<String>
)

/** Aggregates the thirteen weekly LNU snapshots before the semester-wide replacement is previewed. */
object LnuWorkbookProfile {
    private const val EXPECTED_SHEET_COUNT = 13
    private val sourceYearPattern = Regex("""(20\d{2})年秋季""")
    private val mondayPattern = Regex("""(?i)^\s*MONDAY\b.*?([0-3]?\d)\s*([A-Z]{3})\s*$""")
    private val sourceDateFormatter = DateTimeFormatterBuilder().parseCaseInsensitive()
        .appendPattern("d MMM uuuu").toFormatter(Locale.ENGLISH)

    fun parse(
        sheets: List<LnuWorkbookSheet>,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        selectedWeeks: Set<Int>?,
        options: SpreadsheetParseOptions
    ): SpreadsheetParseResult? {
        if (sheets.isEmpty()) return null
        val probes = sheets.map { sheet ->
            LnuMatrixProfile.parse(sheet.rows, sheet.merges, semesterId, totalWeeks, maxSection,
                null, sheet.worksheetNumber, options.copy(selectedClassName = null, selectedDepartment = null))
        }
        val recognized = probes.mapIndexedNotNull { index, result -> result?.let { index to it } }
        if (recognized.isEmpty()) return null
        val template = recognized.first().second
        val worksheetNumbers = sheets.map { it.worksheetNumber }
        if (recognized.size != sheets.size) {
            val unrecognized = sheets.indices.filter { probes[it] == null }.map { sheets[it].worksheetNumber }
            fail("辽宁大学周课表中第 ${unrecognized.joinToString()} 个工作表格式不一致，未执行单页替换")
        }
        if (sheets.size != EXPECTED_SHEET_COUNT || worksheetNumbers != (1..EXPECTED_SHEET_COUNT).toList()) {
            fail("辽宁大学样本应包含连续编号的 $EXPECTED_SHEET_COUNT 个周工作表，当前为 ${worksheetNumbers.joinToString()}")
        }

        val mondays = sheets.map { sourceMonday(it.rows)
            ?: fail("第 ${it.worksheetNumber} 个工作表没有可验证的标题年份或周一日期") }
        if (mondays.distinct().size != mondays.size || mondays.zipWithNext().any { (first, second) ->
                ChronoUnit.DAYS.between(first, second) != 7L
            }) {
            fail("辽宁大学各工作表的周一日期不唯一或不是连续周，未合并课表")
        }
        val expectedWeeks = resolveWeeks(mondays, totalWeeks, selectedWeeks, options)
            ?: if (options.semesterStartMillis == null) return SpreadsheetParseResult(
                courses = emptyList(),
                issues = listOf(SpreadsheetParseIssue(2, null,
                    "无法把 13 个周工作表对应到目标学期；请设置正确的学期开始日期，或明确选择连续 13 周")),
                requiresWeekSelection = true,
                availableWorksheetNumbers = worksheetNumbers,
                records = emptyList(),
                availableClasses = template.availableClasses,
                availableDepartments = template.availableDepartments,
                requiresClassSelection = false
            ) else fail("辽宁大学各工作表日期无法映射到目标学期的连续周次")

        if (options.selectedClassName.isNullOrBlank()) {
            return template.copy(
                availableWorksheetNumbers = worksheetNumbers,
                requiresWorksheetSelection = false,
                requiresClassSelection = true
            )
        }

        val parsed = sheets.mapIndexed { index, sheet ->
            LnuMatrixProfile.parse(sheet.rows, sheet.merges, semesterId, totalWeeks, maxSection,
                setOf(expectedWeeks[index]), sheet.worksheetNumber, options)
                ?: fail("第 ${sheet.worksheetNumber} 个工作表在班级选择后不再匹配辽宁大学格式，未执行单页替换")
        }
        if (parsed.any { it.requiresClassSelection }) {
            return SpreadsheetParseResult(
                courses = emptyList(),
                issues = parsed.flatMap { it.issues }.distinct(),
                availableWorksheetNumbers = worksheetNumbers,
                records = emptyList(),
                availableClasses = template.availableClasses,
                availableDepartments = template.availableDepartments,
                requiresClassSelection = true
            )
        }
        if (parsed.any { it.requiresWeekSelection }) {
            fail("辽宁大学周课表的周次仍有歧义，未执行单页替换")
        }

        val colors = CourseColorPalette.Assigner()
        val courses = parsed.flatMap { it.courses }.map { course ->
            course.copy(colorHex = colors.colorFor(course.name))
        }
        return SpreadsheetParseResult(
            courses = courses,
            issues = parsed.flatMap { it.issues },
            availableWorksheetNumbers = worksheetNumbers,
            requiresWorksheetSelection = false,
            records = parsed.flatMap { it.records },
            availableClasses = template.availableClasses,
            availableDepartments = template.availableDepartments,
            requiresClassSelection = false
        )
    }

    private fun sourceMonday(rows: List<List<String>>): LocalDate? {
        val title = rows.getOrNull(0)?.getOrNull(1).orEmpty()
        val year = sourceYearPattern.find(title)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val mondayHeader = rows.getOrNull(1)?.getOrNull(1).orEmpty()
        val date = mondayPattern.matchEntire(mondayHeader) ?: return null
        val monday = runCatching {
            LocalDate.parse("${date.groupValues[1]} ${date.groupValues[2]} $year", sourceDateFormatter)
        }.getOrNull() ?: return null
        return monday.takeIf { it.dayOfWeek == DayOfWeek.MONDAY }
    }

    private fun resolveWeeks(
        mondays: List<LocalDate>,
        totalWeeks: Int,
        selectedWeeks: Set<Int>?,
        options: SpreadsheetParseOptions
    ): List<Int>? {
        val startMillis = options.semesterStartMillis
        if (startMillis == null) {
            val explicit = selectedWeeks?.sorted() ?: return null
            return explicit.takeIf { it.size == mondays.size && it.all { week -> week in 1..totalWeeks } &&
                it.zipWithNext().all { (first, second) -> second - first == 1 } }
        }
        val zone = runCatching { ZoneId.of(options.semesterZoneId) }.getOrNull() ?: return null
        val semesterStart = Instant.ofEpochMilli(startMillis).atZone(zone).toLocalDate()
        val weeks = mondays.map { monday ->
            val days = ChronoUnit.DAYS.between(semesterStart, monday)
            if (days < 0 || days % 7L != 0L) return null
            (days / 7L + 1L).toInt()
        }
        if (weeks.any { it !in 1..totalWeeks } || weeks.distinct().size != weeks.size ||
            weeks.zipWithNext().any { (first, second) -> second - first != 1 }) return null
        if (selectedWeeks != null && selectedWeeks != weeks.toSet()) return null
        return weeks
    }

    private fun fail(message: String): Nothing = throw SpreadsheetFormatException(message)
}
