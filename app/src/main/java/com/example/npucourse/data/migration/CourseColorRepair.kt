package com.example.npucourse.data.migration

import com.example.npucourse.domain.model.CourseColorPalette

/**
 * 一次性课程颜色修复计算：把"非用户自选"的颜色（出厂默认蓝、旧导入器哈希色、
 * 旧版迁移遗留色）重排到统一调色板，用户在色板中主动挑选的颜色保持不变。
 * 纯函数，供 MIGRATION_6_7 与单元测试共用。
 */
object CourseColorRepair {

    data class CourseColorRow(val id: Long, val name: String, val colorHex: Long)

    /**
     * 返回需要更新的 [行 id → 新颜色]；按传入顺序以课程名分配，同名课程同色，
     * 前 [CourseColorPalette.colors] 门不同课程颜色互不相同。
     */
    fun computeRecolors(rows: List<CourseColorRow>): Map<Long, Long> {
        val assigner = CourseColorPalette.Assigner()
        val recolored = linkedMapOf<Long, Long>()
        rows.forEach { row ->
            if (!CourseColorPalette.isUserChosenColor(row.colorHex)) {
                recolored[row.id] = assigner.colorFor(row.name)
            }
        }
        return recolored
    }
}
