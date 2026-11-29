package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Exam
import java.time.LocalDateTime
import java.time.ZoneId

data class ExamImportConflict(val incoming: Exam, val existing: List<Exam>, val reason: String)

data class NwpuExamImportPlan(
    val upserts: List<Exam>, val added: Int, val updated: Int, val unchanged: Int, val issues: List<String>,
    val cleanToInsert: List<Exam> = upserts.filter { it.id == 0L },
    val cleanToUpdate: List<Exam> = upserts.filter { it.id != 0L },
    val conflicts: List<ExamImportConflict> = emptyList(), val missingOfficial: List<Exam> = emptyList()
)

object NwpuExamImportPlanner {
    /** Use this overload for WebView previews. An incomplete page can still contribute clean upserts. */
    fun plan(existing: List<Exam>, parsed: NwpuExamParseResult, semesterId: Long,
             now: LocalDateTime = LocalDateTime.now(ZoneId.of("Asia/Shanghai"))): NwpuExamImportPlan {
        val complete = parsed.completeSnapshot && parsed.issues.isEmpty() && (parsed.exams.isNotEmpty() || parsed.emptyVerified)
        val plan = plan(existing, parsed.exams, semesterId, complete)
        if (!parsed.unfinishedOnly) return plan
        return plan.copy(missingOfficial = plan.missingOfficial.filter {
            runCatching { LocalDateTime.parse("${it.examDate}T${it.endTime}") > now }.getOrDefault(false)
        })
    }

    fun plan(existing: List<Exam>, incoming: List<Exam>, semesterId: Long? = null,
             completeSnapshot: Boolean = true): NwpuExamImportPlan {
        val inserts = mutableListOf<Exam>()
        val updates = mutableListOf<Exam>()
        val conflicts = mutableListOf<ExamImportConflict>()
        var unchanged = 0
        fun key(exam: Exam) = exam.semesterId to exam.courseName.trim()
        val groups = incoming.filter { semesterId == null || it.semesterId == semesterId }.groupBy(::key)
        val local = existing.groupBy(::key)
        for ((identity, records) in groups) {
            val matches = local[identity].orEmpty()
            val reason = when {
                records.size > 1 -> "“${identity.second}”有多场考试，请核对对应关系"
                matches.size > 1 || matches.any { it.note != NWPU_EXAM_SOURCE_NOTE } ->
                    "“${identity.second}”已有手动记录或多条记录，请核对对应关系"
                else -> null
            }
            if (reason != null) {
                records.mapTo(conflicts) { ExamImportConflict(it, matches, reason) }
                continue
            }
            val exam = records.single()
            val old = matches.singleOrNull()
            if (old == null) inserts += exam.copy(id = 0)
            else {
                val candidate = exam.copy(id = old.id)
                if (old == candidate) unchanged++ else updates += candidate
            }
        }
        val terms = semesterId?.let { setOf(it) } ?: groups.keys.map { it.first }.toSet()
        val missing = if (completeSnapshot) existing.filter { it.semesterId in terms &&
            it.note == NWPU_EXAM_SOURCE_NOTE && key(it) !in groups } else emptyList()
        return NwpuExamImportPlan(inserts + updates, inserts.size, updates.size, unchanged,
            conflicts.map { it.reason }.distinct(), inserts, updates, conflicts, missing)
    }
}
