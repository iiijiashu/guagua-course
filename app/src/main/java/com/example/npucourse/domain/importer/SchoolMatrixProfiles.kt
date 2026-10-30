package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseColorPalette
import com.example.npucourse.domain.model.WeekMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.math.BigDecimal
import java.math.RoundingMode

/** Narrow profiles grounded in the published PKU and NCEPU workbooks; no generic cell guessing. */
object SchoolMatrixProfiles {
    fun parse(
        rows: List<List<String>>, merges: List<String>, semesterId: Long, totalWeeks: Int,
        maxSection: Int, selectedWeeks: Set<Int>?, worksheetNumber: Int,
        options: SpreadsheetParseOptions
    ): SpreadsheetParseResult? {
        val header = rows.take(10).indexOfFirst { row ->
            row.contains("执行计划编号") && row.contains("课程号") && row.contains("课程名称") &&
                row.contains("周数") && row.contains("星期一") && row.contains("星期六")
        }
        val title = rows.take(3).flatten().firstOrNull { it.contains("春季学期本科课表") }
        if (header >= 0 && title != null) {
            if (rows.size > 2_000 || merges.size > 10_000) return tooLarge()
            return parsePku(rows, mergeRanges(merges), header, title, semesterId,
                totalWeeks, maxSection, selectedWeeks, worksheetNumber, options).copy(sourceSchoolId = "pku")
        }
        val mbaTitle = rows.take(2).flatten().firstOrNull {
            Regex("20\\d{2}\\s*[-—]\\s*20\\d{2}第一学期MBA20\\d{2}级集中班课表").containsMatchIn(it)
        }
        val mbaHeader = rows.take(5).indexOfFirst { row ->
            row.take(4) == listOf("周次", "星期", "日期", "第一节") &&
                row.getOrNull(11) == "第九节" && row.getOrNull(12) == "教室"
        }
        if (mbaTitle != null && mbaHeader >= 0) {
            if (rows.size > 500 || merges.size > 2_000) return tooLarge()
            return parseMba(rows, mergeRanges(merges), mbaHeader, mbaTitle, semesterId,
                totalWeeks, maxSection, worksheetNumber, options).copy(sourceSchoolId = "ncepu")
        }
        return null
    }

    private fun tooLarge() = SpreadsheetParseResult(emptyList(), listOf(
        SpreadsheetParseIssue(1, null, "已识别学校矩阵格式，但表格超过该格式的读取上限。")
    ))

    private fun parsePku(
        rows: List<List<String>>, merges: List<Merge>, header: Int, title: String,
        semesterId: Long, totalWeeks: Int, maxSection: Int, selectedWeeks: Set<Int>?,
        sheet: Int, options: SpreadsheetParseOptions
    ): SpreadsheetParseResult {
        val columns = rows[header]
        fun col(name: String) = columns.indexOf(name)
        val nameCol = col("课程名称")
        val weekCol = col("周数")
        val classCol = col("班号")
        // 星期日列存在时同样参与解析；表头识别仍要求星期一~星期六齐全，避免误判面扩大。
        val days = (1..7).map { col("星期" + "一二三四五六日"[it - 1]) to it }
        val output = Output(semesterId)
        var requiresWeeks = false
        for (r in header + 1 until rows.size) {
            val row = rows[r]
            val name = value(row, nameCol).trim()
            if (name.isBlank()) continue
            val className = mergedValue(rows, merges, r, classCol).trim()
            if (options.selectedClassName != null && className != options.selectedClassName) continue
            val rawWeeks = value(row, weekCol)
            val raw = fields(columns, row)
            val base = ImportedRecord(
                sourceWorksheetNumber = sheet, sourceRowNumber = r + 1, academicTerm = title,
                weekText = rawWeeks, courseName = name, teacher = value(row, col("任课教师")),
                room = value(row, col("上课教室")), teachingClassName = className,
                content = value(row, col("备注")), rawFields = raw,
                status = ImportedRecordStatus.UNSCHEDULED
            )
            var hasTime = false
            for ((c, day) in days) {
                val time = value(row, c).trim()
                if (time.isBlank()) continue
                hasTime = true
                val record = base.copy(classTime = "星期${"一二三四五六日"[day - 1]} $time", weekday = day)
                val range = Regex("^(\\d{1,2})\\s*-{1,2}\\s*(\\d{1,2})\\s*(单周|双周)?$").matchEntire(time)
                if (range == null) { output.invalid(record, "星期列的节次无法识别，已保留原文。"); continue }
                val first = range.groupValues[1].toInt()
                val last = range.groupValues[2].toInt()
                if (first !in 1..maxSection || last !in first..maxSection) {
                    output.invalid(record, "节次超出当前作息范围。"); continue
                }
                if (rawWeeks.isBlank() && selectedWeeks == null) {
                    requiresWeeks = true
                    output.invalid(record.copy(startSection = first, endSection = last), "源行未填写周数，请选择适用周次。"); continue
                }
                val weekInput = rawWeeks.ifBlank { WeekRuleParser.formatCustomWeeks(selectedWeeks.orEmpty()) }
                    .replace(Regex("-{2,}"), "-")
                val parity = range.groupValues[3]
                val rule = WeekRuleParser.parse("$weekInput $parity")
                val weeks = rule?.activeWeeks().orEmpty()
                if (weeks.isEmpty() || weeks.any { it !in 1..totalWeeks }) {
                    output.invalid(record, "周数或单双周无法识别，或超出当前学期。"); continue
                }
                output.scheduled(record, weeks, first, last, day,
                    value(row, col("学分")).toFloatOrNull() ?: 0f)
            }
            if (!hasTime) output.records += base
            if (Regex("\\d+月|不上|停课|调课").containsMatchIn(base.content)) {
                output.issues += SpreadsheetParseIssue(r + 1, name, "备注含日期或调课信息，已保留原文，尚未自动应用，请核对。")
            }
        }
        return output.result().copy(requiresWeekSelection = requiresWeeks)
    }

