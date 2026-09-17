package com.example.npucourse.domain.importer

import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class NcepuPersonalTimetableTest {
    private val headers = listOf("", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
    private fun meeting(code: String = "80110206-5", name: String = "电机学(2)",
        weeks: String = "1-2,5-10", sections: String = "01-02", teacher: String = "测试教师") =
        "$code\n$name\n(课堂派TEST01)\n$teacher\n$weeks[周]\n教十一楼A210\n[$sections]节"

    private fun rows(cell: String = meeting(), label: String = "第一大节\n08:00-\n09:40",
        title: String = "华北电力大学 测试学生 学生个人课表") = listOf(
        listOf(title), listOf("学年学期：2026-2027-1"), headers,
        listOf(label, cell, "", "", "", "", "", ""))

    private fun parse(rows: List<List<String>>, totalWeeks: Int = 20, maxSection: Int = 12): SpreadsheetParseResult {
        val csv = rows.joinToString("\r\n") { row -> row.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" } }
        return SpreadsheetTimetableParser.parse(csv.byteInputStream(), 42, totalWeeks, maxSection)
    }

    @Test fun personalGridSplitsStackedMeetingsAndPreservesSparseWeeksAndTimes() {
        val result = parse(rows(meeting() + "\n" + meeting("70110517-2", "电介质物理", "11-18")))
        assertEquals("ncepu", result.sourceSchoolId)
        assertTrue(result.issues.toString(), result.issues.isEmpty())
        assertEquals(2, result.courses.size)
        val course = result.courses.first()
        assertEquals("电机学(2)", course.name)
        assertEquals("测试教师", course.teacher)
        assertEquals("教十一楼A210", course.room)
        assertEquals(1, course.weekday)
        assertEquals(1, course.startSection)
        assertEquals(2, course.endSection)
        assertEquals("08:00", course.startTime)
        assertEquals("09:40", course.endTime)
        assertEquals(setOf(1, 2, 5, 6, 7, 8, 9, 10), (1..20).filter(course::isActiveInWeek).toSet())
        assertEquals((11..18).toSet(), result.records.last().parsedWeeks)
        assertEquals("B4", result.records.first().rawFields["源单元格"])
        assertEquals("80110206-5", result.records.first().rawFields["课程号"])
        assertEquals("2026-2027-1", result.records.first().academicTerm)
    }

    @Test fun compactPrintedCellWithoutClassroomTagIsSupported() {
        val result = parse(rows("70410151-1 智能制造技术基础 测试教师 1-14[周] 教十一楼C311 [01-02]节"))
        assertTrue(result.issues.toString(), result.issues.isEmpty())
        assertEquals("智能制造技术基础", result.courses.single().name)
        assertEquals("测试教师", result.courses.single().teacher)
    }

    @Test fun fifthBlockRetainsEvenWeeksAndDoesNotTreatCourseCodeAsName() {
        val result = parse(rows(meeting("20310110-6", "数字电子技术基础实验B", "6,8,10,12", "09-10"),
            "第五大节\n19:30-\n21:10"))
        val course = result.courses.single()
        assertEquals(9, course.startSection)
        assertEquals(10, course.endSection)
        assertEquals("19:30", course.startTime)
        assertEquals(setOf(6, 8, 10, 12), (1..20).filter(course::isActiveInWeek).toSet())
    }

    @Test fun remarksRemainUnscheduledWithoutInventedWeekdayOrPeriods() {
        val remarks = "备注：20110251-1 测试实践 测试教师 21周 周一到周五（不含晚上） ;\n" +
            "20110365-1 测试实习 测试教师 3-4周 周一到周五（不含晚上） ;\n" +
            "无课表课程:\nw0000212-1 大学生劳动教育 临班161 ; w0000178-1 动力工程 临班91 ;"
        val result = parse(rows() + listOf(listOf(remarks)))
        assertEquals(1, result.courses.size)
        val pending = result.records.filter { it.status == ImportedRecordStatus.UNSCHEDULED }
        assertEquals(4, pending.size)
        assertTrue(pending.all { it.weekday == null && it.startSection == null && it.endSection == null })
        assertTrue(pending.any { it.content.contains("21周") })
        assertTrue(pending.any { it.content.contains("动力工程") })
        assertTrue(result.issues.toString(), result.issues.isEmpty())
    }

    @Test fun malformedCellIsRetainedAndDoesNotHideItsValidNeighbour() {
        val result = parse(rows(meeting(sections = "") + "\n" + meeting("70110517-2", "电介质物理", "11-18")))
        assertEquals(listOf("电介质物理"), result.courses.map { it.name })
        assertEquals(1, result.records.count { it.status == ImportedRecordStatus.INVALID })
        assertEquals(1, result.issues.size)
    }

    @Test fun invalidAndOutOfBoundsWeeksOrSectionsAreNotScheduled() {
        for (cell in listOf(meeting(weeks = "1-31"), meeting(weeks = "未知"), meeting(sections = "00-02"),
            meeting(sections = "03-02"), meeting(sections = "01-13"), meeting().replace("1-2,5-10[周]", ""))) {
            val result = parse(rows(cell))
            assertTrue(cell, result.courses.isEmpty())
            assertEquals(cell, 1, result.records.count { it.status == ImportedRecordStatus.INVALID })
            assertTrue(cell, result.issues.isNotEmpty())
        }
        assertTrue(parse(rows(meeting(weeks = "1-18")), totalWeeks = 16).courses.isEmpty())
    }

    @Test fun conflictingRowAndExplicitSectionsAreReportedInsteadOfChangingTimes() {
        val result = parse(rows(meeting(sections = "03-04")))
        assertTrue(result.courses.isEmpty())
        assertTrue(result.issues.isNotEmpty())
    }

    @Test fun duplicateWeekdayColumnsAndUnexpectedNonemptyRowsAreReported() {
        val duplicated = rows().toMutableList().apply { this[2] = headers.toMutableList().apply { this[2] = "星期一" } }
        assertTrue(parse(duplicated).courses.isEmpty())
        val extra = parse(rows() + listOf(listOf("未知时段", meeting())))
        assertEquals(1, extra.courses.size)
        assertTrue(extra.issues.isNotEmpty())
        assertTrue(extra.records.any { it.status == ImportedRecordStatus.INVALID })
    }

    @Test fun ordinaryMatrixKeepsUsingGenericParser() {
        val result = parse(rows("测试课程@测试教室\n教师：测试教师\n周次：1-10", "1-2", "其他大学 学生个人课表"))
        assertEquals("测试课程", result.courses.single().name)
        assertNull(result.sourceSchoolId)
    }

    @Test fun multiTeacherLineKeepsNamesAndCourseTitleSeparate() {
        val course = parse(rows(meeting(name = "测试课程", teacher = "教师甲, 教师乙"))).courses.single()
        assertEquals("测试课程", course.name)
        assertEquals("教师甲, 教师乙", course.teacher)
        val compact = parse(rows("70410151-1 测试课程 教师甲, 教师乙 1-14[周] 教十一楼C311 [01-02]节"))
        assertEquals("测试课程", compact.courses.single().name)
        assertEquals("教师甲,教师乙", compact.courses.single().teacher)
    }

    @Test fun repeatedWeekFieldsAreInvalidRatherThanPartOfRoom() {
        val result = parse(rows(meeting().replace("1-2,5-10[周]", "1-2[周]\n11-18[周]")))
        assertTrue(result.courses.isEmpty())
        assertEquals(1, result.records.count { it.status == ImportedRecordStatus.INVALID })
    }

    @Test fun crossDayAndCrossBlockMergesAreRejectedButTitleMergesAreAllowed() {
        fun workbook(merge: String): ByteArray {
            fun xml(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            val sheet = "<worksheet><sheetData>" + rows().mapIndexed { r, row ->
                "<row r=\"${r + 1}\">" + row.mapIndexed { c, value ->
                    "<c r=\"${('A'.code + c).toChar()}${r + 1}\" t=\"inlineStr\"><is><t>${xml(value)}</t></is></c>"
                }.joinToString("") + "</row>"
            }.joinToString("") + "</sheetData><mergeCells><mergeCell ref=\"$merge\"/></mergeCells></worksheet>"
            return ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml")); zip.write(sheet.toByteArray()); zip.closeEntry()
            } }.toByteArray()
        }
        for (merge in listOf("B4:C4", "B4:B5")) {
            val result = SpreadsheetTimetableParser.parse(workbook(merge).inputStream(), 42, 20, 12)
            assertTrue(merge, result.courses.isEmpty())
            assertEquals(1, result.records.count { it.status == ImportedRecordStatus.INVALID })
        }
        assertEquals(1, SpreadsheetTimetableParser.parse(workbook("A1:H1").inputStream(), 42, 20, 12).courses.size)
    }

    @Test fun invalidClocksAreReportedAndMissingClocksDoNotInventSchoolTimes() {
        assertTrue(parse(rows(label = "第一大节\n25:00-26:00")).courses.isEmpty())
        assertTrue(parse(rows(label = "第一大节\n09:40-08:00")).courses.isEmpty())
        val course = parse(rows(label = "第一大节")).courses.single()
        assertNull(course.startTime)
        assertNull(course.endTime)
    }

    /** Private original stays outside the repository; enabled explicitly for local acceptance. */
    @Test fun originalPrivateXlsHasEveryMeetingAndRetainsAllUnscheduledEntries() {
        val path = System.getenv("NPUCOURSE_NCEPU_PERSONAL_XLS")
        assumeTrue("Set NPUCOURSE_NCEPU_PERSONAL_XLS for original-file acceptance", !path.isNullOrBlank())
        val result = File(requireNotNull(path)).inputStream().use { SpreadsheetTimetableParser.parse(it, 42, 20, 12) }
        assertEquals("ncepu", result.sourceSchoolId)
        assertTrue(result.issues.toString(), result.issues.isEmpty())
        assertEquals(16, result.courses.size)
        assertEquals(9, result.courses.map { it.name }.distinct().size)
        assertEquals(142, result.courses.sumOf { course -> (1..20).count(course::isActiveInWeek) })
        assertEquals(4, result.records.count { it.status == ImportedRecordStatus.UNSCHEDULED })
        assertEquals(16, result.records.count { it.status == ImportedRecordStatus.SCHEDULED })
        assertEquals(setOf(1, 2, 5, 6, 7, 8, 9, 10), result.records.first { it.courseName == "电机学(2)" }.parsedWeeks)
        assertEquals(setOf(6, 8, 10, 12), result.records.first { it.courseName == "数字电子技术基础实验B" }.parsedWeeks)
        assertTrue(result.courses.all { it.startTime != null && it.endTime != null })
    }
}
