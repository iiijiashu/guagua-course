package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseColorPalette
import com.example.npucourse.domain.model.WeekMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

data class SpreadsheetParseIssue(
    val rowNumber: Int,
    val courseName: String?,
    val message: String
)

data class SpreadsheetParseResult(
    val courses: List<Course>,
    val issues: List<SpreadsheetParseIssue>,
    val requiresWeekSelection: Boolean = false,
    val availableWorksheetNumbers: List<Int> = emptyList(),
    val requiresWorksheetSelection: Boolean = false,
    val records: List<ImportedRecord> = emptyList(),
    val availableClasses: List<String> = emptyList(),
    val availableDepartments: List<String> = emptyList(),
    val requiresClassSelection: Boolean = false,
    val requiresMapping: Boolean = false,
    val inspection: SpreadsheetInspection? = null,
    val requiresCourseSelection: Boolean = false,
    val sourceSchoolId: String? = null
)

class SpreadsheetInputTooLargeException : IllegalArgumentException("文件超过 8 MB 安全上限，请精简或拆分文件后再导入")
class SpreadsheetFormatException(message: String) : IllegalArgumentException(message)

/**
 * Bounded .xlsx / .xls / CSV timetable reader.
 *
 * It deliberately supports the small worksheet subset needed by timetable exports instead of
 * bundling Apache POI into the Android app: zip+XML for .xlsx, a hand-rolled BIFF8 reader for
 * .xls ([XlsWorkbookReader]) and a quoted CSV parser. Every imported row still goes through the
 * existing preview/diff/confirm path before Room is changed.
 */
object SpreadsheetTimetableParser {
    internal const val MAX_INPUT_BYTES = 8 * 1024 * 1024
    private const val MAX_UNZIPPED_BYTES = 64 * 1024 * 1024
    internal const val MAX_ROWS = 100_000
    internal const val MAX_COLUMNS = 256
    internal const val MAX_CELL_CHARS = 32_767
    private const val MAX_SHARED_STRINGS = 200_000
    private const val MAX_MERGES = 100_000

    /** Reusable bounded input for the explicit worksheet/week selection flow. */
    internal fun readInputBytes(input: InputStream): ByteArray = readBounded(input, MAX_INPUT_BYTES)

    private data class Headers(
        val rowIndex: Int,
        val name: Int,
        val weekday: Int,
        val start: Int?,
        val end: Int?,
        val sections: Int?,
        val teacher: Int?,
        val room: Int?,
        val weeks: Int?
    )

    fun parse(
        input: InputStream,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        selectedWeeks: Set<Int>? = null,
        worksheetNumber: Int? = null,
        options: SpreadsheetParseOptions = SpreadsheetParseOptions()
    ): SpreadsheetParseResult {
        require(totalWeeks in 1..30 && maxSection in 1..32)
        require(selectedWeeks == null || selectedWeeks.isNotEmpty() && selectedWeeks.all { it in 1..totalWeeks })
        val bytes = readBounded(input, MAX_INPUT_BYTES)
        return when {
            bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte() ->
                parseXlsxWorkbook(bytes, semesterId, totalWeeks, maxSection, selectedWeeks, worksheetNumber, options)
            isOle2Container(bytes) ->
                parseXlsWorkbook(bytes, semesterId, totalWeeks, maxSection, selectedWeeks, worksheetNumber, options)
            looksLikeMarkupSavedAsXls(bytes) ->
                throw SpreadsheetFormatException("这个文件像是网页或 XML 表格另存的 .xls，请在 Excel/WPS 中打开后另存为真正的 Excel 工作簿（.xlsx）再导入")
            else -> parseGrid(readCsv(decodeCsv(bytes)), emptyList(), semesterId, totalWeeks, maxSection,
                selectedWeeks, 1, options, false)
        }
    }

    /** 网页/XML 另存的伪 .xls 没有 PK/OLE2 头，会掉进 CSV 分支产生乱码预览；按内容显式拒绝。 */
    private fun looksLikeMarkupSavedAsXls(bytes: ByteArray): Boolean {
        var start = 0
        if (bytes.size >= 3 && bytes[0] == 0xef.toByte() && bytes[1] == 0xbb.toByte() && bytes[2] == 0xbf.toByte()) start = 3
        fun isBlankByte(value: Byte) = value == ' '.code.toByte() || value == '\t'.code.toByte() ||
            value == '\r'.code.toByte() || value == '\n'.code.toByte()
        while (start < bytes.size && isBlankByte(bytes[start])) start++
        if (start >= bytes.size || bytes[start] != '<'.code.toByte()) return false
        val head = String(bytes, start, minOf(bytes.size - start, 4096), StandardCharsets.US_ASCII)
            .lowercase(Locale.ROOT)
        return head.startsWith("<?xml") || head.contains("<html") || head.contains("<table")
    }

    private fun isOle2Container(bytes: ByteArray): Boolean = bytes.size >= 8 &&
        bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() && bytes[2] == 0x11.toByte() &&
        bytes[3] == 0xE0.toByte() && bytes[4] == 0xA1.toByte() && bytes[5] == 0xB1.toByte() &&
        bytes[6] == 0x1A.toByte() && bytes[7] == 0xE1.toByte()

