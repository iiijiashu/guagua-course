package com.example.npucourse

import com.example.npucourse.data.repository.OfficialGradeRepository
import com.example.npucourse.domain.academic.*
import com.example.npucourse.domain.importer.*
import com.example.npucourse.domain.model.Exam
import com.example.npucourse.notification.ExamReminderScheduler
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime

class NwpuAcademicAndExamUpgradeTest {
    private fun grade(score: String, name: String = "数学", credits: Double = 2.0) =
        GradeItem(courseName = name, score = score, credits = credits)
    private fun eval(vararg items: GradeItem) = NwpuGradeCalculator.evaluate(items.toList())
    private fun near(expected: Double, actual: Double?) = assertEquals(expected, requireNotNull(actual), 1e-9)

    @Test fun allPercentageEdgesAndLettersMatch2019Table() {
        val tiers = listOf(
            Triple(95..100,"A+",4.1), Triple(90..94,"A",3.9), Triple(85..89,"A−",3.7),
            Triple(81..84,"B+",3.3), Triple(78..80,"B",3.0), Triple(75..77,"B-",2.7),
            Triple(72..74,"C+",2.3), Triple(68..71,"C",2.0), Triple(64..67,"C-",1.7),
            Triple(60..63,"D",1.3), Triple(0..59,"F",0.0))
        for ((range, letter, gp) in tiers) {
            for (score in range) near(gp, eval(grade(score.toString())).gpa)
            near(gp, eval(grade(letter)).gpa)
        }
        near(3.9, eval(grade("94.9")).gpa)
        assertNull(eval(grade("101")).gpa)
    }

    @Test fun chinesePointsAndEditablePercentageRepresentativesUseSeparateDenominators() {
        val scores = listOf("优秀","良好","中等","及格","不及格")
        for ((index, score) in scores.withIndex()) {
            val summary = eval(grade(score))
            near(listOf(4.0,3.0,2.0,1.3,0.0)[index], summary.gpa)
            near(listOf(95.0,85.0,75.0,65.0,0.0)[index], summary.weightedPercentage)
        }
        val summary = NwpuGradeCalculator.evaluate(listOf(grade("优秀"),grade("A","化学")),
            GradeRules(fiveLevelPercentages = mapOf("优秀" to 97.0)))
        near(97.0, summary.weightedPercentage)
        near(2.0, summary.percentageCredits)
        near(4.0, summary.gpaCredits)
    }

    @Test fun passFailAndAdministrativeMarksNeverDiluteGpaAndFailuresRecognize59() {
        for (score in listOf("P","NP","通过","不通过","合格","不合格","中期退课","退课","免修","缓考")) {
            val row = grade(score).copy(gradePoint=0.0)
            val summary = eval(grade("100","物理"),row)
            near(4.1, summary.gpa)
            near(2.0, summary.gpaCredits)
            near(100.0, summary.weightedPercentage)
            assertEquals(score, score in setOf("NP","不通过","不合格"), NwpuGradeCalculator.isFailing(row))
        }
        for (score in listOf("59","59.9","不及格","F","不合格","不通过","缺考"))
            assertTrue(score, NwpuGradeCalculator.isFailing(grade(score)))
        assertTrue(NwpuGradeCalculator.isFailing(grade("").copy(gradePoint=0.0)))
        assertFalse(NwpuGradeCalculator.isFailing(grade("60")))
        near(4.0, eval(grade("P","实践"),grade("60"),grade("F","物理")).earnedCredits)
        near(0.0, eval(grade("82").copy(gradingScale="两级制")).gpaCredits)
    }

