package com.example.npucourse.data.local.dao

import androidx.room.*
import com.example.npucourse.data.local.entity.CourseEntity
import com.example.npucourse.data.local.entity.SemesterEntity
import com.example.npucourse.domain.importer.CourseImportPlanner
import com.example.npucourse.domain.importer.CourseImportDiff
import com.example.npucourse.domain.importer.CourseImportResolution
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.SectionTime
import com.example.npucourse.domain.schedule.CourseEditScope
import com.example.npucourse.domain.schedule.ScopedCourseEditPlanner
import com.example.npucourse.data.local.entity.CourseOverrideEntity
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.Flow

@Dao
interface SemesterDao {
    @Query("SELECT COUNT(*) FROM semesters")
    suspend fun countSemesters(): Int

    @Query("SELECT * FROM semesters ORDER BY id DESC")
    fun getAllSemesters(): Flow<List<SemesterEntity>>

    @Query("SELECT * FROM semesters WHERE isCurrent = 1 LIMIT 1")
    fun getCurrentSemester(): Flow<SemesterEntity?>

    @Query("SELECT * FROM semesters WHERE isCurrent = 1 LIMIT 1")
    suspend fun getCurrentSemesterSync(): SemesterEntity?

    @Query("SELECT * FROM semesters WHERE id = :id LIMIT 1")
    suspend fun getSemesterById(id: Long): SemesterEntity?

    @Query("SELECT * FROM semesters ORDER BY id DESC LIMIT 1")
    suspend fun getLatestSemesterSync(): SemesterEntity?

    @Query("SELECT * FROM semesters WHERE id = :id LIMIT 1")
    fun observeSemester(id: Long): Flow<SemesterEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSemester(semester: SemesterEntity): Long

    @Update
    suspend fun updateSemester(semester: SemesterEntity)

    @Query("UPDATE semesters SET isCurrent = CASE WHEN id = :selectedId THEN 1 ELSE 0 END WHERE EXISTS (SELECT 1 FROM semesters WHERE id = :selectedId)")
    suspend fun setActiveSemester(selectedId: Long)

    @Query("UPDATE semesters SET customSchedule = :json, scheduleProfile = 'CUSTOM' WHERE id = :semesterId")
    suspend fun writeCustomSchedule(semesterId: Long, json: String)

    @Transaction
    suspend fun updateCustomSchedule(semesterId: Long, clock: List<SectionTime>) {
        requireNotNull(getSemesterById(semesterId)) { "学期不存在" }
        require(ScheduleConfig.validateCustomSchedule(clock) == null) { "作息时间无效" }
        require(countCoursesBeyondSection(semesterId, clock.size) + countOverridesBeyondSection(semesterId, clock.size) == 0) {
            "现有课程或调课使用了更大的节次，请先调整这些课程"
        }
        writeCustomSchedule(semesterId, Json.encodeToString(clock))
    }

    @Query(
        "SELECT COUNT(*) FROM courses " +
            "WHERE semesterId = :semesterId AND " +
            "(startSection > :maxSection OR endSection > :maxSection)"
    )
    suspend fun countCoursesBeyondSection(semesterId: Long, maxSection: Int): Int

    @Query(
        "SELECT COUNT(*) FROM course_overrides AS courseOverride " +
            "INNER JOIN courses AS course ON course.id = courseOverride.courseId " +
            "WHERE course.semesterId = :semesterId AND courseOverride.isCancelled = 0 AND " +
            "(courseOverride.targetStartSection > :maxSection OR " +
            "courseOverride.targetEndSection > :maxSection)"
    )
    suspend fun countOverridesBeyondSection(semesterId: Long, maxSection: Int): Int

    @Query(
        "UPDATE semesters SET campus = :campus, scheduleProfile = :scheduleProfile " +
            "WHERE id = :semesterId"
    )
    suspend fun updateScheduleProfile(
        semesterId: Long,
        campus: String,
        scheduleProfile: String
    )

    /** Checks all semester occurrences and updates the profile in one database transaction. */
    @Transaction
    suspend fun updateScheduleProfileIfCompatible(
        semesterId: Long,
        campus: String,
        scheduleProfile: String,
        maxSection: Int
    ): Int {
        val incompatibleCount = countCoursesBeyondSection(semesterId, maxSection) +
            countOverridesBeyondSection(semesterId, maxSection)
        if (incompatibleCount == 0) {
            updateScheduleProfile(semesterId, campus, scheduleProfile)
        }
        return incompatibleCount
    }

    @Delete
    suspend fun deleteSemester(semester: SemesterEntity)
}

