package com.example.npucourse.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo
import com.example.npucourse.domain.model.SectionTime
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.WeekMode

@Entity(
    tableName = "semesters",
    indices = [Index(value = ["isCurrent"])]
)
data class SemesterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val startMillis: Long,
    val campus: String = CampusType.CHANG_AN.name,
    val scheduleProfile: String = ScheduleProfile.CHANG_AN_OFFICIAL_13.name,
    val totalWeeks: Int = 20,
    val isCurrent: Boolean = true,
    @ColumnInfo(defaultValue = "'[]'") val customSchedule: String = "[]",
    @ColumnInfo(defaultValue = "'nwpu'") val schoolId: String = "nwpu",
    @ColumnInfo(defaultValue = "''") val className: String = ""
) {
    fun toDomain(): Semester = Semester(
        id = id,
        name = name,
        startMillis = startMillis,
        campus = parsedCampus(),
        scheduleProfile = runCatching { ScheduleProfile.valueOf(scheduleProfile) }
            .getOrElse { ScheduleProfile.legacyCompatibleFor(parsedCampus()) },
        totalWeeks = totalWeeks,
        isCurrent = isCurrent,
        customSchedule = Json.decodeFromString<List<SectionTime>>(customSchedule),
        schoolId = schoolId,
        className = className
    )

    private fun parsedCampus(): CampusType =
        runCatching { CampusType.valueOf(campus) }.getOrDefault(CampusType.CHANG_AN)

    companion object {
        fun fromDomain(domain: Semester): SemesterEntity = SemesterEntity(
            id = domain.id,
            name = domain.name,
            startMillis = domain.startMillis,
            campus = domain.campus.name,
            scheduleProfile = domain.scheduleProfile.name,
            totalWeeks = domain.totalWeeks,
            isCurrent = domain.isCurrent,
            customSchedule = Json.encodeToString(domain.customSchedule),
            schoolId = domain.schoolId,
            className = domain.className
        )
    }
}

@Entity(
    tableName = "courses",
    foreignKeys = [
        ForeignKey(
            entity = SemesterEntity::class,
            parentColumns = ["id"],
            childColumns = ["semesterId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["semesterId"]),
        Index(value = ["weekday", "startSection"])
    ]
)
data class CourseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val semesterId: Long,
    val name: String,
    val nameEn: String? = null,
    val room: String = "未填写",
    val teacher: String = "未填写",
    val weekday: Int,
    val startSection: Int,
    val endSection: Int,
    val startWeek: Int,
    val endWeek: Int,
    val weekMode: Int,
    val customWeeks: String = "",
    val colorHex: Long,
    val isLabBlock: Boolean = false,
    val credit: Float = 0f,
    val note: String = "",
    val startTime: String? = null,
    val endTime: String? = null,
    val sourceSnapshot: String? = null,
    @ColumnInfo(defaultValue = "0") val isLocallyModified: Boolean = false
) {
    fun toDomain(): Course = Course(
        id = id,
        semesterId = semesterId,
        name = name,
        nameEn = nameEn,
        room = room,
        teacher = teacher,
        weekday = weekday,
        startSection = startSection,
        endSection = endSection,
        startWeek = startWeek,
        endWeek = endWeek,
        weekMode = WeekMode.fromCode(weekMode),
        customWeeks = customWeeks.split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .toSet(),
        colorHex = colorHex,
        isLabBlock = isLabBlock,
        credit = credit,
        note = note,
        startTime = startTime,
        endTime = endTime,
        sourceSnapshot = sourceSnapshot,
        isLocallyModified = isLocallyModified
    )

    companion object {
        fun fromDomain(domain: Course): CourseEntity = CourseEntity(
            id = domain.id,
            semesterId = domain.semesterId,
            name = domain.name,
            nameEn = domain.nameEn,
            room = domain.room,
            teacher = domain.teacher,
            weekday = domain.weekday,
            startSection = domain.startSection,
            endSection = domain.endSection,
            startWeek = domain.startWeek,
            endWeek = domain.endWeek,
            weekMode = domain.weekMode.code,
            customWeeks = domain.customWeeks.joinToString(","),
            colorHex = domain.colorHex,
            isLabBlock = domain.isLabBlock,
            credit = domain.credit,
            note = domain.note,
            startTime = domain.startTime,
            endTime = domain.endTime,
            sourceSnapshot = domain.sourceSnapshot,
            isLocallyModified = domain.isLocallyModified
        )
    }
}
