package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course

/**
 * Matrix dialect of Chinese JW system exports: weekday columns (星期一..日), a row-label
 * column of Chinese numerals (一/二/三..) for period blocks, and cells that stack several
 * meetings separated by line breaks. Each meeting line follows the export field order
 * 课程/课程号/(1-2节)周次/教室/教师/教学班组成/人数/学分/学时, e.g.
 * "物联网通信技术/1903003/(1-2节)1-5周,7-13周/ 3-209/王松/25物联网工程班/30/3.0/48".
 *
 * Cells holding a bare course name (e.g. "大学体育（3）(板块)") inherit the row's most common
 * explicit period range so they can still be imported once the user picks their weeks.
 */
internal object ChineseMatrixGridParser {

    private val periodField = Regex(
        "[(（]\\s*(?:第)?\\s*(\\d{1,2})(?:\\s*[-~～—–]\\s*(\\d{1,2}))?\\s*节[)）](.*)",
        RegexOption.DOT_MATCHES_ALL
    )
    private val chineseNumerals = mapOf(
        "一" to 1, "二" to 2, "三" to 3, "四" to 4, "五" to 5,
        "六" to 6, "七" to 7, "八" to 8, "九" to 9, "十" to 10,
        "十一" to 11, "十二" to 12, "十三" to 13, "十四" to 14, "十五" to 15
    )

    fun applies(rows: List<List<String>>): Boolean {
        val headerRow = headerRowIndex(rows) ?: return false
        val days = weekdayColumns(rows[headerRow])
        if (days.size < 5 || days.values.toSet().size != days.size) return false
        val labelColumns = 0 until days.keys.min()
        val hasNumericPeriodColumn = labelColumns.any { col ->
            rows.drop(headerRow + 1).any { row -> SpreadsheetGridParser.numericPeriodOf(row.getOrNull(col).orEmpty()) != null }
        }
        if (hasNumericPeriodColumn) return false
        return labelColumns.count { col ->
            rows.drop(headerRow + 1).any { row -> numeralOf(row.getOrNull(col).orEmpty()) != null }
        } == 1
    }

