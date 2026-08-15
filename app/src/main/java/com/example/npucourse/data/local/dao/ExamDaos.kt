package com.example.npucourse.data.local.dao

import androidx.room.*
import com.example.npucourse.data.local.entity.CourseOverrideEntity
import com.example.npucourse.data.local.entity.ExamEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ExamDao {
    @Query("SELECT * FROM exams WHERE semesterId = :semesterId ORDER BY examDate ASC, startTime ASC")
    fun getExamsBySemester(semesterId: Long): Flow<List<ExamEntity>>

    @Query("SELECT * FROM exams WHERE semesterId = :semesterId ORDER BY examDate ASC, startTime ASC")
    suspend fun getExamsBySemesterSync(semesterId: Long): List<ExamEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExams(exams: List<ExamEntity>)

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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setOverride(override: CourseOverrideEntity): Long

    @Delete
    suspend fun deleteOverride(override: CourseOverrideEntity)

    @Query("DELETE FROM course_overrides WHERE courseId = :courseId AND week = :week")
    suspend fun deleteOverride(courseId: Long, week: Int)
}
