package com.example.npucourse

import com.example.npucourse.domain.importer.*
import com.example.npucourse.domain.model.Exam
import com.example.npucourse.domain.model.Semester
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class NwpuExamImportTest {
    private val header = listOf("课程名称", "考试时间", "考试地点", "座位号")
    private fun parse(time: String = "2026-06-25 09:00-11:00") = NwpuExamTableParser.parse(listOf(listOf(header, listOf("高等数学", time, "A101", "12"))), 7)
    @Test fun explicitExamTableParsesWithoutInventingFields() {
        val result = parse()
        assertTrue(result.issues.isEmpty())
        assertEquals("2026-06-25", result.exams.single().examDate)
        assertEquals("09:00", result.exams.single().startTime)
        assertEquals("12", result.exams.single().seatNumber)
    }
    @Test fun invalidDatesUnknownTimesAndNonExamTablesNeverSucceedAsEmptySync() {
        for (time in listOf("2026-02-30 09:00-11:00", "2026-06-25 25:00-26:00", "2026-06-25 11:00-09:00", "待公布", "6月25日 上午")) {
            assertTrue(parse(time).exams.isEmpty())
            assertTrue(parse(time).issues.isNotEmpty())
        }
        assertTrue(NwpuExamTableParser.parse(listOf(listOf(listOf("课程名称", "时间"))), 7).issues.isNotEmpty())
        assertTrue(NwpuExamTableParser.parse(listOf(listOf(header)), 7).issues.isNotEmpty())
    }
    @Test fun separateDateAndTimeColumnsAreSupported() {
        val result = NwpuExamTableParser.parse(listOf(listOf(listOf("课程名称", "考试日期", "开始时间", "结束时间"), listOf("物理", "2026/6/25", "9:00", "11:00"))), 7)
        assertEquals("", result.exams.single().room)
        assertEquals("09:00", result.exams.single().startTime)
    }
    @Test fun twoMatchingTablesRequireUserToNarrowPage() {
        val table = listOf(header, listOf("数学", "2026-06-25 09:00-11:00", "A101", "12"))
        assertTrue(NwpuExamTableParser.parse(listOf(table, table), 7).exams.isEmpty())
    }
    @Test fun repeatSyncIsIdempotentAndRescheduleUpdatesOnlyOfficialUniqueRecord() {
        val incoming = parse().exams.single()
        val saved = incoming.copy(id = 5)
        assertEquals(1, NwpuExamImportPlanner.plan(listOf(saved), listOf(incoming)).unchanged)
        assertTrue(NwpuExamImportPlanner.plan(listOf(saved), listOf(incoming)).upserts.isEmpty())
        val changed = incoming.copy(examDate = "2026-06-26")
        val plan = NwpuExamImportPlanner.plan(listOf(saved), listOf(changed))
        assertEquals(1, plan.updated)
        assertEquals(5L, plan.upserts.single().id)
        assertEquals("2026-06-26", plan.upserts.single().examDate)
    }
    @Test fun manualAndAmbiguousRecordsAreNeverOverwrittenOrDeleted() {
        val incoming = parse().exams.single()
        val manual = incoming.copy(id = 6, note = "手动编辑")
        val plan = NwpuExamImportPlanner.plan(listOf(manual), listOf(incoming))
        assertTrue(plan.upserts.isEmpty())
        assertTrue(plan.issues.isNotEmpty())
        assertTrue(NwpuExamImportPlanner.plan(emptyList(), listOf(incoming, incoming.copy(startTime = "13:00"))).upserts.isEmpty())
    }
    @Test fun pageValidationRejectsLookalikesAndNonStudentPages() {
        assertTrue(NwpuExamWebExtractor.isOfficialStudentPage(NwpuExamWebExtractor.EXAM_URL))
        assertTrue(NwpuExamWebExtractor.isOfficialStudentPage(NwpuExamWebExtractor.EXAM_URL + "/info/synthetic-student"))
        for (url in listOf("https://jwxt.nwpu.edu.cn/student/home", "http://jwxt.nwpu.edu.cn/student/for-std/exam-arrange", "https://jwxt.nwpu.edu.cn.evil.test/student/for-std/exam-arrange", "https://jwxt.nwpu.edu.cn/cas/login", "https://evil.test@jwxt.nwpu.edu.cn/student/for-std/exam-arrange", NwpuExamWebExtractor.EXAM_URL + "-other", NwpuExamWebExtractor.EXAM_URL + "/info/id/extra", NwpuExamWebExtractor.EXAM_URL + "/info/%2E%2E")) {
            assertFalse(NwpuExamWebExtractor.isOfficialStudentPage(url))
        }
    }

    private fun official(time: String = "2026-09-10 16:00~18:00", visible: Boolean = true, finished: Boolean = false) =
        NwpuOfficialExamRow("合成课程", time, "合成校区 合成楼 A101", visible, finished)

    @Test fun officialHeaderlessDialectParsesAnnouncedVisibleExam() {
        val result = NwpuExamTableParser.parseOfficialArrange(listOf(official()), 7, false)
        assertTrue(result.issues.isEmpty())
        assertFalse(result.emptyVerified)
        assertEquals("合成课程", result.exams.single().courseName)
        assertEquals("16:00", result.exams.single().startTime)
        assertEquals("18:00", result.exams.single().endTime)
        assertEquals("合成校区 合成楼 A101", result.exams.single().room)
        assertEquals("", result.exams.single().seatNumber)
    }

    @Test fun exactEmptyMarkerWithHiddenHistoryIsSuccessfulWithoutUpsertsOrDeletion() {
        val result = NwpuExamTableParser.parseOfficialArrange(listOf(official(visible = false, finished = true)), 7, true)
        assertTrue(result.emptyVerified)
        assertTrue(result.issues.isEmpty())
        assertTrue(result.exams.isEmpty())
        val existing = parse().exams.single().copy(id = 10)
        val plan = NwpuExamImportPlanner.plan(listOf(existing), result.exams)
        assertTrue(plan.upserts.isEmpty())
        assertEquals(0, plan.updated)
    }

    @Test fun noRowsWithoutKnownEmptyMarkerRemainsUnverified() {
        val result = NwpuExamTableParser.parseOfficialArrange(emptyList(), 7, false)
        assertFalse(result.emptyVerified)
        assertTrue(result.issues.isNotEmpty())
        val hiddenOnly = NwpuExamTableParser.parseOfficialArrange(listOf(official(visible = false)), 7, false)
        assertTrue(hiddenOnly.exams.isEmpty())
        assertFalse(hiddenOnly.emptyVerified)
    }

    @Test fun malformedVisibleExamAndContradictoryEmptyStateCannotSucceed() {
        for (time in listOf("未公布", "2026-09-10 16:00", "2026-02-30 16:00~18:00")) {
            val result = NwpuExamTableParser.parseOfficialArrange(listOf(official(time)), 7, false)
            assertTrue(result.issues.isNotEmpty())
            assertFalse(result.emptyVerified)
        }
        val contradictory = NwpuExamTableParser.parseOfficialArrange(listOf(official()), 7, true)
        assertTrue(contradictory.exams.isEmpty())
        assertTrue(contradictory.issues.isNotEmpty())
        assertFalse(contradictory.emptyVerified)
    }

    @Test fun nativeSemesterDatesExcludeOtherTermsAndDoNotClaimAnEmptyPublication() {
        val zone = ZoneId.of("Asia/Shanghai")
        val start = LocalDate.of(2026, 8, 31)
        val semester = Semester(id = 7, name = "合成学期", startMillis = start.atStartOfDay(zone).toInstant().toEpochMilli(), totalWeeks = 2)
        val dates = listOf("2026-08-30", "2026-08-31", "2026-09-13", "2026-09-14")
        val rows = dates.mapIndexed { index, date -> official("$date 16:00~18:00").copy(courseName = "合成课程$index") }
        val parsed = NwpuExamTableParser.parseOfficialArrange(rows, semester.id, false)
        val result = NwpuExamTableParser.withinSemester(parsed, semester, zone)
        assertEquals(listOf("2026-08-31", "2026-09-13"), result.exams.map { it.examDate })
        assertEquals(2, result.issues.size)
        assertFalse(result.emptyVerified)
        val wrongSemester = parsed.copy(exams = parsed.exams.map { it.copy(semesterId = 8) })
        assertTrue(NwpuExamTableParser.withinSemester(wrongSemester, semester, zone).exams.isEmpty())
    }

    @Test fun officialDialectBoundsFailWithoutPartialImport() {
        assertTrue(NwpuExamTableParser.parseOfficialArrange(List(501) { official() }, 7, false).exams.isEmpty())
        assertTrue(NwpuExamTableParser.parseOfficialArrange(listOf(official().copy(courseName = "x".repeat(513))), 7, false).issues.isNotEmpty())
    }
}