    @Test fun retakesUseOneCreditWeightAndAlternativesRemainExplicit() {
        val first = grade("59").copy(courseCode="M01")
        val retake = first.copy(score="95", examType="补考")
        val rows = listOf(retake, first)
        fun policy(policy: RetakePolicy) = NwpuGradeCalculator.evaluate(rows, GradeRules(retakePolicy=policy))
        near(1.0, policy(RetakePolicy.FINAL_CAP_1).gpa)
        near(2.0, policy(RetakePolicy.FINAL_CAP_1).gpaCredits)
        near(0.0, policy(RetakePolicy.FIRST_ATTEMPT_ONLY).gpa)
        near(4.1, policy(RetakePolicy.HIGHEST_SCORE).gpa)
        near(0.0, eval(first, retake.copy(score="50",examType="重修")).gpa)
        assertNull(NwpuGradeCalculator.evaluate(listOf(retake), GradeRules(retakePolicy=RetakePolicy.FIRST_ATTEMPT_ONLY)).gpa)
    }

    @Test fun finalRetakeUsesLatestTermAndRetainsKnownCourseClassification() {
        val first = grade("59").copy(courseType="必修",term="2023-2024秋")
        val earlier = first.copy(score="95",examType="补考",term="2024-2025秋",credits=null,courseType="")
        val later = earlier.copy(score="55",term="2025春")
        val rows = listOf(later, earlier, first)
        val final = NwpuGradeCalculator.evaluate(rows,GradeRules(GradeRulePreset.REQUIRED_AND_LIMITED))
        near(0.0, final.gpa)
        near(2.0, final.gpaCredits)
        near(55.0, final.weightedPercentage)
        near(4.1, NwpuGradeCalculator.evaluate(rows,GradeRules(retakePolicy=RetakePolicy.HIGHEST_SCORE)).gpa)
    }

    @Test fun identityDedupAndSeparateStagesPreserveIndependentCoursesAndFlagAmbiguity() {
        val first = grade("85","大学英语(一)").copy(courseCode="ENG", recordId="11")
        val second = first.copy(courseName="大学英语(二)", recordId="12")
        val third = first.copy(courseCode="OTHER", recordId="13", examType="重修")
        val summary = eval(first, first, second, third)
        near(6.0, summary.gpaCredits)
        near((3.7+3.7+1.0)/3.0, summary.gpa)
        val ambiguous = eval(first, first.copy(recordId="14"))
        near(4.0, ambiguous.gpaCredits)
        assertTrue(ambiguous.notes.any { "同名" in it })
    }

    @Test fun optionalFiltersAndSimulationRespectGradeRules() {
        val required = grade("59").copy(courseType="必修")
        val limited = grade("85","历史").copy(courseType="限定选修")
        val pe = grade("100","大学体育(一)").copy(courseType="公选",moduleName="体育")
        val rows = listOf(required, limited, pe)
        fun filtered(preset: GradeRulePreset) = NwpuGradeCalculator.evaluate(rows, GradeRules(preset)).gpaCredits
        near(4.0, filtered(GradeRulePreset.REQUIRED_AND_LIMITED))
        near(4.0, filtered(GradeRulePreset.EXCLUDE_PUBLIC_AND_PE))
        near(2.0, NwpuGradeCalculator.evaluate(rows, GradeRules(GradeRulePreset.CUSTOM,
            includedCourseTypes=setOf("必修"), excludedModules=setOf("体育"))).gpaCredits)
        val result = NwpuGradeCalculator.evaluateWithSimulation(listOf(required),
            listOf(SimulatedCourse("数学",2.0,"90",examType="重修")))
        near(1.0, result.gpaDelta)
        near(31.0, result.percentageDelta)
        near(0.0, result.baseline.gpa)
    }

    @Test fun oldCachedSnapshotsDecodeWithAbsentFields() {
        val old = Json.decodeFromString<AcademicGradesSnapshot>(
            """{"items":[{"courseName":"数学","score":"95","credits":2}],"gpa":3.5,"updatedAt":123}""")
        near(3.5, old.gpa)
        assertNull(old.officialGpa)
        assertEquals("", old.items.single().recordId)
        near(4.1, NwpuGradeCalculator.evaluate(old.items).gpa)
    }

