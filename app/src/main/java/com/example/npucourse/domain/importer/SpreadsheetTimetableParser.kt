package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseColorPalette
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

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
    val requiresWorksheetSelection: Boolean = false
)

class SpreadsheetInputTooLargeException : IllegalArgumentException("Spreadsheet exceeds safety limits")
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
    private const val MAX_UNZIPPED_BYTES = 16 * 1024 * 1024
    internal const val MAX_ROWS = 5000
    internal const val MAX_COLUMNS = 64
    internal const val MAX_CELL_CHARS = 1000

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
        worksheetNumber: Int? = null
    ): SpreadsheetParseResult {
        require(totalWeeks in 1..30 && maxSection in 1..32)
        require(selectedWeeks == null || selectedWeeks.isNotEmpty() && selectedWeeks.all { it in 1..totalWeeks })
        val bytes = readBounded(input, MAX_INPUT_BYTES)
        return when {
            bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte() ->
                parseXlsxWorkbook(bytes, semesterId, totalWeeks, maxSection, selectedWeeks, worksheetNumber)
            isOle2Container(bytes) ->
                parseXlsWorkbook(bytes, semesterId, totalWeeks, maxSection, selectedWeeks, worksheetNumber)
            else -> rowsToCourses(readCsv(decodeCsv(bytes)), semesterId, totalWeeks, maxSection, selectedWeeks)
        }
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
        selectedWeeks: Set<Int>?
    ): SpreadsheetParseResult = when {
        findHeaders(rows) != null -> rowsToCourses(rows, semesterId, totalWeeks, maxSection, selectedWeeks)
        ChineseMatrixGridParser.applies(rows) ->
            ChineseMatrixGridParser.parse(rows, semesterId, totalWeeks, maxSection, selectedWeeks)
        else -> SpreadsheetGridParser.parse(rows, merges, semesterId, totalWeeks, maxSection, selectedWeeks)
    }

    private fun parseXlsxWorkbook(
        bytes: ByteArray,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        selectedWeeks: Set<Int>?,
        worksheetNumber: Int?
    ): SpreadsheetParseResult {
        val workbook = readXlsx(bytes)
        val numbers = workbook.sheets.keys.sorted()
        if (worksheetNumber == null && numbers.size > 1) {
            return SpreadsheetParseResult(emptyList(), emptyList(), availableWorksheetNumbers = numbers, requiresWorksheetSelection = true)
        }
        val sheet = workbook.sheets[worksheetNumber ?: numbers.single()]
            ?: throw SpreadsheetFormatException("所选工作表不存在，请重新选择")
        val worksheet = parseWorksheet(sheet, workbook.shared)
        return parseGrid(worksheet.rows, worksheet.merges, semesterId, totalWeeks, maxSection, selectedWeeks)
            .copy(availableWorksheetNumbers = numbers)
    }

    private fun parseXlsWorkbook(
        bytes: ByteArray,
        semesterId: Long,
        totalWeeks: Int,
        maxSection: Int,
        selectedWeeks: Set<Int>?,
        worksheetNumber: Int?
    ): SpreadsheetParseResult {
        val sheets = XlsWorkbookReader.read(bytes)
        val numbers = (1..sheets.size).toList()
        if (worksheetNumber == null && numbers.size > 1) {
            return SpreadsheetParseResult(emptyList(), emptyList(), availableWorksheetNumbers = numbers, requiresWorksheetSelection = true)
        }
        val sheet = sheets.getOrNull((worksheetNumber ?: 1) - 1)
            ?: throw SpreadsheetFormatException("所选工作表不存在，请重新选择")
        val merges = sheet.merges.map { merge ->
            "${columnLetters(merge.firstCol)}${merge.firstRow + 1}:${columnLetters(merge.lastCol)}${merge.lastRow + 1}"
        }
        return parseGrid(sheet.rows, merges, semesterId, totalWeeks, maxSection, selectedWeeks)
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

    private fun cell(row: List<String>, index: Int?): String =
        if (index == null || index !in row.indices) "" else row[index].take(MAX_CELL_CHARS)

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
        val rows = mutableListOf<MutableList<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var index = 0
        while (index < text.length) {
            val ch = text[index]
            when {
                ch == '"' && quoted && index + 1 < text.length && text[index + 1] == '"' -> {
                    cell.append('"'); index++
                }
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> { row += cell.toString(); cell.setLength(0) }
                ch == '\n' && !quoted -> {
                    row += cell.toString().trimEnd('\r'); cell.setLength(0)
                    if (row.any(String::isNotBlank)) rows += row
                    row = mutableListOf()
                    if (rows.size >= MAX_ROWS) break
                }
                else -> cell.append(ch)
            }
            index++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row += cell.toString().trimEnd('\r')
            if (row.any(String::isNotBlank)) rows += row
        }
        return rows
    }

    private data class Workbook(val sheets: Map<Int, ByteArray>, val shared: List<String>)
    private data class Worksheet(val rows: List<List<String>>, val merges: List<String>)

    private fun readXlsx(bytes: ByteArray): Workbook {
        var sharedStrings: ByteArray? = null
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
                val keep = name == "xl/sharedStrings.xml" || sheetNumber != null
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
                if (sheetNumber != null && content != null) worksheets[sheetNumber] = content
                zip.closeEntry()
            }
        }
        if (worksheets.isEmpty()) throw SpreadsheetFormatException("Excel 文件没有可读取的工作表")
        val strings = sharedStrings?.let(::parseSharedStrings).orEmpty()
        return Workbook(worksheets, strings)
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val document = secureDocument(bytes)
        val nodes = document.getElementsByTagName("si")
        return buildList(nodes.length.coerceAtMost(50_000)) {
            for (i in 0 until nodes.length.coerceAtMost(50_000)) {
                val element = nodes.item(i) as? Element ?: continue
                val texts = element.getElementsByTagName("t")
                add(buildString {
                    for (j in 0 until texts.length) append(texts.item(j).textContent)
                }.take(MAX_CELL_CHARS))
            }
        }
    }

    private fun parseWorksheet(bytes: ByteArray, shared: List<String>): Worksheet {
        val document = secureDocument(bytes)
        val rowNodes = document.getElementsByTagName("row")
        val result = mutableListOf<List<String>>()
        for (i in 0 until rowNodes.length.coerceAtMost(MAX_ROWS)) {
            val rowElement = rowNodes.item(i) as? Element ?: continue
            val rowNumber = rowElement.getAttribute("r").toIntOrNull() ?: (result.size + 1)
            if (rowNumber !in 1..MAX_ROWS || rowNumber <= result.size) throw SpreadsheetFormatException("工作表行号无效或超出范围")
            while (result.size < rowNumber - 1) result += emptyList<String>()
            val cells = rowElement.getElementsByTagName("c")
            val values = MutableList(MAX_COLUMNS) { "" }
            var fallbackColumn = 0
            for (j in 0 until cells.length) {
                val cell = cells.item(j) as? Element ?: continue
                val reference = cell.getAttribute("r")
                val column = if (reference.isBlank()) fallbackColumn else {
                    if (!Regex("[A-Z]{1,2}[1-9][0-9]{0,3}").matches(reference) ||
                        reference.dropWhile(Char::isLetter).toIntOrNull() != rowNumber) {
                        throw SpreadsheetFormatException("单元格坐标无效：$reference")
                    }
                    columnIndex(reference.takeWhile(Char::isLetter))
                }
                if (column !in 0 until MAX_COLUMNS) throw SpreadsheetInputTooLargeException()
                fallbackColumn = (column + 1).coerceAtMost(MAX_COLUMNS - 1)
                val type = cell.getAttribute("t")
                val raw = when (type) {
                    "inlineStr" -> {
                        val texts = cell.getElementsByTagName("t")
                        buildString { for (k in 0 until texts.length) append(texts.item(k).textContent) }
                    }
                    else -> cell.getElementsByTagName("v").item(0)?.textContent.orEmpty()
                }
                values[column] = if (type == "s") {
                    raw.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                } else raw.take(MAX_CELL_CHARS)
            }
            result += values
        }
        val mergeNodes = document.getElementsByTagName("mergeCell")
        if (mergeNodes.length > MAX_ROWS * MAX_COLUMNS) throw SpreadsheetInputTooLargeException()
        val merges = (0 until mergeNodes.length).map { (mergeNodes.item(it) as Element).getAttribute("ref") }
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

    private fun secureDocument(bytes: ByteArray) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        isExpandEntityReferences = false
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
    }.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
}
