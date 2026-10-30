package com.example.npucourse.domain.importer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Red-team adversarial tests for the file-import parsers.
 *
 * "defect*" tests assert the DESIRED behaviour (they were red against the unfixed parser and
 * turned green after the fix); "fuzz*" tests pin the ACTUAL behaviour of hostile inputs that is
 * intentionally kept (regression baseline).
 *
 * 修复阶段按任务语义调整过的断言：未闭合引号改为 fail-fast、空行行号对齐物理行、
 * 裸“单周/双周”改为挂起选周。
 */
class AdversarialSpreadsheetTest {
    private val detailedHeader = "学年学期,周次,日期,上课时间,课程名称,授课内容,教师姓名,上课地点,教学班组成,教学班名称,开课部门"

    // ---------------------------------------------------------------- defect 2: pseudo .xls (HTML saved as .xls) is not sniffed
    // SpreadsheetTimetableParser.parse (lines 98-105) dispatches purely on magic bytes:
    // PK -> xlsx, OLE2 -> xls, else -> CSV. HTML bytes fall into the CSV branch and end up as a
    // garbage mapping preview (requiresMapping + headers like "<!DOCTYPE html>...") instead of an
    // explicit "this is a web page" error. Contrast: OLE2-encrypted .xls IS handled explicitly
    // (XlsWorkbookReader.kt:310 RECORD_FILEPASS -> SpreadsheetFormatException("该 Excel 文件已加密…")).

