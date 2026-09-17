package com.example.npucourse.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.npucourse.data.local.entity.TimetableArchiveEntity
import com.example.npucourse.data.local.entity.TimetableImportRecordEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TimetableArchiveDao {
    @Query("SELECT id, semesterName, reason, createdAtMillis, expiresAtMillis, restoredSemesterId FROM timetable_archives ORDER BY createdAtMillis DESC, id DESC")
    fun observeArchives(): Flow<List<com.example.npucourse.data.local.entity.TimetableArchiveSummary>>

    @Query("SELECT * FROM timetable_archives WHERE id = :archiveId LIMIT 1")
    suspend fun getArchive(archiveId: String): TimetableArchiveEntity?

    @Insert
    suspend fun insertArchive(archive: TimetableArchiveEntity)

    @Query(
        "UPDATE timetable_archives SET restoredSemesterId = :semesterId " +
            "WHERE id = :archiveId AND restoredSemesterId IS NULL"
    )
    suspend fun markRestored(archiveId: String, semesterId: Long): Int

    @Query("DELETE FROM timetable_archives WHERE id = :archiveId")
    suspend fun deleteArchive(archiveId: String): Int

    @Query("DELETE FROM timetable_archives WHERE expiresAtMillis <= :nowMillis")
    suspend fun deleteExpiredArchives(nowMillis: Long): Int

    @Query("SELECT * FROM timetable_import_records WHERE semesterId = :semesterId LIMIT 1")
    suspend fun getImportRecord(semesterId: Long): TimetableImportRecordEntity?

    @Query("SELECT * FROM timetable_import_records WHERE semesterId = :semesterId LIMIT 1")
    fun observeImportRecord(semesterId: Long): Flow<TimetableImportRecordEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertImportRecord(record: TimetableImportRecordEntity)
}
