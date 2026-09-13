package com.example.npucourse.data.local.dao

import androidx.room.*
import com.example.npucourse.data.local.entity.CourseEntity
import com.example.npucourse.data.local.entity.SemesterEntity
import com.example.npucourse.domain.importer.CourseImportPlanner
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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSemester(semester: SemesterEntity): Long

    @Update
    suspend fun updateSemester(semester: SemesterEntity)

    @Query("UPDATE semesters SET isCurrent = CASE WHEN id = :selectedId THEN 1 ELSE 0 END")
    suspend fun setActiveSemester(selectedId: Long)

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
    @Query("SELECT COUNT(*) FROM courses")
    suspend fun countCourses(): Int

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
        incomingCourses: List<CourseEntity>
    ) {
        val existingEntities = getCoursesBySemesterSync(semesterId)
        val plan = CourseImportPlanner.plan(
            existingCourses = existingEntities.map(CourseEntity::toDomain),
            incomingCourses = incomingCourses.map(CourseEntity::toDomain),
            semesterId = semesterId
        )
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
