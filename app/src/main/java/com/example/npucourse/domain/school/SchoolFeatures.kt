package com.example.npucourse.domain.school

/** Local timetable tools do not depend on a school's online services. */
data class SchoolFeatures(
    /** An implemented browser/reader entry, not proof of a successful school session. */
    val academicBrowser: Boolean = false,
    val officialClassrooms: Boolean = false,
    val officialExams: Boolean = false,
    val campusLife: Boolean = false,
    /** 西工大服务面板（含校车时刻等校内服务聚合入口）。 */
    val nwpuServices: Boolean = false
) {
    companion object {
        /** Unknown, custom and absent schools never inherit another school's services. */
        fun forSchool(schoolId: String?): SchoolFeatures = when (schoolId) {
            "nwpu" -> SchoolFeatures(true, true, true, true, true)
            "gmu", "wdu" -> SchoolFeatures(academicBrowser = true)
            else -> SchoolFeatures()
        }
    }
}
