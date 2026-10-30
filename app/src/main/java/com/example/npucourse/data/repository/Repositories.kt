package com.example.npucourse.data.repository

import com.example.npucourse.data.local.dao.CourseDao
import com.example.npucourse.data.local.dao.CourseOverrideDao
import com.example.npucourse.data.local.dao.SemesterDao
import com.example.npucourse.data.local.entity.CourseEntity
import com.example.npucourse.data.local.entity.SemesterEntity
import com.example.npucourse.domain.importer.CourseImportDiff
import com.example.npucourse.domain.importer.CourseImportPlanner
import com.example.npucourse.domain.importer.CourseImportResolution
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.Semester
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import com.example.npucourse.domain.model.SectionTime
import com.example.npucourse.domain.schedule.CourseEditScope

class CourseRepository(private val courseDao: CourseDao) {
    /** True once any timetable holds courses; used to time the first notification-permission ask. */
    val hasAnyCourse: Flow<Boolean> = courseDao.observeCourseCount().map { it > 0 }

    suspend fun getCourseOverrides(courseId: Long): List<CourseOverride> = courseDao.getCourseOverrides(courseId).map { it.toDomain() }

    fun getCoursesBySemester(semesterId: Long): Flow<List<Course>> {
        return courseDao.getCoursesBySemester(semesterId).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    suspend fun getCoursesBySemesterSync(semesterId: Long): List<Course> {
        return courseDao.getCoursesBySemesterSync(semesterId).map { it.toDomain() }
    }

    suspend fun getCourseById(id: Long): Course? {
        return courseDao.getCourseById(id)?.toDomain()
    }

    suspend fun insertCourse(course: Course): Long {
        return courseDao.insertCourse(CourseEntity.fromDomain(course))
    }

    suspend fun insertCourses(courses: List<Course>) {
        courseDao.insertCourses(courses.map { CourseEntity.fromDomain(it) })
    }

    suspend fun updateCourse(course: Course) {
        courseDao.updateCourse(CourseEntity.fromDomain(course))
    }

    suspend fun applyScopedEdit(original: Course, edited: Course, scope: CourseEditScope, week: Int, totalWeeks: Int) =
        courseDao.applyScopedEdit(original, edited, scope, week, totalWeeks)

    suspend fun deleteCourse(course: Course) {
        courseDao.deleteCourse(CourseEntity.fromDomain(course))
    }

    suspend fun replaceSemesterCourses(semesterId: Long, newCourses: List<Course>,
        resolutions: Map<Long, CourseImportResolution> = emptyMap(), expectedDiff: CourseImportDiff? = null) {
        val replacement = newCourses.map {
            CourseEntity.fromDomain(it.copy(id = 0, semesterId = semesterId))
        }
        courseDao.replaceCoursesBySemester(semesterId, replacement, resolutions, expectedDiff)
    }

    suspend fun previewSemesterImport(
        semesterId: Long,
        newCourses: List<Course>,
        resolutions: Map<Long, CourseImportResolution> = emptyMap()
    ): CourseImportDiff = CourseImportPlanner.plan(
        existingCourses = getCoursesBySemesterSync(semesterId),
        incomingCourses = newCourses,
        semesterId = semesterId,
        resolutions = resolutions
    ).diff.copy(existingOverrides = courseDao.getImportOverrides(semesterId).map { it.toDomain() })
}

class CourseOverrideRepository(private val courseOverrideDao: CourseOverrideDao) {

    fun getOverridesBySemester(semesterId: Long): Flow<List<CourseOverride>> =
        courseOverrideDao.getOverridesForSemester(semesterId).map { entities ->
            entities.map { it.toDomain() }
        }

    suspend fun getOverridesBySemesterSync(semesterId: Long): List<CourseOverride> =
        courseOverrideDao.getOverridesForSemesterSync(semesterId).map { it.toDomain() }
}

class SemesterRepository(private val semesterDao: SemesterDao) {

    fun observeSemester(id: Long): Flow<Semester?> = semesterDao.observeSemester(id).map { it?.toDomain() }

    suspend fun updateCustomSchedule(semesterId: Long, clock: List<SectionTime>) =
        semesterDao.updateCustomSchedule(semesterId, clock)

    val allSemesters: Flow<List<Semester>> = semesterDao.getAllSemesters().map { list ->
        list.map { it.toDomain() }
    }

    val currentSemester: Flow<Semester?> = semesterDao.getCurrentSemester().map { it?.toDomain() }

    suspend fun getCurrentSemesterSync(): Semester? {
        return semesterDao.getCurrentSemesterSync()?.toDomain()
    }

    suspend fun getSemesterById(id: Long): Semester? {
        return semesterDao.getSemesterById(id)?.toDomain()
    }

    suspend fun insertSemester(semester: Semester): Long {
        return semesterDao.insertSemester(SemesterEntity.fromDomain(semester))
    }

    suspend fun updateSemester(semester: Semester) {
        semesterDao.updateSemester(SemesterEntity.fromDomain(semester))
    }

    suspend fun updateScheduleProfileIfCompatible(
        semesterId: Long,
        campus: CampusType,
        scheduleProfile: ScheduleProfile,
        maxSection: Int
    ): Int = semesterDao.updateScheduleProfileIfCompatible(
        semesterId = semesterId,
        campus = campus.name,
        scheduleProfile = scheduleProfile.name,
        maxSection = maxSection
    )

    suspend fun setActiveSemester(id: Long) {
        semesterDao.setActiveSemester(id)
    }

    suspend fun deleteSemester(semester: Semester) {
        semesterDao.deleteSemester(SemesterEntity.fromDomain(semester))
    }
}
