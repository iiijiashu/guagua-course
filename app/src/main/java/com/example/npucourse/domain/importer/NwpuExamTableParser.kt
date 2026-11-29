package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Exam
import com.example.npucourse.domain.model.Semester
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

const val NWPU_EXAM_SOURCE_NOTE = "教务网页同步"
data class NwpuExamParseResult(val exams: List<Exam>, val issues: List<String>, val emptyVerified: Boolean = false,
    val completeSnapshot: Boolean = true, val unfinishedOnly: Boolean = false)

data class NwpuOfficialExamRow(
    val courseName: String,
    val time: String,
    val room: String,
    val visible: Boolean,
    val finished: Boolean
)

/** Explicit visible exam-table headers only; no heuristic date/year or duration guesses. */
object NwpuExamTableParser {
    private val dateFormat = DateTimeFormatter.ofPattern("uuuu-M-d").withResolverStyle(ResolverStyle.STRICT)
    private const val datePattern = """\d{4}(?:-\d{1,2}-\d{1,2}|/\d{1,2}/\d{1,2}|\.\d{1,2}\.\d{1,2}|年\d{1,2}月\d{1,2}日)"""
    private const val weekday = """(?:周|星期)[一二三四五六日天]"""
    private const val timeRange = """(\d{1,2}:\d{2})\s*[-~～—至]\s*(\d{1,2}:\d{2})"""
    private val combinedTime = Regex("""($datePattern)(?:\s*(?:\($weekday\)|（$weekday）|$weekday)\s*|\s+)$timeRange""")
    private val separateTimeRange = Regex(timeRange)
    private val explicitDate = Regex(datePattern)
    private val dateTimeSpacing = Regex("""[\s\p{Zs}]+""")

    /** Exact #exams.exam-table dialect, selected only on the official exam route. */
    fun parseOfficialArrange(
        rows: List<NwpuOfficialExamRow>,
        semesterId: Long,
        emptyMarkerVisible: Boolean,
        completeSnapshot: Boolean = true
    ): NwpuExamParseResult {
        require(semesterId > 0)
        if (rows.size > 500 || rows.any { it.courseName.length > 512 || it.time.length > 512 || it.room.length > 512 }) {
            return NwpuExamParseResult(emptyList(), listOf("考试表格超过安全上限，请缩小页面显示范围"))
        }
        val active = rows.filter { it.visible && !it.finished }
        val complete = completeSnapshot && rows.none { !it.visible && !it.finished }
        if (emptyMarkerVisible && active.isNotEmpty()) {
            return NwpuExamParseResult(emptyList(), listOf("考试页面同时显示空状态和考试记录，请重新加载后核对"))
        }
        if (active.isEmpty()) {
            return if (emptyMarkerVisible) NwpuExamParseResult(emptyList(), emptyList(), emptyVerified = complete, completeSnapshot = complete, unfinishedOnly = true)
            else NwpuExamParseResult(emptyList(), listOf("尚未确认考试公布状态，请等待页面加载完成后重试"))
        }
        return parse(listOf(listOf(listOf("课程名称", "考试时间", "考试地点")) +
            active.map { listOf(it.courseName, it.time, it.room) }), semesterId).copy(completeSnapshot = complete, unfinishedOnly = true)
    }

    /** Use the selected semester's real configured dates, never guess a term from month. */
    fun withinSemester(
        parsed: NwpuExamParseResult,
        semester: Semester,
        zone: ZoneId = ZoneId.of("Asia/Shanghai")
    ): NwpuExamParseResult {
        require(semester.id > 0 && semester.totalWeeks > 0)
        val start = Instant.ofEpochMilli(semester.startMillis).atZone(zone).toLocalDate()
        val endExclusive = start.plusWeeks(semester.totalWeeks.toLong())
        val kept = mutableListOf<Exam>()
        val issues = parsed.issues.toMutableList()
        parsed.exams.forEachIndexed { index, exam ->
            val date = runCatching { LocalDate.parse(exam.examDate) }.getOrNull()
            if (exam.semesterId != semester.id || date == null || date < start || date >= endExclusive) {
                issues += "第 ${index + 1} 场考试不在当前学期日期范围内，未导入，请核对学期"
            } else kept += exam
        }
        return parsed.copy(exams = kept, issues = issues,
            emptyVerified = parsed.emptyVerified && parsed.exams.isEmpty() && issues.isEmpty())
    }

