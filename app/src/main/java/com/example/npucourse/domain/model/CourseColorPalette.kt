package com.example.npucourse.domain.model

/**
 * 全应用统一的课程调色板：教务抓取、ICS、表格三个导入器与课程编辑页共用同一组颜色，
 * 保证导入分配的颜色一定能在编辑页色板中命中。
 */
object CourseColorPalette {

    /** [Course.colorHex] 的出厂默认值；重新导入时仅该值被视为"未自定义"，可被导入色覆盖。 */
    const val DEFAULT_COLOR_HEX = 0xFF3D5AFEL

    val colors: List<Long> = listOf(
        0xFF3D5AFEL, // 蓝色
        0xFF00838FL, // 青色
        0xFF2E7D32L, // 绿色
        0xFF7B1FA2L, // 紫色
        0xFFC2185BL, // 粉色
        0xFFEF6C00L, // 橙色
        0xFFC62828L, // 红色
        0xFF546E7AL  // 灰色
    )

    /**
     * 按课程名首次出现的顺序轮转分配：同一门课（多时段、多周次展开）永远同色，
     * 前 [colors] 门不同课程颜色互不相同，避免整表同色的审美疲劳。
     */
    class Assigner {
        private val assigned = LinkedHashMap<String, Long>()

        fun colorFor(name: String): Long = assigned.getOrPut(name.trim()) {
            colors[assigned.size % colors.size]
        }
    }
}