    @Test fun fiveEducationShowsPendingVersusZeroAndChecksMoralGate() {
        val draft = ZongceDraft(manualScores=mapOf("德" to 80.0, "体" to 100.0, "美" to null, "劳" to 100.0))
        val rows = listOf(grade("90"))
        val pending = ZongceCalculator.evaluate(draft, rows)
        assertNull(pending.total)
        assertEquals(listOf("美"), pending.missingDimensions)
        val complete = draft.copy(manualScores = draft.manualScores + ("美" to 0.0))
        near(86.0, ZongceCalculator.evaluate(complete, rows).total)
        val closed = ZongceCalculator.evaluate(complete.copy(manualScores = complete.manualScores + ("德" to 59.0)),rows)
        assertEquals(false, closed.moralPassed)
        assertNull(closed.total)
    }

    @Test fun baoyanWeightsSelectedTermsAndLabeledGpaScaling() {
        val rows = listOf(grade("95").copy(term="2024-2025秋"),grade("59","历史").copy(term="2025-2026秋"))
        val draft = ZongceDraft(preset=ZongcePreset.BAOYAN_85_15, academicYear=2024, manualScores=mapOf("综合素质" to 80.0))
        near(92.75, ZongceCalculator.evaluate(draft, rows).total)
        val scaled = ZongceCalculator.evaluate(draft.copy(academicSource=AcademicScoreSource.GPA_SCALED), rows)
        near(97.0, scaled.total)
        assertTrue("4.1" in scaled.academicLabel)
        assertNull(ZongceCalculator.evaluate(draft.copy(selectedTerms=setOf("不存在")),rows).total)
        near(87.5, ZongceCalculator.evaluate(draft.copy(weights=mapOf("学业" to 50.0, "综合素质" to 50.0)),rows).total)
    }

    @Test fun recognizedBonusUsesGroupMaximumThenCapsWithPerItemAccounting() {
        fun bonus(title: String, group: String, points: Double, status: BonusStatus = BonusStatus.APPROVED) =
            ZongceBonusItem(title,"竞赛",group,points,status)
        val draft = ZongceDraft(preset=ZongcePreset.BAOYAN_85_15, manualScores=mapOf("综合素质" to 0.0),
            categoryCaps=mapOf("竞赛" to 6.0), bonusItems=listOf(bonus("校赛","同项目",3.0),
                bonus("省赛","同项目",5.0), bonus("另一竞赛","",4.0),bonus("待审","",9.0,BonusStatus.PENDING),
                bonus("未参与","",9.0,BonusStatus.NOT_PARTICIPATING)))
        val result = ZongceCalculator.evaluate(draft,listOf(grade("100")))
        near(85.9, result.total)
        near(6.0, result.bonusTotal)
        assertEquals(listOf(0.0,5.0,1.0,0.0,0.0), result.bonusContributions.map { it.counted })
        assertEquals("同组取最高",result.bonusContributions.first().reason)
        assertEquals("类别封顶",result.bonusContributions[2].reason)
    }

    private fun exam(name: String, id: Long = 0, term: Long = 1) = Exam(id,term,name,"A101",
        examDate="2027-01-10",startTime="09:00",endTime="11:00",note=NWPU_EXAM_SOURCE_NOTE)

    @Test fun previewSeparatesCleanUpdatesInsertsConflictsAndMissingOfficialForOneTerm() {
        val local = listOf(exam("甲",1),exam("乙",2).copy(note="手动"),exam("旧考试",3),exam("他学期",4,2))
        val incoming = listOf(exam("甲").copy(room="新教室"),exam("乙"),exam("丙"))
        val plan = NwpuExamImportPlanner.plan(local,incoming)
        assertEquals(listOf(1L),plan.cleanToUpdate.map { it.id })
        assertEquals(listOf("丙"),plan.cleanToInsert.map { it.courseName })
        assertEquals("乙",plan.conflicts.single().incoming.courseName)
        assertEquals(listOf(3L),plan.missingOfficial.map { it.id })
        assertEquals(2, plan.upserts.size)
        val partial = NwpuExamImportPlanner.plan(local,NwpuExamParseResult(incoming,listOf("有一行缺少时间")),1L)
        assertEquals(plan.upserts,partial.upserts)
        assertTrue(partial.missingOfficial.isEmpty())
    }

