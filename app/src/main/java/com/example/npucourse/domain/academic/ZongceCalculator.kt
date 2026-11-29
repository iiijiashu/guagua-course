package com.example.npucourse.domain.academic

import kotlin.math.abs

object ZongceCalculator {
    fun defaultWeights(preset: ZongcePreset): Map<String, Double> = when (preset) {
        ZongcePreset.FIVE_EDUCATION -> mapOf("德" to 10.0, "智" to 70.0, "体" to 10.0, "美" to 5.0, "劳" to 5.0)
        ZongcePreset.BAOYAN_85_15 -> mapOf("学业" to 85.0, "综合素质" to 15.0)
        ZongcePreset.CUSTOM -> mapOf("学业" to 100.0)
    }

    private val yearPair = Regex("""(\d{4})\s*[-—–~/至]\s*(\d{4})""")
    private val calendarYear = Regex("""\d{4}""")
    private fun academicStart(term: String): Int? {
        yearPair.find(term)?.let { return it.groupValues[1].toInt() }
        val year = calendarYear.find(term)?.value?.toInt() ?: return null
        return when {
            "秋" in term -> year
            "春" in term || "夏" in term -> year - 1
            else -> null
        }
    }

    fun evaluate(draft: ZongceDraft, items: List<GradeItem>): ZongceResult {
        val selected = items.filter { (draft.selectedTerms.isEmpty() || it.term in draft.selectedTerms) &&
            (draft.academicYear == null || academicStart(it.term) == draft.academicYear) }
        val academic = NwpuGradeCalculator.evaluate(selected, draft.gradeRules)
        val academicScore = when (draft.academicSource) {
            AcademicScoreSource.WEIGHTED_PERCENTAGE -> academic.weightedPercentage
            AcademicScoreSource.GPA_SCALED -> academic.gpa?.let { it / 4.1 * 100 }
        }
        val bonus = bonuses(draft)
        val bonusTotal = bonus.sumOf { it.counted }
        val weights = draft.weights.ifEmpty { defaultWeights(draft.preset) }
        val five = draft.preset == ZongcePreset.FIVE_EDUCATION
        val baoyan = draft.preset == ZongcePreset.BAOYAN_85_15
        val notes = academic.notes.toMutableList()
        val validWeights = weights.values.all { it in 0.0..100.0 } && abs(weights.values.sum() - 100.0) < 0.000001
        if (!validWeights) notes += "维度权重须为非负数且合计 100%"
        val moral = draft.manualScores["德"]?.takeIf { it in 0.0..100.0 }
        val gate = if (five) draft.moralPassed ?: moral?.let { it >= draft.moralThreshold } else null
        val contributions = weights.map { (dimension, weight) ->
            val score = when (dimension) {
                "智", "学业" -> academicScore
                else -> draft.manualScores[dimension]?.takeIf { it in 0.0..100.0 }?.let {
                    if (baoyan && dimension == "综合素质") (it + bonusTotal).coerceAtMost(100.0) else it
                }
            }
            ZongceContribution(dimension, score, weight, if (weight == 0.0) 0.0 else score?.let { it * weight / 100 })
        }
        val missing = contributions.filter { it.weight > 0 && it.score == null }.map { it.dimension }.toMutableList()
        if (five && gate == null) missing += "德育门槛"
        if (five && gate == false) notes += "德育未达合格门槛"
        if (missing.isNotEmpty()) notes += "待补：" + missing.joinToString("、")
        val total = if (validWeights && missing.isEmpty() && gate != false) {
            contributions.sumOf { it.contribution ?: 0.0 } + if (baoyan) 0.0 else bonusTotal
        } else null
        val formula = contributions.joinToString(" + ") { "${it.dimension}（${it.score ?: "待补"}）× ${it.weight}%" } +
            if (baoyan) "；综合素质 = min(100, 手动分 + 已认定加分 ${bonusTotal})"
            else " + 已认定加分 ${bonusTotal}"
        return ZongceResult(total, academicScore, draft.academicSource.label, gate, contributions,
            bonus, bonusTotal, missing, formula, notes)
    }

    private fun bonuses(draft: ZongceDraft): List<ZongceBonusContribution> {
        val items = draft.bonusItems
        val eligible = items.indices.filter { items[it].status == BonusStatus.APPROVED &&
            items[it].points.isFinite() && items[it].points >= 0.0 }
        val winners = eligible.filter { items[it].groupKey.isNotBlank() }
            .groupBy { items[it].groupKey.trim() }.mapValues { (_, ids) -> ids.maxBy { items[it].points } }
        val used = mutableMapOf<String, Double>()
        return items.mapIndexed { index, item ->
            var counted = 0.0
            val reason = when {
                item.status != BonusStatus.APPROVED -> item.status.label
                !item.points.isFinite() || item.points < 0 -> "分值无效"
                item.groupKey.isNotBlank() && winners[item.groupKey.trim()] != index -> "同组取最高"
                else -> {
                    val category = item.category.trim()
                    val already = used[category] ?: 0.0
                    val cap = draft.categoryCaps[category]?.takeIf { it.isFinite() }?.coerceAtLeast(0.0)
                    counted = if (cap == null) item.points else minOf(item.points, (cap - already).coerceAtLeast(0.0))
                    used[category] = already + counted
                    if (counted < item.points) "类别封顶" else "已计入"
                }
            }
            ZongceBonusContribution(item, counted, reason)
        }
    }
}
