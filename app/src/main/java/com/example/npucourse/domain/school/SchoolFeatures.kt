package com.example.npucourse.domain.school

/** Local timetable tools do not depend on a school's online services. */
data class SchoolFeatures(
    /** An implemented browser/reader entry, not proof of a successful school session. */
    val academicBrowser: Boolean = false,
    val officialClassrooms: Boolean = false,
    val officialExams: Boolean = false,
    val campusLife: Boolean = false
) {
    companion object {
        /** Unknown, custom and absent schools never inherit another school's services. */
        fun forSchool(schoolId: String?): SchoolFeatures = when (schoolId) {
            "nwpu" -> SchoolFeatures(true, true, true, true)
            "gmu" -> SchoolFeatures(academicBrowser = true)
            else -> SchoolFeatures()
        }
    }
}