    private fun parseMba(
        rows: List<List<String>>, merges: List<Merge>, header: Int, title: String,
        semesterId: Long, totalWeeks: Int, maxSection: Int, sheet: Int,
        options: SpreadsheetParseOptions
    ): SpreadsheetParseResult {
        val year = Regex("20\\d{2}").find(title)!!.value.toInt()
        val className = Regex("MBA(20\\d{2})级集中班").find(title)!!.groupValues[1] + "级集中班"
        if (options.selectedClassName != null && options.selectedClassName != className) {
            return SpreadsheetParseResult(emptyList(), emptyList(), availableClasses = listOf(className), requiresClassSelection = true)
        }
        val details = rows.mapNotNull { row ->
            val text = row.firstOrNull().orEmpty().trim()
            val match = Regex("^《([^》]+)》(.+)$").matchEntire(text) ?: return@mapNotNull null
            match.groupValues[1] to text
        }.toMap()
        val output = Output(semesterId)
        val semesterStart = options.semesterStartMillis?.let {
            Instant.ofEpochMilli(it).atZone(ZoneId.of(options.semesterZoneId)).toLocalDate()
        }
        for (r in header + 1 until rows.size) {
            val row = rows[r]
            val day = weekday(value(row, 1)) ?: continue // Footer course descriptions have no weekday.
            val weekText = mergedValue(rows, merges, r, 0)
            val week = Regex("^第(\\d{1,2})周$").matchEntire(weekText.trim())?.groupValues?.get(1)?.toInt()
            val dateText = value(row, 2)
            val dates = monthDayCandidates(dateText, year).filter { it.dayOfWeek.value == day }
            val date = dates.singleOrNull()
            val dateIssue = when {
                week == null || week !in 1..totalWeeks -> "周次缺失或超出当前学期。"
                date == null -> "日期无法由表头年份和星期唯一确定，已保留原值。"
                semesterStart != null && (ChronoUnit.DAYS.between(semesterStart, date) < 0 ||
                    ChronoUnit.DAYS.between(semesterStart, date) / 7 + 1 != week.toLong()) ->
                    "源日期、源周次与当前课表开学日期不一致，请调整学期设置。"
                else -> null
            }
            for (c in 3..11) {
                val name = value(row, c).trim()
                if (name.isBlank() || name == "休息") continue
                val span = merges.firstOrNull { it.row == r && it.col == c }
                val first = c - 2
                val last = (span?.endCol ?: c) - 2
                val plainName = name.removeSuffix("（合）").trim()
                val metadata = details[plainName].orEmpty()
                val teacher = Regex("\\d+(?:\\.\\d+)?学分\\s*(.+)$").find(metadata)?.groupValues?.get(1).orEmpty().trim()
                val credit = Regex("(\\d+(?:\\.\\d+)?)学分").find(metadata)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
                val raw = fields(rows[header], row) + mapOf("课程说明" to metadata, "源单元格" to "${columnName(c)}${r + 1}")
                val record = ImportedRecord(
                    sourceWorksheetNumber = sheet, sourceRowNumber = r + 1, academicTerm = title,
                    weekText = weekText, dateText = dateText, classTime = "${value(row, 1)} 第$first-$last 节",
                    courseName = name, content = metadata, teacher = teacher, room = value(row, 12),
                    classComposition = className, teachingClassName = className,
                    rawFields = raw, parsedDate = date?.toString(), parsedWeek = week,
                    weekday = day, startSection = first, endSection = last,
                    status = ImportedRecordStatus.INVALID
                )
                if (dateIssue != null) { output.invalid(record, dateIssue); continue }
                if (first !in 1..maxSection || last !in first..maxSection || span != null && span.endRow != r) {
                    output.invalid(record, "节次合并范围不符合单日课表，或超出当前作息。"); continue
                }
                output.scheduled(record, setOf(requireNotNull(week)), first, last, day, credit)
            }
        }
        return output.result().copy(availableClasses = listOf(className))
    }

