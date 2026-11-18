package com.example.npucourse.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.npucourse.data.local.dao.CourseDao
import com.example.npucourse.data.local.dao.CourseOverrideDao
import com.example.npucourse.data.local.dao.ClassroomDao
import com.example.npucourse.data.local.dao.ExamDao
import com.example.npucourse.data.local.dao.SemesterDao
import com.example.npucourse.data.local.dao.TimetableArchiveDao
import com.example.npucourse.data.local.entity.CourseEntity
import com.example.npucourse.data.local.entity.CourseOverrideEntity
import com.example.npucourse.data.local.entity.ClassroomInventoryEntity
import com.example.npucourse.data.local.entity.ClassroomOccupancyEntity
import com.example.npucourse.data.local.entity.ClassroomOccupancySnapshotEntity
import com.example.npucourse.data.local.entity.ClassroomSyncMetadataEntity
import com.example.npucourse.data.local.entity.ClassroomSnapshotRoomEntity
import com.example.npucourse.data.local.entity.ExamEntity
import com.example.npucourse.data.local.entity.SemesterEntity
import com.example.npucourse.data.local.entity.TimetableArchiveEntity
import com.example.npucourse.data.local.entity.TimetableImportRecordEntity

@Database(
    entities = [
        SemesterEntity::class,
        CourseEntity::class,
        ExamEntity::class,
        CourseOverrideEntity::class,
        ClassroomInventoryEntity::class,
        ClassroomOccupancySnapshotEntity::class,
        ClassroomSnapshotRoomEntity::class,
        ClassroomOccupancyEntity::class,
        ClassroomSyncMetadataEntity::class,
        TimetableImportRecordEntity::class,
        TimetableArchiveEntity::class,
        com.example.npucourse.data.local.entity.ParcelEntity::class,
        com.example.npucourse.data.local.entity.ParcelEventEntity::class
    ],
    version = 11,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun semesterDao(): SemesterDao
    abstract fun courseDao(): CourseDao
    abstract fun examDao(): ExamDao
    abstract fun courseOverrideDao(): CourseOverrideDao
    abstract fun classroomDao(): ClassroomDao
    abstract fun timetableArchiveDao(): TimetableArchiveDao
    abstract fun parcelDao(): com.example.npucourse.data.local.dao.ParcelDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "npucourse_pro.db"
                )
                    .addMigrations(
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11
                    )
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
