package com.example.npucourse.domain.academic

import java.text.Normalizer
import java.util.Locale
import kotlinx.serialization.Serializable

enum class RetakePolicy { FINAL_CAP_1, FIRST_ATTEMPT_ONLY, HIGHEST_SCORE }
enum class GradeRulePreset { NWPU_2019_ALL, REQUIRED_AND_LIMITED, EXCLUDE_PUBLIC_AND_PE, CUSTOM }

@Serializable
data class GradeRules(
    val preset: GradeRulePreset = GradeRulePreset.NWPU_2019_ALL,
    val retakePolicy: RetakePolicy = RetakePolicy.FINAL_CAP_1,
    val fiveLevelPercentages: Map<String, Double> = mapOf(
        "优秀" to 95.0, "良好" to 85.0, "中等" to 75.0, "及格" to 65.0, "不及格" to 0.0
    ),
    val includedCourseTypes: Set<String> = emptySet(),
    val excludedModules: Set<String> = emptySet()
)

data class GradeEvaluationSummary(
    val gpa: Double?,
    val weightedPercentage: Double?,
    val gpaCredits: Double,
    val earnedCredits: Double,
    val percentageCredits: Double,
    val includedItems: List<GradeItem>,
    val notes: List<String>
)

data class SimulatedCourse(
    val courseName: String, val credits: Double, val score: String,
    val courseCode: String = "", val term: String = "", val examType: String = "",
    val courseType: String = "", val moduleName: String = ""
)

data class GradeSimulationResult(val baseline: GradeEvaluationSummary, val projected: GradeEvaluationSummary) {
    val gpaDelta: Double? get() = projected.gpa?.let { after -> baseline.gpa?.let { after - it } }
    val percentageDelta: Double? get() = projected.weightedPercentage?.let { after -> baseline.weightedPercentage?.let { after - it } }
}

/** 教字〔2019〕80号，自 2019 级本科生起。等级的百分制代表分仅用于本地估算。 */
object NwpuGradeCalculator {
    private val thresholds = listOf(95, 90, 85, 81, 78, 75, 72, 68, 64, 60, 0)
    private val points = listOf(4.1, 3.9, 3.7, 3.3, 3.0, 2.7, 2.3, 2.0, 1.7, 1.3, 0.0)
    private val letters = listOf("A+", "A", "A-", "B+", "B", "B-", "C+", "C", "C-", "D", "F").zip(points).toMap()
    private val levels = mapOf("优秀" to 4.0, "良好" to 3.0, "中等" to 2.0, "及格" to 1.3, "不及格" to 0.0)
    private val passes = setOf("P", "通过", "合格")
    private val nonPasses = setOf("NP", "不通过", "不合格")
    private val administrative = setOf("中期退课", "退课", "免修", "缓考")
    private val binaryScales = setOf("两级制", "二级制", "P/NP", "通过制", "合格制")
    private val retakeSuffix = Regex("""\s*[（(](补考|重修)[）)]\s*$""")
    private fun token(value: String) = Normalizer.normalize(value.trim(), Normalizer.Form.NFKC)
        .replace('−', '-').uppercase(Locale.ROOT)
    private fun mark(item: GradeItem) = token(item.score).replace(retakeSuffix, "").trim()
    private fun isRetake(item: GradeItem) = listOf("补考", "重修").any { it in item.examType } ||
        retakeSuffix.containsMatchIn(item.courseName) || retakeSuffix.containsMatchIn(item.score)
    private fun isAdministrative(item: GradeItem) = mark(item) in administrative || token(item.examType) in administrative
    private fun isAbsent(item: GradeItem) = mark(item) == "缺考" || token(item.examType) == "缺考"
    private fun isBinary(item: GradeItem) = mark(item) in passes || mark(item) in nonPasses || token(item.gradingScale) in binaryScales
    private fun percentage(value: String) = value.toDoubleOrNull()?.takeIf { it in 0.0..100.0 }
    private fun basePoint(item: GradeItem): Double? {
        val value = mark(item)
        if (isAdministrative(item) || isBinary(item)) return null
        if (isAbsent(item)) return 0.0
        val numeric = percentage(value)
        return if (numeric != null) points[thresholds.indexOfFirst { numeric >= it }]
        else letters[value] ?: levels[value] ?: item.gradePoint?.takeIf { it in 0.0..4.1 }
    }

    internal fun coursePoint(item: GradeItem, policy: RetakePolicy, preferReported: Boolean = false): Double? {
        if (isAdministrative(item) || isBinary(item)) return null
        if (policy == RetakePolicy.FINAL_CAP_1 && isRetake(item) && earned(item)) return 1.0
        return if (preferReported) item.gradePoint?.takeIf { it in 0.0..4.1 } ?: basePoint(item) else basePoint(item)
    }

    fun isFailing(item: GradeItem): Boolean {
        val value = mark(item)
        if (isAdministrative(item) || value in passes) return false
        if (value in nonPasses || isAbsent(item)) return true
        return basePoint(item) == 0.0 || item.passed == false ||
            (item.gradePoint == 0.0 && !isBinary(item))
    }

    private fun earned(item: GradeItem): Boolean {
        if (isFailing(item)) return false
        if (isAdministrative(item)) return (mark(item) == "免修" || item.examType == "免修") && item.passed == true
        return mark(item) in passes || item.passed == true || (basePoint(item) ?: 0.0) > 0.0
    }