    @Test
    fun defectPseudoXlsHtmlBytesGetExplicitFormatErrorNotGarbageMappingPreview() {
        val html = "<!DOCTYPE html><html><body><table><tr><td>课程</td></tr></table></body></html>"
        val outcome = runCatching {
            SpreadsheetTimetableParser.parse(ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)), 7, 20, 13)
        }
        val result = outcome.getOrNull()
        val exception = outcome.exceptionOrNull()
        val explicitError = exception is SpreadsheetFormatException ||
            result?.issues?.any {
                it.message.contains("网页") || it.message.contains("HTML") || it.message.contains("格式")
            } == true
        val garbageHeaders = result?.inspection?.headers
            ?.filter { it.contains("<!DOCTYPE") || it.contains("<html") }
            .orEmpty()
        assertTrue(
            "伪 .xls（HTML 存成 .xls）应被明确拒绝；实际 exception=${exception?.message ?: "无"}, " +
                "requiresMapping=${result?.requiresMapping}, issues=${result?.issues?.map { it.message }}, " +
                "inspection.headers=$garbageHeaders",
            explicitError && garbageHeaders.isEmpty()
        )
    }

    @Test
    fun defectPseudoXlsGbkEncodedHtmlAlsoFallsIntoCsvGarbagePreview() {
        val html = "<!DOCTYPE html><html><body><table><tr><td>课程名称</td><td>星期一</td></tr></table></body></html>"
        val bytes = html.toByteArray(Charset.forName("GB18030"))
        val outcome = runCatching {
            SpreadsheetTimetableParser.parse(ByteArrayInputStream(bytes), 7, 20, 13)
        }
        val result = outcome.getOrNull()
        val garbageHeaders = result?.inspection?.headers
            ?.filter { it.contains("<!DOCTYPE") || it.contains("<html") }
            .orEmpty()
        assertTrue(
            "GBK 编码的伪 .xls 同样应被明确拒绝；实际 exception=${outcome.exceptionOrNull()?.message ?: "无"}, " +
                "requiresMapping=${result?.requiresMapping}, garbageHeaders=$garbageHeaders",
            outcome.exceptionOrNull() is SpreadsheetFormatException && garbageHeaders.isEmpty()
        )
    }

    // ---------------------------------------------------------------- fuzz: CSV dialect

    @Test
    fun fuzzCsvQuotedFieldsKeepCommasAndEmbeddedNewlines() {
        val csv = listOf(
            detailedHeader,
            "2026-2027-1,1,,星期二 1-2节,\"数据分析, 进阶\",\"第一章\n第二章\",崔老师,A101,目标班,c1,学院"
        ).joinToString("\n")
        val result = SpreadsheetTimetableParser.parse(ByteArrayInputStream(csv.toByteArray()), 7, 20, 13)
        assertEquals(1, result.records.size)
        assertEquals("数据分析, 进阶", result.courses.single().name)
        assertTrue("引号内换行应保留在单元格内", result.records.single().content.contains("\n"))
    }

    @Test
    fun defectCsvUnterminatedQuoteFailsFastWithPhysicalRowNumber() {
        val csv = detailedHeader + "\n" +
            "2026-2027-1,1,,星期二 1-2节,\"数据分析,进阶\n第二章,崔老师,A101,目标班,c1,学院"
        val outcome = runCatching {
            SpreadsheetTimetableParser.parse(ByteArrayInputStream(csv.toByteArray()), 7, 20, 13)
        }
        // Desired: 未闭合引号必须 fail-fast 并报出开引号所在物理行，而不是把文件尾静默并进单元格。
        val exception = outcome.exceptionOrNull()
        assertTrue(
            "未闭合引号应报 SpreadsheetFormatException 且含物理行号；实际 exception=${exception?.let { "${it::class.simpleName}: ${it.message}" } ?: "无"}",
            exception is SpreadsheetFormatException &&
                exception.message.orEmpty().contains("第 2 行") &&
                exception.message.orEmpty().contains("引号未闭合")
        )
    }

    @Test
    fun fuzzCsvGbkBytesFallBackToGb18030InsteadOfMojibake() {
        val csv = detailedHeader + "\n2026-2027-1,1,,星期二 1-2节,数据结构,第一章,崔老师,A101,目标班,c1,学院"
        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray(Charset.forName("GB18030"))), 7, 20, 13
        )
        assertEquals("数据结构", result.courses.single().name)
        assertEquals(2, result.courses.single().weekday)
    }

    @Test
    fun regressionCsvBlankLineKeepsRecordAndIssueRowNumbersOnPhysicalLines() {
        // 第 2 行是纯空行，第 3 行课程名称为空：记录与 issue 的行号都必须等于物理行号。
        val csv = detailedHeader + "\n\n2026-2027-1,1,,星期二 1-2节,,第一章,崔老师,A101,目标班,c1,学院"
        val result = SpreadsheetTimetableParser.parse(ByteArrayInputStream(csv.toByteArray()), 7, 20, 13)
        assertEquals(1, result.records.size)
        assertEquals(
            "空行占位后记录行号应与物理行一致",
            3, result.records.single().sourceRowNumber
        )
        assertEquals(
            "空行占位后 issue 行号应与物理行一致",
            3, result.issues.single().rowNumber
        )
    }

    // ---------------------------------------------------------------- fuzz: merged-cell addresses

    private fun xlsxWithMerge(mergeRef: String): ByteArray {
        fun cell(ref: String, text: String) = "<c r=\"$ref\" t=\"inlineStr\"><is><t>$text</t></is></c>"
        val xml = "<worksheet><sheetData><row r=\"1\">" + cell("A1", "节次") +
            listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
                .mapIndexed { i, day -> cell("${('B'.code + i).toChar()}1", day) }.joinToString("") +
            "</row><row r=\"2\">${cell("A2", "1")}${cell("B2", "数学@A101\n1-16周")}</row>" +
            "<row r=\"3\">${cell("A3", "2")}</row></sheetData>" +
            "<mergeCells><mergeCell ref=\"$mergeRef\"/></mergeCells></worksheet>"
        return ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
                zip.write(xml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }.toByteArray()
    }

    @Test
    fun fuzzMergedCellAddressA10000IsRejectedEvenThoughRowIsWithinMaxRows() {
        val outcome = runCatching {
            SpreadsheetTimetableParser.parse(ByteArrayInputStream(xlsxWithMerge("A10000:B10001")), 7, 20, 13)
        }
        // SpreadsheetGridParser.address only accepts rows 1..9999 ([1-9][0-9]{0,3}) while the very
        // same file's CELL references allow up to 6 digits and MAX_ROWS is 100_000, so a perfectly
        // ordinary merge far below the workbook limit aborts the entire import.
        // Desired: such an in-range merge must not kill the whole import. (red)
        val exception = outcome.exceptionOrNull()
        assertTrue(
            "A10000 合并地址在 MAX_ROWS=100000 之内，不应整表拒绝；实际 exception=${exception?.let { "${it::class.simpleName}: ${it.message}" } ?: "无"}",
            exception == null && outcome.getOrNull()?.courses?.single()?.name == "数学"
        )
    }

    @Test
    fun fuzzMergedCellAddressAA1IsAcceptedAndIgnoredWhenItTouchesNoCourse() {
        val result = SpreadsheetTimetableParser.parse(ByteArrayInputStream(xlsxWithMerge("AA1:AA2")), 7, 20, 13)
        assertEquals("数学", result.courses.single().name)
    }

    // ---------------------------------------------------------------- fuzz: bare parity word in the Chinese matrix dialect

    private fun chineseMatrixCsv(vararg dataRows: String) =
        (listOf(",星期一,星期二,星期三,星期四,星期五") + dataRows).joinToString("\n")

    @Test
    fun defectBareParitySuffixSuspendsForWeekSelectionThenImportsOddWeeks() {
        // "@课程名@教室" 网格方言支持裸 "单周"/"双周"；中文矩阵方言此前把裸词转给 WeekRuleParser
        // 而直接丢课。期望语义与网格方言一致：先挂起等待选周，选周后按奇数周导入。
        val csv = chineseMatrixCsv(
            "一,数学/MA101/(1-2节)单周/教A/王老师",
            "二,英语/MA102/(3-4节)1-16周/教B/李老师"
        )
        val pending = SpreadsheetTimetableParser.parse(ByteArrayInputStream(csv.toByteArray()), 7, 20, 13)
        assertTrue(
            "裸词“单周”应挂起等待选周而不是丢课；实际 courses=${pending.courses.map { it.name }}, " +
                "requiresWeekSelection=${pending.requiresWeekSelection}, " +
                "issues=${pending.issues.map { "${it.rowNumber}:${it.courseName}:${it.message}" }}",
            pending.requiresWeekSelection && pending.courses.none { it.name == "数学" } &&
                pending.issues.none { it.courseName == "数学" && it.message.contains("无法识别") }
        )
        val imported = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray()), 7, 20, 13, selectedWeeks = setOf(1, 2, 3, 4)
        )
        val math = imported.courses.firstOrNull { it.name == "数学" }
        assertTrue(
            "选周后“单周”应按奇数周导入；实际 courses=${imported.courses.map { "${it.name}:${it.weekMode}:${it.customWeeks}" }}",
            math != null && math.weekday == 1 && math.startWeek == 1 && math.endWeek == 3 &&
                (math.weekMode == com.example.npucourse.domain.model.WeekMode.ODD || math.customWeeks == setOf(1, 3))
        )
        // 显式周次的课程不受选周影响。
        val english = imported.courses.firstOrNull { it.name == "英语" }
        assertTrue(
            "显式 1-16 周的课程应完整保留；实际 english=${english?.let { "${it.weekMode} ${it.startWeek}-${it.endWeek}" }}",
            english != null && english.weekMode == com.example.npucourse.domain.model.WeekMode.EVERY &&
                english.startWeek == 1 && english.endWeek == 16
        )
    }

    @Test
    fun defectBareParityWordAloneDoesNotBecomeAPhantomCourse() {
        val csv = chineseMatrixCsv("一,单周")
        val outcome = runCatching {
            SpreadsheetTimetableParser.parse(
                ByteArrayInputStream(csv.toByteArray()), 7, 20, 13, selectedWeeks = setOf(3)
            )
        }
        // 裸“单周”单独成行没有课程名可挂靠：不应生成名为“单周”的课程，
        // 整表无课程时按既有约定抛“没有可识别的课程”。
        val result = outcome.getOrNull()
        assertTrue(
            "独立“单周”不应成为幽灵课程；实际 exception=${outcome.exceptionOrNull()?.let { "${it::class.simpleName}: ${it.message}" } ?: "无"}, " +
                "courses=${result?.courses?.map { it.name }}",
            result == null || result.courses.none { it.name == "单周" }
        )
    }
}
