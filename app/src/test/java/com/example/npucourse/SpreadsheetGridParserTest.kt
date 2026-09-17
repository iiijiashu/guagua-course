package com.example.npucourse

import com.example.npucourse.domain.importer.SpreadsheetTimetableParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class SpreadsheetGridParserTest {
    private fun workbook(content: String, merge: String = "B2:B3", sheetCount: Int = 1): ByteArrayInputStream {
        fun cell(ref: String, text: String) = "<c r=\"$ref\" t=\"inlineStr\"><is><t>$text</t></is></c>"
        val xml = "<worksheet><sheetData><row r=\"1\">" + cell("A1", "节次") +
            listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").mapIndexed { i, day -> cell("${('B'.code+i).toChar()}1", day) }.joinToString("") +
            "</row><row r=\"2\">${cell("A2", "1")}${cell("B2", content)}</row><row r=\"3\">${cell("A3", "2")}</row></sheetData><mergeCells><mergeCell ref=\"$merge\"/></mergeCells></worksheet>"
        return ByteArrayInputStream(ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { zip ->
            for (number in 1..sheetCount) {
                zip.putNextEntry(ZipEntry("xl/worksheets/sheet$number.xml")); zip.write(xml.toByteArray()); zip.closeEntry()
            }
        } }.toByteArray())
    }

    @Test fun mergedGridWithExplicitWeeksPreservesPeriodSpan() {
        val result = SpreadsheetTimetableParser.parse(workbook("数学@A101\n1-16周"), 7, 20, 13)
        assertEquals("数学", result.courses.single().name)
        assertEquals("A101", result.courses.single().room)
        assertEquals(1, result.courses.single().startSection)
        assertEquals(2, result.courses.single().endSection)
    }

    @Test fun missingWeeksRequireSelectionAndNeverDefaultToSemester() {
        val result = SpreadsheetTimetableParser.parse(workbook("数学@A101"), 7, 20, 13)
        assertTrue(result.requiresWeekSelection)
        assertTrue(result.courses.isEmpty())
        val selected = SpreadsheetTimetableParser.parse(workbook("数学@A101"), 7, 20, 13, selectedWeeks = setOf(3, 7))
        assertEquals(setOf(3, 7), selected.courses.single().customWeeks)
    }

    @Test fun multipleMeetingsRetainSeparateOddEvenRules() {
        val result = SpreadsheetTimetableParser.parse(workbook("数学@A101\n1-16单周\n物理@B202\n教师：李老师\n2-16双周"), 7, 20, 13)
        assertEquals(listOf("数学", "物理"), result.courses.map { it.name })
        assertEquals(listOf(com.example.npucourse.domain.model.WeekMode.ODD, com.example.npucourse.domain.model.WeekMode.EVEN), result.courses.map { it.weekMode })
        assertEquals("李老师", result.courses.last().teacher)
    }

    @Test fun ambiguousDetailsAreNotInvented() {
        val result = SpreadsheetTimetableParser.parse(workbook("数学@A101\n李老师\n1-16周"), 7, 20, 13)
        assertTrue(result.courses.isEmpty())
        assertTrue(result.issues.single().message.contains("详情不明确"))
    }

    @Test fun horizontalMergeIsRejected() {
        val result = SpreadsheetTimetableParser.parse(workbook("数学@A101\n1-16周", "B2:C2"), 7, 20, 13)
        assertTrue(result.courses.isEmpty())
        assertTrue(result.issues.isNotEmpty())
    }

    @Test fun parityWithoutBoundsUsesOnlyExplicitSelection() {
        assertTrue(SpreadsheetTimetableParser.parse(workbook("数学@A101\n单周"), 7, 20, 13).requiresWeekSelection)
        val result = SpreadsheetTimetableParser.parse(workbook("数学@A101\n单周"), 7, 20, 13, setOf(2, 3, 4, 7))
        assertEquals(setOf(3, 7), result.courses.single().customWeeks)
    }

    @Test fun mergeBeyondPeriodRowsIsRejected() {
        val result = SpreadsheetTimetableParser.parse(workbook("数学@A101\n1-16周", "B2:B4"), 7, 20, 13)
        assertTrue(result.courses.isEmpty())
        assertTrue(result.issues.isNotEmpty())
    }

    @Test fun csvAlsoRequiresExplicitMissingWeeksSelection() {
        val csv = "课程名称,星期,节次\n数学,1,1-2"
        val result = SpreadsheetTimetableParser.parse(ByteArrayInputStream(csv.toByteArray()), 7, 20, 13)
        assertTrue(result.requiresWeekSelection)
        assertTrue(result.courses.isEmpty())
    }

    @Test fun multipleWorksheetsRequireExplicitSelection() {
        val result = SpreadsheetTimetableParser.parse(workbook("数学@A101\n1-16周", sheetCount = 2), 7, 20, 13)
        assertTrue(result.requiresWorksheetSelection)
        assertEquals(listOf(1, 2), result.availableWorksheetNumbers)
        assertTrue(result.courses.isEmpty())
        val chosen = SpreadsheetTimetableParser.parse(workbook("数学@A101\n1-16周", sheetCount = 2), 7, 20, 13, worksheetNumber = 2)
        assertEquals("数学", chosen.courses.single().name)
        assertFalse(chosen.requiresWorksheetSelection)
    }

    @Test fun outOfSemesterWeeksAndUnknownSelectedSheetAreRejected() {
        val invalidWeeks = SpreadsheetTimetableParser.parse(workbook("数学@A101\n1-21周"), 7, 20, 13)
        assertTrue(invalidWeeks.courses.isEmpty())
        assertTrue(invalidWeeks.issues.isNotEmpty())
        try {
            SpreadsheetTimetableParser.parse(workbook("数学@A101\n1-16周"), 7, 20, 13, worksheetNumber = 9)
            fail("Unknown worksheet must fail")
        } catch (_: com.example.npucourse.domain.importer.SpreadsheetFormatException) { }
    }
}
