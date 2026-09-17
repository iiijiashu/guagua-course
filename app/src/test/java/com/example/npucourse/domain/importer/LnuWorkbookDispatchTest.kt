package com.example.npucourse.domain.importer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertTrue
import org.junit.Test

class LnuWorkbookDispatchTest {
    @Test
    fun coverSheetBeforeThirteenLnuWeeksFailsClosedInsteadOfOfferingOneSheet() {
        val worksheets = listOf(coverSheet()) + (1..13).map { week ->
            lnuSheet(LocalDate.of(2025, 8, 25).plusWeeks((week - 1).toLong()))
        }

        val error = expectFormatException { parse(workbook(worksheets)) }

        assertTrue(error.message, error.message.orEmpty().contains("辽宁大学"))
    }

    @Test
    fun malformedFirstLnuWeekWithTwelveValidWeeksFailsClosedInsteadOfOfferingOneSheet() {
        val worksheets = (1..13).map { week ->
            lnuSheet(
                monday = LocalDate.of(2025, 8, 25).plusWeeks((week - 1).toLong()),
                validTitle = week != 1
            )
        }

        val error = expectFormatException { parse(workbook(worksheets)) }

        assertTrue(error.message, error.message.orEmpty().contains("辽宁大学"))
    }

    private fun parse(bytes: ByteArray): SpreadsheetParseResult = SpreadsheetTimetableParser.parse(
        input = ByteArrayInputStream(bytes),
        semesterId = 91,
        totalWeeks = 20,
        maxSection = 12,
        options = SpreadsheetParseOptions(
            semesterStartMillis = LocalDate.of(2025, 8, 25).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
            semesterZoneId = "UTC",
            selectedClassName = "1"
        )
    )

    private fun expectFormatException(block: () -> Unit): SpreadsheetFormatException {
        try {
            block()
        } catch (error: SpreadsheetFormatException) {
            return error
        }
        throw AssertionError("Expected SpreadsheetFormatException; unsafe worksheet selection was returned")
    }

    private fun coverSheet(): WorksheetFixture = WorksheetFixture(
        cells = mapOf(Cell(0, 0) to "辽宁大学课表说明：以下工作表按周排列")
    )

    private fun lnuSheet(monday: LocalDate, validTitle: Boolean = true): WorksheetFixture {
        val cells = linkedMapOf<Cell, String>()
        cells[Cell(0, 1)] = if (validTitle) {
            "亚澳商学院2024级2025年秋季课程表 （Timetable for 2024 Intakes)--【LU Courses】"
        } else {
            "亚澳商学院课表标题损坏"
        }
        val dayNames = listOf(
            "MONDAY 一", "TUESDAY 二", "WEDNESDAY 三", "THURSDAY 四",
            "FRIDAY 五", "SATURDAY 六", "SUNDAY 日"
        )
        val dateFormat = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        val classes = listOf("思创 CT1") + (1..12).map(Int::toString) + "思创 CT2"
        for (day in 0..6) {
            val firstColumn = 1 + day * 14
            cells[Cell(1, firstColumn)] = "${dayNames[day]} ${monday.plusDays(day.toLong()).format(dateFormat)}"
            for (headerRow in listOf(2, 7, 12)) {
                classes.forEachIndexed { offset, name -> cells[Cell(headerRow, firstColumn + offset)] = name }
            }
        }
        listOf(
            3 to "8:30-9:15", 4 to "9:20-10:05", 5 to "10:25-11:10", 6 to "11:15-12:00",
            7 to "LUNCH", 8 to "13:30-14:15", 9 to "14:20-15:05", 10 to "15:25-16:10",
            11 to "16:15-17:00", 12 to "DINNER", 13 to "17:45-19:20\n(5 mins' break)",
            14 to "19:30-21:05\n(5 mins' break)"
        ).forEach { (row, value) -> cells[Cell(row, 0)] = value }
        cells[Cell(15, 0)] = "Teaching Weeks: 1-16；课表更新在亚澳商学院官网同步。"
        cells[Cell(3, 2)] = "每周课程\n教师甲\n博雅楼407"
        return WorksheetFixture(cells, merges = listOf("C4:C5"))
    }

    private fun workbook(worksheets: List<WorksheetFixture>): ByteArray =
        ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                fun entry(name: String, content: String) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
                entry("[Content_Types].xml", contentTypes(worksheets.size))
                entry("_rels/.rels", packageRelationships())
                entry("xl/workbook.xml", workbookXml(worksheets.size))
                entry("xl/_rels/workbook.xml.rels", workbookRelationships(worksheets.size))
                worksheets.forEachIndexed { index, sheet ->
                    entry("xl/worksheets/sheet${index + 1}.xml", worksheetXml(sheet))
                }
            }
        }.toByteArray()

    private fun worksheetXml(fixture: WorksheetFixture): String {
        val rows = fixture.cells.entries.groupBy { it.key.row }.toSortedMap().entries.joinToString("") { (row, cells) ->
            val encoded = cells.sortedBy { it.key.column }.joinToString("") { (cell, value) ->
                val preserve = if (value.any(Char::isWhitespace)) " xml:space=\"preserve\"" else ""
                "<c r=\"${cell.coordinate()}\" t=\"inlineStr\"><is><t$preserve>${xml(value)}</t></is></c>"
            }
            "<row r=\"${row + 1}\">$encoded</row>"
        }
        val merges = fixture.merges.takeIf { it.isNotEmpty() }?.joinToString(
            prefix = "<mergeCells count=\"${fixture.merges.size}\">",
            postfix = "</mergeCells>"
        ) { "<mergeCell ref=\"$it\"/>" }.orEmpty()
        return """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>$rows</sheetData>$merges
            </worksheet>
        """.trimIndent().trim()
    }

    private fun contentTypes(sheetCount: Int): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
          <Default Extension="xml" ContentType="application/xml"/>
          <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
          ${(1..sheetCount).joinToString("") { "<Override PartName=\"/xl/worksheets/sheet$it.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" }}
        </Types>
    """.trimIndent().trim()

    private fun packageRelationships(): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
        </Relationships>
    """.trimIndent().trim()

    private fun workbookXml(sheetCount: Int): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
          <sheets>${(1..sheetCount).joinToString("") { "<sheet name=\"Sheet$it\" sheetId=\"$it\" r:id=\"rId$it\"/>" }}</sheets>
        </workbook>
    """.trimIndent().trim()

    private fun workbookRelationships(sheetCount: Int): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          ${(1..sheetCount).joinToString("") { "<Relationship Id=\"rId$it\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet$it.xml\"/>" }}
        </Relationships>
    """.trimIndent().trim()

    private fun xml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private data class WorksheetFixture(
        val cells: Map<Cell, String>,
        val merges: List<String> = emptyList()
    )

    private data class Cell(val row: Int, val column: Int) {
        fun coordinate(): String = columnName(column) + (row + 1)
    }

    private companion object {
    fun columnName(index: Int): String {
        var value = index + 1
        val result = StringBuilder()
        while (value > 0) {
            result.append(('A'.code + (value - 1) % 26).toChar())
            value = (value - 1) / 26
        }
        return result.reverse().toString()
    }
    }
}
