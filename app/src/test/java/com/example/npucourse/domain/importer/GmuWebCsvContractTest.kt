package com.example.npucourse.domain.importer

import org.junit.Assert.*
import org.junit.Test

class GmuWebCsvContractTest {
    @Test fun `web grid CSV keeps disjoint weeks and unscheduled notes through the importer`() {
        val csv = """
            学年学期,课程名称,上课时间,周次,教师,教室,授课内容,教学班组成,教学班名称
            2026-2027-1,课程甲,星期一 第1-2节,"1,3,7,8",测试教师,测试教室,实验,,
            2026-2027-1,在线课程,,,授课教师,,理论课程未安排时间,,课程教学班
        """.trimIndent()
        val result = SpreadsheetTimetableParser.parse(csv.byteInputStream(), 1, 20, 13)
        assertEquals(listOf(SpreadsheetParseIssue(3, "在线课程", "课程尚未列出具体日期或节次，已保留为待安排记录")), result.issues)
        assertFalse(result.requiresMapping)
        assertFalse(result.requiresClassSelection)
        assertEquals(1, result.courses.size)
        assertEquals(setOf(1, 3, 7, 8), result.courses.single().customWeeks)
        assertEquals(2, result.records.size)
        assertEquals(ImportedRecordStatus.UNSCHEDULED, result.records.last().status)
        assertEquals("课程教学班", result.records.last().teachingClassName)
    }
}
