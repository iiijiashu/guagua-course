package com.example.npucourse.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.domain.model.CourseColorPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDatabaseMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun migrate4To5PreservesAllTablesAndAssignsLegacyScheduleProfile() {
        helper.createDatabase(TEST_DATABASE, 4).apply {
            execSQL(
                """
                INSERT INTO semesters(id,name,startMillis,campus,totalWeeks,isCurrent)
                VALUES
                    (1,'长安旧学期',1788105600000,'CHANG_AN',20,1),
                    (2,'友谊旧学期',1788105600000,'YOU_YI',20,0),
                    (3,'太仓旧学期',1788105600000,'TAI_CANG',20,0),
                    (4,'自定义旧学期',1788105600000,'CUSTOM',20,0),
                    (5,'未知旧编码',1788105600000,'UNKNOWN',20,0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO courses(
                    id,semesterId,name,nameEn,room,teacher,weekday,startSection,endSection,
                    startWeek,endWeek,weekMode,customWeeks,colorHex,isLabBlock,credit,note
                ) VALUES(10,1,'迁移课程',NULL,'A101','老师',1,5,6,1,16,0,'',-128,0,3.0,'')
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO exams(
                    id,semesterId,courseName,room,seatNumber,examDate,startTime,endTime,note
                ) VALUES(20,1,'迁移课程','A101','12','2027-01-01','09:00','11:00','')
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO course_overrides(
                    id,courseId,week,targetDay,targetStartSection,targetEndSection,targetRoom,isCancelled
                ) VALUES(30,10,2,3,7,8,'A102',0)
                """.trimIndent()
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DATABASE,
            5,
            true,
            MIGRATION_4_5
        )

        migrated.query("SELECT scheduleProfile FROM semesters WHERE id=1").use {
            it.moveToFirst()
            assertEquals("CHANG_AN_LEGACY_12", it.getString(0))
        }
        migrated.query("SELECT scheduleProfile FROM semesters ORDER BY id").use { cursor ->
            val actual = buildList {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
            assertEquals(
                listOf(
                    "CHANG_AN_LEGACY_12",
                    "YOU_YI_12",
                    "TAI_CANG_12",
                    "CUSTOM",
                    "CHANG_AN_LEGACY_12"
                ),
                actual
            )
        }
        assertEquals(1, migrated.singleInt("SELECT COUNT(*) FROM courses"))
        assertEquals(1, migrated.singleInt("SELECT COUNT(*) FROM exams"))
        assertEquals(1, migrated.singleInt("SELECT COUNT(*) FROM course_overrides"))
        migrated.close()
    }

    @Test
    fun migrate5To6PreservesTimetableAndCreatesClassroomCacheTables() {
        helper.createDatabase(CLASSROOM_TEST_DATABASE, 5).apply {
            execSQL(
                """
                INSERT INTO semesters(
                    id,name,startMillis,campus,scheduleProfile,totalWeeks,isCurrent
                ) VALUES(1,'迁移学期',1788105600000,'CHANG_AN','CHANG_AN_LEGACY_12',20,1)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO courses(
                    id,semesterId,name,nameEn,room,teacher,weekday,startSection,endSection,
                    startWeek,endWeek,weekMode,customWeeks,colorHex,isLabBlock,credit,note
                ) VALUES(10,1,'迁移课程',NULL,'A101','老师',1,1,2,1,16,0,'',-128,0,3.0,'')
                """.trimIndent()
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            CLASSROOM_TEST_DATABASE,
            6,
            true,
            MIGRATION_5_6
        )

        assertEquals(1, migrated.singleInt("SELECT COUNT(*) FROM semesters"))
        assertEquals(1, migrated.singleInt("SELECT COUNT(*) FROM courses"))
        assertEquals(0, migrated.singleInt("SELECT COUNT(*) FROM classroom_inventory"))
        assertEquals(0, migrated.singleInt("SELECT COUNT(*) FROM classroom_occupancy_snapshots"))
        assertEquals(0, migrated.singleInt("SELECT COUNT(*) FROM classroom_snapshot_rooms"))
        assertEquals(0, migrated.singleInt("SELECT COUNT(*) FROM classroom_occupancies"))
        assertEquals(0, migrated.singleInt("SELECT COUNT(*) FROM classroom_sync_metadata"))

        migrated.execSQL(
            """
            INSERT INTO classroom_sync_metadata(
                semesterKey,campus,lastAttemptAtMillis,lastSuccessAtMillis,
                lastSuccessfulSnapshotId,lastSourceKind,authState,lastErrorCode,lastErrorMessage
            ) VALUES('2026-autumn','CHANG_AN',100,NULL,NULL,NULL,'UNKNOWN',
                     'ENDPOINT_UNVERIFIED','接口尚未验证')
            """.trimIndent()
        )
        assertEquals(
            0,
            migrated.singleInt(
                "SELECT COUNT(*) FROM classroom_occupancy_snapshots"
            )
        )
        migrated.close()
    }

    @Test
    fun migrate6To7RecolorsStaleColorsAndKeepsUserChoices() {
        helper.createDatabase(REPAIR_TEST_DATABASE, 6).apply {
            execSQL(
                """
                INSERT INTO semesters(
                    id,name,startMillis,campus,scheduleProfile,totalWeeks,isCurrent
                ) VALUES(1,'迁移学期',1788105600000,'CHANG_AN','CHANG_AN_LEGACY_12',20,1)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO courses(
                    id,semesterId,name,nameEn,room,teacher,weekday,startSection,endSection,
                    startWeek,endWeek,weekMode,customWeeks,colorHex,isLabBlock,credit,note
                ) VALUES
                    (10,1,'高等数学',NULL,'A101','老师',1,1,2,1,16,0,'',$DEFAULT_BLUE,0,3.0,''),
                    (11,1,'大学英语',NULL,'A102','老师',2,3,4,1,16,0,'',-128,0,2.0,''),
                    (12,1,'大学物理',NULL,'A103','老师',3,1,2,1,16,0,'',$PINK,0,4.0,''),
                    (13,1,'高等数学',NULL,'A104','老师',4,1,2,1,16,0,'',$DEFAULT_BLUE,0,3.0,'')
                """.trimIndent()
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            REPAIR_TEST_DATABASE,
            7,
            true,
            MIGRATION_6_7
        )

        migrated.query("SELECT id, colorHex FROM courses ORDER BY id").use { cursor ->
            val colors = mutableMapOf<Long, Long>()
            while (cursor.moveToNext()) colors[cursor.getLong(0)] = cursor.getLong(1)
            assertEquals(PINK, colors[12L])
            assertEquals(colors[10L], colors[13L])
            assertTrue(colors.getValue(10L) in CourseColorPalette.colors)
            assertTrue(colors.getValue(11L) in CourseColorPalette.colors)
            assertTrue(colors.getValue(10L) != colors.getValue(11L))
        }
        migrated.close()
    }

    private fun androidx.sqlite.db.SupportSQLiteDatabase.singleInt(sql: String): Int =
        query(sql).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private companion object {
        const val TEST_DATABASE = "migration-v4-v5-test"
        const val CLASSROOM_TEST_DATABASE = "migration-v5-v6-test"
        const val REPAIR_TEST_DATABASE = "migration-v6-v7-test"
        const val DEFAULT_BLUE = 0xFF3D5AFEL
        const val PINK = 0xFFC2185BL
    }
}
