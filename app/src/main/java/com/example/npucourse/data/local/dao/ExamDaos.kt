package com.example.npucourse.data.local.dao

import androidx.room.*
import com.example.npucourse.data.local.entity.CourseOverrideEntity
import com.example.npucourse.data.local.entity.ExamEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ExamDao {
    @Query("SELECT EXISTS(SELECT 1 FROM exams)")
    fun hasAnyExam(): Flow<Boolean>

    @Query("SELECT * FROM exams WHERE semesterId = :semesterId ORDER BY examDate ASC, startTime ASC")
    fun getExamsBySemester(semesterId: Long): Flow<List<ExamEntity>>

    @Query("SELECT * FROM exams WHERE semesterId = :semesterId ORDER BY examDate ASC, startTime ASC")
    suspend fun getExamsBySemesterSync(semesterId: Long): List<ExamEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExams(exams: List<ExamEntity>)

    @Transaction
    suspend fun applyOfficialUpsertsAtomically(
        semesterId: Long,
        expectedSnapshot: List<ExamEntity>,
        upserts: List<ExamEntity>
    ): Boolean {
        val current = getExamsBySemesterSync(semesterId)
        if (current != expectedSnapshot) return false
        insertExams(upserts)
        return true
    }

    @Transaction
    suspend fun deleteMissingOfficialAtomically(
        semesterId: Long,
        expectedMissing: List<ExamEntity>,
        officialSourceNote: String
    ): Int {
        val byId = getExamsBySemesterSync(semesterId).associateBy { it.id }
        var deleted = 0
        for (target in expectedMissing) {
            val live = byId[target.id] ?: continue
            if (live == target && live.note == officialSourceNote) {
                deleteExam(live)
                deleted++
            }
        }
        return deleted
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExam(exam: ExamEntity): Long

    @Delete
    suspend fun deleteExam(exam: ExamEntity)

    @Query("DELETE FROM exams WHERE semesterId = :semesterId")
    suspend fun deleteExamsBySemester(semesterId: Long)
}

@Dao
interface CourseOverrideDao {
    @Query("SELECT * FROM course_overrides WHERE courseId = :courseId")
    fun getOverridesForCourse(courseId: Long): Flow<List<CourseOverrideEntity>>

    @Query("SELECT * FROM course_overrides WHERE courseId = :courseId AND week = :week LIMIT 1")
    suspend fun getOverride(courseId: Long, week: Int): CourseOverrideEntity?

    @Query(
        "SELECT courseOverride.* FROM course_overrides AS courseOverride " +
            "INNER JOIN courses AS course ON course.id = courseOverride.courseId " +
            "WHERE course.semesterId = :semesterId " +
            "ORDER BY courseOverride.courseId, courseOverride.week, courseOverride.id"
    )
    fun getOverridesForSemester(semesterId: Long): Flow<List<CourseOverrideEntity>>

    @Query(
        "SELECT courseOverride.* FROM course_overrides AS courseOverride " +
            "INNER JOIN courses AS course ON course.id = courseOverride.courseId " +
            "WHERE course.semesterId = :semesterId " +
            "ORDER BY courseOverride.courseId, courseOverride.week, courseOverride.id"
    )
    suspend fun getOverridesForSemesterSync(semesterId: Long): List<CourseOverrideEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setOverride(override: CourseOverrideEntity): Long

    @Delete
    suspend fun deleteOverride(override: CourseOverrideEntity)

    @Query("DELETE FROM course_overrides WHERE courseId = :courseId AND week = :week")
    suspend fun deleteOverride(courseId: Long, week: Int)
}
