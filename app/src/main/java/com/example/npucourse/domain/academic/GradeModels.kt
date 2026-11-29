package com.example.npucourse.domain.academic

import com.example.npucourse.domain.campus.field
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

@Serializable
data class GradeItem(
    val courseName: String = "", val courseCode: String = "", val term: String = "",
    val score: String = "", val credits: Double? = null, val gradePoint: Double? = null,
    val recordId: String = "", val courseType: String = "", val moduleName: String = "",
    val examType: String = "", val gradingScale: String = "", val passed: Boolean? = null
)

@Serializable
data class GradeTermSummary(val term: String = "", val credits: Double = 0.0, val gpa: Double? = null,
    val items: List<GradeItem> = emptyList())

@Serializable
data class AcademicGradesSnapshot(
    val items: List<GradeItem> = emptyList(), val terms: List<GradeTermSummary> = emptyList(),
    val gpa: Double? = null, val totalCredits: Double = 0.0, val updatedAt: Long = 0L,
    val officialGpa: Double? = null, val recomputedGpa: Double? = null, val weightedPercentage: Double? = null,
    val gpaCredits: Double = 0.0, val earnedCredits: Double = 0.0, val unmatchedRows: Int = 0,
    val coverageNote: String = "", val accountKey: String = ""
)

object GradeJson {
    /** Legacy display uses the school's per-course points when present. */
    fun weightedGpa(items: List<GradeItem>): Double? = reportedGpa(NwpuGradeCalculator.evaluate(items))

    private fun reportedGpa(summary: GradeEvaluationSummary): Double? {
        var points = 0.0
        var credits = 0.0
        for (item in summary.includedItems) {
            val weight = item.credits ?: continue
            val point = NwpuGradeCalculator.coursePoint(item, RetakePolicy.FINAL_CAP_1, preferReported = true) ?: continue
            points += weight * point
            credits += weight
        }
        return if (credits > 0) points / credits else summary.gpa
    }

    private fun JSONObject.number(vararg keys: String) = field(*keys).toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }

    private fun JSONObject.label(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
        field(key).ifBlank { optJSONObject(key)?.field("nameZh", "name", "code").orEmpty() }.ifBlank { null }
    }.orEmpty()

    private fun readRow(row: JSONObject, term: String): GradeItem? {
        val course = row.optJSONObject("course")
        fun attr(vararg keys: String) = row.label(*keys).ifBlank { course?.label(*keys).orEmpty() }
        val name = row.field("courseName", "courseNameZh", "课程名称", "课程名", "name")
            .ifBlank { course?.field("nameZh", "name").orEmpty() }
        if (name.isBlank()) return null
        val score = row.label("score", "gaGrade", "grade", "成绩", "总评成绩", "最终成绩")
        val point = row.number("gradePoint", "gp", "绩点", "课程绩点")?.takeIf { it <= 4.1 }
        val passed = when (row.field("passed", "isPassed", "是否通过", "是否及格").lowercase()) {
            "true", "1", "是", "通过", "合格", "及格", "p" -> true
            "false", "0", "否", "不通过", "不合格", "不及格", "np" -> false
            else -> null
        }
        val exam = row.label("examType", "takeType", "修读类别", "考试性质")
        if (score.isBlank() && point == null && passed == null && exam !in setOf("缺考", "缓考", "免修", "退课", "中期退课")) return null
        return GradeItem(name,
            row.field("courseCode", "课程代码", "课程号", "课号").ifBlank { course?.field("code").orEmpty() },
            row.label("term", "semesterName", "semesterNameZh", "学年学期", "学期", "semester").ifBlank { term },
            score, row.number("credits", "credit", "学分") ?: course?.number("credits", "credit"), point,
            row.field("recordId", "id", "gradeId", "lessonId"), attr("courseType", "courseProperty", "课程类别", "课程性质"),
            attr("moduleName", "courseModule", "培养方案模块", "课程归属"), exam,
            attr("gradingScale", "scoreType", "成绩方式", "计分制"), passed)
    }

    fun parse(raw: String, now: Long = System.currentTimeMillis()): AcademicGradesSnapshot {
        val root = JSONTokener(raw).nextValue()
        val envelope = root as? JSONObject
        check(envelope?.field("code").orEmpty() in setOf("", "0", "200") && envelope?.opt("success") != false) {
            "教务系统未返回成绩，请重新登录后重试"
        }
        val data = envelope?.opt("data") ?: root
        val obj = data as? JSONObject
        val recognized = mutableListOf<GradeItem>()
        var unmatched = 0
        fun addRows(rows: JSONArray, term: String = "") {
            for (i in 0 until rows.length()) {
                val item = rows.optJSONObject(i)?.let { readRow(it, term) }
                if (item == null) unmatched++ else recognized += item
            }
        }
        val semesters = obj?.optJSONObject("semesterId2studentGrades")
        val rows = if (data is JSONArray) data else
            listOf("items", "grades", "records", "studentGrades", "rows", "list").firstNotNullOfOrNull { obj?.optJSONArray(it) }
        when {
            semesters != null -> for (term in semesters.keys()) {
                val group = semesters.optJSONArray(term)
                if (group == null) unmatched++ else addRows(group, term)
            }
            rows != null -> addRows(rows)
            else -> error("未识别学校成绩数据，请打开教务成绩单核对")
        }
        check(recognized.isNotEmpty() || unmatched == 0) { "未识别成绩记录字段（${unmatched} 条）" }
        val seen = mutableSetOf<String>()
        val items = recognized.filter { it.recordId.isBlank() || seen.add(it.recordId) }
        val terms = items.groupBy { it.term }.map { (term, courses) ->
            GradeTermSummary(term, courses.sumOf { it.credits ?: 0.0 }, weightedGpa(courses), courses)
        }
        val official = obj?.number("officialGpa", "gpa", "averageGradePoint", "平均绩点", "平均学分绩点")
            ?: envelope?.number("gpa", "averageGradePoint")
        val summary = NwpuGradeCalculator.evaluate(recognized)
        val total = obj?.optInt("totalRows", -1)?.takeIf { it >= 0 }
            ?: obj?.optInt("total", -1)?.takeIf { it >= 0 }
        val notes = buildList {
            add("已识别 ${items.size} 条成绩记录")
            if (unmatched > 0) add("${unmatched} 条未能识别")
            if (recognized.size > items.size) add("已按记录编号去重 ${recognized.size - items.size} 条")
            if (total != null && total > recognized.size + unmatched) add("当前仅有部分记录，共 ${total} 条")
            else if (obj?.optBoolean("partial") == true) add("仅统计当前可见页")
            addAll(summary.notes)
        }
        return AcademicGradesSnapshot(items, terms, official ?: reportedGpa(summary),
            items.sumOf { it.credits ?: 0.0 }, now, official, summary.gpa, summary.weightedPercentage,
            summary.gpaCredits, summary.earnedCredits, unmatched, notes.joinToString("；"))
    }
}