    private fun eligible(item: GradeItem, rules: GradeRules): Boolean {
        val metadata = item.courseType + " " + item.moduleName
        return when (rules.preset) {
            GradeRulePreset.NWPU_2019_ALL -> true
            GradeRulePreset.REQUIRED_AND_LIMITED -> listOf("必修", "限选", "限修", "限定选修").any { it in metadata }
            GradeRulePreset.EXCLUDE_PUBLIC_AND_PE -> listOf("公选", "公共选修", "通识选修", "体育").none { it in metadata } &&
                !item.courseName.startsWith("体育") && !item.courseName.startsWith("大学体育")
            GradeRulePreset.CUSTOM -> (rules.includedCourseTypes.isEmpty() || item.courseType in rules.includedCourseTypes) &&
                item.moduleName !in rules.excludedModules
        }
    }

    fun evaluate(items: List<GradeItem>, rules: GradeRules = GradeRules()): GradeEvaluationSummary {
        val notes = mutableListOf<String>()
        val seen = mutableMapOf<String, GradeItem>()
        val distinct = items.filter { item ->
            val previous = item.recordId.trim().takeIf(String::isNotEmpty)?.let { seen.putIfAbsent(it, item) }
            if (previous != null && previous != item) notes += "记录编号重复且内容有差异：${item.courseName}"
            previous == null
        }
        val selected = distinct.groupBy {
            token(it.courseCode) to token(it.courseName.replace(retakeSuffix, ""))
        }.values.flatMap { attempts -> resolveAttempts(attempts, rules.retakePolicy, notes) }
            .filter { eligible(it, rules) }

        var weightedPoints = 0.0
        var weightedMarks = 0.0
        var gpaCredits = 0.0
        var earnedCredits = 0.0
        var percentageCredits = 0.0
        val included = mutableListOf<GradeItem>()
        for (item in selected) {
            val credits = item.credits?.takeIf { it.isFinite() && it > 0.0 }
            if (credits == null) {
                notes += "无有效学分：${item.courseName}"
                continue
            }
            if (earned(item)) earnedCredits += credits
            if (isAdministrative(item) || isBinary(item)) continue
            val point = coursePoint(item, rules.retakePolicy)
            if (point == null) {
                notes += "无法换算绩点：${item.courseName}"
                continue
            }
            included += item
            weightedPoints += credits * point
            gpaCredits += credits
            val score = mark(item)
            val percent = percentage(score) ?: if (isAbsent(item)) 0.0 else
                rules.fiveLevelPercentages[score]?.takeIf { score in levels && it in 0.0..100.0 }
            if (percent != null) {
                weightedMarks += credits * percent
                percentageCredits += credits
            }
        }
        if (percentageCredits < gpaCredits) notes += "加权百分制仅覆盖有百分成绩或已配置中文等级代表分的课程"
        return GradeEvaluationSummary(
            weightedPoints.takeIf { gpaCredits > 0 }?.div(gpaCredits),
            weightedMarks.takeIf { percentageCredits > 0 }?.div(percentageCredits),
            gpaCredits, earnedCredits, percentageCredits, included, notes.distinct()
        )
    }

    private fun resolveAttempts(
        attempts: List<GradeItem>, policy: RetakePolicy, notes: MutableList<String>
    ): List<GradeItem> {
        val (marked, originals) = attempts.partition(::isRetake)
        if (originals.size > 1) {
            notes += "同名同课号有多条原始记录，无法确定重修归属：${attempts.first().courseName}"
            return if (policy == RetakePolicy.FIRST_ATTEMPT_ONLY) originals else attempts
        }
        if (marked.isEmpty()) return originals
        val original = originals.singleOrNull()
        val retakes = if (original == null) marked else marked.map {
            it.copy(credits = it.credits ?: original.credits,
                courseType = it.courseType.ifBlank { original.courseType },
                moduleName = it.moduleName.ifBlank { original.moduleName },
                gradingScale = it.gradingScale.ifBlank { original.gradingScale })
        }
        if (policy == RetakePolicy.FIRST_ATTEMPT_ONLY) {
            if (originals.isEmpty()) notes += "未提供首次修读成绩：${attempts.first().courseName}"
            return originals
        }
        if (policy == RetakePolicy.HIGHEST_SCORE) return listOf((originals + retakes).maxWith(
            compareBy<GradeItem>({ basePoint(it) ?: -1.0 }, { percentage(mark(it)) ?: -1.0 }, { earned(it) })
        ))
        if (retakes.size == 1) return retakes
        // Sort dated terms chronologically; web tables can arrive newest first.
        val dated = retakes.groupBy { termOrder(it.term) }
        val last = dated.keys.filterNotNull().maxOrNull()
        if (null !in dated && last != null && dated.getValue(last).size == 1) return dated.getValue(last)
        notes += "多次补考或重修缺少可区分的学期，按最后列出的记录估算：${attempts.first().courseName}"
        return listOf(retakes.last())
    }

    private fun termOrder(term: String): Int? {
        val match = Regex("""(\d{4})(?:\s*[-—–~/至]\s*\d{4})?""").find(term) ?: return null
        val paired = match.value.length > 4
        val year = match.groupValues[1].toInt()
        val period = when {
            "秋" in term || "第一" in term || term.endsWith("-1") -> 2
            "春" in term || "第二" in term || term.endsWith("-2") -> if (paired) 3 else 0
            "夏" in term -> if (paired) 4 else 1
            else -> 2
        }
        return year * 3 + period
    }

    fun evaluateWithSimulation(
        items: List<GradeItem>, simulated: List<SimulatedCourse>, rules: GradeRules = GradeRules()
    ): GradeSimulationResult {
        val additional = simulated.map { GradeItem(courseName = it.courseName, courseCode = it.courseCode,
            term = it.term, score = it.score, credits = it.credits, examType = it.examType,
            courseType = it.courseType, moduleName = it.moduleName) }
        return GradeSimulationResult(evaluate(items, rules), evaluate(items + additional, rules))
    }
}
