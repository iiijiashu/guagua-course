package com.example.npucourse.domain.academic

import kotlinx.serialization.Serializable

enum class ZongcePreset(val label: String) {
    FIVE_EDUCATION("五育综测（可编辑示例）"), BAOYAN_85_15("推免 85/15（可编辑示例）"), CUSTOM("自定义")
}

enum class AcademicScoreSource(val label: String) {
    WEIGHTED_PERCENTAGE("学分加权百分制"), GPA_SCALED("4.1 制 GPA ÷ 4.1 × 100")
}

enum class BonusStatus(val label: String) { APPROVED("已认定"), PENDING("待认定"), NOT_PARTICIPATING("未参与") }

@Serializable
data class ZongceBonusItem(
    val title: String = "", val category: String = "", val groupKey: String = "",
    val points: Double = 0.0, val status: BonusStatus = BonusStatus.PENDING
)

@Serializable
data class ZongceDraft(
    val preset: ZongcePreset = ZongcePreset.FIVE_EDUCATION,
    val academicSource: AcademicScoreSource = AcademicScoreSource.WEIGHTED_PERCENTAGE,
    val selectedTerms: Set<String> = emptySet(),
    /** Starting calendar year, e.g. 2024 for 2024–2025. */
    val academicYear: Int? = null,
    val gradeRules: GradeRules = GradeRules(),
    /** Percent weights; empty uses the selected preset's example. */
    val weights: Map<String, Double> = emptyMap(),
    val manualScores: Map<String, Double?> = emptyMap(),
    val moralThreshold: Double = 60.0,
    val moralPassed: Boolean? = null,
    val bonusItems: List<ZongceBonusItem> = emptyList(),
    val categoryCaps: Map<String, Double> = emptyMap()
)

data class ZongceContribution(val dimension: String, val score: Double?, val weight: Double, val contribution: Double?)
data class ZongceBonusContribution(val item: ZongceBonusItem, val counted: Double, val reason: String)
data class ZongceResult(
    val total: Double?, val academicScore: Double?, val academicLabel: String,
    val moralPassed: Boolean?, val contributions: List<ZongceContribution>,
    val bonusContributions: List<ZongceBonusContribution>, val bonusTotal: Double,
    val missingDimensions: List<String>, val formula: String, val notes: List<String>
)
