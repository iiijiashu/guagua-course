package com.example.npucourse.domain.importer

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Opt-in original official workbook tests; public source files stay outside the packaged app. */
class PublicSchoolWorkbooksTest {
    private fun sample(name: String): File {
        val directory = System.getenv("NPUCOURSE_SCHOOL_SAMPLE_DIR")
        assumeTrue("Set NPUCOURSE_SCHOOL_SAMPLE_DIR to the downloaded official sample directory", !directory.isNullOrBlank())
        return File(requireNotNull(directory), name).also {
            assertTrue("Requested real sample is missing: ${it.absolutePath}", it.isFile)
        }
    }

    @Test fun originalPkuWorkbookPreservesAllWeekdayMeetingsAndUnscheduledRow() {
        val result = sample("pku-2025-spring.xlsx").inputStream().use {
            SpreadsheetTimetableParser.parse(it, 1, 20, 13, selectedWeeks = (1..16).toSet(), worksheetNumber = 1)
        }
        // Independently counted from the source with openpyxl: 48 course rows, 54 time cells,
        // 43 with explicit weeks + 11 requiring user weeks, and source row 7 without a time.
        assertEquals(54, result.courses.size)
        assertEquals(55, result.records.size)
        assertEquals(1, result.records.count { it.status == ImportedRecordStatus.UNSCHEDULED })
        assertEquals(7, result.records.single { it.status == ImportedRecordStatus.UNSCHEDULED }.sourceRowNumber)
        assertFalse(result.requiresWeekSelection)
        assertEquals(22, result.records.first().rawFields.size)
        val statistics = result.records.filter { it.sourceRowNumber == 8 }
        assertEquals(2, statistics.size)
        assertEquals((1..16 step 2).toSet(), statistics.single { it.weekday == 2 }.parsedWeeks)
        assertEquals((1..16).toSet(), statistics.single { it.weekday == 4 }.parsedWeeks)
    }

    @Test fun originalMbaWorkbookHas57MeetingsAnd207SectionsWithoutRestCells() {
        val options = SpreadsheetParseOptions(
            semesterStartMillis = LocalDate.of(2025, 9, 1).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli(),
            semesterZoneId = "Asia/Shanghai"
        )
        val result = sample("ncepu-2025-autumn.xlsx").inputStream().use {
            SpreadsheetTimetableParser.parse(it, 1, 20, 13, worksheetNumber = 1, options = options)
        }
        // Independently counted source merged-cell anchors; six explicit rest cells excluded.
        assertEquals(57, result.courses.size)
        assertEquals(207, result.courses.sumOf { it.endSection - it.startSection + 1 })
        assertEquals(57, result.records.size)
        assertTrue(result.issues.toString(), result.issues.isEmpty())
        assertTrue(result.records.all { it.status == ImportedRecordStatus.SCHEDULED })
        assertTrue(result.records.none { it.courseName == "休息" })
        assertTrue(result.records.filter { it.sourceRowNumber == 12 }.all { it.parsedDate == "2025-09-20" })
        assertTrue(result.records.filter { it.sourceRowNumber == 22 }.all { it.parsedDate == "2025-09-30" })
        assertTrue(result.records.all { it.teacher.isNotBlank() })
    }

    @Test fun originalCdmcWorkbookSelectsOneOf164ClassesWithoutLeakingOtherBlocks() {
        val file = sample("cdmc-2026-spring.xls")
        val initial = file.inputStream().use {
            SpreadsheetTimetableParser.parse(it, 1, 20, 13, worksheetNumber = 1)
        }
        assertTrue(initial.requiresClassSelection)
        assertEquals(164, initial.availableClasses.size)
        val selected = file.inputStream().use {
            SpreadsheetTimetableParser.parse(it, 1, 20, 13, worksheetNumber = 1,
                options = SpreadsheetParseOptions(selectedClassName = "25医工1班"))
        }
        // Source block rows 10-18, actual course cells at rows 13-16: 20 explicit meetings,
        // 234 weekly occurrences, all two periods = 468 sections across the semester.
        assertEquals(20, selected.courses.size)
        assertEquals(20, selected.records.size)
        assertTrue(selected.issues.toString(), selected.issues.isEmpty())
        assertEquals(468, selected.courses.sumOf { course ->
            (1..20).count(course::isActiveInWeek) * (course.endSection - course.startSection + 1)
        })
        assertTrue(selected.records.all { it.sourceRowNumber in 13..16 && it.classComposition == "25医工1班" })
        assertTrue(selected.records.all { it.rawFields["课表标题"] == "承德医学院 25医工1班 班级课表" })
    }
}