    fun parse(tables: List<List<List<String>>>, semesterId: Long): NwpuExamParseResult {
        require(semesterId > 0)
        if (tables.size > 30 || tables.any { it.size > 500 || it.any { row -> row.size > 32 || row.any { cell -> cell.length > 512 } } }) {
            return NwpuExamParseResult(emptyList(), listOf("考试表格超过安全上限，请缩小页面显示范围"))
        }
        data class Candidate(val rows: List<List<String>>, val header: Int, val name: Int, val date: Int?, val start: Int?, val end: Int?, val combined: Int?, val room: Int?, val seat: Int?)
        val candidates = tables.mapNotNull { rows ->
            rows.take(5).mapIndexedNotNull { index, row ->
                val headers = row.map { it.replace(Regex("\\s+"), "") }
                fun col(vararg aliases: String) = headers.indexOfFirst { it in aliases }.takeIf { it >= 0 }
                val name = col("课程名称", "考试课程", "课程名", "考试课程名称") ?: return@mapIndexedNotNull null
                val date = col("考试日期")
                val start = col("开始时间", "考试开始时间")
                val end = col("结束时间", "考试结束时间")
                val combined = col("考试时间", "考试日期时间", "时间安排")
                if (combined == null && (date == null || start == null || end == null)) return@mapIndexedNotNull null
                Candidate(rows, index, name, date, start, end, combined,
                    col("考试地点", "考场", "考场安排", "考试教室", "考场教室"),
                    col("座位号", "座号", "考试座位", "考场座位号"))
            }.firstOrNull()
        }
        if (candidates.size != 1) return NwpuExamParseResult(emptyList(), listOf(
            if (candidates.isEmpty()) "未识别到考试表格，请在教务网页打开考试安排并显示课程和考试时间" else "页面有多个考试表格，请只显示本学期需要同步的考试表格"))
        val table = candidates.single()
        val exams = mutableListOf<Exam>()
        val issues = mutableListOf<String>()
        for ((index, row) in table.rows.withIndex()) {
            if (index <= table.header || row.all(String::isBlank)) continue
            fun cell(col: Int?) = col?.let { row.getOrNull(it) }?.trim().orEmpty()
            val name = cell(table.name)
            var date = cell(table.date)
            var start = cell(table.start)
            var end = cell(table.end)
            if (table.combined != null) {
                val raw = cell(table.combined).replace(dateTimeSpacing, " ")
                val full = combinedTime.matchEntire(raw)
                val time = separateTimeRange.matchEntire(raw)
                if (full != null) { date = full.groupValues[1]; start = full.groupValues[2]; end = full.groupValues[3] }
                else if (time != null && date.isNotBlank()) { start = time.groupValues[1]; end = time.groupValues[2] }
                else { issues += "第 ${index + 1} 行考试时间不完整或未公布，请手动核对"; continue }
            }
            val parsedDate = date.takeIf(explicitDate::matches)?.let {
                val normalized = it.removeSuffix("日").replace('年', '-').replace('月', '-').replace('/', '-').replace('.', '-')
                runCatching { LocalDate.parse(normalized, dateFormat) }.getOrNull()
            }
            fun parseTime(text: String): LocalTime? {
                val m = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(text) ?: return null
                return runCatching { LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()) }.getOrNull()
            }
            val from = parseTime(start)
            val to = parseTime(end)
            if (name.isBlank() || name.length > 200 || parsedDate == null || from == null || to == null || !to.isAfter(from)) {
                issues += "第 ${index + 1} 行课程、日期或起止时间无效，请核对原网页"; continue
            }
            exams += Exam(semesterId = semesterId, courseName = name, room = cell(table.room), seatNumber = cell(table.seat),
                examDate = parsedDate.toString(), startTime = from.toString(), endTime = to.toString(), note = NWPU_EXAM_SOURCE_NOTE)
        }
        if (exams.isEmpty() && issues.isEmpty()) issues += "当前表格没有可同步考试；请确认学期、分页和公布状态，原考试保持不变"
        return NwpuExamParseResult(exams.distinct(), issues)
    }
}
