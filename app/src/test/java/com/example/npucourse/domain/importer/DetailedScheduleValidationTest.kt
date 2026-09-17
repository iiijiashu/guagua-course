package com.example.npucourse.domain.importer

import org.junit.Assert.*
import org.junit.Test

class DetailedScheduleValidationTest {
    private fun parse(date: String = "", time: String = "星期一 1-2节", extraColumns: Boolean = false): SpreadsheetParseResult {
        val csv = "课程名称,周次,日期,上课时间,班级" + (if (extraColumns) ",星期,开始节次,结束节次" else "") +
            "\n测试课,1,$date,$time,测试班" + (if (extraColumns) ",1,1,2" else "")
        return SpreadsheetTimetableParser.parse(csv.byteInputStream(), 1, 20, 12,
            options = SpreadsheetParseOptions(selectedClassName = "测试班"))
    }

    @Test fun multipleMeetingsAndTrailingTextMustNotBeSilentlyTruncated() {
        for (time in listOf("星期一 1-2节；星期三 3-4节", "星期一 1-2节 待定")) {
            for (extra in listOf(false, true)) {
                val result = parse(time = time, extraColumns = extra)
                assertTrue(time, result.courses.isEmpty())
                assertTrue(result.issues.isNotEmpty())
                assertEquals(ImportedRecordStatus.INVALID, result.records.single().status)
            }
        }
    }

    @Test fun invalidCalendarDatesAreNotAdjustedToTheLastDayOfMonth() {
        for ((date, day) in listOf("2026-02-30" to "六", "2025-02-29" to "五", "2026-04-31" to "四")) {
            val result = parse(date, "星期$day 1-2节")
            assertTrue(date, result.courses.isEmpty())
            assertTrue(date, result.issues.any { it.message.contains("日期") })
        }
    }

    @Test fun validLeapDayAndSingleMeetingStillImport() {
        val result = parse("2028-02-29", "星期二 1-2节")
        assertEquals(1, result.courses.size)
        assertEquals("2028-02-29", result.records.single().parsedDate)
        assertTrue(result.issues.isEmpty())
        assertEquals(1, parse().courses.size)
    }
}
