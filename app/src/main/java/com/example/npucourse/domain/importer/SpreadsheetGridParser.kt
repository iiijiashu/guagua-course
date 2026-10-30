package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course

/** Conservative matrix dialect: a name@room line starts a meeting; following lines are
 * labelled teacher/room or a week expression. Unlabelled details require correction. */
internal object SpreadsheetGridParser {
    private data class Address(val row: Int, val col: Int)
    private data class Merge(val start: Address, val end: Address)
    private fun address(raw: String): Address? {
        // 行号放宽到 6 位（与 MAX_ROWS=100_000 的单元格引用一致），避免 A10000 这类合法合并整表拒绝。
        val match = Regex("([A-Z]{1,3})([1-9][0-9]{0,5})").matchEntire(raw) ?: return null
        val col = match.groupValues[1].fold(0) { n, ch -> n * 26 + ch.code - 'A'.code + 1 } - 1
        val row = match.groupValues[2].toInt() - 1
        return Address(row, col).takeIf {
            row < SpreadsheetTimetableParser.MAX_ROWS && col < SpreadsheetTimetableParser.MAX_COLUMNS
        }
    }
    internal fun weekdayOf(raw: String): Int? = weekday(raw)

    internal fun numericPeriodOf(raw: String): IntRange? = period(raw)

    private fun weekday(raw: String): Int? = when (raw.trim().lowercase()) {
        "mon", "monday", "周一", "星期一" -> 1
        "tue", "tues", "tuesday", "周二", "星期二" -> 2
        "wed", "wednesday", "周三", "星期三" -> 3
        "thu", "thur", "thurs", "thursday", "周四", "星期四" -> 4
        "fri", "friday", "周五", "星期五" -> 5
        "sat", "saturday", "周六", "星期六" -> 6
        "sun", "sunday", "周日", "周天", "星期日", "星期天" -> 7
        else -> null
    }
    private fun period(raw: String): IntRange? {
        val m = Regex("(?:第)?\\s*(\\d{1,2})(?:\\s*[-~～至]\\s*(\\d{1,2}))?\\s*(?:节|节次)?").matchEntire(raw.trim()) ?: return null
        val start = m.groupValues[1].toInt()
        val end = m.groupValues[2].toIntOrNull() ?: start
        return (start..end).takeIf { end >= start }
    }

