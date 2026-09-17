package com.example.npucourse.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Additive upgrade preserves existing timetable IDs, clock profiles and overrides. */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE semesters ADD COLUMN customSchedule TEXT NOT NULL DEFAULT '[]'")
        db.execSQL("ALTER TABLE courses ADD COLUMN startTime TEXT")
        db.execSQL("ALTER TABLE courses ADD COLUMN endTime TEXT")
        db.execSQL("ALTER TABLE courses ADD COLUMN sourceSnapshot TEXT")
        db.execSQL("ALTER TABLE courses ADD COLUMN isLocallyModified INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE course_overrides ADD COLUMN startTime TEXT")
        db.execSQL("ALTER TABLE course_overrides ADD COLUMN endTime TEXT")
        // Existing overrides already represent user decisions and must survive future imports.
        db.execSQL("UPDATE courses SET isLocallyModified = 1 WHERE id IN (SELECT courseId FROM course_overrides)")
    }
}
