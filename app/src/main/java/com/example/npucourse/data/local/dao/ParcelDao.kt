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

    @Query("SELECT * FROM parcels WHERE isArchived = 0 AND status IN ('已到站', '派送中') ORDER BY arrivedAtMillis DESC")
    fun observeActionable(): Flow<List<ParcelEntity>>

    @Query("SELECT * FROM parcels WHERE trackingNumber = :trackingNumber LIMIT 1")
    suspend fun findByTrackingNumber(trackingNumber: String): ParcelEntity?

    @Query("SELECT * FROM parcels WHERE trackingNumber = :trackingNumber LIMIT 1")
    fun observeByTrackingNumber(trackingNumber: String): Flow<ParcelEntity?>

    @Upsert
    suspend fun upsert(parcel: ParcelEntity): Long

    @Query("UPDATE parcels SET status = :status, pickupCode = :pickupCode, stationName = :stationName, updatedAtMillis = :updatedAtMillis WHERE trackingNumber = :trackingNumber")
    suspend fun updateStatus(trackingNumber: String, status: String, pickupCode: String?, stationName: String?, updatedAtMillis: Long)

    @Query("UPDATE parcels SET isArchived = :archived WHERE trackingNumber = :trackingNumber")
    suspend fun setArchived(trackingNumber: String, archived: Boolean)

    @Query("DELETE FROM parcels WHERE trackingNumber = :trackingNumber")
    suspend fun delete(trackingNumber: String)

    @Query("SELECT COUNT(*) FROM parcels WHERE isArchived = 0 AND status IN ('已到站', '派送中')")
    fun observeActionableCount(): Flow<Int>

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
