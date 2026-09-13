package com.example.npucourse

import com.example.npucourse.domain.importer.SpreadsheetTimetableParser
import com.example.npucourse.domain.model.CourseColorPalette
import com.example.npucourse.domain.model.WeekMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpreadsheetTimetableParserTest {
    @Test
    fun csvWithNwpuStyleHeadersProducesCoursesAndWeekRules() {
        val csv = """
            课程名称,星期,开始节数,结束节数,老师,地点,周数
            表面与界面,星期一,1,2,张老师,教东A101,1-16
            聚合物物理,周三,3,4,李老师,教西B202,1-15单周
        """.trimIndent()

        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray(Charsets.UTF_8)),
            semesterId = 7,
            totalWeeks = 20,
            maxSection = 13
        )

        assertEquals(2, result.courses.size)
        assertTrue(result.issues.isEmpty())
        assertEquals(1, result.courses[0].weekday)
        assertEquals(WeekMode.EVERY, result.courses[0].weekMode)
        assertEquals(WeekMode.ODD, result.courses[1].weekMode)
        assertEquals("教西B202", result.courses[1].room)
    }

    @Test
    fun malformedRowsAreSkippedWithoutMakingThePreviewComplete() {
        val csv = """
            课程名称,星期,节次,周数
            合法课,2,5-6,1-8
            错误课,星期八,3-4,1-8
        """.trimIndent()

        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray()), 9, 20, 13
        )

        assertEquals(listOf("合法课"), result.courses.map { it.name })
        assertEquals(1, result.issues.size)
        assertEquals(3, result.issues.single().rowNumber)
    }

    @Test
    fun distinctCoursesGetDistinctColorsAndSameNameSharesOne() {
        val csv = """
            课程名称,星期,节次,周数
            高等数学,星期一,1-2,1-16
            大学英语,星期二,1-2,1-16
            大学物理,星期三,1-2,1-16
            高等数学,星期四,1-2,1-16
        """.trimIndent()

        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray(Charsets.UTF_8)), 11, 20, 13
        )

        assertEquals(4, result.courses.size)
        val colors = result.courses.map { it.colorHex }
        assertEquals(colors[0], colors[3])
        assertTrue(colors[0] != colors[1])
        assertTrue(colors[0] != colors[2])
        assertTrue(colors[1] != colors[2])
        assertTrue(colors.all { it in CourseColorPalette.colors })
    }

    @Test
    fun minimalInlineStringXlsxMatchesCsvSemantics() {
        val worksheet = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
              <row r="1">
                <c r="A1" t="inlineStr"><is><t>课程名称</t></is></c>
                <c r="B1" t="inlineStr"><is><t>星期</t></is></c>
                <c r="C1" t="inlineStr"><is><t>开始节数</t></is></c>
                <c r="D1" t="inlineStr"><is><t>结束节数</t></is></c>
                <c r="E1" t="inlineStr"><is><t>周数</t></is></c>
              </row>
              <row r="2">
                <c r="A2" t="inlineStr"><is><t>质量管理</t></is></c>
                <c r="B2"><v>4</v></c><c r="C2"><v>7</v></c><c r="D2"><v>8</v></c>
                <c r="E2" t="inlineStr"><is><t>2-16双周</t></is></c>
              </row>
            </sheetData></worksheet>
        """.trimIndent()
        val bytes = ByteArrayOutputStream().also { buffer ->
            ZipOutputStream(buffer).use { zip ->
                zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
                zip.write(worksheet.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }.toByteArray()

        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(bytes), 11, 20, 13
        )

        assertEquals(1, result.courses.size)
        assertEquals("质量管理", result.courses.single().name)
        assertEquals(4, result.courses.single().weekday)
        assertEquals(WeekMode.EVEN, result.courses.single().weekMode)
        assertEquals(7, result.courses.single().startSection)
        assertEquals(8, result.courses.single().endSection)
    }
}