    /** Header-row sheet first, then the Chinese JW matrix dialect, then the generic @-matrix. */
    private fun parseGrid(
        rows: List<List<String>>,
        merges: List<String>,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        selectedWeeks: Set<Int>?,
        worksheetNumber: Int,
        options: SpreadsheetParseOptions,
        excelDateSystem1904: Boolean
    ): SpreadsheetParseResult {
        val inspection = inspectRows(rows, worksheetNumber, options.columnMapping)
        if (options.columnMapping == null) {
            NcepuPersonalTimetableProfile.parse(rows, merges, semesterId, totalWeeks, maxSection,
                worksheetNumber)?.let { return it.copy(inspection = inspection) }
            SchoolMatrixProfiles.parse(rows, merges, semesterId, totalWeeks, maxSection,
                selectedWeeks, worksheetNumber, options)?.let { return it.copy(inspection = inspection) }
            SchoolListProfiles.parse(rows, semesterId, totalWeeks, maxSection,
                selectedWeeks, worksheetNumber, options)?.let { return it.copy(inspection = inspection) }
            CdmcMatrixProfile.parse(rows, merges, semesterId, totalWeeks, maxSection,
                selectedWeeks, worksheetNumber, options)?.let { return it.copy(inspection = inspection, sourceSchoolId = "cdmc") }
        }
        val mapping = options.columnMapping ?: inspection?.suggestedMapping
        val detailed = mapping != null && mapping.courseName != null && (
            options.columnMapping != null || mapping.classComposition != null ||
                mapping.date != null && mapping.classTime != null && mapping.department != null
            )
        if (detailed) {
            return parseDetailedRows(rows, semesterId, totalWeeks, maxSection, worksheetNumber,
                options, requireNotNull(mapping), requireNotNull(inspection), excelDateSystem1904)
        }
        if (findHeaders(rows) != null) {
            return rowsToCourses(rows, semesterId, totalWeeks, maxSection, selectedWeeks)
                .copy(inspection = inspection)
        }
        if (ChineseMatrixGridParser.applies(rows)) {
            return ChineseMatrixGridParser.parse(rows, semesterId, totalWeeks, maxSection, selectedWeeks)
                .copy(inspection = inspection)
        }
        val hasMatrixHeader = rows.take(20).any { row ->
            row.mapNotNull(SpreadsheetGridParser::weekdayOf).toSet().size >= 5
        }
        if (hasMatrixHeader) {
            return SpreadsheetGridParser.parse(rows, merges, semesterId, totalWeeks, maxSection, selectedWeeks)
                .copy(inspection = inspection)
        }
        return SpreadsheetParseResult(
            courses = emptyList(),
            issues = listOf(SpreadsheetParseIssue(
                inspection?.headerRowNumber ?: 1, null,
                "无法自动识别表头，请确认课程、周次和上课时间等列"
            )),
            requiresMapping = true,
            inspection = inspection
        )
    }

    private fun parseXlsxWorkbook(
        bytes: ByteArray,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        selectedWeeks: Set<Int>?,
        worksheetNumber: Int?,
        options: SpreadsheetParseOptions
    ): SpreadsheetParseResult {
        val workbook = readXlsx(bytes)
        val numbers = workbook.sheets.keys.sorted()
        if (options.columnMapping == null && numbers.size > 1) {
            val sheets = numbers.map { number ->
                val sheet = parseWorksheet(requireNotNull(workbook.sheets[number]), workbook.shared)
                LnuWorkbookSheet(number, sheet.rows, sheet.merges)
            }
            LnuWorkbookProfile.parse(sheets, semesterId, totalWeeks, maxSection, selectedWeeks,
                options)?.let { return it.copy(sourceSchoolId = "lnu") }
        }
        if (worksheetNumber == null && numbers.size > 1) {
            return SpreadsheetParseResult(emptyList(), emptyList(), availableWorksheetNumbers = numbers, requiresWorksheetSelection = true)
        }
        val sheet = workbook.sheets[worksheetNumber ?: numbers.single()]
            ?: throw SpreadsheetFormatException("所选工作表不存在，请重新选择")
        val worksheet = parseWorksheet(sheet, workbook.shared)
        return parseGrid(worksheet.rows, worksheet.merges, semesterId, totalWeeks, maxSection, selectedWeeks,
            worksheetNumber ?: numbers.single(), options, workbook.dateSystem1904)
            .copy(availableWorksheetNumbers = numbers)
    }

    private fun parseXlsWorkbook(
        bytes: ByteArray,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        selectedWeeks: Set<Int>?,
        worksheetNumber: Int?,
        options: SpreadsheetParseOptions
    ): SpreadsheetParseResult {
        val workbook = XlsWorkbookReader.readWorkbook(bytes)
        val sheets = workbook.sheets
        val numbers = (1..sheets.size).toList()
        if (worksheetNumber == null && numbers.size > 1) {
            return SpreadsheetParseResult(emptyList(), emptyList(), availableWorksheetNumbers = numbers, requiresWorksheetSelection = true)
        }
        val sheet = sheets.getOrNull((worksheetNumber ?: 1) - 1)
            ?: throw SpreadsheetFormatException("所选工作表不存在，请重新选择")
        val merges = sheet.merges.map { merge ->
            "${columnLetters(merge.firstCol)}${merge.firstRow + 1}:${columnLetters(merge.lastCol)}${merge.lastRow + 1}"
        }
        return parseGrid(sheet.rows, merges, semesterId, totalWeeks, maxSection, selectedWeeks,
            worksheetNumber ?: 1, options, workbook.dateSystem1904)
            .copy(availableWorksheetNumbers = numbers)
    }

    private fun columnLetters(index: Int): String {
        var value = index + 1
        val letters = StringBuilder()
        while (value > 0) {
            value--
            letters.insert(0, ('A' + value % 26))
            value /= 26
        }
        return letters.toString()
    }