    @Test fun verifiedEmptyCanIdentifyCancelledUpcomingExamsButKeepsCompletedExams() {
        val local = listOf(exam("甲",1),exam("已结束",2).copy(examDate="2026-12-10"))
        val now = LocalDateTime.parse("2027-01-01T12:00")
        val empty = NwpuExamParseResult(emptyList(),emptyList(),emptyVerified=true,unfinishedOnly=true)
        assertEquals(listOf(local.first()),NwpuExamImportPlanner.plan(local,empty,1,now).missingOfficial)
        assertTrue(NwpuExamImportPlanner.plan(local,empty.copy(completeSnapshot=false),1,now).missingOfficial.isEmpty())
        assertTrue(NwpuExamImportPlanner.plan(local,empty.copy(emptyVerified=false),1,now).missingOfficial.isEmpty())
    }

    @Test fun shanghaiRemindersHaveIndependentIdentitiesAndCancelOnEditDeleteOrSemesterSwitch() {
        val exam = exam("数学",17)
        val start = Instant.parse("2027-01-10T01:00:00Z").toEpochMilli()
        val alarms = ExamReminderScheduler.plan(listOf(exam),start-172800000L)
        assertEquals(listOf(start-86400000L,start-3600000L),alarms.map { it.triggerAtMillis })
        assertEquals(2,alarms.map { it.identity }.distinct().size)
        val keys = alarms.map { it.identity }.toSet()
        assertTrue(keys.all { ExamReminderScheduler.requestCode(it) >= 200_000 })
        assertTrue(ExamReminderScheduler.diff(keys,alarms).schedule.isEmpty())
        assertEquals(keys,ExamReminderScheduler.diff(keys,emptyList()).cancel)
        val changed = ExamReminderScheduler.plan(listOf(exam.copy(startTime="10:00")),start-172800000L)
        assertEquals(keys,ExamReminderScheduler.diff(keys,changed).cancel)
        assertEquals(changed,ExamReminderScheduler.diff(keys,changed).schedule)
        val other = ExamReminderScheduler.plan(listOf(exam.copy(semesterId=2)),start-172800000L)
        assertEquals(keys,ExamReminderScheduler.diff(keys,other).cancel)
        assertEquals(listOf(60),ExamReminderScheduler.plan(listOf(exam),start-7200000L).map { it.minutesBefore })
    }

    @Test fun absentGradesAndPublicRequiredCoursesCalculateConsistently() {
        val byScore = eval(grade("100"), grade("缺考"))
        val byExamType = eval(grade("100"), grade("").copy(examType = "缺考"))
        near(50.0, byScore.weightedPercentage)
        near(50.0, byExamType.weightedPercentage)
        near(byScore.gpa ?: -1.0, byExamType.gpa)
        assertTrue(NwpuGradeCalculator.isFailing(grade("").copy(examType = "缺考")))

        val requiredPublic = grade("90", "高等数学").copy(courseType = "必修", moduleName = "公共基础课")
        val electivePublic = grade("100", "摄影鉴赏").copy(courseType = "公选", moduleName = "公共选修")
        val pe = grade("100", "大学体育(一)").copy(courseType = "必修", moduleName = "体育")
        val filtered = NwpuGradeCalculator.evaluate(
            listOf(requiredPublic, electivePublic, pe),
            GradeRules(GradeRulePreset.EXCLUDE_PUBLIC_AND_PE),
        )
        assertEquals(listOf("高等数学"), filtered.includedItems.map { it.courseName })
    }

