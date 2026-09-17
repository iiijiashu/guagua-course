package com.example.npucourse.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDatabaseV9MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun migrate8To9PreservesTimetableAndAddsRecoveryStorage() {
        helper.createDatabase(TEST_DATABASE, 8).apply {
            execSQL(
                "INSERT INTO semesters(id,name,startMillis,campus,scheduleProfile,totalWeeks,isCurrent,customSchedule) " +
                    "VALUES(1,'原课表',100,'CHANG_AN','CHANG_AN_OFFICIAL_13',20,1,'[]')"
            )
            execSQL(
                "INSERT INTO courses(id,semesterId,name,nameEn,room,teacher,weekday,startSection,endSection," +
                    "startWeek,endWeek,weekMode,customWeeks,colorHex,isLabBlock,credit,note,startTime,endTime," +
                    "sourceSnapshot,isLocallyModified) VALUES(10,1,'课程',NULL,'A','老师',1,1,2,1,16,0,''," +
                    "4280191205,0,1.0,'',NULL,NULL,NULL,1)"
            )
            close()
        }

        helper.runMigrationsAndValidate(TEST_DATABASE, 9, true, MIGRATION_8_9).use { database ->
            database.query("SELECT schoolId,className FROM semesters WHERE id=1").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("nwpu", cursor.getString(0))
                assertEquals("", cursor.getString(1))
            }
            assertEquals(1, database.singleInt("SELECT COUNT(*) FROM courses"))
            assertEquals(0, database.singleInt("SELECT COUNT(*) FROM timetable_import_records"))
            assertEquals(0, database.singleInt("SELECT COUNT(*) FROM timetable_archives"))
        }
    }

    private fun androidx.sqlite.db.SupportSQLiteDatabase.singleInt(sql: String): Int =
        query(sql).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private companion object {
        const val TEST_DATABASE = "migration-v8-v9-test"
    }
}
