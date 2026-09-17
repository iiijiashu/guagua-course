package com.example.npucourse.domain.importer

import org.junit.Assert.*
import org.junit.Test

class CdmcMatrixProfileTest {
    private val weekdays = listOf("", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期天")
    private fun block(name: String, cell: String) = listOf(
        listOf("承德医学院 $name 班级课表"), listOf("", "学年学期:2025-2026-2 班级人数:35"), weekdays,
        listOf("I单元", cell), listOf("备注:", "班级备注原文")
    )
    private val first = "线性代数\n[白容宇]\n（1-18周[01-02节]）\n教－105Z"
    private fun parse(rows: List<List<String>>, selected: String? = "25医工1班") = CdmcMatrixProfile.parse(
        rows, emptyList(), 1, 20, 13, null, 1, SpreadsheetParseOptions(selectedClassName = selected))

    @Test fun listsClassesAndDoesNotImportOtherClassByDefault() {
        val rows = block("25生科1班", first) + block("25医工1班", first)
        val initial = parse(rows, null)!!
        assertTrue(initial.requiresClassSelection)
        assertEquals(listOf("25生科1班", "25医工1班"), initial.availableClasses)
        assertTrue(initial.courses.isEmpty())
        val selected = parse(rows)!!
        assertEquals(1, selected.courses.size)
        assertEquals(9, selected.records.single().sourceRowNumber)
        assertEquals("25医工1班", selected.records.single().classComposition)
        assertEquals("班级备注原文", selected.records.single().rawFields["课表备注"])
    }

    @Test fun preservesMultipleCoursesAndDifferentWeekSetsInOneCell() {
        val cell = "大学英语（二）[实验学时]\n[贾轶群]\n（1,3,5,7,9,11,13,15周[03-04节]）\n图-804（语5）\n" +
            "大学英语（二）[讲课学时]\n[贾轶群]\n（2,4,6,8,10,12,14,16周[03-04节]）\n教－105Z"
        val result = parse(block("25医工1班", cell))!!
        assertEquals(2, result.courses.size)
        assertTrue(result.issues.isEmpty())
        assertEquals((1..15 step 2).toSet(), result.records[0].parsedWeeks)
        assertEquals((2..16 step 2).toSet(), result.records[1].parsedWeeks)
        assertEquals("图-804（语5）", result.courses[0].room)
        assertEquals(cell, result.records[0].rawFields["原始单元格"])
    }

    @Test fun missingRoomDoesNotConsumeNextCourseName() {
        val noRoom = "线性代数\n[白容宇]\n（1-18周[01-02节]）\n" + first
        val result = parse(block("25医工1班", noRoom))!!
        assertEquals(2, result.courses.size)
        assertEquals("", result.courses[0].room)
        assertEquals("教－105Z", result.courses[1].room)
    }

    @Test fun neverInfersPeriodFromRomanUnitOrConsumesAnotherSchool() {
        val result = parse(block("25医工1班", "线性代数"))!!
        assertTrue(result.courses.isEmpty())
        assertEquals(ImportedRecordStatus.INVALID, result.records.single().status)
        assertTrue(result.issues.single().message.contains("猜测节次"))
        assertNull(parse(listOf(listOf("其他大学 25医工1班 班级课表"), weekdays, listOf("I单元", first))))
    }
}