    @Test fun schedulerRetainsDueInexactReminderUntilExamStartAndCancelsChanges() {
        val exam = exam("物理", 17)
        val start = Instant.parse("2027-01-10T01:00:00Z").toEpochMilli()
        val initial = ExamReminderScheduler.plan(listOf(exam), start - 7_200_000L) // 60-minute lead registered
        val keys = initial.map { it.identity }.toSet()
        assertEquals(1, keys.size)

        val delayedCheck = start - 3_540_000L // 1 minute past the 60-minute lead trigger (e.g. 08:01 for 09:00 exam)
        val desiredNow = ExamReminderScheduler.plan(listOf(exam), delayedCheck)
        assertTrue(desiredNow.isEmpty())
        val retainedDiff = ExamReminderScheduler.diff(
            previous = keys,
            desired = desiredNow,
            activeExamStarts = mapOf((1L to 17L) to start),
            nowMillis = delayedCheck,
        )
        assertEquals(keys, retainedDiff.retained)
        assertTrue(retainedDiff.cancel.isEmpty())

        val editedDiff = ExamReminderScheduler.diff(
            previous = keys,
            desired = desiredNow,
            activeExamStarts = mapOf((1L to 17L) to start + 3_600_000L),
            nowMillis = delayedCheck,
        )
        assertTrue(editedDiff.retained.isEmpty())
        assertEquals(keys, editedDiff.cancel)

        val pastStartDiff = ExamReminderScheduler.diff(
            previous = keys,
            desired = desiredNow,
            activeExamStarts = mapOf((1L to 17L) to start),
            nowMillis = start,
        )
        assertTrue(pastStartDiff.retained.isEmpty())
        assertEquals(keys, pastStartDiff.cancel)
    }

    @Test fun accountDigestIsNonPiiAndPartialPlanRetainsUpserts() {
        val digestA = OfficialGradeRepository.extractAccountDigest(
            "https://jwxt.nwpu.edu.cn/student/for-std/grade/sheet/info/2023300001",
            null,
            null,
            null,
        )
        val digestB = OfficialGradeRepository.extractAccountDigest(
            "https://jwxt.nwpu.edu.cn/student/for-std/grade/sheet/info/2023300002",
            null,
            null,
            null,
        )
        assertEquals(32, digestA.length)
        assertFalse(digestA.contains("2023300001"))
        assertNotEquals(digestA, digestB)

        val fallbackA = OfficialGradeRepository.extractAccountDigest(
            null, null, null, """{"studentAssoc":{},"studentCode":"2024300101"}""",
        )
        val fallbackB = OfficialGradeRepository.extractAccountDigest(
            null, null, null, """{"studentAssoc":{},"studentCode":"2024300202"}""",
        )
        val nested = OfficialGradeRepository.extractAccountDigest(
            null, null, null, """{"studentAssoc":{"id":998877}}""",
        )
        val emptyObjOnly = OfficialGradeRepository.extractAccountDigest(
            null, null, null, """{"studentAssoc":{}}""",
        )
        val zerosWithCodeA = OfficialGradeRepository.extractAccountDigest(
            null, null, null, """{"studentId":"000000","studentCode":"2024300101"}""",
        )
        val zerosWithCodeB = OfficialGradeRepository.extractAccountDigest(
            null, null, null, """{"studentId":"000000","studentCode":"2024300202"}""",
        )
        val zerosOnly = OfficialGradeRepository.extractAccountDigest(
            null, null, null, """{"studentId":"000000"}""",
        )
        val leadingZerosRealId = OfficialGradeRepository.extractAccountDigest(
            null, null, null, """{"studentId":"00123456"}""",
        )
        assertEquals(32, fallbackA.length)
        assertNotEquals(fallbackA, fallbackB)
        assertEquals(32, nested.length)
        assertEquals("", emptyObjOnly)
        assertNotEquals(zerosWithCodeA, zerosWithCodeB)
        assertEquals("", zerosOnly)
        assertEquals(32, leadingZerosRealId.length)

        val partial = NwpuExamImportPlanner.plan(
            existing = emptyList(),
            parsed = NwpuExamParseResult(listOf(exam("线代")), listOf("1 门待公布"), completeSnapshot = false),
            semesterId = 1L,
        )
        assertEquals(1, partial.upserts.size)
        assertTrue(partial.issues.isEmpty())
        assertTrue(partial.missingOfficial.isEmpty())
    }
}