    fun parse(rows: List<List<String>>, rawMerges: List<String>, semesterId: Long, totalWeeks: Int,
              maxSection: Int, selectedWeeks: Set<Int>?): SpreadsheetParseResult {
        val headerRow = rows.take(20).indexOfFirst { row -> row.mapNotNull(::weekday).toSet().size >= 5 }
        if (headerRow < 0) throw SpreadsheetFormatException("未找到课程列表或星期列；请使用含星期、节次的 Excel 课表")
        val days = rows[headerRow].mapIndexedNotNull { col, text -> weekday(text)?.let { col to it } }.toMap()
        if (days.values.toSet().size != days.size) throw SpreadsheetFormatException("星期列重复，请整理为每个星期一列")
        val labelColumns = (0 until days.keys.min()).toList()
        val periodColumn = labelColumns.filter { c -> rows.drop(headerRow + 1).any { period(it.getOrNull(c).orEmpty()) != null } }
            .singleOrNull() ?: throw SpreadsheetFormatException("节次列不明确，请保留一列数字节次（例如 1 或 1-2）")
        val periods = rows.map { period(it.getOrNull(periodColumn).orEmpty()) }
        val merges = rawMerges.map { raw ->
            val parts = raw.split(':')
            val start = parts.getOrNull(0)?.let(::address)
            val end = parts.getOrNull(1)?.let(::address)
            if (parts.size != 2 || start == null || end == null || end.row < start.row || end.col < start.col) {
                throw SpreadsheetFormatException("合并单元格范围无效：$raw")
            }
            Merge(start, end)
        }
        val mergedCells = mutableMapOf<Address, Merge>()
        val overlappingCells = mutableSetOf<Address>()
        var mergedArea = 0
        for (merge in merges) {
            mergedArea += (merge.end.row - merge.start.row + 1) * (merge.end.col - merge.start.col + 1)
            if (mergedArea > 5000 * 64) throw SpreadsheetInputTooLargeException()
            for (r in merge.start.row..merge.end.row) for (c in merge.start.col..merge.end.col) {
                val address = Address(r, c)
                if (mergedCells.put(address, merge) != null) overlappingCells += address
            }
        }
        val courses = mutableListOf<Course>()
        val issues = mutableListOf<SpreadsheetParseIssue>()
        var requiresWeeks = false
        for (r in headerRow + 1 until rows.size) for ((c, day) in days) {
            val text = rows[r].getOrNull(c).orEmpty().trim()
            if (text.isBlank()) continue
            fun issue(message: String) { issues += SpreadsheetParseIssue(r + 1, null, "第${c + 1}列：$message") }
            val address = Address(r, c)
            if (address in overlappingCells) { issue("合并范围重叠，请取消重叠合并"); continue }
            val merge = mergedCells[address]
            if (merge != null && (merge.start != Address(r, c) || merge.start.col != merge.end.col)) {
                issue("课程跨星期合并或合并区域内有额外内容，请拆分"); continue
            }
            val endRow = merge?.end?.row ?: r
            val ranges = (r..endRow).map { periods.getOrNull(it) }
            if (ranges.any { it == null } || ranges.filterNotNull().any { it.first < 1 || it.last > maxSection } ||
                ranges.filterNotNull().zipWithNext().any { (a, b) -> b.first != a.last + 1 }) {
                issue("课程对应的节次缺失、不连续或超出作息范围"); continue
            }
            val blocks = mutableListOf<MutableList<String>>()
            for (line in text.lines().map(String::trim).filter(String::isNotEmpty)) {
                if ('@' in line || '＠' in line) blocks += mutableListOf(line)
                else if (blocks.isEmpty()) blocks += mutableListOf(line)
                else blocks.last() += line
            }
            for (block in blocks) {
                val first = block.first().replace('＠', '@').split('@')
                if (first.size > 2 || first[0].isBlank() || first[0].length > 200 ||
                    first.getOrNull(1)?.isBlank() == true) { issue("请使用“课程名@教室”，每门课程另起一行"); continue }
                val name = first[0].trim()
                var room = first.getOrNull(1)?.trim().orEmpty()
                var teacher = ""
                var rawWeeks: String? = null
                var invalid = false
                for (line in block.drop(1)) {
                    val label = Regex("^(教师|老师|教室|地点|周次|周数)\\s*[:：]\\s*(.+)$").matchEntire(line)
                    when {
                        label != null -> when (label.groupValues[1]) {
                            "教师", "老师" -> if (teacher.isEmpty()) teacher = label.groupValues[2] else invalid = true
                            "教室", "地点" -> if (room.isEmpty()) room = label.groupValues[2] else invalid = true
                            else -> if (rawWeeks == null) rawWeeks = label.groupValues[2] else invalid = true
                        }
                        WeekRuleParser.parse(line) != null || line in listOf("单周", "双周") -> if (rawWeeks == null) rawWeeks = line else invalid = true
                        else -> invalid = true
                    }
                }
                if (invalid || room.length > 120 || teacher.length > 120) { issue("“$name”详情不明确；请标注教师、教室、周次，多门课用课程名@教室分隔"); continue }
                if ((rawWeeks == null || rawWeeks in listOf("单周", "双周")) && selectedWeeks == null) {
                    requiresWeeks = true
                    issues += SpreadsheetParseIssue(r + 1, name, "未给出适用周次，请选择周次后重新预览")
                    continue
                }
                val rule = when (rawWeeks) {
                    null -> WeekRuleParser.parse(WeekRuleParser.formatCustomWeeks(selectedWeeks.orEmpty()))
                    "单周", "双周" -> {
                        val parity = if (rawWeeks == "单周") 1 else 0
                        WeekRuleParser.parse(WeekRuleParser.formatCustomWeeks(selectedWeeks.orEmpty().filter { it % 2 == parity }.toSet()))
                    }
                    else -> WeekRuleParser.parse(rawWeeks)
                }
                if (rule == null || rule.startWeek < 1 || rule.endWeek > totalWeeks) { issue("“$name”周次无效或超出学期范围"); continue }
                courses += Course(semesterId = semesterId, name = name, room = room.ifEmpty { "未填写" }, teacher = teacher.ifEmpty { "未填写" },
                    weekday = day, startSection = ranges.first()!!.first, endSection = ranges.last()!!.last,
                    startWeek = rule.startWeek, endWeek = rule.endWeek, weekMode = rule.weekMode, customWeeks = rule.customWeeks, note = "表格导入")
            }
        }
        if (courses.isEmpty() && issues.isEmpty()) throw SpreadsheetFormatException("工作表中没有可识别的课程")
        return SpreadsheetParseResult(courses, issues, requiresWeekSelection = requiresWeeks)
    }
}