    fun parse(
        rows: List<List<String>>,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        selectedWeeks: Set<Int>?
    ): SpreadsheetParseResult {
        val headerRow = headerRowIndex(rows)
            ?: throw SpreadsheetFormatException("未找到星期表头行；请使用含星期一至星期五列的课表")
        val days = weekdayColumns(rows[headerRow])
        val periodColumn = (0 until days.keys.min()).firstOrNull { col ->
            rows.drop(headerRow + 1).any { row -> numeralOf(row.getOrNull(col).orEmpty()) != null }
        } ?: throw SpreadsheetFormatException("节次列不明确，请保留一列中文数字节次（例如 一、二）")

        data class Meeting(
            val row: Int,
            val day: Int,
            val name: String,
            val room: String,
            val teacher: String,
            val credit: Float,
            val explicitPeriods: IntRange?,
            val weeksRaw: String?
        )

        val meetings = mutableListOf<Meeting>()
        val issues = mutableListOf<SpreadsheetParseIssue>()
        for (r in headerRow + 1 until rows.size) {
            val row = rows[r]
            if (row.all(String::isBlank)) continue
            for ((c, day) in days) {
                val text = row.getOrNull(c).orEmpty().trim()
                if (text.isBlank()) continue
                for (line in text.lines().map(String::trim).filter(String::isNotEmpty)) {
                    // 裸“单周/双周”是奇偶标注不是课程名，单独成行时没有可挂靠的课程，直接跳过。
                    if (line in BARE_PARITY_WORDS) continue
                    val fields = line.split('/')
                    val periodIndex = fields.indexOfFirst { periodField.matchEntire(it.trim()) != null }
                    when {
                        periodIndex >= 1 -> {
                            val match = periodField.matchEntire(fields[periodIndex].trim()) ?: continue
                            val start = match.groupValues[1].toIntOrNull()
                            val end = match.groupValues[2].takeIf(String::isNotEmpty)?.toIntOrNull() ?: start
                            // "课程名/课程号/(1-2节)…" — the code is always the field right before
                            // the period field; only join extra fields when the name itself holds "/".
                            val name = (if (periodIndex <= 2) fields[0] else fields.take(periodIndex - 1).joinToString("/"))
                                .trim().take(200)
                            if (name.isBlank() || start == null || end == null) {
                                issues += SpreadsheetParseIssue(r + 1, line.take(30), "课程名称或节次无法识别")
                                continue
                            }
                            meetings += Meeting(
                                row = r,
                                day = day,
                                name = name,
                                room = fields.getOrNull(periodIndex + 1)?.trim().orEmpty().take(120),
                                teacher = fields.getOrNull(periodIndex + 2)?.trim().orEmpty().take(120),
                                credit = fields.getOrNull(fields.size - 2)?.trim()?.toFloatOrNull()?.takeIf { it in 0f..30f } ?: 0f,
                                explicitPeriods = start..end,
                                weeksRaw = match.groupValues[3].trim().ifEmpty { null }
                            )
                        }
                        fields.size == 1 -> meetings += Meeting(
                            row = r,
                            day = day,
                            name = line.take(200),
                            room = "",
                            teacher = "",
                            credit = 0f,
                            explicitPeriods = null,
                            weeksRaw = null
                        )
                        else -> issues += SpreadsheetParseIssue(
                            r + 1, line.take(30),
                            "无法识别的课程描述；期望格式：课程/课程号/(1-2节)周次/教室/教师"
                        )
                    }
                }
            }
        }
        if (meetings.isEmpty() && issues.isEmpty()) {
            throw SpreadsheetFormatException("工作表中没有可识别的课程")
        }

        val rowFallbacks = meetings.filter { it.explicitPeriods != null }
            .groupBy(Meeting::row)
            .mapValues { (_, sameRow) ->
                sameRow.groupBy { it.explicitPeriods!!.first to it.explicitPeriods!!.last }
                    .maxByOrNull { it.value.size }
                    ?.let { it.value.first().explicitPeriods!! }
            }
        val courses = mutableListOf<Course>()
        var requiresWeeks = false
        for (meeting in meetings) {
            val fallback = rowFallbacks[meeting.row]
                ?: numeralOf(rows.getOrNull(meeting.row)?.getOrNull(periodColumn).orEmpty())
                    ?.takeIf { it in 1..6 }
                    ?.let { (2 * it - 1)..(2 * it) }
            val periods = meeting.explicitPeriods ?: fallback
            fun issue(message: String) {
                issues += SpreadsheetParseIssue(meeting.row + 1, meeting.name.take(30), message)
            }
            if (periods == null || periods.first < 1 || periods.last > maxSection) {
                issue("节次无法识别或超出当前作息范围（$maxSection 节）")
                continue
            }
            // 与网格方言对齐：奇偶必须有周次范围才有确定语义；裸“单周/双周”挂起等待选周。
            val parity = meeting.weeksRaw?.let(::bareParity)
            val rule = if (meeting.weeksRaw != null && parity == null) {
                WeekRuleParser.parse(meeting.weeksRaw)?.takeIf {
                    it.startWeek in 1..totalWeeks && it.endWeek in it.startWeek..totalWeeks
                } ?: run {
                    issue("“${meeting.name}”周次“${meeting.weeksRaw}”无法识别或超出当前学期 $totalWeeks 周")
                    null
                }
            } else {
                null
            }
            if (meeting.weeksRaw != null && parity == null && rule == null) continue
            if (rule == null && selectedWeeks == null) {
                requiresWeeks = true
                issue(if (parity == null) "未注明周次，请选择适用周次后重新预览"
                    else "只标注了“${meeting.weeksRaw}”，请选择适用周次后重新预览")
                continue
            }
            val weeks = when {
                rule != null -> rule
                parity != null -> {
                    val parityWeeks = selectedWeeks.orEmpty().filter { it % 2 == parity }.toSet()
                    if (parityWeeks.isEmpty()) {
                        issue("所选周次与“${meeting.weeksRaw}”标注不匹配")
                        continue
                    }
                    WeekRuleParser.parse(WeekRuleParser.formatCustomWeeks(parityWeeks))
                }
                else -> WeekRuleParser.parse(WeekRuleParser.formatCustomWeeks(selectedWeeks.orEmpty()))
            } ?: continue
            courses += Course(
                semesterId = semesterId,
                name = meeting.name,
                room = meeting.room.ifBlank { "未填写" },
                teacher = meeting.teacher.ifBlank { "未填写" },
                weekday = meeting.day,
                startSection = periods.first,
                endSection = periods.last,
                startWeek = weeks.startWeek,
                endWeek = weeks.endWeek,
                weekMode = weeks.weekMode,
                customWeeks = weeks.customWeeks,
                credit = meeting.credit,
                note = "表格导入"
            )
        }
        return SpreadsheetParseResult(courses, issues, requiresWeekSelection = requiresWeeks)
    }

    /** 网格方言认可的裸奇偶词：单周=奇数周，双周=偶数周。 */
    private val BARE_PARITY_WORDS = setOf("单周", "双周")

    private fun bareParity(raw: String): Int? = when (raw.trim()) {
        "单周" -> 1
        "双周" -> 0
        else -> null
    }

    private fun headerRowIndex(rows: List<List<String>>): Int? =
        rows.take(20).indexOfFirst { weekdayColumns(it).size >= 5 }.takeIf { it >= 0 }

    private fun weekdayColumns(row: List<String>): Map<Int, Int> =
        row.mapIndexedNotNull { col, text -> SpreadsheetGridParser.weekdayOf(text)?.let { col to it } }.toMap()

    private fun numeralOf(raw: String): Int? = chineseNumerals[raw.trim()]
}
