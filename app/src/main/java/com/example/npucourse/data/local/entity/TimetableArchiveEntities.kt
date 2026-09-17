package com.example.npucourse.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "timetable_import_records",
    foreignKeys = [
        ForeignKey(
            entity = SemesterEntity::class,
            parentColumns = ["id"],
            childColumns = ["semesterId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class TimetableImportRecordEntity(
    @PrimaryKey val semesterId: Long,
    val payloadJson: String,
    val updatedAtMillis: Long
)

@Entity(
    tableName = "timetable_archives",
    indices = [
        Index(value = ["createdAtMillis"]),
        Index(value = ["expiresAtMillis"])
    ]
)
data class TimetableArchiveEntity(
    @PrimaryKey val id: String,
    val semesterName: String,
    val reason: String,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
    val snapshotJson: String,
    val restoredSemesterId: Long? = null
)

/** Metadata projection keeps large snapshot payloads out of the recovery list. */
data class TimetableArchiveSummary(
    val id: String,
    val semesterName: String,
    val reason: String,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
    val restoredSemesterId: Long?
)