    private fun inspectRows(
        rows: List<List<String>>,
        worksheetNumber: Int,
        explicitMapping: SpreadsheetColumnMapping?
    ): SpreadsheetInspection? {
        if (rows.isEmpty()) return null
        val rowIndex = explicitMapping?.headerRowNumber?.minus(1) ?: rows.take(20)
            .mapIndexed { index, row ->
                val suggested = inferMapping(row, index + 1)
                val recognized = suggested.mappedColumns().size
                Triple(index, recognized, row.count(String::isNotBlank))
            }
            .maxWithOrNull(compareBy<Triple<Int, Int, Int>> { it.second }.thenBy { it.third })
            ?.first ?: 0
        if (rowIndex !in rows.indices || rowIndex >= MAX_ROWS) {
            throw SpreadsheetFormatException("表头行超出工作表范围")
        }
        val headers = rows[rowIndex].take(MAX_COLUMNS).map { it.trim().take(MAX_CELL_CHARS) }
        if (headers.none(String::isNotBlank)) return null
        val mapping = explicitMapping ?: inferMapping(headers, rowIndex + 1)
        validateMapping(mapping, headers.size)
        val signatureText = buildString {
            append("worksheet=").append(worksheetNumber).append('\n')
            headers.forEachIndexed { index, header ->
                append(index).append('=').append(normalizeHeader(header)).append('\n')
            }
        }
        val signature = MessageDigest.getInstance("SHA-256").digest(signatureText.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte.toInt() and 0xff) }
        val samples = rows.drop(rowIndex + 1).asSequence()
            .filter { row -> row.any(String::isNotBlank) }
            .take(5)
            .map { row -> List(headers.size) { column -> cell(row, column) } }
            .toList()
        return SpreadsheetInspection(
            worksheetNumber = worksheetNumber,
            headerRowNumber = rowIndex + 1,
            headers = headers,
            headerSignature = signature,
            suggestedMapping = mapping,
            sampleRows = samples
        )
    }

    private fun inferMapping(headers: List<String>, headerRowNumber: Int): SpreadsheetColumnMapping {
        val normalized = headers.map(::normalizeHeader)
        fun index(vararg aliases: String): Int? = normalized.indexOfFirst { header ->
            aliases.any { alias -> header == normalizeHeader(alias) }
        }.takeIf { it >= 0 }
        return SpreadsheetColumnMapping(
            headerRowNumber = headerRowNumber,
            academicTerm = index("学年学期", "学期", "academicterm", "semester"),
            week = index("周次", "教学周", "起止周", "上课周次", "week", "weeks"),
            date = index("日期", "上课日期", "date", "classdate"),
            classTime = index("上课时间", "上课节次", "课程时间", "时间", "classtime", "time"),
            weekday = index("星期", "周几", "星期几", "weekday", "day"),
            startSection = index("开始节数", "开始节次", "起始节数", "起始节次", "startsection", "start"),
            endSection = index("结束节数", "结束节次", "终止节数", "终止节次", "endsection", "end"),
            sections = index("节次", "sections", "section"),
            courseName = index("课程名称", "课程名", "课程", "coursename", "course", "subject"),
            content = index("授课内容", "教学内容", "课程内容", "content"),
            teacher = index("教师姓名", "任课教师", "教师", "老师", "A角姓名", "teacher", "instructor"),
            room = index("上课地点", "地点", "教室", "room", "location"),
            classComposition = index("教学班组成", "教学班号", "班级组成", "行政班", "班级", "班级名称", "上课班级",
                "面向班级", "本学期面向年级专业", "课程代码面向年级", "classcomposition", "classes"),
            teachingClassName = index("教学班名称", "教学班", "teachingclassname"),
            department = index("开课部门", "开课学院", "开课单位", "承担单位", "学院名称", "department")
        )
    }

    private fun SpreadsheetColumnMapping.mappedColumns(): List<Int> = listOfNotNull(
        academicTerm, week, date, classTime, weekday, startSection, endSection, sections,
        courseName, content, teacher, room,
        classComposition, teachingClassName, department
    )

    private fun validateMapping(mapping: SpreadsheetColumnMapping, columnCount: Int) {
        require(mapping.headerRowNumber in 1..MAX_ROWS) { "表头行必须在 1..$MAX_ROWS" }
        val mapped = mapping.mappedColumns()
        if (mapped.any { it !in 0 until columnCount }) {
            throw SpreadsheetFormatException("字段映射包含超出表头范围的列")
        }
        if (mapped.size != mapped.toSet().size) {
            throw SpreadsheetFormatException("同一列不能映射到多个字段")
        }
    }

    private fun parseDetailedRows(
        rows: List<List<String>>,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        worksheetNumber: Int,
        options: SpreadsheetParseOptions,
        mapping: SpreadsheetColumnMapping,
        inspection: SpreadsheetInspection,
        excelDateSystem1904: Boolean
    ): SpreadsheetParseResult {
        val courseColumn = mapping.courseName ?: return SpreadsheetParseResult(
            emptyList(), listOf(SpreadsheetParseIssue(mapping.headerRowNumber, null, "请指定课程名称列")),
            requiresMapping = true, inspection = inspection
        )
        if (options.selectedClassName != null && mapping.classComposition == null) {
            return SpreadsheetParseResult(
                emptyList(), listOf(SpreadsheetParseIssue(mapping.headerRowNumber, null, "筛选班级前请指定教学班组成列")),
                requiresMapping = true, inspection = inspection
            )
        }
        val firstDataIndex = mapping.headerRowNumber
        val headers = inspection.headers
        val classNames = linkedSetOf<String>()
        val departments = linkedSetOf<String>()
        for (index in firstDataIndex until rows.size) {
            val row = rows[index]
            splitClassNames(cell(row, mapping.classComposition)).forEach(classNames::add)
            cell(row, mapping.department).trim().takeIf(String::isNotEmpty)?.let(departments::add)
        }
        val selectedClass = options.selectedClassName?.trim()?.takeIf(String::isNotEmpty)
            ?: classNames.singleOrNull()
        if (mapping.classComposition != null && selectedClass == null && classNames.isNotEmpty()) {
            return SpreadsheetParseResult(
                courses = emptyList(),
                issues = emptyList(),
                records = emptyList(),
                availableClasses = classNames.toList(),
                availableDepartments = departments.toList(),
                requiresClassSelection = true,
                inspection = inspection
            )
        }
        val selectedDepartment = options.selectedDepartment?.trim()?.takeIf(String::isNotEmpty)
        val records = mutableListOf<ImportedRecord>()
        val courses = mutableListOf<Course>()
        val issues = mutableListOf<SpreadsheetParseIssue>()
        val colors = CourseColorPalette.Assigner()
        for (index in firstDataIndex until rows.size) {
            val row = rows[index]
            if (row.all(String::isBlank)) continue
            val composition = cell(row, mapping.classComposition).trim()
            if (selectedClass != null && selectedClass !in splitClassNames(composition)) continue
            val department = cell(row, mapping.department).trim()
            if (selectedDepartment != null && department != selectedDepartment) continue
            val name = cell(row, courseColumn).trim()
            val rawWeek = cell(row, mapping.week).trim()
            val rawDate = cell(row, mapping.date).trim()
            val rawTime = cell(row, mapping.classTime).trim()
            val parsed = parseDetailedSchedule(
                rawWeek = rawWeek,
                rawDate = rawDate,
                rawTime = rawTime,
                rawWeekday = cell(row, mapping.weekday).trim(),
                rawStartSection = cell(row, mapping.startSection).trim(),
                rawEndSection = cell(row, mapping.endSection).trim(),
                rawSections = cell(row, mapping.sections).trim(),
                totalWeeks = totalWeeks,
                maxSection = maxSection,
                options = options,
                excelDateSystem1904 = excelDateSystem1904
            )
            val rawFields = linkedMapOf<String, String>()
            headers.forEachIndexed { column, header ->
                val base = header.ifBlank { "列${column + 1}" }
                var key = base
                var suffix = 2
                while (key in rawFields) key = "$base ($suffix)".also { suffix++ }
                rawFields[key] = cell(row, column)
            }
            val invalidMessage = when {
                name.isBlank() -> "课程名称为空"
                parsed.error != null -> parsed.error
                else -> null
            }
            val status = when {
                invalidMessage != null -> ImportedRecordStatus.INVALID
                parsed.unscheduled -> ImportedRecordStatus.UNSCHEDULED
                else -> ImportedRecordStatus.SCHEDULED
            }
            val record = ImportedRecord(
                sourceWorksheetNumber = worksheetNumber,
                sourceRowNumber = index + 1,
                academicTerm = cell(row, mapping.academicTerm),
                weekText = rawWeek,
                dateText = rawDate,
                classTime = rawTime,
                courseName = name,
                content = cell(row, mapping.content),
                teacher = cell(row, mapping.teacher),
                room = cell(row, mapping.room),
                classComposition = composition,
                teachingClassName = cell(row, mapping.teachingClassName),
                department = department,
                rawFields = rawFields,
                parsedWeek = parsed.activeWeeks.singleOrNull(),
                parsedWeeks = parsed.activeWeeks,
                parsedStartWeek = parsed.weekRule?.startWeek,
                parsedEndWeek = parsed.weekRule?.endWeek,
                parsedWeekMode = parsed.weekRule?.weekMode,
                parsedDate = parsed.date?.toString(),
                weekday = parsed.weekday,
                startSection = parsed.sections?.first,
                endSection = parsed.sections?.last,
                status = status
            )
            records += record
            if (invalidMessage != null) {
                issues += SpreadsheetParseIssue(index + 1, name.ifBlank { null }, invalidMessage)
                continue
            }
            if (parsed.unscheduled) {
                issues += SpreadsheetParseIssue(index + 1, name, "课程尚未列出具体日期或节次，已保留为待安排记录")
                continue
            }
            val weekRule = requireNotNull(parsed.weekRule)
            val sections = requireNotNull(parsed.sections)
            courses += Course(
                semesterId = semesterId,
                name = name.take(200),
                room = record.room.trim().ifBlank { "未填写" }.take(120),
                teacher = record.teacher.trim().ifBlank { "未填写" }.take(120),
                weekday = requireNotNull(parsed.weekday),
                startSection = sections.first,
                endSection = sections.last,
                startWeek = weekRule.startWeek,
                endWeek = weekRule.endWeek,
                weekMode = weekRule.weekMode,
                customWeeks = weekRule.customWeeks,
                colorHex = colors.colorFor(name),
                note = buildDetailedNote(record).take(1000)
            )
        }
        if (records.isEmpty() && !options.selectedClassName.isNullOrBlank()) {
            issues += SpreadsheetParseIssue(mapping.headerRowNumber, null, "没有找到所选班级的记录")
        }
        return SpreadsheetParseResult(
            courses = courses,
            issues = issues,
            records = records,
            availableClasses = classNames.toList(),
            availableDepartments = departments.toList(),
            inspection = inspection
        )
    }

    private data class DetailedSchedule(
        val weekRule: ParsedWeekRule? = null,
        val activeWeeks: Set<Int> = emptySet(),
        val date: LocalDate? = null,
        val weekday: Int? = null,
        val sections: IntRange? = null,
        val unscheduled: Boolean = false,
        val error: String? = null
    )

    private fun parseDetailedSchedule(
        rawWeek: String,
        rawDate: String,
        rawTime: String,
        rawWeekday: String,
        rawStartSection: String,
        rawEndSection: String,
        rawSections: String,
        totalWeeks: Int,
        maxSection: Int,
        options: SpreadsheetParseOptions,
        excelDateSystem1904: Boolean
    ): DetailedSchedule {
        val hasTime = listOf(rawTime, rawWeekday, rawStartSection, rawEndSection, rawSections)
            .any(String::isNotBlank)
        if (rawDate.isBlank() && !hasTime) {
            if (rawWeek.isBlank()) return DetailedSchedule(unscheduled = true)
            val rule = parseWeekRule(rawWeek, totalWeeks)
                ?: return DetailedSchedule(error = "周次无法识别或超出当前学期 $totalWeeks 周")
            return DetailedSchedule(weekRule = rule, activeWeeks = activeWeeks(rule), unscheduled = true)
        }
        if (rawDate.isNotBlank() && !hasTime) {
            return DetailedSchedule(error = "填写日期后还必须提供星期和节次")
        }
        val rule = parseWeekRule(rawWeek, totalWeeks)
            ?: return DetailedSchedule(error = "周次无法识别或超出当前学期 $totalWeeks 周")
        val weeks = activeWeeks(rule)
        val time = parseDetailedTime(rawTime, rawWeekday, rawStartSection, rawEndSection, rawSections)
            ?: return DetailedSchedule(error = "上课时间无法识别；应提供星期和节次")
        if (time.second.first !in 1..maxSection || time.second.last !in time.second.first..maxSection) {
            return DetailedSchedule(error = "节次超出当前作息范围（$maxSection 节）")
        }
        if (rawDate.isBlank()) {
            return DetailedSchedule(rule, weeks, weekday = time.first, sections = time.second)
        }
        val date = parseDate(rawDate, excelDateSystem1904) ?: return DetailedSchedule(error = "日期无法识别")
        if (date.dayOfWeek.value != time.first) {
            return DetailedSchedule(rule, weeks, date, time.first, time.second,
                error = "日期与上课时间中的星期不一致")
        }
        val week = weeks.singleOrNull()
            ?: return DetailedSchedule(rule, weeks, date, time.first, time.second,
                error = "逐日排课记录必须对应单个周次")
        options.semesterStartMillis?.let { startMillis ->
            val zone = runCatching { ZoneId.of(options.semesterZoneId) }.getOrElse {
                return DetailedSchedule(error = "学期时区无效")
            }
            val start = Instant.ofEpochMilli(startMillis).atZone(zone).toLocalDate()
            val days = ChronoUnit.DAYS.between(start, date)
            if (days < 0 || days >= totalWeeks * 7L) {
                return DetailedSchedule(rule, weeks, date, time.first, time.second,
                    error = "日期超出当前学期范围")
            }
            val expectedWeek = (days / 7L + 1L).toInt()
            if (week != expectedWeek) {
                return DetailedSchedule(rule, weeks, date, time.first, time.second,
                    error = "日期对应第 $expectedWeek 周，与源表周次第 $week 周不一致")
            }
        }
        val occurrenceRule = ParsedWeekRule(week, week, WeekMode.CUSTOM, setOf(week), rawWeek)
        return DetailedSchedule(occurrenceRule, setOf(week), date, time.first, time.second)
    }

    private fun parseWeekRule(raw: String, totalWeeks: Int): ParsedWeekRule? {
        val normalized = raw.trim().replace(Regex("周全\\s*$"), "周").replace(Regex("全\\s*$"), "")
        return WeekRuleParser.parse(normalized)?.takeIf {
            it.startWeek in 1..totalWeeks && it.endWeek in it.startWeek..totalWeeks &&
                it.customWeeks.all { week -> week in 1..totalWeeks }
        }
    }

    private fun activeWeeks(rule: ParsedWeekRule): Set<Int> = when (rule.weekMode) {
        WeekMode.EVERY -> (rule.startWeek..rule.endWeek).toSet()
        WeekMode.ODD -> (rule.startWeek..rule.endWeek).filterTo(linkedSetOf()) { it % 2 == 1 }
        WeekMode.EVEN -> (rule.startWeek..rule.endWeek).filterTo(linkedSetOf()) { it % 2 == 0 }
        WeekMode.CUSTOM -> rule.customWeeks
    }

    private fun parseDate(raw: String, dateSystem1904: Boolean): LocalDate? {
        val clean = raw.trim().replace('/', '-').replace('.', '-')
        val textDate = listOf("uuuu-M-d", "uuuu-MM-dd").firstNotNullOfOrNull { pattern ->
            runCatching { LocalDate.parse(clean, DateTimeFormatter.ofPattern(pattern).withResolverStyle(ResolverStyle.STRICT)) }.getOrNull()
        }
        if (textDate != null) return textDate
        val serial = raw.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it % 1.0 == 0.0 }
            ?.toLong() ?: return null
        if (serial !in 1..2_958_465) return null
        return runCatching {
            if (dateSystem1904) {
                LocalDate.of(1904, 1, 1).plusDays(serial)
            } else {
                LocalDate.of(1899, 12, 31).plusDays(serial - if (serial >= 60) 1 else 0)
            }
        }.getOrNull()
    }

    private fun parseCombinedClassTime(raw: String): Pair<Int, IntRange>? {
        val match = Regex(
            "(?:星期|周)\\s*([一二三四五六日天1-7])\\s*(?:第\\s*)?(\\d{1,2})(?:\\s*[-~～—–至]\\s*(\\d{1,2}))?\\s*节"
        ).matchEntire(raw.trim()) ?: return null
        val weekday = parseWeekday(match.groupValues[1]) ?: return null
        val start = match.groupValues[2].toIntOrNull() ?: return null
        val end = match.groupValues[3].toIntOrNull() ?: start
        return (weekday to start..end).takeIf { end >= start }
    }

    private fun parseDetailedTime(
        rawTime: String,
        rawWeekday: String,
        rawStartSection: String,
        rawEndSection: String,
        rawSections: String
    ): Pair<Int, IntRange>? {
        if (rawTime.contains("星期") || rawTime.contains("周")) return parseCombinedClassTime(rawTime)
        val weekday = parseWeekday(rawWeekday) ?: return null
        val range = if (rawStartSection.isNotBlank() || rawEndSection.isNotBlank()) {
            val start = parseSection(rawStartSection) ?: return null
            val end = parseSection(rawEndSection) ?: return null
            start..end
        } else {
            val raw = rawSections.ifBlank { rawTime }
            val parsed = parseSectionRange(raw) ?: return null
            val start = parsed.first ?: return null
            val end = parsed.second ?: return null
            start..end
        }
        return (weekday to range).takeIf { range.last >= range.first }
    }

    private fun splitClassNames(raw: String): List<String> = raw
        .split(Regex("[,，;；、|\\n\\r]+"))
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()

    private fun buildDetailedNote(record: ImportedRecord): String = buildString {
        append("表格导入")
        if (record.dateText.isNotBlank()) append("；日期：").append(record.dateText)
        if (record.content.isNotBlank()) append("；授课内容：").append(record.content)
        if (record.teachingClassName.isNotBlank()) append("；教学班：").append(record.teachingClassName)
        if (record.department.isNotBlank()) append("；开课部门：").append(record.department)
        append("；来源行：").append(record.sourceRowNumber)
    }

    private fun rowsToCourses(
        rows: List<List<String>>,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        selectedWeeks: Set<Int>?
    ): SpreadsheetParseResult {
        if (rows.isEmpty()) throw SpreadsheetFormatException("表格为空")
        val headers = findHeaders(rows) ?: throw SpreadsheetFormatException(
            "未找到课表表头；至少需要课程名称、星期，以及开始/结束节数或节次"
        )
        val courses = mutableListOf<Course>()
        val issues = mutableListOf<SpreadsheetParseIssue>()
        val colorAssigner = CourseColorPalette.Assigner()
        var requiresWeeks = false
        for (index in headers.rowIndex + 1 until rows.size.coerceAtMost(MAX_ROWS)) {
            val row = rows[index]
            if (row.all(String::isBlank)) continue
            val name = cell(row, headers.name).trim()
            if (name.isBlank()) {
                issues += SpreadsheetParseIssue(index + 1, null, "课程名称为空")
                continue
            }
            val weekday = parseWeekday(cell(row, headers.weekday))
            val range = if (headers.start != null && headers.end != null) {
                parseSection(cell(row, headers.start)) to parseSection(cell(row, headers.end))
            } else {
                parseSectionRange(cell(row, headers.sections))
            }
            val startSection = range?.first
            val endSection = range?.second
            if (weekday == null || startSection == null || endSection == null ||
                startSection !in 1..maxSection || endSection !in startSection..maxSection
            ) {
                issues += SpreadsheetParseIssue(index + 1, name, "星期或节次无法识别/超出当前作息范围")
                continue
            }

            val rawWeeks = cell(row, headers.weeks).trim()
            if (rawWeeks.isBlank() && selectedWeeks == null) {
                requiresWeeks = true
                issues += SpreadsheetParseIssue(index + 1, name, "未填写周次，请选择适用周次")
                continue
            }
            val weekRule = if (rawWeeks.isBlank()) {
                WeekRuleParser.parse(WeekRuleParser.formatCustomWeeks(selectedWeeks.orEmpty()))
            } else {
                WeekRuleParser.parse(rawWeeks)
            }
            if (weekRule == null || weekRule.startWeek !in 1..totalWeeks ||
                weekRule.endWeek !in weekRule.startWeek..totalWeeks ||
                weekRule.customWeeks.any { it !in 1..totalWeeks }
            ) {
                issues += SpreadsheetParseIssue(index + 1, name, "周次无法识别或超出当前学期 $totalWeeks 周")
                continue
            }
            courses += Course(
                semesterId = semesterId,
                name = name.take(200),
                room = cell(row, headers.room).trim().ifBlank { "未填写" }.take(120),
                teacher = cell(row, headers.teacher).trim().ifBlank { "未填写" }.take(120),
                weekday = weekday,
                startSection = startSection,
                endSection = endSection,
                startWeek = weekRule.startWeek,
                endWeek = weekRule.endWeek,
                weekMode = weekRule.weekMode,
                customWeeks = weekRule.customWeeks,
                colorHex = colorAssigner.colorFor(name),
                note = "表格导入"
            )
        }
        if (courses.isEmpty() && !requiresWeeks) {
            val detail = issues.firstOrNull()?.message ?: "没有可导入的课程记录"
            throw SpreadsheetFormatException(detail)
        }
        return SpreadsheetParseResult(courses, issues, requiresWeekSelection = requiresWeeks)
    }

    private fun findHeaders(rows: List<List<String>>): Headers? {
        for (rowIndex in 0 until rows.size.coerceAtMost(20)) {
            val normalized = rows[rowIndex].take(MAX_COLUMNS).map(::normalizeHeader)
            fun index(vararg aliases: String): Int? = normalized.indexOfFirst { it in aliases }.takeIf { it >= 0 }
            val name = index("课程名称", "课程名", "课程", "coursename", "course", "subject") ?: continue
            val weekday = index("星期", "周几", "星期几", "weekday", "day") ?: continue
            val start = index("开始节数", "开始节次", "起始节数", "起始节次", "startsection", "start")
            val end = index("结束节数", "结束节次", "终止节数", "终止节次", "endsection", "end")
            val sections = index("节次", "上课节次", "sections", "section")
            if ((start == null || end == null) && sections == null) continue
            return Headers(
                rowIndex = rowIndex,
                name = name,
                weekday = weekday,
                start = start,
                end = end,
                sections = sections,
                teacher = index("老师", "教师", "任课教师", "teacher", "instructor"),
                room = index("地点", "教室", "上课地点", "room", "location"),
                weeks = index("周数", "周次", "上课周次", "weeks", "week")
            )
        }
        return null
    }

    private fun normalizeHeader(value: String): String = value.trim().lowercase(Locale.ROOT)
        .replace(Regex("[\\s_()（）\\-]+"), "")

    private fun cell(row: List<String>, index: Int?): String {
        if (index == null || index !in row.indices) return ""
        return row[index].also { if (it.length > MAX_CELL_CHARS) throw SpreadsheetInputTooLargeException() }
    }

    private fun parseWeekday(value: String): Int? {
        val normalized = value.trim().lowercase(Locale.ROOT).replace("星期", "").replace("周", "")
        return when (normalized) {
            "1", "一", "mon", "monday" -> 1
            "2", "二", "tue", "tues", "tuesday" -> 2
            "3", "三", "wed", "wednesday" -> 3
            "4", "四", "thu", "thur", "thurs", "thursday" -> 4
            "5", "五", "fri", "friday" -> 5
            "6", "六", "sat", "saturday" -> 6
            "7", "日", "天", "sun", "sunday" -> 7
            else -> null
        }
    }

    private fun parseSection(value: String): Int? = Regex("\\d{1,2}").find(value)?.value?.toIntOrNull()

    private fun parseSectionRange(value: String): Pair<Int?, Int?>? {
        val numbers = Regex("\\d{1,2}").findAll(value).map { it.value.toIntOrNull() }.filterNotNull().take(2).toList()
        if (numbers.isEmpty()) return null
        return numbers.first() to (numbers.getOrNull(1) ?: numbers.first())
    }

    private fun readBounded(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) throw SpreadsheetInputTooLargeException()
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun decodeCsv(bytes: ByteArray): String {
        val clean = if (bytes.size >= 3 && bytes[0] == 0xef.toByte() && bytes[1] == 0xbb.toByte() && bytes[2] == 0xbf.toByte()) {
            bytes.copyOfRange(3, bytes.size)
        } else bytes
        return try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(clean)).toString()
        } catch (_: CharacterCodingException) {
            Charset.forName("GB18030").decode(ByteBuffer.wrap(clean)).toString()
        }
    }

    private fun readCsv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var quoteLine = 1
        var lineNumber = 1
        var index = 0
        // 空行保留占位，sourceRowNumber/issue 行号与物理行一致（与 xlsx 的空行占位对齐）。
        fun appendRow(current: List<String>) {
            if (rows.size >= MAX_ROWS) throw SpreadsheetInputTooLargeException()
            if (current.size > MAX_COLUMNS || current.any { it.length > MAX_CELL_CHARS }) {
                throw SpreadsheetInputTooLargeException()
            }
            rows += current
        }
        while (index < text.length) {
            val ch = text[index]
            when {
                ch == '"' && quoted && index + 1 < text.length && text[index + 1] == '"' -> {
                    cell.append('"'); index++
                }
                ch == '"' -> {
                    quoted = !quoted
                    if (quoted) quoteLine = lineNumber
                }
                ch == ',' && !quoted -> { row += cell.toString(); cell.setLength(0) }
                ch == '\n' && !quoted -> {
                    row += cell.toString().trimEnd('\r'); cell.setLength(0)
                    appendRow(row.toList())
                    row = mutableListOf()
                    lineNumber++
                }
                else -> cell.append(ch)
            }
            index++
        }
        if (quoted) throw SpreadsheetFormatException("第 $quoteLine 行引号未闭合")
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row += cell.toString().trimEnd('\r')
            appendRow(row)
        }
        return rows
    }

    private data class Workbook(
        val sheets: Map<Int, ByteArray>,
        val shared: List<String>,
        val dateSystem1904: Boolean
    )
    private data class Worksheet(val rows: List<List<String>>, val merges: List<String>)

    private fun readXlsx(bytes: ByteArray): Workbook {
        var sharedStrings: ByteArray? = null
        var workbookXml: ByteArray? = null
        val worksheets = mutableMapOf<Int, ByteArray>()
        var total = 0
        var entries = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++entries > 512) throw SpreadsheetInputTooLargeException()
                val name = entry.name.replace('\\', '/')
                val sheetNumber = Regex("^xl/worksheets/sheet(\\d+)\\.xml$").matchEntire(name)
                    ?.groupValues?.get(1)?.toIntOrNull()
                val keep = name == "xl/sharedStrings.xml" || name == "xl/workbook.xml" || sheetNumber != null
                val output = if (keep) ByteArrayOutputStream() else null
                val buffer = ByteArray(8192)
                while (true) {
                    val read = zip.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_UNZIPPED_BYTES) throw SpreadsheetInputTooLargeException()
                    output?.write(buffer, 0, read)
                }
                val content = output?.toByteArray()
                if (name == "xl/sharedStrings.xml") sharedStrings = content
                if (name == "xl/workbook.xml") workbookXml = content
                if (sheetNumber != null && content != null) worksheets[sheetNumber] = content
                zip.closeEntry()
            }
        }
        if (worksheets.isEmpty()) throw SpreadsheetFormatException("Excel 文件没有可读取的工作表")
        val strings = sharedStrings?.let(::parseSharedStrings).orEmpty()
        return Workbook(worksheets, strings, workbookXml?.let(::parseDateSystem1904) == true)
    }

    private fun parseDateSystem1904(bytes: ByteArray): Boolean {
        var enabled = false
        parseXml(bytes, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                if (qName.substringAfter(':') == "workbookPr") {
                    enabled = attributes.getValue("date1904") in setOf("1", "true", "TRUE")
                }
            }
        })
        return enabled
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val result = mutableListOf<String>()
        var inItem = false
        var inText = false
        var value = StringBuilder()
        parseXml(bytes, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes?) {
                when (qName.substringAfter(':')) {
                    "si" -> { inItem = true; value = StringBuilder() }
                    "t" -> if (inItem) inText = true
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inText) {
                    if (value.length + length > MAX_CELL_CHARS) throw SpreadsheetInputTooLargeException()
                    value.append(ch, start, length)
                }
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (qName.substringAfter(':')) {
                    "t" -> inText = false
                    "si" -> {
                        if (result.size >= MAX_SHARED_STRINGS) throw SpreadsheetInputTooLargeException()
                        result += value.toString()
                        inItem = false
                    }
                }
            }
        })
        return result
    }

    private fun parseWorksheet(bytes: ByteArray, shared: List<String>): Worksheet {
        val result = mutableListOf<List<String>>()
        val merges = mutableListOf<String>()
        var rowNumber = 0
        var rowCells = mutableMapOf<Int, String>()
        var fallbackColumn = 0
        var cellColumn = -1
        var cellType = ""
        var cellValue = StringBuilder()
        var captureValue = false
        parseXml(bytes, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                when (qName.substringAfter(':')) {
                    "row" -> {
                        rowNumber = attributes.getValue("r")?.toIntOrNull() ?: (result.size + 1)
                        if (rowNumber !in 1..MAX_ROWS || rowNumber <= result.size) {
                            throw SpreadsheetFormatException("工作表行号无效或超出范围")
                        }
                        while (result.size < rowNumber - 1) result += emptyList<String>()
                        rowCells = mutableMapOf()
                        fallbackColumn = 0
                    }
                    "c" -> {
                        val reference = attributes.getValue("r").orEmpty()
                        cellColumn = if (reference.isBlank()) fallbackColumn else {
                            val cellRow = reference.dropWhile(Char::isLetter).toIntOrNull()
                            if (!Regex("[A-Z]{1,3}[1-9][0-9]{0,5}").matches(reference) || cellRow != rowNumber) {
                                throw SpreadsheetFormatException("单元格坐标无效：$reference")
                            }
                            columnIndex(reference.takeWhile(Char::isLetter))
                        }
                        fallbackColumn = cellColumn + 1
                        cellType = attributes.getValue("t").orEmpty()
                        cellValue = StringBuilder()
                    }
                    "v" -> captureValue = true
                    "t" -> if (cellType == "inlineStr") captureValue = true
                    "mergeCell" -> {
                        if (merges.size >= MAX_MERGES) throw SpreadsheetInputTooLargeException()
                        merges += attributes.getValue("ref").orEmpty()
                    }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (captureValue) {
                    if (cellValue.length + length > MAX_CELL_CHARS) throw SpreadsheetInputTooLargeException()
                    cellValue.append(ch, start, length)
                }
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (qName.substringAfter(':')) {
                    "v", "t" -> captureValue = false
                    "c" -> {
                        val raw = cellValue.toString()
                        val value = if (cellType == "s") {
                            val sharedIndex = raw.toIntOrNull()
                                ?: throw SpreadsheetFormatException("共享字符串索引无效")
                            shared.getOrNull(sharedIndex)
                                ?: throw SpreadsheetFormatException("共享字符串索引超出范围")
                        } else raw
                        if (value.isNotEmpty()) {
                            if (cellColumn !in 0 until MAX_COLUMNS) throw SpreadsheetInputTooLargeException()
                            rowCells[cellColumn] = value
                        }
                    }
                    "row" -> {
                        val width = (rowCells.keys.maxOrNull()?.plus(1) ?: 0).coerceAtMost(MAX_COLUMNS)
                        result += List(width) { column -> rowCells[column].orEmpty() }
                    }
                }
            }
        })
        return Worksheet(result, merges)
    }

    private fun columnIndex(letters: String): Int {
        if (letters.isBlank()) return -1
        var value = 0
        for (ch in letters.uppercase(Locale.ROOT)) {
            if (ch !in 'A'..'Z') return -1
            value = value * 26 + (ch - 'A' + 1)
        }
        return value - 1
    }

    private fun parseXml(bytes: ByteArray, handler: DefaultHandler) {
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        val reader = factory.newSAXParser().xmlReader.apply {
            contentHandler = handler
            errorHandler = handler
            entityResolver = org.xml.sax.EntityResolver { _, _ ->
                throw SAXException("External XML entities are not allowed")
            }
        }
        try {
            reader.parse(InputSource(ByteArrayInputStream(bytes)))
        } catch (error: SpreadsheetInputTooLargeException) {
            throw error
        } catch (error: SpreadsheetFormatException) {
            throw error
        } catch (_: Exception) {
            throw SpreadsheetFormatException("Excel XML 结构无效或包含不允许的外部实体")
        }
    }
}