@Dao
interface CourseDao {
    @Query("SELECT * FROM course_overrides WHERE courseId = :courseId ORDER BY id")
    suspend fun getCourseOverrides(courseId: Long): List<CourseOverrideEntity>
    @Query("SELECT course_overrides.* FROM course_overrides INNER JOIN courses ON courses.id = course_overrides.courseId WHERE courses.semesterId = :semesterId ORDER BY course_overrides.id")
    suspend fun getImportOverrides(semesterId: Long): List<CourseOverrideEntity>

    @Query("DELETE FROM course_overrides WHERE courseId IN (:courseIds)")
    suspend fun clearImportedOverrides(courseIds: List<Long>)
    @Query("DELETE FROM course_overrides WHERE courseId = :courseId AND week IN (:weeks)")
    suspend fun deleteOverridesForWeeks(courseId: Long, weeks: List<Int>)

    @Insert
    suspend fun insertEditorOverrides(overrides: List<CourseOverrideEntity>)

    @Transaction
    suspend fun applyScopedEdit(original: Course, edited: Course, scope: CourseEditScope, week: Int, totalWeeks: Int) {
        check(getCourseById(original.id)?.toDomain() == original) { "课程已更新，请重新打开后修改" }
        val plan = ScopedCourseEditPlanner.plan(original, edited, scope, week, totalWeeks,
            getCourseOverrides(original.id).map { it.toDomain() })
        updateCourse(CourseEntity.fromDomain(plan.course))
        deleteOverridesForWeeks(original.id, plan.replaceWeeks.toList())
        if (plan.overrides.isNotEmpty()) insertEditorOverrides(plan.overrides.map(CourseOverrideEntity::fromDomain))
    }
    @Query("SELECT COUNT(*) FROM courses")
    suspend fun countCourses(): Int

    @Query("SELECT COUNT(*) FROM courses")
    fun observeCourseCount(): Flow<Int>

    @Query("SELECT * FROM courses WHERE semesterId = :semesterId ORDER BY weekday ASC, startSection ASC")
    fun getCoursesBySemester(semesterId: Long): Flow<List<CourseEntity>>

    @Query("SELECT * FROM courses WHERE semesterId = :semesterId ORDER BY weekday ASC, startSection ASC")
    suspend fun getCoursesBySemesterSync(semesterId: Long): List<CourseEntity>

    @Query("SELECT * FROM courses WHERE id = :id LIMIT 1")
    suspend fun getCourseById(id: Long): CourseEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCourse(course: CourseEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCourses(courses: List<CourseEntity>)

    @Update
    suspend fun updateCourses(courses: List<CourseEntity>)

    @Delete
    suspend fun deleteCourses(courses: List<CourseEntity>)

    @Update
    suspend fun updateCourse(course: CourseEntity)

    @Delete
    suspend fun deleteCourse(course: CourseEntity)

    @Query("DELETE FROM courses WHERE semesterId = :semesterId")
    suspend fun deleteCoursesBySemester(semesterId: Long)

    /**
     * Reconciles one semester atomically. Matching meetings keep their primary keys so
     * per-occurrence overrides are not cascade-deleted during a normal refresh.
     */
    @Transaction
    suspend fun replaceCoursesBySemester(
        semesterId: Long,
        incomingCourses: List<CourseEntity>,
        resolutions: Map<Long, CourseImportResolution> = emptyMap(),
        expectedDiff: CourseImportDiff? = null
    ) {
        val existingEntities = getCoursesBySemesterSync(semesterId)
        val plan = CourseImportPlanner.plan(
            existingCourses = existingEntities.map(CourseEntity::toDomain),
            incomingCourses = incomingCourses.map(CourseEntity::toDomain),
            semesterId = semesterId,
            resolutions = resolutions
        )
        val actualDiff = plan.diff.copy(existingOverrides = getImportOverrides(semesterId).map { it.toDomain() })
        check(expectedDiff == null || actualDiff == expectedDiff) { "课表或调课已变化，请重新预览后导入" }
        if (plan.clearOverrideCourseIds.isNotEmpty()) clearImportedOverrides(plan.clearOverrideCourseIds.toList())
        val reconciled = plan.reconciledCourses.map(CourseEntity::fromDomain)
        val removed = existingEntities.filter { it.id in plan.removedCourseIds }

        if (removed.isNotEmpty()) {
            deleteCourses(removed)
        }
        val updates = reconciled.filter { it.id != 0L }
        if (updates.isNotEmpty()) {
            updateCourses(updates)
        }
        val inserts = reconciled.filter { it.id == 0L }
        if (inserts.isNotEmpty()) {
            insertCourses(inserts)
        }
    }
}
