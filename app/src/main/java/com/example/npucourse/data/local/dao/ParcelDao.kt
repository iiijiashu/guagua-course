package com.example.npucourse.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelEventEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ParcelDao {

    @Query("SELECT * FROM parcels WHERE isArchived = 0 ORDER BY updatedAtMillis DESC")
    fun observeActive(): Flow<List<ParcelEntity>>

    @Query("SELECT DISTINCT pickupCode FROM parcels WHERE isArchived = 0 AND status = '已到站' AND pickupCode IS NOT NULL AND pickupCode != ''")
    suspend fun knownPickupCodes(): List<String>

    @Query("SELECT * FROM parcels WHERE isArchived = 0 AND (status = '已到站' OR (status = '已取件' AND arrivedAtMillis >= :since))")
    suspend fun activeAndRecentParcels(since: Long): List<ParcelEntity>

    @Query("SELECT * FROM parcels ORDER BY isArchived, updatedAtMillis DESC")
    fun observeAll(): Flow<List<ParcelEntity>>

    @Query("SELECT * FROM parcels WHERE id = :id LIMIT 1")
    fun observeById(id: Long): Flow<ParcelEntity?>

    @Query("SELECT * FROM parcels WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): ParcelEntity?

    @Query("SELECT * FROM parcels WHERE isArchived = 0 AND status = '已到站' ORDER BY arrivedAtMillis DESC, id DESC")
    fun observeActionable(): Flow<List<ParcelEntity>>

    @Query("SELECT * FROM parcels WHERE trackingNumber = :trackingNumber LIMIT 1")
    suspend fun findByTrackingNumber(trackingNumber: String): ParcelEntity?

    @Query("SELECT * FROM parcels WHERE trackingNumber = :trackingNumber LIMIT 1")
    fun observeByTrackingNumber(trackingNumber: String): Flow<ParcelEntity?>

    @Upsert
    suspend fun upsert(parcel: ParcelEntity): Long

    @Query("""
        SELECT * FROM parcels WHERE isArchived = 0 AND status IN ('已到站', '已取件')
        AND pickupCode = :code AND stationName = :station AND arrivedAtMillis >= :since
    """)
    suspend fun findRecentPickups(code: String, station: String, since: Long): List<ParcelEntity>

    @Query("UPDATE parcels SET status = '已取件', lastSource = 'MANUAL', pickedAtMillis = :now, updatedAtMillis = :now WHERE id = :id AND status = '已到站' AND isArchived = 0")
    suspend fun markPicked(id: Long, now: Long): Int

    @Query("""
        UPDATE parcels SET status = '已到站', lastSource = 'MANUAL', isArchived = 0, pickedAtMillis = 0,
            pickupObservedAtMillis = :now, updatedAtMillis = :now
        WHERE id = :id AND (status != '已到站' OR isArchived = 1)
            AND (:pickedAt IS NULL OR (status = '已取件' AND lastSource = 'MANUAL' AND pickedAtMillis = :pickedAt))
    """)
    suspend fun restorePickup(id: Long, pickedAt: Long?, now: Long): Int

    @Query("""
        UPDATE parcels SET latestRemark = :remark, pickupCode = :code, stationName = :station,
            updatedAtMillis = :now, lastSource = 'MANUAL',
            status = CASE WHEN status = '未知' AND isArchived = 0 AND :code IS NOT NULL THEN '已到站' ELSE status END,
            pickupObservedAtMillis = CASE WHEN status = '未知' AND isArchived = 0 AND :code IS NOT NULL
                THEN :now ELSE pickupObservedAtMillis END,
            arrivedAtMillis = CASE WHEN status = '未知' AND isArchived = 0 AND :code IS NOT NULL AND arrivedAtMillis = 0
                THEN :now ELSE arrivedAtMillis END
        WHERE id = :id
    """)
    suspend fun updateDetails(id: Long, remark: String?, code: String?, station: String?, now: Long): Int

    @Query("UPDATE parcels SET isArchived = 1, updatedAtMillis = :now WHERE id = :id AND status != '已到站'")
    suspend fun archiveById(id: Long, now: Long): Int

    @Query("DELETE FROM parcels WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM parcel_events WHERE trackingNumber = :trackingNumber")
    suspend fun deleteEventsByTracking(trackingNumber: String)

    // 轨迹

    @Query("SELECT * FROM parcel_events WHERE trackingNumber = :trackingNumber ORDER BY happenedAtMillis DESC")
    suspend fun events(trackingNumber: String): List<ParcelEventEntity>

    @Query("SELECT * FROM parcel_events WHERE trackingNumber = :trackingNumber ORDER BY happenedAtMillis DESC")
    fun observeEvents(trackingNumber: String): Flow<List<ParcelEventEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEvents(events: List<ParcelEventEntity>)

    @Query("SELECT COUNT(*) FROM parcel_events WHERE trackingNumber = :trackingNumber")
    suspend fun eventCount(trackingNumber: String): Int
}
