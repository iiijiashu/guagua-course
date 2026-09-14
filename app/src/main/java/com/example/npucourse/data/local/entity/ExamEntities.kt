package com.example.npucourse.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.Exam

@Entity(
    tableName = "exams",
    foreignKeys = [
        ForeignKey(
            entity = SemesterEntity::class,
            parentColumns = ["id"],
            childColumns = ["semesterId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["semesterId"])]
)
data class ExamEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val semesterId: Long,
    val courseName: String,
    val room: String,
    val seatNumber: String = "",
    val examDate: String,
    val startTime: String,
    val endTime: String,
    val note: String = ""
) {
    fun toDomain(): Exam = Exam(
        id = id,
        semesterId = semesterId,
        courseName = courseName,
        room = room,
        seatNumber = seatNumber,
        examDate = examDate,
        startTime = startTime,
        endTime = endTime,
        note = note
    )

    companion object {
        fun fromDomain(domain: Exam): ExamEntity = ExamEntity(
            id = domain.id,
            semesterId = domain.semesterId,
            courseName = domain.courseName,
            room = domain.room,
            seatNumber = domain.seatNumber,
            examDate = domain.examDate,
            startTime = domain.startTime,
            endTime = domain.endTime,
            note = domain.note
        )
    }
}

@Entity(
    tableName = "course_overrides",
    foreignKeys = [
        ForeignKey(
            entity = CourseEntity::class,
            parentColumns = ["id"],
            childColumns = ["courseId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["courseId", "week"])]
)
data class CourseOverrideEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val courseId: Long,
    val week: Int,
    val targetDay: Int,
    val targetStartSection: Int,
    val targetEndSection: Int,
    val targetRoom: String?,
    val isCancelled: Boolean = false,
    val startTime: String? = null,
    val endTime: String? = null
) {
    fun toDomain(): CourseOverride = CourseOverride(
        id = id,
        courseId = courseId,
        week = week,
        targetDay = targetDay,
        targetStartSection = targetStartSection,
        targetEndSection = targetEndSection,
        targetRoom = targetRoom,
        isCancelled = isCancelled,
        startTime = startTime,
        endTime = endTime
    )

    companion object {
        fun fromDomain(domain: CourseOverride): CourseOverrideEntity = CourseOverrideEntity(
            id = domain.id,
            courseId = domain.courseId,
            week = domain.week,
            targetDay = domain.targetDay,
            targetStartSection = domain.targetStartSection,
            targetEndSection = domain.targetEndSection,
            targetRoom = domain.targetRoom,
            isCancelled = domain.isCancelled,
            startTime = domain.startTime,
            endTime = domain.endTime
        )
    }
}
