package com.example.npucourse.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

@Entity(
    tableName = "classroom_inventory",
    primaryKeys = ["roomKey"],
    indices = [
        Index(value = ["campus", "buildingName"]),
        Index(value = ["campus", "roomName"])
    ]
)
data class ClassroomInventoryEntity(
    val roomKey: String,
    val campus: String,
    val buildingCode: String,
    val buildingName: String,
    val roomCode: String,
    val roomName: String,
    val sourceKind: String,
    val lastSeenAtMillis: Long
)

@Entity(
    tableName = "classroom_occupancy_snapshots",
    primaryKeys = ["snapshotId"],
    indices = [Index(value = ["semesterKey", "campus", "fetchedAtMillis"])]
)
data class ClassroomOccupancySnapshotEntity(
    val snapshotId: String,
    val semesterKey: String,
    val semesterLabel: String,
    val campus: String,
    val sourceKind: String,
    val coverageKind: String,
    val coverageBuilding: String?,
    val isComplete: Boolean,
    val fetchedAtMillis: Long,
    val roomCount: Int,
    val occupancyCount: Int
)

@Entity(
    tableName = "classroom_snapshot_rooms",
    primaryKeys = ["snapshotId", "roomKey"],
    foreignKeys = [
        ForeignKey(
            entity = ClassroomOccupancySnapshotEntity::class,
            parentColumns = ["snapshotId"],
            childColumns = ["snapshotId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ClassroomInventoryEntity::class,
            parentColumns = ["roomKey"],
            childColumns = ["roomKey"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["roomKey"])]
)
data class ClassroomSnapshotRoomEntity(
    val snapshotId: String,
    val roomKey: String
)

@Entity(
    tableName = "classroom_occupancies",
    primaryKeys = ["snapshotId", "roomKey", "week", "weekday"],
    foreignKeys = [
        ForeignKey(
            entity = ClassroomOccupancySnapshotEntity::class,
            parentColumns = ["snapshotId"],
            childColumns = ["snapshotId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ClassroomInventoryEntity::class,
            parentColumns = ["roomKey"],
            childColumns = ["roomKey"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["snapshotId", "week", "weekday"]),
        Index(value = ["roomKey", "week", "weekday"])
    ]
)
data class ClassroomOccupancyEntity(
    val snapshotId: String,
    val roomKey: String,
    val week: Int,
    val weekday: Int,
    val occupiedSectionsMask: Int,
    val occupiedDetailsJson: String
)

@Entity(
    tableName = "classroom_sync_metadata",
    primaryKeys = ["semesterKey", "campus"],
    indices = [Index(value = ["lastSuccessAtMillis"])]
)
data class ClassroomSyncMetadataEntity(
    val semesterKey: String,
    val campus: String,
    val lastAttemptAtMillis: Long,
    val lastSuccessAtMillis: Long?,
    val lastSuccessfulSnapshotId: String?,
    val lastSourceKind: String?,
    val authState: String,
    val lastErrorCode: String?,
    val lastErrorMessage: String?
)
