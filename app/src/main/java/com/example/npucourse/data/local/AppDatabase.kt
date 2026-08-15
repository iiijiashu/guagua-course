package com.example.npucourse.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.npucourse.data.local.dao.CourseDao
import com.example.npucourse.data.local.dao.CourseOverrideDao
import com.example.npucourse.data.local.dao.ExamDao
import com.example.npucourse.data.local.dao.SemesterDao
import com.example.npucourse.data.local.entity.CourseEntity
import com.example.npucourse.data.local.entity.CourseOverrideEntity
import com.example.npucourse.data.local.entity.ExamEntity
import com.example.npucourse.data.local.entity.SemesterEntity

@Database(
    entities = [
        SemesterEntity::class,
        CourseEntity::class,
        ExamEntity::class,
        CourseOverrideEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun semesterDao(): SemesterDao
    abstract fun courseDao(): CourseDao
    abstract fun examDao(): ExamDao
    abstract fun courseOverrideDao(): CourseOverrideDao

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
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