    /** 9.2 may be the numeric display 9.20. Only a unique source-weekday match resolves it. */
    private fun monthDayCandidates(raw: String, year: Int): List<LocalDate> {
        var text = raw.trim()
        // Excel serializes displayed 9.20 as 9.1999999999999993. Only remove IEEE-754 noise,
        // retaining the original source text in ImportedRecord and checking the source weekday.
        if (Regex("^\\d{1,2}\\.\\d{3,17}$").matches(text)) {
            val decimal = BigDecimal(text)
            val rounded = decimal.setScale(2, RoundingMode.HALF_UP)
            if (decimal.subtract(rounded).abs() <= BigDecimal("0.0000000001")) {
                text = rounded.stripTrailingZeros().toPlainString()
            }
        }
        val match = Regex("^(\\d{1,2})[.月/](\\d{1,2})(?:日)?$").matchEntire(text) ?: return emptyList()
        val month = match.groupValues[1].toInt()
        val token = match.groupValues[2]
        val days = mutableSetOf(token.toInt())
        if (token.length == 1) days += token.toInt() * 10
        return days.mapNotNull { runCatching { LocalDate.of(year, month, it) }.getOrNull() }
    }

    private class Output(private val semesterId: Long) {
        val records = mutableListOf<ImportedRecord>()
        val courses = mutableListOf<Course>()
        val issues = mutableListOf<SpreadsheetParseIssue>()
        private val colors = CourseColorPalette.Assigner()
        fun invalid(record: ImportedRecord, message: String) {
            records += record.copy(status = ImportedRecordStatus.INVALID)
            issues += SpreadsheetParseIssue(record.sourceRowNumber, record.courseName, message)
        }
        fun scheduled(record: ImportedRecord, weeks: Set<Int>, first: Int, last: Int, day: Int, credit: Float) {
            records += record.copy(parsedWeeks = weeks, parsedStartWeek = weeks.min(), parsedEndWeek = weeks.max(),
                parsedWeekMode = WeekMode.CUSTOM, weekday = day, startSection = first, endSection = last,
                status = ImportedRecordStatus.SCHEDULED)
            courses += Course(semesterId = semesterId, name = record.courseName, room = record.room,
                teacher = record.teacher, weekday = day, startSection = first, endSection = last,
                startWeek = weeks.min(), endWeek = weeks.max(), weekMode = WeekMode.CUSTOM,
                customWeeks = weeks, credit = credit, colorHex = colors.colorFor(record.courseName),
                note = listOf("学校矩阵导入", record.parsedDate.orEmpty(), record.content).filter(String::isNotBlank).joinToString("；"))
        }
        fun result() = SpreadsheetParseResult(courses, issues, records = records)
    }

    private fun ParsedWeekRule.activeWeeks(): Set<Int> = (startWeek..endWeek).filterTo(linkedSetOf()) {
        when (weekMode) { WeekMode.EVERY -> true; WeekMode.ODD -> it % 2 == 1; WeekMode.EVEN -> it % 2 == 0; WeekMode.CUSTOM -> it in customWeeks }
    }
    private fun fields(headers: List<String>, row: List<String>): Map<String, String> =
        headers.mapIndexed { i, label -> (label.ifBlank { "列${i + 1}" }) to value(row, i) }.toMap()
    private fun value(row: List<String>, col: Int) = row.getOrNull(col).orEmpty()
    private fun weekday(raw: String): Int? = when (raw.trim().removePrefix("星期").removePrefix("周")) {
        "一" -> 1; "二" -> 2; "三" -> 3; "四" -> 4; "五" -> 5; "六" -> 6; "日", "天" -> 7; else -> null
    }
    private data class Merge(val row: Int, val col: Int, val endRow: Int, val endCol: Int)
    private fun mergeRanges(raw: List<String>): List<Merge> = raw.mapNotNull {
        val m = Regex("^([A-Z]+)(\\d+):([A-Z]+)(\\d+)$").matchEntire(it) ?: return@mapNotNull null
        fun c(text: String) = text.fold(0) { sum, ch -> sum * 26 + ch.code - 'A'.code + 1 } - 1
        Merge(m.groupValues[2].toInt() - 1, c(m.groupValues[1]), m.groupValues[4].toInt() - 1, c(m.groupValues[3]))
    }
    private fun mergedValue(rows: List<List<String>>, merges: List<Merge>, row: Int, col: Int): String {
        val merge = merges.firstOrNull { row in it.row..it.endRow && col in it.col..it.endCol }
        return if (merge == null) value(rows[row], col) else value(rows.getOrNull(merge.row).orEmpty(), merge.col)
    }
    private fun columnName(column: Int): String {
        var n = column + 1; var text = ""
        while (n > 0) { n--; text = ('A'.code + n % 26).toChar() + text; n /= 26 }
        return text
    }
}
