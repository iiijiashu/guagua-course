package com.example.npucourse.data.local.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.example.npucourse.data.local.entity.ClassroomInventoryEntity
import com.example.npucourse.data.local.entity.ClassroomOccupancyEntity
import com.example.npucourse.data.local.entity.ClassroomOccupancySnapshotEntity
import com.example.npucourse.data.local.entity.ClassroomSyncMetadataEntity
import com.example.npucourse.data.local.entity.ClassroomSnapshotRoomEntity
import kotlinx.coroutines.flow.Flow

data class ClassroomAvailabilityRow(
    @Embedded val room: ClassroomInventoryEntity,
    val occupiedSectionsMask: Int?,
    val occupiedDetailsJson: String?,
    val snapshotId: String?,
    val snapshotSourceKind: String?,
    val coverageKind: String?,
    val coverageBuilding: String?,
    val snapshotIsComplete: Boolean?,
    val fetchedAtMillis: Long?,
    val observedRoomKey: String?
)

@Dao
interface ClassroomDao {
    @Query(
        """
        SELECT inventory.*,
               occupancy.occupiedSectionsMask AS occupiedSectionsMask,
               occupancy.occupiedDetailsJson AS occupiedDetailsJson,
               snapshot.snapshotId AS snapshotId,
               snapshot.sourceKind AS snapshotSourceKind,
               snapshot.coverageKind AS coverageKind,
               snapshot.coverageBuilding AS coverageBuilding,
               snapshot.isComplete AS snapshotIsComplete,
               snapshot.fetchedAtMillis AS fetchedAtMillis,
               snapshotRoom.roomKey AS observedRoomKey
        FROM classroom_inventory AS inventory
        LEFT JOIN classroom_sync_metadata AS metadata
          ON metadata.semesterKey = :semesterKey AND metadata.campus = :campus
        LEFT JOIN classroom_occupancy_snapshots AS snapshot
          ON snapshot.snapshotId = metadata.lastSuccessfulSnapshotId
        LEFT JOIN classroom_snapshot_rooms AS snapshotRoom
          ON snapshotRoom.snapshotId = snapshot.snapshotId
         AND snapshotRoom.roomKey = inventory.roomKey
        LEFT JOIN classroom_occupancies AS occupancy
          ON occupancy.snapshotId = snapshot.snapshotId
         AND occupancy.roomKey = inventory.roomKey
         AND occupancy.week = :week
         AND occupancy.weekday = :weekday
        WHERE inventory.campus = :campus
          AND (:buildingName IS NULL OR inventory.buildingName = :buildingName)
        ORDER BY inventory.buildingName, inventory.roomName
        LIMIT :limit
        """
    )
    fun observeAvailability(
        semesterKey: String,
        campus: String,
        week: Int,
        weekday: Int,
        buildingName: String?,
        limit: Int
    ): Flow<List<ClassroomAvailabilityRow>>

    @Query(
        "SELECT * FROM classroom_sync_metadata " +
            "WHERE semesterKey = :semesterKey AND campus = :campus LIMIT 1"
    )
    fun observeSyncMetadata(
        semesterKey: String,
        campus: String
    ): Flow<ClassroomSyncMetadataEntity?>

    @Query(
        "SELECT * FROM classroom_sync_metadata " +
            "WHERE semesterKey = :semesterKey AND campus = :campus LIMIT 1"
    )
    suspend fun getSyncMetadata(
        semesterKey: String,
        campus: String
    ): ClassroomSyncMetadataEntity?

    @Query(
        "SELECT DISTINCT buildingName FROM classroom_inventory " +
            "WHERE campus = :campus ORDER BY buildingName LIMIT :limit"
    )
    fun observeBuildings(campus: String, limit: Int): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM classroom_inventory WHERE campus = :campus")
    suspend fun countInventory(campus: String): Int

    @Upsert
    suspend fun upsertInventory(rooms: List<ClassroomInventoryEntity>)

    @Upsert
    suspend fun upsertSyncMetadata(metadata: ClassroomSyncMetadataEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSnapshot(snapshot: ClassroomOccupancySnapshotEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertOccupancies(occupancies: List<ClassroomOccupancyEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSnapshotRooms(rooms: List<ClassroomSnapshotRoomEntity>)

    @Query(
        """
        DELETE FROM classroom_occupancy_snapshots
        WHERE semesterKey = :semesterKey AND campus = :campus
          AND snapshotId != COALESCE(
              (SELECT lastSuccessfulSnapshotId FROM classroom_sync_metadata
               WHERE semesterKey = :semesterKey AND campus = :campus),
              ''
          )
          AND snapshotId NOT IN (
              SELECT snapshotId FROM classroom_occupancy_snapshots
              WHERE semesterKey = :semesterKey AND campus = :campus
              ORDER BY fetchedAtMillis DESC, snapshotId DESC
              LIMIT :keepCount
          )
        """
    )
    suspend fun pruneOldSnapshots(semesterKey: String, campus: String, keepCount: Int)

    @Transaction
    suspend fun storeSuccessfulSnapshot(
        rooms: List<ClassroomInventoryEntity>,
        snapshot: ClassroomOccupancySnapshotEntity,
        snapshotRooms: List<ClassroomSnapshotRoomEntity>,
        occupancies: List<ClassroomOccupancyEntity>,
        metadata: ClassroomSyncMetadataEntity,
        keepSnapshotCount: Int = 2
    ) {
        rooms.chunked(SQLITE_SAFE_BATCH_SIZE).forEach { upsertInventory(it) }
        insertSnapshot(snapshot)
        snapshotRooms.chunked(SQLITE_SAFE_BATCH_SIZE).forEach { insertSnapshotRooms(it) }
        occupancies.chunked(SQLITE_SAFE_BATCH_SIZE).forEach { insertOccupancies(it) }
        upsertSyncMetadata(metadata)
        pruneOldSnapshots(snapshot.semesterKey, snapshot.campus, keepSnapshotCount)
    }

    companion object {
        /** Leaves headroom below SQLite's common 999 bind-parameter limit. */
        const val SQLITE_SAFE_BATCH_SIZE = 100
    }
}
