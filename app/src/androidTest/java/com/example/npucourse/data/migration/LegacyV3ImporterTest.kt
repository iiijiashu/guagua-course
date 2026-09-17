package com.example.npucourse.data.migration

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.data.local.AppDatabase
import com.example.npucourse.domain.model.ScheduleProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LegacyV3ImporterTest {

    @Test
    fun importsSynthetic201DatabaseWithoutDeletingSource() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.deleteDatabase(LEGACY_DATABASE)
        createLegacyDatabase(context)
        val target = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()

        try {
            val result = LegacyV3Importer.importIfNeeded(context, target)

            assertEquals(LegacyV3MigrationOutcome.IMPORTED, result.outcome)
            assertEquals(1, result.importedSemesters)
            assertEquals(1, result.importedCourses)
            val semester = target.semesterDao().getCurrentSemesterSync()?.toDomain()
            assertEquals(ScheduleProfile.CHANG_AN_OFFICIAL_13, semester?.scheduleProfile)
            val course = target.courseDao().getCoursesBySemesterSync(1).single().toDomain()
            assertEquals(10L, course.id)
            assertEquals(13, course.startSection)
            assertEquals(0xFFFF0080L, course.colorHex)
            assertTrue(context.getDatabasePath(LEGACY_DATABASE).isFile)
            SQLiteDatabase.openDatabase(
                context.getDatabasePath(LEGACY_DATABASE).absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { source ->
                source.rawQuery("SELECT COUNT(*) FROM courses", null).use { cursor ->
                    cursor.moveToFirst()
                    assertEquals(1, cursor.getInt(0))
                }
            }
        } finally {
            target.close()
            context.deleteDatabase(LEGACY_DATABASE)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    @Test
    fun usesMigratedActiveSemesterInsteadOfNewestCreatedSemester() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.deleteDatabase(LEGACY_DATABASE)
        createLegacyDatabase(context, includeNewerSemester = true)
        val target = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()

        try {
            val result = LegacyV3Importer.importIfNeeded(
                context = context,
                target = target,
                preferredActiveSemesterId = 1L
            )

            assertEquals(LegacyV3MigrationOutcome.IMPORTED, result.outcome)
            assertEquals(1L, target.semesterDao().getCurrentSemesterSync()?.id)
        } finally {
            target.close()
            context.deleteDatabase(LEGACY_DATABASE)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    private fun createLegacyDatabase(context: Context, includeNewerSemester: Boolean = false) {
        val databaseFile = context.getDatabasePath(LEGACY_DATABASE)
        databaseFile.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(databaseFile, null).use { database ->
            database.execSQL(
                """
                CREATE TABLE semesters(
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    name TEXT NOT NULL,
                    startMillis INTEGER NOT NULL,
                    campus TEXT NOT NULL,
                    createdAt INTEGER NOT NULL
                )
                """.trimIndent()
            )
            if (includeNewerSemester) {
                database.execSQL(
                    """
                    INSERT INTO semesters(id,name,startMillis,campus,createdAt)
                    VALUES(2,'较新但未选中的学期',1790000000000,'YOUYI',1790000000000)
                    """.trimIndent()
                )
            }
            database.execSQL(
                """
                CREATE TABLE courses(
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    name TEXT NOT NULL,
                    room TEXT NOT NULL,
                    teacher TEXT NOT NULL,
                    day INTEGER NOT NULL,
                    startSection INTEGER NOT NULL,
                    endSection INTEGER NOT NULL,
                    startWeek INTEGER NOT NULL,
                    endWeek INTEGER NOT NULL,
                    colorArgb INTEGER NOT NULL,
                    weekMode TEXT NOT NULL DEFAULT 'EVERY',
                    customWeeks TEXT NOT NULL DEFAULT '',
                    semesterId INTEGER NOT NULL DEFAULT 1
                )
                """.trimIndent()
            )
            database.execSQL(
                """
                INSERT INTO semesters(id,name,startMillis,campus,createdAt)
                VALUES(1,'2.0.1 学期',1788105600000,'CHANGAN',1780000000000)
                """.trimIndent()
            )
            database.execSQL(
                """
                INSERT INTO courses(
                    id,name,room,teacher,day,startSection,endSection,startWeek,endWeek,
                    colorArgb,weekMode,customWeeks,semesterId
                ) VALUES(10,'旧版第十三节课程','教东A101','教师',1,13,13,1,16,-65408,'EVERY','',1)
                """.trimIndent()
            )
            database.version = 3
        }
    }

    private companion object {
        const val LEGACY_DATABASE = "npu_course_database"
        const val PREFS_NAME = "legacy_v3_import"
    }
}
